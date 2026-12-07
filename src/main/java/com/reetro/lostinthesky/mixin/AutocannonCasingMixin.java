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
import rbasamoyai.createbigcannons.cannons.autocannon.breech.AbstractAutocannonBreechBlockEntity;
import rbasamoyai.createbigcannons.munitions.autocannon.AutocannonAmmoItem;

/**
 * Autocannons on ships spawned by {@code /spawnship} drop no spent casings (an enemy ship firing bursts would litter the
 * ground: CBC throws one out per shot only if the round has a spent item, so here there's none,
 * {@link CannonFiring#noCasings}) and need no ammo box: every shot is {@link CannonFiring#freeRound}, an AP cartridge,
 * instead of a round from the breech, and any ammo they have is left alone. Players' own ships keep CBC's behaviour.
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

    @WrapOperation(method = "fireShot", at = @At(value = "INVOKE",
            target = "Lrbasamoyai/createbigcannons/cannons/autocannon/breech/AbstractAutocannonBreechBlockEntity;extractNextInput()Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack lostinthesky$freeAmmoOnSpawnedShips(AbstractAutocannonBreechBlockEntity breech,
                                                         Operation<ItemStack> original,
                                                         @Local(argsOnly = true) PitchOrientedContraptionEntity entity) {
        if (entity.getController() instanceof BlockEntity mount && mount.getLevel() != null) {
            ItemStack free = CannonFiring.freeRound(mount.getLevel(), mount.getBlockPos());
            if (free != null) {
                return free;
            }
        }
        return original.call(breech);
    }
}
