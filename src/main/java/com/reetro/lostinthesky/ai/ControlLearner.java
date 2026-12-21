package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds out what each control does by trying it and watching how the vehicle moves. Redstone first, since that's often
 * what keeps a vehicle in the air; once something is found that does, it's used to hold height for the rest. Controls
 * that do nothing on their own are tried again harder, then on the move, which is how it finds rudders and steering.
 * <p>
 * A vehicle that's flying (in the air and moving along, not just falling: a plane) can't stop for tests, so it gets the
 * air test instead: whatever drives it forward is kept on full, what's known so far keeps it level, and each control
 * gets a short pulse (a shaft forward, then back as long, so a swivelled surface ends up where it was). Something that
 * pushes it counts as working standing still; something that only tips, turns or lifts it counts as working on the move,
 * at the speed it was tried. The speed it flew at gives its minimum speed. Plain Java, so it can be simulated standalone.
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
    /**
     * A redstone test that has moved the vehicle this far sideways (blocks) ends there, whatever it found: a propeller
     * on a lever drove Justin's ship along the ground for the whole 20 s and off a cliff, and the fall spoiled the rest.
     */
    private static final double MAX_TRAVEL = 4.0;
    /** After this long, a sideways change that's still there isn't rocking: the test ends with it. */
    private static final double LASTED = 4.0;
    private static final double RUN_UP = 4.0;
    private static final double SHAFT_TEST = 0.25;
    private static final double RUN_TEST = 0.4;
    /** Fast enough to see what a rudder or steering does (blocks a second). Wheels would run off with it. */
    private static final double RUN_SPEED = 4.0;
    /** Smaller accelerations than these are noise. */
    private static final double[] NOISE = {0.03, 0.15, 0.03, 0.006, 0.01, 0.01};
    /** In flight, where the air jostles it more. */
    private static final double[] AIR_NOISE = {0.2, 0.3, 0.2, 0.015, 0.03, 0.03};
    /**
     * Air test: how long a shaft's pulse lasts, how hard it's turned at first, and how long a key or redstone is first
     * held on (it can only be fully on). How far that moves a surface depends on how fast the shaft feeding it turns,
     * which is anyone's guess, so it starts small and doubles until something shows, up to {@link #AIR_TRIES} times: a
     * big pulse could swing a fast swivel right round. Redstone starts at half a second, not shorter: an engine needs
     * that long to spin up, and shorter presses couldn't tell an engine from a surface (2026-12-20, simulated).
     */
    private static final double PULSE = 1.0;
    private static final double AIR_SHAFT = 0.08;
    private static final double AIR_PRESS = 0.5;
    private static final int AIR_TRIES = 4;
    /** A pulse showed if the motion changed by this many times the noise. */
    private static final double AIR_SHOWN = 3.0;
    /** A surface is used up to this many times as far as the pulse that showed moved it. */
    private static final double AIR_RANGE = 4.0;
    private static final double AIR_SETTLE = 4.0;
    /** Pushing it along harder than this (blocks/s each second), and more than it lifts it: an engine. */
    private static final double PUSHES = 1.0;
    /** Its minimum speed, as a share of the speed it flew the air test at. */
    private static final double MIN_SPEED_SHARE = 0.6;
    /** Effects this much smaller than the control's biggest are taken for crosstalk. */
    private static final double CROSSTALK = 0.12;
    private static final double GRAVITY = 11.0;

    private enum Pass { GENTLE, FULL, MOVING, AIR }

    private enum Step { SETTLE, RUN_UP, TRY, UNDO }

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
    /** Air test: the value the control was tried at, and the speeds it flew at meanwhile. */
    private double tried;
    /** Air test: pulses tried on this control so far, how long this one is on, and up to the reading: the value and
     * the position it moved a surface to, added up over time (what the change in motion is per). */
    private int airTry;
    private double airOn;
    private double valueTime;
    private double positionTime;
    private double airPosition;
    private double speedSum;
    private int speedCount;
    private double minSpeed;

    boolean running() {
        return running;
    }

    int done() {
        return Math.min(index + 1, queue.size());
    }

    int total() {
        return queue.size();
    }

    String passName() {
        return pass.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The control being tried now, or null. */
    Control testing() {
        return running && index < queue.size() ? queue.get(index) : null;
    }

    /** Whether this was the air test. */
    boolean air() {
        return pass == Pass.AIR;
    }

    /** The minimum speed the air test found, 0 if none. */
    double minSpeed() {
        return minSpeed;
    }

    /**
     * @param air it's flying: run the air test, on every control, keeping what it knew meanwhile (an engine found on the
     *            ground keeps it going while the rest are tried)
     */
    void start(List<Control> controls, boolean air) {
        queue.clear();
        for (Control c : controls) {
            if (!air) {
                c.forget();
                c.value = 0.0;
            }
            if (c.min == 0.0) {
                queue.add(c);
            }
        }
        for (Control c : controls) {
            if (c.min != 0.0) {
                queue.add(c);
            }
        }
        pass = air ? Pass.AIR : Pass.GENTLE;
        speedSum = 0.0;
        speedCount = 0;
        minSpeed = 0.0;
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
        if (pass == Pass.AIR) {
            updateAir(motion, control, controls, pilot, dt);
            return;
        }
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

    /** The air test: see the class comment. */
    private void updateAir(Motion motion, Control control, List<Control> controls, Pilot pilot, double dt) {
        // Keep it flying: engines on full, the rest of what's known keeping it level.
        for (Control c : controls) {
            if (c != control && pilot.drives(c)) {
                c.value = c.min < 0.0 ? Math.signum(pilot.along(c)) : 1.0;
            }
        }
        pilot.level(motion, controls, control);
        if (mark == null || time - markTime >= 1.0 && step == Step.SETTLE) {
            mark = motion;
            markTime = time;
        }
        time += dt;
        switch (step) {
            case SETTLE -> {
                control.value = 0.0;
                boolean steady = Math.abs(pilot.acceleration(0)) < 1.0 && Math.abs(pilot.acceleration(Motion.UP)) < 1.0
                        && Math.abs(pilot.acceleration(2)) < 1.0 && Math.abs(pilot.acceleration(Motion.YAW)) < 0.2
                        && Math.abs(pilot.acceleration(Motion.TILT_X)) < 0.2 && Math.abs(pilot.acceleration(Motion.TILT_Z)) < 0.2;
                if (time >= SETTLE && steady && time - markTime >= 0.5 || time >= AIR_SETTLE) {
                    double passed = Math.max(dt, time - markTime);
                    for (int a = 0; a < Motion.AXES; a++) {
                        drift[a] = (motion.speed[a] - mark.speed[a]) / passed;
                    }
                    speedSum += Math.hypot(motion.speed[0], motion.speed[2]);
                    speedCount++;
                    next(Step.TRY, motion);
                }
            }
            case TRY -> {
                // On for a pulse, then back as long (a shaft; redstone just goes off), so a surface on a swivel ends
                // up where it started. What happens meanwhile says whether it integrates.
                boolean shaft = control.min < 0.0;
                tried = shaft ? Math.min(1.0, AIR_SHAFT * (1 << airTry)) : 1.0;
                airOn = shaft ? PULSE : Math.min(PULSE, AIR_PRESS * (1 << airTry));
                // A shaft goes back as long as it went; redstone just goes off.
                control.value = time < airOn ? tried : shaft && time < airOn * 2.0 ? -tried : 0.0;
                if (reading == null) {
                    valueTime += control.value * dt;
                    airPosition += control.value * dt;
                    positionTime += airPosition * dt;
                    if (time >= READ) {
                        reading = change(motion);
                    }
                }
                if (time >= PULSE * 2.0) {
                    control.value = 0.0;
                    boolean shown = false;
                    for (int a = 0; a < Motion.AXES; a++) {
                        shown |= Math.abs(reading[a] / READ) > AIR_NOISE[a] * AIR_SHOWN;
                    }
                    if (!shown && airTry < AIR_TRIES - 1) {
                        airTry++;
                        next(Step.SETTLE, motion);
                    } else {
                        finishAir(motion, control, pilot);
                        airTry = 0;
                        advance(controls, pilot);
                    }
                }
            }
            default -> next(Step.SETTLE, motion);
        }
    }

    /**
     * The pulse pushed it along much more than it turned or tipped it: an engine, which works standing still too (a
     * rudder on a tumbling plane can seem to push); anything else is a surface, which only works as fast as it's going.
     */
    private boolean engineLike() {
        double[] early = new double[Motion.AXES];
        for (int a = 0; a < Motion.AXES; a++) {
            early[a] = Math.abs(reading[a] / READ) > AIR_NOISE[a] * 2.0 && valueTime > 1.0E-6 ? reading[a] / valueTime : 0.0;
        }
        double push = Math.hypot(early[0], early[2]);
        double turns = Math.sqrt(early[3] * early[3] + early[4] * early[4] + early[5] * early[5]);
        return push > PUSHES && push >= Math.abs(early[Motion.UP]) && turns < push * 0.1;
    }

    /**
     * What the pulse did. In flight, anything that steers rather than pushes is taken for a surface that stays where
     * it's moved (on a swivel bearing): what it does then goes by where it is, not how fast it's being moved. The
     * reading early in the pulse is used, before the vehicle's own steadiness answers back.
     */
    private void finishAir(Motion motion, Control control, Pilot pilot) {
        control.integrates = !engineLike();
        double[] found = new double[Motion.AXES];
        double biggest = 0.0;
        for (int a = 0; a < Motion.AXES; a++) {
            // The change in motion by the reading, per value (or for a surface, per position) over the time.
            double per = control.integrates ? positionTime : valueTime;
            double soon = Math.abs(per) > 1.0E-6 ? reading[a] / per : 0.0;
            if (Math.abs(reading[a]) > AIR_NOISE[a] * READ * 2.0) {
                found[a] = soon;
                if (a <= 2) {
                    biggest = Math.max(biggest, Math.abs(found[a]));
                }
            }
        }
        for (int a = 0; a <= 2; a++) {
            // A surface doesn't push it along or sideways itself: whatever happened to its speed came from being
            // tipped (a plane slipping and sinking in a roll), and would be steered with as if it were a push.
            if (Math.abs(found[a]) < biggest * CROSSTALK || control.integrates && a != Motion.UP) {
                found[a] = 0.0;
            }
        }
        System.arraycopy(found, 0, control.effect, 0, Motion.AXES);
        double speed = pilot.forwardSpeed(motion);
        control.learnedSpeed = !control.integrates || !control.works() ? 0.0 : Math.abs(speed) < 1.0 ? Math.copySign(1.0, speed) : speed;
        control.slows = 0.0;
        control.lag = 0.3;
        // A shaft was moved back; a key left on moved it for the whole pulse and it stays there. It was only seen to work
        // about as far as it was moved, so it's never moved much farther.
        control.position = control.integrates && control.min == 0.0 ? tried * airOn : 0.0;
        control.range = tried * airOn * AIR_RANGE;
        control.learned = true;
    }

    /** Holds it up: kept on through the other tests. Only upward: a ship that fell off a cliff while a propeller was
     * tested learned that propeller as pushing down, and it was then left on for every test after it. */
    private static boolean lifts(Control c) {
        return c.learned && c.effect[Motion.UP] > 0.3;
    }

    /** Does nothing but turn it, if that. Might be a rudder that caught a little way while coasting. */
    private static boolean onlyTurns(Control c, double strongest) {
        return c.effect[Motion.UP] == 0.0 && Math.hypot(c.effect[0], c.effect[2]) <= strongest * 0.1;
    }

    private static boolean drives(Control c, Pilot pilot) {
        return pilot.drives(c);
    }

    private void next(Step to, Motion motion) {
        valueTime = 0.0;
        positionTime = 0.0;
        airPosition = 0.0;
        rose = 0.0;
        travelled = 0.0;
        step = to;
        time = 0.0;
        before = motion;
        reading = null;
    }

    /** How its motion has changed since the test began, in the direction it was facing then. */
    private double[] change(Motion motion) {
        double worldX = motion.speed[0] * motion.cos - motion.speed[2] * motion.sin;
        double worldZ = motion.speed[0] * motion.sin + motion.speed[2] * motion.cos;
        double tiltWorldX = motion.speed[4] * motion.cos - motion.speed[5] * motion.sin;
        double tiltWorldZ = motion.speed[4] * motion.sin + motion.speed[5] * motion.cos;
        double[] now = {before.localX(worldX, worldZ), motion.speed[1], before.localZ(worldX, worldZ), motion.speed[3],
                before.localX(tiltWorldX, tiltWorldZ), before.localZ(tiltWorldX, tiltWorldZ)};
        for (int a = 0; a < Motion.AXES; a++) {
            now[a] -= before.speed[a] + drift[a] * time;
        }
        return now;
    }

    /** Height gained since this test began, in blocks. */
    private double rose;
    /** How far it has moved sideways since this test began, in blocks. */
    private double travelled;

    /** Redstone may work something slow: give it time to show, whatever else the vehicle is doing meanwhile. */
    private void tryLong(Motion motion, Control control, List<Control> controls, Pilot pilot) {
        boolean falling = drift[Motion.UP] < -0.5;
        double climb = change(motion)[Motion.UP];
        rose += motion.speed[Motion.UP] * 0.05;
        travelled += Math.hypot(motion.speed[0], motion.speed[2]) * 0.05;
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
        } else if (time >= LONG_TRY || time >= TRY && shoved(change(motion), 3.0) || pilot.canFly() && time >= TRY * 3.0
                || reading != null && (travelled >= MAX_TRAVEL || time >= LASTED && shoved(change(motion), NOTICED_ON_GROUND))) {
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
            // Tipping is only learned in the air test: on the ground or hanging from a balloon, a propeller rocking it
            // isn't a way to steer (Justin's balloon ship then tried to hold itself level with its propellers).
            // Down doesn't count either: off the ground that's falling (driven off a cliff), not what the control does.
            boolean counts = a < Motion.TILT_X && (pass == Pass.MOVING ? a == Motion.YAW : a != Motion.UP || !pilot.canFly() && late[a] > 0.0);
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
        if (pass == Pass.AIR) {
            minSpeed = speedCount > 0 ? speedSum / speedCount * MIN_SPEED_SHARE : 0.0;
            running = false;
            return;
        }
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
            // Redstone is tried first, on the ground: something that did nothing there (a propeller on a throttle lever
            // too weak to slide it, 2026-12-20) gets another go now that it's up in the air.
            boolean groundOnly = c.min == 0.0 && !c.works() && pilot.canFly();
            if (pass == Pass.FULL ? c.min < 0.0 && unclear || groundOnly : onlyTurns(c, strongest)) {
                queue.add(c);
            }
        }
    }
}
