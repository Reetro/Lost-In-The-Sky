package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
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

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof AiControllerBlockEntity controller) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        if (!controller.isOnShip()) {
            player.displayClientMessage(Component.translatable("message.lost_in_the_sky.ai_controller.not_on_ship"), true);
            return InteractionResult.CONSUME;
        }
        ServerPlayer editor = controller.editor();
        if (editor != null && editor != serverPlayer) {
            player.displayClientMessage(
                    Component.translatable("message.lost_in_the_sky.ai_controller.in_use", editor.getDisplayName()), true);
            return InteractionResult.CONSUME;
        }
        serverPlayer.openMenu(controller, buf -> {
            buf.writeBlockPos(pos);
            buf.writeByteArray(controller.graph());
        });
        return InteractionResult.CONSUME;
    }
}
