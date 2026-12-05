package com.killer560.hub.mining.chmap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.relay.RelayListener;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;

/**
 * Sends the structures found in this lobby to everyone else running this mod in it, and folds in theirs. Its own share
 * and receive flags live in {@link CrystalHollowsMapConfig} (default ON; share off still receives). Keyed on the lobby,
 * since layouts differ per server: it publishes only while the relay is in a {@code lobby:} room. Sent: a structure name
 * and its box, only in the Crystal Hollows; never his position or inventory.
 */
public final class ChShare {

    private static final Logger LOGGER = ModLog.get("killer560smod-chmap");

    /** Versioned like every other relay key, so an incompatible change ships as v2 rather than breaking v1. */
    private static final String KEY_FIND = "ch.v1.find";

    /** Re-sending everything occasionally is what lets someone who joined later catch up. */
    private static final long RESEND_EVERY_MS = 30_000;

    private static long lastSentAtMs;
    private static int lastSentCount = -1;

    private ChShare() {
    }

    /**
     * Whether the relay should be in a LOBBY room for us now. Read by {@code ModChatFeature}, which decides the room;
     * without it a find would never send (the room mode defaults to Party). Only while in the Crystal Hollows.
     */
    public static boolean wantsLobbyRoom() {
        CrystalHollowsMapConfig cfg = CrystalHollowsMapConfig.getInstance();
        return cfg.isEnabled()
                && (cfg.isShareWaypoints() || cfg.isReceiveWaypoints())
                && "CRYSTAL_HOLLOWS".equals(com.killer560.hub.pathfinding.IslandDetector.graphIsland());
    }

    public static void register() {
        RelayClient.addListener(new Listener());
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                com.killer560.hub.util.FeatureGuard.end("ChShare", client -> {
                    try {
                        tick();
                    } catch (Exception e) {
                        LOGGER.error("Crystal Hollows share tick failed", e);
                    }
                }));
    }

    private static void tick() {
        CrystalHollowsMapConfig cfg = CrystalHollowsMapConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isShareWaypoints()) {
            return;
        }
        if (!RelayClient.isConnected() || !RelayClient.room().startsWith("lobby:")) {
            return;
        }
        var finds = ChDiscovery.all();
        if (finds.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        // On a change, or occasionally so a late joiner catches up. A box that merely grew goes out on the next periodic send.
        boolean changed = finds.size() != lastSentCount;
        if (!changed && now - lastSentAtMs < RESEND_EVERY_MS) {
            return;
        }
        lastSentAtMs = now;
        lastSentCount = finds.size();
        for (ChFind f : finds) {
            // Only what he established himself: relaying someone else's find would turn one guess into consensus.
            // A SCANNED find (cheat-only Structure Scanner) is never sent either.
            if (f.source == ChFind.Source.SHARED || f.source == ChFind.Source.SCANNED) {
                continue;
            }
            RelayClient.sendData(KEY_FIND, encode(f));
        }
    }

    private static JsonObject encode(ChFind f) {
        JsonObject o = new JsonObject();
        o.addProperty("s", f.structure.name());
        o.addProperty("src", f.source.name());
        o.addProperty("x0", Math.round(f.minX));
        o.addProperty("y0", Math.round(f.minY));
        o.addProperty("z0", Math.round(f.minZ));
        o.addProperty("x1", Math.round(f.maxX));
        o.addProperty("y1", Math.round(f.maxY));
        o.addProperty("z1", Math.round(f.maxZ));
        return o;
    }

    /** Validates hard before anything reaches the map - the sender is another client and may be anything. */
    private static final class Listener implements RelayListener {
        @Override
        public void onData(String from, String key, JsonElement value) {
            if (!KEY_FIND.equals(key) || value == null || !value.isJsonObject()) {
                return;
            }
            CrystalHollowsMapConfig cfg = CrystalHollowsMapConfig.getInstance();
            if (!cfg.isEnabled() || !cfg.isReceiveWaypoints()) {
                return;
            }
            try {
                JsonObject o = value.getAsJsonObject();
                ChStructure structure = ChStructure.byName(readString(o, "s"));
                if (structure == null) {
                    return;
                }
                double x0 = readCoord(o, "x0");
                double y0 = readCoord(o, "y0");
                double z0 = readCoord(o, "z0");
                double x1 = readCoord(o, "x1");
                double y1 = readCoord(o, "y1");
                double z1 = readCoord(o, "z1");
                if (Double.isNaN(x0) || Double.isNaN(y0) || Double.isNaN(z0)
                        || Double.isNaN(x1) || Double.isNaN(y1) || Double.isNaN(z1)) {
                    return;
                }
                ChFind f = new ChFind(structure, ChFind.Source.SHARED, x0, y0, z0);
                f.include(x1, y1, z1);
                f.fromUuid = from == null ? "" : from;
                ChDiscovery.addShared(f);
            } catch (RuntimeException e) {
                // A malformed packet is the sender's problem, not a reason to take anything down.
                LOGGER.warn("[CHMap] ignored a malformed shared find from {}", from);
            }
        }
    }

    private static String readString(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    /** One coordinate, or NaN when not a number within the Crystal Hollows' 621x157x621 extent: another client's data is not trusted. */
    private static double readCoord(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            return Double.NaN;
        }
        double v = e.getAsDouble();
        if (!Double.isFinite(v) || v < -1000 || v > 1500) {
            return Double.NaN;
        }
        return v;
    }
}
