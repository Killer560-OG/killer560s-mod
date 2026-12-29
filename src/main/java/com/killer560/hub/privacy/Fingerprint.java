package com.killer560.hub.privacy;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.PingTracker;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.locale.Language;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundDebugSubscriptionRequestPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Util;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Fingerprint Scramble: while on, what the client tells a server about itself reads as a fresh vanilla en_us client with
 * default options, or varies at random per session where vanilla varies anyway. Threat model:
 * killer560s-mod-logs/fingerprint-scramble-1208-threat-model.md. Every serverbound packet passes {@link #rewrite}
 * (Connection.sendPacket); sign and anvil readback pass {@link #readback}; the mouse look goes through {@link LookDither}.
 */
public final class Fingerprint {

    private static final Logger LOGGER = ModLog.get("killer560smod-privacy");
    public static final IslandConfig CFG = IslandConfig.of("privacy", "fingerprint");
    private static final int BIT = FeatureBits.register("Fingerprint Scramble", CFG::isEnabledRaw);

    /** What a fresh vanilla client sends: en_us, 12 chunks, full chat with colors, every skin layer, right hand. */
    static final ClientInformation VANILLA_INFO = new ClientInformation("en_us", 12, ChatVisiblity.FULL, true, 0x7F,
            HumanoidArm.RIGHT, false, true, ParticleStatus.ALL);
    private static final String OWN_NAMESPACE = "killer560smod";
    /** True for a friend's sim co-op host, which must hear this client's channel list to send to it (set by the sim). */
    public static volatile Predicate<ClientPacketListener> modHost = l -> false;

    /** A packet re-sent by this class itself (a held pack status, a rewrite) passes {@link #rewrite} untouched. */
    private static final ThreadLocal<Boolean> PASS = new ThreadLocal<>();
    /** Pack id -> {push nanos, last release nanos, tier floors in ms}; cleared with each connection, at most 16. */
    private static final Map<UUID, long[]> PACKS = new ConcurrentHashMap<>();

    private static int session;
    private static float chunkBase;
    private static float chunkRate;
    private static volatile CompletableFuture<Language> vanillaLang;
    /** The thread inside {@link #readback} and the language it reads with; every other thread keeps the player's. */
    private static volatile Thread readbackThread;
    private static Language readbackLang;
    /** Counters the testkit reads: brand, payload dropped, info, chunk rate, debug/ping dropped, pack held, readback, query. */
    private static final int[] STATS = new int[8];

    private Fingerprint() {
    }

    public static boolean active() {
        return FeatureBits.on(BIT);
    }

    /** The packet to send instead of {@code p}: the same one, a scrubbed copy, or null to send nothing. */
    public static Packet<?> rewrite(Connection conn, Packet<?> p) {
        if (PASS.get() != null || conn.isMemoryConnection()) {
            return p;
        }
        PacketListener listener = conn.getPacketListener();
        if (listener != null && listener.protocol() == ConnectionProtocol.STATUS) {
            // Server list ping: it must go out, but vanilla's value is the time since the PC booted. No new session.
            return p instanceof ServerboundPingRequestPacket
                    ? new ServerboundPingRequestPacket(ThreadLocalRandom.current().nextLong(1L << 40)) : p;
        }
        newSession(conn);
        if (p instanceof ServerboundCustomPayloadPacket c) {
            if (c.payload() instanceof BrandPayload b) {
                if (b.brand().equals("vanilla")) {
                    return p;
                }
                STATS[0]++;
                return new ServerboundCustomPayloadPacket(new BrandPayload("vanilla"));
            }
            var id = c.payload().type().id();
            if (OWN_NAMESPACE.equals(id.getNamespace()) || id.getNamespace().equals("minecraft")
                    && id.getPath().endsWith("register")
                    && conn.getPacketListener() instanceof ClientPacketListener l && modHost.test(l)) {
                return p;
            }
            STATS[1]++;
            return null;
        }
        if (p instanceof ServerboundClientInformationPacket i) {
            if (i.information().equals(VANILLA_INFO)) {
                return p;
            }
            STATS[2]++;
            return new ServerboundClientInformationPacket(VANILLA_INFO);
        }
        if (p instanceof ServerboundChunkBatchReceivedPacket) {
            STATS[3]++;
            // vanilla's rate is a moving average of measured batches: drift like one, around this session's base
            float r = chunkRate * (float) (1 + ThreadLocalRandom.current().nextGaussian() * 0.06);
            chunkRate = Math.clamp(r, chunkBase * 0.7f, chunkBase * 1.3f);
            return new ServerboundChunkBatchReceivedPacket(chunkRate);
        }
        if (p instanceof ServerboundDebugSubscriptionRequestPacket || p instanceof ServerboundPingRequestPacket && !PingTracker.isOwn(p)) {
            STATS[4]++;
            return null;
        }
        if (p instanceof ServerboundCustomQueryAnswerPacket q && q.payload() != null) {
            STATS[7]++;
            return new ServerboundCustomQueryAnswerPacket(q.transactionId(), null);
        }
        if (p instanceof ServerboundResourcePackPacket r) {
            return holdPackStatus(conn, r);
        }
        return p;
    }

    /** Runs {@code send} with {@link #rewrite} passing every packet it sends untouched. */
    public static void pass(Runnable send) {
        PASS.set(Boolean.TRUE);
        try {
            send.run();
        } finally {
            PASS.remove();
        }
    }

    private static void newSession(Connection conn) {
        int id = System.identityHashCode(conn);
        if (id == session) {
            return;
        }
        session = id;
        PACKS.clear();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        chunkBase = 12f + rnd.nextFloat() * 36f;
        chunkRate = chunkBase;
        LookDither.newSession();
        vanillaLanguage();
    }

    // ---- resource pack status timing ----

    /** A server pushed pack {@code id}: its answers are held to this pack's random floors from now. */
    public static void notePackPush(UUID id) {
        if (!active()) {
            return;
        }
        if (PACKS.size() >= 16) {
            PACKS.clear();
        }
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        PACKS.putIfAbsent(id, new long[]{System.nanoTime(), 0L,
                1000 + rnd.nextInt(600), 3000 + rnd.nextInt(1500), 6000 + rnd.nextInt(2000)});
    }

    private static Packet<?> holdPackStatus(Connection conn, ServerboundResourcePackPacket r) {
        long[] e = PACKS.get(r.id());
        if (e == null) {
            return r;
        }
        int tier = switch (r.action()) {
            case ACCEPTED, DECLINED, INVALID_URL -> 2;
            case DOWNLOADED -> 3;
            default -> 4;
        };
        long now = System.nanoTime();
        long due = Math.max(e[0] + e[tier] * 1_000_000L, e[1] + 50_000_000L);
        e[1] = Math.max(due, now);
        if (due <= now) {
            return r;
        }
        STATS[5]++;
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture.delayedExecutor((due - now) / 1_000_000L, TimeUnit.MILLISECONDS, mc).execute(() -> {
            if (conn.isConnected()) {
                pass(() -> conn.send(r));
            }
        });
        return null;
    }

    // ---- sign and anvil readback ----

    /**
     * What a vanilla en_us client with default key bindings would send back for {@code c}: no resource pack, mod or
     * language translation and no rebound key ({@link #keyText} answers every keybind meanwhile). Render thread.
     */
    public static String readback(Component c) {
        if (!active()) {
            return c.getString();
        }
        STATS[6]++;
        readbackLang = vanillaLanguage().join();
        readbackThread = Thread.currentThread();
        try {
            return c.getString();
        } finally {
            readbackThread = null;
        }
    }

    /** True on the thread inside {@link #readback} while it resolves a line. */
    public static boolean readingBack() {
        Thread t = readbackThread;
        return t != null && t == Thread.currentThread();
    }

    /** What {@code Language.getInstance()} answers on the readback thread meanwhile (FingerprintLanguageMixin); null elsewhere. */
    public static Language readbackLanguage() {
        return readingBack() ? readbackLang : null;
    }

    /** Vanilla's text for binding {@code m} left at its default on a US layout; a binding vanilla lacks reads raw. */
    public static String keyText(KeyMapping m) {
        Language lang = Language.getInstance();
        if (!lang.has(m.getName())) {
            return m.getName();
        }
        InputConstants.Key key = m.getDefaultKey();
        String id = key.getName();
        String tail = id.substring(id.lastIndexOf('.') + 1);
        if (key.getType() == InputConstants.Type.MOUSE) {
            return key.getDisplayName().getString();
        }
        // never the system key name: on a non-US layout it names that layout's keys
        return tail.codePointCount(0, tail.length()) == 1 ? tail.toUpperCase(Locale.ROOT) : lang.getOrDefault(id);
    }

    /** Vanilla's own en_us, read once off the render thread from the game's built-in pack only. */
    private static CompletableFuture<Language> vanillaLanguage() {
        CompletableFuture<Language> f = vanillaLang;
        if (f == null) {
            synchronized (Fingerprint.class) {
                if (vanillaLang == null) {
                    vanillaLang = CompletableFuture.supplyAsync(Fingerprint::loadVanilla, Util.backgroundExecutor());
                }
                f = vanillaLang;
            }
        }
        return f;
    }

    private static Language loadVanilla() {
        try {
            return ClientLanguage.loadFrom(McCompat.vanillaResources(Minecraft.getInstance()), List.of("en_us"), false);
        } catch (RuntimeException e) {
            LOGGER.error("[Fingerprint] vanilla language could not be read; readback uses the game's default", e);
            return Language.getInstance();
        }
    }

    // ---- test hooks ----

    /** Test hook: switch on or off without saving. */
    public static void setForTest(boolean on) {
        CFG.set("enabled", on);
    }

    /** Test hook: the counters (brand, payload, info, chunk, debug, pack, readback, query). */
    public static int[] stats() {
        return STATS.clone();
    }
}
