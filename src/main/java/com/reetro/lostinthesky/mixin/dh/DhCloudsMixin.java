package com.reetro.lostinthesky.mixin.dh;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.client.CloudLayerClient;
import com.seibel.distanthorizons.core.config.types.ConfigEntry;
import com.seibel.distanthorizons.core.render.renderer.CloudRenderHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Distant Horizons' own clouds stay hidden while there are cloud layers, which take their place: its cloud renderer
 * asks its "clouds on" setting every frame (the first setting it reads), and is told off.
 */
@Mixin(value = CloudRenderHandler.class, remap = false)
public abstract class DhCloudsMixin {
    @WrapOperation(method = "preRender", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/core/config/types/ConfigEntry;get()Ljava/lang/Object;", ordinal = 0))
    private Object lostInTheSky$noCloudsUnderLayers(ConfigEntry<?> entry, Operation<Object> original) {
        if (!CloudLayerClient.clouds().isEmpty()) {
            return Boolean.FALSE;
        }
        return original.call(entry);
    }
}
