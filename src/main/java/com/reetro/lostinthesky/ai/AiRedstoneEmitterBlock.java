package com.reetro.lostinthesky.ai;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Gives out the redstone signal an {@link AiControllerBlockEntity} sets, on every side. */
public class AiRedstoneEmitterBlock extends Block {
    public static final MapCodec<AiRedstoneEmitterBlock> CODEC = simpleCodec(AiRedstoneEmitterBlock::new);
    public static final IntegerProperty POWER = BlockStateProperties.POWER;

    public AiRedstoneEmitterBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(POWER, 0));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWER);
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return true;
    }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return state.getValue(POWER);
    }

    static void set(Level level, BlockPos pos, int power) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof AiRedstoneEmitterBlock && state.getValue(POWER) != power) {
            level.setBlock(pos, state.setValue(POWER, power), UPDATE_ALL);
        }
    }
}
