package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds out what each control does by trying it and watching how the vehicle moves. Redstone first, since that's often
 * what keeps a vehicle in the air; once something is found that does, it's used to hold height for the rest. Controls
 * that do nothing on their own are tried again harder, then on the move, which is how it finds rudders and steering.
 * Plain Java, so it can be simulated standalone.
 */
final class ControlLearner {
    private static final double SETTLE = 1.5;
    private static final double MAX_SETTLE = 10.0;
    /** Get this far off the ground before trying engines. */
    private static final double CLEARANCE = 6.0;
    private static final double TRY = 2.5;
    /** What a control does is read this soon, before drag or steering away hides it. */
    private static final double READ = 0.8;
    /** Long enough to tell something quick from something filling up. */
    private static final double SHOWN = 1.6;
    /** Filling a balloon takes a while. */
    private static final double LONG_TRY = 20.0;
    /**
     * In the air, what a redstone control must change by to count: speed in blocks/s (turning: 0.3 x that in rad/s).
     * Small, since there's no ground to rock it: Justin's keys declutched one propeller each on a ship that only
     * drifted at 0.5 blocks/s, and slowed and turned it too little for the ground's 0.4 (learned as doing nothing).
     */
    private static final double NOTICED_IN_AIR = 0.12;
    /** On the ground: rocking dies down, something the control works doesn't. */
    private static final double NOTICED_ON_GROUND = 0.4;
    /** Blocks risen while redstone is on that count as lift, however slowly (a balloon that only just lifts the vehicle). */
    private static final double ROSE = 0.5;
    private static final double RUN_UP = 4.0;
    private static final double SHAFT_TEST = 0.25;
    private static final double RUN_TEST = 0.4;
    /** Fast enough to see what a rudder or steering does (blocks a second). Wheels would run off with it. */
    private static final double RUN_SPEED = 4.0;
    /** Smaller accelerations than these are noise. */
    private static final double[] NOISE = {0.03, 0.15, 0.03, 0.006};
    /** Effects this much smaller than the control's biggest are taken for crosstalk. */
    private static final double CROSSTALK = 0.12;
    private static final double GRAVITY = 11.0;

    private enum Pass { GENTLE, FULL, MOVING }

    private enum Step { SETTLE, RUN_UP, TRY }

    private final List<Control> queue = new ArrayList<>();
    private int index;
    /**
     * Times the current redstone test was started again because the vehicle was jolted (landing, a bump): a jolt isn't
     * what the control does. Only so many, since something that really shoves it hard shoves it every time.
     */
    private int jolts;
    private static final int MAX_JOLTS = 2;
    private Pass pass = Pass.GENTLE;
    private Step step = Step.SETTLE;
    private double time;
    private Motion before;
    private Motion mark;
    private double markTime;
    private final double[] drift = new double[Motion.AXES];
    private double[] reading;
    private boolean running;
    private double runSpeed;
    private double push;
    /** How far it has risen since it found out how to. */
    private double climbed;

    boolean running() {
        return running;
    }

    int done() {
        return Math.min(index + 1, queue.size());
    }

    int total() {
        return queue.size();
    }

    void start(List<Control> controls) {
        queue.clear();
        for (Control c : controls) {
            c.forget();
            c.value = 0.0;
            if (c.min == 0.0) {
                queue.add(c);
            }
        }
        for (Control c : controls) {
            if (c.min != 0.0) {
                queue.add(c);
            }
        }
        pass = Pass.GENTLE;
        climbed = 0.0;
        index = 0;
        jolts = 0;
        running = !queue.isEmpty();
        begin();
    }

    void cancel() {
        running = false;
    }

    private void begin() {
        step = Step.SETTLE;
        time = 0.0;
        mark = null;
    }

    void update(Motion motion, List<Control> controls, Pilot pilot, double dt) {
        if (!running) {
            return;
        }
        Control control = queue.get(index);
        pilot.survey(controls);
        for (Control c : controls) {
            if (c != control && !lifts(c)) {
                c.value = 0.0;
            }
        }
        // Keep height with what's known by now.
        if (pilot.canFly()) {
            climbed += motion.speed[Motion.UP] * dt;
            pilot.hold(motion, controls, control, climbed < CLEARANCE ? 1.5 : 0.0);
        }
        if (pass == Pass.MOVING && step != Step.SETTLE) {
            // Hold it steady during the test itself: making up for lost speed would hide a brake.
            push = step == Step.TRY ? push : Math.clamp((RUN_SPEED - pilot.forwardSpeed(motion)) * RUN_TEST / RUN_SPEED, 0.02, RUN_TEST);
            for (Control c : controls) {
                if (c != control && drives(c, pilot)) {
                    c.value = Math.clamp(push * Math.signum(pilot.along(c)), c.min, 1.0);
                }
            }
        }
        if (mark == null || time - markTime >= 1.0 && step == Step.SETTLE) {
            mark = motion;
            markTime = time;
        }
        time += dt;
        switch (step) {
            case SETTLE -> {
                control.value = 0.0;
                boolean clear = !pilot.canFly() || climbed >= CLEARANCE - 1.0 && Math.abs(motion.speed[Motion.UP]) < 0.6;
                // Not falling or bouncing either: a ship still landing (just spawned, say) would land mid-test.
                boolean still = clear && Math.hypot(motion.speed[0], motion.speed[2]) < 0.15 && Math.abs(motion.speed[Motion.YAW]) < 0.03
                        && Math.abs(motion.speed[Motion.UP]) < 0.3;
                if (time >= SETTLE && still && time - markTime >= 0.5 || time >= MAX_SETTLE) {
                    double passed = Math.max(dt, time - markTime);
                    for (int a = 0; a < Motion.AXES; a++) {
                        drift[a] = (motion.speed[a] - mark.speed[a]) / passed;
                    }
                    next(pass == Pass.MOVING ? Step.RUN_UP : Step.TRY, motion);
                }
            }
            case RUN_UP -> {
                if (time >= RUN_UP) {
                    runSpeed = pilot.forwardSpeed(motion);
                    Arrays.fill(drift, 0.0);
                    next(Step.TRY, motion);
                }
            }
            case TRY -> {
                control.value = control.min < 0.0 && pass != Pass.FULL ? (pass == Pass.MOVING ? 0.5 : SHAFT_TEST) : 1.0;
                if (reading == null && time >= READ) {
                    reading = change(motion);
                }
                if (control.min == 0.0 && pass != Pass.MOVING) {
                    tryLong(motion, control, controls, pilot);
                } else if (time >= TRY) {
                    finish(motion, control, controls, pilot, 0.0);
                }
            }
        }
    }

    private static boolean lifts(Control c) {
        return c.learned && Math.abs(c.effect[Motion.UP]) > 0.3;
    }

    /** Does nothing but turn it, if that. Might be a rudder that caught a little way while coasting. */
    private static boolean onlyTurns(Control c, double strongest) {
        return c.effect[Motion.UP] == 0.0 && Math.hypot(c.effect[0], c.effect[2]) <= strongest * 0.1;
    }

    private static boolean drives(Control c, Pilot pilot) {
        return c.learned && c.learnedSpeed == 0.0 && Math.abs(pilot.along(c)) > 0.01;
    }

    private void next(Step to, Motion motion) {
        rose = 0.0;
        step = to;
        time = 0.0;
        before = motion;
        reading = null;
    }

    /** How its motion has changed since the test began, in the direction it was facing then. */
    private double[] change(Motion motion) {
        double worldX = motion.speed[0] * motion.cos - motion.speed[2] * motion.sin;
        double worldZ = motion.speed[0] * motion.sin + motion.speed[2] * motion.cos;
        double[] now = {before.localX(worldX, worldZ), motion.speed[1], before.localZ(worldX, worldZ), motion.speed[3]};
        for (int a = 0; a < Motion.AXES; a++) {
            now[a] -= before.speed[a] + drift[a] * time;
        }
        return now;
    }

    /** Height gained since this test began, in blocks. */
    private double rose;

    /** Redstone may work something slow: give it time to show, whatever else the vehicle is doing meanwhile. */
    private void tryLong(Motion motion, Control control, List<Control> controls, Pilot pilot) {
        boolean falling = drift[Motion.UP] < -0.5;
        double climb = change(motion)[Motion.UP];
        rose += motion.speed[Motion.UP] * 0.05;
        // Climbing fast enough to see, or risen far enough at all: a balloon that only just lifts it rises slowly.
        boolean lifted = climb > (falling ? 1.5 : 0.6) || !falling && rose > ROSE;
        if (!pilot.canFly() && reading != null && time >= SHOWN && lifted) {
            double now = Math.max(0.2, pilot.acceleration(Motion.UP) - drift[Motion.UP]);
            double soon = reading[Motion.UP] / READ;
            // Something quick pushes as hard straight away as it does later; a balloon fills.
            boolean quick = soon > now * 0.6 && soon > 0.5;
            control.lag = quick ? 0.3 : 3.0;
            double reached = 1.0 - Math.exp(-time / control.lag);
            // Off the ground it carried the whole weight by the time it rose; in the air only what changed counts.
            control.effect[Motion.UP] = (quick ? soon : falling ? Math.max(now, climb / time) : GRAVITY + now) / reached;
            control.learned = true;
            control.actual = reached;
            advance(controls, pilot);
        } else if (time < TRY && shoved(change(motion), 3.0) && jolts < MAX_JOLTS) {
            // A sudden hard shove before anything slow could show: a jolt, most likely. Settle and try it again.
            jolts++;
            control.value = 0.0;
            begin();
        } else if (time >= LONG_TRY || time >= TRY && shoved(change(motion), 3.0) || pilot.canFly() && time >= TRY * 3.0) {
            // Rocking or drifting dies down; something this works doesn't. In the air nothing rocks it, so smaller
            // changes count there: a control may only take some push away (a clutch on a propeller), slowly.
            boolean airborne = pilot.canFly() && !motion.onGround;
            double noticed = airborne ? NOTICED_IN_AIR : NOTICED_ON_GROUND;
            if (shoved(change(motion), noticed)) {
                finish(motion, control, controls, pilot, noticed);
            } else {
                control.learned = true;
                advance(controls, pilot);
            }
        }
    }

    private static boolean shoved(double[] change, double speed) {
        return Math.hypot(change[0], change[2]) > speed || Math.abs(change[Motion.YAW]) > speed * 0.3;
    }

    /**
     * @param noticed for a long test: an axis whose speed changed by more than this all told (turning: 0.3 x it) counts,
     *                even if spread over the whole test it averages less than the noise (0 for none)
     */
    private void finish(Motion motion, Control control, List<Control> controls, Pilot pilot, double noticed) {
        double[] late = change(motion);
        double[] found = new double[Motion.AXES];
        double biggest = 0.0;
        for (int a = 0; a < Motion.AXES; a++) {
            // While height is being held, up and down says nothing; on the move only turning does.
            boolean counts = pass == Pass.MOVING ? a == Motion.YAW : a != Motion.UP || !pilot.canFly();
            double noise = NOISE[a] * (pass == Pass.MOVING ? 3.0 : 1.0);
            double soon = reading[a] / READ;
            // It may have swung right round by the end, so the early reading is the one to trust if there is one.
            boolean changed = noticed > 0.0 && Math.abs(late[a]) > (a == Motion.YAW ? noticed * 0.3 : noticed);
            if (counts && (Math.abs(soon) > noise * 2.0 || Math.abs(late[a]) / time > noise || changed)) {
                found[a] = (Math.abs(soon) > noise ? soon : late[a] / time) / control.value;
                biggest = a == Motion.YAW ? biggest : Math.max(biggest, Math.abs(found[a]));
            }
        }
        if (pass == Pass.MOVING && Math.abs(found[Motion.YAW]) < 3.0 * Math.abs(control.effect[Motion.YAW])) {
            // Turns it just as well standing still: what was found then stands.
            advance(controls, pilot);
            return;
        }
        for (int a = 0; a < Motion.AXES; a++) {
            control.effect[a] = a != Motion.YAW && Math.abs(found[a]) < biggest * CROSSTALK ? 0.0 : found[a];
        }
        if (pass == Pass.MOVING && control.effect[Motion.YAW] != 0.0) {
            control.slows = runSpeed > 0.5 ? Math.clamp(1.0 - pilot.forwardSpeed(motion) / runSpeed, 0.0, 1.0) : 0.0;
            control.learnedSpeed = Math.abs(runSpeed) < 0.2 ? Math.copySign(0.2, runSpeed) : runSpeed;
        }
        control.learned = true;
        advance(controls, pilot);
    }

    private void advance(List<Control> controls, Pilot pilot) {
        Control control = queue.get(index);
        if (!lifts(control)) {
            control.value = 0.0;
        }
        index++;
        jolts = 0;
        while (running && index >= queue.size()) {
            nextPass(controls, pilot);
        }
        begin();
    }

    private void nextPass(List<Control> controls, Pilot pilot) {
        pilot.survey(controls);
        queue.clear();
        index = 0;
        jolts = 0;
        if (pass == Pass.MOVING) {
            running = false;
            return;
        }
        pass = pass == Pass.GENTLE ? Pass.FULL : Pass.MOVING;
        if (pass == Pass.MOVING && !pilot.canMove()) {
            running = false;
            return;
        }
        double strongest = 0.0;
        for (Control c : controls) {
            strongest = Math.max(strongest, Math.hypot(c.effect[0], c.effect[2]));
        }
        for (Control c : controls) {
            // A weak engine may have moved it without a visible turn: push harder to see. Redstone was already at full.
            boolean unclear = !c.works() || !lifts(c) && c.effect[Motion.YAW] == 0.0 && !pilot.canTurn();
            if (pass == Pass.FULL ? c.min < 0.0 && unclear : onlyTurns(c, strongest)) {
                queue.add(c);
            }
        }
    }
}
