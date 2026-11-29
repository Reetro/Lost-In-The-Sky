package com.reetro.lostinthesky.ship;

/**
 * Picks how hard a ship brain's linked burners and vents should work. Balloons answer slowly (gas takes 1.5-9 s to
 * follow its burners), so this aims the gas past the lift it wants, to get there sooner, and eases off as it arrives.
 * Pure math, so it can be simulated standalone.
 */
final class AltitudeController {
    private static final double SPEED_GAIN = 0.2;
    private static final double MAX_SPEED = 4.0;
    private static final double ACCEL_GAIN = 0.5;
    private static final double MAX_ACCEL = 1.5;
    /** How far past the wanted change in lift to aim the gas. */
    private static final double LEAD = 5.0;

    /** How fast it makes up for a height it can't seem to hold, and how much it may. */
    private static final double TRIM_RATE = 0.15;
    private static final double MAX_TRIM = 8.0;

    private double trim;

    void reset() {
        trim = 0.0;
    }

    /**
     * Accelerations in blocks/s², up positive.
     *
     * @param height   how far above the ship its goal is (0 to hold still)
     * @param speed    vertical speed
     * @param unpowered acceleration from everything but the linked thrusters (gravity, balloons, drag)
     * @param lift     what the balloons give now
     * @param fixed    what they would settle at with the linked burners off
     * @param full     what the linked burners add at full power
     * @param dt       seconds since the last call
     * @return 0..1 for every linked burner
     */
    double throttle(double height, double speed, double unpowered, double lift, double fixed, double full, double dt) {
        if (full <= 1.0E-9) {
            return 0.0;
        }
        double wantSpeed = Math.clamp(height * SPEED_GAIN, -MAX_SPEED, MAX_SPEED);
        double wantAccel = Math.clamp((wantSpeed - speed) * ACCEL_GAIN, -MAX_ACCEL, MAX_ACCEL);
        // Redstone steps can be coarse and a balloon can fill up, so the lift it asks for isn't quite what it gets.
        // Trim that out, but only near the height it wants: a long climb isn't an error to correct.
        if (Math.abs(height) < 6.0 && Math.abs(speed) < 1.0) {
            trim = Math.clamp(trim + height * TRIM_RATE * dt, -MAX_TRIM, MAX_TRIM);
        }
        double gas = lift + (wantAccel - unpowered) * LEAD + trim;
        return Math.clamp((gas - fixed) / full, 0.0, 1.0);
    }
}
