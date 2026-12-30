package com.killer560.hub.livemap.predict;

import java.util.Arrays;

import static com.killer560.hub.livemap.predict.LayoutGuesser.BLOOD;
import static com.killer560.hub.livemap.predict.LayoutGuesser.CHAMPION;
import static com.killer560.hub.livemap.predict.LayoutGuesser.NORMAL;
import static com.killer560.hub.livemap.predict.LayoutGuesser.PUZZLE;
import static com.killer560.hub.livemap.predict.LayoutGuesser.RARE;
import static com.killer560.hub.livemap.predict.LayoutGuesser.T;
import static com.killer560.hub.livemap.predict.LayoutGuesser.TRAP;

/**
 * What a map paints of a guess, always part of a floor that can exist beside the facts as they are now: the plan less
 * whatever they rule out, so it also holds for a plan made before the last room opened. A puzzle, trap, miniboss,
 * blood, rare or entrance room has one door, no two of them are joined, no special is used up twice and every painted
 * room hangs on a door back to a known one.
 */
public final class PlanPicture {

    private static final int[] SPECIALS = {CHAMPION, TRAP, PUZZLE};
    private static final int[] NONE = {};
    /** An even bet: on held-out floors (tools/mapguess) a tile below it is more often a plain room. */
    public static final float SPECIAL_BET = 0.5f;

    /** Per tile: the tiles of the painted room, 0 none. */
    public final long[] mask = new long[T];
    /** Per tile: its room's painted type, -1 none. */
    public final int[] type = new int[T];
    /** Per edge: a guessed door to paint. */
    public final boolean[] door = new boolean[2 * T];
    private final int[][] split = new int[T][];
    private final float[] special = new float[T];
    private final int[][] likely = new int[T][];

    private PlanPicture() {
        Arrays.fill(type, -1);
        Arrays.fill(split, NONE);
        Arrays.fill(likely, NONE);
    }

    /**
     * The kinds side by side on a guessed one-tile room, empty for one color. {@code shown}: the map shows the room. Not
     * shown, it takes puzzle, trap and miniboss being at least {@code bet} between them.
     */
    public int[] split(int t, boolean shown, float bet) {
        return shown ? likely[t] : special[t] >= bet ? split[t] : NONE;
    }

    /** The kinds to mark on a guessed one-tile room: none unless puzzle, trap or miniboss is at least {@code bet} between
     *  them, else each that is still possible. A kind the floor has used up has no chance left. */
    public static int[] undecided(float[] chance, float bet) {
        float sum = chance[PUZZLE] + chance[TRAP] + chance[CHAMPION];
        return sum < bet ? NONE : Arrays.stream(SPECIALS).filter(kind -> chance[kind] >= sum * 0.05f).toArray();
    }

    private static boolean oneDoor(int type) {
        return type > NORMAL && type != LayoutGuesser.FAIRY;
    }

    public static PlanPicture of(LayoutGuesser.View v, LayoutGuesser.Result res, LayoutGuesser.Plan plan) {
        PlanPicture p = new PlanPicture();
        long[] known = new long[T];
        for (int t = 0; t < T; t++) {
            if (v.room[t] >= 0) {
                known[v.room[t]] |= 1L << t;
            }
        }
        // one node a room: a known room by its id's first tile, a guessed one by its own
        int[] node = new int[T];
        boolean[] guessed = new boolean[T];
        for (int t = 0; t < T; t++) {
            node[t] = v.room[t] >= 0 ? Long.numberOfTrailingZeros(known[v.room[t]]) : t;
        }
        // the unopened side of the blood door the map shows is the Blood Room, whatever the guess had there
        int blood = -1;
        for (int e = 0; e < 2 * T; e++) {
            if (v.edge[e] == LayoutGuesser.E_BLOOD && other(e) < T && v.room[e / 2] >= 0 != v.room[other(e)] >= 0) {
                blood = v.room[e / 2] >= 0 ? other(e) : e / 2;
            }
        }
        for (int t = 0; t < T; t++) {
            long m = plan.mask[t];
            if (m == 0 || guessed[t] || v.room[t] >= 0 || v.room[t] == LayoutGuesser.NONE || !holds(v, known, m, plan.type[t])
                    || blood >= 0 && (m >> blood & 1) != 0 && m != 1L << blood) {
                continue;
            }
            // a room partly known by sight is one room with its known tiles
            int root = t;
            for (long x = m; x != 0; x &= x - 1) {
                int u = Long.numberOfTrailingZeros(x);
                root = v.room[u] >= 0 ? node[u] : root;
            }
            for (long x = m; x != 0; x &= x - 1) {
                int u = Long.numberOfTrailingZeros(x);
                if (v.room[u] < 0) {
                    guessed[u] = true;
                    node[u] = root;
                    p.mask[u] = m;
                }
            }
        }
        if (blood >= 0) {
            guessed[blood] = true;
            node[blood] = blood;
            p.mask[blood] = 1L << blood;
        }
        int[] deg = new int[T];
        for (int e = 0; e < 2 * T; e++) {
            if (v.edge[e] >= LayoutGuesser.E_DOOR && other(e) < T) {
                deg[node[e / 2]]++;
                deg[node[other(e)]]++;
            }
        }
        // whether a node takes one door at most
        boolean[] end = new boolean[T];
        for (int t = 0; t < T; t++) {
            if (v.room[t] >= 0) {
                end[node[t]] = oneDoor(v.roomType[v.room[t]]);
            } else if (guessed[t]) {
                end[node[t]] |= t == blood || Long.bitCount(p.mask[t]) == 1 && oneDoor(plan.type[t]);
            }
        }
        boolean[] door = new boolean[2 * T];
        for (int e = 0; e < 2 * T; e++) {
            int a = e / 2;
            int b = other(e);
            if (!plan.door[e] || v.edge[e] != LayoutGuesser.E_UNKNOWN || b >= T
                    || !(guessed[a] || v.room[a] >= 0) || !(guessed[b] || v.room[b] >= 0) || node[a] == node[b]) {
                continue;
            }
            int na = node[a];
            int nb = node[b];
            if (end[na] && deg[na] > 0 || end[nb] && deg[nb] > 0 || end[na] && end[nb]) {
                continue;
            }
            door[e] = true;
            deg[na]++;
            deg[nb]++;
        }
        // only what hangs on a door back to something the map shows
        boolean[] reached = new boolean[T];
        for (int t = 0; t < T; t++) {
            if (v.room[t] >= 0 || v.room[t] == LayoutGuesser.STUB) {
                reached[node[t]] = true;
            }
        }
        for (boolean again = true; again; ) {
            again = false;
            for (int e = 0; e < 2 * T; e++) {
                int b = other(e);
                if (b < T && (door[e] || v.edge[e] >= LayoutGuesser.E_DOOR) && reached[node[e / 2]] != reached[node[b]]) {
                    reached[node[e / 2]] = true;
                    reached[node[b]] = true;
                    again = true;
                }
            }
        }
        // the specials the facts have used, then each painted one counts too
        int[] left = {0, v.puzzles < 0 ? T : v.puzzles, 1, 1, 1};
        for (int id = 0; id < v.rooms; id++) {
            int k = v.roomType[id];
            if (known[id] != 0 && k > NORMAL && k <= BLOOD) {
                left[k]--;
            }
        }
        left[BLOOD] = blood >= 0 ? 0 : left[BLOOD];
        // a strip is a maybe: only the facts rule a kind out of one
        int[] open = left.clone();
        boolean[] counted = new boolean[T];
        for (int t = 0; t < T; t++) {
            if (!guessed[t] || !reached[node[t]]) {
                p.mask[t] = 0;
                continue;
            }
            int k = plan.type[t];
            // a special kind is painted only once it is at least an even bet, but the floor's one Blood Room always
            if (k > NORMAL && k != BLOOD && res.type[t][k] < 0.5f || oneDoor(k) && deg[node[t]] > 1) {
                k = NORMAL;
            }
            if (k > NORMAL && k <= BLOOD && v.room[node[t]] < 0 && !counted[node[t]]) {
                counted[node[t]] = true;
                k = left[k]-- > 0 ? k : NORMAL;
            }
            p.type[t] = t == blood ? BLOOD : k;
        }
        for (int e = 0; e < 2 * T; e++) {
            p.door[e] = door[e] && reached[node[e / 2]];
        }
        for (int t = 0; t < T; t++) {
            int k = p.type[t] < 0 ? -1 : plan.type[t];
            boolean dead = k >= 0 && t != blood && Long.bitCount(p.mask[t]) == 1 && deg[node[t]] <= 1 && (k >= PUZZLE && k <= CHAMPION || k == RARE);
            if (!dead) {
                continue;
            }
            float[] chance = res.type[t];
            p.special[t] = chance[PUZZLE] + chance[TRAP] + chance[CHAMPION];
            p.split[t] = Arrays.stream(undecided(chance, 0)).filter(s -> open[s] > 0).toArray();
            int g = res.guess[t];
            if (g >= PUZZLE && g <= CHAMPION) {
                float half = res.typeChance(t) / 2;
                p.likely[t] = Arrays.stream(SPECIALS).filter(s -> open[s] > 0).filter(s -> chance[s] >= half).toArray();
            }
        }
        // a single strip looks like the solid room, so it counts as one
        for (int t = 0; t < T; t++) {
            int[] kinds = p.split(t, v.room[t] == LayoutGuesser.STUB, SPECIAL_BET);
            if (kinds.length == 1 && p.type[t] != kinds[0] && left[kinds[0]]-- <= 0) {
                p.split[t] = p.likely[t] = NONE;
            }
        }
        return p;
    }

    private static int other(int e) {
        return (e & 1) == 0 ? (e / 2 % LayoutGuesser.W == LayoutGuesser.W - 1 ? T : e / 2 + 1) : e / 2 + LayoutGuesser.W;
    }

    /** Whether nothing known contradicts a guessed room lying on {@code m}. */
    private static boolean holds(LayoutGuesser.View v, long[] known, long m, int type) {
        for (long x = m; x != 0; x &= x - 1) {
            int t = Long.numberOfTrailingZeros(x);
            int id = v.room[t];
            if (id == LayoutGuesser.NONE || id >= 0 && (v.roomWhole[id] || (known[id] & ~m) != 0 || v.roomType[id] != type)) {
                return false;
            }
            for (int d = 0; d < 2; d++) {
                int e = 2 * t + d;
                int o = other(e);
                if (o < T) {
                    int st = v.edge[e];
                    if ((m >> o & 1) != 0 ? st != LayoutGuesser.E_UNKNOWN && st != LayoutGuesser.E_JOIN : st == LayoutGuesser.E_JOIN) {
                        return false;
                    }
                }
            }
            if (t % LayoutGuesser.W > 0 && (m >> (t - 1) & 1) == 0 && v.edge[2 * (t - 1)] == LayoutGuesser.E_JOIN
                    || t >= LayoutGuesser.W && (m >> (t - LayoutGuesser.W) & 1) == 0 && v.edge[2 * (t - LayoutGuesser.W) + 1] == LayoutGuesser.E_JOIN) {
                return false;
            }
        }
        return true;
    }
}
