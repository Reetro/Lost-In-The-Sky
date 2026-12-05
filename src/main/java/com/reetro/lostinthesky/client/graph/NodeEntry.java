package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.NodeTypes;
import com.reetro.lostinthesky.ai.graph.nodes.CustomEventNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Something that can be added from the Nodes panel or the quick pick popup: a node type, or a Call Event for one of the
 * graph's Custom Events.
 *
 * @param event the Custom Event a Call Event made from this goes to, or null for an ordinary node
 */
record NodeEntry(NodeTypes.NodeType type, String title, @Nullable AiNode event) {
    /** Every type in the palette, and a "Call ..." for each Custom Event in the graph, by title. */
    static List<NodeEntry> all(GraphModel graph) {
        List<NodeEntry> made = new ArrayList<>();
        NodeTypes.NodeType call = null;
        for (NodeTypes.NodeType type : NodeTypes.all()) {
            if (type.listed()) {
                made.add(new NodeEntry(type, NodeText.title(type.type()).getString(), null));
            }
            if (type.type().equals("call_event")) {
                call = type;
            }
        }
        if (call != null) {
            for (AiNode node : graph.nodes()) {
                if (node instanceof CustomEventNode) {
                    made.add(new NodeEntry(call, "Call " + (node.title().isEmpty() ? "Event" : node.title()), node));
                }
            }
        }
        made.sort(Comparator.comparing(NodeEntry::title, String.CASE_INSENSITIVE_ORDER));
        return made;
    }
}
