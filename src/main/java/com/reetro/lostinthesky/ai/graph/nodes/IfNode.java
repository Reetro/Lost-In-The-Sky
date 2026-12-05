package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.CompositeNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.tree.Status;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Runs the node under its True pin or its False pin, by Condition, and answers what that node does; succeeds if there's
 * nothing there. Each pin takes one node (Justin: not like a Sequence); for several, put a Sequence under it.
 *
 * <p>Condition is looked at every tick: if it changes while one pin's node is running (Follow, say), that node is stopped
 * and the other pin's starts (Justin: leaving a Collision has to stop a Follow).
 */
public final class IfNode extends CompositeNode {
    private static final int TRUE = 0;
    private static final int FALSE = 1;
    private final VariablePort condition = variablePort("condition", VariableType.BOOLEAN);
    private int branch = -1;
    @Nullable
    private AiNode chosen;

    public IfNode() {
        super("if");
        branchPins("true", "false");
        oneChildPerPin();
    }

    @Override
    protected void onStart(AiContext ai) {
        branch = -1;
        chosen = null;
    }

    @Override
    protected Status execute(AiContext ai) {
        GraphVariable value = condition.get(ai);
        int now = value != null && value.bool() ? TRUE : FALSE;
        if (now != branch) {
            if (chosen != null) {
                chosen.stop(ai); // changed while it ran
            }
            branch = now;
            List<AiNode> path = children(branch);
            chosen = path.isEmpty() ? null : path.getFirst();
        }
        return chosen == null ? Status.SUCCESS : chosen.run(ai);
    }
}
