package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.ShipPathPayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3d;

/** Draws the routes {@code /shippath} asks for: red lines from each brain, corner by corner, to what it's after. */
@EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
public final class ShipPathClient {
    private static final int COLOR = 0xFFFF2A2A;
    /** Ticks without an update before a route disappears. */
    private static final int LIFETIME = 10;

    private static final class Route {
        List<Vec3> points = List.of();
        int age;
    }

    private static final Map<BlockPos, Route> ROUTES = new HashMap<>();

    private ShipPathClient() {
    }

    public static void handle(ShipPathPayload payload) {
        Route route = ROUTES.computeIfAbsent(payload.brain(), pos -> new Route());
        route.points = payload.points();
        route.age = 0;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!Minecraft.getInstance().isPaused()) {
            ROUTES.values().removeIf(route -> ++route.age > LIFETIME);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ROUTES.clear();
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ROUTES.isEmpty()) {
            return;
        }
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        PoseStack.Pose pose = event.getPoseStack().last();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(ShipBrainRenderTypes.LINES_SEE_THROUGH);
        ROUTES.forEach((brain, route) -> {
            Vector3d from = ShipBrainLinkClient.toWorld(brain, 0.5, 0.5, 0.5, partialTick);
            for (Vec3 point : route.points) {
                Vector3d to = new Vector3d(point.x, point.y, point.z);
                ShipBrainLinkClient.line(lines, pose, camera, from, to, COLOR);
                from = to;
            }
        });
        buffers.endBatch(ShipBrainRenderTypes.LINES_SEE_THROUGH);
    }
}
