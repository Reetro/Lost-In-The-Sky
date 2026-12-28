package com.reetro.lostinthesky.ai;

import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Moves any vehicle with whatever controls it has. Each tick it decides how the vehicle should be moving, compares that
 * with how its motion is really changing, and nudges the controls by what should close the gap, going by what
 * {@link ControlLearner} found each one does. Weight, lift, drag and the like never need to be known: they're part of
 * the motion it measures. A vehicle with controls that tip it (ailerons, elevators, propellers on one side) banks into
 * turns, and one held up only by moving (a plane) also points its nose along its climb, never slows below its minimum
 * speed in the air, and circles the point instead of stopping there. Plain Java, so it can be simulated standalone.
 */
final class Pilot {
    /** Slow enough to call it stopped, and how far it may drift before it starts up again. */
    private static final double PARK_SPEED = 0.5;
    private static final double PARK_TURN = 0.15;
    private static final double RESTART = 3.0;
    /** Radians off course before it corrects, and how close it then gets. */
    private static final double OFF_COURSE = 0.3;
    private static final double ON_COURSE = 0.1;
    private static final double STEADY = 0.35;
    private static final int SWEEPS = 25;
    private static final double SMOOTH = 0.4;
    static final double MAX_SPEED = 5.0;
    private static final double MAX_CLIMB = 4.0;
    private static final double MAX_TURN = 0.8;
    /**
     * Learned turning (rad/s each second) weaker than this doesn't count as turning. Low: a declutched propeller on a
     * heavy balloon ship turns it slowly, but it does turn (2026-12-16).
     */
    private static final double MIN_TURN = 0.002;
    /** Share of an axis' acceleration a vehicle needs both ways before it counts as able to move along it. */
    private static final double[] GAIN = {0.6, 0.6, 0.6, 2.0, 2.0, 2.0};
    private static final double[] LIMIT = {3.0, 1.5, 3.0, 2.0, 1.5, 1.5};
    /** Blocks/s each second: what a vehicle's own lift holds up, so leaning it by a share pushes it sideways by that share. */
    private static final double GRAVITY = 11.0;
    /** How far it may lean into a turn, and pitch for a climb (sine of the angle). */
    private static final double MAX_BANK = 0.5;
    private static final double MAX_PITCH = 0.35;
    /** Leaning: share of the way to the wanted lean to tip each second, and the fastest it may tip. */
    private static final double TILT_GAIN = 2.0;
    private static final double MAX_TILT_RATE = 0.8;
    /** Learned tipping (each second) weaker than this doesn't count. */
    private static final double MIN_TILT = 0.05;
    /** Flying on its lift: radians a second of turn wanted per radian off course (others use 0.7). */
    private static final double FLYING_TURN_GAIN = 0.35;
    /** Flying on its lift, it cruises at this many times its minimum speed (the speed of its air test). */
    private static final double CRUISE = 1.6;
    /** How much of the difference between the climb it wants and the climb it has goes into pitching. */
    private static final double CLIMB_CORRECTION = 1.0;
    /** Until it knows better: how slow a vehicle held up by moving may fly, and how wide it turns. */
    private static final double DEFAULT_MIN_SPEED = 4.0;
    private static final double DEFAULT_TURN_RADIUS = 16.0;
    /**
     * A control that integrates (a swivelled surface) is steered by where it should be: it's moved there over this many
     * seconds, never farther from the middle than it was seen to work ({@link Control#range}).
     */
    private static final double INTEGRATE_TIME = 0.5;
    /** Turning at least this fast (rad/s), how wide it turns is measured; never wider than this. */
    private static final double MEASURED_TURN = 0.15;
    private static final double MAX_TURN_RADIUS = 200.0;
    /** Circling a point at this many times its tightest turn. */
    private static final double LOITER_RADIUS = 2.0;
    /** How far round the circle ahead it heads while circling a point (radians). */
    private static final double LOITER_LEAD = 0.7;

    private final double[] accel = new double[Motion.AXES];
    private double[] settled = new double[0];
    @Nullable
    private double[] last;
    /** Which way is forward, in the vehicle's level frame. */
    private double forwardX;
    private double forwardZ;
    private boolean hasForward;
    private boolean canFly;
    private boolean canTurn;
    private boolean canSlide;
    /** Holding one side back is the only way it can turn. */
    private boolean steersByBrakes;
    /** Controls can also push backward. */
    private boolean canReverse;
    private double maxForward;
    private double turnSide;
    /**
     * Flying on its lift, by an autopilot's say (see {@link PlaneAutopilot}): the surfaces tip it to the bank and nose
     * wanted, and turn it at the rate wanted, as learned; everything that pushes it along is set to the throttle wanted
     * (never under {@link #FLYING_FLOOR}). Nothing pushes it backward.
     */
    void fly(Motion motion, List<Control> controls, PlaneAutopilot.Command command) {
        parked = false;
        noReverse = true;
        loitering = command.circling();
        // The surfaces are the attitude controller's: roll, pitch and yaw, each to what the autopilot asked.
        attitude.build(controls, this);
        if (motion.upright < UPSET) {
            // Upset (rolled far over, or on its back): wings level and the nose a little up first, whatever was asked.
            attitude.update(motion, this, 0.0, 0.05, 0.0, forwardSpeed(motion), lastDt);
        } else {
            attitude.update(motion, this, command.bank(), command.noseUp(), -command.turnRate(), forwardSpeed(motion), lastDt);
        }
        for (Control c : controls) {
            if (drives(c) && along(c) > 0.0) {
                // Full in the air: speed and height are the nose's to trade. Moving what drives it (a stored level
                // counted by time, near where its engine stops) is what put engines out.
                c.value = 1.0;
            } else if (drives(c) && along(c) < 0.0) {
                c.value = 0.0; // never backward in the air
            } else if (!attitude.uses(c)) {
                c.value = 0.0;
            }
        }
        wantedClimb = command.height();
    }

    /** Flying on its lift: holds the bank and nose the autopilot asks for. */
    final PlaneControl attitude = new PlaneControl();
    private double lastDt = 0.05;

    /** How fast it last wanted to climb (blocks/s). */
    private double wantedClimb;
    private boolean parked;
    private boolean mayPark = true;
    private boolean turning;
    private double gentle = 1.0;
    private double runway;
    /** Some control turns it while standing still. */
    private boolean turnsStill;
    private double topSpeed = MAX_SPEED;
    private double hintX = 1.0;
    private double hintZ;
    /** Some controls tip it both ways, across its front (banking) and along it (pitching). */
    private boolean canBank;
    private boolean canPitch;
    /** Something holds it up standing still (a balloon, lift propellers), not only moving (wings). */
    private boolean hovers;
    /** Slowest it may fly when held up only by moving; 0 until known. */
    private double minSpeed;
    /** Tightest turn it has managed at speed, in blocks; 0 until seen. */
    private double turnRadius;
    private boolean loitering;
    /** Which way round it circles (1 or -1), picked when it starts; 0 when not circling. */
    private double loiterSide;

    /** Which way its front is, in the vehicle's level frame. */
    /** Its front as it's told (the controller's), in its level frame. */
    double hintX() {
        return hintX;
    }

    double hintZ() {
        return hintZ;
    }

    void setHint(double x, double z) {
        hintX = x;
        hintZ = z;
    }

    /** How much farther it goes straight on past the point it's heading for, so needn't slow down for it. */
    void setRunway(double blocks) {
        runway = blocks;
    }

    /** How fast it may go from now on. */
    void setTopSpeed(double speed) {
        topSpeed = speed;
    }

    void reset() {
        last = null;
        turnSide = 0.0;
        parked = false;
    }

    /** Shut down at its destination. */
    boolean parked() {
        return parked;
    }

    boolean canFly() {
        return canFly;
    }

    boolean canTurn() {
        return canTurn;
    }

    /** Some control tips it, so leaning is meant: it banks, and maybe pitches. */
    boolean canTilt() {
        return canBank || canPitch;
    }

    boolean hovers() {
        return hovers;
    }

    /** Can fly, but only while moving: it can't stop in the air. */
    boolean needsSpeed() {
        return canFly && !hovers;
    }

    /** What its minimum speed is in the air (from the air test), 0 if not known. */
    void setMinSpeed(double speed) {
        minSpeed = speed;
    }

    /** The minimum speed as set (0 if not known), for saving. */
    double minSpeedSet() {
        return minSpeed;
    }

    /**
     * What holds it up standing still with everything at rest ({@code restUp}, blocks/s², from the forces) and its weight
     * ({@code gravity}): it hovers only if that and what its controls lift standing still carry its weight.
     */
    void setLift(double restUp, double gravity) {
        this.restUp = restUp;
        this.gravity = gravity;
    }

    double restUp() {
        return restUp;
    }

    double gravity() {
        return gravity;
    }

    private double restUp;
    private double gravity = Double.NaN;
    /** What it must carry of its weight standing still to count as hovering. */
    private static final double HOVER_SHARE = 0.9;
    /** Rolling on the ground needing speed to fly: past this share of its minimum speed, the nose comes up. */
    private static final double ROTATE = 1.05;
    /** On the take-off roll, past this times its slowest flying speed, the nose is held up this far (rad). */
    private static final double ROTATE_AT = 1.1;
    private static final double ROTATE_NOSE = 0.25;
    /** Rolled further than this (its up's height), the wings are levelled before anything else. */
    private static final double UPSET = 0.65;
    /** Following an autopilot: tilt error to tilt rate wanted (1/s), and the fastest tilt rate asked. */
    private static final double FLY_TILT_GAIN = 1.2;
    private static final double FLY_TILT_RATE = 0.45;
    /** Flying on its lift, it never aims lower than this far over the ground (blocks). */
    private static final double CRUISE_CLEARANCE = 30.0;
    /** Flying on its lift, an engine never goes below this. */
    private static final double FLYING_FLOOR = 0.6;
    private boolean rolling;

    /** On a take-off run: on the ground, needing speed to fly, running up to it. */
    boolean rolling() {
        return rolling;
    }

    double minSpeed() {
        return minSpeed > 0.0 ? minSpeed : DEFAULT_MIN_SPEED;
    }

    double turnRadius() {
        return turnRadius > 0.0 ? turnRadius : DEFAULT_TURN_RADIUS;
    }

    /** How wide it circles a point it can't stop at: wide enough for a gentle bank, since a steep one costs lift. */
    double loiterRadius(double range) {
        return Math.max(range, turnRadius() * LOITER_RADIUS);
    }

    /** Circling the point it was sent to, since it can't stop in the air: as good as there. */
    boolean loitering() {
        return loitering;
    }

    /** How hard a control tips it across its front (toward its right as seen from {@link #along}), and along it. */
    double tiltAcross(Control c) {
        return -c.effect[Motion.TILT_X] * forwardZ + c.effect[Motion.TILT_Z] * forwardX;
    }

    double tiltAlong(Control c) {
        return c.effect[Motion.TILT_X] * forwardX + c.effect[Motion.TILT_Z] * forwardZ;
    }

    boolean canMove() {
        return hasForward;
    }

    double acceleration(int axis) {
        return accel[axis];
    }

    /** Its front, in its level heading frame (as {@link Motion}'s axes 0 and 2). */
    double forwardX() {
        return forwardX;
    }

    double forwardZ() {
        return forwardZ;
    }

        double forwardSpeed(Motion motion) {
        return motion.speed[0] * forwardX + motion.speed[2] * forwardZ;
    }

    /** How hard a control pushes forward. */
    double along(Control c) {
        return c.effect[0] * forwardX + c.effect[2] * forwardZ;
    }

    /**
     * Works out from what the controls do which ways this vehicle can move.
     */
    void survey(List<Control> controls) {
        pair(controls);
        // The line the controls push along hardest, whichever way round each one is.
        steersByBrakes = !turns(controls, false) && turns(controls, true);
        turnsStill = false;
        for (Control c : controls) {
            turnsStill |= use(c) && Math.abs(c.effect[Motion.YAW]) > MIN_TURN && c.learnedSpeed == 0.0;
        }
        double xx = 0.0, xz = 0.0, zz = 0.0, up = 0.0;
        for (Control c : controls) {
            if (c.learnedSpeed == 0.0) {
                xx += c.effect[0] * c.effect[0];
                xz += c.effect[0] * c.effect[2];
                zz += c.effect[2] * c.effect[2];
            }
            up += Math.abs(c.effect[Motion.UP]);
        }
        double angle = 0.5 * Math.atan2(2.0 * xz, xx - zz);
        forwardX = Math.cos(angle);
        forwardZ = Math.sin(angle);
        // Its front is the way it's told, if it can push along that line nearly as well as along its best one.
        double best = 0.0, along = 0.0;
        for (Control c : controls) {
            if (c.learnedSpeed == 0.0) {
                best += Math.abs(along(c));
                along += Math.abs(c.effect[0] * hintX + c.effect[2] * hintZ);
            }
        }
        if (along >= best * 0.5) {
            forwardX = hintX;
            forwardZ = hintZ;
        }
        double ahead = 0.0, back = 0.0, slide = 0.0;
        for (Control c : controls) {
            if (c.learnedSpeed == 0.0) {
                double push = along(c);
                double across = -c.effect[0] * forwardZ + c.effect[2] * forwardX;
                ahead += Math.max(push, c.min * push);
                back += Math.max(-push, -c.min * push);
                slide += Math.abs(across);
            }
        }
        boolean wrongEnd = forwardX * hintX + forwardZ * hintZ < 0.0;
        // Only the other way round if it can hardly go the way it's told.
        if (wrongEnd ? back > ahead * 0.25 : ahead < back * 0.25) {
            forwardX = -forwardX;
            forwardZ = -forwardZ;
            double swap = ahead;
            ahead = back;
            back = swap;
        }
        maxForward = ahead;
        hasForward = ahead > 0.01;
        canReverse = back > ahead * 0.3;
        canSlide = slide > ahead * 0.5;
        // Something lifts it, or its own lift does once it's fast enough (a plane's wings aren't a control).
        canFly = up > 0.3 || minSpeed > 0.0;
        double still = 0.0;
        for (Control c : controls) {
            // Only what pushes mainly up holds it up: a propeller pointing forward, its line tilted a little up
            // (a plane sitting nose up on its wheels), pushes up too, but not once it's level.
            if (c.learnedSpeed == 0.0 && Math.abs(c.effect[Motion.UP]) >= Math.hypot(c.effect[0], c.effect[2])) {
                still += Math.abs(c.effect[Motion.UP]);
            }
        }
        // Measured as forces (held still), lift is the whole of it, so it's set against the weight; measured as a
        // change in motion (the old way, gravity unknown), any lift at all was over its weight.
        hovers = Double.isNaN(gravity) ? still > 0.3 : restUp + still >= HOVER_SHARE * gravity;
        // Only something flying on its lift steers by tipping: a balloon or a car only rocks.
        canBank = needsSpeed() && tips(controls, true);
        canPitch = needsSpeed() && tips(controls, false);
        // Banking turns a plane even with no rudder.
        canTurn = turns(controls, true) || canBank && needsSpeed();
    }

    /** Pairs one-way controls that move the same thing opposite ways (two keys on one swivel). */
    private static void pair(List<Control> controls) {
        for (Control c : controls) {
            c.partner = null;
            c.leads = false;
        }
        for (int i = 0; i < controls.size(); i++) {
            Control one = controls.get(i);
            if (!one.learned || !one.integrates || one.min < 0.0 || one.partner != null) {
                continue;
            }
            for (int j = i + 1; j < controls.size(); j++) {
                Control other = controls.get(j);
                if (other.learned && other.integrates && other.min == 0.0 && other.partner == null && opposite(one, other)) {
                    one.partner = other;
                    other.partner = one;
                    one.leads = true;
                    break;
                }
            }
        }
    }

    /** Effects pointing (nearly) opposite ways, of about the same size. */
    private static boolean opposite(Control a, Control b) {
        double dot = 0.0, aa = 0.0, bb = 0.0;
        for (int axis = 0; axis < Motion.AXES; axis++) {
            dot += a.effect[axis] * b.effect[axis];
            aa += a.effect[axis] * a.effect[axis];
            bb += b.effect[axis] * b.effect[axis];
        }
        return aa > 1.0E-9 && bb > 1.0E-9 && dot < -0.8 * Math.sqrt(aa * bb) && aa < bb * 4.0 && bb < aa * 4.0;
    }

    /** Whether these can tip it both ways, across its front or along it. */
    private boolean tips(List<Control> controls, boolean across) {
        double one = 0.0, other = 0.0;
        for (Control c : controls) {
            if (c.learned) {
                double tip = across ? tiltAcross(c) : tiltAlong(c);
                one += Math.max(tip, c.min * tip);
                other += Math.max(-tip, -c.min * tip);
            }
        }
        return one > MIN_TILT && other > MIN_TILT;
    }

    /** Whether these can turn it both ways. */
    private static boolean turns(List<Control> controls, boolean brakesToo) {
        double left = 0.0, right = 0.0;
        for (Control c : controls) {
            if (brakesToo || !c.brakes()) {
                left += Math.max(c.effect[Motion.YAW], c.min * c.effect[Motion.YAW]);
                right += Math.max(-c.effect[Motion.YAW], -c.min * c.effect[Motion.YAW]);
            }
        }
        return left > MIN_TURN && right > MIN_TURN;
    }

    /** Pushes it forward or back, standing still too: an engine, not something that steers. */
    boolean drives(Control c) {
        return c.learned && !c.integrates && c.learnedSpeed == 0.0 && Math.abs(along(c)) > 0.01;
    }

    private boolean use(Control c) {
        return c.learned && (steersByBrakes || !c.brakes());
    }

    /** Call every tick, even when not driving, so it knows how the motion is changing. */
    void observe(Motion motion, List<Control> controls, double dt) {
        lastDt = dt;
        double blend = Math.min(1.0, dt / SMOOTH);
        if (settled.length != controls.size()) {
            settled = new double[controls.size()];
            last = null;
        }
        for (int i = 0; i < settled.length; i++) {
            Control c = controls.get(i);
            c.advance(dt);
            // A surface: where it is, smoothed as the motion is, so it's compared with what the motion shows of it.
            double now = c.integrates ? c.netPosition() : c.actual;
            settled[i] = last == null ? now : settled[i] + (now - settled[i]) * blend;
        }
        for (int a = 0; a < Motion.AXES; a++) {
            if (last == null) {
                accel[a] = 0.0;
            } else {
                double change = Math.clamp((motion.speed[a] - last[a]) / dt, -40.0, 40.0);
                accel[a] += (change - accel[a]) * blend;
            }
        }
        last = motion.speed.clone();
    }

    /** Holds its height with the controls learned so far, leaving one alone. */
    void hold(Motion motion, List<Control> controls, @Nullable Control except, double climb) {
        noReverse = false;
        double[] want = new double[Motion.AXES];
        double[] weight = new double[Motion.AXES];
        want[Motion.UP] = climb;
        wantedClimb = climb;
        weight[Motion.UP] = 2.0;
        apply(motion, controls, want, weight, except);
    }

    /**
     * Flies straight and level with the controls learned so far, leaving one alone and keeping {@code push} on whatever
     * drives it forward (set by the caller): for the air test, where stopping isn't an option.
     */
    void level(Motion motion, List<Control> controls, @Nullable Control except) {
        noReverse = needsSpeed();
        double[] want = new double[Motion.AXES];
        double[] weight = new double[Motion.AXES];
        // Something that tips it is how it climbs: pulling up straight to stop a sink is how planes stall.
        weight[Motion.UP] = canFly && !canPitch ? 1.0 : 0.0;
        weight[Motion.YAW] = canTurn ? 3.0 : 0.0;
        if (canTilt()) {
            lean(motion, want, true);
            weight[Motion.TILT_X] = 2.0;
            weight[Motion.TILT_Z] = 2.0;
        }
        apply(motion, controls, want, weight, except, true);
    }

    /** Whether it may shut down once it's there: not at points it's only passing, or it might never set off again. */
    void setMayPark(boolean park) {
        mayPark = park;
    }

    /**
     * Flying on its lift: nothing that pushes it backward is used. It stays up only by moving, so slowing it with reverse
     * thrust would drop it. Set by
     * {@link #drive} each tick, cleared by the other ways of steering it.
     */
    private boolean noReverse;
    /** Set by the caller around a {@link #drive}: nothing that pushes backward is used then, on the ground too. */
    private boolean reverseForbidden;

    void forbidReverse(boolean forbid) {
        reverseForbidden = forbid;
    }

    /** The lowest a control may be set to now: in flight on its lift, an engine only from off up the way that pushes it forward. */
    private double low(Control c) {
        return noReverse && drives(c) && along(c) > 0.0 ? Math.max(c.min, 0.0) : c.min;
    }

    private double high(Control c) {
        return noReverse && drives(c) && along(c) <= 0.0 ? 0.0 : 1.0;
    }

    /** @param toPoint world vector to where to head, {@code range} how close is close enough */
    void drive(Motion motion, List<Control> controls, Vector3dc toPoint, double range, boolean careful, boolean brake) {
        // Held up only by moving: it can't stop in the air, so near the point it circles round it instead.
        boolean flying = needsSpeed() && !motion.grounded();
        // On the ground needing speed to fly: a take-off, full ahead until it's fast enough, then the nose up.
        rolling = needsSpeed() && motion.grounded() && !brake;
        noReverse = flying || rolling || reverseForbidden;
        if (flying && toPoint.y() < CRUISE_CLEARANCE - motion.clearance) {
            // Flying on its lift it can't stop, and a goal on the ground is no height to fly at: never lower than
            // this far over the ground under it, wherever the goal is.
            toPoint = new Vector3d(toPoint.x(), CRUISE_CLEARANCE - motion.clearance, toPoint.z());
        }
        boolean wasLoitering = loitering;
        loitering = false;
        // Only where it's to stay: on the way, the point it steers for is always a little ahead.
        if (flying && mayPark) {
            double radius = loiterRadius(range);
            // Once circling, it keeps at it a good way out, or drifting off the circle would turn it back in.
            if (Math.hypot(toPoint.x(), toPoint.z()) <= radius * (wasLoitering ? 2.0 : 1.0) + range + 2.0) {
                if (!wasLoitering) {
                    loiterSide = 0.0;
                }
                toPoint = aroundPoint(motion, toPoint, radius);
                range = 0.0;
                loitering = true;
            }
        }
        double x = motion.localX(toPoint.x(), toPoint.z());
        double z = motion.localZ(toPoint.x(), toPoint.z());
        double distance = Math.hypot(x, z);
        double left = Math.max(0.0, distance - range);
        // There and stopped: shut everything down but what holds it up, until it's some way off again.
        parked = mayPark && !flying && !rolling && (parked ? left <= RESTART : left <= 0.0
                && Math.hypot(motion.speed[0], motion.speed[2]) < PARK_SPEED && Math.abs(motion.speed[Motion.YAW]) < PARK_TURN);
        if (parked) {
            hold(motion, controls, null, Math.clamp(toPoint.y() * 0.25, -MAX_CLIMB, MAX_CLIMB));
            for (Control c : controls) {
                if (Math.abs(c.effect[Motion.UP]) <= 0.3) {
                    c.value = 0.0;
                }
            }
            return;
        }
        double[] want = new double[Motion.AXES];
        want[Motion.UP] = Math.clamp(toPoint.y() * 0.25, -MAX_CLIMB, MAX_CLIMB);
        wantedClimb = want[Motion.UP];
        double room = left + runway * 0.5;
        double fast = Math.min(Math.min(topSpeed, MAX_SPEED * gentle),
                Math.min(room * (canReverse ? 0.35 : 0.2), Math.sqrt(Math.max(0.0, maxForward) * room)));
        if (brake) {
            fast = 0.0;
        }
        if (flying || rolling) {
            // It flies at the speed it was tested at (its minimum is a share of that); slower and it sinks. On the
            // ground it runs up to that whatever's ahead and however near the goal is (it can't stop in the air).
            fast = Math.max(rolling ? 0.0 : fast, minSpeed() * CRUISE);
            left = Math.max(left, 1.0);
        }
        if (distance > 1.0E-6 && hasForward && left > 0.0) {
            if (canSlide && !careful) {
                want[0] = x / distance * fast;
                want[2] = z / distance * fast;
            }
            double ahead = x * forwardX + z * forwardZ;
            double across = -x * forwardZ + z * forwardX;
            double drift = -motion.speed[0] * forwardZ + motion.speed[2] * forwardX;
            double heading = Math.atan2(-across + drift * Math.min(1.0, distance * 0.1), ahead);
            // Facing away, the short way round keeps changing sides: pick one and stick with it.
            if (Math.abs(heading) < 2.2) {
                turnSide = 0.0;
            } else if (turnSide == 0.0) {
                turnSide = Math.signum(heading);
            } else {
                heading = turnSide * Math.abs(heading);
            }
            boolean turnsOnlyMoving = false;
            boolean turnsStill = false;
            for (Control c : controls) {
                if (use(c) && Math.abs(c.effect[Motion.YAW]) > MIN_TURN) {
                    turnsOnlyMoving |= c.learnedSpeed != 0.0;
                    turnsStill |= c.learnedSpeed == 0.0;
                }
            }
            // Facing away, a car or ship holds back until it's turned; something flying can't slow down to turn.
            double along = flying ? fast : fast * Math.max(0.0, Math.cos(heading));
            if (turnsOnlyMoving && !turnsStill) {
                // Has to roll to turn. Facing well away, back up if it can while swinging the nose round.
                along = Math.max(along, Math.min(fast, 2.0));
            }
            want[0] = forwardX * along;
            want[2] = forwardZ * along;
            // Near enough straight is straight: only correct once clearly off course, and then until properly on it.
            // Something flying takes seconds to bank in and out, so it steers smoothly, easing the turn off as it comes
            // round; switching a turn on and off makes it weave.
            turning = flying || Math.abs(heading) > (turning ? ON_COURSE : OFF_COURSE);
            if (turning) {
                want[Motion.YAW] = Math.clamp(heading * (flying ? FLYING_TURN_GAIN : 0.7), -MAX_TURN, MAX_TURN);
                watchTurn(motion, want[Motion.YAW]);
            }
        }
        if (canTilt()) {
            lean(motion, want, flying);
        }
        double[] weight = weights();
        if (!turning) {
            // Just keep it from spinning.
            weight[Motion.YAW] *= STEADY;
        }
        apply(motion, controls, want, weight, null);
        if (flying && Math.abs(forwardSpeed(motion)) < minSpeed() * CRUISE) {
            // Flying on its lift and not yet up to cruising speed: everything that pushes it along stays full. An
            // engine that also tips it (a propeller line pointing a little up) is never eased off to pitch it: slow,
            // that looks cheaper to the solver than the surfaces, and losing speed is how it falls.
            for (Control c : controls) {
                if (drives(c) && along(c) > 0.0) {
                    c.value = 1.0;
                }
            }
        } else if (flying) {
            // Faster than that it may ease off, but never so far it can't keep flying.
            for (Control c : controls) {
                if (drives(c) && along(c) > 0.0) {
                    c.value = Math.max(c.value, FLYING_FLOOR);
                }
            }
        }
        if (rolling) {
            // A take-off run is full ahead: easing up to it wastes the runway. What only works on the move is left
            // alone until it's fast enough to fly: slow, a surface does next to nothing, so levelling with it puts
            // it hard over, and on the ground that's only drag.
            boolean rotating = Math.abs(forwardSpeed(motion)) >= minSpeed() * ROTATE_AT;
            if (rotating) {
                // Fast enough: the attitude controller holds the nose up and the wings level until it's off.
                attitude.build(controls, this);
                attitude.update(motion, this, 0.0, ROTATE_NOSE, 0.0, forwardSpeed(motion), lastDt);
            } else {
                attitude.reset();
            }
            for (Control c : controls) {
                if (drives(c) && along(c) > 0.0) {
                    c.value = 1.0;
                } else if (c.learnedSpeed != 0.0 && !rotating) {
                    c.value = 0.0;
                } else if (rotating && !drives(c) && !attitude.uses(c)) {
                    c.value = 0.0;
                }
            }
        }
    }

    /**
     * Two controls whose effects (beyond pushing along) point mostly opposite ways (nose up and nose down, roll one way
     * and the other) are never both on: only what one is on more than the other is left.
     */
    static void netOpposites(List<Control> controls) {
        for (int i = 0; i < controls.size(); i++) {
            for (int j = i + 1; j < controls.size(); j++) {
                Control a = controls.get(i);
                Control b = controls.get(j);
                if (a.min >= 0.0 && b.min >= 0.0 && opposes(a, b)) {
                    double both = Math.min(Math.max(0.0, a.value), Math.max(0.0, b.value));
                    a.value -= both;
                    b.value -= both;
                }
            }
        }
    }

    /** What two controls do, beyond pushing along, points mostly opposite ways. */
    static boolean opposes(Control a, Control b) {
        double dot = 0.0;
        double aa = 0.0;
        double bb = 0.0;
        for (int axis = Motion.UP; axis < Motion.AXES; axis++) {
            if (axis == 2) {
                continue;
            }
            dot += a.effect[axis] * b.effect[axis];
            aa += a.effect[axis] * a.effect[axis];
            bb += b.effect[axis] * b.effect[axis];
        }
        return aa > 0.0 && bb > 0.0 && dot < -0.6 * Math.sqrt(aa * bb);
    }

    /** How fast it last wanted to climb (blocks/s). */
    double wantedClimb() {
        return wantedClimb;
    }

    /** Some control turns it while it's standing still (cars only turn while rolling). */
    boolean canTurnOnTheSpot() {
        return turnsStill;
    }

    /**
     * Turns on the spot until {@code (gunX, gunZ)} points along {@code (toX, toZ)} (both in the vehicle's level frame),
     * holding its place and height meanwhile. True once it's within {@code tolerance} radians and has stopped turning;
     * inside the tolerance it only stops the turn, so it settles instead of hunting back and forth.
     */
    boolean face(Motion motion, List<Control> controls, double gunX, double gunZ, double toX, double toZ,
                 double tolerance) {
        parked = false;
        double gun = Math.hypot(gunX, gunZ);
        double to = Math.hypot(toX, toZ);
        if (gun < 1.0E-6 || to < 1.0E-6) {
            hold(motion, controls, null, 0.0);
            return true;
        }
        double fx = gunX / gun;
        double fz = gunZ / gun;
        // The same turn sign as drive(): heading is how far round toward the target it has to go.
        double ahead = toX * fx + toZ * fz;
        double across = -toX * fz + toZ * fx;
        double heading = Math.atan2(-across, ahead);
        boolean within = Math.abs(heading) < tolerance;
        double[] want = new double[Motion.AXES];
        want[Motion.YAW] = within ? 0.0 : Math.clamp(heading * 0.7, -MAX_TURN, MAX_TURN);
        apply(motion, controls, want, weights(), null);
        return within && Math.abs(motion.speed[Motion.YAW]) < PARK_TURN;
    }

    /**
     * The point to head for to circle round {@code center} (relative to the vehicle) at {@code radius}, the way it's
     * already going round.
     */
    private Vector3d aroundPoint(Motion motion, Vector3dc center, double radius) {
        double px = -center.x();
        double pz = -center.z();
        double worldX = motion.speed[0] * motion.cos - motion.speed[2] * motion.sin;
        double worldZ = motion.speed[0] * motion.sin + motion.speed[2] * motion.cos;
        // The way it's going round when it starts, kept: near the middle that would keep changing.
        if (loiterSide == 0.0) {
            loiterSide = px * worldZ - pz * worldX >= 0.0 ? 1.0 : -1.0;
        }
        double angle = Math.atan2(pz, px) + loiterSide * LOITER_LEAD;
        return new Vector3d(center.x() + Math.cos(angle) * radius, center.y(), center.z() + Math.sin(angle) * radius);
    }

    /** Turning as hard as it's asked to: how wide that turn is shows how tight it can turn. */
    private void watchTurn(Motion motion, double wantedTurn) {
        double speed = Math.abs(forwardSpeed(motion));
        double turn = Math.abs(motion.speed[Motion.YAW]);
        // Only once it's really turning: just starting a turn, it looks far wider than it is.
        if (Math.abs(wantedTurn) < MAX_TURN * 0.9 || speed < 1.0 || turn < MEASURED_TURN || motion.grounded()) {
            return;
        }
        double radius = Math.min(speed / turn, MAX_TURN_RADIUS);
        // Quick to believe a tighter turn, slow to give one up: one turn may not have been its hardest.
        double now = turnRadius();
        turnRadius = now + (radius - now) * (radius < now ? 0.05 : 0.002);
    }

    /**
     * How it should lean: into the turn it wants (a lean pushes it sideways by that share of its lift), and if it flies
     * on its lift, nose up or down along the climb it wants. Asks for tipping toward that.
     */
    private void lean(Motion motion, double[] want, boolean flying) {
        double speed = forwardSpeed(motion);
        double across = 0.0;
        double along = 0.0;
        if (canBank && Math.abs(speed) > 1.0 && !motion.grounded()) {
            // Turning at w needs v x w toward the inside; the inside of a positive turn is the negative side.
            across = Math.clamp(-speed * want[Motion.YAW] / GRAVITY, -MAX_BANK, MAX_BANK);
        }
        if (canPitch && rolling) {
            // Taking off: level until it's fast enough to fly, then nose up.
            along = Math.abs(speed) >= minSpeed() * ROTATE ? -MAX_PITCH : 0.0;
        } else if (canPitch && flying) {
            // Nose up leans its up backward: along the climb it wants, and more by how far its climb is off that.
            // Too slow: nose down to pick up speed, whatever the climb wanted.
            // Climbing trades speed for height, so it only climbs with speed to spare: slow, it's all nose down.
            double fastNow = Math.max(1.0, Math.abs(speed));
            double climb = -(want[Motion.UP] + (want[Motion.UP] - motion.speed[Motion.UP]) * CLIMB_CORRECTION) / fastNow;
            double spare = Math.clamp((Math.abs(speed) - minSpeed() * 1.1) / (minSpeed() * 0.4), 0.0, 1.0);
            double slow = Math.clamp((minSpeed() * 1.15 - Math.abs(speed)) / minSpeed(), 0.0, 1.0);
            along = Math.clamp(Math.clamp(climb, -MAX_PITCH, MAX_PITCH) * (climb < 0.0 ? spare : 1.0)
                    + slow * MAX_PITCH * 2.0, -MAX_PITCH, MAX_PITCH);
        }
        double tiltX = along * forwardX - across * forwardZ;
        double tiltZ = along * forwardZ + across * forwardX;
        want[Motion.TILT_X] = Math.clamp((tiltX - motion.tiltX) * TILT_GAIN, -MAX_TILT_RATE, MAX_TILT_RATE);
        want[Motion.TILT_Z] = Math.clamp((tiltZ - motion.tiltZ) * TILT_GAIN, -MAX_TILT_RATE, MAX_TILT_RATE);
    }

    private double[] weights() {
        double[] weight = new double[Motion.AXES];
        // Flying on its lift, it climbs by pitching (see lean), not by pulling up straight.
        weight[Motion.UP] = !canFly ? 0.0 : needsSpeed() && canPitch ? 0.0 : 2.0;
        weight[Motion.YAW] = 3.0;
        if (canTilt()) {
            weight[Motion.TILT_X] = 2.0;
            weight[Motion.TILT_Z] = 2.0;
        }
        // Only push along the ways it can go: the rest would fight what it can do.
        if (hasForward) {
            weight[0] = canSlide ? 1.0 : Math.abs(forwardX);
            weight[2] = canSlide ? 1.0 : Math.abs(forwardZ);
        }
        return weight;
    }

    private void apply(Motion motion, List<Control> controls, double[] want, double[] weight, @Nullable Control except) {
        apply(motion, controls, want, weight, except, false);
    }

    /** @param keepDrive leave what drives it forward as it is (the caller sets it) */
    private void apply(Motion motion, List<Control> controls, double[] want, double[] weight, @Nullable Control except,
                       boolean keepDrive) {
        int n = controls.size();
        double speed = forwardSpeed(motion);
        double[] missing = new double[Motion.AXES];
        for (int a = 0; a < Motion.AXES; a++) {
            double target = Math.clamp((want[a] - motion.speed[a]) * GAIN[a], -limit(a), limit(a));
            missing[a] = target - accel[a];
        }
        // Engines that make it lean: go easier from now on, and slowly try a little more. A vehicle that tips on
        // purpose (banking) only minds leaning far over.
        double easy = canTilt() ? 0.5 : 0.86;
        gentle = canTilt() ? gentle : Math.clamp(gentle + (motion.upright < easy ? -0.02 : 0.0005), 0.15, 1.0);
        // Leaning hard: stop pushing sideways, whatever is tipping it over.
        double lean = Math.clamp((motion.upright - (easy - 0.06)) / 0.12, 0.0, 1.0);
        double[] row = weight.clone();
        row[0] *= lean;
        row[2] *= lean;
        double[][] effects = new double[n][Motion.AXES];
        double[] size = new double[n];
        double biggest = 0.0;
        for (int i = 0; i < n; i++) {
            Control c = controls.get(i);
            // Of a pair, only the one that leads is steered.
            if (c == except || !use(c) || keepDrive && drives(c) || c.partner != null && (!c.leads || c.partner == except)) {
                continue;
            }
            for (int a = 0; a < Motion.AXES; a++) {
                effects[i][a] = c.effect(a, speed) * row[a];
                size[i] += effects[i][a] * effects[i][a];
            }
            biggest = Math.max(biggest, size[i]);
        }
        double[] residual = new double[Motion.AXES];
        for (int a = 0; a < Motion.AXES; a++) {
            residual[a] = -missing[a] * row[a];
        }
        double[] change = new double[n];
        for (int sweep = 0; sweep < SWEEPS; sweep++) {
            for (int i = 0; i < n; i++) {
                if (size[i] <= 1.0E-12) {
                    continue;
                }
                Control c = controls.get(i);
                // A slow control is set past where it should end up, so it gets there sooner.
                double lead = lead(c);
                double regular = size[i] * 0.05 + 1.0E-6;
                double gradient = regular * change[i];
                for (int a = 0; a < Motion.AXES; a++) {
                    gradient += effects[i][a] * residual[a];
                }
                double next = change[i] - gradient / (size[i] + regular);
                if (c.integrates) {
                    // Where to have it (from where the motion shows it was), within its range; one way only if it
                    // can't be moved back.
                    double low = c.min < 0.0 || c.partner != null ? -c.range : c.netPosition();
                    next = Math.clamp(next, Math.min(0.0, low - settled[i]), Math.max(0.0, c.range - settled[i]));
                } else {
                    double low = low(c);
                    double high = high(c);
                    next = Math.clamp(next, Math.min(0.0, (low - settled[i]) / lead), Math.max(0.0, (high - settled[i]) / lead));
                }
                double delta = next - change[i];
                for (int a = 0; a < Motion.AXES; a++) {
                    residual[a] += effects[i][a] * delta;
                }
                change[i] = next;
            }
        }
        for (int i = 0; i < n; i++) {
            Control c = controls.get(i);
            if (c == except || !c.learned || keepDrive && drives(c) || c.partner != null && (!c.leads || c.partner == except)) {
                continue;
            }
            if (c.integrates && use(c)) {
                // Move it there over the next half second, then hold it (a speed of 0).
                double rate = size[i] <= 1.0E-12 ? 0.0
                        : Math.clamp((settled[i] + change[i] - c.netPosition()) / INTEGRATE_TIME, -1.0, 1.0);
                if (c.partner != null) {
                    c.value = Math.max(rate, 0.0);
                    c.partner.value = Math.max(-rate, 0.0);
                } else {
                    c.value = Math.clamp(rate, c.min, 1.0);
                }
                continue;
            }
            if (!use(c)) {
                c.value = 0.0;
            } else if (size[i] <= 1.0E-12) {
                c.value *= 0.9; // of no use right now: let it rest
            } else {
                double next = Math.clamp(settled[i] + change[i] * lead(c), low(c), high(c));
                // Ease back what isn't needed, so controls that cancel out don't creep up against each other.
                boolean holds = Math.abs(c.effect[Motion.UP]) > 0.3;
                c.value = holds ? next : next * 0.985;
            }
        }
    }

    private double limit(int axis) {
        return axis == 0 || axis == 2 ? LIMIT[axis] * gentle : LIMIT[axis];
    }

    private static double lead(Control c) {
        return c.lag > 1.0 ? 1.0 + c.lag * 1.2 : 0.15;
    }
}
