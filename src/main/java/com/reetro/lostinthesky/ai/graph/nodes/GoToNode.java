package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.*;
import com.reetro.lostinthesky.ai.tree.Status;

public final class GoToNode extends AiNode {
    private final VariablePort destination = variablePort("destination", VariableType.VECTOR3);

    public GoToNode() {
        super("go_to", NodeKind.TASK);
        destination.value().setVector(0, 0, 0); // until it's changed on the node or a variable is wired in
    }

    @Override
    protected Status execute(AiContext ai) {
        GraphVariable desToUse = destination.get(ai);

        if (desToUse == null) {
            return Status.FAILURE;
        }

        return ai.driveTo(desToUse.vector()) ? Status.SUCCESS : Status.RUNNING;
    }
}
x