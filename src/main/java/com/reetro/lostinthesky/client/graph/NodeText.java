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

    /**
     * What the node does, for the Nodes panel's tooltip: {@code node.<mod>.<type>.description}, or its one-line
     * {@code .text} if there isn't one (nodes from other mods may not have it).
     */
    static Component description(String type) {
        String description = key(type) + ".description";
        return net.minecraft.locale.Language.getInstance().has(description) ? Component.translatable(description) : text(type);
    }

    /** {@code node.<mod>.<type>.port.<id>} */
    static Component port(String type, String port) {
        return Component.translatable(key(type) + ".port." + port);
    }

    /** {@code node.<mod>.<type>.output.<id>} */
    static Component output(String type, String output) {
        return Component.translatable(key(type) + ".output." + output);
    }

    /** A bottom pin's label: {@code node.<mod>.<type>.branch.<id>} */
    static Component branch(String type, String branch) {
        return Component.translatable(key(type) + ".branch." + branch);
    }

    /** A dropdown's label: {@code node.<mod>.<type>.choice.<id>} */
    static Component choice(String type, String choice) {
        return Component.translatable(key(type) + ".choice." + choice);
    }

    /** {@code node.<mod>.<type>.choice.<id>.<option>} */
    static Component option(String type, String choice, String option) {
        return Component.translatable(key(type) + ".choice." + choice + "." + option);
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
            case EVENT -> 0xFFB5462F;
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
            case ANY -> 0xFFB8C0D0;
        };
    }
}
