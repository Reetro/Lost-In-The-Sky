package com.reetro.lostinthesky.ai;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * A route through the air for something that flies on its lift: a few straight legs from where it is to the goal, kept
 * clear of the ground, islands and anything solid by a bubble of {@link #cell} sized cells around it and a clearance
 * under it. The world is seen through {@link Space}, one cube of {@link #CELL} blocks at a time (a chunk section), so
 * planning far ahead stays cheap; what isn't loaded counts as open, and the route is fixed up as it loads.
 *
 * <p>First the straight line, then straight at a cruising height over what's under it, and only if neither is clear a
 * Lazy Theta* search (A* whose nodes take their grandparent as parent when it can see them, so the route comes out as
 * any-angle legs), then string-pulled. Runs a slice at a time ({@link #advance}). Plain Java.
 */
final class PlaneRoute {
    /** Cube size the world is looked at in (blocks). */
    static final int CELL = 16;

    /** What's in the world, a cube of {@link #CELL} blocks at a time. */
    interface Space {
        byte FREE = 0;
        byte SOLID = 1;
        byte UNKNOWN = 2;

        /** The cube whose corner is at {@code (cx, cy, cz) * CELL}. */
        byte cube(int cx, int cy, int cz);
    }

    private static final int MAX_NODES = 40000;
    private static final double GREED = 1.2;
    /** Height changes cost extra: a plane climbs slowly and pays for it in speed. */
    private static final double CLIMB_COST = 3.0;
    /** The steepest leg it flies up and down (rise over run). */
    static final double MAX_CLIMB = 0.15;
    static final double MAX_DIVE = 0.25;
    private static final double UNKNOWN_COST = 1.3;
    private static final double ESCAPE_COST = 6.0;

    private static final class Node {
        final int x, y, z;
        double cost = Double.POSITIVE_INFINITY;
        Node from;
        Node edgeFrom;
        double edgeCost = Double.POSITIVE_INFINITY;
        boolean done;

        Node(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private record Entry(Node node, double cost, double total) implements Comparable<Entry> {
        @Override
        public int compareTo(Entry other) {
            return Double.compare(total, other.total);
        }
    }

    private final Space space;
    private final Vector3d start;
    private final Vector3d goal;
    /** Cubes kept clear around it each way, and under it. */
    private final int bubble;
    private final int below;
    private final int topCube;
    private final int bottomCube;
    private final Long2ByteOpenHashMap cubes = new Long2ByteOpenHashMap();
    private final Long2ByteOpenHashMap open = new Long2ByteOpenHashMap();
    private final Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
    private final PriorityQueue<Entry> queue = new PriorityQueue<>();
    private final Node first;
    private final Node last;
    private Node best;
    private double bestLeft;
    private boolean finished;
    private boolean reached;
    private int stage;
    private List<Vector3d> route;

    /**
     * @param radius    how far its body reaches from its middle
     * @param clearance kept clear under its middle, over the ground and anything solid
     * @param minY      lowest world height a cube may be in
     * @param maxY      highest world height its middle may be at
     */
    PlaneRoute(Space space, Vector3dc start, Vector3dc goal, double radius, double clearance, double minY, double maxY) {
        this.space = space;
        this.start = new Vector3d(start);
        this.goal = new Vector3d(goal);
        bubble = Math.max(1, (int) Math.ceil((radius + CELL * 0.5) / CELL));
        // Whole free cubes under the one its middle is in, as many as the clearance asks; a start that's lower than
        // that (just off the ground) is let out of it (see visit).
        below = Math.max(1, (int) Math.ceil(clearance / CELL));
        topCube = Math.floorDiv((int) Math.floor(maxY), CELL);
        bottomCube = Math.floorDiv((int) Math.floor(minY), CELL);
        cubes.defaultReturnValue((byte) -1);
        open.defaultReturnValue((byte) -1);
        first = node(cube(start.x()), cube(start.y()), cube(start.z()));
        last = node(cube(goal.x()), cube(goal.y()), cube(goal.z()));
        first.cost = 0.0;
        best = first;
        bestLeft = left(first);
        queue.add(new Entry(first, 0.0, bestLeft));
    }

    /** Searches until the time is up; true once there's an answer. */
    boolean advance(long nanos) {
        long end = System.nanoTime() + nanos;
        if (!finished && stage == 0) {
            stage = 1;
            if (flyable(start, goal) && lineClear(start, goal)) {
                return done(List.of(new Vector3d(start), new Vector3d(goal)));
            }
        }
        if (!finished && stage == 1) {
            stage = 2;
            // Over what's in the way: up to a height that's clear all along, then down to the goal.
            for (int up = 1; up <= 12; up++) {
                double height = Math.max(start.y, goal.y) + up * CELL;
                if (cube(height) > topCube) {
                    break;
                }
                Vector3d a = new Vector3d(start.x, height, start.z);
                Vector3d b = new Vector3d(goal.x, height, goal.z);
                double rise = height - Math.min(start.y, goal.y);
                double flat = Math.hypot(goal.x - start.x, goal.z - start.z);
                // Climbs it can fly.
                double runUp = (height - start.y) / MAX_CLIMB;
                double runDown = (height - goal.y) / MAX_DIVE;
                if (runUp + runDown > flat) {
                    break; // too short a way to get up there and back down
                }
                Vector3d a2 = along(start, goal, runUp, height);
                Vector3d b2 = along(goal, start, runDown, height);
                if (lineClear(start, a2) && lineClear(a2, b2) && lineClear(b2, goal)) {
                    return done(pull(new ArrayList<>(List.of(new Vector3d(start), a2, b2, new Vector3d(goal)))));
                }
                if (System.nanoTime() > end) {
                    return false;
                }
            }
        }
        int count = 0;
        while (!finished) {
            if ((++count & 15) == 0 && System.nanoTime() > end) {
                return false;
            }
            Entry entry = queue.poll();
            if (entry == null || nodes.size() > MAX_NODES) {
                finished = true;
                break;
            }
            Node node = entry.node;
            if (node.done || entry.cost > node.cost) {
                continue;
            }
            if (node.from != null && node.from != node.edgeFrom && !(flyable(center(node.from), center(node)) && sight(node.from, node))) {
                node.from = node.edgeFrom;
                node.cost = node.edgeCost;
            }
            node.done = true;
            double left = left(node);
            if (left < bestLeft) {
                best = node;
                bestLeft = left;
            }
            // There: at the goal, or with a clear line to it; or, when the goal itself is too near something to be
            // open, as near as its margin lets it with nothing in between (the last leg is flown to it anyway).
            boolean goalTight = state(last.x, last.y, last.z) == Space.SOLID;
            boolean close = goalTight && Math.hypot(node.x - last.x, node.z - last.z) <= bubble + 1 && Math.abs(node.y - last.y) <= below + 1;
            if (node == last || left < CELL * 0.5 || sight(node, last) && Math.abs(node.y - last.y) <= 1 || close) {
                if (node != last) {
                    last.from = node;
                    best = last;
                } else {
                    best = node;
                }
                reached = true;
                finished = true;
                break;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx != 0 || dy != 0 || dz != 0) {
                            visit(node, dx, dy, dz);
                        }
                    }
                }
            }
        }
        List<Vector3d> points = new ArrayList<>();
        for (Node n = best; n != null; n = n.from) {
            points.add(center(n));
            if (n == first) {
                break;
            }
        }
        Collections.reverse(points);
        points.set(0, new Vector3d(start));
        if (reached) {
            points.set(points.size() - 1, new Vector3d(goal));
        }
        route = pull(points);
        finished = true;
        return true;
    }

    private boolean done(List<Vector3d> points) {
        route = points;
        reached = true;
        finished = true;
        return true;
    }

    /** A point {@code run} blocks from {@code a} toward {@code b} (horizontally), at {@code height}. */
    private static Vector3d along(Vector3dc a, Vector3dc b, double run, double height) {
        double dx = b.x() - a.x();
        double dz = b.z() - a.z();
        double length = Math.hypot(dx, dz);
        double t = length < 1.0E-6 ? 0.0 : run / length;
        return new Vector3d(a.x() + dx * t, height, a.z() + dz * t);
    }

    boolean finished() {
        return finished;
    }

    /** True if the route gets all the way there (else it ends as near as it got). */
    boolean reached() {
        return reached;
    }

    /** From the start to the end; null until it's finished. */
    List<Vector3d> route() {
        return route;
    }

    private void visit(Node node, int dx, int dy, int dz) {
        int x = node.x + dx;
        int y = node.y + dy;
        int z = node.z + dz;
        byte state = state(x, y, z);
        double factor = state == Space.UNKNOWN ? UNKNOWN_COST : 1.0;
        if (state == Space.SOLID) {
            // Already too near something where it starts (it can't stop to back away): out of it, never into it.
            if (!nearStart(x, y, z) || cubeAt(x, y, z) == Space.SOLID || clearance(x, y, z) < clearance(node.x, node.y, node.z)) {
                return;
            }
            factor = ESCAPE_COST;
        }
        Node next = node(x, y, z);
        if (next.done) {
            return;
        }
        double cost = node.cost + length(dx, dy, dz) * factor;
        if (cost < next.edgeCost) {
            next.edgeCost = cost;
            next.edgeFrom = node;
        }
        Node via = node;
        Node parent = node.from;
        if (parent != null && flyable(center(parent), center(next))) {
            double theta = parent.cost + length(x - parent.x, y - parent.y, z - parent.z) * factor;
            if (theta < cost) {
                cost = theta;
                via = parent;
            }
        }
        if (cost < next.cost - 1.0E-9) {
            next.cost = cost;
            next.from = via;
            queue.add(new Entry(next, cost, cost + left(next) * GREED));
        }
    }

    private static double length(int dx, int dy, int dz) {
        return Math.sqrt(dx * dx + dy * dy * CLIMB_COST * CLIMB_COST + dz * dz) * CELL;
    }

    private double left(Node node) {
        return length(last.x - node.x, last.y - node.y, last.z - node.z);
    }

    private boolean sight(Node a, Node b) {
        return lineClear(center(a), center(b));
    }

    /** Not steeper than it can climb or dive (short legs, under two cubes across, are let be). */
    static boolean flyable(Vector3dc from, Vector3dc to) {
        double run = Math.hypot(to.x() - from.x(), to.z() - from.z());
        double rise = to.y() - from.y();
        if (run < CELL * 2.0) {
            return Math.abs(rise) <= CELL;
        }
        return rise >= 0.0 ? rise <= run * MAX_CLIMB : -rise <= run * MAX_DIVE;
    }

    /** Whether its middle can go straight from one point to the other with its bubble clear. */
    boolean lineClear(Vector3dc from, Vector3dc to) {
        return lineClear(from, to, false);
    }

    /** With {@code leaving}, cubes it may step through to get out of a tight spot where it starts count as clear. */
    private boolean lineClear(Vector3dc from, Vector3dc to, boolean leaving) {
        double distance = from.distance(to);
        int steps = Math.max(1, (int) Math.ceil(distance / (CELL * 0.5)));
        Vector3d point = new Vector3d();
        int lastX = Integer.MIN_VALUE, lastY = 0, lastZ = 0;
        for (int i = 0; i <= steps; i++) {
            new Vector3d(from).lerp(to, (double) i / steps, point);
            int x = cube(point.x), y = cube(point.y), z = cube(point.z);
            if (x == lastX && y == lastY && z == lastZ) {
                continue;
            }
            lastX = x;
            lastY = y;
            lastZ = z;
            if (state(x, y, z) == Space.SOLID && !(leaving && nearStart(x, y, z) && cubeAt(x, y, z) != Space.SOLID)) {
                return false;
            }
        }
        return true;
    }

    /** Open for its middle: its bubble round it and the clearance under it are free of anything solid. */
    private byte state(int x, int y, int z) {
        if (first != null && x == first.x && y == first.y && z == first.z) {
            return Space.FREE; // where it is now: it's flying there
        }
        if (y > topCube || y - below < bottomCube) {
            return Space.SOLID;
        }
        long key = key(x, y, z);
        byte known = open.get(key);
        if (known != -1) {
            return known;
        }
        byte result = Space.FREE;
        outer:
        for (int dy = -below; dy <= 1; dy++) {
            int reach = dy >= -1 ? bubble : Math.max(0, bubble - 1);
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    if (dx * dx + dz * dz > reach * reach + reach) {
                        continue;
                    }
                    byte cube = cubeAt(x + dx, y + dy, z + dz);
                    if (cube == Space.SOLID) {
                        result = Space.SOLID;
                        break outer;
                    }
                    if (cube == Space.UNKNOWN) {
                        result = Space.UNKNOWN;
                    }
                }
            }
        }
        open.put(key, result);
        return result;
    }

    private boolean nearStart(int x, int y, int z) {
        int reach = bubble + below + 2;
        return Math.abs(x - first.x) <= reach && Math.abs(y - first.y) <= reach && Math.abs(z - first.z) <= reach;
    }

    /** How many cubes out from here the nearest solid one is (up to the bubble and a bit), for leaving a tight spot. */
    private int clearance(int x, int y, int z) {
        int most = bubble + 2;
        for (int r = 0; r <= most; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) == r && cubeAt(x + dx, y + dy, z + dz) == Space.SOLID) {
                            return r;
                        }
                    }
                }
            }
        }
        return most + 1;
    }

    private byte cubeAt(int x, int y, int z) {
        long key = key(x, y, z);
        byte known = cubes.get(key);
        if (known == -1) {
            known = space.cube(x, y, z);
            cubes.put(key, known);
        }
        return known;
    }

    /** Fewest legs that are still clear, both ways. */
    private List<Vector3d> pull(List<Vector3d> points) {
        if (points.size() <= 2) {
            return points;
        }
        List<Vector3d> forward = new ArrayList<>();
        forward.add(points.get(0));
        int i = 0;
        while (i < points.size() - 1) {
            int j = points.size() - 1;
            while (j > i + 1 && !(flyable(points.get(i), points.get(j)) && lineClear(points.get(i), points.get(j), true))) {
                j--;
            }
            forward.add(points.get(j));
            i = j;
        }
        return forward;
    }

    private Vector3d center(Node node) {
        if (node == first) {
            return new Vector3d(start);
        }
        if (node == last) {
            return new Vector3d(goal);
        }
        return new Vector3d((node.x + 0.5) * CELL, (node.y + 0.5) * CELL, (node.z + 0.5) * CELL);
    }

    private Node node(int x, int y, int z) {
        long key = key(x, y, z);
        Node node = nodes.get(key);
        if (node == null) {
            node = new Node(x, y, z);
            nodes.put(key, node);
        }
        return node;
    }

    static int cube(double v) {
        return Math.floorDiv((int) Math.floor(v), CELL);
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (y & 0xFFFFF) << 22) | (z & 0x3FFFFF);
    }
}
