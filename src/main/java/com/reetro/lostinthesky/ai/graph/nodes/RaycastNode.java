package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.Choice;
import com.reetro.lostinthesky.ai.graph.EventNode;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.OutputPort;
import com.reetro.lostinthesky.ai.graph.RayDirection;
import com.reetro.lostinthesky.ai.graph.RayTarget;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * An event: a straight line from the vehicle's middle, Distance long, one of its sides (turning with it). When
 * something of the chosen Trigger kind comes into the line, what's under On Hit runs, with it in Hit; when the line is
 * clear again, On Clear. Blocks are in the way of everything, so it's a line of sight; the vehicle itself, what's joined
 * to it and whoever is aboard don't count. Another entity or vehicle coming into the line fires On Hit again; a block
 * only once until it's clear (the line sweeps along a wall). Looks four times a second. {@code /shipcollision} draws it.
 */
public final class RaycastNode extends EventNode {
    private static final int HIT = 0;
    private static final int CLEAR = 1;
    /** Game ticks between looks. */
    private static final int EVERY = 5;

    private final Choice direction = choice("direction", "front", "back", "left", "right", "up", "down");
    private final Choice trigger = choice("trigger", "anything", "block", "player", "entity", "friendly_mob", "hostile_mob", "vehicle");
    private final VariablePort distance = variablePort("distance", VariableType.NUMBER);
    private final OutputPort hit = output("hit", VariableType.WORLD_REF, "hit");

    /** What the line hit when it last looked (see {@link #key}), null if nothing. */
    @Nullable
    private Object last;
    private int tick;

    public RaycastNode() {
        super("raycast");
        branchPins("hit", "clear");
        distance.value().setNumber(16.0);
    }

    @Override
    protected int poll(AiContext ai) {
        if (tick++ % EVERY != 0) {
            return -1;
        }
        GraphVariable length = distance.get(ai);
        WorldRef found = length == null ? null : ai.raycast(RayDirection.values()[direction.selected()], length.number(),
                RayTarget.values()[trigger.selected()]);
        Object key = found == null ? null : key(found);
        Object before = last;
        last = key;
        if (key != null && !key.equals(before)) {
            hit.value().setWorldRef(found);
            return HIT;
        }
        return key == null && before != null ? CLEAR : -1;
    }

    /** What tells one hit from another: an entity's UUID, a vehicle's block; any block is the same (a wall). */
    @Nullable
    private Object key(WorldRef ref) {
        return switch (ref.kind()) {
            case ENTITY -> ref.entity();
            case BLOCK -> trigger.selected() == RayTarget.VEHICLE.ordinal() || ref.label() != null && !ref.label().isEmpty()
                    ? List.of(ref.x(), ref.y(), ref.z()) : "block";
            case NOTHING -> null;
        };
    }
}
