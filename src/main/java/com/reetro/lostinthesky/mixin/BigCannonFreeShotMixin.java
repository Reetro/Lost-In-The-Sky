package com.reetro.lostinthesky.mixin;

import com.reetro.lostinthesky.ai.CannonFiring;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rbasamoyai.createbigcannons.cannon_control.contraption.AbstractMountedCannonContraption;
import rbasamoyai.createbigcannons.cannon_control.contraption.MountedBigCannonContraption;
import rbasamoyai.createbigcannons.cannon_control.contraption.PitchOrientedContraptionEntity;
import rbasamoyai.createbigcannons.cannons.big_cannons.IBigCannonBlockEntity;
import rbasamoyai.createbigcannons.munitions.big_cannon.AbstractBigCannonProjectile;

/**
 * Big cannons on ships spawned by {@code /spawnship} need no loading: instead of using up the powder and shell loaded in
 * the barrel, each shot is a solid shot from the muzzle on a fixed charge, fired along the barrel the way CBC fires its
 * own (same spawn point and calls), and anything loaded is left alone. Players' own ships keep CBC's behaviour.
 */
@Mixin(MountedBigCannonContraption.class)
public abstract class BigCannonFreeShotMixin {
    /** Powder charges each free shot is worth, at most the cannon's safe limit. */
    private static final int FREE_CHARGES = 4;
    private static final float FREE_SPREAD = 0.5F;

    @Inject(method = "fireShot", at = @At("HEAD"), cancellable = true)
    private void lostinthesky$freeShotOnSpawnedShips(ServerLevel level, PitchOrientedContraptionEntity entity, CallbackInfo ci) {
        if (!(entity.getController() instanceof BlockEntity mount) || mount.getLevel() == null
                || !CannonFiring.noCasings(mount.getLevel(), mount.getBlockPos())) {
            return;
        }
        ci.cancel();
        MountedBigCannonContraption self = (MountedBigCannonContraption) (Object) this;
        AbstractMountedCannonContraption cannon = self;
        Direction along = cannon.initialOrientation();
        // The first place past the barrel, as CBC finds it.
        BlockPos muzzle = cannon.getStartPos();
        while (cannon.presentBlockEntities.get(muzzle) instanceof IBigCannonBlockEntity) {
            muzzle = muzzle.relative(along);
        }
        var type = BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("createbigcannons:shot"));
        if (type.isEmpty() || !(type.get().create(level) instanceof AbstractBigCannonProjectile shot)) {
            return;
        }
        Vec3 spawnPos = entity.toGlobalVector(Vec3.atCenterOf(muzzle.relative(along)), 0.0F);
        Vec3 centerPos = entity.toGlobalVector(Vec3.atCenterOf(BlockPos.ZERO), 0.0F);
        Vec3 vec = spawnPos.subtract(centerPos).normalize();
        spawnPos = spawnPos.subtract(vec.scale(2.0));
        float charges = Math.max(1, Math.min(FREE_CHARGES, self.getMaxSafeCharges()));
        shot.setPos(spawnPos);
        shot.setChargePower(charges);
        shot.shoot(vec.x, vec.y, vec.z, charges, FREE_SPREAD);
        shot.addUntouchableEntity(entity, 1);
        level.addFreshEntity(shot);
        shot.xRotO = shot.getXRot();
        shot.yRotO = shot.getYRot();
        var sound = BuiltInRegistries.SOUND_EVENT.getOptional(ResourceLocation.parse("createbigcannons:fire_big_cannon"))
                .orElse(SoundEvents.GENERIC_EXPLODE.value());
        level.playSound(null, spawnPos.x, spawnPos.y, spawnPos.z, sound, SoundSource.BLOCKS, 10.0F, 1.0F);
    }
}
