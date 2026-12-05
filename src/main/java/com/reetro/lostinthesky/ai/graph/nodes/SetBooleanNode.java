package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.VariableType;

/** {@link SetVariableNode} for Boolean variables. */
public final class SetBooleanNode extends SetVariableNode {
    public SetBooleanNode() {
        super("set_boolean", VariableType.BOOLEAN);
    }
}
