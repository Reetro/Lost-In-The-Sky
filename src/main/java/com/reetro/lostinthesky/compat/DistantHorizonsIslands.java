package com.reetro.lostinthesky.compat;

import com.reetro.lostinthesky.world.SkyWorld;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * What Distant Horizons' own lighting needs to know so islands cast no shadow on its far terrain, as they cast none on
 * the near terrain ({@code ChunkSkyLightSourcesMixin}): where the lowest island underside is over a column. Anything at or
 * above it doesn't block the sky. Only used by the mixins in {@code mixin.dh}, which are applied only when Distant
 * Horizons is installed; never touches its classes itself.
 */
public final class DistantHorizonsIslands {
    /** No island over a column. */
    public static final int OPEN = Integer.MAX_VALUE;
    /** Our overworld is at least this tall (as {@code ChunkAccessMixin} tells it apart). */
    private static final int TALL_WORLD = 1024;

    /** The level a data source being lit belongs to, for the length of the lighting. */
    private static final ThreadLocal<Level> LEVEL = new ThreadLocal<>();
    /** The last column asked about on this thread, and its answer (lighting asks block by block down a column). */
    private static final ThreadLocal<long[]> LAST = ThreadLocal.withInitial(() -> new long[] {Long.MIN_VALUE, 0L});

    /** A level as Distant Horizons describes it. */
    public record Level(String dimension, int minY) {
    }

    private DistantHorizonsIslands() {
    }

    /**
     * With Distant Horizons installed, says in the log whether the island light fix took hold in it (its hooks are
     * allowed to fail, so a version of it that has moved things doesn't stop the game: the shadows just come back).
     */
    public static void checkHooks() {
        if (!net.neoforged.fml.ModList.get().isLoaded("distanthorizons")) {
            return;
        }
        int found = 0;
        for (String name : new String[] {"com.seibel.distanthorizons.core.generation.DhLightingEngine",
                "com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataUpdaterV2"}) {
            try {
                for (java.lang.reflect.Method method : Class.forName(name).getDeclaredMethods()) {
                    if (method.getName().contains("lostInTheSky$")) {
                        found++;
                    }
                }
            } catch (ReflectiveOperationException | LinkageError e) {
                com.reetro.lostinthesky.LostInTheSky.LOGGER.warn("[Lost in the Sky] Distant Horizons: can't look at {}: {}", name, e.toString());
            }
        }
        if (found >= 5) {
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Lost in the Sky] Distant Horizons found: its far terrain gets the sky islands, and they cast no shadow there ({} hooks)", found);
        } else {
            com.reetro.lostinthesky.LostInTheSky.LOGGER.warn("[Lost in the Sky] Distant Horizons found, but only {} of 5 island hooks took hold: "
                    + "sky islands may be missing or cast shadows in its far terrain with this version of it", found);
        }
    }

    /** Whether a world of this height is ours (the overworld this mod raises), so it has islands. */
    public static boolean tall(int minY, int maxYExclusive) {
        return maxYExclusive - minY >= TALL_WORLD;
    }

    public static boolean overworld(String dimension) {
        return dimension != null && dimension.endsWith("overworld");
    }

    /** Whether the islands can be worked out here: a server is running in this game (dedicated or singleplayer). */
    public static boolean known() {
        return ServerLifecycleHooks.getCurrentServer() != null;
    }

    public static void enter(Level level) {
        LEVEL.set(level);
    }

    public static void exit() {
        LEVEL.remove();
    }

    /** The level being lit on this thread, or null. */
    public static Level level() {
        return LEVEL.get();
    }

    /** The lowest island underside over block column x/z, or {@link #OPEN}. */
    public static int bottomAt(int x, int z) {
        long key = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
        long[] last = LAST.get();
        if (last[0] == key) {
            return (int) last[1];
        }
        SkyWorld sky = SkyWorld.get();
        Integer bottom = sky == null ? null : sky.lowestIslandBottomAt(x, z);
        int answer = bottom == null ? OPEN : bottom;
        last[0] = key;
        last[1] = answer;
        return answer;
    }
}
