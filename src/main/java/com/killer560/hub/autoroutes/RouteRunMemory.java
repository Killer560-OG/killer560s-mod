package com.killer560.hub.autoroutes;

import com.killer560.hub.livemap.LiveMapFeature;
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
 * What Auto Routes remembers for the rest of one dungeon run (killer560, 2026-10-14):
 * <ul>
 *   <li><b>His secrets</b> - every chest, lever and skull he clicked, item he picked up, secret bat that appeared beside
 *   him and mimic he killed ({@link AwaitEvents} reports them, route or no route), with where it was. "have it remember
 *   my auto routes in a sense so if it remembers I already got that secret or that bat then it will not wait for the
 *   await before doing that action."</li>
 *   <li><b>Which nodes' awaits were met</b>, and with which secrets. A node whose await was met earlier this run is met
 *   at once when the route reaches it again; a node reached for the first time also counts a secret he already got
 *   within {@link #NEAR_NODE} blocks of it, before this route run started, that no met await has used (he took it by
 *   hand, or a stopped route left it behind).</li>
 *   <li><b>Rooms whose route ran to the end</b> - Auto Secret and Dungeon Autopilot treat such a room as fully
 *   secreted: "if i have already used auto routes in a room during auto clear then it should treat it as though I got
 *   every secret in the room even if it is missing one".</li>
 * </ul>
 * A run is the live map's reset generation in one world ({@link LiveMapFeature#resetGeneration}, bumped by a world
 * change, entering a dungeon and a sim floor being published), as Secret Aura's done-set is.
 */
public final class RouteRunMemory {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");

    /** A remembered secret this close to a node (blocks, node to secret) can meet that node's await. Block reach is
     *  4.5 from the eye, so a secret taken from the node's own spot is well inside; the next node's spot rarely is. */
    public static final double NEAR_NODE = 6.0;

    /** One secret of his this run. {@code tick} is {@link AwaitEvents#now()} when it was got; {@code room} is the
     *  identified room it was got in ({@link LiveMapFeature#roomNameAt}), or null when the map did not know. */
    record Got(String key, Vec3 pos, int tick, String what, String room) {
        Got(String key, Vec3 pos, int tick, String what) {
            this(key, pos, tick, what, pos == null ? null : LiveMapFeature.roomNameAt(pos.x, pos.z));
        }
    }

    private static final Map<String, Got> got = new LinkedHashMap<>();
    /** Secrets a met await has used: never counted for a second node. */
    private static final Set<String> claimed = new HashSet<>();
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
    private static void check() {
        Minecraft client = Minecraft.getInstance();
        int gen = LiveMapFeature.resetGeneration();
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
        got.clear();
        claimed.clear();
        metNodes.clear();
        firedNodes.clear();
        routedRooms.clear();
        progress.clear();
        boomedNodes.clear();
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
        LOGGER.info("[RouteMemory] secret bat {} died at {} this run ({} so far; route running={})", id,
                String.format(Locale.ROOT, "%.1f,%.1f,%.1f", pos.x, pos.y, pos.z), deadBats.size(), RouteExecutor.isRunning());
        return true;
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
        generation = LiveMapFeature.resetGeneration();
    }

    /** A secret of his, by {@link AwaitEvents}' key ("block 123", "item 45", "bat 67", "mimic 89"). Once per key. */
    static void gotSecret(String key, Vec3 pos, String what) {
        check();
        if (pos != null && !got.containsKey(key)) {
            // Whoever took it - a route node, Secret Aura, Auto Clear's run, his own hand, a walk over an item - it is
            // remembered here, so a route that reaches this room later counts it instead of waiting for it.
            Got g = new Got(key, pos, AwaitEvents.now(), what);
            got.put(key, g);
            // A lever is no secret to Hypixel (its action bar stayed 5/6 after one, 2026-11-18): it never raises the map's count.
            if (what == null || !what.startsWith("lever")) {
                LiveMapFeature.noteSecretTakenAt(pos.x, pos.z);
            }
            LOGGER.info("[RouteMemory] remembered secret {} [{}] at {} in room {} tick {} ({} this run; route running={},"
                            + " Auto Clear running={})", what, key,
                    String.format(Locale.ROOT, "%.1f,%.1f,%.1f", pos.x, pos.y, pos.z), g.room() == null ? "?" : g.room(),
                    AwaitEvents.now(), got.size(), RouteExecutor.isRunning(),
                    com.killer560.hub.autoclear.AutoClearFeature.isBusy());
            if (what != null && what.startsWith("chest")) {
                // killer560's rule: a mob room whose secret chest Auto Clear or Auto Secret grabbed counts as cleared a few
                // seconds later (and may be come back to once if the map still disagrees 30 s on).
                com.killer560.hub.autoclear.ChestClearRule.noteChest(pos, what);
            }
        } else {
            LOGGER.info("[RouteMemory] secret {} [{}] not remembered again: {}", what, key,
                    pos == null ? "no position" : "already remembered this run");
        }
    }

    /**
     * Takes back a secret that turned out to be none - a locked chest, which Hypixel answers with "That chest is locked!"
     * after the click already counted (killer560, 2026-11-01: "it shouldnt count locked chests"). Undoes the map's count
     * and the chest rule's clock too. @return whether it was remembered.
     */
    static boolean forgetSecret(String key) {
        check();
        Got g = got.remove(key);
        if (g == null) {
            return false;
        }
        claimed.remove(key);
        if (g.pos() != null && (g.what() == null || !g.what().startsWith("lever"))) {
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

    /** The tick count secrets are stamped with ({@link AwaitEvents#now()}), for {@link #gotSince}. */
    public static int clock() {
        return AwaitEvents.now();
    }

    /**
     * His secrets got at or after {@code sinceTick} ({@link #clock}) where {@code where} holds - Auto Secret counts what a
     * route took in its room this way, on the tick it was taken, instead of waiting for the action bar's next "x/y".
     */
    public static int gotSince(int sinceTick, java.util.function.Predicate<Vec3> where) {
        check();
        int n = 0;
        for (Got g : got.values()) {
            if (g.tick() >= sinceTick && g.pos() != null && where.test(g.pos())) {
                n++;
            }
        }
        return n;
    }

    /**
     * {@link #gotSince} without the levers: an await counts his lever flips (a route records one to wait on), but a lever
     * is not one of a room's secrets - not in the room database's count, not on Hypixel's "x/y Secrets" - so a room
     * count that took them in called a room done one secret early and Auto Secret left it (fullclear-1016: Museum
     * "5/5: map 4/5" three runs of three, its lever among the five).
     */
    public static int secretsSince(int sinceTick, java.util.function.Predicate<Vec3> where) {
        check();
        int n = 0;
        for (Got g : got.values()) {
            if (g.tick() >= sinceTick && g.pos() != null && !isLever(g) && where.test(g.pos())) {
                n++;
            }
        }
        return n;
    }

    /** What {@link #secretsSince} counts, for log lines. */
    public static List<String> secretsWhatSince(int sinceTick, java.util.function.Predicate<Vec3> where) {
        check();
        List<String> out = new ArrayList<>();
        for (Got g : got.values()) {
            if (g.tick() >= sinceTick && g.pos() != null && !isLever(g) && where.test(g.pos())) {
                out.add(g.what());
            }
        }
        return out;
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

    /** A bat / crypt node timed out (or a one-try / skip path moved on): it is never fired again this run, and Auto Secret
     *  never goes back to its room for what it missed (killer560, 2026-11-15: "if it skips a bat it shouldnt go back"). */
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

    /** Whether the route gave up on a bat or crypt in {@code room} this run. */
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

    /**
     * Whether every node of {@code route} has fired this run: going back to its room would only repeat what already ran
     * and found nothing more (his Diagonal, 11-27: the go-back ran the same three nodes again for the same 1/4).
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
     * The nodes of {@code route} a go-back has to run for the secrets its run missed: every node that never fired this run,
     * and every fired node with a secret wait that was never met (it let go, or a click never registered). Empty when
     * nothing can be named, and then going back would only repeat what ran (killer560, 11-27: "itll miss a secret and redo
     * the whole room wasting a bunch of time"). A node given up on (a bat or crypt) is never named.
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
     * The nodes the sweep from 300 runs again (afterblood-1203): {@link #missedNodes}, or with none to name every node not
     * given up on - a wait met by a click that never registered, or a last node just out of reach, names no node.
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

    /** Nodes of {@code route} given up on this run (each a bat or crypt it will not go back for). */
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
     * ({@link AwaitEvents#windowStart}), whether on its way in or while it acted.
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

    /** What the executor itself last reported for {@code room} this run, or null if it never has (a test hook: unlike
     *  {@link #progressOf} it does not turn a finished route into all-done). */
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
