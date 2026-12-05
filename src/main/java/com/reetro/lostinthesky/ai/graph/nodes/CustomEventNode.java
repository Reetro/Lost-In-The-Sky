package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.EventNode;

/**
 * A named piece of graph to call like a task: a Call made from it (in the Nodes panel as "Call" and its name;
 * double-click its title to rename it) runs what's under On Call, left to right like a Sequence, as part of whatever
 * called it, and is done when they are. Nothing runs it by itself.
 */
public final class CustomEventNode extends EventNode {
    public CustomEventNode() {
        super("custom_event");
        branchPins("call");
        setTitle("Event");
    }

    /** It doesn't fire by itself: Call Event runs its nodes. */
    @Override
    protected int poll(AiContext ai) {
        return -1;
    }
}
