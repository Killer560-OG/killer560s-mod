package com.killer560.hub.util;

import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The one way an automation reacts to a server position correction. A feature that sees the server
 * put him somewhere it did not plan calls {@link #report}, then CARRIES ON from where the server put him - replanning if
 * it plans paths. Nothing here stops, pauses or disables anything, and nothing ever moves the player back: the corrected
 * position is honored.
 *
 * <p>Per feature, the chat line goes out at most once every 2 s (a burst says how many it folded in); the alarm has its
 * own 3 s limit in {@link ModSounds#playCorrectionAlarm()}. Every report is logged.
 */
public final class ServerCorrections {

    private static final Logger LOGGER = ModLog.get("killer560smod-corrections");
    private static final long CHAT_MIN_GAP_MS = 2000L;
    /** A position packet moving him less than this is a rotation-only packet, not a correction. */
    public static final double MIN_MOVE_BLOCKS = 0.01;

    private static final Map<String, long[]> chatState = new HashMap<>();
    private static int reports;

    private ServerCorrections() {
    }

    /**
     * @param feature  the feature's chat name ("AP3", "Auto Routes", ...)
     * @param what     what it was doing / what happens next, lower case ("while walking - carrying on")
     * @param distance how far the server moved him, in blocks
     */
    public static void report(String feature, String what, double distance) {
        String dist = String.format(Locale.US, "%.2f", distance);
        if (distance < MIN_MOVE_BLOCKS) {
            // A rotation-only packet (or one that leaves him where he is) moves nothing: logged, never announced.
            LOGGER.info("[Correction] {}: position packet moved you {} blocks {} - not a correction, ignored", feature,
                    dist, what);
            return;
        }
        say(feature, "server moved you " + dist + " blocks " + what, "moved you " + dist + " blocks " + what + ".");
    }

    /**
     * A correction he asked not to be alerted to (Auto Routes' breaker fall): honored and carried on from as every other,
     * logged and counted, but no chat line and no alarm.
     */
    public static void reportQuiet(String feature, String what, double distance) {
        synchronized (ServerCorrections.class) {
            reports++;
        }
        LOGGER.info("[Correction] {}: server moved you {} blocks {} (no chat line, no alarm)", feature,
                String.format(Locale.US, "%.2f", distance), what);
    }

    /**
     * The same chat line + alarm for something that is not a measured move but is handled by the same rule - the server
     * never putting him where an action was sent to (an etherwarp that did not land).
     *
     * @param what the whole sentence after "Server correction: ", without the full stop
     */
    public static void reportEvent(String feature, String what) { say(feature, what, what + "."); }

    private static void say(String feature, String logText, String chatText) {
        lastReport = java.time.LocalTime.now().withNano(0) + " " + feature + ": " + logText;
        EventRing.rec(EventRing.K_CORR, EventRing.str(feature), EventRing.text(logText), 0, 0, 0);
        int folded;
        synchronized (ServerCorrections.class) {
            reports++;
            long now = System.currentTimeMillis();
            long[] st = chatState.computeIfAbsent(feature, k -> new long[]{0L, 0L});
            if (st[0] != 0L && now - st[0] < CHAT_MIN_GAP_MS) {
                st[1]++;
                LOGGER.info("[Correction] {}: {} (chat folded)", feature, logText);
                ModSounds.playCorrectionAlarm();
                return;
            }
            folded = (int) st[1];
            st[0] = now;
            st[1] = 0L;
        }
        LOGGER.info("[Correction] {}: {}", feature, logText);
        ModChat.send(feature, ModChat.bad("Server correction: "), ModChat.text(chatText),
                folded > 0 ? ModChat.dim(" (+" + folded + " more)") : ModChat.text(""));
        ModSounds.playCorrectionAlarm();
    }

    private static volatile double lastMoveDistance;
    private static volatile String lastReport = "none";

    /** The last correction announced in chat, with its time and feature (a bug report reads it). */
    public static String lastReport() { return lastReport; }
    private static volatile int packetCount;

    /** {@link ActionGate#currentTick} of the last position packet, and whether it came in the tick of the one before it. */
    private static long packetTick = Long.MIN_VALUE;
    private static boolean sameTick;

    /**
     * Every server position packet, from {@code ap3/mixin/Ap3PositionPacketMixin} BEFORE vanilla applies it: how far it
     * moves him from where the client had him. Features whose own hook carries no delta read it back with
     * {@link #lastMoveDistance()} on their next tick, so of several in one tick the largest move counts: one that leaves
     * him where the first put him does not hide the first. Whose move it was: {@link #lastMoveOwn()}.
     */
    public static void noteServerMove(double dx, double dy, double dz) {
        long tick = ActionGate.currentTick();
        sameTick = tick == packetTick;
        packetTick = tick;
        double moved = Math.sqrt(dx * dx + dy * dy + dz * dz);
        lastMoveDistance = sameTick ? Math.max(lastMoveDistance, moved) : moved;
        packetCount++;
        net.minecraft.client.player.LocalPlayer p = net.minecraft.client.Minecraft.getInstance().player;
        boolean own = p != null && RightClick.ownTeleport(p.position(), p.position().add(dx, dy, dz));
        lastMoveOwn = own && (!sameTick || lastMoveOwn);
        com.killer560.hub.bugreport.EventLog.onServerMove(dx, dy, dz);
    }

    private static boolean lastMoveOwn;

    /**
     * True when the last item use's own teleport (his Hyperion, an Aspect) is all the server moved him by since the last
     * tick: carry on from the new spot, but {@link #report} nothing. Judged once per packet, here, because one use excuses
     * one packet: a feature asking {@link RightClick#ownTeleport} itself would take the answer from the others.
     */
    public static boolean lastMoveOwn() { return lastMoveOwn; }

    private static volatile float lastRotationChange;

    /**
     * The rotation change the same position packet makes (degrees, yaw wrapped), from the same mixin right after
     * {@link #noteServerMove}, before vanilla applies the packet - so a feature's next tick reads both together.
     */
    public static void noteServerRotation(float dyaw, float dpitch) {
        float turned = Math.max(Math.abs(dyaw), Math.abs(dpitch));
        lastRotationChange = sameTick ? Math.max(lastRotationChange, turned) : turned;
    }

    /** How far the last tick's server position packets turned the camera, in degrees (the larger of yaw and pitch). */
    public static float lastRotationChange() { return lastRotationChange; }

    /** The largest move of the last tick with server position packets, in blocks (0 before the first). */
    public static double lastMoveDistance() { return lastMoveDistance; }

    /** Server position packets seen since launch: a feature keeps its own copy and compares each tick. */
    public static int packetCount() { return packetCount; }

    /** Total reports since launch (the testkit reads this). */
    public static int reports() { return reports; }
}
