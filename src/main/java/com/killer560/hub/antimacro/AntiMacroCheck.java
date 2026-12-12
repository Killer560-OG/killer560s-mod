package com.killer560.hub.antimacro;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModSounds;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * While any automation runs, says so (chat line and the correction alarm) when the server moves or turns you, switches
 * your hotbar slot, or a private message arrives: what a staff macro check looks like from the client. Alert only:
 * nothing is stopped, paused or undone. A move or turn within {@link #OWN_WINDOW_MS} of your own item use (an
 * etherwarp or teleport answer) or {@link #WORLD_WINDOW_MS} of a world change is expected and stays quiet.
 */
public final class AntiMacroCheck {

    private static final Logger LOGGER = ModLog.get("killer560smod-antimacro");
    static final double MIN_MOVE = 1.0;
    static final float MIN_TURN = 10f;
    static final long OWN_WINDOW_MS = 2000L;
    static final long WORLD_WINDOW_MS = 10_000L;
    static final long CHAT_GAP_MS = 2000L;
    private static final long ACT_WINDOW_MS = 3000L;
    private static final Pattern WHISPER = Pattern.compile("^From (?:\\[[^\\]]{1,24}] )?[A-Za-z0-9_]{1,16}: ");

    private enum Kind { TELEPORT, CAMERA, HOTBAR, MESSAGE }

    private static final long[] lastChatMs = new long[Kind.values().length];
    private static long ownUseMs;
    private static long worldMs;
    private static volatile int alerts;
    private static volatile String lastAlert = "";

    private AntiMacroCheck() {
    }

    public static void register() {
        AntiMacroConfig.getInstance();
        ChatObserver.subscribe(m -> onChat(ChatObserver.strip(m)));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register(
                (client, level) -> worldMs = System.currentTimeMillis());
    }

    /** True while a mod automation is running or has acted in the last 3 s. */
    static boolean automationActive() {
        return Activities.anyDriving() || ActionGate.actedWithin(ACT_WINDOW_MS);
    }

    private static boolean armed() {
        return AntiMacroConfig.getInstance().isEnabled() && automationActive();
    }

    /** Own item use leaving the client (from the send mixin): the server's teleport answer is expected next. */
    public static void onOwnUse() {
        ownUseMs = System.currentTimeMillis();
    }

    /** A server position packet, with the change it makes (blocks, wrapped degrees), before the client applies it. */
    public static void onServerPosition(double dx, double dy, double dz, float dyaw, float dpitch) {
        AntiMacroConfig cfg = AntiMacroConfig.getInstance();
        if (!cfg.isEnabled() || !(cfg.isTeleport() || cfg.isCamera())) return;
        long now = System.currentTimeMillis();
        if (now - ownUseMs < OWN_WINDOW_MS || now - worldMs < WORLD_WINDOW_MS || !automationActive()) return;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        float turn = Math.max(Math.abs(dyaw), Math.abs(dpitch));
        if (cfg.isTeleport() && dist >= MIN_MOVE) {
            alert(Kind.TELEPORT, "the server moved you " + String.format(Locale.US, "%.1f", dist) + " blocks");
        }
        if (cfg.isCamera() && turn >= MIN_TURN) {
            alert(Kind.CAMERA, "the server turned your camera " + Math.round(turn) + " degrees");
        }
    }

    /** The server set the held slot; {@code same} when it is the slot already held. */
    public static void onServerHeldSlot(boolean same) {
        if (!same && AntiMacroConfig.getInstance().isHotbar() && armed()) {
            alert(Kind.HOTBAR, "the server switched your hotbar slot");
        }
    }

    static void onChat(String plain) {
        if (plain != null && WHISPER.matcher(plain).find() && AntiMacroConfig.getInstance().isMessage() && armed()) {
            alert(Kind.MESSAGE, "a private message arrived");
        }
    }

    private static void alert(Kind kind, String what) {
        long now = System.currentTimeMillis();
        boolean say;
        synchronized (AntiMacroCheck.class) {
            alerts++;
            lastAlert = kind + ": " + what;
            say = now - lastChatMs[kind.ordinal()] >= CHAT_GAP_MS;
            if (say) lastChatMs[kind.ordinal()] = now;
        }
        LOGGER.info("[AntiMacro] {}", what);
        if (say) {
            ModChat.send("Anti Macro Check", ModChat.bad("Possible macro check: "), ModChat.text(what + " while automation was running."));
        }
        ModSounds.playCorrectionAlarm();
    }

    /** Alerts raised since launch / the last one (the testkit reads these). */
    public static int alerts() { return alerts; }

    public static String lastAlert() { return lastAlert; }

    /** Clears the quiet windows and the chat gaps (testkit). */
    public static synchronized void reset() {
        java.util.Arrays.fill(lastChatMs, 0L);
        ownUseMs = 0L;
        worldMs = 0L;
    }
}
