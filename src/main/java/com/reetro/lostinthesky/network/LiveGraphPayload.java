package com.reetro.lostinthesky.network;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: what a controller's graph is doing, for its open editor. Four times a second while the editor is
 * open.
 *
 * @param running   the nodes running now, by type and position in the graph being run (the last one saved)
 * @param variables the graph's variables as they are now
 */
public record LiveGraphPayload(BlockPos controller, List<Node> running, List<GraphVariable> variables)
        implements CustomPacketPayload {
    public static final Type<LiveGraphPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "live_graph"));
    private static final int MAX = 512;

    public record Node(String type, int x, int y) {
    }

    public static final StreamCodec<FriendlyByteBuf, LiveGraphPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBlockPos(payload.controller);
                buf.writeVarInt(payload.running.size());
                for (Node node : payload.running) {
                    buf.writeUtf(node.type, 128);
                    buf.writeVarInt(node.x);
                    buf.writeVarInt(node.y);
                }
                buf.writeVarInt(payload.variables.size());
                for (GraphVariable variable : payload.variables) {
                    buf.writeUtf(variable.name(), 64);
                    buf.writeVarInt(variable.type().ordinal());
                    switch (variable.type()) {
                        case BOOLEAN -> buf.writeBoolean(variable.bool());
                        case NUMBER -> buf.writeDouble(variable.number());
                        case STRING -> buf.writeUtf(variable.string(), GraphVariable.MAX_STRING * 4);
                        case VECTOR3 -> {
                            buf.writeDouble(variable.vector().x());
                            buf.writeDouble(variable.vector().y());
                            buf.writeDouble(variable.vector().z());
                        }
                        case WORLD_REF -> {
                            WorldRef ref = variable.worldRef();
                            buf.writeVarInt(ref.kind().ordinal());
                            buf.writeUtf(ref.label(), 128);
                        }
                    }
                }
            },
            buf -> {
                BlockPos controller = buf.readBlockPos();
                int count = Math.min(MAX, buf.readVarInt());
                List<Node> running = new java.util.ArrayList<>();
                for (int i = 0; i < count; i++) {
                    running.add(new Node(buf.readUtf(128), buf.readVarInt(), buf.readVarInt()));
                }
                int variables = Math.min(MAX, buf.readVarInt());
                List<GraphVariable> values = new java.util.ArrayList<>();
                for (int i = 0; i < variables; i++) {
                    String name = buf.readUtf(64);
                    int type = buf.readVarInt();
                    VariableType kind = VariableType.values()[Math.clamp(type, 0, VariableType.values().length - 1)];
                    GraphVariable value = new GraphVariable(name, kind);
                    switch (kind) {
                        case BOOLEAN -> value.setBool(buf.readBoolean());
                        case NUMBER -> value.setNumber(buf.readDouble());
                        case STRING -> value.setString(buf.readUtf(GraphVariable.MAX_STRING * 4));
                        case VECTOR3 -> value.setVector(buf.readDouble(), buf.readDouble(), buf.readDouble());
                        case WORLD_REF -> {
                            int refKind = Math.clamp(buf.readVarInt(), 0, WorldRef.Kind.values().length - 1);
                            value.setWorldRef(new WorldRef(WorldRef.Kind.values()[refKind], null, 0, 0, 0, buf.readUtf(128)));
                        }
                    }
                    values.add(value);
                }
                return new LiveGraphPayload(controller, running, values);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
