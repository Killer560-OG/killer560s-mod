package com.killer560.hub.autoroutes;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * All Auto Routes, in ONE shareable, hand-editable file: {@code config/killer560/dungeons/autoroutes/killer560smod-autoroutes.json}.
 * Settings live in {@link AutoRoutesConfig}.
 * <p>
 * Layout:
 * <pre>
 * { "version": 1,
 *   "routes": {
 *     "Room Name": {
 *       "nodes": [ { "type": "ETHERWARP", "x": 12.5, "y": 69.0, "z": 4.5, "yaw": 90.0, "pitch": 45.0, "at": 37,
 *                    "start": true, "awaitEnabled": true, "await": "SECRET", "amount": 2, ... } ],
 *       "pathNote": "recorded movement - edit the nodes above, not this",
 *       "path": "x y z yaw pitch keys ground;..."   (one line, see RoutePath.encode)
 *     } } }
 * </pre>
 * {@code start} / {@code awaitEnabled}+{@code await}+{@code amount} are the node modifiers (see {@link RouteNode});
 * an old file's {@code "type": "START"} / {@code "AWAIT"} nodes are folded onto them by {@link #migrateLegacyMarkers}.
 * <p>
 * Loading is defensive because the file is shared: counts and lengths are capped, absurd coordinates dropped, a
 * malformed node skipped, and a file that fails to parse is copied aside as {@code killer560smod-autoroutes.broken.json}
 * (timestamped for a later different corruption) and never saved over.
 */
public final class RouteStore {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "killer560smod-autoroutes.json";
    private static final int FORMAT_VERSION = 1;

    // Proportionate caps for a friend's file, not a network input.
    public static final int MAX_ROUTES = 500;
    /** 30 minutes at 20 ticks/s - far beyond any real room route. */
    public static final int MAX_SAMPLES = 36_000;
    public static final int MAX_BREAKER_BLOCKS = 20;
    public static final int MAX_ROOM_NAME = 100;
    public static final int MAX_ITEM_ID = 100;
    public static final int MAX_COMMAND = 256;
    /** Room-relative coordinates live within one dungeon room; anything past this is garbage. */
    public static final double MAX_ABS_COORD = 512.0;
    public static final String PATH_NOTE = "recorded movement - edit the nodes above, not this";

    private static RouteStore instance;

    private final Map<String, Route> routes = new LinkedHashMap<>();
    /** Set when the last load could not parse the file: {@link #save()} refuses to overwrite it until a load succeeds
     *  or the user explicitly makes a change (which starts from the recovered/empty state they can see). */
    private boolean parseFailed;
    /** The file's content hash and each route's JSON as of the last load or save: a save merges onto a file that changed
     *  outside the game (a hand edit, another instance) instead of overwriting it. */
    private Integer diskHash;
    private final Map<String, String> baseline = new java.util.HashMap<>();

    private RouteStore() {
    }

    public static RouteStore getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Folder containing the routes file (for the tab's "Open Routes Folder" button) - {@code dungeons/autoroutes}
     *  under {@link ModPaths#root()}; {@link ModPaths#config} creates it if missing. */
    public static Path routesDirectory() {
        return routesFile().getParent();
    }

    public static Path routesFile() {
        return ModPaths.config(FILE_NAME);
    }

    /** {@code /ar reload}: re-read the file, replacing what is in memory. Stops a running route first rather than
     *  swapping the node list out from under the executor. Safe from {@code ProfileManager.reloadAllConfigs}. */
    public static void reload() {
        LOGGER.info("[RouteStore] reload: running={} recording={}", RouteExecutor.isRunning(), RouteRecorder.isRecording());
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("routes reloaded");
        }
        if (RouteRecorder.isRecording()) {
            RouteRecorder.discard();
        }
        load();
        AutoRoutesFeature.onRoutesReloaded();
    }

    public static void load() {
        SharedWriter.drain(3000); // a save queued just before (reload, profile apply) is on disk first
        RouteStore store = new RouteStore();
        Path file = routesFile();
        int migratedTotal = 0;
        if (Files.exists(file)) {
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                store.diskHash = text.hashCode();
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                JsonObject routesObj = ConfigJson.getObject(root, "routes");
                if (routesObj != null) {
                    for (String roomName : routesObj.keySet()) {
                        if (store.routes.size() >= MAX_ROUTES) {
                            LOGGER.warn("[AutoRoutes] More than {} routes in {} - the rest were ignored", MAX_ROUTES, FILE_NAME);
                            break;
                        }
                        String name = cleanString(roomName, MAX_ROOM_NAME);
                        JsonObject routeObj = ConfigJson.getObject(routesObj, roomName);
                        if (name == null || routeObj == null) {
                            LOGGER.info("[RouteStore] skipped room key \"{}\": {}", roomName,
                                    name == null ? "bad room name" : "not a JSON object");
                            continue;
                        }
                        try {
                            Route route = readRoute(name, routeObj);
                            migratedTotal += migrateLegacyMarkers(route);
                            if (!route.isEmpty()) {
                                store.routes.put(name, route);
                                RouteNode start = route.startNode();
                                LOGGER.info("[RouteStore] loaded \"{}\": {} node(s), start node {}", name,
                                        route.nodes().size(), start == null ? "none" : "#" + (route.indexOf(start) + 1));
                            } else {
                                LOGGER.info("[RouteStore] \"{}\" is empty - not loaded", name);
                            }
                        } catch (Exception e) {
                            LOGGER.warn("[AutoRoutes] Skipping unreadable route for \"{}\": {}", name, e.toString());
                        }
                    }
                }
                LOGGER.info("[AutoRoutes] Loaded {} route(s) from {}", store.routes.size(), FILE_NAME);
                store.routes.forEach((k, r) -> store.baseline.put(k, writeRoute(r).toString()));
                if (migratedTotal > 0) {
                    LOGGER.info("[AutoRoutes] Migrated {} legacy start/await node(s) to modifiers - resaving {}",
                            migratedTotal, FILE_NAME);
                    store.save();
                }
            } catch (Exception e) {
                store.parseFailed = true;
                store.routes.clear();
                LOGGER.warn("[AutoRoutes] Failed to parse {} - backing it up, nothing will be saved over it", FILE_NAME, e);
                try {
                    Path backup = file.resolveSibling("killer560smod-autoroutes.broken.json");
                    if (!Files.exists(backup)) {
                        Files.copy(file, backup);
                    } else if (Files.mismatch(file, backup) != -1L) {
                        Files.copy(file, file.resolveSibling(
                                "killer560smod-autoroutes.broken-" + System.currentTimeMillis() + ".json"));
                    }
                } catch (Exception backupError) {
                    LOGGER.warn("[AutoRoutes] Could not back up the unreadable routes file", backupError);
                }
            }
        } else {
            LOGGER.info("[RouteStore] no routes file at {} - starting with no routes", file);
        }
        instance = store;
    }

    /** Writes every route. Refuses while the file on disk failed to parse and nothing has been changed since, so a
     *  half-downloaded file from a friend can't be replaced by an empty one behind the user's back. The JSON snapshot is
     *  built here; the file read, merge and write run on {@link SharedWriter}, never on the calling (client) thread. */
    public void save() {
        if (parseFailed) {
            LOGGER.warn("[AutoRoutes] Not saving {}: the file on disk could not be parsed (see the .broken backup)", FILE_NAME);
            return;
        }
        Map<String, String> snap = new LinkedHashMap<>();
        routes.forEach((k, r) -> snap.put(k, writeRoute(r).toString()));
        Path file = routesFile();
        SharedWriter.submit(() -> persist(file, snap));
    }

    /** Writer thread. When the file changed outside the game since this store last read or wrote it, routes this game
     *  changed win, a route it deleted stays deleted, every other route takes the disk's version (put into memory by
     *  {@link #adopt}, in place, so a running route is not stopped). */
    private synchronized void persist(Path file, Map<String, String> snap) {
        try {
            Files.createDirectories(file.getParent());
            Map<String, String> merged = new LinkedHashMap<>(snap);
            Map<String, String> adopted = new LinkedHashMap<>();
            java.util.List<String> removed = new ArrayList<>();
            String text = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
            if (text != null && (diskHash == null || diskHash != text.hashCode())) {
                JsonObject disk = ConfigJson.getObject(JsonParser.parseString(text).getAsJsonObject(), "routes");
                if (disk != null) {
                    for (String key : disk.keySet()) {
                        String name = cleanString(key, MAX_ROOM_NAME);
                        JsonObject obj = ConfigJson.getObject(disk, key);
                        boolean mine = snap.containsKey(name);
                        if (name == null || obj == null || (mine ? !snap.get(name).equals(baseline.get(name))
                                : baseline.containsKey(name) || merged.size() >= MAX_ROUTES)) {
                            continue; // changed here, or deleted here: this game's version stands
                        }
                        Route r = routeFromJson(name, obj);
                        String json = r == null ? null : writeRoute(r).toString();
                        if (json != null && !json.equals(snap.get(name))) {
                            merged.put(name, json);
                            adopted.put(name, json);
                        }
                    }
                    for (Map.Entry<String, String> e : snap.entrySet()) {
                        if (!disk.has(e.getKey()) && e.getValue().equals(baseline.get(e.getKey()))) {
                            merged.remove(e.getKey()); // untouched here, deleted outside the game
                            removed.add(e.getKey());
                        }
                    }
                }
            }
            JsonObject root = new JsonObject();
            root.addProperty("version", FORMAT_VERSION);
            root.addProperty("note", "Auto Routes - one route per dungeon room, room-relative coordinates. Edit the nodes, then /ar reload.");
            JsonObject routesObj = new JsonObject();
            merged.forEach((k, v) -> routesObj.add(k, JsonParser.parseString(v)));
            root.add("routes", routesObj);
            String out = GSON.toJson(root);
            Files.writeString(file, out, StandardCharsets.UTF_8);
            diskHash = out.hashCode();
            baseline.clear();
            baseline.putAll(merged);
            LOGGER.info("[RouteStore] saved {} route(s) to {}{}", merged.size(), FILE_NAME,
                    adopted.isEmpty() && removed.isEmpty() ? "" : " (file changed outside the game: merged " + adopted.size() + " in, " + removed.size() + " out)");
            if (!adopted.isEmpty() || !removed.isEmpty()) {
                net.minecraft.client.Minecraft.getInstance().execute(() -> adopt(snap, adopted, removed));
            }
        } catch (Exception e) {
            LOGGER.warn("[AutoRoutes] Failed to save {}", FILE_NAME, e);
        }
    }

    /** Client thread: puts the disk's routes into memory unless this game changed that route since the snapshot. */
    private void adopt(Map<String, String> snap, Map<String, String> adopted, java.util.List<String> removed) {
        adopted.forEach((k, json) -> {
            Route cur = routes.get(k);
            if (cur == null ? !snap.containsKey(k) : writeRoute(cur).toString().equals(snap.get(k))) {
                Route r = routeFromJson(k, JsonParser.parseString(json).getAsJsonObject());
                if (r != null) {
                    routes.put(k, r);
                }
            }
        });
        for (String k : removed) {
            Route cur = routes.get(k);
            if (cur != null && writeRoute(cur).toString().equals(snap.get(k))) {
                routes.remove(k);
            }
        }
    }

    /** Routes by room name (unmodifiable view). Mutate through {@link #put}/{@link #remove}/{@link #forRoom}. */
    public Map<String, Route> routes() {
        return Collections.unmodifiableMap(routes);
    }

    public List<Route> all() {
        return new ArrayList<>(routes.values());
    }

    public List<String> roomNames() {
        return new ArrayList<>(routes.keySet());
    }

    /**
     * Routes another feature supplies for rooms this file has none for (Auto Trap's). Never used while recording.
     */
    private static volatile java.util.function.Function<String, Route> overlay;

    public static void setOverlay(java.util.function.Function<String, Route> supplier) {
        overlay = supplier;
    }

    /**
     * @return the route for this room, or null. The overlay (Auto Trap's, for a room he has no own route for) wins
     * over his own. Never while recording.
     */
    public Route forRoom(String roomName) {
        if (roomName == null) {
            return null;
        }
        java.util.function.Function<String, Route> o = overlay;
        if (o != null && !RouteRecorder.isRecording()) {
            Route over = o.apply(roomName);
            if (over != null) {
                noteSource(roomName, "overlay (Auto Trap)", over);
                return over;
            }
        }
        Route own = routes.get(roomName);
        noteSource(roomName, own == null ? "none" : "own", own);
        return own;
    }

    /** The route {@link #forRoom} last answered with, per room: logged on change only (it runs every tick, for many
     *  rooms). Holds one entry per room name asked about, bounded by the room database. */
    private static final Map<String, Object> lastSource = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Object NO_ROUTE = new Object();

    private static void noteSource(String room, String source, Route route) {
        Object key = route == null ? NO_ROUTE : route;
        if (lastSource.get(room) == key) {
            return;
        }
        if (lastSource.size() > 1024) {
            lastSource.clear();
        }
        lastSource.put(room, key);
        LOGGER.info("[RouteStore] route for \"{}\": {}{}", room, source,
                route == null ? "" : " (" + route.nodes().size() + " node(s))");
    }

    /** His own saved route for this room (never the overlay's), or null. */
    public Route ownRoute(String roomName) {
        return roomName == null ? null : routes.get(roomName);
    }

    /** A route from the routes file's JSON shape (Auto Trap stores its routes in it). Null when unreadable. */
    public static Route routeFromJson(String roomName, JsonObject obj) {
        try {
            Route r = readRoute(roomName, obj);
            if (r != null) {
                migrateLegacyMarkers(r);
            }
            return r == null || r.isEmpty() ? null : r;
        } catch (Exception e) {
            LOGGER.info("[RouteStore] route JSON for \"{}\" unreadable: {}", roomName, e.toString());
            return null;
        }
    }

    /** A route in the routes file's JSON shape. */
    public static JsonObject routeToJson(Route route) {
        return writeRoute(route);
    }

    /**
     * His own route for this room, created if missing (not saved until {@link #save()}): a copy of the overlay route shown
     * there (Auto Trap's bundled one), so a node he adds lands after the nodes he sees, else empty.
     */
    public Route forRoomOrCreate(String roomName) {
        Route route = routes.get(roomName);
        if (route == null) {
            java.util.function.Function<String, Route> o = overlay;
            Route shown = o == null || RouteRecorder.isRecording() ? null : o.apply(roomName);
            route = shown == null ? null : routeFromJson(roomName, routeToJson(shown));
            LOGGER.info("[RouteStore] new route created for \"{}\": {}", roomName,
                    route == null ? "empty" : "a copy of the shown overlay route (" + route.nodes().size() + " node(s))");
            route = route == null ? new Route(roomName) : route;
            routes.put(roomName, route);
            parseFailed = false; // an explicit new route is the user's own decision to start over
        }
        return route;
    }

    public void put(Route route) {
        if (route != null) {
            LOGGER.info("[RouteStore] route for \"{}\" replaced: {} node(s)", route.roomName(), route.nodes().size());
            routes.put(route.roomName(), route);
            parseFailed = false;
        }
    }

    public boolean remove(String roomName) {
        boolean removed = roomName != null && routes.remove(roomName) != null;
        LOGGER.info("[RouteStore] remove route \"{}\": {}", roomName, removed ? "removed" : "none saved");
        if (removed) {
            parseFailed = false;
        }
        return removed;
    }

    public boolean lastLoadFailed() {
        return parseFailed;
    }

    private static Route readRoute(String name, JsonObject obj) {
        Route route = new Route(name);
        JsonArray nodes = ConfigJson.getArray(obj, "nodes");
        int skipped = 0;
        if (nodes != null) {
            for (JsonElement el : nodes) {
                if (el == null || !el.isJsonObject()) {
                    skipped++;
                    continue;
                }
                try {
                    RouteNode node = readNode(el.getAsJsonObject());
                    if (node != null) {
                        route.nodes().add(node);
                    } else {
                        skipped++;
                    }
                } catch (Exception e) {
                    // skip just this node; the rest of the room still loads
                    skipped++;
                    LOGGER.info("[RouteStore] \"{}\": node {} unreadable: {}", name, route.nodes().size() + skipped,
                            e.toString());
                }
            }
        }
        if (skipped > 0) {
            LOGGER.info("[RouteStore] \"{}\": {} node(s) skipped (unknown type, bad coordinates or not an object)", name,
                    skipped);
        }
        route.setPath(RoutePath.decode(ConfigJson.getString(obj, "path", ""), MAX_SAMPLES, MAX_ABS_COORD));
        route.clampNodeAnchors();
        return route;
    }

    /**
     * Folds an old routes file's {@code START} / {@code AWAIT} nodes onto the modifier fields of the node that plays
     * right after them (back-to-back markers fold onto the same node). A marker with nothing real after it becomes
     * a {@code WALK} node carrying the flag. @return how many legacy nodes this route had.
     */
    private static int migrateLegacyMarkers(Route route) {
        List<RouteNode> ordered = route.nodesInPathOrder();
        RouteNode keptStartNode = null;
        int migrated = 0;
        for (int i = 0; i < ordered.size(); i++) {
            RouteNode marker = ordered.get(i);
            RouteNode.Type kind = marker.type;
            if (kind != RouteNode.Type.START && kind != RouteNode.Type.AWAIT) {
                continue;
            }
            migrated++;
            RouteNode target = null;
            for (int j = i + 1; j < ordered.size(); j++) {
                RouteNode candidate = ordered.get(j);
                if (candidate.type != RouteNode.Type.START && candidate.type != RouteNode.Type.AWAIT) {
                    target = candidate;
                    break;
                }
            }
            if (target == null) {
                marker.type = RouteNode.Type.WALK;
                target = marker;
            } else {
                route.nodes().remove(marker);
            }
            if (kind == RouteNode.Type.START) {
                if (keptStartNode != null) {
                    keptStartNode.start = false;
                }
                target.start = true;
                keptStartNode = target;
            } else {
                target.awaitEnabled = true;
                target.awaitCondition = marker.awaitCondition;
                target.awaitAmount = marker.awaitAmount;
            }
        }
        if (migrated > 0) {
            LOGGER.info("[AutoRoutes] \"{}\": migrated {} legacy start/await node(s) to modifiers", route.roomName(), migrated);
        }
        return migrated;
    }

    private static RouteNode readNode(JsonObject o) {
        RouteNode.Type type = RouteNode.Type.parse(ConfigJson.getString(o, "type", null));
        if (type == null) {
            return null;
        }
        double x = ConfigJson.getDouble(o, "x", Double.NaN);
        double y = ConfigJson.getDouble(o, "y", Double.NaN);
        double z = ConfigJson.getDouble(o, "z", Double.NaN);
        if (!finiteCoord(x) || !finiteCoord(y) || !finiteCoord(z)) {
            return null;
        }
        RouteNode n = new RouteNode(type, x, y, z,
                ConfigJson.getFloat(o, "yaw", 0f),
                Math.max(-90f, Math.min(90f, ConfigJson.getFloat(o, "pitch", 0f))),
                Math.max(0, ConfigJson.getInt(o, "at", 0)));
        n.radius = Math.max(0.2, Math.min(8.0, ConfigJson.getDouble(o, "radius", RouteNode.DEFAULT_RADIUS)));
        if (type == RouteNode.Type.PATH) {
            n.pairId = Math.max(0, ConfigJson.getInt(o, "pair", 0));
            n.pathEnd = ConfigJson.getBool(o, "pairEnd", false);
        }
        String colour = ConfigJson.getString(o, "colour", null);
        if (colour != null) {
            n.colour = parseColour(colour);
        }
        n.item = cleanString(ConfigJson.getString(o, "item", null), MAX_ITEM_ID);
        n.command = cleanString(ConfigJson.getString(o, "command", null), MAX_COMMAND);
        n.jumpCount = Math.max(RouteNode.MIN_JUMPS, Math.min(RouteNode.MAX_JUMPS, ConfigJson.getInt(o, "jumps", 1)));
        // A trap room's boxed node of any other type (RouteNode#trapBox) keeps its W x L under the same keys as an align.
        n.trapBox = type != RouteNode.Type.ALIGN && ConfigJson.getBool(o, "box", false);
        if (type == RouteNode.Type.ALIGN || n.trapBox) {
            n.alignWidth = RouteNode.clampAlignSize(ConfigJson.getDouble(o, "width", RouteNode.DEFAULT_ALIGN_SIZE));
            n.alignLength = RouteNode.clampAlignSize(ConfigJson.getDouble(o, "length", RouteNode.DEFAULT_ALIGN_SIZE));
        }
        n.start = ConfigJson.getBool(o, "start", false);
        n.awaitEnabled = ConfigJson.getBool(o, "awaitEnabled", false);
        n.awaitCondition = ConfigJson.getEnum(o, "await", RouteNode.AwaitCondition.class, RouteNode.AwaitCondition.SECRET);
        n.awaitAmount = Math.max(0, Math.min(600_000, ConfigJson.getInt(o, "amount", 1)));
        JsonArray blocks = ConfigJson.getArray(o, "blocks");
        if (blocks != null) {
            for (JsonElement b : blocks) {
                if (n.breakerBlocks.size() >= MAX_BREAKER_BLOCKS) {
                    break;
                }
                BlockPos pos = parseBlock(b);
                if (pos != null && !n.breakerBlocks.contains(pos)) {
                    n.breakerBlocks.add(pos);
                }
            }
        }
        String landing = ConfigJson.getString(o, "landing", null);
        if (landing != null) {
            double[] v = parseTriple(landing);
            if (v != null) {
                n.landingX = v[0];
                n.landingY = v[1];
                n.landingZ = v[2];
                n.hasLanding = true;
            }
        }
        double[] placeEye = parseTriple(ConfigJson.getString(o, "placeEye", ""));
        if (placeEye != null) {
            n.setPlaceEye(new net.minecraft.world.phys.Vec3(placeEye[0], placeEye[1], placeEye[2]));
        }
        if (type == RouteNode.Type.PATH) {
            JsonArray hops = ConfigJson.getArray(o, "hops");
            double[] from = parseTriple(ConfigJson.getString(o, "planFrom", ""));
            double[] to = parseTriple(ConfigJson.getString(o, "planTo", ""));
            if (hops != null && from != null && to != null) {
                for (JsonElement h : hops) {
                    if (n.pathHops.size() >= MAX_PATH_HOPS) {
                        break;
                    }
                    RouteNode.PathHop hop = parseHop(h);
                    if (hop == null) {
                        n.pathHops.clear(); // a damaged list is planned again rather than half-flown
                        break;
                    }
                    n.pathHops.add(hop);
                }
                n.planFromX = from[0];
                n.planFromY = from[1];
                n.planFromZ = from[2];
                n.planToX = to[0];
                n.planToY = to[1];
                n.planToZ = to[2];
                n.planBreakers = ConfigJson.getInt(o, "planBreakers", 0);
            }
            readWalk(o, n);
        }
        return n;
    }

    /** Most ticks a saved trap walk may hold (the AP3 planner's own ceiling is 900). */
    public static final int MAX_WALK_STEPS = 1200;

    /** A PATH node's saved trap walk (see RouteNode#walkSteps); a damaged one is dropped and planned again. */
    private static void readWalk(JsonObject o, RouteNode n) {
        String walk = ConfigJson.getString(o, "walk", "");
        double[] from = parseNumbers(ConfigJson.getString(o, "walkFrom", ""), 7);
        double[] src = parseTriple(ConfigJson.getString(o, "walkSrc", ""));
        double[] to = parseTriple(ConfigJson.getString(o, "walkTo", ""));
        if (walk.isBlank() || from == null || src == null || to == null) {
            return;
        }
        List<RouteNode.WalkStep> steps = new ArrayList<>();
        try {
            for (String t : walk.split(";")) {
                if (t.isBlank()) {
                    continue;
                }
                String[] p = t.trim().split(" ");
                if (p.length != 6 || steps.size() >= MAX_WALK_STEPS) {
                    return;
                }
                int fw = Integer.parseInt(p[0]);
                int st = Integer.parseInt(p[1]);
                float yaw = Float.parseFloat(p[3]);
                if (fw < -1 || fw > 1 || st < -1 || st > 1 || !Float.isFinite(yaw)) {
                    return;
                }
                steps.add(new RouteNode.WalkStep(fw, st, "1".equals(p[2]), yaw, "1".equals(p[4]), "1".equals(p[5])));
            }
        } catch (Exception e) {
            return;
        }
        for (int i = 0; i < 6; i++) {
            if (!finiteCoord(from[i])) {
                return;
            }
        }
        n.walkSteps.addAll(steps);
        n.walkFromX = from[0];
        n.walkFromY = from[1];
        n.walkFromZ = from[2];
        n.walkFromVX = from[3];
        n.walkFromVY = from[4];
        n.walkFromVZ = from[5];
        n.walkFromGround = from[6] != 0;
        n.walkSpeed = Math.max(0, ConfigJson.getDouble(o, "walkSpeed", 0));
        n.walkSrcX = src[0];
        n.walkSrcY = src[1];
        n.walkSrcZ = src[2];
        n.walkToX = to[0];
        n.walkToY = to[1];
        n.walkToZ = to[2];
    }

    /** {@code count} finite numbers separated by spaces, or null. */
    private static double[] parseNumbers(String s, int count) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            String[] p = s.trim().split("\\s+");
            if (p.length != count) {
                return null;
            }
            double[] v = new double[count];
            for (int i = 0; i < count; i++) {
                v[i] = Double.parseDouble(p[i]);
                if (!Double.isFinite(v[i])) {
                    return null;
                }
            }
            return v;
        } catch (Exception e) {
            return null;
        }
    }

    /** Most warps a saved path may hold - a whole floor is crossed in well under this. */
    public static final int MAX_PATH_HOPS = 64;

    /** {@code "ox oy oz yaw pitch bx by bz lx ly lz"}, room-relative. */
    private static RouteNode.PathHop parseHop(JsonElement e) {
        try {
            String[] p = e.getAsString().trim().split("\\s+");
            if (p.length != 11) {
                return null;
            }
            double[] v = new double[11];
            for (int i = 0; i < 11; i++) {
                v[i] = Double.parseDouble(p[i]);
                if (!finiteCoord(v[i]) && i != 3) {
                    return null;
                }
            }
            if (!Double.isFinite(v[3]) || v[4] < -90 || v[4] > 90) {
                return null;
            }
            return new RouteNode.PathHop(v[0], v[1], v[2], (float) v[3], (float) v[4],
                    new BlockPos((int) v[5], (int) v[6], (int) v[7]), v[8], v[9], v[10]);
        } catch (Exception ex) {
            return null;
        }
    }

    private static JsonObject writeRoute(Route route) {
        JsonObject obj = new JsonObject();
        JsonArray nodes = new JsonArray();
        for (RouteNode n : route.nodes()) {
            nodes.add(writeNode(n));
        }
        obj.add("nodes", nodes);
        obj.addProperty("pathNote", PATH_NOTE);
        obj.addProperty("path", route.path().encode());
        return obj;
    }

    private static JsonObject writeNode(RouteNode n) {
        JsonObject o = new JsonObject();
        o.addProperty("type", n.type.name());
        o.addProperty("x", RouteNode.roundSaved(n.x));
        o.addProperty("y", RouteNode.roundSaved(n.y));
        o.addProperty("z", RouteNode.roundSaved(n.z));
        o.addProperty("yaw", RouteNode.roundSaved(n.yaw));
        o.addProperty("pitch", RouteNode.roundSaved(n.pitch));
        o.addProperty("at", n.pathIndex);
        if (n.type == RouteNode.Type.PATH && n.pairId > 0) {
            o.addProperty("pair", n.pairId);
            if (n.pathEnd) {
                o.addProperty("pairEnd", true);
            }
        }
        if (n.radius != RouteNode.DEFAULT_RADIUS) {
            o.addProperty("radius", round(n.radius, 2));
        }
        if (n.colour != null) {
            o.addProperty("colour", String.format(Locale.ROOT, "#%08X", n.colour));
        }
        if (n.start) {
            o.addProperty("start", true);
        }
        if (n.awaitEnabled) {
            o.addProperty("awaitEnabled", true);
            o.addProperty("await", n.awaitCondition.name());
            o.addProperty("amount", n.awaitAmount);
        }
        switch (n.type) {
            case USE_ITEM -> o.addProperty("item", n.item == null ? "" : n.item);
            case DUNGEON_BREAKER -> {
                JsonArray blocks = new JsonArray();
                for (BlockPos b : n.breakerBlocks) {
                    blocks.add(b.getX() + " " + b.getY() + " " + b.getZ());
                }
                o.add("blocks", blocks);
            }
            case COMMAND -> o.addProperty("command", n.command == null ? "" : n.command);
            case JUMP -> o.addProperty("jumps", n.jumpCount);
            // AP3's keys for the same box ("width" / "length", as in an AP3 chain file).
            case ALIGN -> {
                o.addProperty("width", round(n.alignWidth, 2));
                o.addProperty("length", round(n.alignLength, 2));
            }
            default -> {
            }
        }
        if (n.trapBox && n.type != RouteNode.Type.ALIGN) {
            o.addProperty("box", true);
            o.addProperty("width", round(n.alignWidth, 2));
            o.addProperty("length", round(n.alignLength, 2));
        }
        if (n.type == RouteNode.Type.PATH && !n.pathHops.isEmpty()) {
            o.addProperty("planFrom", String.format(Locale.US, "%.6f %.6f %.6f", n.planFromX, n.planFromY, n.planFromZ));
            o.addProperty("planTo", String.format(Locale.US, "%.6f %.6f %.6f", n.planToX, n.planToY, n.planToZ));
            o.addProperty("planBreakers", n.planBreakers);
            JsonArray hops = new JsonArray();
            for (RouteNode.PathHop h : n.pathHops) {
                hops.add(String.format(Locale.US, "%.6f %.6f %.6f %.6f %.6f %d %d %d %.6f %.6f %.6f", h.ox(), h.oy(),
                        h.oz(), h.yaw(), h.pitch(), h.target().getX(), h.target().getY(), h.target().getZ(), h.lx(),
                        h.ly(), h.lz()));
            }
            o.add("hops", hops);
        }
        if (n.type == RouteNode.Type.PATH && !n.walkSteps.isEmpty()) {
            o.addProperty("walkFrom", String.format(Locale.US, "%.6f %.6f %.6f %.6f %.6f %.6f %d", n.walkFromX,
                    n.walkFromY, n.walkFromZ, n.walkFromVX, n.walkFromVY, n.walkFromVZ, n.walkFromGround ? 1 : 0));
            if (n.walkSpeed > 0) {
                o.addProperty("walkSpeed", n.walkSpeed);
            }
            o.addProperty("walkSrc", String.format(Locale.US, "%.6f %.6f %.6f", n.walkSrcX, n.walkSrcY, n.walkSrcZ));
            o.addProperty("walkTo", String.format(Locale.US, "%.6f %.6f %.6f", n.walkToX, n.walkToY, n.walkToZ));
            StringBuilder sb = new StringBuilder();
            for (RouteNode.WalkStep w : n.walkSteps) {
                if (sb.length() > 0) {
                    sb.append(';');
                }
                sb.append(w.fw()).append(' ').append(w.st()).append(' ').append(w.sneak() ? 1 : 0).append(' ')
                        .append(String.format(Locale.US, "%.6f", w.yaw())).append(' ').append(w.jump() ? 1 : 0)
                        .append(' ').append(w.sprint() ? 1 : 0);
            }
            o.addProperty("walk", sb.toString());
        }
        if (n.hasLanding) {
            o.addProperty("landing", String.format(Locale.US, "%.6f %.6f %.6f", n.landingX, n.landingY, n.landingZ));
        }
        if (n.hasPlaceEye) {
            o.addProperty("placeEye", String.format(Locale.US, "%.6f %.6f %.6f", n.placeEyeX, n.placeEyeY, n.placeEyeZ));
        }
        return o;
    }

    private static boolean finiteCoord(double v) {
        return Double.isFinite(v) && Math.abs(v) <= MAX_ABS_COORD;
    }

    private static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }

    static String cleanString(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.strip().replaceAll("[\\p{Cntrl}]", "");
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static Integer parseColour(String s) {
        try {
            String t = s.trim();
            if (t.startsWith("#")) {
                t = t.substring(1);
            }
            long v = Long.parseLong(t, 16);
            if (t.length() <= 6) {
                v |= 0xFF000000L;
            }
            return (int) v;
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code "x y z"} (this file's own form) or a {@code [x, y, z]} array (hand-written), ints only. */
    private static BlockPos parseBlock(JsonElement el) {
        try {
            int[] v = new int[3];
            if (el.isJsonArray()) {
                JsonArray a = el.getAsJsonArray();
                if (a.size() != 3) {
                    return null;
                }
                for (int i = 0; i < 3; i++) {
                    v[i] = a.get(i).getAsInt();
                }
            } else {
                String[] parts = el.getAsString().trim().split("[\\s,]+");
                if (parts.length != 3) {
                    return null;
                }
                for (int i = 0; i < 3; i++) {
                    v[i] = Integer.parseInt(parts[i]);
                }
            }
            for (int c : v) {
                if (Math.abs(c) > MAX_ABS_COORD) {
                    return null;
                }
            }
            return new BlockPos(v[0], v[1], v[2]);
        } catch (Exception e) {
            return null;
        }
    }

    private static double[] parseTriple(String s) {
        try {
            String[] parts = s.trim().split("[\\s,]+");
            if (parts.length != 3) {
                return null;
            }
            double[] v = new double[3];
            for (int i = 0; i < 3; i++) {
                v[i] = Double.parseDouble(parts[i]);
                if (!finiteCoord(v[i])) {
                    return null;
                }
            }
            return v;
        } catch (Exception e) {
            return null;
        }
    }
}
