package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.reetro.lostinthesky.network.CloudLayerPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * The cloud layers as a thick blocky haze, in three parts: the two here, and {@link FarClouds}, which carries the blocks
 * on past the deck.
 * <p>
 * The deck: {@link #SUB} see-through slabs of cloud blocks stacked through the layer, {@link #CELL} blocks square, each
 * with its own tops and undersides stepped up and down in blobs (smooth noise in 4-block steps) and a few gaps, lit like
 * Minecraft's clouds (bright on top, darker underneath, the sides between). Up close the slabs behind show through, a
 * blocky fog; through all of them little of what's above is left. Drawn farthest slab first, each depth first and then
 * its colour where it's nearest (as Minecraft draws its clouds, so a slab never shows its own back through itself),
 * with the world's depth so what's nearer shows in front, out as far as the view reaches, fading at the edge into the
 * sheet.
 * <p>
 * The sheet: one flat surface at the layer's side facing the camera, painted straight after the sky with no depth
 * and nothing clipped for distance (the view is left as the game made it: walking bobs it), so everything drawn later (terrain, islands, the deck) comes in front of it; solid near,
 * it fades out further away ({@link #SHEET_FADE_FROM} to {@link #SHEET_FADE_TO}) into the sky's fog colour, which far
 * terrain fades into as well.
 * <p>
 * Both take their colour each frame from the sky's haze (the fog colour) with some of the layer's own. Drawn whatever
 * the cloud setting is: it's part of the world.
 */
final class HazeLayer {
    static final int CELL = 16;
    /**
     * Slabs through the layer and how much each hides, bottom first: the bottom one is solid all across (no gaps), so
     * nothing is seen straight through; through both, 1 - (1 - 0.85)(1 - 0.6) is about 0.94, at a gap in the top
     * one 0.85.
     */
    private static final int SUB = 2;
    private static final float[] SLAB_ALPHA = {0.85f, 0.6f};
    /** Share of the top slab's cells left out, as gaps (where its gap noise is lowest). */
    private static final double GAPS = 0.18;
    /** Bumps are this many blocks a step. */
    private static final int STEP = 4;
    /** Bump blobs are about this many cells across. */
    private static final double BLOB = 5.0;
    static final float TOP = 1.0f;
    static final float BOTTOM = 0.95f;
    static final float SIDE_X = 0.98f;
    static final float SIDE_Z = 0.96f;
    /** How much of the layer's own colour, against the sky's haze. */
    private static final float OWN_COLOR = 0.5f;
    private static final double MAX_DECK_REACH = 1536.0;
    private static final float SHEET_REACH = 12288.0f;
    private static final int SHEET_TILES = 96;
    /**
     * The sheet fades out between these distances (blocks, along the ground), so far off it's the sky's own fog colour,
     * which far terrain fades into too: something faded far away doesn't stand out against it. {@link FarClouds}, the
     * blocks beyond the deck, fade into the sheet before that.
     */
    private static final float SHEET_FADE_FROM = 2000.0f;
    private static final float SHEET_FADE_TO = 10000.0f;

    private static final VertexBuffer[] deck = new VertexBuffer[SUB];
    private static long deckKey = Long.MIN_VALUE;
    private static List<CloudLayerPayload.Cloud> deckFor;
    private static VertexBuffer sheet;
    private static long sheetKey = Long.MIN_VALUE;

    private HazeLayer() {
    }

    /** The sheet, straight after the sky. */
    static void renderSheet(List<CloudLayerPayload.Cloud> clouds, double camY, Matrix4f modelView, Matrix4f projection) {
        // Which face of each layer it sees: its underside from below, its top from above, nothing from inside.
        long key = clouds.hashCode();
        for (CloudLayerPayload.Cloud cloud : clouds) {
            key = key * 3 + (camY < cloud.base() ? 1 : camY > cloud.base() + cloud.thickness() ? 2 : 0);
        }
        if (sheet == null || key != sheetKey) {
            buildSheet(clouds, camY);
            sheetKey = key;
        }
        Matrix4f matrix = new Matrix4f(modelView).translate(0.0f, (float) -camY, 0.0f);
        farTint(clouds);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        // Past the view's far distance: nothing clipped for it (no depth is tested or written here anyway).
        org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);
        sheet.bind();
        sheet.drawWithShader(matrix, projection, GameRenderer.getPositionColorShader());
        VertexBuffer.unbind();
        org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    /** The deck, with the world's depth. */
    static void renderDeck(List<CloudLayerPayload.Cloud> clouds, double camX, double camY, double camZ, Matrix4f modelView,
                           Matrix4f projection) {
        // Each layer out as far as the view reaches at its own height (a layer far above or below gets less).
        double[] reach = new double[clouds.size()];
        long reaches = 0;
        boolean any = false;
        for (int c = 0; c < reach.length; c++) {
            reach[c] = deckReach(clouds.get(c), camY);
            any |= reach[c] >= CELL;
            reaches = reaches * 31 + (long) reach[c];
        }
        if (!any) {
            return;
        }
        int cellX = (int) Math.floor(camX / CELL);
        int cellZ = (int) Math.floor(camZ / CELL);
        long key = (((long) cellX << 32) ^ (cellZ & 0xFFFFFFFFL)) * 1_000_003L ^ reaches;
        if (deck[0] == null || key != deckKey || clouds != deckFor) {
            for (int k = 0; k < SUB; k++) {
                buildDeck(clouds, k, cellX, cellZ, reach);
            }
            deckKey = key;
            deckFor = clouds;
        }
        Matrix4f matrix = new Matrix4f(modelView).translate((float) (cellX * (double) CELL - camX), (float) -camY,
                (float) (cellZ * (double) CELL - camZ));
        // Farthest slab first (by the first layer's slabs; the others' follow the same order).
        Integer[] order = new Integer[SUB];
        double[] distance = new double[SUB];
        CloudLayerPayload.Cloud first = clouds.get(0);
        for (int k = 0; k < SUB; k++) {
            order[k] = k;
            distance[k] = Math.abs(first.base() + (k + 0.5) * first.thickness() / SUB - camY);
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(distance[b], distance[a]));
        tint(clouds);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        for (int k : order) {
            VertexBuffer slab = deck[k];
            slab.bind();
            RenderSystem.colorMask(false, false, false, false);
            RenderSystem.depthMask(true);
            slab.drawWithShader(matrix, projection, GameRenderer.getPositionColorShader());
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(false);
            RenderSystem.depthFunc(GL11.GL_EQUAL);
            slab.drawWithShader(matrix, projection, GameRenderer.getPositionColorShader());
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
        }
        VertexBuffer.unbind();
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    /**
     * How far out (blocks, along the ground) a layer's deck reaches: as far as Minecraft's own view does at its height
     * (four times the render distance, not {@code getDepthFar}, which is raised for {@link FarClouds}).
     */
    static double deckReach(CloudLayerPayload.Cloud cloud, double camY) {
        double far = Minecraft.getInstance().gameRenderer.getRenderDistance() * 4.0 * 0.95;
        double nearest = Math.max(0.0, Math.max(cloud.base() - camY, camY - cloud.base() - cloud.thickness()));
        // In 64-block steps so it isn't rebuilt every frame.
        double reach = Math.min(MAX_DECK_REACH, Math.sqrt(Math.max(0.0, far * far - nearest * nearest)));
        return Math.floor(reach / 64.0) * 64.0;
    }

    static void reset() {
        FarClouds.reset();
        for (int k = 0; k < SUB; k++) {
            if (deck[k] != null) {
                deck[k].close();
                deck[k] = null;
            }
        }
        if (sheet != null) {
            sheet.close();
            sheet = null;
        }
        deckKey = Long.MIN_VALUE;
        sheetKey = Long.MIN_VALUE;
        deckFor = null;
    }

    /** The blocks' colour: the sky's haze with some of the layer's own, which dims with the sky like the sheet's. */
    static void tint(List<CloudLayerPayload.Cloud> clouds) {
        float[] fog = RenderSystem.getShaderFogColor();
        float[] own = dimmed(clouds.get(0).color());
        RenderSystem.setShaderColor(mix(fog[0], own[0]), mix(fog[1], own[1]), mix(fog[2], own[2]), 1.0f);
    }

    /** The sheet's colour: the layer's colour far away, so the colour set is the colour seen. */
    private static void farTint(List<CloudLayerPayload.Cloud> clouds) {
        float[] far = dimmed(clouds.get(0).farColor());
        RenderSystem.setShaderColor(far[0], far[1], far[2], 1.0f);
    }

    /** A cloud colour as it looks now: dimmed as Minecraft dims its clouds (dark at night, grey in rain). */
    static float[] dimmed(int color) {
        float[] rgb = {(color >> 16 & 0xFF) / 255.0f, (color >> 8 & 0xFF) / 255.0f, (color & 0xFF) / 255.0f};
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            net.minecraft.world.phys.Vec3 sky = mc.level.getCloudColor(mc.getTimer().getGameTimeDeltaPartialTick(false));
            rgb[0] *= (float) sky.x;
            rgb[1] *= (float) sky.y;
            rgb[2] *= (float) sky.z;
        }
        return rgb;
    }

    private static float mix(float sky, float own) {
        return sky + (own - sky) * OWN_COLOR;
    }

    private static void buildSheet(List<CloudLayerPayload.Cloud> clouds, double camY) {
        BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float tile = SHEET_REACH * 2.0f / SHEET_TILES;
        for (CloudLayerPayload.Cloud cloud : clouds) {
            float y;
            float shade;
            if (camY < cloud.base()) {
                y = cloud.base();
                shade = 1.0f;
            } else if (camY > cloud.base() + cloud.thickness()) {
                y = cloud.base() + cloud.thickness();
                shade = TOP;
            } else {
                continue;
            }
            for (int i = 0; i < SHEET_TILES; i++) {
                for (int j = 0; j < SHEET_TILES; j++) {
                    float x0 = -SHEET_REACH + i * tile;
                    float z0 = -SHEET_REACH + j * tile;
                    sheetVertex(out, x0, y, z0, shade);
                    sheetVertex(out, x0, y, z0 + tile, shade);
                    sheetVertex(out, x0 + tile, y, z0 + tile, shade);
                    sheetVertex(out, x0 + tile, y, z0, shade);
                }
            }
        }
        upload(out, -1);
    }

    /** Solid near, fading into the sky's fog colour further out. */
    private static void sheetVertex(BufferBuilder out, float x, float y, float z, float shade) {
        double distance = Math.sqrt((double) x * x + (double) z * z);
        float alpha = (float) Math.clamp((SHEET_FADE_TO - distance) / (SHEET_FADE_TO - SHEET_FADE_FROM), 0.0, 1.0);
        out.addVertex(x, y, z).setColor(shade, shade, shade, alpha);
    }

    private static void buildDeck(List<CloudLayerPayload.Cloud> clouds, int slab, int cellX, int cellZ, double[] reaches) {
        BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int c = 0; c < clouds.size(); c++) {
            CloudLayerPayload.Cloud cloud = clouds.get(c);
            double reach = reaches[c];
            if (reach < CELL) {
                continue;
            }
            int radius = (int) Math.ceil(reach / CELL);
            long reachSq = (long) radius * radius;
            Slab s = new Slab(cloud, slab);
            for (int i = -radius; i <= radius; i++) {
                for (int j = -radius; j <= radius; j++) {
                    if ((long) i * i + (long) j * j > reachSq) {
                        continue;
                    }
                    int cx = cellX + i;
                    int cz = cellZ + j;
                    if (!s.solid(cx, cz)) {
                        continue;
                    }
                    float bottom = s.bottom(cx, cz);
                    float top = s.top(cx, cz);
                    float x0 = i * CELL;
                    float z0 = j * CELL;
                    float x1 = x0 + CELL;
                    float z1 = z0 + CELL;
                    // Fading over the last quarter of the reach, into the sheet behind it.
                    double d = Math.sqrt((double) i * i + (double) j * j) * CELL / reach;
                    float alpha = SLAB_ALPHA[Math.min(slab, SLAB_ALPHA.length - 1)] * (float) Math.clamp((1.0 - d) * 4.0, 0.0, 1.0);
                    if (alpha <= 0.0f) {
                        continue;
                    }
                    // Counter-clockwise seen from outside, so back faces are culled.
                    quad(out, x0, top, z0, x0, top, z1, x1, top, z1, x1, top, z0, TOP, alpha);
                    quad(out, x0, bottom, z0, x1, bottom, z0, x1, bottom, z1, x0, bottom, z1, BOTTOM, alpha);
                    side(out, s, cx - 1, cz, bottom, top, x0, z1, x0, z0, SIDE_X, alpha);
                    side(out, s, cx + 1, cz, bottom, top, x1, z0, x1, z1, SIDE_X, alpha);
                    side(out, s, cx, cz - 1, bottom, top, x0, z0, x1, z0, SIDE_Z, alpha);
                    side(out, s, cx, cz + 1, bottom, top, x1, z1, x0, z1, SIDE_Z, alpha);
                }
            }
        }
        upload(out, slab);
    }

    /**
     * The parts of a cell's side its neighbour doesn't cover: all of it next to a gap, else above the neighbour's top and
     * below its underside. (b to a along the bottom edge is counter-clockwise seen from outside the cell.)
     */
    private static void side(BufferBuilder out, Slab slab, int nx, int nz, float bottom, float top,
                             float ax, float az, float bx, float bz, float shade, float alpha) {
        if (!slab.solid(nx, nz)) {
            quad(out, bx, bottom, bz, ax, bottom, az, ax, top, az, bx, top, bz, shade, alpha);
            return;
        }
        float neighbourTop = slab.top(nx, nz);
        float neighbourBottom = slab.bottom(nx, nz);
        if (top > neighbourTop) {
            quad(out, bx, neighbourTop, bz, ax, neighbourTop, az, ax, top, az, bx, top, bz, shade, alpha);
        }
        if (bottom < neighbourBottom) {
            quad(out, bx, bottom, bz, ax, bottom, az, ax, neighbourBottom, az, bx, neighbourBottom, bz, shade, alpha);
        }
    }

    /** A layer's underside at a cell: its bottom slab's. */
    static float layerBottom(CloudLayerPayload.Cloud cloud, int cx, int cz) {
        return new Slab(cloud, 0).bottom(cx, cz);
    }

    /** A layer's top at a cell: its highest slab's that isn't a gap there. */
    static float layerTop(CloudLayerPayload.Cloud cloud, int cx, int cz) {
        for (int k = SUB - 1; k > 0; k--) {
            Slab slab = new Slab(cloud, k);
            if (slab.solid(cx, cz)) {
                return slab.top(cx, cz);
            }
        }
        return new Slab(cloud, 0).top(cx, cz);
    }

    /** One slab of a layer: its share of the thickness, bumped, with gaps; each slab its own noise. */
    private record Slab(CloudLayerPayload.Cloud cloud, int index) {
        float floor() {
            return cloud.base() + (float) cloud.thickness() * index / SUB;
        }

        float height() {
            return (float) cloud.thickness() / SUB;
        }

        boolean solid(int cx, int cz) {
            return index == 0 || noise(cx / (BLOB * 0.7), cz / (BLOB * 0.7), 101 + index * 31) >= GAPS;
        }

        /** Its underside, stepped up by up to 0.4 of its height. */
        float bottom(int cx, int cz) {
            return floor() + bump(cx, cz, 17 + index * 13, height() * 0.4);
        }

        /** Its top, stepped down by up to 0.4 of its height (never under its underside). */
        float top(int cx, int cz) {
            return Math.max(bottom(cx, cz) + STEP, floor() + height() - bump(cx, cz, 53 + index * 13, height() * 0.4));
        }
    }

    static void quad(BufferBuilder out, float x0, float y0, float z0, float x1, float y1, float z1, float x2,
                             float y2, float z2, float x3, float y3, float z3, float shade, float alpha) {
        out.addVertex(x0, y0, z0).setColor(shade, shade, shade, alpha);
        out.addVertex(x1, y1, z1).setColor(shade, shade, shade, alpha);
        out.addVertex(x2, y2, z2).setColor(shade, shade, shade, alpha);
        out.addVertex(x3, y3, z3).setColor(shade, shade, shade, alpha);
    }

    /** Into the deck's slab {@code slab}, or the sheet for -1. */
    private static void upload(BufferBuilder out, int slab) {
        MeshData mesh = out.build();
        VertexBuffer buffer = slab < 0 ? sheet : deck[slab];
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            if (slab < 0) {
                sheet = buffer;
            } else {
                deck[slab] = buffer;
            }
        }
        buffer.bind();
        if (mesh == null) {
            // Nothing to draw (inside the layer): one invisible quad in place of the old mesh.
            BufferBuilder empty = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int k = 0; k < 4; k++) {
                empty.addVertex(0.0f, -10000.0f, 0.0f).setColor(0.0f, 0.0f, 0.0f, 0.0f);
            }
            mesh = empty.buildOrThrow();
        }
        buffer.upload(mesh);
        VertexBuffer.unbind();
    }

    /** Smooth noise over the cells, as whole steps of {@link #STEP} blocks, 0 to at most {@code most}. */
    private static float bump(int cx, int cz, int salt, double most) {
        double v = 0.65 * noise(cx / BLOB, cz / BLOB, salt) + 0.35 * noise(cx / (BLOB * 0.4), cz / (BLOB * 0.4), salt + 7);
        double blocks = Math.clamp(v, 0.0, 1.0) * most;
        return (float) (Math.floor(blocks / STEP) * STEP);
    }

    /** Value noise, 0-1, smoothly between whole-number corners. */
    private static double noise(double x, double z, int salt) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = smooth(x - x0);
        double fz = smooth(z - z0);
        double near = hash(x0, z0, salt) + (hash(x0 + 1, z0, salt) - hash(x0, z0, salt)) * fx;
        double far = hash(x0, z0 + 1, salt) + (hash(x0 + 1, z0 + 1, salt) - hash(x0, z0 + 1, salt)) * fx;
        return near + (far - near) * fz;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double hash(int x, int z, int salt) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h = (h ^ (h >>> 31)) * 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return ((h >>> 40) & 0xFFFFFF) / (double) 0xFFFFFF;
    }
}
