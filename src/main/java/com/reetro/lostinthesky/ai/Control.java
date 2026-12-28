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
    /**
     * Its setting is a speed, not a position: what it moves stays where it's left (a surface on a swivel bearing turned
     * by a shaft, or by a key held down). {@link #effect} is then per unit of {@link #position}.
     */
    boolean integrates;
    /**
     * Works the other way round: off, it's what does something (a lever into a clutch that disengages when powered, so
     * the propeller runs with the lever off). The AI's 0 is then sent as on, its rest, where it does nothing, and
     * {@link #effect} is what sending it off does.
     */
    boolean inverted;
    /** Works in the air (a surface, learned from what the air does to it): its effect grows with the speed squared. */
    boolean aero;
    /**
     * For a control that sets a stored level (a throttle on two keys): the share of its range that's as far as it's
     * worth going (past it the push fell off), so the AI's 1 is that. Learned held still.
     */
    double best = 1.0;
    /**
     * How much of what pushes the vehicle along it takes away while it's held, 0 to 1 (a key that turns a surface by
     * sending the engine's drive to it, so the propeller loses it meanwhile). Found by the check at the end of
     * learning; such a control is only ever pressed in short goes when the vehicle needs its speed.
     */
    double cuts;
    /** It sets a stored level: tried by stepping it up (set by the vehicle before learning, not saved). */
    boolean stored;
    boolean learned;
    /** For a control that {@link #integrates}: how far it has moved what it moves (value x seconds), as far as the AI can tell. */
    double position;
    /** How far from the middle it was seen to work (value x seconds): it's never moved farther. */
    double range = 1.0;
    /**
     * A one-way control that {@link #integrates}, paired with another that moves the same thing back (two keys on one
     * swivel): steered together as one control that goes both ways. Found by {@link Pilot#survey}, never saved.
     */
    @org.jetbrains.annotations.Nullable
    Control partner;
    /** The one of a pair that's steered; its partner just follows. */
    boolean leads;

    /**
     * A speed controller's top speed (RPM), lowered when asking for more stalled its power source; -1 for Create's
     * maximum. Saved with it.
     */
    int speedLimit = -1;

    /** What the AI wants it at. */
    double value;
    /** What it was last really set to (controls are only set every few ticks), which is what moves a surface. */
    double sent;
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

    /**
     * Whether a key (only down or up) should be down now: down for the share of the time that's wanted, so it works
     * partway on average, like a swivel turned a little at a time.
     */
    boolean pressed() {
        double wanted = Math.clamp(value, 0.0, 1.0);
        boolean down = wanted + carry >= 0.5;
        carry = Math.clamp(carry + wanted - (down ? 1.0 : 0.0), -0.5, 0.5);
        return down;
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
        integrates = false;
        inverted = false;
        aero = false;
        best = 1.0;
        cuts = 0.0;
        position = 0.0;
        range = 1.0;
        partner = null;
        leads = false;
        learned = false;
    }

    void advance(double dt) {
        actual += (value - actual) * Math.min(1.0, dt / Math.max(lag, dt));
        if (integrates) {
            position += sent * dt;
        }
    }

    /** Where what it moves is now, counting its partner moving it back. */
    double netPosition() {
        return partner == null ? position : position - partner.position;
    }

    /** What it does at the speed the vehicle is going. */
    double effect(int axis, double forwardSpeed) {
        if (learnedSpeed == 0.0) {
            return effect[axis];
        }
        double ratio = forwardSpeed / learnedSpeed;
        // A surface in the air works with the square of the speed; anything else on the move (a steered wheel) with it.
        return aero ? effect[axis] * Math.clamp(ratio * Math.abs(ratio), -AERO_MAX, AERO_MAX)
                : effect[axis] * Math.clamp(ratio, -1.5, 1.5);
    }

    /** A surface's effect is scaled up to this many times what it was learned as. */
    private static final double AERO_MAX = 4.0;
}
