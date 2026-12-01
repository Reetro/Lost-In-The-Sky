package com.reetro.lostinthesky.ai.graph;

/** What part a node plays in the tree; decides its color and where it can be connected. */
public enum NodeKind {
    /** Where the tree starts. Nothing runs it, and it runs one child. */
    ROOT(false, true);

    private final boolean parent;
    private final boolean children;

    NodeKind(boolean parent, boolean children) {
        this.parent = parent;
        this.children = children;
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
