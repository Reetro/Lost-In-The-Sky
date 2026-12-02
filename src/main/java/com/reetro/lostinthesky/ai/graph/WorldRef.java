package com.reetro.lostinthesky.ai.graph;

import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Something in the world a graph can point at: an entity (kept by its UUID, so it's found again after it reloads) or a
 * block position. Says nothing about whether it's there now; {@link AiContext#locate} finds out.
 *
 * @param label what to show for it in the editor, such as a player's name
 */
public record WorldRef(Kind kind, @Nullable UUID entity, int x, int y, int z, String label) {
    public enum Kind {
        NOTHING, ENTITY, BLOCK
    }

    public static final WorldRef NOTHING = new WorldRef(Kind.NOTHING, null, 0, 0, 0, "");

    public static WorldRef entity(UUID entity, String label) {
        return new WorldRef(Kind.ENTITY, entity, 0, 0, 0, label);
    }

    public static WorldRef block(int x, int y, int z) {
        return new WorldRef(Kind.BLOCK, null, x, y, z, x + ", " + y + ", " + z);
    }

    public boolean isSet() {
        return kind != Kind.NOTHING;
    }
}
