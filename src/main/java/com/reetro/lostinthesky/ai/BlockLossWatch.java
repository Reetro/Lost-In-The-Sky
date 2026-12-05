package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Debugging: finds out what removes blocks from AI ships. Every AI Controller registers itself, its linked blocks and the
 * blocks touching them; when one of those (or any AI block) is set to air, the block and the code that did it go in
 * the log ("[Ship AI] block removed"). {@code mixin/LevelSetBlockMixin} calls {@link #removing}.
 */
public final class BlockLossWatch {
    private static final Map<Level, Map<AiVehicle, Set<BlockPos>>> WATCHED = Collections.synchronizedMap(new WeakHashMap<>());

    private BlockLossWatch() {
    }

    /** What this controller watches now: these blocks and the ones touching them. */
    static void watch(Level level, AiVehicle vehicle, Iterable<BlockPos> positions) {
        Set<BlockPos> set = new HashSet<>();
        for (BlockPos pos : positions) {
            set.add(pos.immutable());
            for (Direction side : Direction.values()) {
                set.add(pos.relative(side));
            }
        }
        WATCHED.computeIfAbsent(level, l -> Collections.synchronizedMap(new WeakHashMap<>())).put(vehicle, set);
    }

    static void forget(Level level, AiVehicle vehicle) {
        Map<AiVehicle, Set<BlockPos>> map = WATCHED.get(level);
        if (map != null) {
            map.remove(vehicle);
        }
    }

    /** {@code pos} in {@code level} is about to become {@code next}. */
    public static void removing(Level level, BlockPos pos, BlockState next) {
        if (level.isClientSide() || !next.isAir()) {
            return;
        }
        BlockState old = level.getBlockState(pos);
        if (old.isAir()) {
            return;
        }
        boolean aiBlock = old.getBlock() instanceof AiRedstoneEmitterBlock || old.getBlock() instanceof AiControllerBlock;
        if (!aiBlock && !watched(level, pos)) {
            return;
        }
        LostInTheSky.LOGGER.warn("[Ship AI] block removed: {} at {}", BuiltInRegistries.BLOCK.getKey(old.getBlock()), pos,
                new Throwable("removed by"));
    }

    private static boolean watched(Level level, BlockPos pos) {
        Map<AiVehicle, Set<BlockPos>> map = WATCHED.get(level);
        if (map == null) {
            return false;
        }
        synchronized (map) {
            for (Set<BlockPos> set : map.values()) {
                if (set.contains(pos)) {
                    return true;
                }
            }
        }
        return false;
    }
}
