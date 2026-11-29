package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Server to client: link mode for a AI controller started or stopped. Lists the blocks on its ship that can be linked (to highlight them).
 */
public record AiLinkModePayload(boolean active, BlockPos controller, List<BlockPos> candidates) implements CustomPacketPayload {
    public static final Type<AiLinkModePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "brain_link_mode"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AiLinkModePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, AiLinkModePayload::active,
            BlockPos.STREAM_CODEC, AiLinkModePayload::controller,
            BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list()), AiLinkModePayload::candidates,
            AiLinkModePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
