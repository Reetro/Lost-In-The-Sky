package com.reetro.lostinthesky.client;

import net.minecraft.client.renderer.DimensionSpecialEffects;

/**
 * The overworld's sky effects as Minecraft has them, but with no cloud height while the server has sent cloud layers,
 * so neither Minecraft nor a renderer that replaces its clouds (Sodium reads the same height) draws its own clouds;
 * the layers are drawn instead ({@link CloudLayerClient}). Without layers, Minecraft's clouds as usual.
 */
final class SkyEffects extends DimensionSpecialEffects.OverworldEffects {
    @Override
    public float getCloudHeight() {
        return CloudLayerClient.clouds().isEmpty() ? super.getCloudHeight() : Float.NaN;
    }
}
