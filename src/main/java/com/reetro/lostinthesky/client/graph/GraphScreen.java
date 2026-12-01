package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.AiControllerMenu;
import com.reetro.lostinthesky.ai.graph.GraphFormat;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.client.AiControllerScreen;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The AI controller's graph editor. It has a menu but isn't a container screen: item list mods would draw over the
 * canvas, and the inventory key would close it.
 *
 * <p>{@link #init} runs again whenever the window is resized, so don't keep or make anything there but widgets.
 */
public class GraphScreen extends Screen implements MenuAccess<AiControllerMenu> {
    private static final int TOOLBAR = 24;
    private static final int BUTTON_HEIGHT = 18;
    private static final int BUTTON_GAP = 3;
    /** How long a message stays in the status bar, in milliseconds. */
    private static final long MESSAGE_TIME = 6000L;
    private static final int STATUS_BAR = 14;
    private static final int BAR = 0xFF262B38;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;

    private final AiControllerMenu menu;
    private final Inventory inventory;
    private final GraphCanvas canvas = new GraphCanvas(new GraphModel());
    private final VariablesPanel variables = new VariablesPanel();
    private final GraphFiles files;
    @Nullable
    private Popup popup;
    /** What was last saved or loaded, to suggest when saving. */
    private String fileName = "";
    @Nullable
    private Component message;
    private long messageUntil;
    private final Set<String> openCategories = new HashSet<>();

    public GraphScreen(AiControllerMenu menu, Inventory inventory, Component title) {
        super(title);
        this.menu = menu;
        this.inventory = inventory;
        files = new GraphFiles(Minecraft.getInstance().gameDirectory.toPath().resolve(LostInTheSky.MODID).resolve("graphs"));
    }

    @Override
    public AiControllerMenu getMenu() {
        return menu;
    }

    @Override
    protected void init() {
        popup = null;
        addToolbar();
        canvas.setBounds(0, TOOLBAR, canvasRight(), height - STATUS_BAR);
        variables.setBounds(canvasRight(), TOOLBAR, width, height - STATUS_BAR);
        canvas.refresh(font);
    }

    private void addToolbar() {
        Component file = Component.translatable("gui.lost_in_the_sky.graph.file");
        int left = 8 + font.width(title) + 8;
        addButton(file, left, () -> popup = fileMenu(left));
        Component orders = Component.translatable("gui.lost_in_the_sky.graph.orders");
        Component center = Component.translatable("gui.lost_in_the_sky.graph.center");
        int ordersLeft = width - BUTTON_GAP - buttonWidth(orders);
        addButton(orders, ordersLeft, this::openOrders);
        addButton(center, ordersLeft - BUTTON_GAP - buttonWidth(center), canvas.camera::reset);
    }

    private int buttonWidth(Component label) {
        return font.width(label) + 12;
    }

    private void addButton(Component label, int x, Runnable action) {
        addRenderableWidget(Button.builder(label, b -> action.run()).bounds(x, BUTTON_GAP, buttonWidth(label), BUTTON_HEIGHT).build());
    }

    private DropdownMenu fileMenu(int left) {
        return new DropdownMenu(font, left, TOOLBAR - 1, List.of(
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.import_code"), this::importCode, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.import_file"), this::importFile, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.export_code"), this::exportCode, true),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.export_file"), this::exportFile, false)));
    }

    private int canvasRight() {
        return width - VariablesPanel.WIDTH;
    }

    private void openPalette(double mouseX, double mouseY) {
        popup = new NodePalette(font, openCategories, (int) mouseX, (int) mouseY, 0, TOOLBAR, canvasRight(),
                height - STATUS_BAR);
    }

    // ---------------------------------------------------------------- import and export

    private void say(String key, Object... values) {
        message = Component.translatable("gui.lost_in_the_sky.graph." + key, values);
        messageUntil = Util.getMillis() + MESSAGE_TIME;
    }

    private void importCode() {
        popup = new ImportCodeDialog(font, width, height, minecraft.keyboardHandler.getClipboard(), graph -> {
            canvas.setGraph(graph, font);
            say("imported_code");
        });
    }

    private void importFile() {
        popup = new ImportFileDialog(font, width, height, files, (name, graph) -> {
            canvas.setGraph(graph, font);
            fileName = name;
            say("imported_file", name);
        });
    }

    private void exportCode() {
        String code = GraphFormat.toCode(canvas.graph());
        minecraft.keyboardHandler.setClipboard(code);
        say("exported_code", code.length());
    }

    private void exportFile() {
        popup = new ExportFileDialog(font, width, height, files, canvas.graph(), fileName, name -> {
            fileName = name;
            say("exported_file", name);
        });
    }

    /** The menu stays open: the order screen uses the same one. */
    private void openOrders() {
        minecraft.setScreen(new AiControllerScreen(menu, inventory, title, this));
    }

    // ---------------------------------------------------------------- closing, as a container screen does

    @Override
    public void tick() {
        if (!minecraft.player.isAlive() || minecraft.player.isRemoved()) {
            minecraft.player.closeContainer();
        }
    }

    @Override
    public void onClose() {
        minecraft.player.closeContainer();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---------------------------------------------------------------- drawing

    /** Instead of the blurred world. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        canvas.render(graphics, font);
        variables.render(graphics, font, popup == null ? mouseX : -1, popup == null ? mouseY : -1);
        graphics.fill(0, 0, width, TOOLBAR, BAR);
        graphics.fill(0, TOOLBAR - 1, width, TOOLBAR, BORDER);
        graphics.drawString(font, title, 8, 8, TEXT, false);

        int barTop = height - STATUS_BAR;
        graphics.fill(0, barTop, width, height, BAR);
        graphics.fill(0, barTop, width, barTop + 1, BORDER);
        if (message != null && Util.getMillis() < messageUntil) {
            graphics.drawString(font, message, 8, barTop + 4, TEXT, false);
        } else {
            graphics.drawString(font, Component.translatable("gui.lost_in_the_sky.graph.hint"), 8, barTop + 4, DIM_TEXT, false);
        }
        Component zoom = Component.translatable("gui.lost_in_the_sky.graph.zoom", Mth.floor(canvas.camera.zoom() * 100.0 + 0.5));
        graphics.drawString(font, zoom, width - 8 - font.width(zoom), barTop + 4, DIM_TEXT, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean open = popup != null;
        super.render(graphics, open ? -1 : mouseX, open ? -1 : mouseY, partialTick);
        if (open) {
            popup.render(graphics, font, mouseX, mouseY, partialTick);
        }
    }

    // ---------------------------------------------------------------- input: Screen only passes on left-button drags

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (popup != null) {
            if (popup.contains(mouseX, mouseY)) {
                Popup clicked = popup;
                // It may have opened another one.
                if (clicked.mouseClicked(mouseX, mouseY, button) && popup == clicked) {
                    popup = null;
                }
                return true;
            }
            if (!popup.closesOutside()) {
                return true;
            }
            popup = null;
            // A right click may be about to open it there instead.
            return button == GLFW.GLFW_MOUSE_BUTTON_LEFT || canvas.mouseClicked(mouseX, mouseY, button);
        }
        if (super.mouseClicked(mouseX, mouseY, button)) {
            setFocused(null); // or Space and Enter would press the button again
            return true;
        }
        return canvas.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return canvas.mouseDragged(button, dragX, dragY) || super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (canvas.mouseReleased(button)) {
            if (canvas.contains(mouseX, mouseY)) {
                openPalette(mouseX, mouseY);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (popup != null) {
            popup.mouseScrolled(mouseX, mouseY, scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY) || variables.mouseScrolled(mouseX, mouseY, scrollY)
                || canvas.mouseScrolled(mouseX, mouseY, scrollY);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (popup != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE || popup.keyPressed(key, scanCode, modifiers)) {
                popup = null;
            }
            return true;
        }
        if (super.keyPressed(key, scanCode, modifiers)) {
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            canvas.camera.reset();
            return true;
        }
        return false;
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (popup != null) {
            popup.charTyped(character, modifiers);
            return true;
        }
        return super.charTyped(character, modifiers);
    }
}
