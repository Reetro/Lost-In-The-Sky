package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.ship.BrainSignal;
import dev.eriksonn.aeronautics.content.blocks.hot_air.hot_air_burner.HotAirBurnerBlock;
import dev.eriksonn.aeronautics.content.blocks.hot_air.hot_air_burner.HotAirBurnerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The "is it powered" half of {@link GasSignalMixin}: the burner's state, and whether its flame is lit. */
@Mixin({HotAirBurnerBlockEntity.class, HotAirBurnerBlock.class})
public abstract class BurnerPoweredMixin {
    @WrapOperation(method = {"updateSignal()V", "neighborChanged"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;hasNeighborSignal(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean lostinthesky$brainPower(Level level, BlockPos pos, Operation<Boolean> original) {
        return BrainSignal.read(level.getBlockEntity(pos), original.call(level, pos) ? 15 : 0) > 0;
    }
}
