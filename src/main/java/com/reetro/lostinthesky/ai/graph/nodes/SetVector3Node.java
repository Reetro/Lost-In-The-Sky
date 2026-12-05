package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.VariableType;

/** {@link SetVariableNode} for Vector3 variables. */
public final class SetVector3Node extends SetVariableNode {
    public SetVector3Node() {
        super("set_vector3", VariableType.VECTOR3);
    }
}
