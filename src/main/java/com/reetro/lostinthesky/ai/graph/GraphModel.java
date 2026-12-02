package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.graph.nodes.VariableNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * A graph: its nodes and its variables. Always has exactly one {@link RootNode}. Variables are kept in an array;
 * {@link VariableNode}s and the {@link VariablePort}s they're wired into keep their index in it, and this keeps those
 * right when one is removed.
 */
public final class GraphModel {
    /** Above the middle, leaving room for the tree under it. */
    private static final int ROOT_Y = -48;

    private final RootNode root = new RootNode();
    private final List<AiNode> nodes = new ArrayList<>();
    private final List<GraphVariable> variables = new ArrayList<>();

    /** A new graph, with only a root. */
    public GraphModel() {
        root.moveTo(0, ROOT_Y);
        nodes.add(root);
    }

    public RootNode root() {
        return root;
    }

    /** All of them, the ones drawn on top last. */
    public List<AiNode> nodes() {
        return Collections.unmodifiableList(nodes);
    }

    /** False if it can't be added: it's in the graph already, is another root, or the graph is full. */
    public boolean add(AiNode node, int x, int y) {
        if (node instanceof RootNode || nodes.contains(node) || nodes.size() >= GraphFormat.MAX_NODES) {
            return false;
        }
        node.moveTo(x, y);
        nodes.add(node);
        return true;
    }

    /** Puts it somewhere else. False if it isn't in the graph. */
    public boolean move(AiNode node, int x, int y) {
        if (!nodes.contains(node)) {
            return false;
        }
        node.moveTo(x, y);
        return true;
    }

    /** Puts the nodes in this order (the same nodes), as a file had them, so writing it again gives the same bytes. */
    void reorder(List<AiNode> order) {
        if (order.size() == nodes.size() && nodes.containsAll(order)) {
            nodes.clear();
            nodes.addAll(order);
        }
    }

    /** Last in the list, so it's drawn over the others. */
    public void bringToFront(AiNode node) {
        if (nodes.remove(node)) {
            nodes.add(node);
        }
    }

    /** False if it can't be removed: it isn't in the graph, or is the root. Its wires go with it. */
    public boolean remove(AiNode node) {
        if (node == root || !nodes.remove(node)) {
            return false;
        }
        node.parent = null;
        nodes.stream().filter(other -> other.parent == node).forEach(other -> other.parent = null);
        for (AiNode other : nodes) {
            other.ports().stream().filter(port -> port.source() == node).forEach(VariablePort::disconnect);
        }
        return true;
    }

    // ---------------------------------------------------------------- the tree

    /** Why a node can't go under another. */
    public enum TreeProblem {
        /** It can't go under anything (the Root), or nothing can go under the other. */
        NO_PIN,
        /** It would end up under itself. */
        LOOP
    }

    /** The node above it, or null. */
    @Nullable
    public AiNode parent(AiNode node) {
        return node.parent;
    }

    /** The nodes under it, left to right: the order they run in. */
    public List<AiNode> children(AiNode node) {
        return nodes.stream().filter(child -> child.parent == node)
                .sorted(java.util.Comparator.comparingInt(AiNode::x).thenComparingInt(AiNode::y)).toList();
    }

    /** Null if it can go under {@code parent}; otherwise why not. */
    @Nullable
    public TreeProblem canConnect(AiNode parent, AiNode child) {
        if (!parent.kind().hasChildren() || !child.kind().hasParent() || !nodes.contains(parent) || !nodes.contains(child)) {
            return TreeProblem.NO_PIN;
        }
        for (AiNode above = parent; above != null; above = above.parent) {
            if (above == child) {
                return TreeProblem.LOOP;
            }
        }
        return null;
    }

    /** Puts {@code child} under {@code parent}, taking it from wherever it was. Null if done; otherwise why not. */
    @Nullable
    public TreeProblem connect(AiNode parent, AiNode child) {
        TreeProblem problem = canConnect(parent, child);
        if (problem == null) {
            child.parent = parent;
        }
        return problem;
    }

    /** Takes it out from under its parent. */
    public void disconnectParent(AiNode child) {
        child.parent = null;
    }

    // ---------------------------------------------------------------- variables

    public static final int MAX_VARIABLES = 64;

    /** In order: a variable's index is where it is in this list. */
    public List<GraphVariable> variables() {
        return Collections.unmodifiableList(variables);
    }

    @Nullable
    public GraphVariable variable(int index) {
        return index >= 0 && index < variables.size() ? variables.get(index) : null;
    }

    /**
     * Adds one at the end, its name made different from the others' if it has to be ("Number 2"). Answers its index, or
     * -1 if there are too many or the name isn't allowed.
     */
    public int addVariable(GraphVariable variable) {
        if (variables.size() >= MAX_VARIABLES || variables.contains(variable) || !GraphVariable.validName(variable.name())) {
            return -1;
        }
        variable.setName(freeName(variable.name()));
        variables.add(variable);
        return variables.size() - 1;
    }

    /** False if the name isn't allowed or another variable has it. */
    public boolean rename(int index, String name) {
        GraphVariable variable = variable(index);
        if (variable == null || !GraphVariable.validName(name)
                || variables.stream().anyMatch(other -> other != variable && other.name().equals(name))) {
            return false;
        }
        variable.setName(name);
        return true;
    }

    /** Removes it, its variable nodes and their wires, and moves the indexes after it down by one. */
    public boolean removeVariable(int index) {
        if (variable(index) == null) {
            return false;
        }
        List.copyOf(nodes).forEach(node -> {
            if (node instanceof VariableNode variableNode && variableNode.variable() == index) {
                remove(node);
            }
        });
        variables.remove(index);
        for (AiNode node : nodes) {
            if (node instanceof VariableNode variableNode && variableNode.variable() > index) {
                variableNode.setVariable(variableNode.variable() - 1);
            }
        }
        nodes.forEach(node -> node.ports().forEach(VariablePort::renumber));
        return true;
    }

    /** A new node for that variable. Null if there's no such variable or the graph is full. */
    @Nullable
    public VariableNode addVariableNode(int index, int x, int y) {
        if (variable(index) == null) {
            return null;
        }
        VariableNode node = new VariableNode();
        node.setVariable(index);
        return add(node, x, y) ? node : null;
    }

    /** Wires a variable node into a port. False if either isn't in the graph or the variable is the wrong type. */
    public boolean connect(VariablePort port, VariableNode source) {
        GraphVariable variable = variable(source.variable());
        if (variable == null || variable.type() != port.type() || !nodes.contains(source)
                || nodes.stream().noneMatch(node -> node.ports().contains(port))) {
            return false;
        }
        port.connect(source);
        return true;
    }

    public void disconnect(VariablePort port) {
        port.disconnect();
    }

    private String freeName(String wanted) {
        String name = wanted;
        for (int i = 2; nameTaken(name); i++) {
            String suffix = " " + i;
            name = wanted.substring(0, Math.min(wanted.length(), GraphVariable.MAX_NAME - suffix.length())).strip() + suffix;
        }
        return name;
    }

    private boolean nameTaken(String name) {
        return variables.stream().anyMatch(variable -> variable.name().equals(name));
    }
}
