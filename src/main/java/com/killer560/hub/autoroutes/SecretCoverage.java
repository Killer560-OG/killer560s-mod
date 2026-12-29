package com.killer560.hub.autoroutes;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.shared.RecordCatalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which of a room's secrets his route can take (covsecrets-1202, killer560 12-02: the Bridges chest "is a huge waste of
 * time" and the route never goes there, yet the Autopilot valued the room at all 6 secrets and picked rooms by it). The
 * bundled room data lists each chest, item, bat and wither essence (never a lever); one is covered when a point of the route
 * (a node, its saved landing, a path's warp origins and landings) is within reach of it: {@value #BLOCK_REACH} from the eye to
 * a chest's or essence's edge (Secret Aura's), {@value #ITEM_REACH} of an item, {@value #BAT_REACH} of a bat. Where the data
 * cannot decide (its listed spots are not the room's secret count) the figure earlier runs of this route ended with is used
 * (a shared record keyed by room, tagged with {@link RouteTimes#hash} so an edited route starts fresh), else every secret.
 */
public final class SecretCoverage {

    static final double BLOCK_REACH = 4.5;
    static final double ITEM_REACH = 3.0;
    static final double BAT_REACH = 10.0;
    private static final double EYE = 1.62;

    private static final CostSamples LEARNED = new CostSamples(RecordCatalog.COVERED_SECRETS, 5, 160);
    /** Runs in a row that counted nothing before a route is taken to give nothing. */
    private static final int ZERO_RUNS = 3;
    /** room -> {route key, covered, total}; at most one per room name. */
    private static final Map<String, Object[]> CACHE = new HashMap<>();

    private SecretCoverage() {
    }

    /** The unfound secrets of {@code room} that {@code route} can still give: {@code unfound} less the ones it never reaches. */
    public static int reachable(String room, Route route, int total, int unfound) {
        if (route == null) {
            return unfound;
        }
        int covered = covered(room, route, total);
        // Those out of its reach and not taken this run are among the unfound.
        long never = covered >= total ? 0 : MissedSecrets.of(room).stream()
                .filter(s -> !MissedSecrets.gotThisRun(s) && !MissedSecrets.reached(route, s)).count();
        return Math.max(0, Math.min(covered, unfound - (int) Math.min(never, total - covered)));
    }

    /**
     * {@link #reachable} of a room whose route has yet to run. A route whose runs counted nothing is still worth one secret
     * until {@link #ZERO_RUNS} did: worth nothing it would never run again, so one bad run would decide for good.
     */
    public static int worth(String room, Route route, int total, int unfound) {
        int n = reachable(room, route, total, unfound);
        if (n > 0 || unfound <= 0 || covered(room, route, total) > 0) {
            return n;
        }
        double[] m = LEARNED.median(room);
        return m == null || m[1] < ZERO_RUNS || m[2] > 0 ? 1 : 0;
    }

    /** How many of the room's {@code total} secrets the route covers. */
    public static int covered(String room, Route route, int total) {
        String hash = RouteTimes.hash(route);
        String key = hash + java.util.Arrays.deepHashCode(points(route)); // the hash leaves out the saved landings
        Object[] c = CACHE.get(room);
        if (c != null && key.equals(c[0]) && (int) c[2] == total) {
            return (int) c[1];
        }
        int n = fromData(room, route, total);
        if (n < 0) {
            double[] m = hash.equals(LEARNED.tag(room)) ? LEARNED.median(room) : null;
            n = m == null ? total : (int) Math.max(0, Math.min(total, Math.round(m[0])));
        }
        CACHE.put(room, new Object[]{key, n, total});
        return n;
    }

    /** A route just ran to its end with {@code counted} secrets counted: kept for a room whose data cannot decide. */
    public static void learn(String room, Route route, int total, int counted) {
        if (route != null && fromData(room, route, total) < 0) {
            LEARNED.add(room, RouteTimes.hash(route), counted);
            CACHE.remove(room);
        }
    }

    /** From the bundled spots, or -1 when they are not the room's {@code total} secrets. */
    private static int fromData(String room, Route route, int total) {
        RoomEntry e = RoomDatabase.lookupByName(room);
        RoomEntry.SecretCoords sc = e == null ? null : e.secretCoords;
        if (sc == null) {
            return -1;
        }
        List<double[]> secrets = new ArrayList<>();
        add(secrets, sc.chest, 0);
        add(secrets, sc.wither, 0);
        add(secrets, sc.item, 1);
        add(secrets, sc.bat, 2);
        if (secrets.size() != total) {
            return -1;
        }
        double[][] pts = points(route);
        int spots = count(secrets.toArray(new double[0][]), pts);
        // The route's secret waits are evidence too: a lever click counts toward one (Bridges' lever), so the secrets it
        // waits for are its waits less the levers it reaches. When that still allows all of them, the spots may be wrong
        // (an item that reaches him another way): the data cannot decide.
        List<double[]> levers = new ArrayList<>();
        add(levers, sc.lever, 0);
        int waits = -count(levers.toArray(new double[0][]), pts);
        for (RouteNode n : route.nodes()) {
            waits += n.awaitEnabled && n.awaitCondition == RouteNode.AwaitCondition.SECRET ? n.awaitAmount : 0;
        }
        return decide(total, spots, waits);
    }

    /** Where he stands along {@code route}: its nodes, saved landings and path warps. */
    private static double[][] points(Route route) {
        List<double[]> points = new ArrayList<>();
        for (RouteNode n : route.nodes()) {
            points.add(new double[]{n.x, n.y, n.z});
            if (n.hasLanding) {
                points.add(new double[]{n.landingX, n.landingY, n.landingZ});
            }
            for (RouteNode.PathHop h : n.pathHops) {
                points.add(new double[]{h.ox(), h.oy(), h.oz()});
                points.add(new double[]{h.lx(), h.ly(), h.lz()});
            }
        }
        return points.toArray(new double[0][]);
    }

    /** {@code spots} of {@code total} by position, {@code waits} secrets awaited: fewer than all only when both say so (a route reaching no spot at all is undecided, never worth 0), else -1. */
    public static int decide(int total, int spots, int waits) {
        return spots >= total ? total : spots > 0 && waits < total ? spots : -1;
    }

    private static void add(List<double[]> into, List<RoomEntry.Pos> from, int kind) {
        if (from != null) {
            for (RoomEntry.Pos p : from) {
                into.add(new double[]{kind, p.x, p.y, p.z});
            }
        }
    }

    /**
     * How many {@code secrets} ({kind 0 chest or essence / 1 item / 2 bat, block x, y, z}) lie within reach of some
     * {@code points} ({feet x, y, z}, room-relative like the data). Public for the testkit.
     */
    public static int count(double[][] secrets, double[][] points) {
        int got = 0;
        for (double[] s : secrets) {
            for (double[] p : points) {
                if (reaches((int) s[0], s[1], s[2], s[3], p[0], p[1], p[2])) {
                    got++;
                    break;
                }
            }
        }
        return got;
    }

    /** Whether some point of {@code route} is within reach of the one secret at {@code rel} ({@code kind} as in {@link #count}). */
    static boolean reaches(Route route, int kind, net.minecraft.core.BlockPos rel) {
        return count(new double[][]{{kind, rel.getX(), rel.getY(), rel.getZ()}}, points(route)) > 0;
    }

    private static boolean reaches(int kind, double bx, double by, double bz, double px, double py, double pz) {
        if (kind == 2) {
            double dx = px - (bx + 0.5);
            double dy = py + EYE - (by + 0.5);
            double dz = pz - (bz + 0.5);
            return dx * dx + dy * dy + dz * dz <= BAT_REACH * BAT_REACH;
        }
        double reach = kind == 1 ? ITEM_REACH : BLOCK_REACH;
        double eye = py + (kind == 1 ? 0.5 : EYE);
        double dx = edge(px, bx);
        double dy = edge(eye, by);
        double dz = edge(pz, bz);
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    /** Distance from {@code a} to the block span [lo, lo + 1]. */
    private static double edge(double a, double lo) {
        return Math.max(Math.max(lo - a, a - (lo + 1)), 0.0);
    }
}
