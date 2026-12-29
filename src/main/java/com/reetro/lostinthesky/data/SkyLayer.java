package com.reetro.lostinthesky.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.reetro.lostinthesky.world.IslandMath;
import net.minecraft.util.StringRepresentable;

/**
 * One band of floating islands. Loaded from
 * {@code data/<namespace>/lost_in_the_sky/sky_layer/<name>.json}.
 *
 * @param anchor     what {@code offset} is measured from: the terrain under each island, or sea level
 * @param offset     blocks above the anchor
 * @param maxY       islands whose centre would land above this are skipped (keeps the surface-anchored
 *                   layer below the next layer on tall mountains)
 * @param yJitter    random +/- variation of each island's height
 * @param cellSize   one island at most per cellSize x cellSize area; bigger = more spread out
 * @param chance     chance that a cell holds an island (0-1)
 * @param minRadius  smallest island radius
 * @param maxRadius  largest island radius (clamped to fit the cell)
 * @param topHeight  height of the domed top above the island's centre
 * @param depth      how far the rocky underside hangs below the island's centre
 * @param caveChance chance that an island has caves winding through it (0-1)
 * @param mirrorGroundBiome if true, each island takes the ground biome under its centre (oceans and
 *                   rivers excepted): that biome is painted on it, its top blocks are copied from
 *                   the ground directly below each column, and the biome's own vegetation grows on
 *                   it. The layer's sky biomes are still used over water and as fallback blocks.
 * @param cloud      optional cloud layer over this one ({@link Cloud})
 */
public record SkyLayer(Anchor anchor, int offset, int maxY, int yJitter, int cellSize, float chance,
                       int minRadius, int maxRadius, int topHeight, int depth, float caveChance,
                       boolean mirrorGroundBiome, java.util.Optional<Cloud> cloud) {

    public static final Codec<SkyLayer> CODEC = RecordCodecBuilder.create(i -> i.group(
            Anchor.CODEC.optionalFieldOf("anchor", Anchor.SEA_LEVEL).forGetter(SkyLayer::anchor),
            Codec.INT.fieldOf("offset").forGetter(SkyLayer::offset),
            Codec.INT.optionalFieldOf("max_y", 1990).forGetter(SkyLayer::maxY),
            Codec.intRange(0, 256).optionalFieldOf("y_jitter", 16).forGetter(SkyLayer::yJitter),
            Codec.intRange(32, 1024).optionalFieldOf("cell_size", 160).forGetter(SkyLayer::cellSize),
            Codec.floatRange(0f, 1f).optionalFieldOf("chance", 0.5f).forGetter(SkyLayer::chance),
            Codec.intRange(4, 512).optionalFieldOf("min_radius", 24).forGetter(SkyLayer::minRadius),
            Codec.intRange(4, 512).optionalFieldOf("max_radius", 64).forGetter(SkyLayer::maxRadius),
            Codec.intRange(1, 128).optionalFieldOf("top_height", 8).forGetter(SkyLayer::topHeight),
            Codec.intRange(4, 256).optionalFieldOf("depth", 40).forGetter(SkyLayer::depth),
            Codec.floatRange(0f, 1f).optionalFieldOf("cave_chance", 0.4f).forGetter(SkyLayer::caveChance),
            Codec.BOOL.optionalFieldOf("mirror_ground_biome", false).forGetter(SkyLayer::mirrorGroundBiome),
            Cloud.CODEC.optionalFieldOf("cloud").forGetter(SkyLayer::cloud)
    ).apply(i, SkyLayer::new));

    /**
     * A layer of cloud over the layer (a sea of clouds): from below an overcast ceiling hiding what's above it, from
     * above a white floor, thick fog inside.
     *
     * @param base      world Y of its underside
     * @param thickness blocks up to its top
     * @param color     its colour, "#RRGGBB"
     */
    public record Cloud(int base, int thickness, int color, java.util.Optional<Integer> farColorSet) {
        public static final Codec<Cloud> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("base").forGetter(Cloud::base),
                Codec.intRange(4, 512).optionalFieldOf("thickness", 60).forGetter(Cloud::thickness),
                Codec.STRING.xmap(Cloud::parseColor, Cloud::formatColor).optionalFieldOf("color", 0xEEF2F5).forGetter(Cloud::color),
                Codec.STRING.xmap(Cloud::parseColor, Cloud::formatColor).optionalFieldOf("far_color").forGetter(Cloud::farColorSet)
        ).apply(i, Cloud::new));

        /** The colour it fades to far away (the sheet into the sky, Distant Horizons' deck): {@code far_color}, else its colour. */
        public int farColor() {
            return farColorSet.orElse(color);
        }

        private static int parseColor(String text) {
            String hex = text.startsWith("#") ? text.substring(1) : text;
            try {
                return Integer.parseInt(hex, 16) & 0xFFFFFF;
            } catch (NumberFormatException e) {
                return 0xEEF2F5;
            }
        }

        private static String formatColor(int color) {
            return String.format("#%06X", color & 0xFFFFFF);
        }
    }

    public IslandMath.LayerShape shape() {
        return new IslandMath.LayerShape(cellSize, chance, minRadius, maxRadius, topHeight, depth, yJitter);
    }

    public enum Anchor implements StringRepresentable {
        /** Offset is measured from the terrain height under the island's centre. */
        SURFACE("surface"),
        /** Offset is measured from the world's sea level. */
        SEA_LEVEL("sea_level");

        public static final Codec<Anchor> CODEC = StringRepresentable.fromEnum(Anchor::values);

        private final String name;

        Anchor(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }
}
