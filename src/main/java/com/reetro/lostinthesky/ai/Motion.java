package com.reetro.lostinthesky.ai;

import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * How a vehicle is moving, as seen from its own heading but level with the world: 0 = along its X, 1 = up, 2 = along its
 * Z (blocks/s), 3 = turning about the vertical (rad/s).
 */
final class Motion {
    static final int AXES = 4;
    static final int UP = 1;
    static final int YAW = 3;

    final double[] speed = new double[AXES];
    /** Heading: turns world directions into the vehicle's level frame. */
    final double cos;
    final double sin;
    /** 1 upright, 0 on its side. */
    final double upright;
    /** Resting on something: blocks right under it. The ground holds it up and grips it. */
    boolean onGround;

    Motion(Quaterniondc orientation, Vector3dc velocity, Vector3dc spin) {
        Vector3d x = orientation.transform(new Vector3d(1.0, 0.0, 0.0));
        double length = Math.hypot(x.x, x.z);
        cos = length < 1.0E-6 ? 1.0 : x.x / length;
        sin = length < 1.0E-6 ? 0.0 : x.z / length;
        upright = orientation.transform(new Vector3d(0.0, 1.0, 0.0)).y;
        speed[0] = localX(velocity.x(), velocity.z());
        speed[1] = velocity.y();
        speed[2] = localZ(velocity.x(), velocity.z());
        speed[3] = spin.y();
    }

    double localX(double x, double z) {
        return x * cos + z * sin;
    }

    double localZ(double x, double z) {
        return -x * sin + z * cos;
    }
}
