package com.killer560.hub.hud;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** A draggable HUD overlay whose position is stored in {@link HudConfig} under {@link #id()}. */
public interface HudElement {

    String id();

    String displayName();

    /** Preferred top-left X when the player has never moved this element. It does not have to fit the
     *  screen - {@link HudElementRegistry#resolvePosition} clamps an unsaved default fully into view. */
    int defaultX();

    /** Preferred top-left Y when the player has never moved this element (see {@link #defaultX()}). */
    int defaultY();

    int width();

    /** This element's own scale when the player has never resized it (multiplied by the global HUD scale). 1.0 for
     *  everything except the built-in GIF. */
    default float defaultScale() {
        return 1.0f;
    }

    int height();

    /**
     * Whether this element's own setting is switched on, and nothing else: where he must stand for it to appear is the
     * {@link HudSeen} draw stamp, taken where the element really draws (one predicate for both drifted from the render
     * path). A false keeps the element out of the HUD editor entirely. Must never throw; an exception counts as enabled.
     */
    boolean isEnabledInSettings();

    /** Draws the element's real content at the given top-left position (already resolved from config). */
    void render(GuiGraphicsExtractor graphics, int x, int y);

    /**
     * Where a layout places this element right now, in GUI pixels, or null when its own saved position applies (every
     * element but the Health and Mana Bars readouts under their Predefined layout). When non-null,
     * {@link HudElementRegistry#resolvePosition} returns it as is and the saved position is left untouched. The returned
     * array is shared; callers must not change it.
     */
    default int[] layoutPosition() {
        return null;
    }

    /**
     * The own scale a layout draws this element at, in place of its saved scale, or 0 (or less) when the saved scale
     * applies; the saved value is left untouched. Health and Mana Bars' Predefined layout uses it so every readout
     * shares one scale. Multiplied by the global HUD scale ({@link HudElementRegistry#resolveScale}).
     */
    default float layoutScale() {
        return 0f;
    }

    /**
     * True for an element that may never be drawn or dragged past any screen edge, at any scale; the HUD editor clamps
     * its box into the screen. Every other element may be placed half off screen.
     */
    default boolean keepOnScreen() {
        return false;
    }

    /**
     * The HUD editor dropped this element with its drawn box at screen {@code x, y}, {@code w x h} GUI pixels on a
     * {@code screenW x screenH} screen. Return true when the element stores that its own way (and serves it back from
     * {@link #layoutPosition()}); false, the default, saves it to {@link HudConfig} as for every other element.
     */
    default boolean storeEditorPosition(int x, int y, int w, int h, int screenW, int screenH) {
        return false;
    }

    /** Puts the element back at its default spot (right-click in Edit HUD, a card's Reset); the caller saves HudConfig. */
    default void resetEditorPosition() {
        HudConfig.getInstance().clearPosition(id());
    }
}
