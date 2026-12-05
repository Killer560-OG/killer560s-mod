package com.killer560.hub.roomsim;

/**
 * A room built in code to test the sim without a scan; {@link RoomPlacer} cannot tell it from a captured one. It is
 * built to make bugs visible:
 *
 * <ul>
 *   <li><b>Asymmetric:</b> a marker pillar in one corner and a stripe along one wall, since a rotation bug in a
 *       symmetric room looks like a working one.</li>
 *   <li><b>Directional blocks</b> (stairs, a wall lever, a ladder), since rotating means rotating block states too.</li>
 *   <li><b>What the sim supports:</b> a chest and a lever, a crypt wall for superboom, a pillar to etherwarp onto, a
 *       gap to cross, and a low ceiling over one corner for etherwarp's two-air-above rule to refuse.</li>
 * </ul>
 *
 * <p>Never saved to disk; it is regenerated on demand so it cannot reach the shipped room library.
 */
public final class FlatTestRoom {

    public static final String NAME = "flat";

    /** One tile, same as the smallest real room. */
    private static final int SIZE = RoomLibrary.TILE;

    /** Dungeon floors sit at y 69, so the test room sits where a real one would. */
    private static final int FLOOR_Y = 69;
    private static final int WALL_TOP = FLOOR_Y + 5;

    private static final String STONE = "minecraft:stone";
    private static final String BRICKS = "minecraft:stone_bricks";
    private static final String CRACKED = "minecraft:cracked_stone_bricks";
    private static final String CHEST = "minecraft:chest[facing=north,type=single]";
    private static final String LEVER = "minecraft:lever[face=wall,facing=east,powered=false]";
    // Full states with a known facing: a bare id would come back in its default facing whether rotation worked or not.
    private static final String STAIRS = "minecraft:stone_brick_stairs[facing=east,half=bottom,shape=straight]";
    private static final String LADDER = "minecraft:ladder[facing=south]";
    private static final String GOLD = "minecraft:gold_block";
    private static final String AIR = "minecraft:air";

    private FlatTestRoom() {
    }

    /** Builds it (replacing any previous copy) and returns it. */
    public static RoomLibrary.Room build() {
        RoomLibrary.Room r = RoomLibrary.createTestRoom(NAME, SIZE, SIZE);
        // No margin: the room is one tile wide with its walls inside it, unlike a real capture (TILE + 2). The
        // default margin would shift the whole paste one block negative, since RoomPlacer anchors at origin - TILE / 2 - margin.
        r.margin = 0;

        // Floor and a five-high wall around the edge.
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                r.set(x, FLOOR_Y, z, BRICKS);
                boolean edge = x == 0 || z == 0 || x == SIZE - 1 || z == SIZE - 1;
                if (edge) {
                    for (int y = FLOOR_Y + 1; y <= WALL_TOP; y++) {
                        r.set(x, y, z, STONE);
                    }
                }
            }
        }

        // Orientation marker: a gold pillar in one corner only.
        for (int y = FLOOR_Y + 1; y <= WALL_TOP; y++) {
            r.set(2, y, 2, GOLD);
        }
        // A gold stripe along one wall too, so a 180 degree error shows as clearly as a 90.
        for (int x = 2; x < SIZE - 2; x++) {
            r.set(x, FLOOR_Y + 1, 1, GOLD);
        }

        // Directional blocks: catch a placer that moves blocks but forgets to rotate their state.
        for (int i = 0; i < 4; i++) {
            r.set(6 + i, FLOOR_Y + 1, 6, STAIRS);
        }
        r.set(5, FLOOR_Y + 2, 1, LADDER);
        r.set(1, FLOOR_Y + 2, 8, LEVER);

        // Chests: one on the floor, one behind the pillar.
        r.set(10, FLOOR_Y + 1, 10, CHEST);
        r.set(3, FLOOR_Y + 1, 3, CHEST);

        // A crypt wall for superboom (cracked bricks, as the real ones).
        for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 3; y++) {
            for (int z = 14; z <= 17; z++) {
                r.set(20, y, z, CRACKED);
            }
        }

        // A pillar to etherwarp onto, above head height.
        for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 4; y++) {
            r.set(24, y, 24, STONE);
        }

        // A low ceiling over one corner, so etherwarp's two-air-above rule has something to refuse.
        for (int x = 26; x < SIZE - 1; x++) {
            for (int z = 4; z < 8; z++) {
                r.set(x, FLOOR_Y + 2, z, STONE);
            }
        }

        // A gap in the floor: Wither Impact crosses it, walking does not.
        for (int x = 14; x <= 17; x++) {
            for (int z = 20; z <= 26; z++) {
                r.set(x, FLOOR_Y, z, AIR);
            }
        }

        r.markComplete();
        return r;
    }

    /** Builds it only if it is not already present, so repeated sim entries do not rebuild it every time. */
    public static RoomLibrary.Room ensure() {
        RoomLibrary.Room existing = RoomLibrary.get(NAME);
        return existing != null ? existing : build();
    }
}
