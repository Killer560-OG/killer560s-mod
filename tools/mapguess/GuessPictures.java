import com.killer560.hub.livemap.predict.LayoutGuesser;
import com.killer560.hub.livemap.predict.LayoutGuesser.Plan;
import com.killer560.hub.livemap.predict.LayoutGuesser.Result;
import com.killer560.hub.livemap.predict.LayoutGuesser.View;
import com.killer560.hub.livemap.predict.PlanPicture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Sweeps the painted map for pictures no floor can have: every floor is opened one room at a time, and at each step the
 * picture of the new guess, and of the last step's guess over the newly opened room, is checked. Also how often the
 * painted types, doors and strips are right.
 *
 * <pre>
 * javac -d OUT src/main/java/com/killer560/hub/livemap/predict/{LayoutGuesser,LayoutModel,RoomDoorways,PlanPicture}.java tools/mapguess/{GuessEval,GuessPictures}.java
 * java -cp OUT GuessPictures tools/mapguess/layouts.txt [H|T|A] [draws] [plan draws] [max floors]
 * </pre>
 */
public final class GuessPictures {
    private static final int W = LayoutGuesser.W;
    private static final int T = LayoutGuesser.T;
    private static final String[] WHY = {"one-door room with 2+ doors", "two one-door rooms joined", "too many of a special",
            "painted room with no door", "not joined to the entrance"};
    private static final long[] PICTURES = new long[2];
    private static final long[] BAD = new long[2];
    private static final long[][] WHYS = new long[2][WHY.length];
    private static final long[] HIT = new long[8];

    public static void main(String[] args) throws Exception {
        String split = args.length > 1 ? args[1] : "H";
        int draws = args.length > 2 ? Integer.parseInt(args[2]) : LayoutGuesser.DRAWS;
        int pdraws = args.length > 3 ? Integer.parseInt(args[3]) : LayoutGuesser.PLAN_DRAWS;
        int cap = args.length > 4 ? Integer.parseInt(args[4]) : Integer.MAX_VALUE;
        List<GuessEval.Floor> floors = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            GuessEval.Floor f = line.isBlank() ? null : GuessEval.parse(line);
            if (f != null && GuessEval.in(split, f) && floors.size() < cap) {
                floors.add(f);
            }
        }
        var pool = java.util.concurrent.Executors.newFixedThreadPool(Integer.getInteger("threads", 4));
        List<java.util.concurrent.Future<?>> done = new ArrayList<>();
        for (GuessEval.Floor f : floors) {
            done.add(pool.submit(() -> play(f, draws, pdraws)));
        }
        for (var d : done) {
            d.get();
        }
        pool.shutdown();
        System.out.println(floors.size() + " floors, split " + split);
        for (int stale = 0; stale < 2; stale++) {
            System.out.print((stale == 0 ? "new guess" : "last step's guess over the newly opened room") + ": "
                    + BAD[stale] + " of " + PICTURES[stale] + " pictures impossible ("
                    + String.format("%.2f", 100.0 * BAD[stale] / Math.max(1, PICTURES[stale])) + "%)");
            for (int i = 0; i < WHY.length; i++) {
                System.out.print("; " + WHY[i] + " " + WHYS[stale][i]);
            }
            System.out.println();
        }
        System.out.println(String.format("painted tiles' type right %.2f%% (%d), painted doors right %.2f%% (%d),"
                        + " strips holding the real kind %.2f%% (%d), real unseen doors painted %.2f%% (%d)",
                pct(0), HIT[1], pct(2), HIT[3], pct(4), HIT[5], pct(6), HIT[7]));
    }

    private static double pct(int i) {
        return 100.0 * HIT[i] / Math.max(1, HIT[i + 1]);
    }

    private static void play(GuessEval.Floor f, int draws, int pdraws) {
        SplittableRandom rnd = new SplittableRandom(f.line.hashCode());
        boolean[] open = new boolean[f.n];
        open[f.entrance] = true;
        Result lastRes = null;
        Plan last = null;
        while (true) {
            View v = GuessEval.view(f, open);
            if (last != null) {
                check(f, open, v, lastRes, last, 1);
            }
            Result res = LayoutGuesser.guess(v, f.line.hashCode(), draws, 20000);
            Plan plan = LayoutGuesser.plan(v, res, f.line.hashCode(), pdraws, 20000, last);
            if (plan != null) {
                check(f, open, v, res, plan, 0);
            }
            lastRes = res;
            last = plan;
            List<Integer> next = new ArrayList<>();
            for (int e = 0; e < 2 * T; e++) {
                if (f.door[e]) {
                    int a = f.roomAt[e / 2];
                    int b = f.roomAt[other(e)];
                    if (open[a] != open[b]) {
                        next.add(open[a] ? b : a);
                    }
                }
            }
            if (next.isEmpty()) {
                return;
            }
            open[next.get(rnd.nextInt(next.size()))] = true;
        }
    }

    private static int other(int e) {
        return (e & 1) == 0 ? e / 2 + 1 : e / 2 + W;
    }

    private static boolean oneDoor(int type) {
        return type > LayoutGuesser.NORMAL && type != LayoutGuesser.FAIRY;
    }

    private static void check(GuessEval.Floor f, boolean[] open, View v, Result res, Plan plan, int stale) {
        PlanPicture p = PlanPicture.of(v, res, plan);
        long[] mask = p.mask;
        int[] type = p.type;
        boolean[] door = p.door;
        int[][] split = new int[T][];
        for (int t = 0; t < T; t++) {
            split[t] = mask[t] == 0 ? new int[0] : p.split(t, v.room[t] == LayoutGuesser.STUB, PlanPicture.SPECIAL_BET);
        }
        // one node a room: an opened one, a painted one, or a bare tile the map shows
        int[] node = new int[T];
        boolean[] room = new boolean[T];
        boolean[] claim = new boolean[T];
        int[] solid = new int[LayoutGuesser.TYPES];
        for (int t = 0; t < T; t++) {
            node[t] = t;
            if (v.room[t] >= 0) {
                int id = f.roomAt[t];
                node[t] = Long.numberOfTrailingZeros(f.mask[id]);
                room[t] = true;
                claim[node[t]] = oneDoor(f.type[id]);
                solid[f.type[id]] += node[t] == t ? 1 : 0;
            } else if (mask[t] != 0) {
                node[t] = Long.numberOfTrailingZeros(mask[t]);
                room[t] = true;
                claim[node[t]] |= oneDoor(type[t]) || split[t].length > 0;
                if (node[t] == t && split[t].length < 2) {
                    solid[split[t].length == 1 ? split[t][0] : type[t]]++;
                }
            } else {
                room[t] = v.room[t] == LayoutGuesser.STUB;
            }
        }
        boolean[] why = new boolean[WHY.length];
        int[] deg = new int[T];
        List<int[]> links = new ArrayList<>();
        for (int e = 0; e < 2 * T; e++) {
            boolean fact = v.edge[e] >= LayoutGuesser.E_DOOR;
            if (e / 2 % W >= f.cols || e / 2 / W >= f.rows || other(e) >= T || !fact && !door[e]) {
                continue;
            }
            int a = node[e / 2];
            int b = node[other(e)];
            deg[a]++;
            deg[b]++;
            links.add(new int[]{a, b});
            why[1] |= claim[a] && claim[b];
        }
        for (int t = 0; t < T; t++) {
            if (room[t] && node[t] == t) {
                why[0] |= claim[t] && deg[t] > 1;
                why[3] |= mask[t] != 0 && deg[t] == 0;
            }
        }
        why[2] = v.puzzles >= 0 && solid[LayoutGuesser.PUZZLE] > v.puzzles || solid[LayoutGuesser.TRAP] > 1
                || solid[LayoutGuesser.CHAMPION] > 1 || solid[LayoutGuesser.BLOOD] > 1;
        boolean[] reached = new boolean[T];
        reached[node[Long.numberOfTrailingZeros(f.mask[f.entrance])]] = true;
        for (boolean again = true; again; ) {
            again = false;
            for (int[] l : links) {
                if (reached[l[0]] != reached[l[1]]) {
                    reached[l[0]] = reached[l[1]] = again = true;
                }
            }
        }
        for (int t = 0; t < T; t++) {
            why[4] |= room[t] && !reached[node[t]];
        }
        synchronized (PICTURES) {
            PICTURES[stale]++;
            boolean bad = false;
            for (int i = 0; i < WHY.length; i++) {
                WHYS[stale][i] += why[i] ? 1 : 0;
                bad |= why[i];
            }
            BAD[stale] += bad ? 1 : 0;
            if (stale == 1) {
                return;
            }
            for (int t = 0; t < T; t++) {
                int id = f.roomAt[t];
                if (mask[t] == 0 || v.room[t] >= 0) {
                    continue;
                }
                HIT[0] += id >= 0 && type[t] == f.type[id] ? 1 : 0;
                HIT[1]++;
                if (split[t].length > 0) {
                    int truth = id < 0 ? -1 : f.type[id];
                    HIT[4] += java.util.Arrays.stream(split[t]).anyMatch(k -> k == truth) ? 1 : 0;
                    HIT[5]++;
                }
            }
            for (int e = 0; e < 2 * T; e++) {
                if (e / 2 % W >= f.cols || e / 2 / W >= f.rows || other(e) >= T || v.edge[e] >= LayoutGuesser.E_DOOR) {
                    continue;
                }
                boolean real = f.door[e] && v.edge[e] == LayoutGuesser.E_UNKNOWN;
                HIT[2] += door[e] && real ? 1 : 0;
                HIT[3] += door[e] ? 1 : 0;
                HIT[6] += door[e] && real ? 1 : 0;
                HIT[7] += real ? 1 : 0;
            }
        }
    }
}
