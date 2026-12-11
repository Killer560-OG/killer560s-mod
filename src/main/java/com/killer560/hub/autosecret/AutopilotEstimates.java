package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.autoroutes.RouteTimes;
import com.killer560.hub.shared.RecordCatalog;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a Dungeons Autopilot action is estimated to take, kept true to what his own finished actions took (ac-estimate-1129,
 * killer560 2026-11-29: "the estimated time is really far off"; 370 actions of his F7 Solo runs that night were estimated
 * 1.8x too long). A clear starts at 1.0 s and each puzzle at its own measured time. A route is priced by its own nodes
 * ({@link RouteTimes}: each node kind's cost learned from every timed route of every room), plus the warp onto its start
 * node when he is in the room off it (ap-adaptive-estimates-1129, killer560 2026-11-29: "if i change my auto routes it
 * should auto know that a rooms time will change"). Then for each room and kind a correction factor, the median of real
 * work / estimated work over its last {@value #KEEP} actions, kept for every instance in the shared store
 * ({@link RecordCatalog#AUTOPILOT_COSTS}); a route's factor is tagged with the route's content ({@link RouteTimes#hash}), so
 * an edited route starts from its new nodes' price with no factor. A room's factor from before the tags is still used,
 * turned into this route's terms, until a route of that room is timed.
 */
final class AutopilotEstimates {

    static final double CLEAR_SECONDS_START = 1.0;
    /** The least an action's own work counts as (a clear that ended inside its trip's estimate still took something). */
    static final double WORK_FLOOR = 0.25;
    /** The warp onto a route's start node (or a go-back's first node) from elsewhere in the room: 419 such warps on 11-29,
     *  median 6 ticks; an in-room route's work less its run took a median 0.25 s more than its run. */
    static final double START_WARP_SECONDS = 0.3;
    /** How the factors before ap-adaptive-estimates-1129 priced a route's work: 1.0 s + 0.26 s a node. */
    private static final double OLD_ROUTE_BASE = 1.0;
    private static final double OLD_ROUTE_PER_NODE = 0.26;
    private static final int KEEP = 9;
    private static final double MIN_FACTOR = 0.1;
    private static final double MAX_FACTOR = 10.0;

    private static final CostSamples FACTORS = new CostSamples(RecordCatalog.AUTOPILOT_COSTS, KEEP, 400);
    /** Per candidate room: the route its estimate was priced from, and the content tag and factor last applied. */
    private static final Map<String, Route> routes = new HashMap<>();
    private static final Map<String, String> tags = new HashMap<>();
    private static final Map<String, Double> applied = new HashMap<>();
    /** The action under way: its route's tag and the factor its estimate carries. */
    private static String startedTag;
    private static double startedFactor = 1.0;

    private AutopilotEstimates() {
    }

    /** A learned action's key, or null for one that is not learned (a key pickup, an unexplored room, a go-back). */
    static String key(AutopilotPlanner.Candidate c) {
        return c.goBack() || c.kind() == AutopilotPlanner.Kind.KEY || c.kind() == AutopilotPlanner.Kind.EXPLORE
                || c.kind() == AutopilotPlanner.Kind.CRYPT ? null
                : c.kind() + ":" + c.room();
    }

    /** Real work over estimated work for {@code key}: its median, drawn toward 1 while it has few actions. */
    static double factor(String key) {
        double[] m = FACTORS.median(key);
        double w = key.startsWith("PUZZLE:") ? PUZZLE_PRIOR : 1.0;
        return m == null ? 1.0 : (m[1] * m[0] + w) / (m[1] + w);
    }

    /**
     * A puzzle's fixed time is a guess the same for every floor, so its own timings win sooner (ap-roompick-1130: over his
     * stored puzzle actions, each predicted from the ones before it, the mean |log error| was 0.318 at weight 1, 0.268 at
     * 0.25; room secrets and clears stayed flat, 0.32, across weights, so they keep 1).
     */
    static final double PUZZLE_PRIOR = 0.25;

    /**
     * {@code key}'s factor for a run of {@code route} estimated at {@code work}: its own content's; none when another
     * version of the room's route was timed since; the room's untagged one (learned against the old 1 s + 0.26 s a node)
     * turned into this estimate's terms; else 1.
     */
    static double routeFactor(String key, Route route, double work) {
        String held = FACTORS.tag(key);
        if (held != null) {
            return held.equals(RouteTimes.hash(route)) ? factor(key) : 1.0;
        }
        if (FACTORS.median(key) == null) {
            return 1.0;
        }
        double old = factor(key) * (OLD_ROUTE_BASE + OLD_ROUTE_PER_NODE * route.nodes().size());
        return Math.max(MIN_FACTOR, Math.min(MAX_FACTOR, old / Math.max(WORK_FLOOR, work)));
    }

    /**
     * The work of a run of {@code route} for candidate {@code room}: its nodes, plus the warp onto its start node when he is
     * {@code offStart} blocks off it inside the room (-1 outside it: the trip from another room already ends on it).
     */
    static double routeWork(String room, Route route, double offStart) {
        routes.put(room, route);
        return RouteTimes.seconds(route) + (offStart > 1.5 ? START_WARP_SECONDS : 0.0);
    }

    /** A go-back's work in {@code roomName}: the warp onto its first missed node and those nodes. */
    static double goBackWork(String roomName, List<RouteNode> missed) {
        Route route = RouteStore.getInstance().forRoom(roomName);
        return START_WARP_SECONDS + (route == null ? 0.0 : RouteTimes.seconds(route, missed));
    }

    /** {@code seconds} (a trip of {@code travel} and the work after it) with the work corrected by {@code key}'s factor. */
    static double corrected(String key, double seconds, double travel) {
        return key == null ? seconds : travel + Math.max(0.0, seconds - travel) * factor(key);
    }

    static AutopilotPlanner.Candidate corrected(AutopilotPlanner.Candidate c, double travel) {
        String key = key(c);
        if (key == null) {
            return c;
        }
        Route route = c.kind() == AutopilotPlanner.Kind.SECRET ? routes.get(c.room()) : null;
        double work = Math.max(0.0, c.seconds() - travel);
        double f = route == null ? factor(key) : routeFactor(key, route, work);
        tags.put(c.room(), route == null ? null : RouteTimes.hash(route));
        applied.put(c.room(), f);
        double s = travel + work * f;
        return s == c.seconds() ? c
                : new AutopilotPlanner.Candidate(c.kind(), c.room(), c.gain(), s, c.teammateInside(), c.rushIndex(), c.goBack());
    }

    /** Autopilot took {@code c}: what its estimate was priced with, for {@link #learn}. */
    static void began(AutopilotPlanner.Candidate c) {
        startedTag = c.goBack() ? null : tags.get(c.room());
        startedFactor = c.goBack() ? 1.0 : applied.getOrDefault(c.room(), 1.0);
    }

    /** An action estimated at {@code seconds} (corrected, trip included) ended after {@code took}: its factor learns. */
    static void learn(String key, double took, double seconds, double travel) {
        learn(key, null, factor(key), took, seconds, travel);
    }

    /** The action {@link #began} ended after {@code took}: its factor learns, under its route's tag. */
    static void learnStarted(String key, double took, double seconds, double travel) {
        learn(key, startedTag, startedFactor, took, seconds, travel);
    }

    private static void learn(String key, String tag, double f, double took, double seconds, double travel) {
        if (key == null) {
            return;
        }
        double uncorrected = Math.max(WORK_FLOOR, (seconds - travel) / Math.max(MIN_FACTOR, f));
        double work = Math.max(WORK_FLOOR, took - travel);
        FACTORS.add(key, tag, Math.max(MIN_FACTOR, Math.min(MAX_FACTOR, work / uncorrected)));
    }

    /**
     * New Trap's Just Cleared route, his 11 finished runs of 2026-11-29 (median 8.5 s of work; the node count priced it at
     * 3.1 s, x0.39) less the align onto #6 that running into the pocket's wall replaced (newtrap-corner-1129, 0.3 s in the
     * sim). Every other trap route is priced by its node count.
     */
    static final double NEW_TRAP_SECONDS = 8.2;

    /** A trap room's route work: New Trap's measured time when the route's own model prices it lower. */
    static double trapRouteWork(String room, double work) {
        return "New Trap".equals(room) ? Math.max(NEW_TRAP_SECONDS, work) : work;
    }

    /** Seconds each Auto Puzzles auto takes standing in the room: his measured times (11-29), Ice Fill and Quiz unmeasured. */
    static double puzzleSeconds(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "ice fill" -> 12;
            case "ice path" -> 14;
            case "higher blaze", "lower blaze" -> 6.5;
            case "creeper beams" -> 4;
            case "boulder" -> 4.5;
            case "water board" -> 15;
            case "tic tac toe" -> 10;
            case "teleport maze" -> 7;
            case "quiz" -> 25;
            case "three weirdos" -> 1;
            default -> 30;
        };
    }

    /** Testkit: the factors and node costs as the store's files have them. */
    static void resetForTest() {
        FACTORS.reloadForTest();
        routes.clear();
        tags.clear();
        applied.clear();
        startedTag = null;
        startedFactor = 1.0;
    }
}
