package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.reetro.lostinthesky.world.IslandShadows;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stops sky islands from casting shadows on Just Over The Horizon's distant land.
 *
 * <p>For chunks nobody has visited, that mod works out daylight itself instead of using the game's light engine, so
 * {@link ChunkSkyLightSourcesMixin} doesn't reach it. This gives it the same rule: blocks at or above the column's
 * lowest island underside don't stop daylight on its way down.
 *
 * <p>The class is internal to that mod, so a change to it there can break this. Each instance is used by one thread.
 */
@Mixin(targets = "dev.justoverthehorizon.server.EstimatedLight", remap = false)
public abstract class DistantSkyLightMixin {

    @Shadow
    @Final
    private int startX;
    @Shadow
    @Final
    private int startZ;
    @Shadow
    @Final
    private int width;
    /** Along x first. */
    @Shadow
    @Final
    private List<ProtoChunk> chunks;

    /** Per chunk, in the order of {@link #chunks}: see {@link IslandShadows#bottomsFor}. */
    @Unique
    private int[][] lostinthesky$islandBottoms;

    @Inject(method = "shineDown", at = @At("HEAD"))
    private void lostinthesky$loadIslandBottoms(CallbackInfo ci) {
        this.lostinthesky$islandBottoms = this.chunks.stream().map(IslandShadows::bottomsFor).toArray(int[][]::new);
    }

    /** Daylight passes through a block that counts as air here. */
    @WrapOperation(
            method = "shineDown",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isAir()Z"))
    private boolean lostinthesky$islandsDontOcclude(BlockState state, Operation<Boolean> original,
                                                     @Local BlockPos.MutableBlockPos pos) {
        if (original.call(state)) {
            return true;
        }
        int chunkX = SectionPos.blockToSectionCoord(pos.getX()) - this.startX;
        int chunkZ = SectionPos.blockToSectionCoord(pos.getZ()) - this.startZ;
        int[] bottoms = this.lostinthesky$islandBottoms[chunkX + chunkZ * this.width];
        return bottoms != null && pos.getY() >= bottoms[(pos.getX() & 15) + (pos.getZ() & 15) * 16];
    }
}
