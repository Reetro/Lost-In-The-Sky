package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.NodeTypes;
import java.util.Locale;
import org.jetbrains.annotations.Nullable;

/**
 * The rules for event names (Justin): no two events in a graph have the same name, and no event is called the same as a
 * task (Wait, Follow, "Call Attack"...). An event's name is its title, or its type's name if it hasn't been given one.
 * Case and spaces round it don't count.
 */
final class EventNames {
    private EventNames() {
    }

    /** What it's called on the canvas. */
    static String name(AiNode node) {
        if (!node.title().isEmpty()) {
            return node.title();
        }
        return node.shownTitle() != null ? node.shownTitle() : NodeText.title(node.type()).getString();
    }

    private static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    /** Why {@code event} can't be called that in this graph (a translation key), or null if it can. */
    @Nullable
    static String problem(GraphModel graph, AiNode event, String name) {
        String wanted = key(name);
        if (wanted.isEmpty()) {
            return "gui.lost_in_the_sky.graph.event_name.empty";
        }
        for (AiNode other : graph.nodes()) {
            if (other == event) {
                continue;
            }
            if (other.kind() == NodeKind.EVENT && key(name(other)).equals(wanted)) {
                return "gui.lost_in_the_sky.graph.event_name.taken";
            }
            if (other.kind() == NodeKind.TASK && key(name(other)).equals(wanted)) {
                return "gui.lost_in_the_sky.graph.event_name.task";
            }
        }
        // Every task there is, not only the ones in this graph.
        for (NodeTypes.NodeType type : NodeTypes.all()) {
            if (type.kind() == NodeKind.TASK && key(NodeText.title(type.type()).getString()).equals(wanted)) {
                return "gui.lost_in_the_sky.graph.event_name.task";
            }
        }
        // A call to another event would be named "Call <name>": the event can't take that name either.
        for (AiNode other : graph.nodes()) {
            if (other != event && other.kind() == NodeKind.EVENT && key("Call " + name(other)).equals(wanted)) {
                return "gui.lost_in_the_sky.graph.event_name.task";
            }
        }
        return null;
    }

    /** Gives a new event a name no other has ("Collision 2"), if its own is taken. */
    static void makeFree(GraphModel graph, AiNode event) {
        if (event.kind() != NodeKind.EVENT) {
            return;
        }
        String base = name(event);
        if (problem(graph, event, base) == null) {
            return;
        }
        for (int i = 2; i < 1000; i++) {
            String suffix = " " + i;
            String candidate = base.substring(0, Math.min(base.length(), AiNode.MAX_TITLE - suffix.length())).strip() + suffix;
            if (problem(graph, event, candidate) == null) {
                event.setTitle(candidate);
                return;
            }
        }
    }
}
