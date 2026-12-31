package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.AutoRoutesFeature;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteBooms;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.autoroutes.SecretCoverage;
import com.killer560.hub.cheatutils.AutoGfsFeature;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which Superbooms Dungeon Autopilot spends when the hotbar holds fewer than the floor still asks for and no refill can come: those that
 * buy the most score. The others are left out of their routes, which are priced and run without them. With enough TNT there is no
 * plan and nothing here changes anything.
 */
final class BoomPlan {

    private static final Logger LOGGER = ModLog.get("killer560smod-boomplan");
    /** Up to this many booms of a route are chosen freely, past it only how many of the first ones. */
    private static final int FREE_CHOICE = 4;
    /** Kept back for the Prince while the plan goes for him: the wall round his tomb and the tomb. */
    private static final int PRINCE_BOOMS = 2;
    private static final double TOMB_SECONDS = 1.0;

    /** What each short route runs without, by room name; null while there is enough. */
    private static Map<String, RouteBooms.Part> parts;
    /** The tombs a room's Auto Crypt trips may open, by room key. */
    private static Map<String, Integer> tombs = Map.of();
    private static String said = "";

    private BoomPlan() {
    }

    /** One way to spend booms on one room or its tombs. */
    record Option(int booms, double value, Runnable take) {
    }

    static void clear() {
        parts = null;
        said = "";
    }

    static RouteBooms.Part of(String room) {
        return parts == null ? null : parts.get(room);
    }

    /** How many of {@code known} tombs in {@code roomKey} may be opened. */
    static int tombs(String roomKey, int known) {
        return parts == null ? known : Math.min(known, tombs.getOrDefault(roomKey, 0));
    }

    /**
     * The route's boom node {@code boom} is about to fire: what the route runs without from here (read again, he stands in the room now),
     * null when the boom is to be made. With none {@code held}, whatever the plan counted on, every boom of it is left out.
     */
    static RouteBooms.Part leaves(Route route, RouteCoords.Frame frame, RouteNode boom, boolean held) {
        RouteBooms.Part p = of(route.roomName());
        if (held && (p == null || !p.left().contains(boom))) {
            return null;
        }
        RouteBooms b = new RouteBooms(route, frame);
        p = b.without(held ? p.left() : new HashSet<>(b.booms));
        parts = parts == null ? new HashMap<>() : parts;
        parts.put(route.roomName(), p);
        return p;
    }

    /** Superbooms he can spend: the hotbar's, or no limit with an infinite one or a refill still to come. */
    private static int stock() {
        var player = Minecraft.getInstance().player;
        int held = player == null ? 0 : ItemIdentity.superbooms(player);
        return held < Integer.MAX_VALUE && com.killer560.hub.modules.Modules.installed("autogfs")
                && AutoGfsFeature.superboomsToCome(held) ? Integer.MAX_VALUE : held;
    }

    /** A room's route with Superbooms to make, the nodes of it this run still has and the secrets they give. */
    private record Todo(RoomStatus.Room room, Route route, RouteBooms booms, List<RouteNode> nodes, int worth) {
    }

    static void make(DungeonLayout layout, List<RoomStatus.Room> rooms, Set<String> secreted, AutopilotScore.State s, boolean party) {
        parts = null;
        int stock = stock();
        if (stock == Integer.MAX_VALUE) {
            return;
        }
        boolean cryptOn = AutoSecretConfig.getInstance().isAutoCrypt();
        Map<String, AutoCrypt.RoomTombs> known = cryptOn ? AutoCrypt.rooms() : Map.of();
        Map<String, RouteBooms> routes = new HashMap<>();
        int all = 0;
        for (RoomStatus.Room r : rooms) {
            Route route = r.unfound() <= 0 || r.isType("TRAP") || r.isType("PUZZLE") ? null : RouteStore.getInstance().forRoom(r.name());
            if (route != null && route.startNode() != null && route.nodes().stream().anyMatch(n -> n.type == RouteNode.Type.BOOM)) {
                AutoRoutesFeature.RoomRoute rr = AutoRoutesFeature.roomRoute(layout, r.room());
                RouteBooms b = new RouteBooms(route, rr == null ? null : rr.frame());
                if (!b.booms.isEmpty()) {
                    routes.put(r.name(), b);
                    all += b.booms.size();
                }
            }
        }
        // No more tombs are opened than the crypt bonus still pays for.
        int tombsLeft = Math.min(known.values().stream().mapToInt(AutoCrypt.RoomTombs::crypts).sum(),
                Math.max(0, AutopilotScore.CRYPT_CAP - Math.max(0, s.crypts())));
        int prince = AutoCrypt.princeRoom() != null ? PRINCE_BOOMS : 0;
        if (stock >= all + tombsLeft + prince) {
            return;
        }
        List<Todo> todo = new ArrayList<>();
        int wanted = tombsLeft + prince;
        for (RoomStatus.Room r : rooms) {
            RouteBooms b = routes.get(r.name());
            if (b != null) {
                Route route = RouteStore.getInstance().forRoom(r.name());
                boolean ran = secreted.contains(r.name());
                AutoSecretFeature.GoBack back = ran ? AutoSecretFeature.goBackAll(r) : null;
                List<RouteNode> nodes = !ran ? route.nodes() : back == null ? List.of() : back.nodes();
                int worth = ran ? back == null ? 0 : back.missing() : SecretCoverage.worth(r.name(), route, r.secrets(), r.unfound());
                todo.add(new Todo(r, route, b, nodes, worth));
                wanted += (int) b.booms.stream().filter(nodes::contains).count();
            }
        }
        if (stock >= wanted) {
            return;
        }
        double gains = 0;
        double seconds = 0;
        for (Todo t : todo) {
            gains += AutopilotScore.secretGain(s, t.worth(), party) + AutopilotScore.cryptGain(s, crypts(t.nodes()));
            seconds += seconds(t, t.nodes());
        }
        double rate = seconds > 0 ? gains / seconds : 0;
        Map<String, RouteBooms.Part> chosen = new HashMap<>();
        Map<String, Integer> tombsOf = new HashMap<>();
        List<List<Option>> groups = new ArrayList<>();
        for (Todo t : todo) {
            double whole = AutopilotScore.secretGain(s, t.worth(), party) + AutopilotScore.cryptGain(s, crypts(t.nodes()));
            double wholeSeconds = seconds(t, t.nodes());
            List<Option> ways = new ArrayList<>();
            for (Set<RouteNode> spent : choices(t.booms().booms)) {
                Set<RouteNode> left = new HashSet<>(t.booms().booms);
                left.removeAll(spent);
                RouteBooms.Part p = t.booms().without(left);
                List<RouteNode> kept = p.kept(t.nodes());
                double gain = AutopilotScore.secretGain(s, p.worth(t.worth(), t.nodes()), party)
                        + AutopilotScore.cryptGain(s, crypts(kept));
                ways.add(new Option(spent.size(), value(whole, wholeSeconds, gain, seconds(t, kept), rate),
                        () -> chosen.put(t.room().name(), p)));
            }
            groups.add(ways);
        }
        // The tombs of the rooms without a route are one pool: each room on its own would be credited the whole bonus.
        List<AutoCrypt.RoomTombs> loose = rooms.stream().filter(r -> !routes.containsKey(r.name()))
                .map(r -> known.get(Autopilot.keyOf(r))).filter(java.util.Objects::nonNull)
                .sorted(java.util.Comparator.comparingInt(AutoCrypt.RoomTombs::crypts).reversed()).toList();
        int pool = Math.min(tombsLeft, loose.stream().mapToInt(AutoCrypt.RoomTombs::crypts).sum());
        List<Option> ways = new ArrayList<>();
        for (int i = 0; i <= pool; i++) {
            int n = i;
            ways.add(new Option(n, value(AutopilotScore.cryptGain(s, pool), pool * TOMB_SECONDS,
                    AutopilotScore.cryptGain(s, n), n * TOMB_SECONDS, rate), () -> {
                int open = n;
                for (AutoCrypt.RoomTombs t : loose) {
                    // With every tomb wanted the Autopilot picks where; short of that the fullest rooms get them.
                    tombsOf.put(t.roomKey(), n == pool ? t.crypts() : Math.min(t.crypts(), open));
                    open = Math.max(0, open - t.crypts());
                }
            }));
        }
        groups.add(ways);
        spend(groups, Math.max(0, stock - prince)).forEach(o -> o.take().run());
        chosen.values().removeIf(p -> p.left().isEmpty());
        parts = chosen;
        tombs = tombsOf;
        String line = stock + " Superboom(s) for " + wanted + " wanted, no refill to come: left out "
                + chosen.entrySet().stream().map(e -> e.getKey() + " " + e.getValue().left().size()
                + (e.getValue().cut() == null ? "" : " (ends there)")).sorted().toList() + ", tombs " + new java.util.TreeMap<>(tombsOf);
        if (!line.equals(said)) {
            said = line;
            LOGGER.info("[BoomPlan] {}", line);
        }
    }

    private static double seconds(Todo t, List<RouteNode> nodes) {
        return nodes.isEmpty() ? 0 : AutopilotEstimates.routeWork(t.route(), nodes, 0);
    }

    /**
     * What taking a part is worth, against the whole: less the seconds it loses (getting the missing score elsewhere at {@code rate} a
     * second, minus the time the part left out would have taken), and between equal losses the score.
     */
    static double value(double whole, double wholeSeconds, double gain, double seconds, double rate) {
        double lost = rate > 0 ? Math.max(0, (whole - gain) / rate - (wholeSeconds - seconds)) : 0;
        return 1e-3 * gain - lost;
    }

    static int crypts(List<RouteNode> nodes) {
        return (int) nodes.stream().filter(n -> n.type == RouteNode.Type.CRYPT).count();
    }

    /** The sets of {@code booms} worth trying, smallest first. */
    static <T> List<Set<T>> choices(List<T> booms) {
        List<Set<T>> out = new ArrayList<>();
        if (booms.size() > FREE_CHOICE) {
            for (int n = 0; n <= booms.size(); n++) {
                out.add(new HashSet<>(booms.subList(0, n)));
            }
            return out;
        }
        for (int bits = 0; bits < 1 << booms.size(); bits++) {
            Set<T> set = new HashSet<>();
            for (int i = 0; i < booms.size(); i++) {
                if ((bits >> i & 1) != 0) {
                    set.add(booms.get(i));
                }
            }
            out.add(set);
        }
        out.sort(java.util.Comparator.comparingInt(Set::size));
        return out;
    }

    /** One option of each group, together at most {@code stock} booms and the most value; of equal ones the fewest booms. */
    static List<Option> spend(List<List<Option>> groups, int stock) {
        double[] best = new double[stock + 1];
        Option[][] took = new Option[groups.size()][stock + 1];
        for (int g = 0; g < groups.size(); g++) {
            double[] next = new double[stock + 1];
            java.util.Arrays.fill(next, Double.NEGATIVE_INFINITY);
            for (int have = 0; have <= stock; have++) {
                for (Option o : groups.get(g)) {
                    if (o.booms() <= have && best[have - o.booms()] + o.value() > next[have] + 1e-9) {
                        next[have] = best[have - o.booms()] + o.value();
                        took[g][have] = o;
                    }
                }
            }
            best = next;
        }
        List<Option> out = new ArrayList<>();
        int have = stock;
        for (int g = groups.size() - 1; g >= 0; g--) {
            out.add(took[g][have]);
            have -= took[g][have].booms();
        }
        return out;
    }
}
