package com.killer560.hub.notify;

/**
 * A replacement for vanilla's {@code Gui.setOverlayMessage} (the text above the hotbar), timed off wall-clock time instead
 * of client ticks, because a heavily modded client can drain vanilla's tick counter far faster than 3 real seconds.
 * Rendered by {@link com.killer560.hub.hud.GuiOverlays} at the position vanilla uses ({@code (guiWidth/2, guiHeight - 68)}).
 */
public final class ModOverlayMessage {

    private static volatile String text;
    private static volatile long expiresAtMs;

    public static void show(String message, long durationMs) {
        text = message;
        expiresAtMs = System.currentTimeMillis() + durationMs;
    }

    /** @return the message to draw this frame, or null if nothing is currently showing. */
    public static String current() {
        String t = text;
        if (t == null || System.currentTimeMillis() >= expiresAtMs) return null;
        return t;
    }

    private ModOverlayMessage() {
    }
}
