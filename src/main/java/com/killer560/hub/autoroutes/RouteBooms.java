package com.killer560.hub.autoroutes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a route's Superbooms are for: the tomb, the secret or the way on that each still unblown one opens, so a route can be priced and
 * run with some of them left out ({@code autosecret.BoomPlan}).
 */
public final class RouteBooms {

    /** A warp this near to the way a boom faces goes through its wall, while the room is not loaded to look. */
    private static final double SAME_WAY_DEGREES = 60;
    /** Whether a warp was shut the last time its room was loaded, by {@link RouteRunMemory#nodeKey}; dropped with the run. */
    private static final Map<String, Boolean> SEEN = new HashMap<>();

    private final Route route;
    private final List<RouteNode> order;
    public final List<RouteNode> booms = new ArrayList<>();
    /** The boom that opens a node's tomb, or its secret wait's chest or item. */
    private final Map<RouteNode, RouteNode> opens = new IdentityHashMap<>();
    /** The boom that opens the way a warp or walk goes: without it the route ends there. */
    private final Map<RouteNode, RouteNode> ways = new IdentityHashMap<>();

    /** @param frame null while the room's rotation is not known */
    public RouteBooms(Route route, RouteCoords.Frame frame) {
        this.route = route;
        order = route.runOrder(route.startNode(), false);
        RouteNode last = null;
        boolean spent = false;   // its tomb or its way is found: a later warp in an unloaded room is taken as open
        for (RouteNode n : order) {
            boolean beside = last != null && n.sameTile(last);
            if (beside && (n.type == RouteNode.Type.CRYPT || secrets(n) > 0)) {
                opens.put(n, last);
                spent |= n.type == RouteNode.Type.CRYPT;
            }
            if (n.type == RouteNode.Type.BOOM) {
                if (!RouteRunMemory.boomedThisRun(RouteRunMemory.boomKey(route, n))) {
                    booms.add(n);
                    last = n;
                    spent = false;
                }
            } else if (last != null && (n.type == RouteNode.Type.ETHERWARP || route.isPathSource(n) || n.type == RouteNode.Type.WALK)) {
                Boolean shut = shut(frame, n);
                if (shut != null ? shut : beside && !spent && sameWay(last, n)) {
                    ways.put(n, last);
                }
                spent |= beside;
            }
        }
    }

    static void forget() {
        SEEN.clear();
    }

    /** Whether the world has {@code n}'s way shut now, null when that cannot be told. */
    private Boolean shut(RouteCoords.Frame frame, RouteNode n) {
        List<RouteNode.PathHop> hops = n.type == RouteNode.Type.PATH ? n.pathHops
                : n.type != RouteNode.Type.ETHERWARP || !n.hasLanding ? List.of() : List.of(new RouteNode.PathHop(n.x, n.y, n.z, n.yaw,
                n.pitch, net.minecraft.core.BlockPos.containing(n.landingX, n.landingY - 0.5, n.landingZ), n.landingX, n.landingY, n.landingZ));
        if (hops.isEmpty()) {
            return null;
        }
        String key = RouteRunMemory.nodeKey(route, n);
        int dead = frame == null ? RoutePathPlanner.NOT_LOADED
                : RoutePathPlanner.deadHop(frame, hops, RoutePathPlanner.breakerAir(route, frame, n));
        if (dead != RoutePathPlanner.NOT_LOADED && SEEN.size() < 512) {
            SEEN.put(key, dead >= 0);
        }
        return SEEN.get(key);
    }

    private static boolean sameWay(RouteNode boom, RouteNode warp) {
        RouteNode.PathHop hop = warp.type == RouteNode.Type.PATH && !warp.pathHops.isEmpty() ? warp.pathHops.get(0) : null;
        net.minecraft.world.phys.Vec3 a = net.minecraft.world.phys.Vec3.directionFromRotation(boom.pitch, boom.yaw);
        net.minecraft.world.phys.Vec3 b = net.minecraft.world.phys.Vec3.directionFromRotation(hop == null ? warp.pitch : hop.pitch(),
                hop == null ? warp.yaw : hop.yaw());
        return a.dot(b) > Math.cos(Math.toRadians(SAME_WAY_DEGREES));
    }

    /** The secrets {@code n} waits for (a crypt's wait counts kills). */
    private static int secrets(RouteNode n) {
        if (n.type == RouteNode.Type.CRYPT || n.awaitEnabled && n.awaitCondition != RouteNode.AwaitCondition.SECRET) {
            return 0;
        }
        return n.awaitEnabled ? Math.max(1, n.awaitAmount) : n.type == RouteNode.Type.BAT ? 1 : 0;
    }

    /**
     * The route without {@code left} of its booms: {@code lost} are the nodes that do nothing then, {@code shutWaits} those whose secrets
     * stay behind a wall, {@code cut} the first of the ones nothing runs from on (null: none), {@code alone} its booms with neither a tomb,
     * a wait nor a way behind them: each is taken to open a secret nothing waits for.
     */
    public record Part(Set<RouteNode> left, Set<RouteNode> lost, Set<RouteNode> shutWaits, RouteNode cut, Set<RouteNode> alone) {

        public List<RouteNode> kept(List<RouteNode> nodes) {
            return nodes.stream().filter(n -> !lost.contains(n)).toList();
        }

        /** What {@code nodes} still give of {@code worth} secrets. */
        public int worth(int worth, List<RouteNode> nodes) {
            if (nodes.stream().allMatch(n -> lost.contains(n) || n.type == RouteNode.Type.CRYPT
                    || n.type == RouteNode.Type.BOOM && !alone.contains(n))) {
                return 0;
            }
            int shut = 0;
            int open = 0;
            for (RouteNode n : nodes) {
                int own = secrets(n) + (alone.contains(n) ? 1 : 0);
                if (lost.contains(n) || shutWaits.contains(n)) {
                    shut += own;
                } else {
                    open += own;
                }
            }
            return cut != null ? Math.min(worth, open) : Math.max(0, worth - shut);
        }
    }

    public Part without(Set<RouteNode> left) {
        Set<RouteNode> lost = new HashSet<>();
        Set<RouteNode> shut = new HashSet<>();
        RouteNode cut = null;
        for (RouteNode n : order) {
            if (cut == null && ways.containsKey(n) && left.contains(ways.get(n))) {
                cut = n;
            }
            if (cut != null || left.contains(n) || n.type == RouteNode.Type.CRYPT && left.contains(opens.get(n))) {
                lost.add(n);
            } else if (opens.containsKey(n) && left.contains(opens.get(n))) {
                shut.add(n);
            }
        }
        Set<RouteNode> alone = new HashSet<>(booms);
        alone.removeAll(opens.values());
        alone.removeAll(ways.values());
        return new Part(left, lost, shut, cut, alone);
    }
}
