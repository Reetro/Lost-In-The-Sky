package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.graph.nodes.VariableNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * Copy and paste of nodes. What's copied is a little graph of its own (its root unused): the nodes, the tree links and
 * wires between them, and the variables their variable nodes stand for. As text it's a graph code, so it can go on the
 * system clipboard, into another controller's graph, or to someone else.
 */
public final class GraphClipboard {
    private GraphClipboard() {
    }

    /**
     * Where a node is put in a copy when it wasn't selected but a copied node points at it (a Call Event's event): a
     * reference. On paste it's matched to one of the same type and title already there, and only added if there's none.
     */
    private static final int REFERENCE_Y = -GraphFormat.MAX_POSITION;

    /** It's only in the copy because a copied node points at it ({@link #REFERENCE_Y}). */
    public static boolean isReference(AiNode node) {
        return node.y() == REFERENCE_Y;
    }

    /** A graph of copies of these nodes (not the root) and what's between them. Null if there's nothing to copy. */
    @Nullable
    public static GraphModel copy(GraphModel graph, Collection<AiNode> selected) {
        List<AiNode> nodes = graph.nodes().stream().filter(node -> selected.contains(node) && node != graph.root()).toList();
        if (nodes.isEmpty()) {
            return null;
        }
        GraphModel copy = new GraphModel();
        List<AiNode> withTargets = new ArrayList<>(nodes);
        for (AiNode node : nodes) {
            AiNode target = node.linked();
            if (target != null && target != graph.root() && !withTargets.contains(target)) {
                withTargets.add(target);
            }
        }
        List<AiNode> added = add(graph, withTargets, copy, 0, 0);
        // The ones only there as references, moved out of the way where paste knows them.
        for (int i = nodes.size(); i < withTargets.size() && i < added.size(); i++) {
            copy.move(added.get(i), added.get(i).x(), REFERENCE_Y);
        }
        return copy;
    }

    /** As text, world refs and all: a graph code. */
    public static String toText(GraphModel copied) {
        return GraphFormat.toCode(copied, true);
    }

    /** What {@link #toText} made (or any graph code), or null if that isn't one. */
    @Nullable
    public static GraphModel fromText(String text) {
        try {
            return GraphFormat.fromCode(text);
        } catch (GraphFormatException e) {
            return null;
        }
    }

    /**
     * Puts copies of what was copied into {@code graph}, moved by dx/dy, wired as they were. Variables are matched by
     * name and type, and added if the graph doesn't have them. Answers the new nodes; fewer than were copied if the graph
     * filled up (or a variable couldn't be added).
     */
    public static List<AiNode> paste(GraphModel graph, GraphModel copied, int dx, int dy) {
        List<AiNode> nodes = copied.nodes().stream().filter(node -> node != copied.root()).toList();
        return add(copied, nodes, graph, dx, dy);
    }

    /** Where the pasted nodes start: the top left of what was copied, references left out. */
    public static int[] topLeft(GraphModel copied) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        for (AiNode node : copied.nodes()) {
            if (node != copied.root() && !isReference(node)) {
                minX = Math.min(minX, node.x());
                minY = Math.min(minY, node.y());
            }
        }
        return new int[]{minX == Integer.MAX_VALUE ? 0 : minX, minY == Integer.MAX_VALUE ? 0 : minY};
    }

    /** Copies {@code nodes} of {@code from} into {@code into}, with the links, wires and variables between them. */
    private static List<AiNode> add(GraphModel from, List<AiNode> nodes, GraphModel into, int dx, int dy) {
        Map<Integer, Integer> variables = new java.util.HashMap<>();
        Map<AiNode, AiNode> made = new IdentityHashMap<>();
        List<AiNode> added = new ArrayList<>();
        int[] start = topLeft(from);
        for (AiNode node : nodes) {
            if (isReference(node)) {
                // One already there with its type and title stands in; else it's added near the rest.
                AiNode there = into.nodes().stream().filter(other -> other.type().equals(node.type())
                        && other.title().equals(node.title()) && !made.containsValue(other)).findFirst().orElse(null);
                if (there != null) {
                    made.put(node, there);
                    continue;
                }
            }
            int x = isReference(node) ? start[0] + dx - 160 : node.x() + dx;
            int y = isReference(node) ? start[1] + dy : node.y() + dy;
            AiNode fresh;
            if (node instanceof VariableNode variableNode) {
                int index = variable(from, variableNode.variable(), into, variables);
                if (index < 0) {
                    continue;
                }
                VariableNode made2 = new VariableNode();
                made2.setVariable(index);
                fresh = made2;
            } else {
                fresh = NodeTypes.create(node.type());
                if (fresh == null) {
                    continue;
                }
            }
            if (!into.add(fresh, x, y)) {
                break; // full
            }
            for (int i = 0; i < Math.min(node.ports().size(), fresh.ports().size()); i++) {
                fresh.ports().get(i).value().setValue(node.ports().get(i).value());
            }
            for (int i = 0; i < Math.min(node.choices().size(), fresh.choices().size()); i++) {
                fresh.choices().get(i).select(node.choices().get(i).selected());
            }
            fresh.setTitle(node.title());
            made.put(node, fresh);
            added.add(fresh);
        }
        for (Map.Entry<AiNode, AiNode> entry : made.entrySet()) {
            AiNode node = entry.getKey();
            if (!added.contains(entry.getValue())) {
                continue; // a reference that stood for one already there: leave that one as it is
            }
            // A Call Event goes with its event if that was copied too, else with an event of the same name there.
            AiNode linkedTo = node.linked();
            if (linkedTo != null) {
                into.link(entry.getValue(), made.get(linkedTo));
            }
            AiNode parent = from.parent(node);
            if (parent != null && made.containsKey(parent)) {
                into.connect(made.get(parent), from.branch(node), entry.getValue());
            }
            for (int i = 0; i < Math.min(node.ports().size(), entry.getValue().ports().size()); i++) {
                VariablePort port = node.ports().get(i);
                AiNode source = port.source();
                if (source == null || !made.containsKey(source)) {
                    continue;
                }
                VariablePort target = entry.getValue().ports().get(i);
                if (port.output() >= 0) {
                    into.connect(target, made.get(source), port.output());
                } else if (made.get(source) instanceof VariableNode variableNode) {
                    into.connect(target, variableNode);
                }
            }
        }
        return added;
    }

    /** The index in {@code into} of a variable of {@code from}: one with its name and type, or a new copy; -1 if full. */
    private static int variable(GraphModel from, int index, GraphModel into, Map<Integer, Integer> done) {
        Integer known = done.get(index);
        if (known != null) {
            return known;
        }
        GraphVariable wanted = from.variable(index);
        if (wanted == null) {
            return -1;
        }
        int found = -1;
        for (int i = 0; i < into.variables().size(); i++) {
            GraphVariable have = into.variables().get(i);
            if (have.name().equals(wanted.name()) && have.type() == wanted.type()) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            GraphVariable copy = new GraphVariable(wanted.name(), wanted.type());
            copy.setValue(wanted);
            found = into.addVariable(copy);
        }
        done.put(index, found);
        return found;
    }
}
