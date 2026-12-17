package com.reetro.lostinthesky.ai;

import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Moves any vehicle with whatever controls it has. Each tick it decides how the vehicle should be moving, compares that
 * with how its motion is really changing, and nudges the controls by what should close the gap, going by what
 * {@link ControlLearner} found each one does. Weight, lift, drag and the like never need to be known: they're part of
 * the motion it measures. Plain Java, so it can be simulated standalone.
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
    private static final double[] GAIN = {0.6, 0.6, 0.6, 2.0};
    private static final double[] LIMIT = {3.0, 1.5, 3.0, 2.0};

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

    /** Which way its front is, in the vehicle's level frame. */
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

    boolean canMove() {
        return hasForward;
    }

    double acceleration(int axis) {
        return accel[axis];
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
        canFly = up > 0.3;
        canTurn = turns(controls, true);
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

    private boolean use(Control c) {
        return c.learned && (steersByBrakes || !c.brakes());
    }

    /** Call every tick, even when not driving, so it knows how the motion is changing. */
    void observe(Motion motion, List<Control> controls, double dt) {
        double blend = Math.min(1.0, dt / SMOOTH);
        if (settled.length != controls.size()) {
            settled = new double[controls.size()];
            last = null;
        }
        for (int i = 0; i < settled.length; i++) {
            Control c = controls.get(i);
            c.advance(dt);
            settled[i] = last == null ? c.actual : settled[i] + (c.actual - settled[i]) * blend;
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
        apply(motion, controls, new double[] {0.0, climb, 0.0, 0.0}, new double[] {0.0, 2.0, 0.0, 0.0}, except);
    }

    /** Whether it may shut down once it's there: not at points it's only passing, or it might never set off again. */
    void setMayPark(boolean park) {
        mayPark = park;
    }

    /** @param toPoint world vector to where to head, {@code range} how close is close enough */
    void drive(Motion motion, List<Control> controls, Vector3dc toPoint, double range, boolean careful, boolean brake) {
        double x = motion.localX(toPoint.x(), toPoint.z());
        double z = motion.localZ(toPoint.x(), toPoint.z());
        double distance = Math.hypot(x, z);
        double left = Math.max(0.0, distance - range);
        // There and stopped: shut everything down but what holds it up, until it's some way off again.
        parked = mayPark && (parked ? left <= RESTART : left <= 0.0
                && Math.hypot(motion.speed[0], motion.speed[2]) < PARK_SPEED && Math.abs(motion.speed[Motion.YAW]) < PARK_TURN);
        if (parked) {
            double climb = Math.clamp(toPoint.y() * 0.25, -MAX_CLIMB, MAX_CLIMB);
            apply(motion, controls, new double[] {0.0, climb, 0.0, 0.0}, new double[] {0.0, 2.0, 0.0, 0.0}, null);
            for (Control c : controls) {
                if (Math.abs(c.effect[Motion.UP]) <= 0.3) {
                    c.value = 0.0;
                }
            }
            return;
        }
        double[] want = new double[Motion.AXES];
        want[Motion.UP] = Math.clamp(toPoint.y() * 0.25, -MAX_CLIMB, MAX_CLIMB);
        double room = left + runway * 0.5;
        double fast = Math.min(Math.min(topSpeed, MAX_SPEED * gentle),
                Math.min(room * (canReverse ? 0.35 : 0.2), Math.sqrt(Math.max(0.0, maxForward) * room)));
        if (brake) {
            fast = 0.0;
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
            double along = fast * Math.max(0.0, Math.cos(heading));
            if (turnsOnlyMoving && !turnsStill) {
                // Has to roll to turn. Facing well away, back up if it can while swinging the nose round.
                along = Math.max(along, Math.min(fast, 2.0));
            }
            want[0] = forwardX * along;
            want[2] = forwardZ * along;
            // Near enough straight is straight: only correct once clearly off course, and then until properly on it.
            turning = Math.abs(heading) > (turning ? ON_COURSE : OFF_COURSE);
            if (turning) {
                want[Motion.YAW] = Math.clamp(heading * 0.7, -MAX_TURN, MAX_TURN);
            }
        }
        double[] weight = weights();
        if (!turning) {
            // Just keep it from spinning.
            weight[Motion.YAW] *= STEADY;
        }
        apply(motion, controls, want, weight, null);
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

    private double[] weights() {
        double[] weight = {0.0, canFly ? 2.0 : 0.0, 0.0, 3.0};
        // Only push along the ways it can go: the rest would fight what it can do.
        if (hasForward) {
            weight[0] = canSlide ? 1.0 : Math.abs(forwardX);
            weight[2] = canSlide ? 1.0 : Math.abs(forwardZ);
        }
        return weight;
    }

    private void apply(Motion motion, List<Control> controls, double[] want, double[] weight, @Nullable Control except) {
        int n = controls.size();
        double speed = forwardSpeed(motion);
        double[] missing = new double[Motion.AXES];
        for (int a = 0; a < Motion.AXES; a++) {
            double target = Math.clamp((want[a] - motion.speed[a]) * GAIN[a], -limit(a), limit(a));
            missing[a] = target - accel[a];
        }
        // Engines that make it lean: go easier from now on, and slowly try a little more.
        gentle = Math.clamp(gentle + (motion.upright < 0.86 ? -0.02 : 0.0005), 0.15, 1.0);
        // Leaning hard: stop pushing sideways, whatever is tipping it over.
        double lean = Math.clamp((motion.upright - 0.8) / 0.12, 0.0, 1.0);
        double[] row = weight.clone();
        row[0] *= lean;
        row[2] *= lean;
        double[][] effects = new double[n][Motion.AXES];
        double[] size = new double[n];
        double biggest = 0.0;
        for (int i = 0; i < n; i++) {
            Control c = controls.get(i);
            if (c == except || !use(c)) {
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
                next = Math.clamp(next, (c.min - settled[i]) / lead, (1.0 - settled[i]) / lead);
                double delta = next - change[i];
                for (int a = 0; a < Motion.AXES; a++) {
                    residual[a] += effects[i][a] * delta;
                }
                change[i] = next;
            }
        }
        for (int i = 0; i < n; i++) {
            Control c = controls.get(i);
            if (c == except || !c.learned) {
                continue;
            }
            if (!use(c)) {
                c.value = 0.0;
            } else if (size[i] <= 1.0E-12) {
                c.value *= 0.9; // of no use right now: let it rest
            } else {
                double next = Math.clamp(settled[i] + change[i] * lead(c), c.min, 1.0);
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
