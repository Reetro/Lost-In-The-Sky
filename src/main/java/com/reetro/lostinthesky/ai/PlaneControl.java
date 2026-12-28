package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Holds the bank and the nose where the autopilot wants them, the way flight controllers do it: for each of roll,
 * pitch and yaw, the angle's error asks for a rate, the rate's error (plus what it takes to hold that rate against the
 * air's damping) asks for an angular acceleration, and that over what the channel's controls can do is the stick, from
 * -1 to 1, with an integrator for trim (a plane needs some elevator just to fly level).
 *
 * <p>Which control works which channel, and which way, comes from what was learned of it; how strong the channel really
 * is in the air, and how much the air damps it, is learned in flight (recursive least squares of the angular
 * acceleration seen against what the controls were set to), as autotuning flight controllers do, starting from the
 * learned strength.
 *
 * <p>The stick goes out as a share of the time for a key whose surface springs back, and as a place to have it for one
 * that stays where it's left (a swivel turned by keys): those are moved there and held.
 *
 * <p>Angles are the sines {@link Motion} gives: roll is how far its up leans to its right, pitch how far toward its
 * front (nose down). Plain Java.
 */
final class PlaneControl {
    static final int ROLL = 0;
    static final int PITCH = 1;
    static final int YAW = 2;
    private static final String[] NAMES = {"roll", "pitch", "yaw"};

    /** A control on a channel: how hard it works it (angular acceleration at full, at the speed it was learned at). */
    private record Member(Control control, double full, boolean shaft) {
    }

    private static final class Channel {
        final List<Member> plus = new ArrayList<>();
        final List<Member> minus = new ArrayList<>();
        /** Real strength against what was learned, and the air's damping (1/s); learned in flight. */
        double gain = 1.0;
        double damping = 0.3;
        double trim;
        double stick;
        /** Least squares state over (gain, damping). */
        double p00 = 4.0, p01 = 0.0, p11 = 4.0;
        double filteredU;
        double filteredAccel;
        double lastRate = Double.NaN;
        int samples;

        boolean usable() {
            return !plus.isEmpty() && !minus.isEmpty();
        }

        void clear() {
            plus.clear();
            minus.clear();
        }
    }

    private final Channel[] channels = {new Channel(), new Channel(), new Channel()};
    /** The slowest any channel's controls follow (s): how far to push the loops. */
    private final double[] follow = new double[3];

    /** Angular acceleration filter (s), and the least squares' memory. */
    private static final double ACCEL_FILTER = 0.15;
    /** Angular accelerations past this (1/s²) are a knock, not the controls; learning only this upright or more. */
    private static final double KNOCK = 6.0;
    private static final double LEARN_UPRIGHT = 0.75;
    private double upright = 1.0;
    private static final double FORGET = 0.995;
    /** Fastest it asks to roll or pitch (sine units per second). */
    private static final double MAX_RATE = 0.4;
    /** Trim: integral gain (share of the loops' own) and at most this share of the channel's authority. */
    private static final double TRIM_GAIN = 0.3;
    private static final double TRIM_LIMIT = 0.3;
    /** The angle error (sine) under which trim builds up. */
    private static final double TRIM_BAND = 0.1;
    /** Off by more than that, trim fades this fast (per second). */
    private static final double TRIM_BLEED = 0.7;
    /** A swivel that stays where it's left counts as at full this far from the middle: half its range. */
    private static final double SWIVEL_FULL = 0.5;
    /** How quickly a swivel is moved to where it's wanted (s). */
    private static final double SWIVEL_TIME = 0.25;

    void reset() {
        for (Channel c : channels) {
            c.trim = 0.0;
            c.stick = 0.0;
            c.lastRate = Double.NaN;
            c.filteredU = 0.0;
            c.filteredAccel = 0.0;
        }
    }

    /** Forgets what flying taught it (after relearning). */
    void forget() {
        reset();
        for (Channel c : channels) {
            c.gain = 1.0;
            c.damping = 0.3;
            c.p00 = 4.0;
            c.p01 = 0.0;
            c.p11 = 4.0;
            c.samples = 0;
        }
    }

    boolean canRoll() {
        return channels[ROLL].usable();
    }

    boolean canPitch() {
        return channels[PITCH].usable();
    }

    boolean canYaw() {
        return channels[YAW].usable();
    }

    /** Whether this control is one of the channels' (so nothing else should set it). */
    boolean uses(Control control) {
        for (Channel ch : channels) {
            for (Member m : ch.plus) {
                if (m.control == control) {
                    return true;
                }
            }
            for (Member m : ch.minus) {
                if (m.control == control) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Sorts the controls onto the channels, by what each mostly does. */
    void build(List<Control> controls, Pilot pilot) {
        for (Channel c : channels) {
            c.clear();
        }
        java.util.Arrays.fill(follow, 0.1);
        for (Control c : controls) {
            if (!c.learned || pilot.drives(c) || c.learnedSpeed == 0.0 && !c.integrates) {
                continue;
            }
            double[] on = {pilot.tiltAcross(c), pilot.tiltAlong(c), c.effect[Motion.YAW]};
            int best = -1;
            double size = 0.0;
            for (int i = 0; i < 3; i++) {
                if (Math.abs(on[i]) > size) {
                    size = Math.abs(on[i]);
                    best = i;
                }
            }
            if (best < 0 || size < 1.0E-4) {
                continue;
            }
            boolean shaft = c.min < 0.0;
            double scale = c.integrates ? c.range * SWIVEL_FULL : 1.0;
            double full = on[best] * scale;
            Member member = new Member(c, Math.abs(full), shaft);
            if (shaft) {
                // Both ways from one control.
                channels[best].plus.add(new Member(c, Math.abs(full), true));
                channels[best].minus.add(new Member(c, Math.abs(full), true));
                signs.put(c, Math.signum(full));
            } else if (full > 0.0) {
                channels[best].plus.add(member);
            } else {
                channels[best].minus.add(member);
            }
            // How soon it answers: a swivel moved by a key starts moving at once (it's only slow to swing far, which the
            // stick's limit covers), else its lag.
            double time = c.integrates ? SWIVEL_TIME * 2.0 : Math.max(0.15, c.lag);
            follow[best] = Math.max(follow[best], time);
        }
    }

    private final java.util.IdentityHashMap<Control, Double> signs = new java.util.IdentityHashMap<>();

    /**
     * One tick: sets the channels' controls.
     *
     * @param bank      wanted bank (rad, right wing down positive)
     * @param noseUp    wanted nose angle above level (rad)
     * @param yawRate   wanted turn (Motion's yaw axis, rad/s)
     * @param speed     forward speed (blocks/s)
     */
    void update(Motion motion, Pilot pilot, double bank, double noseUp, double yawRate, double speed, double dt) {
        double fx = pilot.forwardX();
        double fz = pilot.forwardZ();
        double roll = -motion.tiltX * fz + motion.tiltZ * fx;
        double pitch = motion.tiltX * fx + motion.tiltZ * fz;
        double rollRate = -motion.speed[Motion.TILT_X] * fz + motion.speed[Motion.TILT_Z] * fx;
        double pitchRate = motion.speed[Motion.TILT_X] * fx + motion.speed[Motion.TILT_Z] * fz;
        double turnRate = motion.speed[Motion.YAW];

        upright = motion.upright;
        learn(channels[ROLL], rollRate, speed, dt);
        learn(channels[PITCH], pitchRate, speed, dt);
        learn(channels[YAW], turnRate, speed, dt);

        angle(channels[ROLL], ROLL, roll, Math.sin(bank), rollRate, speed, dt);
        angle(channels[PITCH], PITCH, pitch, -Math.sin(noseUp), pitchRate, speed, dt);
        // Yaw: the turn the bank gives when it can bank (keeping it coordinated), else the whole turn.
        rate(channels[YAW], YAW, yawRate, turnRate, speed, dt);

        for (int i = 0; i < 3; i++) {
            mix(channels[i], speed, dt);
        }
    }

    /** Angle loop: from the angle wanted to a rate, then the rate loop. */
    private void angle(Channel ch, int index, double now, double wanted, double rate, double speed, double dt) {
        if (!ch.usable()) {
            ch.stick = 0.0;
            return;
        }
        double inner = innerGain(index);
        double outer = inner / 3.0;
        double error = wanted - now;
        double wantedRate = Math.clamp(outer * error, -MAX_RATE, MAX_RATE);
        // Trim: the angular acceleration it takes to hold the angle at rest (a steady pull, the elevator needed to fly
        // level), built up slowly from the angle still off; at most a share of what the channel can do.
        double most = TRIM_LIMIT * Math.min(authority(ch, true, speed), authority(ch, false, speed));
        // Only from small errors that last (an offset to hold against), not from a turn being rolled into.
        if (Math.abs(error) < TRIM_BAND && (Math.abs(ch.stick) < 0.98 || Math.signum(error) != Math.signum(ch.stick))) {
            ch.trim = Math.clamp(ch.trim + TRIM_GAIN * inner * outer * error * dt, -most, most);
        } else {
            // Far off: trim isn't what's wrong; let go of it, so a stale one doesn't hold it short.
            ch.trim = Math.clamp(ch.trim * (1.0 - TRIM_BLEED * dt), -most, most);
        }
        double accel = inner * (wantedRate - rate) + ch.damping * rate + ch.trim;
        double authority = authority(ch, accel >= 0.0, speed);
        ch.stick = authority < 1.0E-6 ? 0.0 : Math.clamp(accel / authority, -1.0, 1.0);
    }

    private void rate(Channel ch, int index, double wantedRate, double rate, double speed, double dt) {
        if (!ch.usable()) {
            ch.stick = 0.0;
            return;
        }
        ch.stick = Math.clamp(stickFor(ch, index, wantedRate, rate, speed), -1.0, 1.0);
    }

    /** The stick for an angular acceleration that takes the rate to the one wanted (and holds it against damping). */
    private double stickFor(Channel ch, int index, double wantedRate, double rate, double speed) {
        // What the controls must add: the change wanted in the rate, plus what the air's damping takes off it now.
        double accel = innerGain(index) * (wantedRate - rate) + ch.damping * rate;
        double authority = authority(ch, accel >= 0.0, speed);
        return authority < 1.0E-6 ? 0.0 : accel / authority;
    }

    /** The rate loop's gain (1/s): as fast as the channel's controls can follow, at most 3. */
    private double innerGain(int index) {
        return Math.clamp(0.8 / follow[index], 0.4, 3.0);
    }

    /** Angular acceleration at full stick one way, now, as flying has shown it. */
    private double authority(Channel ch, boolean positive, double speed) {
        double sum = 0.0;
        for (Member m : positive ? ch.plus : ch.minus) {
            sum += m.full * scale(m.control, speed);
        }
        return Math.max(0.05, ch.gain) * sum;
    }

    /** How much stronger than learned a control is at this speed: with its square through the air. */
    static double scale(Control c, double speed) {
        if (c.learnedSpeed == 0.0) {
            return 1.0;
        }
        double ratio = Math.max(0.0, speed) / Math.abs(c.learnedSpeed);
        return c.aero ? Math.clamp(ratio * ratio, 0.02, 6.0) : Math.clamp(ratio, 0.05, 2.0);
    }

    /** Sets the channel's controls from its stick. */
    private void mix(Channel ch, double speed, double dt) {
        if (!ch.usable()) {
            return;
        }
        double s = ch.stick;
        java.util.Set<Control> done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        // Swivels that stay put: where the whole channel's are wanted, from where they are now.
        double wantedPlace = 0.0;
        double place = 0.0;
        double placeFull = 0.0;
        for (Member m : ch.plus) {
            if (m.control.integrates && !m.shaft) {
                place += m.control.position;
                placeFull = Math.max(placeFull, m.control.range * SWIVEL_FULL);
            }
        }
        for (Member m : ch.minus) {
            if (m.control.integrates && !m.shaft) {
                place -= m.control.position;
                placeFull = Math.max(placeFull, m.control.range * SWIVEL_FULL);
            }
        }
        wantedPlace = s * placeFull;
        // A key moves a swivel a whole tick's worth or not at all: pressed whenever it's at least a quarter of a tick's move (so on average it sits where it's wanted)
        // from where it's wanted (spreading a small move over many ticks only makes it late).
        double gap = wantedPlace - place;
        double move = placeFull <= 0.0 || Math.abs(gap) < 0.25 * dt ? 0.0 : Math.signum(gap);
        for (Member m : ch.plus) {
            set(m, s, move, done);
        }
        for (Member m : ch.minus) {
            set(m, -s, -move, done);
        }
    }

    private void set(Member m, double side, double move, java.util.Set<Control> done) {
        Control c = m.control;
        if (!done.add(c)) {
            return;
        }
        if (m.shaft) {
            double sign = signs.getOrDefault(c, 1.0);
            if (c.integrates) {
                double placeFull = c.range * SWIVEL_FULL;
                double wanted = (side * sign) * placeFull;
                c.value = Math.clamp((wanted - c.position) / SWIVEL_TIME, -1.0, 1.0);
            } else {
                c.value = Math.clamp(side * sign, -1.0, 1.0);
            }
            return;
        }
        c.value = c.integrates ? Math.max(0.0, move) : Math.max(0.0, side);
    }

    /**
     * What flying shows of a channel: its angular acceleration (from its rate, filtered) against what the controls
     * were set to, scaled as learned; fitted as gain x that - damping x rate.
     */
    /** While something else is also turning it (the flight assist), what it sees isn't the controls' doing. */
    void freeze(boolean frozen) {
        this.frozen = frozen;
    }

    private boolean frozen;

    private void learn(Channel ch, double rate, double speed, double dt) {
        if (frozen) {
            ch.lastRate = rate;
            ch.filteredU = 0.0;
            ch.filteredAccel = 0.0;
            return;
        }
        if (Double.isNaN(ch.lastRate)) {
            ch.lastRate = rate;
            return;
        }
        double accel = (rate - ch.lastRate) / dt;
        ch.lastRate = rate;
        // Not from a knock (something hit), nor tumbling: what's learned is what the controls do in normal flight.
        if (Math.abs(accel) > KNOCK || upright < LEARN_UPRIGHT) {
            ch.filteredU = 0.0;
            ch.filteredAccel = 0.0;
            return;
        }
        double u = 0.0;
        for (Member m : ch.plus) {
            double sign = m.shaft ? signs.getOrDefault(m.control, 1.0) : 1.0;
            u += m.full * scale(m.control, speed) * setting(m, true) * sign;
        }
        for (Member m : ch.minus) {
            if (!m.shaft) { // a shaft is on both sides: counted once, with its sign, above
                u -= m.full * scale(m.control, speed) * setting(m, false);
            }
        }
        double blend = Math.min(1.0, dt / ACCEL_FILTER);
        ch.filteredAccel += (accel - ch.filteredAccel) * blend;
        ch.filteredU += (u - ch.filteredU) * blend;
        double full = Math.max(authority(ch, true, speed), authority(ch, false, speed)) / Math.max(0.05, ch.gain);
        // Only while the controls are doing something: otherwise there's nothing to tell gain from damping with.
        if (full <= 1.0E-6 || Math.abs(ch.filteredU) < 0.08 * full && Math.abs(rate) < 0.05) {
            return;
        }
        double x0 = ch.filteredU;
        double x1 = -rate;
        double y = ch.filteredAccel;
        double px0 = ch.p00 * x0 + ch.p01 * x1;
        double px1 = ch.p01 * x0 + ch.p11 * x1;
        double denom = FORGET + x0 * px0 + x1 * px1;
        double k0 = px0 / denom;
        double k1 = px1 / denom;
        double error = y - (ch.gain * x0 + ch.damping * x1);
        ch.gain = Math.clamp(ch.gain + k0 * error, 0.2, 5.0);
        ch.damping = Math.clamp(ch.damping + k1 * error, 0.0, 6.0);
        double n00 = (ch.p00 - k0 * px0) / FORGET;
        double n01 = (ch.p01 - k0 * px1) / FORGET;
        double n11 = (ch.p11 - k1 * px1) / FORGET;
        ch.p00 = Math.min(n00, 100.0);
        ch.p01 = n01;
        ch.p11 = Math.min(n11, 100.0);
        ch.samples++;
    }

    /** How far a member's control is working its side now (0-1). */
    private static double setting(Member m, boolean plusSide) {
        Control c = m.control;
        if (m.shaft) {
            double v = c.integrates ? c.position / Math.max(1.0E-6, c.range * SWIVEL_FULL) : c.actual;
            return v;
        }
        if (c.integrates) {
            return c.position / Math.max(1.0E-6, c.range * SWIVEL_FULL);
        }
        return Math.clamp(c.actual, 0.0, 1.0);
    }

    /** For {@code /shipai} and the black box. */
    String describe() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            Channel ch = channels[i];
            if (!ch.usable()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(" | ");
            }
            out.append(String.format(Locale.ROOT, "%s stick %+.2f trim %+.2f gain %.2f damp %.2f (%d)", NAMES[i], ch.stick,
                    ch.trim, ch.gain, ch.damping, ch.samples));
        }
        return out.isEmpty() ? "no channels" : out.toString();
    }
}
