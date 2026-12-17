package com.killer560.hub.util;

import com.killer560.hub.compat.McCompat;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * Automation never leaves his own screen closed (killer560, 2026-11-29: "something keeps closing my menus while auto clear
 * is working. itll close interactive map menu or the mod menu"). Two holes, one place:
 * <ul>
 * <li>A container the mod opens (a mask or pet menu, a secret chest) replaces the mod screen he has open; when it closes
 * the screen goes back (the same object, so its tab, scroll and zoom stand). Only when automation took the
 * {@link ActionGate} just before: a container the server opens on its own is not ours to undo. His own Escape or inventory
 * key on that container drops the stash.</li>
 * <li>{@code LocalPlayer.clientSideCloseContainer} (every {@code closeContainer()}, a server close packet) ends in
 * {@code setScreen(null)}; with one of the mod's screens open and no container behind it that closed HIS screen, so it
 * is skipped.</li>
 * </ul>
 * Called from {@code ScreenRestoreMixin} (Gui.setScreen head, the close redirect). Testkit 1129-ui-menuclose-*.
 */
public final class ScreenRestore {

    /** Ticks after an automation action in which a container opening over a mod screen counts as automation's own. */
    private static final int OWN_WINDOW_TICKS = 100;
    private static Screen stash;
    /** The screen just put back and the tick it was: {@code AbstractContainerScreen.onClose} ends with {@code Screen.onClose} = {@code setScreen(null)}. */
    private static Screen justBack;
    private static long justBackTick;

    private ScreenRestore() {
    }

    /** Registers the Escape / inventory-key watch on the container screens opened over a stash (client entrypoint). */
    public static void init() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (stash != null && screen instanceof AbstractContainerScreen<?>) {
                ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
                    if (event.key() == InputConstants.KEY_ESCAPE || client.options.keyInventory.matches(event)) {
                        stash = null; // he closes it himself
                    }
                    return true;
                });
            }
        });
    }

    /** Head of {@code Gui.setScreen(next)}: remember the mod screen a container of automation's is about to replace. */
    public static boolean onSetScreen(Minecraft client, Screen next) {
        Screen cur = McCompat.screen(client);
        if (next == null && cur != null && cur == justBack && ActionGate.currentTick() == justBackTick) {
            justBack = null;
            return true; // the rest of the container screen's own onClose, right behind the close that put this screen back
        }
        if (next instanceof AbstractContainerScreen<?> && !ModScreens.isModScreen(next)) {
            if (cur != null && ModScreens.isModScreen(cur) && ActionGate.automationActedWithin(OWN_WINDOW_TICKS)) {
                stash = cur;
            }
        } else if (next != stash) {
            stash = null; // something else was opened or closed by hand: nothing to bring back
        }
        return false;
    }

    /** The close wrap: true when it handled {@code clientSideCloseContainer}'s {@code setScreen(null)}; false = run the original. */
    public static boolean closeContainerScreen(Minecraft client) {
        Screen cur = McCompat.screen(client);
        if (cur != null && ModScreens.isModScreen(cur)) {
            return true; // a closed container (often headless) is not his mod screen closing
        }
        Screen back = stash;
        stash = null;
        if (back != null && cur instanceof AbstractContainerScreen<?>) {
            justBack = back;
            justBackTick = ActionGate.currentTick();
            McCompat.setScreen(client, back);
            return true;
        }
        return false;
    }
}
