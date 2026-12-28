package com.killer560.hub.autotrap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.AutoRoutesFeature;
import com.killer560.hub.autoroutes.RouteExecutor;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.WeakHashMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Auto Trap (cheat build only, off by default): each trap room ({@link #TRAPS}) has route slots {@link Mode#FULL} and {@link Mode#CLEARED} and a selected mode; it hands the route to Auto Routes ({@link RouteStore#setOverlay}) for a trap room he has no own route for.
 * The START node is the entry (one Interactive Map etherwarp from outside); a route with an ETHERWARP node is refused (no ability works in a trap room), a PATH pair is walked with AP3's planner ({@code ap3/Ap3TrapWalk}); the moment he leaves the room all trap programming ends ({@link #tick}).
 * Routes come from his captures, else the bundled defaults at {@value #BUNDLED}; Just Cleared is the default, a bundled FULL is ignored, and a FULL without his own capture reads as CLEARED.
 */
public final class AutoTrap {

    private static final Logger LOGGER = ModLog.get("killer560smod-autotrap");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    /** Switch and modes: per profile. */
    private static final Path FILE = ModPaths.config("killer560smod-autotrap.json");
    /** His captures: content shared by every profile (ProfileData.SHARED_NAMES). */
    private static final Path ROUTES_FILE = ModPaths.config("killer560smod-autotrap-routes.json");
    public static final String BUNDLED = "/assets/killer560smod/autotrap/routes.json";

    /** The room database's TRAP rooms. */
    public static final List<String> TRAPS = List.of("New Trap", "Old Trap");

    /** Is {@code room} one of the two TRAP rooms (where no ability works and a path pair walks via AP3)? By exact name: "Arrow Trap" is a NORMAL room. */
    public static boolean isTrapRoom(String room) {
        return room != null && (TRAPS.contains(room) || room.equals(testTrapRoom));
    }

    /** Test hook: one more room name that counts as a trap room. Null outside the testkit. */
    public static volatile String testTrapRoom;

    public enum Mode {
        FULL("Full Trap"), CLEARED("Just Cleared");

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** A trap route and where it came from. */
    public record Entry(Route route, long savedMs, String source) {
    }

    private static boolean enabled = false;
    /** Room -> mode -> his capture. */
    private static final Map<String, Map<Mode, Entry>> captured = new LinkedHashMap<>();
    private static final Map<String, Map<Mode, Entry>> bundled = new LinkedHashMap<>();
    private static final Map<String, Mode> selected = new HashMap<>();
    /** Dungeon Autopilot's choice for this run (Solo picks per score), cleared when he leaves the room. */
    private static final Map<String, Mode> runChoice = new HashMap<>();
    private static boolean loaded;
    /** False while captures of his may sit in a file we could not read (and no copy of it was kept): never written over then. */
    private static boolean routesWritable = true;
    /** The trap room he stood in last tick, or null. */
    private static String inTrap;

    private AutoTrap() {
    }

    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        load();
        RouteStore.setOverlay(name -> isEnabled() ? overlayFor(name) : null);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoTrap.tick", AutoTrap::tick));
    }

    public static boolean isEnabled() {
        ensureLoaded();
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && enabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public static boolean isEnabledRaw() {
        ensureLoaded();
        return enabled;
    }

    public static void setEnabled(boolean v) {
        ensureLoaded();
        enabled = v;
        save();
    }

    public static Mode selectedMode(String room) {
        ensureLoaded();
        Mode m = selected.getOrDefault(room, Mode.CLEARED);
        return m == Mode.FULL && !hasOwnFull(room) ? Mode.CLEARED : m;
    }

    /** He captured his own Full Trap route for this room: the only way Full Trap exists. */
    public static boolean hasOwnFull(String room) {
        ensureLoaded();
        Map<Mode, Entry> c = captured.get(room);
        return c != null && c.containsKey(Mode.FULL);
    }

    public static void setSelectedMode(String room, Mode mode) {
        ensureLoaded();
        selected.put(room, mode == null ? Mode.CLEARED : mode);
        save();
    }

    /** Dungeon Autopilot's mode for this trap this time (null = his selected one). Forgotten when he leaves the room. */
    public static void chooseForRun(String room, Mode mode) {
        if (mode == null) {
            runChoice.remove(room);
        } else {
            runChoice.put(room, mode);
        }
    }

    /** The mode that plays now: the run's choice, else the selected one. */
    public static Mode modeNow(String room) {
        Mode m = runChoice.get(room);
        return m != null ? m : selectedMode(room);
    }

    public static Entry entry(String room, Mode mode) {
        ensureLoaded();
        if (room == null || mode == null) {
            return null;
        }
        Map<Mode, Entry> c = captured.get(room);
        Entry e = c == null ? null : c.get(mode);
        if (e == null) {
            Map<Mode, Entry> b = bundled.get(room);
            e = b == null ? null : b.get(mode);
        }
        return e;
    }

    /** The trap route that plays for this room now (its current mode), or null. */
    public static Route routeFor(String room) {
        Entry e = entry(room, modeNow(room));
        return e == null ? null : quicker(room, e.route());
    }

    /**
     * What Auto Trap hands Auto Routes for this room: his capture, else the bundled route only while he has no Auto Routes route of his own there (or Auto Routes is off).
     */
    static Route overlayFor(String room) {
        Entry e = entry(room, modeNow(room));
        if (e == null) {
            return null;
        }
        boolean own = "bundled".equals(e.source()) && ownPlays(room);
        Route play = own ? RouteStore.getInstance().ownRoute(room) : e.route();
        Route up = quicker(room, play);
        return own && up == play ? null : up;
    }

    /** New Trap's recorded landing and pearl spot (room frame). */
    private static final Vec3 OLD_LANDING = new Vec3(16.5, 69.0, 28.5);
    private static final Vec3 OLD_THROW = new Vec3(26.5, 75.0, 28.5);
    /** Recorded route to its quicker copy, redone when its nodes change. */
    private static final Map<Route, Quick> QUICK = new WeakHashMap<>();

    private record Quick(double hash, Route route) {
    }

    /**
     * {@code src} with the entry warp a step up the stairs (the last one a warp from the door sees): a shorter walk to the
     * same throw spot. Only a route that still has the recorded spots; in memory only, so a saved route is never rewritten.
     */
    private static Route quicker(String room, Route src) {
        List<RouteNode> n = src == null ? List.of() : src.nodes();
        if (!"New Trap".equals(room) || AutoRoutesFeature.isEditMode() || n.size() < 3 || !n.get(0).start || n.get(0).type() != RouteNode.Type.PATH || !near(n.get(0), OLD_LANDING)
                || n.get(1).type() != RouteNode.Type.PATH || !near(n.get(1), OLD_THROW)
                || n.get(2).type() != RouteNode.Type.USE_ITEM || !"ENDER_PEARL".equals(n.get(2).item) || !near(n.get(2), OLD_THROW)) {
            return src;
        }
        double hash = 0;
        for (RouteNode node : n) {
            hash = hash * 31 + node.x + 7 * node.y + 13 * node.z + node.yaw + node.pitch;
        }
        Quick done = QUICK.get(src);
        if (done != null && done.hash() == hash) {
            return done.route();
        }
        JsonObject json = RouteStore.routeToJson(src);
        JsonObject start = json.getAsJsonArray("nodes").get(0).getAsJsonObject();
        start.addProperty("x", 19.5);
        start.addProperty("y", 70.0);
        // Its saved walk, so the first visit does not stand while one is searched.
        start.addProperty("walkFrom", "19.500000 70.050000 28.500000 0.000000 0.000000 0.000000 1");
        start.addProperty("walkSpeed", 0.311);
        start.addProperty("walkSrc", "19.500000 70.000000 28.500000");
        start.addProperty("walk", "1 1 0 -45 0 1;1 1 0 -45 0 1;1 1 0 -45 0 1;1 1 0 -67.5 0 1;1 0 0 -22.5 0 1;1 1 0 -90 0 1;"
                + "1 1 0 -58.274601 0 1;0 0 0 -58.274601 0 1;1 0 0 -45 0 1;1 1 0 -44.437561 0 1;1 1 0 -45 0 1;1 1 0 -45 0 1;0 1 0 -45 0 1");
        Route copy = RouteStore.routeFromJson(src.roomName(), json);
        if (copy == null) {
            return src;
        }
        QUICK.put(src, new Quick(hash, copy));
        return copy;
    }

    private static boolean near(RouteNode node, Vec3 spot) {
        return node.relativePos().distanceToSqr(spot) < 0.36;
    }


    /** The first item a USE_ITEM node of the route that would play here in this mode needs and his hotbar lacks, else null. */
    public static String missingItem(String room, Mode mode) {
        Entry e = entry(room, mode);
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        if (e == null || p == null) {
            return null;
        }
        Route own = "bundled".equals(e.source()) && ownPlays(room) ? RouteStore.getInstance().ownRoute(room) : null;
        for (RouteNode n : (own != null ? own : e.route()).nodes()) {
            if (n.type() == RouteNode.Type.USE_ITEM && n.item != null
                    && com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlot(p, n.item) < 0) {
                return n.item;
            }
        }
        return null;
    }

    /** His own Auto Routes route for the room plays instead of a bundled one: only while Auto Routes is on. */
    private static boolean ownPlays(String room) {
        return com.killer560.hub.autoroutes.AutoRoutesConfig.getInstance().isEnabled()
                && RouteStore.getInstance().ownRoute(room) != null;
    }

    public static boolean hasRoute(String room, Mode mode) {
        return entry(room, mode) != null;
    }

    /** Auto Trap is on and has a route for this trap room in its current mode: Dungeon Autopilot may take it. */
    public static boolean usable(String room) {
        Route r = isEnabled() ? routeFor(room) : null;
        return r != null && !com.killer560.hub.autoroutes.RouteExecutor.startBoomMissing(r);
    }

    /**
     * The tick the server has him out of the trap room (its own edge of it, not the map's), a trap route of Auto Trap's still
     * playing is stopped, the run's mode choice is dropped and Auto Routes' latches are cleared. At every tick's end; Auto
     * Secret's own tick comes before this one and asks first, so its next trip is decided in that same tick.
     */
    public static void checkLeft() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            inTrap = null;
            return;
        }
        if (inTrap == null && (!com.killer560.hub.secrets.DungeonState.isInDungeon()
                || (!isEnabled() && runChoice.isEmpty()))) {
            // Nothing to leave and nothing leaving would end: skip the layout snapshot (taken every tick in every world otherwise).
            return;
        }
        double x = client.player.getX();
        double z = client.player.getZ();
        DungeonLayout layout = DungeonLayout.current();
        int room = DungeonLayout.inServerRoom(x, z) ? layout.roomAtWorld(x, z) : -1;
        String now = AutoClearUtils.isTrap(layout, room) ? layout.name(room) : null;
        if (java.util.Objects.equals(inTrap, now)) {
            return;
        }
        String left = inTrap;
        inTrap = now;
        standTicks = 0;
        standWalks = 0;
        if (left == null) {
            return;
        }
        // A trap route of that room still playing (Auto Trap's, or his own while Auto Trap is on) ends here. Only that:
        // walking through a trap by hand with nothing playing changes nothing in Auto Routes.
        boolean ours = isEnabled() && left.equals(RouteExecutor.runningRoom());
        if (ours) {
            RouteExecutor.noteRouteEnd();
            Activities.stop("autoroutes", LEFT);
            RouteExecutor.clearJustFinished();
            RouteExecutor.clearStoppedByUser();
        }
        runChoice.remove(left);
        LOGGER.info("[AutoTrap] left {} - trap mode over{}", left, ours ? " (its route stopped)" : "");
        if (ours) {
            ModChat.send("Auto Trap", ModChat.dim("Left " + left + " - trap done"));
        }
    }

    private static void tick(Minecraft client) {
        checkLeft();
        if (inTrap == null || !isEnabled() || !client.player.onGround() || !RouteExecutor.awaitingWalk()
                || !inTrap.equals(RouteExecutor.runningRoom())) {
            standTicks = 0;
        } else if (++standTicks >= STAND_TICKS && standWalks < STAND_WALKS && RouteExecutor.walkGapInTrapRoom()) {
            // The trap route stands short of its next node (a pearl's spread carried it beside): nothing warps in here, so the route walks itself onto the node.
            standWalks++;
            standTicks = 0;
        }
    }

    /** Ticks the trap route has stood waiting for a walk, and the gap walks started for it in this trap room. */
    private static int standTicks;
    private static int standWalks;
    private static final int STAND_TICKS = 6; // under Dungeon Autopilot's 10-tick walk-wait guard
    private static final int STAND_WALKS = 3;

    /** Why a trap route stops once he is out: its normal end, not a failure. */
    public static final String LEFT = "left the trap room";

    /** The trap room the server has him in now, or null. */
    public static String inTrapRoom() {
        return inTrap;
    }

    /** Copies his Auto Routes route for {@code room} into the {@code mode} slot and saves it. @return what happened. */
    public static String capture(String room, Mode mode) {
        ensureLoaded();
        Route own = RouteStore.getInstance().ownRoute(room);
        if (own == null || own.isEmpty()) {
            return "No Auto Routes route recorded for " + room;
        }
        Route copy = RouteStore.routeFromJson(room, RouteStore.routeToJson(own));
        if (copy == null) {
            return "Could not copy the route for " + room;
        }
        String bad = warpNode(copy);
        if (bad != null) {
            return "Not captured: " + bad + " - no etherwarp works inside a trap room";
        }
        if (copy.startNode() == null) {
            return "Not captured: no start node - it is where the one warp into the room lands";
        }
        captured.computeIfAbsent(room, k -> new LinkedHashMap<>()).put(mode,
                new Entry(copy, System.currentTimeMillis(), "captured"));
        if (!saveRoutes()) {
            return "Captured " + room + " " + mode.label() + " for this session only: " + ROUTES_FILE.getFileName() + " could not be read";
        }
        LOGGER.info("[AutoTrap] captured {} {} ({} nodes)", room, mode, copy.nodes().size());
        return "Captured " + room + " " + mode.label() + " (" + copy.nodes().size() + " nodes)";
    }

    public static String clear(String room, Mode mode) {
        ensureLoaded();
        Map<Mode, Entry> c = captured.get(room);
        boolean had = c != null && c.remove(mode) != null;
        saveRoutes();
        return had ? "Cleared " + room + " " + mode.label() : "Nothing captured for " + room + " " + mode.label();
    }

    /** The first node that would warp inside the room (ETHERWARP), described, or null. A PATH node is not one: its pair is walked by AP3. */
    static String warpNode(Route route) {
        List<RouteNode> nodes = route.nodes();
        for (int i = 0; i < nodes.size(); i++) {
            RouteNode.Type t = nodes.get(i).type();
            if (t == RouteNode.Type.ETHERWARP) {
                return "node #" + (i + 1) + " is " + t;
            }
        }
        return null;
    }

    /**
     * Auto Routes changed {@code route} at run time (a trap walk AP3 planned): when it is one of his captures, the captures file is written. A bundled route's change is kept for this session only.
     * @return true when it was one of Auto Trap's routes.
     */
    public static boolean saveIfOurs(Route route) {
        if (route == null) {
            return false;
        }
        ensureLoaded();
        for (Map<Mode, Entry> byMode : captured.values()) {
            for (Entry e : byMode.values()) {
                if (e.route() == route) {
                    saveRoutes();
                    return true;
                }
            }
        }
        for (Map<Mode, Entry> byMode : bundled.values()) {
            for (Entry e : byMode.values()) {
                if (e.route() == route) {
                    LOGGER.info("[AutoTrap] a bundled route for {} changed at run time - kept until the game closes "
                            + "(bundled routes are not written back)", route.roomName());
                    return true;
                }
            }
        }
        return false;
    }

    private static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    public static synchronized void load() {
        loaded = true;
        captured.clear();
        bundled.clear();
        selected.clear();
        enabled = false;
        routesWritable = true;
        JsonObject root = ConfigJson.read(FILE);
        if (root != null) {
            enabled = ConfigJson.getBool(root, "enabled", false);
            JsonObject modes = ConfigJson.getObject(root, "modes");
            if (modes != null) {
                for (String room : modes.keySet()) {
                    selected.put(room, parseMode(ConfigJson.getString(modes, room, "CLEARED")));
                }
            }
        }
        if (Files.exists(ROUTES_FILE)) {
            JsonObject routes = ConfigJson.read(ROUTES_FILE);
            try {
                if (routes != null) {
                    readInto(captured, ConfigJson.getObject(routes, "routes"), true);
                }
            } catch (Exception e) {
                routes = null;
                LOGGER.warn("[AutoTrap] could not read {}: {}", ROUTES_FILE, e.toString());
            }
            // Never overwrite captures we could not read unless a copy of them was kept.
            routesWritable = routes != null || ConfigJson.writable(ROUTES_FILE) && ConfigJson.backupBroken(ROUTES_FILE) != null;
        } else if (ConfigJson.writable(FILE)) {
            migrateRoutes(root);
        } else {
            routesWritable = false; // his captures still sit in the old file, which another program holds: moved by the next load that can read it
        }
        try (InputStream in = AutoTrap.class.getResourceAsStream(BUNDLED)) {
            if (in != null) {
                JsonObject b = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                readInto(bundled, ConfigJson.getObject(b, "routes"), false);
            }
        } catch (Exception e) {
            LOGGER.warn("[AutoTrap] could not read the bundled routes: {}", e.toString());
        }
    }

    /** {@code {room: {MODE: <entry or route>}}}; a captured entry is {@code {"savedMs": n, "route": {...}}}. */
    private static void readInto(Map<String, Map<Mode, Entry>> into, JsonObject routes, boolean entries) {
        if (routes == null) {
            return;
        }
        for (String room : routes.keySet()) {
            JsonObject byMode = ConfigJson.getObject(routes, room);
            if (byMode == null) {
                continue;
            }
            for (String m : byMode.keySet()) {
                JsonObject o = ConfigJson.getObject(byMode, m);
                JsonObject r = o == null ? null : entries ? ConfigJson.getObject(o, "route") : o;
                Route route = r == null ? null : RouteStore.routeFromJson(room, r);
                String bad = route == null ? "unreadable" : warpNode(route);
                if (bad != null) {
                    LOGGER.warn("[AutoTrap] {} route for {} {} refused: {}", entries ? "saved" : "bundled", room, m, bad);
                    continue;
                }
                if (!entries && parseMode(m) == Mode.FULL) {
                    continue; // Full Trap is only ever his own capture
                }
                long saved = entries && o.has("savedMs") ? o.get("savedMs").getAsLong() : 0L;
                into.computeIfAbsent(room, k -> new LinkedHashMap<>()).put(parseMode(m),
                        new Entry(route, saved, entries ? "captured" : "bundled"));
            }
        }
    }

    private static Mode parseMode(String s) {
        try {
            return Mode.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            return Mode.CLEARED;
        }
    }

    /** Saves the per-profile switch and modes. */
    private static synchronized void save() {
        JsonObject root = new JsonObject();
        root.addProperty("enabled", enabled);
        JsonObject modes = new JsonObject();
        selected.forEach((room, m) -> modes.addProperty(room, m.name()));
        root.add("modes", modes);
        ConfigJson.write(FILE, root);
    }

    /** Saves his captures; false (nothing written) while the file on disk could not be read. */
    private static synchronized boolean saveRoutes() {
        if (!routesWritable) {
            LOGGER.warn("[AutoTrap] {} could not be read this session; captures are not saved over it", ROUTES_FILE);
            return false;
        }
        JsonObject routes = new JsonObject();
        for (Map.Entry<String, Map<Mode, Entry>> e : captured.entrySet()) {
            JsonObject byMode = new JsonObject();
            for (Map.Entry<Mode, Entry> me : e.getValue().entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("savedMs", me.getValue().savedMs());
                o.add("route", RouteStore.routeToJson(me.getValue().route()));
                byMode.add(me.getKey().name(), o);
            }
            routes.add(e.getKey(), byMode);
        }
        JsonObject root = new JsonObject();
        root.add("routes", routes);
        try {
            Files.createDirectories(ROUTES_FILE.getParent());
            com.killer560.hub.shared.SharedFile.writeAtomically(ROUTES_FILE, GSON.toJson(root));
            return true;
        } catch (Exception e) {
            LOGGER.warn("[AutoTrap] could not save {}: {}", ROUTES_FILE, e.toString());
            return false;
        }
    }

    /**
     * First load with the shared routes file: captures used to sit in the per-profile file, so every profile's copy is
     * folded in (newest per room and mode) and written once. The old copies are left in place.
     */
    private static void migrateRoutes(JsonObject live) {
        if (live != null) {
            readInto(captured, ConfigJson.getObject(live, "routes"), true);
        }
        Path profiles = ModPaths.config("killer560smod-profiles");
        if (Files.isDirectory(profiles)) {
            try (java.nio.file.DirectoryStream<Path> dirs = Files.newDirectoryStream(profiles, Files::isDirectory)) {
                for (Path dir : dirs) {
                    Path f = dir.resolve(FILE.getFileName().toString());
                    if (!Files.isRegularFile(f)) continue;
                    Map<String, Map<Mode, Entry>> theirs = new LinkedHashMap<>();
                    try {
                        readInto(theirs, ConfigJson.getObject(JsonParser.parseString(
                                Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject(), "routes"), true);
                    } catch (Exception e) {
                        LOGGER.warn("[AutoTrap] could not read the profile copy {}: {}", f, e.toString());
                    }
                    theirs.forEach((room, byMode) -> byMode.forEach((m, en) -> captured.computeIfAbsent(room,
                            k -> new LinkedHashMap<>()).merge(m, en, (a, b) -> b.savedMs() > a.savedMs() ? b : a)));
                }
            } catch (Exception e) {
                LOGGER.warn("[AutoTrap] could not list profiles for the routes move: {}", e.toString());
            }
        }
        if (!captured.isEmpty() && saveRoutes()) {
            LOGGER.info("[AutoTrap] moved {} room(s) of captures into {}", captured.size(), ROUTES_FILE.getFileName());
        }
    }

    /** Where his captures are saved. */
    public static Path file() {
        return ROUTES_FILE;
    }

    /** The per-profile switch and modes. */
    public static Path settingsFile() {
        return FILE;
    }
}
