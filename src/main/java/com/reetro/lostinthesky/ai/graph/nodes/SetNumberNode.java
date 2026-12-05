package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.VariableType;

/** {@link SetVariableNode} for Number variables. */
public final class SetNumberNode extends SetVariableNode {
    public SetNumberNode() {
        super("set_number", VariableType.NUMBER);
    }
}
