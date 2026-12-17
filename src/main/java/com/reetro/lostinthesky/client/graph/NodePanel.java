package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.nodes.CustomEventNode;
import com.reetro.lostinthesky.ai.graph.NodeTypes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * Every node there is, down the left of the editor, and a "Call" task for each Custom Event in the graph, with a search box at the top and a collapsible heading per category.
 * Drag a node onto the canvas to put it there, or click it to put it in the middle of the view. Searching shows whatever
 * is found, in closed categories too.
 */
final class NodePanel {
    static final int WIDTH = 120;
    private static final int HEADER = 16;
    private static final int ROW = 12;
    private static final int PADDING = 4;
    private static final int SEARCH = 14;
    private static final int MAX_SEARCH = 32;
    private static final double DRAG_DISTANCE = 4.0;

    private static final int BACKGROUND = 0xE020242F;
    private static final int HEADER_COLOR = 0xE82A2F3D;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int SEARCH_COLOR = 0xFF14161D;
    private static final int SEARCH_FOCUSED = 0xFF6A7FA8;
    private static final int HOVER = 0xFF3A4258;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;


    /** What was picked: its type, and the event it calls if it's a Call Event. */
    record Picked(NodeTypes.NodeType type, @Nullable AiNode event) {
    }

    private final java.util.function.Supplier<GraphModel> graph;
    /** The graph's Custom Events and their titles when the list was last made, to make it again when they change. */
    private List<String> eventsSeen = List.of();

    NodePanel(java.util.function.Supplier<GraphModel> graph) {
        this.graph = graph;
    }

    /** @param node null: the category's heading */
    private record Row(NodeKind kind, @Nullable NodeEntry node) {
    }

    private final ScrollList list = new ScrollList(ROW);
    private final List<Row> rows = new ArrayList<>();
    /** Open categories: none to start with (Justin); searching shows what matches in closed ones too. */
    private final Set<NodeKind> open = EnumSet.noneOf(NodeKind.class);
    private List<NodeEntry> entries = List.of();
    private Font font;
    @Nullable
    private EditBox search;
    private int left;
    private int top;
    private int right;
    private int bottom;

    /** The node pressed on, which may be being dragged out. */
    @Nullable
    private NodeEntry pressed;
    private boolean dragging;
    /** The node row under the mouse while drawing, for its tooltip. */
    @Nullable
    private NodeEntry hovered;
    private double pressX;
    private double pressY;
    private double mouseX;
    private double mouseY;

    void setBounds(Font font, int left, int top, int right, int bottom) {
        this.font = font;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        String typed = search == null ? "" : search.getValue();
        boolean focused = search != null && search.isFocused();
        search = new EditBox(font, left + PADDING + 3, searchTop() + 3, right - left - PADDING * 2 - 6, 10,
                Component.translatable("gui.lost_in_the_sky.graph.search"));
        search.setBordered(false);
        search.setMaxLength(MAX_SEARCH);
        search.setValue(typed);
        search.setFocused(focused);
        search.setResponder(text -> {
            filter();
            list.scrollTo(0);
        });
        list.setBounds(left, listTop(), right - 1, bottom);
        makeEntries();
    }

    private List<AiNode> customEvents() {
        return graph.get().nodes().stream().filter(node -> node instanceof CustomEventNode).toList();
    }

    /** The node types, and a Call Event for each Custom Event in the graph. */
    private void makeEntries() {
        List<AiNode> events = customEvents();
        entries = NodeEntry.all(graph.get());
        eventsSeen = events.stream().map(event -> System.identityHashCode(event) + ":" + event.title()).toList();
        filter();
    }

    private int searchTop() {
        return top + HEADER + PADDING;
    }

    private int listTop() {
        return searchTop() + SEARCH + PADDING;
    }

    private boolean searching() {
        return search != null && !search.getValue().isBlank();
    }

    private boolean isOpen(NodeKind kind) {
        return searching() || open.contains(kind);
    }

    private void filter() {
        String wanted = search == null ? "" : search.getValue().strip().toLowerCase(Locale.ROOT);
        rows.clear();
        for (NodeKind kind : NodeKind.values()) {
            if (!kind.listed()) {
                continue;
            }
            List<NodeEntry> found = entries.stream().filter(node -> node.type().kind() == kind
                    && node.title().toLowerCase(Locale.ROOT).contains(wanted)).toList();
            if (!found.isEmpty()) {
                rows.add(new Row(kind, null));
                if (isOpen(kind)) {
                    found.forEach(node -> rows.add(new Row(kind, node)));
                }
            }
        }
        list.setRows(rows.size());
    }

    // ---------------------------------------------------------------- drawing

    void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Custom Events come, go and are renamed as the graph is edited.
        List<String> events = customEvents().stream().map(event -> System.identityHashCode(event) + ":" + event.title()).toList();
        if (!events.equals(eventsSeen)) {
            makeEntries();
        }
        graphics.fill(left, top, right, bottom, BACKGROUND);
        graphics.fill(left, top, right, top + HEADER, HEADER_COLOR);
        graphics.fill(right - 1, top, right, bottom, BORDER);
        graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.nodes"), left + PADDING + 1, top + 4,
                TEXT, false);
        int searchTop = searchTop();
        boolean focused = search.isFocused();
        if (focused) {
            graphics.fill(left + PADDING - 1, searchTop - 1, right - PADDING + 1, searchTop + SEARCH + 1, SEARCH_FOCUSED);
        }
        graphics.fill(left + PADDING, searchTop, right - PADDING, searchTop + SEARCH, SEARCH_COLOR);
        search.render(graphics, mouseX, mouseY, partialTick);
        if (search.getValue().isEmpty() && !focused) {
            graphics.drawString(font, search.getMessage(), search.getX(), search.getY(), DIM_TEXT, false);
        }
        if (rows.isEmpty()) {
            graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.nothing_found"), left + PADDING + 3,
                    listTop() + 2, DIM_TEXT, false);
        }
        hovered = null;
        list.render(graphics, mouseX, mouseY, (index, x, y, rowRight, hovered) -> {
            Row row = rows.get(index);
            if (hovered && row.node() != null) {
                this.hovered = row.node();
            }
            boolean heading = row.node() == null;
            if (hovered && !(heading && searching())) {
                graphics.fill(x, y, rowRight, y + ROW, HOVER);
            }
            if (heading) {
                drawArrow(graphics, x + PADDING, y + 3, isOpen(row.kind()));
                graphics.drawString(font, NodeText.category(row.kind()), x + PADDING + 10, y + 2, DIM_TEXT, false);
                return;
            }
            graphics.fill(x + PADDING + 10, y + 3, x + PADDING + 13, y + 9, NodeText.color(row.kind()));
            graphics.drawString(font, row.node().title(), x + PADDING + 18, y + 2, TEXT, false);
        });
    }

    /** What the node under the mouse does, beside it. Drawn over everything else, but not while dragging one out. */
    void renderTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        if (hovered == null || dragging) {
            return;
        }
        Component description = hovered.event() != null
                ? Component.translatable("gui.lost_in_the_sky.graph.call_event_tooltip", hovered.title().substring("Call ".length()))
                : NodeText.description(hovered.type().type());
        java.util.List<net.minecraft.util.FormattedCharSequence> lines = new java.util.ArrayList<>();
        lines.add(Component.literal(hovered.title()).withStyle(net.minecraft.ChatFormatting.BOLD).getVisualOrderText());
        lines.addAll(font.split(description, TOOLTIP_WIDTH));
        graphics.renderTooltip(font, lines, mouseX, mouseY);
    }

    /** How wide a node's tooltip gets before it wraps, in pixels. */
    private static final int TOOLTIP_WIDTH = 220;

    /** The node being dragged out, under the mouse. Drawn over everything else. */
    void renderDrag(GuiGraphics graphics) {
        if (!dragging || pressed == null) {
            return;
        }
        Component title = Component.literal(pressed.title());
        int x = (int) mouseX + 6;
        int y = (int) mouseY - 6;
        int width = font.width(title) + 12;
        graphics.fill(x, y, x + width, y + 14, 0xC0000000 | NodeText.color(pressed.type().kind()) & 0xFFFFFF);
        graphics.drawString(font, title, x + 6, y + 3, 0xFFFFFFFF, false);
    }

    /** Pointing down if it's open, right if not. */
    private static void drawArrow(GuiGraphics graphics, int x, int y, boolean open) {
        for (int i = 0; i < 3; i++) {
            if (open) {
                graphics.fill(x + i, y + 1 + i, x + 5 - i, y + 2 + i, DIM_TEXT);
            } else {
                graphics.fill(x + 1 + i, y + i, x + 2 + i, y + 5 - i, DIM_TEXT);
            }
        }
    }

    // ---------------------------------------------------------------- input

    boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }

    /** Typing goes here. */
    boolean hasFocus() {
        return search != null && search.isFocused();
    }

    void unfocus() {
        if (search != null) {
            search.setFocused(false);
        }
    }

    /** True if it was on the panel. Clicking anywhere else takes the focus off its search box. */
    boolean mouseClicked(double x, double y, int button) {
        if (!contains(x, y)) {
            unfocus();
            return false;
        }
        int searchTop = searchTop();
        boolean onSearch = y >= searchTop && y < searchTop + SEARCH && x >= left + PADDING && x < right - PADDING;
        search.setFocused(onSearch);
        if (onSearch) {
            search.mouseClicked(x, y, button);
            return true;
        }
        int index = button == 0 ? list.rowAt(x, y) : -1;
        if (index >= 0) {
            Row row = rows.get(index);
            if (row.node() != null) {
                pressed = row.node();
                dragging = false;
                pressX = mouseX = x;
                pressY = mouseY = y;
            } else if (!searching()) {
                if (!open.remove(row.kind())) {
                    open.add(row.kind());
                }
                filter();
            }
        }
        return true;
    }

    void mouseDragged(double x, double y) {
        mouseX = x;
        mouseY = y;
        if (pressed != null && !dragging && Math.hypot(x - pressX, y - pressY) > DRAG_DISTANCE) {
            dragging = true;
        }
    }

    /** Pressed on a node and may be dragging it. */
    boolean isPressed() {
        return pressed != null;
    }

    /** Was it dragged, rather than only clicked? Only meaningful before {@link #release()}. */
    boolean isDragging() {
        return dragging;
    }

    /** Let go: the node that was pressed (dragged out or clicked), or null. */
    @Nullable
    Picked release() {
        Picked released = pressed == null ? null : new Picked(pressed.type(), pressed.event());
        pressed = null;
        dragging = false;
        return released;
    }

    boolean mouseScrolled(double x, double y, double steps) {
        if (!contains(x, y)) {
            return false;
        }
        list.mouseScrolled(steps);
        return true;
    }

    boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE || key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER) {
            unfocus();
            return true;
        }
        search.keyPressed(key, scanCode, modifiers);
        return true;
    }

    boolean charTyped(char character, int modifiers) {
        return hasFocus() && search.charTyped(character, modifiers);
    }
}
