package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.GraphFormat;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client to server: the graph an AI controller's editor was left with, as {@link GraphFormat} bytes. */
public record SaveGraphPayload(BlockPos controller, byte[] graph) implements CustomPacketPayload {
    public static final Type<SaveGraphPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "save_graph"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SaveGraphPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, SaveGraphPayload::controller,
            ByteBufCodecs.byteArray(GraphFormat.MAX_BYTES), SaveGraphPayload::graph,
            SaveGraphPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
