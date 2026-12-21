package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * Server to client: the rest of a AI controller's route, for {@code /shippath}, and the checks of the way ahead it made
 * lately, for a ship of that radius and half height. Points are in the world, not the plot.
 */
public record AiPathPayload(BlockPos controller, List<Vec3> points, List<Probe> probes, float radius, float halfHeight)
        implements CustomPacketPayload {
    public static final Type<AiPathPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "ship_path"));

    /** Most probes sent, so a bad packet can't make a huge list. */
    private static final int MAX_PROBES = 8;

    /**
     * A swept check of the whole ship from one point to another; result is the ordinal of
     * {@code PathFollower.ProbeResult}: 0 clear, 1 tight, 2 danger, 3 blocked.
     */
    public record Probe(Vec3 from, Vec3 to, int result) {
    }

    public static final StreamCodec<FriendlyByteBuf, AiPathPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBlockPos(payload.controller);
                buf.writeCollection(payload.points, FriendlyByteBuf::writeVec3);
                List<Probe> probes = payload.probes.subList(0, Math.min(MAX_PROBES, payload.probes.size()));
                buf.writeCollection(probes, (out, probe) -> {
                    out.writeVec3(probe.from);
                    out.writeVec3(probe.to);
                    out.writeByte(probe.result);
                });
                buf.writeFloat(payload.radius);
                buf.writeFloat(payload.halfHeight);
            },
            buf -> new AiPathPayload(buf.readBlockPos(), buf.readList(FriendlyByteBuf::readVec3),
                    buf.readCollection(size -> new java.util.ArrayList<>(Math.min(size, MAX_PROBES)),
                            in -> new Probe(in.readVec3(), in.readVec3(), in.readByte())),
                    buf.readFloat(), buf.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
