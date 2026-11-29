package com.reetro.lostinthesky.ship;

/**
 * Raises or lowers a redstone signal (1..15) one level at a time toward a wanted throttle. Between two levels it
 * alternates, so the average still matches.
 */
final class SignalStepper {
    /** Game ticks between steps. */
    static final int INTERVAL = 4;

    private double carry;

    /** Never 0: an unpowered burner lets go of its balloon. */
    int next(int signal, double throttle) {
        double wanted = Math.clamp(throttle * 15.0, 1.0, 15.0);
        int aim = (int) Math.clamp(Math.round(wanted + carry), 1L, 15L);
        int next = signal + Integer.signum(aim - signal);
        carry = Math.clamp(carry + wanted - next, -0.5, 0.5);
        return next;
    }
}
