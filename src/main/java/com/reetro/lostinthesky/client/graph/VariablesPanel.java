package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The graph's variables, down the right side of the editor. A card for each: its name and type on top (drag that onto
 * the canvas for a variable node, double-click the name to rename it, x to remove it), and a control for its value
 * under it. + adds one.
 */
final class VariablesPanel {
    static final int WIDTH = 165;
    private static final int HEADER = 16;
    private static final int CARD = 34;
    private static final int PADDING = 5;
    private static final int TOP_LINE = 13;
    private static final int VALUE_TOP = 15;
    private static final int VALUE_HEIGHT = 15;
    private static final int SMALL_BUTTON = 12;
    private static final int GAP = 3;
    /** A press can move this far before it's a drag. */
    private static final double DRAG_DISTANCE = 3.0;
    private static final long DOUBLE_CLICK = 300L;

    private static final int BACKGROUND = 0xE020242F;
    private static final int HEADER_COLOR = 0xE82A2F3D;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int LINE = 0x40FFFFFF;
    private static final int BUTTON = 0xFF3A4258;
    private static final int BUTTON_HOVER = 0xFF4A5470;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;
    private static final int BAD_TEXT = 0xFFFF7A7A;

    /** What it needs from the editor. */
    interface Host extends WorldRefActions {
        GraphModel graph();

        /** Variables have come, gone or been renamed: nodes may look different. */
        void changed();

        void say(Component message);

        void open(Popup popup);
    }

    /** A variable's card and its text boxes, if it has any. */
    private record Card(int index, List<EditBox> boxes) {
    }

    private final Host host;
    private Font font;
    private int left;
    private int top;
    private int right;
    private int bottom;
    private int scroll;
    private List<Card> cards = List.of();
    @Nullable
    private EditBox focused;
    /** Renaming this variable, or -1. */
    private int renaming = -1;
    @Nullable
    private EditBox renameBox;
    /** Pressed on this card's top line, or -1: it may become a drag. */
    private int pressed = -1;
    private boolean dragging;
    private double pressX;
    private double pressY;
    private double mouseX;
    private double mouseY;
    private int lastClicked = -1;
    private long lastClickTime;

    VariablesPanel(Host host) {
        this.host = host;
    }

    void setBounds(Font font, int left, int top, int right, int bottom) {
        this.font = font;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        rebuild();
    }

    /** Makes the cards again, from the graph's variables as they are now. */
    void rebuild() {
        focused = null;
        renaming = -1;
        renameBox = null;
        pressed = -1;
        dragging = false;
        List<GraphVariable> variables = host.graph().variables();
        List<Card> made = new ArrayList<>();
        for (int i = 0; i < variables.size(); i++) {
            made.add(new Card(i, boxesFor(variables.get(i))));
        }
        cards = made;
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    private List<EditBox> boxesFor(GraphVariable variable) {
        return switch (variable.type()) {
            case NUMBER -> List.of(numberBox(variable.number(), variable::setNumber));
            case STRING -> List.of(ValueBoxes.string(font, 10, VALUE_HEIGHT, variable));
            case VECTOR3 -> List.of(
                    numberBox(variable.vector().x(), x -> variable.setVector(x, variable.vector().y(), variable.vector().z())),
                    numberBox(variable.vector().y(), y -> variable.setVector(variable.vector().x(), y, variable.vector().z())),
                    numberBox(variable.vector().z(), z -> variable.setVector(variable.vector().x(), variable.vector().y(), z)));
            case BOOLEAN, WORLD_REF, ANY -> List.of();
        };
    }

    private EditBox numberBox(double value, java.util.function.DoubleConsumer set) {
        return ValueBoxes.number(font, 10, VALUE_HEIGHT, value, set);
    }

    // ---------------------------------------------------------------- where things are

    private int listTop() {
        return top + HEADER;
    }

    private int maxScroll() {
        return Math.max(0, cards.size() * CARD - (bottom - listTop()));
    }

    private int cardTop(int card) {
        return listTop() + card * CARD - scroll;
    }

    /** The card there, or -1. */
    private int cardAt(double x, double y) {
        if (x < left || x >= right || y < listTop() || y >= bottom) {
            return -1;
        }
        int card = Mth.floor((y - listTop() + scroll) / CARD);
        return card < cards.size() ? card : -1;
    }

    private int addLeft() {
        return right - PADDING - SMALL_BUTTON;
    }

    private int removeLeft() {
        return right - PADDING - 8;
    }

    private static boolean in(double x, double y, int x0, int y0, int x1, int y1) {
        return x >= x0 && x < x1 && y >= y0 && y < y1;
    }

    private void placeBoxes() {
        int width = right - left - PADDING * 2;
        for (Card card : cards) {
            int y = cardTop(card.index()) + VALUE_TOP;
            int each = (width - (card.boxes().size() - 1) * GAP) / Math.max(1, card.boxes().size());
            for (int i = 0; i < card.boxes().size(); i++) {
                EditBox box = card.boxes().get(i);
                box.setX(left + PADDING + i * (each + GAP));
                box.setY(y);
                box.setWidth(each);
            }
        }
        if (renameBox != null && renaming >= 0) {
            renameBox.setX(left + PADDING + 9);
            renameBox.setY(cardTop(renaming) + 1);
            renameBox.setWidth(removeLeft() - GAP - left - PADDING - 9);
        }
    }

    // ---------------------------------------------------------------- drawing

    void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        placeBoxes();
        graphics.fill(left, top, right, bottom, BACKGROUND);
        graphics.fill(left, top, right, top + HEADER, HEADER_COLOR);
        graphics.fill(left, top, left + 1, bottom, BORDER);
        graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.variables"), left + PADDING + 1, top + 4, TEXT, false);
        smallButton(graphics, Component.literal("+"), addLeft(), top + 2, SMALL_BUTTON, SMALL_BUTTON, mouseX, mouseY);
        if (cards.isEmpty()) {
            int y = listTop() + 4;
            for (FormattedCharSequence line : font.split(Component.translatable("gui.lost_in_the_sky.graph.no_variables"),
                    right - left - PADDING * 2)) {
                graphics.drawString(font, line, left + PADDING + 1, y, DIM_TEXT, false);
                y += font.lineHeight + 1;
            }
            return;
        }
        graphics.enableScissor(left + 1, listTop(), right, bottom);
        for (Card card : cards) {
            int y = cardTop(card.index());
            if (y + CARD > listTop() && y < bottom) {
                renderCard(graphics, card, y, mouseX, mouseY, partialTick);
            }
        }
        graphics.disableScissor();
        if (maxScroll() > 0) {
            int height = bottom - listTop();
            int bar = Math.max(8, height * height / (cards.size() * CARD));
            int y = listTop() + (height - bar) * scroll / maxScroll();
            graphics.fill(right - 2, y, right, y + bar, BORDER);
        }
    }

    private void renderCard(GuiGraphics graphics, Card card, int y, int mouseX, int mouseY, float partialTick) {
        GraphVariable variable = host.graph().variables().get(card.index());
        int color = NodeText.color(variable.type());
        graphics.fill(left + 1, y + CARD - 1, right, y + CARD, LINE);
        graphics.fill(left + PADDING, y + 4, left + PADDING + 5, y + 9, color);
        Component type = NodeText.type(variable.type());
        int typeLeft = removeLeft() - GAP - font.width(type);
        if (card.index() == renaming && renameBox != null) {
            renameBox.render(graphics, mouseX, mouseY, partialTick);
        } else {
            graphics.drawString(font, font.plainSubstrByWidth(variable.name(), typeLeft - GAP - left - PADDING - 9),
                    left + PADDING + 9, y + 3, TEXT, false);
            graphics.drawString(font, type, typeLeft, y + 3, DIM_TEXT, false);
        }
        boolean overRemove = in(mouseX, mouseY, removeLeft() - 1, y + 1, right - PADDING + 1, y + TOP_LINE);
        graphics.drawString(font, "x", removeLeft() + 1, y + 3, overRemove ? BAD_TEXT : DIM_TEXT, false);

        int valueTop = y + VALUE_TOP;
        switch (variable.type()) {
            case BOOLEAN -> {
                Component value = Component.translatable("gui.lost_in_the_sky.graph." + (variable.bool() ? "true" : "false"));
                smallButton(graphics, value, left + PADDING, valueTop, right - left - PADDING * 2, VALUE_HEIGHT, mouseX, mouseY);
            }
            case WORLD_REF -> {
                WorldRef ref = variable.worldRef();
                int[] buttons = worldRefButtons();
                Component label = ref.isSet() ? Component.literal(ref.label())
                        : Component.translatable("gui.lost_in_the_sky.graph.nothing");
                graphics.drawString(font, ValueBoxes.fit(font, label.getString(), buttons[0] - GAP - left - PADDING),
                        left + PADDING, valueTop + 4, ref.isSet() ? TEXT : DIM_TEXT, false);
                for (int i = 0; i < WORLD_REF_BUTTONS.length; i++) {
                    smallButton(graphics, Component.translatable(WORLD_REF_BUTTONS[i]), buttons[i * 2], valueTop, buttons[i * 2 + 1],
                            VALUE_HEIGHT, mouseX, mouseY);
                }
            }
            default -> card.boxes().forEach(box -> box.render(graphics, mouseX, mouseY, partialTick));
        }
    }

    static final String[] WORLD_REF_BUTTONS = {"gui.lost_in_the_sky.graph.pick", "gui.lost_in_the_sky.graph.nearby",
            "gui.lost_in_the_sky.graph.clear"};

    /** Left and width of each of {@link #WORLD_REF_BUTTONS}, right-aligned. */
    private int[] worldRefButtons() {
        return buttonsEndingAt(font, right - PADDING, GAP);
    }

    static int[] buttonsEndingAt(Font font, int right, int gap) {
        int[] out = new int[WORLD_REF_BUTTONS.length * 2];
        int x = right;
        for (int i = WORLD_REF_BUTTONS.length - 1; i >= 0; i--) {
            int width = font.width(Component.translatable(WORLD_REF_BUTTONS[i])) + 6;
            x -= width;
            out[i * 2] = x;
            out[i * 2 + 1] = width;
            x -= gap;
        }
        return out;
    }

    private void smallButton(GuiGraphics graphics, Component label, int x, int y, int width, int height, int mouseX, int mouseY) {
        graphics.fill(x, y, x + width, y + height, in(mouseX, mouseY, x, y, x + width, y + height) ? BUTTON_HOVER : BUTTON);
        graphics.drawString(font, label, x + (width - font.width(label)) / 2, y + (height - 8) / 2, TEXT, false);
    }

    /** The name of the variable being dragged out, at the mouse. */
    void renderDrag(GuiGraphics graphics) {
        if (!dragging || pressed < 0 || pressed >= cards.size()) {
            return;
        }
        GraphVariable variable = host.graph().variables().get(pressed);
        int x = (int) mouseX + 6;
        int y = (int) mouseY - 6;
        int width = font.width(variable.name()) + 12;
        graphics.fill(x, y, x + width, y + 14, 0xC0000000 | NodeText.color(variable.type()) & 0xFFFFFF);
        graphics.drawString(font, variable.name(), x + 6, y + 3, 0xFFFFFFFF, false);
    }

    // ---------------------------------------------------------------- input

    boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }

    /** Typing goes here. */
    boolean hasFocus() {
        return focused != null || renameBox != null;
    }

    /** True if it was for the panel. */
    boolean mouseClicked(double x, double y, int button) {
        if (!contains(x, y)) {
            unfocus();
            return false;
        }
        placeBoxes();
        if (renameBox != null && !renameBox.isMouseOver(x, y)) {
            finishRename();
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return true;
        }
        if (in(x, y, addLeft(), top + 2, addLeft() + SMALL_BUTTON, top + 2 + SMALL_BUTTON)) {
            unfocus();
            host.open(addMenu());
            return true;
        }
        int card = cardAt(x, y);
        if (card < 0) {
            unfocus();
            return true;
        }
        int cardTop = cardTop(card);
        GraphVariable variable = host.graph().variables().get(card);
        if (y < cardTop + VALUE_TOP) {
            unfocus();
            if (in(x, y, removeLeft() - 1, cardTop + 1, right - PADDING + 1, cardTop + TOP_LINE)) {
                host.graph().removeVariable(card);
                rebuild();
                host.changed();
            } else if (renameBox != null && renameBox.isMouseOver(x, y)) {
                renameBox.mouseClicked(x, y, button);
            } else if (card == lastClicked && Util.getMillis() - lastClickTime < DOUBLE_CLICK) {
                startRename(card);
            } else {
                lastClicked = card;
                lastClickTime = Util.getMillis();
                pressed = card;
                pressX = x;
                pressY = y;
            }
            return true;
        }
        int valueTop = cardTop + VALUE_TOP;
        switch (variable.type()) {
            case BOOLEAN -> {
                unfocus();
                if (in(x, y, left + PADDING, valueTop, right - PADDING, valueTop + VALUE_HEIGHT)) {
                    variable.setBool(!variable.bool());
                }
            }
            case WORLD_REF -> {
                unfocus();
                int[] buttons = worldRefButtons();
                if (in(x, y, buttons[0], valueTop, buttons[0] + buttons[1], valueTop + VALUE_HEIGHT)) {
                    host.pick(variable);
                } else if (in(x, y, buttons[2], valueTop, buttons[2] + buttons[3], valueTop + VALUE_HEIGHT)) {
                    host.nearby(variable, buttons[2], valueTop + VALUE_HEIGHT);
                } else if (in(x, y, buttons[4], valueTop, buttons[4] + buttons[5], valueTop + VALUE_HEIGHT)) {
                    variable.setWorldRef(WorldRef.NOTHING);
                }
            }
            default -> {
                EditBox hit = cards.get(card).boxes().stream().filter(box -> box.isMouseOver(x, y)).findFirst().orElse(null);
                boolean already = hit != null && hit == focused;
                focus(hit);
                if (hit != null) {
                    hit.mouseClicked(x, y, button);
                    if (!already) {
                        ValueBoxes.selectAll(hit); // so typing replaces it
                    }
                }
            }
        }
        return true;
    }

    private DropdownMenu addMenu() {
        List<DropdownMenu.Item> items = new ArrayList<>();
        for (VariableType type : VariableType.values()) {
            if (type == VariableType.ANY) {
                continue; // only for pins
            }
            items.add(new DropdownMenu.Item(NodeText.type(type), () -> add(type), false));
        }
        int width = 0;
        for (DropdownMenu.Item item : items) {
            width = Math.max(width, font.width(item.label()) + 16);
        }
        return new DropdownMenu(font, Math.min(addLeft(), right - width), top + HEADER - 1, items);
    }

    private void add(VariableType type) {
        int index = host.graph().addVariable(new GraphVariable(NodeText.type(type).getString(), type));
        if (index < 0) {
            host.say(Component.translatable("gui.lost_in_the_sky.graph.too_many_variables"));
            return;
        }
        rebuild();
        scroll = maxScroll(); // show the new one
        host.changed();
    }

    private void startRename(int card) {
        renaming = card;
        renameBox = new EditBox(font, 0, 0, 10, 11, Component.empty());
        renameBox.setMaxLength(GraphVariable.MAX_NAME);
        renameBox.setValue(host.graph().variables().get(card).name());
        renameBox.setFocused(true);
        renameBox.setCursorPosition(renameBox.getValue().length());
        renameBox.setHighlightPos(0);
        pressed = -1;
    }

    private void finishRename() {
        if (renameBox == null) {
            return;
        }
        String name = renameBox.getValue().strip();
        GraphVariable variable = host.graph().variable(renaming);
        if (variable != null && !name.equals(variable.name())) {
            if (host.graph().rename(renaming, name)) {
                host.changed();
            } else {
                host.say(Component.translatable("gui.lost_in_the_sky.graph.problem.variable_name"));
            }
        }
        renameBox = null;
        renaming = -1;
    }

    private void focus(@Nullable EditBox box) {
        if (focused != null && focused != box) {
            focused.setFocused(false);
        }
        focused = box;
        if (box != null) {
            box.setFocused(true);
        }
    }

    private void unfocus() {
        focus(null);
        finishRename();
    }

    void mouseDragged(double x, double y) {
        mouseX = x;
        mouseY = y;
        if (pressed >= 0 && !dragging && Math.hypot(x - pressX, y - pressY) > DRAG_DISTANCE) {
            dragging = true;
        }
    }

    /** Pressed on a variable and may be dragging it. */
    boolean isPressed() {
        return pressed >= 0;
    }

    /** Let go: the variable that was dragged out, or -1 if it was only a click. */
    int release() {
        int dropped = dragging ? pressed : -1;
        pressed = -1;
        dragging = false;
        return dropped;
    }

    boolean mouseScrolled(double x, double y, double steps) {
        if (!contains(x, y)) {
            return false;
        }
        scroll = Mth.clamp(scroll - Mth.floor(steps * CARD + 0.5), 0, maxScroll());
        return true;
    }

    /** Only while it has the focus. Enter and Esc finish typing. */
    boolean keyPressed(int key, int scanCode, int modifiers) {
        if (renameBox != null) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                finishRename();
            } else if (key == GLFW.GLFW_KEY_ESCAPE) {
                renameBox = null;
                renaming = -1;
            } else {
                renameBox.keyPressed(key, scanCode, modifiers);
            }
            return true;
        }
        if (focused != null) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
                focus(null);
            } else {
                focused.keyPressed(key, scanCode, modifiers);
            }
            return true;
        }
        return false;
    }

    boolean charTyped(char character, int modifiers) {
        EditBox box = renameBox != null ? renameBox : focused;
        if (box == null) {
            return false;
        }
        box.charTyped(character, modifiers);
        return true;
    }
}
