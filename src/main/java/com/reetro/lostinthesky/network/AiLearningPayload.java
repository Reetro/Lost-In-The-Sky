package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server to client: how far a nearby AI controller has got testing its controls, 0 to 1, for the bar under its message. */
public record AiLearningPayload(float progress) implements CustomPacketPayload {
    public static final Type<AiLearningPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "ai_learning"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AiLearningPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.FLOAT, AiLearningPayload::progress,
            AiLearningPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
