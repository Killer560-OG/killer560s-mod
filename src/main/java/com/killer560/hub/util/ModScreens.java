package com.killer560.hub.util;

import com.killer560.hub.compat.McCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * "May automation act now?" as far as the open screen goes (killer560, 2026-11-26: "make sure that everything related to
 * automation keeps working in our custom menus ... for every single feature"). The mod's own screens (settings menu and
 * every tab, editor and picker, the Interactive Map, the HUD editor...) are client-only: the server cannot tell one is
 * open, so automation runs under them exactly as with no screen. Every other screen - a server container, chat, the pause
 * menu, the inventory, a sign - still holds automation back. The one exception is for route runners ({@link #blocksRoute}).
 * <p>
 * Membership is the package, not a list: the mod's screens share no base class (about seventy extend {@code Screen}
 * directly), but every one lives under {@code com.killer560.hub}, so a new screen is covered the day it is written.
 * A container screen of ours (Inventory Sorter's) is still a container the server knows about, so it never counts.
 * A server container left open behind one of our screens is not this helper's business: ActionGate's world actions
 * already refuse a headless container. Testkit 1126-logic-modscreens walks every Screen class in the jar.
 * <p>
 * The player's own keys cannot leak through: while any screen is open vanilla sends keyboard events to the screen and
 * has released every key mapping, so a takeover check that reads keys stays behind {@code McCompat.screen(..) != null}.
 */
public final class ModScreens {

    private static final String MOD_PACKAGE = "com.killer560.hub.";

    private ModScreens() {
    }

    /** True for his own inventory screen with Inventory Walk on (set by the module that owns it). */
    public static java.util.function.Predicate<Screen> walkInventory = screen -> false;

    /** {@link #blocksAutomation} for a route runner: his own inventory with Inventory Walk on does not pause a route. */
    public static boolean blocksRoute(Minecraft client) {
        return blocksAutomation(client) && !walkInventory.test(McCompat.screen(client));
    }

    /** A screen is open that takes the keys he presses (any screen but his own inventory with Inventory Walk on). */
    public static boolean takesKeys(Minecraft client) {
        Screen screen = McCompat.screen(client);
        return screen != null && !walkInventory.test(screen);
    }

    /** One of this mod's own client-only screens (never a container screen). */
    public static boolean isModScreen(Screen screen) {
        return screen != null && isModScreenClass(screen.getClass());
    }

    /** The class rule behind {@link #isModScreen} (testkit 1126-logic-modscreens-all asks it of every Screen in the jar). */
    public static boolean isModScreenClass(Class<?> type) {
        return Screen.class.isAssignableFrom(type) && !AbstractContainerScreen.class.isAssignableFrom(type)
                && type.getName().startsWith(MOD_PACKAGE);
    }

    /** No screen, or only one of the mod's own: automation runs as with none. */
    public static boolean automationMayRun(Minecraft client) {
        Screen screen = client == null ? null : McCompat.screen(client);
        return screen == null || isModScreen(screen);
    }

    /** A screen that holds automation back is open (the old {@code McCompat.screen(client) != null} gate). */
    public static boolean blocksAutomation(Minecraft client) {
        return !automationMayRun(client);
    }
}
