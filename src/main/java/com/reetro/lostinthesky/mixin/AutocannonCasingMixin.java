package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.reetro.lostinthesky.ai.CannonFiring;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import rbasamoyai.createbigcannons.cannon_control.contraption.MountedAutocannonContraption;
import rbasamoyai.createbigcannons.cannon_control.contraption.PitchOrientedContraptionEntity;
import rbasamoyai.createbigcannons.munitions.autocannon.AutocannonAmmoItem;

/**
 * Autocannons on ships spawned by {@code /spawnship} drop no spent casings (an enemy ship firing bursts would litter the
 * ground: CBC throws one out per shot only if the round has a spent item, so here there's none,
 * {@link CannonFiring#noCasings}). They fire what's in their breech like any autocannon (2026-12-23, Justin: spawned
 * ships need an ammo container, usually the Endless Ammo Container, {@code EndlessAmmo}; they used to fire free AP
 * rounds). Players' own ships keep CBC's behaviour.
 */
@Mixin(MountedAutocannonContraption.class)
public abstract class AutocannonCasingMixin {
    @WrapOperation(method = "fireShot", at = @At(value = "INVOKE",
            target = "Lrbasamoyai/createbigcannons/munitions/autocannon/AutocannonAmmoItem;getSpentItem(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack lostinthesky$noCasingsOnSpawnedShips(AutocannonAmmoItem round, ItemStack stack,
                                                          Operation<ItemStack> original,
                                                          @Local(argsOnly = true) PitchOrientedContraptionEntity entity) {
        if (entity.getController() instanceof BlockEntity mount && mount.getLevel() != null
                && CannonFiring.noCasings(mount.getLevel(), mount.getBlockPos())) {
            return ItemStack.EMPTY;
        }
        return original.call(round, stack);
    }
}
