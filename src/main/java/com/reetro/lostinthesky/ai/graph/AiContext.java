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
}
