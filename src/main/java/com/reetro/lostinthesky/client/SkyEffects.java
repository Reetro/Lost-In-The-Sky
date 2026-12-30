package com.reetro.lostinthesky.client;

import com.reetro.lostinthesky.network.CloudLayerPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DimensionSpecialEffects;

/**
 * The overworld's sky effects as Minecraft has them, but with no cloud height while the server has sent cloud layers,
 * so neither Minecraft nor a renderer that replaces its clouds (Sodium reads the same height) draws its own clouds;
 * the layers are drawn instead ({@link CloudLayerClient}). Without layers, Minecraft's clouds as usual.
 *
 * <p>With a shader pack in use the height is the middle of the cloud layer nearest the camera instead: packs draw
 * clouds of their own wherever this height says (with no height they fall back to their own default), so theirs sit
 * inside the haze, where the deck hides them close by and they carry the layer on past it.
 */
final class SkyEffects extends DimensionSpecialEffects.OverworldEffects {
    @Override
    public float getCloudHeight() {
        List<CloudLayerPayload.Cloud> clouds = CloudLayerClient.clouds();
        if (clouds.isEmpty()) {
            return super.getCloudHeight();
        }
        if (!ShaderPacks.inUse()) {
            return Float.NaN;
        }
        double camY = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().y;
        double best = Double.NaN;
        double bestDistance = Double.MAX_VALUE;
        for (CloudLayerPayload.Cloud cloud : clouds) {
            double middle = cloud.base() + cloud.thickness() / 2.0;
            double distance = Math.abs(middle - camY);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = middle;
            }
        }
        return (float) best;
    }
}
