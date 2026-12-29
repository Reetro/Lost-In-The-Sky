package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server to client: the cloud layers of the level the player is in (none outside the overworld). */
public record CloudLayerPayload(List<Cloud> clouds) implements CustomPacketPayload {
    public static final Type<CloudLayerPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "cloud_layers"));

    /** One layer: underside Y, thickness, colour and colour far away (RGB). */
    public record Cloud(int base, int thickness, int color, int farColor) {
    }

    public static final StreamCodec<FriendlyByteBuf, CloudLayerPayload> STREAM_CODEC =
            StreamCodec.of(CloudLayerPayload::write, CloudLayerPayload::read);

    private static void write(FriendlyByteBuf buf, CloudLayerPayload payload) {
        buf.writeVarInt(payload.clouds.size());
        for (Cloud cloud : payload.clouds) {
            buf.writeInt(cloud.base());
            buf.writeVarInt(cloud.thickness());
            buf.writeInt(cloud.color());
            buf.writeInt(cloud.farColor());
        }
    }

    private static CloudLayerPayload read(FriendlyByteBuf buf) {
        int count = Math.min(buf.readVarInt(), 16);
        List<Cloud> clouds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            clouds.add(new Cloud(buf.readInt(), buf.readVarInt(), buf.readInt(), buf.readInt()));
        }
        return new CloudLayerPayload(List.copyOf(clouds));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
