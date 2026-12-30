package com.reetro.lostinthesky.compat;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.world.SkyWorld;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Puts the islands into far terrain made without them (a generator that draws the distance from the world's noise,
 * where islands, being a feature, never appear; any generator, as Distant Horizons takes the data in): each column of a section gets the island's solid runs over it, from
 * the island maths, in place of the air there. Columns that already have something solid where the island is (made from
 * real chunks) are left as they are. Through Distant Horizons' public API only.
 */
public final class IslandLodColumns {
    private static final int SKY = 15;
    /** Solid ground this far under the island's underside, or anywhere up to its top, means it's there already. */
    private static final int ALREADY_BELOW = 8;
    private static final Map<BlockState, IDhApiBlockStateWrapper> BLOCKS = new ConcurrentHashMap<>();
    private static final Map<Holder<Biome>, IDhApiBiomeWrapper> BIOMES = new ConcurrentHashMap<>();
    private static volatile boolean warned;

    private IslandLodColumns() {
    }

    /**
     * @param minX,minZ the block the section's first column starts at
     * @param spacing   blocks per column
     * @param minY      the height the source's own heights count from (its data counts up from the bottom of the world
     *                  when read and written straight, not in world heights)
     */
    public static void add(IDhApiFullDataSource source, int minX, int minZ, int spacing, int minY, IDhApiLevelWrapper level) {
        SkyWorld sky = SkyWorld.get();
        if (sky == null || DhApi.Delayed.wrapperFactory == null) {
            return;
        }
        int width = source.getWidthInDataColumns();
        for (int i = 0; i < width; i++) {
            for (int j = 0; j < width; j++) {
                // Each column on its own: one it won't take leaves the rest as they would be.
                try {
                    int x = minX + i * spacing + spacing / 2;
                    int z = minZ + j * spacing + spacing / 2;
                    List<SkyWorld.Span> spans = sky.islandSpansAt(x, z);
                    if (spans.isEmpty()) {
                        continue;
                    }
                    if (minY != 0) {
                        List<SkyWorld.Span> shifted = new ArrayList<>(spans.size());
                        for (SkyWorld.Span span : spans) {
                            shifted.add(new SkyWorld.Span(span.bottom() - minY, span.top() - minY, span.state(), span.biome(), span.mirrored()));
                        }
                        spans = shifted;
                    }
                    List<DhApiTerrainDataPoint> column = source.getApiDataPointColumn(i, j);
                    List<DhApiTerrainDataPoint> merged = merge(column, spans, level);
                    if (merged != null) {
                        source.setApiDataPointColumn(i, j, merged);
                    }
                } catch (RuntimeException e) {
                    if (!warned) {
                        warned = true;
                        LostInTheSky.LOGGER.warn("[Lost in the Sky] can't add sky islands to a column of Distant Horizons' far terrain: {}", e.toString());
                    }
                }
            }
        }
    }

    /**
     * The column with the island's runs put in (over whatever is at those heights), or null to leave it as it is: when
     * it already has the island (solid over most of where the island is, as data from real chunks does). Not for a
     * few solid points there: a coarse column from a generator without the islands still has the trees and buildings
     * that stand on them.
     */
    private static List<DhApiTerrainDataPoint> merge(List<DhApiTerrainDataPoint> column, List<SkyWorld.Span> spans,
                                                     IDhApiLevelWrapper level) {
        if (column == null || column.isEmpty()) {
            return null;
        }
        int islandBlocks = 0;
        int envelopeTop = Integer.MIN_VALUE;
        int envelopeBottom = Integer.MAX_VALUE;
        for (SkyWorld.Span span : spans) {
            islandBlocks += span.top() - span.bottom();
            envelopeTop = Math.max(envelopeTop, span.top());
            envelopeBottom = Math.min(envelopeBottom, span.bottom());
        }
        // Any solid ground (trees and plants not counted) from a little under the island's underside up to its top
        // means the island is there already: coarser far terrain is made from finer that has it, from a column a
        // little off this one's middle, where the island may be only a thin edge or a little higher or lower.
        // Things a generator without the islands still puts there (trees, buildings) stand above the island's top.
        if (islandBlocks <= 0) {
            return null;
        }
        for (DhApiTerrainDataPoint point : column) {
            if (!plant(point) && !point.blockStateWrapper.isLiquid()
                    && point.topYBlockPos > envelopeBottom - ALREADY_BELOW && point.bottomYBlockPos < envelopeTop) {
                return null;
            }
        }
        List<DhApiTerrainDataPoint> points = new ArrayList<>(column);
        points.sort((a, b) -> Integer.compare(b.topYBlockPos, a.topYBlockPos));
        List<Piece> pieces = pieces(spans, points, level);
        int highest = points.get(0).topYBlockPos;
        IDhApiBiomeWrapper topBiome = points.get(0).biomeWrapper;
        // Air up to the highest piece if the column stops short of it (no gaps are allowed).
        int piecesTop = pieces.get(0).top();
        if (piecesTop > highest) {
            points.add(0, DhApiTerrainDataPoint.create((byte) 0, 0, SKY, highest, piecesTop,
                    DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper(), topBiome));
        }
        List<DhApiTerrainDataPoint> out = new ArrayList<>();
        for (DhApiTerrainDataPoint point : points) {
            // Split it around every piece inside it, top down; what's outside the pieces stays as it was.
            int cursor = point.topYBlockPos;
            for (Piece piece : pieces) {
                int top = Math.min(piece.top(), point.topYBlockPos);
                int bottom = Math.max(piece.bottom(), point.bottomYBlockPos);
                if (top <= bottom) {
                    continue;
                }
                if (cursor > top) {
                    out.add(DhApiTerrainDataPoint.create((byte) 0, point.blockLightLevel, point.skyLightLevel, top, cursor,
                            point.blockStateWrapper, point.biomeWrapper));
                }
                IDhApiBiomeWrapper biome = piece.biome() == null ? point.biomeWrapper : piece.biome();
                out.add(DhApiTerrainDataPoint.create((byte) 0, 0, SKY, bottom, top, piece.block(), biome));
                cursor = bottom;
            }
            if (cursor > point.bottomYBlockPos) {
                out.add(DhApiTerrainDataPoint.create((byte) 0, point.blockLightLevel, point.skyLightLevel, point.bottomYBlockPos,
                        cursor, point.blockStateWrapper, point.biomeWrapper));
            }
        }
        return out;
    }

    /** What goes in a column, top down, never overlapping: island blocks, and copied ground and plants. */
    private record Piece(int bottom, int top, IDhApiBlockStateWrapper block, IDhApiBiomeWrapper biome) {
    }

    /** The ground's top blocks copied onto a mirrored island, as it's built. */
    private static final int MIRROR_DEPTH = 5;
    /** Plants and trees on the ground are copied up from at most this far above it, and never stand higher. */
    private static final int PLANTS_HIGH = 48;
    /**
     * The ground is at least this far under the island: anything nearer is another column's island in coarser data,
     * not the ground.
     */
    private static final int GROUND_GAP = 32;

    /**
     * The pieces for a column: the island's runs; for a mirrored island its surface takes the ground's top blocks and
     * the ground's trees and plants stand on it (both read from the column itself, under the island), as when it's
     * built; over water or ice it keeps its own blocks.
     */
    private static List<Piece> pieces(List<SkyWorld.Span> spans, List<DhApiTerrainDataPoint> points, IDhApiLevelWrapper level) {
        List<Piece> pieces = new ArrayList<>();
        for (SkyWorld.Span span : spans) {
            pieces.add(new Piece(span.bottom(), span.top(), block(span.state(), level),
                    span.biome() == null ? null : biome(span.biome(), level)));
        }
        SkyWorld.Span surface = spans.get(0);
        if (!surface.mirrored()) {
            return pieces;
        }
        int islandBottom = spans.get(spans.size() - 1).bottom();
        // The ground under the island: its first solid point that isn't a tree or a plant.
        int groundIndex = -1;
        for (int k = 0; k < points.size(); k++) {
            DhApiTerrainDataPoint point = points.get(k);
            if (point.topYBlockPos > islandBottom - GROUND_GAP || plant(point)) {
                continue;
            }
            groundIndex = k;
            break;
        }
        if (groundIndex < 0) {
            return pieces;
        }
        DhApiTerrainDataPoint ground = points.get(groundIndex);
        String groundName = name(ground);
        if (ground.blockStateWrapper.isLiquid() || groundName.contains("ice")) {
            return pieces;
        }
        // The whole island has one biome, as when it's built (the ground's at its centre), whatever is under each column.
        IDhApiBiomeWrapper islandBiome = surface.biome() == null ? null : biome(surface.biome(), level);
        int groundTop = ground.topYBlockPos;
        int surfaceTop = surface.top();
        int shift = surfaceTop - groundTop;
        // The island's top blocks, down to MIRROR_DEPTH, from the ground's.
        List<Piece> profile = new ArrayList<>();
        int depth = 0;
        for (int k = groundIndex; k < points.size() && depth < MIRROR_DEPTH; k++) {
            DhApiTerrainDataPoint point = points.get(k);
            if (point.blockStateWrapper.isAir() || point.blockStateWrapper.isLiquid()) {
                break;
            }
            int thick = Math.min(point.topYBlockPos - point.bottomYBlockPos, MIRROR_DEPTH - depth);
            int top = surfaceTop - depth;
            profile.add(new Piece(top - thick, top, point.blockStateWrapper, islandBiome == null ? point.biomeWrapper : islandBiome));
            depth += thick;
        }
        // The ground's trees and plants, up from it onto the island: only where the ground is the island's own biome
        // (the island grows that biome's plants all over; another biome's under its edge never grow on it).
        List<Piece> plants = new ArrayList<>();
        boolean sameBiome = islandBiome == null || sameBiome(ground.biomeWrapper, islandBiome);
        for (int k = groundIndex - 1; sameBiome && k >= 0; k--) {
            DhApiTerrainDataPoint point = points.get(k);
            if (point.bottomYBlockPos >= groundTop + PLANTS_HIGH || point.topYBlockPos > islandBottom - GROUND_GAP) {
                break;
            }
            // Only trees and plants, as the island grows its ground's vegetation; never buildings or other solid things.
            if (!point.blockStateWrapper.isAir() && !point.blockStateWrapper.isLiquid() && plant(point)) {
                int top = Math.min(point.topYBlockPos, groundTop + PLANTS_HIGH) + shift;
                int bottom = point.bottomYBlockPos + shift;
                if (top > bottom) {
                    plants.add(new Piece(bottom, top, point.blockStateWrapper, islandBiome == null ? point.biomeWrapper : islandBiome));
                }
            }
        }
        // Put together, top down: plants above the surface, the profile, then the rest of the island under it.
        List<Piece> out = new ArrayList<>();
        for (int k = plants.size() - 1; k >= 0; k--) {
            out.add(plants.get(k));
        }
        out.sort((a, b) -> Integer.compare(b.top(), a.top()));
        out.addAll(profile);
        int profileBottom = surfaceTop - depth;
        for (Piece piece : pieces) {
            int top = Math.min(piece.top(), profileBottom);
            if (top > piece.bottom()) {
                out.add(new Piece(piece.bottom(), top, piece.block(), piece.biome()));
            }
        }
        return out;
    }

    private static boolean sameBiome(IDhApiBiomeWrapper a, IDhApiBiomeWrapper b) {
        if (a == null || b == null) {
            return false;
        }
        if (a == b) {
            return true;
        }
        String one = a.getSerialString();
        return one != null && one.equals(b.getSerialString());
    }

    /** A tree or a plant (or snow lying on the ground): not the ground itself. */
    private static boolean plant(DhApiTerrainDataPoint point) {
        if (point.blockStateWrapper == null || point.blockStateWrapper.isAir()) {
            return true;
        }
        if (point.blockStateWrapper.isLiquid()) {
            return false;
        }
        String name = name(point);
        return !point.blockStateWrapper.isSolid() || name.contains("leaves") || name.contains("_log") || name.contains("_wood")
                || name.contains("stem") || name.contains("hyphae") || name.contains("mushroom_block") || name.equals("minecraft:snow") || name.startsWith("minecraft:snow_state")
                || name.contains("bamboo") || name.contains("cactus") || name.contains("vine");
    }

    private static String name(DhApiTerrainDataPoint point) {
        String name = point.blockStateWrapper == null ? null : point.blockStateWrapper.getSerialString();
        return name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
    }

    private static IDhApiBlockStateWrapper block(BlockState state, IDhApiLevelWrapper level) {
        return BLOCKS.computeIfAbsent(state, s -> DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[] {s}, level));
    }

    private static IDhApiBiomeWrapper biome(Holder<Biome> biome, IDhApiLevelWrapper level) {
        return BIOMES.computeIfAbsent(biome, b -> DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[] {b}, level));
    }
}
