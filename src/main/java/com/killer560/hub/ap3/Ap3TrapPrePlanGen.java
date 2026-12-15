package com.killer560.hub.ap3;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.autotrap.TrapPrePlans;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Dev tool (trap-preplan-1130): builds {@code autotrap/preplans.bin}, driven by testkit 1130-sim-trap-preplan-gen in the
 * dungeon sim (tools/trap-preplans/README.md). In rotation 0 {@link #plan} runs AP3's full first search from rest on each
 * PATH pair's first node of the room's bundled route for every speed; {@link #verify} then replays every nearby speed's
 * plan at each speed in this rotation's world (planner physics, cut at the tick it arrives) and keeps the best by
 * {@link #rank} that coasts to rest inside the second node's ring; it runs in all four rotations, and {@link #pack}
 * keeps per speed the best that held in all of them. Refused outside a dev build.
 */
public final class Ap3TrapPrePlanGen {
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-ap3");
    private static final int WINDOW = 100;
    private static final int KEEP_MAX = 24;
    /** A walk must also arrive from starts this far off on each side (wide, else narrow): the game misses a step it clears by less. */
    private static final double[] NUDGE = {0.03, 0.01};
    /** A stopping walk coasts to rest within this of the node, so the align never runs him past it into a wall. */
    private static final double STOP_NEAR = 0.15;
    private static final int STOP_BACK = 6;
    /** At a node with a wall beside it the align after the walk is played out too, and must finish clear of walls. */
    private static final int ALIGN_SIM_TICKS = 40;
    private static final int ALIGN_TRIES = 16;
    private static final int ALIGN_TRIES_AVOID = 200;
    private static final int ALIGN_KEEP = 5;
    /** Search cost of a tick touching a wall (Ap3RoutePlanner.Options.wallCost): a clear walk wins over one a tick quicker. */
    private static final double WALL_COST = 0.4;

    private Ap3TrapPrePlanGen() {
    }

    private static final class PairGen {
        String room;
        double sx, sy, sz, startX, startZ, dx, dy, dz, fromX, fromY, fromZ, relHalfX, relHalfZ;
        /** How far above its floor the player stands at this start (New Trap's #1: 0.05, at rest), as the route recorded it. */
        boolean through;
        String what;
        int lo, hi;
        /** Avoid mode: only these speeds are redone, with a walk other than the bundled one. */
        java.util.Set<Integer> avoid;
        final List<List<TrapPrePlans.Step>> cands = new ArrayList<>();
        final Map<String, Integer> candIndex = new HashMap<>();
        int[] candOf;       // speed -> its own search's candidate, -1 none
        int[] searchTicks;  // speed -> the search's own tick count, -1 none
        /** speed -> options {cand, length, hits, 1 = arrives too fast to stop + 2 = and coasts into a wall} from rotation 0, best first. */
        List<List<int[]>> options;
        /** speed -> option -> still good in every rotation verified so far. */
        List<boolean[]> good;
        /** speed -> option -> 0 arrived from every wide-nudged start in every rotation so far, 1 every narrow one, 2 thin. */
        List<int[]> robust;
        /** speed -> option -> the played-out align met a wall or never settled (or was not played); null: node not tight. */
        List<boolean[]> alignBad;
        boolean tight;
        /** The bundled table's walk per speed from seedLo (-1 none): more candidates for a run over a few speeds. */
        int[] seedOf;
        int seedLo;
        int rotations;
        World w0;
        Ap3DiscretePlanner.Model base0;
        RouteCoords.Frame f0;
    }

    private static final Map<String, List<PairGen>> ROOMS = new LinkedHashMap<>();
    private static volatile String status = "idle";
    private static volatile boolean busy;

    public static String status() {
        return status;
    }

    public static boolean busy() {
        return busy;
    }

    /** Rotation 0: searches every pair of the bundled route of the room he stands in, speeds lo..hi, then verifies. */
    public static String plan(Minecraft mc, LocalPlayer p, int lo, int hi, int threads, double budgetScale) {
        if (!BuildVariant.DEV_TOOLS || busy) {
            return "refused";
        }
        RouteCoords.Frame f = RouteCoords.Frame.current();
        Route r = f == null ? null : RouteStore.getInstance().forRoom(f.roomName());
        if (r == null) {
            return "no room or route";
        }
        List<PairGen> gens = new ArrayList<>();
        List<Runnable> jobs = new ArrayList<>();
        Ap3DiscretePlanner.Model base = Ap3Executor.routeModel(p);
        for (RouteNode n : r.nodes()) {
            RouteNode d = n.type == RouteNode.Type.PATH && r.isPathSource(n) ? r.pathDestination(n) : null;
            if (d == null) {
                continue;
            }
            PairGen g = new PairGen();
            g.room = f.roomName();
            g.sx = n.x;
            g.sy = n.y;
            g.sz = n.z;
            // Dropped through a breaker's hole (New Trap #7: its dig node stands 0.2 west), he lands under the node before it.
            int at = r.indexOf(n);
            RouteNode above = at > 0 ? r.nodes().get(at - 1) : null;
            boolean fell = above != null && above.type == RouteNode.Type.DUNGEON_BREAKER && Math.abs(above.z - n.z) < 0.5
                    && above.y > n.y + 3;
            g.startX = fell ? above.x : n.x;
            g.startZ = fell ? above.z : n.z;
            g.dx = d.x;
            g.dy = d.y;
            g.dz = d.z;
            g.relHalfX = d.halfRealX(0);
            g.relHalfZ = d.halfRealZ(0);
            g.through = TrapPrePlans.isWayOut(d);
            g.lo = lo;
            g.hi = hi;
            g.what = "#" + (r.indexOf(n) + 1) + "->#" + (r.indexOf(d) + 1);
            // e.g. "#1->#2,#7->#8@617-620": the other pairs (and speeds) keep their bundled walks (merge)
            String only = System.getenv("TESTKIT_PREPLAN_PAIRS");
            if (only != null) {
                String mine = null;
                for (String e : only.split(",")) {
                    mine = e.trim().split("@")[0].equals(g.what) ? e.trim() : mine;
                }
                if (mine == null) {
                    continue;
                }
                if (mine.contains("@")) {
                    String[] range = mine.split("@")[1].split("-");
                    g.lo = Integer.parseInt(range[0]);
                    g.hi = Integer.parseInt(range[1]);
                }
            }
            // e.g. "#2->#3@480,#2->#3@681": only these speeds are searched and take a walk other than their bundled one
            String avoid = System.getenv("TESTKIT_PREPLAN_AVOID");
            if (avoid != null) {
                g.avoid = new java.util.TreeSet<>();
                for (String e : avoid.split(",")) {
                    if (e.trim().split("@")[0].equals(g.what)) {
                        g.avoid.add(Integer.parseInt(e.trim().split("@")[1]));
                    }
                }
            }
            final int gLo = g.lo;
            final int gHi = g.hi;
            World w = world(mc, p, f, g, true);
            if (w == null) {
                return "no ground at " + g.what;
            }
            Vec3 fromRel = RouteCoords.toRelative(f, new Vec3(w.start.x, w.start.y, w.start.z));
            g.fromX = fromRel.x;
            g.fromY = fromRel.y;
            g.fromZ = fromRel.z;
            g.w0 = w;
            g.tight = tight(w, modelAt(base, 100));
            logGrid(g, w);
            g.base0 = base;
            g.f0 = f;
            int n2 = gHi - gLo + 1;
            g.candOf = new int[n2];
            g.searchTicks = new int[n2];
            java.util.Arrays.fill(g.candOf, -1);
            java.util.Arrays.fill(g.searchTicks, -1);
            gens.add(g);
            seed(g);
            Via via = via(mc, p, f, g, w);
            for (int s = gLo; s <= gHi; s++) {
                final int speed = s;
                if (g.avoid != null && !g.avoid.contains(speed)) {
                    continue;
                }
                jobs.add(() -> {
                    Ap3DiscretePlanner.Model m = modelAt(base, speed);
                    List<Ap3RoutePlanner.Step> found = new ArrayList<>();
                    String why = leg(w.start.copy(), w.gate, w.snap, via, m, budgetScale, found);
                    if (why != null && speed % 100 == 0) {
                        LOGGER.info("[TrapPrePlanGen] {} {} speed {}: {}", g.room, g.what, speed, why);
                    }
                    if (why == null && !found.isEmpty()) {
                        List<TrapPrePlans.Step> steps = new ArrayList<>(found.size());
                        for (Ap3RoutePlanner.Step st : found) {
                            steps.add(new TrapPrePlans.Step(st.keys().fw(), st.keys().st(), st.keys().sneak(), st.jump(),
                                    st.sprint(), RouteCoords.toRelativeYaw(f, st.yaw())));
                        }
                        synchronized (g) {
                            g.candOf[speed - g.lo] = intern(g, steps);
                            g.searchTicks[speed - g.lo] = found.size();
                        }
                    }
                });
            }
        }
        ROOMS.put(f.roomName(), gens);
        busy = true;
        status = "planning " + jobs.size() + " search(es) in " + f.roomName();
        Thread t = new Thread(() -> {
            try {
                Ap3TrapWalk.genNoWalk = true;
                runAll(jobs, threads, "planned");
                for (PairGen g : gens) {
                    pickOptions(g);
                }
                status = "planned " + f.roomName();
            } catch (Throwable e) {
                status = "failed: " + e;
            } finally {
                Ap3TrapWalk.genNoWalk = false;
                busy = false;
            }
        }, "killer560smod-trap-preplan-gen");
        t.setDaemon(true);
        t.start();
        return "started " + jobs.size();
    }

    /**
     * Every rotation (rotation 0 included, after {@link #plan}): replays each speed's kept options in this world and drops
     * the ones that no longer arrive the same tick without a wall hit or that overshoot the ring.
     */
    public static String verify(Minecraft mc, LocalPlayer p, int threads) {
        if (!BuildVariant.DEV_TOOLS || busy) {
            return "refused";
        }
        RouteCoords.Frame f = RouteCoords.Frame.current();
        List<PairGen> gens = f == null ? null : ROOMS.get(f.roomName());
        if (gens == null) {
            return "not planned";
        }
        Ap3DiscretePlanner.Model base = Ap3Executor.routeModel(p);
        List<Runnable> jobs = new ArrayList<>();
        for (PairGen g : gens) {
            World w = world(mc, p, f, g, false);
            if (w == null) {
                return "no world at " + g.what;
            }
            g.rotations++;
            for (int s = g.lo; s <= g.hi; s++) {
                final int speed = s;
                jobs.add(() -> {
                    Ap3DiscretePlanner.Model m = modelAt(base, speed);
                    List<int[]> opts = g.options.get(speed - g.lo);
                    boolean[] ok = g.good.get(speed - g.lo);
                    int[] rb = g.robust.get(speed - g.lo);
                    boolean[] ab = g.alignBad.get(speed - g.lo);
                    for (int i = 0; i < opts.size(); i++) {
                        int[] o = opts.get(i);
                        List<Ap3RoutePlanner.Step> re = real(f, g.cands.get(o[0]));
                        int[] res = arrive(w, re, m, g.through, (o[3] & 1) != 0);
                        ok[i] &= res[0] == o[1] && res[1] <= o[2];
                        rb[i] = ok[i] ? Math.max(rb[i], robust(w, re, m, g.through, o)) : 2;
                        ab[i] = ab[i] || ok[i] && g.tight && alignSim(w, re, o[1], m) < 0;
                    }
                });
            }
        }
        busy = true;
        status = "verifying " + f.roomName() + " r" + f.rotation();
        Thread t = new Thread(() -> {
            try {
                runAll(jobs, threads, "verified");
                status = "verified " + f.roomName() + " r" + f.rotation();
            } catch (Throwable e) {
                status = "failed: " + e;
            } finally {
                busy = false;
            }
        }, "killer560smod-trap-preplan-gen");
        t.setDaemon(true);
        t.start();
        return "started";
    }

    /**
     * Dev probe: one full search per {@code spec} entry ("fx fy fz tx ty tz half through speed", room-relative, entries
     * split by ';') in the room he stands in, logged with its diagnosis and his path every 4 ticks (relative).
     */
    public static String probe(Minecraft mc, LocalPlayer p, String spec, double budgetScale) {
        if (!BuildVariant.DEV_TOOLS || busy) {
            return "refused";
        }
        RouteCoords.Frame f = RouteCoords.Frame.current();
        if (f == null) {
            return "no room";
        }
        Ap3DiscretePlanner.Model base = Ap3Executor.routeModel(p);
        List<Runnable> jobs = new ArrayList<>();
        for (String e : spec.split("[;|]")) { // "|" too: the second PC runner splits its env on ";"
            String[] a = e.trim().split("\\s+");
            Vec3 from = RouteCoords.toReal(f, Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
            Vec3 to = RouteCoords.toReal(f, Double.parseDouble(a[3]), Double.parseDouble(a[4]), Double.parseDouble(a[5]));
            double half = Double.parseDouble(a[6]);
            boolean through = Boolean.parseBoolean(a[7]);
            int speed = Integer.parseInt(a[8]);
            Ap3RoutePlanner.Gate gate = Ap3TrapWalk.gateAt(to, half, half, through);
            Ap3RouteMath.RouteState start = new Ap3RouteMath.RouteState();
            start.x = from.x;
            start.y = from.y;
            start.z = from.z;
            start.vy = -0.0784;
            start.yaw = p.getYRot();
            Ap3RouteRunner.Snap snap = Ap3RouteRunner.Snap.of(mc.level, p, List.of(gate), start);
            jobs.add(() -> {
                Ap3DiscretePlanner.Model m = modelAt(base, speed);
                Ap3RoutePlanner.Options o = Ap3TrapWalk.options(m, start, gate, true);
                o.budgetMs = (long) (o.budgetMs * budgetScale);
                long t0 = System.currentTimeMillis();
                Ap3RoutePlanner.Plan pl = Ap3TrapWalk.fullPlan(start.copy(), List.of(gate), snap, m, o);
                StringBuilder b = new StringBuilder();
                Ap3RouteMath.RouteState s = start.copy();
                for (int i = 0; i < pl.steps.length; i++) {
                    Ap3RoutePlanner.Step st = pl.steps[i];
                    Ap3RouteMath.step(s, st.keys(), st.yaw(), st.jump(), st.sprint(), m, snap.shapes());
                    if (i % 4 == 3 || i == pl.steps.length - 1) {
                        Vec3 r = RouteCoords.toRelative(f, s.x, s.y, s.z);
                        b.append(String.format(Locale.US, " t%d(%.1f,%.1f,%.1f%s%s)", i + 1, r.x, r.y, r.z,
                                st.jump() ? " J" : "", s.hitWall ? " W" : ""));
                    }
                }
                LOGGER.info("[TrapPrePlanGen] probe '{}': complete {} ticks {} in {} ms, {} - {};{}", e.trim(), pl.complete,
                        pl.ticks, System.currentTimeMillis() - t0, pl.note, pl.diagnosis, b);
            });
        }
        busy = true;
        status = "probing";
        Thread t = new Thread(() -> {
            try {
                runAll(jobs, 4, "probed");
                status = "probed";
            } catch (Throwable ex) {
                status = "failed: " + ex;
            } finally {
                busy = false;
            }
        }, "killer560smod-trap-preplan-gen");
        t.setDaemon(true);
        t.start();
        return "started " + jobs.size();
    }

    /** Writes the table ({@code out}) and a report beside it; @return the report's summary line. */
    public static String pack(Path out) throws Exception {
        return pack(out, false);
    }

    /**
     * {@link #pack}; {@code merge}: also keep the bundled table's walks - every pair this run did not search, and per
     * speed the shorter of the bundled walk and this run's (a run over a few speeds fills only those; never after a
     * physics or route change, which makes the bundled walks stale).
     */
    public static String pack(Path out, boolean merge) throws Exception {
        if (!BuildVariant.DEV_TOOLS) {
            return "refused";
        }
        List<TrapPrePlans.Pair> pairs = new ArrayList<>();
        List<java.util.Set<Integer>> avoids = new ArrayList<>();
        StringBuilder rep = new StringBuilder();
        StringBuilder sum = new StringBuilder();
        for (List<PairGen> gens : ROOMS.values()) {
            for (PairGen g : gens) {
                int n = g.hi - g.lo + 1;
                int[] planOf = new int[n];
                List<List<TrapPrePlans.Step>> plans = new ArrayList<>();
                Map<String, Integer> seen = new HashMap<>();
                int none = 0;
                int hitOnly = 0;
                int better = 0;
                int fast = 0;
                int intoWall = 0;
                int thin = 0;
                int narrow = 0;
                int alignWall = 0;
                int minT = Integer.MAX_VALUE;
                int maxT = 0;
                rep.append(g.room).append(' ').append(g.what).append(g.through ? " (way out)" : "")
                        .append(g.tight ? " (tight node: align played out)" : "")
                        .append(" rotations ").append(g.rotations).append('\n');
                for (int s = g.lo; s <= g.hi; s++) {
                    List<int[]> opts = g.options.get(s - g.lo);
                    boolean[] ok = g.good.get(s - g.lo);
                    int[] rb = g.robust.get(s - g.lo);
                    boolean[] ab = g.alignBad.get(s - g.lo);
                    boolean bestAlignBad = false;
                    int[] best = null;
                    int bestRank = 99;
                    int bestSturdy = 2;
                    for (int i = 0; i < opts.size(); i++) {
                        int rank = rank(opts.get(i), rb[i]) + (ab[i] ? 10 : 0);
                        if (ok[i] && (rank < bestRank || rank == bestRank && opts.get(i)[1] < best[1])) {
                            best = opts.get(i);
                            bestRank = rank;
                            bestSturdy = rb[i];
                            bestAlignBad = ab[i];
                        }
                    }
                    if (best == null) {
                        planOf[s - g.lo] = -1;
                        none++;
                        rep.append(s).append(" none (search ").append(g.searchTicks[s - g.lo]).append(")\n");
                        continue;
                    }
                    List<TrapPrePlans.Step> steps = g.cands.get(best[0]).subList(0, best[1]);
                    String key = key(steps);
                    Integer idx = seen.get(key);
                    if (idx == null) {
                        idx = plans.size();
                        plans.add(new ArrayList<>(steps));
                        seen.put(key, idx);
                    }
                    planOf[s - g.lo] = idx;
                    hitOnly += best[2] > 0 ? 1 : 0;
                    fast += best[3] != 0 ? 1 : 0;
                    intoWall += best[3] >= 2 ? 1 : 0;
                    thin += bestSturdy == 2 ? 1 : 0;
                    narrow += bestSturdy == 1 ? 1 : 0;
                    alignWall += bestAlignBad ? 1 : 0;
                    int own = g.searchTicks[s - g.lo];
                    better += own > best[1] || own < 0 ? 1 : 0;
                    minT = Math.min(minT, best[1]);
                    maxT = Math.max(maxT, best[1]);
                    rep.append(s).append(' ').append(best[1]).append(" ticks (search ").append(own).append(")")
                            .append(best[2] > 0 ? " hits " + best[2] : "").append(best[3] == 1 ? " fast" : best[3] > 1 ? " fast into a wall" : "")
                            .append(bestSturdy == 2 ? " thin" : bestSturdy == 1 ? " narrow" : "")
                            .append(bestAlignBad ? " align meets a wall" : "").append('\n');
                }
                pairs.add(new TrapPrePlans.Pair(g.room, g.sx, g.sy, g.sz, g.dx, g.dy, g.dz, g.fromX, g.fromY, g.fromZ,
                        g.lo, planOf, plans));
                avoids.add(g.avoid);
                sum.append(String.format(Locale.US, "%s %s: %d plans for %d speeds, none %d, wall-touching %d, too fast "
                                + "to stop %d (into a wall %d), narrow margin %d, thin margin %d, align meets a wall %d%s, "
                                + "shorter than its own search %d, ticks %d..%d; ", g.room, g.what, plans.size(), n, none,
                        hitOnly, fast, intoWall, narrow, thin, alignWall, g.tight ? " (tight node)" : "", better, minT,
                        maxT));
            }
        }
        if (merge) {
            sum.append(mergeBundled(pairs, avoids));
        }
        byte[] bin = TrapPrePlans.encode(pairs);
        Files.createDirectories(out.getParent());
        Files.write(out, bin);
        String line = bin.length + " bytes; " + sum;
        Files.writeString(out.resolveSibling(out.getFileName() + ".report.txt"), line + "\n" + rep);
        return line;
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    /** {@link #pack}'s merge with the bundled table, into {@code pairs}; @return a summary for the report line. */
    private static String mergeBundled(List<TrapPrePlans.Pair> pairs, List<java.util.Set<Integer>> avoids) throws Exception {
        List<TrapPrePlans.Pair> old;
        try (java.io.InputStream in = TrapPrePlans.class.getResourceAsStream(TrapPrePlans.RESOURCE)) {
            old = in == null ? List.of() : TrapPrePlans.decode(in.readAllBytes());
        }
        StringBuilder sum = new StringBuilder("merged with the bundled table: ");
        for (TrapPrePlans.Pair o : old) {
            int at = -1;
            for (int i = 0; i < pairs.size() && at < 0; i++) {
                TrapPrePlans.Pair n = pairs.get(i);
                if (n.room().equals(o.room()) && same(n.sx(), o.sx()) && same(n.sy(), o.sy()) && same(n.sz(), o.sz())
                        && same(n.dx(), o.dx()) && same(n.dy(), o.dy()) && same(n.dz(), o.dz())) {
                    at = i;
                }
            }
            if (at < 0) {
                boolean live = inRoute(o);
                if (live) {
                    pairs.add(o);
                }
                sum.append(o.room()).append(live ? " pair kept; " : " pair no longer in the route - dropped; ");
                continue;
            }
            TrapPrePlans.Pair n = pairs.get(at);
            if (!same(n.fromX(), o.fromX()) || !same(n.fromY(), o.fromY()) || !same(n.fromZ(), o.fromZ())) {
                sum.append(o.room()).append(" pair starts elsewhere now - bundled walks dropped; ");
                continue;
            }
            int lo = Math.min(n.speedLo(), o.speedLo());
            int hi = Math.max(n.speedLo() + n.planOf().length, o.speedLo() + o.planOf().length) - 1;
            int[] planOf = new int[hi - lo + 1];
            List<List<TrapPrePlans.Step>> plans = new ArrayList<>();
            Map<String, Integer> seen = new HashMap<>();
            int fromNew = 0;
            int none = 0;
            for (int s = lo; s <= hi; s++) {
                List<TrapPrePlans.Step> a = planAt(n, s);
                // A speed this run searched keeps only this run's walk (none = it plans live): an older walk for it
                // may come from a start or a rule since changed. Speeds outside the run's range keep the bundled walk.
                boolean searched = s >= n.speedLo() && s < n.speedLo() + n.planOf().length
                        && (avoids.get(at) == null || avoids.get(at).contains(s));
                List<TrapPrePlans.Step> pick = a != null || searched ? a : planAt(o, s);
                if (pick == null) {
                    planOf[s - lo] = -1;
                    none++;
                    continue;
                }
                fromNew += pick == a ? 1 : 0;
                planOf[s - lo] = seen.computeIfAbsent(key(pick), k -> {
                    plans.add(pick);
                    return plans.size() - 1;
                });
            }
            pairs.set(at, new TrapPrePlans.Pair(n.room(), n.sx(), n.sy(), n.sz(), n.dx(), n.dy(), n.dz(), n.fromX(),
                    n.fromY(), n.fromZ(), lo, planOf, plans));
            sum.append(String.format(Locale.US, "%s to (%.1f, %.1f): speeds %d..%d, %d from this run, none %d; ",
                    o.room(), o.dx(), o.dz(), lo, hi, fromNew, none));
        }
        return sum.toString();
    }

    /** The trap route still has a PATH pair between this bundled pair's two nodes. */
    private static boolean inRoute(TrapPrePlans.Pair o) {
        Route r = com.killer560.hub.autotrap.AutoTrap.routeFor(o.room());
        if (r == null) {
            return false;
        }
        for (RouteNode n : r.nodes()) {
            RouteNode d = n.type == RouteNode.Type.PATH && r.isPathSource(n) ? r.pathDestination(n) : null;
            if (d != null && same(n.x, o.sx()) && same(n.y, o.sy()) && same(n.z, o.sz()) && same(d.x, o.dx())
                    && same(d.y, o.dy()) && same(d.z, o.dz())) {
                return true;
            }
        }
        return false;
    }

    private static List<TrapPrePlans.Step> planAt(TrapPrePlans.Pair p, int speed) {
        int i = speed - p.speedLo();
        return i < 0 || i >= p.planOf().length || p.planOf()[i] < 0 ? null : p.plans().get(p.planOf()[i]);
    }

    private static boolean same(double a, double b) {
        return Math.abs(a - b) < 0.01;
    }

    /**
     * A pair walked through crossings (TrapPrePlans.crossings: New Trap's pit exit, which one search from the pit floor
     * cannot find): their gates, the first leg's snapshot and each later leg's, read on the client thread.
     */
    private record Via(Ap3RoutePlanner.Gate[] gates, Ap3RoutePlanner.Terrain snap, Ap3RoutePlanner.Terrain[] legs) {
    }

    private static Via via(Minecraft mc, LocalPlayer p, RouteCoords.Frame f, PairGen g, World w) {
        double[][] c = TrapPrePlans.crossingsReal(f, g.dx, g.dy, g.dz);
        if (c == null) {
            return null;
        }
        Ap3RoutePlanner.Gate[] gates = new Ap3RoutePlanner.Gate[c.length];
        for (int i = 0; i < c.length; i++) {
            gates[i] = Ap3TrapWalk.gateAt(new Vec3(c[i][0], c[i][1], c[i][2]), c[i][3], c[i][4], true);
        }
        return new Via(gates, Ap3RouteRunner.Snap.of(mc.level, p, List.of(gates[0]), w.start),
                Ap3TrapWalk.legSnaps(mc.level, p, gates, w.gate, w.start));
    }

    /**
     * The full first search from {@code from} to {@code to} (through {@code via} in two legs when there is one), its steps
     * appended to {@code out}; @return null, or why it failed.
     */
    private static String leg(Ap3RouteMath.RouteState from, Ap3RoutePlanner.Gate to, Ap3RouteRunner.Snap snap, Via via,
                              Ap3DiscretePlanner.Model m, double budgetScale, List<Ap3RoutePlanner.Step> out) {
        Ap3RoutePlanner.Plan pl;
        if (via != null) {
            pl = Ap3TrapWalk.planVia(from, via.gates, 0, via.snap, via.legs, to, m, true, budgetScale, WALL_COST, null);
        } else {
            Ap3RoutePlanner.Options o = Ap3TrapWalk.options(m, from, to, true);
            o.budgetMs = (long) (o.budgetMs * budgetScale);
            o.wallCost = WALL_COST;
            pl = Ap3TrapWalk.fullPlan(from, List.of(to), snap, m, o);
        }
        if (!pl.complete || pl.steps.length == 0) {
            return pl.note + " - " + pl.diagnosis;
        }
        out.addAll(List.of(pl.steps));
        return null;
    }

    private record World(Ap3RouteMath.RouteState start, Ap3RoutePlanner.Gate gate, Ap3RouteRunner.Snap snap,
                         double ringX, double ringZ) {
    }

    private static World world(Minecraft mc, LocalPlayer p, RouteCoords.Frame f, PairGen g, boolean findFloor) {
        int rot = f.rotation();
        Vec3 to = RouteCoords.toReal(f, g.dx, g.dy, g.dz);
        double hx = Math.abs(RouteCoords.toReal(f, g.dx + g.relHalfX, g.dy, g.dz + g.relHalfZ).x - to.x);
        double hz = Math.abs(RouteCoords.toReal(f, g.dx + g.relHalfX, g.dy, g.dz + g.relHalfZ).z - to.z);
        double half = Math.min(hx, hz) * 0.8; // as RouteExecutor.tickPath's walk arrives
        Ap3RoutePlanner.Gate gate = g.through ? Ap3TrapWalk.gateAt(to, hx, hz, true) : Ap3TrapWalk.gateAt(to, half, half, false);
        Vec3 from = findFloor ? RouteCoords.toReal(f, g.startX, g.sy, g.startZ) : RouteCoords.toReal(f, g.fromX, g.fromY, g.fromZ);
        Ap3RouteMath.RouteState start = new Ap3RouteMath.RouteState();
        start.x = from.x;
        start.y = from.y;
        start.z = from.z;
        // Every walk is planned standing at rest on its floor: a warp lands him 0.05 above it with the ground flag of
        // wherever he stood before, so the walk waits for that landing (Ap3TrapWalk.begin) instead of guessing the flag.
        start.vy = -0.0784;
        start.onGround = true;
        start.yaw = p.getYRot();
        Ap3RouteRunner.Snap snap = Ap3RouteRunner.Snap.of(mc.level, p, List.of(gate), start);
        if (findFloor) {
            double floor = snap.floorAt(from.x, from.z);
            if (Double.isNaN(floor) || Math.abs(floor - from.y) > 1.0) {
                // the 0.6 box's grid corners can read a wall cell beside a node in a corner (New Trap's #7 in the pit):
                // then the block under the node itself decides, as it does for the walk at run time
                net.minecraft.core.BlockPos under = net.minecraft.core.BlockPos.containing(from.x, from.y - 0.01, from.z);
                if (mc.level.getBlockState(under).getCollisionShape(mc.level, under).isEmpty()) {
                    LOGGER.info("[TrapPrePlanGen] {}: no ground under {} (grid floor {})", g.what, from, floor);
                    return null;
                }
                floor = under.getY() + mc.level.getBlockState(under).getCollisionShape(mc.level, under).max(
                        net.minecraft.core.Direction.Axis.Y);
            }
            start.y = floor;
        }
        return new World(start, gate, snap, hx, hz);
    }

    private static Ap3DiscretePlanner.Model modelAt(Ap3DiscretePlanner.Model b, int speed) {
        Ap3DiscretePlanner.Model m = new Ap3DiscretePlanner.Model();
        m.baseSpeedAttr = speed / 1000.0;
        m.blockFriction = 0.6f;
        m.onGround = true;
        m.sneakMul = b.sneakMul;
        m.maxUpStep = b.maxUpStep;
        m.tolerance = b.tolerance;
        m.trig = b.trig;
        m.yawSteerable = b.yawSteerable;
        m.yawStepCap = b.yawStepCap;
        m.sprintKeyHeld = true;
        return m;
    }

    private static List<Ap3RoutePlanner.Step> real(RouteCoords.Frame f, List<TrapPrePlans.Step> steps) {
        List<Ap3RoutePlanner.Step> out = new ArrayList<>(steps.size());
        for (TrapPrePlans.Step s : steps) {
            out.add(new Ap3RoutePlanner.Step(new Ap3DiscretePlanner.Action(s.fw(), s.st(), s.sneak()),
                    RouteCoords.toRealYaw(f, s.yaw()), s.jump(), s.sprint()));
        }
        return out;
    }

    /**
     * Plays {@code steps} from the pair's start at this speed and cuts it at the first tick he is inside the arrival
     * box (on the ground, unless a way out) and - for a node he stops on - would coast to rest inside its ring.
     * @return {ticks or -1, wall hits before it}
     */
    private static int[] arrive(World w, List<Ap3RoutePlanner.Step> steps, Ap3DiscretePlanner.Model m, boolean through,
                                boolean fast) {
        Ap3RouteMath.RouteState s = w.start.copy();
        Ap3RoutePlanner.Gate g = w.gate;
        Ap3RouteCollide.Shapes shapes = w.snap.shapes();
        int hits = 0;
        int sinceSprintChange = SPRINT_SETTLE;
        boolean wasSneak = false;
        for (int i = 0; i < steps.size(); i++) {
            Ap3RoutePlanner.Step st = steps.get(i);
            if (st.keys().fw() > 0 && !st.keys().sneak() && !st.sprint() && sinceSprintChange < SPRINT_SETTLE) {
                return new int[]{-1, hits}; // the game may sprint here and the model walks, or the other way round
            }
            boolean sneakMove = st.keys().sneak() && (st.keys().fw() != 0 || st.keys().st() != 0);
            if (sneakMove && !wasSneak) {
                // the game still moves at full pace the tick the sneak key goes down (the pose follows a tick later);
                // the model slows at once, and he ends up to half a block past the plan
                return new int[]{-1, hits};
            }
            wasSneak = st.keys().sneak();
            boolean was = s.sprinting;
            double px = s.x;
            double pz = s.z;
            Ap3RouteMath.step(s, st.keys(), st.yaw(), st.jump(), st.sprint(), m, shapes);
            sinceSprintChange = s.sprinting != was ? 0 : sinceSprintChange + 1;
            hits += s.hitWall ? 1 : 0;
            if (Math.abs(s.grazeOff) < KNIFE_EDGE) {
                return new int[]{-1, hits}; // the game can read this graze the other way and keep or drop the sprint
            }
            // a way out is crossed by the tick's travel, as the live walk reads it: a fast tick can step over its box
            boolean in = Math.abs(s.y - g.y) <= Ap3RoutePlanner.GATE_Y_TOLERANCE && (through
                    ? Ap3RoutePlanner.segmentHitsBox(px, pz, s.x, s.z, g.x - g.halfW, g.z - g.halfL, g.x + g.halfW, g.z + g.halfL)
                    : s.onGround && Math.abs(s.x - g.x) <= g.halfW && Math.abs(s.z - g.z) <= g.halfL);
            if (in && (through || coastsInside(s, w, m, shapes))) {
                return new int[]{i + 1, hits};
            }
            if (fast && in && i == steps.size() - 1) {
                // too fast to coast to rest in the ring from any tick: the whole plan, as the live walk plays it, and
                // the walk's own align finish stops him on the node (it overshoots: the last resort)
                return new int[]{i + 1, hits};
            }
        }
        return new int[]{-1, hits};
    }

    /** A wall graze this close (radians) to the minor-collision line is a coin flip in the game. */
    private static final double KNIFE_EDGE = Math.toRadians(0.25);
    private static final Ap3DiscretePlanner.Action IDLE = new Ap3DiscretePlanner.Action(0, 0, false);
    private static final Ap3DiscretePlanner.Action BACK = new Ap3DiscretePlanner.Action(-1, 0, false);

    /**
     * Lower is better: a clean stopping walk, one that arrives too fast with room to run on, one that touches a wall on
     * the way; each of those with a thin margin; last a fast arrival that runs into a wall behind the node.
     */
    private static int rank(int[] o, int sturdy) {
        return o[3] >= 2 ? 9 : (o[3] == 1 ? 1 : o[2] > 0 ? 2 : 0) + sturdy * 3;
    }

    /** A wall stands within about half a block of the node: three walked ticks from rest on it, any of 8 ways, meet one. */
    private static boolean tight(World w, Ap3DiscretePlanner.Model slow) {
        for (int k = 0; k < 8 && w.gate.mustLand; k++) {
            Ap3RouteMath.RouteState s = w.start.copy();
            s.x = w.gate.x;
            s.z = w.gate.z;
            s.y = w.gate.y;
            for (int i = 0; i < 3; i++) {
                Ap3RouteMath.step(s, new Ap3DiscretePlanner.Action(1, 0, false), k * 45f, false, false, slow, w.snap.shapes());
                if (s.hitWall) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The align that follows the walk, played as Ap3TrapWalk.tickAlign plays it (the discrete planner's keys, the yaw
     * at most one align step a tick) in this world. @return the ticks until it has settled on the node, or -1 when it
     * touches a wall or has not settled in ALIGN_SIM_TICKS.
     */
    private static int alignSim(World w, List<Ap3RoutePlanner.Step> steps, int len, Ap3DiscretePlanner.Model m) {
        Ap3RouteCollide.Shapes shapes = w.snap.shapes();
        Ap3RouteMath.RouteState s = w.start.copy();
        for (int i = 0; i < len; i++) {
            Ap3RoutePlanner.Step st = steps.get(i);
            Ap3RouteMath.step(s, st.keys(), st.yaw(), st.jump(), st.sprint(), m, shapes);
        }
        Ap3DiscretePlanner.Model am = new Ap3DiscretePlanner.Model();
        am.baseSpeedAttr = m.baseSpeedAttr;
        am.blockFriction = m.blockFriction;
        am.onGround = true;
        am.sneakMul = m.sneakMul;
        am.maxUpStep = m.maxUpStep;
        am.trig = m.trig;
        am.tolerance = Ap3Config.getInstance().getAlignTolerance();
        am.yawSteerable = true;
        am.yawStepCap = Ap3Executor.ALIGN_YAW_STEP_FOR_WALK;
        am.sprintKeyHeld = false;
        float cap = (float) Ap3Executor.ALIGN_YAW_STEP_FOR_WALK;
        int settle = 0;
        for (int t = 1; t <= ALIGN_SIM_TICKS; t++) {
            double ex = w.gate.x - s.x;
            double ez = w.gate.z - s.z;
            if (Math.max(Math.abs(ex), Math.abs(ez)) <= am.tolerance && Ap3AlignMath.horizontalZeroed(s.vx, s.vz)) {
                if (++settle >= Ap3Executor.ALIGN_SETTLE_TICKS) {
                    return t;
                }
                Ap3RouteMath.step(s, IDLE, s.yaw, false, false, m, shapes);
                continue;
            }
            settle = 0;
            Ap3DiscretePlanner.State ps = new Ap3DiscretePlanner.State();
            ps.ex = ex;
            ps.ez = ez;
            ps.vx = s.vx;
            ps.vz = s.vz;
            ps.sprinting = s.sprinting;
            ps.crouching = s.crouching;
            ps.sentYaw = s.yaw;
            Ap3DiscretePlanner.Plan p = Ap3DiscretePlanner.plan(ps, am);
            float yaw = s.yaw + net.minecraft.util.Mth.clamp(net.minecraft.util.Mth.wrapDegrees(p.yaw - s.yaw), -cap, cap);
            Ap3RouteMath.step(s, p.action, yaw, false, false, m, shapes);
            if (s.hitWall || !s.onGround) {
                return -1;
            }
        }
        return -1;
    }

    /** A too-fast arrival, played out and left to coast, meets a wall. */
    private static boolean coastsIntoWall(World w, List<Ap3RoutePlanner.Step> steps, int len, Ap3DiscretePlanner.Model m) {
        Ap3RouteCollide.Shapes shapes = w.snap.shapes();
        Ap3RouteMath.RouteState s = w.start.copy();
        for (int i = 0; i < len; i++) {
            Ap3RoutePlanner.Step st = steps.get(i);
            Ap3RouteMath.step(s, st.keys(), st.yaw(), st.jump(), st.sprint(), m, shapes);
        }
        for (int i = 0; i < 40 && s.speed() >= 0.003; i++) {
            Ap3RouteMath.step(s, IDLE, s.yaw, false, false, m, shapes);
            if (s.hitWall) {
                return true;
            }
        }
        return false;
    }

    /**
     * 0: the option still arrives, within a tick and with no new wall hit, from the eight starts NUDGE[0] around its
     * own; 1: only from those NUDGE[1] around; 2: neither.
     */
    /** Under the live walk's own stray limit (0.2), so a walk kept here is never refused there. */
    private static final double STRAY = 0.15;

    private static int robust(World w, List<Ap3RoutePlanner.Step> steps, Ap3DiscretePlanner.Model m, boolean through,
                              int[] o) {
        for (int level = 0; level < NUDGE.length; level++) {
            boolean all = true;
            for (int k = 0; k < 9 && all; k++) {
                if (k == 4) {
                    continue;
                }
                Ap3RouteMath.RouteState s = w.start.copy();
                s.x += (k % 3 - 1) * NUDGE[level];
                s.z += (k / 3 - 1) * NUDGE[level];
                int[] r = arrive(new World(s, w.gate, w.snap, w.ringX, w.ringZ), steps, m, through, (o[3] & 1) != 0);
                all = r[0] > 0 && Math.abs(r[0] - o[1]) <= 1 && r[1] <= o[2] && !strays(w, s, steps, m);
            }
            if (all) {
                return level;
            }
        }
        return NUDGE.length;
    }

    /** The live walk refuses a saved walk that leaves its own line by STRAY from a start this far off; so do we. */
    private static boolean strays(World w, Ap3RouteMath.RouteState from, List<Ap3RoutePlanner.Step> steps,
                                  Ap3DiscretePlanner.Model m) {
        Ap3RouteMath.RouteState a = w.start.copy();
        Ap3RouteMath.RouteState b = from.copy();
        double limit = Math.hypot(a.x - b.x, a.z - b.z) + STRAY;
        for (Ap3RoutePlanner.Step st : steps) {
            Ap3RouteMath.step(a, st.keys(), st.yaw(), st.jump(), st.sprint(), m, w.snap.shapes());
            Ap3RouteMath.step(b, st.keys(), st.yaw(), st.jump(), st.sprint(), m, w.snap.shapes());
            if (Math.hypot(a.x - b.x, a.z - b.z) > limit) {
                return true;
            }
        }
        return false;
    }

    /**
     * A walk that reaches the node too fast to stop on it, made to stop: cut up to STOP_BACK ticks early, then one
     * back-key tick or none, and no keys until he rests within STOP_NEAR of the node; the fewest driven ticks.
     * @return the room-relative steps, or null when no cut rests there
     */
    private static List<TrapPrePlans.Step> stopVariant(World w, List<TrapPrePlans.Step> rel, List<Ap3RoutePlanner.Step> re,
                                                       Ap3DiscretePlanner.Model m) {
        Ap3RouteCollide.Shapes shapes = w.snap.shapes();
        int len = re.size();
        Ap3RouteMath.RouteState[] after = new Ap3RouteMath.RouteState[len + 1];
        Ap3RouteMath.RouteState s = w.start.copy();
        for (int i = 0; i < len; i++) {
            Ap3RoutePlanner.Step st = re.get(i);
            Ap3RouteMath.step(s, st.keys(), st.yaw(), st.jump(), st.sprint(), m, shapes);
            after[i + 1] = s.copy();
        }
        int bestK = -1, bestA = 0, bestIdle = 0;
        double bestOff = 0;
        for (int k = len; k >= Math.max(1, len - STOP_BACK); k--) {
            for (int a = 0; a <= 1; a++) {
                if (bestK >= 0 && k + a > bestK + bestA) {
                    continue;
                }
                Ap3RouteMath.RouteState t = after[k].copy();
                float yaw = re.get(k - 1).yaw();
                boolean hit = false;
                for (int i = 0; i < a; i++) {
                    Ap3RouteMath.step(t, BACK, yaw, false, false, m, shapes);
                    hit |= t.hitWall;
                }
                int idle = 0;
                for (; idle < 40 && t.speed() >= 0.003; idle++) {
                    Ap3RouteMath.step(t, IDLE, yaw, false, false, m, shapes);
                    hit |= t.hitWall;
                }
                double off = Math.max(Math.abs(t.x - w.gate.x), Math.abs(t.z - w.gate.z));
                if (hit || !t.onGround || Math.abs(t.y - w.gate.y) > Ap3RoutePlanner.GATE_Y_TOLERANCE || off > STOP_NEAR
                        || bestK >= 0 && k + a == bestK + bestA && off >= bestOff) {
                    continue;
                }
                bestK = k;
                bestA = a;
                bestIdle = idle;
                bestOff = off;
            }
        }
        if (bestK < 0) {
            return null;
        }
        List<TrapPrePlans.Step> out = new ArrayList<>(rel.subList(0, bestK));
        float yaw = rel.get(bestK - 1).yaw();
        for (int i = 0; i < bestA; i++) {
            out.add(new TrapPrePlans.Step(-1, 0, false, false, false, yaw));
        }
        for (int i = 0; i < bestIdle; i++) {
            out.add(new TrapPrePlans.Step(0, 0, false, false, false, yaw));
        }
        return out;
    }

    /** The bundled table's walks of this pair as candidates, when it still starts at the same spot. */
    private static void seed(PairGen g) {
        g.seedLo = g.lo - WINDOW;
        g.seedOf = new int[g.hi - g.lo + 1 + 2 * WINDOW];
        java.util.Arrays.fill(g.seedOf, -1);
        try (java.io.InputStream in = TrapPrePlans.class.getResourceAsStream(TrapPrePlans.RESOURCE)) {
            for (TrapPrePlans.Pair o : in == null ? List.<TrapPrePlans.Pair>of() : TrapPrePlans.decode(in.readAllBytes())) {
                if (!o.room().equals(g.room) || !same(o.sx(), g.sx) || !same(o.sy(), g.sy) || !same(o.sz(), g.sz)
                        || !same(o.dx(), g.dx) || !same(o.dy(), g.dy) || !same(o.dz(), g.dz) || !same(o.fromX(), g.fromX)
                        || !same(o.fromY(), g.fromY) || !same(o.fromZ(), g.fromZ)) {
                    continue;
                }
                for (int i = 0; i < g.seedOf.length; i++) {
                    List<TrapPrePlans.Step> steps = planAt(o, g.seedLo + i);
                    g.seedOf[i] = steps == null ? -1 : intern(g, steps);
                }
            }
        } catch (java.io.IOException e) {
            LOGGER.info("[TrapPrePlanGen] {}: bundled table not read ({})", g.what, e.toString());
        }
    }

    private static boolean coastsInside(Ap3RouteMath.RouteState at, World w, Ap3DiscretePlanner.Model m,
                                        Ap3RouteCollide.Shapes shapes) {
        Ap3RouteMath.RouteState s = at.copy();
        for (int i = 0; i < 40 && s.speed() >= 0.003; i++) {
            Ap3RouteMath.step(s, IDLE, s.yaw, false, false, m, shapes);
            if (s.hitWall) {
                return false; // stopped by a wall beside the node: the align cannot steer him off it
            }
        }
        return Math.abs(s.x - w.gate.x) <= w.ringX && Math.abs(s.z - w.gate.z) <= w.ringZ;
    }

    /** Rotation 0: for each speed, every candidate searched within WINDOW speeds, shortest arrival first. */
    private static void pickOptions(PairGen g) throws Exception {
        RouteCoords.Frame f = g.f0;
        World w = g.w0;
        Ap3DiscretePlanner.Model base = g.base0;
        int n = g.hi - g.lo + 1;
        g.options = new ArrayList<>(n);
        g.good = new ArrayList<>(n);
        g.robust = new ArrayList<>(n);
        g.alignBad = new ArrayList<>(n);
        int searched = g.cands.size();
        int[] keyedOf = new int[searched];
        for (int c = 0; c < searched; c++) {
            keyedOf[c] = intern(g, sprintKeyed(g.cands.get(c)));
        }
        List<Runnable> jobs = new ArrayList<>();
        for (int s = g.lo; s <= g.hi; s++) {
            g.options.add(null);
            g.good.add(null);
            g.robust.add(null);
            g.alignBad.add(null);
            final int speed = s;
            jobs.add(() -> {
                Ap3DiscretePlanner.Model m = modelAt(base, speed);
                List<int[]> opts = new ArrayList<>();
                java.util.Set<Integer> tried = new java.util.LinkedHashSet<>();
                for (int o = speed - WINDOW; o <= speed + WINDOW; o++) {
                    int c0 = o < g.lo || o > g.hi ? -1 : g.candOf[o - g.lo];
                    if (c0 >= 0) {
                        tried.add(c0);
                        tried.add(keyedOf[c0]);
                    }
                    if (g.seedOf[o - g.seedLo] >= 0) {
                        tried.add(g.seedOf[o - g.seedLo]);
                    }
                }
                if (g.avoid != null && !g.avoid.contains(speed)) {
                    tried.clear(); // keeps its bundled walk (mergeBundled)
                }
                int cur = g.avoid == null ? -1 : g.seedOf[speed - g.seedLo];
                String curKey = cur < 0 ? null : key(cand(g, cur));
                java.util.Set<Integer> stops = new java.util.HashSet<>();
                for (int c : tried) {
                    List<TrapPrePlans.Step> rel = cand(g, c);
                    List<Ap3RoutePlanner.Step> re = real(f, rel);
                    int[] res = arrive(w, re, m, g.through, false);
                    if (res[0] > 0) {
                        opts.add(new int[]{c, res[0], res[1], 0});
                        continue;
                    }
                    if (g.through) {
                        continue;
                    }
                    List<TrapPrePlans.Step> stop = stopVariant(w, rel, re, m);
                    int sc = -1;
                    if (stop != null) {
                        synchronized (g) {
                            sc = intern(g, stop);
                        }
                    }
                    if (sc >= 0 && !tried.contains(sc) && stops.add(sc)) {
                        res = arrive(w, real(f, stop), m, false, false);
                        if (res[0] > 0) {
                            opts.add(new int[]{sc, res[0], res[1], 0});
                        }
                    }
                    res = arrive(w, re, m, false, true);
                    if (res[0] > 0) {
                        opts.add(new int[]{c, res[0], res[1], coastsIntoWall(w, re, res[0], m) ? 3 : 1});
                    }
                }
                opts.removeIf(o -> key(cand(g, o[0]).subList(0, Math.min(o[1], cand(g, o[0]).size()))).equals(curKey));
                Map<int[], Integer> sturdy = new java.util.IdentityHashMap<>();
                for (int[] o : opts) {
                    sturdy.put(o, robust(w, real(f, cand(g, o[0])), m, g.through, o));
                }
                java.util.Comparator<int[]> byRank = (a, b) -> rank(a, sturdy.get(a)) != rank(b, sturdy.get(b))
                        ? Integer.compare(rank(a, sturdy.get(a)), rank(b, sturdy.get(b))) : Integer.compare(a[1], b[1]);
                opts.sort(byRank);
                java.util.Set<int[]> aligns = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                if (g.tight) {
                    // the best few whose align plays out clear of the walls go first; the rest count as not clear
                    int tries = 0;
                    for (int[] o : opts) {
                        if (o[3] != 0 || tries >= (g.avoid == null ? ALIGN_TRIES : ALIGN_TRIES_AVOID) || aligns.size() >= ALIGN_KEEP) {
                            continue;
                        }
                        tries++;
                        if (alignSim(w, real(f, cand(g, o[0])), o[1], m) > 0) {
                            aligns.add(o);
                        }
                    }
                    opts.sort((a, b) -> aligns.contains(a) != aligns.contains(b) ? (aligns.contains(a) ? -1 : 1)
                            : byRank.compare(a, b));
                }
                List<int[]> kept = new ArrayList<>(opts.subList(0, Math.min(KEEP_MAX, opts.size())));
                int[] rb = new int[kept.size()];
                boolean[] ab = new boolean[kept.size()];
                for (int i = 0; i < kept.size(); i++) {
                    rb[i] = sturdy.get(kept.get(i));
                    ab[i] = g.tight && !aligns.contains(kept.get(i));
                }
                synchronized (g) {
                    g.options.set(speed - g.lo, kept);
                    g.good.set(speed - g.lo, filled(kept.size()));
                    g.robust.set(speed - g.lo, rb);
                    g.alignBad.set(speed - g.lo, ab);
                }
            });
        }
        runAll(jobs, Math.max(1, Runtime.getRuntime().availableProcessors() / 3), "options");
        g.rotations = 1;
    }

    private static List<TrapPrePlans.Step> cand(PairGen g, int c) {
        synchronized (g) {
            return g.cands.get(c);
        }
    }

    private static boolean[] filled(int n) {
        boolean[] b = new boolean[n];
        java.util.Arrays.fill(b, true);
        return b;
    }

    /**
     * Ticks after the model's sprint state changes during which a forward tick without the sprint key cannot be trusted
     * (trap-preplan-1130-fix4): the server sends his own sprint flag back about one round trip late and the client takes
     * it, and vanilla's double-tap restarts a sprint for a forward tick right after one without. New Trap #7 -> #8 at 550
     * pulsed forward / nothing / forward without sprint: the model walked the third tick, the game sprinted it, and the
     * walk hit a stair riser instead of stepping up. With the key held the game sprints whatever the echo says.
     */
    private static final int SPRINT_SETTLE = 7;

    /** The same walk with the sprint key held on every forward tick that is not a sneak. */
    private static List<TrapPrePlans.Step> sprintKeyed(List<TrapPrePlans.Step> steps) {
        List<TrapPrePlans.Step> out = new ArrayList<>(steps.size());
        for (TrapPrePlans.Step s : steps) {
            out.add(s.fw() > 0 && !s.sneak() && !s.sprint()
                    ? new TrapPrePlans.Step(s.fw(), s.st(), false, s.jump(), true, s.yaw()) : s);
        }
        return out;
    }

    private static int intern(PairGen g, List<TrapPrePlans.Step> steps) {
        return g.candIndex.computeIfAbsent(key(steps), k -> {
            g.cands.add(steps);
            return g.cands.size() - 1;
        });
    }

    private static String key(List<TrapPrePlans.Step> steps) {
        StringBuilder b = new StringBuilder(steps.size() * 12);
        for (TrapPrePlans.Step s : steps) {
            b.append(s.fw()).append(s.st()).append(s.sneak() ? 'S' : 's').append(s.jump() ? 'J' : 'j')
                    .append(s.sprint() ? 'R' : 'r').append(Float.floatToIntBits(s.yaw())).append(';');
        }
        return b.toString();
    }

    private static void runAll(List<Runnable> jobs, int threads, String what) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r, "killer560smod-trap-preplan-worker");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        try {
            List<Future<?>> fs = new ArrayList<>();
            for (Runnable j : jobs) {
                fs.add(pool.submit(j));
            }
            int done = 0;
            for (Future<?> fu : fs) {
                fu.get();
                done++;
                if (done % 50 == 0) {
                    status = what + " " + done + "/" + fs.size();
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** The surface grid the search's heuristic floods, one char per half-block cell: '.' none, else the height off the start (0-9 up, a-z down). */
    private static void logGrid(PairGen g, World w) {
        double[] grid = w.snap.surfaceGrid();
        double minX = grid[0], minZ = grid[1], cell = grid[4];
        int gw = (int) grid[2], gh = (int) grid[3];
        StringBuilder b = new StringBuilder();
        for (int j = 0; j < gh; j++) {
            b.append('\n').append(String.format(Locale.US, "%6.1f ", minZ + (j + 0.5) * cell));
            for (int i = 0; i < gw; i++) {
                double cx = minX + (i + 0.5) * cell, cz = minZ + (j + 0.5) * cell;
                double f = grid[5 + i * gh + j];
                char c;
                if (Math.abs(cx - w.start.x) < cell / 2 && Math.abs(cz - w.start.z) < cell / 2) {
                    c = 'S';
                } else if (Math.abs(cx - w.gate.x) < cell / 2 && Math.abs(cz - w.gate.z) < cell / 2) {
                    c = 'G';
                } else if (Double.isNaN(f)) {
                    c = '.';
                } else {
                    int d = (int) Math.round(f - w.start.y);
                    c = d >= 0 ? (char) ('0' + Math.min(d, 9)) : (char) ('a' + Math.min(-d - 1, 25));
                }
                b.append(c);
            }
        }
        LOGGER.info("[TrapPrePlanGen] {} {} grid x {}.. step {} start {} gate {},{},{}:{}", g.room, g.what, minX, cell,
                w.start.x + "," + w.start.y + "," + w.start.z, w.gate.x, w.gate.y, w.gate.z, b);
    }
}
