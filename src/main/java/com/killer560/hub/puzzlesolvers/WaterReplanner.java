package com.killer560.hub.puzzlesolvers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Finds the fastest lever sequence that finishes a Water Board from where it stands: every outlet in {@code targets} gets
 * water and none in {@code forbidden} does. A beam search over (lever, tick) clicks, each candidate judged by running the
 * {@link WaterFlowModel} on to the end. No Minecraft types; runs off-thread with a deadline.
 */
public final class WaterReplanner {

    /** Click times are tried on this grid; the water moves in steps of 5. */
    private static final int GRID = 5;
    private static final int MAX_WAIT = 160;
    private static final int MAX_CLICKS = 7;
    private static final int BEAM = 200;
    /** Partial plans kept per outcome (outlets reached, first wrong outlet): the beam stays varied. */
    private static final int PER_OUTCOME = 4;
    private static final int HORIZON = 500;
    /** A plan must still work with every click this many ticks late or early. */
    private static final int JITTER = 2;

    public record Click(int lever, long tick) {
    }

    /** A plan and when the last target gets water; {@code done} is that tick, or -1 when the plan does not finish. */
    public record Plan(List<Click> clicks, long done) {
        public boolean ok() { return done >= 0; }
    }

    /** What a run of the model did: targets reached before any forbidden outlet, the first forbidden hit (-1 none), and when the last target came (-1 not yet). */
    record Outcome(int reached, long bad, long done) {
    }

    private final int[] outletCells;
    private final int targets;
    private final int forbidden;
    private final int gateDelay;
    private final long deadline;
    /** Least ticks from a click of lever a to one of lever b (the walk between them). */
    private final int[][] gap;

    /**
     * @param outletCells model cell index of each outlet, by color ordinal (-1 where the board has none)
     * @param targets     bitmask of colors that still need water
     * @param forbidden   bitmask of colors that must stay dry
     * @param gateDelay   ticks from a click to the water beside its gate ticking (5, or 4 when the piston moves after the water's turn)
     * @param gap         least ticks from a click of lever a to one of lever b
     */
    public WaterReplanner(int[] outletCells, int targets, int forbidden, int gateDelay, int[][] gap, long deadlineNanos) {
        this.gap = gap;
        this.outletCells = outletCells;
        this.targets = targets;
        this.forbidden = forbidden;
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

    /** One tick of {@code m}; the outlets it reached folded into {@code reached}, or -1 once a forbidden one has water. */
    private int stepOnce(WaterFlowModel m, int reached) {
        m.step();
        int now = reached | outlets(m);
        return (now & forbidden) != 0 ? -1 : now;
    }

    /** Runs {@code m} (consumed) with no more clicks until every target is reached, a forbidden one is, or the water settles. */
    Outcome rollout(WaterFlowModel m, int reached) {
        long end = m.now() + HORIZON;
        while (m.now() < end) {
            int r = stepOnce(m, reached);
            if (r < 0) return new Outcome(reached, m.now(), -1);
            reached = r;
            if ((reached & targets) == targets) return new Outcome(reached, -1, m.now());
            if (!m.busy()) break;
        }
        return new Outcome(reached, -1, -1);
    }

    /** Runs {@code m} (consumed) through {@code clicks}, then on to the end. */
    Outcome run(WaterFlowModel m, List<Click> clicks, int reached) {
        for (Click c : clicks) {
            while (m.now() < c.tick()) {
                int r = stepOnce(m, reached);
                if (r < 0) return new Outcome(reached, m.now(), -1);
                reached = r;
                if ((reached & targets) == targets) return new Outcome(reached, -1, m.now());
            }
            m.toggle(c.lever(), gateDelay);
        }
        return rollout(m, reached);
    }

    private record Node(List<Click> clicks, Outcome outcome, long score) {
    }

    /** Finished plans by finish time; the rest by targets still missing, then the later a wrong outlet gets wet the better. */
    private static long score(Outcome o, int targets) {
        if (o.done() >= 0) return o.done();
        int missing = Integer.bitCount(targets & ~o.reached());
        return 1_000_000L * missing + (o.bad() < 0 ? 0 : 100_000L - Math.min(99_999L, o.bad()) % 100_000L);
    }

    /**
     * The best plan from {@code start} (not changed) with no click before {@code firstTick}: the fastest one that also
     * survives every click a few ticks late or early. An empty plan with {@code done >= 0} means "just wait".
     */
    public Plan plan(WaterFlowModel start, long firstTick, int reached, List<List<Click>> seeds) {
        Outcome idle = rollout(start.copy(), reached);
        Node root = new Node(List.of(), idle, score(idle, targets));
        List<Node> done = new ArrayList<>();
        long best = Long.MAX_VALUE;
        if (idle.done() >= 0) {
            done.add(root);
            best = idle.done();
        }
        for (List<Click> seed : seeds) {
            Outcome o = run(start.copy(), seed, reached);
            if (o.done() >= 0) {
                done.add(new Node(seed, o, o.done()));
                best = Math.min(best, o.done());
            }
        }
        List<Node> beam = new ArrayList<>(List.of(root));
        for (int depth = 0; depth < MAX_CLICKS && !beam.isEmpty() && System.nanoTime() < deadline; depth++) {
            List<Node> children = new ArrayList<>();
            for (Node node : beam) {
                if (System.nanoTime() > deadline) break;
                expand(start, node, firstTick, reached, children, best);
            }
            children.sort(Comparator.comparingLong(Node::score));
            beam = new ArrayList<>();
            java.util.Map<Long, Integer> seen = new java.util.HashMap<>();
            for (Node c : children) {
                if (c.outcome().done() >= 0) {
                    done.add(c);
                    best = Math.min(best, c.outcome().done());
                } else if (beam.size() < BEAM && seen.merge(((long) c.outcome().reached() << 40) ^ c.outcome().bad(), 1, Integer::sum) <= PER_OUTCOME) {
                    beam.add(c);
                }
            }
        }
        done.sort(Comparator.comparingLong(Node::score).thenComparingInt(n -> n.clicks().size()));
        for (Node n : done) {
            if (System.nanoTime() > deadline + 200_000_000L) break;
            if (robust(start, n.clicks(), reached)) return new Plan(n.clicks(), n.outcome().done());
        }
        return new Plan(List.of(), -1);
    }

    /** Every one-click child of {@code node}: the board is run once to each grid time, and each lever is tried there. */
    private void expand(WaterFlowModel start, Node node, long firstTick, int reached, List<Node> out, long bound) {
        List<Click> clicks = node.clicks();
        Click last = clicks.isEmpty() ? null : clicks.get(clicks.size() - 1);
        long from = Math.max(firstTick, last == null ? firstTick : last.tick() + minGap(last.lever()));
        WaterFlowModel base = start.copy();
        int r = reached;
        for (Click c : clicks) {
            while (base.now() < c.tick()) {
                r = stepOnce(base, r);
                if (r < 0) return;
            }
            base.toggle(c.lever(), gateDelay);
        }
        while (base.now() < from) {
            r = stepOnce(base, r);
            if (r < 0 || (r & targets) == targets) return;
        }
        for (long t = from; t <= from + MAX_WAIT && t < bound; t += GRID) {
            if (System.nanoTime() > deadline) return;
            for (int lever = 0; lever < 7; lever++) {
                if (last != null && t < last.tick() + gap[last.lever()][lever]) continue;
                WaterFlowModel m = base.copy();
                m.toggle(lever, gateDelay);
                Outcome o = rollout(m, r);
                List<Click> next = new ArrayList<>(clicks);
                next.add(new Click(lever, t));
                out.add(new Node(next, o, score(o, targets)));
            }
            for (int k = 0; k < GRID; k++) {
                r = stepOnce(base, r);
                if (r < 0 || (r & targets) == targets) return;
            }
        }
    }

    private int minGap(int from) {
        int min = Integer.MAX_VALUE;
        for (int g : gap[from]) min = Math.min(min, g);
        return min;
    }

    /** Ticks until the water settles after the given levers are clicked back one by one from {@code firstTick} (a reset's drain). */
    public static long drainTicks(WaterFlowModel start, int leverMask, long firstTick, int[][] gap, int gateDelay) {
        WaterFlowModel m = start.copy();
        long t = firstTick;
        int prev = -1;
        for (int lever = gap.length - 1; lever >= 0; lever--) { // the water lever (last) first
            if ((leverMask & 1 << lever) == 0) continue;
            if (prev >= 0) t += gap[prev][lever];
            while (m.now() < t) m.step();
            m.toggle(lever, gateDelay);
            prev = lever;
        }
        long end = m.now() + HORIZON;
        while (m.busy() && m.now() < end) m.step();
        return m.now() - start.now();
    }

    private boolean robust(WaterFlowModel start, List<Click> clicks, int reached) {
        for (int shift : new int[]{JITTER, -JITTER}) {
            List<Click> moved = new ArrayList<>();
            for (int k = 0; k < clicks.size(); k++) {
                Click c = clicks.get(k);
                long t = Math.max(start.now(), c.tick() + (k % 2 == 0 ? shift : -shift));
                moved.add(new Click(c.lever(), t));
            }
            moved.sort(Comparator.comparingLong(Click::tick));
            if (run(start.copy(), moved, reached).done() < 0) return false;
        }
        return true;
    }
}
