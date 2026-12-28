package com.reetro.lostinthesky.ai;

import java.util.Locale;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Fly-by-wire for something flying on its lift: the physics flies it (lift, thrust, drag, gravity, hits), and this
 * adds what it takes to fly the way the autopilot asks, but never more than the vehicle could do itself right now.
 *
 * <ul>
 * <li><b>Across the way it's going</b> (turning, climbing): the difference between the acceleration wanted and the one
 * the physics gives, added to its velocity. What its wings have to give for that (all of it but gravity) is never more
 * than they really lift at this speed, measured from its blocks as they are ({@link #setLift}): lose a wing and it
 * can't hold its height; slow, it can't turn hard.</li>
 * <li><b>Along the way it's going</b>: nothing. Speed is the physics' own, from its real engines and drag, so losing a
 * propeller slows it and then it sinks.</li>
 * <li><b>Turning it</b>: its nose along where it's going and its up along the lift, reached with an angular velocity
 * added a sub-step at a time, at most as fast about each of its own axes as its agility at this speed allows, scaled
 * by how much of its lift it still has ({@link #setLift}): damaged, it rolls and pitches slower, and a pull the physics
 * gives (a wing gone on one side) can win.</li>
 * </ul>
 *
 * <p>{@link #update} runs on the game tick and leaves a target; {@link #step} runs every physics sub-step and adds to
 * the velocities. Plain Java: world axes, blocks and seconds.
 */
final class FlightAssist {
    /** How much it helps, 0 (not at all) to 1 (all it may). */
    static final double STRENGTH = 1.0;
    /** Fastest it rolls, pitches and yaws (1/s²) at cruising speed, undamaged and at full strength. */
    private static final double ROLL_AUTHORITY = 3.0;
    private static final double PITCH_AUTHORITY = 2.0;
    private static final double YAW_AUTHORITY = 1.5;
    /** Turning it: orientation error to angular velocity (1/s), at most this fast (rad/s); and how fast that's reached. */
    private static final double ATTITUDE_GAIN = 2.0;
    private static final double MAX_SPIN = 1.5;
    private static final double SPIN_GAIN = 8.0;
    /** Climbing: height error to climb rate (1/s), its steepest up and down (share of its speed), vertical gain (1/s). */
    private static final double HEIGHT_GAIN = 0.5;
    private static final double MAX_CLIMB = 0.3;
    private static final double MAX_DIVE = 0.25;
    private static final double CLIMB_GAIN = 1.0;
    /** The nose a little above where it's going. */
    private static final double ATTACK = 0.04;
    /** Steepest bank it takes (rad). */
    private static final double MAX_BANK = 1.2;
    /** An acceleration past this (blocks/s²) is something hitting it: no help then. */
    private static final double KNOCK = 40.0;
    /** The physics' own acceleration is smoothed over this long (s). */
    private static final double SMOOTH = 0.2;

    /** What the physics sub-steps work toward (immutable; replaced every game tick). */
    private record Target(Vector3d accel, Vector3d spin, Vector3d forward, Vector3d right, Vector3d up,
                          double roll, double pitch, double yaw) {
    }

    private volatile Target target;
    private final Vector3d added = new Vector3d();
    private Vector3d lastVelocity;
    private final Vector3d physicsAccel = new Vector3d();
    private double liftNow = Double.NaN;
    private double liftBest = Double.NaN;
    private String state = "off";

    /**
     * The lift its wings give at its best nose angle, per (blocks/s)²: measured now, from its blocks as they are. The
     * best seen is what it has undamaged.
     */
    void setLift(double perSpeedSquared) {
        if (Double.isNaN(perSpeedSquared) || perSpeedSquared < 0.0) {
            return;
        }
        liftNow = perSpeedSquared;
        liftBest = Double.isNaN(liftBest) ? perSpeedSquared : Math.max(liftBest, perSpeedSquared);
    }

    /**
     * How hard it can pull sideways at this speed (blocks/s²), with its lift as it is now, keeping some for holding
     * its height and never banked past {@link #TURN_BANK}: what the autopilot plans turns with. NaN if not known.
     */
    double lateral(double speed, double gravity) {
        if (Double.isNaN(liftNow) || STRENGTH <= 0.0) {
            return Double.NaN;
        }
        double lift = liftNow * speed * speed * TURN_SHARE;
        return Math.min(Math.sqrt(Math.max(0.0, lift * lift - gravity * gravity)), gravity * Math.tan(TURN_BANK));
    }

    /** Turns are planned with this share of its lift, at most this bank (rad). */
    private static final double TURN_SHARE = 0.85;
    private static final double TURN_BANK = 1.1;

    /** How much of its lift it still has (1 undamaged). */
    double health() {
        return Double.isNaN(liftNow) || Double.isNaN(liftBest) || liftBest <= 0.0 ? 1.0 : Math.clamp(liftNow / liftBest, 0.0, 1.0);
    }

    /** Stops helping (on the ground, switched off, not flying on the autopilot). */
    void off() {
        target = null;
        lastVelocity = null;
        state = "off";
    }

    boolean on() {
        return target != null;
    }

    /**
     * A game tick: what to help toward.
     *
     * @param orientation its orientation (world from its own frame)
     * @param forwardLocal its front in its own frame
     * @param bank,turnRate,height what the autopilot asks (turn rate: the course's angle growing, rad/s)
     */
    void update(Vector3dc position, Vector3dc velocity, Quaterniondc orientation, Vector3dc forwardLocal, double bank,
                double turnRate, double height, double minSpeed, double gravity, double dt) {
        double speed = velocity.length();
        double flat = Math.hypot(velocity.x(), velocity.z());
        if (speed < 2.0 || flat < 1.0) {
            off();
            return;
        }
        // What the physics did since last tick, without what was added.
        if (lastVelocity != null) {
            Vector3d accel = new Vector3d(velocity).sub(lastVelocity).sub(takeAdded()).div(dt);
            // More than its wings and gravity together could ever do: something hit it.
            double most = Double.isNaN(liftNow) ? 0.0 : liftNow * speed * speed;
            if (accel.length() > Math.max(KNOCK, 1.5 * (most + gravity))) {
                // Hit: no help this tick, and the reading isn't kept.
                lastVelocity = new Vector3d(velocity);
                target = null;
                state = "knocked";
                return;
            }
            physicsAccel.lerp(accel, Math.min(1.0, dt / SMOOTH));
        } else {
            takeAdded();
        }
        lastVelocity = new Vector3d(velocity);
        Vector3d along = new Vector3d(velocity).div(speed);

        // Wanted: the turn asked for, and climbing toward the height.
        double climbWanted = Math.clamp((height - position.y()) * HEIGHT_GAIN, -MAX_DIVE * speed, MAX_CLIMB * speed);
        if (speed < minSpeed * 1.15) {
            climbWanted = Math.min(climbWanted, -0.1 * speed); // slow: down for speed first
        }
        Vector3d wanted = new Vector3d(-velocity.z(), 0.0, velocity.x()).mul(turnRate);
        wanted.y += (climbWanted - velocity.y()) * CLIMB_GAIN;
        perpendicular(wanted, along);
        // The wings give all of that but gravity, and no more than they lift at this speed.
        Vector3d gravityAcross = perpendicular(new Vector3d(0.0, -gravity, 0.0), along);
        Vector3d lift = new Vector3d(wanted).sub(gravityAcross);
        double most = Double.isNaN(liftNow) ? Double.POSITIVE_INFINITY : liftNow * speed * speed;
        boolean short_ = lift.length() > most;
        if (short_) {
            lift.mul(most / lift.length());
            wanted.set(gravityAcross).add(lift);
        }
        Vector3d physicsAcross = perpendicular(new Vector3d(physicsAccel), along);
        Vector3d accel = new Vector3d(wanted).sub(physicsAcross).mul(STRENGTH);

        // Its nose along where it's going (a little up), its up along the lift, its bank no steeper than it may.
        Vector3d forward = new Vector3d(along);
        double pitch = Math.asin(Math.clamp(forward.y, -1.0, 1.0)) + ATTACK;
        forward.set(Math.cos(pitch) * velocity.x() / flat, Math.sin(pitch), Math.cos(pitch) * velocity.z() / flat).normalize();
        Vector3d levelUp = new Vector3d(forward).cross(new Vector3d(0.0, 1.0, 0.0)).cross(forward).normalize();
        Vector3d right = new Vector3d(forward).cross(levelUp).normalize();
        double liftUp = lift.dot(levelUp);
        double liftRight = lift.dot(right);
        double rolled = lift.length() < 0.5 ? bank : Math.atan2(liftRight, Math.max(0.1, liftUp));
        rolled = Math.clamp(rolled, -MAX_BANK, MAX_BANK);
        Vector3d up = new Vector3d(levelUp).mul(Math.cos(rolled)).fma(Math.sin(rolled), right).normalize();
        Quaterniond wantedTurn = orientationFor(forward, up, forwardLocal);

        // The turn still to make, as an angular velocity; plus the turn it's making along its way.
        Quaterniond error = new Quaterniond(wantedTurn).mul(new Quaterniond(orientation).conjugate());
        if (error.w < 0.0) {
            error.set(-error.x, -error.y, -error.z, -error.w);
        }
        double angle = 2.0 * Math.acos(Math.clamp(error.w, -1.0, 1.0));
        double s = Math.sqrt(Math.max(1.0E-12, 1.0 - error.w * error.w));
        Vector3d spin = new Vector3d(error.x / s, error.y / s, error.z / s).mul(angle * ATTITUDE_GAIN);
        spin.y -= turnRate; // the course's angle growing is a negative spin about up
        if (spin.length() > MAX_SPIN) {
            spin.normalize(MAX_SPIN);
        }

        // How fast it may turn about its own axes: its agility at this speed, as much as is left of it.
        double cruise = Math.max(1.0, minSpeed * PlaneAutopilot.CRUISE);
        double scale = Math.clamp((speed / cruise) * (speed / cruise), 0.1, 2.5) * health() * STRENGTH;
        Vector3d bodyForward = orientation.transform(new Vector3d(forwardLocal)).normalize();
        Vector3d bodyUp = orientation.transform(new Vector3d(0.0, 1.0, 0.0));
        Vector3d bodyRight = new Vector3d(bodyForward).cross(bodyUp).normalize();
        bodyUp = new Vector3d(bodyRight).cross(bodyForward).normalize();
        target = new Target(accel, spin, bodyForward, bodyRight, bodyUp, ROLL_AUTHORITY * scale, PITCH_AUTHORITY * scale,
                YAW_AUTHORITY * scale);
        state = String.format(Locale.ROOT, "on: across %.1f (physics %.1f), turning %.2f rad off, lift %s, health %.0f%%%s",
                accel.length(), physicsAcross.length(), angle, Double.isNaN(liftNow) ? "?" : String.format(Locale.ROOT, "%.1f of %.1f", lift.length(), most),
                health() * 100.0, short_ ? ", short of lift" : "");
    }

    /**
     * A physics sub-step: how much to add to its velocity and its angular velocity (world), from where they are.
     */
    void step(Vector3dc velocity, Vector3dc angular, double dt, Vector3d addVelocity, Vector3d addSpin) {
        addVelocity.zero();
        addSpin.zero();
        Target t = target;
        if (t == null) {
            return;
        }
        double speed = velocity.length();
        if (speed > 1.0) {
            // Only across the way it's going: never faster or slower than the physics makes it.
            addVelocity.set(t.accel).mul(dt);
            perpendicular(addVelocity, new Vector3d(velocity).div(speed));
        }
        Vector3d change = new Vector3d(t.spin).sub(angular).mul(Math.min(1.0, dt * SPIN_GAIN));
        double roll = Math.clamp(change.dot(t.forward), -t.roll * dt, t.roll * dt);
        double pitch = Math.clamp(change.dot(t.right), -t.pitch * dt, t.pitch * dt);
        double yaw = Math.clamp(change.dot(t.up), -t.yaw * dt, t.yaw * dt);
        addSpin.set(t.forward).mul(roll).fma(pitch, t.right).fma(yaw, t.up);
        synchronized (added) {
            added.add(addVelocity);
        }
    }

    private Vector3d takeAdded() {
        synchronized (added) {
            Vector3d out = new Vector3d(added);
            added.zero();
            return out;
        }
    }

    String describe() {
        return state;
    }

    /** Takes off the part along {@code unit}. */
    private static Vector3d perpendicular(Vector3d v, Vector3dc unit) {
        return v.fma(-v.dot(unit), unit);
    }

    /** The orientation that puts its own front ({@code forwardLocal}) along {@code forward} and its up along {@code up}. */
    static Quaterniond orientationFor(Vector3dc forward, Vector3dc up, Vector3dc forwardLocal) {
        Vector3d fl = new Vector3d(forwardLocal.x(), 0.0, forwardLocal.z()).normalize();
        Vector3d ul = new Vector3d(0.0, 1.0, 0.0);
        Vector3d rl = new Vector3d(fl).cross(ul).normalize();
        Vector3d fw = new Vector3d(forward).normalize();
        Vector3d rw = new Vector3d(fw).cross(up).normalize();
        Vector3d uw = new Vector3d(rw).cross(fw).normalize();
        Matrix3d world = new Matrix3d(fw, rw, uw); // columns
        Matrix3d local = new Matrix3d(fl, rl, ul);
        Matrix3d rotation = world.mul(local.transpose(new Matrix3d()), new Matrix3d());
        return new Quaterniond().setFromNormalized(rotation);
    }
}
