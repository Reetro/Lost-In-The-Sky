package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Server to client: the rest of a AI controller's route, for {@code /shippath}. Points are in the world, not the plot. */
public record AiPathPayload(BlockPos controller, List<Vec3> points) implements CustomPacketPayload {
    public static final Type<AiPathPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "ship_path"));

    public static final StreamCodec<FriendlyByteBuf, AiPathPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBlockPos(payload.controller);
                buf.writeCollection(payload.points, FriendlyByteBuf::writeVec3);
            },
            buf -> new AiPathPayload(buf.readBlockPos(), buf.readList(FriendlyByteBuf::readVec3)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
