package com.reetro.lostinthesky.ai.graph;

/** Where the tree starts. Every {@link GraphModel} has exactly one: it makes it itself. */
public final class RootNode extends AiNode {
    RootNode() {
        super("root", NodeKind.ROOT);
    }
}
