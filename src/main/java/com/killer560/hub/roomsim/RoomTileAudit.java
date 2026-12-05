package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModLog;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Catches a capture that holds another room's blocks, or none at all. A live map that lays rooms out in a line
 * merges neighbors into one "room", so a multi-tile capture box can read a neighbor's tile or the gap between rooms;
 * this checks the capture's position, which {@code resolveFootprint}'s size clamp cannot.
 *
 * <p>Tiles are compared over y {@value #BAND_MIN}..{@value #BAND_MAX}, the one floor-to-roof band all captures
 * share (a room's own band hides most duplicates), at every rotation. When two rooms share a tile the one with MORE
 * tiles is the corrupt one (a one-tile box cannot span a run); at equal size both are flagged. A flagged room is
 * not deleted, only made unusable.
 */
public final class RoomTileAudit {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** The band every real room's floor and roof sit in, and the only band all captures share. */
    private static final int BAND_MIN = 66;
    private static final int BAND_MAX = 99;

    private RoomTileAudit() {
    }

    /** Flags every corrupt capture in {@code rooms}, in place; called from {@link RoomLibrary#load} on its local map, off the render thread. Returns how many were flagged. */
    public static int run(Map<String, RoomLibrary.Room> rooms) {
        long startedAt = System.currentTimeMillis();
        // Digest -> every (room, tile) holding those blocks: one read per capture instead of a pairwise comparison.
        Map<Long, List<String>> byTile = new HashMap<>();
        Map<String, List<String>> reasons = new LinkedHashMap<>();
        int skipped = 0;

        for (RoomLibrary.Room room : rooms.values()) {
            if (!room.currentFormat()) {
                continue;   // a room at an old footprint is already refused; tiling it would be meaningless
            }
            int tilesX = tiles(room.sizeX);
            int tilesZ = tiles(room.sizeZ);
            if (room.minY > BAND_MIN || room.maxY < BAND_MAX) {
                skipped++;
                continue;   // cannot be compared with the others; saying nothing beats guessing
            }
            // An L is a 2x2 box with one quarter missing, so one empty tile is its real shape. If the database
            // is not loaded, a 2x2 box with a single empty tile is read as an L.
            boolean lShaped = false;
            if (tilesX == 2 && tilesZ == 2) {
                com.killer560.hub.roomdatabase.RoomEntry entry =
                        com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(room.name);
                lShaped = entry == null || entry.shape == null || "L".equalsIgnoreCase(entry.shape.trim());
            }
            int emptyAllowed = lShaped ? 1 : 0;
            for (int tx = 0; tx < tilesX; tx++) {
                for (int tz = 0; tz < tilesZ; tz++) {
                    long[] digest = new long[4];
                    boolean anySolid = hashTile(room, tx, tz, digest);
                    String where = room.name + " tile(" + tx + "," + tz + ")";
                    if (!anySolid && emptyAllowed > 0) {
                        emptyAllowed--;
                        continue;
                    }
                    if (!anySolid) {
                        // Recorded air: the box ran off the room's end. Kept out of the duplicate index, since empty tiles all match.
                        reasons.computeIfAbsent(room.name, k -> new ArrayList<>())
                                .add("tile(" + tx + "," + tz + ") is nothing but air");
                        continue;
                    }
                    long key = Math.min(Math.min(digest[0], digest[1]), Math.min(digest[2], digest[3]));
                    byTile.computeIfAbsent(key, k -> new ArrayList<>()).add(where);
                }
            }
        }

        for (List<String> holders : byTile.values()) {
            if (holders.size() < 2) continue;
            TreeSet<String> names = new TreeSet<>();
            for (String h : holders) {
                names.add(h.substring(0, h.indexOf(" tile(")));
            }
            if (names.size() < 2) {
                continue;   // one room whose own two tiles are identical - unusual but not another room's
            }
            int biggest = 0;
            for (String name : names) {
                RoomLibrary.Room r = rooms.get(name);
                if (r != null) {
                    biggest = Math.max(biggest, tiles(r.sizeX) * tiles(r.sizeZ));
                }
            }
            for (String name : names) {
                RoomLibrary.Room r = rooms.get(name);
                if (r == null || tiles(r.sizeX) * tiles(r.sizeZ) < biggest) {
                    continue;   // the smaller room is the one that was read; it is the victim, not the fault
                }
                TreeSet<String> others = new TreeSet<>(names);
                others.remove(name);
                reasons.computeIfAbsent(name, k -> new ArrayList<>())
                        .add("a tile of it is block-for-block " + String.join(" and ", others));
            }
        }

        for (Map.Entry<String, List<String>> e : reasons.entrySet()) {
            RoomLibrary.Room room = rooms.get(e.getKey());
            if (room != null) {
                room.corruptReason = String.join("; ", e.getValue());
            }
        }
        if (!reasons.isEmpty()) {
            StringBuilder detail = new StringBuilder();
            for (Map.Entry<String, List<String>> e : reasons.entrySet()) {
                if (detail.length() > 0) {
                    detail.append(" | ");
                }
                detail.append(e.getKey()).append(": ").append(String.join("; ", e.getValue()));
            }
            LOGGER.warn("Room library: {} capture(s) hold blocks that are not theirs and will not be placed "
                    + "until they are walked again - {}", reasons.size(), detail);
        }
        LOGGER.info("Room library: tile audit checked {} capture(s) in {} ms ({} could not be compared, "
                + "their captured band does not cover y {}..{})",
                rooms.size(), System.currentTimeMillis() - startedAt, skipped, BAND_MIN, BAND_MAX);
        return reasons.size();
    }

    /** Hashes one tile at all four rotations (two captures of one tile can have been taken turned differently); returns whether it holds anything but air. */
    private static boolean hashTile(RoomLibrary.Room room, int tx, int tz, long[] out) {
        final int size = RoomLibrary.TILE;
        int x0 = room.margin + tx * (size + 1);
        int z0 = room.margin + tz * (size + 1);
        long[] h = new long[4];
        boolean solid = false;
        for (int y = BAND_MIN; y <= BAND_MAX; y++) {
            for (int a = 0; a < size; a++) {
                for (int b = 0; b < size; b++) {
                    // One read, four placements. The hashes are SUMMED, not chained: addition is commutative, so a
                    // turned copy of the tile reaches the same number whatever order this loop walks it in.
                    short id = room.at(x0 + a, y, z0 + b);
                    int token;
                    if (id < 0 || id >= room.palette.size()) {
                        token = 0;
                    } else {
                        String block = room.palette.get(id);
                        token = block.hashCode();
                        if (!block.endsWith("air")) {
                            solid = true;
                        }
                    }
                    int last = size - 1;
                    h[0] += mix(token, a, b, y);
                    h[1] += mix(token, b, last - a, y);
                    h[2] += mix(token, last - a, last - b, y);
                    h[3] += mix(token, last - b, a, y);
                }
            }
        }
        System.arraycopy(h, 0, out, 0, 4);
        return solid;
    }

    /** One cell's contribution, stirred enough that summing them is not a checksum. */
    private static long mix(int token, int a, int b, int y) {
        long v = (long) token * 0x9E3779B97F4A7C15L
                ^ ((((long) a * 31 + b) * 1021 + y) * 0xC2B2AE3D27D4EB4FL);
        v ^= v >>> 33;
        v *= 0xFF51AFD7ED558CCDL;
        v ^= v >>> 33;
        return v;
    }

    /** Tiles across, from a captured size - 33 is one tile, 65 two, 129 four. */
    private static int tiles(int size) { return Math.max(1, (size - 1) / (RoomLibrary.TILE + 1)); }
}
