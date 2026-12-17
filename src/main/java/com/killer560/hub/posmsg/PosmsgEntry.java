package com.killer560.hub.posmsg;

import java.util.UUID;

/** One "position message" waypoint: a ground circle at a fixed coordinate that sends {@link #message} to Party Chat when you walk into it. Plain mutable holder; the tab edits it live. */
public final class PosmsgEntry {

    public static final double MIN_RADIUS = 1.0;
    public static final double MAX_RADIUS = 10.0;
    public static final double MIN_TEXT_SCALE = 0.25;
    public static final double MAX_TEXT_SCALE = 4.0;
    public static final double MIN_TEXT_HEIGHT = 0.0;
    public static final double MAX_TEXT_HEIGHT = 5.0;

    public String id = UUID.randomUUID().toString();
    /** List label. For custom waypoints this is just the message; presets keep their room name. */
    public String name = "Waypoint";
    /** Exactly what gets typed into party chat, e.g. "at hee2". Blank falls back to {@link #name}. */
    public String message = "";
    /** Per-waypoint toggle; OFF by default so the master switch never lights every ring at once. */
    public boolean enabled = false;
    public double x;
    public double y;
    public double z;
    public double radius = 3.0;
    /** Multiplier on the floating label's size, clamped to {@link #MIN_TEXT_SCALE}..{@link #MAX_TEXT_SCALE}. */
    public double textScale = 1.0;
    /** Blocks above the waypoint the label floats; 0 keeps it on the waypoint. */
    public double textHeightOffset = 0.0;
    /** False until real coordinates are set; a seeded x=y=z=0 preset must never be sendable. */
    public boolean configured = false;
    /** Draw the circle in the world. Off = the waypoint still fires, you just can't see its edge. */
    public boolean showRadius = true;
    /** Line width of that circle, in the same units {@code WorldRenderUtils.renderLineStrip} takes. */
    public double thickness = 2.0;
    /** Plain RGB hex, e.g. "CC6600" - no leading '#'. */
    public String colorHex = "CC6600";
    /** OFF by default (fires every time you walk in); on limits it to one send per dungeon run. */
    public boolean onceOnlyPerRun = false;
    /** True for the preloaded presets: shown first, never removed, only edited or disabled by the player. */
    public boolean builtin = false;

    /** The line actually sent to party chat. */
    public String sendText() {
        String text = message == null ? "" : message.trim();
        return text.isEmpty() ? name : text;
    }

    public static double clampTextScale(double v) { return Math.max(MIN_TEXT_SCALE, Math.min(MAX_TEXT_SCALE, v)); }

    public static double clampTextHeight(double v) { return Math.max(MIN_TEXT_HEIGHT, Math.min(MAX_TEXT_HEIGHT, v)); }

    public int color() {
        try {
            return 0xFF000000 | Integer.parseInt(colorHex, 16);
        } catch (Exception e) {
            return com.killer560.hub.gui.ThemeAccent.accent(0xFFCC6600);
        }
    }
}
