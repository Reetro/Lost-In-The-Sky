package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphModel;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

/**
 * Where the graph is drawn. Drag with the right or middle button to move around, scroll to zoom, right-click without
 * dragging for the menu.
 */
final class GraphCanvas {
    static final int GRID = 16;
    /** Every this many grid lines, a brighter one. */
    private static final int MAJOR = 8;
    /** Grid lines closer together on the screen than this aren't drawn. */
    private static final double MIN_SPACING = 6.0;

    /** A click can move this far, as hands do, before it's a drag. */
    private static final double CLICK_DISTANCE = 3.0;

    private static final int BACKGROUND = 0xFF1B1E26;
    private static final int MINOR_LINE = 0xFF232732;
    private static final int MAJOR_LINE = 0xFF2E3444;
    private static final int ORIGIN_LINE = 0xFF465274;

    final Camera camera = new Camera();
    private GraphModel graph;
    private List<NodeView> nodes = List.of();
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

    GraphCanvas(GraphModel graph) {
        this.graph = graph;
    }

    GraphModel graph() {
        return graph;
    }

    /** Shows another graph instead, from the start. */
    void setGraph(GraphModel graph, Font font) {
        this.graph = graph;
        camera.reset();
        refresh(font);
    }

    /** Call when nodes have come, gone or changed, or text may be another width. */
    void refresh(Font font) {
        nodes = graph.nodes().stream().map(node -> new NodeView(node, font)).toList();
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
        for (NodeView node : nodes) {
            if (node.isIn(x0, y0, x1, y1)) {
                node.draw(graphics, font, camera.zoom());
            }
        }
        graphics.pose().popPose();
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
        if (panButton < 0 && (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE)) {
            panButton = button;
            panning = false;
            dragX = 0.0;
            dragY = 0.0;
        }
        return true;
    }

    boolean mouseDragged(int button, double moveX, double moveY) {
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
    boolean mouseReleased(int button) {
        if (button != panButton) {
            return false;
        }
        panButton = -1;
        return button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && !panning;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double steps) {
        if (!contains(mouseX, mouseY)) {
            return false;
        }
        camera.zoomAt(mouseX, mouseY, steps);
        return true;
    }
}
