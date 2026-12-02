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
    @Nullable
    private VariableNode source;

    VariablePort(String id, VariableType type) {
        this.id = id;
        this.type = type;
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
        return isConnected() ? ai.variable(variable) : value;
    }

    /** Saved and used for its translation: never change it. */
    public String id() {
        return id;
    }

    public VariableType type() {
        return type;
    }

    /** The index of the connected variable, or -1. */
    public int variable() {
        return variable;
    }

    public boolean isConnected() {
        return source != null;
    }

    /** The variable node its wire comes from, or null. */
    @Nullable
    public VariableNode source() {
        return source;
    }

    void connect(VariableNode source) {
        this.source = source;
        variable = source.variable();
    }

    void disconnect() {
        source = null;
        variable = -1;
    }

    /** The variable's index has changed, because one before it was removed. */
    void renumber() {
        if (source != null) {
            variable = source.variable();
        }
    }
}
