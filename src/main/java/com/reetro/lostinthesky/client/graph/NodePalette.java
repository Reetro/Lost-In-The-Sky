package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.NodeTypes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * The window with every node there is, to pick one from. Opened by right-clicking the canvas; made anew each time.
 * Clicking a category opens or closes it. Searching shows whatever is found, in closed ones too.
 */
final class NodePalette implements Popup {
    private static final int WIDTH = 110;
    /** At most: it's only as tall as what's in it. */
    private static final int HEIGHT = 150;
    private static final int ROW = 12;
    private static final int PADDING = 4;
    private static final int SEARCH = 16;
    private static final int MAX_SEARCH = 32;

    private static final int BORDER = 0xFF6A7FA8;
    private static final int BACKGROUND = 0xFF20242F;
    private static final int SEARCH_COLOR = 0xFF14161D;
    private static final int HOVER = 0xFF3A4258;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;

    private record Entry(NodeTypes.NodeType type, String title) {
    }

    /** @param node null: the category's heading */
    private record Row(NodeKind kind, Entry node) {
    }

    private final ScrollList list = new ScrollList(ROW);
    private final List<Entry> entries;
    private final List<Row> rows = new ArrayList<>();
    /** The categories that are open. Belongs to the editor, so it's remembered. */
    private final Set<NodeKind> open;
    private final Consumer<NodeTypes.NodeType> picked;
    private final EditBox search;
    private final int left;
    private final int top;
    private final int right;
    /** Where it ends: moves with how many rows there are, never past {@link #maxBottom}. */
    private int bottom;
    private final int maxBottom;

    /**
     * Opens at the mouse, or as near as it can and still be between these.
     *
     * @param picked gets the node that was picked
     */
    NodePalette(Font font, Set<NodeKind> open, int mouseX, int mouseY, int minX, int minY, int maxX, int maxY,
                Consumer<NodeTypes.NodeType> picked) {
        this.open = open;
        this.picked = picked;
        entries = NodeTypes.all().stream().map(type -> new Entry(type, NodeText.title(type.type()).getString()))
                .sorted(Comparator.comparing(Entry::title, String.CASE_INSENSITIVE_ORDER)).toList();
        int height = Math.min(HEIGHT, maxY - minY);
        left = Math.max(minX, Math.min(mouseX, maxX - WIDTH));
        top = Math.max(minY, Math.min(mouseY, maxY - height));
        right = left + WIDTH;
        maxBottom = top + height;
        bottom = maxBottom;
        Component hint = Component.translatable("gui.lost_in_the_sky.graph.search");
        search = new EditBox(font, left + PADDING + 3, top + PADDING + 4, WIDTH - PADDING * 2 - 6, 10, hint);
        search.setBordered(false);
        search.setMaxLength(MAX_SEARCH);
        search.setFocused(true);
        search.setResponder(text -> {
            filter();
            list.scrollTo(0);
        });
        list.setBounds(left + 1, top + PADDING * 2 + SEARCH, right - 1, bottom - 1);
        filter();
    }

    private boolean searching() {
        return !search.getValue().isBlank();
    }

    private boolean isOpen(NodeKind kind) {
        return searching() || open.contains(kind);
    }

    private void filter() {
        String wanted = search.getValue().strip().toLowerCase(Locale.ROOT);
        rows.clear();
        for (NodeKind kind : NodeKind.values()) {
            if (!kind.listed()) {
                continue;
            }
            List<Entry> found = entries.stream().filter(node -> node.type().kind() == kind
                    && node.title().toLowerCase(Locale.ROOT).contains(wanted)).toList();
            if (!found.isEmpty()) {
                rows.add(new Row(kind, null));
                if (isOpen(kind)) {
                    found.forEach(node -> rows.add(new Row(kind, node)));
                }
            }
        }
        list.setRows(rows.size());
        // As tall as its rows, or a line for "nothing found", and no taller than it may be.
        int listTop = top + PADDING * 2 + SEARCH;
        bottom = Math.min(maxBottom, listTop + Math.max(1, rows.size()) * ROW + PADDING);
        list.setBounds(left + 1, listTop, right - 1, bottom - 1);
    }

    @Override
    public boolean closesOutside() {
        return true;
    }

    @Override
    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    @Override
    public void render(GuiGraphics graphics, Font font, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, top, right, bottom, BORDER);
        graphics.fill(left + 1, top + 1, right - 1, bottom - 1, BACKGROUND);
        graphics.fill(left + PADDING, top + PADDING, right - PADDING, top + PADDING + SEARCH, SEARCH_COLOR);
        search.render(graphics, mouseX, mouseY, partialTick);
        // Its own hint doesn't show while it's focused, which it always is. Past the cursor.
        if (search.getValue().isEmpty()) {
            graphics.drawString(font, search.getMessage(), search.getX() + 8, search.getY(), DIM_TEXT, false);
        }
        if (rows.isEmpty()) {
            graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.nothing_found"), left + PADDING + 3,
                    top + PADDING * 2 + SEARCH + 2, DIM_TEXT, false);
        }
        list.render(graphics, mouseX, mouseY, (index, x, y, rowRight, hovered) -> {
            Row row = rows.get(index);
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

    /** True if that picked a node. */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int row = button == 0 ? list.rowAt(mouseX, mouseY) : -1;
        if (row >= 0) {
            Row clicked = rows.get(row);
            if (clicked.node() != null) {
                picked.accept(clicked.node().type());
                return true;
            }
            if (!searching()) {
                if (!open.remove(clicked.kind())) {
                    open.add(clicked.kind());
                }
                filter();
            }
            return false;
        }
        search.mouseClicked(mouseX, mouseY, button);
        search.setFocused(true);
        return false;
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double steps) {
        if (contains(mouseX, mouseY)) {
            list.mouseScrolled(steps);
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        search.keyPressed(key, scanCode, modifiers);
        return false;
    }

    @Override
    public void charTyped(char character, int modifiers) {
        search.charTyped(character, modifiers);
    }
}
