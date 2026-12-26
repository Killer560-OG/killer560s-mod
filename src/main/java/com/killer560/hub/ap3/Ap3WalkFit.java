package com.killer560.hub.ap3;

import com.killer560.hub.ap3.Ap3RouteMath.RouteState;
import com.killer560.hub.ap3.Ap3RoutePlanner.Gate;
import com.killer560.hub.ap3.Ap3RoutePlanner.Plan;
import com.killer560.hub.ap3.Ap3RoutePlanner.Step;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Makes a walk that is nearly right exact for where he is and how fast he moves now. It runs walks that are known to get
 * there (the rest of the one he is on, bundled ones for speeds around his) through the route model and changes them a
 * little at a time until one goes all the way. That is milliseconds where {@link Ap3RoutePlanner} searches from nothing
 * for seconds, and its best answer always leads on along the known way, so nobody has to stand and wait for it.
 * <p>
 * No Minecraft types: the offline harness (tools/trap-preplans) runs this exact code. One instance is one job on one thread;
 * only {@link #best} may be asked from another meanwhile.
 */
final class Ap3WalkFit {

    /** A walk that does not get there costs this plus what is left of the way. */
    static final double UNFINISHED = 1000.0;
    /** Ticks a tick against a wall counts as: a clear walk wins when it is about as quick. */
    private static final double WALL_COST = 0.4;
    /** A wall hit this close (radians) to the angle that stops a sprint can fall either way in the game. */
    private static final double KNIFE_EDGE = Math.toRadians(0.25);
    private static final int MAX_STEPS = 200;
    private static final int POOL = 20;
    /** How far around the step of a known walk nearest to him its rest is tried from. */
    private static final int AROUND = 4;
    private static final float[] TURNS = {-45, -22.5f, -10, -5, -2.5f, -1, 1, 2.5f, 5, 10, 22.5f, 45};
    private static final Ap3DiscretePlanner.Action[] KEYS = {new Ap3DiscretePlanner.Action(1, 0, false),
            new Ap3DiscretePlanner.Action(1, 1, false), new Ap3DiscretePlanner.Action(1, -1, false),
            new Ap3DiscretePlanner.Action(0, 0, false), new Ap3DiscretePlanner.Action(0, 1, false),
            new Ap3DiscretePlanner.Action(0, -1, false), new Ap3DiscretePlanner.Action(-1, 0, false)};

    private final RouteState from;
    private final Ap3DiscretePlanner.Model model;
    private final Ap3RouteCollide.Shapes world;
    private final Gate to;
    /** The way there: x, y, z, 1 for a jump, and what is left of it from there. Never empty (it ends at the way out). */
    private final List<double[]> line;
    private final List<Cand> pool = new ArrayList<>();
    /** Read by the client thread while the walk is still being improved. */
    private volatile Cand best;
    private int runs;

    private record Cand(List<Step> steps, double cost, int cut) {
    }

    Ap3WalkFit(RouteState from, Ap3DiscretePlanner.Model model, Ap3RouteCollide.Shapes world, Gate to, List<double[]> line) {
        this.from = from.copy();
        this.model = model;
        this.world = world;
        this.to = to;
        this.line = line;
    }

    /** The way a known walk takes from {@code start} at its own speed: what "getting closer" is measured along. */
    static List<double[]> lineOf(RouteState start, List<Step> steps, Ap3DiscretePlanner.Model speed,
                                 Ap3RouteCollide.Shapes world, Gate to) {
        List<double[]> out = new ArrayList<>(steps.size() + 2);
        RouteState s = start.copy();
        out.add(new double[]{s.x, s.y, s.z, 0, 0});
        for (Step q : steps) {
            double px = s.x;
            double pz = s.z;
            out.get(out.size() - 1)[3] = q.jump() && s.onGround ? 1 : 0;
            Ap3RouteMath.step(s, q.keys(), q.yaw(), q.jump(), q.sprint(), speed, world);
            out.add(new double[]{s.x, s.y, s.z, 0, 0});
            if (Ap3RoutePlanner.crosses(to, px, pz, s)) {
                break;
            }
        }
        out.add(new double[]{to.x, to.y, to.z, 0, 0});
        return measured(out);
    }

    /** The shortest way over open ground: straight to the nearest spot of each crossing in turn, then of the way out. */
    static List<double[]> lineThrough(RouteState start, Gate[] crossings, Gate to) {
        List<double[]> out = new ArrayList<>();
        out.add(new double[]{start.x, start.y, start.z, 0, 0});
        for (int i = 0; i <= crossings.length; i++) {
            Gate g = i < crossings.length ? crossings[i] : to;
            double[] a = out.get(out.size() - 1);
            double dx = Math.clamp(a[0], g.x - g.halfW, g.x + g.halfW) - a[0];
            double dz = Math.clamp(a[2], g.z - g.halfL, g.z + g.halfL) - a[2];
            int n = (int) Math.ceil(Math.hypot(dx, dz) / 0.5);
            for (int k = 1; k <= n; k++) {
                double at = (double) k / n;
                out.add(new double[]{a[0] + dx * at, a[1] + (g.y - a[1]) * at, a[2] + dz * at, 0, 0});
            }
        }
        return measured(out);
    }

    /** {@code out} with what is left of the way from each spot. */
    private static List<double[]> measured(List<double[]> out) {
        for (int i = out.size() - 2; i >= 0; i--) {
            double[] a = out.get(i);
            double[] b = out.get(i + 1);
            a[4] = b[4] + Math.hypot(b[0] - a[0], b[2] - a[2]) + Math.max(0, b[1] - a[1]);
        }
        return out;
    }

    /**
     * Tries the rest of a known walk from each step around {@code near} (the one he is at), or around the step whose spot
     * on {@code way}, the walk's own line, is nearest to him when {@code near} is negative.
     */
    void addWalk(List<Step> walk, int near, List<double[]> way, int around) {
        int at = near >= 0 ? near : nearest(way, from.x, from.y, from.z, 0);
        for (int k = 0; k <= 2 * around; k++) {
            int i = at + (k % 2 == 0 ? -(k / 2) : k / 2 + 1); // his own step first, then outwards
            if (i >= 0 && i < walk.size()) {
                add(walk.subList(i, walk.size()));
            }
        }
    }

    void addWalk(List<Step> walk, int near, List<double[]> way) {
        addWalk(walk, near, way, AROUND);
    }

    /** Walks straight at a spot some way ahead on the line, every tick: what is always there to try. */
    void addChases() {
        for (double ahead : new double[]{1.5, 0.8, 2.5, 4}) {
            for (int jumps = 0; jumps < 2; jumps++) {
                add(chase(from, new ArrayList<>(), ahead, jumps == 1, 0, false));
            }
        }
        // Something stands between him and the way: over a spot of it he can reach.
        for (int i = 0; i < line.size() && cost() >= UNFINISHED; i += 2) {
            add(chase(from, new ArrayList<>(), 1.5, true, i, true));
        }
    }

    /** The best walk so far, complete or not; its steps are cut where it gets there. Null before any was added. */
    Plan best() {
        Cand b = best;
        if (b == null) {
            return null;
        }
        Plan p = new Plan();
        p.steps = b.steps.subList(0, b.cut).toArray(new Step[0]);
        p.ticks = p.steps.length;
        p.complete = b.cost < UNFINISHED;
        p.gatesReached = p.complete ? 1 : 0;
        p.note = p.complete ? "" : String.format(java.util.Locale.US, "%.1f of the way left", b.cost - UNFINISHED);
        return p;
    }

    double cost() {
        return best == null ? Double.MAX_VALUE : best.cost;
    }

    int runs() {
        return runs;
    }

    /** Changes the known walks at random, the better ones more often, until {@code deadline} (nanoTime) or a stop. */
    void improve(long deadline, java.util.function.BooleanSupplier stop) {
        if (pool.isEmpty()) {
            return;
        }
        SplittableRandom r = new SplittableRandom(560);
        while (System.nanoTime() < deadline && !stop.getAsBoolean()) {
            for (int i = 0; i < 16; i++) {
                List<Step> a = pool.get(r.nextInt(1 + r.nextInt(pool.size()))).steps;
                add(mutate(a, pool.get(r.nextInt(pool.size())).steps, r));
            }
        }
    }

    /** What {@code steps} does from {@code from}: its cost, and by {@code cut} the steps it takes to get there. */
    static double price(RouteState from, List<Step> steps, Ap3DiscretePlanner.Model m, Ap3RouteCollide.Shapes world,
                        Gate to, List<double[]> line, int[] cut) {
        RouteState s = from.copy();
        double walls = 0;
        for (int i = 0; i < steps.size(); i++) {
            Step q = steps.get(i);
            double px = s.x;
            double pz = s.z;
            Ap3RouteMath.step(s, q.keys(), q.yaw(), q.jump(), q.sprint(), m, world);
            if (s.hitWall) {
                walls += Math.abs(s.grazeOff) < KNIFE_EDGE ? 2 : WALL_COST;
            }
            if (Ap3RoutePlanner.crosses(to, px, pz, s)) {
                cut[0] = i + 1;
                return i + 1 + walls + finish(to, s);
            }
        }
        cut[0] = steps.size();
        return UNFINISHED + walls + left(line, s);
    }

    /** What stopping on the second node still takes from {@code s}: where he would come to rest, off its point. */
    private static double finish(Gate to, RouteState s) {
        if (!to.mustLand) {
            return 0;
        }
        double coast = 1.2; // 0.546 / (1 - 0.546): what the ground lets a speed carry on once the keys are up
        double off = Math.max(Math.abs(s.x + coast * s.vx - to.x), Math.abs(s.z + coast * s.vz - to.z));
        return 6 * off + (off > Math.min(to.halfW, to.halfL) ? 4 : 0);
    }

    /** What is left of the way from {@code s}: along the line from the spot of it nearest to him, plus getting onto it. */
    private static double left(List<double[]> line, RouteState s) {
        double[] at = line.get(nearest(line, s.x, s.y, s.z, 0));
        return at[4] + Math.hypot(at[0] - s.x, at[2] - s.z) + 3 * Math.max(0, at[1] - s.y - 0.6);
    }

    /** The spot of {@code line} nearest to him from {@code after} on; a different height counts three times. */
    static int nearest(List<double[]> line, double x, double y, double z, int after) {
        int at = Math.min(after, line.size() - 1);
        double least = Double.MAX_VALUE;
        for (int i = at; i < line.size(); i++) {
            double[] p = line.get(i);
            double d = Math.hypot(p[0] - x, p[2] - z) + 3 * Math.abs(p[1] - y);
            if (d < least - 1e-9) {
                least = d;
                at = i;
            }
        }
        return at;
    }

    /** Runs a walk and keeps it among the best ones. */
    private void add(List<Step> walk) {
        List<Step> steps = usable(walk);
        if (steps.isEmpty()) {
            return;
        }
        int[] cut = new int[1];
        double cost = price(from, steps, model, world, to, line, cut);
        runs++;
        if (pool.size() >= POOL && cost >= pool.get(pool.size() - 1).cost) {
            return;
        }
        for (Cand c : pool) {
            if (c.cost == cost && c.cut == cut[0]) {
                return; // the same walk again
            }
        }
        Cand c = new Cand(steps, cost, cut[0]);
        if (pool.size() >= POOL) {
            pool.remove(pool.size() - 1);
        }
        int at = pool.size();
        while (at > 0 && pool.get(at - 1).cost > cost) {
            at--;
        }
        pool.add(at, c);
        if (best == null || cost < best.cost) {
            best = c;
        }
    }

    /**
     * The walk without what the game and the model read differently: sneaking (the game slows a tick later), forward
     * without sprint (a second press of forward sprints by itself) and a jump key held on (it jumps again only 10 ticks
     * later).
     */
    private static List<Step> usable(List<Step> walk) {
        List<Step> out = new ArrayList<>(Math.min(walk.size(), MAX_STEPS));
        boolean jumped = false;
        for (Step q : walk) {
            if (out.size() >= MAX_STEPS) {
                break;
            }
            boolean jump = q.jump() && !jumped;
            boolean plain = !q.keys().sneak() && (q.sprint() || q.keys().fw() <= 0) && jump == q.jump();
            out.add(plain ? q : new Step(q.keys().sneak()
                    ? new Ap3DiscretePlanner.Action(q.keys().fw(), q.keys().st(), false) : q.keys(), q.yaw(), jump, true));
            jumped = jump;
        }
        return out;
    }

    /**
     * Runs at a spot {@code ahead} blocks further along the line every tick, jumping where the line does or a block holds
     * him; with {@code over} first at the line's spot {@code at} itself.
     */
    private List<Step> chase(RouteState start, List<Step> before, double ahead, boolean lineJumps, int at, boolean over) {
        List<Step> out = new ArrayList<>(before);
        RouteState s = start.copy();
        boolean jumped = false;
        int limit = Math.min(MAX_STEPS, out.size() + 100);
        int held = 0;
        while (out.size() < limit && held < 8) {
            over &= Math.hypot(line.get(at)[0] - s.x, line.get(at)[2] - s.z) > 0.7;
            at = over ? at : nearest(line, s.x, s.y, s.z, at);
            double tx = over ? line.get(at)[0] : to.x;
            double tz = over ? line.get(at)[2] : to.z;
            boolean up = false;
            for (int i = at; i < line.size() && !over; i++) {
                double[] p = line.get(i);
                up |= i <= at + 1 && p[3] > 0;
                if (line.get(at)[4] - p[4] >= ahead) {
                    tx = p[0];
                    tz = p[2];
                    break;
                }
            }
            float yaw = (float) Math.toDegrees(Math.atan2(-(tx - s.x), tz - s.z));
            boolean jump = s.onGround && !jumped && (lineJumps && up || held > 0);
            Step q = new Step(KEYS[0], yaw, jump, true);
            out.add(q);
            double px = s.x;
            double pz = s.z;
            Ap3RouteMath.step(s, q.keys(), yaw, jump, true, model, world);
            jumped = jump;
            held = Math.hypot(s.x - px, s.z - pz) < 0.05 ? held + 1 : 0;
            if (Ap3RoutePlanner.crosses(to, px, pz, s)) {
                break;
            }
        }
        return out;
    }

    private List<Step> mutate(List<Step> steps, List<Step> other, SplittableRandom r) {
        List<Step> l = new ArrayList<>(steps);
        for (int k = r.nextInt(3); k >= 0; k--) {
            int i = r.nextInt(l.size());
            Step s = l.get(i);
            switch (r.nextInt(9)) {
                case 0, 1 -> {
                    float by = TURNS[r.nextInt(TURNS.length)];
                    boolean run = r.nextBoolean();
                    for (int n = i; n < l.size() && (n == i || run && l.get(n).yaw() == s.yaw()); n++) {
                        Step t = l.get(n);
                        l.set(n, new Step(t.keys(), t.yaw() + by, t.jump(), t.sprint()));
                    }
                }
                case 2, 3 -> l.set(i, new Step(KEYS[r.nextInt(r.nextInt(3) == 0 ? KEYS.length : 3)], s.yaw(), s.jump(), true));
                case 4 -> l.set(i, new Step(s.keys(), s.yaw(), !s.jump(), s.sprint()));
                case 5 -> l.add(i, s);
                case 6 -> {
                    if (l.size() > 2) {
                        l.remove(i);
                    }
                }
                case 7 -> {
                    RouteState a = from.copy();
                    for (Step q : l.subList(0, i)) {
                        Ap3RouteMath.step(a, q.keys(), q.yaw(), q.jump(), q.sprint(), model, world);
                    }
                    l = chase(a, l.subList(0, i), 0.8 + r.nextInt(4), r.nextBoolean(), 0, false);
                }
                default -> {
                    int at = r.nextInt(Math.min(l.size(), other.size()));
                    int then = Math.clamp(at + r.nextInt(5) - 2, 0, other.size() - 1);
                    l = new ArrayList<>(l.subList(0, at));
                    l.addAll(other.subList(then, other.size()));
                }
            }
        }
        while (l.size() < Math.min(MAX_STEPS, steps.size() + 3)) {
            l.add(l.get(l.size() - 1));
        }
        return l;
    }

    /** Sorted cheapest first, for the harness. */
    List<Double> costs() {
        return pool.stream().sorted(Comparator.comparingDouble(Cand::cost)).map(Cand::cost).toList();
    }
}
