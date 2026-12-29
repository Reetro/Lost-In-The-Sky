package com.reetro.lostinthesky.mixin.dh;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.reetro.lostinthesky.compat.DistantHorizonsIslands;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.generation.DhLightingEngine;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.util.FullDataPointUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import java.util.BitSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Islands cast no shadow on Distant Horizons' far terrain. It lights that terrain itself, from the top of each column
 * down to the first block that isn't see-through; anything at or above the column's lowest island underside counts as
 * see-through there, as it does for the game's own sky light ({@code ChunkSkyLightSourcesMixin}).
 */
@Mixin(value = DhLightingEngine.class, remap = false)
public abstract class DhLightingEngineMixin {
    /** A chunk it lights itself: the sky's way down each column. */
    @WrapOperation(method = "lightChunk(Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;Ljava/util/ArrayList;IZZ)I",
            at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;getOpacity()I"))
    private int lostInTheSky$islandsLetSkyThrough(IBlockStateWrapper block, Operation<Integer> original,
                                                   @Local(name = "neighborChunk") IChunkWrapper chunk,
                                                   @Local(name = "relX") int relX, @Local(name = "relZ") int relZ,
                                                   @Local(name = "y") int y) {
        int opacity = original.call(block);
        if (opacity == 0 || !DistantHorizonsIslands.tall(chunk.getInclusiveMinBuildHeight(), chunk.getExclusiveMaxBuildHeight())) {
            return opacity;
        }
        int bottom = DistantHorizonsIslands.bottomAt(chunk.getMinBlockX() + relX, chunk.getMinBlockZ() + relZ);
        return y >= bottom ? 0 : opacity;
    }

    /** Its stored far terrain: the sky's way down each column, the point itself. */
    @WrapOperation(method = "bakeDataSourceSkyLight", at = @At(value = "INVOKE", target = "Ljava/util/BitSet;get(I)Z", ordinal = 0))
    private boolean lostInTheSky$islandPointLetsSkyThrough(BitSet air, int id, Operation<Boolean> original,
                                                           @Local(argsOnly = true) FullDataSourceV2 source,
                                                           @Local(name = "x") int x, @Local(name = "z") int z,
                                                           @Local(name = "point") long point) {
        return original.call(air, id) || island(source, x, z, point);
    }

    /** ... and the point above it. */
    @WrapOperation(method = "bakeDataSourceSkyLight", at = @At(value = "INVOKE", target = "Ljava/util/BitSet;get(I)Z", ordinal = 1))
    private boolean lostInTheSky$islandAboveLetsSkyThrough(BitSet air, int id, Operation<Boolean> original,
                                                           @Local(argsOnly = true) FullDataSourceV2 source,
                                                           @Local(name = "x") int x, @Local(name = "z") int z,
                                                           @Local(name = "above") long above) {
        return original.call(air, id) || island(source, x, z, above);
    }

    /** Whether a stored point is at or above the lowest island underside over its column. */
    private static boolean island(FullDataSourceV2 source, int x, int z, long point) {
        DistantHorizonsIslands.Level level = DistantHorizonsIslands.level();
        if (level == null || !DistantHorizonsIslands.overworld(level.dimension())) {
            return false;
        }
        long pos = source.getPos();
        int width = Math.max(1, DhSectionPos.getBlockWidth(pos) / FullDataSourceV2.WIDTH);
        int blockX = DhSectionPos.getMinCornerBlockX(pos) + x * width + width / 2;
        int blockZ = DhSectionPos.getMinCornerBlockZ(pos) + z * width + width / 2;
        int bottom = DistantHorizonsIslands.bottomAt(blockX, blockZ);
        return bottom != DistantHorizonsIslands.OPEN && level.minY() + FullDataPointUtil.getBottomY(point) >= bottom;
    }
}
