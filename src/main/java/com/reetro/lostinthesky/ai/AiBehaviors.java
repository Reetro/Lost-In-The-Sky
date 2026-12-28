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
                        when(brain -> brain.vehicle.crashed(), always(AiBehaviors::crashed)),
                        when(brain -> brain.vehicle.needsToLearn(), always(AiBehaviors::learn)),
                        when(brain -> brain.vehicle.returning(), always(AiBehaviors::returnHome)),
                        when(brain -> !brain.vehicle.hasControls(), sequence(once(brain -> {
                            brain.explain("no_controls");
                            brain.stopGraph();
                        }), waitHere())),
                        task)));
    }

    private static void shutDown(AiBrain brain) {
        brain.stopGraph();
        if (brain.vehicle.isOnShip()) {
            brain.vehicle.sense(); // still read while off: it checks it isn't still being pushed along
        }
        if (brain.vehicle.isOnShip() && brain.isOn()) {
            brain.explain("no_power");
        }
        brain.vehicle.shutDown(!brain.vehicle.isOnShip() ? "not on a ship" : !brain.isOn() ? "switched off"
                : "no power: its shaft isn't turning, or the network is overstressed");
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
        boolean done = brain.vehicle.learn();
        brain.announce(brain.vehicle.takeAnnouncement());
        brain.showProgress(done ? 1.0 : brain.vehicle.learnProgress(), done);
        if (done) {
            brain.changed();
            brain.tellNearby("learned");
            brain.announce(net.minecraft.network.chat.Component.translatable("message.lost_in_the_sky.ai.learned"));
            if (brain.vehicle.returning()) {
                brain.announce(net.minecraft.network.chat.Component.translatable("message.lost_in_the_sky.ai.returning"));
            }
            brain.vehicle.takeAnnouncement(); // not learning any more: starts afresh next time
        }
    }

    /** Crashed while learning: everything off and nothing more tried until it's told to relearn. */
    private static void crashed(AiBrain brain) {
        brain.stopGraph();
        brain.explain("crashed");
        if (brain.vehicle.takeCrashAnnouncement()) {
            brain.announce(net.minecraft.network.chat.Component.translatable("message.lost_in_the_sky.ai.crashed"));
        }
        brain.vehicle.shutDown("crashed");
    }

    /** After learning in the air: flies back to where it started (and circles there), then the graph has it. */
    private static void returnHome(AiBrain brain) {
        brain.stopGraph();
        if (brain.vehicle.returnHome(brain.level())) {
            brain.announce(net.minecraft.network.chat.Component.translatable("message.lost_in_the_sky.ai.returned"));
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
