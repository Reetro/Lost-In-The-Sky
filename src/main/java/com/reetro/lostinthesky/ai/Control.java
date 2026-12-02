package com.reetro.lostinthesky.ai;

/**
 * One thing the AI can set: a value from {@link #min} (-1 or 0) to 1. It isn't told what the control is connected to;
 * {@link ControlModel} works out what it does from how the vehicle responds while it's driven.
 */
final class Control {
    /** -1 if it can go both ways (a shaft), 0 if not (redstone). */
    final double min;
    /** Change in acceleration per unit, per {@link Motion} axis, once the control has taken effect. */
    final double[] effect = new double[Motion.AXES];
    /** And per unit and block/s of forward speed: what only works on the move, like a rudder or steering. */
    final double[] speedEffect = new double[Motion.AXES];
    /** Seconds it takes to take effect. */
    double lag = 0.3;
    /** Sure enough of what it does to use it. */
    boolean learned;
    /** Sure of {@link #speedEffect} too. */
    boolean knowsMoving;
    /** Sure of what it does up and down: only seen off the ground. Until then it does nothing up or down, as far as the pilot goes. */
    boolean knowsUp;
    /** Tried on the ground long enough without lifting the vehicle: taken not to lift it, until it's seen to. */
    boolean liftless;
    /** Seconds it has been tried on the ground. */
    double triedGrounded;

    /** What the AI wants it at. */
    double value;
    /** Where it has got to, as far as the AI can tell. */
    double actual;
    /** Its value through a quick and a slow lag, for {@link ControlModel}. */
    double quick;
    double slowly;

    private double carry;

    Control(double min) {
        this.min = min;
    }

    /** The redstone level to give out, alternating between levels so the average is what's wanted. */
    int power() {
        double wanted = Math.clamp(value, 0.0, 1.0) * 15.0;
        int power = (int) Math.clamp(Math.round(wanted + carry), 0L, 15L);
        carry = Math.clamp(carry + wanted - power, -0.5, 0.5);
        return power;
    }

    boolean works() {
        for (int a = 0; a < Motion.AXES; a++) {
            if (effect[a] != 0.0 || speedEffect[a] != 0.0) {
                return true;
            }
        }
        return false;
    }

    /** Back to knowing nothing. */
    void forget() {
        java.util.Arrays.fill(effect, 0.0);
        java.util.Arrays.fill(speedEffect, 0.0);
        lag = 0.3;
        learned = false;
        knowsMoving = false;
        knowsUp = false;
        liftless = false;
        triedGrounded = 0.0;
    }

    void advance(double dt) {
        actual += (value - actual) * Math.min(1.0, dt / Math.max(lag, dt));
    }

    /** What it does at the speed the vehicle is going. */
    double effect(int axis, double forwardSpeed) {
        if (axis == Motion.UP && !knowsUp) {
            return 0.0;
        }
        return effect[axis] + (knowsMoving ? speedEffect[axis] * Math.clamp(forwardSpeed, -8.0, 8.0) : 0.0);
    }
}
