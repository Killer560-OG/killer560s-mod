package com.killer560.hub.chatingui;

import com.killer560.hub.chattabs.ChatTabsFeature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.copychat.mixin.ChatComponentAccessor;
import com.killer560.hub.inventorysearch.InventorySearchFeature;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.TypingDetector;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * Chat In Menus: while a chest, inventory or other container screen is open, the chat key (the game's own, or one set
 * here) shows vanilla's own chat screen over it. The {@link ChatScreen} is never made the current screen: the menu stays
 * open and this class hands it the input the way the game would (Fabric's screen events first, so chat mods see it too).
 * Keys go to the chat; clicks and the wheel only when they are on it. Nothing is sent but what the chat itself sends.
 */
public final class ChatInGuiFeature {

    /** A typed character arriving this soon after the chat opened is the opening key's own. */
    private static final long OPEN_CHAR_MS = 50L;
    private static final Object TEXT_OWNER = new Object();

    private static ChatScreen chat;
    private static AbstractContainerScreen<?> host;
    private static long openedMs;
    private static boolean swallowRelease;
    /** True while the chat is handling input: a close it asks for is its own, not the menu's. */
    private static boolean dispatching;

    private ChatInGuiFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(ChatInGuiFeature::onInit);
        TypingDetector.source(s -> chat != null && s == host);
    }

    private static void onInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> menu)) {
            return;
        }
        if (chat != null) {
            if (screen == host) {
                chat.resize(width, height);
            } else {
                close();
            }
        }
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !onKey(menu, event));
        ScreenKeyboardEvents.allowCharType(screen).register((s, event) -> !onChar(event));
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !onClick(event));
        ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> !onRelease(event));
        ScreenMouseEvents.allowMouseDrag(screen).register((s, event, dx, dy) -> !onDrag(event, dx, dy));
        ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, sx, sy) -> !onScroll(mx, my, sx, sy));
        ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) -> draw(s, g, mx, my, delta));
        ScreenEvents.remove(screen).register(s -> {
            // A link prompt opened from the chat takes the menu's place for a moment: keep the chat for the return.
            if (s == host && !dispatching) {
                close();
            }
        });
    }

    /** @return true when the key was taken and must not reach the menu. */
    private static boolean onKey(AbstractContainerScreen<?> screen, KeyEvent event) {
        if (!ChatInGuiConfig.getInstance().isEnabled()) {
            close();
            return false;
        }
        if (chat == null) {
            if (!opensWith(event) || screen.getFocused() instanceof EditBox || InventorySearchFeature.isListening()) {
                return false;
            }
            open(screen);
            return true;
        }
        ChatScreen c = chat;
        dispatching = true;
        try {
            if (ScreenKeyboardEvents.allowKeyPress(c).invoker().allowKeyPress(c, event)) {
                c.keyPressed(event);
            }
        } finally {
            dispatching = false;
        }
        holdTextInput();
        return true;
    }

    private static boolean onChar(CharacterEvent event) {
        if (chat == null) {
            return false;
        }
        if (System.currentTimeMillis() - openedMs >= OPEN_CHAR_MS) {
            chat.charTyped(event);
        }
        return true;
    }

    private static boolean onClick(MouseButtonEvent event) {
        ChatScreen c = chat;
        if (c == null) {
            return false;
        }
        boolean take;
        dispatching = true;
        try {
            take = !ScreenMouseEvents.allowMouseClick(c).invoker().allowMouseClick(c, event)
                    || c.mouseClicked(event, false) || overChat(c, event.x(), event.y());
        } finally {
            dispatching = false;
        }
        swallowRelease = take;
        if (take) {
            holdTextInput();
        }
        return take;
    }

    private static boolean onRelease(MouseButtonEvent event) {
        boolean take = swallowRelease;
        swallowRelease = false;
        if (take && chat != null) {
            chat.mouseReleased(event);
        }
        return take;
    }

    private static boolean onDrag(MouseButtonEvent event, double dx, double dy) {
        if (!swallowRelease) {
            return false;
        }
        if (chat != null) {
            chat.mouseDragged(event, dx, dy);
        }
        return true;
    }

    private static boolean onScroll(double x, double y, double scrollX, double scrollY) {
        ChatScreen c = chat;
        if (c == null || !overChat(c, x, y)) {
            return false;
        }
        if (ScreenMouseEvents.allowMouseScroll(c).invoker().allowMouseScroll(c, x, y, scrollX, scrollY)) {
            c.mouseScrolled(x, y, scrollX, scrollY);
        }
        return true;
    }

    /** Whether (x, y) is on the chat's shown lines, its input row or the open suggestion list. */
    private static boolean overChat(ChatScreen c, double x, double y) {
        Minecraft client = Minecraft.getInstance();
        if (y >= c.height - 14 || ChatTabsFeature.suggestionsAt(c, x, y)) {
            return true;
        }
        ChatComponent component = McCompat.chat(client);
        double scale = client.options.chatScale().get();
        int lineHeight = (int) (9.0 * (client.options.chatLineSpacing().get() + 1.0));
        int lines = Math.min(component.getLinesPerPage(),
                ((ChatComponentAccessor) component).killer560smod$getTrimmedMessages().size());
        return x < ChatComponent.getWidth(client.options.chatWidth().get()) + 12 * scale
                && y < c.height - 40 && y >= c.height - 40 - lines * lineHeight * scale;
    }

    private static void draw(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        ChatScreen c = chat;
        if (c == null || screen != host) {
            return;
        }
        graphics.nextStratum();
        ScreenEvents.beforeExtract(c).invoker().beforeExtract(c, graphics, mouseX, mouseY, delta);
        c.extractRenderState(graphics, mouseX, mouseY, delta);
        ScreenEvents.afterExtract(c).invoker().afterExtract(c, graphics, mouseX, mouseY, delta);
        // The menu's own tooltips are already out; this draws the chat's hover text.
        graphics.extractDeferredElements(mouseX, mouseY, delta);
    }

    /** From the set-screen mixin. @return true to leave the current screen as it is. */
    public static boolean onSetScreen(Screen next) {
        ChatScreen c = chat;
        if (c == null) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        Screen current = McCompat.screen(client);
        if (next == c) {
            // A clicked command or link handing control back to "the chat screen": that is the menu with the chat on it.
            if (current != host) {
                boolean alive = client.player != null && (client.player.containerMenu == host.getMenu()
                        || host.getMenu() == client.player.inventoryMenu);
                McCompat.setScreen(client, alive ? host : null);
            }
            return true;
        }
        if (next == null) {
            // Escape and Enter close the chat only; anything else closing the screen closes both.
            boolean own = dispatching;
            close();
            return own;
        }
        return false;
    }

    private static boolean opensWith(KeyEvent event) {
        int bound = ChatInGuiConfig.getInstance().getKeyCode();
        return bound == KeyUtil.NONE
                ? Minecraft.getInstance().options.keyChat.matches(event)
                : McInput.key(event) == bound;
    }

    private static void open(AbstractContainerScreen<?> screen) {
        Minecraft client = Minecraft.getInstance();
        host = screen;
        openedMs = System.currentTimeMillis();
        chat = McCompat.chat(client).createScreen(ChatComponent.ChatMethod.MESSAGE, ChatScreen::new);
        chat.init(screen.width, screen.height);
        holdTextInput();
    }

    private static void holdTextInput() {
        if (chat != null) {
            McInput.textInput(TEXT_OWNER, true);
        }
    }

    private static void close() {
        ChatScreen c = chat;
        if (c == null) {
            return;
        }
        chat = null;
        host = null;
        McInput.textInput(TEXT_OWNER, false);
        ScreenEvents.remove(c).invoker().onRemove(c);
        c.removed();
    }

    /** True while the chat is drawn over the open menu. */
    public static boolean isShowing() {
        return chat != null && McCompat.screen(Minecraft.getInstance()) == host;
    }

    /** Testkit: whether the chat is open, the vanilla chat screen behind it, and what its input holds. */
    public static boolean isOpen() {
        return chat != null;
    }

    public static ChatScreen hosted() {
        return chat;
    }

    public static String text() {
        return chat != null && chat.getFocused() instanceof EditBox box ? box.getValue() : "";
    }
}
