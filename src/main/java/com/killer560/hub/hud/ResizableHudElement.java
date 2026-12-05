package com.killer560.hub.hud;

/**
 * A {@link HudElement} whose width and height can be changed separately by dragging its box's edges and corners in the
 * HUD editor.
 *
 * <p>Every element resizes by its corners (uniform scale, shape kept); only an element implementing this also gets edge
 * handles, and its corners then change width and height independently. Sizes are in the element's own units (those of
 * {@link #width()} / {@link #height()}), converted from screen pixels through its drawn scale. The element clamps what it
 * is given; the editor then re-reads {@code width()}/{@code height()} so the box shows what will draw.
 */
public interface ResizableHudElement extends HudElement {

    /** The element's resizable width now, in its own units (for a stat bar, the bar's length). */
    int resizeWidth();

    /** The element's resizable height now, in its own units (for a stat bar, the bar's thickness - its box can be
     *  taller, see {@link #height()}). */
    int resizeHeight();

    /** Applies a new size in the element's own units; values outside the element's range are clamped. Not saved. */
    void resizeTo(int width, int height);

    /** Persists the size {@link #resizeTo} set (called once when the drag ends). */
    void saveSize();
}
