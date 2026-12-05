package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;

/**
 * A node that's always on: it isn't under the Root, and watches for something every tick ({@link #poll}). When that
 * happens, what's under the bottom pin it names runs, left to right like a Sequence, alongside the main tree (which
 * carries on). If it fires again while that's running, the new one waits its turn. See {@link GraphRunner}.
 *
 * <p>Set its outputs in {@code poll} before answering: they're kept with the event until its turn comes.
 */
public abstract class EventNode extends AiNode {
    protected EventNode(String type) {
        super(type, NodeKind.EVENT);
    }

    /**
     * Called every tick the graph runs, whatever else is running.
     *
     * @return the bottom pin to run now (its place in {@link #branches()}), or -1 if nothing happened
     */
    protected abstract int poll(AiContext ai);

    /** It never runs as part of the tree: see {@link #poll}. */
    @Override
    protected final Status execute(AiContext ai) {
        return Status.SUCCESS;
    }

    final int pollFor(AiContext ai) {
        return poll(ai);
    }
}
