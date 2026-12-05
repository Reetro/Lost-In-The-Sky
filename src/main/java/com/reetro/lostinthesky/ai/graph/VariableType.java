package com.reetro.lostinthesky.ai.graph;

import java.util.Locale;

/** What a {@link GraphVariable} holds. Saved by position in this list: add new ones at the end, never reorder. */
public enum VariableType {
    BOOLEAN,
    VECTOR3,
    /** A double. */
    NUMBER,
    STRING,
    /** Something in the world: an entity (player, mob) or a block. See {@link WorldRef}. */
    WORLD_REF,
    /**
     * Only for pins: anything fits (a wildcard). A value going through one keeps its own type. Never a variable's type.
     * No node has one now (Call Event and Custom Event did, briefly); kept so graphs saved then still load.
     */
    ANY;

    /** Something of type {@code from} can go into a pin of this type. */
    public boolean accepts(VariableType from) {
        return this == ANY || from == ANY || this == from;
    }

    /** For translations. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
