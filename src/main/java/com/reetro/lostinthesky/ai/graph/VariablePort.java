package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.graph.nodes.VariableNode;
import org.jetbrains.annotations.Nullable;

/**
 * A pin on the side of a node that a variable plugs into. Only variables of its {@link #type()} fit. Once one is
 * connected the port keeps the variable's index in {@link GraphModel#variables()}. Read it in {@code execute} with
 * {@code port.get(ai)}: the wired-in variable, or the port's own {@link #value()} if none is.
 *
 * <p>Made with {@code variablePort} in a node's constructor. Connect and disconnect with {@link GraphModel}.
 */
public final class VariablePort {
    private final String id;
    private final VariableType type;
    /** Its own value: what it gives while no variable is wired in. Set it in the editor, or as a default in code. */
    private final GraphVariable value;
    private int variable = -1;
    /** What's wired in: a {@link VariableNode}, or a node whose {@link #output} it is. */
    @Nullable
    private AiNode source;
    /** The output of {@link #source} it comes from, or -1 for a variable node. */
    private int output = -1;

    private final boolean onTop;

    VariablePort(String id, VariableType type, boolean onTop) {
        this.id = id;
        this.type = type;
        this.onTop = onTop;
        value = new GraphVariable(id, type);
    }

    /** Its own value, used while nothing is wired in. A node may set a default on it in its constructor. */
    public GraphVariable value() {
        return value;
    }

    /**
     * What it gives: the wired-in variable if there is one, else its own value. Null only if a variable is wired in
     * that the context doesn't have.
     */
    @org.jetbrains.annotations.Nullable
    public GraphVariable get(AiContext ai) {
        if (source != null && output >= 0) {
            return source.outputs().get(output).value();
        }
        return isConnected() ? ai.variable(variable) : value;
    }

    /** Saved and used for its translation: never change it. */
    public String id() {
        return id;
    }

    public VariableType type() {
        return type;
    }

    /** Its pin is on the node's top edge, beside the tree pin, so what feeds it comes from above (Set Variable). */
    public boolean onTop() {
        return onTop;
    }

    /** The index of the connected variable, or -1. */
    public int variable() {
        return variable;
    }

    public boolean isConnected() {
        return source != null;
    }

    /** The node its wire comes from (a variable node, or one of whose outputs it is), or null. */
    @Nullable
    public AiNode source() {
        return source;
    }

    /** The output of {@link #source()} it's wired to, or -1 if it's a variable node (or nothing). */
    public int output() {
        return output;
    }

    void connect(VariableNode source) {
        this.source = source;
        output = -1;
        variable = source.variable();
    }

    void connect(AiNode source, int output) {
        this.source = source;
        this.output = output;
        variable = -1;
    }

    void disconnect() {
        source = null;
        output = -1;
        variable = -1;
    }

    /** The variable's index has changed, because one before it was removed. */
    void renumber() {
        if (source instanceof VariableNode variableNode) {
            variable = variableNode.variable();
        }
    }
}
