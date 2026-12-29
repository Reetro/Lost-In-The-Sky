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
 * Under a cloud layer the sun and moon would be behind it, so there they're drawn on a low arc instead: rising and
 * setting where and when they do, but leaning over to the south so they peak just under where the haze closes in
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
    /** As Minecraft draws them (a quad 100 out). */
    private static final float SCALE = 1.0f;
    /** How wide (radians from their middle) a gap Distant Horizons' deck leaves round each. */
    private static final double GAP_ANGLE = 0.16;

    /** Where they are this frame (world directions), or null when they aren't drawn here. */
    private static volatile Vector3f sunDirection;
    private static volatile Vector3f moonDirection;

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

    /** Under every cloud layer, so the sky's sun and moon are hidden and these drawn. */
    static boolean under(List<CloudLayerPayload.Cloud> clouds, double camY) {
        if (clouds.isEmpty()) {
            return false;
        }
        for (CloudLayerPayload.Cloud cloud : clouds) {
            if (camY >= cloud.base()) {
                return false;
            }
        }
        return true;
    }

    /** How high (degrees) the arc peaks: under the angle at which the haze above the camera begins. */
    static double peak(List<CloudLayerPayload.Cloud> clouds, double camY) {
        int base = Integer.MAX_VALUE;
        for (CloudLayerPayload.Cloud cloud : clouds) {
            base = Math.min(base, cloud.base());
        }
        double dy = Math.max(1.0, base - camY);
        double reach = HazeLayer.deckReach(clouds, camY);
        double opens = Math.toDegrees(Math.atan2(dy, Math.max(1.0, reach)));
        return Math.clamp(opens * PEAK_SHARE, MIN_PEAK, MAX_PEAK);
    }

    static void render(ClientLevel level, List<CloudLayerPayload.Cloud> clouds, double camY, float partialTick,
                       Matrix4f modelView, Matrix4f projection) {
        float alpha = 1.0f - level.getRainLevel(partialTick);
        if (alpha <= 0.0f) {
            return;
        }
        // The sky's own path is a circle through the zenith, east to west; leaning it over to the south about the
        // east-west axis keeps its rising and setting points and lowers its top to the peak.
        float lean = (float) Math.toRadians(90.0 - peak(clouds, camY));
        float time = level.getTimeOfDay(partialTick) * 360.0f;
        sunDirection = new Matrix4f().rotateX(lean).rotateY((float) Math.toRadians(-90.0)).rotateX((float) Math.toRadians(time))
                .transformDirection(new Vector3f(0.0f, 1.0f, 0.0f));
        moonDirection = new Matrix4f().rotateX(lean).rotateY((float) Math.toRadians(-90.0))
                .rotateX((float) Math.toRadians(time + 180.0f)).transformDirection(new Vector3f(0.0f, 1.0f, 0.0f));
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

        // The sun.
        Matrix4f sun = new Matrix4f(modelView).rotateX(lean).rotateY((float) Math.toRadians(-90.0))
                .rotateX((float) Math.toRadians(time)).scale(SCALE);
        RenderSystem.setShaderTexture(0, SUN);
        float size = 30.0f;
        BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        out.addVertex(sun, -size, 100.0f, -size).setUv(0.0f, 0.0f);
        out.addVertex(sun, size, 100.0f, -size).setUv(1.0f, 0.0f);
        out.addVertex(sun, size, 100.0f, size).setUv(1.0f, 1.0f);
        out.addVertex(sun, -size, 100.0f, size).setUv(0.0f, 1.0f);
        BufferUploader.drawWithShader(out.buildOrThrow());

        // The moon: half a day round the same arc (on the sky's path it's opposite the sun, which on a leaning circle
        // would put it under the ground at midnight), with its phase.
        Matrix4f moon = new Matrix4f(modelView).rotateX(lean).rotateY((float) Math.toRadians(-90.0))
                .rotateX((float) Math.toRadians(time + 180.0f)).scale(SCALE);
        RenderSystem.setShaderTexture(0, MOON);
        int phase = level.getMoonPhase();
        float u0 = (phase % 4) / 4.0f;
        float v0 = (phase / 4 % 2) / 2.0f;
        float u1 = u0 + 0.25f;
        float v1 = v0 + 0.5f;
        size = 20.0f;
        out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        out.addVertex(moon, -size, 100.0f, -size).setUv(u1, v1);
        out.addVertex(moon, size, 100.0f, -size).setUv(u0, v1);
        out.addVertex(moon, size, 100.0f, size).setUv(u0, v0);
        out.addVertex(moon, -size, 100.0f, size).setUv(u1, v0);
        BufferUploader.drawWithShader(out.buildOrThrow());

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
