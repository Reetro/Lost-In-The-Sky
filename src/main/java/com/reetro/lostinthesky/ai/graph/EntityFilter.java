package com.reetro.lostinthesky.ai.graph;

/** Which entities a node is looking for. */
public enum EntityFilter {
    /** Players, not spectators. */
    PLAYER,
    /** Anything alive: players, animals, monsters. */
    ENTITY,
    /** Mobs that aren't monsters: animals, villagers, golems. */
    FRIENDLY_MOB,
    /** Monsters. */
    HOSTILE_MOB,
    /**
     * Other vehicles: Sable sub-levels (Create Aeronautics airships and planes, Offroad cars...), not the one it's on or
     * anything joined to it. Found as a block in the middle of the vehicle, which follows it as it moves.
     */
    VEHICLE
}
