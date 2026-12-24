package com.killer560.hub.ap3;

import com.killer560.hub.autotrap.TrapPrePlans;
import com.killer560.hub.autotrap.TrapPrePlans.Step;

import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPInputStream;

/**
 * Offline: New Trap's walks out of the pit, one per speed that works from every spot the hole's corner stops him on
 * (README.md, "New Trap's way out"). Args: newtrap-pit.txt.gz, preplans.bin in, preplans.bin out, ms per speed and round
 * (0 = only judge the walks that are in), rounds, and "missing" to search only the speeds whose walk does not hold.
 */
public final class WayOutSearch {
    /** Room-relative: Auto Trap ends the route past LEFT, the way out's box starts at GATE. */
    private static final double LEFT = -3.0;
    private static final double GATE = -3.5;
    private static final double DOOR_X = 15.5;
    /** Tighter than the live walk's own limit (Ap3TrapWalk.strays, 0.2), and than its reading of a wall graze. */
    private static final double STRAY = 0.15;
    private static final double KNIFE_EDGE = Math.toRadians(0.25);
    private static final int SPRINT_SETTLE = 7;
    private static final double WALL_COST = 0.4;
    private static final double START_X = 27.6;
    private static final double START_Z = 14.3;
    private static final double[][] LANDINGS = new double[56][];
    private static final double[] STEP_HEIGHTS = {0.6, 1.0}; // 1.0: a step-up talisman
    private static final float[] TURNS = {-45, -22.5f, -10, -5, -2.5f, 2.5f, 5, 10, 22.5f, 45};
    private static final int[][] KEYS = {{1, 0}, {1, 1}, {1, -1}, {0, 0}, {0, 1}, {0, -1}, {-1, 0}};
    /** By rotation, then the same four with the door piece that hangs into the opening from y 72 up. */
    private static final Ap3RouteCollide.Shapes[] WORLD = new Ap3RouteCollide.Shapes[8];

    private record Found(List<Step> steps, int left, int walls, double cost) {
    }

    private record Cand(List<Step> steps, double cost) {
    }

    private static double[] turn(double x, double z, int quarters) {
        for (int i = 0; i < quarters % 4; i++) {
            double t = x;
            x = -z;
            z = t;
        }
        return new double[]{x, z};
    }

    private static long column(double x, double z) {
        return (long) Math.floor(x) << 32 ^ (long) Math.floor(z) & 0xffffffffL;
    }

    /** The pit without the hole's own column (dug), and the floor past the door. */
    private static void readWorld(String boxes) throws Exception {
        List<double[]> all = new ArrayList<>();
        try (GZIPInputStream in = new GZIPInputStream(new FileInputStream(boxes))) {
            for (String l : new String(in.readAllBytes(), "UTF-8").split("\n")) {
                double[] d = Arrays.stream(l.trim().split(" ")).mapToDouble(Double::parseDouble).toArray();
                if (Math.floor(d[0]) != 27 || Math.floor(d[2]) != 14 || d[1] < 66) {
                    all.add(d);
                }
            }
        }
        for (int x = 0; x < 31; x++) {
            for (int z = -14; z < -1; z++) {
                all.add(new double[]{x, 68, z, x + 1, 69, z + 1});
            }
        }
        for (int r = 0; r < WORLD.length; r++) {
            for (int x = 14; r == 4 && x < 17; x++) {
                all.add(new double[]{x, 72, 1, x + 1, 73, 2});
            }
            Map<Long, List<Ap3RouteCollide.Box>> columns = new HashMap<>();
            for (double[] d : all) {
                double[] a = turn(d[0], d[2], r);
                double[] b = turn(d[3], d[5], r);
                double x = Math.min(a[0], b[0]);
                double z = Math.min(a[1], b[1]);
                columns.computeIfAbsent(column(x + 1e-9, z + 1e-9), k -> new ArrayList<>()).add(new Ap3RouteCollide.Box(x, d[1], z,
                        Math.max(a[0], b[0]), d[4], Math.max(a[1], b[1])));
            }
            WORLD[r] = (x0, y0, z0, x1, y1, z1, out) -> {
                for (double x = Math.floor(x0) - 1; x <= Math.floor(x1) + 1; x++) {
                    for (double z = Math.floor(z0) - 1; z <= Math.floor(z1) + 1; z++) {
                        for (Ap3RouteCollide.Box q : columns.getOrDefault(column(x, z), List.of())) {
                            if (q.maxX > x0 && q.minX < x1 && q.maxY > y0 && q.minY < y1 && q.maxZ > z0 && q.minZ < z1) {
                                out.add(q);
                            }
                        }
                    }
                }
            };
        }
    }

    private static Ap3DiscretePlanner.Model model(int speed, double stepHeight) {
        Ap3DiscretePlanner.Model m = new Ap3DiscretePlanner.Model();
        m.baseSpeedAttr = speed / 1000.0;
        m.blockFriction = 0.6f;
        m.onGround = true;
        m.sneakMul = 0.3;
        m.maxUpStep = stepHeight;
        m.tolerance = 1e-4;
        m.yawSteerable = true;
        m.yawStepCap = 30;
        m.sprintKeyHeld = true;
        m.trig = new Ap3DiscretePlanner.Trig() {
            @Override
            public float cos(float r) {
                return net.minecraft.util.Mth.cos(r);
            }

            @Override
            public float sin(float r) {
                return net.minecraft.util.Mth.sin(r);
            }
        };
        return m;
    }

    private static Ap3RouteMath.RouteState at(double x, double z, int r) {
        double[] p = turn(x, z, r);
        Ap3RouteMath.RouteState s = new Ap3RouteMath.RouteState();
        s.x = p[0];
        s.y = 65;
        s.z = p[1];
        s.vy = -0.0784;
        s.onGround = true;
        return s;
    }

    private static void step(Ap3RouteMath.RouteState s, Step q, Ap3DiscretePlanner.Model m, int r) {
        Ap3RouteMath.step(s, new Ap3DiscretePlanner.Action(q.fw(), q.st(), q.sneak()), q.yaw() + 90f * r, q.jump(), q.sprint(), m,
                WORLD[r]);
    }

    /** The walk cut at the way out's box, or null when any landing, rotation or step height loses it. */
    private static Found judge(List<Step> steps, int speed) {
        int left = 0;
        int gate = 0;
        int walls = 0;
        int sum = 0;
        for (double height : STEP_HEIGHTS) {
            Ap3DiscretePlanner.Model m = model(speed, height);
            for (int r = 0; r < WORLD.length; r++) {
                for (double[] start : LANDINGS) {
                    Ap3RouteMath.RouteState line = at(START_X, START_Z, r);
                    Ap3RouteMath.RouteState s = at(start[0], start[1], r);
                    double limit = Math.hypot(START_X - start[0], START_Z - start[1]) + STRAY;
                    int out = 0;
                    int wall = 0;
                    int settled = SPRINT_SETTLE;
                    int i = 0;
                    double z = START_Z;
                    while (z > GATE) {
                        if (i == steps.size()) {
                            return null;
                        }
                        Step q = steps.get(i++);
                        boolean sprinting = s.sprinting;
                        if (q.sneak() || q.fw() > 0 && !q.sprint() && settled < SPRINT_SETTLE
                                || q.jump() && i > 1 && steps.get(i - 2).jump()) {
                            return null; // the game and the model part ways here (Ap3TrapPrePlanGen.arrive, tap)
                        }
                        step(line, q, m, r);
                        step(s, q, m, r);
                        settled = s.sprinting != sprinting ? 0 : settled + 1;
                        if (Math.hypot(line.x - s.x, line.z - s.z) > limit || Math.abs(s.grazeOff) < KNIFE_EDGE) {
                            return null;
                        }
                        double[] rel = turn(s.x, s.z, 4 - r % 4);
                        z = rel[1];
                        wall += s.hitWall && out == 0 ? 1 : 0;
                        out = out == 0 && z < LEFT ? i : out;
                        if (z <= GATE && (Math.abs(rel[0] - DOOR_X) > 1.15 || s.y < 68.5)) {
                            return null;
                        }
                    }
                    left = Math.max(left, out);
                    gate = Math.max(gate, i);
                    walls = Math.max(walls, wall);
                    sum += out;
                }
            }
        }
        return new Found(List.copyOf(steps.subList(0, gate)), left, walls, left + WALL_COST * walls + sum * 1e-6);
    }

    /** The two outermost landings only, through the lower doorway; a walk that does not get out costs over 100 and its distance. */
    private static double quick(List<Step> steps, int speed) {
        double worst = 0;
        Ap3DiscretePlanner.Model m = model(speed, STEP_HEIGHTS[0]);
        for (double x : new double[]{27.7, 27.44}) {
            Ap3RouteMath.RouteState s = at(x, START_Z, 4);
            int out = 0;
            int wall = 0;
            for (int i = 0; i < steps.size() && s.z > GATE; i++) {
                step(s, steps.get(i), m, 4);
                wall += s.hitWall && out == 0 ? 1 : 0;
                out = out == 0 && s.z < LEFT ? i + 1 : out;
            }
            boolean gone = s.z <= GATE && Math.abs(s.x - DOOR_X) <= 1.15 && s.y > 68.5;
            worst = Math.max(worst, WALL_COST * wall + (gone ? out : 100 + (s.y < 68.5 ? 20 + 3 * (69 - s.y) : 0)
                    + Math.abs(s.x - DOOR_X) + 2 * Math.max(0, s.z - GATE)));
        }
        return worst;
    }

    /** The jump key let go after every press: held, the game jumps again only 10 ticks after a jump, and the model at once. */
    private static List<Step> tap(List<Step> steps) {
        List<Step> l = new ArrayList<>(steps);
        for (int i = 1; i < l.size(); i++) {
            Step s = l.get(i);
            if (s.jump() && l.get(i - 1).jump()) {
                l.set(i, new Step(s.fw(), s.st(), s.sneak(), false, s.sprint(), s.yaw()));
            }
        }
        return l;
    }

    private static List<Step> mutate(List<Step> steps, List<Step> other, SplittableRandom r) {
        List<Step> l = new ArrayList<>(steps);
        for (int k = r.nextInt(3); k >= 0; k--) {
            int i = r.nextInt(l.size());
            Step s = l.get(i);
            switch (r.nextInt(8)) {
                case 0, 1 -> {
                    float by = TURNS[r.nextInt(TURNS.length)];
                    boolean run = r.nextBoolean();
                    for (int n = i; n < l.size() && (n == i || run && l.get(n).yaw() == s.yaw()); n++) {
                        Step t = l.get(n);
                        l.set(n, new Step(t.fw(), t.st(), t.sneak(), t.jump(), t.sprint(), t.yaw() + by));
                    }
                }
                case 2, 3 -> {
                    int[] keys = KEYS[r.nextInt(r.nextInt(3) == 0 ? KEYS.length : 3)];
                    l.set(i, new Step(keys[0], keys[1], false, s.jump(), true, s.yaw()));
                }
                case 4 -> l.set(i, new Step(s.fw(), s.st(), s.sneak(), !s.jump(), s.sprint(), s.yaw()));
                case 5 -> l.add(i, s);
                case 6 -> {
                    if (l.size() > 12) {
                        l.remove(i);
                    }
                }
                default -> {
                    int at = r.nextInt(Math.min(l.size(), other.size()));
                    int from = Math.clamp(at + r.nextInt(5) - 2, 0, other.size() - 1);
                    l = new ArrayList<>(l.subList(0, at));
                    l.addAll(other.subList(from, other.size()));
                }
            }
        }
        while (l.size() < Math.min(90, steps.size() + 3)) {
            l.add(l.get(l.size() - 1));
        }
        return tap(l);
    }

    /** The best walk for one speed: every known walk first, then random changes to the best 24 for {@code ms}. */
    private static Found search(int speed, List<List<Step>> known, Found best, long ms, SplittableRandom r) {
        List<Cand> pool = new ArrayList<>();
        for (List<Step> s : known) {
            pool.add(new Cand(s, quick(s, speed)));
        }
        pool.sort(Comparator.comparingDouble(Cand::cost));
        for (Cand c : pool) {
            if (c.cost < (best == null ? 100 : best.cost + 0.5)) {
                Found f = judge(c.steps, speed);
                best = f != null && (best == null || f.cost < best.cost) ? f : best;
            }
        }
        pool.subList(Math.min(24, pool.size()), pool.size()).clear();
        for (long end = System.nanoTime() + ms * 1_000_000L; System.nanoTime() < end; ) {
            List<Step> s = mutate(pool.get(r.nextInt(1 + r.nextInt(pool.size()))).steps, pool.get(r.nextInt(pool.size())).steps, r);
            double cost = quick(s, speed);
            if (cost >= pool.get(pool.size() - 1).cost) {
                continue;
            }
            pool.set(pool.size() - 1, new Cand(s, cost));
            pool.sort(Comparator.comparingDouble(Cand::cost));
            if (cost < (best == null ? 100 : best.cost)) {
                Found f = judge(s, speed);
                best = f != null && (best == null || f.cost < best.cost) ? f : best;
            }
        }
        return best;
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < LANDINGS.length; i++) {
            LANDINGS[i] = new double[]{27.44 + i / 4 * 0.02, START_Z + new double[]{0, -0.01, 0.01, 0.03}[i % 4]};
        }
        readWorld(args[0]);
        List<TrapPrePlans.Pair> pairs = new ArrayList<>(TrapPrePlans.decode(Files.readAllBytes(Path.of(args[1]))));
        TrapPrePlans.Pair p = pairs.stream().filter(q -> q.room().equals("New Trap") && q.dz() < 0).findFirst().orElseThrow();
        long ms = Long.parseLong(args[3]);
        int rounds = ms == 0 ? 1 : Integer.parseInt(args[4]);
        boolean missing = args.length > 5 && args[5].equals("missing");
        Found[] best = new Found[p.planOf().length];
        for (int round = 0; round < rounds; round++) {
            List<List<Step>> known = new ArrayList<>(p.plans().stream().map(WayOutSearch::tap).toList());
            for (Found f : new LinkedHashSet<>(Arrays.asList(best))) {
                if (f != null) {
                    known.add(f.steps);
                }
            }
            final int seed = round;
            try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
                List<Future<?>> jobs = new ArrayList<>();
                for (int i = 0; i < best.length; i++) {
                    final int at = i;
                    jobs.add(pool.submit(() -> {
                        List<Step> in = p.plans().get(p.planOf()[at]);
                        best[at] = best[at] == null ? judge(ms == 0 ? in : tap(in), p.speedLo() + at) : best[at];
                        if (ms > 0 && (best[at] == null || !missing)) {
                            best[at] = search(p.speedLo() + at, known, best[at], ms, new SplittableRandom(at * 31L + seed));
                        }
                    }));
                }
                for (Future<?> j : jobs) {
                    j.get();
                }
            }
            StringBuilder none = new StringBuilder();
            double sum = 0;
            for (int i = 0; i < best.length; i++) {
                if (best[i] == null) {
                    none.append(' ').append(p.speedLo() + i);
                } else {
                    sum += best[i].left;
                }
            }
            long count = Arrays.stream(best).filter(f -> f != null).count();
            System.out.printf("round %d: %d of %d speeds, %.2f ticks out of the room on average; none at:%s%n", round + 1, count,
                    best.length, sum / count, none);
        }
        for (int i = 0; i < best.length; i += 25) {
            System.out.println("  speed " + (p.speedLo() + i) + ": " + (best[i] == null ? "none" : best[i].left + " ticks, " + best[i].walls
                    + " against a wall"));
        }
        if (ms == 0) {
            return;
        }
        List<List<Step>> plans = new ArrayList<>();
        int[] planOf = new int[best.length];
        for (int i = 0; i < best.length; i++) {
            List<Step> s = best[i] == null ? p.plans().get(p.planOf()[i]) : best[i].steps;
            if (!plans.contains(s)) {
                plans.add(s);
            }
            planOf[i] = plans.indexOf(s);
        }
        Collections.replaceAll(pairs, p, new TrapPrePlans.Pair(p.room(), p.sx(), p.sy(), p.sz(), p.dx(), p.dy(), p.dz(), START_X,
                p.fromY(), p.fromZ(), p.speedLo(), planOf, plans));
        Files.write(Path.of(args[2]), TrapPrePlans.encode(pairs));
    }
}
