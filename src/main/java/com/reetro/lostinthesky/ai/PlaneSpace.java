package com.reetro.lostinthesky.ai;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Vector3dc;

/**
 * The world for {@link PlaneRoute}: one chunk section per cube. Blocks that stop movement, liquids and other vehicles
 * are solid; unloaded chunks are unknown. Never loads chunks.
 */
final class PlaneSpace implements PlaneRoute.Space {
    private final ServerLevel level;
    private final List<BoundingBox3dc> ships = new ArrayList<>();

    PlaneSpace(ServerLevel level, SubLevel self, Vector3dc from, Vector3dc to) {
        this.level = level;
        Collection<SubLevel> own = SubLevelHelper.getConnectedChain(self);
        double margin = 64.0;
        BoundingBox3d area = new BoundingBox3d(Math.min(from.x(), to.x()) - margin, Math.min(from.y(), to.y()) - margin,
                Math.min(from.z(), to.z()) - margin, Math.max(from.x(), to.x()) + margin, Math.max(from.y(), to.y()) + margin,
                Math.max(from.z(), to.z()) + margin);
        for (SubLevel ship : Sable.HELPER.getAllIntersecting(level, area)) {
            if (ship != self && !own.contains(ship)) {
                ships.add(new BoundingBox3d(ship.boundingBox()));
            }
        }
    }

    @Override
    public byte cube(int cx, int cy, int cz) {
        int x0 = cx * PlaneRoute.CELL;
        int y0 = cy * PlaneRoute.CELL;
        int z0 = cz * PlaneRoute.CELL;
        if (y0 + PlaneRoute.CELL <= level.getMinBuildHeight()) {
            return SOLID;
        }
        if (y0 >= level.getMaxBuildHeight()) {
            return FREE;
        }
        for (BoundingBox3dc ship : ships) {
            if (ship.maxX() > x0 && ship.minX() < x0 + PlaneRoute.CELL && ship.maxY() > y0 && ship.minY() < y0 + PlaneRoute.CELL
                    && ship.maxZ() > z0 && ship.minZ() < z0 + PlaneRoute.CELL) {
                return SOLID;
            }
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return UNKNOWN;
        }
        int index = chunk.getSectionIndexFromSectionY(cy);
        if (index < 0 || index >= chunk.getSectionsCount()) {
            return FREE;
        }
        LevelChunkSection section = chunk.getSection(index);
        if (section.hasOnlyAir()) {
            return FREE;
        }
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    BlockState state = section.getBlockState(x, y, z);
                    if (state.blocksMotion() || !state.getFluidState().isEmpty()) {
                        return SOLID;
                    }
                }
            }
        }
        return FREE;
    }
}
