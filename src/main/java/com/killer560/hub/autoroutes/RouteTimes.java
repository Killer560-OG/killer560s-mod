package com.killer560.hub.autoroutes;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.shared.RecordCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * How long a route takes: what its own last whole runs took ({@link RecordCatalog#ROUTE_RUNS}, tagged with its content, so an
 * edited route starts over), and until it has one, its nodes. Each node costs what nodes of its kind took in every timed route
 * of every room: its type, whether it is a path's source (plus its saved warps) or arrival, and whether it waits for a secret.
 * The costs start at 350 of his runs (2,800 nodes) and learn from each route that runs to its end: a node's cost is the run
 * ticks from its start to the next node's start, kept in the shared store ({@link RecordCatalog#ROUTE_TIMES}). An estimate is
 * worked out only when a decision asks (one pass over the nodes and one to hash them, so nothing is cached).
 */
public final class RouteTimes {

    /** Run ticks a saved warp of a path adds (least squares over his 762 path sources on 11-29: 1.66). */
    static final double WARP_TICKS = 1.66;
    /** A node of a kind never timed. */
    private static final double UNKNOWN_TICKS = 5.0;
    /** The starting cost weighs as this many timed nodes of its kind. */
    private static final double PRIOR_WEIGHT = 5.0;
    /** A node held longer than this (a stuck wait) counts as this much. */
    private static final double MAX_SAMPLE_TICKS = 100.0;
    /** Mean run ticks per kind on 11-29 (a path source's without its warps). */
    private static final Map<String, Double> START = Map.ofEntries(
            Map.entry("PATH_SRC", 1.7), Map.entry("PATH_SRC+await", 6.9), Map.entry("PATH_DST", 0.3),
            Map.entry("PATH_DST+await", 7.3), Map.entry("ETHERWARP", 4.8), Map.entry("DUNGEON_BREAKER", 5.1),
            Map.entry("DUNGEON_BREAKER+await", 9.1), Map.entry("BOOM", 3.8), Map.entry("BOOM+await", 6.3),
            Map.entry("CRYPT", 6.6), Map.entry("CRYPT+await", 10.8), Map.entry("BAT", 8.1), Map.entry("BAT+await", 5.2));

    private static final CostSamples STORE = new CostSamples(RecordCatalog.ROUTE_TIMES, 40, 64);
    private static final CostSamples RUNS = new CostSamples(RecordCatalog.ROUTE_RUNS, 9, 400);

    /** The route running now and, per node begun in it: kind, ticks of its own (warps, a delay), run tick it began. */
    private static Route running;
    private static final List<Began> begun = new ArrayList<>();

    private record Began(String kind, double extra, long tick) {
    }

    private RouteTimes() {
    }

    /** A node's kind, and the ticks it adds beyond its kind's cost (a path's saved warps, a delay wait). */
    private record Kind(String key, double extra) {
    }

    private static Kind kind(RouteNode n, boolean pathSource) {
        boolean secret = n.awaitEnabled && n.awaitCondition == RouteNode.AwaitCondition.SECRET;
        double extra = n.awaitEnabled && n.awaitCondition == RouteNode.AwaitCondition.DELAY ? n.awaitAmount / 50.0 : 0.0;
        String key = n.type == RouteNode.Type.PATH ? (pathSource ? "PATH_SRC" : "PATH_DST") : n.type.name();
        if (n.type == RouteNode.Type.PATH && pathSource) {
            extra += WARP_TICKS * Math.max(1, n.pathHops.size());
        }
        return new Kind(secret ? key + "+await" : key, extra);
    }

    /** What a node of {@code kind} costs now: its starting figure drawn toward what such nodes took. */
    static double ticks(String kind) {
        double prior = START.getOrDefault(kind, UNKNOWN_TICKS);
        double[] m = STORE.median(kind);
        return m == null ? prior : (prior * PRIOR_WEIGHT + m[2] * m[1]) / (PRIOR_WEIGHT + m[1]);
    }

    /** Seconds a whole run of {@code route} takes from its start node: the median of its own, its nodes' price weighing as one more. */
    public static double seconds(Route route) {
        if (route == null) {
            return 0.0;
        }
        double nodes = nodeSeconds(route, route.nodes());
        double[] m = timed(route) ? RUNS.median(route.roomName()) : null;
        return m == null ? nodes : (m[0] * m[1] + nodes) / (m[1] + 1);
    }

    /** Seconds {@code only} (nodes of {@code route}, a go-back's missed ones say) take. */
    public static double seconds(Route route, List<RouteNode> only) {
        return only.size() >= route.nodes().size() ? seconds(route) : nodeSeconds(route, only);
    }

    /** Whether {@code route} as it is now has run whole. */
    public static boolean timed(Route route) {
        String held = RUNS.tag(route.roomName());
        return held != null && held.equals(hash(route));
    }

    /** {@link RouteExecutor}: a run of {@code route} from its start node to its end took {@code ticks}. */
    static void ranWhole(Route route, long ticks) {
        RUNS.add(route.roomName(), hash(route), ticks / 20.0);
    }

    /** A breaker node of a route: how far in it comes (a share of the route's time) and the blocks it breaks, a charge each. */
    public record Dig(double at, int blocks) {
    }

    /** The breaker nodes among {@code only}, nodes of {@code route}. Every picked block counts: they stand again ten seconds after a dig. */
    public static List<Dig> digs(Route route, List<RouteNode> only) {
        List<Dig> out = new ArrayList<>();
        double whole = nodeSeconds(route, only, out);
        out.replaceAll(d -> new Dig(whole <= 0 ? 0 : d.at / whole, d.blocks));
        return out;
    }

    private static double nodeSeconds(Route route, List<RouteNode> only) {
        return nodeSeconds(route, only, new ArrayList<>());
    }

    /** {@code digs} gets the breaker nodes, each at its second. */
    private static double nodeSeconds(Route route, List<RouteNode> only, List<Dig> digs) {
        double t = 0;
        int paths = 0;
        for (RouteNode n : route.nodes()) {
            boolean source = n.type == RouteNode.Type.PATH && paths++ % 2 == 0;
            if (only == route.nodes() || only.contains(n)) {
                if (n.type == RouteNode.Type.DUNGEON_BREAKER && !n.breakerBlocks.isEmpty()) {
                    digs.add(new Dig(t / 20.0, n.breakerBlocks.size()));
                }
                Kind k = kind(n, source);
                t += ticks(k.key) + k.extra;
            }
        }
        return t / 20.0;
    }

    /**
     * The route's content as a short stable text: every node's type, place, waits, warps and blocks, so a route read back
     * from its file has the same one and any edit (a node added, moved, removed or re-awaited, warps re-planned) a new one.
     */
    public static String hash(Route route) {
        long h = 0xcbf29ce484222325L;
        for (RouteNode n : route.nodes()) {
            h = mix(h, n.type.ordinal());
            h = mix(h, n.start ? 1 : 0);
            h = mix(h, Math.round(n.x * 100));
            h = mix(h, Math.round(n.y * 100));
            h = mix(h, Math.round(n.z * 100));
            h = mix(h, n.awaitEnabled ? 1 + n.awaitCondition.ordinal() : 0);
            h = mix(h, n.awaitAmount);
            h = mix(h, n.jumpCount);
            h = mix(h, n.item == null ? 0 : n.item.hashCode());
            h = mix(h, n.command == null ? 0 : n.command.hashCode());
            h = mix(h, n.pathHops.size());
            for (RouteNode.PathHop p : n.pathHops) {
                h = mix(h, p.target() == null ? 0 : p.target().asLong());
            }
            h = mix(h, n.breakerBlocks.size());
            for (net.minecraft.core.BlockPos b : n.breakerBlocks) {
                h = mix(h, b.asLong());
            }
        }
        return Long.toHexString(h);
    }

    private static long mix(long h, long v) {
        for (int i = 0; i < 8; i++) {
            h = (h ^ (v & 0xff)) * 0x100000001b3L;
            v >>>= 8;
        }
        return h;
    }

    /** {@link RouteExecutor}: {@code node} of {@code route} began at run tick {@code tick}. */
    static void began(Route route, RouteNode node, long tick) {
        if (route != running || (!begun.isEmpty() && tick < begun.get(begun.size() - 1).tick)) {
            running = route;
            begun.clear();
        }
        if (begun.size() < 256) {
            Kind k = kind(node, route.isPathSource(node));
            begun.add(new Began(k.key, k.extra, tick));
        }
    }

    /** The node under way does nothing for want of a Superboom: neither it nor what ran before it teaches a time. */
    static void unlearn() {
        running = null;
        begun.clear();
    }

    /** {@link RouteExecutor}: {@code route} ran to its end at run tick {@code ticks}; every node begun in this run learns. */
    static void completed(Route route, long ticks) {
        if (route == running) {
            for (int i = 0; i < begun.size(); i++) {
                Began b = begun.get(i);
                long next = i + 1 < begun.size() ? begun.get(i + 1).tick : ticks;
                double own = Math.max(0L, next - b.tick) - b.extra;
                STORE.add(b.kind, Math.max(0.0, Math.min(MAX_SAMPLE_TICKS, own)));
            }
        }
        running = null;
        begun.clear();
    }

    /** Testkit: the starting costs again, nothing learned (the sandbox store's file emptied too). */
    static void resetForTest() {
        STORE.clearForTest();
        RUNS.clearForTest();
        running = null;
        begun.clear();
    }
}
