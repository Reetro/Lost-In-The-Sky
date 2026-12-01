package com.reetro.lostinthesky.client;

import com.reetro.lostinthesky.ai.AiControllerBlockEntity;
import com.reetro.lostinthesky.ai.AiControllerMenu;
import com.reetro.lostinthesky.ai.AiOrders;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * AI controller orders: Follow me / Stay here / Off, the follow distance, how many thrusters are linked (link them with
 * a wrench) and whether the ship is locked. Opened from the graph editor, sharing its menu. Drawn with plain fills, no texture.
 */
public class AiControllerScreen extends AbstractContainerScreen<AiControllerMenu> {
    private static final int WIDTH = 220;
    private static final int HEIGHT = 150;
    private static final int BACKGROUND = 0xE0202430;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;
    private static final int WARN_TEXT = 0xFFFFC65C;

    private final Screen graph;
    private Button followButton;
    private Button stayButton;
    private Button offButton;
    private Button distanceDown;
    private Button distanceUp;
    private Button learnButton;

    /** @param graph the graph editor to go back to */
    public AiControllerScreen(AiControllerMenu menu, Inventory inventory, Component title, Screen graph) {
        super(menu, inventory, title);
        this.graph = graph;
        imageWidth = WIDTH;
        imageHeight = HEIGHT;
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos + 8;
        int y = topPos + 22;
        int w = WIDTH - 16;
        addRenderableWidget(Button.builder(Component.translatable("gui.lost_in_the_sky.ai_controller.graph"),
                b -> minecraft.setScreen(graph)).bounds(leftPos + WIDTH - 52, topPos + 4, 44, 14).build());
        followButton = addRenderableWidget(Button.builder(
                Component.translatable("gui.lost_in_the_sky.ai_controller.follow"),
                b -> click(AiControllerBlockEntity.BUTTON_FOLLOW)).bounds(x, y, w, 20).build());
        distanceDown = addRenderableWidget(Button.builder(Component.literal("-"),
                b -> click(AiControllerBlockEntity.BUTTON_DISTANCE_DOWN)).bounds(x, y + 24, 20, 20).build());
        distanceUp = addRenderableWidget(Button.builder(Component.literal("+"),
                b -> click(AiControllerBlockEntity.BUTTON_DISTANCE_UP)).bounds(x + w - 20, y + 24, 20, 20).build());
        stayButton = addRenderableWidget(Button.builder(
                Component.translatable("gui.lost_in_the_sky.ai_controller.stay"),
                b -> click(AiControllerBlockEntity.BUTTON_STAY)).bounds(x, y + 48, (w - 4) / 2, 20).build());
        offButton = addRenderableWidget(Button.builder(
                Component.translatable("gui.lost_in_the_sky.ai_controller.off"),
                b -> click(AiControllerBlockEntity.BUTTON_OFF)).bounds(x + (w + 4) / 2, y + 48, (w - 4) / 2, 20).build());
        learnButton = addRenderableWidget(Button.builder(
                Component.translatable("gui.lost_in_the_sky.ai_controller.learn"),
                b -> click(AiControllerBlockEntity.BUTTON_LEARN)).bounds(x, y + 72, w, 20).build());
        updateButtons();
    }

    private void click(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateButtons();
    }

    private void updateButtons() {
        boolean onShip = menu.onShip();
        int distance = menu.followDistance();
        followButton.active = onShip;
        stayButton.active = onShip;
        offButton.active = onShip && (menu.mode() != AiOrders.Mode.OFF || menu.learning() > 0);
        learnButton.active = onShip && menu.powered() && menu.linkCount() > 0 && menu.learning() == 0;
        distanceDown.active = onShip && distance > AiOrders.MIN_DISTANCE;
        distanceUp.active = onShip && distance < AiOrders.MAX_DISTANCE;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x0 = leftPos;
        int y0 = topPos;
        graphics.fill(x0, y0, x0 + imageWidth, y0 + imageHeight, BORDER);
        graphics.fill(x0 + 1, y0 + 1, x0 + imageWidth - 1, y0 + imageHeight - 1, BACKGROUND);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, 8, 7, TEXT, false);

        Component distance = Component.translatable("gui.lost_in_the_sky.ai_controller.distance", menu.followDistance());
        graphics.drawCenteredString(font, distance, imageWidth / 2, 22 + 24 + 6, TEXT);

        Component linked = Component.translatable("gui.lost_in_the_sky.ai_controller.linked", menu.linkCount());
        graphics.drawCenteredString(font, linked, imageWidth / 2, imageHeight - 26, menu.linkCount() == 0 ? WARN_TEXT : DIM_TEXT);

        boolean on = menu.mode() != AiOrders.Mode.OFF;
        Component status;
        int color = WARN_TEXT;
        if (!menu.onShip()) {
            status = Component.translatable("message.lost_in_the_sky.ai_controller.not_on_ship");
        } else if (!menu.powered()) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.no_power");
        } else if (menu.learning() > 0) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.learning", menu.learning(), menu.learnTotal());
            color = TEXT;
        } else if (on && menu.locked()) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.locked");
        } else if (on && menu.linkCount() == 0) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.no_controls");
        } else if (on && !menu.canMove()) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.cant_move");
        } else if (on && !menu.canTurn()) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.cant_turn");
        } else if (menu.noWay()) {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.no_way");
        } else {
            status = Component.translatable("gui.lost_in_the_sky.ai_controller.mode." + menu.mode().name().toLowerCase(java.util.Locale.ROOT));
            color = DIM_TEXT;
        }
        graphics.drawCenteredString(font, status, imageWidth / 2, imageHeight - 14, color);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}
