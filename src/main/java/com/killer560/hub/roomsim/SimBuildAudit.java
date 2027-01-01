package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ModLog;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the floor back out of the world and checks each room really is the room it was meant to be. Every other build
 * check compares the build's own inputs; this one samples the blocks actually written inside each room's footprint
 * against the capture that should be there.
 *
 * <p>Only the inside of the wall ring is sampled. A healthy room scores near 100% (chests, markers and barriers are
 * written after the paste) and a different room's capture about 55%, so 70 sits between them.
 */
public final class SimBuildAudit {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** Below this share of sampled blocks matching, the room is reported (under the noise floor, see the class doc). */
    private static final double REPORT_BELOW = 0.70;

    /** Roughly how many positions to look at per room. */
    private static final int SAMPLES_PER_ROOM = 3000;

    /** A room as it was pasted. */
    private record Pasted(RoomLibrary.Room room, int gridX, int gridZ, int rotation) {
    }

    private static final List<Pasted> PASTED = new ArrayList<>();

    /** The last floor's scores, as {@code "Room=87"} per room, newest build only (for gametests). */
    private static final List<String> LAST_SCORES = new ArrayList<>();
    private static int lastBelowThreshold = -1;

    private SimBuildAudit() {
    }

    /** Forgets the last floor. Called where the build clears its other per-map state. */
    public static synchronized void clear() {
        PASTED.clear();
        LAST_SCORES.clear();
        lastBelowThreshold = -1;
    }

    /** Rooms in the last audited floor that scored under the threshold, or -1 if no floor has been audited. */
    public static synchronized int lastBelowThreshold() { return lastBelowThreshold; }

    /** Every room of the last audited floor and its score, as {@code "Name=87"}. */
    public static synchronized List<String> lastScores() { return List.copyOf(LAST_SCORES); }

    /** Records a placement as it is queued, so the audit can look it up once the paste has finished. */
    public static synchronized void record(RoomLibrary.Room room, int gridX, int gridZ, int rotation) {
        PASTED.add(new Pasted(room, gridX, gridZ, rotation));
    }

    /** Checks every room of the floor just built. Server thread, after the last paste. */
    public static void verify(ServerLevel level) {
        List<Pasted> rooms;
        synchronized (SimBuildAudit.class) {
            rooms = new ArrayList<>(PASTED);
        }
        if (rooms.isEmpty()) return;
        int worst = 100;
        String worstName = null;
        int reported = 0;
        List<String> scores = new ArrayList<>(rooms.size());
        for (Pasted p : rooms) {
            double share = matchShare(level, p, null);
            if (share < 0) {
                continue;   // nothing comparable
            }
            int percent = (int) Math.round(share * 100);
            scores.add(p.room().name + "=" + percent);
            if (percent < worst) {
                worst = percent;
                worstName = p.room().name;
            }
            if (share < REPORT_BELOW) {
                reported++;
                LOGGER.warn("Sim build: the blocks at \"{}\" (cell {},{}, pasted at {}) match its capture only "
                        + "{}% of the time. That is far below what carving doorways and adding secrets can "
                        + "account for, so what is standing there is not that room as captured - a different "
                        + "capture, a different quarter turn, or a paste that did not finish. Most missed: {}",
                        p.room().name, p.gridX(), p.gridZ(), p.rotation(), percent, misses(level, p));
            }
        }
        synchronized (SimBuildAudit.class) {
            LAST_SCORES.clear();
            LAST_SCORES.addAll(scores);
            lastBelowThreshold = reported;
        }
        if (reported == 0) {
            LOGGER.info("Sim build: all {} room(s) match their captures (worst: {} at {}%)",
                    rooms.size(), worstName, worst);
        } else {
            LOGGER.warn("Sim build: {} of {} room(s) do not match their captures", reported, rooms.size());
        }
    }

    /** The share of sampled positions in this room holding the block the capture says, or -1 when nothing was comparable. */
    private static double matchShare(ServerLevel level, Pasted p, java.util.Map<String, Integer> misses) {
        RoomLibrary.Room room = p.room();
        BlockPos origin = DungeonLayout.cellCenter(p.gridZ() * DungeonLayout.GRID + p.gridX());
        int worldX0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
        int worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;

        // The captured band's top is air in every room and would agree with a wrong room: sample the occupied part.
        int minY = room.contentMinY();
        int maxY = room.contentMaxY();
        if (maxY < minY) return -1;
        // The margin ring is the seam the build walls up on purpose (sealOuterEdges): leave it out.
        int lo = room.margin;
        int hiX = room.sizeX - 1 - room.margin;
        int hiZ = room.sizeZ - 1 - room.margin;
        long layer = (long) (hiX - lo + 1) * (hiZ - lo + 1);
        if (layer <= 0) return -1;
        // Coprime with the layer, or the samples alias onto a few columns (a 33-wide room read mostly its edge row).
        long stride = Math.max(1, layer * (maxY - minY + 1) / SAMPLES_PER_ROOM);
        while (gcd(stride, layer) != 1) {
            stride++;
        }

        int[] notch = RoomLShape.missingTile(room);
        int pitch = RoomLibrary.TILE + 1;
        int checked = 0;
        int matched = 0;
        long index = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int x = lo; x <= hiX; x++) {
                for (int z = lo; z <= hiZ; z++, index++) {
                    if (index % stride != 0) continue;
                    if (!room.seenColumn[z * room.sizeX + x]) {
                        continue;   // never captured: the world holds the red marker
                    }
                    if (notch != null && (x - lo) / pitch == notch[0] && (z - lo) / pitch == notch[1]) {
                        continue;   // an L's empty quarter is not pasted
                    }
                    short paletteIdx = room.at(x, y, z);
                    if (paletteIdx < 0 || paletteIdx >= room.palette.size()) continue;
                    int[] local = RoomPlacer.rotateLocal(x, z, room.sizeX, room.sizeZ, p.rotation());
                    BlockState state = level.getBlockState(new BlockPos(
                            worldX0 + local[0], SimAltitude.toWorld(y), worldZ0 + local[1]));
                    checked++;
                    // The BLOCK, not the state: the paste turns facings with the room.
                    String want = room.palette.get(paletteIdx);
                    int bracket = want.indexOf('[');
                    if (bracket >= 0) {
                        want = want.substring(0, bracket);   // strip the state
                    }
                    String got = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (want.equals(got) || sameAir(want, got)) {
                        matched++;
                    } else if (misses != null) {
                        misses.merge(want + "->" + got, 1, Integer::sum);
                    }
                }
            }
        }
        return checked == 0 ? -1 : (double) matched / checked;
    }

    /** A failing room's most common wrong blocks, for the warning. */
    private static String misses(ServerLevel level, Pasted p) {
        java.util.Map<String, Integer> misses = new java.util.HashMap<>();
        matchShare(level, p, misses);
        return misses.entrySet().stream().sorted(java.util.Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(5).map(e -> e.getKey() + " x" + e.getValue()).toList().toString();
    }

    private static long gcd(long a, long b) { return b == 0 ? a : gcd(b, a % b); }

    /** Air is air. A capture holds void_air where the world holds air and neither is a fault. */
    private static boolean sameAir(String want, String got) { return want.endsWith("air") && got.endsWith("air"); }
}
