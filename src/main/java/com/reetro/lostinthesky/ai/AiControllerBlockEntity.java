package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Drives whatever it's built into. This is only the block: {@link AiBrain} decides what to do, by its {@link AiType}'s
 * behavior tree and its {@link AiOrders}, and {@link AiVehicle} does it, with the controls linked to it
 * ({@link AiRedstoneEmitterBlock}s and {@link AiSpeedControllerBlockEntity}s). Needs rotation at its front to run;
 * without it, or off, its controls go to zero.
 */
public class AiControllerBlockEntity extends KineticBlockEntity implements BlockEntitySubLevelActor, MenuProvider {
    // Menu button ids (see AiControllerMenu#clickMenuButton).
    public static final int BUTTON_OFF = 0;
    public static final int BUTTON_FOLLOW = 1;
    public static final int BUTTON_STAY = 2;
    public static final int BUTTON_DISTANCE_DOWN = 3;
    public static final int BUTTON_DISTANCE_UP = 4;
    public static final int BUTTON_LEARN = 5;

    /** However slowly its shaft turns. Any slower and it would hardly get anywhere. */
    private static final double MIN_TOP_SPEED = 0.5;

    /** Controllers loaded on the client, for drawing link lines. */
    public static final Set<AiControllerBlockEntity> CLIENT_CONTROLLERS = Collections.newSetFromMap(new WeakHashMap<>());

    private final AiVehicle vehicle = new AiVehicle(this);
    private final AiBrain brain = new AiBrain(this, vehicle);

    /** Synced to an open menu. */
    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case 0 -> brain.orders.mode().ordinal();
                case 1 -> brain.orders.followDistance();
                case 2 -> isOnShip() ? 1 : 0;
                case 3 -> vehicle.links().size();
                case 4 -> vehicle.locked() ? 1 : 0;
                case 5 -> vehicle.canTurn() ? 1 : 0;
                case 6 -> brain.isOn() && vehicle.noWay() ? 1 : 0;
                case 7 -> isPowered() ? 1 : 0;
                case 8 -> vehicle.learning() ? vehicle.learned() : 0;
                case 9 -> vehicle.learnTotal();
                case 10 -> vehicle.canMove() ? 1 : 0;
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
        }

        @Override
        public int getCount() {
            return AiControllerMenu.DATA_COUNT;
        }
    };

    /** It was saved somewhere else, so an order to stay is for wherever it is now. */
    private boolean moved;

    public AiControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** True if this block sits on a Sable physics object. */
    public boolean isOnShip() {
        return vehicle.isOnShip();
    }

    /** The shaft at its front is turning (and not overstressed). */
    public boolean isPowered() {
        return getSpeed() != 0.0F;
    }

    /** How fast it may drive, in blocks a second: the faster its shaft turns, the faster. */
    double topSpeed() {
        double share = Math.abs(getSpeed()) / AllConfigs.server().kinetics.maxRotationSpeed.get();
        return Math.max(MIN_TOP_SPEED, Pilot.MAX_SPEED * Math.min(1.0, share));
    }

    // ---------------------------------------------------------------- linking

    public List<BlockPos> links() {
        return vehicle.links();
    }

    /** Blocks on this vehicle that can be linked. */
    public List<BlockPos> linkCandidates() {
        return vehicle.linkCandidates();
    }

    public boolean isLinkCandidate(BlockPos pos) {
        return vehicle.isLinkCandidate(pos);
    }

    /** Links or unlinks a control. Returns true if it's linked now; false if unlinked or the controller is full. */
    public boolean toggleLink(BlockPos pos) {
        return vehicle.toggleLink(pos);
    }

    // ---------------------------------------------------------------- orders

    public AiType aiType() {
        return brain.type();
    }

    /** Makes it a different kind of AI. */
    public void setAiType(AiType type) {
        brain.setType(type);
        vehicle.forgetRoute();
        setChanged();
    }

    void handleButton(ServerPlayer player, int id) {
        if (!isOnShip()) {
            return;
        }
        switch (id) {
            case BUTTON_OFF -> {
                brain.orders.off();
                vehicle.cancelLearning();
            }
            case BUTTON_FOLLOW -> brain.orders.follow(player.getUUID());
            case BUTTON_STAY -> brain.orders.stay(vehicle.controllerPosition());
            case BUTTON_DISTANCE_DOWN -> brain.orders.changeDistance(-AiOrders.DISTANCE_STEP);
            case BUTTON_DISTANCE_UP -> brain.orders.changeDistance(AiOrders.DISTANCE_STEP);
            case BUTTON_LEARN -> vehicle.startLearning();
            default -> {
                return;
            }
        }
        vehicle.forgetRoute();
        setChanged();
    }

    // ---------------------------------------------------------------- running

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double dt) {
        if (handle != null && handle.isValid()) {
            vehicle.setVelocity(handle);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (level != null && !level.isClientSide()) {
            if (moved && isOnShip()) {
                moved = false;
                brain.orders.moved(vehicle.controllerPosition());
                setChanged();
            }
            brain.tick();
        }
    }

    @Override
    public void initialize() {
        super.initialize();
        if (level != null && level.isClientSide()) {
            CLIENT_CONTROLLERS.add(this);
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        CLIENT_CONTROLLERS.remove(this);
    }

    @Override
    public void destroy() {
        super.destroy();
        if (level != null && !level.isClientSide()) {
            vehicle.allOff();
        }
    }

    // ---------------------------------------------------------------- menu

    /**
     * Server: whoever has its screen open, as only one player may at a time. Worked out from the open menus rather than
     * remembered, so it can't stay locked after a crash or a lost connection.
     */
    @Nullable
    ServerPlayer editor() {
        if (level == null || level.getServer() == null) {
            return null;
        }
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            if (player.containerMenu instanceof AiControllerMenu menu && menu.isFor(this) && menu.stillValid(player)) {
                return player;
            }
        }
        return null;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.lost_in_the_sky.ai_controller");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
        return new AiControllerMenu(containerId, inventory, this, data);
    }

    // ---------------------------------------------------------------- saving and sync

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        vehicle.write(tag, clientPacket);
        if (!clientPacket) {
            writeBrain(tag);
        }
    }

    /** What Create's schematics keep when they print it. */
    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        vehicle.write(tag, false);
        writeBrain(tag);
    }

    private void writeBrain(CompoundTag tag) {
        tag.putString("ai_type", brain.type().id().toString());
        tag.putLong("saved_at", worldPosition.asLong());
        if (moved) {
            tag.putBoolean("moved", true);
        }
        brain.orders.write(tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        vehicle.read(tag, clientPacket);
        if (!clientPacket) {
            brain.setType(AiTypes.byId(tag.getString("ai_type")));
            brain.orders.read(tag);
            moved = tag.getBoolean("moved")
                    || tag.contains("saved_at") && tag.getLong("saved_at") != worldPosition.asLong();
        }
    }
}
