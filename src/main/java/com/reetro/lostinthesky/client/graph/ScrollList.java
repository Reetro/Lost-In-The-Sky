package com.reetro.lostinthesky.client.graph;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

/** Rows of the same height in a box, as many as there are, that can be scrolled if they don't fit. */
final class ScrollList {
    private static final int BAR_WIDTH = 2;
    private static final int BAR = 0xFF6A7FA8;

    @FunctionalInterface
    interface RowDrawer {
        void draw(int row, int x, int y, int right, boolean hovered);
    }

    private final int rowHeight;
    private int left;
    private int top;
    private int right;
    private int bottom;
    private int rows;
    private int scroll;

    ScrollList(int rowHeight) {
        this.rowHeight = rowHeight;
    }

    void setBounds(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        scrollTo(scroll);
    }

    void setRows(int rows) {
        this.rows = rows;
        scrollTo(scroll);
    }

    void scrollTo(int pixels) {
        scroll = Mth.clamp(pixels, 0, maxScroll());
    }

    int scroll() {
        return scroll;
    }

    private int maxScroll() {
        return Math.max(0, rows * rowHeight - (bottom - top));
    }

    boolean contains(double mouseX, double mouseY) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    /** The row at this place on the screen, or -1. */
    int rowAt(double mouseX, double mouseY) {
        int row = contains(mouseX, mouseY) ? Mth.floor((mouseY - top + scroll) / rowHeight) : -1;
        return row < rows ? row : -1;
    }

    void mouseScrolled(double steps) {
        scrollTo(scroll - Mth.floor(steps * rowHeight * 2.0 + 0.5));
    }

    void render(GuiGraphics graphics, int mouseX, int mouseY, RowDrawer drawer) {
        int hovered = rowAt(mouseX, mouseY);
        graphics.enableScissor(left, top, right, bottom);
        for (int row = scroll / rowHeight; row < rows && row * rowHeight - scroll < bottom - top; row++) {
            drawer.draw(row, left, top + row * rowHeight - scroll, right, row == hovered);
        }
        if (maxScroll() > 0) {
            int height = bottom - top;
            int bar = Math.max(8, height * height / (rows * rowHeight));
            int y = top + (height - bar) * scroll / maxScroll();
            graphics.fill(right - BAR_WIDTH, y, right, y + bar, BAR);
        }
        graphics.disableScissor();
    }
}
