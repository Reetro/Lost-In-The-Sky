package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.VariableType;

/** {@link SetVariableNode} for String variables. */
public final class SetStringNode extends SetVariableNode {
    public SetStringNode() {
        super("set_string", VariableType.STRING);
    }
}
