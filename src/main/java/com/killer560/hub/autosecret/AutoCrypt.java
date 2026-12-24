package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.AutoClearFeature;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.secretwaypoints.CryptScanner;
import com.killer560.hub.util.ClientChunks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Auto Crypt's memory of the run: every crypt and prince tomb {@link CryptScanner} has read in a room of the map. Nothing
 * is guessed: a tomb is known only once its room's chunks were on the client, and is dropped the moment a block of it is
 * seen gone or Auto Clear is finished with it. Each room is scanned once a run, at most {@link #SCANS_PER_DECIDE} per
 * Autopilot decision; nothing per tick.
 */
final class AutoCrypt {

    /** One known tomb and the room (map id and candidate key) it stands in. */
    record Site(CryptScanner.Found found, int room, String roomKey) {
        boolean prince() {
            return found.type() == CryptScanner.Type.PRINCE;
        }
    }

    /** The standing tombs of one room. */
    record RoomTombs(int room, String roomKey, int crypts, boolean prince) {
    }

    static final int SCANS_PER_DECIDE = 3;
    /** Trips given to a room without one of its tombs opening before it is left for the run. */
    static final int MAX_TRIES = 2;

    private static final Map<BlockPos, Site> KNOWN = new LinkedHashMap<>();
    private static final Set<Integer> SCANNED = new HashSet<>();
    private static final Map<Integer, Integer> TRIES = new HashMap<>();

    private AutoCrypt() {
    }

    static void reset() {
        KNOWN.clear();
        SCANNED.clear();
        TRIES.clear();
    }

    /** Reads the tombs of rooms not read yet whose chunks the client has, and drops every known tomb that lost a block. */
    static void learn(Level level, DungeonLayout layout, Iterable<RoomStatus.Room> rooms) {
        if (level == null) {
            return;
        }
        int scans = 0;
        for (RoomStatus.Room r : rooms) {
            if (scans >= SCANS_PER_DECIDE) {
                break;
            }
            if (SCANNED.contains(r.room()) || "Unknown".equals(r.name()) || r.isType("TRAP") || r.isType("BLOOD")
                    || r.isType("PUZZLE")) {
                continue;
            }
            int[] tiles = layout.tiles(r.room());
            if (tiles == null || tiles.length == 0 || !loaded(level, tiles)) {
                continue;
            }
            SCANNED.add(r.room());
            scans++;
            String key = Autopilot.keyOf(r);
            for (int tile : tiles) {
                for (CryptScanner.Found f : CryptScanner.scan(level, LiveMapFeature.roomWorldBounds(tile))) {
                    KNOWN.putIfAbsent(f.anchor(), new Site(f, r.room(), key));
                }
            }
        }
        KNOWN.values().removeIf(s -> {
            boolean gone = opened(level, s.found()) || AutoClearFeature.tombTried(s.found().anchor());
            if (gone) {
                TRIES.remove(s.room());   // the trips worked, or were for a tomb that is out now
            }
            return gone;
        });
    }

    private static boolean loaded(Level level, int[] tiles) {
        for (int tile : tiles) {
            int[] b = LiveMapFeature.roomWorldBounds(tile);
            if (b == null || !ClientChunks.allLoaded(level, b[0], b[1], b[2], b[3])) {
                return false;
            }
        }
        return true;
    }

    /** A block of the tomb is seen gone. Chunks the client does not have say nothing. */
    private static boolean opened(Level level, CryptScanner.Found f) {
        if (!ClientChunks.allLoaded(level, f.minX(), f.minZ(), f.maxX(), f.maxZ())) {
            return false;
        }
        for (BlockPos p : f.blocks()) {
            if (!CryptScanner.stillThere(level, f.type(), p)) {
                return true;
            }
        }
        return false;
    }

    /** The rooms with a tomb still standing and trips left, in the order found. */
    static Map<Integer, RoomTombs> rooms() {
        Map<Integer, RoomTombs> out = new LinkedHashMap<>();
        for (Site s : KNOWN.values()) {
            if (TRIES.getOrDefault(s.room(), 0) < MAX_TRIES) {
                out.merge(s.room(), new RoomTombs(s.room(), s.roomKey(), s.prince() ? 0 : 1, s.prince()),
                        (a, b) -> new RoomTombs(a.room(), a.roomKey(), a.crypts() + b.crypts(), a.prince() || b.prince()));
            }
        }
        return out;
    }

    /** A trip to this room's tombs begins. */
    static void tried(int room) {
        TRIES.merge(room, 1, Integer::sum);
    }

    /** For the testkit: tombs known right now. */
    static int knownCount() {
        return KNOWN.size();
    }
}
