package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.ai.ContraptionGrace;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import rbasamoyai.createbigcannons.cannon_control.contraption.PitchOrientedContraptionEntity;

/**
 * Create Big Cannons takes a mounted cannon apart whenever its mount isn't there (or isn't loaded yet). On a Sable ship
 * the cannon can load before the ship's blocks, and the blocks it puts back have nowhere to go. For the first few
 * seconds after it loads, it waits instead ({@link ContraptionGrace}).
 */
@Mixin(PitchOrientedContraptionEntity.class)
public abstract class MountedCannonGraceMixin {
    @WrapOperation(method = "tickContraption", at = @At(value = "INVOKE",
            target = "Lrbasamoyai/createbigcannons/cannon_control/contraption/PitchOrientedContraptionEntity;disassemble()V"))
    private void lostinthesky$waitForMount(PitchOrientedContraptionEntity entity, Operation<Void> original) {
        if (!ContraptionGrace.waiting(entity)) {
            original.call(entity);
        }
    }
}
