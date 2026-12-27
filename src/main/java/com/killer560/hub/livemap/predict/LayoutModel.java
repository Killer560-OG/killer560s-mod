package com.killer560.hub.livemap.predict;

import java.util.HashMap;
import java.util.Map;

/**
 * How often a floor is what: the counts and leanings {@link LayoutGuesser} draws by, beside the rules it never breaks. The
 * counts start from the logged floors under tools/mapguess and grow with every floor {@code SeenFloors} keeps; this class
 * reads no game class, so the scorer runs it too. Never changed once made: a new floor makes a new model.
 */
public final class LayoutModel {

    // Counted on the logged floors by tools/mapguess/refit.py, which rewrites the lines between its two marks.
    // <counts>
    /** Per floor (a sixth-column floor with its pair), how many logged floors had each big-room set (digits: 1x2, 1x3,
     *  1x4, 2x2, L counts), as pairs. */
    private static final int[][] BIG_ROOMS = {
            {1100, 1, 1010, 1, 11001, 1},
            {11101, 3, 11011, 3},
            {11111, 1},
            {22002, 12, 12011, 8, 21110, 5, 11102, 5, 11012, 4, 20111, 4, 20021, 3, 12101, 2, 21020, 2, 10022, 1, 11021, 1,
                    11111, 1, 20201, 1},
            {},
            {21111, 5, 21201, 4, 11112, 3, 12102, 2, 22200, 1, 21021, 1, 20022, 1, 11022, 1, 12111, 1, 12201, 1, 20112, 1,
                    12012, 1, 12021, 1},
            {},
            {12112, 182, 21121, 164, 21211, 130, 12022, 126, 12202, 89, 20212, 60, 20122, 43, 22120, 42, 11122, 26, 11212, 23,
                    12121, 22, 22210, 22, 12211, 16, 20221, 8, 21220, 4, 11221, 4, 2122, 3, 12220, 3, 222, 2, 1221, 2, 2212, 1,
                    10222, 1, 2220, 1}};
    /** Per floor, how many logged floors had 0, 1, 2... puzzles. */
    private static final int[][] PUZZLES = {{0, 0, 1, 1, 1}, {0, 0, 3, 3}, {0, 0, 1}, {0, 0, 11, 9, 2}, {0, 1, 1, 5, 20},
            {0, 0, 1, 11, 3}, {0, 0, 0, 7, 1}, {0, 0, 265, 363, 221, 125}};
    /** Per floor: floors logged, those with a rare room, sixth-column tiles that held a room. */
    private static final int[][] FLOORS = {{3, 0, 0}, {6, 0, 0}, {1, 0, 0}, {22, 0, 0}, {27, 0, 69}, {15, 0, 7}, {8, 0, 8},
            {974, 31, 0}};
    /** When the newest of them was played (ms): what {@code SeenFloors} kept until then is in the counts already. */
    static final long COUNTED_THROUGH = 1797356086523L;
    // </counts>

    // What every size of floor is taken to be like until it is logged, and how many floors that counts for.
    private static final double ANY_BIG_ROOMS = 0.25;
    private static final double[] ANY_PUZZLES = {0, 0.02, 0.5, 0.6, 0.4, 0.05};
    private static final double RARE = 0.03;
    private static final int RARE_FLOORS = 33;
    private static final double[] COLUMN = {0, 0, 0, 0, 0.5, 0.1, 0.1, 0};

    // How the doors grow, picked by the log loss on floors the counts leave out.
    /** A room this many tiles further in opens the next door this much less (as a power of e). */
    private static final double SHALLOW = 0.1;
    private static final double FOURTH_DOOR = 0.6;
    private static final double THREE_TILES = 1.15;
    private static final double FOUR_TILES = 1.3;
    /** Blood nearer than the usual two distances, for each floor that has only such a dead end. */
    static final double NEARER = 0.05;
    /** What a floor weighs more for each room on the walk to blood. */
    static final double WALK_ROOM = 1.35;
    /** What a floor weighs whose walk starts with a one-tile room. */
    static final double SMALL_FIRST = 0.5;

    private static final LayoutModel LOGGED = new LayoutModel();
    private static volatile LayoutModel current = LOGGED;

    private final Map<Integer, Integer>[] bigRooms = maps();
    private final int[][] puzzles = new int[8][T_PUZZLES];
    private final int[][] floors = new int[8][];
    private final double[] opens = new double[64];
    private static final int T_PUZZLES = 12;

    @SuppressWarnings("unchecked")
    private static Map<Integer, Integer>[] maps() {
        Map<Integer, Integer>[] out = new Map[8];
        for (int f = 0; f < 8; f++) {
            out[f] = new HashMap<>();
        }
        return out;
    }

    private LayoutModel() {
        for (int f = 0; f < 8; f++) {
            for (int i = 0; i + 1 < BIG_ROOMS[f].length; i += 2) {
                bigRooms[f].put(BIG_ROOMS[f][i], BIG_ROOMS[f][i + 1]);
            }
            System.arraycopy(PUZZLES[f], 0, puzzles[f], 0, PUZZLES[f].length);
            floors[f] = FLOORS[f].clone();
        }
        for (int i = 0; i < opens.length; i++) {
            opens[i] = Math.exp(-SHALLOW * i);
        }
    }

    static LayoutModel current() {
        return current;
    }

    /** Guesses from now on also by these floors ({@link LayoutGuesser.View#text}, when seen), on top of the logged ones. */
    public static void learn(Map<String, Long> seen) {
        LayoutModel m = new LayoutModel();
        seen.forEach((floor, when) -> {
            if (when > COUNTED_THROUGH) {
                m.add(floor);
            }
        });
        current = m;
    }

    /** The floor 3 and 4 counts are one, and so are 5 and 6: those pairs hold the same sets. */
    private static int pair(int floor) {
        return floor == 4 ? 3 : floor == 6 ? 5 : floor;
    }

    private void add(String text) {
        int cut = text.indexOf('|');
        int end = text.indexOf('|', cut + 1);
        int floor = cut == 1 && end > 0 ? text.charAt(0) - '0' : -1;
        if (floor < 0 || floor > 7) {
            return;
        }
        int[] shapes = new int[6];
        int puzzle = 0;
        int rare = 0;
        int column = 0;
        for (String room : text.substring(cut + 1, end).split(";")) {
            long mask = 0;
            for (int i = 1; i + 1 < room.length(); i += 2) {
                int c = room.charAt(i) - '0';
                int r = room.charAt(i + 1) - '0';
                if (c < 0 || c >= LayoutGuesser.W || r < 0 || r >= LayoutGuesser.W) {
                    return;
                }
                mask |= 1L << (c + r * LayoutGuesser.W);
                column += COLUMN[floor] > 0 && c == LayoutGuesser.W - 1 ? 1 : 0;
            }
            shapes[LayoutGuesser.shapeOf(mask)]++;
            puzzle += room.startsWith("P") ? 1 : 0;
            rare += room.startsWith("R") ? 1 : 0;
        }
        int set = 0;
        for (int s = LayoutGuesser.S12; s <= LayoutGuesser.SL; s++) {
            if (shapes[s] > 2) {
                return;
            }
            set = set * 10 + shapes[s];
        }
        if (puzzle >= T_PUZZLES) {
            return;
        }
        bigRooms[pair(floor)].merge(set, 1, Integer::sum);
        puzzles[floor][puzzle]++;
        floors[floor][0]++;
        floors[floor][1] += rare > 0 ? 1 : 0;
        floors[floor][2] += column;
    }

    boolean hasSeen(int floor, int set) {
        return bigRooms[pair(floor)].containsKey(set);
    }

    double bigRooms(int floor, int set) {
        return ANY_BIG_ROOMS + bigRooms[pair(floor)].getOrDefault(set, 0);
    }

    double puzzles(int floor, int count) {
        return count >= T_PUZZLES ? 0 : puzzles[floor][count] + (count < ANY_PUZZLES.length ? ANY_PUZZLES[count] : 0);
    }

    /** The chance of a rare one-tile room beyond the floor's other specials. */
    double rare(int floor) {
        return (floors[floor][1] + RARE * RARE_FLOORS) / (floors[floor][0] + RARE_FLOORS);
    }

    /** The chance a sixth-column tile holds a room. */
    double column(int floor) {
        double tiles = 10;
        return (floors[floor][2] + COLUMN[floor] * tiles) / (floors[floor][0] * (floor == 4 ? 5 : 6) + tiles);
    }

    /** How readily a joined room opens one more door. */
    double opens(int tiles, int doors, int steps) {
        return opens[Math.min(opens.length - 1, steps)]
                * (tiles == 1 ? doors == 3 ? FOURTH_DOOR : 1 : tiles == 4 ? FOUR_TILES : tiles == 3 ? THREE_TILES : 1);
    }
}
