package com.killer560.hub.gui;

/**
 * A screen of the mod's own drawn in the mod menu's active theme.
 * The marker is what {@link SettingsButtonWidget} reads to draw its raised, themed button
 * there instead of the old fixed amber box; the screen itself paints its frame, header and rows through
 * {@link ScreenChrome}, whose colors all come from {@link MenuStyle}.
 */
public interface MenuThemedScreen {

    /** {x, y, w, h} of the screen's main themed panel (for the pet wheel, its first tile) as last laid out, in GUI units.
     *  Read by the testkit, which samples it under each theme. */
    int[] themedPanelBounds();

    /** The id of this screen's own Theme setting in {@link ScreenThemes}, or null to always follow the menu. */
    default String themeId() {
        return null;
    }

    /** Five base colors that win over {@link #themeId()}'s (the Profile Viewer's Style setting), or null. */
    default int[] ownColours() {
        return null;
    }

    /** True for a screen whose setting rows draw as the menu's rows (label left, switch or value pill right) instead of full-label buttons. */
    default boolean rowLook() {
        return false;
    }

    /** True for a screen that advances the menu animation clock in its own draw. */
    default boolean samplesOwnClock() {
        return false;
    }
}
