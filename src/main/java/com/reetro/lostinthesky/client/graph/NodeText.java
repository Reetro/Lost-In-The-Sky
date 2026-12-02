package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.VariableType;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/** What nodes, ports and variable types are called, and their colors. */
final class NodeText {
    private NodeText() {
    }

    /** {@code node.<mod>.<type>} */
    private static String key(String type) {
        return "node." + (type.contains(":") ? type.replace(':', '.') : LostInTheSky.MODID + "." + type);
    }

    static Component title(String type) {
        return Component.translatable(key(type));
    }

    static Component text(String type) {
        return Component.translatable(key(type) + ".text");
    }

    /** {@code node.<mod>.<type>.port.<id>} */
    static Component port(String type, String port) {
        return Component.translatable(key(type) + ".port." + port);
    }

    static Component category(NodeKind kind) {
        return Component.translatable("gui.lost_in_the_sky.graph.category." + kind.name().toLowerCase(Locale.ROOT));
    }

    static Component type(VariableType type) {
        return Component.translatable("gui.lost_in_the_sky.graph.type." + type.key());
    }

    static int color(NodeKind kind) {
        return switch (kind) {
            case ROOT -> 0xFF2F7D4A;
            case COMPOSITE -> 0xFF5E6672;
            case TASK -> 0xFF8A4FBF;
            case VARIABLE -> 0xFF7C8598;
        };
    }

    static int color(VariableType type) {
        return switch (type) {
            case BOOLEAN -> 0xFFC9464B;
            case VECTOR3 -> 0xFFD9A93F;
            case NUMBER -> 0xFF4FAE5A;
            case STRING -> 0xFFC85BA8;
            case WORLD_REF -> 0xFF3F8FD9;
        };
    }
}
