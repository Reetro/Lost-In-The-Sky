package com.reetro.lostinthesky.ship;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * The ship brain: put it on a Sable physics object (an assembled airship) and right-click it to give the
 * ship orders. The work is done by {@link ShipBrainBlockEntity}; off a ship the block does nothing.
 */
public class ShipBrainBlock extends Block implements EntityBlock {
    public static final MapCodec<ShipBrainBlock> CODEC = simpleCodec(ShipBrainBlock::new);

    public ShipBrainBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ShipBrainBlockEntity(pos, state);
    }

    @Nullable
    @Override
    @SuppressWarnings("unchecked")
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || type != ShipBrains.SHIP_BRAIN_BE.get()) {
            return null;
        }
        return (BlockEntityTicker<T>) (BlockEntityTicker<ShipBrainBlockEntity>) ShipBrainBlockEntity::serverTick;
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return true;
    }

    /** The signal it works its burners and steam vents with. */
    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return level.getBlockEntity(pos) instanceof ShipBrainBlockEntity brain ? brain.signal() : 0;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide() && level.getBlockEntity(pos) instanceof ShipBrainBlockEntity brain) {
            brain.stopSignal();
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof ShipBrainBlockEntity brain) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        if (!brain.isOnShip()) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ship_brain.not_on_ship"), true);
            return InteractionResult.CONSUME;
        }
        serverPlayer.openMenu(brain, buf -> buf.writeBlockPos(pos));
        return InteractionResult.CONSUME;
    }
}
