package com.reetro.lostinthesky.ai.graph;

import java.util.Locale;

/** Why something couldn't be read as a graph. */
public final class GraphFormatException extends Exception {
    public enum Reason {
        /** Not a graph at all. */
        NOT_A_GRAPH,
        /** Part of it is missing or changed, as when only half a code was copied. */
        DAMAGED,
        /** Made by a later version of the mod, or with nodes this one doesn't have. */
        UNKNOWN,
        /** More than a graph may have. */
        TOO_BIG;

        /** For translations. */
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final Reason reason;

    GraphFormatException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
