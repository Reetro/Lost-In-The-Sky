package com.reetro.lostinthesky.world;

import com.reetro.lostinthesky.client.IslandShadowsClient;
import com.reetro.lostinthesky.network.IslandShadowPayload;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import com.reetro.lostinthesky.LostInTheSky;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Supplies the per-column island undersides that {@link com.reetro.lostinthesky.mixin.ChunkSkyLightSourcesMixin}
 * uses to let sky light pass through islands.
 *
 * <p>The server works them out from {@link SkyWorld}. The client can't (it has no seed or chunk
 * generator), so the server sends them in an {@link IslandShadowPayload} right after each chunk
 * that has an island over it. The client keeps them in {@link #CLIENT_BOTTOMS} and rebuilds that
 * chunk's light sources.
 */
public final class IslandShadows {
    public static final int NO_ISLAND = Integer.MAX_VALUE;

    /** Client side: undersides received from the server, by {@link ChunkPos#toLong()}. */
    private static final Map<Long, int[]> CLIENT_BOTTOMS = new ConcurrentHashMap<>();

    private IslandShadows() {
    }

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(IslandShadows::onRegisterPayloads);
        NeoForge.EVENT_BUS.addListener(IslandShadows::onChunkSent);
        NeoForge.EVENT_BUS.addListener(IslandShadows::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(IslandShadows::onLevelUnload);
    }

    /** Island undersides for a chunk's 256 columns, or null if no island is over it. */
    @Nullable
    public static int[] bottomsFor(ChunkAccess chunk) {
        if (chunk.getHeight() < SkyWorld.MIN_SKY_WORLD_HEIGHT) {
            return null;
        }
        if (chunk instanceof LevelChunk levelChunk) {
            // A Sable ship's blocks live in plot chunks far out (around y 970, inside the island layers): islands the
            // grid puts over a plot would make the ship's own blocks stop casting shadows.
            SubLevelContainer ships = SubLevelContainer.getContainer(levelChunk.getLevel());
            if (ships != null && ships.inBounds(chunk.getPos())) {
                return null;
            }
            if (levelChunk.getLevel().isClientSide()) {
                return merge(CLIENT_BOTTOMS.get(chunk.getPos().toLong()), floatingBottoms(chunk, false));
            }
        }
        SkyWorld sky = SkyWorld.get();
        if (sky == null) {
            return null;
        }
        boolean floatingNear = sky.floatingIslandBiomeNear(chunk.getPos().getMiddleBlockX(), chunk.getPos().getMiddleBlockZ());
        return merge(computeBottoms(sky, chunk.getPos()), floatingNear ? floatingBottoms(chunk, true) : null);
    }

    /**
     * Biomes whose floating islands come from another mod's terrain, not from {@link SkyWorld}, e.g.
     * Terralith's skylands ({@code data/lost_in_the_sky/tags/worldgen/biome/floating_island_biomes.json},
     * optional entries). Their islands cast no shadow either.
     */
    public static final TagKey<Biome> FLOATING_ISLAND_BIOMES =
            TagKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "floating_island_biomes"));
    /** Air a floating island's underside needs under it (overhangs and cave roofs have less, or no ground in reach). */
    private static final int FLOATING_MIN_GAP = 16;
    /** Floating island undersides are at least this high (keeps sea-floor caves under such biomes dark). */
    private static final int FLOATING_MIN_Y = 80;

    /**
     * Undersides of floating islands made by the terrain itself ({@link #FLOATING_ISLAND_BIOMES}),
     * found from the chunk's own blocks: per column, the lowest block of a solid piece at
     * {@link #FLOATING_MIN_Y} or higher with at least {@link #FLOATING_MIN_GAP} air under it.
     *
     * @param anyBiome the server already knows such a biome is near ({@link SkyWorld#floatingIslandBiomeNear}),
     *                 so every floating piece counts (Terralith's island edges are in the ocean biome). Else
     *                 (the client, which gets the server's undersides anyway) only pieces in such a biome count.
     * @return the undersides, or null if none
     */
    /**
     * A block was set in a chunk whose light was already set up. On the server, in the overworld, near a
     * {@link #FLOATING_ISLAND_BIOMES} biome: a solid block at {@link #FLOATING_MIN_Y} or higher with at least
     * {@link #FLOATING_MIN_GAP} air under it is (for now) the underside of floating land over its column.
     *
     * @param x,z chunk-local or world (only the low 4 bits are used)
     * @return the undersides with it, or null if nothing changed
     */
    @Nullable
    public static int[] floatingBlockAdded(ChunkAccess chunk, @Nullable int[] bottoms, int x, int y, int z) {
        if (y < FLOATING_MIN_Y || chunk.getHeight() < SkyWorld.MIN_SKY_WORLD_HEIGHT) {
            return null;
        }
        int index = (x & 15) + (z & 15) * 16;
        if (bottoms != null && bottoms[index] <= y) {
            return null;
        }
        if (chunk instanceof LevelChunk levelChunk
                && (levelChunk.getLevel().isClientSide() || levelChunk.getLevel().dimension() != net.minecraft.world.level.Level.OVERWORLD)) {
            return null;
        }
        int worldX = chunk.getPos().getMinBlockX() + (x & 15);
        int worldZ = chunk.getPos().getMinBlockZ() + (z & 15);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(worldX, y, worldZ);
        if (chunk.getBlockState(pos).isAir()) {
            return null;
        }
        for (int below = 1; below <= FLOATING_MIN_GAP; below++) {
            if (!chunk.getBlockState(pos.setY(y - below)).isAir()) {
                return null;
            }
        }
        SkyWorld sky = SkyWorld.get();
        if (sky == null || !sky.floatingIslandBiomeNear(chunk.getPos().getMiddleBlockX(), chunk.getPos().getMiddleBlockZ())) {
            return null;
        }
        int[] out = bottoms == null ? newBottoms() : bottoms.clone();
        out[index] = y;
        return out;
    }

    private static int[] newBottoms() {
        int[] bottoms = new int[256];
        java.util.Arrays.fill(bottoms, NO_ISLAND);
        return bottoms;
    }

    @Nullable
    static int[] floatingBottoms(ChunkAccess chunk, boolean anyBiome) {
        LevelChunkSection[] sections = chunk.getSections();
        int highest = -1;
        for (int i = sections.length - 1; i >= 0; i--) {
            LevelChunkSection section = sections[i];
            if (!section.hasOnlyAir() && (anyBiome || section.getBiomes().maybeHas(biome -> biome.is(FLOATING_ISLAND_BIOMES)))) {
                highest = i;
                break;
            }
        }
        if (highest < 0) {
            return null;
        }
        int top = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(highest)) + 15;
        int lowest = Math.max(chunk.getMinBuildHeight(), FLOATING_MIN_Y - FLOATING_MIN_GAP);
        if (top < FLOATING_MIN_Y) {
            return null;
        }
        int[] bottoms = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int found = NO_ISLAND;
                int underside = Integer.MIN_VALUE; // lowest block of the solid run above the current air
                int runTop = Integer.MIN_VALUE;    // highest block of that run
                int air = 0;
                for (int y = top; y >= lowest; y--) {
                    boolean empty = chunk.getBlockState(pos.set(minX + x, y, minZ + z)).isAir();
                    if (empty) {
                        air++;
                        continue;
                    }
                    if (air > 0) {
                        // A solid run starts here; the one above ends if enough air lies between.
                        if (air >= FLOATING_MIN_GAP && isFloating(chunk, anyBiome, minX + x, underside, runTop, minZ + z)) {
                            found = Math.min(found, underside);
                        }
                        runTop = y;
                    } else if (runTop == Integer.MIN_VALUE) {
                        runTop = y;
                    }
                    air = 0;
                    underside = y;
                }
                // Air all the way down to the bottom of the scan: the ground is lower still.
                if (air >= FLOATING_MIN_GAP && isFloating(chunk, anyBiome, minX + x, underside, runTop, minZ + z)) {
                    found = Math.min(found, underside);
                }
                if (found != NO_ISLAND) {
                    if (bottoms == null) {
                        bottoms = new int[256];
                        Arrays.fill(bottoms, NO_ISLAND);
                    }
                    bottoms[x + z * 16] = found;
                }
            }
        }
        return bottoms;
    }

    /**
     * True if the solid run from {@code bottom} to {@code top} in column x/z is a floating island: high
     * enough, and in a floating-island biome anywhere along it. Not just at its underside: Terralith's
     * skylands biome only starts partway up its islands, the bottoms are in the ocean biome below.
     */
    private static boolean isFloating(ChunkAccess chunk, boolean anyBiome, int x, int bottom, int top, int z) {
        if (bottom == Integer.MIN_VALUE || bottom < FLOATING_MIN_Y) {
            return false;
        }
        if (anyBiome) {
            return true;
        }
        int qx = QuartPos.fromBlock(x);
        int qz = QuartPos.fromBlock(z);
        for (int qy = QuartPos.fromBlock(bottom); qy <= QuartPos.fromBlock(top); qy++) {
            if (chunk.getNoiseBiome(qx, qy, qz).is(FLOATING_ISLAND_BIOMES)) {
                return true;
            }
        }
        return false;
    }

    /** Per column, the lower of two underside arrays (either may be null). */
    @Nullable
    private static int[] merge(@Nullable int[] a, @Nullable int[] b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        int[] out = new int[256];
        for (int i = 0; i < 256; i++) {
            out[i] = Math.min(a[i], b[i]);
        }
        return out;
    }

    @Nullable
    private static int[] computeBottoms(SkyWorld sky, ChunkPos pos) {
        int[] bottoms = null;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                Integer bottom = sky.lowestIslandBottomAt(pos.getMinBlockX() + x, pos.getMinBlockZ() + z);
                if (bottom != null) {
                    if (bottoms == null) {
                        bottoms = new int[256];
                        Arrays.fill(bottoms, NO_ISLAND);
                    }
                    bottoms[x + z * 16] = bottom;
                }
            }
        }
        return bottoms;
    }

    // ------------------------------------------------------------------ networking

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(IslandShadowPayload.TYPE, IslandShadowPayload.STREAM_CODEC,
                // Only ever runs on the client; the class reference is resolved lazily.
                (payload, context) -> IslandShadowsClient.handle(payload));
    }

    private static void onChunkSent(ChunkWatchEvent.Sent event) {
        int[] bottoms = ((IslandShadowSources) event.getChunk().getSkyLightSources()).lostinthesky$getIslandBottoms();
        if (bottoms != null) {
            PacketDistributor.sendToPlayer(event.getPlayer(), new IslandShadowPayload(event.getPos(), bottoms));
        }
    }

    /** Client side: remember undersides for a chunk. The caller rebuilds the chunk's light sources. */
    public static void putClientBottoms(ChunkPos pos, int[] bottoms) {
        CLIENT_BOTTOMS.put(pos.toLong(), bottoms);
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            CLIENT_BOTTOMS.remove(event.getChunk().getPos().toLong());
        }
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            CLIENT_BOTTOMS.clear();
        }
    }
}
