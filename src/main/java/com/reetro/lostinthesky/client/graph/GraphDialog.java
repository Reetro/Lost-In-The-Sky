package com.reetro.lostinthesky.client.graph;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** A window in the middle of the editor: a title, whatever it's for, a line for what's wrong, and buttons. */
abstract class GraphDialog implements Popup {
    protected static final int PADDING = 8;
    protected static final int TEXT = 0xFFE0E6F0;
    protected static final int DIM_TEXT = 0xFF98A2B8;
    private static final int WARN_TEXT = 0xFFFFC65C;
    private static final int SHADE = 0x90000000;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int BACKGROUND = 0xFF20242F;
    private static final int TITLE = 18;
    private static final int BUTTON = 18;

    protected final Font font;
    protected final int left;
    protected final int top;
    protected final int right;
    protected final int bottom;
    private final Component title;
    private final List<Button> buttons = new ArrayList<>();
    @Nullable
    private Component problem;
    private boolean done;

    protected GraphDialog(Font font, Component title, int screenWidth, int screenHeight, int width, int height) {
        this.font = font;
        this.title = title;
        int w = Math.min(width, screenWidth - 8);
        int h = Math.min(height, screenHeight - 8);
        left = (screenWidth - w) / 2;
        top = (screenHeight - h) / 2;
        right = left + w;
        bottom = top + h;
    }

    /** Where there's room for what it's for. */
    protected int contentTop() {
        return top + TITLE + 4;
    }

    protected int contentBottom() {
        return bottom - PADDING - BUTTON - 14;
    }

    /** Along the bottom, filling it. Cancel is added after them. */
    protected void addButtons(Component[] labels, Runnable[] actions) {
        int count = labels.length + 1;
        int width = (right - left - PADDING * 2 - (count - 1) * 4) / count;
        for (int i = 0; i < count; i++) {
            Component label = i < labels.length ? labels[i] : CommonComponents.GUI_CANCEL;
            Runnable action = i < labels.length ? actions[i] : this::close;
            buttons.add(Button.builder(label, b -> action.run())
                    .bounds(left + PADDING + i * (width + 4), bottom - PADDING - BUTTON, width, BUTTON).build());
        }
    }

    protected EditBox textBox(int maxLength, Component label) {
        EditBox box = new EditBox(font, left + PADDING, contentTop(), right - left - PADDING * 2, 18, label);
        box.setMaxLength(maxLength);
        box.setFocused(true);
        box.setResponder(text -> problem = null);
        return box;
    }

    protected void problem(@Nullable Component problem) {
        this.problem = problem;
    }

    protected void close() {
        done = true;
    }

    /** Enter. */
    protected void confirm() {
    }

    @Nullable
    protected EditBox box() {
        return null;
    }

    protected abstract void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick);

    protected void contentClicked(double mouseX, double mouseY, int button) {
    }

    @Override
    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    @Override
    public boolean closesOutside() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, Font font, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), SHADE);
        graphics.fill(left, top, right, bottom, BORDER);
        graphics.fill(left + 1, top + 1, right - 1, bottom - 1, BACKGROUND);
        graphics.drawString(font, title, left + PADDING, top + 7, TEXT, false);
        renderContent(graphics, mouseX, mouseY, partialTick);
        if (problem != null) {
            graphics.drawString(font, problem, left + PADDING, bottom - PADDING - BUTTON - 11, WARN_TEXT, false);
        }
        buttons.forEach(button -> button.render(graphics, mouseX, mouseY, partialTick));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (buttons.stream().noneMatch(b -> b.mouseClicked(mouseX, mouseY, button))) {
            EditBox box = box();
            if (box != null) {
                box.mouseClicked(mouseX, mouseY, button);
                box.setFocused(true);
            }
            contentClicked(mouseX, mouseY, button);
        }
        return done;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
        } else if (box() != null) {
            box().keyPressed(key, scanCode, modifiers);
        }
        return done;
    }

    @Override
    public void charTyped(char character, int modifiers) {
        if (box() != null) {
            box().charTyped(character, modifiers);
        }
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double steps) {
    }
}
