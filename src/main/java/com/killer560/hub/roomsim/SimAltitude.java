package com.killer560.hub.roomsim;

import com.killer560.hub.secrets.DungeonState;
import net.minecraft.server.level.ServerLevel;

import java.util.Locale;

/**
 * How high off the floor of the world a floor is built.
 *
 * <p>The whole floor is shifted once, by a single offset everything in the sim adds, so the build never sits at the
 * build limit. Normally the lowest block of the map lands one above the void; with Higher Blaze on the floor the top
 * block sits one under the build limit instead (that room is entered near its ceiling). One offset for the map, not
 * per room, or doorways, secrets and mobs, all measured from the same capture, would no longer line up. The world's
 * limits are read from the level, and this is the only place that cares.
 */
public final class SimAltitude {

    /** The room that is entered near its ceiling, so a floor holding it is aligned to the top instead. */
    private static final String TOP_ALIGNED_ROOM = "higher blaze";

    private SimAltitude() {
    }

    /** How far down (or up) the whole floor is shifted from its captured coordinates. */
    public static int offset() { return DungeonState.simYOffset(); }

    /** A captured y in the world the floor was built into. */
    public static int toWorld(int capturedY) { return capturedY + offset(); }

    /** The world y the lowest captured block can occupy. */
    public static int minWorldY() { return RoomLibrary.MIN_Y + offset(); }

    /** The world y the highest captured block can occupy. */
    public static int maxWorldY() { return RoomLibrary.MAX_Y + offset(); }

    /** Back to the capture's own coordinates, for anything holding a world y. */
    public static int toCaptured(int worldY) { return worldY - offset(); }

    /** Drops the shift. A floor that has not been planned builds where it always did. */
    public static void reset() { DungeonState.setSimYOffset(0); }

    /** Works out the shift from the rooms in the map; call once before anything is pasted. Returns the offset chosen. */
    public static int plan(ServerLevel level, String[] roomNames) {
        int lowest = Integer.MAX_VALUE;
        int highest = Integer.MIN_VALUE;
        boolean topAligned = false;
        for (String name : roomNames) {
            RoomLibrary.Room room = RoomLibrary.get(name);
            if (room == null) continue;
            lowest = Math.min(lowest, room.contentMinY());
            highest = Math.max(highest, room.contentMaxY());
            if (TOP_ALIGNED_ROOM.equals(name.toLowerCase(Locale.ROOT))) {
                topAligned = true;
            }
        }
        if (lowest > highest) {
            DungeonState.setSimYOffset(0);
            return 0;
        }
        // A floor taller than the world gets no shift (SectionWriter would drop what falls outside).
        if (highest - lowest > level.getMaxY() - level.getMinY() - 2) {
            DungeonState.setSimYOffset(0);
            return 0;
        }
        int offset = topAligned
                ? (level.getMaxY() - 1) - highest
                : (level.getMinY() + 1) - lowest;
        DungeonState.setSimYOffset(offset);
        return offset;
    }
}
