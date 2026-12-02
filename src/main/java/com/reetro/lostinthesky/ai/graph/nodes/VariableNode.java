package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.tree.Status;

/**
 * Stands for one of the graph's variables on the canvas, so it can be wired into ports. Made by dragging a variable out
 * of the Variables panel, so it isn't in the palette.
 */
public final class VariableNode extends AiNode {
    private int variable = -1;

    public VariableNode() {
        super("variable", NodeKind.VARIABLE);
    }

    /** Its index in the graph's variables. */
    public int variable() {
        return variable;
    }

    /** Only for {@code GraphModel}, which keeps it right when variables are added or removed. */
    public void setVariable(int variable) {
        this.variable = variable;
    }

    /** It never runs: what it stands for is read through the ports it's wired into. */
    @Override
    protected Status execute(AiContext ai) {
        return Status.SUCCESS;
    }
}
