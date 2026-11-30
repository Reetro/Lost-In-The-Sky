package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.tree.Behavior;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Runs a controller's behavior tree, and is what its behaviors get to work with. */
public final class AiBrain {
    private final AiControllerBlockEntity controller;
    final AiVehicle vehicle;
    final AiOrders orders = new AiOrders();
    private AiType type;
    private Behavior<AiBrain> root;

    AiBrain(AiControllerBlockEntity controller, AiVehicle vehicle) {
        this.controller = controller;
        this.vehicle = vehicle;
        setType(AiTypes.COMPANION);
    }

    AiType type() {
        return type;
    }

    /** Makes it a different kind of AI. It forgets what it was doing, but not its orders or what it learned. */
    void setType(AiType type) {
        this.type = type;
        root = AiBehaviors.root(type.task().get());
    }

    void tick() {
        vehicle.update(level());
        root.tick(this);
        vehicle.output(level());
    }

    /** Has something to do. */
    boolean isOn() {
        return !type.takesOrders() || orders.mode() != AiOrders.Mode.OFF;
    }

    /** It's on a vehicle and has power and something to do. */
    boolean canRun() {
        return vehicle.isOnShip() && controller.isPowered() && (isOn() || vehicle.learning());
    }

    ServerLevel level() {
        return (ServerLevel) controller.getLevel();
    }

    BlockPos pos() {
        return controller.getBlockPos();
    }

    /** Tells whoever is watching routes why there's none. */
    void explain(String reason, Object... values) {
        AiPathDebug.explain(level(), reason, values);
    }

    /** Something saved has changed. */
    void changed() {
        controller.setChanged();
    }
}
