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
    /** At most this long getting up to speed for a test on the move (s); it goes as soon as it's steady. */
    private static final double RUN_UP = 4.0;
    private double runUpSpeed = Double.NaN;
    private double runUpTime;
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

    private enum Pass { ENGINES, GENTLE, GROUP, FULL, MOVING, TAKEOFF, AIR }

    private enum Step { SETTLE, RUN_UP, TRY, UNDO }

    /** The take-off run: see {@link #updateTakeoff}. */
    private enum Run { LINE_UP, ACCELERATE, PRESS, REST, HOLD, CLIMB, BRAKE }

    /** Take-off run: at most this long to get moving at all (s). */
    private static final double RUN_ACCELERATE = 12.0;
    /** Speeding up: the presses start once it gains less than this (blocks/s per s), or after this long (s). */
    private static final double RUN_LEVELLED = 0.6;
    private static final double RUN_SPEED_UP = 8.0;
    private static final double SPEED_SAMPLE = 0.5;
    private double speedClock;
    private double lastForward;
    private double gained = -1.0;
    /** Moving this fast (blocks/s): the controls start being tried, while it keeps speeding up. */
    private static final double RUN_MOVING = 2.0;
    /** Take-off run: each control pressed this long at most (s), then let go as long. */
    private static final double RUN_PRESS = 4.0;
    private static final double RUN_REST = 0.5;
    /**
     * Take-off press, by the forces: a change in the push up of this (blocks/s²), or in the pull lifting the nose of
     * this (per s²), did something; a pull round (yaw) or roll bigger than that is a turn.
     */
    private static final double RUN_FORCE_UP = 1.0;
    private static final double RUN_FORCE_NOSE = 0.15;
    private static final double RUN_FORCE_YAW = 0.3;
    /** On the ground, a press that turns it this much faster (rad/s) or slows it to this share is swinging it round. */
    private static final double RUN_LOOP_YAW = 0.3;
    private static final double RUN_LOOP_SLOWED = 0.75;
    /** Controls that swung it round on this run: not pressed again on it. */
    private final java.util.Set<Control> loopers = new java.util.HashSet<>();
    /** The forces (see {@link #setForces}) smoothed, and as they were when the press began. */
    @org.jetbrains.annotations.Nullable
    private double[] forceAvg;
    @org.jetbrains.annotations.Nullable
    private double[] forceBefore;

    /**
     * What the forces on it (gravity aside, from Sable) accelerate it by now, on {@link Motion}'s axes; null when they
     * can't be read. Smoothed over a few ticks, since Sable keeps only the last sub-step's.
     */
    void setForces(@org.jetbrains.annotations.Nullable double[] forces) {
        if (forces == null) {
            forceAvg = null;
            return;
        }
        if (forceAvg == null) {
            forceAvg = forces.clone();
            return;
        }
        for (int a = 0; a < Motion.AXES; a++) {
            forceAvg[a] += (forces[a] - forceAvg[a]) * FORCE_SMOOTH;
        }
    }

    private static final double FORCE_SMOOTH = 0.35;
    /** Air test pulse: the forces when it began, their change added up over the reading, and whether it was used. */
    @org.jetbrains.annotations.Nullable
    private double[] forceBase;
    @org.jetbrains.annotations.Nullable
    private double[] forceSum;
    private boolean readFromForces;
    /** Holding the control that did most, this long at most to get off the ground (s); running out of room ends it first. */
    private static final double RUN_HOLD = 15.0;
    /** A press that changed its up speed this much (blocks/s), or how far it leans this much (sine), did something. */
    private static final double RUN_SHOWN_UP = 0.4;
    private static final double RUN_SHOWN_TILT = 0.06;
    /**
     * Took off: its middle this much higher than where it rolled (blocks) and still higher than its height a moment ago,
     * by the heights themselves rather than ground contact, which a tail or wheel brushing the ground keeps saying.
     */
    private static final double LIFT_HEIGHT = 3.0;
    /** ...and going up for at least this long (s): a bounce off the runway goes up for a moment, a take-off keeps on. */
    private static final double LIFT_RISING = 1.0;
    private double risingTime;
    /** Its height is compared with its height this long ago (s). */
    private static final double HEIGHT_SAMPLE = 0.25;
    /** Climbing out: the control that lifted it is held while it climbs slower than this and leans less than this. */
    private static final double CLIMB_SPEED = 2.5;
    private static final double CLIMB_LEAN = 0.35;
    /** Flying (as {@code AiVehicle} sees it): off the ground, along faster than this, more along than up, this long. */
    private static final double FLY_SPEED = 3.0;
    private static final double FLY_TIME = 3.0;
    /** Climbing out this long without flying, or back on the ground this long: it stops. */
    private static final double CLIMB_LIMIT = 10.0;
    private static final double LANDED = 1.0;
    /** Committed and back on the ground this far below where the run began (blocks): it went over an edge. */
    private static final double DROPPED = 3.0;
    /** Line-up: a control turns it if its learned yaw effect is more than this. */
    private static final double TURNS = 0.002;
    /**
     * Line-up: a control counts as turning it on the ground only with a learned yaw effect over this; under it is
     * noise (a plane's tail keys turn it only in the air, and lining up "with" them just crept down the runway).
     */
    private static final double LINE_UP_TURNS = 0.03;
    /** Line-up: this much clear ahead (blocks) is enough to run with, whatever the longest line. */
    private static final double RUN_ENOUGH = 40.0;
    /** The clear ground ahead when a run was skipped for it (blocks), until told; -1 otherwise. */
    private double shortRunway = -1.0;

    /** A run skipped for too little room ahead: how much there was (blocks) and the longest line, once; null otherwise. */
    double[] takeShortRunway() {
        if (shortRunway < 0.0) {
            return null;
        }
        double[] result = {shortRunway, bestLength};
        shortRunway = -1.0;
        return result;
    }
    /** Line-up: the turn still to go has to shrink by this (radians) every {@link #LINE_UP_STUCK}. */
    private static final double LINE_UP_PROGRESS = 0.1;
    private double lineStartAhead = -1.0;
    private double lineCheckTurn = -1.0;
    private double lineCheckTime;
    private static final double BRAKE_LIMIT = 10.0;

    /** Lining up: at most this long (s) turning toward the longest line before it decides. */
    private static final double LINE_UP_LIMIT = 40.0;
    private static final double LINE_UP_STUCK = 3.0;
    /** Lining up: driven no faster than this (blocks/s). */
    private static final double LINE_UP_SPEED = 4.0;
    /** Lining up: kept at least this much clear the way it's going (blocks). */
    private static final double LINE_UP_ROOM = 12.0;
    /** Facing within this of the longest clear line (radians): lined up. */
    private static final double LINED_UP = 0.26;

    /** Clear ground ahead and behind now, and the longest clear line from where the run began (world X/Z, length); -1 until known. */
    private double ahead = -1.0;
    private double behind = -1.0;
    private double bestX;
    private double bestZ;
    private double bestLength = -1.0;

    /** Climbing out: this far above where the run began (blocks) before the air test, or this long at most (s). */
    private static final double CLIMB_HEIGHT = 40.0;
    private static final double CLIMB_MAX = 40.0;
    /** Its height (world Y of its middle), and where the run began. */
    private double height;
    private double runHeight;
    /** The short presses: this long each for redstone (s). */
    private static final double ENGINE_TRY = 1.5;

    /** Its height now (world Y of its middle). */
    void setHeight(double y) {
        height = y;
    }

    private Run run;
    private double runTime;
    private Control climber;
    private Control best;
    private double bestScore;
    private double flyTime;
    private double groundTime;
    private boolean runwayClear = true;
    /** Its height while rolling, its height {@link #HEIGHT_SAMPLE} ago, and the clock for that. */
    private double rollHeight;
    private double lastHeight;
    private double sampleTime;
    /** Rising now: higher than {@link #lastHeight}. */
    private boolean rising;
    /**
     * Something lifted it on this run: it keeps going full ahead holding that one, even when the clear ground runs short,
     * since stopping then throws the take-off away; only something that showed no lift brakes for the runway.
     */
    private boolean committed;

    private final List<Control> queue = new ArrayList<>();
    private int index;
    /**
     * Times the current redstone test was started again because the vehicle was jolted (landing, a bump): a jolt isn't
     * what the control does. Only so many, since something that really shoves it hard shoves it every time.
     */
    private int jolts;
    private static final int MAX_JOLTS = 2;
    /**
     * Times the current test was cut short (no power, switched off, off its ship) and is to be tried again. A control
     * that keeps cutting its own test short (one that overstresses what powers the controller, say) is given up on after
     * this many, as doing nothing, so testing still ends: it used to start over from the first control every time.
     */
    private int interrupts;
    /**
     * Redstone controls that did nothing at all in their first {@link #QUIET_TRY} seconds on the ground. Each used to get
     * the whole {@link #LONG_TRY} in case it was something slow (a burner filling a balloon), a minute for a plane's three
     * tail keys alone. Now they're set aside and tried all together for that long once ({@link Pass#GROUP}); only if that
     * moves the vehicle is each tried for that long on its own again.
     */
    private final List<Control> quiet = new ArrayList<>();
    /** The quiet ones are being tried one by one after the group did something: no setting aside this time. */
    private boolean screened;
    private static final double QUIET_TRY = 3.0;
    /**
     * The group test: shorter than {@link #LONG_TRY}. Everything set aside is on
     * at once, so anything slow that's among them is pushing from the start; one that hasn't moved the vehicle at all
     * by 3 + 16 s is taken as doing nothing.
     */
    private static final double GROUP_TRY = 16.0;
    private static final int MAX_INTERRUPTS = 2;
    private boolean interrupted;
    private Control gaveUp;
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
        String name = pass.name().toLowerCase(java.util.Locale.ROOT);
        return pass == Pass.TAKEOFF ? name + " (" + run.name().toLowerCase(java.util.Locale.ROOT) + ")" : name;
    }

    /** Stages a learning goes through, in order, for showing how far it's got: see {@link #stage}. */
    static final int STAGES = 7;

    /** Which stage it's in, 0 to {@link #STAGES} - 1, in the order they usually come. */
    int stage() {
        return switch (pass) {
            case ENGINES -> 0;
            case TAKEOFF -> 1;
            case AIR -> 2;
            case GENTLE -> 3;
            case GROUP -> 4;
            case FULL -> 5;
            case MOVING -> 6;
        };
    }

    /** How far through the stage it's in, 0 to 1. */
    double stageProgress() {
        if (pass == Pass.TAKEOFF) {
            return (double) run.ordinal() / Run.values().length;
        }
        return queue.isEmpty() ? 0.0 : Math.min(1.0, (double) index / queue.size());
    }

    /** The stage's name for players: a lang key's last part. */
    String stageKey() {
        return pass == Pass.TAKEOFF ? "takeoff." + run.name().toLowerCase(java.util.Locale.ROOT) : pass.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** What it's deciding right now, for the black box; controls named by their place in {@code order}. */
    String blackBoxState(List<Control> order) {
        StringBuilder b = new StringBuilder();
        b.append("step ").append(step == null ? "-" : step.name().toLowerCase(java.util.Locale.ROOT));
        b.append(String.format(java.util.Locale.ROOT, " t %.2f", pass == Pass.TAKEOFF ? runTime : time));
        if (pass == Pass.TAKEOFF) {
            b.append(String.format(java.util.Locale.ROOT, " above roll %+.2f", height - rollHeight));
            b.append(rising ? " rising" : " not rising");
            b.append(" runway ").append(runwayClear ? "clear" : "SHORT");
            if (committed) {
                b.append(" COMMITTED");
            }
            if (gathering) {
                b.append(" gathering speed");
            }
            if (best != null) {
                b.append(String.format(java.util.Locale.ROOT, " best c%d (%.2f)", order.indexOf(best), bestScore));
            }
            if (climber != null) {
                b.append(" climber c").append(order.indexOf(climber));
            }
            if (ahead >= 0.0) {
                b.append(String.format(java.util.Locale.ROOT, " ahead %.0f", ahead));
            }
        }
        if (pass == Pass.AIR) {
            b.append(String.format(java.util.Locale.ROOT, " try %d below start %.1f", airTry, airHeight - height));
            if (airClimber != null) {
                b.append(" lifter c").append(order.indexOf(airClimber));
            }
            if (recovering) {
                b.append(" RECOVERING");
            }
        }
        if (stabilizer.surveyed()) {
            b.append(" stab").append(stabilizer.describe(order));
        }
        if (avoidLeft > 0.0) {
            b.append(" AVOIDING").append(dangerUpClear ? " up-clear" : "").append(dangerTurnClear ? " turn-clear" : "");
        }
        if (overstressed) {
            b.append(" overstressed");
        }
        return b.toString();
    }

    /** The control being tried now, or null. */
    Control testing() {
        return running && index < queue.size() ? queue.get(index) : null;
    }

    /** On a take-off run, still on the ground: it wants to know if the ground ahead is clear (see {@link #setRunwayClear}). */
    boolean wantsRunway() {
        return running && pass == Pass.TAKEOFF && run != Run.LINE_UP && run != Run.CLIMB && run != Run.BRAKE;
    }

    /** Lining up for a take-off run: it wants {@link #setRoom} every so often, and {@link #setLongest} once. */
    boolean wantsLineUp() {
        return running && pass == Pass.TAKEOFF && run == Run.LINE_UP;
    }

    boolean wantsLongest() {
        return wantsLineUp() && bestLength < 0.0;
    }

    /** Clear ground straight ahead and straight behind (blocks). */
    void setRoom(double ahead, double behind) {
        this.ahead = ahead;
        this.behind = behind;
    }

    /** The longest clear line from where it is: its world X/Z direction and length. */
    void setLongest(double x, double z, double length) {
        bestX = x;
        bestZ = z;
        bestLength = length;
    }

    /**
     * Something the vehicle's engines run on is overstressed (Create stops all of it then, propellers included). On a
     * take-off run and in the air test, whatever is being tried is let go of at once, so the engines keep going.
     */
    private boolean overstressed;
    /** After letting go because of it, this long before it's pressed again (s), so it doesn't flicker. */
    private static final double STALL_WAIT = 1.0;
    private double stallWait;
    /** The control last let go of because of it, once; for the log. */
    private Control stalled;

    boolean wantsStress() {
        return running && (pass == Pass.TAKEOFF || pass == Pass.AIR);
    }

    void setOverstressed(boolean overstressed) {
        this.overstressed = overstressed;
    }

    Control takeStalled() {
        Control c = stalled;
        stalled = null;
        return c;
    }

    /** Whether there's room ahead to keep going, on a take-off run. */
    void setRunwayClear(boolean clear) {
        runwayClear = clear;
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
        airResume = 0;
        airLandings = 0;
        runRestarts = 0;
        stabilizer.reset();
        airClimber = null;
        airDanger = false;
        avoidLeft = 0.0;
        avoided = false;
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
        pass = air ? Pass.AIR : Pass.ENGINES;
        speedSum = 0.0;
        speedCount = 0;
        minSpeed = 0.0;
        climbed = 0.0;
        index = 0;
        jolts = 0;
        interrupts = 0;
        interrupted = false;
        quiet.clear();
        screened = false;
        groundDone = false;
        takeoffDone = false;
        movingDone = false;
        running = !queue.isEmpty();
        begin();
    }

    void cancel() {
        running = false;
        interrupted = false;
    }

    /**
     * Stopped for now (no power, switched off): what's learned so far is kept, and the test it was on starts again when
     * it's next updated. Cheap to call every tick meanwhile.
     */
    void interrupt() {
        interrupted |= running;
    }

    /**
     * Held or moved by something else (the Physics Staff): what the test saw meanwhile wasn't the control. Starts that
     * test again afterwards, without counting toward giving up on it.
     */
    void hold() {
        if (running) {
            interrupted = true;
            free = true;
        }
    }

    /** The interruption being handled is {@link #hold}'s. */
    private boolean free;

    /** Counts an interruption unless it was a hold; true once there have been too many. */
    private boolean tooManyInterrupts() {
        boolean counts = !free;
        free = false;
        return counts && ++interrupts > MAX_INTERRUPTS;
    }

    /** The control the last interruption made it give up on, once; null if none. */
    Control takeGaveUp() {
        Control c = gaveUp;
        gaveUp = null;
        return c;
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
        if (interrupted && pass == Pass.TAKEOFF) {
            // Everything was switched off: whatever speed it had is gone or going. Try the run again from the start.
            interrupted = false;
            if (tooManyInterrupts()) {
                running = false;
                return;
            }
            startRun();
            return;
        }
        if (pass == Pass.TAKEOFF) {
            pilot.survey(controls);
            updateTakeoff(motion, controls, pilot, dt);
            return;
        }
        Control control = queue.get(index);
        if (interrupted) {
            interrupted = false;
            control.value = 0.0;
            boolean tooMany = tooManyInterrupts();
            if (pass == Pass.GROUP && tooMany) {
                groupDone(false, controls, pilot);
                return;
            }
            if (tooMany) {
                // Learned as doing nothing; the rest are still tried.
                gaveUp = control;
                control.learned = true;
                airTry = 0;
                advance(controls, pilot);
                return;
            }
            airTry = 0;
            begin();
            return;
        }
        pilot.survey(controls);
        if (pass == Pass.AIR) {
            updateAir(motion, control, controls, pilot, dt);
            return;
        }
        for (Control c : controls) {
            if (c != control && !lifts(c) && !(pass == Pass.GROUP && queue.contains(c))) {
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
                if (c != control && engine(c, controls, pilot)) {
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
                if (pass == Pass.MOVING) {
                    // No stopping between tests on the move: the run-up holds the speed and waits for it to steady.
                    runUpSpeed = Double.NaN;
                    next(Step.RUN_UP, motion);
                    break;
                }
                if (pass == Pass.GROUP) {
                    queue.forEach(c -> c.value = 0.0);
                }
                if (!pilot.canFly() && pilot.canMove() && Math.hypot(motion.speed[0], motion.speed[2]) > 0.15) {
                    // Still rolling from the last test: brake with what's known instead of waiting for it to coast to a
                    // stop. The one being tried isn't known yet, so the pilot doesn't use it.
                    pilot.setMayPark(true);
                    pilot.setRunway(0.0);
                    pilot.drive(motion, controls, new org.joml.Vector3d(), 1.0, true, true);
                    control.value = 0.0;
                    if (pass == Pass.GROUP) {
                        queue.forEach(c -> c.value = 0.0);
                    }
                }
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
                // Steady: going, not turning, and the speed not changing over half a second.
                double going = pilot.forwardSpeed(motion);
                boolean steady = false;
                if (time - runUpTime >= 0.5 || Double.isNaN(runUpSpeed)) {
                    steady = !Double.isNaN(runUpSpeed) && time >= 1.0 && going > 1.0 && Math.abs(going - runUpSpeed) < 0.15
                            && Math.abs(motion.speed[Motion.YAW]) < 0.03;
                    runUpSpeed = going;
                    runUpTime = time;
                }
                if (steady || time >= RUN_UP) {
                    runSpeed = pilot.forwardSpeed(motion);
                    Arrays.fill(drift, 0.0);
                    next(Step.TRY, motion);
                }
            }
            case TRY -> {
                control.value = control.min < 0.0 && pass != Pass.FULL ? (pass == Pass.MOVING ? 0.5 : SHAFT_TEST) : 1.0;
                if (pass == Pass.GROUP) {
                    queue.forEach(c -> c.value = 1.0);
                }
                if (reading == null && time >= READ) {
                    reading = change(motion);
                }
                if (pass == Pass.ENGINES) {
                    // Just what pushes it along: a short press each, read early.
                    if (time >= (control.min < 0.0 ? TRY : ENGINE_TRY)) {
                        finish(motion, control, controls, pilot, 0.0);
                    }
                } else if (control.min == 0.0 && pass != Pass.MOVING) {
                    tryLong(motion, control, controls, pilot);
                } else if (time >= TRY) {
                    finish(motion, control, controls, pilot, 0.0);
                }
            }
        }
    }

    /**
     * Air test, after a take-off run: the control that took it off, held to climb back whenever it has sunk
     * {@link #RECOVER_DROP} below where the test began, the tests paused meanwhile. A pulse that tips the nose down, or
     * nothing yet holding it level, would otherwise bring it down before the tests are done.
     */
    @org.jetbrains.annotations.Nullable
    private Control airClimber;
    private double airHeight;
    private boolean recovering;
    private double airGround;
    /** Where the air test goes on from after it came down and took off again; how many times it has. */
    private int airResume;
    private int airLandings;
    private static final double RECOVER_DROP = 8.0;
    private static final double RECOVERED = 2.0;
    private static final int MAX_AIR_LANDINGS = 2;
    /** Holding on the ground: down to this share of its best speed while holding, it lets go a moment. */
    private static final double HOLD_SLOWED = 0.8;
    /** Holding on the ground and nearly stopped this long (s): the run starts again, at most so many times. */
    private static final double HOLD_STOPPED = 2.0;
    private static final int MAX_RUN_RESTARTS = 2;
    private double holdSpeed = -1.0;
    private double slowTime;
    /**
     * Holding on the ground this long (s) without the nose coming up or it rising, the held control is let go while it
     * gathers speed again (until it gains under {@link #GATHER_LEVELLED} blocks/s per s, at most {@link #GATHER_MAX} s),
     * then pulled again: a pull that pins it to the ground drags it at a speed too slow to lift it.
     */
    private static final double HOLD_TRY = 1.5;
    private static final double GATHER_LEVELLED = 0.3;
    private static final double GATHER_MAX = 5.0;
    private static final double LIFTING_NOSE = 0.08;
    private double groundHold;
    private boolean gathering;
    private double gatherTime;
    private double gatherClock;
    private double gatherLast;
    private int runRestarts;

    /** Back up to near where the air test began: false while it climbs back with {@link #airClimber}. */
    private boolean keptUp(Motion motion, Control control, List<Control> controls, Pilot pilot) {
        if (airClimber == null) {
            return true;
        }
        if (!recovering && height < airHeight - RECOVER_DROP) {
            recovering = true;
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info(
                    "[Ship AI] air test: {} blocks below where it began, climbing back before the next test",
                    Math.round(airHeight - height));
        } else if (recovering && height >= airHeight - RECOVERED) {
            recovering = false;
        }
        if (!recovering) {
            return true;
        }
        if (control != airClimber) {
            control.value = 0.0;
        }
        if (!stabilizer.canPitch(pilot)) {
            boolean hold = motion.speed[Motion.UP] < CLIMB_SPEED && !tooFarOver(motion, pilot);
            airClimber.value = hold && !overstressed ? (airClimber.min < 0.0 ? 0.5 : 1.0) : 0.0;
        }
        // That test starts over once it's back up.
        airTry = 0;
        reading = null;
        next(Step.SETTLE, motion);
        return false;
    }

    /** The air test: see the class comment. */
    private void updateAir(Motion motion, Control control, List<Control> controls, Pilot pilot, double dt) {
        airGround = motion.onGround ? airGround + dt : 0.0;
        if (airGround >= LANDED && airClimber != null && airLandings < MAX_AIR_LANDINGS) {
            // Came down mid-test: another take-off run with what took it off, then on from this test. Tests on the
            // ground say nothing about flying.
            airLandings++;
            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] air test: came down, taking off again");
            airResume = index;
            Control lifter = airClimber;
            for (Control c : controls) {
                c.value = 0.0;
            }
            queue.clear();
            queue.add(lifter);
            pass = Pass.TAKEOFF;
            startRun();
            return;
        }
        // Already known to push it along (found on the ground): not tried again up here. Trying it means switching the
        // engine off, and pressing one that pushes backward fights the one pushing forward.
        if (step == Step.SETTLE && time == 0.0 && engine(control, controls, pilot)) {
            airTry = 0;
            advance(controls, pilot);
            return;
        }
        // Keep it flying: engines on full forward, the rest of what's known keeping it level. Only forward: an on/off key
        // that pushes backward stays off, or it fights the one pushing forward.
        for (Control c : controls) {
            if (c != control && engine(c, controls, pilot)) {
                c.value = Math.clamp(Math.signum(pilot.along(c)), c.min, 1.0);
            }
        }
        pilot.level(motion, controls, control);
        // Held level and at its height by what the survey found, whatever is being tried (but that one).
        if (!stabilizer.surveyed()) {
            stabilizer.survey(controls, pilot, forceAvg, dt, null);
            if (stabilizer.canPitch(pilot)) {
                stabilizer.hold(motion, controls, pilot, null, height, airHeight, AIR_NOSE_UP, dt);
            }
            return;
        }
        if (stabilizer.canPitch(pilot)) {
            // Climbing back (far below where the test began), everything it found is used, the one being tried too.
            stabilizer.hold(motion, controls, pilot, recovering ? null : control, height,
                    airHeight + (avoidLeft > 0.0 ? AVOID_CLIMB : 0.0), AIR_NOSE_UP, dt);
        }
        if (avoiding(motion, control, controls, pilot, airClimber, dt)) {
            airTry = 0;
            reading = null;
            next(Step.SETTLE, motion);
            return;
        }
        if (!keptUp(motion, control, controls, pilot)) {
            return;
        }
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
                if (overstressed && control.value != 0.0) {
                    // It overloads what the engines run on: let go, the engines come first up here.
                    stalled = control;
                    control.value = 0.0;
                }
                if (reading == null) {
                    valueTime += control.value * dt;
                    airPosition += control.value * dt;
                    positionTime += airPosition * dt;
                    // The same reading from the forces: what the pulse changed in them, added up over the time, is
                    // the change in motion it caused, without the rest of the flight mixed in.
                    if (forceBase == null && forceAvg != null) {
                        forceBase = forceAvg.clone();
                        forceSum = new double[Motion.AXES];
                    }
                    if (forceBase != null && forceAvg != null && forceSum != null) {
                        for (int a = 0; a < Motion.AXES; a++) {
                            forceSum[a] += (forceAvg[a] - forceBase[a]) * dt;
                        }
                    }
                    if (time >= READ) {
                        reading = change(motion);
                        if (forceSum != null && forceAvg != null) {
                            reading = forceSum;
                            readFromForces = true;
                        }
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

    /**
     * An engine: it pushes the vehicle along standing still, and by a fair share of the strongest such push. Something
     * that only nudged it (a tail surface swinging, a part shaking it) isn't one: held on full with the engines, a nose-
     * down elevator flew a plane into the ground.
     */
    private static boolean engine(Control c, List<Control> controls, Pilot pilot) {
        if (!pilot.drives(c)) {
            return false;
        }
        double strongest = 0.0;
        for (Control o : controls) {
            if (pilot.drives(o)) {
                strongest = Math.max(strongest, Math.abs(pilot.along(o)));
            }
        }
        return Math.abs(pilot.along(c)) >= strongest * ENGINE_SHARE;
    }

    /** See {@link #engine}. */
    private static final double ENGINE_SHARE = 0.3;

    private void next(Step to, Motion motion) {
        forceBase = null;
        forceSum = null;
        readFromForces = false;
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
        // Started on the ground, it has to come off it: something that only pushes against the ground (a control
        // surface on a plane's tail swinging into it, a leg, the nose lifting as it rolls) can raise its middle half a
        // block without carrying any weight.
        boolean lifted = (climb > (falling ? 1.5 : 0.6) || !falling && rose > ROSE) && !(before.onGround && motion.onGround);
        if (pass == Pass.GROUP) {
            if (reading != null && time >= SHOWN && lifted || time >= TRY && shoved(change(motion), NOTICED_ON_GROUND)) {
                groupDone(true, controls, pilot);
            } else if (time >= GROUP_TRY) {
                groupDone(shoved(change(motion), pilot.canFly() && !motion.onGround ? NOTICED_IN_AIR : NOTICED_ON_GROUND), controls, pilot);
            }
            return;
        }
        // The same verdict the test would give if it ended now ("nothing"), and not on its way to lifting; small rocking
        // doesn't keep it from being set aside.
        if (pass == Pass.GENTLE && !screened && time >= QUIET_TRY && motion.onGround && before.onGround && !lifted
                && rose < ROSE * 0.5 && travelled < MAX_TRAVEL * 0.5 && !shoved(change(motion), NOTICED_ON_GROUND)) {
            // Nothing at all yet: set aside for the group test instead of waiting the whole time on its own.
            quiet.add(control);
            control.value = 0.0;
            advance(controls, pilot);
            return;
        }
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
            // Up only counts if it came off the ground too: still resting on it, rising is the ground pushing back.
            boolean counts = a < Motion.TILT_X && (pass == Pass.MOVING ? a == Motion.YAW : a != Motion.UP
                    || !pilot.canFly() && late[a] > 0.0 && !(before.onGround && motion.onGround));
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
        interrupts = 0;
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
        if (pass == Pass.ENGINES) {
            afterEngines(controls, pilot);
            return;
        }
        if (pass == Pass.MOVING || pass == Pass.TAKEOFF) {
            afterGround(controls, pilot);
            return;
        }
        if (pass == Pass.GENTLE && !quiet.isEmpty()) {
            queue.addAll(quiet);
            quiet.clear();
            // Just one: its own long test is the group test.
            pass = queue.size() == 1 ? Pass.GENTLE : Pass.GROUP;
            screened = true;
            return;
        }
        if (pass == Pass.FULL) {
            afterGround(controls, pilot);
            return;
        }
        pass = Pass.FULL;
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

    /**
     * After the tests standing still: a take-off run first if some controls are still unexplained (they may only work
     * in flight, and the air test learns turning and climbing with the engines running), then the tests on the move
     * (steering) if it didn't get flying. Never the other way round: learning to steer by driving uses up the ground
     * ahead that the run needs.
     */
    private void afterGround(List<Control> controls, Pilot pilot) {
        pilot.survey(controls);
        queue.clear();
        index = 0;
        jolts = 0;
        if (!groundDone) {
            startGround(controls);
            return;
        }
        if (!pilot.canMove()) {
            running = false;
            return;
        }
        if (!takeoffDone && takeoffCandidates(controls, pilot)) {
            takeoffDone = true;
            pass = Pass.TAKEOFF;
            startRun();
            return;
        }
        if (!movingDone) {
            movingDone = true;
            double strongest = 0.0;
            for (Control c : controls) {
                strongest = Math.max(strongest, Math.hypot(c.effect[0], c.effect[2]));
            }
            queue.clear();
            for (Control c : controls) {
                if (onlyTurns(c, strongest)) {
                    queue.add(c);
                }
            }
            if (!queue.isEmpty()) {
                pass = Pass.MOVING;
                return;
            }
        }
        if (!takeoffDone && takeoffCandidates(controls, pilot)) {
            takeoffDone = true;
            pass = Pass.TAKEOFF;
            startRun();
            return;
        }
        running = false;
    }

    /**
     * After the short presses: something drives it, nothing lifts it and some controls are unexplained, so it tries to
     * take off and learns the rest in the air; otherwise (or if that doesn't get it flying) the full tests on the ground.
     */
    private void afterEngines(List<Control> controls, Pilot pilot) {
        pilot.survey(controls);
        queue.clear();
        index = 0;
        jolts = 0;
        if (pilot.canMove() && !pilot.canFly() && takeoffCandidates(controls, pilot)) {
            takeoffDone = true;
            pass = Pass.TAKEOFF;
            startRun();
            return;
        }
        startGround(controls);
    }

    /** The full tests standing still, for whatever the short presses didn't explain (slow things, like a burner). */
    private void startGround(List<Control> controls) {
        groundDone = true;
        queue.clear();
        index = 0;
        for (Control c : controls) {
            if (!c.works() && c.min == 0.0) {
                queue.add(c);
            }
        }
        for (Control c : controls) {
            if (!c.works() && c.min != 0.0) {
                queue.add(c);
            }
        }
        for (Control c : queue) {
            c.forget();
            c.value = 0.0;
        }
        pass = Pass.GENTLE;
        screened = false;
        quiet.clear();
    }

    /** Ground stages done this learning: the full tests standing still, the take-off run, the tests on the move. */
    private boolean groundDone;
    private boolean takeoffDone;
    private boolean movingDone;

    /**
     * Whether a take-off run is worth doing: it drives, nothing it has lifts it, and some controls still do nothing
     * known. Those may only work at speed: a plane's elevator does nothing standing still or rolling slowly, and the air
     * test only starts once it's flying, which nothing else gets it to. Puts them in the queue.
     */
    private boolean takeoffCandidates(List<Control> controls, Pilot pilot) {
        queue.clear();
        index = 0;
        if (!pilot.canMove() || pilot.canFly()) {
            return false;
        }
        for (Control c : controls) {
            // Not an engine and not lifting it: doing nothing, turning it a little or nudging it along. A surface that only
            // works with air over it can do that while it rolls, and that's no reason to leave it out.
            if (!engine(c, controls, pilot) && !lifts(c)) {
                queue.add(c);
            }
        }
        return !queue.isEmpty();
    }

    private void startRun() {
        run = Run.LINE_UP;
        runHeight = height;
        ahead = -1.0;
        behind = -1.0;
        bestLength = -1.0;
        runTime = 0.0;
        climber = null;
        best = null;
        bestScore = 0.0;
        flyTime = 0.0;
        groundTime = 0.0;
        runwayClear = true;
        rollHeight = height;
        lastHeight = height;
        lineStartAhead = -1.0;
        lineCheckTurn = -1.0;
        holdSpeed = -1.0;
        slowTime = 0.0;
        groundHold = 0.0;
        gathering = false;
        speedClock = 0.0;
        lastForward = 0.0;
        gained = -1.0;
        sampleTime = 0.0;
        rising = false;
        risingTime = 0.0;
        committed = false;
        loopers.clear();
        index = 0;
        before = null;
    }

    /** Off the ground by its height: well above where it rolled and still going up. */
    private boolean liftedOff() {
        return height - rollHeight >= LIFT_HEIGHT && risingTime >= LIFT_RISING;
    }

    /** Engines on full forward (or braking: full backward, as far as each goes); the controls being tried off. */
    private static void engines(List<Control> controls, Pilot pilot, double way) {
        for (Control c : controls) {
            if (engine(c, controls, pilot)) {
                c.value = Math.clamp(way * Math.signum(pilot.along(c)), c.min, 1.0);
            } else {
                c.value = 0.0;
            }
        }
    }

    /**
     * A take-off run, for a vehicle that drives but has controls that did nothing so far: some only work at speed (an
     * elevator needs air over it), and nothing else gets it flying for the air test. On the ground: lined up with the
     * most clear ground, full ahead while the way ahead is clear, and once moving each such control pressed in turn,
     * round and round as it speeds up, while it watches for rising, leaning or leaving the ground. After a round, the
     * one that did most is held while it keeps going. Once off
     * the ground, the control that did it is held while it climbs gently, and once it's flying the air test takes over
     * and learns everything properly. Ground running out, or nothing lifting it: it brakes and stops, the controls
     * staying as doing nothing. Nothing here knows what the vehicle is: a car with a horn on a lever just does one
     * fast run.
     */
    private void updateTakeoff(Motion motion, List<Control> controls, Pilot pilot, double dt) {
        runTime += dt;
        stallWait = Math.max(0.0, stallWait - dt);
        double forward = pilot.forwardSpeed(motion);
        if (!motion.onGround) {
            groundTime = 0.0;
        } else {
            groundTime += dt;
        }
        // Its height against its height a moment ago, and against the ground it rolled on: before anything is pressed
        // the ground it's on, after that the lowest it has been (a press can lift the nose while a wheel still touches).
        sampleTime += dt;
        if (sampleTime >= HEIGHT_SAMPLE) {
            rising = height > lastHeight + 0.02;
            risingTime = rising ? risingTime + HEIGHT_SAMPLE : 0.0;
            lastHeight = height;
            sampleTime = 0.0;
        }
        if ((run == Run.LINE_UP || run == Run.ACCELERATE) && motion.onGround) {
            rollHeight = height;
        } else {
            rollHeight = Math.min(rollHeight, height);
        }
        boolean rolling = run == Run.ACCELERATE || run == Run.PRESS || run == Run.REST || run == Run.HOLD;
        if (rolling && liftedOff()) {
            // Up, whatever step it's in: the control being pressed or held did it (or the best so far, if it went up
            // while resting between presses).
            climber = run == Run.PRESS ? queue.get(index) : best;
            next(Run.CLIMB);
        }
        if (rolling && !runwayClear && motion.onGround && !committed) {
            // Clear ground running out: it doesn't stop (stopping throws the take-off away and leaves it at the edge),
            // it holds the control that raised it most, or the one being tried, and keeps going full ahead until its
            // height says it's up.
            Control last = best != null ? best : run == Run.PRESS && !loopers.contains(queue.get(index)) ? queue.get(index) : queue.get(0);
            for (Control c : queue) {
                c.value = 0.0;
            }
            best = last;
            committed = true;
            next(Run.HOLD);
        }
        switch (run) {
            case LINE_UP -> lineUp(motion, controls, pilot, forward);
            case ACCELERATE -> {
                engines(controls, pilot, 1.0);
                // Moving: start trying at once and keep at it while it gathers speed, so the runway isn't used up
                // before anything is tried.
                // Up to speed first: a press while it's still speeding up hard shows little (lift grows with speed),
                // and it gets there in a few seconds. Levelling off, or a while at it, and it starts.
                speedClock += dt;
                if (speedClock >= SPEED_SAMPLE) {
                    gained = forward - lastForward;
                    lastForward = forward;
                    speedClock = 0.0;
                }
                boolean levelled = gained >= 0.0 && gained < RUN_LEVELLED * SPEED_SAMPLE;
                if (forward > RUN_MOVING && (levelled || runTime >= RUN_SPEED_UP)) {
                    next(index < queue.size() ? Run.PRESS : Run.BRAKE);
                    before = motion;
                } else if (runTime >= RUN_ACCELERATE && forward <= RUN_MOVING) {
                    next(Run.BRAKE); // not getting going at all
                }
            }
            case PRESS -> {
                engines(controls, pilot, 1.0);
                Control c = queue.get(index);
                if (before == null) {
                    before = motion;
                }
                if (runTime <= 0.06 || forceBefore == null) {
                    forceBefore = forceAvg == null ? null : forceAvg.clone();
                }
                // A shaft forward for half the press and back for the other half, so a surface on a swivel ends where it was.
                c.value = c.min < 0.0 ? (runTime < RUN_PRESS * 0.5 ? 0.5 : -0.5) : 1.0;
                if (overstressed) {
                    // Pressing it overloads what the engines run on (they'd stop): let go and keep the engines going.
                    stalled = c;
                    c.value = 0.0;
                    next(Run.REST);
                    break;
                }
                // Lift is rising, or the nose coming up. Rolling it over is turning, not lift: a key that rolls it
                // more than it raises the nose isn't a candidate (held at the edge, one rolled a plane into the ground).
                double up = motion.speed[Motion.UP] - before.speed[Motion.UP];
                double noseUp = -(pitch(motion, pilot) - pitch(before, pilot));
                double rolled = Math.abs(roll(motion, pilot) - roll(before, pilot));
                boolean rolls = rolled > RUN_SHOWN_TILT && rolled > Math.abs(noseUp);
                double score = rolls ? 0.0 : Math.max(up / RUN_SHOWN_UP, noseUp / RUN_SHOWN_TILT);
                // The forces say it sooner and plainer: what the press changed in the push up and in the turning
                // pull that lifts the nose, before the ground lets it move at all. Pulling it round or rolling it is
                // a turn, not lift.
                if (forceAvg != null && forceBefore != null) {
                    double fUp = forceAvg[Motion.UP] - forceBefore[Motion.UP];
                    double tx = forceAvg[Motion.TILT_X] - forceBefore[Motion.TILT_X];
                    double tz = forceAvg[Motion.TILT_Z] - forceBefore[Motion.TILT_Z];
                    double fNose = -(tx * pilot.forwardX() + tz * pilot.forwardZ());
                    double fRoll = Math.abs(-tx * pilot.forwardZ() + tz * pilot.forwardX());
                    double fYaw = Math.abs(forceAvg[Motion.YAW] - forceBefore[Motion.YAW]);
                    boolean turns = fRoll > RUN_FORCE_NOSE && fRoll > Math.abs(fNose) || fYaw > RUN_FORCE_YAW && fYaw > Math.abs(fNose);
                    double forceScore = turns ? 0.0 : Math.max(fUp / RUN_FORCE_UP, fNose / RUN_FORCE_NOSE);
                    rolls |= turns;
                    score = rolls ? 0.0 : Math.max(score, forceScore);
                }
                // Swung round on the ground (a rudder or a wheel at speed): a turn, and a ground loop if kept on. The
                // bounce it gave once passed for lift.
                boolean loops = motion.onGround && (Math.abs(motion.speed[Motion.YAW] - before.speed[Motion.YAW]) > RUN_LOOP_YAW
                        || pilot.forwardSpeed(motion) < pilot.forwardSpeed(before) * RUN_LOOP_SLOWED);
                if (loops) {
                    loopers.add(c);
                    score = 0.0;
                }
                if (score > 0.0 && score > bestScore) {
                    bestScore = score;
                    best = c;
                }
                if (loops || runTime >= RUN_PRESS || score >= 1.0 && runTime >= 0.5) {
                    // Seen enough (or nothing): let go before it pitches or rolls far, on the ground at speed. What it
                    // did to the forces lets the stabilizer use it as soon as it's off the ground.
                    if (forceAvg != null && forceBefore != null) {
                        double[] change = new double[Motion.AXES];
                        for (int a = 0; a < Motion.AXES; a++) {
                            change[a] = forceAvg[a] - forceBefore[a];
                        }
                        stabilizer.seed(c, change);
                    }
                    c.value = 0.0;
                    next(Run.REST);
                }
            }
            case REST -> {
                engines(controls, pilot, 1.0);
                if (runTime >= RUN_REST) {
                    // Round and round: something may only start working faster. As soon as one has clearly raised it
                    // (rising or nose up), that one is held while it keeps accelerating, the way a pilot pulls back as
                    // it gets light; a full round at speed uses most of a runway. Running out of room ends it (see above).
                    for (int i = 0; i < queue.size(); i++) {
                        index = (index + 1) % queue.size();
                        if (!loopers.contains(queue.get(index))) {
                            break;
                        }
                    }
                    before = motion;
                    forceBefore = null;
                    next(best != null && bestScore >= 1.0 ? Run.HOLD : Run.PRESS);
                }
            }
            case HOLD -> {
                engines(controls, pilot, 1.0);
                if (overstressed) {
                    stalled = best;
                    stallWait = STALL_WAIT;
                }
                // On the ground, a held control that slows it (a tail pushed into the ground drags) is let go a
                // moment, so the engines get the speed back; stopped anyway, the run starts over.
                if (motion.onGround) {
                    holdSpeed = Math.max(holdSpeed, forward);
                    if (forward < holdSpeed * HOLD_SLOWED && stallWait <= 0.0) {
                        stallWait = STALL_WAIT;
                        holdSpeed = forward;
                    }
                    slowTime = forward < RUN_MOVING ? slowTime + dt : 0.0;
                    if (slowTime >= HOLD_STOPPED) {
                        best.value = 0.0;
                        if (runRestarts < MAX_RUN_RESTARTS) {
                            runRestarts++;
                            com.reetro.lostinthesky.LostInTheSky.LOGGER.info("[Ship AI] take-off run: stopped while holding, starting the run again");
                            startRun();
                        } else {
                            next(Run.BRAKE);
                        }
                        break;
                    }
                }
                // Let go while the nose is far up or it's rolled far, as when climbing out, so holding it can't flip
                // it; nose down is when it's needed most, so that never lets go.
                boolean steady = !tooFarOver(motion, pilot);
                // Pulled on the ground and it neither noses up nor rises: let go to gather speed, then pull again.
                // Not once the runway's run out: then it holds whatever it does.
                boolean lifting = -pitch(motion, pilot) > LIFTING_NOSE || height - rollHeight > LIFT_HEIGHT * 0.25;
                if (!motion.onGround || committed || lifting) {
                    gathering = false;
                    groundHold = 0.0;
                } else if (!gathering) {
                    groundHold += dt;
                    if (groundHold >= HOLD_TRY) {
                        gathering = true;
                        gatherTime = 0.0;
                        gatherClock = 0.0;
                        gatherLast = forward;
                    }
                } else {
                    gatherTime += dt;
                    gatherClock += dt;
                    if (gatherClock >= SPEED_SAMPLE) {
                        double gain = (forward - gatherLast) / gatherClock;
                        gatherLast = forward;
                        gatherClock = 0.0;
                        if (gain < GATHER_LEVELLED || gatherTime >= GATHER_MAX) {
                            gathering = false;
                            groundHold = 0.0;
                        }
                    }
                }
                best.value = stallWait > 0.0 || !steady || gathering ? 0.0 : best.min < 0.0 ? 0.5 : 1.0;
                if (runTime >= RUN_HOLD && !committed) {
                    next(Run.BRAKE);
                } else if (committed && motion.onGround && height < runHeight - DROPPED && groundTime >= LANDED) {
                    // Went over the edge and came down on lower ground without flying: stop there.
                    next(Run.BRAKE);
                }
            }
            case CLIMB -> {
                engines(controls, pilot, 1.0);
                // Held while it climbs slowly and isn't leaning far, so it climbs gently instead of looping or stalling.
                boolean hold = motion.speed[Motion.UP] < CLIMB_SPEED && !tooFarOver(motion, pilot);
                if (overstressed && hold) {
                    stalled = climber;
                    stallWait = STALL_WAIT;
                }
                if (!avoiding(motion, null, controls, pilot, climber, dt) && climber != null) {
                    climber.value = hold && stallWait <= 0.0 ? (climber.min < 0.0 ? 0.5 : 1.0) : 0.0;
                }
                // Off the ground: a quick look at what each control tips it with, while what's known (the press that
                // took it off, then each one found) holds it level and climbing to where the air test begins. Waiting
                // until it was well up, it never got there: it bobbed a few blocks over the ground, rolled and dived.
                stabilizer.survey(controls, pilot, forceAvg, dt, climber);
                if (stabilizer.canPitch(pilot)) {
                    stabilizer.hold(motion, controls, pilot, null, height,
                            runHeight + CLIMB_HEIGHT + (avoidLeft > 0.0 ? AVOID_CLIMB : 5.0), CLIMB_NOSE_UP, dt);
                }
                double across = Math.hypot(motion.speed[0], motion.speed[2]);
                boolean flying = !motion.onGround && across > FLY_SPEED && Math.abs(motion.speed[Motion.UP]) < across;
                flyTime = flying ? flyTime + dt : 0.0;
                boolean high = height - runHeight >= CLIMB_HEIGHT;
                if (flyTime >= FLY_TIME && (high || runTime >= CLIMB_MAX)) {
                    // Flying and well up: the air test learns the rest, with the engines kept on.
                    startAir(controls);
                } else if (groundTime >= LANDED || runTime >= CLIMB_LIMIT && flyTime == 0.0 && motion.onGround) {
                    next(Run.BRAKE);
                } else if (runTime >= CLIMB_MAX + CLIMB_LIMIT) {
                    // In the air however it got there: test there rather than not at all.
                    startAir(controls);
                }
            }
            case BRAKE -> {
                // Pushing back only while it still rolls forward, easing off as it slows, so it stops instead of
                // backing up.
                engines(controls, pilot, forward > 0.5 ? -Math.min(1.0, forward / 3.0) : 0.0);
                if (Math.abs(forward) < 0.5 && motion.onGround || runTime >= BRAKE_LIMIT) {
                    for (Control c : controls) {
                        c.value = 0.0;
                    }
                    // Not flying: the full tests on the ground, then on the move, if not done yet.
                    afterGround(controls, pilot);
                    while (running && index >= queue.size()) {
                        nextPass(controls, pilot);
                    }
                    if (running) {
                        begin();
                    }
                }
            }
        }
    }

    private void next(Run to) {
        run = to;
        runTime = 0.0;
    }

    /**
     * Over too far to keep pulling: nose up past {@link #CLIMB_LEAN} or rolled past it. Nose down isn't: that's when the
     * control that lifts it is needed (letting go nose down off a runway's edge dived a plane into the ground).
     */
    private static boolean tooFarOver(Motion motion, Pilot pilot) {
        return -pitch(motion, pilot) > CLIMB_LEAN || Math.abs(roll(motion, pilot)) > CLIMB_LEAN;
    }

    /** How far its top leans toward its front (sine; nose down is positive), in the level heading frame. */
    private static double pitch(Motion motion, Pilot pilot) {
        return motion.tiltX * pilot.forwardX() + motion.tiltZ * pilot.forwardZ();
    }

    /** How far its top leans across its front (sine), either way. */
    private static double roll(Motion motion, Pilot pilot) {
        return -motion.tiltX * pilot.forwardZ() + motion.tiltZ * pilot.forwardX();
    }

    /** Takes off into the air test, everything tried again in flight (what it found on the ground is kept meanwhile). */
    private void startAir(List<Control> controls) {
        queue.clear();
        for (Control c : controls) {
            if (c.min == 0.0) {
                queue.add(c);
            }
        }
        for (Control c : controls) {
            if (c.min != 0.0) {
                queue.add(c);
            }
        }
        pass = Pass.AIR;
        if (airResume == 0) {
            speedSum = 0.0;
            speedCount = 0;
        }
        minSpeed = 0.0;
        index = Math.min(airResume, queue.size() - 1);
        airResume = 0;
        airClimber = climber != null ? climber : airClimber;
        airHeight = height;
        recovering = false;
        airGround = 0.0;
        jolts = 0;
        interrupts = 0;
        airTry = 0;
        begin();
    }

    /**
     * The quiet ones tried together: something happened, so each gets its own long test to find which; nothing did, so
     * they all do nothing (here: some may work at speed, which the moving pass and the take-off run look into).
     */
    private void groupDone(boolean happened, List<Control> controls, Pilot pilot) {
        List<Control> group = new ArrayList<>(queue);
        group.forEach(c -> c.value = 0.0);
        queue.clear();
        index = 0;
        if (happened) {
            queue.addAll(group);
            pass = Pass.GENTLE;
            screened = true;
        } else {
            group.forEach(c -> c.learned = true);
            while (running && index >= queue.size()) {
                nextPass(controls, pilot);
            }
        }
        jolts = 0;
        interrupts = 0;
        begin();
    }

    /**
     * Before the run: room ahead. Enough already, it goes; otherwise it turns toward the longest clear line, slowly,
     * driving forward the way it would anywhere (never backing up).
     * Gives up (and runs with what's ahead) after {@link #LINE_UP_LIMIT} or when boxed in.
     */
    private void lineUp(Motion motion, List<Control> controls, Pilot pilot, double forward) {
        if (ahead < 0.0 || bestLength < 0.0) {
            engines(controls, pilot, 0.0);
            return;
        }
        // Enough ahead already: go. Lining up costs runway (it has to roll to turn), so it's only worth it when what's
        // ahead is clearly short. Never less than enough: with no good way anywhere, the longest is nothing, and
        // "as long as the longest" once sent it running at a cliff.
        if (ahead >= RUN_ENOUGH) {
            next(Run.ACCELERATE);
            return;
        }
        if (lineStartAhead < 0.0) {
            lineStartAhead = ahead;
        }
        // Its front, in the world.
        double fx = pilot.forwardX() * motion.cos - pilot.forwardZ() * motion.sin;
        double fz = pilot.forwardX() * motion.sin + pilot.forwardZ() * motion.cos;
        double turn = Math.atan2(fx * bestZ - fz * bestX, fx * bestX + fz * bestZ);
        // Not coming round: every few seconds the turn still to go has to have shrunk, or it gives up (what turns it
        // may only work faster than it may go, and rolling forward without turning eats the runway).
        if (lineCheckTurn < 0.0) {
            lineCheckTurn = Math.abs(turn);
            lineCheckTime = runTime;
        }
        boolean stuck = false;
        if (runTime - lineCheckTime >= LINE_UP_STUCK) {
            stuck = lineCheckTurn - Math.abs(turn) < LINE_UP_PROGRESS;
            lineCheckTurn = Math.abs(turn);
            lineCheckTime = runTime;
        }
        // Making it worse: less ahead than when it began lining up.
        boolean worse = ahead < lineStartAhead * 0.8;
        boolean turns = false;
        for (Control c : controls) {
            turns |= !engine(c, controls, pilot) && Math.abs(c.effect[Motion.YAW]) > LINE_UP_TURNS;
        }
        if (Math.abs(turn) <= LINED_UP || ahead <= LINE_UP_ROOM || stuck || worse || !turns || runTime >= LINE_UP_LIMIT) {
            // Lined up, or no room to turn: run with what there is. It never drives backward to make room, only
            // forward round; what pushes it backward is only for braking. Short of enough (clear ground with open
            // air past it), it doesn't run at all: going off the end too slow, or into a cliff, is a crash.
            if (ahead < RUN_ENOUGH) {
                shortRunway = ahead;
                com.reetro.lostinthesky.LostInTheSky.LOGGER.info(
                        "[Ship AI] take-off run: only {} blocks of runway ahead with open air past it (best way from here {}, needs {}), so no run",
                        Math.round(ahead), Math.round(bestLength), Math.round(RUN_ENOUGH));
                next(Run.BRAKE);
                return;
            }
            next(Run.ACCELERATE);
            return;
        }
        // Rolling slowly forward (never backward: that's only for braking) with what turns it held toward the line.
        // Steered here rather than by the pilot's driving, which holds still while facing away from where it goes.
        engines(controls, pilot, Math.clamp((LINE_UP_SPEED - forward) * 0.5, 0.0, 1.0));
        turn(controls, pilot, -Math.signum(turn));
    }

    /** How far round its front is from the world direction (x, z), in the same sense as the pilot's turn effects. */
    private static double turnTo(Motion motion, Pilot pilot, double x, double z) {
        double fx = pilot.forwardX() * motion.cos - pilot.forwardZ() * motion.sin;
        double fz = pilot.forwardX() * motion.sin + pilot.forwardZ() * motion.cos;
        return -Math.atan2(fx * z - fz * x, fx * x + fz * z);
    }

    /**
     * Holds what turns it toward {@code side} (the sign of the learned yaw effect wanted), the rest of the
     * non-engines left as they are.
     */
    private static void turn(List<Control> controls, Pilot pilot, double side) {
        for (Control c : controls) {
            if (engine(c, controls, pilot) || Math.abs(c.effect[Motion.YAW]) <= TURNS) {
                continue;
            }
            double way = side * Math.signum(c.effect[Motion.YAW]);
            c.value = c.min < 0.0 ? way : way > 0.0 ? 1.0 : 0.0;
        }
    }

    /**
     * Something in the way while flying (an island, a build, another vehicle): set by {@code AiVehicle} a few times a
     * second while climbing out and in the air test. Whether climbing is clear, whether turning is and which way.
     */
    private boolean airDanger;
    private boolean dangerUpClear;
    private boolean dangerTurnClear;
    private double dangerX;
    private double dangerZ;
    /** Still steering clear: until it's been clear this long (s). */
    private double avoidLeft;
    private static final double AVOID_AFTER = 1.0;
    private boolean avoided;

    /** In the air test: the safety check may take over (see {@code FlightTuner}). */
    boolean wantsSafety() {
        return running && pass == Pass.AIR;
    }

    /** The safety check took over this tick: the pulse going is spoilt, so it starts over once it's safe. */
    void safetyTook() {
        if (pass == Pass.AIR) {
            airTry = 0;
            reading = null;
            step = Step.SETTLE;
            time = 0.0;
            forceBase = null;
            forceSum = null;
        }
    }

    boolean wantsAirWatch() {
        // Climbing out, only once clear of the runway: just off it, the look ahead sees the ground it's leaving (with
        // the path map's margin) and steered a plane in circles over its own runway.
        return running && (pass == Pass.AIR || pass == Pass.TAKEOFF && run == Run.CLIMB && height - runHeight >= AVOID_ABOVE);
    }

    private static final double AVOID_ABOVE = 8.0;
    /** Keeps it level and at its height while it learns in the air (see {@link Stabilizer}). */
    private final Stabilizer stabilizer = new Stabilizer();
    /** How far nose up the stabilizer may hold: climbing out, and in the air test; avoiding, it aims this much higher. */
    private static final double CLIMB_NOSE_UP = 0.3;
    private static final double AIR_NOSE_UP = 0.25;
    private static final double AVOID_CLIMB = 20.0;

    void setAirDanger(boolean danger, boolean upClear, boolean turnClear, double x, double z) {
        airDanger = danger;
        if (danger) {
            dangerUpClear = upClear;
            dangerTurnClear = turnClear;
            dangerX = x;
            dangerZ = z;
        }
    }

    /**
     * Steering clear of what's ahead, before anything else up here: the tests wait (the one going starts over) while it
     * turns the clear way with what turns it and climbs with what took it off, if climbing is clear or nothing is.
     * True while it's doing that.
     */
    private boolean avoiding(Motion motion, @org.jetbrains.annotations.Nullable Control testing, List<Control> controls,
                             Pilot pilot, @org.jetbrains.annotations.Nullable Control lifter, double dt) {
        avoidLeft = airDanger ? AVOID_AFTER : Math.max(0.0, avoidLeft - dt);
        if (avoidLeft <= 0.0) {
            if (avoided) {
                // Clear again: let go of what it turned and climbed with.
                avoided = false;
                for (Control c : controls) {
                    if (!engine(c, controls, pilot) && (Math.abs(c.effect[Motion.YAW]) > TURNS || c == lifter)) {
                        c.value = 0.0;
                    }
                }
            }
            return false;
        }
        avoided = true;
        if (testing != null) {
            testing.value = 0.0;
        }
        if (stabilizer.canPitch(pilot)) {
            // The stabilizer climbs over it (its target is raised while avoiding); the guesses below would fight it.
            return true;
        }
        double side = dangerTurnClear ? Math.signum(turnTo(motion, pilot, dangerX, dangerZ)) : 1.0;
        turn(controls, pilot, side == 0.0 ? 1.0 : side);
        if (lifter != null) {
            boolean climb = dangerUpClear || !dangerTurnClear;
            boolean hold = motion.speed[Motion.UP] < CLIMB_SPEED * 2.0 && !tooFarOver(motion, pilot);
            lifter.value = climb && hold && !overstressed ? (lifter.min < 0.0 ? 0.5 : 1.0) : 0.0;
        }
        return true;
    }
}
