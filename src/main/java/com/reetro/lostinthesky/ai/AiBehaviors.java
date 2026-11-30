package com.reetro.lostinthesky.ai;

import static com.reetro.lostinthesky.ai.tree.Behaviors.always;
import static com.reetro.lostinthesky.ai.tree.Behaviors.once;
import static com.reetro.lostinthesky.ai.tree.Behaviors.selector;
import static com.reetro.lostinthesky.ai.tree.Behaviors.sequence;
import static com.reetro.lostinthesky.ai.tree.Behaviors.when;

import com.reetro.lostinthesky.ai.tree.Behavior;
import com.reetro.lostinthesky.ai.tree.Status;
import java.util.function.Function;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/** What AI types are made of: things to do and places to go. */
final class AiBehaviors {
    /** How close, horizontally, counts as staying at the spot. */
    private static final double STAY_RANGE = 3.0;

    /**
     * @param position where the controller should get to
     * @param range    how close, horizontally, is close enough
     * @param target   what it's going there for: where the drawn route ends
     */
    record Destination(Vector3d position, double range, Vector3d target) {
    }

    private AiBehaviors() {
    }

    /** What every AI does, whatever its type: the task only gets a turn when the vehicle can be driven. */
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
            brain.orders.moved(brain.vehicle.controllerPosition()); // learning will have moved it
            brain.changed();
        }
    }

    // ---------------------------------------------------------------- things to do

    /** Stops where it is and stays up. */
    static Behavior<AiBrain> waitHere() {
        return always(brain -> brain.vehicle.holdStill());
    }

    /** Goes there, round obstacles. Succeeds while it's there and stopped; fails if there's nowhere to go. */
    static Behavior<AiBrain> goTo(Function<AiBrain, @Nullable Destination> where) {
        return brain -> {
            Destination destination = where.apply(brain);
            if (destination == null) {
                return Status.FAILURE;
            }
            boolean there = brain.vehicle.driveTo(brain.level(), destination.position(), destination.range());
            AiPathDebug.send(brain.level(), brain.pos(), brain.vehicle.navigator(), destination.target());
            return there ? Status.SUCCESS : Status.RUNNING;
        };
    }

    // ---------------------------------------------------------------- places to go

    /**
     * Over the player's head, half the follow distance up (at least 4); the vehicle stops the follow distance short of
     * it. Null if the player is gone or riding this vehicle.
     */
    @Nullable
    static Destination followedPlayer(AiBrain brain) {
        Player player = brain.orders.player(brain.level());
        if (player == null || player.isSpectator() || brain.vehicle.carries(player)) {
            return null;
        }
        int distance = brain.orders.followDistance();
        return new Destination(new Vector3d(player.getX(), player.getY() + Math.max(4.0, distance * 0.5), player.getZ()), distance,
                new Vector3d(player.getX(), player.getY() + player.getBbHeight() * 0.5, player.getZ()));
    }

    @Nullable
    static Destination stayPosition(AiBrain brain) {
        Vector3d position = brain.orders.stayPosition();
        return position == null ? null : new Destination(position, STAY_RANGE, position);
    }

    static void explainNoTarget(AiBrain brain) {
        Player player = brain.orders.player(brain.level());
        if (player == null || !brain.vehicle.carries(player)) {
            brain.explain("no_target");
        }
    }
}
