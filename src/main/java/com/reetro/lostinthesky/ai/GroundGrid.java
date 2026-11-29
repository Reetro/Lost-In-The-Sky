package com.reetro.lostinthesky.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Vector3dc;

/**
 * The world for a vehicle that can't fly, as a flat map (layer 0): a cell is open if the surface there is of the kind
 * it's on (land or water) and no step up or down is higher than a block. Only looks near the vehicle's own height, so
 * it works under floating islands.
 */
final class GroundGrid implements PathSearch.Grid {
    private static final int UP = 6;
    private static final int DOWN = 10;
    private static final int NONE = Integer.MIN_VALUE;
    private static final int UNLOADED = Integer.MAX_VALUE;

    private final ServerLevel level;
    private final LevelGrid world;
    private final int size;
    private final int bottom;
    private final boolean water;

    GroundGrid(ServerLevel level, LevelGrid world, int size, double bottom, Vector3dc at) {
        this.level = level;
        this.world = world;
        this.size = size;
        this.bottom = (int) Math.floor(bottom);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean wet = false;
        for (int dy = -2; dy <= 1; dy++) {
            pos.set((int) Math.floor(at.x()), this.bottom + dy, (int) Math.floor(at.z()));
            wet |= level.isLoaded(pos) && !level.getFluidState(pos).isEmpty();
        }
        water = wet;
    }

    @Override
    public byte cell(int cx, int cy, int cz) {
        if (cy != 0) {
            return FREE;
        }
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        // One block past the edge, so a step between two cells counts too.
        for (int x = cx * size; x <= (cx + 1) * size; x++) {
            for (int z = cz * size; z <= (cz + 1) * size; z++) {
                int height = surface(x, z);
                if (height == UNLOADED) {
                    return UNKNOWN;
                }
                if (height == NONE) {
                    return SOLID;
                }
                low = Math.min(low, height);
                high = Math.max(high, height);
            }
        }
        // A slope of one step per block is fine; a wall isn't.
        if (high - low > size) {
            return SOLID;
        }
        for (int x = cx * size; x < (cx + 1) * size; x++) {
            for (int z = cz * size; z < (cz + 1) * size; z++) {
                int height = surface(x, z);
                if (Math.abs(surface(x + 1, z) - height) > 1 || Math.abs(surface(x, z + 1) - height) > 1) {
                    return SOLID;
                }
            }
        }
        return world.shipAt(cx * size, bottom, cz * size, size) ? SOLID : FREE;
    }

    private int surface(int x, int z) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            return UNLOADED;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = bottom + UP; y >= bottom - DOWN; y--) {
            BlockState state = chunk.getBlockState(pos.set(x, y, z));
            boolean fluid = !state.getFluidState().isEmpty();
            if (fluid || state.blocksMotion()) {
                // Right at the top of the search it's a wall or an overhang; the wrong kind of surface is no use either.
                return y == bottom + UP || fluid != water ? NONE : y;
            }
        }
        return NONE;
    }
}
