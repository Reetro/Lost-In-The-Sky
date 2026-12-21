package com.reetro.lostinthesky.ai;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Finds a way for a whole ship through a grid of cubic cells. The ship is an upright cylinder (so it fits whichever way
 * it is turned), or a circle on a flat map if it can't fly, and a node is open if every cell the cylinder covers, plus
 * a margin, is. First tries cruise routes (straight there, or climb, fly level and come down), which cover most trips
 * through open air for almost nothing; only if none is clear does it search, with Lazy Theta* (A* that checks line of
 * sight to a node's grandparent, so the path comes out as a few any-angle legs instead of 45-degree steps). The path is
 * then string-pulled. Runs a slice at a time ({@link #advance}) so a long search doesn't stall the game. Plain Java, so
 * it can be simulated standalone.
 */
final class PathSearch {
    /** What's in a cell of the world. */
    interface Grid {
        byte FREE = 0;
        byte SOLID = 1;
        /** Not loaded: passable, but known-open cells are preferred. */
        byte UNKNOWN = 2;

        byte cell(int x, int y, int z);
    }

    private static final int MAX_NODES = 30000;
    private static final double GREED = 1.3;
    private static final double CLIMB_COST = 1.4;
    private static final double UNKNOWN_COST = 2.0;
    /** For leaving a spot that's already too close to something. */
    private static final double ESCAPE_COST = 8.0;
    /** Cruise heights tried: from the higher end of the trip up, this many steps. */
    private static final int CRUISE_STEPS = 16;
    /** A cruise route may be at most this much longer than straight there, plus {@link #CRUISE_EXTRA} blocks. */
    private static final double CRUISE_DETOUR = 1.5;
    private static final double CRUISE_EXTRA = 32.0;

    private static final class Node {
        final int x, y, z;
        double cost = Double.POSITIVE_INFINITY;
        /** The parent it got its cost from: a neighbour, or (Theta*) a node farther back it's assumed to see. */
        Node from;
        /** The cheapest neighbour that reached it, always a real step: used when {@link #from} turns out not to see it. */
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

    final int cell;
    /** Can't fly: only layer 0 of the grid counts, and height doesn't. */
    private final boolean flat;
    private final Grid grid;
    private final Vector3dc goal;
    private final double range;
    private final int[][] body;
    private final int[][] tightBody;
    private final Long2ByteOpenHashMap cells = new Long2ByteOpenHashMap();
    private final Long2ByteOpenHashMap open = new Long2ByteOpenHashMap();
    private final Long2IntOpenHashMap touching = new Long2IntOpenHashMap();
    private final Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
    private final PriorityQueue<Entry> queue = new PriorityQueue<>();
    private final Vector3d start;
    private final Node first;
    private final int escapeReach;
    private Node best;
    private double bestLeft;
    private boolean finished;
    private boolean reached;
    /** The next cruise route to try (0 is straight there); past the last, it searches. */
    private int cruiseTry;
    @Nullable
    private List<Vector3d> cruise;

    /** Big ships use bigger cells. */
    static int cellSize(double radius, double halfHeight, boolean flat) {
        if (flat) {
            return radius <= 8.0 ? 2 : 4;
        }
        double size = Math.max(radius, halfHeight);
        return size <= 10.0 ? 4 : size <= 24.0 ? 6 : 8;
    }

    /**
     * @param start where the middle of the ship is
     * @param goal  where it should get to
     * @param range being this close, horizontally, at about the right height is arriving
     * @param squeeze do without the margin, for gaps it only just fits through
     */
    PathSearch(Grid grid, Vector3dc start, Vector3dc goal, double range, double radius, double halfHeight, boolean flat,
               boolean squeeze) {
        this.flat = flat;
        this.grid = grid;
        this.goal = goal;
        this.range = range;
        this.start = new Vector3d(start);
        cell = cellSize(radius, halfHeight, flat);
        body = body(radius, halfHeight, squeeze ? 0.0 : cell);
        tightBody = body(radius, halfHeight, 0.0);
        cells.defaultReturnValue((byte) -1);
        open.defaultReturnValue((byte) -1);
        touching.defaultReturnValue(-1);
        first = node(floor(start.x()), layer(start.y()), floor(start.z()));
        escapeReach = (int) Math.ceil(Math.max(radius, halfHeight) / cell) + 2;
        first.cost = 0.0;
        best = first;
        bestLeft = left(first);
        queue.add(new Entry(first, 0.0, bestLeft));
    }

    /** The cells, relative to its own, a ship whose middle is anywhere in a cell can touch. */
    private int[][] body(double radius, double halfHeight, double margin) {
        List<int[]> result = new ArrayList<>();
        double reach = radius + margin;
        int h = (int) Math.ceil(reach / cell);
        int v = (int) Math.ceil((halfHeight + margin) / cell);
        for (int x = -h; x <= h; x++) {
            for (int z = -h; z <= h; z++) {
                // Nearest the middle (half a cell of slack) can be to that cell's edge.
                double gapX = Math.max(0.0, Math.abs(x) - 1.0) * cell;
                double gapZ = Math.max(0.0, Math.abs(z) - 1.0) * cell;
                if (Math.hypot(gapX, gapZ) < reach) {
                    for (int y = -v; y <= v; y++) {
                        if ((y == 0 || !flat) && Math.max(0.0, Math.abs(y) - 1.0) * cell < halfHeight + margin) {
                            result.add(new int[] {x, y, z});
                        }
                    }
                }
            }
        }
        // The outside is likeliest to hit something, so check it first.
        result.sort((a, b) -> (b[0] * b[0] + b[1] * b[1] + b[2] * b[2]) - (a[0] * a[0] + a[1] * a[1] + a[2] * a[2]));
        return result.toArray(new int[0][]);
    }

    /** Searches until the time is up. True once there's an answer. */
    boolean advance(long nanos) {
        long end = System.nanoTime() + nanos;
        while (!finished && cruiseTry <= (flat ? 0 : CRUISE_STEPS)) {
            List<Vector3d> route = cruiseRoute(cruiseTry++);
            if (route != null) {
                cruise = route;
                reached = true;
                finished = true;
                return true;
            }
            if (System.nanoTime() > end) {
                return false;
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
            // Lazy Theta*: it was given its grandparent's line on trust; if that's blocked, fall back to its best step.
            if (node.from != node.edgeFrom && !sight(node.from, node)) {
                node.from = node.edgeFrom;
                node.cost = node.edgeCost;
            }
            node.done = true;
            double left = left(node);
            if (left < bestLeft) {
                best = node;
                bestLeft = left;
            }
            if (left <= 0.0) {
                best = node;
                reached = true;
                finished = true;
                break;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if ((dx != 0 || dy != 0 || dz != 0) && (dy == 0 || !flat)) {
                            visit(node, dx, dy, dz);
                        }
                    }
                }
            }
        }
        return true;
    }

    private void visit(Node node, int dx, int dy, int dz) {
        int x = node.x + dx;
        int y = node.y + dy;
        int z = node.z + dz;
        byte state = state(x, y, z);
        double factor = state == Grid.UNKNOWN ? UNKNOWN_COST : 1.0;
        if (state == Grid.SOLID) {
            // Boxed in at the start: creep out, but never push any more of the ship into something solid.
            boolean near = Math.abs(x - first.x) <= escapeReach && Math.abs(y - first.y) <= escapeReach
                    && Math.abs(z - first.z) <= escapeReach;
            if (!near || state(first.x, first.y, first.z) != Grid.SOLID || cellAt(x, y, z) == Grid.SOLID
                    || state(node.x, node.y, node.z) != Grid.SOLID
                    || touching(x, y, z) > touching(node.x, node.y, node.z)) {
                return;
            }
            factor = ESCAPE_COST * (1 + touching(x, y, z));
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
        // Straight from the grandparent, if it can see this far (checked when it's taken off the queue). Not while
        // creeping out of a tight spot: those steps have to be single ones.
        Node parent = node.from;
        if (parent != null && state != Grid.SOLID && state(node.x, node.y, node.z) != Grid.SOLID
                && state(parent.x, parent.y, parent.z) != Grid.SOLID) {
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

    /** Blocks of travel for a move of so many cells, climbing counting extra. */
    private double length(int dx, int dy, int dz) {
        return Math.sqrt(dx * dx + dy * dy * CLIMB_COST * CLIMB_COST + dz * dz) * cell;
    }

    /** Whether the ship could fly straight between two nodes, not passing through unloaded cells unless one end is in them. */
    private boolean sight(Node a, Node b) {
        boolean known = state(a.x, a.y, a.z) == Grid.FREE && state(b.x, b.y, b.z) == Grid.FREE;
        Vector3d from = center(a);
        Vector3d to = center(b);
        int steps = Math.max(1, (int) Math.ceil(from.distance(to) / (cell * 0.5)));
        Vector3d point = new Vector3d();
        for (int i = 1; i < steps; i++) {
            from.lerp(to, (double) i / steps, point);
            byte state = state(floor(point.x), layer(point.y), floor(point.z));
            if (state == Grid.SOLID || known && state == Grid.UNKNOWN) {
                return false;
            }
        }
        return true;
    }

    /**
     * A cruise route: 0 is straight there, n climbs (or sinks) to the higher end's height plus n - 1 steps, flies
     * level and comes down. Null if it's blocked or too long a way round.
     */
    @Nullable
    private List<Vector3d> cruiseRoute(int index) {
        Vector3d end = cruiseEnd();
        if (end == null) {
            return null;
        }
        if (index == 0) {
            return clear(start, end) ? new ArrayList<>(List.of(new Vector3d(start), end)) : null;
        }
        double step = Math.max(4.0, cell);
        double height = Math.max(start.y, end.y) + (index - 1) * step;
        Vector3d up = new Vector3d(start.x, height, start.z);
        Vector3d over = new Vector3d(end.x, height, end.z);
        double length = start.distance(up) + up.distance(over) + over.distance(end);
        if (length > start.distance(end) * CRUISE_DETOUR + CRUISE_EXTRA
                || !clear(start, up) || !clear(up, over) || !clear(over, end)) {
            return null;
        }
        return pull(new ArrayList<>(List.of(new Vector3d(start), up, over, end)));
    }

    /** Where a cruise route ends: the goal, or if the ship can't be there, as far short of it as the range allows. */
    @Nullable
    private Vector3d cruiseEnd() {
        Vector3d end = new Vector3d(goal.x(), flat ? start.y : goal.y(), goal.z());
        if (state(floor(end.x), layer(end.y), floor(end.z)) != Grid.SOLID) {
            return end;
        }
        double across = Math.hypot(end.x - start.x, end.z - start.z);
        if (across < 1.0E-6) {
            return null;
        }
        double back = Math.min(range, across) / across;
        end.x += (start.x - end.x) * back;
        end.z += (start.z - end.z) * back;
        return state(floor(end.x), layer(end.y), floor(end.z)) != Grid.SOLID ? end : null;
    }

    /** True if it found a way all the way there; otherwise {@link #path} gets as close as it could. */
    boolean reached() {
        return reached;
    }

    /** Straight legs from the start to the end of the path. */
    List<Vector3d> path() {
        if (cruise != null) {
            return cruise;
        }
        List<Vector3d> points = new ArrayList<>();
        for (Node node = best; node != null; node = node.from) {
            points.add(center(node));
        }
        Collections.reverse(points);
        points.set(0, start);
        return pull(points);
    }

    /**
     * String pulling, both ways: points are added along the legs so corners can move, pulled from the start, then again
     * from the end. One way only, a route over a wall climbs on a slope but comes straight down at the far end.
     */
    private List<Vector3d> pull(List<Vector3d> points) {
        List<Vector3d> back = densify(pullForward(densify(points)));
        Collections.reverse(back);
        back = pullForward(back);
        Collections.reverse(back);
        return back;
    }

    /** The same path with points at most two cells apart. */
    private List<Vector3d> densify(List<Vector3d> points) {
        List<Vector3d> result = new ArrayList<>();
        result.add(points.getFirst());
        for (int i = 1; i < points.size(); i++) {
            Vector3d from = points.get(i - 1);
            Vector3d to = points.get(i);
            int parts = Math.max(1, (int) Math.ceil(from.distance(to) / (cell * 2.0)));
            for (int part = 1; part < parts; part++) {
                result.add(from.lerp(to, (double) part / parts, new Vector3d()));
            }
            result.add(to);
        }
        return result;
    }

    /** From each point, straight on to the farthest later one the ship can fly to. */
    private List<Vector3d> pullForward(List<Vector3d> points) {
        List<Vector3d> result = new ArrayList<>();
        result.add(points.get(0));
        for (int i = 0; i < points.size() - 1; ) {
            int next = i + 1;
            for (int j = points.size() - 1; j > i + 1; j--) {
                if (j - i < 64 && clear(points.get(i), points.get(j))) {
                    next = j;
                    break;
                }
            }
            result.add(points.get(next));
            i = next;
        }
        return result;
    }

    /** Whether the ship, with its margin, can fly straight from one point to another. */
    boolean clear(Vector3dc from, Vector3dc to) {
        return clear(from, to, false);
    }

    /** Same without the margin: whether it would actually hit something (or might: cells are coarse). */
    boolean clearTight(Vector3dc from, Vector3dc to) {
        return clear(from, to, true);
    }

    /** Whether it would get closer into something on the way than it already is, however close that is. */
    boolean worse(Vector3dc from, Vector3dc to) {
        int now = touching(floor(from.x()), layer(from.y()), floor(from.z()));
        int steps = Math.max(1, (int) Math.ceil(from.distance(to) / (cell * 0.5)));
        Vector3d point = new Vector3d();
        for (int i = 1; i <= steps; i++) {
            from.lerp(to, (double) i / steps, point);
            if (touching(floor(point.x), layer(point.y), floor(point.z)) > now) {
                return true;
            }
        }
        return false;
    }

    /** How many solid cells the ship, without its margin, might be touching with its middle there. */
    int touchingAt(Vector3dc at) {
        return touching(floor(at.x()), layer(at.y()), floor(at.z()));
    }

    /** How many solid cells the ship itself, without its margin, might be touching. */
    private int touching(int x, int y, int z) {
        long key = key(x, y, z);
        int count = touching.get(key);
        if (count < 0) {
            count = 0;
            for (int[] offset : tightBody) {
                if (cellAt(x + offset[0], y + offset[1], z + offset[2]) == Grid.SOLID) {
                    count++;
                }
            }
            touching.put(key, count);
        }
        return count;
    }

    private boolean clear(Vector3dc from, Vector3dc to, boolean tight) {
        int steps = Math.max(1, (int) Math.ceil(from.distance(to) / (cell * 0.5)));
        Vector3d point = new Vector3d();
        for (int i = 0; i <= steps; i++) {
            from.lerp(to, (double) i / steps, point);
            int x = floor(point.x);
            int y = layer(point.y);
            int z = floor(point.z);
            if (tight ? hits(tightBody, x, y, z) == Grid.SOLID : state(x, y, z) == Grid.SOLID) {
                return false;
            }
        }
        return true;
    }

    private byte state(int x, int y, int z) {
        long key = key(x, y, z);
        byte state = open.get(key);
        if (state < 0) {
            state = hits(body, x, y, z);
            open.put(key, state);
        }
        return state;
    }

    private byte hits(int[][] shape, int x, int y, int z) {
        byte worst = Grid.FREE;
        for (int[] offset : shape) {
            byte state = cellAt(x + offset[0], y + offset[1], z + offset[2]);
            if (state == Grid.SOLID) {
                return state;
            }
            if (state == Grid.UNKNOWN) {
                worst = state;
            }
        }
        return worst;
    }

    private byte cellAt(int x, int y, int z) {
        long key = key(x, y, z);
        byte state = cells.get(key);
        if (state < 0) {
            state = grid.cell(x, y, z);
            cells.put(key, state);
        }
        return state;
    }

    /** Blocks still to go from a node; 0 is arrived. */
    private double left(Node node) {
        Vector3d at = center(node);
        double across = Math.max(0.0, Math.hypot(goal.x() - at.x, goal.z() - at.z) - Math.max(range, cell));
        double up = flat ? 0.0 : Math.max(0.0, Math.abs(goal.y() - at.y) - cell);
        return Math.hypot(across, up);
    }

    private Vector3d center(Node node) {
        return new Vector3d((node.x + 0.5) * cell, flat ? start.y : (node.y + 0.5) * cell, (node.z + 0.5) * cell);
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

    private int layer(double y) {
        return flat ? 0 : floor(y);
    }

    private int floor(double v) {
        return (int) Math.floor(v / cell);
    }

    private static long key(int x, int y, int z) {
        return (x & 0x3FFFFFFL) << 38 | (z & 0x3FFFFFFL) << 12 | (y & 0xFFFL);
    }
}
