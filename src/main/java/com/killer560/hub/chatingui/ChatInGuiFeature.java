package com.killer560.hub.chatingui;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.inventorysearch.InventorySearchFeature;
import com.killer560.hub.util.Keys;
import com.killer560.hub.util.OutgoingChat;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Chat In Menus: while a chest, inventory or other container screen is open, the chat key (the game's own, or one set
 * here) opens a small chat box over it. Enter sends the line exactly as the chat screen would, Escape closes only the box.
 * While the box is open every key, click and scroll goes to it, so nothing reaches the container; while it is closed
 * nothing is touched. The container never closes, so nothing is sent to the server but the line itself.
 */
public final class ChatInGuiFeature {

    /** A typed character arriving this soon after the box opened is the opening key's own. */
    private static final long OPEN_CHAR_MS = 50L;
    private static final Object TEXT_OWNER = new Object();

    private static ThemedEditBox box;
    private static Screen host;
    private static long openedMs;
    private static boolean swallowRelease;
    /** Lines sent from the box (testkit). */
    private static int sent;

    private ChatInGuiFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(ChatInGuiFeature::onInit);
    }

    private static void onInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?>)) {
            return;
        }
        String keep = host == screen && box != null ? box.getValue() : null;
        close();
        if (keep != null) {
            open(screen, keep);
        }
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !onKey(s, event));
        ScreenKeyboardEvents.allowCharType(screen).register((s, event) -> !onChar(event));
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !onClick(event));
        ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> !onRelease());
        ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, sx, sy) -> box == null);
        ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) -> {
            if (box != null && s == host) {
                box.extractRenderState(g, mx, my, delta);
            }
        });
        ScreenEvents.remove(screen).register(s -> {
            if (s == host) {
                close();
            }
        });
    }

    /** @return true when the key was taken and must not reach the screen. */
    static boolean onKey(Screen screen, KeyEvent event) {
        if (!ChatInGuiConfig.getInstance().isEnabled()) {
            close();
            return false;
        }
        if (box == null) {
            if (!opensWith(event) || screen.getFocused() instanceof EditBox || InventorySearchFeature.isListening()) {
                return false;
            }
            open(screen, "");
            return true;
        }
        if (McInput.key(event) == Keys.ESCAPE) {
            close();
        } else {
            box.keyPressed(event);
        }
        return true;
    }

    static boolean onChar(CharacterEvent event) {
        if (box == null) {
            return false;
        }
        if (System.currentTimeMillis() - openedMs >= OPEN_CHAR_MS) {
            box.charTyped(event);
        }
        return true;
    }

    private static boolean onClick(MouseButtonEvent event) {
        if (box == null) {
            return false;
        }
        int[] b = box.outer();
        if (event.x() >= b[0] && event.x() < b[0] + b[2] && event.y() >= b[1] && event.y() < b[1] + b[3]) {
            box.mouseClicked(event, false);
        } else {
            close();
        }
        swallowRelease = true;
        return true;
    }

    private static boolean onRelease() {
        boolean take = box != null || swallowRelease;
        swallowRelease = false;
        return take;
    }

    private static boolean opensWith(KeyEvent event) {
        int bound = ChatInGuiConfig.getInstance().getKeyCode();
        return bound == com.killer560.hub.util.KeyUtil.NONE
                ? Minecraft.getInstance().options.keyChat.matches(event)
                : McInput.key(event) == bound;
    }

    private static void open(Screen screen, String text) {
        int w = Math.min(320, screen.width - 24);
        box = new ThemedEditBox(Minecraft.getInstance().font, (screen.width - w) / 2, screen.height - 22, w, 16,
                Component.literal("Chat message"));
        box.hint("type to chat, Enter sends");
        box.setMaxLength(256);
        box.setValue(text);
        box.onEnter(ChatInGuiFeature::send);
        box.setFocused(true);
        host = screen;
        openedMs = System.currentTimeMillis();
        McInput.textInput(TEXT_OWNER, true);
    }

    private static void send() {
        if (OutgoingChat.typed(box.getValue())) {
            sent++;
        }
        close();
    }

    private static void close() {
        if (box != null) {
            McInput.textInput(TEXT_OWNER, false);
        }
        box = null;
        host = null;
    }

    /** Testkit: whether the box is open, what it holds, and the lines it has sent. */
    public static boolean isOpen() {
        return box != null;
    }

    public static String text() {
        return box == null ? "" : box.getValue();
    }

    public static int sentCount() {
        return sent;
    }
}
