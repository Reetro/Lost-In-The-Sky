package com.reetro.lostinthesky.mixin.dh;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.compat.DistantHorizonsIslands;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataSourceProviderV2;
import com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataUpdaterV2;
import com.seibel.distanthorizons.core.generation.DhLightingEngine;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.reetro.lostinthesky.compat.IslandLodColumns;
import com.seibel.distanthorizons.core.pos.DhSectionPos;

/**
 * Every piece of far terrain Distant Horizons takes in, whichever generator made it (its own, Turbo's, or one built
 * from loaded chunks), gets the islands put in where it doesn't have them ({@link IslandLodColumns}): a generator that
 * draws the distance from the world's noise never has them, the islands being a feature. Also tells the sky-light bake of stored far terrain which level it's lighting (it isn't told). And a game that can't
 * work out the islands (a client on a server: that needs the world's seed) keeps the light the server baked and sent
 * for our overworld, instead of baking it again with the islands' shadows.
 */
@Mixin(value = FullDataUpdaterV2.class, remap = false)
public abstract class FullDataUpdaterMixin {
    @Shadow
    @Final
    private FullDataSourceProviderV2 provider;

    @Inject(method = "updateDataSource", at = @At("HEAD"))
    private void lostInTheSky$withIslands(FullDataSourceV2 source, CallbackInfo ci) {
        ILevelWrapper level = ((FullDataSourceProviderAccessor) provider).lostInTheSky$levelWrapper();
        if (level == null || !DistantHorizonsIslands.overworld(level.getDimensionName()) || !DistantHorizonsIslands.known()) {
            return;
        }
        long pos = source.getPos();
        int spacing = Math.max(1, DhSectionPos.getBlockWidth(pos) / FullDataSourceV2.WIDTH);
        // Read and written straight, the data's heights count up from the bottom of the world.
        IslandLodColumns.add(source, DhSectionPos.getMinCornerBlockX(pos), DhSectionPos.getMinCornerBlockZ(pos), spacing,
                level.getMinHeight(), level);
    }

    @WrapOperation(method = "updateDataSource", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/core/generation/DhLightingEngine;bakeDataSourceSkyLight(Lcom/seibel/distanthorizons/core/dataObjects/fullData/sources/FullDataSourceV2;I)V"))
    private void lostInTheSky$bakeKnowingTheLevel(DhLightingEngine engine, FullDataSourceV2 source, int maxSkyLight, Operation<Void> original) {
        ILevelWrapper level = ((FullDataSourceProviderAccessor) provider).lostInTheSky$levelWrapper();
        String dimension = level == null ? null : level.getDimensionName();
        if (DistantHorizonsIslands.overworld(dimension) && !DistantHorizonsIslands.known()) {
            return;
        }
        DistantHorizonsIslands.enter(new DistantHorizonsIslands.Level(dimension, level == null ? 0 : level.getMinHeight()));
        try {
            original.call(engine, source, maxSkyLight);
        } finally {
            DistantHorizonsIslands.exit();
        }
    }
}
