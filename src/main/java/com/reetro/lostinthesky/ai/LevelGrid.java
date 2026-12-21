package com.reetro.lostinthesky.ai;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Vector3dc;

/**
 * The world as {@link PathSearch} sees it: blocks, liquids and other ships are solid, and so is everything higher than
 * the vehicle can get. Never loads chunks.
 */
final class LevelGrid implements PathSearch.Grid {
    private static final double SHIP_SEARCH = 192.0;

    private final ServerLevel level;
    private final int size;
    /** No cell reaching above this world Y is open: how high the vehicle can get. */
    private final double top;
    private final List<BoundingBox3dc> ships = new ArrayList<>();
    /** Other vehicles counted as obstacles whose bounds overlap this one's (likely part of it, if any). */
    private int overlapping;

    LevelGrid(ServerLevel level, SubLevel self, Vector3dc at, int size, double top) {
        this.level = level;
        this.size = size;
        this.top = top;
        Collection<SubLevel> own = SubLevelHelper.getConnectedChain(self);
        BoundingBox3d area = new BoundingBox3d(at.x() - SHIP_SEARCH, at.y() - SHIP_SEARCH, at.z() - SHIP_SEARCH,
                at.x() + SHIP_SEARCH, at.y() + SHIP_SEARCH, at.z() + SHIP_SEARCH);
        for (SubLevel ship : Sable.HELPER.getAllIntersecting(level, area)) {
            if (ship != self && !own.contains(ship)) {
                ships.add(new BoundingBox3d(ship.boundingBox()));
                if (ship.boundingBox().intersects(self.boundingBox())) {
                    overlapping++;
                }
            }
        }
    }

    @Override
    public byte cell(int cx, int cy, int cz) {
        int x0 = cx * size;
        int y0 = cy * size;
        int z0 = cz * size;
        if (y0 < level.getMinBuildHeight() || y0 + size > top) {
            return SOLID;
        }
        if (shipAt(x0, y0, z0, size)) {
            return SOLID;
        }
        boolean unknown = false;
        for (int chunkX = x0 >> 4; chunkX <= x0 + size - 1 >> 4; chunkX++) {
            for (int chunkZ = z0 >> 4; chunkZ <= z0 + size - 1 >> 4; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    unknown = true;
                } else if (solid(chunk, Math.max(x0, chunkX << 4), y0, Math.max(z0, chunkZ << 4),
                        Math.min(x0 + size, chunkX + 1 << 4), y0 + size, Math.min(z0 + size, chunkZ + 1 << 4))) {
                    return SOLID;
                }
            }
        }
        return unknown ? UNKNOWN : FREE;
    }

    /** For {@code /shipai}: how many other vehicles are obstacles, and how many of them overlap this one. */
    String describe() {
        return ships.size() + " other vehicles near, " + overlapping + " overlapping this one";
    }

    /** Whether another vehicle is in this cube. */
    boolean shipAt(int x, int y, int z, int size) {
        for (BoundingBox3dc ship : ships) {
            if (ship.maxX() > x && ship.minX() < x + size && ship.maxY() > y && ship.minY() < y + size
                    && ship.maxZ() > z && ship.minZ() < z + size) {
                return true;
            }
        }
        return false;
    }

    private static boolean solid(LevelChunk chunk, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int y = y0; y < y1; ) {
            int sectionY = SectionPos.blockToSectionCoord(y);
            int end = Math.min(y1, sectionY + 1 << 4);
            int index = chunk.getSectionIndexFromSectionY(sectionY);
            if (index >= 0 && index < chunk.getSectionsCount()) {
                LevelChunkSection section = chunk.getSection(index);
                if (!section.hasOnlyAir()) {
                    for (int by = y; by < end; by++) {
                        for (int x = x0; x < x1; x++) {
                            for (int z = z0; z < z1; z++) {
                                BlockState state = section.getBlockState(x & 15, by & 15, z & 15);
                                if (state.blocksMotion() || !state.getFluidState().isEmpty()) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            y = end;
        }
        return false;
    }
}
