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
 * Turns the whole vehicle on the spot until the barrel of the cannon numbered Cannon (0: its lowest-numbered cannon, or the vehicle's front if it has none)
 * points at Target, seen from above, holding its place and height meanwhile. Running while it turns, then succeeds;
 * fails if there's no such cannon, the vehicle can't turn on the spot, or Target isn't there. A cannon on a turning
 * mount counts as pointing the way it was built to (the side it fires from), however it's turned now, so Align then Align
 * Gun brings that side round and then fine-tunes the gun. Moves the vehicle, like
 * Follow.
 */
public final class AlignNode extends AiNode {
    private final VariablePort cannon = variablePort("cannon", VariableType.NUMBER);
    private final VariablePort target = variablePort("target", VariableType.WORLD_REF);
    /** Degrees: close enough. Added last, so graphs saved before it load with the default. */
    private final VariablePort tolerance = variablePort("tolerance", VariableType.NUMBER);

    public AlignNode() {
        super("align", NodeKind.TASK);
        tolerance.value().setNumber(AiContext.ALIGN_TOLERANCE);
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
        double degrees = close == null ? AiContext.ALIGN_TOLERANCE : Math.clamp(close.number(), 0.5, 90.0);
        return switch (ai.align((int) Math.max(0, Math.round(which.number())), where, degrees)) {
            case FAILED, BLOCKED -> Status.FAILURE;
            case TURNING -> Status.RUNNING;
            case AIMED -> Status.SUCCESS;
        };
    }
}
