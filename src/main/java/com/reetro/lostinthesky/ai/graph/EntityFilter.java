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
    HOSTILE_MOB
}
