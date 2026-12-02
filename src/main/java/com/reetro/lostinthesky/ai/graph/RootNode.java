package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;

/**
 * Where the tree starts. Every {@link GraphModel} has exactly one: it makes it itself, so it isn't in the palette. Runs
 * its children left to right, like a Sequence; when it's done (or one fails) the graph starts over.
 */
public final class RootNode extends CompositeNode {
    private int current;

    RootNode() {
        super("root", NodeKind.ROOT);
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
