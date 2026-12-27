package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3dc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * A flight recorder for a vehicle learning its controls: one text file per learning, a line every tick with where it is,
 * how it's moving, what the learner is doing and every control's value, and a marked block whenever it comes down on the
 * ground after being in the air, saying exactly what it was doing then. Files go in
 * {@code <game folder>/lost_in_the_sky/blackbox/}. Written in chunks, so nothing stays open between ticks.
 */
final class BlackBox {
    /** In the air at least this long (ticks) before touching the ground counts as coming down. */
    private static final int AIRBORNE_TICKS = 10;
    /** Lines are written out this often (ticks), and when the learning ends. */
    private static final int FLUSH_TICKS = 20;
    /** A crash: in the air this long (ticks) before touching down, or coming down faster than this (blocks/s). */
    private static final int CRASH_TICKS = 40;
    private static final double CRASH_SPEED = 5.0;
    /** ...and at least this far below the highest it got since it left the ground (blocks). */
    private static final double CRASH_DROP = 3.0;
    /** In the air only with its underside this far (blocks) over the ground under it; less is rolling over bumps. */
    private static final double AIR_CLEARANCE = 2.0;

    private final Path file;
    private final StringBuilder pending = new StringBuilder();
    private int ticks;
    private int airTicks;
    private double lastUp;
    private double peakY = Double.NEGATIVE_INFINITY;
    private boolean failed;

    private BlackBox(Path file) {
        this.file = file;
    }

    /** A new recording in {@code folder}; null if the folder can't be made. */
    @Nullable
    static BlackBox start(Path folder, String vehicle, List<String> names) {
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            LostInTheSky.LOGGER.warn("[Ship AI] black box: can't make {}: {}", folder, e.toString());
            return null;
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        BlackBox box = new BlackBox(folder.resolve(stamp + ".txt"));
        box.pending.append("Ship AI black box, ").append(vehicle).append(", started ").append(stamp).append('\n');
        box.pending.append("controls: ");
        for (int i = 0; i < names.size(); i++) {
            box.pending.append(i == 0 ? "" : ", ").append('c').append(i).append(" = ").append(names.get(i));
        }
        box.pending.append('\n');
        box.pending.append("columns: tick | step | testing | x y z (middle) | height above start | velocity x y z | forward | yaw/s | "
                + "tilt x z | ground, clearance under it | stress | controls value/sent | learner | forces (acceleration from everything but gravity: "
                + "along x, up, along z, yaw, tip x z)\n");
        LostInTheSky.LOGGER.info("[Ship AI] black box recording to {}", box.file.toAbsolutePath());
        return box;
    }

    /**
     * One tick. {@code values} and {@code sent} follow the order of the names given at the start. Returns what happened
     * if it crashed this tick (came down on the ground after {@link #CRASH_TICKS} in the air or faster than
     * {@link #CRASH_SPEED}), else null; a bounce on the runway is recorded but isn't a crash.
     */
    @Nullable
    String record(long gameTime, String step, String testing, Vector3dc at, double startY, Motion motion, Vector3dc velocity,
                double forward, boolean overstressed, List<Control> controls, String learner,
                  @Nullable double[] forces, double clearance) {
        ticks++;
        String crash = null;
        peakY = Math.max(peakY, at.y());
        pending.append(String.format(Locale.ROOT,
                "%d | %s | %s | %.2f %.2f %.2f | %+.2f | %+.2f %+.2f %+.2f | %+.2f | %+.3f | %+.3f %+.3f | %s %.1f | %s |",
                gameTime, step, testing, at.x(), at.y(), at.z(), at.y() - startY, velocity.x(), velocity.y(), velocity.z(),
                forward, motion.speed[Motion.YAW], motion.tiltX, motion.tiltZ, motion.onGround ? "GROUND" : "air", clearance,
                overstressed ? "OVER" : "ok"));
        for (int i = 0; i < controls.size(); i++) {
            Control c = controls.get(i);
            pending.append(String.format(Locale.ROOT, " c%d %.2f/%.2f", i, c.value, c.sent));
        }
        pending.append(" | ").append(learner);
        if (forces != null) {
            pending.append(String.format(Locale.ROOT, " | forces %+.2f %+.2f %+.2f yaw %+.3f tip %+.3f %+.3f",
                    forces[0], forces[1], forces[2], forces[3], forces[4], forces[5]));
        }
        pending.append('\n');
        if (!motion.onGround && clearance > AIR_CLEARANCE) {
            airTicks++;
        } else {
            if (airTicks >= AIRBORNE_TICKS) {
                StringBuilder held = new StringBuilder();
                for (int i = 0; i < controls.size(); i++) {
                    if (Math.abs(controls.get(i).sent) > 0.01 || Math.abs(controls.get(i).value) > 0.01) {
                        held.append(held.isEmpty() ? "" : ", ").append('c').append(i);
                    }
                }
                // A crash is a real fall: down a few blocks from the highest it got since leaving the ground, and
                // long in the air or coming down hard. Rolling along a runway, the ground check can say "air" for
                // seconds while it bounces within a block (it once called that a crash).
                boolean crashed = peakY - at.y() >= CRASH_DROP && (airTicks >= CRASH_TICKS || -lastUp > CRASH_SPEED);
                String impact = String.format(Locale.ROOT,
                        (crashed ? "CRASHED" : "touched down") + " at %.1f %.1f %.1f after %.1f s in the air, coming down at %.1f blocks/s (%.1f across), "
                                + "%.1f below its highest; doing: %s, testing %s; controls on: %s; learner: %s",
                        at.x(), at.y(), at.z(), airTicks / 20.0, -lastUp, Math.hypot(velocity.x(), velocity.z()), peakY - at.y(),
                        step, testing, held.isEmpty() ? "none" : held, learner);
                pending.append("*** ").append(impact).append(" ***\n");
                LostInTheSky.LOGGER.info("[Ship AI] black box: {} ({})", impact, file.getFileName());
                if (crashed) {
                    crash = impact;
                }
            }
            airTicks = 0;
            peakY = at.y(); // the highest is counted from leaving the ground
        }
        lastUp = velocity.y();
        if (ticks % FLUSH_TICKS == 0) {
            flush();
        }
        return crash;
    }

    /** A line of its own, for things that happen (learning paused, ended). */
    void note(long gameTime, String what) {
        pending.append(gameTime).append(" | NOTE | ").append(what).append('\n');
    }

    void flush() {
        if (pending.isEmpty() || failed) {
            pending.setLength(0);
            return;
        }
        try {
            Files.writeString(file, pending, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            failed = true;
            LostInTheSky.LOGGER.warn("[Ship AI] black box: can't write {}: {}", file, e.toString());
        }
        pending.setLength(0);
    }

    Path file() {
        return file;
    }
}
