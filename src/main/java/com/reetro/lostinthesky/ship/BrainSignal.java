package com.reetro.lostinthesky.ship;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * The redstone signal a ship brain sends to the burners and steam vents it's linked to. It takes the place of any other
 * redstone there, so a lever left on doesn't hold them at full.
 */
public final class BrainSignal {
    private static final Map<Object, Integer> SIGNALS = Collections.synchronizedMap(new WeakHashMap<>());

    private BrainSignal() {
    }

    /** Called by the mixins: the brain's signal if this block is linked to one, else the redstone it found. */
    public static int read(@Nullable Object block, int redstone) {
        Integer signal = block == null ? null : SIGNALS.get(block);
        return signal == null ? redstone : signal;
    }

    static void send(BlockEntity block, int signal) {
        Integer old = SIGNALS.put(block, signal);
        if (old == null || old != signal) {
            notifyBlock(block);
        }
    }

    /** Gives the block back to ordinary redstone. */
    static void release(BlockEntity block) {
        if (SIGNALS.remove(block) != null) {
            notifyBlock(block);
        }
    }

    /** Same, without telling it: for when chunks are unloading. */
    static void forget(Object block) {
        SIGNALS.remove(block);
    }

    private static void notifyBlock(BlockEntity block) {
        Level level = block.getLevel();
        if (level != null && !block.isRemoved()) {
            level.neighborChanged(block.getBlockPos(), block.getBlockState().getBlock(), block.getBlockPos());
        }
    }
}
