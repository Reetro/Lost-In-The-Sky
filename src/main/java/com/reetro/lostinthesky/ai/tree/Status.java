package com.reetro.lostinthesky.ai.tree;

/** How a {@link Behavior} got on this tick. */
public enum Status {
    /** Done. */
    SUCCESS,
    /** Can't, or doesn't apply: a selector tries the next one. */
    FAILURE,
    /** Still at it. */
    RUNNING
}
