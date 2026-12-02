package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;
import org.jetbrains.annotations.Nullable;

/**
 * The execution engine: runs one graph, a tick at a time, from its {@link RootNode}. When the root is done the graph
 * starts over on the next tick. Plain Java, so graphs can be run outside the game.
 *
 * <p>Each graph has its own node objects, so loading the same graph into two runners would share their state: give each
 * its own copy ({@link GraphFormat#read}).
 */
public final class GraphRunner {
    @Nullable
    private GraphModel graph;

    /**
     * Runs this graph from now on, from its start. Whatever the last one was doing is stopped first.
     *
     * @param graph null for none
     */
    public void load(@Nullable GraphModel graph, AiContext ai) {
        stop(ai);
        this.graph = graph;
        if (graph != null) {
            for (AiNode node : graph.nodes()) {
                // Fixed for as long as it runs: moving nodes on the canvas changes the order only once it's loaded again.
                node.children = graph.children(node);
            }
        }
    }

    @Nullable
    public GraphModel graph() {
        return graph;
    }

    /**
     * A tick of the graph. {@link Status#RUNNING} while something is under way, otherwise how this run of the tree ended
     * (the next tick starts it over). {@link Status#FAILURE} if there's no graph.
     */
    public Status tick(AiContext ai) {
        return graph == null ? Status.FAILURE : graph.root().run(ai);
    }

    /** Stops whatever is running, so the next tick starts from the root. */
    public void stop(AiContext ai) {
        if (graph != null) {
            graph.root().stop(ai);
        }
    }

    /** The graph's variable at this index, or null. */
    @Nullable
    public GraphVariable variable(int index) {
        return graph == null || index < 0 || index >= graph.variables().size() ? null : graph.variables().get(index);
    }
}
