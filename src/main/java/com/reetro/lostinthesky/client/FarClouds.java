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
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

/**
 * The cloud layers past {@link HazeLayer}'s deck, which only reaches as far as Minecraft's view: the same cloud blocks
 * in square rings round the camera, each ring's blocks twice as wide as the one inside it, so they go on to
 * {@link #FADE_TO} blocks for little. They stay where they are in the world as the camera moves.
 * <p>
 * Solid, and drawn straight after the sky with their depth, so land and islands drawn later come in front where they're
 * nearer and are hidden where they're behind. The sun and moon under a layer ({@link LowSky}) are painted over them.
 * Far out they fade into the sheet.
 */
final class FarClouds {
    /** Rings, the first with the deck's own blocks. */
    private static final int LEVELS = 5;
    /** Each ring reaches this many of its blocks from its middle. Even, so a ring ends on the next one's grid. */
    private static final int RADIUS = 32;
    /** They fade into the sheet between these distances (blocks, along the ground). */
    private static final double FADE_FROM = 2000.0;
    private static final double FADE_TO = 6000.0;
    /** How far the view has to reach to see all of them, from any height in the world. */
    static final float VIEW = 6500.0f;
    /** They begin at this share of the deck's reach, before it starts to fade. */
    private static final double START = 0.65;

    private static final int WIDTH = RADIUS * 2;

    private static Ring[][] rings = new Ring[0][];
    private static List<CloudLayerPayload.Cloud> ringsFor;

    private FarClouds() {
    }

    /** One ring of one layer, rebuilt when the camera has moved far enough, or to the layer's other side. */
    private static final class Ring {
        private VertexBuffer buffer;
        private boolean built;
        private boolean empty;
        private boolean below;
        private int middleX;
        private int middleZ;
        private double start;
    }

    static void render(List<CloudLayerPayload.Cloud> clouds, double camX, double camY, double camZ, Matrix4f modelView,
                       Matrix4f projection) {
        if (clouds != ringsFor) {
            reset();
            rings = new Ring[clouds.size()][LEVELS];
            for (Ring[] layer : rings) {
                for (int level = 0; level < LEVELS; level++) {
                    layer[level] = new Ring();
                }
            }
            ringsFor = clouds;
        }
        HazeLayer.tint(clouds);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        GL11.glEnable(GL32.GL_DEPTH_CLAMP);
        // Farthest layer first, and in each the farthest ring.
        Integer[] order = new Integer[clouds.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(away(clouds.get(b), camY), away(clouds.get(a), camY)));
        for (int i : order) {
            CloudLayerPayload.Cloud cloud = clouds.get(i);
            if (away(cloud, camY) <= 0.0) {
                continue; // Inside it, there's only fog to see.
            }
            boolean below = camY < cloud.base();
            double start = HazeLayer.deckReach(cloud, camY) * START;
            for (int level = LEVELS - 1; level >= 0; level--) {
                Ring ring = rings[i][level];
                int cell = HazeLayer.CELL << level;
                int middleX = middle(camX, level);
                int middleZ = middle(camZ, level);
                if (!ring.built || ring.below != below || ring.middleX != middleX || ring.middleZ != middleZ
                        || ring.start != start) {
                    ring.below = below;
                    ring.middleX = middleX;
                    ring.middleZ = middleZ;
                    ring.start = start;
                    build(ring, cloud, level, camX, camZ);
                }
                if (ring.empty) {
                    continue;
                }
                Matrix4f matrix = new Matrix4f(modelView).translate((float) (middleX * (double) cell - camX), (float) -camY,
                        (float) (middleZ * (double) cell - camZ));
                ring.buffer.bind();
                // Depth first, then the colour only where it's nearest, so where they fade none shows through another.
                RenderSystem.colorMask(false, false, false, false);
                RenderSystem.depthMask(true);
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                ring.buffer.drawWithShader(matrix, projection, GameRenderer.getPositionColorShader());
                RenderSystem.colorMask(true, true, true, true);
                RenderSystem.depthMask(false);
                RenderSystem.depthFunc(GL11.GL_EQUAL);
                ring.buffer.drawWithShader(matrix, projection, GameRenderer.getPositionColorShader());
            }
        }
        VertexBuffer.unbind();
        GL11.glDisable(GL32.GL_DEPTH_CLAMP);
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    static void reset() {
        for (Ring[] layer : rings) {
            for (Ring ring : layer) {
                if (ring.buffer != null) {
                    ring.buffer.close();
                }
            }
        }
        rings = new Ring[0][];
        ringsFor = null;
    }

    /** How far above or below a layer the camera is, 0 inside it. */
    private static double away(CloudLayerPayload.Cloud cloud, double camY) {
        return Math.max(0.0, Math.max(cloud.base() - camY, camY - cloud.base() - cloud.thickness()));
    }

    /** A ring's middle, in its own blocks: every second one, so its edges lie on the next ring's grid. */
    private static int middle(double cam, int level) {
        return 2 * (int) Math.floor(cam / (HazeLayer.CELL << (level + 1)));
    }

    private static void build(Ring ring, CloudLayerPayload.Cloud cloud, int level, double camX, double camZ) {
        int cell = HazeLayer.CELL << level;
        // The camera moves up to two blocks of this ring before it's built again.
        double start = Math.max(0.0, ring.start - 2.0 * cell);
        // The ring inside this one, in this one's blocks from its corner.
        int holeX = level == 0 ? 0 : middle(camX, level - 1) / 2 - RADIUS / 2 - ring.middleX + RADIUS;
        int holeZ = level == 0 ? 0 : middle(camZ, level - 1) / 2 - RADIUS / 2 - ring.middleZ + RADIUS;
        int hole = level == 0 ? 0 : RADIUS;
        boolean[] there = new boolean[WIDTH * WIDTH];
        float[] bottoms = new float[WIDTH * WIDTH];
        float[] tops = new float[WIDTH * WIDTH];
        float[] alphas = new float[WIDTH * WIDTH];
        for (int i = 0; i < WIDTH; i++) {
            for (int j = 0; j < WIDTH; j++) {
                if (i >= holeX && i < holeX + hole && j >= holeZ && j < holeZ + hole) {
                    continue;
                }
                double dx = (ring.middleX + i - RADIUS + 0.5) * cell - camX;
                double dz = (ring.middleZ + j - RADIUS + 0.5) * cell - camZ;
                double distance = Math.sqrt(dx * dx + dz * dz);
                float alpha = (float) Math.clamp((FADE_TO - distance) / (FADE_TO - FADE_FROM), 0.0, 1.0);
                if (distance + cell < start || alpha <= 0.0f) {
                    continue;
                }
                // As the deck's block in its middle.
                int cx = ((ring.middleX + i - RADIUS) << level) + (1 << level) / 2;
                int cz = ((ring.middleZ + j - RADIUS) << level) + (1 << level) / 2;
                int at = i * WIDTH + j;
                there[at] = true;
                bottoms[at] = HazeLayer.layerBottom(cloud, cx, cz);
                tops[at] = HazeLayer.layerTop(cloud, cx, cz);
                alphas[at] = alpha;
            }
        }
        BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < WIDTH; i++) {
            for (int j = 0; j < WIDTH; j++) {
                int at = i * WIDTH + j;
                if (!there[at]) {
                    continue;
                }
                float bottom = bottoms[at];
                float top = tops[at];
                float alpha = alphas[at];
                float x0 = (i - RADIUS) * cell;
                float z0 = (j - RADIUS) * cell;
                float x1 = x0 + cell;
                float z1 = z0 + cell;
                // Counter-clockwise seen from outside. The face turned away from the camera is never seen.
                if (ring.below) {
                    HazeLayer.quad(out, x0, bottom, z0, x1, bottom, z0, x1, bottom, z1, x0, bottom, z1, HazeLayer.BOTTOM, alpha);
                } else {
                    HazeLayer.quad(out, x0, top, z0, x0, top, z1, x1, top, z1, x1, top, z0, HazeLayer.TOP, alpha);
                }
                side(out, i > 0 && there[at - WIDTH], at - WIDTH, bottoms, tops, bottom, top, x0, z1, x0, z0, HazeLayer.SIDE_X, alpha);
                side(out, i < WIDTH - 1 && there[at + WIDTH], at + WIDTH, bottoms, tops, bottom, top, x1, z0, x1, z1, HazeLayer.SIDE_X, alpha);
                side(out, j > 0 && there[at - 1], at - 1, bottoms, tops, bottom, top, x0, z0, x1, z0, HazeLayer.SIDE_Z, alpha);
                side(out, j < WIDTH - 1 && there[at + 1], at + 1, bottoms, tops, bottom, top, x1, z1, x0, z1, HazeLayer.SIDE_Z, alpha);
            }
        }
        MeshData mesh = out.build();
        ring.built = true;
        ring.empty = mesh == null;
        if (mesh == null) {
            return;
        }
        if (ring.buffer == null) {
            ring.buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        }
        ring.buffer.bind();
        ring.buffer.upload(mesh);
        VertexBuffer.unbind();
    }

    /** What of a block's side its neighbour doesn't cover; all of it at the ring's edges, where the next ring's differ. */
    private static void side(BufferBuilder out, boolean neighbour, int at, float[] bottoms, float[] tops, float bottom,
                             float top, float ax, float az, float bx, float bz, float shade, float alpha) {
        if (!neighbour) {
            HazeLayer.quad(out, bx, bottom, bz, ax, bottom, az, ax, top, az, bx, top, bz, shade, alpha);
            return;
        }
        if (top > tops[at]) {
            float from = Math.max(bottom, tops[at]);
            HazeLayer.quad(out, bx, from, bz, ax, from, az, ax, top, az, bx, top, bz, shade, alpha);
        }
        if (bottom < bottoms[at]) {
            float to = Math.min(top, bottoms[at]);
            HazeLayer.quad(out, bx, bottom, bz, ax, bottom, az, ax, to, az, bx, to, bz, shade, alpha);
        }
    }
}
