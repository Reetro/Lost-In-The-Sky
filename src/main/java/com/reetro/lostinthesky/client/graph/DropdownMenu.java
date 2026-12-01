package com.reetro.lostinthesky.client.graph;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** A menu that drops down from a toolbar button. */
final class DropdownMenu implements Popup {
    private static final int ROW = 14;
    private static final int PADDING = 8;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int BACKGROUND = 0xFF20242F;
    private static final int LINE = 0xFF3A4258;
    private static final int HOVER = 0xFF3A4258;
    private static final int TEXT = 0xFFE0E6F0;

    /** @param line there's a line above it */
    record Item(Component label, Runnable action, boolean line) {
    }

    private final List<Item> items;
    private final int left;
    private final int top;
    private final int right;
    private final int bottom;

    DropdownMenu(Font font, int left, int top, List<Item> items) {
        this.items = items;
        this.left = left;
        this.top = top;
        right = left + PADDING * 2 + items.stream().mapToInt(item -> font.width(item.label())).max().orElse(0);
        bottom = top + items.size() * ROW + 2;
    }

    /** The item there, or -1. */
    private int itemAt(double mouseX, double mouseY) {
        return mouseX > left && mouseX < right - 1 && mouseY >= top + 1 && mouseY < bottom - 1 ? (int) (mouseY - top - 1) / ROW : -1;
    }

    @Override
    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    @Override
    public boolean closesOutside() {
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, Font font, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, top, right, bottom, BORDER);
        graphics.fill(left + 1, top + 1, right - 1, bottom - 1, BACKGROUND);
        int hovered = itemAt(mouseX, mouseY);
        for (int i = 0; i < items.size(); i++) {
            int y = top + 1 + i * ROW;
            if (i == hovered) {
                graphics.fill(left + 1, y, right - 1, y + ROW, HOVER);
            }
            if (items.get(i).line()) {
                graphics.fill(left + 1, y, right - 1, y + 1, LINE);
            }
            graphics.drawString(font, items.get(i).label(), left + PADDING, y + 3, TEXT, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int item = button == 0 ? itemAt(mouseX, mouseY) : -1;
        if (item < 0) {
            return false;
        }
        items.get(item).action().run();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return false;
    }

    @Override
    public void charTyped(char character, int modifiers) {
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double steps) {
    }
}
