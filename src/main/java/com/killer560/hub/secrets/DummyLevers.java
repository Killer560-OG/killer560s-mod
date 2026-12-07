package com.killer560.hub.secrets;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Levers that are not secrets and open nothing: the one list every lever reader (Secret Aura, Waypoints, Triggerbot, Sound, Auto Routes) asks.
 * <p>
 * Positions are room-relative in the room database's frame (capture = database + 1 in x and z), resolved through each identified room's corner and rotation with
 * {@link RoomDatabase#toRealCoord} plus the sim's floor shift. Red Blue: the two wall levers beside the nook's chest are dummies, the floor lever outside the cage is real.
 */
public final class DummyLevers {

    /** The sim's placed rooms (roomsim's SimRoomIndex, set by legacy): a version that changes with them, and each room. */
    public static java.util.function.IntSupplier simVersion = () -> 0;
    public static java.util.function.Consumer<SimRoomSink> simRooms = sink -> { };

    public interface SimRoomSink {
        void add(String name, int clayX, int clayZ, int rotation);
    }

    /** Room name -> database-relative positions of its dummy levers. */
    private static final Map<String, List<BlockPos>> BY_ROOM = Map.of(
            "Red Blue", List.of(new BlockPos(56, 70, 5), new BlockPos(59, 70, 5)),
            // Pressure Plates: only the lever by the item and the one on an oak log are real; sixteen wall levers on eight cauldrons at y 97 are dummies
            // (capture x 17,18,25,26,38,39,46,47, levers at z 15 and 17).
            "Pressure Plates", pressurePlatesCauldrons(),
            // Mines: only the lower (floor) lever is real; the upper one is a wall lever on red wool at capture 15,81,5.
            "Mines", List.of(new BlockPos(14, 81, 4)));

    /** Pressure Plates' sixteen cauldron levers, database frame. */
    private static List<BlockPos> pressurePlatesCauldrons() {
        List<BlockPos> out = new java.util.ArrayList<>();
        for (int captureX : new int[]{17, 18, 25, 26, 38, 39, 46, 47}) {
            out.add(new BlockPos(captureX - 1, 97, 14));
            out.add(new BlockPos(captureX - 1, 97, 16));
        }
        return List.copyOf(out);
    }

    /** Hypixel's rooms are re-identified while he explores; their list is re-read at most this often. */
    private static final long LIVE_REFRESH_MS = 250;

    private record Snapshot(Set<Long> world, boolean sim, int simVersion, int shift, int generation, long atMs) {
    }

    private static volatile Snapshot snapshot = new Snapshot(Set.of(), false, -1, 0, -1, 0);

    private DummyLevers() {
    }

    /** The database-relative dummy levers of a room, empty when it has none. */
    public static List<BlockPos> relativeFor(String roomName) {
        return roomName == null ? List.of() : BY_ROOM.getOrDefault(roomName, List.of());
    }

    /**
     * Whether a world block is one of a dummy lever's positions in a room that is placed (sim) or identified with its
     * rotation (Hypixel). Client thread on Hypixel; any thread in the sim.
     */
    public static boolean isDummy(BlockPos pos) { return pos != null && current().world().contains(pos.asLong()); }

    /** Every dummy lever's world position, for tests and the log. */
    public static List<BlockPos> worldPositions() {
        List<BlockPos> out = new java.util.ArrayList<>();
        for (long l : current().world()) {
            out.add(BlockPos.of(l));
        }
        out.sort(java.util.Comparator.comparingLong(BlockPos::asLong));
        return out;
    }

    private static Snapshot current() {
        boolean sim = com.killer560.hub.secrets.DungeonState.simActive();
        int shift = DungeonLayout.simYOffset();
        Snapshot s = snapshot;
        if (sim) {
            int version = simVersion.getAsInt();
            if (s.sim() && s.simVersion() == version && s.shift() == shift) return s;
            Set<Long> world = new HashSet<>();
            simRooms.accept((name, clayX, clayZ, rotation) -> add(world, name, clayX, clayZ, rotation, shift));
            s = new Snapshot(Set.copyOf(world), true, version, shift, -1, 0);
            snapshot = s;
            return s;
        }
        long now = System.currentTimeMillis();
        int generation = DungeonModel.resetGeneration();
        if (!s.sim() && s.generation() == generation && now - s.atMs() < LIVE_REFRESH_MS) return s;
        s = new Snapshot(fromLiveMap(0), false, -1, 0, generation, now);
        snapshot = s;
        return s;
    }

    /** The dummies of every room the live map has identified with its rotation (Hypixel's source). Client thread. */
    private static Set<Long> fromLiveMap(int shift) {
        Set<Long> world = new HashSet<>();
        for (int[] room : DungeonModel.identifiedRoomsWithRotation()) {
            RoomEntry entry = DungeonModel.roomEntryAt(room[0]);
            if (entry != null) {
                add(world, entry.name, room[1], room[2], room[3], shift);
            }
        }
        return Set.copyOf(world);
    }

    /**
     * What the Hypixel path ({@link LiveMapFeature}'s identified rooms) resolves, whatever world this is - for tests,
     * which compare it with the sim's own answer where the live map knows the sim's rooms. Client thread.
     */
    public static List<BlockPos> liveMapPositions() {
        List<BlockPos> out = new java.util.ArrayList<>();
        for (long l : fromLiveMap(DungeonLayout.simYOffset())) {
            out.add(BlockPos.of(l));
        }
        out.sort(java.util.Comparator.comparingLong(BlockPos::asLong));
        return out;
    }

    private static void add(Set<Long> world, String name, int clayX, int clayZ, int rotation, int shift) {
        for (BlockPos rel : relativeFor(name)) {
            RoomEntry.Pos p = new RoomEntry.Pos();
            p.x = rel.getX();
            p.y = rel.getY();
            p.z = rel.getZ();
            world.add(RoomDatabase.toRealCoord(p, clayX, clayZ, rotation).above(shift).asLong());
        }
    }
}
