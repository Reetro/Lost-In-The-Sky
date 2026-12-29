package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.reetro.lostinthesky.world.SkyIslandFeature;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.HeightmapPlacement;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Trees don't grow on trees in the sky: a chunk's vegetation finds its ground from the heightmap, which, by the time
 * it's decorated, can hold the leaves of trees a neighbouring chunk grew on an island, high in the sky; a tree there
 * spills its own leaves on, and they stack up into towers. So in the overworld, a heightmap position standing on leaves
 * or a log, far above the land's own height there (from the terrain, before any features), is dropped, unless it's the
 * islands' own decoration. Only on leaves or logs: other floating land made by features (Terralith's skylands) is high
 * above that height too, and gets its grass and trees as usual.
 */
@Mixin(HeightmapPlacement.class)
public abstract class HeightmapPlacementMixin {
    /** How far above the land's own height a plant may still find its ground (a tree on a tree, a tall build). */
    private static final int ABOVE_LAND = 48;

    @ModifyReturnValue(method = "getPositions", at = @At("RETURN"))
    private Stream<BlockPos> lostInTheSky$onTheGround(Stream<BlockPos> positions, PlacementContext context,
                                                       RandomSource random, BlockPos origin) {
        if (SkyIslandFeature.isIslandPlacement(context) || context.getLevel().getLevel().dimension() != Level.OVERWORLD) {
            return positions;
        }
        return positions.filter(pos -> {
            int land = context.getHeight(Heightmap.Types.WORLD_SURFACE_WG, pos.getX(), pos.getZ());
            // No terrain heightmap to go by: leave it as it is.
            if (land <= context.getMinBuildHeight() || pos.getY() <= land + ABOVE_LAND) {
                return true;
            }
            BlockState under = context.getBlockState(pos.below());
            return !under.is(BlockTags.LEAVES) && !under.is(BlockTags.LOGS);
        });
    }
}
