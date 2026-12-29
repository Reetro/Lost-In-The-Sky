package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.reetro.lostinthesky.client.CloudLayerClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Under a cloud layer the sky's own sun, moon and stars are hidden (they're drawn lower, over the haze, instead): the
 * sky fades all three by one minus the rain, so it's told it's raining fully there.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererSkyMixin {
    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float lostinthesky$hideUnderClouds(ClientLevel level, float partialTick, Operation<Float> original) {
        if (CloudLayerClient.underClouds()) {
            return 1.0f;
        }
        return original.call(level, partialTick);
    }
}
