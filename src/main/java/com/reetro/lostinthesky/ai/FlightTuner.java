package com.reetro.lostinthesky.ai;

import java.util.List;

/**
 * Keeps learning while it flies, on top of what the tests found, and keeps it out of trouble while doing it (plain Java,
 * like {@link ControlLearner}).
 *
 * <p><b>Refining.</b> Every tick in the air the forces on it (see {@link ForceSensor}) are compared with what each
 * control is set to: a recursive least-squares fit per axis of the forces against each control's setting (its position,
 * for a surface that integrates), plus 1, the speed and the speed squared (which soak up drag and the lift that comes
 * with speed). Once a control has been seen switched enough, its learned effect is moved a little toward the fit, a
 * limited step each time, so one odd stretch of flight can't turn it round. Engines keep their push along; a surface's
 * along effects stay 0, as in the air test.
 *
 * <p><b>Nudges.</b> Flying straight, a control may sit still for minutes and show nothing; so every
 * {@link #NUDGE_EVERY} seconds, only while it's safe, one control that isn't an engine gets a short press (a shaft: a
 * little forward and as much back, so a swivel ends where it was).
 *
 * <p><b>Safety.</b> Too near the ground for how it's sinking, sinking fast, rolled over or nose far down: nudging stops,
 * the engines go to full forward and what it knows tips it level with the nose a little up, until it's well clear again.
 * The same check guards climbing out and the air test.
 */
final class FlightTuner {
    /** Forgetting: older flight counts for less, so a changed vehicle (cargo, damage) is followed. */
    private static final double FORGET = 0.997;
    private static final double START_COVARIANCE = 100.0;
    /** A control's setting has to have changed this often (over the fit's memory) before its fit is used. */
    private static final int SWITCHES_NEEDED = 6;
    /** Each update moves an effect at most this share of the way to the fit, and by at most this share of its size. */
    private static final double BLEND = 0.1;
    private static final double MAX_STEP = 0.15;
    /** Updates are this often (ticks). */
    private static final int UPDATE_TICKS = 20;
    /** Fits smaller than this on an axis are noise (same units as the effects). */
    private static final double[] FLOOR = {0.05, 0.05, 0.05, 0.005, 0.01, 0.01};

    static final double NUDGE_EVERY = 4.0;
    private static final double NUDGE_TIME = 0.3;

    /** Safety: clear of the ground by less than this (blocks) while sinking, or this at all, or sinking this fast. */
    private static final double LOW_SINKING = 25.0;
    private static final double TOO_LOW = 10.0;
    private static final double SINKING_FAST = 8.0;
    /** ...or rolled this far, or nose down this far (sines). */
    private static final double ROLLED = 0.6;
    private static final double NOSE_DOWN = 0.45;
    /** Back to normal once this far clear (blocks) and level within half the limits. */
    private static final double SAFE_AGAIN = 35.0;
    /** Recovering: nose this much up (sine), turned toward with this gain. */
    private static final double RECOVER_NOSE = 0.15;
    private static final double TILT_GAIN = 2.0;

    private int size = -1;
    private double[][] theta;
    private double[][] covariance;
    private int[] switches;
    private double[] lastSetting;
    private int ticks;
    private boolean changed;

    private double nudgeClock;
    private int nudgeIndex;
    private double nudgeLeft;
    private Control nudging;
    private double nudgeValue;

    private boolean recovering;
    private String why = "";

    /** Forgets everything fitted so far (new controls, relearnt). */
    void reset() {
        size = -1;
        recovering = false;
        nudging = null;
    }

    /** Whether the fit moved any learned effect since last asked (so it's worth saving). */
    boolean takeChanged() {
        boolean was = changed;
        changed = false;
        return was;
    }

    boolean recovering() {
        return recovering;
    }

    String why() {
        return why;
    }

    /**
     * Is it in trouble: near the ground and sinking, sinking fast, rolled over or nose far down? Hysteresis: once
     * recovering, it stays so until it's well clear and nearly level.
     *
     * @param clearance how far its underside is above the ground under it (blocks)
     */
    boolean unsafe(Motion motion, Pilot pilot, double clearance) {
        double roll = Math.abs(-motion.tiltX * pilot.forwardZ() + motion.tiltZ * pilot.forwardX());
        double noseDown = motion.tiltX * pilot.forwardX() + motion.tiltZ * pilot.forwardZ();
        double sink = -motion.speed[Motion.UP];
        if (!recovering) {
            String reason = clearance < TOO_LOW ? "too low" : clearance < LOW_SINKING && sink > 1.0 ? "low and sinking"
                    : sink > SINKING_FAST ? "sinking fast" : roll > ROLLED ? "rolled over" : noseDown > NOSE_DOWN ? "nose down" : null;
            if (reason != null) {
                recovering = true;
                why = String.format(java.util.Locale.ROOT, "%s (%.0f blocks up, sinking %.1f, roll %.2f, nose down %.2f)",
                        reason, clearance, sink, roll, noseDown);
            }
        } else if (clearance > SAFE_AGAIN && sink < 1.0 && roll < ROLLED * 0.5 && noseDown < NOSE_DOWN * 0.5) {
            recovering = false;
        }
        return recovering;
    }

    /**
     * Recovering: engines full forward, and every other control set from what it's known to do so it tips the vehicle
     * level across and nose a little up along its front.
     */
    void recover(Motion motion, List<Control> controls, Pilot pilot) {
        double fx = pilot.forwardX();
        double fz = pilot.forwardZ();
        double roll = -motion.tiltX * fz + motion.tiltZ * fx;
        double noseDown = motion.tiltX * fx + motion.tiltZ * fz;
        // Wanted tipping rates on the level frame's X and Z: roll back toward 0, nose toward a little up.
        double wantAlong = TILT_GAIN * (-RECOVER_NOSE - noseDown); // along the front: negative is nose up
        double wantAcross = TILT_GAIN * -roll;
        double wantX = wantAlong * fx - wantAcross * fz;
        double wantZ = wantAlong * fz + wantAcross * fx;
        double strongest = 0.0;
        for (Control c : controls) {
            if (pilot.drives(c)) {
                strongest = Math.max(strongest, Math.abs(pilot.along(c)));
            }
        }
        for (Control c : controls) {
            if (pilot.drives(c) && Math.abs(pilot.along(c)) >= strongest * 0.3) {
                c.value = Math.clamp(Math.signum(pilot.along(c)), c.min, 1.0);
                continue;
            }
            double ex = c.effect[Motion.TILT_X];
            double ez = c.effect[Motion.TILT_Z];
            double size2 = ex * ex + ez * ez;
            if (size2 < 1.0E-6) {
                c.value = 0.0;
                continue;
            }
            double v = (wantX * ex + wantZ * ez) / size2;
            c.value = Math.clamp(v, c.min, 1.0);
        }
    }

    /**
     * Flying on what it learned and safe: may give one control a short nudge, over what the pilot set. Call after
     * the pilot has set the controls this tick.
     */
    void nudge(List<Control> controls, Pilot pilot, double dt) {
        if (nudging != null) {
            nudgeLeft -= dt;
            if (nudgeLeft <= -NUDGE_TIME || !controls.contains(nudging)) {
                nudging = null;
            } else {
                // A shaft forward then as far back; a key or lever just on.
                nudging.value = nudgeLeft > 0.0 ? nudgeValue : nudging.min < 0.0 ? -nudgeValue : nudging.value;
                return;
            }
        }
        nudgeClock += dt;
        if (nudgeClock < NUDGE_EVERY || controls.isEmpty()) {
            return;
        }
        nudgeClock = 0.0;
        double strongest = 0.0;
        for (Control c : controls) {
            if (pilot.drives(c)) {
                strongest = Math.max(strongest, Math.abs(pilot.along(c)));
            }
        }
        for (int i = 0; i < controls.size(); i++) {
            nudgeIndex = (nudgeIndex + 1) % controls.size();
            Control c = controls.get(nudgeIndex);
            boolean engine = pilot.drives(c) && Math.abs(pilot.along(c)) >= strongest * 0.3;
            if (!engine) {
                nudging = c;
                nudgeLeft = NUDGE_TIME;
                nudgeValue = c.min < 0.0 ? 0.3 : 1.0;
                return;
            }
        }
    }

    /** Not nudging any more (recovering, landed, testing). */
    void stopNudging() {
        nudging = null;
        nudgeClock = 0.0;
    }

    /**
     * One tick of flight: the forces now against what each control was set to. Every {@link #UPDATE_TICKS} the
     * learned effects are moved a little toward the fit.
     */
    void observe(List<Control> controls, double[] forces, Pilot pilot, Motion motion) {
        int n = controls.size();
        int features = n + 3;
        if (size != n) {
            size = n;
            theta = new double[Motion.AXES][features];
            covariance = new double[features][features];
            for (int i = 0; i < features; i++) {
                covariance[i][i] = START_COVARIANCE;
            }
            switches = new int[n];
            lastSetting = new double[n];
            ticks = 0;
        }
        double speed = Math.abs(pilot.forwardSpeed(motion));
        double[] x = new double[features];
        for (int i = 0; i < n; i++) {
            Control c = controls.get(i);
            x[i] = c.integrates ? c.position : c.sent;
            if (Math.abs(x[i] - lastSetting[i]) > 0.25) {
                switches[i] = Math.min(switches[i] + 1, 1000);
                lastSetting[i] = x[i];
            }
        }
        x[n] = 1.0;
        x[n + 1] = speed * 0.1;
        x[n + 2] = speed * speed * 0.01;
        // Recursive least squares, one gain for every axis (they share the features).
        double[] px = new double[features];
        for (int i = 0; i < features; i++) {
            double sum = 0.0;
            for (int j = 0; j < features; j++) {
                sum += covariance[i][j] * x[j];
            }
            px[i] = sum;
        }
        double denominator = FORGET;
        for (int i = 0; i < features; i++) {
            denominator += x[i] * px[i];
        }
        double[] gain = new double[features];
        for (int i = 0; i < features; i++) {
            gain[i] = px[i] / denominator;
        }
        for (int a = 0; a < Motion.AXES; a++) {
            double predicted = 0.0;
            for (int i = 0; i < features; i++) {
                predicted += theta[a][i] * x[i];
            }
            double error = forces[a] - predicted;
            for (int i = 0; i < features; i++) {
                theta[a][i] += gain[i] * error;
            }
        }
        for (int i = 0; i < features; i++) {
            for (int j = 0; j < features; j++) {
                covariance[i][j] = (covariance[i][j] - gain[i] * px[j]) / FORGET;
            }
        }
        if (++ticks % UPDATE_TICKS != 0) {
            return;
        }
        for (int i = 0; i < n; i++) {
            if (switches[i] < SWITCHES_NEEDED) {
                continue;
            }
            Control c = controls.get(i);
            boolean surface = c.integrates || !pilot.drives(c);
            for (int a = 0; a < Motion.AXES; a++) {
                if (surface && a != Motion.UP && a <= 2) {
                    continue; // a surface's push along comes from being tipped, not from itself (see the air test)
                }
                double fit = theta[a][i];
                double now = c.effect[a];
                if (Math.abs(now) < FLOOR[a]) {
                    // Only what it learned is corrected: an effect it never showed isn't made up from a fit that's
                    // confusing it with something else going on (turning, drifting, another control).
                    continue;
                }
                double step = (fit - now) * BLEND;
                double limit = Math.abs(now) * MAX_STEP;
                step = Math.clamp(step, -limit, limit);
                double next = now + step;
                if (Math.abs(next) < FLOOR[a] || Math.signum(next) != Math.signum(now)) {
                    next = Math.copySign(FLOOR[a], now); // never turned the other way round by the fit
                }
                step = next - now;
                if (Math.abs(step) > 1.0E-9) {
                    c.effect[a] = next;
                    changed = true;
                }
            }
        }
    }
}
