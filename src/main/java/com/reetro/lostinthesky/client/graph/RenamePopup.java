package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Renames a node (event nodes, by double-clicking their title), over its title bar. The new title takes effect as it's
 * typed; empty gives it its type's name back. Enter, Esc or a click elsewhere closes it.
 */
final class RenamePopup implements Popup {
    private static final int HEIGHT = 15;
    private static final int PADDING = 3;
    private static final int WIDTH = 150;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int BACKGROUND = 0xFF20242F;
    private static final int DIM_TEXT = 0xFF98A2B8;

    private final EditBox box;
    private final int left;
    private final int top;

    /** @param changed called whenever the title changes, so the node can be measured again */
    RenamePopup(Font font, AiNode node, int x, int y, int screenWidth, int screenHeight, Runnable changed) {
        left = Math.max(2, Math.min(x, screenWidth - WIDTH - 2));
        top = Math.max(2, Math.min(y, screenHeight - HEIGHT - PADDING * 2 - 2));
        Component hint = NodeText.title(node.type());
        box = new EditBox(font, left + PADDING, top + PADDING, WIDTH - PADDING * 2, HEIGHT, hint);
        box.setMaxLength(AiNode.MAX_TITLE);
        box.setValue(node.title().isEmpty() ? hint.getString() : node.title());
        box.setResponder(text -> {
            // Its own name back if it's cleared or typed as it was.
            node.setTitle(text.strip().equals(hint.getString()) ? "" : text);
            changed.run();
        });
        box.setFocused(true);
        box.moveCursorToEnd(false);
        box.setHighlightPos(0);
    }

    @Override
    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= left && mouseX < left + WIDTH && mouseY >= top && mouseY < top + HEIGHT + PADDING * 2;
    }

    @Override
    public boolean closesOutside() {
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, Font font, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left - 1, top - 1, left + WIDTH + 1, top + HEIGHT + PADDING * 2 + 1, BORDER);
        graphics.fill(left, top, left + WIDTH, top + HEIGHT + PADDING * 2, BACKGROUND);
        box.render(graphics, mouseX, mouseY, partialTick);
        if (box.getValue().isEmpty()) {
            graphics.drawString(font, box.getMessage(), box.getX() + 4, box.getY() + 4, DIM_TEXT, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        box.mouseClicked(mouseX, mouseY, button);
        box.setFocused(true);
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            return true;
        }
        box.keyPressed(key, scanCode, modifiers);
        return false;
    }

    @Override
    public void charTyped(char character, int modifiers) {
        box.charTyped(character, modifiers);
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double steps) {
    }
}
