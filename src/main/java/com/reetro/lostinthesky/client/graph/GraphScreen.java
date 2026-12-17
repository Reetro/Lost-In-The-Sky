package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.AiControllerBlockEntity;
import com.reetro.lostinthesky.ai.AiControllerMenu;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphClipboard;
import com.reetro.lostinthesky.ai.graph.GraphFormat;
import com.reetro.lostinthesky.ai.graph.GraphFormatException;
import com.reetro.lostinthesky.ai.graph.GraphVariable;
import com.reetro.lostinthesky.network.SaveGraphPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.graph.NodeTypes;
import com.reetro.lostinthesky.ai.graph.WorldRef;
import java.util.EnumSet;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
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
    private static final int BAR = 0xE8262B38;
    private static final int BORDER = 0xFF6A7FA8;
    private static final int TEXT = 0xFFE0E6F0;
    private static final int DIM_TEXT = 0xFF98A2B8;
    private static final int WARN_TEXT = 0xFFFFC65C;

    private final AiControllerMenu menu;
    private final GraphCanvas canvas = new GraphCanvas(new GraphModel(), this::say, this::openPaletteFor,
            (port, x, y) -> popup = new PortValuePopup(font, port.value(), x, y, width, height, this.worldRefs()),
            (node, choice, x, y) -> {
                List<DropdownMenu.Item> options = new java.util.ArrayList<>();
                for (int i = 0; i < choice.options().size(); i++) {
                    int option = i;
                    options.add(new DropdownMenu.Item(NodeText.option(node.type(), choice.id(), choice.options().get(i)),
                            () -> choice.select(option), false));
                }
                popup = new DropdownMenu(font, x, y, options);
            });
    private final VariablesPanel variables = new VariablesPanel(new VariablesPanel.Host() {
        @Override
        public GraphModel graph() {
            return canvas.graph();
        }

        @Override
        public void pick(GraphVariable value) {
            GraphScreen.this.pick(value);
        }

        @Override
        public void nearby(GraphVariable value, int screenX, int screenY) {
            GraphScreen.this.nearby(value, screenX, screenY);
        }

        @Override
        public void changed() {
            canvas.refresh(font);
        }

        @Override
        public void say(Component message) {
            GraphScreen.this.say(message);
        }

        @Override
        public void open(Popup opened) {
            popup = opened;
        }
    });
    private final NodePanel nodes = new NodePanel(canvas::graph);
    /** The side panels' widths, dragged by their inner edges. Kept while the game runs. */
    private static int leftWidth = NodePanel.WIDTH;
    private static int rightWidth = VariablesPanel.WIDTH;
    private static final int MIN_LEFT = 80;
    /** Its variables' Pick, Nearby and Clear buttons need the room. */
    private static final int MIN_RIGHT = 150;
    /** The canvas keeps at least this much between them. */
    private static final int MIN_CANVAS = 120;
    /** How far from a panel's edge it can be grabbed. */
    private static final int EDGE_GRAB = 3;
    private static final int EDGE_HIGHLIGHT = 0xFFA9BCE0;

    private enum Edge { LEFT, RIGHT }

    /** The panel edge being dragged, if one is. */
    @Nullable
    private Edge resizing;
    private final GraphHistory history = new GraphHistory();
    /** Its saved graph couldn't be read, so closing mustn't save over it. */
    private boolean unreadable;
    @Nullable
    private byte[] lastSaved;
    @Nullable
    private Button onOffButton;
    @Nullable
    private Button frontButton;
    private final GraphFiles files;
    @Nullable
    private Popup popup;
    /** What was last saved or loaded, to suggest when saving. */
    private String fileName = "";
    @Nullable
    private Component message;
    private long messageUntil;
    private final Set<NodeKind> openCategories = EnumSet.noneOf(NodeKind.class);

    public GraphScreen(AiControllerMenu menu, Inventory inventory, Component title) {
        super(title);
        this.menu = menu;
        canvas.setRenamer((node, x, y) -> popup = new RenamePopup(font, canvas.graph(), node, x, y, width, height,
                () -> canvas.refresh(font)));
        byte[] saved = menu.savedGraph();
        if (saved.length > 0) {
            try {
                canvas.load(GraphFormat.read(saved));
            } catch (GraphFormatException e) {
                // Made with nodes this game doesn't have, perhaps. Don't save over it.
                unreadable = true;
                say("problem.saved");
            }
        }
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
        resizing = null;
        layOut();
        canvas.refresh(font);
        record();
    }

    private void addToolbar() {
        Component file = Component.translatable("gui.lost_in_the_sky.graph.file");
        int left = 8 + font.width(title) + 8;
        addButton(file, left, () -> popup = fileMenu(left));
        Component edit = Component.translatable("gui.lost_in_the_sky.graph.edit");
        int editLeft = left + buttonWidth(file) + BUTTON_GAP;
        addButton(edit, editLeft, () -> popup = editMenu(editLeft));
        // Wide enough for either label, so the others don't move when it changes.
        Component on = Component.translatable("gui.lost_in_the_sky.graph.turn_on");
        Component off = Component.translatable("gui.lost_in_the_sky.graph.turn_off");
        Component center = Component.translatable("gui.lost_in_the_sky.graph.center");
        int onOffWidth = Math.max(buttonWidth(on), buttonWidth(off));
        int x = width - BUTTON_GAP - onOffWidth;
        onOffButton = addButton(menu.isOn() ? off : on, x, onOffWidth, () -> click(AiControllerBlockEntity.BUTTON_ON_OFF));
        Component shaftFront = Component.translatable("gui.lost_in_the_sky.graph.front_shaft");
        Component otherFront = Component.translatable("gui.lost_in_the_sky.graph.front_other");
        int frontWidth = Math.max(buttonWidth(shaftFront), buttonWidth(otherFront));
        x -= BUTTON_GAP + frontWidth;
        frontButton = addButton(menu.frontFlipped() ? otherFront : shaftFront, x, frontWidth,
                () -> click(AiControllerBlockEntity.BUTTON_FRONT));
        frontButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("gui.lost_in_the_sky.graph.front.tooltip")));
        Component relearn = Component.translatable("gui.lost_in_the_sky.graph.relearn");
        x -= BUTTON_GAP + buttonWidth(relearn);
        addButton(relearn, x, buttonWidth(relearn), () -> click(AiControllerBlockEntity.BUTTON_RELEARN))
                .setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                        Component.translatable("gui.lost_in_the_sky.graph.relearn.tooltip")));
        x -= BUTTON_GAP + buttonWidth(center);
        addButton(center, x, buttonWidth(center), canvas.camera::reset);
        updateButtons();
    }

    // ---------------------------------------------------------------- world refs

    /** How far away things are listed as nearby, in blocks. */
    private static final double NEARBY = 32.0;
    private static final int MAX_NEARBY = 12;

    private WorldRefActions worldRefs() {
        return new WorldRefActions() {
            @Override
            public void pick(GraphVariable value) {
                GraphScreen.this.pick(value);
            }

            @Override
            public void nearby(GraphVariable value, int screenX, int screenY) {
                GraphScreen.this.nearby(value, screenX, screenY);
            }
        };
    }

    /** Hides the editor until something is right-clicked. Saved first, in case the editor never comes back. */
    private void pick(GraphVariable value) {
        popup = null;
        save();
        WorldRefPicker.start(this, value);
    }

    /** What's alive within {@link #NEARBY} blocks, nearest first, whoever is editing at the top. */
    private void nearby(GraphVariable value, int x, int y) {
        Player me = minecraft.player;
        List<DropdownMenu.Item> items = new java.util.ArrayList<>();
        items.add(new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.you", me.getName()),
                () -> value.setWorldRef(WorldRefPicker.me(me)), false));
        minecraft.level.getEntitiesOfClass(LivingEntity.class, me.getBoundingBox().inflate(NEARBY),
                        entity -> entity != me && entity.isAlive() && !entity.isSpectator())
                .stream().sorted(java.util.Comparator.comparingDouble(entity -> entity.distanceToSqr(me)))
                .limit(MAX_NEARBY - 1)
                .forEach(entity -> items.add(new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.away",
                        entity.getName(), Mth.floor(Math.sqrt(entity.distanceToSqr(me)) + 0.5)),
                        () -> value.setWorldRef(WorldRef.entity(entity.getUUID(), entity.getName().getString())), false)));
        int menuWidth = items.stream().mapToInt(item -> font.width(item.label()) + 16).max().orElse(0);
        int menuHeight = items.size() * 14 + 2;
        popup = new DropdownMenu(font, Math.max(2, Math.min(x, width - menuWidth - 2)),
                Math.max(2, Math.min(y, height - menuHeight - 2)), items);
    }

    /** Sent to the controller, as a menu button. */
    private void click(int button) {
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
    }

    private void updateButtons() {
        if (onOffButton == null) {
            return;
        }
        onOffButton.setMessage(Component.translatable("gui.lost_in_the_sky.graph." + (menu.isOn() ? "turn_off" : "turn_on")));
        onOffButton.active = menu.onShip();
        if (frontButton != null) {
            frontButton.setMessage(Component.translatable(
                    "gui.lost_in_the_sky.graph." + (menu.frontFlipped() ? "front_other" : "front_shaft")));
            frontButton.active = menu.onShip();
        }
    }

    /** What the controller is doing, or why it isn't, and whether that's a problem. */
    private Component status() {
        String key;
        Object[] values = {};
        if (!menu.onShip()) {
            key = "not_on_ship";
        } else if (!menu.powered()) {
            key = "no_power";
        } else if (!menu.isOn()) {
            key = "off";
        } else if (menu.locked()) {
            key = "locked";
        } else if (menu.linkCount() == 0) {
            key = "no_controls";
        } else if (menu.learning() > 0) {
            key = "learning"; // it does that by itself, the first time and after links change
            values = new Object[]{menu.learning(), menu.learnTotal()};
        } else if (!menu.canMove()) {
            key = "cant_move";
        } else if (!menu.canTurn()) {
            key = "cant_turn";
        } else {
            key = "on";
        }
        return Component.translatable("gui.lost_in_the_sky.graph.status." + key, values);
    }

    /** As much of it as fits in that width, ending in "..." if it didn't all fit. */
    private String fit(String text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        String dots = "...";
        return width <= font.width(dots) ? "" : font.plainSubstrByWidth(text, width - font.width(dots)).stripTrailing() + dots;
    }

    private boolean statusIsProblem() {
        return !menu.onShip() || !menu.powered() || menu.isOn() && (menu.locked() || menu.linkCount() == 0
                || menu.learning() == 0 && (!menu.canMove() || !menu.canTurn()));
    }

    private int buttonWidth(Component label) {
        return font.width(label) + 12;
    }

    private void addButton(Component label, int x, Runnable action) {
        addButton(label, x, buttonWidth(label), action);
    }

    private Button addButton(Component label, int x, int width, Runnable action) {
        return addRenderableWidget(Button.builder(label, b -> action.run()).bounds(x, BUTTON_GAP, width, BUTTON_HEIGHT).build());
    }

    private DropdownMenu fileMenu(int left) {
        return new DropdownMenu(font, left, TOOLBAR - 1, List.of(
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.import_code"), this::importCode, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.import_file"), this::importFile, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.export_code"), this::exportCode, true),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.export_file"), this::exportFile, false)));
    }

    private DropdownMenu editMenu(int left) {
        return new DropdownMenu(font, left, TOOLBAR - 1, List.of(
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.undo"), this::undo, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.redo"), this::redo, true),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.cut"), this::cut, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.copy"), this::copy, false),
                new DropdownMenu.Item(Component.translatable("gui.lost_in_the_sky.graph.paste"), this::paste, false)));
    }

    // ---------------------------------------------------------------- copy and paste

    /** Where the mouse last was, for pasting there. */
    private double lastMouseX = -1.0;
    private double lastMouseY = -1.0;

    /** The selected nodes (not the root), as a graph code on the clipboard. False if none are selected. */
    private boolean copy() {
        boolean root = canvas.selection().contains(canvas.graph().root());
        GraphModel copied = GraphClipboard.copy(canvas.graph(), canvas.selection());
        if (copied == null) {
            say(root ? "root_not_copied" : "nothing_selected");
            return false;
        }
        minecraft.keyboardHandler.setClipboard(GraphClipboard.toText(copied));
        say(root ? "copied_without_root" : "copied", copied.nodes().size() - 1);
        return true;
    }

    private void cut() {
        if (copy() && canvas.deleteSelected()) {
            canvas.refresh(font);
            variables.rebuild();
        }
    }

    /** What's on the clipboard, if it's nodes (or any graph code), at the mouse; selected afterwards. */
    private void paste() {
        GraphModel copied = GraphClipboard.fromText(minecraft.keyboardHandler.getClipboard());
        if (copied == null || copied.nodes().size() <= 1) {
            say("nothing_to_paste");
            return;
        }
        // Its top left node to the mouse, or to the middle of the view if the mouse isn't on the canvas.
        double screenX = canvas.contains(lastMouseX, lastMouseY) ? lastMouseX : (leftWidth + canvasRight()) * 0.5;
        double screenY = canvas.contains(lastMouseX, lastMouseY) ? lastMouseY : (TOOLBAR + height - STATUS_BAR) * 0.5;
        int[] topLeft = GraphClipboard.topLeft(copied);
        int dx = snap(canvas.camera.toGraphX(screenX)) - topLeft[0];
        int dy = snap(canvas.camera.toGraphY(screenY)) - topLeft[1];
        int before = canvas.graph().variables().size();
        List<AiNode> added = GraphClipboard.paste(canvas.graph(), copied, dx, dy);
        added.forEach(node -> EventNames.makeFree(canvas.graph(), node));
        canvas.refresh(font);
        canvas.select(added);
        if (canvas.graph().variables().size() != before) {
            variables.rebuild();
        }
        long wanted = copied.nodes().stream().filter(node -> node != copied.root() && !GraphClipboard.isReference(node)).count();
        say(added.size() < wanted ? "pasted_some" : "pasted", added.size());
    }

    // ---------------------------------------------------------------- undo

    /** Nothing is half done: no window open, no typing, no button held. */
    private boolean idle() {
        return popup == null && resizing == null && !variables.hasFocus() && !variables.isPressed() && !nodes.hasFocus()
                && !nodes.isPressed()
                && !minecraft.mouseHandler.isLeftPressed()
                && !minecraft.mouseHandler.isRightPressed() && !minecraft.mouseHandler.isMiddlePressed();
    }

    /** Remembers the graph for undo, if it changed. */
    private void record() {
        history.record(GraphFormat.write(canvas.graph(), true));
    }

    private void undo() {
        record(); // whatever was changed since
        restore(history.undo(), "nothing_to_undo");
    }

    private void redo() {
        record();
        restore(history.redo(), "nothing_to_redo");
    }

    private void restore(@Nullable byte[] state, String nothing) {
        if (state == null) {
            say(nothing);
            return;
        }
        try {
            canvas.replaceGraph(GraphFormat.read(state), font);
            variables.rebuild();
        } catch (GraphFormatException e) {
            say("problem.damaged"); // can't happen: it was written by this game
        }
    }

    private int canvasRight() {
        return width - rightWidth;
    }

    /** Fits the panels' widths to the window, then puts the panels and the canvas between them. */
    private void layOut() {
        int room = Math.max(MIN_LEFT + MIN_RIGHT, width - MIN_CANVAS);
        leftWidth = Math.clamp(leftWidth, MIN_LEFT, Math.max(MIN_LEFT, room - Math.max(MIN_RIGHT, rightWidth)));
        rightWidth = Math.clamp(rightWidth, MIN_RIGHT, Math.max(MIN_RIGHT, room - leftWidth));
        canvas.setBounds(leftWidth, TOOLBAR, canvasRight(), height - STATUS_BAR);
        nodes.setBounds(font, 0, TOOLBAR, leftWidth, height - STATUS_BAR);
        variables.setBounds(font, canvasRight(), TOOLBAR, width, height - STATUS_BAR);
    }

    /** The panel edge under the mouse, if any. */
    @Nullable
    private Edge edgeAt(double mouseX, double mouseY) {
        if (mouseY < TOOLBAR || mouseY >= height - STATUS_BAR) {
            return null;
        }
        if (Math.abs(mouseX - leftWidth) <= EDGE_GRAB) {
            return Edge.LEFT;
        }
        if (Math.abs(mouseX - canvasRight()) <= EDGE_GRAB) {
            return Edge.RIGHT;
        }
        return null;
    }

    /**
     * The palette at the mouse, for a wire dropped on empty canvas (nodes are otherwise added from {@link NodePanel}): what's picked goes there (or above there, its bottom at the mouse), and is given to
     * {@code added}.
     */
    private void openPaletteFor(double mouseX, double mouseY, boolean above, java.util.function.Consumer<AiNode> added) {
        popup = new NodePalette(font, openCategories, (int) mouseX, (int) mouseY, 0, TOOLBAR, canvasRight(),
                height - STATUS_BAR, canvas.graph(), entry -> {
                    AiNode node = addNode(entry.type(), canvas.camera.toGraphX(mouseX), canvas.camera.toGraphY(mouseY));
                    if (node != null && entry.event() != null) {
                        canvas.graph().link(node, entry.event()); // a Call Event, to its Custom Event
                        canvas.refresh(font);
                    }
                    if (node != null) {
                        if (above) {
                            canvas.placeAbove(node, canvas.camera.toGraphY(mouseY));
                        }
                        added.accept(node);
                    }
                });
    }

    /** Puts a new one there, on the grid. Null if the graph is full. */
    @Nullable
    private AiNode addNode(NodeTypes.NodeType type, double x, double y) {
        AiNode node = type.factory().get();
        if (canvas.graph().add(node, snap(x), snap(y))) {
            EventNames.makeFree(canvas.graph(), node);
            canvas.refresh(font);
            return node;
        }
        say("full");
        return null;
    }

    private static int snap(double position) {
        return GraphCanvas.snap(position);
    }

    // ---------------------------------------------------------------- import and export

    private void say(String key, Object... values) {
        say(Component.translatable("gui.lost_in_the_sky.graph." + key, values));
    }

    private void say(Component said) {
        message = said;
        messageUntil = Util.getMillis() + MESSAGE_TIME;
    }

    /** Shows another graph, and its variables. */
    private void show(GraphModel graph) {
        canvas.setGraph(graph, font);
        variables.rebuild();
    }

    private void importCode() {
        popup = new ImportCodeDialog(font, width, height, minecraft.keyboardHandler.getClipboard(), graph -> {
            show(graph);
            say("imported_code");
        });
    }

    private void importFile() {
        popup = new ImportFileDialog(font, width, height, files, (name, graph) -> {
            show(graph);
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

    // ---------------------------------------------------------------- closing, as a container screen does

    @Override
    public void tick() {
        updateButtons();
        if (idle()) {
            record();
        }
        if (!minecraft.player.isAlive() || minecraft.player.isRemoved()) {
            minecraft.player.closeContainer();
        }
    }

    /** Sends the graph to the controller, before the menu closes so it's still this player's to save. */
    @Override
    public void onClose() {
        save();
        minecraft.player.closeContainer();
        super.onClose();
    }

    /** However it closed: the server closing it, or something else opening. */
    @Override
    public void removed() {
        save();
        super.removed();
    }

    /** Sends it, unless it's the same as last time (closing calls this twice). */
    private void save() {
        if (unreadable) {
            return;
        }
        byte[] bytes = GraphFormat.write(canvas.graph(), true);
        if (java.util.Arrays.equals(bytes, lastSaved)) {
            return;
        }
        lastSaved = bytes;
        PacketDistributor.sendToServer(new SaveGraphPayload(menu.pos(), bytes));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---------------------------------------------------------------- drawing

    /** What the controller's graph is doing, from the server: shown on the canvas if this editor is for it. */
    public static void live(com.reetro.lostinthesky.network.LiveGraphPayload payload) {
        if (Minecraft.getInstance().screen instanceof GraphScreen screen && screen.menu.pos().equals(payload.controller())) {
            screen.canvas.setLive(payload.running(), payload.variables());
        }
    }

    /** The hotbar, crosshair and chat would show through the canvas. Registered in {@code AiClient}. */
    public static void hideHud(RenderGuiEvent.Pre event) {
        if (Minecraft.getInstance().screen instanceof GraphScreen) {
            event.setCanceled(true);
        }
    }

    /** Instead of the blurred world. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        canvas.setMouse(popup == null ? mouseX : -1, popup == null ? mouseY : -1);
        canvas.render(graphics, font);
        variables.render(graphics, popup == null ? mouseX : -1, popup == null ? mouseY : -1, partialTick);
        nodes.render(graphics, popup == null ? mouseX : -1, popup == null ? mouseY : -1, partialTick);
        // The edge being dragged, or that could be: highlighted.
        Edge edge = resizing != null ? resizing : popup == null && !nodes.isPressed() && !variables.isPressed()
                ? edgeAt(mouseX, mouseY) : null;
        if (edge != null) {
            int x = edge == Edge.LEFT ? leftWidth : canvasRight();
            graphics.fill(x - 1, TOOLBAR, x + 1, height - STATUS_BAR, EDGE_HIGHLIGHT);
        }
        graphics.fill(0, 0, width, TOOLBAR, BAR);
        graphics.fill(0, TOOLBAR - 1, width, TOOLBAR, BORDER);
        graphics.drawString(font, title, 8, 8, TEXT, false);

        int barTop = height - STATUS_BAR;
        graphics.fill(0, barTop, width, height, BAR);
        graphics.fill(0, barTop, width, barTop + 1, BORDER);
        Component zoom = Component.translatable("gui.lost_in_the_sky.graph.zoom", Mth.floor(canvas.camera.zoom() * 100.0 + 0.5));
        int zoomLeft = width - 8 - font.width(zoom);
        graphics.drawString(font, zoom, zoomLeft, barTop + 4, DIM_TEXT, false);
        Component status = status();
        int statusLeft = zoomLeft - 12 - font.width(status);
        // A message, while there is one, gets what's left, cut short with "..." if it has to be.
        if (message != null && Util.getMillis() < messageUntil) {
            graphics.drawString(font, fit(message.getString(), statusLeft - 12 - 8), 8, barTop + 4, TEXT, false);
        }
        graphics.drawString(font, status, statusLeft, barTop + 4, statusIsProblem() ? WARN_TEXT : DIM_TEXT, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        boolean open = popup != null;
        super.render(graphics, open ? -1 : mouseX, open ? -1 : mouseY, partialTick);
        variables.renderDrag(graphics);
        nodes.renderDrag(graphics);
        if (!open) {
            nodes.renderTooltip(graphics, mouseX, mouseY);
        }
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
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && (resizing = edgeAt(mouseX, mouseY)) != null) {
            nodes.unfocus();
            return true;
        }
        return nodes.mouseClicked(mouseX, mouseY, button) || variables.mouseClicked(mouseX, mouseY, button)
                || canvas.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (resizing != null) {
            if (resizing == Edge.LEFT) {
                leftWidth = (int) Math.round(mouseX);
            } else {
                rightWidth = (int) Math.round(width - mouseX);
            }
            layOut();
            return true;
        }
        if (variables.isPressed()) {
            variables.mouseDragged(mouseX, mouseY);
            return true;
        }
        if (nodes.isPressed()) {
            nodes.mouseDragged(mouseX, mouseY);
            return true;
        }
        return canvas.mouseDragged(button, mouseX, mouseY, dragX, dragY) || super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (variables.isPressed() && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            int dropped = variables.release();
            if (dropped >= 0 && canvas.contains(mouseX, mouseY)) {
                if (canvas.graph().addVariableNode(dropped, snap(canvas.camera.toGraphX(mouseX)), snap(canvas.camera.toGraphY(mouseY))) == null) {
                    say("full");
                }
                canvas.refresh(font);
            }
            return true;
        }
        if (resizing != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            resizing = null;
            return true;
        }
        if (nodes.isPressed() && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            boolean dragged = nodes.isDragging();
            NodePanel.Picked picked = nodes.release();
            AiNode added = null;
            if (picked != null && dragged && canvas.contains(mouseX, mouseY)) {
                added = addNode(picked.type(), canvas.camera.toGraphX(mouseX), canvas.camera.toGraphY(mouseY));
            } else if (picked != null && !dragged) {
                // Only clicked: in the middle of what's in view.
                double middleX = (leftWidth + canvasRight()) * 0.5;
                double middleY = (TOOLBAR + height - STATUS_BAR) * 0.5;
                added = addNode(picked.type(), canvas.camera.toGraphX(middleX), canvas.camera.toGraphY(middleY));
            }
            if (added != null && picked.event() != null) {
                // A Call Event: to the Custom Event it was listed for.
                canvas.graph().link(added, picked.event());
                canvas.refresh(font);
            }
            return true;
        }
        if (canvas.mouseReleased(button, mouseX, mouseY)) {
            return true; // a right click on the canvas: nodes come from the panel on the left now
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (popup != null) {
            popup.mouseScrolled(mouseX, mouseY, scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY) || nodes.mouseScrolled(mouseX, mouseY, scrollY)
                || variables.mouseScrolled(mouseX, mouseY, scrollY)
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
        if (variables.hasFocus()) {
            return variables.keyPressed(key, scanCode, modifiers);
        }
        if (nodes.hasFocus()) {
            return nodes.keyPressed(key, scanCode, modifiers);
        }
        if (super.keyPressed(key, scanCode, modifiers)) {
            return true;
        }
        // From the key press itself: Cmd on a Mac.
        boolean control = (modifiers & (Minecraft.ON_OSX ? GLFW.GLFW_MOD_SUPER : GLFW.GLFW_MOD_CONTROL)) != 0;
        boolean shift = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0;
        if (control && (key == GLFW.GLFW_KEY_Y || key == GLFW.GLFW_KEY_Z && shift)) {
            redo();
            return true;
        }
        if (control && key == GLFW.GLFW_KEY_C) {
            copy();
            return true;
        }
        if (control && key == GLFW.GLFW_KEY_X) {
            cut();
            return true;
        }
        if (control && key == GLFW.GLFW_KEY_V) {
            paste();
            return true;
        }
        if (control && key == GLFW.GLFW_KEY_Z) {
            undo();
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE || key == GLFW.GLFW_KEY_BACKSPACE) {
            if (canvas.deleteSelected()) {
                canvas.refresh(font);
            }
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
        return nodes.charTyped(character, modifiers) || variables.charTyped(character, modifiers)
                || super.charTyped(character, modifiers);
    }
}
