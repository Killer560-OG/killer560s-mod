package com.killer560.hub.livemap.predict;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * An educated guess at the part of a dungeon floor nobody has seen yet. It reads no world and no game class: the scorer
 * under tools/mapguess runs this same file on logged floors.
 *
 * <p>Method: draw many whole floors that fit everything known (rooms, doors, walls, the puzzle count) and obey the rules
 * every logged floor obeys, then report what the draws agree on. The rules (1,322 logged floors, see tools/mapguess):
 * <ul>
 *   <li>the doors form a tree;</li>
 *   <li>the entrance is on the edge, never in a corner, and its door leads straight in;</li>
 *   <li>a one-tile normal room has the doorways of its name ({@link RoomDoorways}), all of them used;</li>
 *   <li>a special (entrance, blood, trap, miniboss, puzzle, rare) is one tile with a single door, and a one-tile room with
 *       a single door is always a special: a normal one-tile room and the fairy room have two or more;</li>
 *   <li>the wither doors are the walk from the entrance to blood. It is 9 or 10 tiles long on floors 5-7 (7 or 8 on one
 *       floor 7 in forty, when no dead end lies farther) with the fairy room 4 tiles before blood, 7 or 8 and 3 on floors 1-4;</li>
 *   <li>floors 4-6 have a sixth column that holds only one-tile dead ends (puzzles) entered from the west;</li>
 *   <li>the tab names a puzzle once its room is opened and lists the floor's puzzles in map order, column by column, the
 *       sixth column's last: the "???" rows between two named ones are the puzzles still hidden between those rooms.</li>
 * </ul>
 * Beyond the rules the draws follow how the logged floors lean: every way to lay out a set of big rooms is equally likely,
 * and the doors grow from the entrance: a random joined room opens a random door, a shallow one a little sooner. Blood is
 * picked only then, so the walk to it bends like any other. How often a floor is what comes from {@link LayoutModel}. The
 * draws are still not the server's own, so every chance here is an estimate; the scorer measures how often it is right.
 */
public final class LayoutGuesser {

    public static final int W = 6;
    public static final int T = W * W;

    public static final int NORMAL = 0;
    public static final int PUZZLE = 1;
    public static final int TRAP = 2;
    public static final int CHAMPION = 3;
    public static final int BLOOD = 4;
    public static final int FAIRY = 5;
    public static final int RARE = 6;
    public static final int ENTRANCE = 7;
    public static final int TYPES = 8;
    public static final String[] TYPE_NAMES = {"NORMAL", "PUZZLE", "TRAP", "CHAMPION", "BLOOD", "FAIRY", "RARE", "ENTRANCE"};

    /** {@link View#room}: a tile the map shows as an unopened room (its shape and type unknown). */
    public static final int STUB = -1;
    public static final int UNKNOWN = -2;
    /** No room there. */
    public static final int NONE = -3;

    public static final int E_UNKNOWN = 0;
    public static final int E_WALL = 1;
    public static final int E_JOIN = 2;
    public static final int E_DOOR = 3;
    public static final int E_WITHER = 4;
    public static final int E_BLOOD = 5;
    public static final int E_ENTRANCE = 6;

    public static final int S11 = 0;
    public static final int S12 = 1;
    public static final int S13 = 2;
    public static final int S14 = 3;
    public static final int S22 = 4;
    public static final int SL = 5;
    public static final String[] SHAPE_NAMES = {"1x1", "1x2", "1x3", "1x4", "2x2", "L"};
    public static final int[] SHAPE_TILES = {1, 2, 3, 4, 4, 3};
    private static final int[] BIGGEST_FIRST = {S14, S22, S13, SL, S12};
    /** Each big shape's ways to lie: tile offsets (column, row) from its top-left corner. */
    private static final int[][][] VARIANTS = {
            {},
            {{0, 0, 1, 0}, {0, 0, 0, 1}},
            {{0, 0, 1, 0, 2, 0}, {0, 0, 0, 1, 0, 2}},
            {{0, 0, 1, 0, 2, 0, 3, 0}, {0, 0, 0, 1, 0, 2, 0, 3}},
            {{0, 0, 1, 0, 0, 1, 1, 1}},
            {{0, 0, 1, 0, 0, 1}, {0, 0, 1, 0, 1, 1}, {0, 0, 0, 1, 1, 1}, {1, 0, 0, 1, 1, 1}}};

    /** How many ways to lay the big rooms are tried for each floor that is grown. */
    private static final int LAYS = 6;

    /** How many ways a big-room set can lie on an empty floor, by floor, size and set; estimated once, on the guess's thread. */
    private static final Map<Integer, Double> LAYOUTS = new HashMap<>();

    /**
     * What a floor of one size can hold. {@code steps}: how far blood lies from the entrance, the usual lengths last. How
     * often it holds what is {@link LayoutModel}'s part.
     */
    private record Floor(int mainCols, int bigMin, int bigMax, int tilesMin, int tilesMax, int[] steps, int fairyBack, int traps) {
    }

    /** Floors 0 (entrance) to 7. */
    private static final Floor[] FLOORS = {
            new Floor(0, 2, 3, 6, 9, new int[]{6}, 2, 0),
            new Floor(0, 4, 5, 11, 13, new int[]{7, 8}, 3, 0),
            new Floor(0, 5, 6, 15, 16, new int[]{7, 8}, 3, 0),
            new Floor(0, 5, 6, 15, 16, new int[]{7, 8}, 3, 1),
            new Floor(5, 5, 6, 15, 16, new int[]{7, 8}, 3, 1),
            new Floor(5, 6, 6, 18, 19, new int[]{9, 10}, 4, 1),
            new Floor(5, 6, 6, 18, 19, new int[]{9, 10}, 4, 1),
            new Floor(0, 6, 7, 22, 24, new int[]{7, 8, 9, 10}, 4, 1)};

    private LayoutGuesser() {
    }

    public static int east(int tile) {
        return 2 * tile;
    }

    public static int south(int tile) {
        return 2 * tile + 1;
    }

    /** The edge between two tiles that touch. */
    public static int edgeOf(int a, int b) {
        int lo = Math.min(a, b);
        return Math.abs(a - b) == 1 ? east(lo) : south(lo);
    }

    public static int shapeOf(long mask) {
        int n = Long.bitCount(mask);
        if (n <= 2) {
            return n == 2 ? S12 : S11;
        }
        long cols = 0;
        long rows = 0;
        for (long x = mask; x != 0; x &= x - 1) {
            int t = Long.numberOfTrailingZeros(x);
            cols |= 1L << t % W;
            rows |= 1L << t / W;
        }
        boolean straight = Long.bitCount(cols) == 1 || Long.bitCount(rows) == 1;
        return n == 3 ? (straight ? S13 : SL) : (straight ? S14 : S22);
    }

    /** Everything known about a floor, as the predictor's only input. */
    public static final class View {
        public final int floor;
        public final int cols;
        public final int rows;
        /** The tab's puzzle count, -1 unknown. */
        public int puzzles = -1;
        /** Per tile: a known room's id, {@link #STUB}, {@link #UNKNOWN} or {@link #NONE}. */
        public final int[] room = new int[T];
        /** Per edge ({@link #east}, {@link #south}). Every edge of an opened room is known: a door, a join or a wall. */
        public final int[] edge = new int[2 * T];
        public int rooms;
        public final int[] roomType = new int[T];
        /** Needed only for a room not yet seen whole. */
        public final int[] roomShape = new int[T];
        /** Every tile of the room is in {@link #room}. */
        public final boolean[] roomWhole = new boolean[T];
        /** A known puzzle room's row in the tab's puzzle list, -1 when it cannot be told. */
        public final int[] roomRow = new int[T];
        /** A one-tile room's doorways ({@link RoomDoorways}), 0 when its name does not tell. */
        public final int[] roomDoors = new int[T];

        public View(int floor, int cols, int rows) {
            this.floor = Math.max(0, Math.min(7, floor));
            this.cols = Math.min(cols, W);
            this.rows = Math.min(rows, W);
            for (int t = 0; t < T; t++) {
                room[t] = t % W < this.cols && t / W < this.rows ? UNKNOWN : NONE;
            }
            Arrays.fill(roomType, -1);
            Arrays.fill(roomShape, -1);
            Arrays.fill(roomRow, -1);
        }

        /**
         * The tab's puzzle rows from top to bottom, one character each: 'N' a named one, '?' a "???" one. Call it while the
         * opened rooms are the only ones added: the named rows are those puzzles in map order. While the two disagree (the
         * tab is about a second behind the map) only the count is used.
         */
        public void tab(String tabRows) {
            puzzles = tabRows.length();
            int[] at = new int[T];
            int n = 0;
            for (int i = 0; i < T; i++) {
                int id = room[i % W * W + i / W];
                if (id >= 0 && roomType[id] == PUZZLE) {
                    at[n++] = id;
                }
            }
            int named = 0;
            for (int i = 0; i < puzzles; i++) {
                named += tabRows.charAt(i) == 'N' ? 1 : 0;
            }
            for (int i = 0, k = 0; named == n && i < puzzles; i++) {
                if (tabRows.charAt(i) == 'N') {
                    roomRow[at[k++]] = i;
                }
            }
        }

        public int addRoom(int type, int shape, boolean whole, int... tiles) {
            int id = rooms++;
            roomType[id] = type;
            roomShape[id] = shape;
            roomWhole[id] = whole;
            for (int t : tiles) {
                room[t] = id;
            }
            return id;
        }

        /**
         * A view written as text, for the tools and tests: one string per grid row (2 x rows - 1 of them, 2 x cols - 1
         * characters each). A room cell: an opened room by type (E entrance, N normal, P puzzle, T trap, C miniboss,
         * B blood, F fairy, R rare), '?' an unopened room the map shows, '.' not shown, 'x' no room. A gap: '=' a join,
         * 'D' a door, 'W' a wither door, 'B' the blood door, 'E' the entrance door, '#' a wall, anything else unknown; an
         * unknown gap beside an opened room is a wall.
         */
        public static View parse(int floor, String[] rows, int puzzles) {
            View v = new View(floor, (rows[0].length() + 1) / 2, (rows.length + 1) / 2);
            v.puzzles = puzzles;
            int[] queue = new int[T];
            for (int t = 0; t < T; t++) {
                if (v.room[t] != UNKNOWN) {
                    continue;
                }
                char ch = rows[t / W * 2].charAt(t % W * 2);
                int type = "NPTCBFRE".indexOf(ch);
                if (type < 0) {
                    v.room[t] = ch == '?' ? STUB : ch == 'x' ? NONE : UNKNOWN;
                    continue;
                }
                int n = 0;
                int id = v.addRoom(type, -1, true, t);
                queue[n++] = t;
                for (int i = 0; i < n; i++) {
                    int at = queue[i];
                    for (int o : new int[]{at % W + 1 < v.cols ? at + 1 : -1, at / W + 1 < v.rows ? at + W : -1,
                            at % W > 0 ? at - 1 : -1, at >= W ? at - W : -1}) {
                        if (o >= 0 && v.room[o] != id && gap(rows, at, o) == '=') {
                            v.room[o] = id;
                            queue[n++] = o;
                        }
                    }
                }
            }
            for (int t = 0; t < T; t++) {
                for (int d = 0; d < 2; d++) {
                    int o = d == 0 ? (t % W + 1 < v.cols ? t + 1 : -1) : (t / W + 1 < v.rows ? t + W : -1);
                    if (o < 0 || t / W >= v.rows || t % W >= v.cols) {
                        continue;
                    }
                    int state = "#=DWBE".indexOf(gap(rows, t, o)) + 1;
                    v.edge[d == 0 ? east(t) : south(t)] = state > 0 ? state
                            : v.room[t] >= 0 || v.room[o] >= 0 ? E_WALL : E_UNKNOWN;
                }
            }
            return v;
        }

        private static char gap(String[] rows, int a, int b) {
            return rows[a / W + b / W].charAt(a % W + b % W);
        }

        /**
         * The floor as text ("7|N0001;E30;...|70n...", read by tools/mapguess too) once it is known whole: every room
         * seen whole, and one tree of doors with an entrance and a blood room. Null until then.
         */
        public String text() {
            StringBuilder[] byRoom = new StringBuilder[T];
            StringBuilder doors = new StringBuilder();
            int seen = 0;
            int links = 0;
            int ends = 0;
            int[] hung = new int[T];
            int[] at = new int[T];
            for (int id = 0; id < rooms; id++) {
                at[id] = id;
            }
            for (int t = 0; t < T; t++) {
                int id = room[t];
                for (int d = 0; d < 2; d++) {
                    int o = d == 0 ? (t % W + 1 < cols ? t + 1 : -1) : (t / W + 1 < this.rows ? t + W : -1);
                    if (o < 0 || t % W >= cols || t / W >= this.rows) {
                        continue;
                    }
                    int st = edge[2 * t + d];
                    if (st >= E_DOOR) {
                        if (id < 0 || room[o] < 0) {
                            return null;
                        }
                        int a = id;
                        int b = room[o];
                        while (at[a] != a) {
                            a = at[a];
                        }
                        while (at[b] != b) {
                            b = at[b];
                        }
                        if (a == b) {
                            return null;
                        }
                        at[a] = b;
                        links++;
                        doors.append(Character.forDigit(t % W * 2 + (d == 0 ? 1 : 0), 36))
                                .append(Character.forDigit(t / W * 2 + d, 36)).append('n');
                        hung[id]++;
                        hung[room[o]]++;
                    } else if (st == E_UNKNOWN && (id >= 0 || room[o] >= 0)) {
                        return null;
                    }
                }
                if (id < 0) {
                    // only the sixth column has tiles without a room, and an opened room shows it has no door to one
                    if (id == STUB || id == UNKNOWN && FLOORS[floor].mainCols != t % W && t % W < cols && t / W < this.rows) {
                        return null;
                    }
                    continue;
                }
                if (roomType[id] < 0 || !roomWhole[id]) {
                    return null;
                }
                if (byRoom[id] == null) {
                    byRoom[id] = new StringBuilder().append("NPTCBFRE".charAt(roomType[id]));
                    seen++;
                    ends += roomType[id] == ENTRANCE || roomType[id] == BLOOD ? 1 : 0;
                }
                byRoom[id].append(t % W).append(t / W);
            }
            if (ends != 2 || links != seen - 1) {
                return null;
            }
            // in reading order, door kinds left out and a rare room told by its one door: the map item and the block scan
            // must write the same floor the same way
            StringBuilder out = new StringBuilder().append(floor).append('|');
            for (int t = 0; t < T; t++) {
                if (room[t] >= 0 && byRoom[room[t]] != null) {
                    StringBuilder one = byRoom[room[t]];
                    if (one.length() == 3 && hung[room[t]] == 1 && one.charAt(0) == 'N') {
                        one.setCharAt(0, 'R');
                    }
                    out.append(out.length() > 2 ? ";" : "").append(one);
                    byRoom[room[t]] = null;
                }
            }
            return out.append('|').append(doors).toString();
        }

        /** One number for everything in the view: the cache key, and the seed that makes a guess repeat. */
        public long key() {
            long h = 1125899906842597L * 31 + floor * 49L + cols * 7L + rows;
            h = 31 * h + puzzles;
            for (int t = 0; t < T; t++) {
                int id = room[t];
                h = 31 * h + (id < 0 ? id : 64 + roomType[id] * 8 + roomShape[id] + (roomWhole[id] ? 512 : 0) + id * 1024
                        + roomRow[id] * 65536 + roomDoors[id] * 4194304L);
            }
            for (int e : edge) {
                h = 31 * h + e;
            }
            return h;
        }
    }

    /** What the draws agree on. Chances are estimates between 0 and 1. */
    public static final class Result {
        public static final Result NONE = new Result();
        /** Draws that fit; 0: no guess. */
        public int samples;
        /** The strict rules fitted nothing, so the puzzle count and the walk length were loosened. */
        public boolean relaxed;
        public final boolean[] known = new boolean[T];
        public final float[][] type = new float[T][TYPES];
        /** The chance the tile holds a room at all (below 1 only in the puzzle column). */
        public final float[] exists = new float[T];
        /** The tiles of the likeliest room over this tile, 0 none. */
        public final long[] roomMask = new long[T];
        public final float[] roomChance = new float[T];
        /** The likeliest type, -1 none. */
        public final int[] guess = new int[T];
        public final float[] door = new float[2 * T];
        /** The chance the edge is on the walk from the entrance to blood. */
        public final float[] wither = new float[2 * T];
        public final float[] blood = new float[T];
        /** The chance of each number of rooms on the walk between the entrance and blood, the fairy room not counted. */
        public final float[] between = new float[T];
        /** The chance of each room a draw placed, by its tiles. */
        private final Map<Long, Float> rooms = new HashMap<>();

        private Result() {
            Arrays.fill(guess, -1);
        }

        public float typeChance(int tile) {
            return guess[tile] < 0 ? 0 : type[tile][guess[tile]];
        }

        /** The chance the room of exactly these tiles is there. */
        public float chanceOf(long mask) {
            return rooms.getOrDefault(mask, 0f);
        }

        /** The likeliest blood tile, -1 none. */
        public int bloodTile() {
            int best = -1;
            for (int t = 0; t < T; t++) {
                if (blood[t] > 0 && (best < 0 || blood[t] > blood[best])) {
                    best = t;
                }
            }
            return best;
        }

        /** "c,r TYPE type% shape room%" for each guessed tile, in grid order. */
        public String describe() {
            StringBuilder sb = new StringBuilder();
            for (int t = 0; t < T; t++) {
                if (known[t] || guess[t] < 0) {
                    continue;
                }
                sb.append(sb.length() == 0 ? "" : " ").append(t % W).append(',').append(t / W).append(' ')
                        .append(TYPE_NAMES[guess[t]]).append(' ').append(Math.round(typeChance(t) * 100)).append("% ")
                        .append(SHAPE_NAMES[shapeOf(roomMask[t])]).append(' ')
                        .append(Math.round(roomChance[t] * 100)).append('%');
            }
            return sb.toString();
        }
    }

    /** {@code want} fitting draws, giving up after {@code maxTries}. Same view and seed: same answer. */
    public static Result guess(View v, long seed, int want, int maxTries) {
        Sampler s = new Sampler(v, seed, false);
        if (!s.ready) {
            return Result.NONE;
        }
        s.run(want, maxTries);
        if (s.accepted == 0) {
            s = new Sampler(v, seed, true);
            s.run(want, maxTries);
        }
        return s.result();
    }

    /** How many draws the mod asks for, and for its picture; on held-out floors more gained next to nothing. */
    public static final int DRAWS = 2500;
    public static final int PLAN_DRAWS = 1200;

    // A plan's score, picked with the scorer: a tile's room and type count 1 each, a big room 1 more, and these.
    private static final double DOOR_WORTH = 0.5;
    /** What a tile left as last drawn is worth. */
    private static final double STAY_WORTH = 0.1;

    /** One whole floor that fits everything known: the picture of the guess. */
    public static final class Plan {
        /** Per tile: the tiles of its room, 0 none. */
        public final long[] mask = new long[T];
        /** Per tile: its room's type, -1 none. */
        public final int[] type = new int[T];
        public final boolean[] door = new boolean[2 * T];
        /** The door is on the walk from the entrance to blood. */
        public final boolean[] wither = new boolean[2 * T];
        private boolean relaxed;

        /** The type to paint: a special kind only once it is at least an even bet, but the floor's one Blood Room always. */
        public int shown(Result res, int t) {
            int k = type[t];
            return k > NORMAL && k != BLOOD && res.type[t][k] < 0.5f ? NORMAL : k;
        }

        /** Whether nothing the view knows contradicts this floor. */
        public boolean fits(View v) {
            long[] known = new long[T];
            for (int t = 0; t < T; t++) {
                if (v.room[t] == NONE ? mask[t] != 0 : v.room[t] == STUB && mask[t] == 0) {
                    return false;
                }
                if (v.room[t] >= 0) {
                    known[v.room[t]] |= 1L << t;
                }
            }
            long used = 0;
            for (int id = 0; id < v.rooms; id++) {
                if (known[id] == 0) {
                    continue;
                }
                int t = Long.numberOfTrailingZeros(known[id]);
                long m = mask[t];
                int shape = v.roomShape[id];
                if ((m & known[id]) != known[id] || (m & used) != 0 || type[t] != v.roomType[id]
                        || (v.roomWhole[id] || shape < 0 ? m != known[id]
                        : Long.bitCount(m) != SHAPE_TILES[shape] || shapeOf(m) != shape)) {
                    return false;
                }
                used |= m;
            }
            for (int e = 0; e < 2 * T; e++) {
                int st = v.edge[e];
                if (st == E_UNKNOWN) {
                    continue;
                }
                int a = e / 2;
                int b = (e & 1) == 0 ? a + 1 : a + W;
                if (b >= T) {
                    continue;
                }
                boolean joined = mask[a] != 0 && mask[a] == mask[b];
                if (st == E_JOIN ? !joined : st == E_WALL ? door[e] : !door[e]) {
                    return false;
                }
            }
            if (v.puzzles < 0 || relaxed) {
                return true;
            }
            int row = 0;
            for (int i = 0; i < T; i++) {
                int t = i % W * W + i / W;
                if (type[t] == PUZZLE) {
                    int id = v.room[t];
                    if (id >= 0 && v.roomRow[id] >= 0 && v.roomRow[id] != row) {
                        return false;
                    }
                    row++;
                }
            }
            return row == v.puzzles;
        }
    }

    /**
     * The floor to draw: of further draws leaning the way {@code res} does, the one that agrees best with it. {@code last}
     * (null none) stays while it fits and nothing drawn is clearly better. Null without
     * a guess. Changes nothing in {@code res}.
     */
    public static Plan plan(View v, Result res, long seed, int want, int tries, Plan last) {
        if (res.samples == 0) {
            return null;
        }
        Sampler s = new Sampler(v, seed ^ 0x5DEECE66DL, res.relaxed);
        s.chances = res;
        s.last = last;
        if (last != null && (res.relaxed || !last.relaxed) && last.fits(v)) {
            s.best = last;
            s.bestScore = s.score(last);
        }
        s.run(want, tries);
        return s.best;
    }

    /**
     * What a whole floor drawn for the sim must hold. Only what the sim cannot do otherwise belongs here; how often a floor
     * is what stays {@link LayoutModel}'s part.
     *
     * @param most     how many rooms of each shape there are to use, those the view already holds among them
     * @param puzzles  the most puzzles there are rooms for
     * @param toBlood  rooms on the walk to blood, the fairy room not counted; -1 as the floor falls
     * @param rare     whether there is a rare room to use
     * @param anyWalk  the walk to blood may be longer or shorter than real ones, for a {@code toBlood} no real floor has
     */
    public record Ask(int[] most, int puzzles, int toBlood, int champions, int traps, boolean rare, boolean anyWalk) {
    }

    private static final int FLOOR_DRAWS = 8;

    /**
     * One random floor as the logged ones are, around the rooms {@code v} holds (none: an empty view); null when {@code tries}
     * draws fitted nothing. Sets the view's entrance and puzzle count where it has none, so a view serves one call.
     */
    public static Plan floor(View v, Ask ask, long seed, int tries) {
        LayoutModel model = LayoutModel.current();
        SplittableRandom rnd = new SplittableRandom(seed);
        boolean entrance = false;
        int puzzles = 0;
        for (int id = 0; id < v.rooms; id++) {
            entrance |= v.roomType[id] == ENTRANCE;
            puzzles += v.roomType[id] == PUZZLE ? 1 : 0;
        }
        int main = mainColumns(v.floor, v.cols);
        if (!entrance) {
            double[] w = new double[T];
            for (int t = 0; t < T; t++) {
                w[t] = v.room[t] == UNKNOWN && t % W < main ? model.entrance(v.floor, t, main, v.rows) : 0;
            }
            int t = pick(w, rnd);
            if (t < 0) {
                return null;
            }
            v.addRoom(ENTRANCE, S11, true, t);
        }
        if (v.puzzles < 0) {
            double[] w = new double[T];
            for (int k = puzzles; k <= Math.max(puzzles, ask.puzzles); k++) {
                w[k] = model.puzzles(v.floor, k);
            }
            v.puzzles = Math.max(puzzles, pick(w, rnd));
        }
        Sampler s = new Sampler(v, rnd.nextLong(), ask);
        s.run(FLOOR_DRAWS, tries);
        return s.best;
    }

    /** The columns that hold rooms of every kind: all but the sixth of floors 4-6. */
    public static int mainColumns(int floor, int cols) {
        int main = FLOORS[floor].mainCols;
        return main > 0 && cols > main ? main : cols;
    }

    private static int pick(double[] weights, SplittableRandom rnd) {
        double sum = 0;
        for (double w : weights) {
            sum += w;
        }
        double at = rnd.nextDouble() * sum;
        int last = -1;
        for (int i = 0; i < weights.length; i++) {
            if (weights[i] > 0) {
                last = i;
                at -= weights[i];
                if (at < 0) {
                    break;
                }
            }
        }
        return last;
    }

    private static final class Sampler {
        /** Set while a floor is drawn for the sim. */
        private final Ask ask;
        private final boolean wantRare;
        private final View v;
        private final SplittableRandom rnd;
        private final boolean relaxed;
        private final Floor fl;
        private final LayoutModel model;
        private final int cols;
        private final int rows;
        private final int mainCols;
        boolean ready;
        int accepted;

        private final int[][] nb = new int[T][4];
        private final int[][] ne = new int[T][4];
        private final long[] wholeMask = new long[T];
        private final int[] wholeType = new int[T];
        private final int[] wholeDoors = new int[T];
        private int wholeN;
        private final long[][] partPlace = new long[T][];
        private final int[] partType = new int[T];
        private int partN;
        /** Big rooms known, by shape. */
        private final int[] have = new int[6];
        private final long[][] place = new long[6][];
        private int[][] mixes;
        private double[] mixW;
        /** What a set is picked by and what its draws then weigh: a set with two of a known shape is twice as likely. */
        private double[] pickW;
        private double pickSum;
        private double[] layouts;
        private int entranceTile = -1;
        private int bloodTile = -1;
        private int fairyTile = -1;
        private final int[] witherKnown = new int[2 * T];
        private int witherKnownN;
        private final int[] doorKnown = new int[2 * T];
        private int doorKnownN;

        // one draw
        private int n;
        private int keptN;
        private final long[] keptMask = new long[T];
        private final int[] keptType = new int[T];
        private final long[] roomMask = new long[T];
        private final int[] kType = new int[T];
        private final boolean[] isCol = new boolean[T];
        private final boolean[] fixed = new boolean[T];
        private final int[] roomAt = new int[T];
        private final boolean[] used = new boolean[2 * T];
        private final int[] pathEdge = new int[T];
        private int pathLen;
        private final int[] parent = new int[T];
        private final int[] deg = new int[T];
        private final long[] tmp = new long[256];
        private int entRoom;
        private int bloodRoom;
        private int fairyRoom;
        private final int[] cand = new int[4 * T];
        private final double[] candW = new double[4 * T];
        /** Tile steps from the entrance to the tile {@link #entry} a room is entered by, -1 not joined yet. */
        private final int[] steps = new int[T];
        private final int[] entry = new int[T];
        /** The room each room is entered from and the door. */
        private final int[] from = new int[T];
        private final int[] via = new int[T];
        private final int[] open = new int[T];
        private final int[] entKnown = new int[2 * T];
        private int entKnownN;
        /** How many ways the big rooms could have been laid: what this draw stands for. */
        private double ways;
        // set for a plan's draws: what they lean to and the best floor so far
        private Result chances;
        private Plan last;
        private Plan best;
        private double bestScore = Double.NEGATIVE_INFINITY;

        // The puzzles the tab places: their tiles in map order and their rows. They cut the map into stretches.
        private final int[] rowTile = new int[T];
        private final int[] rowOf = new int[T];
        private int rowN;
        /** The first tab row of a sixth-column puzzle: every main puzzle is listed above it. */
        private int columnRow = T;
        private final int[] freeIn = new int[T];
        private final int[] knownIn = new int[T];
        private final int[] need = new int[T];

        // tallies
        private double total;
        private final double[] betweenAcc = new double[T];
        private final double[][] typeAcc = new double[T][TYPES];
        private final double[] doorAcc = new double[2 * T];
        private final double[] witherAcc = new double[2 * T];
        private final double[] bloodAcc = new double[T];
        private final Map<Long, double[]> maskAcc = new HashMap<>();

        Sampler(View v, long seed, boolean relaxed) {
            this(v, seed, relaxed, null);
        }

        Sampler(View v, long seed, Ask ask) {
            this(v, seed, false, ask);
        }

        private Sampler(View v, long seed, boolean relaxed, Ask ask) {
            this.ask = ask;
            this.v = v;
            this.rnd = new SplittableRandom(seed);
            this.relaxed = relaxed;
            this.fl = FLOORS[v.floor];
            this.model = LayoutModel.current();
            this.cols = v.cols;
            this.rows = v.rows;
            this.mainCols = mainColumns(v.floor, cols);
            this.wantRare = ask != null && ask.rare && rnd.nextDouble() < model.rare(v.floor);
            for (int t = 0; t < T; t++) {
                int c = t % W;
                int r = t / W;
                boolean in = c < cols && r < rows;
                nb[t][0] = in && c + 1 < cols ? t + 1 : -1;
                nb[t][1] = in && r + 1 < rows ? t + W : -1;
                nb[t][2] = in && c > 0 ? t - 1 : -1;
                nb[t][3] = in && r > 0 ? t - W : -1;
                for (int d = 0; d < 4; d++) {
                    ne[t][d] = nb[t][d] < 0 ? -1 : edgeOf(t, nb[t][d]);
                }
            }
            long[] known = new long[T];
            for (int t = 0; t < T; t++) {
                if (v.room[t] >= 0) {
                    known[v.room[t]] |= 1L << t;
                }
            }
            long blocked = 0;   // where no drawn big room may lie
            long partTiles = 0;
            for (int t = 0; t < T; t++) {
                if (v.room[t] == NONE || t % W >= mainCols) {
                    blocked |= 1L << t;
                }
            }
            for (int id = 0; id < v.rooms; id++) {
                if (known[id] == 0) {
                    continue;
                }
                int tile = Long.numberOfTrailingZeros(known[id]);
                if (v.roomWhole[id] || v.roomShape[id] < 0 || Long.bitCount(known[id]) >= SHAPE_TILES[v.roomShape[id]]) {
                    wholeMask[wholeN] = known[id];
                    wholeDoors[wholeN] = relaxed ? 0 : v.roomDoors[id];
                    wholeType[wholeN++] = v.roomType[id];
                    blocked |= known[id];
                    have[shapeOf(known[id])]++;
                    if (v.roomType[id] == ENTRANCE) {
                        entranceTile = tile;
                    } else if (v.roomType[id] == BLOOD) {
                        bloodTile = tile;
                    } else if (v.roomType[id] == FAIRY) {
                        fairyTile = tile;
                    }
                } else {
                    partTiles |= known[id];
                }
            }
            for (int e = 0; e < 2 * T; e++) {
                int a = e / 2;
                int b = (e & 1) == 0 ? nb[a][0] : nb[a][1];
                if (b < 0 || v.room[a] == NONE || v.room[b] == NONE) {
                    continue;
                }
                int st = v.edge[e];
                if (st == E_BLOOD && bloodTile < 0 && v.room[a] >= 0 != v.room[b] >= 0) {
                    // the unseen side of the blood door is the blood room, one tile
                    bloodTile = v.room[a] >= 0 ? b : a;
                    blocked |= 1L << bloodTile;
                }
                if (st == E_WITHER || st == E_BLOOD) {
                    witherKnown[witherKnownN++] = e;
                } else if (st == E_ENTRANCE) {
                    entKnown[entKnownN++] = e;
                } else if (st == E_DOOR) {
                    doorKnown[doorKnownN++] = e;
                }
            }
            ready = entranceTile >= 0;
            if (!ready) {
                return;
            }
            for (int id = 0; id < v.rooms; id++) {
                if (known[id] == 0 || (blocked & known[id]) != 0) {
                    continue;
                }
                int shape = v.roomShape[id];
                partPlace[partN] = placements(v, shape, blocked | (partTiles & ~known[id]), known[id]);
                partType[partN] = v.roomType[id];
                partN++;
                have[shape]++;
            }
            for (int s = S12; s <= SL; s++) {
                place[s] = placements(v, s, blocked | partTiles, 0);
            }
            buildMixes();
            for (int i = 0; i < T; i++) {
                int t = i % W * W + i / W;
                int id = v.room[t];
                if (relaxed || id < 0 || v.roomRow[id] < 0) {
                    continue;
                }
                if (t % W >= mainCols) {
                    columnRow = Math.min(columnRow, v.roomRow[id]);
                } else {
                    rowTile[rowN] = t;
                    rowOf[rowN++] = v.roomRow[id];
                }
            }
        }

        /** Every way a shape can lie clear of {@code blocked}, across no known wall or door, over all of {@code must}. */
        private long[] placements(View v, int shape, long blocked, long must) {
            List<Long> out = new ArrayList<>();
            for (int[] var : VARIANTS[shape]) {
                for (int r = 0; r < rows; r++) {
                    next:
                    for (int c = 0; c < mainCols; c++) {
                        long m = 0;
                        for (int i = 0; i < var.length; i += 2) {
                            int cc = c + var[i];
                            int rr = r + var[i + 1];
                            if (cc >= mainCols || rr >= rows) {
                                continue next;
                            }
                            m |= 1L << (cc + rr * W);
                        }
                        if ((m & blocked) != 0 || (m & must) != must) {
                            continue;
                        }
                        for (long x = m; x != 0; x &= x - 1) {
                            int t = Long.numberOfTrailingZeros(x);
                            for (int d = 0; d < 2; d++) {
                                int o = nb[t][d];
                                if (o >= 0 && (m >> o & 1) != 0 && v.edge[ne[t][d]] != E_UNKNOWN
                                        && v.edge[ne[t][d]] != E_JOIN) {
                                    continue next;
                                }
                            }
                        }
                        out.add(m);
                    }
                }
            }
            long[] arr = new long[out.size()];
            for (int i = 0; i < arr.length; i++) {
                arr[i] = out.get(i);
            }
            return arr;
        }

        /** Every big-room set the floor's size allows, weighted by how often it was logged. */
        private void buildMixes() {
            List<int[]> list = new ArrayList<>();
            List<Double> weights = new ArrayList<>();
            List<Integer> sets = new ArrayList<>();
            for (int code = 0; code < 243; code++) {
                int[] m = new int[6];
                int x = code;
                int count = 0;
                int tiles = 0;
                int digits = 0;
                for (int s = SL; s >= S12; s--) {
                    m[s] = x % 3;
                    x /= 3;
                    count += m[s];
                    tiles += m[s] * SHAPE_TILES[s];
                }
                for (int s = S12; s <= SL; s++) {
                    digits = digits * 10 + m[s];
                }
                if ((count < fl.bigMin || count > fl.bigMax || tiles < fl.tilesMin || tiles > fl.tilesMax)
                        && !model.hasSeen(v.floor, digits) || ask != null && !holds(m)) {
                    continue;
                }
                list.add(m);
                sets.add(digits);
                weights.add(model.bigRooms(v.floor, digits));
            }
            if (ask != null && !list.isEmpty()) {
                // one set for the whole floor, so that sets easy to lay do not turn up more often than they should
                int one = pick(weights.stream().mapToDouble(d -> d).toArray(), rnd);
                list = List.of(list.get(one));
                weights = List.of(weights.get(one));
            }
            mixes = list.toArray(new int[0][]);
            mixW = new double[mixes.length];
            pickW = new double[mixes.length];
            for (int i = 0; i < mixW.length; i++) {
                mixW[i] = weights.get(i);
                pickW[i] = mixW[i];
                for (int s = S12; s <= SL; s++) {
                    for (int k = 0; k < have[s]; k++) {
                        pickW[i] *= Math.max(0, mixes[i][s] - k);
                    }
                }
                pickSum += pickW[i];
            }
            layouts = new double[mixes.length];
            if (ask != null) {
                Arrays.fill(layouts, 1);
                return;
            }
            long[][] all = null;
            synchronized (LAYOUTS) {
                for (int i = 0; i < mixes.length; i++) {
                    int key = ((v.floor * 8 + cols) * 8 + rows) * 100_000 + sets.get(i);
                    Double known = LAYOUTS.get(key);
                    if (known == null) {
                        if (all == null) {
                            all = new long[6][];
                            for (int s = S12; s <= SL; s++) {
                                all[s] = placements(new View(v.floor, v.cols, v.rows), s, 0, 0);
                            }
                        }
                        known = countLayouts(all, mixes[i]);
                        LAYOUTS.put(key, known);
                    }
                    layouts[i] = known;
                }
            }
        }

        /** Whether there are rooms for this big-room set, and it has those already placed. */
        private boolean holds(int[] mix) {
            for (int s = S12; s <= SL; s++) {
                if (mix[s] > ask.most[s] || mix[s] < have[s]) {
                    return false;
                }
            }
            return true;
        }

        /** The number of ways to lay a set on the empty floor, from the ways each of 1500 random fillings had left. */
        private double countLayouts(long[][] all, int[] mix) {
            SplittableRandom random = new SplittableRandom(1);
            double sum = 0;
            for (int k = 0; k < 1500; k++) {
                long covered = 0;
                double w = 1;
                for (int s : BIGGEST_FIRST) {
                    for (int j = 1; j <= mix[s] && w > 0; j++) {
                        int fit = fitting(all[s], covered);
                        w *= (double) fit / j;
                        covered |= fit == 0 ? 0 : tmp[random.nextInt(fit)];
                    }
                }
                sum += w;
            }
            return sum / 1500;
        }

        void run(int want, int maxTries) {
            for (int i = 0; i < maxTries && accepted < want; i++) {
                if (draw()) {
                    accepted++;
                }
            }
        }

        private void addRoom(long mask, int type, boolean col, boolean isFixed) {
            roomMask[n] = mask;
            kType[n] = type;
            isCol[n] = col;
            fixed[n] = isFixed;
            for (long x = mask; x != 0; x &= x - 1) {
                roomAt[Long.numberOfTrailingZeros(x)] = n;
            }
            n++;
        }

        private int fitting(long[] options, long covered) {
            int fit = 0;
            for (long m : options) {
                if ((m & covered) == 0 && fit < tmp.length) {
                    tmp[fit++] = m;
                }
            }
            return fit;
        }

        private boolean placeOne(long[] options, long covered, int type) {
            int fit = fitting(options, covered);
            if (fit == 0) {
                return false;
            }
            ways *= fit;
            int pick = 0;
            if (chances == null) {
                pick = rnd.nextInt(fit);
            } else {
                double sum = 0;
                for (int i = 0; i < fit; i++) {
                    sum += leaning(chances.rooms.getOrDefault(tmp[i], 0f));
                }
                for (double at = rnd.nextDouble() * sum; pick + 1 < fit && (at -= leaning(chances.rooms.getOrDefault(tmp[pick], 0f))) > 0; ) {
                    pick++;
                }
            }
            addRoom(tmp[pick], type, false, false);
            return true;
        }

        private boolean draw() {
            // several ways to lay the big rooms, one of them kept by its weight: it costs less than growing doors on each
            int tries = chances == null ? LAYS : 1;
            double sum = 0;
            keptN = 0;
            for (int k = 0; k < tries; k++) {
                if (layBig()) {
                    sum += ways;
                    if (rnd.nextDouble() * sum < ways) {
                        keptN = n;
                        System.arraycopy(roomMask, 0, keptMask, 0, n);
                        System.arraycopy(kType, 0, keptType, 0, n);
                    }
                }
            }
            if (sum <= 0) {
                return false;
            }
            ways = sum / tries;
            n = 0;
            Arrays.fill(roomAt, -1);
            long covered = 0;
            for (int i = 0; i < keptN; i++) {
                covered |= keptMask[i];
                addRoom(keptMask[i], keptType[i], i < wholeN && Long.numberOfTrailingZeros(keptMask[i]) % W >= mainCols, i < wholeN);
            }
            return hang(covered);
        }

        /** Lays the known rooms and a logged set of big ones on the floor. */
        private boolean layBig() {
            n = 0;
            Arrays.fill(roomAt, -1);
            long covered = 0;
            ways = 1;
            for (int i = 0; i < wholeN; i++) {
                addRoom(wholeMask[i], wholeType[i], Long.numberOfTrailingZeros(wholeMask[i]) % W >= mainCols, true);
                covered |= wholeMask[i];
            }
            for (int p = 0; p < partN; p++) {
                if (!placeOne(partPlace[p], covered, partType[p])) {
                    return false;
                }
                covered |= roomMask[n - 1];
            }
            // the rest of the big rooms: a logged set that holds the known ones, biggest shapes first
            if (pickSum > 0) {
                double pick = rnd.nextDouble() * pickSum;
                int at = 0;
                while (at + 1 < mixes.length && (pickW[at] <= 0 || (pick -= pickW[at]) > 0)) {
                    at++;
                }
                if (pickW[at] <= 0) {
                    return false;
                }
                ways *= mixW[at] / pickW[at] / layouts[at];
                for (int s : BIGGEST_FIRST) {
                    for (int k = 1; k <= mixes[at][s] - have[s]; k++) {
                        if (!placeOne(place[s], covered, -1)) {
                            return false;
                        }
                        ways /= k;
                        covered |= roomMask[n - 1];
                    }
                }
            }
            return true;
        }

        /** Fills the rest with one-tile rooms and hangs every room on doors. */
        private boolean hang(long covered) {
            for (int t = 0; t < T; t++) {
                if ((covered >> t & 1) != 0 || v.room[t] == NONE) {
                    continue;
                }
                boolean col = t % W >= mainCols;
                if (col && v.room[t] == UNKNOWN && (v.edge[east(t - 1)] == E_WALL || rnd.nextDouble() >= model.column(v.floor))) {
                    continue;
                }
                addRoom(1L << t, t == bloodTile ? BLOOD : -1, col, false);
            }
            return growTree() && finish();
        }

        /** Grows the doors from the entrance the way the floors look grown: a random joined room opens one more door. Then
         *  blood is a one-tile dead end far enough, with a one-tile room for the fairy on the way. */
        private boolean growTree() {
            entRoom = roomAt[entranceTile];
            bloodRoom = -1;
            fairyRoom = -1;
            Arrays.fill(used, false);
            for (int i = 0; i < n; i++) {
                parent[i] = i;
                deg[i] = 0;
            }
            for (int k = 0; k < doorKnownN + witherKnownN + entKnownN; k++) {
                int e = k < doorKnownN ? doorKnown[k] : k < doorKnownN + witherKnownN ? witherKnown[k - doorKnownN]
                        : entKnown[k - doorKnownN - witherKnownN];
                int a = roomAt[e / 2];
                int b = roomAt[(e & 1) == 0 ? e / 2 + 1 : e / 2 + W];
                if (a < 0 || b < 0 || find(a) == find(b)) {
                    return false;
                }
                used[e] = true;
                link(e);
            }
            Arrays.fill(steps, 0, n, -1);
            from[entRoom] = -1;
            reach(entRoom, entranceTile, 0);
            int joined = 0;
            for (int i = 0; i < n; i++) {
                joined += steps[i] >= 0 ? 1 : 0;
            }
            while (joined < n) {
                int cnt = 0;
                Arrays.fill(open, 0, n, 0);
                for (int t = 0; t < T; t++) {
                    int a = roomAt[t];
                    if (a < 0) {
                        continue;
                    }
                    for (int d = 0; d < 2; d++) {
                        int o = nb[t][d];
                        int b = o < 0 ? -1 : roomAt[o];
                        if (b < 0 || (steps[a] < 0) == (steps[b] < 0) || v.edge[ne[t][d]] != E_UNKNOWN
                                || !takes(a, t, o) || !takes(b, o, t)) {
                            continue;
                        }
                        open[steps[a] < 0 ? b : a]++;
                        cand[cnt++] = ne[t][d];
                    }
                }
                if (cnt == 0) {
                    return false;
                }
                double sumW = 0;
                for (int k = 0; k < cnt; k++) {
                    int a = roomAt[cand[k] / 2];
                    if (steps[a] < 0) {
                        a = roomAt[(cand[k] & 1) == 0 ? cand[k] / 2 + 1 : cand[k] / 2 + W];
                    }
                    double w = model.opens(Long.bitCount(roomMask[a]), deg[a], steps[a]) / open[a];
                    if (chances != null) {
                        w *= leaning(chances.door[cand[k]]);
                    }
                    candW[k] = w;
                    sumW += w;
                }
                double at = rnd.nextDouble() * sumW;
                int k = 0;
                while (k + 1 < cnt && (at -= candW[k]) > 0) {
                    k++;
                }
                int e = cand[k];
                int near = e / 2;
                int far = (e & 1) == 0 ? near + 1 : near + W;
                if (steps[roomAt[near]] < 0) {
                    near = far;
                    far = e / 2;
                }
                used[e] = true;
                link(e);
                from[roomAt[far]] = roomAt[near];
                via[roomAt[far]] = e;
                reach(roomAt[far], far, stepsTo(roomAt[near], near) + 1);
                joined = 0;
                for (int i = 0; i < n; i++) {
                    joined += steps[i] >= 0 ? 1 : 0;
                }
            }
            // blood: any fitting dead end at the usual distance, a nearer one only when there is none
            int most = fl.steps[fl.steps.length - 1];
            int found = 0;
            int pick = -1;
            int fairy = -1;
            int rank = T;
            for (int i = 0; i < n; i++) {
                int away = most - steps[i];
                int level = Math.max(0, away - 1);
                if (deg[i] != 1 || isCol[i] || i == entRoom || Long.bitCount(roomMask[i]) != 1
                        || (kType[i] >= 0 && kType[i] != BLOOD) || bloodTile >= 0 && roomAt[bloodTile] != i
                        || (ask != null && ask.anyWalk ? steps[i] < fl.fairyBack + 2
                        : relaxed ? Math.abs(away) > 3 : away < 0 || steps[i] < fl.steps[0] || level > rank)
                        || ask != null && ask.toBlood >= 0 && walkRooms(i) != ask.toBlood) {
                    continue;
                }
                int at = from[i];
                while (at >= 0 && steps[at] > steps[i] - fl.fairyBack) {
                    at = from[at];
                }
                if (at < 0 || at == entRoom || steps[at] != steps[i] - fl.fairyBack || Long.bitCount(roomMask[at]) != 1
                        || (kType[at] >= 0 && kType[at] != FAIRY) || fairyTile >= 0 && roomAt[fairyTile] != at || !walkFits(i)) {
                    continue;
                }
                if (level < rank && !relaxed && (ask == null || !ask.anyWalk)) {
                    rank = level;
                    found = 0;
                }
                if (rnd.nextInt(++found) == 0) {
                    pick = i;
                    fairy = at;
                }
            }
            if (pick < 0) {
                return false;
            }
            bloodRoom = pick;
            fairyRoom = fairy;
            ways *= rank > 0 && rank < T && !relaxed ? LayoutModel.NEARER : 1;
            pathLen = 0;
            for (int at = pick; at != entRoom; at = from[at]) {
                pathLen++;
            }
            int k = pathLen;
            for (int at = pick; at != entRoom; at = from[at]) {
                pathEdge[--k] = via[at];
                ways *= LayoutModel.WALK_ROOM * (k == 0 && Long.bitCount(roomMask[at]) == 1 ? LayoutModel.SMALL_FIRST : 1);
            }
            return true;
        }

        /** Rooms between the entrance and this one, the fairy room left out. */
        private int walkRooms(int room) {
            int rooms = -2;
            for (int at = room; at != entRoom; at = from[at]) {
                rooms++;
            }
            return rooms;
        }

        /** Whether the walk to this room goes through every known wither door and no known plain one. */
        private boolean walkFits(int room) {
            int wither = 0;
            for (int at = room; at != entRoom; at = from[at]) {
                int st = v.edge[via[at]];
                wither += st == E_WITHER || st == E_BLOOD ? 1 : 0;
                if (st == E_DOOR && !relaxed || st == E_BLOOD && at != room) {
                    return false;
                }
            }
            return wither == witherKnownN;
        }

        /** Gives the open dead ends their kinds and tallies the draw. */
        private boolean finish() {
            // one-tile dead ends are the specials
            int trapLeft = ask == null ? fl.traps : ask.traps;
            int champLeft = ask == null ? 1 : ask.champions;
            int puzzleKnown = 0;
            int free = 0;
            int column = 0;
            int columnAll = 0;
            Arrays.fill(freeIn, 0, rowN + 1, 0);
            Arrays.fill(knownIn, 0, rowN + 1, 0);
            for (int i = 0; i < n; i++) {
                if (Long.bitCount(roomMask[i]) != 1 || i == entRoom || i == bloodRoom) {
                    continue;
                }
                int k = kType[i];
                if (i < wholeN && wholeDoors[i] != 0 && deg[i] != RoomDoorways.count(wholeDoors[i])) {
                    return false;
                }
                if (deg[i] != 1) {
                    if (isCol[i] || (k > NORMAL && k != FAIRY)) {
                        return false;
                    }
                    continue;
                }
                if (k == NORMAL || k == FAIRY) {
                    return false;
                }
                if (k == TRAP) {
                    trapLeft--;
                } else if (k == CHAMPION) {
                    champLeft--;
                } else if (k == PUZZLE) {
                    puzzleKnown++;
                    if (isCol[i]) {
                        columnAll++;
                    } else if (v.roomRow[v.room[tile(i)]] < 0) {
                        knownIn[stretch(i)]++;
                    }
                } else if (k < 0 && isCol[i] && !relaxed) {
                    column++;
                    columnAll++;
                } else if (k < 0) {
                    free++;
                    freeIn[stretch(i)]++;
                }
            }
            trapLeft = Math.max(0, trapLeft);
            champLeft = Math.max(0, champLeft);
            int puzzleLeft;
            int rare = 0;
            double w = 1;
            boolean rows = rowN > 0 || columnRow < T;
            if (v.puzzles >= 0 && !relaxed) {
                puzzleLeft = v.puzzles - puzzleKnown - column;
                rare = free - trapLeft - champLeft - puzzleLeft;
                if (puzzleLeft < 0 || rare < 0 || rare > 1 || ask != null && rare == 1 != wantRare) {
                    return false;
                }
                w = rare == 1 && ask == null ? model.rare(v.floor) : 1;
                // each stretch between two puzzles the tab places holds as many hidden ones as it has rows between them
                int mainPuzzles = v.puzzles - columnAll;
                if (columnRow < mainPuzzles) {
                    return false;
                }
                for (int g = 0; rows && g <= rowN; g++) {
                    need[g] = (g < rowN ? rowOf[g] : mainPuzzles) - (g > 0 ? rowOf[g - 1] + 1 : 0) - knownIn[g];
                    if (need[g] < 0 || need[g] > freeIn[g]) {
                        return false;
                    }
                    w *= choose(freeIn[g], need[g]);
                }
                w /= rows ? choose(free, puzzleLeft) : 1;
            } else {
                puzzleLeft = free - trapLeft - champLeft;
                int puzzles = puzzleKnown + column + puzzleLeft;
                if (puzzleLeft < 0) {
                    return false;
                }
                w = relaxed ? 1 : model.puzzles(v.floor, puzzles);
                if (w <= 0) {
                    return false;
                }
            }

            if (ask != null) {
                total += ways;
                if (rnd.nextDouble() * total < ways) {
                    int[] open = new int[T];
                    best = new Plan();
                    for (int i = open(best, open), k = 0; i > 0; k++) {
                        int at = rnd.nextInt(i);
                        int kind = k < trapLeft ? TRAP : k < trapLeft + champLeft ? CHAMPION : k < trapLeft + champLeft + rare ? RARE : PUZZLE;
                        best.type[tile(open[at])] = kind;
                        open[at] = open[--i];
                    }
                }
                return true;
            }
            if (chances != null) {
                propose(trapLeft, champLeft, rare, rows && v.puzzles >= 0 && !relaxed);
                return true;
            }
            w *= ways;
            total += w;
            betweenAcc[pathLen - 2] += w;
            for (int i = 0; i < n; i++) {
                if (!fixed[i]) {
                    maskAcc.computeIfAbsent(roomMask[i], x -> new double[1])[0] += w;
                }
                boolean single = Long.bitCount(roomMask[i]) == 1;
                for (long x = roomMask[i]; x != 0; x &= x - 1) {
                    double[] acc = typeAcc[Long.numberOfTrailingZeros(x)];
                    if (i == bloodRoom) {
                        acc[BLOOD] += w;
                    } else if (kType[i] >= 0) {
                        acc[kType[i]] += w;
                    } else if (i == fairyRoom) {
                        acc[FAIRY] += w;
                    } else if (!single || deg[i] != 1) {
                        acc[NORMAL] += w;
                    } else if (isCol[i] && !relaxed) {
                        acc[PUZZLE] += w;
                    } else {
                        int g = stretch(i);
                        double puzzle = rows && v.puzzles >= 0 ? w * need[g] / freeIn[g] : w * puzzleLeft / free;
                        double other = free == puzzleLeft ? 0 : (w - puzzle) / (free - puzzleLeft);
                        acc[PUZZLE] += puzzle;
                        acc[TRAP] += other * trapLeft;
                        acc[CHAMPION] += other * champLeft;
                        acc[RARE] += other * rare;
                    }
                }
            }
            for (int e = 0; e < 2 * T; e++) {
                if (used[e]) {
                    doorAcc[e] += w;
                }
            }
            for (int i = 1; i < pathLen; i++) {
                witherAcc[pathEdge[i]] += w;
            }
            bloodAcc[Long.numberOfTrailingZeros(roomMask[bloodRoom])] += w;
            return true;
        }

        /** How often a plan's draw takes a thing of this chance. */
        private static double leaning(float chance) {
            return (0.01 + chance) * (0.01 + chance);
        }

        /** The draw as a floor, its open dead ends given their kinds where each is likeliest; kept if it scores best. */
        private void propose(int trapLeft, int champLeft, int rare, boolean rows) {
            Plan p = new Plan();
            int[] open = new int[T];
            int m = open(p, open);
            // which open dead ends are not puzzles: every choice of trap, miniboss and rare that leaves each stretch its own
            int[] pick = {-1, -1, -1};
            double most = Double.NEGATIVE_INFINITY;
            int[] left = new int[rowN + 1];
            for (int a = trapLeft > 0 ? 0 : -1; a < (trapLeft > 0 ? m : 0); a++) {
                for (int b = champLeft > 0 ? 0 : -1; b < (champLeft > 0 ? m : 0); b++) {
                    for (int c = rare > 0 ? 0 : -1; c < (rare > 0 ? m : 0); c++) {
                        if (a >= 0 && (a == b || a == c) || b >= 0 && b == c) {
                            continue;
                        }
                        boolean fit = true;
                        if (rows) {
                            for (int g = 0; g <= rowN; g++) {
                                left[g] = freeIn[g] - need[g];
                            }
                            for (int j : new int[]{a, b, c}) {
                                if (j >= 0) {
                                    left[stretch(open[j])]--;
                                }
                            }
                            for (int g = 0; g <= rowN; g++) {
                                fit &= left[g] == 0;
                            }
                        }
                        double gain = gain(open, a, TRAP) + gain(open, b, CHAMPION) + gain(open, c, RARE);
                        if (fit && gain > most) {
                            most = gain;
                            pick = new int[]{a, b, c};
                        }
                    }
                }
            }
            for (int k = 0; k < 3; k++) {
                if (pick[k] >= 0) {
                    p.type[tile(open[pick[k]])] = k == 0 ? TRAP : k == 1 ? CHAMPION : RARE;
                }
            }
            double score = score(p);
            // the draws do not order two sixth-column puzzles by their tab rows, so the view has the last word
            if (score > bestScore && p.fits(v)) {
                bestScore = score;
                best = p;
            }
        }

        /** Writes the draw into {@code p} and lists its open dead ends, a puzzle each so far; returns how many. */
        private int open(Plan p, int[] open) {
            p.relaxed = relaxed;
            Arrays.fill(p.type, -1);
            int m = 0;
            for (int i = 0; i < n; i++) {
                boolean end = Long.bitCount(roomMask[i]) == 1 && deg[i] == 1;
                int k = i == bloodRoom ? BLOOD : kType[i] >= 0 ? kType[i] : i == fairyRoom ? FAIRY : end ? PUZZLE : NORMAL;
                if (end && i != bloodRoom && i != entRoom && kType[i] < 0 && (!isCol[i] || relaxed)) {
                    open[m++] = i;
                }
                for (long x = roomMask[i]; x != 0; x &= x - 1) {
                    int t = Long.numberOfTrailingZeros(x);
                    p.mask[t] = roomMask[i];
                    p.type[t] = k;
                }
            }
            System.arraycopy(used, 0, p.door, 0, used.length);
            for (int i = 0; i < pathLen; i++) {
                p.wither[pathEdge[i]] = true;
            }
            return m;
        }

        private double gain(int[] open, int j, int type) {
            if (j < 0) {
                return 0;
            }
            float[] chance = chances.type[tile(open[j])];
            return chance[type] - chance[PUZZLE];
        }

        /** What a floor is expected to get right of the tiles and doors not yet known. */
        private double score(Plan p) {
            double s = 0;
            for (int t = 0; t < T; t++) {
                if (chances.known[t] || t % W >= cols || t / W >= rows) {
                    continue;
                }
                long m = p.mask[t];
                double room = m == 0 ? 1 - chances.exists[t] : chances.rooms.getOrDefault(m, 0f);
                s += room + (m == 0 ? room : chances.type[t][p.type[t]]);
                if (Long.bitCount(m) > 1 && Long.numberOfTrailingZeros(m) == t) {
                    s += room;
                }
                if (last != null && last.mask[t] == m && last.type[t] == p.type[t]) {
                    s += STAY_WORTH;
                }
            }
            for (int e = 0; e < 2 * T; e++) {
                if (p.door[e] && v.edge[e] == E_UNKNOWN) {
                    s += DOOR_WORTH * chances.door[e];
                }
            }
            return s;
        }

        private int tile(int room) {
            return Long.numberOfTrailingZeros(roomMask[room]);
        }

        /** How many of the puzzles the tab places come before a room in the tab's order. */
        private int stretch(int room) {
            int t = tile(room);
            int g = 0;
            while (g < rowN && rowTile[g] % W * W + rowTile[g] / W < t % W * W + t / W) {
                g++;
            }
            return g;
        }

        private static double choose(int n, int k) {
            double c = 1;
            for (int i = 0; i < k; i++) {
                c = c * (n - i) / (i + 1);
            }
            return c;
        }

        private int stepsTo(int room, int tile) {
            return steps[room] + Math.abs(tile % W - entry[room] % W) + Math.abs(tile / W - entry[room] / W);
        }

        /** Sets {@link #steps} and {@link #entry} of a room entered by tile {@code in} and of the rooms its doors lead on to. */
        private void reach(int room, int in, int at) {
            steps[room] = at;
            entry[room] = in;
            for (long m = roomMask[room]; m != 0; m &= m - 1) {
                int u = Long.numberOfTrailingZeros(m);
                for (int d = 0; d < 4; d++) {
                    int o = nb[u][d];
                    if (o >= 0 && used[ne[u][d]] && steps[roomAt[o]] < 0) {
                        from[roomAt[o]] = room;
                        via[roomAt[o]] = ne[u][d];
                        reach(roomAt[o], o, stepsTo(room, u) + 1);
                    }
                }
            }
        }

        /** Whether a room can take one more door, through the edge from its tile {@code from} to {@code to}. */
        private boolean takes(int room, int from, int to) {
            if (isCol[room]) {
                return deg[room] == 0 && to == from - 1;
            }
            if (room == entRoom) {
                // its door may not be scanned yet: it leads straight in, away from the edge
                int back = opposite(from, to);
                return deg[room] == 0 && (back < 0 || back % W >= mainCols);
            }
            int doorways = room < wholeN ? wholeDoors[room] : 0;
            if (doorways != 0 && deg[room] > 0) {
                int back = opposite(from, to);
                boolean across = back >= 0 && used[edgeOf(from, back)];
                if (deg[room] >= RoomDoorways.count(doorways) || doorways == RoomDoorways.STRAIGHT && !across
                        || doorways == RoomDoorways.CORNER && across) {
                    return false;
                }
            }
            int k = kType[room];
            return room != bloodRoom && (deg[room] == 0 || k <= NORMAL || k == FAIRY);
        }

        /** The tile on the other side of {@code from} than its neighbor {@code to}, -1 off the grid. */
        private int opposite(int from, int to) {
            int d = 0;
            while (nb[from][d] != to) {
                d++;
            }
            return nb[from][(d + 2) % 4];
        }

        private int find(int a) {
            while (parent[a] != a) {
                parent[a] = parent[parent[a]];
                a = parent[a];
            }
            return a;
        }

        private void link(int e) {
            int a = roomAt[e / 2];
            int b = roomAt[(e & 1) == 0 ? e / 2 + 1 : e / 2 + W];
            parent[find(a)] = find(b);
            deg[a]++;
            deg[b]++;
        }

        Result result() {
            Result res = new Result();
            res.samples = accepted;
            res.relaxed = relaxed;
            long taken = 0;
            for (int i = 0; i < wholeN; i++) {
                taken |= wholeMask[i];
                for (long x = wholeMask[i]; x != 0; x &= x - 1) {
                    int t = Long.numberOfTrailingZeros(x);
                    res.known[t] = true;
                    res.exists[t] = 1;
                    res.roomMask[t] = wholeMask[i];
                    res.roomChance[t] = 1;
                    res.guess[t] = wholeType[i];
                    if (wholeType[i] >= 0) {
                        res.type[t][wholeType[i]] = 1;
                    }
                }
            }
            if (accepted == 0 || total <= 0) {
                return res;
            }
            for (int t = 0; t < T; t++) {
                if (res.known[t]) {
                    continue;
                }
                float sum = 0;
                int best = -1;
                for (int k = 0; k < TYPES; k++) {
                    res.type[t][k] = (float) (typeAcc[t][k] / total);
                    sum += res.type[t][k];
                    if (res.type[t][k] > 0 && (best < 0 || res.type[t][k] > res.type[t][best])) {
                        best = k;
                    }
                }
                res.exists[t] = Math.min(1, sum);
                res.guess[t] = sum >= 0.5f ? best : -1;
                res.blood[t] = (float) (bloodAcc[t] / total);
            }
            for (int i = 0; i < T; i++) {
                res.between[i] = (float) (betweenAcc[i] / total);
            }
            for (int e = 0; e < 2 * T; e++) {
                res.door[e] = (float) (doorAcc[e] / total);
                res.wither[e] = (float) (witherAcc[e] / total);
            }
            // the likeliest rooms that do not overlap, likeliest first
            List<Map.Entry<Long, double[]>> rooms = new ArrayList<>(maskAcc.entrySet());
            rooms.sort((a, b) -> b.getValue()[0] != a.getValue()[0] ? Double.compare(b.getValue()[0], a.getValue()[0])
                    : Long.compare(a.getKey(), b.getKey()));
            for (Map.Entry<Long, double[]> en : rooms) {
                long m = en.getKey();
                res.rooms.put(m, (float) (en.getValue()[0] / total));
                if ((m & taken) != 0) {
                    continue;
                }
                taken |= m;
                for (long x = m; x != 0; x &= x - 1) {
                    int t = Long.numberOfTrailingZeros(x);
                    res.roomMask[t] = res.guess[t] < 0 ? 0 : m;
                    res.roomChance[t] = (float) (en.getValue()[0] / total);
                }
            }
            for (int t = 0; t < T; t++) {
                if (res.guess[t] >= 0 && res.roomMask[t] == 0) {
                    res.roomMask[t] = 1L << t;
                }
                if (!res.known[t] && Long.bitCount(res.roomMask[t]) > 1) {
                    res.guess[t] = NORMAL;
                }
            }
            return res;
        }
    }
}
