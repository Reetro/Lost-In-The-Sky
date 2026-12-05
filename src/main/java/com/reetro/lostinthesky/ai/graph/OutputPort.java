package com.reetro.lostinthesky.ai.graph;

/**
 * A pin on the left of a node that gives out a value, for wiring into other nodes' {@link VariablePort}s like a variable.
 * The node sets {@link #value()} while it runs (a Collision node puts the entity that entered there); whatever reads it
 * gets what it was last set to. Not saved.
 *
 * <p>Made with {@code output(id, type)} in a node's field initializer.
 */
public final class OutputPort {
    private final String id;
    private final VariableType type;
    private GraphVariable value;
    @org.jetbrains.annotations.Nullable
    private final String branch;

    OutputPort(String id, VariableType type, @org.jetbrains.annotations.Nullable String branch) {
        this.id = id;
        this.type = type;
        this.branch = branch;
        value = new GraphVariable(id, type);
    }

    /**
     * The bottom pin it goes with (its id), drawn next to it, such as a Collision node's Entered beside On Enter; null
     * for an ordinary one, on the node's left side.
     */
    @org.jetbrains.annotations.Nullable
    public String branch() {
        return branch;
    }

    /** Saved and used for its translation: never change it. */
    public String id() {
        return id;
    }

    public VariableType type() {
        return type;
    }

    /** What it gives out now. For an {@link VariableType#ANY} output, of whatever type was last put in it. */
    public GraphVariable value() {
        return value;
    }

    /** Gives this out from now on (a copy). False, and nothing changed, if it's the wrong type for this output. */
    public boolean set(GraphVariable from) {
        if (type == VariableType.ANY) {
            GraphVariable copy = new GraphVariable(id, from.type());
            copy.setValue(from);
            value = copy;
            return true;
        }
        return value.setValue(from);
    }
}
