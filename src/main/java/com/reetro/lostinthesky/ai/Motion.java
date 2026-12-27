package com.reetro.lostinthesky.ai;

import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * How a vehicle is moving, as seen from its own heading but level with the world: 0 = along its X, 1 = up, 2 = along its
 * Z (blocks/s), 3 = turning about the vertical (rad/s), 4 and 5 = how fast it's tipping toward its X and Z (its up
 * leaning that way, per second; with {@link #tiltX}/{@link #tiltZ}, how far it leans). Tipping is what a vehicle that
 * banks or pitches (anything held up by its own lift, like a plane) is steered with.
 */
final class Motion {
    static final int AXES = 6;
    static final int UP = 1;
    static final int YAW = 3;
    static final int TILT_X = 4;
    static final int TILT_Z = 5;

    final double[] speed = new double[AXES];
    /** Heading: turns world directions into the vehicle's level frame. */
    final double cos;
    final double sin;
    /** 1 upright, 0 on its side. */
    final double upright;
    /** How far its up leans toward its X and Z (the sine of the angle each way). */
    final double tiltX;
    final double tiltZ;
    /** Resting on something: blocks right under it. The ground holds it up and grips it. */
    boolean onGround;
    /**
     * Not clear of the ground, though nothing of it may touch (wheels on suspension hold the body up off it): it can't
     * be flying. Set by the vehicle; {@link #onGround} implies it for the pilot.
     */
    boolean nearGround;

    /** How far clear of the ground under it (blocks), as the vehicle measures it; infinite if not known. */
    double clearance = Double.POSITIVE_INFINITY;

    /** On the ground for flying's sake: touching it or not clear of it. */
    boolean grounded() {
        return onGround || nearGround;
    }

    Motion(Quaterniondc orientation, Vector3dc velocity, Vector3dc spin) {
        Vector3d x = orientation.transform(new Vector3d(1.0, 0.0, 0.0));
        double length = Math.hypot(x.x, x.z);
        cos = length < 1.0E-6 ? 1.0 : x.x / length;
        sin = length < 1.0E-6 ? 0.0 : x.z / length;
        Vector3d up = orientation.transform(new Vector3d(0.0, 1.0, 0.0));
        upright = up.y;
        tiltX = localX(up.x, up.z);
        tiltZ = localZ(up.x, up.z);
        speed[0] = localX(velocity.x(), velocity.z());
        speed[1] = velocity.y();
        speed[2] = localZ(velocity.x(), velocity.z());
        speed[3] = spin.y();
        // Spinning moves its up by spin x up.
        Vector3d tipping = new Vector3d(spin).cross(up);
        speed[4] = localX(tipping.x, tipping.z);
        speed[5] = localZ(tipping.x, tipping.z);
    }

    double localX(double x, double z) {
        return x * cos + z * sin;
    }

    double localZ(double x, double z) {
        return -x * sin + z * cos;
    }
}
