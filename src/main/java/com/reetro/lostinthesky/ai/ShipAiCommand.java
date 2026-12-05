package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.joml.Vector3d;

/** {@code /shipai}: what the nearest AI controller knows and is doing, in chat and the log. For finding out why. */
@EventBusSubscriber(modid = "lost_in_the_sky")
public final class ShipAiCommand {
    private ShipAiCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("shipai").requires(source -> source.hasPermission(2))
                .executes(context -> report(context.getSource())));
    }

    private static int report(CommandSourceStack source) {
        Vec3 at = source.getPosition();
        AiControllerBlockEntity nearest = null;
        double best = 64.0 * 64.0;
        for (AiControllerBlockEntity controller : List.copyOf(AiControllerBlockEntity.SERVER_CONTROLLERS)) {
            if (controller.isRemoved() || controller.getLevel() != source.getLevel()) {
                continue;
            }
            Vector3d pos = controller.vehicle().controllerPosition();
            double distance = at.distanceToSqr(pos.x, pos.y, pos.z);
            if (distance < best) {
                best = distance;
                nearest = controller;
            }
        }
        if (nearest == null) {
            source.sendFailure(Component.literal("No AI controller within 64 blocks"));
            return 0;
        }
        AiBrain brain = nearest.brain();
        AiVehicle vehicle = nearest.vehicle();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(java.util.Locale.ROOT, "controller: on %s, powered %s, on ship %s, locked %s, top speed %.1f",
                brain.isOn(), nearest.isPowered(), vehicle.isOnShip(), vehicle.locked(), nearest.topSpeed()));
        GraphModel graph = nearest.runner().graph();
        if (graph == null) {
            lines.add("graph: none (" + nearest.graph().length + " bytes saved)");
        } else {
            List<String> running = new ArrayList<>();
            for (AiNode node : graph.nodes()) {
                if (node.isRunning()) {
                    running.add(node.type());
                }
            }
            lines.add("graph: " + graph.nodes().size() + " nodes, running " + running
                    + ", under root " + graph.children(graph.root()).stream().map(AiNode::type).toList());
        }
        lines.add("last: " + brain.lastReport());
        lines.addAll(vehicle.report());
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(line), false);
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[shipai] {}", line);
        }
        return 1;
    }
}
