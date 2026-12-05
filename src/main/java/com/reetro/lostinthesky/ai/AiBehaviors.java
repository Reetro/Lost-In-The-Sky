package com.reetro.lostinthesky.ai;

import static com.reetro.lostinthesky.ai.tree.Behaviors.always;
import static com.reetro.lostinthesky.ai.tree.Behaviors.once;
import static com.reetro.lostinthesky.ai.tree.Behaviors.selector;
import static com.reetro.lostinthesky.ai.tree.Behaviors.sequence;
import static com.reetro.lostinthesky.ai.tree.Behaviors.when;

import com.reetro.lostinthesky.ai.tree.Behavior;

/** What every controller does whatever its graph says, and the little it can do without one. */
final class AiBehaviors {
    private AiBehaviors() {
    }

    /** What every controller does, whatever its graph: the task only gets a turn when the vehicle can be driven. */
    static Behavior<AiBrain> root(Behavior<AiBrain> task) {
        return selector(
                when(brain -> !brain.canRun(), always(AiBehaviors::shutDown)),
                when(brain -> brain.vehicle.locked(), always(AiBehaviors::leaveAlone)),
                sequence(once(brain -> brain.vehicle.sense()), selector(
                        when(brain -> brain.vehicle.needsToLearn(), always(AiBehaviors::learn)),
                        when(brain -> !brain.vehicle.hasControls(), sequence(once(brain -> {
                            brain.explain("no_controls");
                            brain.stopGraph();
                        }), waitHere())),
                        task)));
    }

    private static void shutDown(AiBrain brain) {
        brain.stopGraph();
        if (brain.vehicle.isOnShip() && brain.isOn()) {
            brain.explain("no_power");
        }
        brain.vehicle.shutDown();
    }

    private static void leaveAlone(AiBrain brain) {
        brain.stopGraph();
        brain.explain("locked");
        brain.vehicle.leaveAlone();
    }

    /**
     * Tries out its controls, which it does by itself whenever one isn't known: the first time it's switched on, and
     * after its links change. The graph waits; it starts from the root afterwards.
     */
    private static void learn(AiBrain brain) {
        brain.stopGraph();
        brain.explain("learning", brain.vehicle.learned(), brain.vehicle.learnTotal());
        brain.tellNearby("learning", brain.vehicle.learned(), brain.vehicle.learnTotal());
        if (brain.vehicle.learn()) {
            brain.changed();
            brain.tellNearby("learned");
        }
    }

    // ---------------------------------------------------------------- things to do

    /** Runs the controller's graph. */
    static Behavior<AiBrain> runGraph() {
        return always(AiBrain::runGraph);
    }

    /** Stops where it is and stays up. */
    static Behavior<AiBrain> waitHere() {
        return always(brain -> brain.vehicle.holdStill());
    }
}
