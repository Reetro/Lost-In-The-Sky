package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import com.reetro.lostinthesky.ai.tree.Status;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Flies to whatever its Target points at and stays near it: above it, Distance away. Each is the variable wired into
 * it, or the value set on the node. Running on the way,
 * succeeds while it's there and stopped, fails if there's no target or it's gone or aboard.
 */
public final class FollowNode extends AiNode {
    private final VariablePort target = variablePort("target", VariableType.WORLD_REF);
    private final VariablePort distance = variablePort("distance", VariableType.NUMBER);

    public FollowNode() {
        super("follow", NodeKind.TASK);
        distance.value().setNumber(16.0); // until it's changed on the node or a variable is wired in
    }

    @Override
    protected Status execute(AiContext ai) {
        GraphVariable targetToUse = target.get(ai);
        GraphVariable distanceToUse = distance.get(ai);

        if (targetToUse == null) {
            return Status.FAILURE;
        }

        if (distanceToUse == null) {
            return Status.FAILURE;
        }

        WorldRef ref = targetToUse.worldRef();
        Vector3dc at = ai.locate(ref);

        if (at == null || ai.isAboard(ref)) {
            return Status.FAILURE;
        }

        double dis = distanceToUse.number();

        Vector3d goal = new Vector3d(at.x(), at.y() + Math.max(4.0, dis * 0.5), at.z());
        return ai.driveTo(goal, dis, at) ? Status.SUCCESS : Status.RUNNING;
    }
}
