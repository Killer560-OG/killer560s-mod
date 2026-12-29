package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Every chat command this mod sends on its own (party callouts, keybind replies, auto messages) goes through
 * {@link #command}, and it leaves the moment it is requested: no queue, no gap between lines, no waiting for an echo.
 * <p>
 * Two rules remain. Nothing is sent while not connected. And nothing mod-originated goes out while a terminal GUI is
 * open, because Hypixel closes the terminal when a line goes out. Such a line is held and goes out on the first tick no
 * terminal is open, or is dropped if it is then older than {@link #STALE_MS}; his own commands never wait.
 * <p>
 * One exception: {@link #commandNow} sends at once even with a terminal open. Only Send Melody Progress uses it, since
 * its lines are useless late.
 */
public final class OutgoingChat {

    /** Whether a line the player's own press would send stays back: a phone plays that may not chat (Phone App). */
    public static java.util.function.BooleanSupplier held = () -> false;

    private static final Logger LOGGER = ModLog.get("killer560smod-outgoingchat");

    /** Command words that are chat lines to Hypixel (the sim answers them itself, ServerCommands.simChat). */
    public static final Set<String> CHAT_COMMANDS = Set.of("pc", "ac", "gc", "oc", "cc", "msg", "w", "r", "tell",
            "whisper", "pchat", "achat", "gchat", "ochat", "cchat", "shout");

    /** A held line older than this when the terminal closes is dropped as out of date. */
    static final long STALE_MS = 30_000L;

    private record Held(String text, boolean command, long atMs) { }

    /** Lines held while a terminal is open (cleared on disconnect, at most 16). */
    private static final List<Held> HELD = new ArrayList<>();
    private static boolean registered;

    private OutgoingChat() {
    }

    /** A line the mod writes itself, on a channel command ("pc") or plain (null). Translate takes it over when installed. */
    public static java.util.function.BiConsumer<String, String> generated = (message, commandWord) -> {
    };

    /** The last line Auto Meow wrote: Mod Chat flags it as automatic when it goes out there. */
    public static volatile String autoReplyLine;

    private static final java.util.regex.Pattern UNSENDABLE = java.util.regex.Pattern.compile("[§\\p{Cntrl}]");

    /** {@code text} with a space for every section sign and control character: the server kicks for them. */
    public static String sendable(String text) { return UNSENDABLE.matcher(text).replaceAll(" "); }

    /**
     * What may go to a chat: {@link #sendable}, no leading slash, and short enough that the prefix plus the line fits the
     * 256-character limit.
     */
    public static String chatSafe(String message, String prefix) {
        String s = sendable(message).strip();
        int start = 0;
        while (start < s.length() && s.charAt(start) == '/') {
            start++;
        }
        s = s.substring(start).strip();
        int max = Math.max(0, 256 - prefix.length());
        if (s.length() > max) {
            s = s.substring(0, max).strip();
        }
        return s;
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("OutgoingChat", client -> {
            StillHold.tick(client);
            flush();
        }));
    }

    /**
     * Sends a command (without its slash, e.g. {@code "pc at ee2"}) now. @return false only when there is nobody to
     * send it as (not connected).
     */
    public static boolean command(String command) {
        return go(command, true, false);
    }

    /** Like {@link #command} but never held for an open terminal: Send Melody Progress only (see the class doc). */
    public static boolean commandNow(String command) {
        return go(command, true, true);
    }

    /** Sends a plain chat line now (same rules as {@link #command}). */
    public static boolean chat(String text) {
        return go(text, false, false);
    }

    private static boolean go(String text, boolean command, boolean now) {
        if (text == null || text.isBlank()) return false;
        Minecraft client = Minecraft.getInstance();
        if (!connected(client)) return false;
        if (!client.isSameThread()) {
            client.execute(() -> go(text, command, now));
            return true;
        }
        if (!now && terminalOpen(client)) {
            synchronized (OutgoingChat.class) {
                if (HELD.size() < 16) HELD.add(new Held(text, command, System.currentTimeMillis()));
            }
            LOGGER.info("[OutgoingChat] holding {}{}: a terminal is open", command ? "/" : "", text);
            return true;
        }
        send(text, command);
        return true;
    }

    /** No movement key held, not sprinting: a command sent mid-walk draws experimental Grim's ChatC. */
    public static boolean standingStill() {
        net.minecraft.client.player.LocalPlayer p = net.minecraft.client.Minecraft.getInstance().player;
        if (p == null) return false;
        net.minecraft.world.entity.player.Input k = p.input.keyPresses;
        return !(k.forward() || k.backward() || k.left() || k.right() || k.sprint() || k.shift() || p.isSprinting());
    }

    /** A line the player typed in a box of his own, sent as vanilla's chat screen sends it (recent list, then command or chat). False when nothing went. */
    public static boolean typed(String text) {
        String msg = net.minecraft.util.StringUtil.trimChatMessage(text == null ? "" : text.trim().replaceAll("\\s+", " "));
        Minecraft client = Minecraft.getInstance();
        if (msg.isEmpty() || !connected(client)) {
            return false;
        }
        net.minecraft.client.gui.components.ChatComponent chat = com.killer560.hub.compat.McCompat.chat(client);
        if (chat != null) {
            chat.addRecentChat(msg);
        }
        if (msg.startsWith("/")) {
            client.player.connection.sendCommand(msg.substring(1));
        } else {
            client.player.connection.sendChat(msg);
        }
        return true;
    }

    /** Held lines still waiting for a terminal to close, for the testkit and diagnostics. */
    public static synchronized int pending() { return HELD.size(); }

    private static void flush() {
        List<Held> out;
        synchronized (OutgoingChat.class) {
            if (HELD.isEmpty()) return;
            Minecraft client = Minecraft.getInstance();
            if (!connected(client)) {
                HELD.clear();
                return;
            }
            if (terminalOpen(client)) return;
            out = new ArrayList<>(HELD);
            HELD.clear();
        }
        long now = System.currentTimeMillis();
        for (Held h : out) {
            if (now - h.atMs() > STALE_MS) {
                LOGGER.info("[OutgoingChat] dropped stale held line {}", h.text());
            } else {
                send(h.text(), h.command());
            }
        }
    }

    private static void send(String text, boolean command) {
        if (command) {
            ServerCommands.toServer(text);
        } else {
            Minecraft.getInstance().player.connection.sendChat(sendable(text));
        }
        LOGGER.info("[OutgoingChat] sent {}{}", command ? "/" : "", text);
    }

    private static boolean terminalOpen(Minecraft client) {
        return com.killer560.hub.hud.HudVisibility.isTerminalMenu(com.killer560.hub.compat.McCompat.screen(client));
    }

    private static boolean connected(Minecraft client) {
        return client.player != null && client.player.connection != null;
    }
}
