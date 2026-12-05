package com.killer560.hub.partydata;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Party-reported map facts that {@link com.killer560.hub.interop.PartyInteropState} has no slot for: rooms and doors a
 * party mate identified, and each player's secret total (last write wins per key, always from the wire).
 * <p>
 * Not fed into {@link com.killer560.hub.livemap.LiveMapFeature}, which builds its layout only from this client's own
 * scan; filling a room from a mate's report would need a "provisional" entry seam in {@code DungeonLayout#capture()}.
 */
public final class PartyRoomIntel {

    public record KnownRoom(String name, int x, int z, int col, int row, String reporter, long atMs) {
    }

    public record KnownDoor(int x, int z, int col, int row, String type, String reporter, long atMs) {
    }

    private static final int MAX_ENTRIES = 128;

    private static final Object LOCK = new Object();
    /** Keyed by "col,row": a grid cell holds one room, so a later report for it replaces the earlier. */
    private static final Map<String, KnownRoom> ROOMS = new LinkedHashMap<>();
    private static final Map<String, KnownDoor> DOORS = new LinkedHashMap<>();
    /** Per-player secret totals - {@code dg.v1.playerSecrets}. Keyed by the relay-verified sender name. */
    private static final Map<String, Integer> PLAYER_SECRETS = new LinkedHashMap<>();

    private PartyRoomIntel() {
    }

    public static void offerRoom(String name, int x, int z, int col, int row, String reporter) {
        String key = col + "," + row;
        synchronized (LOCK) {
            ROOMS.put(key, new KnownRoom(name, x, z, col, row, reporter, System.currentTimeMillis()));
            trim(ROOMS);
        }
    }

    public static void offerDoor(int x, int z, int col, int row, String type, String reporter) {
        String key = col + "," + row;
        synchronized (LOCK) {
            DOORS.put(key, new KnownDoor(x, z, col, row, type, reporter, System.currentTimeMillis()));
            trim(DOORS);
        }
    }

    public static void offerPlayerSecrets(String player, int secrets) {
        if (player == null || player.isBlank()) return;
        synchronized (LOCK) {
            Integer held = PLAYER_SECRETS.get(player);
            // Monotonic within a run, same rule PartyInteropState uses for its own counters.
            if (held == null || secrets > held) {
                PLAYER_SECRETS.put(player, secrets);
            }
        }
    }

    public static Map<String, KnownRoom> roomSnapshot() {
        synchronized (LOCK) {
            return new LinkedHashMap<>(ROOMS);
        }
    }

    public static Map<String, KnownDoor> doorSnapshot() {
        synchronized (LOCK) {
            return new LinkedHashMap<>(DOORS);
        }
    }

    /** New dungeon run (or left it): everything here is per-run, like {@link com.killer560.hub.interop.PartyInteropState#reset()}. */
    static void reset() {
        synchronized (LOCK) {
            ROOMS.clear();
            DOORS.clear();
            PLAYER_SECRETS.clear();
        }
    }

    private static void trim(Map<String, ?> map) {
        while (map.size() > MAX_ENTRIES) {
            map.remove(map.keySet().iterator().next());
        }
    }
}
