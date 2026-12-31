package com.killer560.hub.autoroutes;

import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What Auto Routes remembers for the rest of one dungeon run:
 * <ul>
 *   <li><b>His secrets</b> (chests, levers, skulls, item pickups, secret bats, mimic kills, reported by
 *   {@link AwaitEvents}) with where they were.</li>
 *   <li><b>Which nodes' awaits were met</b>, and with which secrets. A met await is met at once when the route
 *   reaches the node again; a first visit also counts an unused secret got within {@link #NEAR_NODE} blocks.</li>
 *   <li><b>Rooms whose route ran to the end</b>, which Auto Secret and Dungeon Autopilot treat as fully secreted.</li>
 * </ul>
 * A run is the live map's reset generation in one world ({@link LiveMapFeature#resetGeneration}).
 */
public final class RouteRunMemory {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");

    /** A remembered secret this close to a node (blocks) can meet that node's await. */
    public static final double NEAR_NODE = 6.0;

    /** One secret of his this run. {@code tick} is {@link AwaitEvents#now()} when it was got; {@code room} is the
     *  identified room it was got in ({@link LiveMapFeature#roomNameAt}), or null when the map did not know. */
    record Got(String key, Vec3 pos, int tick, String what, String room) {
        Got(String key, Vec3 pos, int tick, String what) {
            this(key, pos, tick, what, pos == null ? null : DungeonModel.roomNameAt(pos.x, pos.z));
        }
    }

    private static final Map<String, Got> got = new LinkedHashMap<>();
    /** Secrets a met await has used: never counted for a second node. */
    private static final Set<String> claimed = new HashSet<>();
    /** Secrets that raised the map's count: only those are taken back from it. */
    private static final Set<String> mapCounted = new HashSet<>();
    /** Nodes whose await (or bat node's kill) was met this run, by {@link #nodeKey}. */
    private static final Set<String> metNodes = new HashSet<>();
    /** Nodes that began this run, by {@link #nodeKey}: {@link #everyNodeFired}. */
    private static final Set<String> firedNodes = new HashSet<>();
    private static final Set<String> routedRooms = new HashSet<>();
    /** Bat / crypt nodes the route gave up on this run ({@link #nodeKey}), and their rooms: nothing automated goes back. */
    private static final Set<String> givenUpNodes = new HashSet<>();
    private static final Set<String> givenUpRooms = new HashSet<>();
    /** Boom nodes that blew blocks this run, by {@link #boomKey}. */
    private static final Set<String> boomedNodes = new HashSet<>();
    /** How far each room's route got this run: {nodes done, nodes in the route}, kept after a stop (the HUD's percent). */
    private static final Map<String, int[]> progress = new LinkedHashMap<>();
    /** Secret bats seen dying this run, by entity id, where they died - whoever killed them, route or not. */
    private static final Map<Integer, Vec3> deadBats = new LinkedHashMap<>();

    private static Object level;
    private static int generation = Integer.MIN_VALUE;

    private RouteRunMemory() {
    }

    /** Forgets everything when the run changed. Called before every read and write. */
    static void check() {
        Minecraft client = Minecraft.getInstance();
        int gen = DungeonModel.resetGeneration();
        if (client.level != level || gen != generation) {
            boolean had = !got.isEmpty() || !metNodes.isEmpty() || !routedRooms.isEmpty();
            boolean levelChanged = client.level != level;
            int oldGen = generation;
            int gotCount = got.size();
            int metCount = metNodes.size();
            int roomCount = routedRooms.size();
            level = client.level;
            generation = gen;
            clearAll();
            if (had) {
                LOGGER.info("[AutoRoutes] run memory cleared (new run)");
            }
            LOGGER.info("[RouteMemory] new run: generation {} -> {}, level changed={}, dropped {} secret(s), {} met node(s),"
                    + " {} routed room(s)", oldGen, gen, levelChanged, gotCount, metCount, roomCount);
        }
    }

    private static void clearAll() {
        MissedSecrets.newRun();
        got.clear();
        claimed.clear();
        mapCounted.clear();
        metNodes.clear();
        firedNodes.clear();
        routedRooms.clear();
        progress.clear();
        boomedNodes.clear();
        RouteBooms.forget();
        givenUpNodes.clear();
        givenUpRooms.clear();
        deadBats.clear();
    }

    /** A secret bat was seen dying. @return whether this is the first time this run (a floor has under 20; 64 kept). */
    static boolean batDied(int id, Vec3 pos) {
        check();
        if (deadBats.containsKey(id)) {
            return false;
        }
        if (deadBats.size() >= 64) {
            return true;
        }
        deadBats.put(id, pos);
        Got spawned = got.get("bat " + id);
        Vec3 home = spawned == null || spawned.pos() == null ? pos : spawned.pos();
        countOnMap("bat " + id, home.x, home.z);
        LOGGER.info("[RouteMemory] secret bat {} died at {} this run ({} so far; route running={})", id,
                String.format(Locale.ROOT, "%.1f,%.1f,%.1f", pos.x, pos.y, pos.z), deadBats.size(), RouteExecutor.isRunning());
        return true;
    }

    /** A bat seen alive is not dead: the client can lose one for a few ticks ({@link AwaitEvents}' vanish watch). */
    static void batAlive(int id) {
        check();
        Vec3 died = deadBats.remove(id);
        if (died == null) {
            return;
        }
        Got spawned = got.get("bat " + id);
        Vec3 home = spawned == null || spawned.pos() == null ? died : spawned.pos();
        if (mapCounted.remove("bat " + id)) {
            LiveMapFeature.noteSecretUndoneAt(home.x, home.z);
        }
        LOGGER.info("[RouteMemory] secret bat {} is alive after all - not dead ({} dead this run)", id, deadBats.size());
    }

    /** Secret bats counted (appeared or died) within {@code range} blocks of {@code pos} this run. */
    static int batsGotNear(Vec3 pos, double range) {
        check();
        int n = 0;
        for (Got g : got.values()) {
            if (g.key().startsWith("bat ") && g.pos() != null && g.pos().distanceToSqr(pos) <= range * range) {
                n++;
            }
        }
        return n;
    }

    /** Secret bats that died within {@code range} blocks of {@code pos} this run. */
    static int deadBatsNear(Vec3 pos, double range) {
        check();
        int n = 0;
        for (Vec3 p : deadBats.values()) {
            if (p.distanceToSqr(pos) <= range * range) {
                n++;
            }
        }
        return n;
    }

    /** For the testkit: forget the run, as a new run would. */
    public static void reset() {
        LOGGER.info("[RouteMemory] reset by the testkit");
        clearAll();
        Minecraft client = Minecraft.getInstance();
        level = client.level;
        generation = DungeonModel.resetGeneration();
    }

    /** Raises the map's count for his secret at (x, z). */
    static void countOnMap(String key, double x, double z) {
        if (LiveMapFeature.noteSecretTakenAt(x, z, key.startsWith("bat ") || key.startsWith("item "))) {
            mapCounted.add(key);
        }
    }

    /** A secret of his, by {@link AwaitEvents}' key ("block 123", "item 45", "bat 67", "mimic 89"). Once per key. */
    static void gotSecret(String key, Vec3 pos, String what) {
        check();
        if (pos != null && !got.containsKey(key)) {
            Got g = new Got(key, pos, AwaitEvents.now(), what);
            got.put(key, g);
            MissedSecrets.got(key, pos, g.room());
            // The map counts what and when Hypixel does: no lever or key pickup, a bat as it dies ({@link #batDied}), a
            // mimic on its chest's click (AwaitEvents).
            if (!isLever(g) && !key.startsWith("bat ") && !key.startsWith("mimic ")) {
                countOnMap(key, pos.x, pos.z);
            }
            LOGGER.info("[RouteMemory] remembered secret {} [{}] at {} in room {} tick {} ({} this run; route running={},"
                            + " Auto Clear running={})", what, key,
                    String.format(Locale.ROOT, "%.1f,%.1f,%.1f", pos.x, pos.y, pos.z), g.room() == null ? "?" : g.room(),
                    AwaitEvents.now(), got.size(), RouteExecutor.isRunning(),
                    Activities.isRunning("autoclear"));
            if (what != null && what.startsWith("chest")) {
                // A mob room whose secret chest was grabbed counts as cleared a few seconds later.
                com.killer560.hub.autoclear.ChestClearRule.noteChest(pos, what);
            }
        } else {
            LOGGER.info("[RouteMemory] secret {} [{}] not remembered again: {}", what, key,
                    pos == null ? "no position" : "already remembered this run");
        }
    }

    /**
     * Takes back a secret that turned out to be none (a locked chest), undoing the map's count and the chest rule's
     * clock too. @return whether it was remembered.
     */
    static boolean forgetSecret(String key) {
        check();
        Got g = got.remove(key);
        if (g == null) {
            return false;
        }
        claimed.remove(key);
        if (g.pos() != null) {
            MissedSecrets.forget(g.pos(), g.room());
        }
        if (mapCounted.remove(key) && g.pos() != null) {
            LiveMapFeature.noteSecretUndoneAt(g.pos().x, g.pos().z);
        }
        if (g.what() != null && g.what().startsWith("chest")) {
            com.killer560.hub.autoclear.ChestClearRule.forgetChest(g.what());
        }
        LOGGER.info("[RouteMemory] forgot secret {} [{}]: not a secret after all ({} this run)", g.what(), key, got.size());
        return true;
    }

    /** Whether a secret under this key ("bat 67") was already got this run. */
    static boolean has(String key) {
        check();
        return got.containsKey(key);
    }

    /** His secrets of {@code room} got in the last {@code ticks} that the map has not counted, like a bat still dying. */
    public static int uncountedInLast(String room, int ticks) {
        check();
        int n = 0;
        for (Got g : got.values()) {
            if (g.tick() >= AwaitEvents.now() - ticks && room.equals(g.room()) && !isLever(g) && !mapCounted.contains(g.key())) {
                n++;
            }
        }
        return n;
    }

    /** A lever flip or a Redstone Key pickup: await events, not among a room's secrets. */
    private static boolean isLever(Got g) {
        return g.what() != null && (g.what().startsWith("lever") || g.what().startsWith(AwaitEvents.KEY_PICKUP_WHAT));
    }

    /** Whether he got a secret of this kind ({@code "item"}, {@code "block"}, {@code "bat"}) within {@code range} blocks
     *  of {@code pos} this run. */
    public static boolean gotNear(String kind, Vec3 pos, double range) {
        check();
        String prefix = kind + " ";
        for (Got g : got.values()) {
            if (g.key().startsWith(prefix) && g.pos() != null && g.pos().distanceToSqr(pos) <= range * range) {
                return true;
            }
        }
        return false;
    }

    /** A stable name for a node within its room's route: room, type and its relative spot. */
    static String nodeKey(Route route, RouteNode node) {
        Vec3 p = node.relativePos();
        return String.format(Locale.US, "%s|%s|%.1f,%.1f,%.1f", route == null ? "?" : route.roomName(), node.type,
                p.x, p.y, p.z);
    }

    /** A node Auto Secret never goes back for this run; a bat or crypt node (timed out, skipped) is not fired again either. */
    public static void markGivenUp(String room, String nodeKey) {
        check();
        if (givenUpNodes.size() < 512 && givenUpNodes.add(nodeKey) && room != null) {
            givenUpRooms.add(room);
            LOGGER.info("[RouteMemory] gave up on {} - no auto goes back for it this run", nodeKey);
        }
    }

    static boolean givenUp(String nodeKey) {
        check();
        return givenUpNodes.contains(nodeKey);
    }

    /** Whether the route gave up on a node in {@code room} this run. */
    public static boolean givenUpIn(String room) {
        check();
        return room != null && givenUpRooms.contains(room);
    }

    /** A node began this run (once per node a route run, so a few hundred a floor; capped). */
    static void nodeFired(String nodeKey) {
        check();
        if (firedNodes.size() < 2048) {
            firedNodes.add(nodeKey);
        }
    }

    /** A node that began was left out (no Superboom for it): it is still to run. */
    static void notFired(String nodeKey) {
        check();
        firedNodes.remove(nodeKey);
    }

    /**
     * Whether every node of {@code route} has fired this run: going back would only repeat what already ran.
     */
    public static boolean everyNodeFired(Route route) {
        check();
        if (route == null || route.nodes().isEmpty()) {
            return false;
        }
        for (RouteNode n : route.nodes()) {
            if (!firedNodes.contains(nodeKey(route, n))) {
                return false;
            }
        }
        return true;
    }

    /**
     * The nodes a go-back has to run for missed secrets: every node that never fired this run and every fired node
     * whose secret wait was never met. Empty when nothing can be named. A node given up on is never named.
     */
    public static List<RouteNode> missedNodes(Route route) {
        check();
        List<RouteNode> out = new ArrayList<>();
        if (route == null) {
            return out;
        }
        for (RouteNode n : route.nodes()) {
            String key = nodeKey(route, n);
            if (!givenUpNodes.contains(key) && (!firedNodes.contains(key) || n.awaitEnabled && !metNodes.contains(key))) {
                out.add(n);
            }
        }
        return out;
    }

    /**
     * The nodes the sweep from 300 runs again: {@link #missedNodes}, or with none every node not given up on.
     */
    public static List<RouteNode> sweepNodes(Route route) {
        List<RouteNode> out = missedNodes(route);
        if (out.isEmpty() && route != null) {
            for (RouteNode n : route.nodes()) {
                if (!givenUpNodes.contains(nodeKey(route, n))) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    /** Nodes of {@code route} given up on this run. */
    public static int givenUpCount(Route route) {
        check();
        int n = 0;
        if (route != null) {
            for (RouteNode node : route.nodes()) {
                n += givenUpNodes.contains(nodeKey(route, node)) ? 1 : 0;
            }
        }
        return n;
    }

    /** Whether this node's await (or bat node's kill) was met earlier this run. */
    static boolean metThisRun(String nodeKey) {
        check();
        return metNodes.contains(nodeKey);
    }

    /**
     * The secrets of this run that can meet a node's await on its first visit: got before {@code beforeTick}, within
     * {@link #NEAR_NODE} of {@code nodePos}, used by no met await, and not among {@code exclude} (the window's own).
     */
    static List<Got> unclaimedNear(Vec3 nodePos, int beforeTick, Set<String> exclude) {
        check();
        List<Got> out = new ArrayList<>();
        if (nodePos == null) {
            return out;
        }
        for (Got g : got.values()) {
            if (g.tick() < beforeTick && !claimed.contains(g.key()) && !exclude.contains(g.key())
                    && g.pos().distanceTo(nodePos) <= NEAR_NODE) {
                out.add(g);
            }
        }
        return out;
    }

    /**
     * The secrets of this run got at or after {@code sinceTick} within {@link #NEAR_NODE} of {@code nodePos}, used by
     * no met await and not among {@code exclude}: what the node before this one picked up since its window opened
     * ({@link AwaitEvents#windowStart}).
     */
    static List<Got> unclaimedNearSince(Vec3 nodePos, int sinceTick, Set<String> exclude) {
        check();
        List<Got> out = new ArrayList<>();
        if (nodePos == null) {
            return out;
        }
        for (Got g : got.values()) {
            if (g.tick() >= sinceTick && !claimed.contains(g.key()) && !exclude.contains(g.key())
                    && g.pos().distanceTo(nodePos) <= NEAR_NODE) {
                out.add(g);
            }
        }
        return out;
    }

    /** A boom node's key: {@link #nodeKey} plus its look, since the booms of one stack share a tile. */
    static String boomKey(Route route, RouteNode node) {
        return nodeKey(route, node) + String.format(Locale.US, "|%.2f/%.2f", node.yaw, node.pitch);
    }

    /** A boom node blew blocks this run ({@link #boomKey}): what it opens stays open for the rest of the run. */
    static void boomed(String key) {
        check();
        if (boomedNodes.add(key)) {
            LOGGER.info("[RouteMemory] boom {} blew its wall this run - not sent again this run", key);
        }
    }

    /** Whether this boom node already blew blocks this run. */
    static boolean boomedThisRun(String key) {
        check();
        return boomedNodes.contains(key);
    }

    /** Whether met awaits have used all of these: none is left for the next node's await. */
    static boolean allClaimed(java.util.Collection<String> keys) {
        return claimed.containsAll(keys);
    }

    /** A node's await was met by {@code keys} (its window's secrets plus any remembered ones). */
    static void met(String nodeKey, java.util.Collection<String> keys) {
        check();
        boolean newNode = metNodes.add(nodeKey);
        claimed.addAll(keys);
        LOGGER.info("[RouteMemory] await met for {} ({}) with {} - {} secret(s) claimed this run", nodeKey,
                newNode ? "first time" : "again", keys, claimed.size());
    }

    /** A route ran to its end in {@code room}. */
    static void routeCompleted(String room) {
        check();
        if (room != null) {
            MissedSecrets.routeEnded(room);
        }
        if (room != null && routedRooms.add(room)) {
            LOGGER.info("[AutoRoutes] run memory: {}'s route ran to the end - its secrets count as done this run", room);
        }
    }

    /** The route in {@code room} has finished {@code done} of its {@code total} nodes (the executor reports every tick). */
    public static void noteProgress(String room, int done, int total) {
        check();
        if (room == null || total <= 0) {
            return;
        }
        int[] p = progress.computeIfAbsent(room, k -> new int[2]);
        p[0] = Math.max(0, Math.min(total, done));
        p[1] = total;
    }

    /**
     * How far {@code room}'s route got this run as {nodes done, nodes in the route}, or null when it has not started.
     * A route that ran to its end is all done, whatever the last tick said.
     */
    public static int[] progressOf(String room) {
        check();
        int[] p = room == null ? null : progress.get(room);
        if (routedRooms.contains(room)) {
            int total = p != null ? p[1] : 1;
            return new int[]{total, total};
        }
        return p == null ? null : p.clone();
    }

    /** What the executor last reported for {@code room} this run, or null (a test hook; no all-done turn). */
    public static int[] reportedProgress(String room) {
        check();
        int[] p = room == null ? null : progress.get(room);
        return p == null ? null : p.clone();
    }

    /** Whether a route ran to its end in {@code room} this run. */
    public static boolean routeCompletedThisRun(String room) {
        check();
        return routedRooms.contains(room);
    }

    /** Every room whose route ran to its end this run (a copy). */
    public static Set<String> routedRooms() {
        check();
        return new HashSet<>(routedRooms);
    }

    /** What was got this run in {@code room} (by {@link Got#room}), one entry per secret, for log lines and the testkit. */
    public static List<String> gotInRoom(String room) {
        check();
        List<String> out = new ArrayList<>();
        for (Got g : got.values()) {
            if (room != null && room.equals(g.room())) {
                out.add(g.what());
            }
        }
        return out;
    }

    /** For the testkit: what is remembered, in one line. */
    public static String describe() {
        check();
        List<String> secrets = new ArrayList<>();
        for (Got g : got.values()) {
            secrets.add(g.key() + " @" + (g.room() == null ? "?" : g.room()));
        }
        return "secrets " + secrets + ", claimed " + claimed + ", met nodes " + metNodes + ", routed rooms "
                + routedRooms;
    }

    /** For the testkit: mark {@code room} as having had its route run, as {@link #routeCompleted} does. */
    public static void testMarkRouted(String room) {
        routeCompleted(room);
    }
}
