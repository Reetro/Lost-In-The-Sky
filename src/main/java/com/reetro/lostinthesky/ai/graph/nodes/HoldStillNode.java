package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.tree.Status;

/** Stops where it is and stays up, for as long as nothing else takes over. */
public final class HoldStillNode extends AiNode {
    public HoldStillNode() {
        super("hold_still", NodeKind.TASK);
    }

    @Override
    protected Status execute(AiContext ai) {
        ai.holdStill();
        return Status.RUNNING;
    }
}
