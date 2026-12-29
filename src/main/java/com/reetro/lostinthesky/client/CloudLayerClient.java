package com.reetro.lostinthesky.client;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.CloudLayerPayload;
import java.util.List;
import net.minecraft.client.renderer.FogRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * The cloud layers the server sent ({@link CloudLayerPayload}): in place of Minecraft's own clouds in the overworld,
 * a thick blocky haze to the horizon ({@link HazeLayer}: a sheet painted after the sky, a deck of cloud blocks with the world's depth; {@link SkyEffects} keeps Minecraft's own from drawing); past that, with Distant
 * Horizons, a solid deck in its own rendering ({@link DistantHorizonsClouds}). Inside a layer, thick fog in its colour.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
public final class CloudLayerClient {
    private static volatile List<CloudLayerPayload.Cloud> clouds = List.of();
    /** Fog inside a layer reaches this far (blocks), and fades in over this much at its edges. */
    private static final float INSIDE_FOG = 20.0f;
    private static final float FOG_EDGE = 8.0f;

    private CloudLayerClient() {
    }

    public static void handle(CloudLayerPayload payload) {
        clouds = payload.clouds();
        if (ModList.get().isLoaded("distanthorizons")) {
            DistantHorizonsClouds.changed(clouds);
        }
    }

    /** The camera is under every cloud layer (the sky's own sun and moon are hidden, {@link LowSky} draws them). */
    public static boolean underClouds() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc.level != null && mc.level.effects() instanceof SkyEffects
                && LowSky.under(clouds, mc.gameRenderer.getMainCamera().getPosition().y);
    }

    public static List<CloudLayerPayload.Cloud> clouds() {
        return clouds;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clouds = List.of();
        HazeLayer.reset();
        if (ModList.get().isLoaded("distanthorizons")) {
            DistantHorizonsClouds.changed(clouds);
        }
    }

    /** How deep inside a layer the camera is: 0 outside, 1 a full {@link #FOG_EDGE} in from its edges. */
    private static float inside(double y, CloudLayerPayload.Cloud cloud) {
        double from = y - cloud.base();
        double to = cloud.base() + cloud.thickness() - y;
        return (float) Math.clamp(Math.min(from, to) / FOG_EDGE, 0.0, 1.0);
    }

    /** The haze, in the world's own rendering, so it's drawn whichever renderer draws the clouds. */
    @SubscribeEvent
    public static void onRenderLevel(net.neoforged.neoforge.client.event.RenderLevelStageEvent event) {
        if (clouds.isEmpty()) {
            LowSky.none();
            return;
        }
        net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage stage = event.getStage();
        net.minecraft.world.phys.Vec3 cam = event.getCamera().getPosition();
        if (stage == net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_SKY) {
            HazeLayer.renderSheet(clouds, cam.y, event.getModelViewMatrix(), event.getProjectionMatrix());
            net.minecraft.client.multiplayer.ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
            if (level != null && LowSky.under(clouds, cam.y)) {
                LowSky.render(level, clouds, cam.y, event.getPartialTick().getGameTimeDeltaPartialTick(false),
                        event.getModelViewMatrix(), event.getProjectionMatrix());
            } else {
                LowSky.none();
            }
        } else if (stage == net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            HazeLayer.renderDeck(clouds, cam.x, cam.y, cam.z, event.getModelViewMatrix(), event.getProjectionMatrix());
        }
    }

    @SubscribeEvent
    public static void onFog(ViewportEvent.RenderFog event) {
        double y = event.getCamera().getPosition().y;
        for (CloudLayerPayload.Cloud cloud : clouds) {
            float in = inside(y, cloud);
            if (in <= 0.0f || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) {
                continue;
            }
            float far = event.getFarPlaneDistance() + (INSIDE_FOG - event.getFarPlaneDistance()) * in;
            event.setNearPlaneDistance(event.getNearPlaneDistance() * (1.0f - in));
            event.setFarPlaneDistance(Math.max(far, 4.0f));
            event.setCanceled(true);
            return;
        }
    }

    @SubscribeEvent
    public static void onFogColor(ViewportEvent.ComputeFogColor event) {
        double y = event.getCamera().getPosition().y;
        for (CloudLayerPayload.Cloud cloud : clouds) {
            float in = inside(y, cloud);
            if (in <= 0.0f) {
                continue;
            }
            float shade = (float) (0.75 + 0.25 * Math.clamp((y - cloud.base()) / cloud.thickness(), 0.0, 1.0));
            float r = (cloud.color() >> 16 & 0xFF) / 255.0f * shade;
            float g = (cloud.color() >> 8 & 0xFF) / 255.0f * shade;
            float b = (cloud.color() & 0xFF) / 255.0f * shade;
            event.setRed(event.getRed() + (r - event.getRed()) * in);
            event.setGreen(event.getGreen() + (g - event.getGreen()) * in);
            event.setBlue(event.getBlue() + (b - event.getBlue()) * in);
            return;
        }
    }

    /** The overworld's sky effects; with Distant Horizons, its far cloud deck once the game starts. */
    @EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
    public static final class Setup {
        private Setup() {
        }

        /** The overworld's sky effects, with its clouds swapped for the cloud layers. */
        @SubscribeEvent
        public static void onRegisterEffects(net.neoforged.neoforge.client.event.RegisterDimensionSpecialEffectsEvent event) {
            event.register(net.minecraft.world.level.dimension.BuiltinDimensionTypes.OVERWORLD_EFFECTS, new SkyEffects());
        }

        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent event) {
            if (ModList.get().isLoaded("distanthorizons")) {
                event.enqueueWork(DistantHorizonsClouds::init);
            }
        }
    }
}
