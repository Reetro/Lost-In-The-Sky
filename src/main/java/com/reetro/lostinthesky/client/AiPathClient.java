package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.AiPathPayload;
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

/**
 * Draws the routes {@code /shippath} asks for: red lines from each controller, corner by corner, to what it's after.
 * Also each check of the way ahead: a line from the middle of the ship to where it checked, with the ship's cylinder
 * outlined there; green clear, yellow tight (slows down), orange danger (brakes, looks for a new path), magenta a leg
 * found blocked (looks for a new path).
 */
@EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
public final class AiPathClient {
    private static final int COLOR = 0xFFFF2A2A;
    /** By {@code AiPathPayload.Probe#result}. */
    private static final int[] PROBE_COLORS = {0xFF3CFF3C, 0xFFFFD02A, 0xFFFF8A00, 0xFFFF2AFF};
    /** Straight pieces per ring of the ship's cylinder. */
    private static final int RING_SEGMENTS = 24;
    /** Ticks without an update before a route disappears. */
    private static final int LIFETIME = 10;

    private static final class Route {
        List<Vec3> points = List.of();
        List<AiPathPayload.Probe> probes = List.of();
        double radius;
        double halfHeight;
        int age;
    }

    private static final Map<BlockPos, Route> ROUTES = new HashMap<>();

    private AiPathClient() {
    }

    public static void handle(AiPathPayload payload) {
        Route route = ROUTES.computeIfAbsent(payload.controller(), pos -> new Route());
        route.points = payload.points();
        route.probes = payload.probes();
        route.radius = payload.radius();
        route.halfHeight = payload.halfHeight();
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
        VertexConsumer lines = buffers.getBuffer(AiRenderTypes.LINES_SEE_THROUGH);
        ROUTES.forEach((controller, route) -> {
            Vector3d from = AiLinkClient.toWorld(controller, 0.5, 0.5, 0.5, partialTick);
            for (Vec3 point : route.points) {
                Vector3d to = new Vector3d(point.x, point.y, point.z);
                AiLinkClient.line(lines, pose, camera, from, to, COLOR);
                from = to;
            }
            for (AiPathPayload.Probe probe : route.probes) {
                int color = PROBE_COLORS[Math.floorMod(probe.result(), PROBE_COLORS.length)];
                Vector3d start = new Vector3d(probe.from().x, probe.from().y, probe.from().z);
                Vector3d end = new Vector3d(probe.to().x, probe.to().y, probe.to().z);
                AiLinkClient.line(lines, pose, camera, start, end, color);
                cylinder(lines, pose, camera, end, route.radius, route.halfHeight, color);
            }
        });
        buffers.endBatch(AiRenderTypes.LINES_SEE_THROUGH);
    }

    /** An upright cylinder round a point: rings at the top and bottom and four sides. */
    private static void cylinder(VertexConsumer lines, PoseStack.Pose pose, Vec3 camera, Vector3d middle, double radius,
                                 double halfHeight, int color) {
        if (radius <= 0.0) {
            return;
        }
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a = Math.PI * 2.0 * i / RING_SEGMENTS;
            double b = Math.PI * 2.0 * (i + 1) / RING_SEGMENTS;
            for (double dy : new double[] {-halfHeight, halfHeight}) {
                AiLinkClient.line(lines, pose, camera,
                        new Vector3d(middle.x + Math.cos(a) * radius, middle.y + dy, middle.z + Math.sin(a) * radius),
                        new Vector3d(middle.x + Math.cos(b) * radius, middle.y + dy, middle.z + Math.sin(b) * radius), color);
            }
            if (i % (RING_SEGMENTS / 4) == 0) {
                AiLinkClient.line(lines, pose, camera,
                        new Vector3d(middle.x + Math.cos(a) * radius, middle.y - halfHeight, middle.z + Math.sin(a) * radius),
                        new Vector3d(middle.x + Math.cos(a) * radius, middle.y + halfHeight, middle.z + Math.sin(a) * radius), color);
            }
        }
    }
}
