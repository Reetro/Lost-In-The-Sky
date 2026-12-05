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
 * <p>An ordinary node: its title, a line of text, then a row for each dropdown ({@code Choice}, its box on the right),
 * each variable port (its pin on the right) and each output (its pin on the left). A tree pin on top if its kind has
 * one, and at the bottom one per branch, labelled if there are several. An output that goes with a bottom pin is drawn at
 * the bottom right beside it, with its own label. A variable node: just its variable's name, in
 * its type's color, with a pin on the left.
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
    private static final int RUNNING = 0xFF4CE06B;
    private static final int LIVE_BACK = 0xC0101318;
    private static final int LIVE_TEXT = 0xFF8CF5A0;
    private static final int PIN_COLOR = 0xFFE0E6F0;
    private static final int TITLE = 0xFFFFFFFF;
    private static final int TEXT = 0xFF98A2B8;

    final AiNode node;
    private final GraphModel graph;
    private final Component title;
    @Nullable
    private final Component text;
    private final List<Component> ports;
    private final List<Component> outputs;
    private final List<Component> choices;
    private final List<Component> branches;
    /** For each output, its row on the left side, or -1 if it's at the bottom beside its branch's pin. */
    private final int[] outputRow;
    /** For each port, its place among those on top, or -1 if its pin is on the right. */
    private final int[] topPlace;
    /** How far apart the pins on top are. */
    private final int topStep;
    /** For each bottom pin, the output beside it, or -1. */
    private final int[] branchOutput;
    /** For each bottom pin with an output beside it, how far apart the two pins are. */
    private final int[] gap;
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
            outputs = List.of();
            choices = List.of();
            branches = List.of();
            outputRow = new int[0];
            topPlace = new int[0];
            topStep = 0;
            branchOutput = new int[0];
            gap = new int[0];
            width = Math.max(WIDTH_STEP * 2, round(font.width(title) + PADDING * 2, WIDTH_STEP));
            height = HEADER;
            return;
        }
        title = !node.title().isEmpty() ? Component.literal(node.title())
                : node.shownTitle() != null ? Component.literal(node.shownTitle()) : NodeText.title(node.type());
        text = NodeText.text(node.type());
        ports = node.ports().stream().map(port -> NodeText.port(node.type(), port.id())).toList();
        outputs = node.outputs().stream().map(output -> NodeText.output(node.type(), output.id())).toList();
        choices = node.choices().stream().map(choice -> NodeText.choice(node.type(), choice.id())).toList();
        topPlace = new int[node.ports().size()];
        int onTop = 0;
        int topLabel = 0;
        for (int i = 0; i < topPlace.length; i++) {
            topPlace[i] = node.ports().get(i).onTop() ? onTop++ : -1;
            if (topPlace[i] >= 0) {
                topLabel = Math.max(topLabel, font.width(ports.get(i)));
            }
        }
        topStep = Math.max(PIN * 6, topLabel + 6);
        outputRow = new int[node.outputs().size()];
        branchOutput = new int[node.branches().size()];
        gap = new int[node.branches().size()];
        java.util.Arrays.fill(branchOutput, -1);
        int rows = 0;
        for (int i = 0; i < outputRow.length; i++) {
            int branch = node.outputBranch(i);
            if (branch >= 0 && branchOutput[branch] < 0) {
                outputRow[i] = -1;
                branchOutput[branch] = i;
            } else {
                outputRow[i] = rows++;
            }
        }
        boolean labelled = node.branches().size() > 1 || java.util.Arrays.stream(branchOutput).anyMatch(i -> i >= 0);
        branches = labelled
                ? node.branches().stream().map(branch -> NodeText.branch(node.type(), branch)).toList() : List.of();
        int wanted = Math.max(MIN_WIDTH, Math.max(font.width(title), font.width(text)) + PADDING * 2);
        for (Component row : ports) {
            wanted = Math.max(wanted, font.width(row) + VALUE_WIDTH + PADDING * 3);
        }
        for (Component row : choices) {
            wanted = Math.max(wanted, font.width(row) + VALUE_WIDTH + PADDING * 3);
        }
        for (int i = 0; i < outputs.size(); i++) {
            if (outputRow[i] >= 0) {
                wanted = Math.max(wanted, font.width(outputs.get(i)) + PADDING * 3);
            }
        }
        // Each bottom pin gets an equal share of the width: enough for its label, and its output's beside it.
        int share = 0;
        for (int b = 0; b < branches.size(); b++) {
            int label = font.width(branches.get(b));
            if (branchOutput[b] >= 0) {
                int other = font.width(outputs.get(branchOutput[b]));
                gap[b] = Math.max(PIN * 6, (label + other) / 2 + PADDING);
                share = Math.max(share, label / 2 + gap[b] + other / 2 + PADDING);
            } else {
                share = Math.max(share, label + PADDING);
            }
        }
        wanted = Math.max(wanted, share * branches.size());
        // Room right of the tree pin for the pins on top, half a step clear of the corner.
        wanted = Math.max(wanted, 2 * (onTop * topStep + topStep / 2));
        width = round(wanted, WIDTH_STEP);
        height = HEADER + ROW * (1 + choices.size() + ports.size() + rows) + 4 + (branches.isEmpty() ? 0 : ROW);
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

    /** On its title bar. */
    boolean inTitle(double x, double y) {
        return x >= left() && x < left() + width && y >= node.y() && y < node.y() + HEADER;
    }

    // ---------------------------------------------------------------- pins

    /** Where a port's pin is: on the right side of its row, or on the top edge right of the tree pin. */
    double portX(int port) {
        return topPlace[port] < 0 ? left() + width : node.x() + topStep * (topPlace[port] + 1);
    }

    double portY(int port) {
        return topPlace[port] < 0 ? portRowY(port) : node.y();
    }

    /** The middle of a row: 0 is the first after the text line. */
    private double rowY(int row) {
        return node.y() + HEADER + 2 + ROW * (row + 1) + 4;
    }

    /** The middle of a port's row, where its name and value box are. */
    double portRowY(int port) {
        return rowY(choices.size() + port);
    }

    double choiceY(int choice) {
        return rowY(choice);
    }

    /** Where an output's pin is: on the left, or at the bottom beside its branch's pin. */
    double outputY(int output) {
        return outputRow[output] < 0 ? bottomPinY() : rowY(choices.size() + ports.size() + outputRow[output]);
    }

    double outputX(int output) {
        if (outputRow[output] >= 0) {
            return left();
        }
        int branch = node.outputBranch(output);
        return branchMiddle(branch) + gap[branch] / 2.0;
    }

    /** The output whose pin is there, or -1. */
    int outputAt(double x, double y) {
        for (int i = 0; i < outputs.size(); i++) {
            if (Math.hypot(x - outputX(i), y - outputY(i)) <= PIN_HIT) {
                return i;
            }
        }
        return -1;
    }

    /** The box of a dropdown, in graph positions: left, top, right, bottom. */
    int[] choiceBox(int choice) {
        int y = (int) choiceY(choice);
        int right = left() + width - PADDING;
        return new int[]{right - VALUE_WIDTH, y - 5, right, y + 5};
    }

    /** The dropdown whose box is there, or -1. */
    int choiceAt(double x, double y) {
        for (int i = 0; i < choices.size(); i++) {
            int[] box = choiceBox(i);
            if (x >= box[0] && x < box[2] && y >= box[1] && y < box[3]) {
                return i;
            }
        }
        return -1;
    }

    /** The port whose pin is there, or -1. */
    int portAt(double x, double y) {
        for (int i = 0; i < ports.size(); i++) {
            if (Math.hypot(x - portX(i), y - portY(i)) <= PIN_HIT) {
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

    /** The middle of a bottom pin's share of the bottom: spread evenly if there are several. */
    private double branchMiddle(int branch) {
        int count = node.branches().size();
        return count <= 1 ? node.x() : left() + width * (2.0 * branch + 1.0) / (2.0 * count);
    }

    /** Where a bottom pin is: left of the middle of its share if there's an output beside it. */
    double bottomPinX(int branch) {
        return branchMiddle(branch) - (branch < gap.length ? gap[branch] / 2.0 : 0.0);
    }

    /** The bottom pin there, or -1. */
    int bottomPinAt(double x, double y) {
        for (int i = 0; i < node.branches().size(); i++) {
            if (Math.hypot(x - bottomPinX(i), y - bottomPinY()) <= PIN_HIT) {
                return i;
            }
        }
        return -1;
    }

    boolean hitsBottomPin(double x, double y) {
        return bottomPinAt(x, y) >= 0;
    }

    /** The bottom pin nearest that x, for something dropped on the node. */
    int nearestBranch(double x) {
        int best = 0;
        for (int i = 1; i < node.branches().size(); i++) {
            if (Math.abs(x - bottomPinX(i)) < Math.abs(x - bottomPinX(best))) {
                best = i;
            }
        }
        return best;
    }

    /** The value box of an unwired port, in graph positions: left, top, right, bottom. */
    int[] valueBox(int port) {
        int y = (int) portRowY(port);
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
     * @param hasParent   its top pin is wired
     * @param wired       which of its bottom pins are
     * @param hovered     the port whose value box the mouse is over, or -1
     * @param hoveredChoice the dropdown whose box the mouse is over, or -1
     * @param outputWired which of its outputs are wired into something
     * @param running     running on the controller now, or run since the last update
     * @param value       a variable node's value on the controller now, or null
     */
    void draw(GuiGraphics graphics, Font font, double zoom, boolean selected, boolean hasParent, boolean[] wired,
              int hovered, int hoveredChoice, boolean[] outputWired, boolean running, @Nullable String value) {
        int x0 = left();
        int y0 = node.y();
        int x1 = x0 + width;
        int y1 = y0 + height;
        boolean words = zoom >= MIN_TEXT_ZOOM;
        if (running) {
            // Running on the controller now: a green glow round it, outside the selection outline.
            graphics.fill(x0 - 1, y0 - 3, x1 + 1, y1 + 3, RUNNING);
            graphics.fill(x0 - 3, y0 - 1, x1 + 3, y1 + 1, RUNNING);
        }
        if (selected) {
            graphics.fill(x0, y0 - 1, x1, y1 + 1, SELECTED);
            graphics.fill(x0 - 1, y0, x1 + 1, y1, SELECTED);
        }
        if (value != null && words) {
            // A variable's value on the controller now, above it.
            String shown = font.plainSubstrByWidth(value, Math.max(width, 160));
            int textWidth = font.width(shown);
            int left = node.x() - textWidth / 2 - 3;
            graphics.fill(left, y0 - 13, left + textWidth + 6, y0 - 2, LIVE_BACK);
            graphics.drawString(font, shown, left + 3, y0 - 11, LIVE_TEXT, false);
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
            int y = (int) portRowY(i);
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
            if (topPlace[i] < 0) {
                drawPin(graphics, x1, y, NodeText.color(port.type()), port.isConnected());
            } else {
                int pinX = (int) portX(i);
                if (words) {
                    Component label = ports.get(i);
                    graphics.drawString(font, label, pinX - font.width(label) / 2, y0 - 13, NodeText.color(port.type()), false);
                }
                drawPin(graphics, pinX, y0, NodeText.color(port.type()), port.isConnected());
            }
        }
        for (int i = 0; i < choices.size(); i++) {
            int y = (int) choiceY(i);
            if (words) {
                graphics.drawString(font, choices.get(i), x0 + PADDING, y - 4, TEXT, false);
            }
            int[] box = choiceBox(i);
            graphics.fill(box[0], box[1], box[2], box[3], hoveredChoice == i ? VALUE_HOVER : VALUE_BOX);
            if (words) {
                var choice = node.choices().get(i);
                String shown = font.plainSubstrByWidth(
                        NodeText.option(node.type(), choice.id(), choice.selectedOption()).getString(), VALUE_WIDTH - 12);
                graphics.drawString(font, shown, box[0] + 4, y - 4, TEXT, false);
                // A small arrow: it's a dropdown.
                for (int a = 0; a < 3; a++) {
                    graphics.fill(box[2] - 7 + a, y - 1 + a, box[2] - 2 - a, y + a, TEXT);
                }
            }
        }
        for (int i = 0; i < outputs.size(); i++) {
            int x = (int) outputX(i);
            int y = (int) outputY(i);
            if (words) {
                Component label = outputs.get(i);
                if (outputRow[i] >= 0) {
                    graphics.drawString(font, label, x0 + PADDING, y - 4, TEXT, false);
                } else {
                    graphics.drawString(font, label, x - font.width(label) / 2, y1 - ROW + 1,
                            NodeText.color(node.outputs().get(i).type()), false);
                }
            }
            drawPin(graphics, x, y, NodeText.color(node.outputs().get(i).type()), i < outputWired.length && outputWired[i]);
        }
        if (words) {
            for (int i = 0; i < branches.size(); i++) {
                Component label = branches.get(i);
                graphics.drawString(font, label, (int) bottomPinX(i) - font.width(label) / 2, y1 - ROW + 1, TEXT, false);
            }
        }
        if (node.kind().hasParent()) {
            drawPin(graphics, node.x(), y0, PIN_COLOR, hasParent);
        }
        for (int i = 0; i < node.branches().size(); i++) {
            drawPin(graphics, (int) bottomPinX(i), y1, PIN_COLOR, i < wired.length && wired[i]);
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
