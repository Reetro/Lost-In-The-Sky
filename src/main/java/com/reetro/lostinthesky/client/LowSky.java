package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.reetro.lostinthesky.network.CloudLayerPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Under a cloud layer the sun and moon would be behind it, so there they're drawn lower instead: on the sky's own path,
 * rising and setting where and when they do, but their height scaled so the top of the path is just under where the
 * haze closes in; near the top, where they'd cross over, they fade out behind the haze and in again on the other side
 * ({@link #peak}). Drawn in the sky, as Minecraft draws them: straight after it, over the haze's sky sheet, so
 * everything drawn later (terrain, islands, the haze's blocky deck) comes in front of them. Distant Horizons' far
 * deck leaves a gap where they are ({@link #hides}, used by {@link DistantHorizonsClouds}). Minecraft's own sun, moon and stars are
 * hidden meanwhile (by {@code mixin/LevelRendererSkyMixin}).
 */
final class LowSky {
    private static final ResourceLocation SUN = ResourceLocation.withDefaultNamespace("textures/environment/sun.png");
    private static final ResourceLocation MOON = ResourceLocation.withDefaultNamespace("textures/environment/moon_phases.png");
    /** Their highest point is this share of the angle at which the haze's blocky deck starts, overhead. */
    private static final double PEAK_SHARE = 0.7;
    /** How wide (radians from their middle) a gap Distant Horizons' deck leaves round each. */
    private static final double GAP_ANGLE = 0.16;

    /** Where they are this frame (world directions), or null when they aren't drawn here. */
    private static volatile Vector3f sunDirection;
    private static volatile Vector3f moonDirection;

    /** Above this height on the sky's path (radians) they fade out, gone behind the haze, and in again past the top. */
    private static final double FADE_FROM = Math.toRadians(62.0);
    private static final double FADE_TO = Math.toRadians(80.0);

    /**
     * Where something on the sky's own path ({@code angle} degrees round it, 0 overhead, as the sky turns it) is drawn:
     * the same way round, rising and setting where and when it does, but its height scaled so the top of the path is
     * {@code peak}; near the top, where it would cross over, it fades out ({@code shown[0]}, 0 to 1), and it's null
     * when it's not shown at all. Under the horizon it's left where it is.
     */
    private static Vector3f lowered(float angle, double peak, float[] shown) {
        Vector3f sky = new Matrix4f().rotateY((float) Math.toRadians(-90.0)).rotateX((float) Math.toRadians(angle))
                .transformDirection(new Vector3f(0.0f, 1.0f, 0.0f));
        double flat = Math.sqrt(sky.x * sky.x + sky.z * sky.z);
        double height = Math.atan2(sky.y, flat);
        if (height <= 0.0) {
            shown[0] = 1.0f;
            return sky;
        }
        shown[0] = (float) Math.clamp((FADE_TO - height) / (FADE_TO - FADE_FROM), 0.0, 1.0);
        if (shown[0] <= 0.0f || flat < 1e-6) {
            return null;
        }
        double low = height * peak / (Math.PI / 2);
        return new Vector3f((float) (sky.x / flat * Math.cos(low)), (float) Math.sin(low), (float) (sky.z / flat * Math.cos(low)));
    }

    /** A picture {@code size} half-wide, 100 out toward {@code direction}, facing back, its top toward the sky. */
    private static void quad(Matrix4f modelView, Vector3f direction, float size, float u0, float v0, float u1, float v1) {
        Vector3f middle = new Vector3f(direction).mul(100.0f);
        // Looking toward it: right is the direction crossed with up, its top is right crossed with the direction.
        Vector3f right = new Vector3f(direction).cross(0.0f, 1.0f, 0.0f);
        if (right.lengthSquared() < 1e-6f) {
            right.set(1.0f, 0.0f, 0.0f);
        }
        right.normalize(size);
        Vector3f up = new Vector3f(right).cross(direction).normalize(size);
        BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        corner(out, modelView, middle, right, up, -1, 1).setUv(u0, v0);
        corner(out, modelView, middle, right, up, 1, 1).setUv(u1, v0);
        corner(out, modelView, middle, right, up, 1, -1).setUv(u1, v1);
        corner(out, modelView, middle, right, up, -1, -1).setUv(u0, v1);
        BufferUploader.drawWithShader(out.buildOrThrow());
    }

    private static com.mojang.blaze3d.vertex.VertexConsumer corner(BufferBuilder out, Matrix4f modelView, Vector3f middle,
                                                                   Vector3f right, Vector3f up, int sx, int sy) {
        return out.addVertex(modelView, middle.x + right.x * sx + up.x * sy, middle.y + right.y * sx + up.y * sy,
                middle.z + right.z * sx + up.z * sy);
    }

    /** Not drawn this frame (above or in a layer, nothing sent): nothing to leave a gap for. */
    static void none() {
        sunDirection = null;
        moonDirection = null;
    }

    /**
     * Whether a piece of cloud deck (a square, middle and half its width, from {@code bottom} to {@code top}) would be in
     * front of the sun or the moon seen from the camera: the line toward either, widened by {@link #GAP_ANGLE}, passes
     * over the square while it's within those heights.
     */
    static boolean hides(double camX, double camY, double camZ, double midX, double midZ, double half, double bottom, double top) {
        return hides(sunDirection, camX, camY, camZ, midX, midZ, half, bottom, top)
                || hides(moonDirection, camX, camY, camZ, midX, midZ, half, bottom, top);
    }

    private static boolean hides(Vector3f direction, double camX, double camY, double camZ, double midX, double midZ,
                                 double half, double bottom, double top) {
        if (direction == null || camY >= bottom) {
            return false;
        }
        double flat = Math.sqrt(direction.x * direction.x + direction.z * direction.z);
        if (flat < 1e-4) {
            return true;
        }
        double elevation = Math.atan2(direction.y, flat);
        // Along the ground toward it: from where its disc's top edge enters the deck to where its bottom edge leaves.
        double near = (bottom - camY) / Math.tan(Math.min(Math.PI / 2 - 1e-3, elevation + GAP_ANGLE));
        double low = elevation - GAP_ANGLE;
        double far = low <= 1e-3 ? Double.MAX_VALUE : (top - camY) / Math.tan(low);
        if (elevation + GAP_ANGLE <= 0.0) {
            return false;
        }
        double hx = direction.x / flat;
        double hz = direction.z / flat;
        // The square's middle along that way and across it.
        double rx = midX - camX;
        double rz = midZ - camZ;
        double along = rx * hx + rz * hz;
        double across = Math.abs(rz * hx - rx * hz);
        double reach = half * Math.sqrt(2.0);
        if (along + reach < near || along - reach > far) {
            return false;
        }
        // Its disc is this wide across, that far out.
        return across < reach + Math.max(0.0, along) * Math.tan(GAP_ANGLE);
    }

    private static final double MIN_PEAK = 5.0;
    private static final double MAX_PEAK = 40.0;

    private LowSky() {
    }

    /** Under a cloud layer (any one above the camera), so the sky's sun and moon are hidden and these drawn. */
    static boolean under(List<CloudLayerPayload.Cloud> clouds, double camY) {
        return above(clouds, camY) != null;
    }

    /** The nearest cloud layer above the camera, or null. */
    @org.jetbrains.annotations.Nullable
    static CloudLayerPayload.Cloud above(List<CloudLayerPayload.Cloud> clouds, double camY) {
        CloudLayerPayload.Cloud nearest = null;
        for (CloudLayerPayload.Cloud cloud : clouds) {
            if (cloud.base() > camY && (nearest == null || cloud.base() < nearest.base())) {
                nearest = cloud;
            }
        }
        return nearest;
    }

    /** How high (degrees) the arc peaks: under the angle at which the haze above the camera begins. */
    static double peak(List<CloudLayerPayload.Cloud> clouds, double camY) {
        CloudLayerPayload.Cloud over = above(clouds, camY);
        if (over == null) {
            return MAX_PEAK;
        }
        double dy = Math.max(1.0, over.base() - camY);
        double reach = HazeLayer.deckReach(over, camY);
        double opens = Math.toDegrees(Math.atan2(dy, Math.max(1.0, reach)));
        return Math.clamp(opens * PEAK_SHARE, MIN_PEAK, MAX_PEAK);
    }

    static void render(ClientLevel level, List<CloudLayerPayload.Cloud> clouds, double camY, float partialTick,
                       Matrix4f modelView, Matrix4f projection) {
        float alpha = 1.0f - level.getRainLevel(partialTick);
        if (alpha <= 0.0f) {
            return;
        }
        double peak = Math.toRadians(peak(clouds, camY));
        float time = level.getTimeOfDay(partialTick) * 360.0f;
        float[] sunShown = new float[1];
        float[] moonShown = new float[1];
        sunDirection = lowered(time, peak, sunShown);
        moonDirection = lowered(time + 180.0f, peak, moonShown);
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        RenderSystem.getModelViewStack().pushMatrix();
        RenderSystem.getModelViewStack().identity();
        RenderSystem.applyModelViewMatrix();
        Matrix4f projectionBefore = new Matrix4f(RenderSystem.getProjectionMatrix());
        RenderSystem.setProjectionMatrix(projection, RenderSystem.getVertexSorting());

        RenderSystem.disableCull();
        // Each faces the camera with its edges level with the horizon.
        RenderSystem.setShaderTexture(0, SUN);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha * sunShown[0]);
        if (sunDirection != null) {
            quad(modelView, sunDirection, 30.0f, 0.0f, 0.0f, 1.0f, 1.0f);
        }
        // The moon, opposite the sun on the sky's path, with its phase.
        RenderSystem.setShaderTexture(0, MOON);
        int phase = level.getMoonPhase();
        float u0 = (phase % 4) / 4.0f;
        float v0 = (phase / 4 % 2) / 2.0f;
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha * moonShown[0]);
        if (moonDirection != null) {
            quad(modelView, moonDirection, 20.0f, u0, v0, u0 + 0.25f, v0 + 0.5f);
        }
        RenderSystem.enableCull();

        RenderSystem.setProjectionMatrix(projectionBefore, RenderSystem.getVertexSorting());
        RenderSystem.getModelViewStack().popMatrix();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
    }
}
