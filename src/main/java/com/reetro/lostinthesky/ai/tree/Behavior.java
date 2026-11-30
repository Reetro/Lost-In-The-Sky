package com.reetro.lostinthesky.ai.tree;

/**
 * A node of a behavior tree. A tree remembers what it was doing, so every controller needs its own; build them with
 * {@link Behaviors}. Plain Java, so trees can be tested standalone.
 *
 * @param <C> what it works on
 */
@FunctionalInterface
public interface Behavior<C> {
    Status tick(C context);

    /**
     * Called when it was {@link Status#RUNNING} and something else took over. The one taking over may already have
     * acted this tick, so only forget your own progress here: don't work any controls.
     */
    default void stop(C context) {
    }
}
