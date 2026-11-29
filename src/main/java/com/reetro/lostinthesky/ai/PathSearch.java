package com.reetro.lostinthesky.ai;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * A* for a whole ship through a grid of cubic cells. The ship is an upright cylinder (so it fits whichever way it is
 * turned), or a circle on a flat map if it can't fly, and a node is open if every cell the cylinder covers, plus a margin, is. Runs a slice at a time
 * ({@link #advance}) so a long search doesn't stall the game. Plain Java, so it can be simulated standalone.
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

    private static final class Node {
        final int x, y, z;
        double cost = Double.POSITIVE_INFINITY;
        Node from;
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
        double cost = node.cost + Math.sqrt(dx * dx + dy * dy * CLIMB_COST * CLIMB_COST + dz * dz) * cell * factor;
        Node next = node(x, y, z);
        if (!next.done && cost < next.cost - 1.0E-9) {
            next.cost = cost;
            next.from = node;
            queue.add(new Entry(next, cost, cost + left(next) * GREED));
        }
    }

    /** True if it found a way all the way there; otherwise {@link #path} gets as close as it could. */
    boolean reached() {
        return reached;
    }

    /** Straight legs from the start to the end of the path. */
    List<Vector3d> path() {
        List<Vector3d> points = new ArrayList<>();
        for (Node node = best; node != null; node = node.from) {
            points.add(center(node));
        }
        Collections.reverse(points);
        points.set(0, start);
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
