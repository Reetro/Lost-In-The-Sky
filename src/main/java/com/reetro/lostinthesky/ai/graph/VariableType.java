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
    WORLD_REF;

    /** For translations. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
