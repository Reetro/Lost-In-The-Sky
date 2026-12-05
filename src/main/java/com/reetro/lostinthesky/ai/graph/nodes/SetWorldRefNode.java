package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.VariableType;

/** {@link SetVariableNode} for WorldRef variables. */
public final class SetWorldRefNode extends SetVariableNode {
    public SetWorldRefNode() {
        super("set_world_ref", VariableType.WORLD_REF);
    }
}
