package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.autoroutes.RouteTimes;
import com.killer560.hub.shared.RecordCatalog;

import java.util.List;
import java.util.Locale;

/**
 * What a Dungeons Autopilot action is estimated to take. A clear starts at 1.0 s and each puzzle at its own measured time;
 * for each room and kind of these a correction factor, the median of real work / estimated work over its last {@value #KEEP}
 * actions, is kept for every instance in the shared store ({@link RecordCatalog#AUTOPILOT_COSTS}). A route is priced by
 * {@link RouteTimes} (its own whole runs, or its nodes until it has one), plus the warp onto its start node when he is in
 * the room off it: a factor of an action's whole time would also learn a route left early and the trip's own error.
 */
final class AutopilotEstimates {

    static final double CLEAR_SECONDS_START = 1.0;
    /** The least an action's own work counts as (a clear that ended inside its trip's estimate still took something). */
    static final double WORK_FLOOR = 0.25;
    /** The warp onto a route's start node (or a go-back's first node) from elsewhere in the room: 419 such warps on 11-29,
     *  median 6 ticks; an in-room route's work less its run took a median 0.25 s more than its run. */
    static final double START_WARP_SECONDS = 0.3;
    private static final int KEEP = 9;
    private static final double MIN_FACTOR = 0.1;
    private static final double MAX_FACTOR = 10.0;

    private static final CostSamples FACTORS = new CostSamples(RecordCatalog.AUTOPILOT_COSTS, KEEP, 400);

    private AutopilotEstimates() {
    }

    /** A learned action's key, or null for one that has no factor. */
    static String key(AutopilotPlanner.Candidate c) {
        return c.kind() == AutopilotPlanner.Kind.CLEAR || c.kind() == AutopilotPlanner.Kind.PUZZLE
                ? c.kind() + ":" + c.room() : null;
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
     * The work of a run of {@code route}, plus the warp onto its start node when he is {@code offStart} blocks off it inside
     * the room (-1 outside it: the trip from another room already ends on it).
     */
    static double routeWork(Route route, double offStart) {
        return routeWork(route, route.nodes(), offStart);
    }

    /** {@code nodes}: those of its nodes that run. */
    static double routeWork(Route route, List<RouteNode> nodes, double offStart) {
        return RouteTimes.seconds(route, nodes) + (offStart > 1.5 ? START_WARP_SECONDS : 0.0);
    }

    /** A go-back's work in {@code roomName}: the warp onto its first missed node and those nodes. */
    static double goBackWork(String roomName, List<RouteNode> missed) {
        Route route = RouteStore.getInstance().forRoom(roomName);
        if (missed.isEmpty() && SecretFetch.on()) {
            return START_WARP_SECONDS + SecretFetch.seconds(roomName);   // secrets fetched on their own paths
        }
        return START_WARP_SECONDS + (route == null ? 0.0 : RouteTimes.seconds(route, missed));
    }

    /** {@code seconds} (a trip of {@code travel} and the work after it) with the work corrected by {@code key}'s factor. */
    static double corrected(String key, double seconds, double travel) {
        return key == null ? seconds : travel + Math.max(0.0, seconds - travel) * factor(key);
    }

    static AutopilotPlanner.Candidate corrected(AutopilotPlanner.Candidate c, double travel) {
        double s = corrected(key(c), c.seconds(), travel);
        return s == c.seconds() ? c
                : new AutopilotPlanner.Candidate(c.kind(), c.room(), c.gain(), s, c.teammateInside(), c.rushIndex(), c.goBack(), c.crypts(), c.ownPath());
    }

    /** An action estimated at {@code seconds} (corrected, trip included) ended after {@code took}: its factor learns. */
    static void learn(String key, double took, double seconds, double travel) {
        if (key == null) {
            return;
        }
        double uncorrected = Math.max(WORK_FLOOR, (seconds - travel) / Math.max(MIN_FACTOR, factor(key)));
        double work = Math.max(WORK_FLOOR, took - travel);
        FACTORS.add(key, Math.max(MIN_FACTOR, Math.min(MAX_FACTOR, work / uncorrected)));
    }

    /** New Trap's built-in path until it has run whole once: what it takes, landing to way out, which its nodes price at half. */
    static final double NEW_TRAP_SECONDS = 6.0;

    /** A trap room's route work. */
    static double trapRouteWork(String room, Route route, double offStart) {
        double work = routeWork(route, offStart);
        return "New Trap".equals(room) && !RouteTimes.timed(route) ? Math.max(NEW_TRAP_SECONDS, work) : work;
    }

    /** Adaptive off, the fill is its pace: about 55 hops of "Ice Fill Delay" ticks, plus the start and the chests. */
    private static double iceFillSeconds() {
        var cfg = com.killer560.hub.autopuzzles.AutoPuzzlesConfig.getInstance();
        return cfg.isIceFillAdaptive() ? 12 : 2 + cfg.getIceFillDelayTicks() * 55 / 20.0;
    }

    /** Seconds each Auto Puzzles auto takes standing in the room: his measured times (11-29), Ice Fill and Quiz unmeasured. */
    static double puzzleSeconds(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "ice fill" -> iceFillSeconds();
            case "ice path" -> 14;
            case "higher blaze", "lower blaze" -> 6.5;
            case "creeper beams" -> 4;
            case "boulder" -> 4.5;
            case "water board" -> 15;
            case "tic tac toe" -> 10;
            case "teleport maze" -> 7;
            case "quiz" -> 25;
            case "three weirdos" -> 0.5;
            default -> 30;
        };
    }

    /** Testkit: the factors as the store's file has them. */
    static void resetForTest() {
        FACTORS.reloadForTest();
    }
}
