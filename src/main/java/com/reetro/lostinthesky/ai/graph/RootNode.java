package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;

/** Where the tree starts. Every {@link GraphModel} has exactly one: it makes it itself, so it isn't in the palette. */
public final class RootNode extends AiNode {
    RootNode() {
        super("root", NodeKind.ROOT);
    }

    /** Nothing can be put under it yet. */
    @Override
    protected Status execute(AiContext ai) {
        return Status.FAILURE;
    }
}
