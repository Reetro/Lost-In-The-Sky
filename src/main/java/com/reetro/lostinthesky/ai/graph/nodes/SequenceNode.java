package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.CompositeNode;
import com.reetro.lostinthesky.ai.tree.Status;

/**
 * Does its children one after another, left to right: each must succeed before the next starts. Fails as soon as one
 * fails; succeeds once they all have.
 */
public final class SequenceNode extends CompositeNode {
    private int current;

    public SequenceNode() {
        super("sequence");
    }

    @Override
    protected void onStart(AiContext ai) {
        current = 0;
    }

    @Override
    protected Status execute(AiContext ai) {
        while (current < children().size()) {
            Status status = children().get(current).run(ai);
            if (status != Status.SUCCESS) {
                return status;
            }
            current++;
        }
        return Status.SUCCESS;
    }
}
