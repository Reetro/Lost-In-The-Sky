package com.reetro.lostinthesky.ai.graph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A graph. Always has exactly one {@link RootNode}. */
public final class GraphModel {
    /** Above the middle, leaving room for the tree under it. */
    private static final int ROOT_Y = -48;

    private final RootNode root = new RootNode();
    private final List<AiNode> nodes = new ArrayList<>();

    /** A new graph, with only a root. */
    public GraphModel() {
        root.moveTo(0, ROOT_Y);
        nodes.add(root);
    }

    public RootNode root() {
        return root;
    }

    /** All of them, the ones drawn on top last. */
    public List<AiNode> nodes() {
        return Collections.unmodifiableList(nodes);
    }

    /** False if it can't be added: it's in the graph already, is another root, or the graph is full. */
    public boolean add(AiNode node, int x, int y) {
        if (node instanceof RootNode || nodes.contains(node) || nodes.size() >= GraphFormat.MAX_NODES) {
            return false;
        }
        node.moveTo(x, y);
        nodes.add(node);
        return true;
    }

    /** False if it can't be removed: it isn't in the graph, or is the root. */
    public boolean remove(AiNode node) {
        return node != root && nodes.remove(node);
    }
}
