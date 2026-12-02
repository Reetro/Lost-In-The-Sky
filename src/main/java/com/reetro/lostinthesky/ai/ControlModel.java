package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Works out what each control does while the vehicle is being driven, with no separate learning phase: every tick it
 * fits how the vehicle's motion changed to what the controls were at, by recursive least squares, forgetting slowly so
 * it keeps up when the vehicle changes (cargo, a lost engine). It knows nothing about what the controls are.
 *
 * <p>Per axis of {@link Motion}, acceleration = a constant (gravity and the like) + drag x speed on that axis + for each
 * control: its value through a quick lag, for redstone also through a slow lag (it may be filling a balloon), and its
 * quick value x the forward speed (a rudder or steering, which only works on the move). What it finds is written to
 * each {@link Control}. Plain Java, so it can be simulated standalone.
 */
final class ControlModel {
    static final double FAST = 0.3;
    static final double SLOW = 3.0;
    /** Per tick: what happened 25 s ago counts a third as much. */
    private static final double FORGET = 0.998;
    /** How unsure it starts. */
    private static final double UNSURE = 50.0;
    /** How unsure it is of what was saved. */
    private static final double LOADED = 0.5;
    /** Sure enough of a control to use it. */
    private static final double SURE = 1.0;
    /** And of how it works on the move. */
    private static final double SURE_MOVING = 0.1;
    /** Measurements this far off what's expected are a bump or a collision, not the controls: count them less. */
    private static final double SURPRISE = 8.0;
    /** Up and down says nothing about the controls while it's held up by something (the ground): not moving up or down. */
    private static final double STILL = 0.05;
    private static final int SHARED = 2;
    /** Sure enough of what pulls it down (gravity) to tell hovering from sitting on the ground. */
    private static final double SURE_GRAVITY = 2.0;
    private boolean held;
    /** How far off its guesses are on each axis (squared): the noise an effect has to stand out from. */
    private final double[] noise = {1.0, 1.0, 1.0, 1.0};
    /** How many times the noise's spread an effect has to be to count. */
    private static final double SIGNIFICANT = 3.0;

    /** Held up by something, as far as it can tell: on the ground. */
    boolean held() {
        return held;
    }

    private List<Control> controls = List.of();
    /** Where each control's numbers start: quick, then slow if it's redstone, then on the move. */
    private int[] start = new int[0];
    private final double[][] theta = new double[Motion.AXES][];
    private final double[][][] p = new double[Motion.AXES][][];
    private double[] lastWorld;
    private double lastUp;
    private double forwardX = 1.0;
    private double forwardZ;

    /**
     * Which way speed is measured, for what works only on the move: the controller's front, which never changes. (The
     * pilot's idea of forward can flip while it's still finding out, which would turn what was learned backwards.)
     */
    void setForward(double x, double z) {
        forwardX = x;
        forwardZ = z;
    }

    private static boolean slowToo(Control c) {
        return c.min >= 0.0;
    }

    /** Starts over with these controls, from what they already know (saved, or nothing). */
    private void rebuild(List<Control> now) {
        controls = new ArrayList<>(now);
        start = new int[now.size()];
        int size = SHARED;
        for (int i = 0; i < now.size(); i++) {
            start[i] = size;
            size += slowToo(now.get(i)) ? 3 : 2;
        }
        for (int a = 0; a < Motion.AXES; a++) {
            theta[a] = new double[size];
            p[a] = new double[size][size];
            p[a][0][0] = UNSURE;
            p[a][1][1] = 1.0;
            for (int i = 0; i < now.size(); i++) {
                Control c = now.get(i);
                int at = start[i];
                boolean slow = slowToo(c) && c.lag > 1.0;
                theta[a][at + (slow ? 1 : 0)] = c.effect[a];
                double sure = c.learned ? LOADED : UNSURE;
                p[a][at][at] = sure;
                if (slowToo(c)) {
                    p[a][at + 1][at + 1] = sure;
                }
                int moving = at + (slowToo(c) ? 2 : 1);
                theta[a][moving] = c.speedEffect[a];
                p[a][moving][moving] = c.knowsMoving ? LOADED * 0.1 : UNSURE * 0.1;
            }
        }
        lastWorld = null;
        mean = new double[now.size()];
        spread = new double[now.size()];
        for (int i = 0; i < now.size(); i++) {
            mean[i] = now.get(i).value;
        }
    }

    /** How each control's value has moved about lately. One held steady says nothing about itself. */
    private double sinceGround = 1.0E9;
    private boolean lastOnGround;
    private double[] mean = new double[0];
    private double[] spread = new double[0];
    private static final double RECENT = 4.0;
    private static final double VARIED = 0.06;

    /** Call every tick, before the controls are set again, with how the vehicle is moving now. */
    void update(Motion motion, List<Control> now, double dt) {
        if (theta[0] == null || !now.equals(controls)) {
            rebuild(now);
        }
        // In the world's frame: the vehicle's own frame turns with it, which would look like a push.
        double worldX = motion.speed[0] * motion.cos - motion.speed[2] * motion.sin;
        double worldZ = motion.speed[0] * motion.sin + motion.speed[2] * motion.cos;
        if (lastWorld != null) {
            double ax = (worldX - lastWorld[0]) / dt;
            double az = (worldZ - lastWorld[2]) / dt;
            double[] measured = {motion.localX(ax, az), (motion.speed[1] - lastWorld[1]) / dt, motion.localZ(ax, az),
                    (motion.speed[3] - lastWorld[3]) / dt};
            double forward = motion.speed[0] * forwardX + motion.speed[2] * forwardZ;
            double[] x = new double[theta[0].length];
            x[0] = 1.0;
            for (int i = 0; i < controls.size(); i++) {
                Control c = controls.get(i);
                int at = start[i];
                x[at] = c.quick;
                if (slowToo(c)) {
                    x[at + 1] = c.slowly;
                    x[at + 2] = c.quick * forward;
                } else {
                    x[at + 1] = c.quick * forward;
                }
            }
            // A control that's been held steady can't be told from the vehicle's own weight and drag: what it does is
            // kept as it was, not fitted, until it moves again.
            boolean[] frozen = new boolean[controls.size()];
            for (int i = 0; i < controls.size(); i++) {
                frozen[i] = Math.sqrt(spread[i]) < VARIED;
            }
            double[] speedBefore = {motion.localX(lastWorld[0], lastWorld[2]), lastWorld[1], motion.localZ(lastWorld[0], lastWorld[2]), lastWorld[3]};
            // Held up by the ground: not moving up or down although it should be falling, or while it doesn't know yet
            // whether it should (hovering is the same, but then it knows it shouldn't).
            x[1] = speedBefore[Motion.UP];
            double expected = 0.0;
            for (int i = 0; i < x.length; i++) {
                expected += theta[Motion.UP][i] * x[i];
            }
            held = motion.onGround || lastOnGround;
            // Something that flies, on the ground or just off it: the ground grips it and lets go, which is nothing
            // like how it moves in the air. Nothing is learned meanwhile. (A car is always on the ground, and learns there.)
            boolean flies = false;
            for (Control c : controls) {
                flies |= c.knowsUp && Math.abs(c.effect[Motion.UP]) > 0.3;
            }
            sinceGround = held ? 0.0 : sinceGround + dt;
            boolean skipAll = flies && sinceGround < 1.0;
            for (int a = 0; a < Motion.AXES; a++) {
                if (a == Motion.UP && held || skipAll) {
                    continue;
                }
                // Turning is taken with the resistance it brings, as the pilot expects: separating that out makes
                // steering look much stronger than it ends up being, and the pilot steer too little.
                x[1] = a == Motion.YAW ? 0.0 : speedBefore[a];
                double[] xs = x.clone();
                double y = measured[a];
                // What only works on the move (rudders, steering, brakes) acts along the ground and turns it; up and
                // down it would only pick up noise.
                if (a == Motion.UP) {
                    for (int i = 0; i < controls.size(); i++) {
                        xs[start[i] + (slowToo(controls.get(i)) ? 2 : 1)] = 0.0;
                    }
                }
                for (int i = 0; i < controls.size(); i++) {
                    if (frozen[i]) {
                        int end = start[i] + (slowToo(controls.get(i)) ? 3 : 2);
                        for (int k = start[i]; k < end; k++) {
                            y -= theta[a][k] * xs[k];
                            xs[k] = 0.0;
                        }
                    }
                }
                fit(a, xs, y);
            }
        }
        double blend = Math.min(1.0, dt / RECENT);
        for (int i = 0; i < controls.size(); i++) {
            double off = controls.get(i).value - mean[i];
            mean[i] += off * blend;
            spread[i] += (off * off - spread[i]) * blend;
        }
        // What the controls were at for the motion just measured; they're set again after this.
        for (Control c : controls) {
            c.quick += (c.value - c.quick) * Math.min(1.0, dt / FAST);
            c.slowly += (c.value - c.slowly) * Math.min(1.0, dt / SLOW);
        }
        lastWorld = new double[]{worldX, motion.speed[1], worldZ, motion.speed[3]};
        lastUp = motion.speed[1];
        lastOnGround = motion.onGround;
        write();
    }

    private void fit(int axis, double[] x, double y) {
        double[] t = theta[axis];
        double[][] pa = p[axis];
        int n = x.length;
        double[] px = new double[n];
        double xpx = 0.0;
        for (int i = 0; i < n; i++) {
            double sum = 0.0;
            for (int j = 0; j < n; j++) {
                sum += pa[i][j] * x[j];
            }
            px[i] = sum;
            xpx += x[i] * sum;
        }
        double guess = 0.0;
        for (int i = 0; i < n; i++) {
            guess += t[i] * x[i];
        }
        double error = y - guess;
        noise[axis] += (Math.min(error * error, SURPRISE * SURPRISE) - noise[axis]) * 0.01;
        // A knock (landing, a collision, a cannon) shouldn't be taken for what the controls do.
        double weight = Math.abs(error) > SURPRISE ? SURPRISE / Math.abs(error) : 1.0;
        double denominator = FORGET / weight + xpx;
        for (int i = 0; i < n; i++) {
            t[i] += px[i] / denominator * error;
        }
        // Forget only while it's still fairly sure of things: forgetting what nothing tells it about would make it
        // wildly unsure.
        double trace = 0.0;
        for (int i = 0; i < n; i++) {
            trace += pa[i][i];
        }
        double forget = trace > UNSURE ? 1.0 : FORGET;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                pa[i][j] = (pa[i][j] - px[i] * px[j] / denominator) / forget;
            }
        }
    }

    /** What's found so far, into each control. */
    private void write() {
        for (int i = 0; i < controls.size(); i++) {
            Control c = controls.get(i);
            int at = start[i];
            boolean two = slowToo(c);
            int moving = at + (two ? 2 : 1);
            double quick = 0.0;
            double slow = 0.0;
            for (int a = 0; a < Motion.AXES; a++) {
                // Only what stands out from the noise: a vehicle shaking on the ground isn't the control turning it.
                double total = theta[a][at] + (two ? theta[a][at + 1] : 0.0);
                c.effect[a] = significant(total, unsureOf(a, at, two), a) ? total : 0.0;
                c.speedEffect[a] = significant(theta[a][moving], p[a][moving][moving], a) ? theta[a][moving] : 0.0;
                quick += Math.abs(theta[a][at]);
                slow += two ? Math.abs(theta[a][at + 1]) : 0.0;
            }
            c.lag = two ? (quick * FAST + slow * SLOW) / Math.max(1.0E-9, quick + slow) : FAST;
            // Known once its likely error is small next to it (or small at all), sideways and turning alike.
            boolean known = true;
            for (int a : new int[]{0, 2, Motion.YAW}) {
                known &= known(a, theta[a][at] + (two ? theta[a][at + 1] : 0.0), unsureOf(a, at, two));
            }
            c.knowsMoving = c.learned && known(0, theta[0][moving], p[0][moving][moving])
                    && known(Motion.YAW, theta[Motion.YAW][moving], p[Motion.YAW][moving][moving]);
            // Once known it stays known, unless it becomes a good deal less sure: flickering would have the pilot keep
            // dropping it.
            double up = theta[Motion.UP][at] + (two ? theta[Motion.UP][at + 1] : 0.0);
            double unsureUp = unsureOf(Motion.UP, at, two);
            c.knowsUp = c.knowsUp ? known(Motion.UP, up, unsureUp / 4.0) : known(Motion.UP, up, unsureUp);
            // Known to lift it is enough to use it: what holds it up matters most, and the rest follows.
            if (known || c.knowsUp && Math.abs(c.effect[Motion.UP]) > 0.3) {
                c.learned = true;
            }
            if (c.knowsUp) {
                c.liftless = false;
            }
        }
    }

    /** Within this share of itself, or this much at all (acceleration), it's known well enough to use. */
    private static final double CLOSE = 0.25;
    private static final double SMALL = 0.3;

    private boolean known(int axis, double value, double unsure) {
        double error = Math.sqrt(Math.max(0.0, unsure) * noise[axis]);
        return error < Math.max(SMALL, CLOSE * Math.abs(value)) && unsure < UNSURE * 0.5;
    }

    private boolean significant(double value, double unsure, int axis) {
        return Math.abs(value) > SIGNIFICANT * Math.sqrt(Math.max(0.0, unsure) * noise[axis]);
    }

    /**
     * How unsure it is of a control's whole effect on an axis. For redstone that's the quick and the slow part added up:
     * each alone can be uncertain (they look much alike) while the two together are well known.
     */
    private double unsureOf(int axis, int at, boolean two) {
        double[][] pa = p[axis];
        return two ? pa[at][at] + pa[at + 1][at + 1] + 2.0 * pa[at][at + 1] : pa[at][at];
    }
}
