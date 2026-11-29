package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.ship.BrainSignal;
import dev.eriksonn.aeronautics.content.blocks.hot_air.hot_air_burner.HotAirBurnerBlockEntity;
import dev.eriksonn.aeronautics.content.blocks.hot_air.steam_vent.SteamVentBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A burner or vent linked to a ship brain reads the brain's redstone signal, wherever on the ship it is. */
@Mixin({HotAirBurnerBlockEntity.class, SteamVentBlockEntity.class})
public abstract class GasSignalMixin {
    @WrapOperation(method = {"updateSignal()V", "updateRawSignal()Z"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getBestNeighborSignal(Lnet/minecraft/core/BlockPos;)I"))
    private int lostinthesky$brainSignal(Level level, BlockPos pos, Operation<Integer> original) {
        return BrainSignal.read(this, original.call(level, pos));
    }
}
