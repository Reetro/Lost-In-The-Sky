package com.reetro.lostinthesky.client;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.AiBlocks;
import com.reetro.lostinthesky.client.graph.GraphScreen;
import com.reetro.lostinthesky.client.graph.WorldRefPicker;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client registrations for the AI controller. */
@EventBusSubscriber(modid = LostInTheSky.MODID, value = Dist.CLIENT)
public final class AiClient {
    private AiClient() {
    }

    /** On the game bus, not the mod bus like the rest. */
    static {
        NeoForge.EVENT_BUS.addListener(GraphScreen::hideHud);
        WorldRefPicker.register();
    }

    @SubscribeEvent
    public static void onRegisterScreens(RegisterMenuScreensEvent event) {
        event.register(AiBlocks.AI_CONTROLLER_MENU.get(), GraphScreen::new);
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(AiBlocks.AI_CONTROLLER_BE.get(), AiControllerRenderer::new);
        event.registerBlockEntityRenderer(AiBlocks.AI_SPEED_CONTROLLER_BE.get(), AiSpeedControllerRenderer::new);
    }
}
