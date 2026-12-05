package com.reetro.lostinthesky.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.CollisionShapePayload;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3d;

/** Draws the Collision shapes {@code /shipcollision} asks for, as lines: a box's twelve edges, or three rings round a sphere. */
@EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
public final class CollisionShapeClient {
    private static final int COLOR = 0xFF40D9FF;
    /** Ticks without an update before a shape goes: it's sent every 5. */
    private static final int LIFETIME = 8;
    /** Straight pieces per ring of a sphere. */
    private static final int RING = 48;

    private static final class Shape {
        CollisionShapePayload payload;
        int age;
    }

    /** By controller, sphere or box, and size, so a moving shape is updated rather than drawn twice. */
    private static final Map<String, Shape> SHAPES = new HashMap<>();

    private CollisionShapeClient() {
    }

    public static void handle(CollisionShapePayload payload) {
        String key = payload.controller().asLong() + ":" + payload.sphere() + ":" + payload.size();
        Shape shape = SHAPES.computeIfAbsent(key, k -> new Shape());
        shape.payload = payload;
        shape.age = 0;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!Minecraft.getInstance().isPaused()) {
            SHAPES.values().removeIf(shape -> ++shape.age > LIFETIME);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        SHAPES.clear();
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || SHAPES.isEmpty()) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        PoseStack.Pose pose = event.getPoseStack().last();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(AiRenderTypes.LINES_SEE_THROUGH);
        for (Shape shape : SHAPES.values()) {
            Vec3 c = shape.payload.center();
            double rx = shape.payload.size().x / 2.0, ry = shape.payload.size().y / 2.0, rz = shape.payload.size().z / 2.0;
            if (shape.payload.sphere()) {
                for (int plane = 0; plane < 3; plane++) {
                    Vector3d from = null;
                    for (int i = 0; i <= RING; i++) {
                        double a = Math.PI * 2.0 * i / RING;
                        double cos = Math.cos(a), sin = Math.sin(a);
                        Vector3d to = switch (plane) {
                            case 0 -> new Vector3d(c.x + cos * rx, c.y + sin * ry, c.z);
                            case 1 -> new Vector3d(c.x + cos * rx, c.y, c.z + sin * rz);
                            default -> new Vector3d(c.x, c.y + cos * ry, c.z + sin * rz);
                        };
                        if (from != null) {
                            AiLinkClient.line(lines, pose, camera, from, to, COLOR);
                        }
                        from = to;
                    }
                }
            } else {
                for (int corner = 0; corner < 8; corner++) {
                    double[] at = {(corner & 1) == 0 ? -rx : rx, (corner & 2) == 0 ? -ry : ry, (corner & 4) == 0 ? -rz : rz};
                    for (int axis = 0; axis < 3; axis++) {
                        if (at[axis] > 0) {
                            continue; // each edge once, from its low end
                        }
                        double[] end = at.clone();
                        end[axis] = -end[axis];
                        AiLinkClient.line(lines, pose, camera, new Vector3d(c.x + at[0], c.y + at[1], c.z + at[2]),
                                new Vector3d(c.x + end[0], c.y + end[1], c.z + end[2]), COLOR);
                    }
                }
            }
        }
        buffers.endBatch(AiRenderTypes.LINES_SEE_THROUGH);
    }
}
