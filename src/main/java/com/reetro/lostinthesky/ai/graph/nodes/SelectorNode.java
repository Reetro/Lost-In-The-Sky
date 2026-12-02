package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.CompositeNode;
import com.reetro.lostinthesky.ai.tree.Status;

/**
 * Tries its children one after another, left to right, until one succeeds: a failing one hands over to the next. Succeeds
 * once one has; fails if they all fail.
 */
public final class SelectorNode extends CompositeNode {
    private int current;

    public SelectorNode() {
        super("selector");
    }

    @Override
    protected void onStart(AiContext ai) {
        current = 0;
    }

    @Override
    protected Status execute(AiContext ai) {
        while (current < children().size()) {
            Status status = children().get(current).run(ai);
            if (status != Status.FAILURE) {
                return status;
            }
            current++;
        }
        return Status.FAILURE;
    }
}
