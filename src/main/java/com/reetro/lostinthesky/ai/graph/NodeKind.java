package com.reetro.lostinthesky.ai.graph;

/** What part a node plays in the tree; decides its color and where it can be connected. */
public enum NodeKind {
    /** Where the tree starts. Nothing runs it, and it runs one child. */
    ROOT(false, true, false),
    /** Does something. */
    TASK(true, true, true),
    /** Stands for a variable ({@code VariableNode}); made by dragging one onto the canvas. */
    VARIABLE(false, false, false);

    private final boolean parent;
    private final boolean children;
    private final boolean listed;

    NodeKind(boolean parent, boolean children, boolean listed) {
        this.parent = parent;
        this.children = children;
        this.listed = listed;
    }

    /** Its nodes are in the palette. */
    public boolean listed() {
        return listed;
    }

    /** It can be put under another node: it has a pin on top. */
    public boolean hasParent() {
        return parent;
    }

    /** Other nodes can be put under it: it has a pin at the bottom. */
    public boolean hasChildren() {
        return children;
    }
}
