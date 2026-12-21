package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3dc;

/**
 * The execution engine: runs one graph, a tick at a time, from its {@link RootNode}. When the root is done the graph
 * starts over on the next tick. Plain Java, so graphs can be run outside the game.
 *
 * <p>{@link EventNode}s are asked every tick whether their event happened. When one did, what's under that event's pin
 * runs (left to right, like a Sequence) <em>alongside</em> the main tree, every tick, until it's done; the main tree
 * isn't stopped. Each event node runs one at a time: if it fires again meanwhile, that waits its turn. Only one thing can
 * move the vehicle in a tick: events go first (oldest first), and once something has driven it, later
 * {@code holdStill}/{@code driveTo} calls that tick are skipped ({@code driveTo} answers false). Not real threads: the
 * game's world can only be touched from its own thread.
 *
 * <p>Each graph has its own node objects, so loading the same graph into two runners would share their state: give each
 * its own copy ({@link GraphFormat#read}).
 */
public final class GraphRunner {
    /** Events of one node waiting for their turn; more are dropped (so one can't crowd out the others). */
    private static final int MAX_WAITING = 4;

    /** An event that happened: whose, which pin, and its outputs as they were then. */
    private record Fired(EventNode node, int branch, List<GraphVariable> outputs) {
    }

    /** An event's nodes running, and how far they've got. */
    private static final class Run {
        final Fired fired;
        final List<AiNode> nodes;
        int at;

        Run(Fired fired) {
            this.fired = fired;
            nodes = fired.node().branchChildren.get(fired.branch());
        }
    }

    @Nullable
    private GraphModel graph;
    private List<EventNode> events = List.of();
    private final ArrayDeque<Fired> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();

    /**
     * Runs this graph from now on, from its start. Whatever the last one was doing is stopped first.
     *
     * @param graph null for none
     */
    public void load(@Nullable GraphModel graph, AiContext ai) {
        stop(ai);
        this.graph = graph;
        List<EventNode> found = new ArrayList<>();
        if (graph != null) {
            for (AiNode node : graph.nodes()) {
                // Fixed for as long as it runs: moving nodes on the canvas changes the order only once it's loaded again.
                List<List<AiNode>> branches = new ArrayList<>();
                for (int branch = 0; branch < node.branches().size(); branch++) {
                    branches.add(graph.children(node, branch));
                }
                node.branchChildren = branches;
                node.children = branches.isEmpty() ? List.of() : branches.getFirst();
                if (node instanceof EventNode event) {
                    found.add(event);
                }
            }
        }
        events = found;
    }

    @Nullable
    public GraphModel graph() {
        return graph;
    }

    /**
     * A tick of the graph: events that are running, then the main tree. {@link Status#RUNNING} while the main tree is
     * under way, otherwise how this run of it ended (the next tick starts it over). {@link Status#FAILURE} if there's no
     * graph.
     */
    public Status tick(AiContext ai) {
        if (graph == null) {
            return Status.FAILURE;
        }
        for (EventNode event : events) {
            int branch = event.pollFor(ai);
            if (branch >= 0 && branch < event.branches().size()
                    && waiting.stream().filter(fired -> fired.node() == event).count() < MAX_WAITING) {
                List<GraphVariable> outputs = new ArrayList<>();
                for (OutputPort output : event.outputs()) {
                    GraphVariable copy = new GraphVariable(output.id(), output.value().type());
                    copy.setValue(output.value());
                    outputs.add(copy);
                }
                waiting.add(new Fired(event, branch, outputs));
            }
        }
        // Start whatever's waiting whose event node isn't busy.
        for (Iterator<Fired> next = waiting.iterator(); next.hasNext(); ) {
            Fired fired = next.next();
            if (running.stream().noneMatch(run -> run.fired.node() == fired.node())) {
                next.remove();
                for (int i = 0; i < fired.outputs().size(); i++) {
                    fired.node().outputs().get(i).set(fired.outputs().get(i));
                }
                running.add(new Run(fired));
            }
        }
        Lane lane = new Lane(ai);
        for (Iterator<Run> next = running.iterator(); next.hasNext(); ) {
            Run run = next.next();
            Status status = Status.SUCCESS;
            while (run.at < run.nodes.size()) {
                status = run.nodes.get(run.at).run(lane);
                if (status != Status.SUCCESS) {
                    break;
                }
                run.at++;
            }
            if (status != Status.RUNNING) {
                next.remove();
            }
        }
        return graph.root().run(lane);
    }

    /** An event whose nodes are running: which node, which of its pins, and the nodes under it. For debugging. */
    public record RunningEvent(EventNode node, int branch, List<AiNode> nodes) {
    }

    /** The events whose nodes are running now, oldest first. */
    public List<RunningEvent> runningEvents() {
        return running.stream().map(run -> new RunningEvent(run.fired.node(), run.fired.branch(), run.nodes)).toList();
    }

    /** How many events are waiting for their turn. */
    public int waitingEvents() {
        return waiting.size();
    }

    /** Stops whatever is running and forgets events waiting, so the next tick starts from the root. */
    public void stop(AiContext ai) {
        if (graph != null) {
            graph.root().stop(ai);
        }
        for (Run run : running) {
            for (AiNode node : run.nodes) {
                node.stop(ai);
            }
        }
        running.clear();
        waiting.clear();
    }

    /** The graph's variable at this index, or null. */
    @Nullable
    public GraphVariable variable(int index) {
        return graph == null || index < 0 || index >= graph.variables().size() ? null : graph.variables().get(index);
    }

    /**
     * What nodes are given during a tick: everything goes through to the real context, except that only the first call
     * that moves the vehicle each tick does. A new {@link AiContext} method has to be passed on here too.
     */
    private final class Lane implements AiContext {
        private final AiContext ai;
        private boolean moved;

        Lane(AiContext ai) {
            this.ai = ai;
        }

        @Nullable
        @Override
        public GraphVariable variable(int index) {
            return ai.variable(index);
        }

        @Override
        public void holdStill() {
            if (!moved) {
                moved = true;
                ai.holdStill();
            }
        }

        @Override
        public boolean driveTo(Vector3dc goal, double range, Vector3dc target) {
            if (moved) {
                return false; // something else is moving it this tick
            }
            moved = true;
            return ai.driveTo(goal, range, target);
        }

        @Nullable
        @Override
        public Vector3dc locate(WorldRef ref) {
            return ai.locate(ref);
        }

        @Override
        public boolean isAboard(WorldRef ref) {
            return ai.isAboard(ref);
        }

        @Override
        public List<WorldRef> entitiesInside(boolean sphere, Vector3dc size, EntityFilter filter) {
            return ai.entitiesInside(sphere, size, filter);
        }

        @Override
        @Nullable
        public WorldRef raycast(RayDirection direction, double distance, RayTarget target) {
            return ai.raycast(direction, distance, target);
        }

        @Override
        public void print(String message) {
            ai.print(message);
        }

        @Override
        public boolean fire(int cannon, int ticks) {
            return ai.fire(cannon, ticks);
        }

        @Override
        public void ceaseFire(int cannon) {
            ai.ceaseFire(cannon);
        }

        @Override
        public Aim aimGun(int cannon, Vector3dc target, double tolerance) {
            return ai.aimGun(cannon, target, tolerance);
        }

        @Override
        public Aim align(int cannon, Vector3dc target, double tolerance) {
            if (moved) {
                return Aim.TURNING; // something else is moving it this tick
            }
            moved = true;
            return ai.align(cannon, target, tolerance);
        }
    }
}
