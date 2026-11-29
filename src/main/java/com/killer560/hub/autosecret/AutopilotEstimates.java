package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.shared.RecordCatalog;

import java.util.Locale;

/**
 * What a Dungeons Autopilot action is estimated to take, kept true to what his own finished actions took (ac-estimate-1129,
 * killer560 2026-11-29: "the estimated time is really far off"; 370 actions of his F7 Solo runs that night were estimated
 * 1.8x too long: clears 1.5x, routes 1.6x, puzzles 2.5x, Boulder 4.8x). Three parts, all updated only when an action ends:
 * starting figures measured from those runs (a clear 1.0 s, a route 1.0 s + 0.26 s a node, each puzzle its own); the
 * route's seconds a node as a ratio of sums over the recent routes (the old average of each route's seconds / nodes put
 * the fixed second into every node and one slow 1-node route took it to 4.98 s); and for each room and kind a correction
 * factor, the median of real work / estimated work over its last {@value #KEEP} actions, kept for every instance in the
 * shared store ({@link RecordCatalog#AUTOPILOT_COSTS}), because one session sees most rooms once.
 */
final class AutopilotEstimates {

    static final double CLEAR_SECONDS_START = 1.0;
    static final double ROUTE_SECONDS_PER_NODE_START = 0.26;
    /** The fixed second of a route (its start and end), beside its seconds a node. */
    static final double ROUTE_BASE_SECONDS = 1.0;
    /** The least an action's own work counts as (a clear that ended inside its trip's estimate still took something). */
    static final double WORK_FLOOR = 0.25;
    private static final int KEEP = 9;
    private static final double MIN_FACTOR = 0.1;
    private static final double MAX_FACTOR = 10.0;
    /** The starting seconds a node weigh as this many nodes of routes; each finished route ages what came before it. */
    private static final double ROUTE_START_NODES = 40.0;
    private static final double ROUTE_AGING = 0.95;

    private static final CostSamples FACTORS = new CostSamples(RecordCatalog.AUTOPILOT_COSTS, KEEP, 400);
    private static double routeWork = ROUTE_SECONDS_PER_NODE_START * ROUTE_START_NODES;
    private static double routeNodes = ROUTE_START_NODES;

    private AutopilotEstimates() {
    }

    /** A learned action's key, or null for one that is not learned (a key pickup, an unexplored room, a go-back). */
    static String key(AutopilotPlanner.Candidate c) {
        return c.goBack() || c.kind() == AutopilotPlanner.Kind.KEY || c.kind() == AutopilotPlanner.Kind.EXPLORE ? null
                : c.kind() + ":" + c.room();
    }

    /** Real work over estimated work for {@code key}: its median, drawn toward 1 while it has few actions. */
    static double factor(String key) {
        double[] m = FACTORS.median(key);
        return m == null ? 1.0 : (m[1] * m[0] + 1.0) / (m[1] + 1.0);
    }

    /** {@code seconds} (a trip of {@code travel} and the work after it) with the work corrected by {@code key}'s factor. */
    static double corrected(String key, double seconds, double travel) {
        return key == null ? seconds : travel + Math.max(0.0, seconds - travel) * factor(key);
    }

    static AutopilotPlanner.Candidate corrected(AutopilotPlanner.Candidate c, double travel) {
        double s = corrected(key(c), c.seconds(), travel);
        return s == c.seconds() ? c
                : new AutopilotPlanner.Candidate(c.kind(), c.room(), c.gain(), s, c.teammateInside(), c.rushIndex(), c.goBack());
    }

    /** An action estimated at {@code seconds} (corrected, trip included) ended after {@code took}: its factor learns. */
    static void learn(String key, double took, double seconds, double travel) {
        if (key == null) {
            return;
        }
        double uncorrected = Math.max(WORK_FLOOR, (seconds - travel) / factor(key));
        double work = Math.max(WORK_FLOOR, took - travel);
        FACTORS.add(key, Math.max(MIN_FACTOR, Math.min(MAX_FACTOR, work / uncorrected)));
    }

    /** A route of {@code nodes} took {@code work} seconds (trip excluded): the seconds a node now. */
    static double learnRoute(double work, int nodes) {
        routeWork = routeWork * ROUTE_AGING + Math.max(0.0, work - ROUTE_BASE_SECONDS);
        routeNodes = routeNodes * ROUTE_AGING + nodes;
        return routeWork / routeNodes;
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

    /** Testkit: the starting figures again and the factors as the store's file has them. */
    static void resetForTest() {
        routeWork = ROUTE_SECONDS_PER_NODE_START * ROUTE_START_NODES;
        routeNodes = ROUTE_START_NODES;
        FACTORS.reloadForTest();
    }
}
