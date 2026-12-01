package com.reetro.lostinthesky.ai;

import dev.ryanhcode.sable.Sable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The AI controller's order screen. No slots: the buttons go through vanilla's menu button click
 * ({@link #clickMenuButton}) and the state comes back through {@link ContainerData}.
 * It only stays open while the controller is still on a physics object and the player is in reach.
 */
public class AiControllerMenu extends AbstractContainerMenu {
    public static final int DATA_COUNT = 11;
    private static final double MAX_REACH_SQR = 8.0 * 8.0;

    @Nullable
    private final AiControllerBlockEntity controller; // server side only
    private final BlockPos pos;
    private final ContainerData data;

    /** Client side, from the open-menu packet. */
    public AiControllerMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf buf) {
        super(AiBlocks.AI_CONTROLLER_MENU.get(), containerId);
        this.controller = null;
        this.pos = buf.readBlockPos();
        this.data = new SimpleContainerData(DATA_COUNT);
        addDataSlots(data);
    }

    /** Server side. */
    public AiControllerMenu(int containerId, Inventory inventory, AiControllerBlockEntity controller, ContainerData data) {
        super(AiBlocks.AI_CONTROLLER_MENU.get(), containerId);
        this.controller = controller;
        this.pos = controller.getBlockPos();
        this.data = data;
        addDataSlots(data);
    }

    public AiOrders.Mode mode() {
        return AiOrders.Mode.byId(data.get(0));
    }

    public int followDistance() {
        return data.get(1);
    }

    public boolean onShip() {
        return data.get(2) != 0;
    }

    public int linkCount() {
        return data.get(3);
    }

    public boolean locked() {
        return data.get(4) != 0;
    }

    public boolean canTurn() {
        return data.get(5) != 0;
    }

    public boolean noWay() {
        return data.get(6) != 0;
    }

    public boolean powered() {
        return data.get(7) != 0;
    }

    /** Which control it's learning, from 1, or 0 if it isn't. */
    public int learning() {
        return data.get(8);
    }

    public int learnTotal() {
        return data.get(9);
    }

    public boolean canMove() {
        return data.get(10) != 0;
    }

    /** Server side: it's this controller's. */
    boolean isFor(AiControllerBlockEntity other) {
        return controller == other;
    }

    public BlockPos pos() {
        return pos;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (controller == null || !(player instanceof ServerPlayer serverPlayer) || !controller.isOnShip()) {
            return false;
        }
        controller.handleButton(serverPlayer, id);
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        if (controller == null) {
            return true;
        }
        if (!player.isAlive() || controller.isRemoved() || controller.getLevel() != player.level() || !controller.isOnShip()) {
            return false;
        }
        // The block lives in Sable's plot far away; measure to where the ship actually is.
        return Sable.HELPER.distanceSquaredWithSubLevels(player.level(), player.position(), Vec3.atCenterOf(pos)) <= MAX_REACH_SQR;
    }
}
