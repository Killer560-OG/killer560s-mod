package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.AutoClearFeature;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.SealedPocket;
import com.killer560.hub.scorecalc.ScoreCalculator;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import com.killer560.hub.secretwaypoints.CryptScanner;
import com.killer560.hub.util.ClientChunks;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Auto Crypt's memory of the dungeon: every crypt and prince tomb {@link CryptScanner} has read in a room of the map, and
 * what the run does about its Prince. Nothing is guessed: a tomb is known only once its room's chunks were on the
 * client, and is dropped the moment a block of it is seen gone or Auto Clear is finished with it. Each room is read once,
 * a slice a tick ({@link #read}).
 */
public final class AutoCrypt {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autosecret");

    /** One known tomb and the room (candidate key) it stands in. */
    record Site(CryptScanner.Found found, String roomKey) {
        boolean prince() {
            return found.type() == CryptScanner.Type.PRINCE;
        }

        /** Squared distance from {@code p} to the nearest block of the tomb. */
        double distSq(Vec3 p) {
            double best = Double.MAX_VALUE;
            for (BlockPos b : found.blocks()) {
                best = Math.min(best, p.distanceToSqr(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5));
            }
            return best;
        }
    }

    /** The standing tombs of one room. */
    record RoomTombs(String roomKey, int crypts, boolean prince) {
    }

    /** Rooms a decision may still read whole itself, for a crypt trip it is about to weigh. */
    static final int SCANS_PER_DECIDE = 3;
    /** Trips given to a room without one of its tombs opening before it is left for the run. */
    static final int MAX_TRIES = 2;
    /** Reading time a tick, and the ticks between two looks for a room to read once none was left. */
    private static final long READ_NANOS = 2_000_000L;
    private static final int LOOK_TICKS = 10;
    /** A route's crypt node opens the known tomb nearest to it, up to this far away. */
    private static final double NODE_REACH = 12;
    /**
     * Seconds the Prince takes once in his room, travel excluded: the warp to the wall round his tomb, a Superboom, the warp
     * to the tomb, a Superboom, the kill. Four sim runs took 18 to 26 ticks; the rest is what a real server's answers add.
     */
    static final double PRINCE_SECONDS = 1.3;
    /** How long after his death the tab's crypt count may still be without him. */
    private static final long TAB_MS = 3_000L;

    private static final Map<BlockPos, Site> KNOWN = new LinkedHashMap<>();
    /** Known tombs Auto Clear is finished with though they stand: out for this Autopilot run, back for the next. */
    private static final Map<BlockPos, Site> LEFT = new HashMap<>();
    private static final Set<String> SCANNED = new HashSet<>();
    private static final Map<String, Integer> TRIES = new HashMap<>();
    /** Rooms whose last crypt trip opened no tomb: no second one unless a tomb not known before is seen there. */
    private static final Set<String> NOTHING_OPENED = new HashSet<>();
    /** The dungeon all of it was read in ({@link LiveMapFeature#resetGeneration}). */
    private static int dungeon = -1;

    /** The room {@link #read} is at, its tiles, those still to read and the one under way. */
    private static String reading;
    private static int[] readingTiles;
    private static final ArrayDeque<int[]> TO_READ = new ArrayDeque<>();
    private static CryptScanner.Job job;
    private static int idle;

    /** The room a Prince this run can still get to stands in, null for none. */
    private static String princeRoom;
    /** The last decision had a way to him: only then he counts as had. */
    private static boolean wayToHim;
    /** And it is one nothing speaks against: a door way to his room and no trip to him tried. */
    private static boolean sureOfHim;
    /** A route still to run has a crypt node on his tomb (the last decision's answer); the rooms with a route to come, null before the first. */
    private static boolean byRoute;
    private static Set<String> routesToCome;
    /** The tab's crypts while he was last seen alive (-1: never), and when he died. */
    private static int cryptsBefore = -1;
    private static long killedMs;
    private static String said;

    private AutoCrypt() {
    }

    /** A new Autopilot run: what was read of this same dungeon is kept, every tomb still standing gets its tries again. */
    static void reset() {
        sameDungeon();
        KNOWN.putAll(LEFT);
        LEFT.clear();
        TRIES.clear();
        NOTHING_OPENED.clear();
        princeRoom = null;
        wayToHim = false;
        sureOfHim = false;
        byRoute = false;
        routesToCome = null;
        cryptsBefore = -1;
        killedMs = 0;
        said = null;
    }

    private static void sameDungeon() {
        if (dungeon != LiveMapFeature.resetGeneration()) {
            dungeon = LiveMapFeature.resetGeneration();
            KNOWN.clear();
            LEFT.clear();
            SCANNED.clear();
            TRIES.clear();
            NOTHING_OPENED.clear();
            TO_READ.clear();
            job = null;
        }
    }

    /** A slice of the rooms not read yet, every tick of a run: the plan can count on the Prince only once he is found. */
    static void read(Level level, DungeonLayout layout) {
        if (level == null || layout == null || !AutoSecretConfig.getInstance().isAutoCrypt()) {
            return;
        }
        sameDungeon();
        ScoreCalculator.Inputs in = ScoreCalculatorFeature.currentInputs();
        if (ScoreCalculatorFeature.isPrinceKilled()) {
            killedMs = killedMs == 0 ? System.currentTimeMillis() : killedMs;
        } else {
            cryptsBefore = in == null ? cryptsBefore : in.crypts();
        }
        if (job == null && TO_READ.isEmpty()) {
            if (--idle > 0) {
                return;
            }
            idle = LOOK_TICKS;
            for (RoomStatus.Room r : RoomStatus.rooms()) {
                if (unread(level, layout, r)) {
                    reading = Autopilot.keyOf(r);
                    readingTiles = layout.tiles(r.room());
                    for (int tile : readingTiles) {
                        TO_READ.add(LiveMapFeature.roomWorldBounds(tile));
                    }
                    idle = 0;
                    break;
                }
            }
            if (TO_READ.isEmpty()) {
                return;
            }
        }
        job = job == null ? new CryptScanner.Job(level, TO_READ.poll()) : job;
        List<CryptScanner.Found> found = job.step(READ_NANOS);
        if (found == null) {
            return;
        }
        job = null;
        add(found, reading);
        if (TO_READ.isEmpty() && loaded(level, readingTiles)) {
            SCANNED.add(reading);
        }
    }

    private static boolean unread(Level level, DungeonLayout layout, RoomStatus.Room r) {
        if ("Unknown".equals(r.name()) || r.isType("TRAP") || r.isType("BLOOD") || r.isType("PUZZLE")
                || SCANNED.contains(Autopilot.keyOf(r))) {
            return false;
        }
        int[] tiles = layout.tiles(r.room());
        return tiles != null && tiles.length > 0 && loaded(level, tiles);
    }

    private static void add(List<CryptScanner.Found> found, String key) {
        for (CryptScanner.Found f : found) {
            if (!LEFT.containsKey(f.anchor()) && KNOWN.putIfAbsent(f.anchor(), new Site(f, key)) == null) {
                NOTHING_OPENED.remove(key);
                if (f.type() == CryptScanner.Type.PRINCE) {
                    LOGGER.info("[Autopilot] Auto Crypt: a Prince's tomb in {} at {}", key, f.anchor().toShortString());
                }
            }
        }
    }

    /** Reads the tombs of rooms not read yet whose chunks the client has, and drops every known tomb that lost a block. */
    static void learn(Level level, DungeonLayout layout, Iterable<RoomStatus.Room> rooms) {
        if (level == null) {
            return;
        }
        sameDungeon();
        int scans = 0;
        for (RoomStatus.Room r : rooms) {
            if (scans >= SCANS_PER_DECIDE) {
                break;
            }
            if (unread(level, layout, r)) {
                scans++;
                String key = Autopilot.keyOf(r);
                SCANNED.add(key);
                for (int tile : layout.tiles(r.room())) {
                    add(CryptScanner.scan(level, LiveMapFeature.roomWorldBounds(tile)), key);
                }
            }
        }
        prune(level);
    }

    private static void prune(Level level) {
        KNOWN.values().removeIf(s -> {
            boolean open = opened(level, s.found());
            boolean gone = open || AutoClearFeature.tombTried(s.found().anchor());
            if (gone) {
                TRIES.remove(s.roomKey());   // the trips worked, or were for a tomb that is out now
                if (open) {
                    NOTHING_OPENED.remove(s.roomKey());
                } else {
                    LEFT.put(s.found().anchor(), s);
                }
            }
            return gone;
        });
    }

    private static boolean loaded(Level level, int[] tiles) {
        for (int tile : tiles) {
            int[] b = LiveMapFeature.roomWorldBounds(tile);
            if (b == null || !ClientChunks.allLoaded(level, b[0], b[1], b[2], b[3])) {
                return false;
            }
        }
        return true;
    }

    /** A block of the tomb is seen gone. Chunks the client does not have say nothing. */
    private static boolean opened(Level level, CryptScanner.Found f) {
        if (!ClientChunks.allLoaded(level, f.minX(), f.minZ(), f.maxX(), f.maxZ())) {
            return false;
        }
        for (BlockPos p : f.blocks()) {
            if (!CryptScanner.stillThere(level, f.type(), p)) {
                return true;
            }
        }
        return false;
    }

    /** The rooms (by candidate key) with a tomb still standing and trips left, in the order found. */
    static Map<String, RoomTombs> rooms() {
        Map<String, RoomTombs> out = new LinkedHashMap<>();
        for (Site s : KNOWN.values()) {
            if (triesLeft(s) && !NOTHING_OPENED.contains(s.roomKey()) && !SealedPocket.holds(s.found().anchor().asLong())) {
                out.merge(s.roomKey(), new RoomTombs(s.roomKey(), s.prince() ? 0 : 1, s.prince()),
                        (a, b) -> new RoomTombs(a.roomKey(), a.crypts() + b.crypts(), a.prince() || b.prince()));
            }
        }
        return out;
    }

    private static boolean triesLeft(Site s) {
        return TRIES.getOrDefault(s.roomKey(), 0) < MAX_TRIES;
    }

    /** A trip to this room's tombs begins ({@code n} 1), or never set off after all (-1). */
    static void tried(String roomKey, int n) {
        TRIES.merge(roomKey, n, Integer::sum);
    }

    /** A crypt trip to this room begins ({@code on}: no tomb opened so far, {@link #prune} takes it back), or never got there. */
    static void nothingOpened(String roomKey, boolean on) {
        if (on) {
            NOTHING_OPENED.add(roomKey);
        } else {
            NOTHING_OPENED.remove(roomKey);
        }
    }

    /** For the testkit: tombs known right now. */
    static int knownCount() {
        return KNOWN.size();
    }

    // ---- the Prince -------------------------------------------------------------------------------------------------

    /** Whether this run goes for the floor's Prince: Auto Crypt on, Auto Clear there to do it, and he is still alive. */
    private static boolean hunting() {
        return AutoSecretConfig.getInstance().isAutoCrypt() && AutoClearFeature.isAvailable()
                && !ScoreCalculatorFeature.isPrinceKilled();
    }

    /** Whether the run still gets to a Prince, asked before each decision reads its score state, which counts on him then. */
    static void look(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        String before = princeRoom;
        princeRoom = null;
        Minecraft mc = Minecraft.getInstance();
        boolean hunt = hunting() && mc.level != null;
        if (hunt && ItemIdentity.superboomSlot(mc.player) < 0) {
            com.killer560.hub.autoroutes.KitInBag.note(mc.player, "SUPERBOOM_TNT");
        } else if (hunt) {
            sameDungeon();
            prune(mc.level);
            for (Site s : KNOWN.values()) {
                RoomStatus.Room r = s.prince() && triesLeft(s) ? roomOf(rooms, s.roomKey()) : null;
                if (r != null && mine(r) && (dist.containsKey(r.room()) || !r.cleared())
                        && (princeRoom == null || s.roomKey().equals(before))) {
                    princeRoom = s.roomKey();
                }
            }
        }
        wayToHim = princeRoom != null && (wayToHim || before == null);
    }

    /** The room the plan takes the Prince in, null without one: it is visited whatever else the plan takes. */
    static String princeRoom() {
        return wayToHim ? princeRoom : null;
    }

    /** No teammate is in the room, nor on his way there for its Prince. */
    private static boolean mine(RoomStatus.Room r) {
        return !Autopilot.teammateInside(r) && !PartyLoop.takenByOther("PRINCE:" + Autopilot.keyOf(r));
    }

    private static RoomStatus.Room roomOf(List<RoomStatus.Room> rooms, String key) {
        for (RoomStatus.Room r : rooms) {
            if (Autopilot.keyOf(r).equals(key)) {
                return r;
            }
        }
        return null;
    }

    /** The Prince's bonus point while the plan counts on it, until the score shows it: his kill is part of the way to 300. */
    static int princeOwed(ScoreCalculator.Inputs in) {
        return !in.princeKilled() && counts() && (wayToHim || ScoreCalculatorFeature.isPrinceKilled())
                ? ScoreCalculator.PRINCE_BONUS : 0;
    }

    /**
     * Crypts past {@code tab} that are as good as had: those heard dying, and {@code owed} for the Prince. With the Prince
     * alive a kill heard is another crypt than his; once he is dead it may be him.
     */
    static int cryptsAhead(int tab, int owed) {
        int heard = ScoreCalculatorFeature.cryptsHeard();
        return ScoreCalculatorFeature.isPrinceKilled() ? Math.max(owed, heard)
                : Math.min(owed + heard, Math.max(owed, AutopilotScore.CRYPT_CAP - tab));
    }

    /**
     * {@link #cryptsAhead} for a tomb opened on the way. A living Prince counts only when the plan is sure of him and would
     * make a trip for the crypt should he fail (Solo 300): in any doubt the tomb is opened.
     */
    public static int cryptsAheadBeside(int tab) {
        ScoreCalculator.Inputs in = ScoreCalculatorFeature.currentInputs();
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        boolean owes = in != null && sureOfHim && !ScoreCalculatorFeature.isPrinceKilled()
                && cfg.getRunMode() != AutoSecretConfig.RunMode.PARTY && cfg.getMode() == AutoSecretConfig.Mode.SOLO_300;
        return cryptsAhead(tab, owes ? cryptOwed(in) : 0);
    }

    private static boolean counts() {
        return AutoSecretConfig.getInstance().isAutoCrypt() && AutoSecretFeature.isAutopilot();
    }

    /**
     * The crypt he also counts as while the tab has under five: with him, or once he is dead until the tab shows it. A route
     * whose crypt node opens his tomb counts that crypt itself.
     */
    static int cryptOwed(ScoreCalculator.Inputs in) {
        return in.crypts() < AutopilotScore.CRYPT_CAP && counts() && (!ScoreCalculatorFeature.isPrinceKilled()
                ? wayToHim && !byRoute
                : in.crypts() <= cryptsBefore && System.currentTimeMillis() - killedMs < TAB_MS) ? 1 : 0;
    }

    /**
     * This decision's trip for the Prince, or null when he needs none: a planned route has a crypt node on his tomb, or his
     * room's own clear is still to come and opens it. With several left it is the one nearest to the plan's other visits: a
     * run counts one Prince. {@code take}: the rooms whose secrets the plan takes, null for all.
     */
    static AutopilotPlanner.Candidate trip(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                           List<AutopilotPlanner.Candidate> cands, List<AutopilotPlanner.Candidate> later,
                                           Set<String> take, Set<String> clearsDone, AutopilotPlanner.Travel travel,
                                           Map<String, Double> travelByKey) {
        Set<String> routes = new HashSet<>();
        Set<String> clears = new HashSet<>();
        Set<String> visited = new HashSet<>();
        for (List<AutopilotPlanner.Candidate> side : List.of(cands, later)) {
            for (AutopilotPlanner.Candidate c : side) {
                boolean secret = c.kind() == AutopilotPlanner.Kind.SECRET;
                if (c.gain() <= 0 || c.teammateInside() || c.kind() == AutopilotPlanner.Kind.KEY
                        || secret && take != null && !take.contains(c.room())) {
                    continue;
                }
                visited.add(c.room());
                if (secret && !c.goBack()) {
                    routes.add(c.room());
                } else if (c.kind() == AutopilotPlanner.Kind.CLEAR) {
                    clears.add(c.room());
                }
            }
        }
        routesToCome = routes;
        byRoute = false;
        sureOfHim = false;
        if (princeRoom == null) {
            return null;
        }
        String by = null;
        AutopilotPlanner.Candidate best = null;
        double bestCost = Double.MAX_VALUE;
        for (Site s : KNOWN.values()) {
            RoomStatus.Room r = s.prince() && triesLeft(s) ? roomOf(rooms, s.roomKey()) : null;
            if (r == null || !mine(r) || byRoute) {
                continue;
            }
            if (routes.contains(s.roomKey()) && routeOpens(layout, r, s)) {
                byRoute = true;
                by = "a crypt node of the route in " + s.roomKey() + " takes him";
                princeRoom = s.roomKey();
            } else if (SealedPocket.holds(s.found().anchor().asLong())) {
                continue;   // no trip gets to him until a wall opens
            } else if (clears.contains(s.roomKey())) {
                if (by == null) {
                    by = "the clear of " + s.roomKey() + " takes him";
                    princeRoom = s.roomKey();
                }
            } else if (dist.containsKey(r.room()) && !AutoSecretFeature.noPathFromHere(s.roomKey())
                    && (r.cleared() || clearsDone.contains(r.name()) || !AutoClearFeature.isMobRoom(layout, r.room()))) {
                AutopilotPlanner.Candidate k = new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.PRINCE, s.roomKey(),
                        ScoreCalculator.PRINCE_BONUS, travelByKey.getOrDefault(s.roomKey(), 0.0) + PRINCE_SECONDS, false, -1);
                double cost = visited.contains(s.roomKey()) ? 0 : AutopilotPlanner.nearest(k, visited, travel);
                if (cost < bestCost) {
                    best = k;
                    bestCost = cost;
                }
            }
        }
        best = by == null ? best : null;
        princeRoom = best != null ? best.room() : princeRoom;
        wayToHim = by != null || best != null;
        RoomStatus.Room at = wayToHim ? roomOf(rooms, princeRoom) : null;
        sureOfHim = at != null && dist.containsKey(at.room()) && TRIES.getOrDefault(princeRoom, 0) == 0
                && !AutoSecretFeature.noPathFromHere(princeRoom);
        String line = by != null ? by : best != null ? "a trip to " + best.room() + " takes him" : "no way to him yet";
        if (!line.equals(said)) {
            said = line;
            LOGGER.info("[Autopilot] Auto Crypt: the Prince: {}", line);
        }
        return best;
    }

    /** Whether a crypt node of {@code r}'s route stands at the tomb {@code s}, nearer to it than to any other known one. */
    private static boolean routeOpens(DungeonLayout layout, RoomStatus.Room r, Site s) {
        Route route = RouteStore.getInstance().forRoom(r.name());
        int[] clay = route == null ? null : layout.clayRotation(r.room());
        if (clay == null) {
            return false;
        }
        RouteCoords.Frame frame = new RouteCoords.Frame(r.name(), clay[0], clay[1], clay[2]);
        for (RouteNode n : route.nodes()) {
            if (n.type() != RouteNode.Type.CRYPT) {
                continue;
            }
            Vec3 at = RouteCoords.toReal(frame, n.relativePos());
            double d = s.distSq(at);
            if (d <= NODE_REACH * NODE_REACH && KNOWN.values().stream().allMatch(o -> o.found().anchor().equals(s.found().anchor())
                    || !o.roomKey().equals(s.roomKey()) || o.distSq(at) > d)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the clear of the room {@code key} also kills the Prince: his known tomb stands in it and he is still wanted. */
    static boolean princeWithClear(String key) {
        return hunting() && KNOWN.values().stream().anyMatch(s -> s.prince() && s.roomKey().equals(key) && triesLeft(s));
    }

    /** The route running in {@code room} still has the crypt node ahead that opens the Prince's tomb: it is not cut short. */
    static boolean routeAheadOfPrince(DungeonLayout layout, String room) {
        if (!hunting() || com.killer560.hub.autoroutes.RouteExecutor.cryptNodesLeft() <= 0) {
            return false;
        }
        RoomStatus.Room r = roomOf(RoomStatus.rooms(), room);
        return r != null && KNOWN.values().stream().anyMatch(s -> s.prince() && s.roomKey().equals(room) && routeOpens(layout, r, s));
    }

    /**
     * Auto Clear is done with {@code in}'s mobs and the Prince's tomb {@code f} stands in or beside it: what he is left for,
     * or null to open it in this visit, the cheapest one there is.
     */
    public static String princeWaits(CryptScanner.Found f, String in) {
        if (Autopilot.princeTrip(in)) {
            return null;
        }
        if (Autopilot.rushOwed()) {
            return "the Blood Rush is still on";
        }
        if (Autopilot.onTheWay()) {
            return "this room is only on the way";
        }
        if (AutoSecretFeature.gapTooShort(PRINCE_SECONDS * 20)) {
            return "the puzzle's wait is too short for him";
        }
        if (byRoute) {
            return "a route's crypt node takes him";
        }
        DungeonLayout layout = DungeonLayout.current();
        int own = layout == null ? -1 : layout.roomAtWorld(f.anchor().getX(), f.anchor().getZ());
        RoomStatus.Room r = own < 0 ? null : RoomStatus.rooms().stream().filter(x -> x.room() == own).findFirst().orElse(null);
        if (r == null) {
            return null;
        }
        String key = Autopilot.keyOf(r);
        if ((routesToCome == null ? r.unfound() > 0 : routesToCome.contains(key)) && routeOpens(layout, r, new Site(f, key))) {
            return "a crypt node of the route in " + key + " takes him";
        }
        return !key.equals(in) && KNOWN.containsKey(f.anchor()) && triesLeft(KNOWN.get(f.anchor())) && mine(r)
                ? "the visit to " + key + " itself takes him" : null;
    }
}
