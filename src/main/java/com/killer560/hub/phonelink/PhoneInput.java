package com.killer560.hub.phonelink;

import com.google.gson.JsonObject;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.phonelink.mixin.PhoneKeyboardInvoker;
import com.killer560.hub.phonelink.mixin.PhoneMouseInvoker;
import com.killer560.hub.util.Keys;
import com.killer560.hub.util.TypingDetector;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonInfo;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * What the phone presses, played on the game's own key and mouse handlers: the same calls a key press on the PC ends in, so there is no
 * second way to move, click or type and nothing here sends a packet. Movement is keys only; looking is mouse movement.
 *
 * <p>Two kinds of message. The held state ({@code "s"}: buttons down and the look so far) comes many times a second and may get lost;
 * without one for {@link #LOST_MS} every key comes up. Everything else is an event, arrives once and in order, and at most one press is
 * played a tick. The player at the PC goes first: a real press there lets go of everything and shuts the phone out for {@link #PC_MS}.
 */
public final class PhoneInput {

    static final long LOST_MS = 400, PC_MS = 3_000;
    private static final int SNEAK = 5, SPRINT = 6, MAX_EVENTS = 64, MAX_TEXT = 256, MAX_LOOK = 4_000;
    /** How long a tapped key stays down, in ticks. */
    private static final int TAP_TICKS = 2;

    // Written by the line's thread, read on the client thread. Guarded by EVENTS.
    private static final Deque<JsonObject> EVENTS = new ArrayDeque<>();
    private static long seq, heardAt;
    private static int bits, seen;
    private static double lookX, lookY, usedX, usedY;
    private static boolean based;

    // Client thread.
    private static final Map<InputConstants.Key, Integer> TAPPED = new LinkedHashMap<>();
    private static final Set<Integer> PC_HELD = new HashSet<>();
    private static int down, button = -1, told = -1;
    private static long pcAt;
    private static boolean acting, shift;
    private static int played;

    private PhoneInput() {
    }

    // ---- from the phone ----------------------------------------------------------------------------------------------------

    static void heard(JsonObject b) {
        try {
            synchronized (EVENTS) {
                if (!"s".equals(b.get("k").getAsString())) {
                    if (EVENTS.size() < MAX_EVENTS) EVENTS.add(b);
                    return;
                }
                long n = b.get("n").getAsLong();
                double x = b.get("x").getAsDouble(), y = b.get("y").getAsDouble();
                if (n <= seq || !Double.isFinite(x) || !Double.isFinite(y)) return;
                seq = n;
                bits = b.get("h").getAsInt() & 0x3FF;
                seen |= bits;
                lookX = x;
                lookY = y;
                if (!based) {
                    usedX = x;
                    usedY = y;
                    based = true;
                }
                heardAt = System.nanoTime();
            }
        } catch (RuntimeException e) {
            // not one of ours
        }
    }

    // ---- for the mixins ----------------------------------------------------------------------------------------------------

    /** The phone has the game right now: the game takes mouse movement although its window is not in front. */
    public static boolean playing() { return PhoneDirect.watched() && !pcTurn(); }

    public static boolean watched() { return PhoneDirect.watched(); }

    public static boolean shiftHeld() { return shift; }

    /** A Chat Keybind pressed by the phone is chat too. */
    static boolean holdsChat() { return playing() && !PhoneConfig.getInstance().isChat(); }

    /** Phone Can Send Chat holds for a phone that plays too: neither the chat's keys nor anything in it. */
    private static boolean noChat() {
        if (PhoneConfig.getInstance().isChat()) return false;
        ModOverlayMessage.show("§cPhone Can Send Chat is off on your PC.", 3000);
        return true;
    }

    private static boolean pcTurn() {
        return !PC_HELD.isEmpty() || pcAt != 0 && System.nanoTime() - pcAt < PC_MS * 1_000_000;
    }

    /**
     * A key or mouse button event, before the game sees it. {@code code} is the stored key, or -1 - button. True when it was the key that
     * ends the picture, which nothing else gets.
     */
    public static boolean onRaw(int code, int action) {
        if (acting || !PhoneDirect.watched()) return false;
        if (code == Keys.END && action == 1) {
            PhoneDirect.endView("Stopped on the PC.");
            return true;
        }
        if (action == 0) {
            if (PC_HELD.remove(code)) pcAt = System.nanoTime();
            return false;
        }
        if (!pcTurn()) letGo();
        PC_HELD.add(code);
        pcAt = System.nanoTime();
        return false;
    }

    /** The look since the last frame as mouse movement, or null. Client thread, every frame while the phone plays. */
    public static double[] takeLook() {
        double x, y;
        synchronized (EVENTS) {
            if (!based || usedX == lookX && usedY == lookY) return null;
            x = Math.clamp(lookX - usedX, -MAX_LOOK, MAX_LOOK);
            y = Math.clamp(lookY - usedY, -MAX_LOOK, MAX_LOOK);
            usedX = lookX;
            usedY = lookY;
        }
        return McCompat.screen(Minecraft.getInstance()) == null ? new double[]{x, y} : null;
    }

    // ---- the game's side ---------------------------------------------------------------------------------------------------

    /** Before the game reads its keys. */
    static void tick(Minecraft mc) {
        if (!PhoneDirect.watched()) return;
        if (!PC_HELD.isEmpty() && !mc.isWindowActive()) PC_HELD.clear();
        Screen screen = McCompat.screen(mc);
        boolean pc = pcTurn();
        tell(mc, screen, pc);
        TAPPED.entrySet().removeIf(e -> {
            if (e.getValue() > 1) {
                e.setValue(e.getValue() - 1);
                return false;
            }
            raw(mc, e.getKey(), 0);
            return true;
        });
        int want;
        synchronized (EVENTS) {
            boolean lost = System.nanoTime() - heardAt > LOST_MS * 1_000_000;
            want = pc || lost || screen != null ? 0 : bits | seen;
            seen = 0;
            if (pc || lost) EVENTS.clear();
            if (lost && button >= 0) want = -1;
        }
        if (want < 0) {
            letGo();
            return;
        }
        if (!pc && screen == null && mc.level != null && !mc.mouseHandler.isMouseGrabbed()) mc.mouseHandler.grabMouse();
        hold(mc, want);
        while (true) {
            JsonObject e;
            synchronized (EVENTS) {
                e = EVENTS.poll();
            }
            if (e == null) return;
            try {
                if (play(mc, e)) return;
            } catch (IllegalStateException | UnsupportedOperationException | NumberFormatException | NullPointerException bad) {
                // not one of ours
            }
        }
    }

    private static KeyMapping mapping(Options o, int bit) {
        return switch (bit) {
            case 0 -> o.keyUp;
            case 1 -> o.keyDown;
            case 2 -> o.keyLeft;
            case 3 -> o.keyRight;
            case 4 -> o.keyJump;
            case SNEAK -> o.keyShift;
            case SPRINT -> o.keySprint;
            case 7 -> o.keyAttack;
            case 8 -> o.keyUse;
            default -> o.keyPlayerList;
        };
    }

    private static void hold(Minecraft mc, int want) {
        int changed = want ^ down;
        if (changed == 0) return;
        down = want;
        for (int bit = 0; bit < 10; bit++) {
            if ((changed >> bit & 1) == 0) continue;
            boolean on = (want >> bit & 1) != 0;
            KeyMapping m = mapping(mc.options, bit);
            InputConstants.Key key = InputConstants.getKey(m.saveString());
            if (bit == SNEAK && mc.options.toggleCrouch().get() || bit == SPRINT && mc.options.toggleSprint().get()) {
                // The game's own toggle option: a press switches it, so it is pressed once each way.
                if (m.isDown() != on) {
                    raw(mc, key, 1);
                    raw(mc, key, 0);
                }
            } else {
                raw(mc, key, on ? 1 : 0);
            }
        }
    }

    /** One event of the phone. True when it was a press: the next one waits for the next tick. */
    private static boolean play(Minecraft mc, JsonObject e) {
        Screen screen = McCompat.screen(mc);
        String kind = e.get("k").getAsString();
        if (screen instanceof ChatScreen && !kind.equals("up") && !(kind.equals("key") && e.get("id").getAsString().equals("esc")) && noChat()) return false;
        switch (kind) {
            case "key" -> {
                return key(mc, screen, e.get("id").getAsString());
            }
            case "text" -> {
                String text = e.get("t").getAsString();
                if (screen == null || text.length() > MAX_TEXT) return false;
                text.codePoints().filter(c -> c >= ' ' && c != 127 && c != '§').forEach(c ->
                        act(() -> ((PhoneKeyboardInvoker) mc.keyboardHandler).killer560smod$charTyped(mc.getWindow().handle(), new CharacterEvent(c))));
                played++;
                return true;
            }
            case "down" -> {
                if (screen == null || button >= 0) return false;
                move(mc, e);
                button = Math.clamp(e.get("b").getAsInt(), 0, 2);
                shift = e.has("shift") && e.get("shift").getAsBoolean();
                click(mc, 1);
                return true;
            }
            case "move" -> {
                if (screen != null) move(mc, e);
            }
            case "up" -> {
                if (button < 0) return false;
                if (screen != null) move(mc, e);
                unclick(mc);
                return true;
            }
            case "scroll" -> {
                if (screen == null) return false;
                move(mc, e);
                double by = Math.clamp(e.get("d").getAsInt(), -5, 5);
                act(() -> ((PhoneMouseInvoker) mc.mouseHandler).killer560smod$onScroll(mc.getWindow().handle(), 0, by));
                played++;
            }
            default -> {
            }
        }
        return false;
    }

    private static boolean key(Minecraft mc, Screen screen, String id) {
        Options o = mc.options;
        int stored = switch (id) {
            case "esc" -> Keys.ESCAPE;
            case "enter" -> Keys.ENTER;
            case "back" -> Keys.BACKSPACE;
            case "tab" -> Keys.TAB;
            case "up" -> Keys.UP;
            case "down" -> Keys.DOWN;
            case "left" -> Keys.LEFT;
            case "right" -> Keys.RIGHT;
            default -> -1;
        };
        if (stored >= 0) {
            if (screen == null && stored != Keys.ESCAPE) return false;
            tap(mc, McInput.storedKeyInput(stored));
            return true;
        }
        if (screen != null || mc.player == null) return false;
        if (id.equals("menu")) {
            McCompat.setScreen(mc, new ModScreen(null));
            return true;
        }
        KeyMapping m = switch (id) {
            case "inv" -> o.keyInventory;
            case "chat" -> o.keyChat;
            case "cmd" -> o.keyCommand;
            case "drop" -> o.keyDrop;
            case "swap" -> o.keySwapOffhand;
            case "view" -> o.keyTogglePerspective;
            default -> id.matches("s[1-9]") ? o.keyHotbarSlots[id.charAt(1) - '1'] : null;
        };
        if (m == null || (m == o.keyChat || m == o.keyCommand) && noChat()) return false;
        tap(mc, InputConstants.getKey(m.saveString()));
        return true;
    }

    private static void tap(Minecraft mc, InputConstants.Key key) {
        if (TAPPED.containsKey(key)) raw(mc, key, 0);
        raw(mc, key, 1);
        TAPPED.put(key, TAP_TICKS);
    }

    /** {@code x} and {@code y} are parts of the picture, 0 to 1. */
    private static void move(Minecraft mc, JsonObject e) {
        double x = e.get("x").getAsDouble(), y = e.get("y").getAsDouble();
        if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1)) return;
        ((PhoneCursor) mc.mouseHandler).killer560smod$cursorTo(x * mc.getWindow().getScreenWidth(), y * mc.getWindow().getScreenHeight());
    }

    private static void click(Minecraft mc, int action) {
        MouseButtonInfo info = new MouseButtonInfo(McInput.toNativeButton(button), shift ? 1 : 0);
        act(() -> ((PhoneMouseInvoker) mc.mouseHandler).killer560smod$onButton(mc.getWindow().handle(), info, action));
        if (action == 1) played++;
    }

    private static void unclick(Minecraft mc) {
        click(mc, 0);
        button = -1;
        shift = false;
    }

    /** A key or mouse button the player has bound, whichever it is. */
    private static void raw(Minecraft mc, InputConstants.Key key, int action) {
        if (key.equals(InputConstants.UNKNOWN)) return;
        long window = mc.getWindow().handle();
        if (McInput.isKeyboard(key)) {
            act(() -> ((PhoneKeyboardInvoker) mc.keyboardHandler).killer560smod$keyPress(window, action, McInput.keyEvent(key.getValue())));
        } else {
            act(() -> ((PhoneMouseInvoker) mc.mouseHandler).killer560smod$onButton(window, new MouseButtonInfo(key.getValue(), 0), action));
        }
        if (action == 1) played++;
    }

    private static void act(Runnable press) {
        acting = true;
        try {
            press.run();
        } finally {
            acting = false;
        }
    }

    /** Every key and button the phone holds comes up, and what it still had in line is dropped. Client thread. */
    static void letGo() {
        synchronized (EVENTS) {
            EVENTS.clear();
            seen = bits = 0;
            seq = 0;
            based = false;
        }
        told = -1;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null) return;
        hold(mc, 0);
        TAPPED.keySet().forEach(k -> raw(mc, k, 0));
        TAPPED.clear();
        if (button >= 0) unclick(mc);
    }

    static void ended() {
        PC_HELD.clear();
        pcAt = 0;
    }

    /** Whether a menu is open, a text box waits, the PC has its turn, the window is minimized: the page shows other buttons for each. */
    private static void tell(Minecraft mc, Screen screen, boolean pc) {
        boolean small = mc.getWindow().isIconified();
        int now = (screen != null ? 1 : 0) | (TypingDetector.isTyping(mc) ? 2 : 0) | (pc ? 4 : 0) | (small ? 8 : 0) | (mc.level != null ? 16 : 0);
        if (now == told) return;
        told = now;
        JsonObject o = new JsonObject();
        o.addProperty("r", "play");
        o.addProperty("s", now);
        PhoneDirect.tellViewer(o);
    }

    /** Presses played so far, and what is held right now. */
    public static int[] countsForTest() { return new int[]{played, down, button, TAPPED.size()}; }
}
