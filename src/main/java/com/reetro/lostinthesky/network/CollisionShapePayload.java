package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * Server to client: a Collision node's shape, for {@code /shipcollision}. Sent again every time it looks (four times a
 * second); the client drops it if that stops.
 *
 * @param controller its controller (plot position), to tell its shapes apart
 * @param size       whole width, height and depth
 */
public record CollisionShapePayload(BlockPos controller, Vec3 center, boolean sphere, Vec3 size) implements CustomPacketPayload {
    public static final Type<CollisionShapePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "collision_shape"));

    public static final StreamCodec<FriendlyByteBuf, CollisionShapePayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBlockPos(payload.controller);
                buf.writeVec3(payload.center);
                buf.writeBoolean(payload.sphere);
                buf.writeVec3(payload.size);
            },
            buf -> new CollisionShapePayload(buf.readBlockPos(), buf.readVec3(), buf.readBoolean(), buf.readVec3()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
