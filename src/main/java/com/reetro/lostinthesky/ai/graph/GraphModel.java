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

    /** Points one node at another (a Call Event at its event). False if either isn't in the graph. Null to unlink. */
    public boolean link(AiNode node, @Nullable AiNode target) {
        if (!nodes.contains(node) || target != null && !nodes.contains(target)) {
            return false;
        }
        node.link = target;
        return true;
    }

    /** False if it can't be removed: it isn't in the graph, or is the root. Its wires go with it. */
    public boolean remove(AiNode node) {
        if (node == root || !nodes.remove(node)) {
            return false;
        }
        node.parent = null;
        node.parentBranch = 0;
        node.link = null;
        nodes.forEach(other -> {
            if (other.link == node) {
                other.link = null;
            }
        });
        nodes.stream().filter(other -> other.parent == node).forEach(other -> {
            other.parent = null;
            other.parentBranch = 0;
        });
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

    /** Every node under it, whichever bottom pin, left to right. */
    public List<AiNode> children(AiNode node) {
        return nodes.stream().filter(child -> child.parent == node)
                .sorted(java.util.Comparator.comparingInt(AiNode::x).thenComparingInt(AiNode::y)).toList();
    }

    /** The nodes under one of its bottom pins, left to right: the order they run in. */
    public List<AiNode> children(AiNode node, int branch) {
        return children(node).stream().filter(child -> child.parentBranch == branch).toList();
    }

    /** Which of its parent's bottom pins it hangs from (0 if it has no parent). */
    public int branch(AiNode child) {
        return child.parent == null ? 0 : child.parentBranch;
    }

    /** Null if it can go under {@code parent}'s first bottom pin; otherwise why not. */
    @Nullable
    public TreeProblem canConnect(AiNode parent, AiNode child) {
        return canConnect(parent, 0, child);
    }

    /** Null if it can go under that bottom pin of {@code parent}; otherwise why not. */
    @Nullable
    public TreeProblem canConnect(AiNode parent, int branch, AiNode child) {
        if (!parent.kind().hasChildren() || !child.kind().hasParent() || !nodes.contains(parent) || !nodes.contains(child)
                || branch < 0 || branch >= parent.branches().size()) {
            return TreeProblem.NO_PIN;
        }
        for (AiNode above = parent; above != null; above = above.parent) {
            if (above == child) {
                return TreeProblem.LOOP;
            }
        }
        return null;
    }

    /** Puts {@code child} under {@code parent}'s first bottom pin, from wherever it was. Null if done; else why not. */
    @Nullable
    public TreeProblem connect(AiNode parent, AiNode child) {
        return connect(parent, 0, child);
    }

    /** Puts {@code child} under that bottom pin of {@code parent}, from wherever it was. Null if done; else why not. */
    @Nullable
    public TreeProblem connect(AiNode parent, int branch, AiNode child) {
        TreeProblem problem = canConnect(parent, branch, child);
        if (problem == null) {
            if (parent.takesOneChildPerPin()) {
                // Only one under each pin: the one there makes way.
                for (AiNode other : children(parent, branch)) {
                    if (other != child) {
                        disconnectParent(other);
                    }
                }
            }
            child.parent = parent;
            child.parentBranch = branch;
        }
        return problem;
    }

    /** Takes it out from under its parent. */
    public void disconnectParent(AiNode child) {
        child.parent = null;
        child.parentBranch = 0;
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
        if (variables.size() >= MAX_VARIABLES || variables.contains(variable) || !GraphVariable.validName(variable.name())
                || variable.type() == VariableType.ANY) {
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
        if (variable == null || !port.type().accepts(variable.type()) || !nodes.contains(source)
                || nodes.stream().noneMatch(node -> node.ports().contains(port))) {
            return false;
        }
        port.connect(source);
        return true;
    }

    /**
     * Wires another node's output into a port. False if either isn't in the graph, they're the same node, there's no
     * such output, or it's the wrong type.
     */
    public boolean connect(VariablePort port, AiNode source, int output) {
        if (output < 0 || output >= source.outputs().size() || !port.type().accepts(source.outputs().get(output).type())
                || !nodes.contains(source) || source.ports().contains(port)
                || nodes.stream().noneMatch(node -> node.ports().contains(port))) {
            return false;
        }
        port.connect(source, output);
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
