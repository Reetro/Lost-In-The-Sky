package com.reetro.lostinthesky.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.reetro.lostinthesky.client.CloudLayerClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Moves the far clipping plane out to where the cloud layers end, so they and distant land (Just Over The Horizon
 * writes its depth with the game's own projection) have real depths and the nearer one shows in front. It costs next to
 * no precision: that's set by the near plane.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererFarMixin {
    @ModifyReturnValue(method = "getDepthFar", at = @At("RETURN"))
    private float lostinthesky$fitClouds(float far) {
        return Math.max(far, CloudLayerClient.viewDistance());
    }
}
