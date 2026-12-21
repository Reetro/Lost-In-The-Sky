package com.reetro.lostinthesky.ai;

import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Finds a path for a ship and says what to steer for next: a point a little way along it. Looks for a new path as the
 * target moves, the ship gets pushed off it, every few seconds, and whenever a fresh look at the world (each new grid)
 * finds the way ahead blocked or something in its way; asks for brakes when it's about to hit something.
 * Plain Java, so it can be simulated standalone. Call {@link #update} once per game tick.
 */
final class PathFollower {
    private static final long SEARCH_NANOS = 2_000_000L;
    private static final int REPLAN_TICKS = 60;
    private static final int CHECK_TICKS = 4;
    /** How far along the path to steer for. */
    private static final double LOOK_AHEAD = 10.0;
    /** How many seconds ahead to look for something in the way. */
    private static final double STOP_TIME = 3.0;
    /** Going faster than this, it looks this many seconds farther ahead for each block a second more. */
    private static final double EASY_SPEED = 3.0;
    private static final double MORE_TIME = 1.5;
    /** Top speed with something within its margin, or soon to be. */
    private static final double TIGHT_SPEED = 1.5;

    /**
     * @param point   where the middle of the ship should head
     * @param range   how close is close enough
     * @param careful threading a path: don't drive forward until it's pointing the right way
     * @param brake   stop: something's in the way, or it's still climbing or sinking to the path's height
     * @param speed   how fast it may go: slower where there's little room
     * @param stop    the point is where it's to stay, not just somewhere on the way
     * @param runway  how much farther the way goes straight on past the point
     */
    record Orders(Vector3d point, double range, boolean careful, boolean brake, double speed, boolean stop, double runway) {
    }

    /** What a check of the way ahead found, for {@code /shippath}. Saved in the payload by ordinal: only add at the end. */
    enum ProbeResult {
        /** Clear with room to spare. */
        CLEAR,
        /** Clear, but within the margin: slows down. */
        TIGHT,
        /** It would get closer into something: brakes and looks for a new path. */
        DANGER,
        /** A leg of the path is blocked on a fresh look at the world: looks for a new path. */
        BLOCKED
    }

    /** A swept check of the whole ship from one point to another (both for the middle of the ship). */
    record Probe(Vector3d from, Vector3d to, ProbeResult result) {
    }

    /** How long a blocked leg found by {@link #look} stays in {@link #probes}. */
    private static final int BLOCKED_SHOWN_TICKS = 40;

    @Nullable
    private PathSearch search;
    /** Answers "is this clear": the last finished search, or a fresh one on each new grid, so it sees the world as it is. */
    @Nullable
    private PathSearch map;
    @Nullable
    private PathSearch.Grid seen;
    /** The path was found without the margin, so check it the same way. */
    private boolean pathSqueezed;
    private Vector3d searchGoal = new Vector3d();
    private List<Vector3d> path = List.of();
    private Vector3d pathGoal = new Vector3d();
    private boolean reached;
    private int leg;
    private int age;
    private int tick;
    private boolean squeezing;
    private boolean danger;
    private double speed = TIGHT_SPEED;
    @Nullable
    private Probe ahead;
    @Nullable
    private Probe blocked;
    private int blockedTick;
    /** The size of ship the checks were for. */
    private double radius;
    private double halfHeight;

    void reset() {
        search = null;
        map = null;
        seen = null;
        ahead = null;
        blocked = null;
        path = List.of();
        danger = false;
    }

    /** The corners still to come, ending where the path does. Empty until there is one. */
    List<Vector3d> remaining() {
        return path.size() < 2 ? path : path.subList(Math.min(leg + 1, path.size() - 1), path.size());
    }

    /** The latest checks of the way ahead: where its motion takes it soon, and a leg found blocked lately. */
    List<Probe> probes() {
        List<Probe> result = new java.util.ArrayList<>(2);
        if (ahead != null) {
            result.add(ahead);
        }
        if (blocked != null && tick - blockedTick <= BLOCKED_SHOWN_TICKS) {
            result.add(blocked);
        }
        return result;
    }

    /** For {@code /shipai}: the path and the latest checks. */
    String describe() {
        StringBuilder text = new StringBuilder(map == null ? "no path" : (reached ? "path" : "no way all the way")
                + ", leg " + leg + " of " + Math.max(0, path.size() - 1) + (pathSqueezed ? ", squeezed" : "")
                + (ahead == null ? "" : ", solid cells touching it " + map.touchingAt(ahead.from())));
        for (Probe probe : probes()) {
            text.append(String.format(java.util.Locale.ROOT, ", check %s %.0f blocks", probe.result().name().toLowerCase(java.util.Locale.ROOT),
                    probe.from().distance(probe.to())));
        }
        return text.toString();
    }

    /** The radius of the ship the checks were for, without the margin. */
    double radius() {
        return radius;
    }

    double halfHeight() {
        return halfHeight;
    }

    /** True if the last search found no way all the way there. */
    boolean noWay() {
        return map != null && !reached;
    }

    Orders update(PathSearch.Grid grid, Vector3dc at, Vector3dc velocity, Vector3dc goal, double range, double radius, double halfHeight,
                  boolean flat) {
        age++;
        tick++;
        this.radius = radius;
        this.halfHeight = halfHeight;
        if (flat) {
            // Height means nothing to it, and changes with the ground: work at the height the path was made.
            at = new Vector3d(at.x(), path.isEmpty() ? at.y() : path.getFirst().y, at.z());
        }
        boolean moved = pathGoal.distance(goal) > 6.0;
        if (grid != seen) {
            seen = grid;
            look(grid, at, goal, range, radius, halfHeight, flat);
        }
        if (search == null && (map == null || age > REPLAN_TICKS || moved && age > 10 || offPath(at))) {
            searchGoal = new Vector3d(goal);
            search = new PathSearch(grid, at, searchGoal, range, radius, halfHeight, flat, false);
            squeezing = false;
        }
        if (search != null && search.advance(SEARCH_NANOS)) {
            if (!search.reached() && !squeezing) {
                // No way with room to spare: see if there's one it only just fits through.
                squeezing = true;
                searchGoal = new Vector3d(goal);
                search = new PathSearch(grid, at, searchGoal, range, radius, halfHeight, flat, true);
                return map == null ? new Orders(new Vector3d(at), range, true, true, TIGHT_SPEED, true, 0.0) : steer(at, velocity, goal, range, flat);
            }
            map = search;
            // Keep a path that still works: starting over each time would restart it on the first leg.
            boolean keep = reached && search.reached() && pathGoal.distance(searchGoal) <= 6.0 && !offPath(at) && stillClear(at);
            if (!keep) {
                path = search.path();
                pathSqueezed = squeezing;
                reached = search.reached();
                pathGoal = searchGoal;
                leg = 0;
            }
            search = null;
            age = 0;
        }
        if (map == null) {
            return new Orders(new Vector3d(at), range, true, true, TIGHT_SPEED, true, 0.0);
        }
        return steer(at, velocity, goal, range, flat);
    }

    private Orders steer(Vector3dc at, Vector3dc velocity, Vector3dc goal, double range, boolean flat) {
        if (tick % CHECK_TICKS == 0) {
            Vector3d soon = new Vector3d(velocity).mul(STOP_TIME + Math.max(0.0, velocity.length() - EASY_SPEED) * MORE_TIME).add(at);
            boolean was = danger;
            danger = velocity.lengthSquared() > 0.25 && map.worse(at, soon);
            speed = map.clear(at, soon) ? Double.POSITIVE_INFINITY : TIGHT_SPEED;
            ahead = new Probe(new Vector3d(at), soon,
                    danger ? ProbeResult.DANGER : speed == TIGHT_SPEED ? ProbeResult.TIGHT : ProbeResult.CLEAR);
            if (danger && !was) {
                replan();
            }
        }
        // Close enough to a corner is there: engines stop short of a point, so it may never quite reach it.
        while (leg < path.size() - 2 && path.get(leg + 1).distance(at) <= Math.max(4, map.cell) + 1.0
                && mayTurn(at)) {
            leg++;
        }
        // On the last stretch: go for the target itself, if where it would stop is clear at the height it will hold.
        if (reached && leg >= path.size() - 2 && map.clear(at, path.getLast())
                && Math.hypot(pathGoal.x - at.x(), pathGoal.z - at.z()) <= range + map.cell
                && map.clear(new Vector3d(at.x(), path.getLast().y, at.z()), path.getLast())
                && map.clear(at, new Vector3d(at.x(), path.getLast().y, at.z()))) {
            Vector3d end = path.getLast();
            boolean nearEnd = Math.hypot(end.x - at.x(), end.z - at.z()) <= map.cell * 2.0;
            double height = map.clear(end, new Vector3d(end.x, pathGoal.y, end.z)) && nearEnd
                    && map.clear(at, new Vector3d(at.x(), pathGoal.y, at.z())) ? goal.y() : end.y;
            return new Orders(new Vector3d(goal.x(), height, goal.z()), range, true, danger, speed, true, 0.0);
        }
        // Where it is on the path, and the point a little farther on.
        double bestDistance = Double.POSITIVE_INFINITY;
        double bestShare = 0.0;
        int bestLeg = leg;
        for (int i = leg; i < Math.min(path.size() - 1, leg + 2); i++) {
            double share = share(path.get(i), path.get(i + 1), at);
            double distance = path.get(i).lerp(path.get(i + 1), share, new Vector3d()).distance(at);
            if (distance < bestDistance - 1.0E-6 && (i == leg || mayTurn(at))) {
                bestDistance = distance;
                bestShare = share;
                bestLeg = i;
            }
        }
        leg = bestLeg;
        if (path.size() < 2) {
            return new Orders(new Vector3d(path.getFirst()), 3.0, true, danger, speed, true, 0.0);
        }
        Vector3d point = path.get(leg).lerp(path.get(leg + 1), bestShare, new Vector3d());
        double height = point.y;
        double ahead = LOOK_AHEAD;
        double runway = 0.0;
        int i = leg;
        while (true) {
            Vector3d end = path.get(i + 1);
            double length = point.distance(end);
            if (length >= ahead) {
                point.lerp(end, ahead / length);
                runway = point.distance(end);
                break;
            }
            point.set(end);
            ahead -= length;
            if (i + 2 >= path.size()) {
                break;
            }
            // Don't cut the corner: turn at it.
            if (!map.clear(at, path.get(i + 2).lerp(end, Math.max(0.0, 1.0 - ahead / Math.max(1.0E-6, path.get(i + 2).distance(end))), new Vector3d()))) {
                break;
            }
            i++;
        }
        // Pushed off the path so the straight way there would hit something: get back on it first.
        Vector3d back = path.get(leg).lerp(path.get(leg + 1), bestShare, new Vector3d());
        for (int tries = 0; tries < 4 && back.distance(at) > 1.0 && map.worse(at, point); tries++) {
            runway = 0.0;
            point.lerp(back, tries == 3 ? 1.0 : 0.5);
        }
        // Too high or low for the path: stop and get to its height, unless the way ahead is clear from here anyway.
        boolean wrongHeight = !flat && Math.abs(height - at.y()) > map.cell * 0.75 && !map.clear(at, point);
        if (wrongHeight) {
            point.y = height;
        }
        // The end of a path that couldn't get there: wait near it rather than press up against what's in the way.
        boolean deadEnd = !reached && leg >= path.size() - 2;
        return new Orders(point, deadEnd ? map.cell * 2.0 : 1.0, true, danger || wrongHeight, speed, deadEnd, runway);
    }

    /**
     * A new grid: the world may have changed since the path was found (a new build, another ship, chunks loaded). Checks
     * the rest of the path on it, and keeps it as the map so the checks while steering see it too.
     */
    private void look(PathSearch.Grid grid, Vector3dc at, Vector3dc goal, double range, double radius, double halfHeight, boolean flat) {
        if (map == null || path.size() < 2) {
            return;
        }
        map = new PathSearch(grid, at, goal, range, radius, halfHeight, flat, pathSqueezed);
        // Without the margin, and from where it is only if it would get closer into something: a path that's near
        // something on purpose shouldn't be thrown away every time.
        Vector3d next = path.get(Math.min(leg + 1, path.size() - 1));
        Probe found = map.worse(at, next) ? new Probe(new Vector3d(at), new Vector3d(next), ProbeResult.BLOCKED) : null;
        for (int i = leg + 1; i < path.size() - 1 && found == null; i++) {
            if (!map.clearTight(path.get(i), path.get(i + 1))) {
                found = new Probe(new Vector3d(path.get(i)), new Vector3d(path.get(i + 1)), ProbeResult.BLOCKED);
            }
        }
        if (found != null) {
            blocked = found;
            blockedTick = tick;
            replan();
        }
    }

    /** Look for a new path now (once the one running, if any, is done). */
    private void replan() {
        if (age > 10) {
            age = REPLAN_TICKS + 1;
        }
    }

    /** Whether the whole ship would clear the corner it's coming to if it made for the next leg now. */
    private boolean mayTurn(Vector3dc at) {
        Vector3d corner = path.get(leg + 1);
        Vector3d next = path.get(leg + 2);
        double length = corner.distance(next);
        Vector3d point = corner.lerp(next, length < 1.0E-6 ? 1.0 : Math.min(1.0, LOOK_AHEAD / length), new Vector3d());
        // Right at the corner it has to turn anyway, unless it would hit something.
        return map.clear(at, point) || corner.distance(at) <= map.cell * 0.5 + 1.0 && !map.worse(at, point);
    }

    /** Whether the rest of the path, the leg it's on too, is clear on the newest map. */
    private boolean stillClear(Vector3dc at) {
        if (path.size() < 2 || map.worse(at, path.get(leg + 1))) {
            return false;
        }
        for (int i = leg + 1; i < path.size() - 1; i++) {
            if (!map.clear(path.get(i), path.get(i + 1))) {
                return false;
            }
        }
        return path.size() >= 2;
    }

    private boolean offPath(Vector3dc at) {
        if (path.size() < 2) {
            return age > 20;
        }
        if (age < 20) {
            return false;
        }
        double nearest = Double.POSITIVE_INFINITY;
        for (int i = leg; i < Math.min(path.size() - 1, leg + 2); i++) {
            nearest = Math.min(nearest, path.get(i).lerp(path.get(i + 1), share(path.get(i), path.get(i + 1), at), new Vector3d()).distance(at));
        }
        return nearest > Math.max(4, map.cell) * 2.0;
    }

    private static double share(Vector3dc a, Vector3dc b, Vector3dc at) {
        Vector3d leg = new Vector3d(b).sub(a);
        double length = leg.lengthSquared();
        return length < 1.0E-9 ? 1.0 : Math.clamp(new Vector3d(at).sub(a).dot(leg) / length, 0.0, 1.0);
    }
}
