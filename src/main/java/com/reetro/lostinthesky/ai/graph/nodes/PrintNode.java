package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.tree.Status;

/** Puts Message in the chat of players near the vehicle, and succeeds. */
public final class PrintNode extends AiNode {
    private final VariablePort message = variablePort("message", VariableType.STRING);

    public PrintNode() {
        super("print", NodeKind.TASK);
        message.value().setString("Hello!");
    }

    @Override
    protected Status execute(AiContext ai) {
        GraphVariable text = message.get(ai);
        if (text == null) {
            return Status.FAILURE;
        }
        ai.print(text.string());
        return Status.SUCCESS;
    }
}
