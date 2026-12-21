package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * Server to client: a Raycast node's line, for {@code /shipcollision}. Sent every time it looks (four times a second);
 * the client drops it if that stops.
 *
 * @param controller its controller (plot position)
 * @param hit        it hit something counted, at {@code end}; else {@code end} is {@code to}
 */
public record RaycastLinePayload(BlockPos controller, Vec3 from, Vec3 to, boolean hit, Vec3 end) implements CustomPacketPayload {
    public static final Type<RaycastLinePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "raycast_line"));

    public static final StreamCodec<FriendlyByteBuf, RaycastLinePayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBlockPos(payload.controller);
                buf.writeVec3(payload.from);
                buf.writeVec3(payload.to);
                buf.writeBoolean(payload.hit);
                buf.writeVec3(payload.end);
            },
            buf -> new RaycastLinePayload(buf.readBlockPos(), buf.readVec3(), buf.readVec3(), buf.readBoolean(), buf.readVec3()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
