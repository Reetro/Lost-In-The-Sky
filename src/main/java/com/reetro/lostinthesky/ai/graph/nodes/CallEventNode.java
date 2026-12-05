package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.tree.Status;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Calls one Custom Event, the one it's made from (each Custom Event in a graph is in the Nodes panel as "Call" and its
 * name), like a task: runs what's under the event's On Call, left to right like a Sequence, right here, and answers what
 * they do. Running while they run; stopped (an If switching sides, say), they stop too. Fails if its event has been
 * deleted. It points at the event node itself, so renaming the event doesn't break it.
 */
public final class CallEventNode extends AiNode {
    /** Calls inside calls at most: an event that calls itself would never end. */
    private static final int MAX_DEPTH = 16;
    private static int depth;

    private List<AiNode> body = List.of();
    private int at;

    public CallEventNode() {
        super("call_event", NodeKind.TASK);
    }

    /** Only made from a Custom Event, in the Nodes panel. */
    @Override
    public boolean inPalette() {
        return false;
    }

    @Nullable
    @Override
    public String shownTitle() {
        AiNode event = linked();
        return event == null ? null : "Call " + (event.title().isEmpty() ? "Event" : event.title());
    }

    @Override
    protected void onStart(AiContext ai) {
        AiNode event = linked();
        body = event instanceof CustomEventNode ? childrenOf(event, 0) : List.of();
        at = 0;
    }

    @Override
    protected Status execute(AiContext ai) {
        if (!(linked() instanceof CustomEventNode) || depth >= MAX_DEPTH) {
            return Status.FAILURE;
        }
        depth++;
        try {
            while (at < body.size()) {
                Status status = body.get(at).run(ai);
                if (status != Status.SUCCESS) {
                    return status;
                }
                at++;
            }
            return Status.SUCCESS;
        } finally {
            depth--;
        }
    }

    @Override
    protected void onStop(AiContext ai) {
        for (AiNode node : body) {
            node.stop(ai);
        }
    }

    /** What's running under it now, for {@code /shipnode}. */
    @Nullable
    @Override
    public AiNode runningInside() {
        return body.stream().filter(AiNode::isRunning).findFirst().orElse(null);
    }
}
