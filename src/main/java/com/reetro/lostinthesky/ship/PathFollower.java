package com.reetro.lostinthesky.ship;

import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Finds a path for a ship and says what to steer for next: a point a little way along it. Looks for a new path as the
 * target moves, the world changes or the ship gets pushed off it, and asks for brakes when it's about to hit something.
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

    /**
     * @param point   where the middle of the ship should head
     * @param range   how close is close enough
     * @param careful threading a path: don't drive forward until it's pointing the right way
     * @param brake   stop: something's in the way, or it's still climbing or sinking to the path's height
     */
    record Orders(Vector3d point, double range, boolean careful, boolean brake) {
    }

    @Nullable
    private PathSearch search;
    /** The last finished search: its grid answers "is this clear". */
    @Nullable
    private PathSearch map;
    private Vector3d searchGoal = new Vector3d();
    private List<Vector3d> path = List.of();
    private Vector3d pathGoal = new Vector3d();
    private boolean reached;
    private int leg;
    private int age;
    private int tick;
    private boolean danger;

    void reset() {
        search = null;
        map = null;
        path = List.of();
        danger = false;
    }

    /** The corners still to come, ending where the path does. Empty until there is one. */
    List<Vector3d> remaining() {
        return path.size() < 2 ? path : path.subList(Math.min(leg + 1, path.size() - 1), path.size());
    }

    /** True if the last search found no way all the way there. */
    boolean noWay() {
        return map != null && !reached;
    }

    Orders update(PathSearch.Grid grid, Vector3dc at, Vector3dc velocity, Vector3dc goal, double range, double radius, double halfHeight) {
        age++;
        tick++;
        boolean moved = pathGoal.distance(goal) > 6.0;
        if (search == null && (map == null || age > REPLAN_TICKS || moved && age > 10 || offPath(at))) {
            searchGoal = new Vector3d(goal);
            search = new PathSearch(grid, at, searchGoal, range, radius, halfHeight);
        }
        if (search != null && search.advance(SEARCH_NANOS)) {
            map = search;
            // Keep a path that still works: starting over each time would restart it on the first leg.
            boolean keep = reached && search.reached() && pathGoal.distance(searchGoal) <= 6.0 && !offPath(at) && stillClear();
            if (!keep) {
                path = search.path();
                reached = search.reached();
                pathGoal = searchGoal;
                leg = 0;
            }
            search = null;
            age = 0;
        }
        if (map == null) {
            return new Orders(new Vector3d(at), range, true, true);
        }
        if (tick % CHECK_TICKS == 0) {
            danger = false;
            if (velocity.lengthSquared() > 0.25 && map.clearTight(at, at)) {
                danger = !map.clearTight(at, new Vector3d(velocity).mul(STOP_TIME).add(at));
            }
        }
        // Close enough to a corner is there: engines stop short of a point, so it may never quite reach it.
        while (leg < path.size() - 2 && path.get(leg + 1).distance(at) <= map.cell + 1.0) {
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
            return new Orders(new Vector3d(goal.x(), height, goal.z()), range, true, danger);
        }
        // Where it is on the path, and the point a little farther on.
        double bestDistance = Double.POSITIVE_INFINITY;
        double bestShare = 0.0;
        int bestLeg = leg;
        for (int i = leg; i < Math.min(path.size() - 1, leg + 2); i++) {
            double share = share(path.get(i), path.get(i + 1), at);
            double distance = path.get(i).lerp(path.get(i + 1), share, new Vector3d()).distance(at);
            if (distance < bestDistance - 1.0E-6) {
                bestDistance = distance;
                bestShare = share;
                bestLeg = i;
            }
        }
        leg = bestLeg;
        if (path.size() < 2) {
            return new Orders(new Vector3d(path.getFirst()), 3.0, true, danger);
        }
        Vector3d point = path.get(leg).lerp(path.get(leg + 1), bestShare, new Vector3d());
        double height = point.y;
        double ahead = LOOK_AHEAD;
        int i = leg;
        while (true) {
            Vector3d end = path.get(i + 1);
            double length = point.distance(end);
            if (length >= ahead) {
                point.lerp(end, ahead / length);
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
        boolean wrongHeight = Math.abs(height - at.y()) > map.cell * 0.75;
        // The end of a path that couldn't get there: wait near it rather than press up against what's in the way.
        boolean deadEnd = !reached && leg >= path.size() - 2;
        return new Orders(point, deadEnd ? map.cell * 2.0 : 1.0, true, danger || wrongHeight);
    }

    /** Whether the rest of the path is clear on the newest map. */
    private boolean stillClear() {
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
        return nearest > map.cell * 2.0;
    }

    private static double share(Vector3dc a, Vector3dc b, Vector3dc at) {
        Vector3d leg = new Vector3d(b).sub(a);
        double length = leg.lengthSquared();
        return length < 1.0E-9 ? 1.0 : Math.clamp(new Vector3d(at).sub(a).dot(leg) / length, 0.0, 1.0);
    }
}
