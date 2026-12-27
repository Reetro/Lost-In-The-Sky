package com.reetro.lostinthesky.client;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.network.AiLearningPayload;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * A progress bar under the "Ship AI: testing controls..." line above the hotbar, while a nearby AI controller tests its
 * controls. The server sends how far it's got twice a second; with nothing for a couple of seconds (done, out of range,
 * switched off) the bar goes.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
public final class LearningBarClient {
    private static final int WIDTH = 100;
    private static final int HEIGHT = 3;
    /** Above the bottom of the screen: just under the action bar text, which is drawn 68 up. */
    private static final int FROM_BOTTOM = 61;
    /** Milliseconds without an update before it goes. */
    private static final long LIFETIME = 2000;
    private static final int BACK = 0xC0101318;
    private static final int EDGE = 0xFF000000;
    private static final int FILL = 0xFF4CE06B;

    private static float progress;
    /** When the last update came (ms); 0 before any. */
    private static long updated;

    private LearningBarClient() {
    }

    public static void handle(AiLearningPayload payload) {
        progress = Math.clamp(payload.progress(), 0.0F, 1.0F);
        updated = System.currentTimeMillis();
    }

    @SubscribeEvent
    public static void register(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.OVERLAY_MESSAGE,
                ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "ai_learning_bar"), LearningBarClient::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.options.hideGui || updated == 0L || System.currentTimeMillis() - updated > LIFETIME) {
            return;
        }
        int left = (graphics.guiWidth() - WIDTH) / 2;
        int top = graphics.guiHeight() - FROM_BOTTOM;
        graphics.fill(left - 1, top - 1, left + WIDTH + 1, top + HEIGHT + 1, EDGE);
        graphics.fill(left, top, left + WIDTH, top + HEIGHT, BACK);
        graphics.fill(left, top, left + Math.round(WIDTH * progress), top + HEIGHT, FILL);
    }
}
