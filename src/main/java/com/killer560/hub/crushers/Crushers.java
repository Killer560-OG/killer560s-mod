package com.killer560.hub.crushers;

import java.util.List;

/**
 * Rooms whose blocks move on a cycle, measured from recordings, in room-database relative coordinates. A mover is a
 * piston of {@code n} slices along x or z: slice i (0 = the wall end) is solid while {@code i*step <= t % period <
 * (2n-1-i)*step}, t counting server ticks from the room's own start. All movers of a room share that start, and it is
 * different every run, so live code learns it from the blocks ({@link CrusherField}).
 */
public final class Crushers {

    /** Inclusive relative box, the slide axis (x when {@code alongX}), which end is the wall, and the timing. */
    public record Mover(String room, int x0, int y0, int z0, int x1, int y1, int z1, boolean alongX, boolean fromHigh,
                        int step, int period, boolean andesite) {
        public int slices() {
            return (alongX ? x1 - x0 : z1 - z0) + 1;
        }

        /** The relative coordinate of slice i along the slide axis. */
        public int sliceAt(int i) {
            int lo = alongX ? x0 : z0;
            int hi = alongX ? x1 : z1;
            return fromHigh ? hi - i : lo + i;
        }

        public boolean solid(int i, long t) {
            long p = Math.floorMod(t, (long) period);
            return p >= (long) i * step && p < (long) (2 * slices() - 1 - i) * step;
        }
    }

    private static final boolean X = true;
    private static final boolean Z = false;
    private static final boolean LOW = false;
    private static final boolean HIGH = true;

    public static final List<Mover> ALL = List.of(
            g("Bridges", 25, 52, 11, 29, 56, 19, Z, LOW, 3, 69),
            g("Bridges", 32, 52, 11, 36, 56, 19, Z, HIGH, 3, 69),
            g("Bridges", 39, 52, 11, 43, 56, 19, Z, LOW, 2, 46),
            g("Bridges", 46, 52, 11, 50, 56, 19, Z, HIGH, 2, 46),
            g("Bridges", 50, 81, 22, 59, 86, 26, X, HIGH, 6, 150),
            g("New Trap", 11, 69, 10, 21, 76, 12, X, HIGH, 5, 135),
            g("New Trap", 11, 69, 15, 21, 76, 17, X, HIGH, 5, 135),
            g("New Trap", 11, 69, 20, 21, 76, 22, X, HIGH, 5, 135),
            g("New Trap", 11, 81, 5, 14, 86, 22, Z, HIGH, 3, 123),
            g("New Trap", 18, 81, 9, 21, 86, 22, Z, HIGH, 3, 99),
            g("Old Trap", 2, 81, 11, 14, 84, 15, X, LOW, 5, 155),
            g("Old Trap", 15, 81, 11, 27, 84, 15, X, HIGH, 5, 155),
            g("Lava Ravine", 2, 88, 5, 24, 94, 11, X, LOW, 2, 102),
            g("Dino Site", 25, 82, 29, 27, 86, 33, X, HIGH, 7, 42),
            g("Buttons", 3, 80, 14, 5, 89, 18, X, LOW, 7, 42),
            g("Buttons", 6, 80, 14, 8, 89, 18, X, HIGH, 7, 42),
            a("Diagonal", 65, 60, 16, 75, 63, 20, X, LOW, 5, 135),
            g("Dip", 3, 78, 23, 13, 84, 26, X, HIGH, 5, 135),
            g("Museum", 11, 82, 4, 14, 88, 9, Z, HIGH, 10, 170),
            a("Balcony", 9, 42, 20, 23, 45, 26, X, LOW, 5, 175),
            g("Pipes", 40, 31, 2, 42, 35, 9, Z, LOW, 15, 315),
            g("Grass Ruin", 35, 52, 12, 57, 56, 16, X, HIGH, 3, 153),
            g("Flags", 22, 105, 33, 32, 107, 35, X, HIGH, 5, 135),
            g("Flags", 21, 101, 38, 30, 103, 40, X, LOW, 6, 150));

    private static Mover g(String room, int x0, int y0, int z0, int x1, int y1, int z1, boolean alongX,
                           boolean fromHigh, int step, int period) {
        return new Mover(room, x0, y0, z0, x1, y1, z1, alongX, fromHigh, step, period, false);
    }

    private static Mover a(String room, int x0, int y0, int z0, int x1, int y1, int z1, boolean alongX,
                           boolean fromHigh, int step, int period) {
        return new Mover(room, x0, y0, z0, x1, y1, z1, alongX, fromHigh, step, period, true);
    }

    private Crushers() {
    }

    public static boolean hasRoom(String room) {
        for (Mover m : ALL) if (m.room().equals(room)) return true;
        return false;
    }

    /** A table block in the world: the room's clay corner and database rotation, {@code shift} the sim's height offset. */
    public static net.minecraft.core.BlockPos real(int x, int y, int z, int clayX, int clayZ, int rotation) {
        var p = new com.killer560.hub.roomdatabase.RoomEntry.Pos();
        p.x = x;
        p.y = y + (com.killer560.hub.secrets.DungeonState.simActive() ? com.killer560.hub.secrets.DungeonState.simYOffset() : 0);
        p.z = z;
        return com.killer560.hub.roomdatabase.RoomDatabase.toRealCoord(p, clayX, clayZ, rotation);
    }
}
