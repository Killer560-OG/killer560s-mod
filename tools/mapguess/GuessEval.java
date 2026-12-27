import com.killer560.hub.livemap.predict.LayoutGuesser;
import com.killer560.hub.livemap.predict.LayoutGuesser.Result;
import com.killer560.hub.livemap.predict.LayoutGuesser.View;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * Scores the mod's layout guess on logged floors: each floor is opened room by room through its doors, and at the start
 * and at 25, 50 and 75% of its rooms opened the guess for everything still unopened is compared with the real floor. The
 * tab's puzzle rows are given the way Hypixel lists them: map order, column by column, opened ones named.
 *
 * <pre>
 * javac -d OUT src/main/java/com/killer560/hub/livemap/predict/LayoutGuesser.java tools/mapguess/GuessEval.java
 * java -cp OUT GuessEval tools/mapguess/layouts.txt [H|T|A] [draws] [tries] [max floors of one kind]
 * </pre>
 * H scores the held-out fifth (the numbers to quote), T the floors the tables in LayoutGuesser were counted on.
 * layouts.txt: one floor a line, {@code floor|H or T|rooms|doors}; a room is its type letter and its tiles (column, row);
 * a door is its grid cell (0-a, 0-a) and kind.
 */
public final class GuessEval {
    private static final int W = LayoutGuesser.W;
    private static final int T = LayoutGuesser.T;
    private static final String LETTERS = "NPTCBFRE";
    private static final String[] LEVELS = {"start", "25%", "50%", "75%"};

    private static final class Floor {
        String name;
        String line;
        boolean held;
        int num;
        int cols;
        int rows;
        int n;
        long[] mask = new long[T];
        int[] type = new int[T];
        int[] roomAt = new int[T];
        boolean[] door = new boolean[2 * T];
        int[] kind = new int[2 * T];
        int entrance = -1;
        int blood = -1;
    }

    private static final class Score {
        int floors;
        int tiles;
        int typeHit;
        int baseHit;
        int stub;
        int stubHit;
        int shapeHit;
        int special;
        int specialHit;
        int blood;
        int bloodHit;
        int bloodFar;
        int bloodFarHit;
        int none;
        int relaxed;
        long nanos;
        int[] calN = new int[4];
        int[] calHit = new int[4];
        // the picture of the floor
        int picTiles;
        int picShape;
        int picType;
        int picRooms;
        int picRoomHit;
        int picBig;
        int picBigHit;
        int picBigDrawn;
        int picDoors;
        int picDoorHit;
        int picDoorDrawn;
        int picCountsOff;
        int misfit;
        int changed;
        long planNanos;
    }

    public static void main(String[] args) throws Exception {
        String split = args.length > 1 ? args[1] : "H";
        int draws = args.length > 2 ? Integer.parseInt(args[2]) : 300;
        int tries = args.length > 3 ? Integer.parseInt(args[3]) : 4000;
        int cap = args.length > 4 ? Integer.parseInt(args[4]) : Integer.MAX_VALUE;
        Map<String, Score[]> table = new TreeMap<>();
        Map<String, Integer> seen = new TreeMap<>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank()) {
                continue;
            }
            Floor f = parse(line);
            if (f == null || (!split.equals("A") && f.held != split.equals("H"))) {
                continue;
            }
            String group = f.num == 0 ? "E" : "F" + f.num;
            if (seen.merge(group, 1, Integer::sum) > cap) {
                continue;
            }
            Score[] scores = table.computeIfAbsent(group, k -> new Score[]{new Score(), new Score(), new Score(), new Score()});
            play(f, scores, draws, tries, line.hashCode());
        }
        System.out.println("split " + split + ", " + draws + " draws, " + tries + " tries");
        System.out.println("floor level floors tiles | type% (all-normal%) | on ?-tiles% | room shape% | specials% | blood% (n) |"
                + " blood, door unseen% (n) | sure>=90%: right% (n) | 70-90 | 50-70 | <50 | no guess | loosened | ms");
        for (Map.Entry<String, Score[]> en : table.entrySet()) {
            for (int lv = 0; lv < 4; lv++) {
                Score s = en.getValue()[lv];
                StringBuilder sb = new StringBuilder(String.format("%-3s %-5s %4d %6d | %5.1f (%5.1f) | %5.1f | %5.1f | %5.1f | %5.1f (%d) | %5.1f (%d)",
                        en.getKey(), LEVELS[lv], s.floors, s.tiles, pct(s.typeHit, s.tiles), pct(s.baseHit, s.tiles),
                        pct(s.stubHit, s.stub), pct(s.shapeHit, s.tiles), pct(s.specialHit, s.special),
                        pct(s.bloodHit, s.blood), s.blood, pct(s.bloodFarHit, s.bloodFar), s.bloodFar));
                for (int b = 3; b >= 0; b--) {
                    sb.append(String.format(" | %5.1f (%d)", pct(s.calHit[b], s.calN[b]), s.calN[b]));
                }
                sb.append(String.format(" | %d | %d | %.1f", s.none, s.relaxed, s.floors == 0 ? 0 : s.nanos / 1e6 / s.floors));
                System.out.println(sb);
            }
        }
        System.out.println();
        System.out.println("the drawn floor | tiles in the right shape% | type right% | rooms exactly right% | big rooms exactly right% |"
                + " big rooms a floor, drawn (real) | doors right% of real, of drawn | floors with the wrong number of a special%");
        for (Map.Entry<String, Score[]> en : table.entrySet()) {
            for (int lv = 0; lv < 4; lv++) {
                Score s = en.getValue()[lv];
                System.out.println(String.format("%s %s misfit %d, tiles changed since the level before %.1f, plan ms %.0f", en.getKey(), LEVELS[lv], s.misfit,
                        (double) s.changed / Math.max(1, s.floors), s.planNanos / 1e6 / Math.max(1, s.floors)));
                System.out.println(String.format("%-3s %-5s | %5.1f | %5.1f | %5.1f | %5.1f | %.2f (%.2f) | %5.1f %5.1f | %5.1f", en.getKey(),
                        LEVELS[lv], pct(s.picShape, s.picTiles), pct(s.picType, s.picTiles), pct(s.picRoomHit, s.picRooms),
                        pct(s.picBigHit, s.picBig), (double) s.picBigDrawn / s.floors, (double) s.picBig / s.floors,
                        pct(s.picDoorHit, s.picDoors), pct(s.picDoorHit, s.picDoorDrawn), pct(s.picCountsOff, s.floors)));
            }
        }
    }

    /** Scores one picture of the floor's unopened part: each tile's room and type, and the doors ({@code doors} null: none). */
    private static void picture(Floor f, boolean[] open, Score s, long[] mask, int[] type, boolean[] doors) {
        int[] counts = new int[LayoutGuesser.TYPES];
        for (int t = 0; t < T; t++) {
            int id = f.roomAt[t];
            if (t % W >= f.cols || t / W >= f.rows || id >= 0 && open[id]) {
                continue;
            }
            s.picTiles++;
            s.picShape += mask[t] == (id < 0 ? 0 : f.mask[id]) ? 1 : 0;
            s.picType += type[t] == (id < 0 ? -1 : f.type[id]) ? 1 : 0;
            if (mask[t] != 0 && Long.numberOfTrailingZeros(mask[t]) == t) {
                s.picBigDrawn += Long.bitCount(mask[t]) > 1 ? 1 : 0;
                counts[type[t]]++;
            }
        }
        for (int id = 0; id < f.n; id++) {
            if (open[id]) {
                continue;
            }
            boolean hit = mask[Long.numberOfTrailingZeros(f.mask[id])] == f.mask[id];
            boolean big = Long.bitCount(f.mask[id]) > 1;
            counts[f.type[id]]--;
            s.picRooms++;
            s.picRoomHit += hit ? 1 : 0;
            s.picBig += big ? 1 : 0;
            s.picBigHit += big && hit ? 1 : 0;
        }
        boolean off = false;
        for (int k = LayoutGuesser.PUZZLE; k < LayoutGuesser.RARE; k++) {
            off |= counts[k] != 0;
        }
        s.picCountsOff += off ? 1 : 0;
        for (int e = 0; e < 2 * T; e++) {
            int a = f.roomAt[e / 2];
            int b = f.door[e] ? f.roomAt[(e & 1) == 0 ? e / 2 + 1 : e / 2 + W] : -1;
            boolean real = f.door[e] && !open[a] && !open[b];
            boolean known = f.door[e] && !real;
            boolean drawn = doors != null && doors[e] && !known;
            s.picDoors += real ? 1 : 0;
            s.picDoorDrawn += drawn ? 1 : 0;
            s.picDoorHit += real && drawn ? 1 : 0;
        }
    }

    private static double pct(int a, int b) {
        return b == 0 ? 0 : 100.0 * a / b;
    }

    private static int digit(char c) {
        return c <= '9' ? c - '0' : c - 'a' + 10;
    }

    private static Floor parse(String line) {
        String[] p = line.split("\\|");
        Floor f = new Floor();
        f.name = p[0];
        f.line = line;
        f.held = p[1].equals("H");
        f.num = p[0].equals("E") ? 0 : p[0].charAt(1) - '0';
        int[][] size = {{4, 4}, {4, 5}, {5, 5}, {5, 5}, {6, 5}, {6, 6}, {6, 6}, {6, 6}};
        f.cols = size[f.num][0];
        f.rows = size[f.num][1];
        java.util.Arrays.fill(f.roomAt, -1);
        for (String r : p[2].split(";")) {
            int id = f.n++;
            f.type[id] = LETTERS.indexOf(r.charAt(0));
            for (int i = 1; i < r.length(); i += 2) {
                int t = digit(r.charAt(i)) + digit(r.charAt(i + 1)) * W;
                f.mask[id] |= 1L << t;
                f.roomAt[t] = id;
            }
            if (f.type[id] == LayoutGuesser.ENTRANCE) {
                f.entrance = id;
            } else if (f.type[id] == LayoutGuesser.BLOOD) {
                f.blood = id;
            }
        }
        String d = p.length > 3 ? p[3] : "";
        for (int i = 0; i + 2 < d.length(); i += 3) {
            int gx = digit(d.charAt(i));
            int gz = digit(d.charAt(i + 1));
            int t = gx / 2 + gz / 2 * W;
            f.door[gx % 2 == 1 ? LayoutGuesser.east(t) : LayoutGuesser.south(t)] = true;
        }
        if (f.entrance < 0 || f.blood < 0) {
            return null;
        }
        // door kinds as the map item colors them: the walk from the entrance to blood is the wither doors
        int[] from = new int[f.n];
        int[] via = new int[f.n];
        java.util.Arrays.fill(from, -2);
        from[f.entrance] = -1;
        List<Integer> queue = new ArrayList<>(List.of(f.entrance));
        for (int q = 0; q < queue.size(); q++) {
            int a = queue.get(q);
            for (int e = 0; e < 2 * T; e++) {
                if (!f.door[e]) {
                    continue;
                }
                int x = f.roomAt[e / 2];
                int y = f.roomAt[(e & 1) == 0 ? e / 2 + 1 : e / 2 + W];
                int b = x == a ? y : y == a ? x : -1;
                if (b >= 0 && from[b] == -2) {
                    from[b] = a;
                    via[b] = e;
                    queue.add(b);
                }
            }
        }
        if (from[f.blood] == -2) {
            return null;
        }
        for (int e = 0; e < 2 * T; e++) {
            f.kind[e] = f.door[e] ? LayoutGuesser.E_DOOR : 0;
        }
        f.kind[via[f.blood]] = LayoutGuesser.E_BLOOD;
        for (int a = from[f.blood]; a != f.entrance; a = from[a]) {
            f.kind[via[a]] = from[a] == f.entrance ? LayoutGuesser.E_ENTRANCE : LayoutGuesser.E_WITHER;
        }
        return f;
    }

    private static int[] sides(Floor f, int t) {
        int c = t % W;
        int r = t / W;
        return new int[]{c + 1 < f.cols ? t + 1 : -1, r + 1 < f.rows ? t + W : -1, c > 0 ? t - 1 : -1, r > 0 ? t - W : -1};
    }

    private static void play(Floor f, Score[] scores, int draws, int tries, long seed) {
        SplittableRandom rnd = new SplittableRandom(seed);
        boolean[] open = new boolean[f.n];
        open[f.entrance] = true;
        int opened = 1;
        int level = 0;
        LayoutGuesser.Plan plan = null;
        while (level < 4) {
            double need = new double[]{0, 0.25, 0.5, 0.75}[level] * f.n;
            if (opened >= Math.max(1, need)) {
                plan = score(f, open, scores[level++], draws, tries, seed, plan);
                continue;
            }
            List<Integer> next = new ArrayList<>();
            for (int e = 0; e < 2 * T; e++) {
                if (f.door[e]) {
                    int a = f.roomAt[e / 2];
                    int b = f.roomAt[(e & 1) == 0 ? e / 2 + 1 : e / 2 + W];
                    if (open[a] != open[b]) {
                        next.add(open[a] ? b : a);
                    }
                }
            }
            if (next.isEmpty()) {
                return;
            }
            open[next.get(rnd.nextInt(next.size()))] = true;
            opened++;
        }
    }

    private static LayoutGuesser.Plan score(Floor f, boolean[] open, Score s, int draws, int tries, long seed,
                                            LayoutGuesser.Plan last) {
        View v = new View(f.num, f.cols, f.rows);
        boolean[] stub = new boolean[T];
        boolean bloodDoorSeen = false;
        StringBuilder tab = new StringBuilder();
        for (int i = 0; i < T; i++) {
            int id = f.roomAt[i % W * W + i / W];
            if (id >= 0 && f.type[id] == LayoutGuesser.PUZZLE) {
                tab.append(open[id] ? 'N' : '?');
            }
        }
        for (int id = 0; id < f.n; id++) {
            if (!open[id]) {
                continue;
            }
            int[] tiles = new int[Long.bitCount(f.mask[id])];
            int k = 0;
            for (long x = f.mask[id]; x != 0; x &= x - 1) {
                tiles[k++] = Long.numberOfTrailingZeros(x);
            }
            v.addRoom(f.type[id], -1, true, tiles);
            for (int t : tiles) {
                for (int o : sides(f, t)) {
                    if (o < 0) {
                        continue;
                    }
                    int e = LayoutGuesser.edgeOf(t, o);
                    v.edge[e] = f.roomAt[o] == id ? LayoutGuesser.E_JOIN : f.door[e] ? f.kind[e] : LayoutGuesser.E_WALL;
                    if (f.door[e] && !open[f.roomAt[o]]) {
                        stub[o] = true;
                        bloodDoorSeen |= f.kind[e] == LayoutGuesser.E_BLOOD;
                    }
                }
            }
        }
        v.tab(tab.toString());
        for (int t = 0; t < T; t++) {
            if (stub[t]) {
                v.room[t] = LayoutGuesser.STUB;
            }
        }
        long t0 = System.nanoTime();
        Result res = LayoutGuesser.guess(v, seed, draws, tries);
        s.nanos += System.nanoTime() - t0;
        s.floors++;
        s.none += res.samples == 0 ? 1 : 0;
        if (res.samples == 0 && System.getProperty("mapguess.debug") != null) {
            System.out.println("NO GUESS " + f.name + " opened=" + java.util.Arrays.toString(open) + " " + f.line);
        }
        s.relaxed += res.relaxed && res.samples > 0 ? 1 : 0;
        t0 = System.nanoTime();
        LayoutGuesser.Plan plan = LayoutGuesser.plan(v, res, seed, draws, tries, last);
        s.planNanos += System.nanoTime() - t0;
        if (plan == null || Boolean.getBoolean("plan.off")) {
            picture(f, open, s, res.roomMask, res.guess, null);
        } else {
            int[] shown = new int[T];
            for (int t = 0; t < T; t++) {
                shown[t] = plan.shown(res, t);
            }
            picture(f, open, s, plan.mask, shown, plan.door);
            s.misfit += plan.fits(v) ? 0 : 1;
            if (!plan.fits(v) && System.getProperty("mapguess.debug") != null) {
                System.out.println("MISFIT " + f.name + " relaxed=" + res.relaxed + " " + java.util.Arrays.toString(plan.mask)
                        + " door=" + java.util.Arrays.toString(plan.door) + " type=" + java.util.Arrays.toString(plan.type)
                        + " room=" + java.util.Arrays.toString(v.room) + " edge=" + java.util.Arrays.toString(v.edge)
                        + " p=" + v.puzzles + " rows=" + java.util.Arrays.toString(v.roomRow) + " types=" + java.util.Arrays.toString(v.roomType));
            }
            for (int t = 0; last != null && t < T; t++) {
                s.changed += plan.mask[t] != last.mask[t] || plan.type[t] != last.type[t] ? 1 : 0;
            }
        }
        for (int t = 0; t < T; t++) {
            if (t % W >= f.cols || t / W >= f.rows) {
                continue;
            }
            int id = f.roomAt[t];
            if (id >= 0 && open[id]) {
                continue;
            }
            int truth = id < 0 ? -1 : f.type[id];
            boolean hit = res.guess[t] == truth;
            s.tiles++;
            s.typeHit += hit ? 1 : 0;
            s.baseHit += truth == LayoutGuesser.NORMAL ? 1 : 0;
            s.shapeHit += res.roomMask[t] == (id < 0 ? 0 : f.mask[id]) ? 1 : 0;
            if (stub[t]) {
                s.stub++;
                s.stubHit += hit ? 1 : 0;
            }
            if (truth > LayoutGuesser.NORMAL) {
                s.special++;
                s.specialHit += hit ? 1 : 0;
            }
            if (res.guess[t] >= 0) {
                float c = res.typeChance(t);
                int b = c >= 0.9f ? 3 : c >= 0.7f ? 2 : c >= 0.5f ? 1 : 0;
                s.calN[b]++;
                s.calHit[b] += hit ? 1 : 0;
            }
        }
        if (!open[f.blood]) {
            boolean hit = res.bloodTile() == Long.numberOfTrailingZeros(f.mask[f.blood]);
            s.blood++;
            s.bloodHit += hit ? 1 : 0;
            if (!bloodDoorSeen) {
                s.bloodFar++;
                s.bloodFarHit += hit ? 1 : 0;
            }
        }
        return plan;
    }
}
