package com.reetro.lostinthesky.ai.graph;

import java.util.List;

/**
 * A node that runs the nodes under it: which ones, and in what order, is up to it. Its children are left to right, as
 * they are on the canvas. A child that's started is stopped when this one is.
 */
public abstract class CompositeNode extends AiNode {
    protected CompositeNode(String type) {
        super(type, NodeKind.COMPOSITE);
    }

    CompositeNode(String type, NodeKind kind) {
        super(type, kind);
    }

    /** The nodes under it, left to right. */
    protected final List<AiNode> children() {
        return children;
    }

    @Override
    protected void onStop(AiContext ai) {
        for (AiNode child : children) {
            child.stop(ai);
        }
    }
}
