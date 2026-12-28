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
 *
 * <p><b>Ramps.</b> The redstone signal each block gets is looked at too. A control whose pulses each leave signals
 * further the same way (up, or down) and never put them back moves a stored level: a throttle that a key steps up while
 * it's held and that stays where it's left (a redstone accumulator, a counter). One that raises a level and one that
 * lowers the same blocks are a pair: the raising one is then seen by the learner and pilot as a single 0-1 control,
 * whose value is the level wanted, and the AI holds either key down until the level it reads there is where it's
 * wanted ({@link Ramp}); the lowering one is never tried or driven on its own. A lowering one found before anything was
 * raised shows nothing (the level was already at the bottom), so controls that showed nothing are looked at again once
 * a ramp is found.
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
        /** Moves a stored level: 1 up, -1 down, 0 not; and the blocks whose signal it moves. */
        int ramp;
        List<BlockPos> rampWatch = List.of();
        /** Paired: for a raising one, its lowering partner; for a lowering one, the raising one it follows. */
        @Nullable
        AiVehicle.Link pair;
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
    /** The redstone signal each block got at each look. */
    @SuppressWarnings("unchecked")
    private final Map<BlockPos, Integer>[] signals = new Map[5];
    /** Checked and showed nothing at all; looked at again once something is found to raise a level. */
    private final List<AiVehicle.Link> quiet = new ArrayList<>();
    private boolean requeued;

    @Nullable
    Circuit get(AiVehicle.Link link) {
        Circuit circuit = circuits.get(link);
        return circuit != null && circuit.toggles() && circuit.ramp == 0 ? circuit : null;
    }

    /** A raising control with a partner that lowers the same level: driven as one 0-1 control. Null otherwise. */
    @Nullable
    Ramp ramp(AiVehicle.Link link) {
        Circuit circuit = circuits.get(link);
        if (circuit == null || circuit.ramp != 1 || circuit.pair == null || checking()) {
            return null;
        }
        return ramps.computeIfAbsent(link, l -> new Ramp(l, circuit.pair));
    }

    /** A lowering control paired with a raising one: it's the pair's, not a control of its own. */
    boolean follower(AiVehicle.Link link) {
        Circuit circuit = circuits.get(link);
        return circuit != null && circuit.ramp == -1 && circuit.pair != null;
    }

    private final Map<AiVehicle.Link, Ramp> ramps = new HashMap<>();

    /**
     * A stored level moved by two controls, one raising it while it's held and one lowering it (a throttle on two keys).
     * Where it is isn't read from the redstone (what a level lights depends on how it's wired, and the keys' own inputs
     * light blocks too): it's timed. Calibrated held still, a full run up and a full run down take {@link #upTicks} and
     * {@link #downTicks} (found from when the forces and the ship's signals stop changing); from then on the position is
     * counted from how long each was held. Not known (after loading, say), it's first run all the way down.
     */
    static final class Ramp {
        final AiVehicle.Link up;
        final AiVehicle.Link down;
        private double upTicks = DEFAULT_TRAVEL;
        private double downTicks = DEFAULT_TRAVEL;
        private boolean calibrated;
        /** Where it is, 0 to 1, as counted. */
        private double position;
        /** The position isn't known: it's run all the way down before anything else. */
        private boolean lost = true;
        /** How long it has been held past an end (ticks), so it's surely there. */
        private int pastEnd;
        private int pressing;
        private int pressedLast;

        Ramp(AiVehicle.Link up, AiVehicle.Link down) {
            this.up = up;
            this.down = down;
        }

        boolean calibrated() {
            return calibrated;
        }

        double upTicks() {
            return upTicks;
        }

        double downTicks() {
            return downTicks;
        }

        /** A full run up and down took this long (ticks); it's at the bottom now. */
        void setTravel(double up, double down) {
            upTicks = Math.max(2.0, up);
            downTicks = Math.max(2.0, down);
            calibrated = true;
            position = 0.0;
            lost = false;
            pastEnd = 0;
        }

        /** Taken as known as it is (calibrating took too long). */
        void giveUpCalibrating() {
            calibrated = true;
        }

        /** Where it is now, 0 to 1, as counted. */
        double fraction() {
            return lost ? 1.0 : position;
        }

        /** Known to be at the bottom and let go: at rest. */
        boolean resting() {
            return !lost && position <= 0.0 && pressing == 0;
        }

        /** Not at the bottom (or not known to be). */
        boolean up() {
            return lost || position > 0.0;
        }

        /**
         * Which to hold down now to bring it to {@code wanted} (0 to 1): 1 the raising one, -1 the lowering one, 0 neither.
         * Called every {@code ticks}; what was held since the last call moves the count. At an end it's held a little past,
         * so it's surely there.
         */
        int next(double wanted, int ticks) {
            // Every tick held counts in full: if a press really starts late, the level is under the count, never over
            // (over, toward the top, is where something may stop).
            // Going down, the first call of a press counts a little less (it starts late too): the count then stays at
            // or over the real level, so raising it to a count never takes the real level past it.
            double moved = pressing == -1 && pressedLast != -1 ? Math.max(0.0, ticks - LOWER_LATE) : ticks;
            pressedLast = pressing;
            if (pressing == 1) {
                position = Math.min(1.0, position + moved / upTicks);
            } else if (pressing == -1) {
                position = Math.max(0.0, position - moved / downTicks);
            }
            if (position < 1.0E-6) {
                position = 0.0;
            } else if (position > 1.0 - 1.0E-6) {
                position = 1.0;
            }
            double want = Math.clamp(wanted, 0.0, 1.0);
            if (lost) {
                // Not known: all the way down first, a whole run and then some.
                pastEnd = pressing == -1 ? pastEnd + ticks : 0;
                if (pastEnd >= downTicks * (1.0 + PAST_END) + PAST_END_TICKS) {
                    lost = false;
                    position = 0.0;
                    pastEnd = 0;
                    pressing = 0;
                    return 0;
                }
                pressing = -1;
                return pressing;
            }
            if (want <= 0.0 && position <= 0.0 || want >= 1.0 && position >= 1.0) {
                // At an end: held past it, then let go. To the bottom a whole run more: the count drifts from where
                // it really is with every short press (each starts a moment late), and off has to be really off; it's
                // where the count is put right, too.
                double past = want <= 0.0 ? downTicks * (1.0 + PAST_END) : upTicks * PAST_END;
                if (pastEnd < past + PAST_END_TICKS) {
                    pastEnd += ticks;
                    pressing = want <= 0.0 ? -1 : 1;
                    // Its count is already at the end: holding on doesn't move it.
                    position = want <= 0.0 ? 0.0 : 1.0;
                    return pressing == -1 ? -1 : 1;
                }
                pressing = 0;
                return 0;
            }
            pastEnd = 0;
            // Small changes are let be: every press is a little off, so fewer, longer ones drift less.
            double band = Math.max(0.5 * ticks / Math.min(upTicks, downTicks), DEAD_BAND);
            if (want <= 0.0 || want >= 1.0) {
                band = 0.0; // an end: all the way, then held past it
            } else if (pressing != 0) {
                band = 0.5 * ticks / Math.min(upTicks, downTicks); // once going, all the way to it
            }
            pressing = position < want - band ? 1 : position > want + band ? -1 : 0;
            return pressing;
        }

        /** What it found (how long a full run up and down takes), to keep with the ship. */
        net.minecraft.nbt.CompoundTag save() {
            net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
            if (calibrated) {
                tag.putDouble("up_ticks", upTicks);
                tag.putDouble("down_ticks", downTicks);
            }
            return tag;
        }

        void load(net.minecraft.nbt.CompoundTag tag) {
            if (tag.contains("up_ticks")) {
                upTicks = Math.max(2.0, tag.getDouble("up_ticks"));
                downTicks = Math.max(2.0, tag.getDouble("down_ticks"));
                calibrated = true;
            }
            lose(); // where it was left isn't saved: run down first
        }

        /** Where it is isn't known any more: it's run all the way down before anything else. */
        void lose() {
            lost = true;
            pastEnd = 0;
        }
    }

    /** A full run of a stored level before it's timed (ticks). */
    private static final double DEFAULT_TRAVEL = 60.0;
    /** Held past an end this share of a full run, and this many ticks, to be sure it's there. */
    private static final double PAST_END = 0.2;
    private static final int PAST_END_TICKS = 6;
    /** It isn't moved for a change under this share of its range. */
    private static final double DEAD_BAND = 0.05;
    /** A press down counts this many ticks less (it starts late). */
    private static final double LOWER_LATE = 2.0;

    /**
     * Forgets how controls no longer linked are wired (a key dropped as a second binding of another, a block unlinked):
     * left in, another control's stored level would leave their blocks out as shared. Pairs are found again.
     */
    void retain(Set<AiVehicle.Link> links) {
        if (!circuits.keySet().retainAll(links)) {
            return;
        }
        for (Circuit c : circuits.values()) {
            if (c.pair != null && !circuits.containsKey(c.pair)) {
                c.pair = null;
            }
        }
        pair();
        ramps.clear();
    }

    void clear() {
        circuits.clear();
        ramps.clear();
        pending = null;
    }

    void cancelCheck() {
        pending = null;
    }

    boolean checking() {
        return pending != null;
    }

    /** How far the check in progress has got, 0 to 1. */
    double progress() {
        return pending == null || pending.isEmpty() ? 0.0 : Math.min(1.0, (double) index / pending.size());
    }

    /** The control being checked now, or null. */
    @Nullable
    AiVehicle.Link checkingNow() {
        return pending != null && index < pending.size() ? pending.get(index) : null;
    }

    /**
     * Runs a step of the check, true once every on/off control has been tried. Meanwhile the control being tried is set
     * through {@code controls}, the rest are off.
     */
    boolean check(Level level, BoundingBox3ic box, Map<AiVehicle.Link, Control> controls, Predicate<AiVehicle.Link> onOff) {
        if (pending == null) {
            // A stored level with nothing found to move it the other way: its partner was looked at when the level was
            // already at its end and looked held. Those held ones are looked at again.
            boolean unpaired = circuits.values().stream().anyMatch(c -> c.ramp != 0 && c.pair == null);
            if (unpaired) {
                circuits.values().removeIf(c -> c.ramp == 0 && c.watch.isEmpty());
            }
            // Only what hasn't been checked: how a control is wired doesn't change when what it does is forgotten
            // (relearning ran the whole check again each time, 3 s a control).
            pending = new ArrayList<>(controls.keySet().stream().filter(onOff).filter(link -> !circuits.containsKey(link)).toList());
            quiet.clear();
            requeued = false;
            // What a ramp found (its range, its keys' inputs) is kept unless it's being checked again.
            List<AiVehicle.Link> again = pending;
            ramps.entrySet().removeIf(e -> again.contains(e.getKey()) || again.contains(e.getValue().down));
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
            signals[step] = new HashMap<>();
            shots[step] = snapshot(level, box, signals[step]);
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
        // Signals each pulse moves further the same way, never put back: a stored level.
        List<BlockPos> raised = new ArrayList<>();
        List<BlockPos> lowered = new ArrayList<>();
        Set<BlockPos> any = new HashSet<>();
        for (Map<BlockPos, Integer> shot : signals) {
            any.addAll(shot.keySet());
        }
        boolean changed = !watch.isEmpty();
        for (BlockPos pos : any) {
            int rest = signals[0].getOrDefault(pos, 0);
            int one = signals[2].getOrDefault(pos, 0);
            int two = signals[4].getOrDefault(pos, 0);
            for (int i = 1; i < 5; i++) {
                changed |= signals[i].getOrDefault(pos, 0) != rest;
            }
            if (one > rest && two >= one && (two > one || two >= 15)) {
                raised.add(pos);
            } else if (one < rest && two <= one && (two < one || two == 0)) {
                lowered.add(pos);
            }
        }
        for (int i = 1; i < 5 && !changed; i++) {
            changed = !shots[i].equals(shots[0]);
        }
        Circuit circuit = new Circuit(watch);
        if (watch.isEmpty() && raised.size() != lowered.size()) {
            circuit.ramp = raised.size() > lowered.size() ? 1 : -1;
            circuit.rampWatch = List.copyOf(circuit.ramp == 1 ? raised : lowered);
        }
        circuits.put(link, circuit);
        pair();
        if (!changed) {
            quiet.add(link);
        }
        if (circuit.ramp != 0 && !requeued && !quiet.isEmpty()) {
            // The other half of the pair may have been looked at with the level already at its end (nothing to lower, or
            // already at the top): once more for those, now it has moved.
            requeued = true;
            for (AiVehicle.Link again : quiet) {
                circuits.remove(again);
                pending.add(again);
            }
            quiet.clear();
        }
        LostInTheSky.LOGGER.info("[Ship AI] {} at {}: {}", BuiltInRegistries.BLOCK.getKey(level.getBlockState(link.pos()).getBlock()),
                link.pos().toShortString(), circuit.ramp != 0 ? (circuit.ramp == 1 ? "raises" : "lowers") + " a stored level ("
                        + circuit.rampWatch.size() + " block(s))" + (circuit.pair != null ? ", paired" : "")
                        : watch.isEmpty() ? "held (on is on)" : "toggles " + watch.size() + " block(s), pulsed to switch");
    }

    /** Raising and lowering controls on the same blocks become pairs. */
    private void pair() {
        for (Map.Entry<AiVehicle.Link, Circuit> up : circuits.entrySet()) {
            if (up.getValue().ramp != 1 || up.getValue().pair != null) {
                continue;
            }
            for (Map.Entry<AiVehicle.Link, Circuit> down : circuits.entrySet()) {
                Circuit d = down.getValue();
                if (d.ramp == -1 && d.pair == null && !java.util.Collections.disjoint(d.rampWatch, up.getValue().rampWatch)) {
                    up.getValue().pair = down.getKey();
                    d.pair = up.getKey();
                    ramps.remove(up.getKey());
                    break;
                }
            }
        }
    }

    /** Every block on the ship that gets a redstone signal, and how much. */
    static Map<BlockPos, Integer> signals(Level level, BoundingBox3ic box) {
        Map<BlockPos, Integer> out = new HashMap<>();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    at.set(x, y, z);
                    if (!level.getBlockState(at).isAir()) {
                        int power = level.getBestNeighborSignal(at);
                        if (power > 0) {
                            out.put(at.immutable(), power);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static Map<BlockPos, Print> snapshot(Level level, BoundingBox3ic box, Map<BlockPos, Integer> signal) {
        Map<BlockPos, Print> shot = new HashMap<>();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    at.set(x, y, z);
                    BlockState state = level.getBlockState(at);
                    if (!state.isAir()) {
                        BlockPos pos = at.immutable();
                        shot.put(pos, print(level, pos, state));
                        int power = level.getBestNeighborSignal(pos);
                        if (power > 0) {
                            signal.put(pos, power);
                        }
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
        // Held ones too (an empty list), so a loaded ship doesn't check them again.
        Circuit circuit = this.circuits.get(link);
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
        tag.putInt("version", 2);
        if (circuit.ramp != 0) {
            tag.putInt("ramp", circuit.ramp);
            ListTag ramp = new ListTag();
            for (BlockPos pos : circuit.rampWatch) {
                CompoundTag entry = new CompoundTag();
                entry.putLong("offset", pos.subtract(origin).asLong());
                ramp.add(entry);
            }
            tag.put("ramp_watch", ramp);
        }
        return tag;
    }

    void read(AiVehicle.Link link, CompoundTag tag, BlockPos origin, Rotation rotation) {
        if (tag.getInt("version") < 2) {
            return; // checked before levels were looked at: checked again
        }
        List<Watch> watch = new ArrayList<>();
        ListTag list = tag.getList("watch", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), 4096); i++) {
            CompoundTag entry = list.getCompound(i);
            BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), entry.getCompound("state")).rotate(rotation);
            BlockPos pos = origin.offset(BlockPos.of(entry.getLong("offset")).rotate(rotation));
            watch.add(new Watch(pos, new Print(state, entry.getBoolean("spinning"))));
        }
        Circuit circuit = new Circuit(watch);
        circuit.ramp = Math.clamp(tag.getInt("ramp"), -1, 1);
        if (circuit.ramp != 0) {
            List<BlockPos> rampWatch = new ArrayList<>();
            ListTag ramp = tag.getList("ramp_watch", Tag.TAG_COMPOUND);
            for (int i = 0; i < Math.min(ramp.size(), 4096); i++) {
                rampWatch.add(origin.offset(BlockPos.of(ramp.getCompound(i).getLong("offset")).rotate(rotation)));
            }
            circuit.rampWatch = List.copyOf(rampWatch);
        }
        circuits.put(link, circuit);
        pair();
    }
}
