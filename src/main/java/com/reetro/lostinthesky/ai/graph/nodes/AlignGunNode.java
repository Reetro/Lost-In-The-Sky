package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.tree.Status;
import org.joml.Vector3dc;

/**
 * Turns the mount of the cannon numbered Cannon (every linked one if 0) until its barrel points straight at Target:
 * the gun turns, the vehicle doesn't. Running while it turns, then succeeds; fails if there's no such cannon, no cannon
 * assembled on it, it's on a fixed mount (turn the vehicle with Align), Target isn't there, or a shot at Target would
 * hit the vehicle itself (it doesn't turn toward it then: move or turn the vehicle first). Aims straight at Target:
 * shells drop, so far targets may need a higher aim, which isn't done yet.
 */
public final class AlignGunNode extends AiNode {
    private final VariablePort cannon = variablePort("cannon", VariableType.NUMBER);
    private final VariablePort target = variablePort("target", VariableType.WORLD_REF);
    /** Degrees: close enough. Added last, so graphs saved before it load with the default. */
    private final VariablePort tolerance = variablePort("tolerance", VariableType.NUMBER);

    public AlignGunNode() {
        super("align_gun", NodeKind.TASK);
        tolerance.value().setNumber(AiContext.GUN_TOLERANCE);
    }

    @Override
    protected Status execute(AiContext ai) {
        GraphVariable which = cannon.get(ai);
        GraphVariable at = target.get(ai);
        if (which == null || at == null) {
            return Status.FAILURE;
        }
        Vector3dc where = ai.locate(at.worldRef());
        if (where == null || ai.isAboard(at.worldRef())) {
            return Status.FAILURE;
        }
        GraphVariable close = tolerance.get(ai);
        double degrees = close == null ? AiContext.GUN_TOLERANCE : Math.clamp(close.number(), 0.5, 90.0);
        return switch (ai.aimGun((int) Math.max(0, Math.round(which.number())), where, degrees)) {
            case FAILED, BLOCKED -> Status.FAILURE;
            case TURNING -> Status.RUNNING;
            case AIMED -> Status.SUCCESS;
        };
    }
}
