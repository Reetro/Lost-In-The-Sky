package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.ai.CannonFiring;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlock;

/**
 * While an AI Controller's Fire node is firing a cannon mount ({@link CannonFiring}), the mount sees a full redstone
 * signal on its fire face, as real redstone there would give it; and while it's linked to one, on its assembly face, so its
 * cannon stays assembled.
 */
@Mixin(CannonMountBlock.class)
public abstract class CannonMountFireMixin {
    @Inject(method = "hasNeighborSignal", at = @At("HEAD"), cancellable = true)
    private void lostinthesky$aiFire(Level level, BlockState state, BlockPos pos, BooleanProperty property,
                                     CallbackInfoReturnable<Boolean> result) {
        if (property == CannonMountBlock.FIRE_POWERED && CannonFiring.isFiring(level, pos)
                || property == CannonMountBlock.ASSEMBLY_POWERED && CannonFiring.isHeld(level, pos)) {
            result.setReturnValue(true);
        }
    }

    /** How strong the fire signal is (the tick reads it from the fire face): full while the AI fires it. */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getSignal(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)I"))
    private int lostinthesky$aiFirePower(ServerLevel level, BlockPos neighbour, Direction direction, Operation<Integer> original,
                                         BlockState state, ServerLevel tickLevel, BlockPos pos, RandomSource random) {
        return CannonFiring.isFiring(level, pos) ? 15 : original.call(level, neighbour, direction);
    }
}
