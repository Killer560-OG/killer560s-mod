package com.killer560.hub.mainmenu;

/**
 * The frame rate out-of-world menus run at while the themed main menu draws its animated scene. Vanilla holds them to
 * 60 fps ({@code FramerateLimitTracker.OUT_OF_LEVEL_MENU_LIMIT}), which visibly steps slow drifting lights, so the cap
 * becomes the player's own Max Framerate (260 = unlimited); one below 120 is respected as set. Applied by
 * {@code mixin/MainMenuFramerateMixin}; vsync is untouched.
 */
public final class MainMenuFramerate {

    private MainMenuFramerate() {
    }

    /** The limit to use instead of vanilla's 60 for an out-of-world menu, or 0 to leave vanilla's: the themed scene is drawn
     *  (the title screen, or another out-of-world menu with Themed Menus on). */
    public static int menuLimit(int userLimit) {
        try {
            if (!MainMenuTheme.activeOnMenuBackground()) return 0;
        } catch (RuntimeException | LinkageError e) {
            return 0;
        }
        return userLimit;
    }
}
