package com.reetro.lostinthesky.client.graph;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/**
 * Wires from pin to pin, drawn as thin quads: GuiGraphics can only fill upright rectangles. Short ones are straight; once
 * the ends are {@link #ELBOW_DISTANCE} apart they bend at right angles: out of the first pin the way it faces, across
 * halfway, then into the other pin.
 */
final class Wires {
    /** In graph units, so it doesn't change with zoom. */
    static final double ELBOW_DISTANCE = 48.0;

    private Wires() {
    }

    /**
     * From a pin facing right (a port) to one facing left (a variable node). Call {@link GuiGraphics#flush} after the last
     * one, so what's drawn next goes over them.
     */
    static void draw(GuiGraphics graphics, double x0, double y0, double x1, double y1, float width, int color) {
        path(graphics, sideways(x0, y0, x1, y1), width, color);
    }

    /** From a pin facing down (a node's bottom) to one facing up (another's top). */
    static void drawDown(GuiGraphics graphics, double x0, double y0, double x1, double y1, float width, int color) {
        path(graphics, down(x0, y0, x1, y1), width, color);
    }

    /** How far a point is from a wire drawn with {@link #draw}. */
    static double distance(double px, double py, double x0, double y0, double x1, double y1) {
        return distance(px, py, sideways(x0, y0, x1, y1));
    }

    /** How far a point is from a wire drawn with {@link #drawDown}. */
    static double distanceDown(double px, double py, double x0, double y0, double x1, double y1) {
        return distance(px, py, down(x0, y0, x1, y1));
    }

    /** Any of a wire drawn with {@link #draw} is in the box. */
    static boolean touches(double left, double top, double right, double bottom, double x0, double y0, double x1, double y1) {
        return touches(left, top, right, bottom, sideways(x0, y0, x1, y1));
    }

    /** Any of a wire drawn with {@link #drawDown} is in the box. */
    static boolean touchesDown(double left, double top, double right, double bottom, double x0, double y0, double x1, double y1) {
        return touches(left, top, right, bottom, down(x0, y0, x1, y1));
    }

    private static boolean elbowed(double x0, double y0, double x1, double y1) {
        return Math.hypot(x1 - x0, y1 - y0) >= ELBOW_DISTANCE;
    }

    /** Corner points, x and y in turn: right, up or down halfway across, right. */
    private static double[] sideways(double x0, double y0, double x1, double y1) {
        if (!elbowed(x0, y0, x1, y1)) {
            return new double[]{x0, y0, x1, y1};
        }
        double middle = (x0 + x1) * 0.5;
        return new double[]{x0, y0, middle, y0, middle, y1, x1, y1};
    }

    /** Corner points, x and y in turn: down, across halfway down, down. */
    private static double[] down(double x0, double y0, double x1, double y1) {
        if (!elbowed(x0, y0, x1, y1)) {
            return new double[]{x0, y0, x1, y1};
        }
        double middle = (y0 + y1) * 0.5;
        return new double[]{x0, y0, x0, middle, x1, middle, x1, y1};
    }

    private static double distance(double px, double py, double[] points) {
        double best = Double.MAX_VALUE;
        for (int i = 2; i < points.length; i += 2) {
            best = Math.min(best, segmentDistance(px, py, points[i - 2], points[i - 1], points[i], points[i + 1]));
        }
        return best;
    }

    private static boolean touches(double left, double top, double right, double bottom, double[] points) {
        for (int i = 2; i < points.length; i += 2) {
            if (segmentTouches(left, top, right, bottom, points[i - 2], points[i - 1], points[i], points[i + 1])) {
                return true;
            }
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

    private static double segmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double length = dx * dx + dy * dy;
        double along = length == 0.0 ? 0.0 : Math.clamp(((px - ax) * dx + (py - ay) * dy) / length, 0.0, 1.0);
        return Math.hypot(px - (ax + along * dx), py - (ay + along * dy));
    }

    private static void path(GuiGraphics graphics, double[] points, float width, int color) {
        Matrix4f pose = graphics.pose().last().pose();
        VertexConsumer out = graphics.bufferSource().getBuffer(RenderType.gui());
        for (int i = 2; i < points.length; i += 2) {
            // Corners: each piece runs half the width past them, so they meet square instead of leaving a notch.
            double startOver = i == 2 ? 0.0 : width * 0.5;
            double endOver = i == points.length - 2 ? 0.0 : width * 0.5;
            segment(out, pose, points[i - 2], points[i - 1], points[i], points[i + 1], startOver, endOver, width, color);
        }
    }

    private static void segment(VertexConsumer out, Matrix4f pose, double ax, double ay, double bx, double by,
                                double startOver, double endOver, float width, int color) {
        double length = Math.hypot(bx - ax, by - ay);
        if (length < 1.0E-4) {
            return;
        }
        double ux = (bx - ax) / length;
        double uy = (by - ay) / length;
        ax -= ux * startOver;
        ay -= uy * startOver;
        bx += ux * endOver;
        by += uy * endOver;
        float nx = (float) (-uy * width * 0.5);
        float ny = (float) (ux * width * 0.5);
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
