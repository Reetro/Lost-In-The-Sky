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

    /** The nodes under its first bottom pin, left to right. */
    protected final List<AiNode> children() {
        return children;
    }

    /** The nodes under that bottom pin, left to right; empty if there's no such pin. */
    protected final List<AiNode> children(int branch) {
        return branch >= 0 && branch < branchChildren.size() ? branchChildren.get(branch) : List.of();
    }

    @Override
    protected void onStop(AiContext ai) {
        for (List<AiNode> branch : branchChildren) {
            for (AiNode child : branch) {
                child.stop(ai);
            }
        }
    }
}
