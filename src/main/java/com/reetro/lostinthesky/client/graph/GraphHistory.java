package com.reetro.lostinthesky.client.graph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Undo and redo for the editor: the graph as it was after each change, as {@code GraphFormat} bytes. The editor calls
 * {@link #record} whenever nothing is half done (no drag, no typing), so a whole drag or a whole edit is one step.
 */
final class GraphHistory {
    /** Steps kept; the oldest go first. */
    static final int MAX_STEPS = 100;

    private final List<byte[]> states = new ArrayList<>();
    /** Where in {@link #states} the graph is now. */
    private int at = -1;

    /** Remembers the graph as it is, if it changed. Anything that was undone can't be redone after a new change. */
    void record(byte[] state) {
        if (at >= 0 && Arrays.equals(states.get(at), state)) {
            return;
        }
        while (states.size() > at + 1) {
            states.remove(states.size() - 1);
        }
        states.add(state);
        if (states.size() > MAX_STEPS) {
            states.remove(0);
        }
        at = states.size() - 1;
    }

    boolean canUndo() {
        return at > 0;
    }

    boolean canRedo() {
        return at < states.size() - 1;
    }

    /** The graph as it was before the last change, or null if there's nothing to undo. */
    @Nullable
    byte[] undo() {
        return canUndo() ? states.get(--at) : null;
    }

    /** The graph as it was before the last undo, or null if there's nothing to redo. */
    @Nullable
    byte[] redo() {
        return canRedo() ? states.get(++at) : null;
    }
}
