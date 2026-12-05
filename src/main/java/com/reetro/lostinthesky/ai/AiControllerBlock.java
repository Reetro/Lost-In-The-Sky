package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Put it on a Sable physics object, turn the shaft at its front, link it some controls and right-click it to open
 * its graph editor. The side that takes power is the vehicle's front. It faces the player who places the block.
 */
public class AiControllerBlock extends HorizontalKineticBlock implements IBE<AiControllerBlockEntity> {
    public AiControllerBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(HORIZONTAL_FACING, Direction.NORTH));
    }

    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face == state.getValue(HORIZONTAL_FACING);
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(HORIZONTAL_FACING).getAxis();
    }

    @Override
    public Class<AiControllerBlockEntity> getBlockEntityClass() {
        return AiControllerBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends AiControllerBlockEntity> getBlockEntityType() {
        return AiBlocks.AI_CONTROLLER_BE.get();
    }

    /** With an AI Remote: links the remote to this controller, instead of opening it. */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (!stack.is(AiBlocks.AI_REMOTE.get())) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide()) {
            AiRemoteItem.link(stack, level, pos);
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_remote.linked"), true);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof AiControllerBlockEntity controller) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        controller.openEditor(serverPlayer, false);
        return InteractionResult.CONSUME;
    }
}
