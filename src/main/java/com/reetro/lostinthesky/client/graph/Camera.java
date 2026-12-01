package com.reetro.lostinthesky.client.graph;

/**
 * Which part of a graph the canvas shows. Converts between screen and graph positions; at zoom 1 they're the same size.
 * Plain Java, so it can be tested standalone.
 */
final class Camera {
    static final double MIN_ZOOM = 0.25;
    static final double MAX_ZOOM = 2.0;
    /** How far from the middle of the graph it can look. */
    static final double LIMIT = 100_000.0;
    private static final double ZOOM_STEP = 1.15;

    /** The graph position in the middle of the canvas, so resizing the window keeps it there. */
    private double x;
    private double y;
    private double zoom = 1.0;
    /** The middle of the canvas on the screen. */
    private double middleX;
    private double middleY;

    void setView(int left, int top, int right, int bottom) {
        middleX = (left + right) * 0.5;
        middleY = (top + bottom) * 0.5;
    }

    double zoom() {
        return zoom;
    }

    double toGraphX(double screenX) {
        return (screenX - middleX) / zoom + x;
    }

    double toGraphY(double screenY) {
        return (screenY - middleY) / zoom + y;
    }

    double toScreenX(double graphX) {
        return (graphX - x) * zoom + middleX;
    }

    double toScreenY(double graphY) {
        return (graphY - y) * zoom + middleY;
    }

    /** Moves the graph along with the mouse, which moved this far on the screen. */
    void drag(double screenX, double screenY) {
        lookAt(x - screenX / zoom, y - screenY / zoom);
    }

    /** Zooms in (or out, if negative), keeping whatever is at this place on the screen where it is. */
    void zoomAt(double screenX, double screenY, double steps) {
        double graphX = toGraphX(screenX);
        double graphY = toGraphY(screenY);
        zoom = Math.clamp(zoom * Math.pow(ZOOM_STEP, steps), MIN_ZOOM, MAX_ZOOM);
        lookAt(graphX - (screenX - middleX) / zoom, graphY - (screenY - middleY) / zoom);
    }

    void reset() {
        zoom = 1.0;
        lookAt(0.0, 0.0);
    }

    private void lookAt(double graphX, double graphY) {
        x = Math.clamp(graphX, -LIMIT, LIMIT);
        y = Math.clamp(graphY, -LIMIT, LIMIT);
    }
}
