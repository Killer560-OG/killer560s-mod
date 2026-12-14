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
    private static volatile long lastSampleMs = -1L;
    private static volatile long lastSentTime = Long.MIN_VALUE;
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
        }
        lastSampleMs = rtt;
        pongsReceived++;
    }

    private static void reset() {
        synchronized (samples) {
            sampleCount = 0;
            sampleNext = 0;
        }
        lastSampleMs = -1L;
        tickCounter = INTERVAL_TICKS - 1; // first request on the next tick after joining
    }

    /** Average of the last few measured round trips, or -1 before the first pong. */
    public static int measuredMs() {
        synchronized (samples) {
            if (sampleCount == 0) return -1;
            long sum = 0;
            for (int i = 0; i < sampleCount; i++) {
                sum += samples[i];
            }
            return (int) Math.round(sum / (double) sampleCount);
        }
    }

    /**
     * The round trip every automation times itself by: the MEDIAN of the last {@link #WINDOW} pongs. One late pong (a GC
     * pause, a server hiccup) leaves a median where it was, where it would drag a mean up and shift a click by a tick. A
     * real change of ping is followed within three pongs.
     *
     * <p>Before the first pong of a connection it is the tab-list latency, never below 0.
     */
    public static int automationMs() {
        synchronized (samples) {
            if (sampleCount > 0) {
                long[] sorted = java.util.Arrays.copyOf(samples, sampleCount);
                java.util.Arrays.sort(sorted);
                int mid = sampleCount / 2;
                long median = sampleCount % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid] + 1) / 2;
                return (int) median;
            }
        }
        return Math.max(0, tabListMs());
    }

    /**
     * {@link #automationMs} with every server stall taken out of each sample: the time the server spent frozen while a
     * request was out ({@link PerTickServerClock}). A countdown that already leaves the stall out (Blood Camp's) must not
     * ALSO lead by it. With the server keeping time this is exactly {@link #automationMs}.
     */
    public static int automationMsLagFree() {
        synchronized (samples) {
            if (sampleCount > 0) {
                long[] sorted = java.util.Arrays.copyOf(cleanSamples, sampleCount);
                java.util.Arrays.sort(sorted);
                int mid = sampleCount / 2;
                long median = sampleCount % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid] + 1) / 2;
                return (int) median;
            }
        }
        return Math.max(0, tabListMs());
    }

    /** Whether {@link #automationMs} is a measurement rather than the tab-list fallback. */
    public static boolean hasMeasurement() {
        synchronized (samples) {
            return sampleCount > 0;
        }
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
