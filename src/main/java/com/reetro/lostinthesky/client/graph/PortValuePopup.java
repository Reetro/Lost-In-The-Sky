package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Edits the value of a port that has no variable wired in, over its box on the node. Drawn at normal size whatever the
 * zoom, since text boxes don't work scaled. Changes take effect as they're typed; Enter, Esc or a click elsewhere closes
 * it.
 */
final class PortValuePopup implements Popup {
    private static final int PADDING = 3;
    private static final int HEIGHT = 15;
    private static final int GAP = 3;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int BACKGROUND = 0xFF20242F;
    private static final int BUTTON = 0xFF3A4258;
    private static final int BUTTON_HOVER = 0xFF4A5470;
    private static final int DIM_TEXT = 0xFF98A2B8;

    private final Font font;
    private final GraphVariable value;
    private final WorldRefActions actions;
    private final List<EditBox> boxes;
    private final int left;
    private final int top;
    private final int right;
    private final int bottom;
    @Nullable
    private EditBox focused;

    /** Over the box at x, y, kept on the screen. */
    PortValuePopup(Font font, GraphVariable value, int x, int y, int screenWidth, int screenHeight, WorldRefActions actions) {
        this.font = font;
        this.value = value;
        this.actions = actions;
        int width = switch (value.type()) {
            case NUMBER -> 70;
            case STRING -> 140;
            case VECTOR3 -> 150;
            case WORLD_REF -> 175;
            case ANY -> 60;
            case BOOLEAN -> 60;
        };
        int inner = width - PADDING * 2;
        boxes = switch (value.type()) {
            case NUMBER -> List.of(ValueBoxes.number(font, inner, HEIGHT, value.number(), value::setNumber));
            case STRING -> List.of(ValueBoxes.string(font, inner, HEIGHT, value));
            case VECTOR3 -> {
                int each = (inner - GAP * 2) / 3;
                yield List.of(
                        ValueBoxes.number(font, each, HEIGHT, value.vector().x(), v -> value.setVector(v, value.vector().y(), value.vector().z())),
                        ValueBoxes.number(font, each, HEIGHT, value.vector().y(), v -> value.setVector(value.vector().x(), v, value.vector().z())),
                        ValueBoxes.number(font, each, HEIGHT, value.vector().z(), v -> value.setVector(value.vector().x(), value.vector().y(), v)));
            }
            case BOOLEAN, WORLD_REF, ANY -> List.of();
        };
        left = Math.max(2, Math.min(x, screenWidth - width - 2));
        top = Math.max(2, Math.min(y, screenHeight - HEIGHT - PADDING * 2 - 2));
        right = left + width;
        bottom = top + HEIGHT + PADDING * 2;
        int boxLeft = left + PADDING;
        for (EditBox box : boxes) {
            box.setX(boxLeft);
            box.setY(top + PADDING);
            boxLeft += box.getWidth() + GAP;
        }
        if (!boxes.isEmpty()) {
            focus(boxes.get(0));
            ValueBoxes.selectAll(boxes.get(0));
        }
    }

    private void focus(@Nullable EditBox box) {
        if (focused != null) {
            focused.setFocused(false);
        }
        focused = box;
        if (box != null) {
            box.setFocused(true);
        }
    }

    /** Left and width of Pick, Nearby and Clear, for a World Ref. */
    private int[] buttons() {
        return VariablesPanel.buttonsEndingAt(font, right - PADDING, GAP);
    }

    private static boolean in(double x, double y, int x0, int y0, int width, int height) {
        return x >= x0 && x < x0 + width && y >= y0 && y < y0 + height;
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
        boxes.forEach(box -> box.render(graphics, mouseX, mouseY, partialTick));
        if (value.type() == com.reetro.lostinthesky.ai.graph.VariableType.WORLD_REF) {
            int[] b = buttons();
            WorldRef ref = value.worldRef();
            graphics.drawString(font, ValueBoxes.fit(font, ValueBoxes.display(value), b[0] - GAP - left - PADDING),
                    left + PADDING + 1, top + PADDING + 4, ref.isSet() ? ValueBoxes.TEXT : DIM_TEXT, false);
            for (int i = 0; i < VariablesPanel.WORLD_REF_BUTTONS.length; i++) {
                button(graphics, Component.translatable(VariablesPanel.WORLD_REF_BUTTONS[i]), b[i * 2], b[i * 2 + 1], mouseX, mouseY);
            }
        }
    }

    private void button(GuiGraphics graphics, Component label, int x, int width, int mouseX, int mouseY) {
        int y = top + PADDING;
        graphics.fill(x, y, x + width, y + HEIGHT, in(mouseX, mouseY, x, y, width, HEIGHT) ? BUTTON_HOVER : BUTTON);
        graphics.drawString(font, label, x + (width - font.width(label)) / 2, y + 4, ValueBoxes.TEXT, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (value.type() == com.reetro.lostinthesky.ai.graph.VariableType.WORLD_REF) {
            int[] b = buttons();
            if (in(mouseX, mouseY, b[0], top + PADDING, b[1], HEIGHT)) {
                actions.pick(value);
                return true;
            }
            if (in(mouseX, mouseY, b[2], top + PADDING, b[3], HEIGHT)) {
                actions.nearby(value, b[2], bottom);
                return true;
            }
            if (in(mouseX, mouseY, b[4], top + PADDING, b[5], HEIGHT)) {
                value.setWorldRef(WorldRef.NOTHING);
                return true;
            }
            return false;
        }
        EditBox hit = boxes.stream().filter(box -> box.isMouseOver(mouseX, mouseY)).findFirst().orElse(null);
        if (hit != null) {
            boolean already = hit == focused;
            focus(hit);
            hit.mouseClicked(mouseX, mouseY, button);
            if (!already) {
                ValueBoxes.selectAll(hit);
            }
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB && boxes.size() > 1 && focused != null) {
            EditBox next = boxes.get((boxes.indexOf(focused) + 1) % boxes.size());
            focus(next);
            ValueBoxes.selectAll(next);
            return false;
        }
        if (focused != null) {
            focused.keyPressed(key, scanCode, modifiers);
        }
        return false;
    }

    @Override
    public void charTyped(char character, int modifiers) {
        if (focused != null) {
            focused.charTyped(character, modifiers);
        }
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double steps) {
    }
}
