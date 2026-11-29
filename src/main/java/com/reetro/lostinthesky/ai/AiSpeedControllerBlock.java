package com.reetro.lostinthesky.ai;

import com.simibubi.create.content.kinetics.base.RotatedPillarKineticBlock;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Goes in line with a shaft: rotation in one end, out the other at the speed an AI controller sets. */
public class AiSpeedControllerBlock extends RotatedPillarKineticBlock implements IBE<AiSpeedControllerBlockEntity> {
    public AiSpeedControllerBlock(Properties properties) {
        super(properties);
    }

    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face.getAxis() == state.getValue(AXIS);
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(AXIS);
    }

    @Override
    public Class<AiSpeedControllerBlockEntity> getBlockEntityClass() {
        return AiSpeedControllerBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends AiSpeedControllerBlockEntity> getBlockEntityType() {
        return AiBlocks.AI_SPEED_CONTROLLER_BE.get();
    }
}
