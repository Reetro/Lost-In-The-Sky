package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.GraphRunner;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import com.reetro.lostinthesky.ai.tree.Behavior;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Runs a controller, and is what graph nodes get to work with ({@link AiContext}). Decides nothing itself: what it does
 * is up to its graph, run by the controller's {@link GraphRunner} as {@link AiBehaviors#root}'s task. On any tick the
 * graph doesn't drive the vehicle (no graph, nothing under the root, or a node that doesn't move it) it holds still, so
 * the controls never stay where they were and carry it off.
 */
public final class AiBrain implements AiContext {
    private final AiControllerBlockEntity controller;
    final AiVehicle vehicle;
    private final Behavior<AiBrain> root = AiBehaviors.root(AiBehaviors.runGraph());
    /** Something drove the vehicle this tick. */
    private boolean drove;
    /** What happened on the last tick, for {@code /shipai}. */
    private String last = "nothing yet";
    private String lastDrive = "";
    /** Switched on with the editor's On/Off button. */
    private boolean enabled;

    AiBrain(AiControllerBlockEntity controller, AiVehicle vehicle) {
        this.controller = controller;
        this.vehicle = vehicle;
    }

    void tick() {
        vehicle.update(level());
        root.tick(this);
        vehicle.output(level());
    }

    boolean isOn() {
        return enabled;
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** It's on a vehicle and has power and something to do. */
    boolean canRun() {
        return vehicle.isOnShip() && controller.isPowered() && enabled;
    }

    ServerLevel level() {
        return (ServerLevel) controller.getLevel();
    }

    BlockPos pos() {
        return controller.getBlockPos();
    }

    /** Tells whoever is watching routes why there's none. */
    void explain(String reason, Object... values) {
        last = reason;
        AiPathDebug.explain(level(), reason, values);
    }

    String lastReport() {
        return last;
    }

    /** How far players see what the ship's AI is up to. */
    private static final double TELL_DISTANCE = 32.0;

    /**
     * Shows players near the ship a message above their hotbar ({@code message.lost_in_the_sky.ai.<key>}). Repeated
     * messages go out once a second, so call it every tick for as long as it's true; "learned" goes out at once.
     */
    void tellNearby(String key, Object... values) {
        if (!key.equals("learned") && level().getGameTime() % 20 != 0) {
            return;
        }
        Vector3d at = vehicle.controllerPosition();
        Component message = Component.translatable("message.lost_in_the_sky.ai." + key, values);
        for (ServerPlayer player : level().players()) {
            if (!player.isSpectator() && player.distanceToSqr(at.x, at.y, at.z) <= TELL_DISTANCE * TELL_DISTANCE) {
                player.displayClientMessage(message, true);
            }
        }
    }

    /** Something saved has changed. */
    void changed() {
        controller.setChanged();
    }

    // ---------------------------------------------------------------- for nodes

    /** A tick of the controller's graph, holding still if it didn't drive. */
    void runGraph() {
        drove = false;
        lastDrive = "";
        var status = controller.runner().tick(this);
        if (!drove) {
            vehicle.holdStill();
        }
        last = "graph " + status + (drove ? lastDrive : ", nothing drove it: held still");
    }

    /** Whatever the graph was doing stops; it starts from its root next time. */
    void stopGraph() {
        controller.runner().stop(this);
    }

    @Nullable
    @Override
    public GraphVariable variable(int index) {
        return controller.runner().variable(index);
    }

    @Override
    public void holdStill() {
        drove = true;
        vehicle.holdStill();
    }

    @Override
    public boolean driveTo(Vector3dc goal, double range, Vector3dc target) {
        drove = true;
        boolean there = vehicle.driveTo(level(), goal, range);
        Vector3d from = vehicle.controllerPosition();
        lastDrive = String.format(java.util.Locale.ROOT, ", driving to %.0f %.0f %.0f (%.0f blocks away, range %.0f)%s%s",
                goal.x(), goal.y(), goal.z(), from.distance(goal.x(), goal.y(), goal.z()), range, there ? ", there" : "",
                vehicle.noWay() ? ", no way found" : "");
        AiPathDebug.send(level(), pos(), vehicle.navigator(), new Vector3d(target));
        return there;
    }

    @Nullable
    @Override
    public Vector3dc locate(WorldRef ref) {
        return switch (ref.kind()) {
            case NOTHING -> null;
            case BLOCK -> {
                // A block on a ship is kept by where it is in its plot: find where that is in the world now.
                Vector3d center = new Vector3d(ref.x() + 0.5, ref.y() + 0.5, ref.z() + 0.5);
                SubLevel ship = Sable.HELPER.getContaining(level(), new BlockPos(ref.x(), ref.y(), ref.z()));
                yield ship == null ? center : ship.logicalPose().transformPosition(center);
            }
            case ENTITY -> {
                Entity entity = entity(ref);
                yield entity == null ? null : new Vector3d(entity.getX(), entity.getY(), entity.getZ());
            }
        };
    }

    @Override
    public boolean isAboard(WorldRef ref) {
        Entity entity = entity(ref);
        return entity != null && vehicle.carries(entity);
    }

    @Nullable
    private Entity entity(WorldRef ref) {
        if (ref.kind() != WorldRef.Kind.ENTITY || ref.entity() == null) {
            return null;
        }
        Entity entity = level().getEntity(ref.entity());
        return entity == null || !entity.isAlive() || entity instanceof Player player && player.isSpectator() ? null : entity;
    }
}
