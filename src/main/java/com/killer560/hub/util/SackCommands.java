package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The one place an automatic {@code /gfs} (get from sacks) is sent from: Auto GFS and Architect's First Draft's Auto Get.
 * <p>
 * Every sender here sends only on Hypixel Skyblock, one command at a time, waits for the answer ({@link #awaiting})
 * before anything else may be sent, and on an unknown-command reply stops for the rest of the connection and says so once.
 */
public final class SackCommands {

    private static final Logger LOGGER = ModLog.get("killer560smod-sackcommands");

    /** How long a sent {@code /gfs} counts as unanswered before a sender may try again. */
    public static final long REPLY_TIMEOUT_MS = 5000;

    /**
     * Vanilla's unknown-command reply ({@code command.unknown.command}), with the "&lt;--[HERE]" context either in the same
     * message or as its own. A system line with no prefix, so another player's chat can never match it.
     */
    private static final Pattern UNKNOWN_COMMAND =
            Pattern.compile("^Unknown or incomplete command\\. See below for error(?:\\n[^\\n]{0,256})?$");

    /** The same reply as a translatable component (vanilla servers), whatever language the client renders it in. */
    private static final String UNKNOWN_KEY = "command.unknown.command";

    private static Object session;
    private static boolean dead;
    private static long sentAtMs;
    private static boolean awaiting;
    /** Set by {@link #sendOnce}: Hypixel's reply line ends the wait, no sender calls {@link #answered}. */
    private static boolean replyEnds;

    private SackCommands() {
    }

    public static void register() {
        ChatObserver.subscribe(message -> onChat(ChatObserver.strip(message),
                message.getContents() instanceof TranslatableContents tc && UNKNOWN_KEY.equals(tc.getKey())));
        // His own /gfs counts for the gap too, so an automatic one never lands inside Hypixel's cooldown behind it.
        ClientSendMessageEvents.COMMAND.register(c -> {
            if (c.startsWith("gfs ") || c.equals("gfs")) {
                sentAtMs = System.currentTimeMillis();
            }
        });
    }

    /** True only on Hypixel Skyblock, on a connection where {@code /gfs} has not been answered "unknown command". */
    public static boolean available(Minecraft client) {
        rollSession(client);
        return !dead && isHypixel(client) && SkyblockGate.isOnSkyblock();
    }

    /** A {@code /gfs} was sent and neither answered nor timed out yet; nothing else may be sent meanwhile. */
    public static boolean awaiting() {
        if (awaiting && System.currentTimeMillis() - sentAtMs >= REPLY_TIMEOUT_MS) {
            awaiting = false;
        }
        return awaiting;
    }

    /**
     * Send {@code /gfs <args>} if {@link #available} and nothing is {@link #awaiting}.
     * @return whether it was sent
     */
    public static boolean send(Minecraft client, String args) {
        if (client.player == null || !available(client) || awaiting()) return false;
        client.player.connection.sendCommand("gfs " + args);
        sentAtMs = System.currentTimeMillis();
        awaiting = true;
        replyEnds = false;
        return true;
    }

    /** {@link #send} for a sender that asks once and does not watch for its items: Hypixel's reply line ends the wait. */
    public static boolean sendOnce(Minecraft client, String args) {
        if (!send(client, args)) return false;
        replyEnds = true;
        return true;
    }

    /** Hypixel's replies to a /gfs it looked up; group 1 of the first is how many were moved. */
    public static final Pattern MOVED = Pattern.compile("^Moved ([\\d,]+) .+ from your Sacks to your inventory\\.$");
    public static final Pattern NONE = Pattern.compile("^You have no .+ in your Sacks!$");
    public static final Pattern FULL = Pattern.compile("^(?:Your inventory is full!|You have no space in your inventory!)$");

    /** The gap between two /gfs (1 s); a cooldown refusal is asked again by the sender. */
    public static final long MIN_GAP_MS = 1000;

    /** Hypixel's refusal of a /gfs sent too soon: nothing was moved and nothing was looked up. */
    private static final Pattern COOLDOWN = Pattern.compile("^Command Failed: This command is on cooldown!.*$");

    public static boolean isCooldown(String plain) {
        return plain != null && COOLDOWN.matcher(plain).matches();
    }

    /** {@link #send} for an automatic sender: also waits {@link #MIN_GAP_MS} after the last /gfs (measured from the send). */
    public static boolean sendPaced(Minecraft client, String args) {
        return System.currentTimeMillis() - sentAtMs >= MIN_GAP_MS && send(client, args);
    }

    /** The sender saw its answer (the items arrived, or Hypixel said the sack is empty). */
    public static void answered() { awaiting = false; }

    static void onChat(String plain, boolean unknownKey) {
        if (awaiting && (isCooldown(plain) || replyEnds && plain != null
                && (MOVED.matcher(plain).matches() || NONE.matcher(plain).matches() || FULL.matcher(plain).matches()))) {
            awaiting = false; // refused (the sender may send again, after its own gap), or a sendOnce was answered
            return;
        }
        if (plain == null || !awaiting || !(unknownKey || UNKNOWN_COMMAND.matcher(plain).matches())) return;
        awaiting = false;
        if (!dead) {
            dead = true;
            LOGGER.warn("[SackCommands] /gfs is an unknown command on this server - no more automatic /gfs until you join another server");
            ModChat.send("Sacks", ModChat.text("This server has no "), ModChat.value("/gfs"),
                    ModChat.text(" - automatic /gfs stopped until you join another server."));
        }
    }

    private static void rollSession(Minecraft client) {
        Object now = client.getConnection();
        if (now != session) {
            session = now;
            dead = false;
            awaiting = false;
        }
    }

    private static boolean isHypixel(Minecraft client) {
        if (HypixelServer.is(client)) return true;
        ServerData server = client.getCurrentServer();
        if (server == null || server.ip == null) return false;
        String ip = server.ip.toLowerCase(Locale.ROOT);
        // Dev and testkit builds only: a local server stands in for Hypixel (same rule as CheatUtils.isOnDungeonServer).
        return com.killer560.hub.BuildVariant.DEV_TOOLS
                && (ip.startsWith("localhost") || ip.startsWith("127.0.0.1") || ip.startsWith("[::1]"));
    }
}
