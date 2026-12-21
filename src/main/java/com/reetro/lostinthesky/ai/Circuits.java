package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * What each on/off control really switches, found by trying it, not by knowing what's wired to it (2026-12-20, Justin:
 * a lever into a toggle latch into a redstone link into a clutch; "we don't want to hard code this stuff"). Before the
 * motion tests, each on/off control is flipped on, off, on, off, and the ship's blocks are looked at after each step
 * (block states, and whether each kinetic block turns). Blocks that a whole on-off pulse leaves changed, and a second
 * pulse puts back, mean the control <em>toggles</em> something: the AI then reads those blocks to know whether it's
 * switched on (engaged: as after one pulse), and pulses the control to change it. Anything else is held: on is on.
 */
final class Circuits {
    /** How a block looked: its state, and whether it was turning. */
    record Print(BlockState state, boolean spinning) {
    }

    record Watch(BlockPos pos, Print engaged) {
    }

    /** What a toggling control switches. */
    static final class Circuit {
        final List<Watch> watch;
        /** What the AI wants, kept between thresholds so an in-between value doesn't pulse it back and forth. */
        boolean want;
        /** Pulsing: on for one output, then off and wait for it to show. */
        private boolean pulsing;
        private long waitUntil;

        Circuit(List<Watch> watch) {
            this.watch = watch;
        }

        boolean toggles() {
            return !watch.isEmpty();
        }

        /** Switched on: most of what it toggles looks as it did after one pulse. */
        boolean engaged(Level level) {
            int matching = 0;
            for (Watch w : watch) {
                if (w.engaged.equals(print(level, w.pos))) {
                    matching++;
                }
            }
            return matching * 2 > watch.size();
        }

        /** What to send now (1 on, 0 off) to get it to where the AI wants it. */
        double next(Level level, double value) {
            want = value >= 0.6 || value > 0.4 && want;
            if (pulsing) {
                pulsing = false;
                waitUntil = level.getGameTime() + SHOW_TICKS;
                return 0.0;
            }
            if (level.getGameTime() < waitUntil || engaged(level) == want) {
                return 0.0;
            }
            pulsing = true;
            return 1.0;
        }
    }

    /** Ticks between the steps of a check: redstone, latches and links have settled by then. Above 20 too, so turning
     * on twice in a check isn't held back by {@link CreateControls}' once a second. */
    private static final int STEP = 12;
    /** After a pulse, how long before looking whether it worked. */
    private static final int SHOW_TICKS = 16;
    /** Ships bigger than this (blocks in the box) aren't looked through: their controls count as held. */
    private static final int MAX_VOLUME = 400_000;

    private final Map<AiVehicle.Link, Circuit> circuits = new HashMap<>();

    // The check in progress.
    @Nullable
    private List<AiVehicle.Link> pending;
    private int index;
    private int step;
    private long stepAt;
    @SuppressWarnings("unchecked")
    private final Map<BlockPos, Print>[] shots = new Map[5];

    @Nullable
    Circuit get(AiVehicle.Link link) {
        Circuit circuit = circuits.get(link);
        return circuit != null && circuit.toggles() ? circuit : null;
    }

    void clear() {
        circuits.clear();
        pending = null;
    }

    void cancelCheck() {
        pending = null;
    }

    boolean checking() {
        return pending != null;
    }

    /**
     * Runs a step of the check, true once every on/off control has been tried. Meanwhile the control being tried is set
     * through {@code controls}, the rest are off.
     */
    boolean check(Level level, BoundingBox3ic box, Map<AiVehicle.Link, Control> controls, Predicate<AiVehicle.Link> onOff) {
        if (pending == null) {
            pending = controls.keySet().stream().filter(onOff).toList();
            index = 0;
            step = 0;
            stepAt = level.getGameTime();
            long volume = (long) (box.maxX() - box.minX() + 1) * (box.maxY() - box.minY() + 1) * (box.maxZ() - box.minZ() + 1);
            if (volume > MAX_VOLUME) {
                index = pending.size();
            }
        }
        for (Control control : controls.values()) {
            control.value = 0.0;
        }
        if (index >= pending.size()) {
            pending = null;
            return true;
        }
        AiVehicle.Link link = pending.get(index);
        Control control = controls.get(link);
        if (control == null) {
            index++;
            step = 0;
            return false;
        }
        if (level.getGameTime() - stepAt >= STEP) {
            stepAt = level.getGameTime();
            shots[step] = snapshot(level, box);
            if (step < 4) {
                step++;
            } else {
                decide(level, link);
                index++;
                step = 0;
                return false;
            }
        }
        // On after the first and third looks, off after the second and fourth.
        control.value = step == 1 || step == 3 ? 1.0 : 0.0;
        return false;
    }

    private void decide(Level level, AiVehicle.Link link) {
        Set<BlockPos> seen = new HashSet<>();
        for (Map<BlockPos, Print> shot : shots) {
            seen.addAll(shot.keySet());
        }
        List<Watch> watch = new ArrayList<>();
        for (BlockPos pos : seen) {
            Print rest = shots[0].get(pos);
            Print afterPulse = shots[2].get(pos);
            // Left changed by a whole pulse, put back by the next, and steady across the edge that didn't switch it
            // (rising: after on as after off; falling: after the second on as after the first off). Not just anything
            // that changes by itself, which wouldn't go back in step.
            if (afterPulse != null && !afterPulse.equals(rest) && Objects.equals(shots[4].get(pos), rest)
                    && (afterPulse.equals(shots[1].get(pos)) || afterPulse.equals(shots[3].get(pos)))) {
                watch.add(new Watch(pos, afterPulse));
            }
        }
        circuits.put(link, new Circuit(watch));
        LostInTheSky.LOGGER.info("[Ship AI] {} at {}: {}", BuiltInRegistries.BLOCK.getKey(level.getBlockState(link.pos()).getBlock()),
                link.pos().toShortString(), watch.isEmpty() ? "held (on is on)" : "toggles " + watch.size() + " block(s), pulsed to switch");
    }

    private static Map<BlockPos, Print> snapshot(Level level, BoundingBox3ic box) {
        Map<BlockPos, Print> shot = new HashMap<>();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    at.set(x, y, z);
                    BlockState state = level.getBlockState(at);
                    if (!state.isAir()) {
                        shot.put(at.immutable(), print(level, at, state));
                    }
                }
            }
        }
        return shot;
    }

    @Nullable
    private static Print print(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.isAir() ? null : print(level, pos, state);
    }

    private static Print print(Level level, BlockPos pos, BlockState state) {
        return new Print(state, level.getBlockEntity(pos) instanceof KineticBlockEntity kinetic && kinetic.getSpeed() != 0.0f);
    }

    // ---------------------------------------------------------------- saving

    /** Saved with the control, offsets from the controller, so ship files keep it. Null if it was never checked. */
    @Nullable
    CompoundTag write(AiVehicle.Link link, BlockPos origin) {
        Circuit circuit = circuits.get(link);
        if (circuit == null) {
            return null;
        }
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        for (Watch w : circuit.watch) {
            CompoundTag entry = new CompoundTag();
            entry.putLong("offset", w.pos.subtract(origin).asLong());
            entry.put("state", NbtUtils.writeBlockState(w.engaged.state));
            entry.putBoolean("spinning", w.engaged.spinning);
            list.add(entry);
        }
        tag.put("watch", list);
        return tag;
    }

    void read(AiVehicle.Link link, CompoundTag tag, BlockPos origin, Rotation rotation) {
        List<Watch> watch = new ArrayList<>();
        ListTag list = tag.getList("watch", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), 4096); i++) {
            CompoundTag entry = list.getCompound(i);
            BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), entry.getCompound("state")).rotate(rotation);
            BlockPos pos = origin.offset(BlockPos.of(entry.getLong("offset")).rotate(rotation));
            watch.add(new Watch(pos, new Print(state, entry.getBoolean("spinning"))));
        }
        circuits.put(link, new Circuit(watch));
    }
}
