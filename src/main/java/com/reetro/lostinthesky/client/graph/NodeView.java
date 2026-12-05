package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.nodes.VariableNode;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * How a node looks: the same for every type, made from what the node says about itself. In graph positions.
 *
 * <p>An ordinary node: its title, a line of text, then a row for each variable port, its pin on the right. A tree pin on
 * top and at the bottom, if its kind has them. A variable node: just its variable's name, in its type's color, with a
 * pin on the left.
 */
final class NodeView {
    /**
     * Below this zoom the smaller text (description, ports, values) can't be read, so it isn't drawn; titles are drawn at
     * every zoom, so nodes can still be told apart zoomed right out. Zoom goes in steps of 1.15x, so the "50%" step is
     * really 0.497: with this the smaller text shows down to the "38%" step and goes at "33%".
     */
    private static final double MIN_TEXT_ZOOM = 0.34;
    /** Widths are multiples of twice the grid, so both edges of a node on the grid are on it too. */
    private static final int WIDTH_STEP = GraphCanvas.GRID * 2;
    private static final int MIN_WIDTH = 96;
    private static final int PADDING = 8;
    private static final int HEADER = 16;
    private static final int ROW = 12;
    private static final int PIN = 3;
    /** The box showing an unwired port's own value, left of its pin. */
    private static final int VALUE_WIDTH = 56;
    private static final int VALUE_BOX = 0xFF14161D;
    private static final int VALUE_HOVER = 0xFF3A4258;
    /** How near a pin a click has to be. */
    private static final double PIN_HIT = 6.0;

    private static final int BODY = 0xFF2A2F3D;
    private static final int OUTLINE = 0xFF0E1016;
    private static final int SELECTED = 0xFFFFC65C;
    private static final int PIN_COLOR = 0xFFE0E6F0;
    private static final int TITLE = 0xFFFFFFFF;
    private static final int TEXT = 0xFF98A2B8;

    final AiNode node;
    private final GraphModel graph;
    private final Component title;
    @Nullable
    private final Component text;
    private final List<Component> ports;
    private final int width;
    private final int height;

    NodeView(AiNode node, GraphModel graph, Font font) {
        this.node = node;
        this.graph = graph;
        if (node instanceof VariableNode variableNode) {
            GraphVariable variable = graph.variable(variableNode.variable());
            title = Component.literal(variable == null ? "?" : variable.name());
            text = null;
            ports = List.of();
            width = Math.max(WIDTH_STEP * 2, round(font.width(title) + PADDING * 2, WIDTH_STEP));
            height = HEADER;
            return;
        }
        title = NodeText.title(node.type());
        text = NodeText.text(node.type());
        ports = node.ports().stream().map(port -> NodeText.port(node.type(), port.id())).toList();
        int wanted = Math.max(MIN_WIDTH, Math.max(font.width(title), font.width(text)) + PADDING * 2);
        for (Component port : ports) {
            wanted = Math.max(wanted, font.width(port) + VALUE_WIDTH + PADDING * 3);
        }
        width = round(wanted, WIDTH_STEP);
        height = HEADER + ROW * (1 + ports.size()) + 4;
    }

    private static int round(int value, int step) {
        return (value + step - 1) / step * step;
    }

    private int left() {
        return node.x() - width / 2;
    }

    /** Any of it, pins included, is in this part of the graph. */
    boolean isIn(double left, double top, double right, double bottom) {
        return left() - PIN < right && left() + width + PIN > left && node.y() - PIN < bottom && node.y() + height + PIN > top;
    }

    boolean contains(double x, double y) {
        return x >= left() && x < left() + width && y >= node.y() && y < node.y() + height;
    }

    // ---------------------------------------------------------------- pins

    double portX() {
        return left() + width;
    }

    double portY(int port) {
        return node.y() + HEADER + 2 + ROW * (port + 1) + 4;
    }

    /** The port whose pin is there, or -1. */
    int portAt(double x, double y) {
        for (int i = 0; i < ports.size(); i++) {
            if (Math.hypot(x - portX(), y - portY(i)) <= PIN_HIT) {
                return i;
            }
        }
        return -1;
    }

    // The tree's pins: on top (its parent) and at the bottom (its children).

    int height() {
        return height;
    }

    double topPinY() {
        return node.y();
    }

    double bottomPinY() {
        return node.y() + height;
    }

    boolean hitsTopPin(double x, double y) {
        return node.kind().hasParent() && Math.hypot(x - node.x(), y - topPinY()) <= PIN_HIT;
    }

    boolean hitsBottomPin(double x, double y) {
        return node.kind().hasChildren() && Math.hypot(x - node.x(), y - bottomPinY()) <= PIN_HIT;
    }

    /** The value box of an unwired port, in graph positions: left, top, right, bottom. */
    int[] valueBox(int port) {
        int y = (int) portY(port);
        int right = left() + width - PADDING;
        return new int[]{right - VALUE_WIDTH, y - 5, right, y + 5};
    }

    /** The unwired port whose value box is there, or -1. */
    int valueAt(double x, double y) {
        for (int i = 0; i < ports.size(); i++) {
            int[] box = valueBox(i);
            if (!node.ports().get(i).isConnected() && x >= box[0] && x < box[2] && y >= box[1] && y < box[3]) {
                return i;
            }
        }
        return -1;
    }

    boolean isVariable() {
        return node instanceof VariableNode;
    }

    double variablePinX() {
        return left();
    }

    double variablePinY() {
        return node.y() + HEADER / 2.0;
    }

    boolean hitsVariablePin(double x, double y) {
        return isVariable() && Math.hypot(x - variablePinX(), y - variablePinY()) <= PIN_HIT;
    }

    /** What a variable node stands for, or null. */
    @Nullable
    VariableType variableType() {
        GraphVariable variable = node instanceof VariableNode variableNode ? graph.variable(variableNode.variable()) : null;
        return variable == null ? null : variable.type();
    }

    // ---------------------------------------------------------------- drawing

    /**
     * @param hasParent its top pin is wired
     * @param hasChildren its bottom pin is
     * @param hovered     the port whose value box the mouse is over, or -1
     */
    void draw(GuiGraphics graphics, Font font, double zoom, boolean selected, boolean hasParent, boolean hasChildren,
              int hovered) {
        int x0 = left();
        int y0 = node.y();
        int x1 = x0 + width;
        int y1 = y0 + height;
        boolean words = zoom >= MIN_TEXT_ZOOM;
        if (selected) {
            graphics.fill(x0, y0 - 1, x1, y1 + 1, SELECTED);
            graphics.fill(x0 - 1, y0, x1 + 1, y1, SELECTED);
        }
        // Without the corners, so they look rounded.
        graphics.fill(x0 + 1, y0, x1 - 1, y1, OUTLINE);
        graphics.fill(x0, y0 + 1, x1, y1 - 1, OUTLINE);
        if (isVariable()) {
            VariableType type = variableType();
            graphics.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, type == null ? NodeText.color(node.kind()) : NodeText.color(type));
            graphics.drawString(font, title, x0 + PADDING, y0 + 4, TITLE, false);
            drawPin(graphics, x0, y0 + HEADER / 2, type == null ? PIN_COLOR : NodeText.color(type), true);
            return;
        }
        graphics.fill(x0 + 1, y0 + 1, x1 - 1, y0 + HEADER, NodeText.color(node.kind()));
        graphics.fill(x0 + 1, y0 + HEADER, x1 - 1, y1 - 1, BODY);
        graphics.drawString(font, title, x0 + PADDING, y0 + 4, TITLE, false);
        if (words) {
            graphics.drawString(font, text, x0 + PADDING, y0 + HEADER + 3, TEXT, false);
        }
        for (int i = 0; i < ports.size(); i++) {
            VariablePort port = node.ports().get(i);
            int y = (int) portY(i);
            if (port.isConnected()) {
                if (words) {
                    graphics.drawString(font, ports.get(i), x1 - PADDING - font.width(ports.get(i)), y - 4, TEXT, false);
                }
            } else {
                // Its own value, to set on the node, since nothing is wired in.
                if (words) {
                    graphics.drawString(font, ports.get(i), x0 + PADDING, y - 4, TEXT, false);
                }
                int[] box = valueBox(i);
                graphics.fill(box[0], box[1], box[2], box[3], hovered == i ? VALUE_HOVER : VALUE_BOX);
                graphics.fill(box[0], box[1], box[0] + 1, box[3], NodeText.color(port.type()));
                if (words) {
                    String shown = font.plainSubstrByWidth(ValueBoxes.display(port.value()), VALUE_WIDTH - 6);
                    graphics.drawString(font, shown, box[0] + 4, y - 4, TEXT, false);
                }
            }
            drawPin(graphics, x1, y, NodeText.color(port.type()), port.isConnected());
        }
        if (node.kind().hasParent()) {
            drawPin(graphics, node.x(), y0, PIN_COLOR, hasParent);
        }
        if (node.kind().hasChildren()) {
            drawPin(graphics, node.x(), y1, PIN_COLOR, hasChildren);
        }
    }

    /** Hollow if nothing is connected to it. */
    private static void drawPin(GuiGraphics graphics, int x, int y, int color, boolean filled) {
        int outer = PIN + 1;
        graphics.fill(x - outer + 1, y - outer, x + outer - 1, y + outer, OUTLINE);
        graphics.fill(x - outer, y - outer + 1, x + outer, y + outer - 1, OUTLINE);
        graphics.fill(x - PIN + 1, y - PIN, x + PIN - 1, y + PIN, color);
        graphics.fill(x - PIN, y - PIN + 1, x + PIN, y + PIN - 1, color);
        if (!filled) {
            graphics.fill(x - 1, y - 1, x + 1, y + 1, OUTLINE);
        }
    }
}
