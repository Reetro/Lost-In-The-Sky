package com.reetro.lostinthesky.client.graph;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** The graph's variables, down the right side of the editor. */
final class VariablesPanel {
    static final int WIDTH = 112;
    private static final int HEADER = 16;
    private static final int ROW = 14;
    private static final int PADDING = 6;

    private static final int BACKGROUND = 0xFF20242F;
    private static final int HEADER_COLOR = 0xFF2A2F3D;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int HOVER = 0xFF2E3444;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;

    private final ScrollList list = new ScrollList(ROW);
    private int left;
    private int top;
    private int right;
    private int bottom;

    void setBounds(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        list.setRows(Placeholders.VARIABLES.size());
        list.setBounds(left + 1, top + HEADER, right, bottom);
    }

    void render(GuiGraphics graphics, Font font, int mouseX, int mouseY) {
        graphics.fill(left, top, right, bottom, BACKGROUND);
        graphics.fill(left, top, right, top + HEADER, HEADER_COLOR);
        graphics.fill(left, top, left + 1, bottom, BORDER);
        graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.variables"), left + PADDING, top + 4, TEXT, false);
        list.render(graphics, mouseX, mouseY, (row, x, y, rowRight, hovered) -> {
            Placeholders.Variable variable = Placeholders.VARIABLES.get(row);
            if (hovered) {
                graphics.fill(x, y, rowRight, y + ROW, HOVER);
            }
            graphics.fill(x + PADDING, y + 4, x + PADDING + 6, y + 10, variable.color());
            graphics.drawString(font, variable.name(), x + PADDING + 11, y + 3, TEXT, false);
            graphics.drawString(font, variable.type(), rowRight - PADDING - font.width(variable.type()), y + 3, DIM_TEXT, false);
        });
    }

    boolean mouseScrolled(double mouseX, double mouseY, double steps) {
        if (!list.contains(mouseX, mouseY)) {
            return false;
        }
        list.mouseScrolled(steps);
        return true;
    }
}
