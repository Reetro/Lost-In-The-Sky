package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.ai.ContraptionGrace;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Create deletes a bearing's contraption (propeller blades, windmill sails) the moment its bearing's position is loaded
 * but has no bearing in it. On a Sable ship the contraption can load a moment before the ship's blocks, and lose its
 * propeller for good. For the first few seconds after it loads, it waits instead ({@link ContraptionGrace}).
 */
@Mixin(ControlledContraptionEntity.class)
public abstract class ControlledContraptionGraceMixin {
    @WrapOperation(method = "tickContraption", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/contraptions/ControlledContraptionEntity;discard()V"))
    private void lostinthesky$waitForController(ControlledContraptionEntity entity, Operation<Void> original) {
        if (!ContraptionGrace.waiting(entity)) {
            original.call(entity);
        }
    }
}
