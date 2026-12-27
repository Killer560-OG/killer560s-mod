package com.killer560.hub.autoroutes;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.util.ModLog;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Which secrets of a room his route leaves there, one by one. A secret is its room's name, kind and spot in the room data;
 * how his runs ended for it is kept in a shared record (taken by the route or not, taken by hand, seconds a fetch took),
 * the route's part tagged with {@link RouteTimes#hash} so an edited route starts fresh. Before any run of a route the
 * reach of its points decides ({@link SecretCoverage}).
 */
public final class MissedSecrets {

    private static final Logger LOGGER = ModLog.get("killer560smod-missedsecrets");

    public enum Kind { CHEST, ESSENCE, ITEM, BAT }

    /** A secret of {@code room} at its spot in the room data. */
    public record Secret(String room, Kind kind, BlockPos rel) {
        public String key() {
            return room + "|" + name();
        }

        public String name() {
            return kind.name().toLowerCase(Locale.ROOT) + " " + rel.getX() + "," + rel.getY() + "," + rel.getZ();
        }
    }

    /** What his route does with a secret. */
    public enum Verdict { TAKES, SOMETIMES, NEVER, UNKNOWN }

    /** {@link Verdict#SOMETIMES} and worse count as left once this share of the route's runs left it. */
    private static final double LEFT_SHARE = 0.5;
    /** An item is matched to its spot this far off it: it falls and is pushed. A bat flies. */
    private static final double ITEM_MATCH = 7.0;
    private static final double BAT_MATCH = 16.0;
    /** Ticks after a route's end until what is not taken counts as left (a click or a pickup still on its way). */
    private static final int SETTLE_TICKS = 40;
    /** Secrets he leaves on purpose: never fetched (the far chest of Bridges). */
    private static final Set<String> NEVER_FETCH = Set.of("Bridges|chest 41,52,21");

    private static final CostSamples STORE = new CostSamples(RecordCatalog.MISSED_SECRETS, 9, 1500);
    private static final Map<String, List<Secret>> BY_ROOM = new HashMap<>();
    /** Keys of the secrets got this run, and of those the ones no route took. */
    private static final Set<String> gotNow = new HashSet<>();
    private static final Set<String> handNow = new HashSet<>();
    private static final Set<String> fetchedNow = new HashSet<>();
    /** The one being fetched on its own path, or null. */
    private static Secret fetching;
    private static String endedRoom;
    private static int endedAt;

    private MissedSecrets() {
    }

    /** The room data's secrets of {@code room} (never a lever), empty when it lists other than the room's count. */
    public static List<Secret> of(String room) {
        List<Secret> known = BY_ROOM.get(room);
        if (known != null) {
            return known;
        }
        RoomEntry e = RoomDatabase.lookupByName(room);
        List<Secret> out = new ArrayList<>();
        if (e != null && e.secretCoords != null) {
            add(out, room, Kind.CHEST, e.secretCoords.chest);
            add(out, room, Kind.ESSENCE, e.secretCoords.wither);
            add(out, room, Kind.ITEM, e.secretCoords.item);
            add(out, room, Kind.BAT, e.secretCoords.bat);
            if (out.size() != e.secrets) {
                out.clear();
            }
            BY_ROOM.put(room, List.copyOf(out));
        }
        return out;
    }

    private static void add(List<Secret> into, String room, Kind kind, List<RoomEntry.Pos> from) {
        if (from != null) {
            for (RoomEntry.Pos p : from) {
                into.add(new Secret(room, kind, new BlockPos(p.x, p.y, p.z)));
            }
        }
    }

    public static Verdict verdict(Route route, Secret s) {
        String hash = route == null ? null : RouteTimes.hash(route);
        double[] m = hash != null && hash.equals(STORE.tag(s.key())) ? STORE.median(s.key()) : null;
        if (m != null) {
            return m[2] >= 1.0 ? Verdict.TAKES : m[2] <= 0.0 ? Verdict.NEVER : Verdict.SOMETIMES;
        }
        return route == null ? Verdict.UNKNOWN
                : SecretCoverage.reaches(route, s.kind().ordinal() < 2 ? 0 : s.kind() == Kind.ITEM ? 1 : 2, s.rel())
                ? Verdict.TAKES : Verdict.NEVER;
    }

    /** The secrets {@code route} is expected to leave in its room. */
    public static List<Secret> leaves(Route route) {
        if (route == null) {
            return List.of();
        }
        List<Secret> out = new ArrayList<>();
        for (Secret s : of(route.roomName())) {
            Verdict v = verdict(route, s);
            double[] m = v == Verdict.SOMETIMES ? STORE.median(s.key()) : null;
            if (v == Verdict.NEVER || m != null && 1.0 - m[2] >= LEFT_SHARE) {
                out.add(s);
            }
        }
        return out;
    }

    /** The room's secrets not got this run that may be fetched on their own. */
    public static List<Secret> left(String room) {
        RouteRunMemory.check();
        List<Secret> out = new ArrayList<>();
        for (Secret s : of(room)) {
            if (!gotNow.contains(s.key()) && fetchable(s)) {
                out.add(s);
            }
        }
        return out;
    }

    public static boolean fetchable(Secret s) {
        return s.kind() != Kind.BAT && !NEVER_FETCH.contains(s.key());
    }

    public static boolean gotThisRun(Secret s) {
        return gotNow.contains(s.key());
    }

    /** Seconds the last fetches of {@code s} took, pickup included, or -1. */
    public static double fetchSeconds(Secret s) {
        double[] m = STORE.median(s.key() + "|fetch");
        return m == null ? -1 : m[0];
    }

    /** How often he took {@code s} by hand. */
    public static int byHand(Secret s) {
        return STORE.count(s.key() + "|hand");
    }

    public static void fetching(Secret s) {
        fetching = s;
    }

    public static void fetched(Secret s, double seconds) {
        STORE.add(s.key() + "|fetch", seconds);
    }

    /** "1 item, 1 chest" of {@code secrets}. */
    public static String describe(List<Secret> secrets) {
        StringBuilder sb = new StringBuilder();
        for (Kind k : Kind.values()) {
            long n = secrets.stream().filter(s -> s.kind() == k).count();
            if (n > 0) {
                sb.append(sb.isEmpty() ? "" : ", ").append(n).append(' ').append(k.name().toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }

    /** A secret of his run ({@link RouteRunMemory}) in the room of {@code f}: matched to its spot, and who took it kept. */
    static void got(String key, Vec3 pos, String room) {
        RouteCoords.Frame f = RouteCoords.Frame.current();
        if (room == null || f == null || !room.equals(f.roomName())) {
            return;
        }
        boolean item = key.startsWith("item ");
        boolean bat = key.startsWith("bat ");
        double limit = item ? ITEM_MATCH : bat ? BAT_MATCH : 0.9;
        Secret best = null;
        double bestD = limit * limit;
        for (Secret s : of(room)) {
            if ((s.kind() == Kind.ITEM) != item || (s.kind() == Kind.BAT) != bat || gotNow.contains(s.key())) {
                continue;
            }
            double d = Vec3.atCenterOf(RouteCoords.toRealBlock(f, s.rel())).distanceToSqr(pos);
            if (s.equals(fetching) && d <= limit * limit) {
                best = s;
                break;
            }
            if (d <= bestD) {
                bestD = d;
                best = s;
            }
        }
        if (best == null) {
            return;
        }
        gotNow.add(best.key());
        if (best.equals(fetching)) {
            fetchedNow.add(best.key());
        } else if (!RouteExecutor.isRunning() && !room.equals(endedRoom)
                && !com.killer560.hub.modules.Activities.isRunning("autoclear")) {
            handNow.add(best.key());
            STORE.add(best.key() + "|hand", 1);
        }
    }

    static void forget(Vec3 pos, String room) {
        RouteCoords.Frame f = RouteCoords.Frame.current();
        if (f != null && room != null && room.equals(f.roomName())) {
            of(room).stream().filter(s -> RouteCoords.toRealBlock(f, s.rel()).equals(BlockPos.containing(pos)))
                    .forEach(s -> gotNow.remove(s.key()));
        }
    }

    static void newRun() {
        gotNow.clear();
        handNow.clear();
        fetchedNow.clear();
        endedRoom = null;
        fetching = null;
    }

    static void routeEnded(String room) {
        settle();
        endedRoom = room;
        endedAt = AwaitEvents.now();
    }

    static void tick() {
        if (endedRoom != null && AwaitEvents.now() - endedAt >= SETTLE_TICKS) {
            settle();
        }
    }

    /** The route that ended last: what it took and what it left. */
    private static void settle() {
        String room = endedRoom;
        endedRoom = null;
        Route route = room == null ? null : RouteStore.getInstance().forRoom(room);
        if (route == null) {
            return;
        }
        boolean full = RoomStatus.rooms().stream().anyMatch(r -> room.equals(r.name()) && r.unfound() <= 0);
        String hash = RouteTimes.hash(route);
        List<Secret> left = new ArrayList<>();
        for (Secret s : of(room)) {
            boolean fetched = fetchedNow.contains(s.key());
            boolean got = gotNow.contains(s.key()) && !fetched;
            if (handNow.contains(s.key()) || !got && !fetched && full) {
                continue;   // his own, a teammate's, or got in a way that names no spot: says nothing of the route
            }
            STORE.add(s.key(), hash, got ? 1 : 0);
            if (!got) {
                left.add(s);
            }
        }
        if (!left.isEmpty()) {
            LOGGER.info("[MissedSecrets] {}'s route left {}", room, left.stream().map(Secret::name).toList());
        }
    }

    /** Testkit. */
    public static CostSamples store() {
        return STORE;
    }
}
