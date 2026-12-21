package com.reetro.lostinthesky.ai;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.reetro.lostinthesky.network.CollisionShapePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.joml.Vector3dc;

/**
 * {@code /shipcollision [on|off]}: shows the players who turn it on the shapes of the Collision nodes of AI controllers
 * near them, drawn as lines ({@code CollisionShapeClient}).
 */
@EventBusSubscriber(modid = "lost_in_the_sky")
public final class CollisionDebug {
    private static final Set<UUID> VIEWERS = new HashSet<>();
    /** How far away a viewer sees shapes. */
    private static final double RANGE = 128.0;

    private CollisionDebug() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("shipcollision")
                .requires(source -> source.hasPermission(2))
                .executes(context -> set(context, !VIEWERS.contains(context.getSource().getPlayerOrException().getUUID())))
                .then(Commands.literal("on").executes(context -> set(context, true)))
                .then(Commands.literal("off").executes(context -> set(context, false))));
    }

    private static int set(CommandContext<CommandSourceStack> context, boolean on) throws CommandSyntaxException {
        UUID player = context.getSource().getPlayerOrException().getUUID();
        if (on) {
            VIEWERS.add(player);
        } else {
            VIEWERS.remove(player);
        }
        context.getSource().sendSuccess(
                () -> Component.translatable("commands.lost_in_the_sky.shipcollision." + (on ? "on" : "off")), false);
        return 1;
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        VIEWERS.remove(event.getEntity().getUUID());
    }

    /** Sends a Raycast node's line to whoever is watching nearby: where it went, and where it hit (null: nothing). */
    static void showRay(ServerLevel level, BlockPos controller, Vec3 from, Vec3 to, @org.jetbrains.annotations.Nullable Vec3 hit) {
        if (VIEWERS.isEmpty()) {
            return;
        }
        com.reetro.lostinthesky.network.RaycastLinePayload payload = new com.reetro.lostinthesky.network.RaycastLinePayload(
                controller, from, to, hit != null, hit == null ? to : hit);
        for (ServerPlayer player : level.players()) {
            if (VIEWERS.contains(player.getUUID()) && player.distanceToSqr(from) <= RANGE * RANGE) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /** Sends a shape to whoever is watching nearby, to be drawn as lines. Called by Collision nodes whenever they look. */
    static void show(ServerLevel level, BlockPos controller, Vector3dc center, boolean sphere, Vector3dc size) {
        if (VIEWERS.isEmpty()) {
            return;
        }
        CollisionShapePayload payload = new CollisionShapePayload(controller, new Vec3(center.x(), center.y(), center.z()),
                sphere, new Vec3(size.x(), size.y(), size.z()));
        for (ServerPlayer player : level.players()) {
            if (VIEWERS.contains(player.getUUID()) && player.distanceToSqr(center.x(), center.y(), center.z()) <= RANGE * RANGE) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }
}
