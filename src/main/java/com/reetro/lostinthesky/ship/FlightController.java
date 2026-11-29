package com.reetro.lostinthesky.ship;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3dc;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Steers a ship like a pilot at its levers: points the nose at the target, runs the engines, and leaves the rest to
 * physics. It doesn't try to hold a speed or position. Pure math, so it can be simulated standalone.
 *
 * <ul>
 *   <li><b>Engines</b> (push sideways): full ahead while the target is out of range, off within it. To turn, the side
 *   that would turn it the wrong way eases off and the other pushes. They never wait for the nose to line up.</li>
 *   <li><b>Lift propellers</b> (push up or down): hold the height and stay level.</li>
 * </ul>
 */
final class FlightController {
    /** Throttle engines keep while facing away, so the ship always gets moving. */
    private static final double TURNING_POWER = 0.35;
    /** Ease off over this many blocks before the stopping distance. */
    private static final double SLOW_ZONE = 12.0;
    /** Cut the engines when the ship would coast the rest of the way in this many seconds. */
    private static final double COAST_TIME = 2.0;
    private static final double MAX_YAW_RATE = 0.8;
    private static final double MAX_YAW_ACCEL = 3.0;
    /** Less turning power than this (rad/s²) counts as none. */
    private static final double MIN_TURN = 1.0E-4;
    private static final double DISTURBANCE_TIME = 0.4;

    private double lastClimb;
    private double lastLift;
    private double unpoweredClimb;
    private int steps;
    private boolean moving;
    private boolean canTurn = true;

    /** Forgets what it measured. Call when it wasn't in control for a while. */
    void reset() {
        steps = 0;
        moving = false;
    }

    /** Vertical acceleration from everything but its thrusters: gravity, balloons, drag. */
    double unpoweredClimb() {
        return unpoweredClimb;
    }

    /** False if the linked engines can't turn the ship both ways. */
    boolean canTurn() {
        return canTurn;
    }

    /**
     * @param forces   full-power force per thruster, ship-local
     * @param torques  full-power torque per thruster about the centre of mass, ship-local
     * @param offsets  where each thruster is from the centre of mass, ship-local
     * @param reversible thrusters that can push both ways (their throttle may go down to -1)
     * @param toTarget world vector to what it's heading for (its y is the height to gain), or null to idle in place
     * @param range    stop this far from the target, horizontally
     * @param careful  don't push ahead until pointing the right way, and steer against sideways drift
     * @param brake    stop (but keep turning toward the target)
     * @return throttle per thruster
     */
    double[] step(Vector3d[] forces, Vector3d[] torques, Vector3d[] offsets, boolean[] reversible, double mass, Matrix3dc inverseInertia, Quaterniondc orientation,
                  Vector3dc velocity, Vector3dc spin, Vector3dc gravity, @Nullable Vector3dc toTarget, double range,
                  boolean careful, boolean brake, double dt) {
        int n = forces.length;
        double climb = velocity.y();
        if (steps == 0) {
            unpoweredClimb = gravity.y();
        } else {
            double seen = Math.clamp((climb - lastClimb) / dt - lastLift, -40.0, 40.0);
            unpoweredClimb += (seen - unpoweredClimb) * Math.max(1.0 / steps, Math.min(1.0, dt / DISTURBANCE_TIME));
        }
        steps++;

        boolean[] engine = new boolean[n];
        double[] yaw = new double[n];
        Vector3d[] turn = new Vector3d[n];
        Vector3d forward = new Vector3d();
        double left = 0.0, right = 0.0, maxYaw = 0.0, up = 0.0, down = 0.0, tiltX = 0.0, tiltZ = 0.0;
        for (int i = 0; i < n; i++) {
            Vector3d f = forces[i];
            turn[i] = inverseInertia.transform(torques[i], new Vector3d());
            yaw[i] = turn[i].y;
            engine[i] = Math.hypot(f.x, f.z) > Math.abs(f.y);
            if (engine[i]) {
                left += reversible[i] ? Math.abs(yaw[i]) : Math.max(0.0, yaw[i]);
                right += reversible[i] ? Math.abs(yaw[i]) : Math.max(0.0, -yaw[i]);
                maxYaw = Math.max(maxYaw, Math.abs(yaw[i]));
            } else {
                up += Math.max(0.0, f.y / mass);
                down += Math.max(0.0, -f.y / mass);
                tiltX += turn[i].x * turn[i].x;
                tiltZ += turn[i].z * turn[i].z;
            }
        }
        canTurn = left > MIN_TURN && right > MIN_TURN;
        boolean hasForward = findForward(forces, offsets, engine, forward);

        double distance = toTarget == null ? 0.0 : Math.hypot(toTarget.x(), toTarget.z());
        moving = toTarget != null && distance > (moving ? range : range + 2.0);
        double power = 0.0;
        double steer = 0.0;
        if (moving && hasForward) {
            Vector3d nose = orientation.transform(forward, new Vector3d());
            double aimX = toTarget.x();
            double aimZ = toTarget.z();
            if (careful) {
                double drift = (velocity.x() * -aimZ + velocity.z() * aimX) / (distance * distance);
                aimX -= -toTarget.z() * drift;
                aimZ -= toTarget.x() * drift;
            }
            double heading = Math.atan2(nose.z * aimX - nose.x * aimZ, nose.x * aimX + nose.z * aimZ);
            double left2 = distance - range;
            double closing = (velocity.x() * toTarget.x() + velocity.z() * toTarget.z()) / distance;
            boolean coast = closing * COAST_TIME > left2;
            power = coast ? 0.0 : Math.clamp(left2 / SLOW_ZONE, 0.3, 1.0) 
                    * Math.max(careful && canTurn ? 0.0 : TURNING_POWER, Math.cos(heading));
            if (!canTurn && Math.cos(heading) <= 0.0) {
                power = 0.0; // it can only fly farther away
            }
            // Turn no faster than it can stop turning.
            double braking = Math.max(MIN_TURN, Math.min(MAX_YAW_ACCEL, heading > 0.0 ? right : left) * 0.5);
            double rate = Math.min(MAX_YAW_RATE, Math.min(Math.abs(heading) * 1.5, Math.sqrt(2.0 * braking * Math.abs(heading))));
            double wanted = (Math.copySign(rate, heading) - spin.y()) * 4.0;
            double able = Math.min(MAX_YAW_ACCEL, wanted > 0.0 ? left : right);
            steer = Math.clamp(wanted / Math.max(able, MIN_TURN), -1.0, 1.0);
        }

        if (toTarget != null && hasForward && distance > 1.0E-6) {
            // Reversible engines brake, so it doesn't drift into whoever it's following.
            Vector3d nose = orientation.transform(forward, new Vector3d());
            double closing = (velocity.x() * toTarget.x() + velocity.z() * toTarget.z()) / distance;
            if (closing > 0.3 && closing * COAST_TIME > distance - range) {
                power = -Math.min(1.0, closing * 0.5) * (nose.x * toTarget.x() + nose.z * toTarget.z()) / distance;
            }
        }
        if (brake && hasForward) {
            Vector3d nose = orientation.transform(forward, new Vector3d());
            power = Math.clamp(-(velocity.x() * nose.x + velocity.z() * nose.z) * 0.5, -1.0, 0.0);
        }
        // Engines far from the centre of mass tip the ship: ease off as it leans, to nothing at about 25 degrees.
        double upright = orientation.transform(new Vector3d(0.0, 1.0, 0.0)).y;
        power *= Math.clamp((upright - 0.906) / 0.079, 0.0, 1.0);

        double lift = 0.0;
        double level1 = 0.0, level2 = 0.0;
        if (up + down > 0.0) {
            double wantClimb = Math.clamp((toTarget == null ? 0.0 : toTarget.y()) * 0.4, -6.0, 6.0);
            lift = Math.clamp((wantClimb - climb) * 1.5, -6.0, 6.0) - unpoweredClimb;
            Vector3d level = orientation.transform(new Vector3d(0.0, 1.0, 0.0)).cross(0.0, 1.0, 0.0, new Vector3d()).mul(6.0);
            level.sub(spin.x() * 4.0, 0.0, spin.z() * 4.0);
            orientation.transformInverse(level);
            level1 = tiltX > 1.0E-6 ? level.x / tiltX : 0.0;
            level2 = tiltZ > 1.0E-6 ? level.z / tiltZ : 0.0;
        }

        double[] throttles = new double[n];
        Vector3d thrust = new Vector3d();
        for (int i = 0; i < n; i++) {
            double u;
            if (engine[i]) {
                double ahead = hasForward ? forces[i].dot(forward) / forces[i].length() : 0.0;
                // A reversible engine mounted backward is run in reverse to go ahead.
                u = power * (reversible[i] ? ahead : Math.max(0.0, ahead) * (power < 0.0 ? 0.0 : 1.0)) + (maxYaw > MIN_TURN ? steer * yaw[i] / maxYaw : 0.0);
            } else {
                double side = forces[i].y >= 0.0 ? up : down;
                double wanted = forces[i].y >= 0.0 ? lift : -lift;
                u = (side > 0.0 ? wanted / side : 0.0) + turn[i].x * level1 + turn[i].z * level2;
            }
            throttles[i] = Math.clamp(u, engine[i] && reversible[i] ? -1.0 : 0.0, 1.0);
            thrust.fma(throttles[i] / mass, forces[i]);
        }
        lastLift = orientation.transform(thrust).y;
        lastClimb = climb;
        return throttles;
    }

    /**
     * Which way the ship flies: the way its engines push together. If they push against each other (one is reversed),
     * along the strongest one's axis, with the engines at the back.
     */
    private static boolean findForward(Vector3d[] forces, Vector3d[] offsets, boolean[] engine, Vector3d forward) {
        double total = 0.0;
        double strongest = 0.0;
        Vector3d axis = new Vector3d();
        for (int i = 0; i < forces.length; i++) {
            double push = Math.hypot(forces[i].x, forces[i].z);
            if (engine[i] && push > 1.0E-9) {
                forward.add(forces[i].x, 0.0, forces[i].z);
                total += push;
                if (push > strongest * 1.01) {
                    strongest = push;
                    axis.set(forces[i].x, 0.0, forces[i].z).div(push);
                }
            }
        }
        if (total <= 0.0) {
            return false;
        }
        if (forward.length() < 0.3 * total) {
            double along = 0.0;
            for (int i = 0; i < forces.length; i++) {
                if (engine[i]) {
                    along += offsets[i].dot(axis) * Math.abs(forces[i].dot(axis));
                }
            }
            forward.set(axis).mul(along > 0.0 ? -1.0 : 1.0);
        }
        forward.normalize();
        return true;
    }
}
