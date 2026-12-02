package com.reetro.lostinthesky.client.graph;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/** Curved wires, drawn as thin quads: GuiGraphics can only fill upright rectangles. */
final class Wires {
    private static final int SEGMENTS = 20;

    private Wires() {
    }

    /**
     * From a pin facing right (a port) to one facing left (a variable node). Call {@link GuiGraphics#flush} after the last
     * one, so what's drawn next goes over them.
     */
    static void draw(GuiGraphics graphics, double x0, double y0, double x3, double y3, float width, int color) {
        double reach = Math.max(24.0, Math.abs(x3 - x0) * 0.5);
        curve(graphics, x0, y0, x0 + reach, y0, x3 - reach, y3, x3, y3, width, color);
    }

    /** From a pin facing down (a node's bottom) to one facing up (another's top). */
    static void drawDown(GuiGraphics graphics, double x0, double y0, double x3, double y3, float width, int color) {
        double reach = Math.max(16.0, Math.abs(y3 - y0) * 0.5);
        curve(graphics, x0, y0, x0, y0 + reach, x3, y3 - reach, x3, y3, width, color);
    }

    /** How far a point is from a wire drawn with {@link #draw}. */
    static double distance(double px, double py, double x0, double y0, double x3, double y3) {
        double reach = Math.max(24.0, Math.abs(x3 - x0) * 0.5);
        return distance(px, py, x0, y0, x0 + reach, y0, x3 - reach, y3, x3, y3);
    }

    /** How far a point is from a wire drawn with {@link #drawDown}. */
    static double distanceDown(double px, double py, double x0, double y0, double x3, double y3) {
        double reach = Math.max(16.0, Math.abs(y3 - y0) * 0.5);
        return distance(px, py, x0, y0, x0, y0 + reach, x3, y3 - reach, x3, y3);
    }

    /** Any of a wire drawn with {@link #draw} is in the box. */
    static boolean touches(double left, double top, double right, double bottom, double x0, double y0, double x3, double y3) {
        double reach = Math.max(24.0, Math.abs(x3 - x0) * 0.5);
        return touches(left, top, right, bottom, x0, y0, x0 + reach, y0, x3 - reach, y3, x3, y3);
    }

    /** Any of a wire drawn with {@link #drawDown} is in the box. */
    static boolean touchesDown(double left, double top, double right, double bottom, double x0, double y0, double x3, double y3) {
        double reach = Math.max(16.0, Math.abs(y3 - y0) * 0.5);
        return touches(left, top, right, bottom, x0, y0, x0, y0 + reach, x3, y3 - reach, x3, y3);
    }

    private static boolean touches(double left, double top, double right, double bottom, double x0, double y0, double x1,
                                   double y1, double x2, double y2, double x3, double y3) {
        double lastX = x0;
        double lastY = y0;
        for (int i = 1; i <= SEGMENTS; i++) {
            double t = (double) i / SEGMENTS;
            double u = 1.0 - t;
            double x = u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3;
            double y = u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3;
            if (segmentTouches(left, top, right, bottom, lastX, lastY, x, y)) {
                return true;
            }
            lastX = x;
            lastY = y;
        }
        return false;
    }

    /** Liang-Barsky: some of the segment from a to b is in the box. */
    private static boolean segmentTouches(double left, double top, double right, double bottom, double ax, double ay,
                                          double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {ax - left, right - ax, ay - top, bottom - ay};
        double from = 0.0;
        double to = 1.0;
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0.0) {
                if (q[i] < 0.0) {
                    return false;
                }
            } else {
                double t = q[i] / p[i];
                if (p[i] < 0.0) {
                    from = Math.max(from, t);
                } else {
                    to = Math.min(to, t);
                }
            }
        }
        return from <= to;
    }

    private static double distance(double px, double py, double x0, double y0, double x1, double y1, double x2, double y2,
                                   double x3, double y3) {
        double best = Double.MAX_VALUE;
        double lastX = x0;
        double lastY = y0;
        for (int i = 1; i <= SEGMENTS; i++) {
            double t = (double) i / SEGMENTS;
            double u = 1.0 - t;
            double x = u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3;
            double y = u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3;
            double dx = x - lastX;
            double dy = y - lastY;
            double length = dx * dx + dy * dy;
            double along = length == 0.0 ? 0.0 : Math.clamp(((px - lastX) * dx + (py - lastY) * dy) / length, 0.0, 1.0);
            best = Math.min(best, Math.hypot(px - (lastX + along * dx), py - (lastY + along * dy)));
            lastX = x;
            lastY = y;
        }
        return best;
    }

    private static void curve(GuiGraphics graphics, double x0, double y0, double x1, double y1, double x2, double y2,
                              double x3, double y3, float width, int color) {
        Matrix4f pose = graphics.pose().last().pose();
        VertexConsumer out = graphics.bufferSource().getBuffer(RenderType.gui());
        double lastX = x0;
        double lastY = y0;
        for (int i = 1; i <= SEGMENTS; i++) {
            double t = (double) i / SEGMENTS;
            double u = 1.0 - t;
            double x = u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3;
            double y = u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3;
            segment(out, pose, lastX, lastY, x, y, width, color);
            lastX = x;
            lastY = y;
        }
    }

    private static void segment(VertexConsumer out, Matrix4f pose, double ax, double ay, double bx, double by, float width, int color) {
        double length = Math.hypot(bx - ax, by - ay);
        if (length < 1.0E-4) {
            return;
        }
        float nx = (float) (-(by - ay) / length * width * 0.5);
        float ny = (float) ((bx - ax) / length * width * 0.5);
        float[] xs = {(float) ax - nx, (float) ax + nx, (float) bx + nx, (float) bx - nx};
        float[] ys = {(float) ay - ny, (float) ay + ny, (float) by + ny, (float) by - ny};
        // Both ways round, so neither is culled as a back face.
        for (int i = 0; i < 4; i++) {
            out.addVertex(pose, xs[i], ys[i], 0.0F).setColor(color);
        }
        for (int i = 3; i >= 0; i--) {
            out.addVertex(pose, xs[i], ys[i], 0.0F).setColor(color);
        }
    }
}
