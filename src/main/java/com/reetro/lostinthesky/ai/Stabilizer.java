package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps a vehicle level and at its height while it's learning in the air, before the air test has said what anything
 * does (plain Java). A plane that took off and climbed slowly rolled over with nothing yet to level it, and sank into the
 * ground during the air test.
 *
 * <p><b>Seeds.</b> What a press on the take-off run did to the forces is handed in first ({@link #seed}), so the control
 * that took it off can hold it from the moment it leaves the ground.
 *
 * <p><b>Survey.</b> Then a quick look at each on/off control (not engines, not shafts, which may move a swivel and
 * leave it there), the unseeded ones first and the seeded ones again at flying speed: from where it is, switched the
 * other way for {@link #PULSE} seconds and back, and the change in the forces on it (see {@link ForceSensor}) is how it
 * tips the vehicle and pushes it up. What's already found keeps holding it meanwhile (all but the one being looked at),
 * and what those were known to add is taken off the reading; anything not yet found is held still. Forces show at once,
 * so this takes a few seconds for all of them. What's found is kept here only, never as the learned effects: the air
 * test still learns those properly.
 *
 * <p><b>Holding.</b> Every tick, what was found sets the controls (but the one the air test is trying, and the one being
 * surveyed) so the vehicle rolls level and pitches toward its height: nose up while it's low, down while it's high,
 * damped by how fast it's already tipping.
 */
final class Stabilizer {
    /** Survey: the forces before, then with the control the other way this long (s), the last part of it read. */
    private static final double BASE = 0.25;
    private static final double PULSE = 0.45;
    private static final double READ_FROM = 0.2;
    private static final double BACK = 0.3;
    /** A tipping change (per s²) or push up (blocks/s²) under this is nothing. */
    private static final double TIP_NOISE = 0.03;
    private static final double UP_NOISE = 0.3;
    /** Holding: nose up per block below the height (sine), less per block/s already climbing; at most down this far. */
    private static final double CLIMB_GAIN = 0.03;
    private static final double CLIMB_DAMP = 0.04;
    private static final double MAX_NOSE_DOWN = 0.15;
    /** Holding: how hard it tips toward where it should be, and how much it's held back by tipping already. */
    private static final double TIP_GAIN = 2.5;
    private static final double TIP_DAMP = 2.0;
    /**
     * Holding: what's left over adds up (a steady pull it doesn't know of, a weak reading) and is leaned against, per
     * block-second below the height and per second rolled; at most this much nose up or tipping from it.
     */
    private static final double HEIGHT_SUM_GAIN = 0.004;
    private static final double HEIGHT_SUM_MAX = 0.1;
    private static final double HEIGHT_SUM_NEAR = 15.0;
    private static final double ROLL_SUM_GAIN = 1.0;
    private static final double ROLL_SUM_MAX = 0.3;

    /** What each surveyed control does per unit of value: tipping X, tipping Z, up, turning. */
    private final Map<Control, double[]> found = new HashMap<>();
    private final java.util.Set<Control> seeded = new java.util.HashSet<>();
    private final List<Control> queue = new ArrayList<>();
    private boolean started;
    private boolean surveyed;
    private int index;
    private double time;
    private double from;
    private double to;
    private final double[] base = new double[Motion.AXES];
    private final double[] pulse = new double[Motion.AXES];
    private int baseCount;
    private int pulseCount;
    private final Map<Control, Double> frozen = new HashMap<>();
    /** Left to whoever else is driving it during the survey (the control climbing it out). */
    private Control free;
    private double heightSum;
    private double rollSum;

    void reset() {
        found.clear();
        seeded.clear();
        queue.clear();
        frozen.clear();
        started = false;
        surveyed = false;
        heightSum = 0.0;
        rollSum = 0.0;
    }

    boolean surveyed() {
        return surveyed;
    }

    /** It knows something that tips it along its front and something that tips it across: it can hold it level. */
    boolean canHold(Pilot pilot) {
        double fx = pilot.forwardX();
        double fz = pilot.forwardZ();
        boolean along = false;
        boolean across = false;
        for (double[] e : found.values()) {
            along |= Math.abs(e[0] * fx + e[1] * fz) > TIP_NOISE;
            across |= Math.abs(-e[0] * fz + e[1] * fx) > TIP_NOISE;
        }
        return along && across;
    }

    boolean canPitch(Pilot pilot) {
        double fx = pilot.forwardX();
        double fz = pilot.forwardZ();
        for (double[] e : found.values()) {
            if (Math.abs(e[0] * fx + e[1] * fz) > TIP_NOISE) {
                return true;
            }
        }
        return false;
    }

    /**
     * What a press already showed it does (the change in the forces per unit of value, on Motion's axes), before any
     * survey; the survey looks at it again later.
     */
    void seed(Control c, double[] change) {
        if (surveyed || c.min != 0.0) {
            return;
        }
        double[] e = {Math.abs(change[Motion.TILT_X]) > TIP_NOISE ? change[Motion.TILT_X] : 0.0,
                Math.abs(change[Motion.TILT_Z]) > TIP_NOISE ? change[Motion.TILT_Z] : 0.0,
                Math.abs(change[Motion.UP]) > UP_NOISE ? change[Motion.UP] : 0.0, change[Motion.YAW]};
        if (e[0] != 0.0 || e[1] != 0.0 || e[2] != 0.0) {
            found.put(c, e);
            seeded.add(c);
        }
    }

    /** The control the survey is switching now, or null. */
    Control surveying() {
        return surveyed || !started || index < 0 || index >= queue.size() ? null : queue.get(index);
    }

    /** For the black box: what the survey found. */
    String describe(List<Control> order) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Control, double[]> e : found.entrySet()) {
            double[] v = e.getValue();
            b.append(String.format(java.util.Locale.ROOT, " c%d tip %+.2f %+.2f up %+.2f yaw %+.2f;", order.indexOf(e.getKey()),
                    v[0], v[1], v[2], v[3]));
        }
        return b.toString();
    }

    /**
     * One tick of the survey: call after everything else has set the controls. True while it's still going (it has set
     * the controls then). Without force readings it ends at once with nothing found.
     */
    boolean survey(List<Control> controls, Pilot pilot, double[] forces, double dt, Control free) {
        if (surveyed) {
            return false;
        }
        if (forces == null) {
            surveyed = true;
            return false;
        }
        if (!started) {
            started = true;
            double strongest = 0.0;
            for (Control c : controls) {
                if (pilot.drives(c)) {
                    strongest = Math.max(strongest, Math.abs(pilot.along(c)));
                }
            }
            for (Control c : controls) {
                boolean engine = pilot.drives(c) && Math.abs(pilot.along(c)) >= strongest * 0.3;
                if (!engine && c.min == 0.0 && !seeded.contains(c)) {
                    queue.add(c);
                }
            }
            int unseeded = queue.size();
            for (Control c : controls) {
                if (seeded.contains(c)) {
                    queue.add(c);
                }
            }
            if (queue.size() > unseeded) {
                // Those first looked at had the seeds' guesses taken off their readings; once the seeds are measured
                // at flying speed, they're looked at again.
                queue.addAll(queue.subList(0, unseeded).stream().toList());
            }
            index = -1;
            this.free = free;
            nextControl(controls, pilot);
        }
        if (index >= queue.size()) {
            surveyed = true;
            frozen.clear();
            return false;
        }
        Control c = queue.get(index);
        // Everything not found yet stays where it was when this one's look began; what's found keeps holding it.
        frozen.forEach((other, value) -> other.value = value);
        // What the found ones being moved meanwhile added, taken off, so the reading is this one's alone.
        double[] own = forces.clone();
        for (Map.Entry<Control, double[]> f : found.entrySet()) {
            if (f.getKey() != c) {
                double[] e = f.getValue();
                double s = f.getKey().sent;
                own[Motion.TILT_X] -= e[0] * s;
                own[Motion.TILT_Z] -= e[1] * s;
                own[Motion.UP] -= e[2] * s;
                own[Motion.YAW] -= e[3] * s;
            }
        }
        time += dt;
        if (time < BASE) {
            c.value = from;
            add(base, own);
            baseCount++;
        } else if (time < BASE + PULSE) {
            c.value = to;
            if (time >= BASE + READ_FROM) {
                add(pulse, own);
                pulseCount++;
            }
        } else if (time < BASE + PULSE + BACK) {
            c.value = from;
        } else {
            if (baseCount > 0 && pulseCount > 0) {
                double change = to - from;
                double[] e = new double[4];
                double tipX = (pulse[Motion.TILT_X] / pulseCount - base[Motion.TILT_X] / baseCount) / change;
                double tipZ = (pulse[Motion.TILT_Z] / pulseCount - base[Motion.TILT_Z] / baseCount) / change;
                double up = (pulse[Motion.UP] / pulseCount - base[Motion.UP] / baseCount) / change;
                double yaw = (pulse[Motion.YAW] / pulseCount - base[Motion.YAW] / baseCount) / change;
                e[0] = Math.abs(tipX) > TIP_NOISE ? tipX : 0.0;
                e[1] = Math.abs(tipZ) > TIP_NOISE ? tipZ : 0.0;
                e[2] = Math.abs(up) > UP_NOISE ? up : 0.0;
                e[3] = yaw;
                if (e[0] != 0.0 || e[1] != 0.0 || e[2] != 0.0) {
                    found.put(c, e);
                } else {
                    found.remove(c); // a seed that shows nothing at flying speed
                }
            }
            nextControl(controls, pilot);
            if (index >= queue.size()) {
                surveyed = true;
                frozen.clear();
                return false;
            }
        }
        return true;
    }

    private void nextControl(List<Control> controls, Pilot pilot) {
        index++;
        time = 0.0;
        baseCount = 0;
        pulseCount = 0;
        java.util.Arrays.fill(base, 0.0);
        java.util.Arrays.fill(pulse, 0.0);
        frozen.clear();
        if (index >= queue.size()) {
            return;
        }
        Control c = queue.get(index);
        from = c.value >= 0.5 ? 1.0 : 0.0;
        to = 1.0 - from;
        double strongest = 0.0;
        for (Control o : controls) {
            if (pilot.drives(o)) {
                strongest = Math.max(strongest, Math.abs(pilot.along(o)));
            }
        }
        for (Control o : controls) {
            boolean engine = pilot.drives(o) && Math.abs(pilot.along(o)) >= strongest * 0.3;
            if (o != c && !engine && o != free && !found.containsKey(o)) {
                frozen.put(o, o.value);
            }
        }
    }

    private static void add(double[] sum, double[] forces) {
        for (int a = 0; a < Motion.AXES; a++) {
            sum[a] += forces[a];
        }
    }

    /**
     * Sets what it found (not {@code except}, nor the one being surveyed) so it rolls level and pitches toward
     * {@code target} height.
     *
     * @param maxNoseUp how far nose up it may hold (sine), for climbing
     */
    void hold(Motion motion, List<Control> controls, Pilot pilot, Control except, double height, double target,
              double maxNoseUp, double dt) {
        double fx = pilot.forwardX();
        double fz = pilot.forwardZ();
        double noseDown = motion.tiltX * fx + motion.tiltZ * fz;
        double roll = -motion.tiltX * fz + motion.tiltZ * fx;
        double noseDownRate = motion.speed[Motion.TILT_X] * fx + motion.speed[Motion.TILT_Z] * fz;
        double rollRate = -motion.speed[Motion.TILT_X] * fz + motion.speed[Motion.TILT_Z] * fx;
        double below = target - height;
        if (Math.abs(below) < HEIGHT_SUM_NEAR) {
            heightSum = Math.clamp(heightSum + below * dt, -HEIGHT_SUM_MAX / HEIGHT_SUM_GAIN, HEIGHT_SUM_MAX / HEIGHT_SUM_GAIN);
        }
        rollSum = Math.clamp(rollSum - roll * dt, -ROLL_SUM_MAX / ROLL_SUM_GAIN, ROLL_SUM_MAX / ROLL_SUM_GAIN);
        double wantNoseUp = Math.clamp(CLIMB_GAIN * below + HEIGHT_SUM_GAIN * heightSum - CLIMB_DAMP * motion.speed[Motion.UP],
                -MAX_NOSE_DOWN, maxNoseUp);
        // Tipping wanted along the front (nose down positive) and across.
        double along = TIP_GAIN * (-wantNoseUp - noseDown) - TIP_DAMP * noseDownRate;
        double across = TIP_GAIN * -roll + ROLL_SUM_GAIN * rollSum - TIP_DAMP * rollRate;
        double wantX = along * fx - across * fz;
        double wantZ = along * fz + across * fx;
        List<Control> use = new ArrayList<>();
        Control looking = surveying();
        for (Control c : found.keySet()) {
            if (c != except && c != looking && controls.contains(c)) {
                use.add(c);
                c.value = 0.0;
            }
        }
        // A few rounds of fitting each in turn to what's left, within what each can be set to.
        double resX = wantX;
        double resZ = wantZ;
        for (int round = 0; round < 3; round++) {
            for (Control c : use) {
                double[] e = found.get(c);
                double size2 = e[0] * e[0] + e[1] * e[1];
                if (size2 < 1.0E-6) {
                    continue;
                }
                resX += c.value * e[0];
                resZ += c.value * e[1];
                double v = Math.clamp((resX * e[0] + resZ * e[1]) / size2, c.min, 1.0);
                c.value = v;
                resX -= v * e[0];
                resZ -= v * e[1];
            }
        }
    }
}
