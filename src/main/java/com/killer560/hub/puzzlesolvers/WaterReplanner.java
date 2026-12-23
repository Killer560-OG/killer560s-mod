package com.killer560.hub.puzzlesolvers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * The Water Board's one solver: the lever clicks that finish a board from the state it is in, whatever that is. A color's
 * door opens or closes each time water enters its outlet, and the board is done when the water has settled with every door
 * open. A search over (lever, tick) clicks: each candidate is judged by running the {@link WaterFlowModel} on to the end,
 * the ones with the fewest clicks still to come go first ({@link #clicksLeft}), and the plan chosen is the fastest that
 * still works with its timed clicks early or late. Every plan it gives is whole: all the clicks that are left, each with
 * its time, also from water that is still running. Asked for a tolerance under the widest margin, it gives up the room past
 * it for a faster board ({@link #polish}). No Minecraft types; runs off-thread with a deadline.
 */
public final class WaterReplanner {

    /** Click times are tried on this grid; the water moves in steps of 5. */
    private static final int GRID = 5;
    private static final int MAX_CLICKS = 9;
    /** Partial plans of one length that get another click per pass of the search. */
    private static final int BEAM = 40;
    /** Of those, at most this many per outcome (doors, wet outlets, when they last moved): the search stays varied. */
    private static final int PER_OUTCOME = 4;
    /** Partial plans of one length kept for later passes. */
    private static final int KEPT = 1000;
    /** Ticks a click still to come counts for when partial plans are compared. */
    private static final int CLICK_COST = 100;
    private static final int HORIZON = 500;
    /** Ticks every timed click may be early or late, widest first: the widest a plan survives is its margin. */
    static final int[] MARGINS = {8, 6, 4, 2};
    public static final int WIDEST = MARGINS[0];
    /** A plan with the widest margin is taken over one with the next unless it is this many ticks slower. */
    private static final int WIDE_COST = 60;
    private static final int WATER = 6;
    private static final int CENTER = 12;
    /** A plan with less margin than this is not one a person can click: a slower one is still looked for. */
    private static final int HUMAN = 4;

    public record Click(int lever, long tick) {
    }

    /**
     * A plan. {@code done} is the tick the last door moves, all being open, or -1 when no clicks were found that finish the
     * board ({@link #NONE}). {@code margin} is how many ticks every timed click may be off, {@code tight} the click that
     * breaks first when it is under the widest (-1: none), and {@code timedFrom} the first click whose time matters (a
     * still board: the one after the water opens; water at rest: the second).
     */
    public record Plan(List<Click> clicks, long done, int margin, int tight, int timedFrom) {
        public boolean ok() { return done >= 0; }
    }

    /** A board part way through a run of the model: the doors still shut (bits 0-4), the outlets with water (bits 5-9) and the tick a door last moved. */
    record Outcome(int state, long moved, long done) {
    }

    /** A partial plan; {@code score} is what it is compared by, lower first. */
    private record Node(List<Click> clicks, Outcome outcome, long score) {
    }

    private final int[] outletCells;
    private final int gateDelay;
    private final long deadline;
    /** True once a newer read of the board is being planned: this search is dropped. */
    private final java.util.function.BooleanSupplier stale;
    /** Least ticks from a click of lever a to one of lever b (the walk between them). */
    private final int[][] gap;
    /** Ticks every timed click may be off in the plans wanted: {@link #WIDEST}, or fewer for a faster board. */
    final int tolerance;
    /** The tolerance, then every one of {@link #MARGINS} under it. */
    private final int[] margins;
    /** Water that is open is shut first and let in anew: the doors do not follow the water that stands. */
    private final boolean fresh;
    /** The board being planned and how its clicks are timed, set by {@link #plan}. */
    private WaterFlowModel board;
    private Outcome boardRoot;
    private boolean rest;
    private boolean still;
    private long first;
    private int[][] left;
    private Plan chosen;
    /** Finished click lists whose margin has been measured. */
    private final List<List<Click>> judged = new ArrayList<>();
    /** The earliest last click by which each end of the water, gates and doors was reached. */
    private final Map<Long, Long> reached = new HashMap<>();
    /** The model every candidate runs on, and how often it was run. */
    private WaterFlowModel scratch;
    private int runs;

    /**
     * @param outletCells model cell index of each outlet, by color ordinal (-1 where the board has none)
     * @param gateDelay   ticks from a click to the water beside its gate ticking
     * @param gap         least ticks from a click of lever a to one of lever b
     */
    public WaterReplanner(int[] outletCells, int gateDelay, int[][] gap, long deadlineNanos) {
        this(outletCells, gateDelay, gap, deadlineNanos, () -> false, false, WIDEST);
    }

    public WaterReplanner(int[] outletCells, int gateDelay, int[][] gap, long deadlineNanos, java.util.function.BooleanSupplier stale,
                          boolean fresh, int tolerance) {
        this.tolerance = tolerance;
        margins = IntStream.concat(IntStream.of(tolerance), IntStream.of(MARGINS).filter(m -> m < tolerance)).filter(m -> m > 0).toArray();
        this.gap = gap;
        this.outletCells = outletCells;
        this.gateDelay = gateDelay;
        this.deadline = deadlineNanos;
        this.stale = stale;
        this.fresh = fresh;
    }

    private boolean expired() {
        return System.nanoTime() > deadline || stale.getAsBoolean();
    }

    private int outlets(WaterFlowModel m) {
        int mask = 0;
        for (int c = 0; c < outletCells.length; c++) {
            int i = outletCells[c];
            if (i >= 0 && m.kind[i] == WaterFlowModel.WATER) mask |= 1 << c;
        }
        return mask;
    }

    /** One tick of {@code m}: each outlet the water newly entered flips its door. */
    private Outcome stepOnce(WaterFlowModel m, Outcome o) {
        m.step();
        int wet = outlets(m);
        int entered = wet & ~(o.state() >> 5);
        return new Outcome((o.state() & 31 ^ entered) | wet << 5, entered == 0 ? o.moved() : m.now(), -1);
    }

    /** Runs {@code m} (consumed) with no more clicks until the water settles. */
    private Outcome rollout(WaterFlowModel m, Outcome o) {
        long end = m.now() + HORIZON;
        int state = o.state();
        long moved = o.moved();
        while (m.busy() && m.now() < end) {
            m.step();
            int wet = outlets(m);
            int entered = wet & ~(state >> 5);
            if (entered != 0) moved = m.now();
            state = (state & 31 ^ entered) | wet << 5;
        }
        return new Outcome(state, moved, !m.busy() && (state & 31) == 0 ? moved : -1);
    }

    /** Runs {@code m} (consumed) through {@code clicks}, then on to the end. */
    private Outcome run(WaterFlowModel m, Outcome o, List<Click> clicks) {
        runs++;
        for (Click c : clicks) {
            while (m.now() < c.tick()) o = stepOnce(m, o);
            m.toggle(c.lever(), gateDelay);
        }
        return rollout(m, o);
    }

    /** Whether {@code clicks} on {@code start} (not changed) open every door of {@code shut} and leave all open. */
    public boolean finishes(WaterFlowModel start, int shut, List<Click> clicks) {
        return run(start.copy(), root(start, shut), clicks).done() >= 0;
    }

    /** Whether {@code clicks} no longer finish the board, on time or all a tick late or early: a live read can be a tick old. */
    public boolean lost(WaterFlowModel start, int shut, List<Click> clicks) {
        for (int late : new int[]{0, 1, -1}) {
            List<Click> moved = new ArrayList<>();
            for (Click c : clicks) moved.add(new Click(c.lever(), Math.max(0, c.tick() + late)));
            if (finishes(start, shut, moved)) return false;
        }
        return true;
    }

    /** Ticks each click after the first water click of {@code clicks} may be early or late; -1 if they do not finish. */
    public int margin(WaterFlowModel start, int shut, List<Click> clicks) {
        if (!finishes(start, shut, clicks)) return -1;
        int from = 0;
        while (from < clicks.size() && clicks.get(from).lever() != WATER) from++;
        return margin(start, root(start, shut), new ArrayList<>(clicks), Math.min(clicks.size(), from + 1), new int[1]);
    }

    /**
     * Whether the doors shut {@code now} ticks after {@code start} was read are {@code live}, give or take the few ticks
     * a door takes to show its move: the water moved them as this search saw it.
     */
    public boolean doorsAt(WaterFlowModel start, int shut, long now, int live) {
        WaterFlowModel m = start.copy();
        Outcome o = root(m, shut);
        while (m.now() < now + DOOR_TICKS) {
            if (m.now() >= now - DOOR_TICKS && (o.state() & 31) == live) return true;
            o = stepOnce(m, o);
        }
        return (o.state() & 31) == live;
    }

    static final int DOOR_TICKS = 8;

    private Outcome root(WaterFlowModel m, int shut) {
        return new Outcome(shut | outlets(m) << 5, m.now(), -1);
    }

    private static boolean waterShut(WaterFlowModel m) {
        int[] cells = m.gates[WATER];
        return cells != null && cells.length > 0 && m.kind[cells[0]] == WaterFlowModel.SOLID;
    }

    /**
     * The plan from {@code start} (not changed) for the doors shut now ({@code shut}, a bit per color), with no click
     * before {@code firstTick}. {@code seeds} are click lists worth trying as they are (the bundled times).
     * <p>The plan is every click that is left, timed, the one with the most room for a late or early click that is not
     * much slower. With the water shut the levers are set first, in any setting, and the water opened after them.
     */
    public Plan plan(WaterFlowModel start, int shut, long firstTick, List<List<Click>> seeds) {
        Outcome root = root(start, shut);
        WaterFlowModel settled = start.copy();
        Outcome idle = rollout(settled, root);
        if (idle.done() >= 0) return new Plan(List.of(), idle.done(), WIDEST, -1, 0); // the water finishes it by itself
        board = start;
        boardRoot = root;
        first = firstTick;
        rest = !start.busy();
        boolean shutWater = waterShut(start);
        still = rest && shutWater;
        scratch = start.copy();
        left = clicksLeft(settled);
        for (List<Click> seed : seeds) add(seed, run(scratch.set(start), root, seed));
        List<List<Click>> starts = List.of(List.of());
        if (shutWater) {
            starts = settings(List.of(), firstTick);
        } else if (fresh) {
            List<Click> close = List.of(new Click(WATER, firstTick));
            run(scratch.set(start), root, close);
            starts = settings(close, scratch.now());
        }
        search(starts);
        if (tolerance < WIDEST && chosen != null && !fresh) polish();
        return chosen == null ? NONE : chosen;
    }

    /** The plan {@link #plan} just gave, or {@code clicks} of another search of the same board where they are the better one here too. */
    public Plan orBetter(Plan plan, List<Click> clicks) {
        if (clicks.isEmpty() || plan.ok() && plan.clicks().isEmpty()) return plan;
        Plan other = judge(clicks);
        return !plan.ok() || better(other, plan) ? other : plan;
    }

    /** No clicks found that finish the board: it is searched again, longer, from where the water is then. */
    public static final Plan NONE = new Plan(List.of(), -1, WIDEST, -1, 0);

    /**
     * How many clicks are left from each setting of the levers (a bit per lever clicked since the read) and doors shut, if
     * each is made once the water has settled. The water that stands also depends on the way to a setting, so this only
     * says which partial plans are worth a further click.
     */
    private int[][] clicksLeft(WaterFlowModel settled) {
        WaterFlowModel[] at = new WaterFlowModel[1 << gap.length];
        int[][] flips = new int[at.length][gap.length];
        int[][] clicks = new int[at.length][32];
        at[0] = settled;
        for (int set = 0; set < at.length; set++) {
            for (int lever = 0; lever < gap.length; lever++) {
                WaterFlowModel m = at[set].copy();
                m.toggle(lever, gateDelay);
                flips[set][lever] = rollout(m, root(m, 0)).state() & 31;
                if (at[set ^ 1 << lever] == null) at[set ^ 1 << lever] = m;
            }
            Arrays.fill(clicks[set], 1, 32, MAX_CLICKS + 1);
        }
        for (boolean more = true; more; ) {
            more = false;
            for (int set = 0; set < at.length; set++) {
                for (int lever = 0; lever < gap.length; lever++) {
                    for (int doors = 1; doors < 32; doors++) {
                        int n = 1 + clicks[set ^ 1 << lever][doors ^ flips[set][lever]];
                        if (n >= clicks[set][doors]) continue;
                        clicks[set][doors] = n;
                        more = true;
                    }
                }
            }
        }
        return clicks;
    }

    /** {@code found} with its timed clicks centered, or as it is where that took away the room it had or time, and the margin that leaves them. */
    private Plan judge(List<Click> found) {
        int from = timedFrom(found);
        Plan centered = measured(centered(board, boardRoot, found, from), from);
        Plan asFound = tolerance < WIDEST ? measured(found, from) : centered;
        return better(asFound, centered) ? asFound : centered;
    }

    private Plan measured(List<Click> clicks, int from) {
        int[] tight = {-1};
        int margin = margin(board, boardRoot, clicks, from, tight);
        return new Plan(clicks, run(board.copy(), boardRoot, clicks).done(), margin, tight[0], from);
    }

    /** What a plan is compared by with the same margin: its finish, and for each click the ticks that click may be off, so one more has to save that much. */
    private long worth(long done, int clicks) {
        return done + (long) clicks * tolerance;
    }

    private long worth(Plan p) {
        return worth(p.done(), p.clicks().size());
    }

    /**
     * The wider margin wins, unless the other is wide too and {@link #WIDE_COST} faster; with the same margin the faster.
     * Under a tolerance of his own the wider always wins: he cannot click closer than that.
     */
    private boolean better(Plan p, Plan chosen) {
        if (p.margin() == chosen.margin()) return worth(p) < worth(chosen);
        if (p.margin() < chosen.margin()) return !better(chosen, p);
        return tolerance < WIDEST || chosen.margin() < MARGINS[1] || worth(p) <= worth(chosen) + WIDE_COST;
    }

    /** The {@link #worth} from which on no plan is worth looking for, with the one chosen so far. */
    private long bound() {
        if (tolerance < WIDEST) return chosen == null || chosen.margin() < tolerance ? Long.MAX_VALUE : worth(chosen);
        if (chosen == null || chosen.margin() < HUMAN) return Long.MAX_VALUE;
        return worth(chosen) + (chosen.margin() == WIDEST ? 0 : chosen.margin() >= MARGINS[1] ? WIDE_COST : 2 * WIDE_COST);
    }

    private static int waterClick(List<Click> clicks) {
        for (int k = 0; k < clicks.size(); k++) if (clicks.get(k).lever() == WATER) return k;
        return -1;
    }

    /** Measures {@code clicks} when they finish the board, and takes them when they are better than the plan chosen so far. */
    private void add(List<Click> clicks, Outcome o) {
        if (o.done() < 0 || worth(o.done(), clicks.size()) >= bound()) return;
        for (List<Click> other : judged) if (near(clicks, other)) return;
        judged.add(clicks);
        Plan p = judge(clicks);
        if (chosen == null || better(p, chosen)) chosen = p;
    }

    /** Whether both click the same levers at about the same times: once centered they are the same plan. */
    private static boolean near(List<Click> a, List<Click> b) {
        if (a.size() != b.size()) return false;
        for (int k = 0; k < a.size(); k++) {
            if (a.get(k).lever() != b.get(k).lever() || Math.abs(a.get(k).tick() - b.get(k).tick()) > CENTER) return false;
        }
        return true;
    }

    /** The starts with the water shut: after {@code before}, every setting of the six levers clicked one after the other from tick {@code from}, then the water opened. */
    private List<List<Click>> settings(List<Click> before, long from) {
        List<List<Click>> out = new ArrayList<>();
        for (int set = 0; set < 1 << WATER; set++) {
            List<Click> prefix = prefix(before, from, set);
            if (prefix != null) out.add(prefix);
        }
        return out;
    }

    /** After {@code before}, the levers of {@code set} clicked one after the other from tick {@code from}, then the water; null when one moves nothing. */
    private List<Click> prefix(List<Click> before, long from, int set) {
        List<Click> prefix = new ArrayList<>(before);
        long t = from;
        int prev = -1;
        for (int lever = 0; lever <= WATER; lever++) {
            if (lever < WATER && (set & 1 << lever) == 0) continue;
            if (board.gates[lever] == null || board.gates[lever].length == 0) return null;
            if (prev >= 0) t += gap[prev][lever];
            prefix.add(new Click(lever, t));
            prev = lever;
        }
        return prefix;
    }

    private Node node(List<Click> clicks, Outcome o) {
        int set = 0;
        for (Click c : clicks) set ^= 1 << c.lever();
        return new Node(clicks, o, o.moved() + (long) left[set][o.state() & 31] * CLICK_COST);
    }

    /**
     * Gives the most promising partial plans of each length one more click, from the shortest to the longest, and again
     * with the next ones, until a plan has the widest margin, nothing is left to try or time is up.
     */
    private void search(List<List<Click>> starts) {
        List<List<Node>> open = new ArrayList<>();
        for (int k = 0; k <= MAX_CLICKS; k++) open.add(new ArrayList<>());
        for (List<Click> clicks : starts) {
            Outcome o = run(scratch.set(board), boardRoot, clicks);
            add(clicks, o);
            open.get(0).add(node(clicks, o));
        }
        for (boolean more = true; more && !expired() && (still && tolerance == WIDEST || chosen == null || chosen.margin() < tolerance); ) {
            more = false;
            for (int depth = 0; depth < MAX_CLICKS && !expired(); depth++) {
                List<Node> pool = open.get(depth);
                pool.sort(Comparator.comparingLong(Node::score));
                List<Node> later = new ArrayList<>();
                Map<Long, Integer> same = new HashMap<>();
                int taken = 0;
                for (Node n : pool) {
                    if (taken < BEAM && same.merge((long) n.outcome().state() << 40 ^ n.outcome().moved(), 1, Integer::sum) <= PER_OUTCOME) {
                        taken++;
                        expand(n, open.get(depth + 1));
                    } else if (later.size() < KEPT) {
                        later.add(n);
                    }
                }
                open.set(depth, later);
                more |= taken > 0;
            }
        }
    }

    /** Every one-click child of {@code node}: the board is run once to each grid time, and each lever is tried there. */
    private void expand(Node node, List<Node> out) {
        List<Click> clicks = node.clicks();
        Click last = clicks.isEmpty() ? null : clicks.get(clicks.size() - 1);
        long from = last == null ? first : last.tick() + minGap(last.lever());
        WaterFlowModel base = board.copy();
        Outcome r = boardRoot;
        for (Click c : clicks) {
            while (base.now() < c.tick()) r = stepOnce(base, r);
            base.toggle(c.lever(), gateDelay);
        }
        while (base.now() < from) r = stepOnce(base, r);
        for (long t = from; worth(t, clicks.size() + 1) < bound() && t < from + HORIZON && !expired(); t += GRID) {
            boolean all = true;
            for (int lever = 0; lever <= WATER; lever++) {
                if (last != null && t < last.tick() + gap[last.lever()][lever]) {
                    all = false;
                    continue;
                }
                WaterFlowModel m = scratch.set(base);
                m.toggle(lever, gateDelay);
                Outcome o = rollout(m, r);
                List<Click> next = new ArrayList<>(clicks);
                next.add(new Click(lever, t));
                if (o.done() >= 0) {
                    add(next, o);
                    continue;
                }
                long end = m.stateHash() * 1_000_003 + (o.moved() << 10 | o.state());
                if (reached.getOrDefault(end, Long.MAX_VALUE) <= t) continue; // the same end, no sooner
                reached.put(end, t);
                out.add(node(next, o));
            }
            if (all && !base.busy()) return; // the water is at rest: a later click of any lever only ends later
            for (int k = 0; k < GRID; k++) r = stepOnce(base, r);
        }
    }

    /** Runs of the water a {@link #polish} may take, over all its rounds: about a second. */
    private static final int POLISH_RUNS = 240_000;
    private static final int POLISH_ROUNDS = 16;

    /**
     * Makes the chosen plan faster, for a tolerance under the widest: small random changes of its clicks, taken when the plan
     * is no worse for them and now and then when it is a little worse, less and less often (simulated annealing). The random
     * numbers are the same every time, so a board gives the same plan as long as there is time for all of them.
     */
    private void polish() {
        SplittableRandom random = new SplittableRandom(560);
        double beat = chosen.margin() < tolerance ? Double.MAX_VALUE : worth(chosen) + (scattered(chosen.clicks(), random) ? 0 : FRAGILE);
        for (int round = 0; round < POLISH_ROUNDS; round++) {
            // Every other round starts from another plan the search found: from one alone it ends in the same place each time.
            List<Click> now = round % 2 == 0 ? chosen.clicks() : judged.get(judged.size() - 1 - random.nextInt(Math.min(8, judged.size())));
            double energy = energy(now, Double.MAX_VALUE);
            int from = runs;
            for (double part = 0; part < 1 && !expired(); part = (double) (runs - from) * POLISH_ROUNDS / POLISH_RUNS) {
                double heat = 20 * Math.pow(0.02, part);
                runs++; // a change that cannot be made counts too: the loop always ends
                List<Click> next = changed(now, random);
                if (next == null) continue;
                double most = energy - heat * Math.log(1 - random.nextDouble());
                double e = energy(next, most);
                if (e > most) continue;
                now = next;
                energy = e;
                if (e < beat) {
                    Outcome o = run(scratch.set(board), boardRoot, now);
                    int timed = timedFrom(now);
                    if (o.done() < 0 || margin(board, boardRoot, now, timed, new int[1]) < tolerance || !scattered(now, random)) continue;
                    chosen = new Plan(now, o.done(), tolerance, -1, timed);
                    beat = worth(chosen);
                }
            }
        }
    }

    /** Whether the plan still finishes with each timed click a random number of ticks off, up to the tolerance, every time it is tried. */
    private boolean scattered(List<Click> clicks, SplittableRandom random) {
        for (int i = 0; i < SCATTERS && tolerance > 0; i++) {
            List<Click> off = new ArrayList<>(clicks);
            for (int k = timedFrom(clicks); k < off.size(); k++) {
                Click c = off.get(k);
                off.set(k, new Click(c.lever(), c.tick() + random.nextInt(-tolerance, tolerance + 1)));
            }
            if (run(scratch.set(board), boardRoot, off).done() < 0) return false;
        }
        return true;
    }

    private static final int SCATTERS = 100;
    /** Ticks a plan that is not {@link #scattered} may be faster and still be passed over: a mistake costs about 100, one time in ten. */
    private static final int FRAGILE = 10;

    /** What {@link #polish} makes small: the finish and the clicks, and much more for a door left shut or a click that may not be off by the tolerance. Not worked out past {@code most}. */
    private double energy(List<Click> clicks, double most) {
        Outcome o = run(scratch.set(board), boardRoot, clicks);
        long last = clicks.isEmpty() ? first : clicks.get(clicks.size() - 1).tick();
        double e = worth(Math.max(o.moved(), last), clicks.size());
        if (o.done() < 0) return e + 120 + 30 * Integer.bitCount(o.state() & 31);
        if (tolerance == 0 || e > most) return e;
        int from = timedFrom(clicks);
        int n = clicks.size() - from;
        int broken = 0;
        for (int which = -4; which < n; which++) {
            if (!shifted(board, boardRoot, clicks, from, which, tolerance)) broken++;
            if (which >= 0 && !shifted(board, boardRoot, clicks, from, which, -tolerance)) broken++;
            if (broken > 0 && e + 15 + 90.0 * broken / (2 * n + 4) > most) break;
        }
        return broken == 0 ? e : e + 15 + 90.0 * broken / (2 * n + 4);
    }

    private int timedFrom(List<Click> clicks) {
        return still ? waterClick(clicks) + 1 : rest ? Math.min(1, clicks.size()) : 0;
    }

    /** {@code clicks} with one small change, each far enough after the one before it; null when there is none to make. */
    private List<Click> changed(List<Click> clicks, SplittableRandom random) {
        int from = still ? waterClick(clicks) + 1 : 0;
        long start = still ? clicks.get(from - 1).tick() : 0;
        int set = 0;
        for (int k = 0; k < from - 1; k++) set |= 1 << clicks.get(k).lever();
        List<Click> timed = new ArrayList<>();
        for (Click c : clicks.subList(from, clicks.size())) timed.add(new Click(c.lever(), c.tick() - start));
        int n = timed.size();
        int k = n == 0 ? -1 : random.nextInt(n);
        int what = random.nextInt(100);
        if (k >= 0 && what < 34) {
            int by = 1 + random.nextInt(random.nextInt(4) == 0 ? 20 : 5);
            timed.set(k, moved(timed.get(k), random.nextBoolean() ? by : -by));
        } else if (k >= 0 && what < 56) {
            int by = 1 + random.nextInt(8);
            if (random.nextInt(3) != 0) by = -by;
            for (; k < n; k++) timed.set(k, moved(timed.get(k), by));
        } else if (k >= 0 && what < 62) {
            timed.set(k, new Click(random.nextInt(still ? WATER : WATER + 1), timed.get(k).tick()));
        } else if (what < 72 && n < MAX_CLICKS) {
            timed.add(new Click(random.nextInt(still ? WATER : WATER + 1), (still ? 0 : first) + 1 + random.nextInt(170)));
        } else if (k >= 0 && what < 80) {
            timed.remove(k);
        } else if (k > 0 && what < 84) {
            Click a = timed.get(k - 1);
            Click b = timed.get(k);
            timed.set(k - 1, new Click(b.lever(), a.tick()));
            timed.set(k, new Click(a.lever(), b.tick()));
        } else if (still && k >= 0 && what < 90) { // set before the water instead
            set ^= 1 << timed.remove(k).lever();
        } else if (still && set != 0 && what < 94 && n < MAX_CLICKS) { // and the other way
            int lever = random.nextInt(WATER);
            if ((set & 1 << lever) == 0) return null;
            set ^= 1 << lever;
            timed.add(new Click(lever, 1 + random.nextInt(170)));
        } else if (still) {
            set ^= 1 << random.nextInt(WATER);
        } else {
            return null;
        }
        timed.sort(Comparator.comparingLong(Click::tick));
        List<Click> out = still ? prefix(List.of(), first, set) : new ArrayList<>();
        if (out == null) return null;
        start = still ? out.get(out.size() - 1).tick() : 0;
        for (Click c : timed) {
            if (board.gates[c.lever()] == null || board.gates[c.lever()].length == 0) return null;
            Click last = out.isEmpty() ? null : out.get(out.size() - 1);
            out.add(new Click(c.lever(), Math.max(start + c.tick(), last == null ? first : last.tick() + gap[last.lever()][c.lever()])));
        }
        return out.isEmpty() || out.get(out.size() - 1).tick() > first + HORIZON ? null : out;
    }

    private static Click moved(Click c, int by) {
        return new Click(c.lever(), Math.max(1, c.tick() + by));
    }

    private int minGap(int from) {
        int min = Integer.MAX_VALUE;
        for (int g : gap[from]) min = Math.min(min, g);
        return min;
    }

    /**
     * Each timed click moved to the middle of the stretch of times (up to {@link #CENTER} either way) at which the plan still
     * finishes, or for less than the widest margin as early in it as the tolerance and the walk from the click before allow.
     */
    private List<Click> centered(WaterFlowModel start, Outcome root, List<Click> clicks, int from) {
        List<Click> out = new ArrayList<>(clicks);
        for (int k = from; k < out.size(); k++) {
            Click c = out.get(k);
            long lo = Math.max(k == 0 ? first : out.get(k - 1).tick() + (k == from && tolerance == WIDEST ? 1 : gap[out.get(k - 1).lever()][c.lever()]), c.tick() - CENTER);
            long hi = k + 1 < out.size() ? Math.min(out.get(k + 1).tick() - gap[c.lever()][out.get(k + 1).lever()], c.tick() + CENTER) : c.tick() + CENTER;
            long early = c.tick();
            long late = c.tick();
            while (early - 1 >= lo && works(start, root, out, k, early - 1)) early--;
            while (late + 1 <= hi && works(start, root, out, k, late + 1)) late++;
            long middle = (early + late) / 2;
            out.set(k, new Click(c.lever(), tolerance < WIDEST ? Math.min(middle, early + tolerance) : middle));
        }
        return out;
    }

    private boolean works(WaterFlowModel start, Outcome root, List<Click> clicks, int k, long tick) {
        Click c = clicks.get(k);
        clicks.set(k, new Click(c.lever(), tick));
        boolean ok = run(start.copy(), root, clicks).done() >= 0;
        clicks.set(k, c);
        return ok;
    }

    /**
     * The widest of {@link #margins} the plan survives (0: none) with its clicks from {@code from} on all late, all early,
     * alternately late and early, and each one alone late or early. {@code tight[0]} gets the first click that alone
     * breaks it at the next wider margin.
     */
    private int margin(WaterFlowModel start, Outcome root, List<Click> clicks, int from, int[] tight) {
        for (int j : margins) {
            int failed = breaks(start, root, clicks, from, j);
            // A plan for his own tolerance is as tight as that: the smaller shifts are looked at too.
            for (int i = j - 1; tolerance < WIDEST && i > 0 && failed == -2; i--) failed = breaks(start, root, clicks, from, i);
            if (failed == -2) return j;
            tight[0] = failed < 0 ? -1 : from + failed;
        }
        return 0;
    }

    /** What clicks off by {@code j} ticks break the plan: the first timed click that does so alone, -1 several together, -2 none. */
    private int breaks(WaterFlowModel start, Outcome root, List<Click> clicks, int from, int j) {
        int n = clicks.size() - from;
        for (int k = 0; k < n; k++) {
            if (!shifted(start, root, clicks, from, k, j) || !shifted(start, root, clicks, from, k, -j)) return k;
        }
        for (int pattern = -4; pattern < 0 && n > 0; pattern++) {
            if (!shifted(start, root, clicks, from, pattern, j)) return -1;
        }
        return -2;
    }

    /**
     * Runs the plan with its timed clicks moved by {@code j} ticks: only click {@code which} (0 and up), or all (-1),
     * all the other way (-2), or alternating (-3, -4). The order of the clicks is kept.
     */
    private boolean shifted(WaterFlowModel start, Outcome root, List<Click> clicks, int from, int which, int j) {
        List<Click> moved = new ArrayList<>(clicks.size());
        long floor = start.now();
        for (int k = 0; k < clicks.size(); k++) {
            Click c = clicks.get(k);
            int i = k - from;
            int shift = i < 0 ? 0 : which >= 0 ? (i == which ? j : 0) : which == -1 ? j : which == -2 ? -j
                    : (i + which) % 2 == 0 ? j : -j;
            long t = Math.max(floor, c.tick() + shift);
            moved.add(new Click(c.lever(), t));
            floor = t + 1;
        }
        return run(start.copy(), root, moved).done() >= 0;
    }
}
