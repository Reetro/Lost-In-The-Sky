package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Text boxes for values, and how values are shown: the same in the Variables panel and on nodes. */
final class ValueBoxes {
    static final int TEXT = 0xFFE0E6F0;
    static final int BAD_TEXT = 0xFFFF7A7A;
    private static final int MAX_NUMBER = 24;

    private ValueBoxes() {
    }

    static EditBox box(Font font, int width, int height, int maxLength) {
        EditBox box = new EditBox(font, 0, 0, width, height, Component.empty());
        box.setMaxLength(maxLength);
        return box;
    }

    /** Takes the number as it's typed, if it is one; red while it isn't. */
    static EditBox number(Font font, int width, int height, double value, DoubleConsumer set) {
        EditBox box = box(font, width, height, MAX_NUMBER);
        box.setFilter(text -> text.chars().allMatch(c -> "0123456789.-+eE".indexOf(c) >= 0));
        box.setValue(format(value));
        box.moveCursorToStart(false);
        box.setResponder(text -> {
            try {
                double parsed = Double.parseDouble(text);
                if (!Double.isFinite(parsed)) {
                    throw new NumberFormatException(text);
                }
                set.accept(parsed);
                box.setTextColor(TEXT);
            } catch (NumberFormatException e) {
                box.setTextColor(BAD_TEXT);
            }
        });
        return box;
    }

    static EditBox string(Font font, int width, int height, GraphVariable variable) {
        EditBox box = box(font, width, height, GraphVariable.MAX_STRING);
        box.setValue(variable.string());
        box.moveCursorToStart(false); // or it shows only the end of a long one
        box.setResponder(variable::setString);
        return box;
    }

    /** Selects all of it, so typing replaces it. */
    static void selectAll(EditBox box) {
        box.setFocused(true);
        box.setCursorPosition(box.getValue().length());
        box.setHighlightPos(0);
    }

    static String format(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1.0E15) {
            return Long.toString((long) value);
        }
        return String.format(Locale.ROOT, "%.4f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    /** As much of it as fits, ending in "..." if it didn't all fit. */
    static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        String dots = "...";
        return width <= font.width(dots) ? "" : font.plainSubstrByWidth(text, width - font.width(dots)).stripTrailing() + dots;
    }

    /** Short, for a value box on a node. */
    static String display(GraphVariable value) {
        return switch (value.type()) {
            case BOOLEAN -> Component.translatable("gui.lost_in_the_sky.graph." + (value.bool() ? "true" : "false")).getString();
            case NUMBER -> format(value.number());
            case STRING -> "\"" + value.string() + "\"";
            case VECTOR3 -> format(value.vector().x()) + ", " + format(value.vector().y()) + ", " + format(value.vector().z());
            case WORLD_REF -> {
                WorldRef ref = value.worldRef();
                yield ref.isSet() ? ref.label() : Component.translatable("gui.lost_in_the_sky.graph.nothing").getString();
            }
            case ANY -> Component.translatable("gui.lost_in_the_sky.graph.wire_in").getString();
        };
    }
}
