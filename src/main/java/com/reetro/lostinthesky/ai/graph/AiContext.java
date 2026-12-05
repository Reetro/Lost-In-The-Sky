package com.reetro.lostinthesky.ai.graph;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3dc;

/**
 * What a node's logic can use: the only way it gets at the vehicle and the world. Says what's wanted, never how, so the
 * same nodes work on ships, cars and boats. Implemented by {@code AiBrain}.
 */
public interface AiContext {
    /** The graph's variable at this index, or null if there's none (as with an unconnected port's -1). */
    @Nullable
    GraphVariable variable(int index);

    /** Stops where it is and stays up. Call it every tick for as long as it should. */
    void holdStill();

    /**
     * Goes there, round obstacles, a step a tick. Call it every tick until it answers true: it's there (this close,
     * horizontally) and stopped.
     *
     * @param target what it's going there for: where the {@code /shippath} line ends
     */
    boolean driveTo(Vector3dc goal, double range, Vector3dc target);

    /** How close counts as there for {@link #driveTo(Vector3dc)}, in blocks, horizontally. */
    double ARRIVED = 2.0;

    /**
     * Goes to {@code goal}, round obstacles, a step a tick: the same as the full {@code driveTo}, with {@link #ARRIVED} as
     * the range and the goal itself as the target ({@code /shippath} ends there). Call it every tick until it answers
     * true: it's there and stopped.
     */
    default boolean driveTo(Vector3dc goal) {
        return driveTo(goal, ARRIVED, goal);
    }

    /** Where it is now, or null if it isn't set, isn't loaded, is dead, or is a spectator. */
    @Nullable
    Vector3dc locate(WorldRef ref);

    /** It's on this vehicle, so going to it makes no sense. */
    boolean isAboard(WorldRef ref);

    /**
     * The entities in a shape around the vehicle, centred on its middle, lined up with the world (it doesn't turn with
     * the vehicle). Entity refs, labelled with their names.
     *
     * @param sphere a sphere (squashed to fit {@code size}) if true, else a box
     * @param size   its whole width, height and depth, in blocks
     */
    java.util.List<WorldRef> entitiesInside(boolean sphere, Vector3dc size, EntityFilter filter);

    /** Puts a line in the chat of players near the vehicle (and the server log). */
    void print(String message);

    /**
     * Fires the cannon linked to the controller with this number (every linked cannon if it's 0) for this many game
     * ticks: a big cannon once, an autocannon for as long. False if there's no such cannon, or none are linked.
     */
    boolean fire(int cannon, int ticks);

    /** Stops cannon number {@code cannon} firing (all of them if it's 0). */
    void ceaseFire(int cannon);
}
