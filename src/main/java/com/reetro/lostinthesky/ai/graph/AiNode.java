package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What every node inherits from. A node is a class that extends this (or another that does), isn't abstract and has a
 * public constructor without parameters: that's all it takes to be found and be in the palette.
 *
 * <p>Every graph has its own node objects, so a node can remember things in fields. They aren't saved.
 */
public abstract class AiNode {
    private final String type;
    private final NodeKind kind;
    private final List<VariablePort> ports = new ArrayList<>();
    /** The node above it in the tree, set by {@link GraphModel}. */
    @org.jetbrains.annotations.Nullable
    AiNode parent;
    /** The nodes under it, left to right, as the running graph has them ({@link GraphRunner#load}). */
    List<AiNode> children = List.of();
    private int x;
    private int y;
    private boolean running;

    /**
     * @param type saved in graphs and used for translations, so don't change it. Other mods put their id and a colon in
     *             front: {@code "theirmod:dance"}
     */
    protected AiNode(String type, NodeKind kind) {
        this.type = type;
        this.kind = kind;
    }

    /**
     * Adds a port on its right side that a variable of this type plugs into. Call it in a field initializer, as
     * {@code private final VariablePort target = variablePort("target", VariableType.WORLD_REF);}
     *
     * @param id saved in graphs and used for its translation, so don't change it
     */
    protected final VariablePort variablePort(String id, VariableType type) {
        VariablePort port = new VariablePort(id, type);
        ports.add(port);
        return port;
    }

    /** Its variable ports, top to bottom. */
    public final List<VariablePort> ports() {
        return Collections.unmodifiableList(ports);
    }

    // ---------------------------------------------------------------- what it does

    /**
     * Its logic. Called every game tick while it runs: from when the tree gets to it until it answers something other
     * than {@link Status#RUNNING} or something else takes over.
     */
    protected abstract Status execute(AiContext ai);

    /** Before the first {@link #execute} of a run: forget the last one here. */
    protected void onStart(AiContext ai) {
    }

    /**
     * After a run, whether it ended by itself or something else took over. That may already have acted this tick, so
     * don't drive the vehicle here.
     */
    protected void onStop(AiContext ai) {
    }

    /** For the execution engine: a tick of this node. */
    public final Status run(AiContext ai) {
        if (!running) {
            running = true;
            onStart(ai);
        }
        Status status = execute(ai);
        if (status != Status.RUNNING) {
            stop(ai);
        }
        return status;
    }

    /** For the execution engine: something else has taken over. Does nothing if it isn't running. */
    public final void stop(AiContext ai) {
        if (running) {
            running = false;
            onStop(ai);
        }
    }

    public final boolean isRunning() {
        return running;
    }

    // ---------------------------------------------------------------- what it is

    public final String type() {
        return type;
    }

    public final NodeKind kind() {
        return kind;
    }

    /** The middle of its top edge, so it doesn't shift when it gets wider. */
    public final int x() {
        return x;
    }

    /** Its top edge. */
    public final int y() {
        return y;
    }

    final void moveTo(int x, int y) {
        this.x = Math.clamp(x, -GraphFormat.MAX_POSITION, GraphFormat.MAX_POSITION);
        this.y = Math.clamp(y, -GraphFormat.MAX_POSITION, GraphFormat.MAX_POSITION);
    }
}
