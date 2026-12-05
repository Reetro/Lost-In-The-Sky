package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.tree.Status;

/**
 * Sets the variable wired into Variable to Value, and succeeds; fails if no variable is wired in. One node per type of
 * variable (Set Number, Set World Ref...). Changes last while the graph runs; the editor and saved graph keep the value
 * the variable was given there.
 */
public abstract class SetVariableNode extends AiNode {
    private final VariablePort variable;
    private final VariablePort value;

    protected SetVariableNode(String type, VariableType variableType) {
        super(type, NodeKind.TASK);
        // The variable it sets on the side; the value it's set to fed from above, like what runs it (Justin).
        variable = variablePort("variable", variableType);
        value = variablePort("value", variableType, true);
    }

    @Override
    protected Status execute(AiContext ai) {
        if (!variable.isConnected() || variable.output() >= 0) {
            return Status.FAILURE; // a variable has to be wired in, not some node's output
        }
        GraphVariable target = ai.variable(variable.variable());
        GraphVariable to = value.get(ai);
        return target != null && to != null && target.setValue(to) ? Status.SUCCESS : Status.FAILURE;
    }
}
