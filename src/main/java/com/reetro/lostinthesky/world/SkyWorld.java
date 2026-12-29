package com.reetro.lostinthesky.world;

import com.mojang.datafixers.util.Pair;
import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.data.SkyBiome;
import com.reetro.lostinthesky.data.SkyCaveBiome;
import com.reetro.lostinthesky.data.SkyEncounter;
import com.reetro.lostinthesky.data.SkyLayer;
import com.reetro.lostinthesky.data.SkyOre;
import com.reetro.lostinthesky.data.SkyRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Everything the sky needs for one running server: the compiled layers/biomes/encounters and a
 * cache of resolved islands. Built lazily from the datapack registries the first time worldgen
 * asks, and thrown away when the server stops.
 *
 * <p>The biome mixin, the island feature and the sky_jigsaw structure all ask this class, so they
 * always agree on where every island is.
 */
public final class SkyWorld {
    /** Dimensions shorter than this never get sky islands (only the raised overworld is this tall). */
    public static final int MIN_SKY_WORLD_HEIGHT = 1024;
    /** Island biomes reach this far above an island's top, so the air just above it uses the island's sky/fog. */
    private static final int BIOME_ABOVE = 12;
    private static final int BIOME_BELOW = 4;
    /**
     * Cave biomes start this many blocks under an island's surface (at the middle of a 4x4x4 biome
     * cell), so the surface blocks and the air above keep the sky biome.
     */
    private static final int CAVE_BIOME_DEPTH = 4;
    private static final int CACHE_LIMIT = 250_000;
    private static final int CAVE_CACHE_LIMIT = 4_096;

    private static volatile SkyWorld instance;

    private final MinecraftServer server;
    private final long seed;
    private final List<CompiledLayer> layers;
    private final Map<Long, Optional<Island>> islandCache = new ConcurrentHashMap<>();
    private final Map<Long, Optional<Placed>> placedCache = new ConcurrentHashMap<>();
    private final Map<Long, IslandMath.Caves> caveCache = new ConcurrentHashMap<>();
    private volatile boolean warnedNoOverworld;

    // ------------------------------------------------------------------ lifecycle

    /** The sky for the running server, or null when no server is running. */
    @Nullable
    public static SkyWorld get() {
        SkyWorld sky = instance;
        if (sky != null) {
            return sky;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return null;
        }
        synchronized (SkyWorld.class) {
            if (instance == null || instance.server != server) {
                instance = compile(server);
            }
            return instance;
        }
    }

    public static void reset() {
        instance = null;
    }

    private SkyWorld(MinecraftServer server, long seed, List<CompiledLayer> layers) {
        this.server = server;
        this.seed = seed;
        this.layers = layers;
    }

    private static SkyWorld compile(MinecraftServer server) {
        RegistryAccess access = server.registryAccess();
        Registry<SkyLayer> layerRegistry = access.registryOrThrow(SkyRegistries.SKY_LAYER);
        Registry<SkyBiome> biomeRegistry = access.registryOrThrow(SkyRegistries.SKY_BIOME);
        Registry<SkyEncounter> encounterRegistry = access.registryOrThrow(SkyRegistries.SKY_ENCOUNTER);
        Registry<Biome> biomes = access.registryOrThrow(Registries.BIOME);
        Registry<ConfiguredFeature<?, ?>> features = access.registryOrThrow(Registries.CONFIGURED_FEATURE);
        Registry<PlacedFeature> placedFeatures = access.registryOrThrow(Registries.PLACED_FEATURE);

        List<CompiledLayer> layers = new ArrayList<>();
        for (Map.Entry<ResourceKey<SkyLayer>, SkyLayer> entry : layerRegistry.entrySet()) {
            ResourceLocation id = entry.getKey().location();
            layers.add(new CompiledLayer(layers.size(), id, entry.getValue(), IslandMath.salt(id.toString())));
        }
        // Lowest layer first, so lookups and logs read bottom-up.
        layers.sort(Comparator.comparingInt(l -> l.def.offset()));
        for (int i = 0; i < layers.size(); i++) {
            layers.set(i, layers.get(i).withIndex(i));
        }

        for (Map.Entry<ResourceKey<SkyBiome>, SkyBiome> entry : biomeRegistry.entrySet()) {
            SkyBiome def = entry.getValue();
            CompiledLayer layer = find(layers, def.layer());
            if (layer == null) {
                LostInTheSky.LOGGER.warn("Sky biome {} names unknown layer {}", entry.getKey().location(), def.layer());
                continue;
            }
            Optional<Holder.Reference<Biome>> biome = biomes.getHolder(def.biome());
            if (biome.isEmpty()) {
                LostInTheSky.LOGGER.warn("Sky biome {} uses unknown biome {}", entry.getKey().location(), def.biome().location());
                continue;
            }
            List<CompiledDecoration> decorations = new ArrayList<>();
            for (SkyBiome.Decoration decoration : def.decorations()) {
                Optional<Holder.Reference<ConfiguredFeature<?, ?>>> feature = features.getHolder(decoration.feature());
                if (feature.isPresent()) {
                    decorations.add(new CompiledDecoration(feature.get(), decoration.tries(), decoration.chance()));
                } else {
                    LostInTheSky.LOGGER.warn("Sky biome {} uses unknown feature {}", entry.getKey().location(), decoration.feature().location());
                }
            }
            layer.biomes.add(new CompiledBiome(entry.getKey().location(), def, biome.get(), decorations));
        }

        for (Map.Entry<ResourceKey<SkyEncounter>, SkyEncounter> entry : encounterRegistry.entrySet()) {
            SkyEncounter def = entry.getValue();
            CompiledLayer layer = find(layers, def.layer());
            if (layer == null) {
                LostInTheSky.LOGGER.warn("Sky encounter {} names unknown layer {}", entry.getKey().location(), def.layer());
                continue;
            }
            layer.encounters.add(new CompiledEncounter(entry.getKey().location(), def));
        }
        for (Map.Entry<ResourceKey<SkyOre>, SkyOre> entry : access.registryOrThrow(SkyRegistries.SKY_ORE).entrySet()) {
            SkyOre def = entry.getValue();
            CompiledLayer layer = find(layers, def.layer());
            if (layer == null) {
                LostInTheSky.LOGGER.warn("Sky ore {} names unknown layer {}", entry.getKey().location(), def.layer());
                continue;
            }
            Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(def.block());
            if (block.isEmpty()) {
                LostInTheSky.LOGGER.debug("Sky ore {}: block {} not installed, skipped", entry.getKey().location(), def.block());
                continue;
            }
            layer.ores.add(new CompiledOre(entry.getKey().location(), def, block.get().defaultBlockState()));
        }

        for (Map.Entry<ResourceKey<SkyCaveBiome>, SkyCaveBiome> entry : access.registryOrThrow(SkyRegistries.SKY_CAVE_BIOME).entrySet()) {
            SkyCaveBiome def = entry.getValue();
            CompiledLayer layer = find(layers, def.layer());
            if (layer == null) {
                LostInTheSky.LOGGER.warn("Sky cave biome {} names unknown layer {}", entry.getKey().location(), def.layer());
                continue;
            }
            Optional<Holder.Reference<Biome>> biome = biomes.getHolder(def.biome());
            if (biome.isEmpty()) {
                LostInTheSky.LOGGER.warn("Sky cave biome {} uses unknown biome {}", entry.getKey().location(), def.biome().location());
                continue;
            }
            List<CompiledCaveDecoration> decorations = new ArrayList<>();
            for (SkyCaveBiome.Decoration decoration : def.decorations()) {
                Optional<? extends Holder<ConfiguredFeature<?, ?>>> feature = decoration.feature().isPresent()
                        ? features.getHolder(decoration.feature().get())
                        : decoration.placedFeature().flatMap(placedFeatures::getHolder).map(placed -> placed.value().feature());
                if (feature.isPresent()) {
                    decorations.add(new CompiledCaveDecoration(feature.get(), decoration.placement(), decoration.tries(), decoration.chance()));
                } else {
                    LostInTheSky.LOGGER.warn("Sky cave biome {} uses unknown feature {}", entry.getKey().location(), decoration.describe());
                }
            }
            layer.caveBiomes.add(new CompiledCaveBiome(entry.getKey().location(), def, biome.get(), decorations));
        }

        // Registry order isn't guaranteed to be stable between runs, but island contents must be.
        for (CompiledLayer layer : layers) {
            layer.ores.sort(Comparator.comparing(o -> o.id.toString()));
            layer.compileOres();
            layer.biomes.sort(Comparator.comparing(b -> b.id.toString()));
            layer.encounters.sort(Comparator.comparing(e -> e.id.toString()));
            layer.totalWeight = layer.biomes.stream().mapToInt(b -> b.def.weight()).sum();
            layer.caveBiomes.sort(Comparator.comparing(b -> b.id.toString()));
            layer.totalCaveWeight = layer.caveBiomes.stream().mapToInt(b -> b.def.weight()).sum();
            LostInTheSky.LOGGER.info("Sky layer {}: {} biomes, {} cave biomes, {} encounters, {} ores", layer.id,
                    layer.biomes.size(), layer.caveBiomes.size(), layer.encounters.size(), layer.ores.size());
        }

        long seed = server.getWorldData().worldGenOptions().seed();
        return new SkyWorld(server, seed, List.copyOf(layers));
    }

    @Nullable
    private static CompiledLayer find(List<CompiledLayer> layers, ResourceLocation id) {
        for (CompiledLayer layer : layers) {
            if (layer.id.equals(id)) {
                return layer;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ queries

    public List<CompiledLayer> layers() {
        return layers;
    }

    @Nullable
    public CompiledLayer layer(ResourceLocation id) {
        return find(layers, id);
    }

    /**
     * Biome for a block position inside a sky island, or null to keep the normal biome. A cave
     * island's interior (more than {@link #CAVE_BIOME_DEPTH} blocks under its surface) gets its cave
     * biome; the rest of the island and the air just around it get its sky biome.
     */
    @Nullable
    public Holder<Biome> skyBiomeAt(int x, int y, int z) {
        for (CompiledLayer layer : layers) {
            if ((layer.biomes.isEmpty() && layer.caveBiomes.isEmpty()) || y < layer.minPossibleY() || y > layer.maxPossibleY()) {
                continue;
            }
            int cs = layer.def.cellSize();
            int cellX = Math.floorDiv(x, cs);
            int cellZ = Math.floorDiv(z, cs);
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    Island island = island(layer, cellX + ox, cellZ + oz);
                    Holder<Biome> surfaceBiome = island == null ? null : island.surfaceBiome();
                    if (island == null || (surfaceBiome == null && island.caveBiome == null)) {
                        continue;
                    }
                    IslandMath.Column column = IslandMath.column(island.plan, island.centerY, x, z);
                    if (column == null || y < column.bottom - BIOME_BELOW || y > column.top + BIOME_ABOVE) {
                        continue;
                    }
                    if (island.caveBiome != null && y >= column.bottom && y <= column.top - CAVE_BIOME_DEPTH) {
                        int surface = column.surface();
                        if (surface != Integer.MIN_VALUE && y <= surface - CAVE_BIOME_DEPTH) {
                            return island.caveBiome.holder;
                        }
                    }
                    if (surfaceBiome != null) {
                        return surfaceBiome;
                    }
                }
            }
        }
        return null;
    }

    /** The island's caves (built on first use, then cached), or null if it has none. */
    @Nullable
    public IslandMath.Caves caves(Island island) {
        if (!IslandMath.hasCaves(island.plan, island.layer.def.caveChance())) {
            return null;
        }
        long key = islandKey(island.layer, island.plan.cellX(), island.plan.cellZ());
        IslandMath.Caves caves = caveCache.get(key);
        if (caves == null) {
            if (caveCache.size() > CAVE_CACHE_LIMIT) {
                caveCache.clear();
            }
            caves = IslandMath.Caves.build(island.plan, island.centerY);
            caveCache.put(key, caves);
        }
        return caves;
    }

    /** Calls {@code action} for every island in {@code layer} that could cross block column x/z's cell neighbourhood. */
    public void forEachIslandNear(CompiledLayer layer, int x, int z, int extraCells, Consumer<Island> action) {
        int cs = layer.def.cellSize();
        int cellX = Math.floorDiv(x, cs);
        int cellZ = Math.floorDiv(z, cs);
        int r = 1 + extraCells;
        for (int ox = -r; ox <= r; ox++) {
            for (int oz = -r; oz <= r; oz++) {
                Island island = island(layer, cellX + ox, cellZ + oz);
                if (island != null) {
                    action.accept(island);
                }
            }
        }
    }

    /**
     * Nearest island (by horizontal distance to its centre) whose sky biome matches, within
     * {@code radius} blocks, for {@code /locate biome}. Searches each layer's cell grid in growing
     * rings and stops once no closer island is possible.
     *
     * @return the island centre on its surface and its biome, or null if none is in range
     */
    @Nullable
    public Pair<BlockPos, Holder<Biome>> findClosestIsland(Predicate<Holder<Biome>> biomes, BlockPos from, int radius) {
        Island best = null;
        double bestDist = radius;
        for (CompiledLayer layer : layers) {
            if (!layer.def.mirrorGroundBiome()
                    && layer.biomes.stream().noneMatch(b -> biomes.test(b.holder))
                    && layer.caveBiomes.stream().noneMatch(b -> biomes.test(b.holder))) {
                continue;
            }
            int cs = layer.def.cellSize();
            int cellX = Math.floorDiv(from.getX(), cs);
            int cellZ = Math.floorDiv(from.getZ(), cs);
            int maxRing = radius / cs + 2;
            for (int ring = 0; ring <= maxRing; ring++) {
                // Anything in this ring or further is at least (ring - 1) cells away.
                if ((ring - 1) * (double) cs > bestDist) {
                    break;
                }
                for (int ox = -ring; ox <= ring; ox++) {
                    for (int oz = -ring; oz <= ring; oz++) {
                        if (Math.max(Math.abs(ox), Math.abs(oz)) != ring) {
                            continue;
                        }
                        Island island = island(layer, cellX + ox, cellZ + oz);
                        if (island == null || matchingBiome(island, biomes) == null) {
                            continue;
                        }
                        double dist = Math.hypot(island.plan.centerX() - from.getX(), island.plan.centerZ() - from.getZ());
                        if (dist < bestDist) {
                            bestDist = dist;
                            best = island;
                        }
                    }
                }
            }
        }
        if (best == null) {
            return null;
        }
        Holder<Biome> found = matchingBiome(best, biomes);
        int y;
        if (found == best.surfaceBiome()) {
            Integer top = surfaceAt(best.layer, best.plan.centerX(), best.plan.centerZ());
            y = top == null ? best.centerY : top + 1;
        } else {
            // A cave biome: point inside the island, where the caves are.
            y = best.centerY - best.plan.depth() / 4;
        }
        return Pair.of(new BlockPos(best.plan.centerX(), y, best.plan.centerZ()), found);
    }

    /** The island's sky biome or cave biome that matches, or null. */
    @Nullable
    private static Holder<Biome> matchingBiome(Island island, Predicate<Holder<Biome>> biomes) {
        Holder<Biome> surface = island.surfaceBiome();
        if (surface != null && biomes.test(surface)) {
            return surface;
        }
        if (island.caveBiome != null && biomes.test(island.caveBiome.holder)) {
            return island.caveBiome.holder;
        }
        return null;
    }

    /** Top block Y of the island in {@code layer} at x/z, or null if there is no island there. */
    @Nullable
    public Integer surfaceAt(CompiledLayer layer, int x, int z) {
        Integer best = null;
        int cs = layer.def.cellSize();
        int cellX = Math.floorDiv(x, cs);
        int cellZ = Math.floorDiv(z, cs);
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                Island island = island(layer, cellX + ox, cellZ + oz);
                if (island == null) {
                    continue;
                }
                IslandMath.Column column = IslandMath.column(island.plan, island.centerY, x, z);
                int top = column == null ? Integer.MIN_VALUE : column.surface();
                if (top != Integer.MIN_VALUE) {
                    best = best == null ? top : Math.max(best, top);
                }
            }
        }
        return best;
    }

    /**
     * Lowest underside Y of any island (in any layer) over block column x/z, or null if the column
     * is open sky. Used to keep player spawns on the ground below the islands.
     */
    @Nullable
    public Integer lowestIslandBottomAt(int x, int z) {
        int[] column = new int[2];
        Integer lowest = null;
        for (CompiledLayer layer : layers) {
            int cs = layer.def.cellSize();
            int cellX = Math.floorDiv(x, cs);
            int cellZ = Math.floorDiv(z, cs);
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    Island island = island(layer, cellX + ox, cellZ + oz);
                    if (island != null && IslandMath.column(island.plan, island.centerY, x, z, column)) {
                        lowest = lowest == null ? column[1] : Math.min(lowest, column[1]);
                    }
                }
            }
        }
        return lowest;
    }

    /**
     * A solid run of an island over a column: blocks {@code bottom} up to (not including) {@code top}, all one block.
     * {@code mirrored}: the island copies the ground under it on its surface (a {@code mirror_ground_biome} layer, not
     * over water), so its own blocks here are only what's under that.
     */
    public record Span(int bottom, int top, BlockState state, @Nullable Holder<Biome> biome, boolean mirrored) {
    }

    /**
     * The solid runs of whatever island is over block column x/z, from the top down, with the blocks the island is
     * made of (its sky biome's top, filler and core; caves and decorations left out): what it looks like from afar.
     * Empty if there's no island there.
     */
    public List<Span> islandSpansAt(int x, int z) {
        List<Span> out = new ArrayList<>();
        for (CompiledLayer layer : layers) {
            int cs = layer.def.cellSize();
            int cellX = Math.floorDiv(x, cs);
            int cellZ = Math.floorDiv(z, cs);
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    Island island = island(layer, cellX + ox, cellZ + oz);
                    if (island == null) {
                        continue;
                    }
                    IslandMath.Column column = IslandMath.column(island.plan, island.centerY, x, z);
                    if (column == null) {
                        continue;
                    }
                    addSpans(island, column, out);
                }
            }
        }
        out.sort((a, b) -> Integer.compare(b.top(), a.top()));
        return out;
    }

    private static void addSpans(Island island, IslandMath.Column column, List<Span> out) {
        SkyBiome def = island.biome == null ? null : island.biome.def();
        BlockState top = def == null ? net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState() : def.top();
        BlockState filler = def == null ? net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState() : def.filler();
        BlockState core = def == null ? net.minecraft.world.level.block.Blocks.STONE.defaultBlockState() : def.core();
        int fillerDepth = def == null ? 3 : def.fillerDepth();
        Holder<Biome> biome = island.surfaceBiome();
        boolean mirrored = island.groundBiome != null;
        boolean first = true;
        int y = column.top;
        while (y >= column.bottom) {
            if (!column.solid(y)) {
                y--;
                continue;
            }
            int runTop = y;
            while (y >= column.bottom && column.solid(y)) {
                y--;
            }
            int runBottom = y + 1;
            if (first) {
                // The surface: its top block, then filler, then core (as it's built, with rock under the surface).
                first = false;
                int fillerBottom = Math.max(runBottom, runTop - fillerDepth);
                out.add(new Span(runTop, runTop + 1, top, biome, mirrored));
                if (runTop > fillerBottom) {
                    out.add(new Span(fillerBottom, runTop, filler, biome, mirrored));
                }
                if (fillerBottom > runBottom) {
                    out.add(new Span(runBottom, fillerBottom, core, biome, mirrored));
                }
            } else {
                out.add(new Span(runBottom, runTop + 1, core, biome, mirrored));
            }
        }
    }

    /** The island in one cell of a layer, or null. Results are cached. */
    @Nullable
    public Island island(CompiledLayer layer, int cellX, int cellZ) {
        long key = islandKey(layer, cellX, cellZ);
        Optional<Island> cached = islandCache.get(key);
        if (cached != null) {
            return cached.orElse(null);
        }
        if (islandCache.size() > CACHE_LIMIT) {
            islandCache.clear();
            placedCache.clear();
        }
        Optional<Island> resolved = Optional.ofNullable(resolve(layer, cellX, cellZ));
        islandCache.put(key, resolved);
        return resolved.orElse(null);
    }

    private static long islandKey(CompiledLayer layer, int cellX, int cellZ) {
        return ((long) layer.index << 58) ^ (((long) cellX & 0x1FFFFFFFL) << 29) ^ ((long) cellZ & 0x1FFFFFFFL);
    }

    /** Where a cell's island ended up before the check against its own layer (see {@link #placed}). */
    private record Placed(IslandMath.Plan plan, int base, int centerY) {
    }

    @Nullable
    private Island resolve(CompiledLayer layer, int cellX, int cellZ) {
        Placed placed = placed(layer, cellX, cellZ);
        if (placed == null || overlapsEarlierNeighbour(layer, placed.plan)) {
            return null;
        }
        IslandMath.Plan plan = placed.plan;
        int base = placed.base;
        int centerY = placed.centerY;

        CompiledBiome biome = null;
        if (layer.totalWeight > 0) {
            int roll = (int) Math.floor(plan.biomeRoll() * layer.totalWeight);
            for (CompiledBiome candidate : layer.biomes) {
                roll -= candidate.def.weight();
                if (roll < 0) {
                    biome = candidate;
                    break;
                }
            }
        }

        Holder<Biome> groundBiome = null;
        if (layer.def.mirrorGroundBiome()) {
            int ground = layer.def.anchor() == SkyLayer.Anchor.SURFACE ? base : terrainHeight(plan.centerX(), plan.centerZ());
            groundBiome = groundBiome(plan.centerX(), ground - 1, plan.centerZ());
        }

        CompiledCaveBiome caveBiome = null;
        if (layer.totalCaveWeight > 0 && IslandMath.hasCaves(plan, layer.def.caveChance())) {
            int roll = (int) Math.floor(IslandMath.unit(IslandMath.mix(plan.seed() + 2000L)) * layer.totalCaveWeight);
            for (CompiledCaveBiome candidate : layer.caveBiomes) {
                roll -= candidate.def.weight();
                if (roll < 0) {
                    caveBiome = candidate;
                    break;
                }
            }
        }

        CompiledEncounter encounter = null;
        for (int i = 0; i < layer.encounters.size(); i++) {
            CompiledEncounter candidate = layer.encounters.get(i);
            List<ResourceLocation> allowed = candidate.def.skyBiomes();
            if (!allowed.isEmpty() && (biome == null || !allowed.contains(biome.id))) {
                continue;
            }
            double roll = IslandMath.unit(IslandMath.mix(plan.seed() + 1000L + i));
            if (roll < candidate.def.chance()) {
                encounter = candidate;
                break;
            }
        }
        return new Island(layer, plan, centerY, biome, groundBiome, caveBiome, encounter);
    }

    /**
     * Step one of placing a cell's island: no island is ever over or under another. The island
     * tries its own spot, then up to {@link IslandMath#PLACE_ATTEMPTS} - 1 others in its cell, each a
     * bit smaller ({@link IslandMath#moved}), and keeps the first whose footprint overlaps no island
     * in any lower layer and whose height is under the layer's {@code max_y}. Null if none fits.
     * Only lower layers, so the recursion through {@link #island} ends at the bottom layer.
     * Cached like islands.
     */
    @Nullable
    private Placed placed(CompiledLayer layer, int cellX, int cellZ) {
        long key = islandKey(layer, cellX, cellZ);
        Optional<Placed> cached = placedCache.get(key);
        if (cached != null) {
            return cached.orElse(null);
        }
        Placed result = null;
        IslandMath.Plan first = IslandMath.plan(seed, layer.salt, cellX, cellZ, layer.shape);
        if (first != null) {
            for (int attempt = 0; attempt < IslandMath.PLACE_ATTEMPTS && result == null; attempt++) {
                IslandMath.Plan plan = IslandMath.moved(first, attempt, layer.def.cellSize());
                if (overlapsLowerLayers(layer, plan)) {
                    continue;
                }
                int base = switch (layer.def.anchor()) {
                    case SURFACE -> terrainHeight(plan.centerX(), plan.centerZ());
                    case SEA_LEVEL -> seaLevel();
                };
                int centerY = base + layer.def.offset() + plan.yJitterOffset();
                if (centerY <= layer.def.maxY()) {
                    result = new Placed(plan, base, centerY);
                }
            }
        }
        placedCache.put(key, Optional.ofNullable(result));
        return result;
    }

    /** True if the island's footprint overlaps any island in any lower layer. */
    private boolean overlapsLowerLayers(CompiledLayer layer, IslandMath.Plan plan) {
        for (int i = 0; i < layer.index; i++) {
            CompiledLayer lower = layers.get(i);
            int cs = lower.def.cellSize();
            int lowerMaxR = Math.min(lower.shape.maxRadius(), lower.shape.safeMaxRadius());
            int range = (int) Math.ceil(IslandMath.reach(plan) + lowerMaxR * (1.0 + IslandMath.EDGE_WOBBLE));
            int minCellX = Math.floorDiv(plan.centerX() - range, cs);
            int maxCellX = Math.floorDiv(plan.centerX() + range, cs);
            int minCellZ = Math.floorDiv(plan.centerZ() - range, cs);
            int maxCellZ = Math.floorDiv(plan.centerZ() + range, cs);
            for (int cx = minCellX; cx <= maxCellX; cx++) {
                for (int cz = minCellZ; cz <= maxCellZ; cz++) {
                    Island other = island(lower, cx, cz);
                    if (other != null && IslandMath.overlaps(plan, other.plan)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Step two: within one layer, an island whose footprint overlaps the placed island of an earlier
     * cell (west first, then north) is dropped. Compared with the neighbour's {@link #placed} spot,
     * not its final result, so this never recurses along the layer; that can drop an island whose
     * neighbour was itself dropped, which is rare. Islands reach less than a cell from their centre
     * and centres stay in their own cell, so only the cells two around can touch it.
     */
    private boolean overlapsEarlierNeighbour(CompiledLayer layer, IslandMath.Plan plan) {
        for (int ox = -2; ox <= 0; ox++) {
            for (int oz = -2; oz <= 2; oz++) {
                if (ox == 0 && oz >= 0) {
                    continue;
                }
                Placed other = placed(layer, plan.cellX() + ox, plan.cellZ() + oz);
                if (other != null && IslandMath.overlaps(plan, other.plan)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The overworld generator's surface biome at a block, for {@code mirror_ground_biome} layers, or
     * null over oceans and rivers (an island can't be water) or if the biome is an underground one.
     */
    /** Floating-island biome checks cached per 64x64 block area: Long2Boolean-like, true/false. */
    private final Map<Long, Boolean> floatingNear = new ConcurrentHashMap<>();

    /**
     * True if the overworld's biome source puts a floating-island biome
     * ({@link IslandShadows#FLOATING_ISLAND_BIOMES}, e.g. Terralith's skylands) within about 64 blocks of
     * block column x/z, at island heights. Such islands reach past their own biome (Terralith's edges are
     * plain stone in the ocean biome), so their shadow fix looks for the biome nearby, not in the island.
     * From noise only, cached per 64x64 area; false when the tag is empty (no such mod).
     */
    public boolean floatingIslandBiomeNear(int x, int z) {
        long key = ChunkPos.asLong(x >> 6, z >> 6);
        Boolean cached = floatingNear.get(key);
        if (cached != null) {
            return cached;
        }
        boolean found = false;
        ServerLevel overworld = server.overworld();
        if (overworld != null && overworld.registryAccess().registryOrThrow(Registries.BIOME)
                .getTag(IslandShadows.FLOATING_ISLAND_BIOMES).map(tag -> tag.size() > 0).orElse(false)) {
            BiomeSource source = overworld.getChunkSource().getGenerator().getBiomeSource();
            Climate.Sampler sampler = overworld.getChunkSource().randomState().sampler();
            int baseX = (x >> 6 << 6) + 32;
            int baseZ = (z >> 6 << 6) + 32;
            search:
            for (int dx = -96; dx <= 96; dx += 24) {
                for (int dz = -96; dz <= 96; dz += 24) {
                    for (int y = 96; y <= 320; y += 32) {
                        if (source.getNoiseBiome(QuartPos.fromBlock(baseX + dx), QuartPos.fromBlock(y), QuartPos.fromBlock(baseZ + dz), sampler)
                                .is(IslandShadows.FLOATING_ISLAND_BIOMES)) {
                            found = true;
                            break search;
                        }
                    }
                }
            }
        }
        if (floatingNear.size() > CACHE_LIMIT) {
            floatingNear.clear();
        }
        floatingNear.put(key, found);
        return found;
    }

    @Nullable
    private Holder<Biome> groundBiome(int x, int y, int z) {
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return null;
        }
        ChunkGenerator generator = overworld.getChunkSource().getGenerator();
        RandomState randomState = overworld.getChunkSource().randomState();
        Holder<Biome> biome = generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), randomState.sampler());
        if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER) || biome.is(Tags.Biomes.IS_UNDERGROUND)) {
            return null;
        }
        return biome;
    }

    private int seaLevel() {
        ServerLevel overworld = server.overworld();
        return overworld == null ? 63 : overworld.getChunkSource().getGenerator().getSeaLevel();
    }

    /**
     * Terrain height from the overworld's own generator, so the "surface" anchor follows whatever
     * terrain mod is installed (vanilla, Tectonic, ...). Only uses noise, never loads chunks.
     */
    private int terrainHeight(int x, int z) {
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            if (!warnedNoOverworld) {
                warnedNoOverworld = true;
                LostInTheSky.LOGGER.warn("Overworld not ready while placing sky islands; using sea level");
            }
            return 63;
        }
        ChunkGenerator generator = overworld.getChunkSource().getGenerator();
        RandomState randomState = overworld.getChunkSource().randomState();
        return generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, overworld, randomState);
    }

    // ------------------------------------------------------------------ compiled data

    public static final class CompiledLayer {
        public final int index;
        public final ResourceLocation id;
        public final SkyLayer def;
        public final IslandMath.LayerShape shape;
        final long salt;
        final List<CompiledBiome> biomes;
        final List<CompiledEncounter> encounters;
        final List<CompiledOre> ores;
        final List<CompiledCaveBiome> caveBiomes;
        /** Per ore: chance a 4x4x4 cell holds a vein, and the vein size (see {@link IslandMath#oreAt}). */
        double[] oreCellChance = new double[0];
        int[] oreVeinSize = new int[0];
        int totalWeight;
        int totalCaveWeight;

        CompiledLayer(int index, ResourceLocation id, SkyLayer def, long salt) {
            this(index, id, def, salt, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }

        private CompiledLayer(int index, ResourceLocation id, SkyLayer def, long salt,
                              List<CompiledBiome> biomes, List<CompiledEncounter> encounters, List<CompiledOre> ores,
                              List<CompiledCaveBiome> caveBiomes) {
            this.index = index;
            this.id = id;
            this.def = def;
            this.shape = def.shape();
            this.salt = salt;
            this.biomes = biomes;
            this.encounters = encounters;
            this.ores = ores;
            this.caveBiomes = caveBiomes;
        }

        CompiledLayer withIndex(int newIndex) {
            return new CompiledLayer(newIndex, id, def, salt, biomes, encounters, ores, caveBiomes);
        }

        void compileOres() {
            oreCellChance = new double[ores.size()];
            oreVeinSize = new int[ores.size()];
            for (int i = 0; i < ores.size(); i++) {
                SkyOre def = ores.get(i).def;
                oreVeinSize[i] = def.veinSize();
                // A vein averages veinSize blocks, so this many veins per 64-block cell gives `chance`.
                oreCellChance[i] = def.chance() * 64.0 / def.veinSize();
            }
            double total = java.util.Arrays.stream(oreCellChance).sum();
            if (total > 1.0) {
                LostInTheSky.LOGGER.warn("Sky layer {}: ore chances add up to more than the stone can hold, scaling them down", id);
                for (int i = 0; i < oreCellChance.length; i++) {
                    oreCellChance[i] /= total;
                }
            }
        }

        /** The ore at a block in an island's underside, or null for plain stone. */
        @Nullable
        public BlockState oreAt(long islandSeed, int x, int y, int z) {
            if (ores.isEmpty()) {
                return null;
            }
            int i = IslandMath.oreAt(islandSeed, x, y, z, oreCellChance, oreVeinSize);
            return i < 0 ? null : ores.get(i).state;
        }

        /** Conservative Y range islands of this layer can occupy, for quick rejects. */
        int minPossibleY() {
            return def.anchor() == SkyLayer.Anchor.SURFACE
                    ? -64
                    : -64 + def.offset() - def.yJitter() - def.depth() * 2 - 8;
        }

        int maxPossibleY() {
            return def.anchor() == SkyLayer.Anchor.SURFACE
                    ? def.maxY() + def.topHeight() * 2 + BIOME_ABOVE + 4
                    : 320 + def.offset() + def.yJitter() + def.topHeight() * 2 + BIOME_ABOVE + 4;
        }
    }

    public record CompiledBiome(ResourceLocation id, SkyBiome def, Holder<Biome> holder,
                                List<CompiledDecoration> decorations) {
    }

    public record CompiledDecoration(Holder<ConfiguredFeature<?, ?>> feature, int tries, float chance) {
    }

    public record CompiledCaveBiome(ResourceLocation id, SkyCaveBiome def, Holder<Biome> holder,
                                    List<CompiledCaveDecoration> decorations) {
    }

    public record CompiledCaveDecoration(Holder<ConfiguredFeature<?, ?>> feature, SkyCaveBiome.Placement placement,
                                         int tries, float chance) {
    }

    public record CompiledEncounter(ResourceLocation id, SkyEncounter def) {
    }

    public record CompiledOre(ResourceLocation id, SkyOre def, BlockState state) {
    }

    /**
     * A placed island: its shape, resting height, sky biome, mirrored ground biome (only on
     * {@code mirror_ground_biome} layers, and not over water), cave biome (cave islands only) and
     * optional encounter.
     */
    public record Island(CompiledLayer layer, IslandMath.Plan plan, int centerY, @Nullable CompiledBiome biome,
                         @Nullable Holder<Biome> groundBiome, @Nullable CompiledCaveBiome caveBiome,
                         @Nullable CompiledEncounter encounter) {

        /** The biome painted on the island's surface: the mirrored ground biome if any, else the sky biome. */
        @Nullable
        public Holder<Biome> surfaceBiome() {
            return groundBiome != null ? groundBiome : biome != null ? biome.holder : null;
        }
    }
}
