package com.reetro.lostinthesky.ai;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.AiPathPayload;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

/**
 * {@code /shippath [on|off]}: draws the routes AI controllers are flying, and the checks of the way ahead their
 * {@link PathFollower} makes, for the player who turned it on.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID)
public final class AiPathDebug {
    /** Game ticks between updates. */
    private static final int INTERVAL = 2;
    private static final Set<UUID> VIEWERS = new HashSet<>();

    private AiPathDebug() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("shippath")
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
                () -> Component.translatable("commands.lost_in_the_sky.shippath." + (on ? "on" : "off")), false);
        return 1;
    }

    /** Called by each driving controller every game tick. */
    static void send(ServerLevel level, BlockPos controller, PathFollower pilot, Vector3d target) {
        if (VIEWERS.isEmpty() || level.getGameTime() % INTERVAL != 0) {
            return;
        }
        List<Vec3> points = new ArrayList<>();
        for (Vector3d point : pilot.remaining()) {
            points.add(new Vec3(point.x, point.y, point.z));
        }
        if (points.isEmpty()) {
            explain(level, "searching");
            return;
        }
        // Without a way there the route just ends: a line on to the target would run through whatever's in between.
        if (!pilot.noWay()) {
            points.add(new Vec3(target.x, target.y, target.z));
        }
        List<AiPathPayload.Probe> probes = new ArrayList<>();
        for (PathFollower.Probe probe : pilot.probes()) {
            probes.add(new AiPathPayload.Probe(new Vec3(probe.from().x, probe.from().y, probe.from().z),
                    new Vec3(probe.to().x, probe.to().y, probe.to().z), probe.result().ordinal()));
        }
        AiPathPayload payload = new AiPathPayload(controller, points, probes, (float) pilot.radius(), (float) pilot.halfHeight());
        for (ServerPlayer player : level.players()) {
            if (VIEWERS.contains(player.getUUID())) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /** A plane's route through the air (from where it is), drawn the same way. */
    static void sendRoute(ServerLevel level, BlockPos controller, Vector3d at, List<Vector3d> route, double radius) {
        if (VIEWERS.isEmpty() || level.getGameTime() % INTERVAL != 0 || route.isEmpty()) {
            return;
        }
        List<Vec3> points = new ArrayList<>();
        points.add(new Vec3(at.x, at.y, at.z));
        for (Vector3d point : route) {
            points.add(new Vec3(point.x, point.y, point.z));
        }
        AiPathPayload payload = new AiPathPayload(controller, points, List.of(), (float) radius, (float) radius);
        for (ServerPlayer player : level.players()) {
            if (VIEWERS.contains(player.getUUID())) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /** Tells whoever is watching why there's no route to see. */
    static void explain(ServerLevel level, String reason, Object... values) {
        if (VIEWERS.isEmpty() || level.getGameTime() % 20 != 0) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (VIEWERS.contains(player.getUUID())) {
                player.displayClientMessage(Component.translatable("commands.lost_in_the_sky.shippath." + reason, values), true);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        VIEWERS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        VIEWERS.clear();
    }
}
