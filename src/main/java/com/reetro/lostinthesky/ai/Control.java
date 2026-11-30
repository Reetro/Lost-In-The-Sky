package com.reetro.lostinthesky.ai;

/**
 * One thing the AI can set: a value from {@link #min} (-1 or 0) to 1. It isn't told what the control is connected to;
 * {@link ControlLearner} finds out what it does by trying it.
 */
final class Control {
    /** -1 if it can go both ways (a shaft), 0 if not (redstone). */
    final double min;
    /** Change in acceleration per unit, per {@link Motion} axis, once the control has taken effect. */
    final double[] effect = new double[Motion.AXES];
    /** Seconds it takes to take effect. */
    double lag = 0.3;
    /** Not 0: only works while moving, like a rudder or steered wheels, and this is the speed it was learned at. */
    double learnedSpeed;
    /** The share of its speed the vehicle lost while this was tried on the move. */
    double slows;
    boolean learned;

    /** What the AI wants it at. */
    double value;
    /** Where it has got to, as far as the AI can tell. */
    double actual;

    private double carry;

    /** The redstone level to give out, alternating between levels so the average is what's wanted. */
    int power() {
        double wanted = Math.clamp(value, 0.0, 1.0) * 15.0;
        int power = (int) Math.clamp(Math.round(wanted + carry), 0L, 15L);
        carry = Math.clamp(carry + wanted - power, -0.5, 0.5);
        return power;
    }

    Control(double min) {
        this.min = min;
    }

    /** A brake, if it turns the vehicle only by holding one side back. What it holds back, other controls can't work. */
    boolean brakes() {
        return slows > 0.4;
    }

    boolean works() {
        for (double e : effect) {
            if (e != 0.0) {
                return true;
            }
        }
        return false;
    }

    void forget() {
        java.util.Arrays.fill(effect, 0.0);
        lag = 0.3;
        learnedSpeed = 0.0;
        slows = 0.0;
        learned = false;
    }

    void advance(double dt) {
        actual += (value - actual) * Math.min(1.0, dt / Math.max(lag, dt));
    }

    /** What it does at the speed the vehicle is going. */
    double effect(int axis, double forwardSpeed) {
        return learnedSpeed == 0.0 ? effect[axis]
                : effect[axis] * Math.clamp(forwardSpeed / learnedSpeed, -1.5, 1.5);
    }
}
