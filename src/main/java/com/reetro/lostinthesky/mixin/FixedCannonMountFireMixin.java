package com.reetro.lostinthesky.mixin;

import com.reetro.lostinthesky.ai.CannonFiring;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rbasamoyai.createbigcannons.cannon_control.fixed_cannon_mount.FixedCannonMountBlock;

/** {@link CannonMountFireMixin} for fixed cannon mounts: their fire face reads as powered while the AI fires them. */
@Mixin(FixedCannonMountBlock.class)
public abstract class FixedCannonMountFireMixin {
    @Inject(method = "hasNeighborSignal", at = @At("HEAD"), cancellable = true)
    private void lostinthesky$aiFire(Level level, BlockState state, BlockPos pos, BooleanProperty property,
                                     CallbackInfoReturnable<Boolean> result) {
        if (property == FixedCannonMountBlock.FIRE_POWERED && CannonFiring.isFiring(level, pos)
                || property == FixedCannonMountBlock.ASSEMBLY_POWERED && CannonFiring.isHeld(level, pos)) {
            result.setReturnValue(true);
        }
    }
}
