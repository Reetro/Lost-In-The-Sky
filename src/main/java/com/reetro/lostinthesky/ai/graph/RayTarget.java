package com.reetro.lostinthesky.ai.graph;

/** What a ray counts as hitting. Saved by its place in a node's dropdown, so only add at the end. */
public enum RayTarget {
    /** The first block, living entity or vehicle in the way. */
    ANYTHING,
    /** A block, in the world or on another vehicle. */
    BLOCK,
    PLAYER,
    ENTITY,
    FRIENDLY_MOB,
    HOSTILE_MOB,
    /** Another vehicle (see {@link EntityFilter#VEHICLE}): a block of one in the way. */
    VEHICLE
}
