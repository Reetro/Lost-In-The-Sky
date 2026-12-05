package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.tree.Status;

/** Holds still for Seconds, then succeeds, so what's after it goes on. */
public final class WaitNode extends AiNode {
    private static final double TICKS_PER_SECOND = 20.0;
    private final VariablePort seconds = variablePort("seconds", VariableType.NUMBER);
    private int ticks;

    public WaitNode() {
        super("wait", NodeKind.TASK);
        seconds.value().setNumber(1.0);
    }

    @Override
    protected void onStart(AiContext ai) {
        ticks = 0;
    }

    @Override
    protected Status execute(AiContext ai) {
        GraphVariable wait = seconds.get(ai);
        if (wait == null) {
            return Status.FAILURE;
        }
        ai.holdStill();
        return ++ticks < wait.number() * TICKS_PER_SECOND ? Status.RUNNING : Status.SUCCESS;
    }
}
