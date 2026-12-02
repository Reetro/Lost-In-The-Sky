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
                        when(brain -> !brain.vehicle.hasControls(),
                                sequence(once(brain -> brain.explain("no_controls")), waitHere())),
                        task)));
    }

    private static void shutDown(AiBrain brain) {
        if (brain.vehicle.isOnShip() && brain.isOn()) {
            brain.explain("no_power");
        }
        brain.vehicle.shutDown();
    }

    private static void leaveAlone(AiBrain brain) {
        brain.explain("locked");
        brain.vehicle.leaveAlone();
    }

    private static void learn(AiBrain brain) {
        brain.explain("learning", brain.vehicle.learned(), brain.vehicle.learnTotal());
        if (brain.vehicle.learn()) {
            brain.changed();
        }
    }

    // ---------------------------------------------------------------- things to do

    /** Stops where it is and stays up. */
    static Behavior<AiBrain> waitHere() {
        return always(brain -> brain.vehicle.holdStill());
    }
}
