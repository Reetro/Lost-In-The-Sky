package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.Choice;
import com.reetro.lostinthesky.ai.graph.EntityFilter;
import com.reetro.lostinthesky.ai.graph.EventNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.OutputPort;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * An event: a box or a sphere around the vehicle, Size across. When an entity of the chosen kind comes into it, what's
 * under On Enter runs, with the entity in Entered; when one goes out of it (or dies, or unloads), On Leave, with it in
 * Left. Looks four times a second. {@code /shipcollision} shows the shapes.
 */
public final class CollisionNode extends EventNode {
    private static final int ENTER = 0;
    private static final int LEAVE = 1;
    /** Game ticks between looks. */
    private static final int EVERY = 5;

    private final Choice shape = choice("shape", "cube", "sphere");
    private final Choice trigger = choice("trigger", "player", "entity", "friendly_mob", "hostile_mob");
    private final VariablePort size = variablePort("size", VariableType.VECTOR3);
    private final OutputPort entered = output("entered", VariableType.WORLD_REF, "enter");
    private final OutputPort left = output("left", VariableType.WORLD_REF, "leave");

    /** Who was inside when it last looked. */
    private Map<UUID, WorldRef> inside = new HashMap<>();
    /** Comings and goings not yet answered: one a tick. */
    private final ArrayDeque<Object[]> news = new ArrayDeque<>();
    private int tick;

    public CollisionNode() {
        super("collision");
        branchPins("enter", "leave");
        size.value().setVector(16.0, 16.0, 16.0);
    }

    @Override
    protected int poll(AiContext ai) {
        if (tick++ % EVERY == 0) {
            look(ai);
        }
        Object[] next = news.poll();
        if (next == null) {
            return -1;
        }
        int branch = (int) next[0];
        (branch == ENTER ? entered : left).value().setWorldRef((WorldRef) next[1]);
        return branch;
    }

    private void look(AiContext ai) {
        GraphVariable wanted = size.get(ai);
        if (wanted == null) {
            return;
        }
        Map<UUID, WorldRef> now = new HashMap<>();
        for (WorldRef ref : ai.entitiesInside(shape.selected() == 1, wanted.vector(),
                EntityFilter.values()[trigger.selected()])) {
            if (ref.entity() != null) {
                now.put(ref.entity(), ref);
            }
        }
        for (Map.Entry<UUID, WorldRef> entry : now.entrySet()) {
            if (!inside.containsKey(entry.getKey())) {
                news.add(new Object[]{ENTER, entry.getValue()});
            }
        }
        for (Map.Entry<UUID, WorldRef> entry : inside.entrySet()) {
            if (!now.containsKey(entry.getKey())) {
                news.add(new Object[]{LEAVE, entry.getValue()});
            }
        }
        inside = now;
    }
}
