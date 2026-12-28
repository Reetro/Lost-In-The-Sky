package com.reetro.lostinthesky.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * Flying on its lift to a goal that may move, the way autopilots split the job:
 *
 * <ul>
 * <li><b>Planning</b>: a route of straight legs to the goal, clear of the ground, islands and anything solid
 * ({@link PlaneRoute}), made before it needs it (on the take-off roll too, so it knows which way to turn once up) and
 * made again whenever the goal has moved, a check finds the rest of the route blocked (what wasn't loaded when it was
 * planned), or something turns up ahead.</li>
 * <li><b>Guidance</b>: L1 path following along the legs (the bank that brings it onto the leg a fixed distance ahead,
 * which flies curves and corners smoothly), aiming the last leg where a moving goal is going, and circling the goal once
 * there. Height: a climb angle toward the route's height, never under what's ahead plus {@link #CLEARANCE}, the nose
 * trimmed to get that climb.</li>
 * <li><b>Avoiding</b>: a fan of rays ahead; anything close in them turns it (or pulls it up) toward the clearest one at
 * once, and asks for a new route.</li>
 * <li><b>Protection</b>: never banked or nosed further than it can fly, never slow with the nose up, wings level low
 * over the ground just after take-off.</li>
 * </ul>
 *
 * <p>Plain Java: world axes (y up), radians, blocks/s.
 */
final class PlaneAutopilot {
    static final double G = 11.0;
    static final double MAX_BANK = 0.6;
    static final double CRUISE = 1.5;
    static final double CLEARANCE = 30.0;
    static final double LOOK_SECONDS = 6.0;
    static final double LOOK_MIN = 48.0;
    static final double LOOK_MAX = 192.0;
    /** L1: period and damping (as ArduPilot's defaults); the look-ahead distance is period x damping x speed / pi. */
    private static final double L1_PERIOD = 12.0;
    private static final double L1_DAMPING = 0.75;
    private static final double CLIMB_PER_BLOCK = 0.012;
    private static final double MAX_CLIMB = 0.3;
    private static final double MAX_DIVE = 0.25;
    private static final double MAX_NOSE_UP = 0.4;
    private static final double MAX_NOSE_DOWN = 0.3;
    /** Flight path error to nose (rad/rad) and to trim (per second). */
    private static final double PATH_GAIN = 0.6;
    private static final double TRIM_RATE = 0.3;
    /** The goal counts as gone (stop circling) once this many circles away. */
    private static final double GONE = 2.5;
    /** Replanning: the goal moved this far (blocks, or this share of the way), the route checked this often (s). */
    private static final double MOVED = 48.0;
    private static final double MOVED_SHARE = 0.15;
    private static final double RECHECK = 3.0;
    /** Planning time per tick (ns). */
    private static final long PLAN_SLICE = 2_000_000L;
    /** Rays ahead: as far as this many seconds of travel, at least / at most (blocks). */
    private static final double RAY_SECONDS = 6.0;
    private static final double RAY_MIN = 64.0;
    private static final double RAY_MAX = 320.0;
    /** Low over the ground after take-off: under this clearance, wings nearly level. */
    private static final double LOW = 20.0;

    record Command(double bank, double noseUp, double throttle, double turnRate, double height, boolean circling, String why) {
    }

    interface Terrain {
        double highestAhead(double x, double y, double z, double dx, double dz, double length, double reach);
    }

    /** How far a ray from its middle gets before it hits something (blocks), or infinity. */
    interface Probe {
        double clear(double x, double y, double z, double dx, double dy, double dz, double length);
    }

    /** Starts a route search from one point to another. */
    interface Planner {
        /** @param margin how far round anything solid to keep (blocks), beyond its own size */
        PlaneRoute plan(Vector3d from, Vector3d to, double margin);
    }

    /**
     * How far round anything solid a route keeps: a plane follows its route only as tightly as it can turn, and it
     * can't slow down to turn tighter, so half its turning circle at the speed it's going.
     */
    static double margin(double speed, double lateral) {
        double radius = speed * speed / (lateral * 0.8);
        return Math.clamp(radius * 0.5, 16.0, 160.0);
    }

    private double trim;
    /** How hard it can pull sideways (blocks/s²): what its lift gives with the flight assist, else a 0.6 rad bank. */
    private double lateral = Double.NaN;

    /** How hard it can turn now (sideways acceleration, blocks/s²); NaN: as a plane banked 0.6 rad can. */
    void setLateral(double lateral) {
        this.lateral = lateral;
    }

    private double lateral() {
        return Double.isNaN(lateral) || lateral <= 0.0 ? G * Math.tan(MAX_BANK) : Math.max(lateral, 0.5);
    }
    private double circleSide;
    private boolean circling;
    private double heldHeight = Double.NEGATIVE_INFINITY;
    private double heldFor;
    private static final double HOLD_SEEN = 10.0;
    private static final double LET_DOWN = 3.0;

    @Nullable
    private List<Vector3d> route;
    private int leg;
    @Nullable
    private PlaneRoute planning;
    @Nullable
    private Vector3d plannedFor;
    private double sinceCheck;
    private boolean replan;
    private String routeNote = "no route";
    @Nullable
    private Vector3d lastGoal;
    private final Vector3d goalVelocity = new Vector3d();
    private double avoidTime;
    /** The turn it has to make before the route a search is making starts. */
    private List<Vector3d> arc = List.of();
    /** Heading away from the goal by more than this (rad), the route starts with the turn (at most half a circle). */
    private static final double ARC_FROM = 2.0;
    private double circleCheck;
    private double circleFloor = Double.NaN;
    private double avoidTurn;
    private double avoidClimb;

    void reset() {
        trim = 0.0;
        circleSide = 0.0;
        circling = false;
        heldHeight = Double.NEGATIVE_INFINITY;
        heldFor = 0.0;
        route = null;
        planning = null;
        plannedFor = null;
        lastGoal = null;
        goalVelocity.zero();
        avoidTime = 0.0;
        routeNote = "no route";
    }

    boolean circling() {
        return circling;
    }

    /** The route it's flying, from the leg it's on (for drawing and {@code /shipai}); empty if none. */
    List<Vector3d> route() {
        if (route == null) {
            return List.of();
        }
        return route.subList(Math.min(leg, route.size() - 1), route.size());
    }

    String routeNote() {
        return routeNote;
    }

    /**
     * On the ground, before it flies: plans from a point ahead of it, up at a safe height, so the route is there (and
     * which way to turn known) the moment it's up.
     */
    void prepare(Vector3d at, Vector3d forward, double gx, double gy, double gz, double minSpeed, Planner planner) {
        Vector3d goal = new Vector3d(gx, gy, gz);
        if (planning == null && (route == null || plannedFor == null || plannedFor.distance(goal) > MOVED)) {
            Vector3d up = new Vector3d(at).add(forward.x * 80.0, CLEARANCE, forward.z * 80.0);
            double cruise = Math.max(minSpeed, 1.0) * CRUISE;
            arc = turnArc(planner, up, Math.atan2(forward.z, forward.x), cruise, goal, lateral());
            Vector3d from = arc.isEmpty() ? up : arc.get(arc.size() - 1);
            planning = planner.plan(from, goal, margin(cruise, lateral()));
            plannedFor = goal;
        }
        if (planning != null && planning.advance(PLAN_SLICE)) {
            take(planning, at);
        }
    }

    Command update(double x, double y, double z, double vx, double vy, double vz, double gx, double gy, double gz,
                   double range, double minSpeed, double clearance, @Nullable Terrain terrain, @Nullable Probe probe,
                   @Nullable Planner planner, double dt) {
        double speed = Math.max(1.0, Math.hypot(vx, vz));
        double cruise = minSpeed * CRUISE;
        double course = Math.atan2(vz, vx);
        Vector3d at = new Vector3d(x, y, z);

        // Where the goal is going: aimed at where it will be by the time it's reached (at most 10 s ahead).
        Vector3d goal = new Vector3d(gx, gy, gz);
        if (lastGoal != null) {
            Vector3d moved = new Vector3d(goal).sub(lastGoal).div(dt);
            if (moved.length() > 80.0) {
                moved.zero(); // jumped (a new goal), not moving
                goalVelocity.zero();
            }
            goalVelocity.lerp(moved, Math.min(1.0, dt / 1.5));
        }
        lastGoal = new Vector3d(goal);
        double distance = Math.hypot(gx - x, gz - z);
        double lead = Math.min(10.0, distance / Math.max(speed, 1.0));
        Vector3d aim = new Vector3d(goal).fma(lead, goalVelocity);

        // The route: made again when the goal moved, when a check finds it blocked, or when something turned up.
        if (planner != null) {
            sinceCheck += dt;
            double moved = plannedFor == null ? Double.POSITIVE_INFINITY : plannedFor.distance(aim);
            // Circling it, the circle follows the goal by itself: a route is only wanted to get there.
            if (planning == null && !circling && (route == null || replan || moved > Math.max(MOVED, distance * MOVED_SHARE))) {
                // From where it'll be once it has turned toward the goal: it can't turn on the spot.
                Vector3d ahead = new Vector3d(at).fma(1.0, new Vector3d(vx, 0.0, vz));
                arc = turnArc(planner, ahead, course, speed, aim, lateral());
                Vector3d from = arc.isEmpty() ? ahead : arc.get(arc.size() - 1);
                planning = planner.plan(from, new Vector3d(aim), margin(speed, lateral()));
                plannedFor = new Vector3d(aim);
                replan = false;
            }
            if (planning != null && planning.advance(PLAN_SLICE)) {
                take(planning, at);
                // Planned from where it was a while ago and now far off it: from where it is.
                if (route != null && offRoute(at) > 2.0 * L1_PERIOD * L1_DAMPING * speed / Math.PI) {
                    replan = true;
                    routeNote += ", far off it now: planning again";
                }
            }
            if (planning == null && route != null && !circling && sinceCheck > RECHECK) {
                sinceCheck = 0.0;
                PlaneRoute check = planner.plan(at, new Vector3d(aim), margin(speed, lateral()));
                for (int i = leg; i < route.size(); i++) {
                    Vector3d a = i == leg ? at : route.get(i - 1);
                    if (!check.lineClear(a, route.get(i))) {
                        replan = true;
                        routeNote = "route blocked further on: planning again";
                        break;
                    }
                }
            }
        }

        // Circling once there; straight on (along the route) until then.
        // The tightest circle it can fly at the speed it's going (it can't slow down to turn tighter).
        double circleSpeed = Math.max(cruise, speed);
        double tightest = circleSpeed * circleSpeed / lateral();
        double circle = Math.max(range, 1.15 * tightest);
        double aimDistance = Math.hypot(aim.x - x, aim.z - z);
        if (circling && aimDistance > circle * GONE) {
            circling = false;
        }
        if (!circling && aimDistance <= Math.max(range, tightest * 0.5)) {
            circleFloor = Double.NaN;
            circleShift.zero();
            double cross = vx * (aim.z - z) - vz * (aim.x - x);
            circleSide = cross >= 0.0 ? 1.0 : -1.0;
            circling = true;
        }
        double maxTurn = lateral() / speed;
        double turnRate;
        double legHeight;
        String why;
        if (circling) {
            // Round a centre near the goal, chosen so the circle needs the least climbing over what's under it
            // (a goal beside an island would put the island in a circle round the goal itself).
            circleCheck -= dt;
            if (terrain != null && (circleCheck <= 0.0 || Double.isNaN(circleFloor))) {
                circleCheck = 2.0;
                chooseCircle(terrain, aim, circle, y);
            }
            double cx = aim.x + circleShift.x;
            double cz = aim.z + circleShift.z;
            double centreDistance = Math.hypot(cx - x, cz - z);
            double toCentre = Math.atan2(cz - z, cx - x);
            double tangent = toCentre - circleSide * Math.PI / 2.0;
            double off = Math.clamp((centreDistance - circle) / circle, -1.0, 1.0);
            double wanted = tangent + circleSide * off * (Math.PI / 3.0);
            turnRate = Math.clamp(0.8 * wrap(wanted - course), -maxTurn, maxTurn);
            legHeight = Double.isNaN(circleFloor) ? aim.y : Math.max(aim.y, circleFloor + CLEARANCE);
            why = "circling the goal";
        } else {
            // L1 along the leg it's on; the last leg ends where the goal is going.
            // The legs left, the last ending where the goal is going.
            List<Vector3d> legs = new ArrayList<>();
            if (route != null && route.size() >= 2) {
                advanceLeg(at);
                for (int i = leg - 1; i < route.size(); i++) {
                    legs.add(i == route.size() - 1 ? aim : route.get(i));
                }
            } else {
                legs.add(at);
                legs.add(aim);
            }
            Vector3d a = legs.get(0);
            Vector3d b = legs.get(1);
            double l1 = L1_PERIOD * L1_DAMPING * speed / Math.PI;
            Vector3d point = l1Point(at, legs, l1);
            double dx = point.x - x;
            double dz = point.z - z;
            double sinEta = (vx * dz - vz * dx) / (speed * Math.max(1.0, Math.hypot(dx, dz)));
            double cosEta = (vx * dx + vz * dz) / (speed * Math.max(1.0, Math.hypot(dx, dz)));
            // Behind it: as hard round as it may.
            double sideways = cosEta < 0.0 ? Math.signum(sinEta == 0.0 ? 1.0 : sinEta) * lateral()
                    : 2.0 * speed * speed / l1 * sinEta;
            turnRate = Math.clamp(sideways / speed, -maxTurn, maxTurn);
            double t = segmentFraction(at, a, b);
            legHeight = a.y + (b.y - a.y) * t;
            why = route == null ? "to the goal (no route yet)"
                    : String.format(Locale.ROOT, "leg %d of %d", leg, route.size() - 1);
        }

        // The height to hold: the route's, but never under what's ahead (and was a moment ago) plus the clearance.
        heldFor += dt;
        if (heldFor > HOLD_SEEN) {
            heldHeight -= LET_DOWN * dt;
        }
        double height = Math.max(legHeight, heldHeight);
        if (terrain != null) {
            double look = Math.clamp(speed * LOOK_SECONDS, LOOK_MIN, LOOK_MAX);
            double ahead = terrain.highestAhead(x, y, z, Math.cos(course), Math.sin(course), look, CLEARANCE * 2.0);
            if (Math.abs(turnRate) > 0.02) {
                double into = course + Math.signum(turnRate) * Math.min(1.2, Math.abs(turnRate) * LOOK_SECONDS * 0.5);
                double side = terrain.highestAhead(x, y, z, Math.cos(into), Math.sin(into), look * 0.7, CLEARANCE * 2.0);
                if (!Double.isNaN(side)) {
                    ahead = Double.isNaN(ahead) ? side : Math.max(ahead, side);
                }
            }
            if (!Double.isNaN(ahead)) {
                if (ahead + CLEARANCE >= heldHeight) {
                    heldHeight = ahead + CLEARANCE;
                    heldFor = 0.0;
                }
                if (ahead + CLEARANCE > height + 1.0) {
                    why += ", over what's ahead";
                }
                height = Math.max(height, ahead + CLEARANCE);
            }
        }

        // Avoiding: the rays ahead see something close: toward the clearest way, now, and a new route.
        double climbOverride = Double.NaN;
        if (probe != null) {
            avoidTime -= dt;
            double reach = Math.clamp(speed * RAY_SECONDS, RAY_MIN, RAY_MAX);
            double dirY = Math.atan2(vy, speed);
            double straight = ray(probe, x, y, z, course, dirY, reach);
            // The way it's already turning to: if that's clear, the route has it in hand unless the hit is close.
            double turningTo = course + Math.clamp(turnRate * 2.0, -1.2, 1.2);
            boolean routeClear = straight >= reach || Math.abs(turnRate) > 0.02
                    && ray(probe, x, y, z, turningTo, dirY, reach) >= reach && straight > reach * 0.5;
            // Turning, its way curves: along the arc it's on too (chords to where it'll be in 1.5, 3 and 4.5 s), so what
            // comes in from the inside of a turn is seen in time.
            if (routeClear && Math.abs(turnRate) > 0.02) {
                for (double t = 1.5; t <= 4.5 + 1.0E-9; t += 1.5) {
                    double heading = course + turnRate * t;
                    double r = speed / Math.abs(turnRate);
                    double side = Math.signum(turnRate);
                    double cx = x - side * Math.sin(course) * r;
                    double cz = z + side * Math.cos(course) * r;
                    double ex = cx + side * Math.sin(heading) * r;
                    double ez = cz - side * Math.cos(heading) * r;
                    double dx = ex - x;
                    double dz = ez - z;
                    double length = Math.hypot(dx, dz);
                    if (length < 1.0) {
                        continue;
                    }
                    double pitch = Math.atan2(vy * t, length);
                    double got = probe.clear(x, y, z, dx / length * Math.cos(pitch), Math.sin(pitch), dz / length * Math.cos(pitch), length);
                    if (got < length) {
                        routeClear = false;
                        straight = Math.min(straight, got);
                        break;
                    }
                }
            }
            if (!routeClear) {
                double bestScore = Double.NEGATIVE_INFINITY;
                double bestTurn = 0.0;
                double bestClimb = 0.0;
                // Climbing out of it only if it can climb that steeply; else turning, the least it has to.
                double climbTo = Math.min(MAX_CLIMB, dirY + 0.15);
                for (double yaw : new double[] {0.0, -0.4, 0.4, -0.8, 0.8, -1.2, 1.2}) {
                    for (double pitch : new double[] {Math.max(0.0, dirY), climbTo}) {
                        double got = yaw == 0.0 && pitch == dirY ? straight : ray(probe, x, y, z, course + yaw, pitch, reach);
                        double up = pitch - dirY;
                        double score = Math.min(got, reach) - Math.abs(yaw) * 20.0 - up * 30.0;
                        if (score > bestScore) {
                            bestScore = score;
                            bestTurn = yaw;
                            bestClimb = up > 0.01 ? 1.0 : 0.0;
                        }
                    }
                }
                // Keep to the side it already took while that's no worse: changing sides every look runs it straight in.
                if (avoidTime > 0.0 && avoidTurn != 0.0 && Math.signum(bestTurn) != Math.signum(avoidTurn)) {
                    double kept = ray(probe, x, y, z, course + avoidTurn, Math.max(0.0, dirY), reach);
                    double other = ray(probe, x, y, z, course + bestTurn, Math.max(0.0, dirY), reach);
                    if (kept >= other * 0.7) {
                        bestTurn = avoidTurn;
                    }
                }
                avoidTime = 1.5;
                avoidTurn = bestTurn;
                avoidClimb = bestClimb;
                if (planning == null) {
                    replan = true;
                }
            }
            if (avoidTime > 0.0) {
                if (avoidTurn != 0.0) {
                    turnRate = Math.signum(avoidTurn) * maxTurn;
                }
                if (avoidClimb != 0.0) {
                    climbOverride = avoidClimb > 0.0 ? MAX_CLIMB : -MAX_DIVE * 0.5;
                }
                why += String.format(Locale.ROOT, ", avoiding something %.0f blocks ahead", straight);
            }
        }
        double bank = Math.atan(turnRate * speed / G);
        // Low over the ground just after take-off: climb wings nearly level first.
        if (clearance < LOW) {
            double limit = 0.1 + 0.5 * Math.max(0.0, clearance) / LOW * 0.5;
            bank = Math.clamp(bank, -limit, limit);
            turnRate = G * Math.tan(bank) / speed;
        }

        // Vertical: the climb angle for the height, the nose trimmed to get it; slow, nose down first.
        double toGo = Math.clamp(height - y, -60.0, 60.0);
        double climb = Math.clamp(toGo * CLIMB_PER_BLOCK, -MAX_DIVE, MAX_CLIMB);
        if (!Double.isNaN(climbOverride)) {
            climb = climbOverride;
        }
        double slow = (minSpeed * 1.15 - speed) / minSpeed;
        if (slow > 0.0) {
            climb = Math.min(climb, -slow * 0.6);
            why += ", slow: nose down for speed";
        } else if (speed < cruise && climb > 0.0) {
            climb *= Math.clamp((speed - minSpeed * 1.15) / Math.max(1.0, cruise - minSpeed * 1.15), 0.2, 1.0);
        }
        if (clearance < LOW && vy < 2.0) {
            climb = Math.max(climb, 0.12); // just off the ground: up first
        }
        double climbNow = Math.atan2(vy, speed);
        double error = climb - climbNow;
        trim = Math.clamp(trim + TRIM_RATE * error * dt, -0.2, 0.35);
        double nose = Math.clamp(trim + climb + PATH_GAIN * error, -MAX_NOSE_DOWN, MAX_NOSE_UP);
        // Banked, part of the lift goes sideways: a little more nose.
        nose = Math.clamp(nose + (1.0 / Math.cos(bank) - 1.0) * 0.3, -MAX_NOSE_DOWN, MAX_NOSE_UP);
        return new Command(bank, nose, 1.0, turnRate, height, circling, why);
    }

    /** Where its circle's centre is from the goal (horizontally). */
    private final Vector3d circleShift = new Vector3d();

    /**
     * Picks the circle's centre: the goal, or shifted up to one radius any of 8 ways, whichever has the least under it
     * (ties to the least shifted); sets {@link #circleFloor} to what's under that one.
     */
    private void chooseCircle(Terrain terrain, Vector3d aim, double radius, double y) {
        double bestFloor = Double.NaN;
        double bestScore = Double.POSITIVE_INFINITY;
        Vector3d best = new Vector3d();
        for (double shift : new double[] {0.0, 0.6, 1.0}) {
            for (int i = 0; i < (shift == 0.0 ? 1 : 8); i++) {
                double angle = Math.PI / 4.0 * i;
                Vector3d centre = new Vector3d(aim.x + Math.cos(angle) * radius * shift, aim.y, aim.z + Math.sin(angle) * radius * shift);
                double floor = circleFloor(terrain, centre, radius * 1.4, y);
                double need = Double.isNaN(floor) ? aim.y : Math.max(aim.y, floor + CLEARANCE);
                double score = need + shift * 15.0;
                if (score < bestScore) {
                    bestScore = score;
                    bestFloor = floor;
                    best.set(centre.x - aim.x, 0.0, centre.z - aim.z);
                }
            }
        }
        circleShift.set(best);
        circleFloor = bestFloor;
    }

    /** The highest solid thing under a circle round {@code centre} (and inside it), by chords; NaN if nothing's known. */
    private static double circleFloor(Terrain terrain, Vector3d centre, double radius, double y) {
        double top = Double.NaN;
        int points = 16;
        for (int i = 0; i < points; i++) {
            double a = 2.0 * Math.PI * i / points;
            double b = 2.0 * Math.PI * (i + 1) / points;
            double ax = centre.x + Math.cos(a) * radius;
            double az = centre.z + Math.sin(a) * radius;
            double dx = Math.cos(b) * radius - Math.cos(a) * radius;
            double dz = Math.sin(b) * radius - Math.sin(a) * radius;
            double length = Math.hypot(dx, dz);
            double h = terrain.highestAhead(ax, y, az, dx / length, dz / length, length, CLEARANCE * 3.0);
            // And across to the middle: the circle's inside is flown over too, at the speed it slips.
            double in = terrain.highestAhead(ax, y, az, -Math.cos(a), -Math.sin(a), radius, CLEARANCE * 3.0);
            for (double v : new double[] {h, in}) {
                if (!Double.isNaN(v)) {
                    top = Double.isNaN(top) ? v : Math.max(top, v);
                }
            }
        }
        return top;
    }

    /**
     * The turn toward {@code target} it can fly from {@code from} heading {@code course}: an arc at its turning circle
     * for its speed, every 15 degrees, until it points at the target (as Dubins paths begin). The side that's clear,
     * and of those the shorter; none if it already points nearly that way.
     */
    private static List<Vector3d> turnArc(Planner planner, Vector3d from, double course, double speed, Vector3d target, double lateral) {
        double radius = speed * speed / (lateral * 0.8);
        double toTarget = Math.atan2(target.z - from.z, target.x - from.x);
        if (Math.abs(wrap(toTarget - course)) < ARC_FROM) {
            return List.of(); // near enough its way: following the route turns it
        }
        PlaneRoute check = planner.plan(from, target, margin(speed, lateral) * 0.5);
        List<Vector3d> best = List.of();
        double bestTurn = Double.POSITIVE_INFINITY;
        for (double side : new double[] {1.0, -1.0}) {
            List<Vector3d> points = new ArrayList<>();
            double cx = from.x - side * Math.sin(course) * radius;
            double cz = from.z + side * Math.cos(course) * radius;
            if (Math.hypot(target.x - cx, target.z - cz) < radius * 1.1) {
                continue; // inside that side's circle: it would never point at it
            }
            double heading = course;
            Vector3d last = new Vector3d(from);
            boolean clear = true;
            double turned = 0.0;
            for (int step = 1; step <= 12; step++) {
                heading += side * Math.PI / 12.0;
                turned += Math.PI / 12.0;
                double angle = heading - side * Math.PI / 2.0;
                Vector3d p = new Vector3d(cx + Math.cos(angle) * radius, from.y, cz + Math.sin(angle) * radius);
                clear &= check.lineClear(last, p);
                points.add(p);
                last = p;
                double now = Math.atan2(target.z - p.z, target.x - p.x);
                if (Math.abs(wrap(now - heading)) < Math.PI / 12.0) {
                    break;
                }
            }
            double cost = turned + (clear ? 0.0 : 100.0);
            if (cost < bestTurn) {
                bestTurn = cost;
                best = points;
            }
        }
        return best;
    }

    private double ray(Probe probe, double x, double y, double z, double yaw, double pitch, double reach) {
        double c = Math.cos(pitch);
        return probe.clear(x, y, z, Math.cos(yaw) * c, Math.sin(pitch), Math.sin(yaw) * c, reach);
    }

    private void take(PlaneRoute search, Vector3d at) {
        List<Vector3d> found = search.route();
        planning = null;
        if (found == null || found.size() < 2) {
            // Kept: an old route (and the rays ahead) beat flying straight at the goal through whatever's in the way.
            routeNote = route == null ? "no route found: straight for the goal" : "no new route found: keeping the old one";
            return;
        }
        route = new ArrayList<>();
        route.add(new Vector3d(at));
        route.addAll(arc);
        route.addAll(found.subList(arc.isEmpty() ? 0 : 1, found.size()));
        leg = nearestLeg(at);
        sinceCheck = 0.0;
        routeNote = String.format(Locale.ROOT, "route of %d leg(s)%s", route.size() - 1, search.reached() ? "" : ", as near as it could");
    }

    /** On to the next leg once it's past the end of the one it's on (the L1 point already looks round corners). */
    private void advanceLeg(Vector3d at) {
        while (leg < route.size() - 1) {
            Vector3d a = route.get(leg - 1);
            Vector3d b = route.get(leg);
            if (segmentFraction(at, a, b) >= 1.0 || Math.hypot(b.x - at.x, b.z - at.z) < PlaneRoute.CELL) {
                leg++;
            } else {
                break;
            }
        }
    }

    /** How far it is (horizontally) from the leg of the route it's on. */
    private double offRoute(Vector3d at) {
        Vector3d a = route.get(leg - 1);
        Vector3d b = route.get(leg);
        double t = segmentFraction(at, a, b);
        return Math.hypot(at.x - (a.x + (b.x - a.x) * t), at.z - (a.z + (b.z - a.z) * t));
    }

    /** The leg of a new route nearest where it is now (a route planned a moment ago may start behind it). */
    private int nearestLeg(Vector3d at) {
        int best = 1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int i = 1; i < route.size(); i++) {
            Vector3d a = route.get(i - 1);
            Vector3d b = route.get(i);
            double t = segmentFraction(at, a, b);
            double px = a.x + (b.x - a.x) * t;
            double pz = a.z + (b.z - a.z) * t;
            double d = Math.hypot(at.x - px, at.z - pz);
            if (d <= bestDistance + 1.0) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    /** How far along a leg (horizontally) it is, 0 at its start and 1 at its end. */
    private static double segmentFraction(Vector3d p, Vector3d a, Vector3d b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double length2 = dx * dx + dz * dz;
        if (length2 < 1.0E-6) {
            return 1.0;
        }
        return Math.clamp(((p.x - a.x) * dx + (p.z - a.z) * dz) / length2, 0.0, 1.0);
    }

    /**
     * The point the L1 distance ahead of it along the route (from where it is across from on the first leg, on round
     * the corners into the next ones, past the last one's end along it), so it flies the route's bends as they are.
     */
    private static Vector3d l1Point(Vector3d p, List<Vector3d> legs, double l1) {
        Vector3d a = legs.get(0);
        Vector3d b = legs.get(1);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double length = Math.max(1.0, Math.hypot(dx, dz));
        double ux = dx / length;
        double uz = dz / length;
        double along = (p.x - a.x) * ux + (p.z - a.z) * uz;
        double cross = (p.x - a.x) * -uz + (p.z - a.z) * ux;
        if (Math.abs(cross) >= l1) {
            // Far off the leg: head straight back onto it.
            double t = Math.clamp(along, 0.0, length);
            return new Vector3d(a.x + ux * t, 0.0, a.z + uz * t);
        }
        double ahead = Math.sqrt(l1 * l1 - cross * cross);
        double at = Math.max(0.0, along) + ahead;
        for (int i = 1; i < legs.size(); i++) {
            Vector3d from = legs.get(i - 1);
            Vector3d to = legs.get(i);
            double lx = to.x - from.x;
            double lz = to.z - from.z;
            double legLength = Math.hypot(lx, lz);
            if (at <= legLength || i == legs.size() - 1) {
                double k = legLength < 1.0E-6 ? 0.0 : at / legLength;
                return new Vector3d(from.x + lx * k, 0.0, from.z + lz * k);
            }
            at -= legLength;
        }
        return new Vector3d(legs.get(legs.size() - 1));
    }

    private static double wrap(double a) {
        while (a > Math.PI) {
            a -= 2.0 * Math.PI;
        }
        while (a < -Math.PI) {
            a += 2.0 * Math.PI;
        }
        return a;
    }
}
