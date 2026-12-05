package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.tree.Status;

/**
 * Fires cannons linked to the controller: the one numbered Cannon (each linked cannon mount gets a number when it's
 * linked: 1, 2, 3...), or every one if Cannon is 0. Seconds is how long: 0 is one short pulse (one shot from a big cannon),
 * more is a burst from an autocannon. Running while it fires, then succeeds; fails if there's no cannon with that
 * number. Stopped early, it stops firing.
 */
public final class FireNode extends AiNode {
    private static final double TICKS_PER_SECOND = 20.0;
    /** Ticks a single shot lasts. */
    private static final int SHOT = 2;
    private final VariablePort cannon = variablePort("cannon", VariableType.NUMBER);
    private final VariablePort seconds = variablePort("seconds", VariableType.NUMBER);
    private int firing;
    private int ticks;
    private int length;
    private boolean started;

    public FireNode() {
        super("fire", NodeKind.TASK);
    }

    @Override
    protected void onStart(AiContext ai) {
        started = false;
        ticks = 0;
    }

    @Override
    protected Status execute(AiContext ai) {
        if (!started) {
            GraphVariable which = cannon.get(ai);
            GraphVariable time = seconds.get(ai);
            firing = which == null ? 0 : (int) Math.max(0, Math.round(which.number()));
            length = Math.max(SHOT, (int) Math.round((time == null ? 0.0 : time.number()) * TICKS_PER_SECOND));
            if (!ai.fire(firing, length)) {
                return Status.FAILURE;
            }
            started = true;
        }
        return ++ticks >= length ? Status.SUCCESS : Status.RUNNING;
    }

    @Override
    protected void onStop(AiContext ai) {
        if (started && ticks < length) {
            ai.ceaseFire(firing); // taken over before the burst was done
        }
    }
}
