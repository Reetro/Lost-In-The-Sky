package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphFormat;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.GraphRunner;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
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
                .executes(context -> report(context.getSource()))
                .then(Commands.literal("relearn").executes(context -> relearn(context.getSource()))));
        event.getDispatcher().register(Commands.literal("shipnode").requires(source -> source.hasPermission(2))
                .executes(context -> runningNodes(context.getSource())));
    }

    /** {@code /shipai relearn}: the nearest controller forgets what its controls do, and tests them again. */
    private static int relearn(CommandSourceStack source) {
        AiControllerBlockEntity nearest = nearest(source);
        if (nearest == null) {
            source.sendFailure(Component.literal("No AI controller within 64 blocks"));
            return 0;
        }
        nearest.vehicle().forgetControls();
        nearest.setChanged();
        source.sendSuccess(() -> Component.literal("It has forgotten what its controls do, and tests them again when it's on"), false);
        return 1;
    }

    /**
     * {@code /shipnode}: what the nearest controller's graph is doing right now, as paths from where each run starts
     * down to the node actually running: the main tree, and each event running alongside it.
     */
    private static int runningNodes(CommandSourceStack source) {
        AiControllerBlockEntity nearest = nearest(source);
        if (nearest == null) {
            source.sendFailure(Component.literal("No AI controller within 64 blocks"));
            return 0;
        }
        GraphModel graph = nearest.runner().graph();
        List<Component> lines = new ArrayList<>();
        if (graph == null) {
            lines.add(Component.literal("No graph"));
        } else if (!nearest.brain().canRun()) {
            lines.add(Component.literal("Not running: " + nearest.brain().lastReport()));
        } else {
            lines.add(Component.literal("Main: ").append(path(graph.root())));
            for (GraphRunner.RunningEvent event : nearest.runner().runningEvents()) {
                MutableComponent line = Component.literal("Event: ").append(title(event.node()))
                        .append(" (").append(Component.translatable(branchKey(event.node(), event.branch()))).append(")");
                event.nodes().stream().filter(AiNode::isRunning).findFirst()
                        .ifPresent(node -> line.append(" > ").append(path(node)));
                lines.add(line);
            }
            if (nearest.runner().waitingEvents() > 0) {
                lines.add(Component.literal(nearest.runner().waitingEvents() + " event(s) waiting their turn"));
            }
        }
        for (Component line : lines) {
            source.sendSuccess(() -> line, false);
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[shipnode] {}", line.getString());
        }
        return 1;
    }

    /** This node, then the running one under it, and so on down. "nothing running" if it isn't. */
    private static MutableComponent path(AiNode start) {
        if (!start.isRunning()) {
            return Component.literal("nothing running (between runs, or holding still)");
        }
        MutableComponent path = title(start);
        AiNode at = start;
        for (int depth = 0; depth < GraphFormat.MAX_NODES; depth++) {
            AiNode next = at.runningChild();
            if (next == null) {
                break;
            }
            path.append(" > ").append(title(next));
            at = next;
        }
        return path;
    }

    private static MutableComponent title(AiNode node) {
        if (!node.title().isEmpty()) {
            return Component.literal(node.title());
        }
        if (node.shownTitle() != null) {
            return Component.literal(node.shownTitle());
        }
        String type = node.type();
        return Component.translatable("node." + (type.contains(":") ? type.replace(':', '.') : "lost_in_the_sky." + type));
    }

    private static String branchKey(AiNode node, int branch) {
        String type = node.type();
        return "node." + (type.contains(":") ? type.replace(':', '.') : "lost_in_the_sky." + type) + ".branch."
                + node.branches().get(branch);
    }

    @org.jetbrains.annotations.Nullable
    private static AiControllerBlockEntity nearest(CommandSourceStack source) {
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
        return nearest;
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
