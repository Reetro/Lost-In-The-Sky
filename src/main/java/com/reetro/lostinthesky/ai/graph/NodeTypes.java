package com.reetro.lostinthesky.ai.graph;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Nullable;

/** The nodes there are, apart from the root. Filled by {@code NodeScanner} when the game starts; nobody adds to it by hand. */
public final class NodeTypes {
    private static final Pattern TYPE = Pattern.compile("([a-z0-9_]{1,50}:)?[a-z0-9_]{1,50}");

    /** @param factory makes a new one each time */
    /** @param listed it's in the Nodes panel ({@link AiNode#inPalette()}) */
    public record NodeType(String type, NodeKind kind, Supplier<AiNode> factory, boolean listed) {
    }

    private static volatile Map<String, NodeType> types = Map.of();

    private NodeTypes() {
    }

    /** Makes one to see what it is. */
    static NodeType of(Supplier<AiNode> factory) {
        AiNode example = factory.get();
        if (example.type() == null || !TYPE.matcher(example.type()).matches()) {
            throw new IllegalArgumentException("bad type \"" + example.type() + "\"");
        }
        if (example.kind() == null || example.kind() == NodeKind.ROOT) { // the graph makes its own
            throw new IllegalArgumentException("bad kind " + example.kind());
        }
        return new NodeType(example.type(), example.kind(), factory, example.kind().listed() && example.inPalette());
    }

    /** Answers the one already there instead if its type is taken. */
    @Nullable
    public static synchronized NodeType register(Supplier<AiNode> factory) {
        NodeType added = of(factory);
        NodeType taken = types.get(added.type());
        if (taken == null) {
            Map<String, NodeType> more = new TreeMap<>(types);
            more.put(added.type(), added);
            types = Collections.unmodifiableMap(more);
        }
        return taken;
    }

    public static Collection<NodeType> all() {
        return types.values();
    }

    /** A new node, or null if there's no such type. */
    @Nullable
    public static AiNode create(String type) {
        NodeType found = types.get(type);
        return found == null ? null : found.factory().get();
    }
}
