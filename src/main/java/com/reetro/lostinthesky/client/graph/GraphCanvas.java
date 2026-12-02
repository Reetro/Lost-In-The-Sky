package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import com.reetro.lostinthesky.ai.graph.VariablePort;
import com.reetro.lostinthesky.ai.graph.VariableType;
import com.reetro.lostinthesky.ai.graph.nodes.VariableNode;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

/**
 * Where the graph is drawn. Drag with the right or middle button to move around, scroll to zoom, right-click without
 * dragging for the menu. Left-drag a node to move it (it snaps to the grid); clicking one selects it. Left-drag on
 * empty space for a box that selects every node it touches (with Shift, adds them); dragging any selected node moves them
 * all.
 *
 * <p>Drag from a node's bottom pin to another node to put that one under it, or from a top pin to the node it should go
 * under. Drop it on empty space to pick a new node for there. Drag a wire off a top pin into nothing to take the node out
 * of the tree. Click a wire to select it; the box selects wires too. Delete removes everything selected. Drag from a port's pin to a variable node (or the other way) to wire them; drag a wire off a
 * port into empty space to take it out.
 */
final class GraphCanvas {
    static final int GRID = 16;
    /** Every this many grid lines, a brighter one. */
    private static final int MAJOR = 8;
    /** Grid lines closer together on the screen than this aren't drawn. */
    private static final double MIN_SPACING = 6.0;

    /** A click can move this far, as hands do, before it's a drag. */
    private static final double CLICK_DISTANCE = 3.0;

    /** See-through, so the world shows a little. Grid lines are light that's added, so they show on any world. */
    private static final int BACKGROUND = 0xC01B1E26;
    private static final int MINOR_LINE = 0x0CFFFFFF;
    private static final int MAJOR_LINE = 0x1CFFFFFF;
    private static final int ORIGIN_LINE = 0x40A6B8FF;
    private static final float WIRE_WIDTH = 2.0F;
    private static final int TREE_WIRE = 0xFFE0E6F0;
    private static final int BOX = 0x303F8FD9;
    private static final int BOX_EDGE = 0xC06A9FE8;

    final Camera camera = new Camera();
    private GraphModel graph;
    private List<NodeView> nodes = List.of();
    private Map<AiNode, NodeView> views = Map.of();
    private final Consumer<Component> say;
    private final NewNodeOpener newNode;
    private final PortEditor portEditor;
    private double mouseGraphX = Double.NaN;
    private double mouseGraphY = Double.NaN;
    /** The wire being dragged: from a port of this node, or from this variable node. */
    @Nullable
    private NodeView wireFrom;
    /** The port it's from; or one of these. */
    private int wirePort = -1;
    private static final int FROM_VARIABLE = -1;
    private static final int FROM_BOTTOM = -2;
    private static final int FROM_TOP = -3;
    private double wireX;
    private double wireY;
    /** The node being moved, and where it was grabbed from its position. */
    @Nullable
    private NodeView moving;
    private double grabX;
    private double grabY;
    /** Where each selected node was when the move started, to move them all by the same amount. */
    private Map<AiNode, int[]> movingFrom = Map.of();
    /** Pressed on a node of a bigger selection: a click (no drag) leaves only it selected. */
    private boolean narrowOnClick;
    /** The selection box, from where it was started to the mouse, in graph positions; null if there's none. */
    @Nullable
    private double[] box;
    private boolean boxAdds;
    /** The selected wires: tree wires by the node under them, variable wires by their port. */
    private final java.util.Set<Object> selectedWires = new java.util.LinkedHashSet<>();
    private static final int SELECTED_WIRE = 0xFFFFC65C;
    /** How near a wire a click has to be, on the screen. */
    private static final double WIRE_HIT = 4.0;
    /** In the order they were selected. */
    private final java.util.Set<AiNode> selected = new java.util.LinkedHashSet<>();
    private int left;
    private int top;
    private int right;
    private int bottom;
    /** The mouse button it's being dragged with, or -1. */
    private int panButton = -1;
    /** It has been dragged far enough not to be a click. */
    private boolean panning;
    private double dragX;
    private double dragY;

    /**
     * Opens the palette at that place on the screen; whatever is picked is given to {@code added}. If {@code above}, it's
     * to go above that place (its bottom pin there), not below it.
     */
    interface NewNodeOpener {
        void open(double screenX, double screenY, boolean above, Consumer<AiNode> added);
    }

    /** Opens an editor for an unwired port's own value, over its box (in screen positions). */
    interface PortEditor {
        void open(VariablePort port, int screenX, int screenY);
    }

    /**
     * @param say        shows a message in the status bar
     * @param newNode    for a wire dropped on empty space
     * @param portEditor for a click on an unwired port's value
     */
    GraphCanvas(GraphModel graph, Consumer<Component> say, NewNodeOpener newNode, PortEditor portEditor) {
        this.graph = graph;
        this.say = say;
        this.newNode = newNode;
        this.portEditor = portEditor;
    }

    /** Where the mouse is, for highlighting what it's over. */
    void setMouse(double mouseX, double mouseY) {
        boolean over = contains(mouseX, mouseY);
        mouseGraphX = over ? camera.toGraphX(mouseX) : Double.NaN;
        mouseGraphY = over ? camera.toGraphY(mouseY) : Double.NaN;
    }

    GraphModel graph() {
        return graph;
    }

    /** Starts with this graph, before there's a font to measure nodes with. */
    void load(GraphModel graph) {
        this.graph = graph;
        camera.reset();
    }

    /** Shows another graph instead, from where the view is now, as for an undo. Nothing stays selected. */
    void replaceGraph(GraphModel graph, Font font) {
        this.graph = graph;
        selected.clear();
        selectedWires.clear();
        refresh(font);
    }

    java.util.Set<Object> selectedWires() {
        return java.util.Collections.unmodifiableSet(selectedWires);
    }

    /** Shows another graph instead, from the start. */
    void setGraph(GraphModel graph, Font font) {
        this.graph = graph;
        camera.reset();
        refresh(font);
    }

    /** Call when nodes have come, gone or changed, or text may be another width. */
    void refresh(Font font) {
        nodes = graph.nodes().stream().map(node -> new NodeView(node, graph, font)).toList();
        Map<AiNode, NodeView> byNode = new IdentityHashMap<>();
        nodes.forEach(view -> byNode.put(view.node, view));
        views = byNode;
        wireFrom = null;
        moving = null;
        box = null;
        selected.removeIf(node -> !byNode.containsKey(node));
        selectedWires.removeIf(wire -> !wireExists(wire));
    }

    void setBounds(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        camera.setView(left, top, right, bottom);
        cancelDrag();
    }

    void cancelDrag() {
        panButton = -1;
        wireFrom = null;
        moving = null;
        box = null;
    }

    /** The one selected node, or null if there's none or several. */
    @Nullable
    AiNode selected() {
        return selected.size() == 1 ? selected.iterator().next() : null;
    }

    java.util.Set<AiNode> selection() {
        return java.util.Collections.unmodifiableSet(selected);
    }

    boolean contains(double mouseX, double mouseY) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    // ---------------------------------------------------------------- drawing

    void render(GuiGraphics graphics, Font font) {
        // Scissor goes by the screen and ignores the pose.
        graphics.enableScissor(left, top, right, bottom);
        graphics.fill(left, top, right, bottom, BACKGROUND);
        drawGrid(graphics);
        drawNodes(graphics, font);
        graphics.disableScissor();
    }

    /** Drawn unscaled, so lines stay one pixel wide. Dimmest first: the brighter ones go over them. */
    private void drawGrid(GuiGraphics graphics) {
        if (GRID * camera.zoom() >= MIN_SPACING) {
            drawLines(graphics, GRID, MINOR_LINE);
        }
        drawLines(graphics, GRID * MAJOR, MAJOR_LINE);
        int x = Mth.floor(camera.toScreenX(0.0));
        int y = Mth.floor(camera.toScreenY(0.0));
        graphics.fill(x, top, x + 1, bottom, ORIGIN_LINE);
        graphics.fill(left, y, right, y + 1, ORIGIN_LINE);
    }

    private void drawNodes(GuiGraphics graphics, Font font) {
        double x0 = camera.toGraphX(left);
        double y0 = camera.toGraphY(top);
        double x1 = camera.toGraphX(right);
        double y1 = camera.toGraphY(bottom);
        float zoom = (float) camera.zoom();
        graphics.pose().pushPose();
        graphics.pose().translate(camera.toScreenX(0.0), camera.toScreenY(0.0), 0.0);
        graphics.pose().scale(zoom, zoom, 1.0F);
        drawWires(graphics);
        for (NodeView node : nodes) {
            if (node.isIn(x0, y0, x1, y1)) {
                int hovered = wireFrom == null && moving == null ? node.valueAt(mouseGraphX, mouseGraphY) : -1;
                node.draw(graphics, font, camera.zoom(), selected.contains(node.node), graph.parent(node.node) != null,
                        !graph.children(node.node).isEmpty(), hovered);
            }
        }
        if (wireFrom != null) {
            drawDraggedWire(graphics);
        }
        graphics.pose().popPose();
        if (box != null) {
            int boxLeft = Mth.floor(camera.toScreenX(Math.min(box[0], box[2])));
            int boxTop = Mth.floor(camera.toScreenY(Math.min(box[1], box[3])));
            int boxRight = Mth.floor(camera.toScreenX(Math.max(box[0], box[2])));
            int boxBottom = Mth.floor(camera.toScreenY(Math.max(box[1], box[3])));
            graphics.fill(boxLeft, boxTop, boxRight, boxBottom, BOX);
            graphics.fill(boxLeft, boxTop, boxRight, boxTop + 1, BOX_EDGE);
            graphics.fill(boxLeft, boxBottom - 1, boxRight, boxBottom, BOX_EDGE);
            graphics.fill(boxLeft, boxTop, boxLeft + 1, boxBottom, BOX_EDGE);
            graphics.fill(boxRight - 1, boxTop, boxRight, boxBottom, BOX_EDGE);
        }
    }

    /** Under the nodes, so they go behind them. */
    private void drawWires(GuiGraphics graphics) {
        for (NodeView view : nodes) {
            NodeView parent = graph.parent(view.node) == null ? null : views.get(graph.parent(view.node));
            if (parent != null && !(view == wireFrom && wirePort == FROM_TOP)) {
                boolean picked = selectedWires.contains(view.node);
                Wires.drawDown(graphics, parent.node.x(), parent.bottomPinY(), view.node.x(), view.topPinY(),
                        picked ? WIRE_WIDTH + 1.0F : WIRE_WIDTH, picked ? SELECTED_WIRE : TREE_WIRE);
            }
            for (int i = 0; i < view.node.ports().size(); i++) {
                VariablePort port = view.node.ports().get(i);
                NodeView source = port.source() == null ? null : views.get(port.source());
                if (source != null && (view != wireFrom || i != wirePort)) {
                    boolean picked = selectedWires.contains(port);
                    Wires.draw(graphics, view.portX(), view.portY(i), source.variablePinX(), source.variablePinY(),
                            picked ? WIRE_WIDTH + 1.0F : WIRE_WIDTH, picked ? SELECTED_WIRE : NodeText.color(port.type()));
                }
            }
        }
        graphics.flush();
    }

    private void drawDraggedWire(GuiGraphics graphics) {
        if (wirePort == FROM_BOTTOM) {
            Wires.drawDown(graphics, wireFrom.node.x(), wireFrom.bottomPinY(), wireX, wireY, WIRE_WIDTH, TREE_WIRE);
        } else if (wirePort == FROM_TOP) {
            Wires.drawDown(graphics, wireX, wireY, wireFrom.node.x(), wireFrom.topPinY(), WIRE_WIDTH, TREE_WIRE);
        } else if (wirePort >= 0) {
            VariablePort port = wireFrom.node.ports().get(wirePort);
            Wires.draw(graphics, wireFrom.portX(), wireFrom.portY(wirePort), wireX, wireY, WIRE_WIDTH, NodeText.color(port.type()));
        } else {
            VariableType type = wireFrom.variableType();
            Wires.draw(graphics, wireX, wireY, wireFrom.variablePinX(), wireFrom.variablePinY(), WIRE_WIDTH,
                    type == null ? 0xFFE0E6F0 : NodeText.color(type));
        }
        graphics.flush();
    }

    private void drawLines(GuiGraphics graphics, int spacing, int color) {
        int lastColumn = Mth.floor(camera.toGraphX(right) / spacing);
        for (int i = Mth.floor(camera.toGraphX(left) / spacing); i <= lastColumn; i++) {
            int x = Mth.floor(camera.toScreenX((double) i * spacing));
            graphics.fill(x, top, x + 1, bottom, color);
        }
        int lastRow = Mth.floor(camera.toGraphY(bottom) / spacing);
        for (int i = Mth.floor(camera.toGraphY(top) / spacing); i <= lastRow; i++) {
            int y = Mth.floor(camera.toScreenY((double) i * spacing));
            graphics.fill(left, y, right, y + 1, color);
        }
    }

    // ---------------------------------------------------------------- mouse

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!contains(mouseX, mouseY)) {
            return false;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && wireFrom == null && moving == null && box == null && panButton < 0) {
            double x = camera.toGraphX(mouseX);
            double y = camera.toGraphY(mouseY);
            startWire(x, y);
            if (wireFrom == null && !editValue(x, y)) {
                grab(x, y);
            }

        } else if (panButton < 0 && wireFrom == null
                && (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE)) {
            panButton = button;
            panning = false;
            dragX = 0.0;
            dragY = 0.0;
        }
        return true;
    }

    boolean mouseDragged(int button, double mouseX, double mouseY, double moveX, double moveY) {
        if (moving != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            int[] from = movingFrom.get(moving.node);
            int dx = snap(camera.toGraphX(mouseX) + grabX) - from[0];
            int dy = snap(camera.toGraphY(mouseY) + grabY) - from[1];
            if (dx != 0 || dy != 0) {
                narrowOnClick = false;
            }
            movingFrom.forEach((node, start) -> graph.move(node, start[0] + dx, start[1] + dy));
            return true;
        }
        if (box != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            box[2] = camera.toGraphX(mouseX);
            box[3] = camera.toGraphY(mouseY);
            return true;
        }
        if (wireFrom != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            wireX = camera.toGraphX(mouseX);
            wireY = camera.toGraphY(mouseY);
            return true;
        }
        if (button != panButton) {
            return false;
        }
        dragX += moveX;
        dragY += moveY;
        if (panning) {
            camera.drag(moveX, moveY);
        } else if (Math.hypot(dragX, dragY) > CLICK_DISTANCE) {
            panning = true;
            camera.drag(dragX, dragY);
        }
        return true;
    }

    /** True if that was a right click, not a drag: open the menu. */
    boolean mouseReleased(int button, double mouseX, double mouseY) {
        if (moving != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (narrowOnClick) {
                selected.clear();
                selected.add(moving.node);
            }
            moving = null;
            movingFrom = Map.of();
            return false;
        }
        if (box != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            finishBox();
            return false;
        }
        if (wireFrom != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            finishWire(camera.toGraphX(mouseX), camera.toGraphY(mouseY));
            wireFrom = null;
            return false;
        }
        if (button != panButton) {
            return false;
        }
        panButton = -1;
        return button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && !panning;
    }

    // ---------------------------------------------------------------- values on nodes

    /** A click on an unwired port's value: a boolean flips, anything else gets an editor. False if there's none there. */
    private boolean editValue(double x, double y) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            NodeView view = nodes.get(i);
            int port = view.valueAt(x, y);
            if (port >= 0) {
                VariablePort clicked = view.node.ports().get(port);
                selected.clear();
                selectedWires.clear();
                selected.add(view.node);
                if (clicked.type() == VariableType.BOOLEAN) {
                    clicked.value().setBool(!clicked.value().bool());
                } else {
                    int[] box = view.valueBox(port);
                    portEditor.open(clicked, (int) camera.toScreenX(box[0]), (int) camera.toScreenY(box[1]));
                }
                return true;
            }
            if (view.contains(x, y)) {
                return false; // on top of whatever is under it
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- moving

    /**
     * On a node: selects it (unless it's already selected along with others), brings it to the front and starts moving
     * every selected node. On empty space: starts a selection box.
     */
    private void grab(double x, double y) {
        moving = null;
        narrowOnClick = false;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            NodeView view = nodes.get(i);
            if (view.contains(x, y)) {
                selectedWires.clear();
                if (!selected.contains(view.node)) {
                    selected.clear();
                    selected.add(view.node);
                } else {
                    narrowOnClick = selected.size() > 1;
                }
                moving = view;
                grabX = view.node.x() - x;
                grabY = view.node.y() - y;
                Map<AiNode, int[]> from = new java.util.LinkedHashMap<>();
                selected.forEach(node -> from.put(node, new int[]{node.x(), node.y()}));
                movingFrom = from;
                graph.bringToFront(view.node);
                List<NodeView> reordered = new java.util.ArrayList<>(nodes);
                reordered.remove(view);
                reordered.add(view);
                nodes = reordered;
                return;
            }
        }
        Object wire = wireAt(x, y);
        if (wire != null) {
            selected.clear();
            selectedWires.clear();
            selectedWires.add(wire);
            return;
        }
        boxAdds = net.minecraft.client.gui.screens.Screen.hasShiftDown();
        if (!boxAdds) {
            selected.clear();
            selectedWires.clear();
        }
        box = new double[]{x, y, x, y};
    }

    /** The wire nearest there, within reach: a tree wire by its child node, a variable wire by its port. */
    @Nullable
    private Object wireAt(double x, double y) {
        double reach = WIRE_HIT / camera.zoom();
        Object best = null;
        for (NodeView view : nodes) {
            AiNode parentNode = graph.parent(view.node);
            NodeView parent = parentNode == null ? null : views.get(parentNode);
            if (parent != null) {
                double distance = Wires.distanceDown(x, y, parent.node.x(), parent.bottomPinY(), view.node.x(), view.topPinY());
                if (distance <= reach) {
                    reach = distance;
                    best = view.node;
                }
            }
            for (int i = 0; i < view.node.ports().size(); i++) {
                VariablePort port = view.node.ports().get(i);
                NodeView source = port.source() == null ? null : views.get(port.source());
                if (source != null) {
                    double distance = Wires.distance(x, y, view.portX(), view.portY(i), source.variablePinX(), source.variablePinY());
                    if (distance <= reach) {
                        reach = distance;
                        best = port;
                    }
                }
            }
        }
        return best;
    }

    private boolean wireExists(@Nullable Object wire) {
        if (wire instanceof AiNode child) {
            return views.containsKey(child) && graph.parent(child) != null;
        }
        return wire instanceof VariablePort port && port.isConnected()
                && nodes.stream().anyMatch(view -> view.node.ports().contains(port));
    }

    /** Selects every node the box touches, pins and all, and every wire. */
    private void finishBox() {
        double x0 = Math.min(box[0], box[2]);
        double y0 = Math.min(box[1], box[3]);
        double x1 = Math.max(box[0], box[2]);
        double y1 = Math.max(box[1], box[3]);
        box = null;
        if (x1 - x0 < 1.0 && y1 - y0 < 1.0) {
            return; // only a click
        }
        for (NodeView view : nodes) {
            if (view.isIn(x0, y0, x1, y1)) {
                selected.add(view.node);
            }
            AiNode parentNode = graph.parent(view.node);
            NodeView parent = parentNode == null ? null : views.get(parentNode);
            if (parent != null && Wires.touchesDown(x0, y0, x1, y1, parent.node.x(), parent.bottomPinY(), view.node.x(), view.topPinY())) {
                selectedWires.add(view.node);
            }
            for (int i = 0; i < view.node.ports().size(); i++) {
                VariablePort port = view.node.ports().get(i);
                NodeView source = port.source() == null ? null : views.get(port.source());
                if (source != null && Wires.touches(x0, y0, x1, y1, view.portX(), view.portY(i), source.variablePinX(), source.variablePinY())) {
                    selectedWires.add(port);
                }
            }
        }
    }

    /** Moves a node up so its bottom is there, as for one put above a wire's end. */
    void placeAbove(AiNode node, double y) {
        NodeView view = views.get(node);
        if (view != null) {
            graph.move(node, node.x(), snap(y - view.height()));
        }
    }

    /** Deletes the selected wires and the selected nodes, with their wires. False if nothing is selected; the root stays. */
    boolean deleteSelected() {
        if (selected.isEmpty() && selectedWires.isEmpty()) {
            return false;
        }
        for (Object wire : selectedWires) {
            if (wire instanceof AiNode child) {
                graph.disconnectParent(child);
            } else if (wire instanceof VariablePort port) {
                graph.disconnect(port);
            }
        }
        selectedWires.clear();
        if (selected.isEmpty()) {
            return true;
        }
        if (selected.contains(graph.root())) {
            say.accept(Component.translatable("gui.lost_in_the_sky.graph.root_stays"));
        }
        selected.forEach(graph::remove);
        selected.removeIf(node -> node != graph.root());
        return true;
    }

    static int snap(double position) {
        return Mth.floor(position / GRID + 0.5) * GRID;
    }

    // ---------------------------------------------------------------- wiring

    /** The node on top there, or null. */
    @Nullable
    private NodeView nodeAt(double x, double y) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            NodeView view = nodes.get(i);
            if (view.contains(x, y) || view.portAt(x, y) >= 0 || view.hitsVariablePin(x, y) || view.hitsTopPin(x, y)
                    || view.hitsBottomPin(x, y)) {
                return view;
            }
        }
        return null;
    }

    private void startWire(double x, double y) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            NodeView view = nodes.get(i);
            int port = view.portAt(x, y);
            if (port < 0) {
                port = view.hitsBottomPin(x, y) ? FROM_BOTTOM : view.hitsTopPin(x, y) ? FROM_TOP
                        : view.hitsVariablePin(x, y) ? FROM_VARIABLE : Integer.MIN_VALUE;
            }
            if (port != Integer.MIN_VALUE) {
                wireFrom = view;
                wirePort = port;
                wireX = x;
                wireY = y;
                return;
            }
        }
    }

    private void finishWire(double x, double y) {
        NodeView target = nodeAt(x, y);
        if (wirePort == FROM_BOTTOM || wirePort == FROM_TOP) {
            finishTreeWire(target, x, y);
            return;
        }
        if (wirePort >= 0) {
            VariablePort port = wireFrom.node.ports().get(wirePort);
            if (target == null || target == wireFrom) {
                graph.disconnect(port); // dragged off into nothing
            } else if (target.node instanceof VariableNode source) {
                connect(port, source, target.variableType());
            }
            return;
        }
        if (target == null || !(wireFrom.node instanceof VariableNode source)) {
            return;
        }
        VariableType type = wireFrom.variableType();
        int port = target.portAt(x, y);
        if (port < 0) {
            // Dropped on the node: the first port it fits, else the first there is.
            port = indexOf(target.node, type);
        }
        if (port >= 0) {
            connect(target.node.ports().get(port), source, type);
        }
    }

    private void finishTreeWire(@Nullable NodeView target, double x, double y) {
        AiNode from = wireFrom.node;
        boolean down = wirePort == FROM_BOTTOM;
        if (target == wireFrom) {
            return;
        }
        if (target != null) {
            tree(down ? from : target.node, down ? target.node : from);
            return;
        }
        if (!down && graph.parent(from) != null) {
            graph.disconnectParent(from); // dragged off into nothing
            return;
        }
        // Into nothing: pick a node to put there, already wired.
        newNode.open(camera.toScreenX(x), camera.toScreenY(y), !down, added -> {
            if (down) {
                tree(from, added);
            } else {
                tree(added, from);
            }
        });
    }

    private void tree(AiNode parent, AiNode child) {
        GraphModel.TreeProblem problem = graph.connect(parent, child);
        if (problem != null) {
            say.accept(Component.translatable("gui.lost_in_the_sky.graph.tree." + problem.name().toLowerCase(java.util.Locale.ROOT)));
        }
    }

    private static int indexOf(AiNode node, @Nullable VariableType type) {
        for (int i = 0; i < node.ports().size(); i++) {
            if (node.ports().get(i).type() == type) {
                return i;
            }
        }
        return node.ports().isEmpty() ? -1 : 0;
    }

    private void connect(VariablePort port, VariableNode source, @Nullable VariableType type) {
        if (type != port.type()) {
            say.accept(Component.translatable("gui.lost_in_the_sky.graph.wrong_type", NodeText.type(port.type())));
        } else {
            graph.connect(port, source);
        }
    }

    boolean mouseScrolled(double mouseX, double mouseY, double steps) {
        if (!contains(mouseX, mouseY)) {
            return false;
        }
        camera.zoomAt(mouseX, mouseY, steps);
        return true;
    }
}
