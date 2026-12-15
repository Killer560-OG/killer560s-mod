package com.killer560.hub.util;

/** How a world box is drawn: the one style choice every box, outline and highlight in the world offers. */
public enum BoxStyle {
    OUTLINE("Outline"), FILL("Fill"), FILL_OUTLINE("Fill + Outline");

    public final String label;

    BoxStyle(String label) {
        this.label = label;
    }

    public boolean fill() { return this != OUTLINE; }

    public boolean outline() { return this != FILL; }

    public static BoxStyle of(boolean fill, boolean outline) {
        return fill && outline ? FILL_OUTLINE : fill ? FILL : OUTLINE;
    }
}
