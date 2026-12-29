package com.reetro.lostinthesky.world;

import com.reetro.lostinthesky.client.CloudLayerClient;
import com.reetro.lostinthesky.network.CloudLayerPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Tells each player the cloud layers of the level they're in ({@code cloud} on a sky layer), which only the server
 * knows (they come from the layers' data): on joining, changing dimension, respawning and a datapack reload.
 */
public final class SkyClouds {
    private SkyClouds() {
    }

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(SkyClouds::onRegisterPayloads);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> send(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> send(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> send(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((OnDatapackSyncEvent event) -> event.getRelevantPlayers().forEach(SkyClouds::send));
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(CloudLayerPayload.TYPE, CloudLayerPayload.STREAM_CODEC,
                // Only ever runs on the client; the class reference is resolved lazily.
                (payload, context) -> CloudLayerClient.handle(payload));
    }

    private static void send(net.minecraft.world.entity.player.Player player) {
        if (player instanceof ServerPlayer server) {
            PacketDistributor.sendToPlayer(server, new CloudLayerPayload(clouds(server.level().dimension() == Level.OVERWORLD)));
        }
    }

    private static List<CloudLayerPayload.Cloud> clouds(boolean overworld) {
        List<CloudLayerPayload.Cloud> out = new ArrayList<>();
        SkyWorld sky = overworld ? SkyWorld.get() : null;
        if (sky != null) {
            for (SkyWorld.CompiledLayer layer : sky.layers()) {
                layer.def.cloud().ifPresent(c -> out.add(new CloudLayerPayload.Cloud(c.base(), c.thickness(), c.color(), c.farColor())));
            }
        }
        return out;
    }
}
