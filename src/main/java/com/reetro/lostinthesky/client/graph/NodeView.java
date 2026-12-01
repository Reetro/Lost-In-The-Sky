package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** How a node looks: the same for every type, made from what the node says about itself. In graph positions. */
final class NodeView {
    /** Below this zoom text can't be read, so it isn't drawn. */
    private static final double MIN_TEXT_ZOOM = 0.5;
    /** Widths are multiples of this: twice the grid, so both edges of a node on the grid are on it too. */
    private static final int WIDTH_STEP = GraphCanvas.GRID * 2;
    private static final int MIN_WIDTH = 96;
    private static final int PADDING = 8;
    private static final int HEADER = 16;
    private static final int HEIGHT = 32;
    private static final int PIN = 3;

    private static final int BODY = 0xFF2A2F3D;
    private static final int OUTLINE = 0xFF0E1016;
    private static final int PIN_COLOR = 0xFFE0E6F0;
    private static final int TITLE = 0xFFFFFFFF;
    private static final int TEXT = 0xFF98A2B8;

    private final AiNode node;
    private final Component title;
    private final Component text;
    private final int width;

    NodeView(AiNode node, Font font) {
        this.node = node;
        title = Component.translatable("node.lost_in_the_sky." + node.type());
        text = Component.translatable("node.lost_in_the_sky." + node.type() + ".text");
        int wanted = Math.max(MIN_WIDTH, Math.max(font.width(title), font.width(text)) + PADDING * 2);
        width = (wanted + WIDTH_STEP - 1) / WIDTH_STEP * WIDTH_STEP;
    }

    private static int color(NodeKind kind) {
        return switch (kind) {
            case ROOT -> 0xFF2F7D4A;
        };
    }

    private int left() {
        return node.x() - width / 2;
    }

    /** Any of it, pins included, is in this part of the graph. */
    boolean isIn(double left, double top, double right, double bottom) {
        return left() < right && left() + width > left && node.y() - PIN < bottom && node.y() + HEIGHT + PIN > top;
    }

    void draw(GuiGraphics graphics, Font font, double zoom) {
        int x0 = left();
        int y0 = node.y();
        int x1 = x0 + width;
        int y1 = y0 + HEIGHT;
        // Without the corners, so they look rounded.
        graphics.fill(x0 + 1, y0, x1 - 1, y1, OUTLINE);
        graphics.fill(x0, y0 + 1, x1, y1 - 1, OUTLINE);
        graphics.fill(x0 + 1, y0 + 1, x1 - 1, y0 + HEADER, color(node.kind()));
        graphics.fill(x0 + 1, y0 + HEADER, x1 - 1, y1 - 1, BODY);
        if (zoom >= MIN_TEXT_ZOOM) {
            graphics.drawString(font, title, x0 + PADDING, y0 + 4, TITLE, false);
            graphics.drawString(font, text, x0 + PADDING, y0 + HEADER + 4, TEXT, false);
        }
        if (node.kind().hasParent()) {
            drawPin(graphics, node.x(), y0);
        }
        if (node.kind().hasChildren()) {
            drawPin(graphics, node.x(), y1);
        }
    }

    private static void drawPin(GuiGraphics graphics, int x, int y) {
        int outer = PIN + 1;
        graphics.fill(x - outer + 1, y - outer, x + outer - 1, y + outer, OUTLINE);
        graphics.fill(x - outer, y - outer + 1, x + outer, y + outer - 1, OUTLINE);
        graphics.fill(x - PIN + 1, y - PIN, x + PIN - 1, y + PIN, PIN_COLOR);
        graphics.fill(x - PIN, y - PIN + 1, x + PIN, y + PIN - 1, PIN_COLOR);
    }
}
