package com.killer560.hub.livemap;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.LeapMenuFeature;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Interactive Map - port of the {@code InteractiveMap} module (plus other implementations map UX): keybinds,
 * clicking the HUD map from chat, per-room "cleared by" tracking and the player marker list the
 * {@link InteractiveMapScreen} draws. Teleport pathing ({@code livemap.autoclear}) and Auto Blood Rush are cheat-gated.
 */
public final class InteractiveMapFeature {

    static final String CHAT = "Interactive Map";
    /** Whether the warp engine is in this jar: it requires the map, so the map can only ask. */
    public static final boolean ENGINE = com.killer560.hub.modules.Modules.installed("lib-auto");

    private static boolean openWasDown = false;
    private static boolean startWasDown = false;
    private static boolean lockedWasDown = false;
    private static boolean goSecretWasDown = false;

    /** Per-room (group main tile) last map state, for cleared-by tracking. */
    private static final Map<Integer, Integer> lastRoomState = new HashMap<>();
    /** Room key -> players who were in it when it turned cleared/green. */
    private static final Map<String, List<String>> clearedBy = new HashMap<>();
    private static int seenGeneration = -1;
    private static int clearTick = 0;

    private InteractiveMapFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("InteractiveMapFeature.tick", InteractiveMapFeature::tick));
        if (ENGINE) {
            ClearExecutor.register();
        }
    }

    private static void tick(Minecraft client) {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        boolean hasWindow = client.getWindow() != null && client.player != null;
        boolean inClear = DungeonState.isInDungeon() && !LiveMapFeature.isInBoss();

        // The reference open key: press opens (only from no screen); Release closes on release, Repress closes on the next press.
        // killer560: "I should be able to set keybinds to mouse buttons as well" - isBindDown polls either a
        // keyboard key or a mouse button, whichever this code encodes (see KeyUtil).
        boolean openDown = hasWindow && cfg.getOpenKeyCode() != com.killer560.hub.util.KeyUtil.NONE
                && com.killer560.hub.util.KeyUtil.isBindDown(client.getWindow(), cfg.getOpenKeyCode());
        boolean mapOpen = McCompat.screen(client) instanceof InteractiveMapScreen;
        if (cfg.isInteractiveMapEnabled() && inClear && !isDead(client)) {
            if (openDown && !openWasDown) {
                if (mapOpen && cfg.isCloseOnRepress()) {
                    McCompat.setScreen(client, null);
                } else if (McCompat.screen(client) == null) {
                    McCompat.setScreen(client, new InteractiveMapScreen(true));
                }
            } else if (!openDown && openWasDown && !cfg.isCloseOnRepress() && mapOpen
                    && ((InteractiveMapScreen) McCompat.screen(client)).openedByKey()) {
                McCompat.setScreen(client, null);
            }
        }
        openWasDown = openDown;
        mapOpen = McCompat.screen(client) instanceof InteractiveMapScreen;

        // The reference start / locked door keys only act while the map is open. killer560: "The button prebound as
        // lmb and rmb should be customizable in settings, those are the ones currently under start key and
        // locked door key" - both now poll isBindDown so either one can be set to a mouse button too.
        //
        // killer560, 2026-09-29: "Remember this isn't a left or right click but based off of my key binds."
        // So the Start Key no longer means "the room I am standing in": it means "the room under the cursor on
        // the open map", and falls back to the current room only when the cursor is off the map. A bind set to
        // a MOUSE button is deliberately NOT polled here while the map is open - the screen already receives
        // that button as a real click, and polling it as well would count one press twice and turn every single
        // press into a double press.
        boolean pollMouseBinds = !mapOpen;
        boolean startDown = bindDown(client, hasWindow, cfg.getStartKeyCode(), pollMouseBinds);
        if (startDown && !startWasDown && mapOpen && inClear && cfg.isInteractiveMapEnabled() && !isDead(client)) {
            InteractiveMapScreen map = McCompat.screen(client) instanceof InteractiveMapScreen m ? m : null;
            double[] at = map == null ? null : map.unitsUnderCursor();
            if (at != null) {
                onMapPressAt(at[0], at[1], false);
            } else {
                onMapPress(cellUnderCursor(client));
            }
        }
        startWasDown = startDown;
        boolean lockedDown = bindDown(client, hasWindow, cfg.getLockedDoorKeyCode(), pollMouseBinds);
        if (lockedDown && !lockedWasDown && mapOpen && inClear && cfg.isInteractiveMapEnabled() && !isDead(client)) {
            pathToLockedDoor();
        }
        lockedWasDown = lockedDown;
        // Go + Secret key: same polling rules as the two above (only with the map open, mouse binds left to the
        // screen's own click delivery), and the same dispatcher, told to take the start-node branch outright.
        boolean goSecretDown = bindDown(client, hasWindow, cfg.getGoSecretKeyCode(), pollMouseBinds);
        if (goSecretDown && !goSecretWasDown && mapOpen && inClear && cfg.isInteractiveMapEnabled() && !isDead(client)) {
            InteractiveMapScreen map = McCompat.screen(client) instanceof InteractiveMapScreen m ? m : null;
            double[] at = map == null ? null : map.unitsUnderCursor();
            if (at != null) {
                onMapPressAt(at[0], at[1], true);
            } else {
                onMapSecretPress(cellUnderCursor(client));
            }
        }
        goSecretWasDown = goSecretDown;
        tickPendingGoal(client);

        trackClears(client);
    }

    private static boolean isDead(Minecraft client) {
        return client.player == null || client.player.isDeadOrDying()
                || PartyTracker.isDead(client.player.getGameProfile().name());
    }

    private static boolean bindDown(Minecraft client, boolean hasWindow, int code, boolean pollMouseBinds) {
        return hasWindow && bindPollable(code, pollMouseBinds)
                && com.killer560.hub.util.KeyUtil.isBindDown(client.getWindow(), code);
    }

    /** A bind is polled here unless it is a mouse button the open map screen is already delivering as a click. */
    private static boolean bindPollable(int code, boolean pollMouseBinds) {
        return code != com.killer560.hub.util.KeyUtil.NONE
                && (pollMouseBinds || !com.killer560.hub.util.KeyUtil.isMouseCode(code));
    }

    /** Last map press, for the double-press test. The mod had no double-press helper to reuse, so this is the
     *  whole of it: same room twice inside the configured window. */
    private static long lastPressMs = 0;
    /** A cell of the room last pressed, never its index: every press takes a fresh snapshot, which can number the rooms
     *  afresh (DungeonLayout.numbersLike), so a kept index could name another room (roomidx-1104). */
    private static int lastPressCell = -1;

    /**
     * Every Interactive Map "go here" press lands here, whichever input made it - the Start Key polled above, or
     * a click on the screen (killer560, 2026-09-29: "Remember this isn't a left or right click but based off of
     * my key binds", so neither input may have rules of its own).
     *
     * <p>His three cases, in the order they are tested:
     * <ol>
     * <li>"If I double click a room then it should auto pathfind to the start node to start secreting" - a second
     * press on the same room inside the double-press window goes to that room's Auto Routes START node.
     * <li>"If I click a room I am already in once then it does its secrets still" - a single press on the room
     * you are standing in is {@link #activateRoom}, i.e. Auto Routes runs that room's own route.
     * <li>"If I click a different room mid path then it goes doesn't have to be a double click same with
     * dooring" - any other single press just goes there, canceling a path already in flight if there is one.
     * </ol>
     *
     * @param cell grid cell under the cursor, or -1 when the cursor is not over the map
     */
    static void onMapPress(int cell) {
        onMapPress(cell, false, null);
    }

    /**
     * A press at a point of the drawn map (map units): on the strip joining two tiles of a room it goes to THAT spot of
     * the room (killer560, 2026-10-12: "since there is a room there that is actual tangible space"); anywhere else it is
     * {@link #onMapPress(int)} / {@link #onMapSecretPress(int)} on the cell there.
     */
    static void onMapPressAt(double ux, double uz, boolean secret) {
        int cell = mapCellAt(ux, uz);
        double[] spot = onRoomStrip(ux, uz)
                ? new double[]{MapPainter.unitsToWorld(ux), MapPainter.unitsToWorld(uz)} : null;
        onMapPress(cell, secret, spot);
    }

    /**
     * killer560, 2026-09-29: "Make a third button bind for go to a room and secret it." The dedicated bind: the
     * double press's action (path to the room's START node, then secret it) on a single press, whatever the
     * Double-Press Secrets toggle says. Same queue as every other map goal, so it retargets a path in flight and
     * cancels a playing secret route exactly as they do.
     */
    static void onMapSecretPress(int cell) {
        onMapPress(cell, true, null);
    }

    /** @param spot world {x, z} of a press on a room's strip (it goes there), or null */
    private static void onMapPress(int cell, boolean forceStartNode, double[] spot) {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        if (!cfg.isInteractiveMapEnabled() || !DungeonState.isInDungeon() || LiveMapFeature.isInBoss()) {
            // Used to quietly fall back to toggling waypoints, which is why a press sometimes did something
            // entirely unrelated to what it means. Say why instead.
            ModChat.send(CHAT, ModChat.dim(LiveMapFeature.isInBoss()
                    ? "Not during the boss." : "Interactive Map is off, or you are not in a dungeon."));
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int gid = cell < 0 ? -1 : LiveMapFeature.groupIdAt(cell);
        if (gid < 0) {
            lastPressCell = -1;
            // The Blood Room drawn before it is scanned has no floor to land on yet: its press goes to its door.
            int door = cell >= 0 && cell == MapInference.bloodTile(false) ? layout.bloodDoor() : cell;
            if (door >= 0 && MapPainter.isDoorCell(door)) {
                queue(door, (l, room, doorCell) -> AutoClearUtils.pathToDoor(l, doorCell, cfg.isFaceDoorOnArrival()));
            } else {
                // Cursor is off the map entirely: the key keeps its old "start the room I am in" meaning.
                if (forceStartNode) {
                    pathToCurrentRoomStartNode();
                } else {
                    pathToCurrentRoomStart();
                }
            }
            return;
        }
        int room = layout.roomOfCell(cell);
        if (room < 0) {
            ModChat.send(CHAT, ModChat.bad("That room is unknown"));
            return;
        }
        int gx = cell % LiveMapFeature.GRID;
        int gz = cell / LiveMapFeature.GRID;
        int tile = gx % 2 == 0 && gz % 2 == 0 ? cell : LiveMapFeature.groupsView().get(gid).mainIdx;

        if (forceStartNode) {
            // Not a press the double-press counter should see: it would leave this room half-counted, and a
            // following ordinary press on it could then read as the second of a double press.
            lastPressCell = -1;
            queue(tile, InteractiveMapFeature::startNodeGoal);
            return;
        }
        if (registerPress(layout, room, tile, cfg) && cfg.isMapDoublePressStartNode()) {
            // The path in flight is this press's own first half, so Retarget Mid-Path (another goal) has no say.
            queue(tile, InteractiveMapFeature::startNodeGoal, true);
            return;
        }
        // Both remaining cases are the same call: activateRoom hands the click to Auto Routes when it is the
        // room you are standing in ("If I click a room I am already in once then it does its secrets still")
        // and paths there otherwise. Queueing it is what makes the mid-path press a retarget.
        if (spot != null) {
            queue(tile, (l, r, t) -> activateSpot(l, r, t, spot[0], spot[1]));
            return;
        }
        queue(tile, InteractiveMapFeature::activateRoom);
    }

    /** {@link #activateRoom} for a press on the strip between two of the room's tiles: the spot pressed, not a tile. */
    static void activateSpot(DungeonLayout layout, int room, int tile, double x, double z) {
        if (room < 0) {
            ModChat.send(CHAT, ModChat.bad("That room is unknown"));
            return;
        }
        if (com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.AutoRoutesFeature.onMapRoomClicked(layout, room)) {
            return;
        }
        AutoClearUtils.pathToSpot(layout, room, tile, x, z);
    }

    /** @return true when this press is the second of a double press. */
    private static boolean registerPress(DungeonLayout layout, int room, int cell, LiveMapConfig cfg) {
        long now = System.currentTimeMillis();
        boolean doublePress = room == layout.roomOfCell(lastPressCell) && now - lastPressMs <= cfg.getMapDoublePressMs();
        lastPressMs = now;
        // A third press must not read as another double press off the second one's timestamp.
        lastPressCell = doublePress ? -1 : cell;
        return doublePress;
    }

    /** The double-press action: this room's Auto Routes START node, or the room's own spot when it has none. */
    private static void startNodeGoal(DungeonLayout layout, int room, int tile) {
        if (com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.AutoRoutesFeature.warpToStartNode(layout, room)) {
            return;
        }
        // Auto Routes is the only place this mod stores "where a secret route for this room begins", so a room
        // with no recorded route has no start node to aim at. Falling back to the room's own standing spot is
        // the closest thing the mod actually knows, rather than inventing a second notion of where a room starts.
        ModChat.log(CHAT, ModChat.dim("No route start node for "), ModChat.value(layout.name(room)),
                ModChat.dim(" - pathing to the room"));
        activateRoom(layout, room, tile);
    }

    /** A queued map goal. It is re-resolved against a FRESH layout when it finally runs, because it can sit for
     *  a few ticks waiting for the canceled path to stop and a room INDEX is only valid for the capture it came
     *  from - the grid CELL it was pressed on is what stays meaningful across captures. */
    @FunctionalInterface
    private interface MapGoal {
        void run(DungeonLayout layout, int room, int tile);
    }

    /** ~3s. Long enough to cover a canceled search finishing plus a landing, short enough that a goal which can
     *  never start (standing in a Boulder room, say - {@link AutoClearUtils#canPath}) says so instead of hanging. */
    private static final int PENDING_GOAL_TIMEOUT_TICKS = 60;

    private static MapGoal pendingGoal = null;
    private static int pendingGoalCell = -1;
    private static int pendingGoalTicks = 0;
    /** util/ServerLag reading when the goal was queued: a server stall since then extends its timeout. */
    private static long pendingGoalLag = 0L;

    /**
     * killer560, 2026-09-29: "If I click a different room mid path then it goes doesn't have to be a double click
     * same with dooring." A press while something is already running has to CANCEL first and then re-plan, and
     * it cannot do both in one call: {@code ClearExecutor.etherPath} refuses a second search while one is in
     * flight, and even if it did not, a path planned from the position you were at when you pressed can never
     * execute once you have warped off it ({@code ClearNode.inside} wants you within 0.32 blocks of its first
     * hop). So the goal is held and issued from the tick once the queue has actually stopped.
     */
    /** True while a map goal is waiting for a canceled path to stop. {@code ClearExecutor.isBusy()} is false
     *  through that window by design, so anything that must not steer against the map (Auto Routes' interlock 5)
     *  has to ask this as well. */
    public static boolean isSteering() {
        return pendingGoal != null;
    }

    private static void queue(int cell, MapGoal goal) {
        queue(cell, goal, LiveMapConfig.getInstance().isMapRetargetMidPath());
    }

    /** @param retarget whether a path in flight gives way to this goal */
    private static void queue(int cell, MapGoal goal, boolean retarget) {
        // killer560, 2026-09-29: "if I am in the middle of a secret route and use it then it'll use the
        // interactive map portion instead of the secret route portion". Every map goal comes through here, so
        // this is the one place the precedence has to be stated - before the goal runs, and before the decision
        // below about whether it can run now, since a route left playing would steer against either answer.
        // No setting: he asked for the map to win.
        if (com.killer560.hub.modules.Modules.installed("autoroutes")) {
            com.killer560.hub.autoroutes.AutoRoutesFeature.cancelForInteractiveMap("Interactive Map");
        }
        if (AutoClearUtils.etherwarpRefusedHere()) {
            ModChat.send(CHAT, ModChat.bad("Etherwarp does not work in this room - walk out"));
            return;
        }
        boolean busy = ClearExecutor.isBusy() || pendingGoal != null;
        if (!busy) {
            DungeonLayout layout = DungeonLayout.capture();
            goal.run(layout, layout.roomOfCell(cell), cell);
            return;
        }
        if (!retarget) {
            lastPressCell = -1;   // a refused press is not the first half of a double press
            ModChat.send(CHAT, ModChat.dim("Already pathing - turn on Retarget Mid-Path to change the goal."));
            return;
        }
        ClearExecutor.cancel();
        pendingGoal = goal;
        pendingGoalCell = cell;
        pendingGoalTicks = PENDING_GOAL_TIMEOUT_TICKS;
        pendingGoalLag = com.killer560.hub.util.ServerLag.mark();
    }

    private static void tickPendingGoal(Minecraft client) {
        if (pendingGoal == null) {
            return;
        }
        // Dying, the boss starting, or leaving the dungeon all mean the goal no longer refers to anything -
        // drop it silently rather than warping somewhere on a run he is no longer in.
        if (!DungeonState.isInDungeon() || LiveMapFeature.isInBoss() || isDead(client)
                || !LiveMapConfig.getInstance().isInteractiveMapEnabled()) {
            clearPendingGoal();
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        // On the ground: the airborne tick or two right after the canceled path's last warp, when a retarget tends to be
        // pressed, are when its landing is still on the way.
        if (!ClearExecutor.isBusy() && client.player.onGround() && AutoClearUtils.canPath(layout)) {
            MapGoal goal = pendingGoal;
            int cell = pendingGoalCell;
            clearPendingGoal();
            goal.run(layout, layout.roomOfCell(cell), cell);
            return;
        }
        if (--pendingGoalTicks + com.killer560.hub.util.ServerLag.ticksSince(pendingGoalLag) <= 0) {
            clearPendingGoal();
            ModChat.send(CHAT, ModChat.bad("Could not start from here"));
        }
    }

    private static void clearPendingGoal() {
        pendingGoal = null;
        pendingGoalCell = -1;
    }

    /** The grid cell the cursor is over on the open map, or -1. No mouse events are needed for this: the
     *  Interactive Map is a real {@code Screen}, so it is handed the cursor position every frame and caches it -
     *  the key poll above just asks it what is under there. */
    private static int cellUnderCursor(Minecraft client) {
        return McCompat.screen(client) instanceof InteractiveMapScreen map ? map.cellUnderCursor() : -1;
    }

    /**
     * What clicking a room on the map does, and what the Start key does - ONE action, because killer560 asked for
     * exactly that (2026-09-27): "The path / teleport should be the same as the start. How it works is if I click
     * on a room I am not in then it pathfinds to it. If I click on a room I am in then it'll do secrets in that
     * room."
     * <p>
     * Auto Routes claims the click only for the room he is already standing in, where it runs that room's own
     * route - which is what doing its secrets means. Every other room falls through to pathing there. The Start
     * key is simply this with the CURRENT room, so it always lands on the second half.
     */
    static void activateRoom(DungeonLayout layout, int room, int tile) {
        if (room < 0) {
            ModChat.send(CHAT, ModChat.bad("That room is unknown"));
            return;
        }
        if (com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.AutoRoutesFeature.onMapRoomClicked(layout, room)) {
            return;
        }
        AutoClearUtils.pathToRoom(layout, room, tile, 0);
    }

    static void pathToCurrentRoomStart() {
        pathToCurrentRoom(InteractiveMapFeature::activateRoom);
    }

    /** The Go + Secret bind with the cursor off the map: the room you are standing in, start node first. */
    static void pathToCurrentRoomStartNode() {
        pathToCurrentRoom(InteractiveMapFeature::startNodeGoal);
    }

    private static void pathToCurrentRoom(MapGoal goal) {
        queue(-1, (layout, ignoredRoom, ignoredCell) -> {
            int room = layout.currentRoom();
            if (room < 0) {
                ModChat.send(CHAT, ModChat.bad("Current room is unknown"));
                return;
            }
            goal.run(layout, room, layout.tiles(room)[0]);
        });
    }

    /** killer560, 2026-09-29: "same with dooring" - the Locked Door Key retargets a path already in flight too,
     *  so it goes through the same queue as a room press rather than being swallowed while the executor is busy.
     *  The door is re-picked against the fresh layout when the goal runs, since "nearest locked door" is measured
     *  from the room you are in and canceling a path can leave you in a different one. */
    static void pathToLockedDoor() {
        queue(-1, (layout, room, cell) -> {
            int door = AutoClearUtils.getLockedDoor(layout);
            if (door < 0) {
                ModChat.send(CHAT, ModChat.bad("No locked doors found."));
                return;
            }
            AutoClearUtils.pathToDoor(layout, door, LiveMapConfig.getInstance().isFaceDoorOnArrival());
        });
    }

    private static void trackClears(Minecraft client) {
        if (seenGeneration != LiveMapFeature.resetGeneration()) {
            seenGeneration = LiveMapFeature.resetGeneration();
            lastRoomState.clear();
            clearedBy.clear();
        }
        if (++clearTick < 5 || !DungeonState.isInDungeon() || !DungeonMapScanner.isCalibrated()
                || !LiveMapConfig.getInstance().isInteractiveMapEnabled()) {
            return;
        }
        clearTick = 0;
        List<MapPlayer> players = null;
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groupsView()) {
            int state = DungeonMapScanner.stateAt(group.mainIdx);
            Integer before = lastRoomState.put(group.mainIdx, state);
            if (before == null || before == state) {
                continue;
            }
            boolean wasOpen = before == DungeonMapScanner.STATE_UNDISCOVERED || before == DungeonMapScanner.STATE_DISCOVERED
                    || before == DungeonMapScanner.STATE_UNOPENED;
            boolean nowDone = state == DungeonMapScanner.STATE_CLEARED || state == DungeonMapScanner.STATE_GREEN;
            if (!wasOpen || !nowDone) {
                continue;
            }
            if (players == null) {
                players = playersCached(client);
            }
            Set<Integer> cells = java.util.Arrays.stream(group.cells).boxed().collect(java.util.stream.Collectors.toSet());
            List<String> inside = new ArrayList<>();
            for (MapPlayer p : players) {
                int[] cell = LiveMapFeature.gridCellFor(new net.minecraft.world.phys.Vec3(p.worldX(), 0.0, p.worldZ()));
                if (cells.contains(cell[0] + cell[1] * LiveMapFeature.GRID)) {
                    inside.add(p.name());
                }
            }
            if (!inside.isEmpty()) {
                clearedBy.put(roomKey(group), inside);
            }
        }
    }

    static String roomKey(LiveMapFeature.RoomGroup group) {
        return group.entry != null && group.entry.name != null ? group.entry.name : "cell:" + group.mainIdx;
    }

    static List<String> clearedBy(LiveMapFeature.RoomGroup group) {
        return clearedBy.get(roomKey(group));
    }

    /** One marker on the map: world position, heading, and how to draw it. No skin field any more - killer560,
     *  2026-09-20: "i do not want it showing the white heads for mobs", so every marker is always the arrow. */
    record MapPlayer(String name, double worldX, double worldZ, float yaw, boolean self, DungeonClass dungeonClass) {
    }

    private static List<MapPlayer> cachedPlayers = List.of();
    private static int cachedPlayersTick = Integer.MIN_VALUE;

    /** Per-tick cached {@link #players}, for anything that runs per frame. {@link #players} scans the whole party
     *  ({@code level.players()} plus a {@code getName().getString()} per member) and reads the map item's
     *  decorations; the fps report (2026-09-20) caught the HUD map doing that on every frame. Entity positions only
     *  move on a tick, so a per-tick snapshot is the same picture. */
    static List<MapPlayer> playersCached(Minecraft client) {
        int tick = LiveMapFeature.tickCount();
        if (tick != cachedPlayersTick) {
            cachedPlayersTick = tick;
            cachedPlayers = players(client);
        }
        return cachedPlayers;
    }

    /** Self first, then teammates: loaded player entities are exact; the rest come from the map item's markers in
     *  Hypixel's order (other implementations assign non-self decorations to living teammates in tab order).
     *  killer560: "on the map it still shows heads for mobs/things besides teammates which it shouldn't." -
     *  {@link LeapMenuFeature#currentPartyMembers()} returns every {@code Player}-typed entity in the level
     *  except yourself, with no check at all; several dungeon mobs (and, on p3sim, other real people sharing
     *  the world) are also {@code Player}-typed entities, so the old "names.isEmpty() -> trust every one of
     *  them" bootstrap drew markers for them too whenever {@link PartyTracker#teammates()} had nothing yet
     *  (always, on p3sim - see {@link #isTeammate} below). Entities are now filtered through the same
     *  teammate test {@code teammates.TeammatesFeature.isTeammate} already uses (that feature is verified
     *  live), before anything is added to {@code entities}/{@code names}. */
    static List<MapPlayer> players(Minecraft client) {
        List<MapPlayer> out = new ArrayList<>();
        if (client.player == null || client.level == null) {
            return out;
        }
        String selfName = client.player.getGameProfile().name();
        out.add(new MapPlayer(selfName, client.player.getX(), client.player.getZ(), client.player.getYRot(), true,
                PartyTracker.selfClass()));

        List<String> party = PartyTracker.teammates();
        Map<String, Player> entities = new HashMap<>();
        for (Player p : com.killer560.hub.leapmenu.PartyTracker.playersHere()) {
            if (isTeammate(p, party)) {
                entities.put(p.getGameProfile().name().toLowerCase(Locale.US), p);
            }
        }
        Set<String> names = new LinkedHashSet<>(party);
        if (names.isEmpty()) {
            for (Player p : entities.values()) {
                names.add(p.getGameProfile().name());
            }
        }
        List<double[]> markers = DungeonMapScanner.playerMarkers(client).stream().filter(m -> m[3] == 0).toList();
        int markerIdx = 0;
        for (String name : names) {
            if (PartyTracker.isDead(name)) {
                continue;
            }
            double[] marker = markerIdx < markers.size() ? markers.get(markerIdx) : null;
            markerIdx++;
            Player entity = entities.get(name.toLowerCase(Locale.US));
            DungeonClass cls = PartyTracker.classOf(name);
            if (entity != null) {
                out.add(new MapPlayer(name, entity.getX(), entity.getZ(), entity.getYRot(), false, cls));
            } else if (marker != null) {
                double[] at = MarkerGlide.at(name, marker[0], marker[1], (float) marker[2]);
                out.add(new MapPlayer(name, at[0], at[1], (float) at[2], false, cls));
            }
        }
        return out;
    }

    /**
     * A teammate drawn from a map marker glides to each new marker position over {@link #GLIDE_MS} instead of jumping.
     * Hypixel moves the markers a few times a second, so a far-away teammate hopped across the map in steps; the reference
     * eases its heads to each new marker the same way (350 ms, yaw the short way round). A teammate whose entity is
     * loaded is drawn from the entity and never goes through here. Display only: the marker itself is unchanged.
     */
    static final class MarkerGlide {
        static final long GLIDE_MS = 350L;
        /** Per name: {fromX, fromZ, fromYaw, toX, toZ, toYaw, startMs}. */
        private static final Map<String, double[]> GLIDES = new HashMap<>();
        private static int generation = Integer.MIN_VALUE;

        private MarkerGlide() {
        }

        static double[] at(String name, double x, double z, float yaw) {
            int gen = LiveMapFeature.resetGeneration();
            if (gen != generation) {
                generation = gen;
                GLIDES.clear();
            }
            long now = System.currentTimeMillis();
            String key = name.toLowerCase(Locale.US);
            double[] g = GLIDES.get(key);
            if (g == null) {
                GLIDES.put(key, new double[]{x, z, yaw, x, z, yaw, now});
                return new double[]{x, z, yaw};
            }
            if (g[3] != x || g[4] != z || g[5] != yaw) {
                double[] cur = sample(g, now);
                g[0] = cur[0];
                g[1] = cur[1];
                g[2] = cur[2];
                g[3] = x;
                g[4] = z;
                g[5] = yaw;
                g[6] = now;
            }
            return sample(g, now);
        }

        private static double[] sample(double[] g, long now) {
            double t = Math.min(1.0, Math.max(0.0, (now - g[6]) / (double) GLIDE_MS));
            double dYaw = ((g[5] - g[2]) % 360 + 540) % 360 - 180;
            return new double[]{g[0] + (g[3] - g[0]) * t, g[1] + (g[4] - g[1]) * t, g[2] + dYaw * t};
        }
    }

    /** Same rule as {@code teammates.TeammatesFeature.isTeammate} (that class is not mine to import from - it's
     *  {@code private} there too, so this is a deliberate mirror, not a copy-paste accident): a real
     *  player the party tracker can vouch for. Rejects disguised-mob {@code Player} entities outright (a
     *  non-person UUID), which is exactly what let mobs onto the map before - {@link PartyTracker#teammates()}
     *  only ever lists real IGNs, so a mob could only get in via the raw {@code level.players()} scan. */
    private static boolean isTeammate(Player player, List<String> party) {
        if (!com.killer560.hub.util.PlayerKind.isPersonId(player.getUUID())) {
            return false;
        }
        String name = player.getGameProfile().name();
        if (party.stream().anyMatch(name::equalsIgnoreCase) || PartyTracker.classOf(name) != null) {
            return true;
        }
        // Nothing known at all (p3sim.net's tab list has no class entries and there is no party) - in a real
        // dungeon the only other real players present are your party, so fall back to "every real player",
        // same reasoning teammates.TeammatesFeature uses for its own p3sim fallback.
        return party.isEmpty();
    }

    /**
     * The grid cell a point of the drawn map (in map units, see {@link MapPainter#cellPos}) acts on. killer560
     * (2026-10-12): "There are these gaps in rooms between where interactive map thinks tiles are" - the strip
     * between two tiles of one room (a connector cell) used to resolve to the room's MAIN tile, so hovering or
     * pressing the join inside Waterfall lit up and went to its far-left tile. Now a connector cell of a room is the
     * room's tile nearest the point (center to point, in map units), so the strip splits down its middle between the
     * tiles either side. Door cells between rooms and empty cells are returned as they are (a door is a target of its
     * own). -1 off the grid.
     */
    /**
     * Whether a point of the drawn map is on the strip joining two tiles of one room (a connector cell of a room):
     * real floor of that room, which a press goes to as it is (killer560, 2026-10-12: "since there is a room there that
     * is actual tangible space"), not to a tile.
     */
    public static boolean onRoomStrip(double ux, double uz) {
        int gx = MapPainter.unitToGrid(ux);
        int gz = MapPainter.unitToGrid(uz);
        return gx >= 0 && gz >= 0 && (gx % 2 != 0 || gz % 2 != 0) && LiveMapFeature.groupIdAt(gx + gz * LiveMapFeature.GRID) >= 0;
    }

    public static int mapCellAt(double ux, double uz) {
        int gx = MapPainter.unitToGrid(ux);
        int gz = MapPainter.unitToGrid(uz);
        if (gx < 0 || gz < 0) {
            return -1;
        }
        int cell = gx + gz * LiveMapFeature.GRID;
        boolean tile = gx % 2 == 0 && gz % 2 == 0;
        int gid = LiveMapFeature.groupIdAt(cell);
        if (gid < 0) {
            // A drawn cell of a predicted room (tile or strip) with no scan under it acts as its scanned tile nearest
            // to it, the way a strip of a scanned room does.
            gid = predictedGroupId(gx, gz);
            if (gid < 0) {
                return cell;
            }
        } else if (tile) {
            return cell;
        }
        LiveMapFeature.RoomGroup group = LiveMapFeature.groupsView().get(gid);
        int best = group.mainIdx;
        double bestD = Double.MAX_VALUE;
        for (int t : group.tiles) {
            int tx = t % LiveMapFeature.GRID;
            int tz = t / LiveMapFeature.GRID;
            double cx = MapPainter.cellPos(tx) + MapPainter.cellSize(tx) / 2.0;
            double cz = MapPainter.cellPos(tz) + MapPainter.cellSize(tz) / 2.0;
            double d = (cx - ux) * (cx - ux) + (cz - uz) * (cz - uz);
            if (d < bestD) {
                bestD = d;
                best = t;
            }
        }
        return best;
    }

    /** The group of the scanned room a predicted room (Predictive Rooms, drawn on the map with no scan under it) belongs
     *  to, for a drawn cell of that prediction (a tile, or the strip between its tiles); -1 when the cell is not part of
     *  one or none of its tiles is scanned. The draw and the click read the same {@code certainTiles}. */
    private static int predictedGroupId(int gx, int gz) {
        if (!com.killer560.hub.livemap.predict.PredictiveRoomsConfig.getInstance().isEnabled()
                || !PredictedRoomsPainter.shown()) {
            return -1;
        }
        for (com.killer560.hub.livemap.predict.RoomPredictor.Prediction p
                : com.killer560.hub.livemap.predict.RoomPredictor.predictionsView()) {
            if (!certainCovers(p.certainTiles(), gx, gz)) {
                continue;
            }
            for (int t : p.certainTiles()) {
                int gid = LiveMapFeature.groupIdAt(t);
                if (gid >= 0) {
                    return gid;
                }
            }
        }
        return -1;
    }

    private static boolean contains(int[] tiles, int t) {
        for (int v : tiles) {
            if (v == t) {
                return true;
            }
        }
        return false;
    }

    /** Whether the tile, or the strip cell, is drawn from these tiles: a strip needs the tile on each side of it. */
    private static boolean certainCovers(int[] tiles, int gx, int gz) {
        for (int x = gx - gx % 2; x <= gx + gx % 2; x += 2) {
            for (int z = gz - gz % 2; z <= gz + gz % 2; z += 2) {
                if (x < 0 || z < 0 || !contains(tiles, x + z * LiveMapFeature.GRID)) {
                    return false;
                }
            }
        }
        return true;
    }

}
