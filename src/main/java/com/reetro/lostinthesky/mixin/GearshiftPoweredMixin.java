package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.ai.CreateControls;
import com.simibubi.create.content.kinetics.transmission.ClutchBlock;
import com.simibubi.create.content.kinetics.transmission.GearshiftBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A Gearshift or Clutch linked to an AI controller reads as powered while the AI has it on, as if a lever were next to it
 * ({@link CreateControls}). Both look at their power in {@code neighborChanged}, each in its own.
 */
@Mixin({GearshiftBlock.class, ClutchBlock.class})
public abstract class GearshiftPoweredMixin {
    @WrapOperation(method = "neighborChanged",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;hasNeighborSignal(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean lostinthesky$aiPowered(Level level, BlockPos pos, Operation<Boolean> original) {
        return original.call(level, pos) || CreateControls.isOn(level, pos);
    }
}
