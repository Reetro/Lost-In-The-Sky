package com.reetro.lostinthesky.ai.graph;

/** A node of a graph. Every type of node is a class of its own. */
public abstract class AiNode {
    private final String type;
    private final NodeKind kind;
    private int x;
    private int y;

    /** @param type saved in graphs and used for translations, so don't change it */
    protected AiNode(String type, NodeKind kind) {
        this.type = type;
        this.kind = kind;
    }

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
        this.x = x;
        this.y = y;
    }
}
