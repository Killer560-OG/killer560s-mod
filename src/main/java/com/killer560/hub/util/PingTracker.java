package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket;
import net.minecraft.util.Util;

import java.util.function.BooleanSupplier;

/**
 * Real round-trip ping: send vanilla's own {@link ServerboundPingRequestPacket} carrying {@code Util.getMillis()}, and on
 * the matching {@code ClientboundPongResponsePacket} take {@code now - time}. Vanilla's F3 ping chart sends the same pair
 * every tick, so one a second is ordinary traffic.
 *
 * <p>Not the tab list: Hypixel never fills in a player's own {@code PlayerInfo.getLatency()} with a real value. The tab
 * value is only used when no pong has arrived yet.
 *
 * <p>The pong arrives on the Netty thread (no thread hop), hence the volatile fields. Pings are only sent while something
 * wants them ({@link #addDemand}); however many features want it, it is still one request a second.
 */
public final class PingTracker {

    /** One request a second. */
    private static final int INTERVAL_TICKS = 20;
    /** Samples averaged for the shown value. */
    private static final int WINDOW = 5;
    /** A pong older than this is not a round trip worth showing (a stalled connection, a stale request). */
    private static final long MAX_SAMPLE_MS = 30_000L;

    private static final java.util.List<BooleanSupplier> DEMAND = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final long[] samples = new long[WINDOW];
    /** The same samples less the server stall measured while each request was out (see {@link #automationMsLagFree}). */
    private static final long[] cleanSamples = new long[WINDOW];
    /** {@link PerTickServerClock#mark()} when the last request went out (its pong is matched by the sent time). */
    private static volatile long[] lastSentLagMark;
    private static int sampleCount = 0;
    private static int sampleNext = 0;
    /** Mean, median and lag-free median of the window, worked out once per pong: readers run every frame. -1 = none yet. */
    private static volatile int meanMs = -1;
    private static volatile int medianMs = -1;
    private static volatile int medianLagFreeMs = -1;
    private static volatile long lastSampleMs = -1L;
    private static volatile long lastSentTime = Long.MIN_VALUE;
    /** When the oldest request with no pong yet went out, -1 with none out: a rising round trip shows here before any pong does. */
    private static volatile long waitingSince = -1L;
    /** {@link #lastSampleMs} less the server stall in it. */
    private static volatile long lastCleanMs = -1L;
    private static volatile int pongsReceived = 0;
    private static volatile int pingsSent = 0;
    private static volatile Packet<?> own;
    private static int tickCounter = 0;
    private static boolean registered = false;

    private PingTracker() {
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PingTracker", PingTracker::tick));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> reset());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    /** Pings are sent while any registered supplier answers true. */
    public static void addDemand(BooleanSupplier wanted) { DEMAND.add(wanted); }

    private static void tick(Minecraft client) {
        ClientPacketListener connection = client.getConnection();
        if (connection == null || client.player == null) return;
        if (++tickCounter < INTERVAL_TICKS) return;
        tickCounter = 0;
        boolean wanted = false;
        for (BooleanSupplier s : DEMAND) {
            if (s.getAsBoolean()) {
                wanted = true;
                break;
            }
        }
        if (!wanted) return;
        long now = Util.getMillis();
        lastSentLagMark = PerTickServerClock.mark();
        lastSentTime = now;
        if (waitingSince < 0) {
            waitingSince = now;
        }
        pingsSent++;
        ServerboundPingRequestPacket ping = new ServerboundPingRequestPacket(now);
        own = ping;
        connection.send(ping);
    }

    /** Whether {@code p} is this class's last request: Fingerprint Scramble lets it through. */
    public static boolean isOwn(Packet<?> p) { return p == own; }

    /** From {@code PingPongMixin}, on the Netty thread. Vanilla's own F3 pongs are real round trips too. */
    public static void onPong(long sentTime) {
        long rtt = Util.getMillis() - sentTime;
        if (rtt < 0 || rtt > MAX_SAMPLE_MS) return;
        // A pong for our own request: take out what the server stalled meanwhile (vanilla's F3 pongs carry no mark).
        long stall = sentTime == lastSentTime ? PerTickServerClock.stallTicksSince(lastSentLagMark) * 50L : 0L;
        synchronized (samples) {
            cleanSamples[sampleNext] = Math.max(0L, rtt - stall);
            samples[sampleNext] = rtt;
            sampleNext = (sampleNext + 1) % WINDOW;
            if (sampleCount < WINDOW) {
                sampleCount++;
            }
            long sum = 0;
            for (int i = 0; i < sampleCount; i++) {
                sum += samples[i];
            }
            meanMs = (int) Math.round(sum / (double) sampleCount);
            medianMs = median(samples);
            medianLagFreeMs = median(cleanSamples);
        }
        lastSampleMs = rtt;
        lastCleanMs = Math.max(0L, rtt - stall);
        long waiting = waitingSince;
        if (waiting >= 0 && sentTime >= waiting) {   // answered in order: only a later request can still be out
            waitingSince = sentTime < lastSentTime ? lastSentTime : -1L;
        }
        pongsReceived++;
    }

    private static void reset() {
        synchronized (samples) {
            sampleCount = 0;
            sampleNext = 0;
            meanMs = -1;
            medianMs = -1;
            medianLagFreeMs = -1;
        }
        lastSampleMs = -1L;
        lastCleanMs = -1L;
        waitingSince = -1L;
        tickCounter = INTERVAL_TICKS - 1; // first request on the next tick after joining
    }

    /** Average of the last few measured round trips, or -1 before the first pong. */
    public static int measuredMs() {
        return meanMs;
    }

    /** Median of the first {@code sampleCount} entries; caller holds the samples lock. */
    private static int median(long[] from) {
        long[] sorted = java.util.Arrays.copyOf(from, sampleCount);
        java.util.Arrays.sort(sorted);
        int mid = sampleCount / 2;
        return (int) (sampleCount % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid] + 1) / 2);
    }

    /**
     * The round trip every automation times itself by: the MEDIAN of the last {@link #WINDOW} pongs. One late pong (a GC
     * pause, a server hiccup) leaves a median where it was, where it would drag a mean up and shift a click by a tick. A
     * real change of ping is followed within three pongs.
     *
     * <p>Before the first pong of a connection it is the tab-list latency, never below 0.
     */
    public static int automationMs() {
        int m = medianMs;
        return m >= 0 ? m : Math.max(0, tabListMs());
    }

    /**
     * {@link #automationMs} with every server stall taken out of each sample: the time the server spent frozen while a
     * request was out ({@link PerTickServerClock}). A countdown that already leaves the stall out (Blood Camp's) must not
     * ALSO lead by it. With the server keeping time this is exactly {@link #automationMs}.
     */
    public static int automationMsLagFree() {
        int m = medianLagFreeMs;
        return m >= 0 ? m : Math.max(0, tabListMs());
    }

    /** The longest round trip a wait is stretched to. */
    private static final int MAX_ROUND_TRIP_TICKS = 100;

    /**
     * Ticks a server answer takes at the most right now: the slowest of the median, the last pong and a request still out,
     * server stalls left out (waits add {@link ServerLag} themselves). 0 before the first pong.
     */
    public static int roundTripTicks() {
        if (!hasMeasurement()) {
            return 0;
        }
        long since = waitingSince;
        long out = since < 0 ? 0
                : Util.getMillis() - since - PerTickServerClock.stallTicksSince(lastSentLagMark) * 50L;
        long ms = Math.max(out, Math.max(lastCleanMs, automationMsLagFree()));
        return (int) Math.min(MAX_ROUND_TRIP_TICKS, (ms + 49) / 50);
    }

    /** A wait of {@code ticks} for a server answer, stretched where the round trip and its jitter alone take longer. */
    public static int answerTicks(int ticks) {
        int trip = roundTripTicks();
        return Math.max(ticks, trip + trip / 4 + 3);
    }

    /** Whether {@link #automationMs} is a measurement rather than the tab-list fallback. */
    public static boolean hasMeasurement() {
        return medianMs >= 0;
    }

    /** The measured ping, else the tab-list latency (unreliable on Hypixel), else -1. */
    public static int bestMs() {
        int measured = measuredMs();
        return measured >= 0 ? measured : tabListMs();
    }

    /** The local player's own tab-list latency, or -1 when unknown (Hypixel's placeholder is 0 or 1). */
    public static int tabListMs() {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() == null || client.player == null) return -1;
        PlayerInfo info = client.getConnection().getPlayerInfo(client.player.getUUID());
        return info == null || info.getLatency() <= 1 ? -1 : info.getLatency();
    }

    /** Read by the testkit. */
    public static long lastSampleMs() { return lastSampleMs; }

    public static int pongsReceived() { return pongsReceived; }

    public static int pingsSent() { return pingsSent; }
}
