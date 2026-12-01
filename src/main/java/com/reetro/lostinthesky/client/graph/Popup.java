package com.reetro.lostinthesky.client.graph;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** A window over the editor. While it's open it gets all input. Esc always closes it. */
interface Popup {
    boolean contains(double mouseX, double mouseY);

    /** Clicking outside it closes it. */
    boolean closesOutside();

    void render(GuiGraphics graphics, Font font, int mouseX, int mouseY, float partialTick);

    /** True if it's done and should close. */
    boolean mouseClicked(double mouseX, double mouseY, int button);

    /** True if it's done and should close. */
    boolean keyPressed(int key, int scanCode, int modifiers);

    void charTyped(char character, int modifiers);

    void mouseScrolled(double mouseX, double mouseY, double steps);
}
