package com.killer560.hub.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The 8 px themed scrollbar of /bestfriends (hover highlight, drag the thumb, click the track) for a screen that draws
 * one list at a time (Profile Viewer): each frame {@link #frame} then at most a few {@link #draw} calls register the
 * bar; the screen forwards press/drag/release and applies {@link #value()} to the field named by {@link #id()}.
 */
public final class DragScrollbar {
    public static final int W = 8;
    private final int w;
    private int mx, my, id = -1, x, y, h, thumbH, max;
    private boolean drag;
    private double grab;
    private int value, cur;

    public DragScrollbar() { this(W); }

    /** A bar of its own width (the Account Switcher's is 6 px). */
    public DragScrollbar(int width) { w = width; }

    /** Start of a frame: forget last frame's bar and remember the mouse. */
    public void frame(int mouseX, int mouseY) {
        mx = mouseX;
        my = mouseY;
        id = -1;
    }

    /** Draws the bar with its RIGHT edge at {@code right}; {@code scroll} is in rows, {@code total}/{@code visible} are row counts. */
    public void draw(GuiGraphicsExtractor g, int barId, int right, int top, int height, int scroll, int total, int visible) {
        if (total <= visible) return;
        id = barId;
        x = right - w;
        y = top;
        h = height;
        max = total - visible;
        thumbH = Math.min(h, Math.max(8, h * visible / total));
        cur = Math.max(0, Math.min(scroll, max));
        int ty = thumbY(cur);
        boolean hot = drag || (mx >= x && mx < right && my >= ty && my < ty + thumbH);
        ScreenChrome.scrollbar(g, x, y, w, h, ty, thumbH, hot);
    }

    private int thumbY(int scroll) { return y + (h - thumbH) * scroll / max; }

    public int id() { return id; }

    public int value() { return value; }

    public boolean dragging() { return drag; }

    /** A left press; true when it landed on the registered bar (thumb: grab it there, track: center the thumb there). */
    public boolean press(double px, double py) {
        if (id < 0 || px < x || px > x + w || py < y || py >= y + h) return false;
        int ty = thumbY(cur);
        grab = py >= ty && py < ty + thumbH ? py - ty : thumbH / 2.0;
        drag = true;
        return drag(py);
    }

    public boolean drag(double py) {
        if (!drag || id < 0) return false;
        int travel = h - thumbH;
        if (travel > 0) value = (int) Math.round(Math.max(0, Math.min(1, (py - grab - y) / travel)) * max);
        return true;
    }

    public boolean release() {
        boolean was = drag;
        drag = false;
        return was;
    }
}
