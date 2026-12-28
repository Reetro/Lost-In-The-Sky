package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Learns what every control does with the vehicle held still ({@link ShipPin}), without driving or flying it (plain
 * Java). It's the only way controls are learned.
 *
 * <p>Three readings are taken, each with everything off and again with a control on:
 * <ul>
 * <li>the forces Sable queues on it ({@link ForceSensor}: propellers, balloons, burners);</li>
 * <li>what it takes the pin to hold it ({@link ShipPin#reaction}): every push whatever makes it, wheels included,
 * which apply theirs straight to the body. Its scale and sign are checked against the forces wherever a control shows in
 * both ({@link #pinScale});</li>
 * <li>the air at a made-up flying speed ({@link Air}, Sable's own lift code: sails and swivelled surfaces at the angle
 * the control has put them).</li>
 * </ul>
 * Before anything, the air with everything off says how fast it has to go for its own lift to carry its weight
 * ({@link #minSpeed}), trying the nose up to {@link #NOSE_UP}.
 *
 * <p>For each control: everything off, the readings taken; switched on (a shaft: a little forward) and held until they
 * stop changing (a burner takes seconds: its lag); read again; let go (a shaft back as far) and waited for to settle.
 * A push still is engine-like (there standing still, {@code learnedSpeed} 0); a change only in the air is a surface's
 * (there on the move, at {@link #reference}, no push along or sideways of its own, as surfaces are flown).
 *
 * <p>Some controls only show with the vehicle pushed along: a steered wheel turns it only while something drives it, a
 * rudder in a propeller's wash only while it blows. So the ones that showed nothing are tried again with each pusher
 * on in turn, strongest first, until one shows something (the combined pass): what they change in turning, tipping or
 * sideways then is theirs, there on the move.
 * What still shows nothing does nothing it can see, and is learned as doing nothing.
 */
final class StillLearner {
    /** Sable's lift and drag at a made-up velocity, for the controls as they are now. */
    interface Air {
        /** Accelerations on Motion's axes moving forward at {@code speed} with the nose {@code noseUp} radians up, or null. */
        double[] at(double speed, double noseUp);
    }

    private enum Step { SETTLE, BASE, PRESS, RELEASE }

    /** Forces, then the pin's reaction: each six of Motion's axes. */
    private static final int N = Motion.AXES * 2;
    private static final int PIN = Motion.AXES;

    /** Everything off this long (s) before the first, then the readings taken this long. */
    private static final double SETTLE = 1.0;
    private static final double BASE = 0.5;
    /** Held at least this long, read each window, until it has settled, at most {@link #HOLD_MAX} (s). */
    private static final double HOLD_MIN = 0.6;
    private static final double WINDOW = 0.25;
    private static final double HOLD_MAX = 30.0;
    /**
     * Something may take a while to start (a propeller spinning up behind a clutch): a control that shows nothing is held
     * at least this long, or twice the slowest start seen so far, before it's called nothing (s).
     */
    private static final double QUIET_HOLD = 3.0;
    /** Let go: waited for to settle again, at least this, at most this (s). */
    private static final double BACK_MIN = 0.5;
    private static final double BACK_MAX = 45.0;
    /** A shaft: this setting each way, this long, so a swivel goes there and back. */
    private static final double SHAFT_SET = 0.3;
    private static final double SHAFT_TIME = 0.5;
    /** Under these it's nothing: push (blocks/s²), turning (rad/s²), tipping (per s²). */
    private static final double PUSH_NOISE = 0.3;
    private static final double YAW_NOISE = 0.01;
    private static final double TIP_NOISE = 0.02;
    /** Settled: over the last {@link #STEADY_OVER} seconds it moved less than this share of the change (and half the noise). */
    private static final double STEADY = 0.015;
    private static final double STEADY_OVER = 1.0;
    /** Its own lift: speed tried, and how far nose up. */
    private static final double PROBE_SPEED = 20.0;
    static final double NOSE_UP = 0.25;
    /** Surfaces are measured at this many times the speed it needs (blocks/s), within these. */
    private static final double REFERENCE_OVER = 1.4;
    private static final double REFERENCE_MIN = 12.0;
    private static final double REFERENCE_MAX = 40.0;
    private static final double REFERENCE_NONE = 25.0;
    /** What the combined pass learns is taken as there at this forward speed (blocks/s): the pilot's top speed. */
    private static final double COMBO_SPEED = Pilot.MAX_SPEED;
    /** The pin's reading counts as matching the forces when they point this much the same way (cosine). */
    private static final double PIN_AGREES = 0.8;

    private final List<Control> queue = new ArrayList<>();
    private final List<Control> comboQueue = new ArrayList<>();
    /** The pusher held on for each of {@link #comboQueue}. */
    private final List<Control> comboPushers = new ArrayList<>();
    private final Set<Control> unexplained = new HashSet<>();
    /** Controls whose push came and went while held (see {@link #finish}). */
    private final Set<Control> fades = new HashSet<>();
    private double slowest;
    private static final double SWEEP_STEP = 0.1;
    /** Each step is held at most this long (s). */
    private static final double STEP_MAX = 6.0;
    /** A step pushing under this share of the best so far: past the best. */
    private static final double FELL_OFF = 0.6;
    /** A step pushing under this share of the best: it died there, a cliff rather than a slope. */
    private static final double CLIFF = 0.2;
    /** Where a level stops working is found to within this share of its range, and its full kept this far under it. */
    private static final double REFINE = 0.03;
    private static final double CLIFF_MARGIN = 0.05;
    private boolean refining;
    private double cliffLow;
    private double cliffHigh;
    private double sweepValue;
    private double stepStart;
    private double bestSize;
    private double bestValue;
    private double[] bestChange;
    private boolean firstStep;
    private final StringBuilder steps = new StringBuilder();
    private List<Control> all = List.of();
    private boolean running;
    private boolean combo;
    private Control pusher;
    private int index;
    private Step step;
    private double time;
    private double minSpeed;
    private double reference = REFERENCE_NONE;
    private boolean lifts;
    /** The pin's reading times this is the push (from where both saw a control), 1 until checked. */
    private double pinScale = 1.0;
    private boolean pinChecked;
    private final double[] base = new double[N];
    private int baseCount;
    private double[] airBase;
    /** What the air did with the control on, to see if it's still there let go. */
    private double[] heldAir;
    /** Still this share there let go, it stays where it's left. */
    private static final double STAYS = 0.5;
    private final double[] window = new double[N];
    private int windowCount;
    private double windowTime;
    private double[] lastWindow;
    private double[] held;
    private final List<double[]> history = new ArrayList<>();
    private final List<Double> historyTime = new ArrayList<>();
    private double lag;
    private double onTime;
    private final List<String> log = new ArrayList<>();

    void start(List<Control> controls) {
        all = new ArrayList<>(controls);
        queue.clear();
        comboQueue.clear();
        comboPushers.clear();
        unexplained.clear();
        fades.clear();
        restUp = Double.NaN;
        rest = null;
        restWarned.clear();
        verified = false;
        verifying = false;
        checkSets.clear();
        checkIndex = 0;
        slowest = 0.0;
        log.clear();
        for (Control c : controls) {
            c.forget();
            c.value = 0.0;
            queue.add(c);
        }
        index = 0;
        combo = false;
        pusher = null;
        running = !queue.isEmpty();
        minSpeed = 0.0;
        lifts = false;
        airBase = null;
        pinScale = 1.0;
        pinChecked = false;
        next(Step.SETTLE);
    }

    void cancel() {
        running = false;
    }

    boolean running() {
        return running;
    }

    int done() {
        return Math.min(at() + 1, total());
    }

    /** How many tests are behind it: the controls, those tried again with a pusher, then the checks. */
    private int at() {
        if (verifying) {
            return queue.size() + comboQueue.size() + checkIndex;
        }
        return (combo ? queue.size() : 0) + index;
    }

    /**
     * How far through it is, 0 to 1: the controls (and those tried again with a pusher) up to {@link #CHECK_START}, then
     * the check at the end the rest, each by how far through the one being tried.
     */
    double progress() {
        if (!running) {
            return 1.0;
        }
        double within = within();
        if (verifying) {
            return Math.min(1.0, CHECK_START + (1.0 - CHECK_START) * (checkIndex + within) / Math.max(1, checkSets.size()));
        }
        int tests = queue.size() + comboQueue.size();
        if (tests == 0) {
            return 0.0;
        }
        return Math.min(CHECK_START, CHECK_START * (at() + within) / tests);
    }

    /** Where the check at the end starts on the bar. */
    private static final double CHECK_START = 0.85;

    /** How far through the test being run, 0 to 1, by its step. */
    private double within() {
        return switch (step) {
            case SETTLE -> 0.0;
            case BASE -> 0.1;
            case PRESS -> 0.2 + 0.6 * (!verifying && testing() != null && testing().stored
                    ? sweepValue : 1.0 - Math.exp(-time / 3.0));
            case RELEASE -> 0.8 + 0.2 * (1.0 - Math.exp(-time / 3.0));
        };
    }

    int total() {
        return queue.size() + comboQueue.size() + checkSets.size();
    }

    Control testing() {
        if (verifying) {
            return running && checkIndex < checkSets.size() ? checkSets.get(checkIndex).get(0) : null;
        }
        List<Control> on = combo ? comboQueue : queue;
        return running && index < on.size() ? on.get(index) : null;
    }

    /** Controls that did nothing it could see, even with something pushing it along. */
    Set<Control> unexplained() {
        return unexplained;
    }

    /** Controls whose push came and went while they were held: what drives them may not be running. */
    Set<Control> fades() {
        return fades;
    }

    /** The push up with everything at rest (blocks/s², from the forces), from the first reading taken; NaN if none. */
    double restUp() {
        return restUp;
    }

    private double restUp = Double.NaN;

    /** How fast it has to go for its own lift to hold it up (blocks/s), 0 if its lift never does. */
    double minSpeed() {
        return minSpeed;
    }

    /** Its lift can hold it up at some speed: it flies on its wings. */
    boolean lifts() {
        return lifts;
    }

    /** Lines for the log, taken. */
    List<String> takeLog() {
        List<String> out = new ArrayList<>(log);
        log.clear();
        return out;
    }

    String state() {
        return String.format(Locale.ROOT, "still %s%s t %.2f ref %.0f min %.1f pin x%.2f", combo ? "combo " : "",
                step.name().toLowerCase(Locale.ROOT), time, reference, minSpeed, pinScale);
    }

    private void next(Step to) {
        step = to;
        time = 0.0;
        windowTime = 0.0;
        windowCount = 0;
        java.util.Arrays.fill(window, 0.0);
        lastWindow = null;
        history.clear();
        historyTime.clear();
    }

    /**
     * One tick, held still. {@code forces} (from everything but gravity) and {@code pin} (what holding it takes) may be
     * null: that reading is taken as nothing then. Sets the controls.
     */
    void update(List<Control> controls, double[] forces, double[] pin, Air air, double gravity, double dt) {
        update(controls, forces, pin, air, gravity, dt, true);
    }

    /**
     * As above; {@code atRest}: everything the vehicle can't be told is at rest by its value alone is (every stored
     * level run down to its bottom). A test starts only from rest: that, the readings steady, and back where they were
     * at rest before the first test (see {@link #rested}).
     */
    void update(List<Control> controls, double[] forces, double[] pin, Air air, double gravity, double dt, boolean atRest) {
        if (!running) {
            return;
        }
        time += dt;
        if (verifying) {
            updateCheck(controls, reading(forces, pin), dt, atRest);
            return;
        }
        List<Control> on = combo ? comboQueue : queue;
        Control c = on.get(index);
        for (Control other : controls) {
            if (other != c && other != pusher) {
                other.value = 0.0;
            }
        }
        if (combo) {
            Control want = comboPushers.get(index);
            if (pusher != want && pusher != null) {
                pusher.value = 0.0;
            }
            pusher = want;
            pusher.value = 1.0;
        }
        double[] reading = new double[N];
        if (forces != null) {
            System.arraycopy(forces, 0, reading, 0, Motion.AXES);
        }
        if (pin != null) {
            System.arraycopy(pin, 0, reading, PIN, Motion.AXES);
        }
        switch (step) {
            case SETTLE -> {
                c.value = 0.0;
                if (time >= settleTime() && rested(reading, dt, atRest, c)) {
                    if (airBase == null) {
                        ownLift(air, gravity);
                    }
                    java.util.Arrays.fill(base, 0.0);
                    baseCount = 0;
                    next(Step.BASE);
                }
            }
            case BASE -> {
                c.value = 0.0;
                add(base, reading);
                baseCount++;
                if (time >= BASE) {
                    double[] a = air.at(reference, 0.0);
                    airBase = a == null ? new double[Motion.AXES] : a;
                    if (Double.isNaN(restUp) && !combo) {
                        restUp = base[Motion.UP] / Math.max(1, baseCount);
                    }
                    if (rest == null && !combo) {
                        rest = new double[Motion.AXES];
                        for (int axis = 0; axis < Motion.AXES; axis++) {
                            rest[axis] = base[axis] / Math.max(1, baseCount);
                        }
                    }
                    held = null;
                    lag = 0.0;
                    sweepValue = SWEEP_STEP;
                    refining = false;
                    stepStart = 0.0;
                    bestSize = 0.0;
                    bestValue = 1.0;
                    bestChange = null;
                    firstStep = true;
                    steps.setLength(0);
                    next(Step.PRESS);
                }
            }
            case PRESS -> {
                if (c.stored) {
                    pressStored(c, reading, dt, air);
                    break;
                }
                boolean shaft = c.min < 0.0;
                c.value = shaft ? SHAFT_SET : 1.0;
                if (window(reading, dt)) {
                    double[] change = change();
                    history.add(change);
                    historyTime.add(time);
                    held = change;
                    if (shaft ? time >= SHAFT_TIME : time >= HOLD_MIN && settled(0.0) && waited(change, air) || time >= HOLD_MAX) {
                        onTime = time;
                        lag = lagOf(change);
                        slowest = Math.max(slowest, lag);
                        finish(c, held, air);
                        next(Step.RELEASE);
                    }
                }
            }
            case RELEASE -> {
                boolean shaft = c.min < 0.0;
                c.value = shaft && time < onTime ? -SHAFT_SET : 0.0;
                // Back once the readings have stopped moving (a burner cools as slowly as it heats), so the next
                // control's reading isn't this one fading.
                boolean back = false;
                if (window(reading, dt)) {
                    history.add(change());
                    historyTime.add(time);
                    back = settled(lag);
                }
                if (time >= BACK_MIN && (!shaft || time >= onTime) && back || time >= BACK_MAX) {
                    c.value = 0.0;
                    if (!shaft && c.aero && heldAir != null) {
                        staysWhereLeft(c, air);
                    }
                    advance();
                }
            }
        }
    }

    /**
     * A key's surface that hasn't gone back once the key is let go (a swivel the key drives, which stays where it's
     * left): its setting is how long it's been held, so it's learned per second held, like a shaft's swivel.
     */
    private void staysWhereLeft(Control c, Air air) {
        double[] now = air.at(reference, 0.0);
        if (now == null || airBase == null) {
            return;
        }
        double dot = 0.0;
        double size = 0.0;
        for (int a = Motion.UP; a < Motion.AXES; a++) {
            if (a == 2) {
                continue;
            }
            double left = now[a] - airBase[a];
            dot += left * heldAir[a];
            size += heldAir[a] * heldAir[a];
        }
        if (size <= 0.0 || dot < STAYS * size) {
            return;
        }
        double heldFor = Math.max(0.1, onTime);
        for (int a = 0; a < Motion.AXES; a++) {
            c.effect[a] /= heldFor;
        }
        c.integrates = true;
        c.range = 4.0 * heldFor;
        c.position = heldFor; // where it was left
        log.add(String.format(Locale.ROOT, "control %d: what it moves stays where it's left (%.0f%% still there let go), "
                + "so it's learned per second held", all.indexOf(c) + 1, 100.0 * dot / size));
    }

    /**
     * A stored level (a throttle on two keys) is stepped up a share of its range at a time, each held until the
     * readings settle: where the push is biggest is as far as it's worth going (some machinery stops past a point),
     * and the push there is what it does.
     */
    private void pressStored(Control c, double[] reading, double dt, Air air) {
        c.value = sweepValue;
        if (!window(reading, dt)) {
            return;
        }
        double[] change = change();
        double stepTime = time - stepStart;
        history.add(change);
        historyTime.add(stepTime);
        held = change;
        if (!(stepTime >= HOLD_MIN && settled(0.0) || stepTime >= STEP_MAX)) {
            return;
        }
        if (firstStep) {
            lag = lagOf(change);
            firstStep = false;
        }
        double push = Math.max(size(change, 0), pinScale != 0.0 ? size(change, PIN) * Math.abs(pinScale) : 0.0);
        steps.append(String.format(Locale.ROOT, " %.0f%%:%.1f", sweepValue * 100.0, push));
        if (push > bestSize) {
            bestSize = push;
            bestValue = sweepValue;
            bestChange = change.clone();
        }
        boolean fell = bestSize > 3.0 * PUSH_NOISE && push < FELL_OFF * bestSize;
        if (refining) {
            // Narrowing down where it stops: halfway between the highest that worked and the lowest that didn't.
            if (fell) {
                cliffHigh = sweepValue;
            } else {
                cliffLow = sweepValue;
            }
            if (cliffHigh - cliffLow > REFINE) {
                sweepValue = 0.5 * (cliffLow + cliffHigh);
                stepStart = time;
                history.clear();
                historyTime.clear();
                return;
            }
        } else if (fell && push < CLIFF * bestSize && sweepValue - bestValue > REFINE) {
            // The step past the best all but died (an engine stopped): somewhere between them is a cliff. Found
            // more closely before anything is decided.
            refining = true;
            cliffLow = bestValue;
            cliffHigh = sweepValue;
            sweepValue = 0.5 * (cliffLow + cliffHigh);
            stepStart = time;
            history.clear();
            historyTime.clear();
            return;
        }
        if (fell || refining || sweepValue >= 1.0 - 1.0E-9) {
            c.best = bestSize > 3.0 * PUSH_NOISE ? bestValue : 1.0;
            if (refining) {
                // Never at the cliff: a level held by timing can overshoot, so its full is kept a margin below the
                // highest that still worked.
                c.best = Math.max(SWEEP_STEP, cliffLow - CLIFF_MARGIN);
                steps.append(String.format(Locale.ROOT, "; it stops between %.0f%% and %.0f%%", cliffLow * 100.0, cliffHigh * 100.0));
                refining = false;
            }
            onTime = time;
            slowest = Math.max(slowest, lag);
            log.add(String.format(Locale.ROOT, "control %d stepped up:%s; best at %.0f%%%s", all.indexOf(c) + 1, steps,
                    c.best * 100.0, c.best < 1.0 ? " (past it the push falls off: that's its full from now on)" : ""));
            history.clear(); // the steps are summed up above: a fall past the best isn't a push fading
            historyTime.clear();
            finish(c, bestChange != null ? bestChange : change, air);
            next(Step.RELEASE);
            return;
        }
        sweepValue = Math.min(1.0, sweepValue + SWEEP_STEP);
        stepStart = time;
        history.clear();
        historyTime.clear();
    }

    /** On to the next control, the combined pass, or done. */
    private void advance() {
        index++;
        // A control already explained with one pusher isn't tried with the next.
        while (combo && index < comboQueue.size() && !unexplained.contains(comboQueue.get(index))) {
            index++;
        }
        List<Control> on = combo ? comboQueue : queue;
        if (index < on.size()) {
            Control nextPusher = combo ? comboPushers.get(index) : null;
            next(Step.SETTLE);
            // A moment between controls; with a different pusher, the whole settle (it has to spin up).
            time = combo && nextPusher != pusher ? 0.0 : settleTime() - 0.25;
            return;
        }
        if (!combo && !unexplained.isEmpty()) {
            List<Control> pushers = pushers();
            if (!pushers.isEmpty()) {
                // Those that showed nothing, again with each pusher on, strongest first.
                combo = true;
                for (Control p : pushers) {
                    for (Control c : all) {
                        if (unexplained.contains(c) && c != p) {
                            comboQueue.add(c);
                            comboPushers.add(p);
                        }
                    }
                }
                index = 0;
                log.add(String.format(Locale.ROOT, "%d control(s) showed nothing: trying them again with %d pusher(s) on in turn",
                        unexplained.size(), pushers.size()));
                next(Step.SETTLE);
                return;
            }
        }
        if (pusher != null) {
            pusher.value = 0.0;
            pusher = null;
        }
        if (!verified) {
            verified = true;
            List<Control> pushers = new ArrayList<>();
            for (Control c : all) {
                if (c.learned && c.learnedSpeed == 0.0 && !c.integrates && c.min >= 0.0
                        && Math.sqrt(c.effect[0] * c.effect[0] + c.effect[1] * c.effect[1] + c.effect[2] * c.effect[2]) > PUSH_NOISE) {
                    pushers.add(c);
                }
            }
            for (Control p : pushers) {
                checkSets.add(List.of(p));
            }
            if (pushers.size() > 1) {
                checkSets.add(List.copyOf(pushers));
            }
            // Each pusher with each other on/off control held: what was tried from rest may take the push away (a
            // key sending the engine's drive to a surface), which no test alone could show.
            for (Control p : pushers) {
                for (Control x : all) {
                    if (x != p && !pushers.contains(x) && x.min >= 0.0 && !x.stored) {
                        checkSets.add(List.of(p, x));
                    }
                }
            }
            if (!checkSets.isEmpty()) {
                // Last, a check: each pusher alone and all together, against what was learned.
                verifying = true;
                checkIndex = 0;
                log.add(String.format(Locale.ROOT, "checking what it learned: %d pusher(s) alone%s", pushers.size(),
                        pushers.size() > 1 ? " and all together" : ""));
                next(Step.SETTLE);
                return;
            }
        }
        running = false;
    }

    // ---------------------------------------------------------------- rest and the check at the end

    /** What it read with everything at rest before the first test (forces only), or null before that. */
    private double[] rest;
    private final Set<Control> restWarned = new HashSet<>();
    /** Waiting for rest at most this long past the settle (s); then it measures from where it is, and says so. */
    private static final double REST_WAIT = 20.0;
    private boolean verified;
    private boolean verifying;
    private final List<List<Control>> checkSets = new ArrayList<>();
    private int checkIndex;

    private static double[] reading(double[] forces, double[] pin) {
        double[] reading = new double[N];
        if (forces != null) {
            System.arraycopy(forces, 0, reading, 0, Motion.AXES);
        }
        if (pin != null) {
            System.arraycopy(pin, 0, reading, PIN, Motion.AXES);
        }
        return reading;
    }

    /**
     * Ready to start a test: whatever the vehicle says must be at rest is, the readings have been steady a second, and
     * they're back where they were at rest before the first test (not in the combined pass, where a pusher is on). A
     * reading that won't come back (something left running, a burner still cooling) is waited for up to
     * {@link #REST_WAIT}, then measured from anyway and logged, rather than taken as nothing having changed.
     */
    private boolean rested(double[] reading, double dt, boolean atRest, Control c) {
        if (window(reading, dt)) {
            history.add(lastWindow.clone());
            historyTime.add(time);
        }
        if (!atRest && time < settleTime() + REST_WAIT) {
            return false;
        }
        boolean steady = settled(0.0);
        boolean back = combo || rest == null || lastWindow != null && nearRest(lastWindow);
        if (steady && back) {
            return true;
        }
        if (time >= settleTime() + REST_WAIT) {
            if (restWarned.add(c)) {
                log.add(String.format(Locale.ROOT, "before control %d: it didn't come back to rest (%s%s); measuring from where it is",
                        all.indexOf(c) + 1, steady ? "" : "still changing", back ? "" : (steady ? "" : ", ") + "not where it was at rest"));
            }
            return true;
        }
        return false;
    }

    private boolean nearRest(double[] now) {
        for (int a = 0; a < Motion.AXES; a++) {
            if (Math.abs(now[a] - rest[a]) > Math.max(noise(a), 0.1 * Math.abs(rest[a]))) {
                return false;
            }
        }
        return true;
    }

    /** The check at the end: one set of pushers on, from rest, against the sum of what was learned for them. */
    private void updateCheck(List<Control> controls, double[] reading, double dt, boolean atRest) {
        List<Control> set = checkSets.get(checkIndex);
        for (Control other : controls) {
            if (!set.contains(other)) {
                other.value = 0.0;
            }
        }
        switch (step) {
            case SETTLE -> {
                set.forEach(c -> c.value = 0.0);
                if (time >= SETTLE && rested(reading, dt, atRest, set.get(0))) {
                    java.util.Arrays.fill(base, 0.0);
                    baseCount = 0;
                    next(Step.BASE);
                }
            }
            case BASE -> {
                set.forEach(c -> c.value = 0.0);
                add(base, reading);
                baseCount++;
                if (time >= BASE) {
                    next(Step.PRESS);
                }
            }
            case PRESS -> {
                set.forEach(c -> c.value = 1.0);
                if (window(reading, dt)) {
                    double[] change = change();
                    history.add(change);
                    historyTime.add(time);
                    if (time >= HOLD_MIN && settled(0.0) || time >= HOLD_MAX) {
                        check(set, change);
                        next(Step.RELEASE);
                    }
                }
            }
            case RELEASE -> {
                set.forEach(c -> c.value = 0.0);
                double slow = 0.0;
                for (Control c : set) {
                    slow = Math.max(slow, c.lag);
                }
                boolean back = false;
                if (window(reading, dt)) {
                    history.add(change());
                    historyTime.add(time);
                    back = settled(slow);
                }
                if (time >= BACK_MIN && back || time >= BACK_MAX) {
                    checkIndex++;
                    if (checkIndex >= checkSets.size()) {
                        verifying = false;
                        running = false;
                    } else {
                        next(Step.SETTLE);
                    }
                }
            }
        }
    }

    /**
     * Compares one set's push with what was learned. A pusher alone that's off gets the new reading (from rest, so the
     * better one); all together that's off is logged (shared power, overstress: they don't simply add up).
     */
    private void check(List<Control> set, double[] change) {
        double[] forceChange = java.util.Arrays.copyOfRange(change, 0, Motion.AXES);
        double[] measured = forceChange;
        if (!shows(forceChange, 0, true) && pinScale != 0.0) {
            measured = new double[Motion.AXES];
            for (int a = 0; a < Motion.AXES; a++) {
                measured[a] = change[PIN + a] * pinScale;
            }
        }
        double[] predicted = new double[Motion.AXES];
        for (Control c : set) {
            for (int a = 0; a < Motion.AXES; a++) {
                predicted[a] += c.effect[a];
            }
        }
        double off = Math.sqrt(sq(measured[0] - predicted[0]) + sq(measured[1] - predicted[1]) + sq(measured[2] - predicted[2]));
        double size = Math.sqrt(sq(predicted[0]) + sq(predicted[1]) + sq(predicted[2]));
        boolean ok = off <= Math.max(2.0 * PUSH_NOISE, CHECK_SHARE * size);
        if (set.size() == 2 && !isPusher(set.get(1))) {
            // A pusher with another control held: how much of its push is left.
            Control p = set.get(0);
            Control x = set.get(1);
            double alone = sq(p.effect[0]) + sq(p.effect[1]) + sq(p.effect[2]);
            double left = alone <= 0.0 ? 1.0
                    : (measured[0] * p.effect[0] + measured[1] * p.effect[1] + measured[2] * p.effect[2]) / alone;
            if (left < 1.0 - CUT_FOUND) {
                x.cuts = Math.max(x.cuts, Math.clamp(1.0 - left, 0.0, 1.0));
                log.add(String.format(Locale.ROOT, "check: control %d held takes %.0f%% of control %d's push away (it pushes %+.2f with it, %+.2f alone): "
                                + "it's only pressed in short goes when the push is needed",
                        all.indexOf(x) + 1, x.cuts * 100.0, all.indexOf(p) + 1,
                        Math.sqrt(sq(measured[0]) + sq(measured[2])), Math.sqrt(sq(p.effect[0]) + sq(p.effect[2]))));
            } else {
                log.add(String.format(Locale.ROOT, "check: control %d with control %d held: push as alone (%.0f%%)",
                        all.indexOf(p) + 1, all.indexOf(x) + 1, left * 100.0));
            }
            return;
        }
        String what = set.size() == 1 ? "control " + (all.indexOf(set.get(0)) + 1) : "all " + set.size() + " pushers together";
        String numbers = String.format(Locale.ROOT, "pushes (%+.2f, up %+.2f, %+.2f), learned (%+.2f, up %+.2f, %+.2f)",
                measured[0], measured[1], measured[2], predicted[0], predicted[1], predicted[2]);
        if (ok) {
            log.add("check: " + what + " " + numbers + ": as learned");
        } else if (set.size() == 1) {
            Control c = set.get(0);
            for (int a = 0; a < Motion.AXES; a++) {
                c.effect[a] = Math.abs(measured[a]) > noise(a) ? measured[a] : 0.0;
            }
            c.effect[Motion.UP] = Math.max(0.0, c.effect[Motion.UP]);
            log.add("check: " + what + " " + numbers + ": not as learned, the new reading kept (from rest)");
        } else {
            log.add("check: " + what + " " + numbers + ": they don't simply add up (shared power or overstress)");
        }
    }

    private boolean isPusher(Control c) {
        return c.learnedSpeed == 0.0 && !c.integrates && Math.sqrt(sq(c.effect[0]) + sq(c.effect[1]) + sq(c.effect[2])) > PUSH_NOISE;
    }

    /** A pusher losing more than this share of its push with another control held: that control cuts it. */
    private static final double CUT_FOUND = 0.4;

    private static double sq(double v) {
        return v * v;
    }

    /** A check off by more than this share of what was learned (or twice the noise) isn't as learned. */
    private static final double CHECK_SHARE = 0.25;

    /** How long it waits with the others at rest; with a pusher on, until that has come up to speed (3 of its lags). */
    private double settleTime() {
        return combo && pusher != null ? SETTLE + 3.0 * pusher.lag : SETTLE;
    }

    /** What pushed it along standing still, strongest first. */
    private List<Control> pushers() {
        List<Control> out = new ArrayList<>();
        for (Control c : all) {
            if (c.learned && c.learnedSpeed == 0.0 && !c.integrates && c.min == 0.0 && Math.hypot(c.effect[0], c.effect[2]) > PUSH_NOISE) {
                out.add(c);
            }
        }
        out.sort((x, y) -> Double.compare(Math.hypot(y.effect[0], y.effect[2]), Math.hypot(x.effect[0], x.effect[2])));
        return out;
    }

    /** Its own lift with everything off: at what speed it carries its weight, and the speed surfaces are measured at. */
    private void ownLift(Air air, double gravity) {
        double best = 0.0;
        for (double nose = 0.0; nose <= NOSE_UP + 1.0E-9; nose += 0.05) {
            double[] a = air.at(PROBE_SPEED, nose);
            if (a != null) {
                best = Math.max(best, a[Motion.UP]);
            }
        }
        // Lift grows with the square of the speed.
        lifts = best > 0.05 && gravity > 0.0;
        minSpeed = lifts ? PROBE_SPEED * Math.sqrt(gravity / best) : 0.0;
        reference = lifts ? Math.clamp(minSpeed * REFERENCE_OVER, REFERENCE_MIN, REFERENCE_MAX) : REFERENCE_NONE;
        log.add(String.format(Locale.ROOT, "its own lift at %.0f blocks/s: %.2f up (weight %.1f): %s", PROBE_SPEED, best, gravity,
                lifts ? String.format(Locale.ROOT, "flies from %.1f blocks/s; surfaces measured at %.0f", minSpeed, reference) : "doesn't fly on it"));
    }

    /** Adds a tick to the window; true when a window is full. */
    private boolean window(double[] reading, double dt) {
        add(window, reading);
        windowCount++;
        windowTime += dt;
        if (windowTime < WINDOW) {
            return false;
        }
        lastWindow = window.clone();
        for (int a = 0; a < N; a++) {
            lastWindow[a] /= windowCount;
        }
        java.util.Arrays.fill(window, 0.0);
        windowCount = 0;
        windowTime = 0.0;
        return true;
    }

    /** The last window against the readings with it off. */
    private double[] change() {
        double[] out = new double[N];
        if (lastWindow == null || baseCount == 0) {
            return out;
        }
        for (int a = 0; a < N; a++) {
            out[a] = lastWindow[a] - base[a] / baseCount;
        }
        return out;
    }

    private static double noise(int a) {
        int axis = a % Motion.AXES;
        return axis <= 2 ? PUSH_NOISE : axis == Motion.YAW ? YAW_NOISE : TIP_NOISE;
    }

    /**
     * Held long enough to call what it shows: anything shown, or nothing yet after {@link #QUIET_HOLD} or twice the
     * slowest start seen.
     */
    private boolean waited(double[] change, Air air) {
        if (shows(change, 0, true) || pinScale != 0.0 && shows(change, PIN, true)) {
            return true;
        }
        if (time >= Math.min(HOLD_MAX, Math.max(QUIET_HOLD, 2.0 * slowest))) {
            return true;
        }
        double[] moved = air.at(reference, 0.0);
        if (moved == null || airBase == null) {
            return false;
        }
        double[] aero = new double[Motion.AXES];
        for (int a = 0; a < Motion.AXES; a++) {
            aero[a] = moved[a] - airBase[a];
        }
        return Math.abs(aero[Motion.UP]) > PUSH_NOISE || shows(aero, 0, false);
    }

    /**
     * Hasn't moved more than half the noise or {@link #STEADY} of itself over the last {@link #STEADY_OVER} seconds.
     * With {@code fading} (how slowly it came on, s) it's letting go: what's still to fade has to be under half the
     * noise, so it moves under half the noise over {@code fading} seconds and the share of itself doesn't count (a
     * burner cools as slowly as it heats, and the next control's reading mustn't be it cooling).
     */
    private boolean settled(double fading) {
        if (history.size() < 2 || historyTime.get(historyTime.size() - 1) - historyTime.get(0) < STEADY_OVER - 1.0E-6) {
            return false;
        }
        double now = historyTime.get(historyTime.size() - 1);
        int then = history.size() - 1;
        while (then > 0 && now - historyTime.get(then) < STEADY_OVER - 1.0E-6) {
            then--;
        }
        double[] one = history.get(then);
        double[] two = history.get(history.size() - 1);
        for (int a = 0; a < N; a++) {
            double limit = fading > 0.0
                    ? 0.5 * noise(a) * STEADY_OVER / Math.max(STEADY_OVER, fading)
                    : Math.max(0.5 * noise(a), STEADY * Math.max(Math.abs(one[a]), Math.abs(two[a])));
            if (Math.abs(one[a] - two[a]) > limit) {
                return false;
            }
        }
        return true;
    }

    /** How long after switching on it got 63% of the way to where it ended (s). */
    private double lagOf(double[] end) {
        int from = size(end, 0) >= size(end, PIN) ? 0 : PIN;
        double size = size(end, from);
        if (size <= PUSH_NOISE) {
            return 0.0;
        }
        for (int i = 0; i < history.size(); i++) {
            double[] h = history.get(i);
            double along = 0.0;
            for (int a = 0; a <= 2; a++) {
                along += h[from + a] * end[from + a];
            }
            if (along / (size * size) >= 0.63) {
                return Math.max(0.0, historyTime.get(i) - WINDOW * 0.5);
            }
        }
        return 0.0;
    }

    private static double size(double[] change, int from) {
        return Math.sqrt(change[from] * change[from] + change[from + 1] * change[from + 1] + change[from + 2] * change[from + 2]);
    }

    private static void add(double[] sum, double[] value) {
        for (int a = 0; a < sum.length; a++) {
            sum[a] += value[a];
        }
    }

    private static boolean shows(double[] v, int from, boolean pushes) {
        for (int a = pushes ? 0 : Motion.YAW; a < Motion.AXES; a++) {
            if (Math.abs(v[from + a]) > noise(a)) {
                return true;
            }
        }
        return false;
    }

    /** Held there: what it does, from the readings still and the air at speed. */
    private void finish(Control c, double[] change, Air air) {
        boolean shaft = c.min < 0.0;
        double per = shaft ? SHAFT_SET * time : 1.0; // a shaft: per position (setting x seconds) it moved its surface
        double[] forceChange = java.util.Arrays.copyOfRange(change, 0, Motion.AXES);
        // A push that came and went while it was held: what drives it isn't running (out of fuel, no power), and only
        // a change in its gearing kicked it for a moment.
        double peak = 0.0;
        for (double[] h : history) {
            peak = Math.max(peak, size(h, 0));
        }
        if (peak > 3.0 * PUSH_NOISE && size(forceChange, 0) < 0.25 * peak) {
            log.add(String.format(Locale.ROOT, "control %d pushed %.1f for a moment and then %.1f while still held: "
                    + "whatever drives it may not be running (fuel, power, a clutch)", all.indexOf(c) + 1, peak, size(forceChange, 0)));
            fades.add(c);
        }
        double[] pinChange = java.util.Arrays.copyOfRange(change, PIN, N);
        // Both saw it push: how the pin's reading compares (its scale and sign), for those only the pin sees.
        double f = size(forceChange, 0);
        double p = size(pinChange, 0);
        if (f > PUSH_NOISE * 3.0 && p < f * 0.2 && !pinChecked) {
            // A clear push the pin didn't feel: its reading isn't to be trusted for anything.
            pinChecked = true;
            pinScale = 0.0;
            log.add(String.format(Locale.ROOT, "the pin didn't feel a push the forces saw (%.2f against %.2f): its reading isn't used", p, f));
        }
        if (f > PUSH_NOISE * 3.0 && p > PUSH_NOISE) {
            double dot = forceChange[0] * pinChange[0] + forceChange[1] * pinChange[1] + forceChange[2] * pinChange[2];
            double cos = dot / (f * p);
            if (Math.abs(cos) >= PIN_AGREES && !pinChecked) {
                pinChecked = true;
                pinScale = dot / (p * p);
                log.add(String.format(Locale.ROOT, "the pin's reading matches the forces (cos %.2f): x%.2f", cos, pinScale));
            } else if (!pinChecked) {
                log.add(String.format(Locale.ROOT, "the pin's reading doesn't match the forces (cos %.2f): not used", cos));
                pinScale = 0.0;
                pinChecked = true;
            }
        }
        double[] still = forceChange;
        String source = "forces";
        if (!shows(forceChange, 0, true) && pinScale != 0.0) {
            // Nothing Sable queues: what it took the pin to hold it (wheels push the body straight).
            still = new double[Motion.AXES];
            for (int a = 0; a < Motion.AXES; a++) {
                still[a] = pinChange[a] * pinScale;
            }
            source = "pin";
        }
        double[] moved = air.at(reference, 0.0);
        double[] aero = new double[Motion.AXES];
        if (moved != null && airBase != null) {
            for (int a = 0; a < Motion.AXES; a++) {
                aero[a] = moved[a] - airBase[a];
            }
        }
        boolean surface = Math.abs(aero[Motion.UP]) > PUSH_NOISE || shows(aero, 0, false);
        heldAir = surface ? aero.clone() : null;
        boolean pushes = !combo && (Math.abs(still[0]) > PUSH_NOISE || Math.abs(still[1]) > PUSH_NOISE || Math.abs(still[2]) > PUSH_NOISE);
        if (pushes && source.equals("pin") && surface) {
            pushes = false; // the air says plainly what it is; the pin's small reading is it settling
        }
        // With something pushing it along: what it changes in turning and tipping, and sideways, is its own.
        boolean steers = combo && (shows(still, 0, false) || Math.abs(still[0]) > PUSH_NOISE || Math.abs(still[2]) > PUSH_NOISE);
        c.learned = true;
        c.lag = lag;
        String what;
        if (pushes) {
            // Works standing still: an engine, a balloon, a burner, a driven wheel.
            // A stored level is a level, not a switch: never the other way round.
            boolean inverted = !shaft && !c.stored && source.equals("forces") && stops(forceChange);
            for (int a = 0; a < Motion.AXES; a++) {
                double e = Math.abs(still[a]) > noise(a) ? still[a] / per : 0.0;
                // Off is what pushes (a clutch that disengages when powered): learned as what off does, and on is its
                // rest from now on, so the next ones are tried with it doing nothing.
                c.effect[a] = inverted ? -e : e;
            }
            c.inverted = inverted;
            if (inverted) {
                rest = null; // its rest is on now, so what rest reads has changed: read again before the next test
            }
            // Never down: a propeller tipped a little, or the ground taking weight, isn't something that holds it up
            // the other way, and counting it as lift made a plane look like it hovers.
            c.effect[Motion.UP] = Math.max(0.0, c.effect[Motion.UP]);
            c.learnedSpeed = 0.0;
            c.integrates = false;
            what = "pushes it standing still (" + source + ")" + (inverted ? " when off: on stops it, so on is its rest" : "");
        } else if (surface) {
            // Only the air shows it: a surface, there on the move, at the speed it was measured for. Pushes along and
            // sideways come from being tipped, not from it.
            setMoving(c, aero, per, reference, shaft);
            c.aero = true;
            unexplained.remove(c);
            what = "a surface (on the move)";
        } else if (steers) {
            // Only with something pushing it: steering (a wheel turned, a rudder in the wash). There on the move.
            setMoving(c, still, per, COMBO_SPEED, shaft);
            unexplained.remove(c);
            what = "steers it while something pushes it (" + source + ")";
        } else {
            java.util.Arrays.fill(c.effect, 0.0);
            c.learnedSpeed = 0.0;
            unexplained.add(c);
            what = combo ? "nothing it can see with this pusher" : "nothing it can see on its own";
        }
        log.add(String.format(Locale.ROOT, "control %d%s: forces (%+.2f, up %+.2f, %+.2f, turn %+.3f, tip %+.3f %+.3f), "
                        + "pin (%+.2f, up %+.2f, %+.2f, turn %+.3f), air at %.0f (up %+.2f, turn %+.3f, tip %+.3f %+.3f), held %.1f s, lag %.1f s: %s",
                all.indexOf(c) + 1, combo ? " (with control " + (all.indexOf(pusher) + 1) + " on)" : "",
                forceChange[0], forceChange[1], forceChange[2], forceChange[3], forceChange[4], forceChange[5],
                pinChange[0], pinChange[1], pinChange[2], pinChange[3], reference,
                aero[Motion.UP], aero[Motion.YAW], aero[Motion.TILT_X], aero[Motion.TILT_Z], time, lag, what));
    }

    /**
     * With it on, part of the push there with everything off is taken away: what it changes points against that push
     * (along and up) and is no bigger than it. One of two clutched propellers halves it, for instance.
     */
    private boolean stops(double[] forceChange) {
        if (baseCount == 0) {
            return false;
        }
        double bx = base[0] / baseCount, by = base[1] / baseCount, bz = base[2] / baseCount;
        double idle = Math.sqrt(bx * bx + by * by + bz * bz);
        double change = size(forceChange, 0);
        if (idle <= 2.0 * PUSH_NOISE || change <= 2.0 * PUSH_NOISE) {
            return false;
        }
        double against = -(bx * forceChange[0] + by * forceChange[1] + bz * forceChange[2]) / (idle * change);
        return against >= 0.8 && change <= 1.2 * idle;
    }

    /** Learned as working on the move, from {@code seen} at {@code speed}: up, turning and tipping only. */
    private static void setMoving(Control c, double[] seen, double per, double speed, boolean shaft) {
        c.effect[0] = 0.0;
        c.effect[2] = 0.0;
        c.effect[Motion.UP] = Math.abs(seen[Motion.UP]) > PUSH_NOISE ? seen[Motion.UP] / per : 0.0;
        c.effect[Motion.YAW] = Math.abs(seen[Motion.YAW]) > YAW_NOISE ? seen[Motion.YAW] / per : 0.0;
        c.effect[Motion.TILT_X] = Math.abs(seen[Motion.TILT_X]) > TIP_NOISE ? seen[Motion.TILT_X] / per : 0.0;
        c.effect[Motion.TILT_Z] = Math.abs(seen[Motion.TILT_Z]) > TIP_NOISE ? seen[Motion.TILT_Z] / per : 0.0;
        c.learnedSpeed = speed;
        c.integrates = shaft;
        if (shaft) {
            c.range = 4.0 * per;
            c.position = 0.0;
        }
    }
}
