package com.killer560.hub.puzzlesolvers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Water Board's one solver: the lever clicks that finish a board from the state it is in, whatever that is. A color's
 * door opens or closes each time water enters its outlet, and the board is done when the water has settled with every door
 * open. A beam search over (lever, tick) clicks; on a still board with the water shut it starts from every
 * setting of the levers with the water opened after it. Each candidate is judged by running the
 * {@link WaterFlowModel} on to the end, and the plan chosen is the fastest that still works with its timed clicks early or
 * late. No Minecraft types; runs off-thread with a deadline.
 */
public final class WaterReplanner {

    /** Click times are tried on this grid; the water moves in steps of 5. */
    private static final int GRID = 5;
    private static final int MAX_WAIT = 160;
    private static final int MAX_CLICKS = 7;
    private static final int BEAM = 200;
    /** Partial plans kept per outcome (doors, wet outlets, when they last moved): the beam stays varied. */
    private static final int PER_OUTCOME = 4;
    private static final int HORIZON = 500;
    /** Ticks every timed click may be early or late, widest first: the widest a plan survives is its margin. */
    static final int[] MARGINS = {8, 6, 4, 2};
    /** A plan with the widest margin is taken over one with the next unless it is this many ticks slower. */
    private static final int WIDE_COST = 60;
    /** Finished plans whose margin is measured, fastest first. */
    private static final int JUDGED = 40;
    private static final int WATER = 6;
    private static final int CENTER = 12;
    /** A timed plan with less margin than this is not one a person can click: the board is taken a surer way. */
    private static final int HUMAN = 4;
    /** Most clicks in a chain of settled steps. */
    private static final int MAX_STEPS = 9;
    /** Ticks a settled step costs beyond its water: seeing it settle, the next clicks worked out, getting there. */
    private static final int STEP_COST = 50;

    public record Click(int lever, long tick) {
    }

    /**
     * A plan. {@code done} is the tick the last door moves, all being open, or -1 when the clicks do not finish the board
     * (then they are only the next step, and the board is solved again once they are clicked and its water has settled). {@code margin} is how many ticks every timed
     * click may be off, {@code tight} the click that breaks first when it is under the widest (-1: none), and
     * {@code timedFrom} the first click whose time matters (a still board: the one after the water opens).
     */
    public record Plan(List<Click> clicks, long done, int margin, int tight, int timedFrom) {
        public boolean ok() { return done >= 0; }
    }

    /** A board part way through a run of the model: the doors still shut (bits 0-4), the outlets with water (bits 5-9) and the tick a door last moved. */
    record Outcome(int state, long moved, long done) {
    }

    private record Node(List<Click> clicks, Outcome outcome, long score) {
    }

    private final int[] outletCells;
    private final int gateDelay;
    private final long deadline;
    /** Least ticks from a click of lever a to one of lever b (the walk between them). */
    private final int[][] gap;
    private long best = Long.MAX_VALUE;

    /**
     * @param outletCells model cell index of each outlet, by color ordinal (-1 where the board has none)
     * @param gateDelay   ticks from a click to the water beside its gate ticking
     * @param gap         least ticks from a click of lever a to one of lever b
     */
    public WaterReplanner(int[] outletCells, int gateDelay, int[][] gap, long deadlineNanos) {
        this.gap = gap;
        this.outletCells = outletCells;
        this.gateDelay = gateDelay;
        this.deadline = deadlineNanos;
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

    /** Ticks each click after the first water click of {@code clicks} may be early or late; -1 if they do not finish. */
    public int margin(WaterFlowModel start, int shut, List<Click> clicks) {
        if (!finishes(start, shut, clicks)) return -1;
        int from = 0;
        while (from < clicks.size() && clicks.get(from).lever() != WATER) from++;
        return margin(start, root(start, shut), new ArrayList<>(clicks), Math.min(clicks.size(), from + 1), new int[1]);
    }

    private Outcome root(WaterFlowModel m, int shut) {
        return new Outcome(shut | outlets(m) << 5, m.now(), -1);
    }

    /** Finished plans by finish time; the rest by doors still shut, then the sooner the doors stopped moving. */
    private static long score(Outcome o) {
        return o.done() >= 0 ? o.done() : 1_000_000L * Integer.bitCount(o.state() & 31) + o.moved();
    }

    private static boolean waterShut(WaterFlowModel m) {
        int[] cells = m.gates[WATER];
        return cells != null && cells.length > 0 && m.kind[cells[0]] == WaterFlowModel.SOLID;
    }

    /**
     * The plan from {@code start} (not changed) for the doors shut now ({@code shut}, a bit per color), with no click
     * before {@code firstTick}. {@code seeds} are click lists worth trying as they are (the bundled times).
     * <p>Timed plans are kept only when each timed click may be {@link #HUMAN} ticks off. On a board whose water is at
     * rest the other kind is searched too: clicks made one at a time, each once the water has settled, which need no
     * timing; of such a chain only the clicks up to the first that moves water are returned (not {@link Plan#ok} unless
     * they finish it), and the board is solved again once it settles. {@code untimed} asks for that kind alone (a player
     * who keeps missing the times). No clicks and not ok: nothing safe to click while the water moves - wait for it.
     */
    public Plan plan(WaterFlowModel start, int shut, long firstTick, List<List<Click>> seeds, boolean untimed) {
        Outcome root = root(start, shut);
        boolean rest = !start.busy();
        boolean still = rest && waterShut(start);
        long[] cost = {Long.MAX_VALUE};
        Plan steps = rest ? steps(start, root, firstTick, cost, System.nanoTime() + (deadline - System.nanoTime()) * 2 / 5) : null;
        if (untimed && (steps != null || !rest)) return steps != null ? steps : WAIT;
        List<Node> found = new ArrayList<>();
        for (List<Click> seed : seeds) add(found, seed, run(start.copy(), root, seed));
        search(start, root, still ? settings(start, firstTick) : List.of(List.of()), firstTick, found);
        found.sort(Comparator.comparingLong(Node::score).thenComparingInt(n -> n.clicks().size()));
        Plan chosen = null;
        int judged = 0;
        java.util.Set<List<Integer>> tried = new java.util.HashSet<>();
        for (Node n : found) {
            // The same levers in the same order end up at the same times once centered: the fastest stands for all.
            if (!tried.add(n.clicks().stream().map(Click::lever).toList())) continue;
            if (judged++ >= JUDGED || chosen != null && System.nanoTime() > deadline + 300_000_000L) break;
            int from = still ? waterClick(n.clicks()) + 1 : rest ? Math.min(1, n.clicks().size()) : 0;
            int[] tight = {-1};
            List<Click> clicks = centered(start, root, n.clicks(), from);
            int margin = margin(start, root, clicks, from, tight);
            Plan p = new Plan(clicks, run(start.copy(), root, clicks).done(), margin, tight[0], from);
            if (chosen == null || better(p, chosen)) chosen = p;
            if (chosen.margin() == MARGINS[0] && p.done() > chosen.done() + WIDE_COST) break;
        }
        boolean safe = chosen != null && chosen.margin() >= HUMAN;
        // A chain that needs no timing wins unless the timed plan is clearly faster, or as fast with the full margin.
        if (steps != null && (!safe || cost[0] <= chosen.done() - start.now() + (chosen.margin() < MARGINS[0] ? WIDE_COST : 0))) return steps;
        if (safe || rest && chosen != null) return chosen;
        return rest ? new Plan(List.of(), -1, 0, -1, 0) : WAIT;
    }

    /** Nothing to click while the water moves: the board is solved again once it has settled. */
    public static final Plan WAIT = new Plan(List.of(), -1, MARGINS[0], -1, 0);

    private record Step(WaterFlowModel model, Outcome o, List<Click> clicks, long cost, int first) {
    }

    /**
     * The cheapest chain of single clicks, each made once the water has settled, that opens every door: the clicks up
     * to the first that moves water. {@code cost[0]} gets the whole chain's ticks, the wait to see each step settle included.
     */
    private Plan steps(WaterFlowModel start, Outcome root, long firstTick, long[] cost, long until) {
        java.util.PriorityQueue<Step> queue = new java.util.PriorityQueue<>(Comparator.comparingLong(Step::cost));
        java.util.Set<Long> seen = new java.util.HashSet<>();
        queue.add(new Step(start, root, List.of(), 0, -1));
        while (!queue.isEmpty() && System.nanoTime() < until) {
            Step s = queue.poll();
            if (!s.clicks().isEmpty() && (s.o().state() & 31) == 0) {
                cost[0] = s.cost();
                int n = s.first() < 0 ? s.clicks().size() : s.first() + 1;
                return new Plan(List.copyOf(s.clicks().subList(0, n)), n == s.clicks().size() ? start.now() + s.cost() : -1, MARGINS[0], -1, n);
            }
            if (s.clicks().size() >= MAX_STEPS) continue;
            for (int lever = 0; lever <= WATER; lever++) {
                if (start.gates[lever] == null || start.gates[lever].length == 0) continue;
                WaterFlowModel m = s.model().copy();
                m.toggle(lever, gateDelay);
                long t0 = m.now();
                Outcome o = rollout(m, s.o());
                if (m.busy() || !seen.add(m.stateHash() * 31 + (o.state() & 31))) continue;
                long moved = m.now() - t0;
                List<Click> clicks = new ArrayList<>(s.clicks());
                clicks.add(new Click(lever, firstTick + clicks.size() * (long) CENTER));
                queue.add(new Step(m, o, clicks, s.cost() + (moved == 0 ? CENTER : moved + STEP_COST),
                        s.first() >= 0 || moved == 0 ? s.first() : clicks.size() - 1));
            }
        }
        return null;
    }

    /** Plans come fastest first: a later one wins only with a wider margin, and the widest only at a small cost in time. */
    private static boolean better(Plan p, Plan chosen) {
        if (p.margin() <= chosen.margin()) return false;
        return chosen.margin() < MARGINS[1] || p.done() <= chosen.done() + WIDE_COST;
    }

    private static int waterClick(List<Click> clicks) {
        for (int k = 0; k < clicks.size(); k++) if (clicks.get(k).lever() == WATER) return k;
        return -1;
    }

    private void add(List<Node> found, List<Click> clicks, Outcome o) {
        if (o.done() < 0) return;
        found.add(new Node(clicks, o, o.done()));
        best = Math.min(best, o.done());
    }

    /** A still board's starts: every setting of the six levers (clicked one after the other), then the water opened. */
    private List<List<Click>> settings(WaterFlowModel start, long firstTick) {
        List<List<Click>> out = new ArrayList<>();
        for (int mask = 0; mask < 1 << WATER; mask++) {
            List<Click> prefix = new ArrayList<>();
            long t = firstTick;
            int prev = -1;
            boolean real = true;
            for (int lever = 0; lever <= WATER && real; lever++) {
                if (lever < WATER && (mask & 1 << lever) == 0) continue;
                real = start.gates[lever] != null && start.gates[lever].length > 0;
                if (prev >= 0) t += gap[prev][lever];
                prefix.add(new Click(lever, t));
                prev = lever;
            }
            if (real) out.add(prefix);
        }
        return out;
    }

    /** A beam search for the clicks after each of {@code prefixes}; finished plans go to {@code found}. */
    private void search(WaterFlowModel start, Outcome root, List<List<Click>> prefixes, long firstTick, List<Node> found) {
        List<Node> beam = new ArrayList<>();
        for (List<Click> prefix : prefixes) {
            Outcome first = run(start.copy(), root, prefix);
            add(found, prefix, first);
            beam.add(new Node(prefix, first, score(first)));
        }
        for (int depth = 0; depth < MAX_CLICKS && !beam.isEmpty() && System.nanoTime() < deadline; depth++) {
            List<Node> children = new ArrayList<>();
            for (Node node : beam) {
                if (System.nanoTime() > deadline) break;
                expand(start, root, node, firstTick, children);
            }
            children.sort(Comparator.comparingLong(Node::score));
            beam = new ArrayList<>();
            Map<Long, Integer> seen = new HashMap<>();
            for (Node c : children) {
                if (c.outcome().done() >= 0) {
                    add(found, c.clicks(), c.outcome());
                } else if (beam.size() < BEAM && seen.merge((long) c.outcome().state() << 40 ^ c.outcome().moved(), 1, Integer::sum) <= PER_OUTCOME) {
                    beam.add(c);
                }
            }
        }
    }

    /** Every one-click child of {@code node}: the board is run once to each grid time, and each lever is tried there. */
    private void expand(WaterFlowModel start, Outcome root, Node node, long firstTick, List<Node> out) {
        List<Click> clicks = node.clicks();
        Click last = clicks.isEmpty() ? null : clicks.get(clicks.size() - 1);
        long from = Math.max(firstTick, last == null ? firstTick : last.tick() + minGap(last.lever()));
        WaterFlowModel base = start.copy();
        Outcome r = root;
        for (Click c : clicks) {
            while (base.now() < c.tick()) r = stepOnce(base, r);
            base.toggle(c.lever(), gateDelay);
        }
        while (base.now() < from) r = stepOnce(base, r);
        // A plan a little slower than the fastest found may be the one with the margin.
        long bound = best == Long.MAX_VALUE ? Long.MAX_VALUE : best + 2 * WIDE_COST;
        for (long t = from; t <= from + MAX_WAIT && t < bound; t += GRID) {
            if (System.nanoTime() > deadline) return;
            for (int lever = 0; lever <= WATER; lever++) {
                if (last != null && t < last.tick() + gap[last.lever()][lever]) continue;
                WaterFlowModel m = base.copy();
                m.toggle(lever, gateDelay);
                Outcome o = rollout(m, r);
                List<Click> next = new ArrayList<>(clicks);
                next.add(new Click(lever, t));
                out.add(new Node(next, o, score(o)));
            }
            for (int k = 0; k < GRID; k++) r = stepOnce(base, r);
        }
    }

    private int minGap(int from) {
        int min = Integer.MAX_VALUE;
        for (int g : gap[from]) min = Math.min(min, g);
        return min;
    }

    /** Each timed click moved to the middle of the stretch of times (up to {@link #CENTER} either way) at which the plan still finishes. */
    private List<Click> centered(WaterFlowModel start, Outcome root, List<Click> clicks, int from) {
        List<Click> out = new ArrayList<>(clicks);
        for (int k = from; k < out.size(); k++) {
            Click c = out.get(k);
            long lo = Math.max(k == 0 ? start.now() : out.get(k - 1).tick() + (k == from ? 1 : gap[out.get(k - 1).lever()][c.lever()]), c.tick() - CENTER);
            long hi = k + 1 < out.size() ? Math.min(out.get(k + 1).tick() - gap[c.lever()][out.get(k + 1).lever()], c.tick() + CENTER) : c.tick() + CENTER;
            long early = c.tick();
            long late = c.tick();
            while (early - 1 >= lo && works(start, root, out, k, early - 1)) early--;
            while (late + 1 <= hi && works(start, root, out, k, late + 1)) late++;
            out.set(k, new Click(c.lever(), (early + late) / 2));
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
     * The widest of {@link #MARGINS} the plan survives (0: none) with its clicks from {@code from} on all late, all early,
     * alternately late and early, and each one alone late or early. {@code tight[0]} gets the first click that alone
     * breaks it at the next wider margin.
     */
    private int margin(WaterFlowModel start, Outcome root, List<Click> clicks, int from, int[] tight) {
        int n = clicks.size() - from;
        for (int j : MARGINS) {
            int failed = -2;
            for (int k = 0; k < n && failed == -2; k++) {
                if (!shifted(start, root, clicks, from, k, j) || !shifted(start, root, clicks, from, k, -j)) failed = k;
            }
            for (int pattern = -4; pattern < 0 && failed == -2 && n > 0; pattern++) {
                if (!shifted(start, root, clicks, from, pattern, j)) failed = -1;
            }
            if (failed == -2) return j;
            tight[0] = failed < 0 ? -1 : from + failed;
        }
        return 0;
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
