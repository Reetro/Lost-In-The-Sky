package com.reetro.lostinthesky.ai;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlock;
import rbasamoyai.createbigcannons.cannon_control.fixed_cannon_mount.FixedCannonMountBlock;

/**
 * Fires Create Big Cannons cannons as redstone on the mount's fire face would: while a mount is firing here, the mixins
 * ({@code CannonMountFireMixin}, {@code FixedCannonMountFireMixin}) make its fire face read as fully powered, and the
 * mount is told to look at its redstone again, so it does whatever it does for real redstone: a big cannon fires once
 * each time it comes on, an autocannon keeps firing while it's on. A linked mount's assembly face reads as powered too
 * ({@link #hold}), so its cannon stays assembled: the cannon is only assembled while that face is powered, and only an
 * assembled cannon fires.
 */
public final class CannonFiring {
    /** Mounts firing now, per level. */
    private static final Map<Level, Set<BlockPos>> FIRING = Collections.synchronizedMap(new WeakHashMap<>());
    /**
     * Mounts linked to an AI Controller, per level: their assembly face reads as powered, so their cannon stays assembled
     * (a mount only keeps its cannon assembled while that face is powered).
     */
    private static final Map<Level, Set<BlockPos>> HELD = Collections.synchronizedMap(new WeakHashMap<>());

    private CannonFiring() {
    }

    static boolean isMount(BlockState state) {
        return state.getBlock() instanceof CannonMountBlock || state.getBlock() instanceof FixedCannonMountBlock;
    }

    /** For the mixins: an AI Controller keeps the mount there assembled. */
    public static boolean isHeld(Level level, BlockPos pos) {
        Set<BlockPos> held = HELD.get(level);
        return held != null && held.contains(pos);
    }

    /**
     * Keeps a linked mount's cannon assembled (or lets it go: it disassembles, as when a lever on its assembly face goes
     * off), then has the mount look at its redstone again.
     */
    static void hold(Level level, BlockPos pos, boolean held) {
        if (level.isClientSide()) {
            return;
        }
        Set<BlockPos> set = HELD.computeIfAbsent(level, l -> new java.util.HashSet<>());
        boolean changed = held ? set.add(pos.immutable()) : set.remove(pos);
        BlockState state = level.getBlockState(pos);
        if (changed && isMount(state)) {
            level.scheduleTick(pos, state.getBlock(), 1);
        }
    }

    /** For the mixins: the AI is firing the mount there. */
    public static boolean isFiring(Level level, BlockPos pos) {
        Set<BlockPos> firing = FIRING.get(level);
        return firing != null && firing.contains(pos);
    }

    /** A cannon is assembled on the mount there (a fixed mount, which isn't checked, counts as yes). */
    static boolean hasCannon(Level level, BlockPos pos) {
        return !(level.getBlockEntity(pos) instanceof rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlockEntity mount)
                || mount.isRunning();
    }

    /** What a linked cannon's block is doing, for {@code /shipai}. */
    static String describe(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return "not loaded";
        }
        BlockState state = level.getBlockState(pos);
        String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        StringBuilder text = new StringBuilder(name);
        if (state.getBlock() instanceof CannonMountBlock) {
            text.append(", fire face ").append(state.getValue(CannonMountBlock.FIRE_POWERED) ? "on" : "off")
                    .append(", assembly face ").append(state.getValue(CannonMountBlock.ASSEMBLY_POWERED) ? "on" : "off");
            if (level.getBlockEntity(pos) instanceof rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlockEntity mount) {
                text.append(", cannon assembled ").append(mount.isRunning());
            }
        } else if (state.getBlock() instanceof FixedCannonMountBlock) {
            text.append(", fire face ").append(state.getValue(FixedCannonMountBlock.FIRE_POWERED) ? "on" : "off")
                    .append(", assembly face ").append(state.getValue(FixedCannonMountBlock.ASSEMBLY_POWERED) ? "on" : "off");
        }
        text.append(", AI firing ").append(isFiring(level, pos));
        return text.toString();
    }

    /** Fire face on (it fires) or off, then has the mount look at its redstone again on its next tick. */
    static void fire(Level level, BlockPos pos, boolean on) {
        if (level.isClientSide()) {
            return;
        }
        Set<BlockPos> firing = FIRING.computeIfAbsent(level, l -> new java.util.HashSet<>());
        boolean changed = on ? firing.add(pos.immutable()) : firing.remove(pos);
        BlockState state = level.getBlockState(pos);
        if (changed && isMount(state)) {
            // What a neighbour's redstone changing does: the mount reads its faces on its next block tick.
            level.scheduleTick(pos, state.getBlock(), 1);
        }
    }
}
