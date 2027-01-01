package com.killer560.hub.autotrap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.AutoRoutesFeature;
import com.killer560.hub.autoroutes.TrapEntry;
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
import java.nio.file.Path;
import java.util.WeakHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Auto Trap (cheat build only, off by default): each trap room ({@link #TRAPS}) has one built-in path ({@value #BUNDLED}) and its own switch; it hands the path to Auto Routes ({@link RouteStore#setOverlay}), over any route of his own there. It only completes the trap, it collects no secrets.
 * The START node is the entry (one Interactive Map etherwarp from outside); anywhere else in the room {@link TrapEntry} gets him to it; a route with an ETHERWARP node is refused (no ability works in a trap room), a PATH pair is walked with AP3's planner ({@code ap3/Ap3TrapWalk}); the moment he leaves the room all trap programming ends ({@link #tick}).
 */
public final class AutoTrap {

    private static final Logger LOGGER = ModLog.get("killer560smod-autotrap");
    /** The switches: per profile. */
    private static final Path FILE = ModPaths.config("killer560smod-autotrap.json");
    public static final String BUNDLED = "/assets/killer560smod/autotrap/routes.json";

    /** The room database's TRAP rooms. */
    public static final List<String> TRAPS = List.of("New Trap", "Old Trap");

    /** Is {@code room} one of the two TRAP rooms (where no ability works and a path pair walks via AP3)? By exact name: "Arrow Trap" is a NORMAL room. */
    public static boolean isTrapRoom(String room) {
        return room != null && (TRAPS.contains(room) || room.equals(testTrapRoom));
    }

    /** Test hook: one more room name that counts as a trap room. Null outside the testkit. */
    public static volatile String testTrapRoom;

    private static boolean enabled = false;
    private static boolean newTrap = true;
    private static boolean oldTrap = true;
    /** Room -> its built-in path. */
    private static final Map<String, Route> bundled = new HashMap<>();
    private static boolean loaded;
    /** The trap room he stood in last tick, or null. */
    private static String inTrap;
    /** The trap room whose doorway he stood in last tick, or null. */
    private static String atDoor;

    private AutoTrap() {
    }

    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        load();
        RouteStore.setOverlay(AutoTrap::routeFor);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoTrap.tick", AutoTrap::tick));
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoTrap.entry",
                client -> TrapEntry.tick(client, inTrap != null ? inTrap : atDoor)));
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

    /** The switch of one trap room, on by default; the master switch still decides. */
    public static boolean isRoomOn(String room) {
        ensureLoaded();
        return "New Trap".equals(room) ? newTrap : !"Old Trap".equals(room) || oldTrap;
    }

    public static void setRoomOn(String room, boolean v) {
        ensureLoaded();
        if ("New Trap".equals(room)) {
            newTrap = v;
        } else if ("Old Trap".equals(room)) {
            oldTrap = v;
        }
        save();
    }

    /** Auto Trap is on for this trap room; a room with its switch off is left alone. */
    public static boolean plays(String room) {
        return isTrapRoom(room) && isEnabled() && isRoomOn(room);
    }

    /** The built-in path that plays for this room now, or null. */
    public static Route routeFor(String room) {
        return plays(room) ? quicker(room, bundled.get(room)) : null;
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


    /** The first item a USE_ITEM node of this room's path needs and his hotbar lacks, else null. */
    public static String missingItem(String room) {
        ensureLoaded();
        Route r = quicker(room, bundled.get(room));
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        if (r == null || p == null) {
            return null;
        }
        for (RouteNode n : r.nodes()) {
            if (n.type() == RouteNode.Type.USE_ITEM && n.item != null
                    && com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlot(p, n.item) < 0) {
                com.killer560.hub.autoroutes.KitInBag.note(p, n.item);
                return n.item;
            }
        }
        return null;
    }

    /** Auto Trap plays this trap room and can start its path: Dungeon Autopilot may take it. */
    public static boolean usable(String room) {
        Route r = routeFor(room);
        return r != null && !com.killer560.hub.autoroutes.RouteExecutor.startBoomMissing(r);
    }

    /**
     * The tick the server has him out of the trap room (its own edge of it, not the map's), a trap route of Auto Trap's still
     * playing is stopped and Auto Routes' latches are cleared. At every tick's end; Auto
     * Secret's own tick comes before this one and asks first, so its next trip is decided in that same tick.
     */
    public static void checkLeft() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            inTrap = null;
            atDoor = null;
            return;
        }
        if (inTrap == null && (!com.killer560.hub.secrets.DungeonState.isInDungeon() || !isEnabled())) {
            // Nothing to leave and nothing leaving would end: skip the layout snapshot (taken every tick in every world otherwise).
            return;
        }
        double x = client.player.getX();
        double z = client.player.getZ();
        DungeonLayout layout = DungeonLayout.current();
        int room = DungeonLayout.inServerRoom(x, z) ? layout.roomAtWorld(x, z) : -1;
        String now = AutoClearUtils.isTrap(layout, room) ? layout.name(room) : null;
        atDoor = now == null ? doorway(layout, x, z) : null;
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
        // A trap route of that room still playing while Auto Trap plays the room ends here. Only that:
        // walking through a trap by hand with nothing playing changes nothing in Auto Routes.
        boolean ours = plays(left) && left.equals(RouteExecutor.runningRoom());
        if (ours) {
            if (RouteExecutor.onlyWalksLeft()) {
                TrapEntry.finished(left);
            }
            RouteExecutor.noteRouteEnd();
            Activities.stop("autoroutes", LEFT);
            RouteExecutor.clearJustFinished();
            RouteExecutor.clearStoppedByUser();
        }
        LOGGER.info("[AutoTrap] left {} - trap mode over{}", left, ours ? " (its route stopped)" : "");
        if (ours) {
            ModChat.send("Auto Trap", ModChat.dim("Left " + left + " - trap done"));
        }
    }

    /** The trap room in whose doorway ({@code x}, {@code z}) is: within 3 blocks outside the middle of its north wall. */
    private static String doorway(DungeonLayout layout, double x, double z) {
        for (int side = 0; side < 4; side++) {
            double sx = x + (side == 0 ? 3 : side == 1 ? -3 : 0);
            double sz = z + (side == 2 ? 3 : side == 3 ? -3 : 0);
            int room = layout.roomAtWorld(sx, sz);
            if (AutoClearUtils.isTrap(layout, room)) {
                int[] clay = layout.clayRotation(room);
                if (clay == null) {
                    return null;
                }
                Vec3 at = com.killer560.hub.autoroutes.RouteCoords.toRelative(new com.killer560.hub.autoroutes.RouteCoords.Frame(
                        layout.name(room), clay[0], clay[1], clay[2]), new Vec3(x, 69, z));
                return Math.abs(at.x - 15.5) <= 1.5 && at.z >= -3 && at.z < 1 ? layout.name(room) : null;
            }
        }
        return null;
    }

    private static void tick(Minecraft client) {
        checkLeft();
        // Read before a trap room is reached: the start warp lands and the first walk begins in one tick.
        if (isEnabled() && com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            TrapPrePlans.warm();
        }
        if (inTrap == null || !plays(inTrap) || !client.player.onGround() || !RouteExecutor.awaitingWalk()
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

    private static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    public static synchronized void load() {
        loaded = true;
        bundled.clear();
        JsonObject root = ConfigJson.read(FILE);
        enabled = ConfigJson.getBool(root, "enabled", false);
        newTrap = ConfigJson.getBool(root, "newTrap", true);
        oldTrap = ConfigJson.getBool(root, "oldTrap", true);
        try (InputStream in = AutoTrap.class.getResourceAsStream(BUNDLED)) {
            if (in != null) {
                JsonObject routes = ConfigJson.getObject(JsonParser.parseReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject(), "routes");
                for (String room : routes.keySet()) {
                    JsonObject r = ConfigJson.getObject(ConfigJson.getObject(routes, room), "CLEARED");
                    Route route = r == null ? null : RouteStore.routeFromJson(room, r);
                    String bad = route == null ? "unreadable" : warpNode(route);
                    if (bad != null) {
                        LOGGER.warn("[AutoTrap] bundled route for {} refused: {}", room, bad);
                        continue;
                    }
                    bundled.put(room, route);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[AutoTrap] could not read the bundled routes: {}", e.toString());
        }
    }

    /** Saves the per-profile switches, keeping whatever else an older version left in the file. */
    private static synchronized void save() {
        JsonObject root = ConfigJson.read(FILE);
        if (root == null) {
            root = new JsonObject();
        }
        root.addProperty("enabled", enabled);
        root.addProperty("newTrap", newTrap);
        root.addProperty("oldTrap", oldTrap);
        ConfigJson.write(FILE, root);
    }

    /** The per-profile switches. */
    public static Path settingsFile() {
        return FILE;
    }
}
