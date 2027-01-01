package com.killer560.hub.autoroutes;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.InteractiveMapFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.EtherwarpPathfinder;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Auto Routes: per-room recorded routes that play back when you etherwarp onto their start node. CHEAT BUILD ONLY, default off.
 * Owns registration, tick wiring, world / room changes, edit mode and the interlocks (map open, map teleports, Blood Rush, auto puzzles).
 * A tick or render exception switches the feature off (saved) and says so in chat.
 */
public final class AutoRoutesFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Auto Routes", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);


    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");
    private static final String CHAT = "Auto Routes";
    /** DB editor: a block further than this (squared) from his eye, to the box, is refused - the measured block reach. */
    private static final double EDIT_MAX_DIST_SQ = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH * com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH;

    private static boolean editMode;
    /** The DUNGEON_BREAKER node {@code /ar edit db} right-clicks add blocks to (chosen when edit mode turns on). */
    private static RouteNode editBreakerNode;
    private static boolean hidden;
    /** Interlock 4: set by any map / Blood Rush teleport, cleared once the START node arms or the room changes. */
    private static boolean mapArrivalGuard;
    /** Set while a map / Blood Rush teleport is in flight, so the room change it causes doesn't clear the guard. */
    private static boolean arrivedByTeleport;
    /** Ticks after a teleport finishes before {@link #arrivedByTeleport} is dropped, to outlast LiveMap's room-identity lag. */
    private static final int TELEPORT_SETTLE_TICKS = 5;
    private static int teleportSettleTicks;
    /** Ticks a start node that does not open with a warp waits after the map's warp onto it (the interact delay). */
    private static int arrivalHoldTicks;
    private static boolean externalTeleport;
    /** The node the player is currently standing in (so a finished route doesn't instantly re-arm underfoot). */
    private static RouteNode latchedNode;
    /** The node whose ring he was last seen in, and the client tick he entered it - for the "armed N tick(s) after you entered its ring" log line. */
    private static RouteNode ringNode;
    private static int ringEnteredAt;
    private static String lastRoom;
    /** The room frame (rotation and clay origin) last written to the log. */
    private static RouteCoords.Frame lastLoggedFrame;
    private static Object lastLevel;
    /** {@link LiveMapFeature#resetGeneration} at the last tick: a change is a new run in the same world. */
    private static int lastMapGeneration = -1;
    private static boolean renderFailed;
    /** The last arming state logged by {@link #gate}, so each gate decision is logged once per change, not per tick. */
    private static String lastGate;

    private AutoRoutesFeature() {
    }

    public static void register() {
        // Emergency Cancel Key: stops a route and Mimic Killer on top of their own stop rules.
        com.killer560.hub.macrostop.MacroStop.register("Auto Routes", com.killer560.hub.macrostop.MacroStop.Kind.EMERGENCY, RouteExecutor::isRunning,
                why -> RouteExecutor.stop(RouteExecutor.STOPPED_BY_EMERGENCY));
        com.killer560.hub.macrostop.MacroStop.register("Mimic Killer", com.killer560.hub.macrostop.MacroStop.Kind.EMERGENCY, MimicKiller::isBusy,
                why -> MimicKiller.cancel(net.minecraft.client.Minecraft.getInstance(), "the Emergency Cancel Key"));
        // A boom's settle waits out the measured round trip (RouteExecutor.boomSettleTicks).
        com.killer560.hub.util.PingTracker.register();
        com.killer560.hub.util.PingTracker.addDemand(() -> AutoRoutesConfig.getInstance().isEnabled()
                || com.killer560.hub.autotrap.AutoTrap.isEnabled());
        // START, not END (docs/AP3.md): a node's held-item / use / break packets go out ahead of this tick's input and movement packets.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoRoutesFeature.tick", AutoRoutesFeature::tick));
        // Breaker Block Display "Waypoint" draws through walls; the pipelines must exist before the first frame.
        com.killer560.hub.util.WorldRenderUtils.initThroughWalls();
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(com.killer560.hub.util.FeatureGuard.afterFeatures(
                com.killer560.hub.util.FeatureBits.register("Auto Routes render", () -> AutoRoutesConfig.getInstance().isEnabledRaw()),
                context -> SAFE.draw(context, true, AutoRoutesFeature::onRenderFrame)));
        AwaitEvents.register();
        AutoRoutesProgressHud.register();
        LOGGER.debug("[AutoRoutes] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    public static void setEditMode(boolean on) {
        if (on && !AutoRoutesConfig.getInstance().isEnabled()) {
            chatBad("Auto Routes is off (cheat build + Skyblock only).");
            return;
        }
        if (on == editMode) {
            if (on) {
                pickEditBreakerNode();
            }
            LOGGER.info("[AutoRoutes] Edit mode already {}: breaker node {}", on ? "on" : "off", breakerIndex());
            return;
        }
        editMode = on;
        LOGGER.info("[AutoRoutes] Edit mode {}: running={} tick={}", on ? "ON" : "OFF", RouteExecutor.isRunning(),
                AwaitEvents.now());
        if (on) {
            if (RouteExecutor.isRunning()) {
                RouteExecutor.stop("edit mode");
            }
            pickEditBreakerNode();
            // Only the part AutoRoutesCommands can't say: WHICH breaker node the clicks will land on.
            chat(editBreakerNode == null
                    ? ModChat.bad("No dungeon breaker node in this room")
                    : ModChat.text("Editing breaker "),
                    editBreakerNode == null
                            ? ModChat.dim(" - add one with /ar add breaker")
                            : ModChat.value("#" + breakerIndex()));
        } else {
            editBreakerNode = null;
            // Picking breaks nothing, including the tick edit mode closes: every breaker node of this room counts as already fired for the
            // blocks it has now, so it fires again only once all were seen gone, or after he steps off every node and back on.
            Route route = currentRoute();
            if (route != null) {
                for (RouteNode n : route.nodes()) {
                    if (n.type == RouteNode.Type.DUNGEON_BREAKER && !n.breakerBlocks.isEmpty()) {
                        refired.add(n);
                    }
                }
            }
            LOGGER.info("[AutoRoutes] Edit mode closed: {} breaker node(s) marked already re-fired so picks do not break",
                    refired.size());
        }
    }

    public static boolean isEditMode() {
        return editMode;
    }

    /** Edit-mode right click on a block: adds it to the breaker node being edited, shift removes it. @return true when consumed (the real interaction is suppressed). */
    public static boolean onEditRightClick(BlockPos pos, boolean shift) {
        if (!editMode || pos == null || !AutoRoutesConfig.getInstance().isEnabled()) {
            return false;
        }
        RouteCoords.Frame frame = RouteCoords.Frame.current();
        if (frame == null) {
            LOGGER.info("[AutoRoutes] Edit click at {} swallowed: room not identified", pos.toShortString());
            return true;
        }
        if (editBreakerNode == null) {
            pickEditBreakerNode();
            if (editBreakerNode == null) {
                chatBad("No dungeon breaker node in this room - /ar add breaker first.");
                return true;
            }
        }
        BlockPos rel = RouteCoords.toRelativeBlock(frame, pos);
        // Measured from his EYE to the block's BOX at the Dungeon Breaker's range (a plain dig, 4.5 block reach), as the executor does.
        LocalPlayer me = Minecraft.getInstance().player;
        if (me != null && com.killer560.hub.util.BlockHits.boxDistanceSq(me.getEyePosition(), pos) > EDIT_MAX_DIST_SQ) {
            LOGGER.info("[AutoRoutes] Edit click at {} refused: out of reach (distSq={} > {})", pos.toShortString(),
                    String.format(java.util.Locale.ROOT, "%.2f",
                            com.killer560.hub.util.BlockHits.boxDistanceSq(me.getEyePosition(), pos)),
                    String.format(java.util.Locale.ROOT, "%.2f", EDIT_MAX_DIST_SQ));
            chatBad("Block is out of your reach (" + com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH
                    + " blocks).");
            return true;
        }
        // Said, not refused: playback breaks from wherever the route has him when the node fires.
        Vec3 nodeReal = RouteCoords.toReal(frame, editBreakerNode.relativePos());
        boolean farFromNode = !shift && com.killer560.hub.util.BlockHits.boxDistanceSq(
                new Vec3(nodeReal.x, nodeReal.y + 1.62, nodeReal.z), pos) > EDIT_MAX_DIST_SQ;
        Route editRoute = RouteStore.getInstance().forRoom(frame.roomName());
        if (shift) {
            if (editBreakerNode.breakerBlocks.contains(rel)) {
                RouteHistory.edited(editRoute, editBreakerNode);
            }
            boolean removedBlock = editBreakerNode.breakerBlocks.remove(rel);
            LOGGER.info("[AutoRoutes] Edit shift-click at {} (rel {}) on breaker #{}: {}", pos.toShortString(),
                    rel.toShortString(), breakerIndex(), removedBlock ? "removed" : "not in the node, nothing removed");
            if (removedBlock) {
                RouteStore.getInstance().save();
                chat(ModChat.text("Removed "), ModChat.value(pos.toShortString()),
                        ModChat.dim(" from breaker #" + breakerIndex()));
            }
            return true;
        }
        if (editBreakerNode.breakerBlocks.contains(rel)) {
            LOGGER.info("[AutoRoutes] Edit click at {} (rel {}): already in breaker #{}", pos.toShortString(),
                    rel.toShortString(), breakerIndex());
            return true;
        }
        if (editBreakerNode.breakerBlocks.size() >= RouteStore.MAX_BREAKER_BLOCKS) {
            LOGGER.info("[AutoRoutes] Edit click at {} refused: breaker #{} full ({} blocks)", pos.toShortString(),
                    breakerIndex(), RouteStore.MAX_BREAKER_BLOCKS);
            chatBad("Breaker #" + breakerIndex() + " already has " + RouteStore.MAX_BREAKER_BLOCKS + " blocks.");
            return true;
        }
        RouteHistory.edited(editRoute, editBreakerNode);
        editBreakerNode.breakerBlocks.add(rel);
        LOGGER.info("[AutoRoutes] Edit click at {} (rel {}): added to breaker #{} ({} blocks, farFromNode={})",
                pos.toShortString(), rel.toShortString(), breakerIndex(), editBreakerNode.breakerBlocks.size(), farFromNode);
        RouteStore.getInstance().save();
        chat(ModChat.text("Added "), ModChat.value(pos.toShortString()),
                ModChat.dim(" to breaker #" + breakerIndex() + " (" + editBreakerNode.breakerBlocks.size() + ")"
                        + (farFromNode ? " - further than " + com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH
                        + " from the node's spot, so it breaks only if the route has you closer" : "")));
        return true;
    }

    /** The nodes of the route for the room you are in (the live list), or an empty list. */
    public static List<RouteNode> currentRouteNodes() {
        Route route = currentRoute();
        return route == null ? Collections.emptyList() : route.nodes();
    }

    /** Deletes node {@code index} (0-BASED; shown as {@code index + 1}) of the current room's route, remembered for {@code /ar undo}. @return true when something was deleted. */
    public static boolean deleteNode(int index) {
        return deleteNode(index, true);
    }

    private static boolean deleteNode(int index, boolean remember) {
        Route route = editTarget();
        if (route == null || index < 0 || index >= route.nodes().size()) {
            chatBad("No node #" + (index + 1) + " in this room.");
            return false;
        }
        RouteNode removed = route.nodes().remove(index);
        LOGGER.info("[AutoRoutes] Deleted node #{} ({}) from {}: {} node(s) left, undoable={}, routeWasRunning={}",
                index + 1, removed.type, route.roomName(), route.nodes().size(), remember, RouteExecutor.isRunning());
        if (remember) {
            RouteHistory.removed(route, removed, index);
        }
        if (removed == editBreakerNode) {
            editBreakerNode = null;
        }
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("route edited");
        }
        RouteStore.getInstance().save();
        suppressAutoArm();
        RoutePathPlanner.refreshStale(route, editableFrame());
        return true;
    }

    /** Said instead of changing a trap room's built-in path. */
    static final String TRAP_LOCKED = "Auto Trap's built-in path plays here - it cannot be changed.";

    /** Auto Trap's built-in path is what plays in {@code room}: nothing of it can be edited or recorded over. */
    static boolean trapLocked(String room) {
        return com.killer560.hub.autotrap.AutoTrap.routeFor(room) != null;
    }

    /** The route a delete, undo, node edit or breaker pick changes: what is shown, null (after saying why) on a built-in trap path. */
    private static Route editTarget() {
        RouteCoords.Frame f = RouteCoords.Frame.current();
        if (!RouteRecorder.isRecording() && f != null && trapLocked(f.roomName())) {
            chatBad(TRAP_LOCKED);
            return null;
        }
        return currentRoute();
    }

    /** {@code /ar delete} with no number: nearest node within this many blocks... */
    private static final double NEAREST_MAX = 3.0;
    /** ...and every other node at least this much further away (AP3's two constants). */
    private static final double NEAREST_MARGIN = 1.0;

    /**
     * {@code /ar delete} / {@code /ar remove} with no number (AP3's {@code deleteNearestNode}): the node you stand clearly nearest
     * (within {@value #NEAREST_MAX} blocks, others {@value #NEAREST_MARGIN} further), else it says why and deletes nothing.
     * @return the 0-based index to delete, or -1 after saying why not
     */
    public static int nearestNodeIndex() {
        Route route = currentRoute();
        RouteCoords.Frame frame = RouteRecorder.isRecording() ? RouteRecorder.recordingFrame() : RouteCoords.Frame.current();
        Minecraft client = Minecraft.getInstance();
        if (route == null || route.nodes().isEmpty() || frame == null || client.player == null) {
            chatBad("No nodes in " + AutoRoutesCommands.roomName() + ".");
            return -1;
        }
        Vec3 pos = client.player.position();
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        List<RouteNode> nodes = route.nodes();
        for (int i = 0; i < nodes.size(); i++) {
            double d = RouteCoords.toReal(frame, nodes.get(i).relativePos()).distanceTo(pos);
            if (d < bestDist) {
                second = bestDist;
                bestDist = d;
                best = i;
            } else if (d < second) {
                second = d;
            }
        }
        if (best < 0 || bestDist > NEAREST_MAX) {
            chatBad(String.format(java.util.Locale.US, "No node within %.0f blocks - stand next to one or give its number.", NEAREST_MAX));
            return -1;
        }
        if (second < bestDist + NEAREST_MARGIN) {
            chatBad(String.format(java.util.Locale.US, "Two nodes are about as close (#%d and one %.1f blocks off) - give the number.",
                    best + 1, second));
            return -1;
        }
        return best;
    }

    /**
     * {@code /ar undo}: reverts the most recent add, remove, breaker edit or clear ({@link RouteHistory}). With nothing left it
     * deletes the last node of the room you stand in (not itself undoable).
     */
    public static boolean undo() {
        RouteHistory.Undone done = RouteHistory.undo();
        if (done == null) {
            Route route = editTarget();
            List<RouteNode> nodes = route == null ? Collections.emptyList() : route.nodes();
            if (nodes.isEmpty()) {
                chatBad("Nothing to undo in " + AutoRoutesCommands.roomName() + ".");
                return false;
            }
            int last = nodes.size() - 1;
            RouteNode node = nodes.get(last);
            if (!deleteNode(last, false)) {
                return false;
            }
            // Not an undo step of its own (or the next undo would just put it back), but /ar redo restores it.
            RouteHistory.fallbackDeleted(route, node, last);
            chat(ModChat.text("Deleted "), ModChat.value("#" + (last + 1) + " " + node.type.label()),
                    ModChat.dim(" from " + AutoRoutesCommands.roomName()));
            return true;
        }
        afterHistoryStep(done);
        return true;
    }

    /** {@code /ar redo}: re-applies the most recent undone change; anything new since the undo has emptied the redo history. */
    public static boolean redo() {
        RouteHistory.Undone done = RouteHistory.redo();
        if (done == null) {
            // Nothing undone to redo: bring back the newest /ar delete, /ar remove or /ar clear instead.
            done = RouteHistory.restoreNewestRemoval();
        }
        if (done == null) {
            chatBad("Nothing to redo.");
            return false;
        }
        afterHistoryStep(done);
        return true;
    }

    /** Shared tail of undo and redo: stop a running route, re-point breaker edit mode, save, and say what happened. */
    private static void afterHistoryStep(RouteHistory.Undone done) {
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("route edited");
        }
        Route here = currentRoute();
        if (editBreakerNode != null && (here == null || here.indexOf(editBreakerNode) < 0
                || editBreakerNode.type != RouteNode.Type.DUNGEON_BREAKER)) {
            editBreakerNode = null;
        }
        if (editMode && editBreakerNode == null) {
            pickEditBreakerNode();
        }
        RouteStore.getInstance().save();
        suppressAutoArm();
        RoutePathPlanner.refreshStale(currentRoute(), editableFrame());
        if (done.node() == null) {
            int n = done.route().nodes().size();
            chat(ModChat.text(done.verb() + " "), ModChat.value(done.route().roomName()),
                    ModChat.dim(" (" + n + " node" + (n == 1 ? "" : "s") + ")"));
        } else {
            chat(ModChat.text(done.verb() + " "), ModChat.value("#" + done.number() + " " + done.node().type.label()),
                    ModChat.dim(" in " + done.route().roomName()));
        }
    }


    /** The live route the node editor works on (the recording, else the saved route of the room you stand in). */
    static Route editableRoute() {
        return currentRoute();
    }

    /** The route the node editor opens on. */
    static Route editRouteForEditor() {
        return editTarget();
    }

    /** The frame that route's room-relative coordinates resolve through, or null when the room is unknown. */
    static RouteCoords.Frame editableFrame() {
        return RouteRecorder.isRecording() ? RouteRecorder.recordingFrame() : RouteCoords.Frame.current();
    }

    /**
     * The node editor's Save ({@link AutoRoutesEditScreen}): copies every field of {@code edited} onto the live {@code node}
     * through {@link RouteHistory#changed}, so undo reverts the whole edit. Setting the start flag moves it off the old start node.
     * An edit that changed nothing records nothing. @return false (after saying why) when the node is no longer in the route
     */
    static boolean applyNodeEdit(Route route, RouteNode node, RouteNode edited) {
        if (route == null || route.indexOf(node) < 0 || (route != currentRoute())) {
            LOGGER.info("[AutoRoutes] Node edit refused: route null={} nodeInRoute={} sameAsCurrent={}", route == null,
                    route != null && route.indexOf(node) >= 0, route == currentRoute());
            chatBad("That node is gone - the route changed or you left the room. Nothing was saved.");
            return false;
        }
        if (node.sameData(edited)) {
            LOGGER.info("[AutoRoutes] Node edit #{} saved nothing: no field changed", route.indexOf(node) + 1);
            return true;
        }
        LOGGER.info("[AutoRoutes] Node edit #{} in {}: {} -> {}", route.indexOf(node) + 1, route.roomName(),
                node.type, edited.type);
        RouteNode before = node.copy();
        RouteNode previousStart = null;
        if (edited.start) {
            for (RouteNode n : route.nodes()) {
                if (n != node && n.start) {
                    n.start = false;
                    previousStart = n;
                }
            }
        }
        node.copyFrom(edited);
        RouteHistory.changed(route, node, before, previousStart);
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("route edited");
        }
        if (editBreakerNode == node && node.type != RouteNode.Type.DUNGEON_BREAKER) {
            editBreakerNode = null;
            if (editMode) {
                pickEditBreakerNode();
            }
        }
        RouteStore.getInstance().save();
        suppressAutoArm();
        RoutePathPlanner.refreshStale(route, editableFrame());
        chat(ModChat.text("Saved "), ModChat.value("#" + (route.indexOf(node) + 1) + " " + node.describe()),
                previousStart == null ? ModChat.dim(" in " + route.roomName())
                        : ModChat.dim(" - start moved off #" + (route.indexOf(previousStart) + 1)));
        return true;
    }

    /**
     * Breaker edit mode aimed at {@code node} (the editor's "Pick Blocks", and the end of a Go-to): right-clicks land on this node
     * when it is a breaker, else on the nearest. {@code node} is latched, so it does not fire under him when edit mode ends.
     */
    static void enterEditModeAt(RouteNode node) {
        if (!AutoRoutesConfig.getInstance().isEnabled()) {
            chatBad("Auto Routes is off (cheat build + Skyblock only).");
            return;
        }
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("edit mode");
        }
        editMode = true;
        if (node != null && node.type == RouteNode.Type.DUNGEON_BREAKER) {
            editBreakerNode = node;
        } else {
            pickEditBreakerNode();
        }
        latchedNode = node;
        Route route = currentRoute();
        int number = route == null || node == null ? -1 : route.indexOf(node) + 1;
        chat(ModChat.text("Edit mode "), ModChat.good("ON"),
                ModChat.text(number > 0 ? " at #" + number + " " + node.type.label() : ""),
                editBreakerNode == null ? ModChat.dim(" - no breaker node in this room to right-click blocks into.")
                        : ModChat.dim(" - hold your Dungeon Breaker: right-click adds blocks to breaker #" + breakerIndex()
                        + ", shift-right-click removes. Other items click normally. /ar edit db to finish."));
    }

    /** The node a Go-to is traveling to, until it lands or the path fails. */
    private static RouteNode gotoNode;
    private static Route gotoRoute;

    /**
     * The editor's "Go To": warps with the Interactive Map's own {@link ClearExecutor#etherPath} to the block under the node
     * (or the nearest etherwarpable one); on arrival {@link #onGotoArrived} turns edit mode on and latches the node. A search
     * that finds nothing is reported by the tick once {@code ClearExecutor} goes idle. @return true when the warp was started (or he was already there)
     */
    static boolean goToNode(Route route, RouteNode node) {
        RouteCoords.Frame frame = editableFrame();
        Minecraft client = Minecraft.getInstance();
        if (route == null || node == null || route.indexOf(node) < 0 || frame == null || client.player == null) {
            LOGGER.info("[AutoRoutes] Go To refused: route null={} node null={} frame null={} - node gone or room unknown",
                    route == null, node == null, frame == null);
            chatBad("That node is gone - the route changed or you left the room.");
            return false;
        }
        int number = route.indexOf(node) + 1;
        if (RouteRecorder.isRecording()) {
            LOGGER.info("[AutoRoutes] Go To #{} refused: recording", number);
            chatBad("Stop recording first (/ar stop record) - a warp would be recorded into the route.");
            return false;
        }
        if (Activities.isRunning("mapwarps")) {
            LOGGER.info("[AutoRoutes] Go To #{} refused: map warp busy", number);
            chatBad("An Interactive Map warp is already running - let it finish, then press Go To again.");
            return false;
        }
        Vec3 real = RouteCoords.toReal(frame, node.relativePos());
        BlockPos below = BlockPos.containing(real.x, real.y - 0.5, real.z);
        BlockPos goal = nodeGoal(frame, node);
        if (goal == null) {
            LOGGER.info("[AutoRoutes] Go To #{} refused: no etherwarpable block at or near {}", number, below.toShortString());
            chatBad("No etherwarpable block at or near node #" + number + " - no path to it.");
            return false;
        }
        LOGGER.info("[AutoRoutes] Go To #{} ({}) in {}: goal {} (node block {}), stopping running route={} tick={}", number,
                node.type, route.roomName(), goal.toShortString(), below.toShortString(), RouteExecutor.isRunning(),
                AwaitEvents.now());
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("Go To node");
        }
        RouteExecutor.clearStoppedByUser();
        RouteExecutor.clearJustFinished();
        // Edit mode swallows block right-clicks; off for the trip, and the arrival turns it back on.
        if (editMode) {
            editMode = false;
            editBreakerNode = null;
            AutoRoutesEditInput.reset();
        }
        gotoNode = node;
        gotoRoute = route;
        mapArrivalGuard = true;
        externalTeleport = true;
        ClearExecutor.setExternalOwner(true);
        chat(ModChat.text("Warping to "), ModChat.value("#" + number + " " + node.type.label()),
                ModChat.dim(" at " + goal.toShortString()));
        // EXACT: a node arms within its ring, so the floor graph's "near" landing (up to five blocks off) can never arm it (see warpToStartNode).
        ClearExecutor.etherPathExact(goal, () -> {
            ClearExecutor.setExternalOwner(false);
            externalTeleport = false;
            onGotoArrived();
        });
        return true;
    }

    private static void onGotoArrived() {
        RouteNode node = gotoNode;
        Route route = gotoRoute;
        gotoNode = null;
        gotoRoute = null;
        if (node == null) {
            LOGGER.info("[AutoRoutes] Go To arrival with no target node pending - ignored");
            return;
        }
        if (route == null || route.indexOf(node) < 0 || route != currentRoute()) {
            LOGGER.info("[AutoRoutes] Go To arrived but node is no longer in this room's route - edit mode left off");
            chatBad("Arrived, but that node is no longer in this room's route - edit mode left off.");
            return;
        }
        Minecraft client = Minecraft.getInstance();
        RouteCoords.Frame frame = editableFrame();
        if (client.player != null && frame != null) {
            double off = RouteCoords.toReal(frame, node.relativePos()).distanceTo(client.player.position());
            LOGGER.info("[AutoRoutes] Go To arrived at #{}: {} blocks off the node, tick={}", route.indexOf(node) + 1,
                    String.format(java.util.Locale.ROOT, "%.2f", off), AwaitEvents.now());
            if (off > 1.5) {
                chat(ModChat.dim(String.format(java.util.Locale.US,
                        "Landed %.1f blocks from #%d (nearest etherwarpable block to it).", off, route.indexOf(node) + 1)));
            }
        }
        enterEditModeAt(node);
    }

    /** A Go-to whose warp ended without the arrival callback: the planner found no path (or it was canceled). */
    private static void reportGotoFailed() {
        RouteNode node = gotoNode;
        Route route = gotoRoute;
        gotoNode = null;
        gotoRoute = null;
        if (node == null) {
            return;
        }
        int number = route == null ? -1 : route.indexOf(node) + 1;
        LOGGER.info("[AutoRoutes] Go To #{} ended without arrival: lastPathFailed={} tick={}", number,
                ClearExecutor.lastPathFailed(), AwaitEvents.now());
        chatBad((ClearExecutor.lastPathFailed() ? "No etherwarp path to node " : "Go To canceled before reaching node ")
                + (number > 0 ? "#" + number : "") + (ClearExecutor.lastPathFailed() && ClearExecutor.lastFailReason() != null
                ? " (" + ClearExecutor.lastFailReason() + ")" : "") + " - edit mode not turned on.");
    }

    /** After an edit he may stand in a node that is new, renumbered or back again: like AP3's {@code suppressAutoArm}, it counts as already stood in. */
    private static boolean suppressArm;

    private static void suppressAutoArm() {
        LOGGER.info("[AutoRoutes] Route edited: node underfoot will be latched on the next arm check, map-arrival start-only"
                + " hold dropped (was {})", mapArrivalGuard);
        suppressArm = true;
        // An edit means he is building this room's route where he stands, so a map arrival's "start node only" is over.
        mapArrivalGuard = false;
    }

    /** Removes the whole route (nodes + recording) for the room you are in. @return true when one existed. */
    public static boolean clearCurrentRoute() {
        RouteCoords.Frame frame = RouteCoords.Frame.current();
        if (frame == null) {
            chatBad("Room not identified yet.");
            return false;
        }
        if (RouteRecorder.isRecording()) {
            RouteRecorder.discard();
        // A stop the player made must not outlive the run it happened in.
        RouteExecutor.clearStoppedByUser();
        }
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("route cleared");
        }
        editBreakerNode = null;
        Route saved = RouteStore.getInstance().ownRoute(frame.roomName());
        boolean removed = RouteStore.getInstance().remove(frame.roomName());
        if (removed) {
            RouteHistory.cleared(saved); // /ar undo puts the whole route back
        }
        LOGGER.info("[AutoRoutes] Clear route for {}: removed={} ({} node(s))", frame.roomName(), removed,
                saved == null ? 0 : saved.nodes().size());
        suppressAutoArm();
        RouteStore.getInstance().save();
        if (!removed) {
            chatBad(frame.roomName() + " has no route.");
        }
        return removed;
    }

    /**
     * Interlock 2 - the Interactive Map was clicked on the room he is already in: etherwarp to that room's START node
     * ({@code ClearExecutor.etherPath}) instead of the map's generic room spot. @return true when consumed (the caller skips its own pathing).
     */
    public static boolean onMapRoomClicked(DungeonLayout layout, int room) {
        // A trap's one way in is Auto Trap's warp onto its start node: the map's own spot is outside the door.
        if (layout != null && room >= 0 && room != layout.currentRoom() && trapPlays(layout.name(room))) {
            return warpToStartNode(layout, room);
        }
        if (layout == null || room < 0 || room != layout.currentRoom()) {
            LOGGER.info("[AutoRoutes] Map click on room {}: not the room you are in (current {}) - map handles it", room,
                    layout == null ? -1 : layout.currentRoom());
            return false;
        }
        return warpToStartNode(layout, room);
    }

    /**
     * The same START-node warp as {@link #onMapRoomClicked}, for ANY identified room on the map ({@link DungeonLayout} carries each
     * room's corner and rotation). The {@code "Unknown"} placeholder name is refused: every unidentified room shares it.
     * @return true when the warp was started; false when this room has no recorded route (the caller falls back).
     */
    /** The room's route and its frame, or null (no identified room, no rotation, no route with a start node). */
    public record RoomRoute(RouteCoords.Frame frame, Route route, RouteNode start) {
        /** The block {@link #warpToStartNode} warps onto: under the start node, or the nearest etherwarpable to it. */
        public BlockPos goal() {
            BlockPos goal = nodeGoal(frame, start);
            markIfOpensItself(route, start, goal);
            return goal;
        }

        /** Where a run of the route leaves him ({@link RouteExecutor#predictedEnd}). */
        public Vec3 predictedEnd() {
            return RouteExecutor.predictedEnd(route, frame);
        }
    }

    /** {@link RoomRoute} of a map room. Client thread. */
    public static RoomRoute roomRoute(DungeonLayout layout, int room) {
        if (layout == null || room < 0) {
            return null;
        }
        String name = layout.name(room);
        int[] clayRotation = layout.clayRotation(room);
        if (name == null || name.isBlank() || "Unknown".equals(name) || clayRotation == null) {
            return null;
        }
        RouteCoords.Frame frame = new RouteCoords.Frame(name, clayRotation[0], clayRotation[1], clayRotation[2]);
        Route route = RouteStore.getInstance().forRoom(frame.roomName());
        RouteNode start = route == null ? null : route.startNode();
        return start == null ? null : new RoomRoute(frame, route, start);
    }

    private static RoomRoute startTrip;

    /** The room route whose start node a map warp is on its way to, or null. */
    static RoomRoute warpingToStart() {
        return externalTeleport ? startTrip : null;
    }

    /** How far (flat) from a trap route's start node he may stand inside the room for the route to walk onto it. */
    private static final double TRAP_START_WALK_REACH = 12.0;

    /** He stands in TRAP room {@code room}, off its route's start node, route not running: it walks onto the start node and fires it ({@link RouteExecutor#startByWalk}). @return true when it started */
    public static boolean walkOntoTrapStart(DungeonLayout layout, int room) {
        LocalPlayer player = Minecraft.getInstance().player;
        RoomRoute rr = roomRoute(layout, room);
        if (player == null || rr == null || RouteExecutor.isRunning() || !roomPlays(rr.frame().roomName())
                || !com.killer560.hub.autotrap.AutoTrap.isTrapRoom(rr.frame().roomName()) || !player.onGround()) {
            return false;
        }
        Vec3 at = RouteCoords.toReal(rr.frame(), rr.start().relativePos());
        double flat = Math.hypot(at.x - player.getX(), at.z - player.getZ());
        if (flat > TRAP_START_WALK_REACH || Math.abs(at.y - player.getY()) > 1.5) {
            return false;
        }
        RouteExecutor.clearStoppedByUser();
        LOGGER.info("[AutoRoutes] {}: {} off its start node #{} inside the trap room - walking onto it (no warp works here)",
                rr.frame().roomName(), String.format(java.util.Locale.US, "%.2f", flat), rr.route().indexOf(rr.start()) + 1);
        return RouteExecutor.startByWalk(rr.route(), rr.frame(), rr.start());
    }

    /** He stands in TRAP room {@code room} with nothing left to do in it: walks out by its door, as a trap route's last pair does. @return true when the walk started */
    public static boolean walkOutOfTrap(DungeonLayout layout, int room) {
        LocalPlayer player = Minecraft.getInstance().player;
        int[] clayRotation = layout.clayRotation(room);
        String name = layout.name(room);
        if (player == null || clayRotation == null || RouteExecutor.isRunning()
                || !com.killer560.hub.autotrap.AutoTrap.plays(name)) {
            return false;
        }
        RouteCoords.Frame frame = new RouteCoords.Frame(name, clayRotation[0], clayRotation[1], clayRotation[2]);
        Vec3 at = RouteCoords.toRelative(frame, player.position());
        Route out = new Route(name);
        out.nodes().add(new RouteNode(RouteNode.Type.PATH, at.x, at.y, at.z, 0, 0, 0));
        out.nodes().add(new RouteNode(RouteNode.Type.PATH, RouteExecutor.TRAP_DOOR.x, RouteExecutor.TRAP_DOOR.y,
                RouteExecutor.TRAP_DOOR.z, 0, 0, 0));
        out.nodes().get(0).start = true;
        RouteExecutor.clearStoppedByUser();
        LOGGER.info("[AutoRoutes] {}: walking out by its door from ({}, {}, {})", name, String.format(java.util.Locale.US, "%.2f", at.x),
                String.format(java.util.Locale.US, "%.2f", at.y), String.format(java.util.Locale.US, "%.2f", at.z));
        return RouteExecutor.start(out, frame, out.nodes().get(0));
    }

    public static boolean warpToStartNode(DungeonLayout layout, int room) {
        // Asking to be taken to the start node is as deliberate as /ar start: an earlier stop must not make the route refuse to arm.
        RouteExecutor.clearStoppedByUser();
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        if (layout == null || room < 0 || !roomPlays(layout.name(room))) {
            LOGGER.info("[AutoRoutes] Start-node warp to room {} not taken: enabled={} autoTrap={} layout null={}", room,
                    cfg.isEnabled(), com.killer560.hub.autotrap.AutoTrap.isEnabled(), layout == null);
            return false;
        }
        String name = layout.name(room);
        int[] clayRotation = layout.clayRotation(room);
        if (name == null || name.isBlank() || "Unknown".equals(name) || clayRotation == null) {
            LOGGER.info("[AutoRoutes] Start-node warp to room {} not taken: room \"{}\" not identified or no rotation"
                    + " (rotation known={})", room, name, clayRotation != null);
            return false;
        }
        RouteCoords.Frame frame = new RouteCoords.Frame(name, clayRotation[0], clayRotation[1], clayRotation[2]);
        Route route = RouteStore.getInstance().forRoom(frame.roomName());
        RouteNode start = route == null ? null : route.startNode();
        if (start == null) {
            LOGGER.info("[AutoRoutes] Start-node warp to {} not taken: {} - map falls back to its own spot",
                    frame.roomName(), route == null ? "no route saved" : "route has no start node");
            return false;
        }
        Vec3 real = RouteCoords.toReal(frame, start.relativePos());
        BlockPos below = BlockPos.containing(real.x, real.y - 0.5, real.z);
        BlockPos goal = nodeGoal(frame, start);
        if (goal == null) {
            LOGGER.info("[AutoRoutes] Start-node warp to {} refused: nothing etherwarpable at or near {}",
                    frame.roomName(), below.toShortString());
            chatBad("No etherwarpable block under the start node.");
            return false;
        }
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("Interactive Map");
        }
        mapArrivalGuard = true;
        externalTeleport = true;
        startTrip = new RoomRoute(frame, route, start);
        ClearExecutor.setExternalOwner(true);
        // EXACT: the start node arms only inside its ring, so a near landing is worth nothing. The trip ends on the tick the server confirms
        // its last landing (ClearExecutor.etherPathArrive). A start stack that opens with a warp or plain movement goes that tick; one opening
        // with a block or item action (breaker, boom, use) keeps the interact delay a route keeps after a landing (LESSONS-AUTOMATION, chain timing).
        RouteNode first = route.stackOf(start).get(0);
        markIfOpensItself(route, start, goal);
        // A turn, a walk, a jump or an unsneak sends nothing the server has to have the landing for first either.
        boolean warpFirst = switch (first.type) {
            case ETHERWARP, PATH, ROTATE, WALK, JUMP, UNSNEAK -> true;
            default -> false;
        };
        LOGGER.info("[AutoRoutes] Start-node warp to {} (rotation {}, clay {},{}): start #{} ({}), goal {} (node block {}),"
                        + " first action {} so hold after landing={} tick={}", frame.roomName(), frame.rotation(),
                frame.clayX(), frame.clayZ(), route.indexOf(start) + 1, start.type, goal.toShortString(),
                below.toShortString(), first.type, warpFirst || !cfg.isLegitMode() ? "none" : "interact delay (legit)",
                AwaitEvents.now());
        ClearExecutor.etherPathArrive(goal, () -> {
            ClearExecutor.setExternalOwner(false);
            externalTeleport = false;
            startTrip = null;
            latchedNode = null; // landing ON the start node must arm it
            // Obvious mode holds nothing: a breaker or boom start node re-sends what the server did not take. Legit mode keeps the delay.
            arrivalHoldTicks = warpFirst || !AutoRoutesConfig.getInstance().isLegitMode() ? 0
                    : AutoRoutesConfig.getInstance().getInteractDelayTicks();
            LOGGER.info("[AutoRoutes] Start-node warp landed: latch cleared, arrival hold {} tick(s), tick={}",
                    arrivalHoldTicks, AwaitEvents.now());
        });
        note(ModChat.text("Warping to the start node of "), ModChat.value(frame.roomName()));
        return true;
    }

    /** He stands in the ring of the start node of the room he is in, where it arms (Auto Secret's arrival check). */
    public static boolean inStartNodeRing() {
        LocalPlayer p = Minecraft.getInstance().player;
        RouteCoords.Frame frame = p == null ? null : RouteCoords.Frame.current();
        Route route = frame == null ? null : RouteStore.getInstance().forRoom(frame.roomName());
        RouteNode start = route == null ? null : route.startNode();
        return start != null && start.containsIn(frame, AutoRoutesConfig.getInstance().getHeight(), p.getBoundingBox());
    }

    /** The feet block of the start node of room {@code room} (as {@link #warpToStartNode} aims at it); null when there is none. */
    public static BlockPos startNodeFeet(DungeonLayout layout, int room) {
        String name = layout == null || room < 0 ? null : layout.name(room);
        int[] cr = name == null ? null : layout.clayRotation(room);
        Route route = cr == null ? null : RouteStore.getInstance().forRoom(name);
        RouteNode start = route == null ? null : route.startNode();
        if (start == null) {
            return null;
        }
        Vec3 real = RouteCoords.toReal(new RouteCoords.Frame(name, cr[0], cr[1], cr[2]), start.relativePos());
        return BlockPos.containing(real.x, real.y + 0.01, real.z);
    }

    /** The block a warp onto {@code node} aims at: the one under it, or the nearest etherwarpable one; null if none. */
    /** A start stack that opens with a dig, boom or use leaves a pocket by itself: its goal is not refused for having no way out. */
    private static void markIfOpensItself(Route route, RouteNode start, BlockPos goal) {
        if (goal != null && switch (route.stackOf(start).get(0).type) {
            case DUNGEON_BREAKER, BOOM, USE_ITEM -> true;
            default -> false;
        }) {
            EtherwarpPathfinder.markOpensItself(goal);
        }
    }

    private static BlockPos nodeGoal(RouteCoords.Frame frame, RouteNode node) {
        return RoutePathPlanner.goalFor(RoutePathPlanner.blockUnder(frame, node));
    }

    /**
     * Auto Secret / Dungeon Autopilot: a path-less route stands between nodes because its next node needs a walk. The map warps him
     * onto that node, as Go To does, and the route goes on from it on landing. @return true when the warp was started
     */
    public static boolean warpOntoWalkNode() {
        RouteExecutor.WalkGap gap = RouteExecutor.walkGap();
        BlockPos goal = gap == null ? null : nodeGoal(gap.frame(), gap.node());
        if (goal == null) {
            return false;
        }
        RouteExecutor.carryOnNextStart();
        RouteExecutor.stop("Auto Secret: warping onto the next node");
        RouteExecutor.clearStoppedByUser();
        RouteExecutor.clearJustFinished();
        goBackRedo = null;
        goBackEntry = null;
        LOGGER.info("[AutoRoutes] walk gap in {}: warping onto #{} ({}) at {}", gap.route().roomName(),
                gap.route().indexOf(gap.node()) + 1, gap.node().type, goal.toShortString());
        mapArrivalGuard = true;
        externalTeleport = true;
        ClearExecutor.setExternalOwner(true);
        walkGapWarp(gap, goal, 0);
        return true;
    }

    /** A go-back for missed secrets: warps onto the one of {@code redo} (the route's missed nodes) nearest to him; the run there runs only {@code redo} ({@link RouteExecutor#carryAllBut}). False when none can be warped onto. */
    public static boolean warpOntoMissed(DungeonLayout layout, int room, List<RouteNode> redo) {
        RoomRoute rr = roomRoute(layout, room);
        LocalPlayer p = Minecraft.getInstance().player;
        if (rr == null || p == null || redo.isEmpty()) {
            return false;
        }
        RouteNode best = null;
        BlockPos goal = null;
        double bestD = Double.MAX_VALUE;
        for (RouteNode n : redo) {
            BlockPos g = nodeGoal(rr.frame(), n);
            double d = g == null ? Double.MAX_VALUE : p.position().distanceToSqr(Vec3.atCenterOf(g));
            if (d < bestD) {
                best = n;
                goal = g;
                bestD = d;
            }
        }
        if (best == null) {
            return false;
        }
        RouteExecutor.clearStoppedByUser();
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("Auto Secret: going back for a missed secret");
        }
        goBackRedo = new ArrayList<>(redo);
        goBackSteps = 0;
        goBackWarp(new RouteExecutor.WalkGap(rr.route(), rr.frame(), best), goal);
        return true;
    }

    private static void goBackWarp(RouteExecutor.WalkGap gap, BlockPos goal) {
        goBackEntry = gap;
        RouteExecutor.carryAllBut(gap.route(), goBackRedo);
        LOGGER.info("[AutoRoutes] go-back in {}: warping onto #{} ({}) at {} - {} node(s) to run again", gap.frame().roomName(),
                gap.route().indexOf(gap.node()) + 1, gap.node().type, goal.toShortString(), goBackRedo.size());
        mapArrivalGuard = true;
        externalTeleport = true;
        ClearExecutor.setExternalOwner(true);
        walkGapWarp(gap, goal, 0);
    }

    /**
     * No warp leads to the node a go-back went for ({@link ClearExecutor#shutGoal}): it starts at another of its nodes that the search did
     * reach, else at the nearest stack before it that it reached (a dig closes again behind him). False when there is none.
     */
    public static boolean goBackByAnotherWay() {
        RouteExecutor.WalkGap gap = goBackEntry;
        if (gap == null || goBackRedo == null) {
            return false;
        }
        for (RouteNode n : goBackRedo) {
            BlockPos g = n.sameTile(gap.node()) ? null : nodeGoal(gap.frame(), n);
            if (g != null && ClearExecutor.failReached(g)) {
                goBackWarp(new RouteExecutor.WalkGap(gap.route(), gap.frame(), n), g);
                return true;
            }
        }
        for (RouteNode lead = leadIn(gap); lead != null; lead = leadIn(gap)) {
            gap = new RouteExecutor.WalkGap(gap.route(), gap.frame(), lead);
            BlockPos g = nodeGoal(gap.frame(), lead);
            if (g != null && ClearExecutor.failReached(g)) {
                markIfOpensItself(gap.route(), lead, g);
                goBackWarp(gap, g);
                return true;
            }
        }
        return false;
    }

    /**
     * One warp of {@link #warpOntoWalkNode}. A long flat warp can land a block short of the node (then it never fires), so a landing
     * within {@link #WALK_GAP_RETRY_BLOCKS} of the goal warps again, twice at most; a farther one is where the plan itself ended.
     */
    private static final int WALK_GAP_RETRY_BLOCKS = 2;
    /** The nodes a go-back still runs, widened by {@link #leadIn}; null on a walk-gap warp. */
    private static List<RouteNode> goBackRedo;
    /** The node it warps onto first. */
    private static RouteExecutor.WalkGap goBackEntry;
    private static int goBackSteps;
    private static final int LEAD_IN_STEPS = 3;

    /**
     * A go-back's warp came down away from its node: the node's spot takes no warp (a pocket an earlier node digs or warps
     * into), so the run starts at the stack before it in route order and reaches the node the route's own way.
     * @return that stack's first node in route order, with it and the node's own stack added to the go-back; null when there is none
     */
    private static RouteNode leadIn(RouteExecutor.WalkGap gap) {
        List<RouteNode> order = gap.route().nodesInPathOrder();
        List<RouteNode> own = gap.route().stackOf(gap.node());
        int at = order.size();
        for (RouteNode n : own) {
            at = Math.min(at, order.indexOf(n));
        }
        List<RouteNode> lead = at <= 0 || at >= order.size() ? List.of() : gap.route().stackOf(order.get(at - 1));
        if (goBackRedo == null || goBackSteps >= LEAD_IN_STEPS || lead.isEmpty() || lead.contains(gap.node())) {
            return null;
        }
        goBackSteps++;
        for (RouteNode n : lead) {
            if (!goBackRedo.contains(n)) {
                goBackRedo.add(n);
            }
        }
        for (RouteNode n : own.subList(0, own.indexOf(gap.node()))) {
            if (!goBackRedo.contains(n)) {
                goBackRedo.add(n);
            }
        }
        return order.get(lead.stream().mapToInt(order::indexOf).min().getAsInt());
    }

    private static void walkGapWarp(RouteExecutor.WalkGap gap, BlockPos goal, int tries) {
        ClearExecutor.etherPathArrive(goal, () -> {
            LocalPlayer p = Minecraft.getInstance().player;
            BlockPos on = p == null ? null : p.blockPosition().below();
            if (on != null && tries < 2 && !on.equals(goal) && on.distChessboard(goal) <= WALK_GAP_RETRY_BLOCKS) {
                LOGGER.info("[AutoRoutes] walk gap warp landed at {}, not on {} - warping again",
                        p.blockPosition().toShortString(), goal.toShortString());
                walkGapWarp(gap, goal, tries + 1);
                return;
            }
            if (on != null && !on.equals(goal)) {
                LOGGER.info("[AutoRoutes] walk gap warp landed at {}, {} block(s) off {} - where the plan ends, not warping again",
                        on.toShortString(), on.distChessboard(goal), goal.toShortString());
                RouteNode lead = gap.node().containsIn(gap.frame(), AutoRoutesConfig.getInstance().getHeight(),
                        p.getBoundingBox()) ? null : leadIn(gap);
                BlockPos leadGoal = lead == null ? null : nodeGoal(gap.frame(), lead);
                if (leadGoal != null) {
                    LOGGER.info("[AutoRoutes] go-back in {}: #{} takes no warp - starting at #{} ({}) at {} before it, {} node(s)"
                                    + " to run again", gap.route().roomName(), gap.route().indexOf(gap.node()) + 1,
                            gap.route().indexOf(lead) + 1, lead.type, leadGoal.toShortString(), goBackRedo.size());
                    RouteExecutor.carryAllBut(gap.route(), goBackRedo);
                    markIfOpensItself(gap.route(), lead, leadGoal);
                    walkGapWarp(new RouteExecutor.WalkGap(gap.route(), gap.frame(), lead), leadGoal, 0);
                    return;
                }
            }
            ClearExecutor.setExternalOwner(false);
            externalTeleport = false;
            addedToFireNear = on != null; // the goal itself can sit a block off the node (no room on it), so any landing counts
            // Fired by the next tick past the interlocks, as a node just added is (tickAddedNode: still in its ring).
            addedToFire = gap.node();
            addedToFireRoute = gap.route();
        });
    }

    /**
     * A map press during a secret route: the Interactive Map wins outright (two things steering at once is unrecoverable). Interlock 1
     * stops a route when the map SCREEN opens and interlock 5 keeps it stopped during a teleport; this covers a press in the same tick
     * the screen opened and the ticks a map goal spends QUEUED ({@link InteractiveMapFeature#isSteering()}).
     * {@link RouteExecutor#stop} is a full cancel; it does not clear {@code stoppedByUser}, which would make the next route refuse to
     * arm, so that is cleared here as {@code onMapRoomClicked} does.
     */
    public static void cancelForInteractiveMap(String why) {
        if (!plays(AutoRoutesConfig.getInstance())) {
            return;
        }
        LOGGER.info("[AutoRoutes] Interactive Map press ({}): stopping route={}, clearing stoppedByUser={} justFinished={},"
                        + " start-only hold on, tick={}", why, RouteExecutor.isRunning(), RouteExecutor.wasStoppedByUser(),
                RouteExecutor.justFinished(), AwaitEvents.now());
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop(why);
        }
        RouteExecutor.clearStoppedByUser();
        RouteExecutor.clearJustFinished();
        // The map is about to move him: only the START node may arm until he has been through it. latchedNode is left alone (the arrival callback handles it).
        mapArrivalGuard = true;
        arrivedByTeleport = true;
        teleportSettleTicks = TELEPORT_SETTLE_TICKS;
    }

    /** The node {@code /ar add} just placed, waiting to fire on the first tick nothing is in the way (see {@link #fireAddedNode}), and its route. */
    private static RouteNode addedToFire;
    private static Route addedToFireRoute;
    /** The queued node was warped onto only NEAR (the goal cannot be landed on): it fires from where he came down
     *  (acrun-1204-secrets-rest: Pipes' go-back landed 5 off #9/#15 and the room was given up with its secrets). */
    private static boolean addedToFireNear;
    private static final double NEAR_FIRE_BLOCKS = 8;

    /**
     * {@code /ar add} placed {@code node} at his feet: it fires as if he had walked onto it, on the first tick the chat is closed
     * (the command runs outside the START-of-tick slot and a route refuses to run under a screen), through {@link RouteExecutor#start}.
     * The start-only setting, the latch and a finished or stopped run do not hold it back; it is latched meanwhile so normal arming
     * never fires it twice. While a route is running it is only latched.
     * @return true when it will fire
     */
    static boolean fireAddedNode(Route route, RouteNode node) {
        latchedNode = node;
        addedToFireNear = false;
        mapArrivalGuard = false; // see suppressAutoArm: adding a node ends a map arrival's start-only hold
        if (RouteExecutor.isRunning() || RouteRecorder.isRecording()) {
            LOGGER.info("[AutoRoutes] Added node #{} ({}) latched, not fired: running={} recording={}",
                    route == null ? -1 : route.indexOf(node) + 1, node == null ? null : node.type,
                    RouteExecutor.isRunning(), RouteRecorder.isRecording());
            addedToFire = null;
            addedToFireRoute = null;
            return false;
        }
        LOGGER.info("[AutoRoutes] Added node #{} ({}) queued to fire once the screen closes, tick={}",
                route == null ? -1 : route.indexOf(node) + 1, node == null ? null : node.type, AwaitEvents.now());
        addedToFire = node;
        addedToFireRoute = route;
        return true;
    }

    /** Fires the node {@link #fireAddedNode} queued, once no screen is open. @return true when this tick is spent on it. */
    private static boolean tickAddedNode(Minecraft client, LocalPlayer player, RouteCoords.Frame frame,
                                         AutoRoutesConfig cfg) {
        RouteNode node = addedToFire;
        Route route = addedToFireRoute;
        if (node == null) {
            return false;
        }
        if (screenBlocks(client)) {
            gate("the node you just added fires when the screen closes");
            return true;
        }
        addedToFire = null;
        addedToFireRoute = null;
        if (route != RouteStore.getInstance().forRoom(frame.roomName()) || route.indexOf(node) < 0) {
            LOGGER.info("[AutoRoutes] Added node not fired: the route changed before the chat closed");
            return false;
        }
        Vec3 nodeAt = RouteCoords.toReal(frame, node.relativePos());
        boolean near = addedToFireNear && player.position().distanceToSqr(nodeAt) <= NEAR_FIRE_BLOCKS * NEAR_FIRE_BLOCKS;
        addedToFireNear = false;
        if (!near && !node.contains(frame, nodeAt, cfg.getHeight(), player.getBoundingBox())) {
            LOGGER.info("[AutoRoutes] Added node #{} not fired: you left it before the chat closed", route.indexOf(node) + 1);
            return false;
        }
        latchedNode = node;
        RouteExecutor.clearStoppedByUser();
        RouteExecutor.clearJustFinished();
        gate("firing node #" + (route.indexOf(node) + 1) + " (" + node.type + ") - just added");
        RouteExecutor.start(route, frame, node);
        return true;
    }

    /** {@link RouteStore#reload()} swapped the routes: drop anything pointing at the old objects. */
    static void onRoutesReloaded() {
        LOGGER.info("[AutoRoutes] Routes reloaded: latch, queued added node and undo history dropped, tick={}",
                AwaitEvents.now());
        editBreakerNode = null;
        latchedNode = null;
        addedToFire = null;
        addedToFireRoute = null;
        RouteHistory.reset();
        if (editMode) {
            pickEditBreakerNode();
        }
        RoutePathPlanner.forgetRepairs();
        RoutePathPlanner.repair(currentRoute(), editableFrame());
    }

    /** Auto Trap is on and plays {@code room}, a trap room: with Auto Routes off too. */
    static boolean trapPlays(String room) {
        return com.killer560.hub.autotrap.AutoTrap.plays(room);
    }

    /** Routes play in {@code room}: Auto Routes is on, or Auto Trap plays it. */
    public static boolean roomPlays(String room) {
        return AutoRoutesConfig.getInstance().isEnabled() || trapPlays(room);
    }

    /** The tick and render run: Auto Routes is on, or Auto Trap has a trap room in hand (he is in one, its route runs, or the map warps him onto its start). */
    private static boolean plays(AutoRoutesConfig cfg) {
        return cfg.isEnabled() || com.killer560.hub.autotrap.AutoTrap.isEnabled()
                && (com.killer560.hub.autotrap.AutoTrap.inTrapRoom() != null || startTrip != null
                || com.killer560.hub.autotrap.AutoTrap.isTrapRoom(RouteExecutor.runningRoom()));
    }

    /** True while nodes must not render (Interactive Map open). */
    static boolean isRenderHidden() {
        return hidden;
    }

    private static void tick(Minecraft client) {
        try {
            tickInner(client);
        } catch (Exception e) {
            LOGGER.error("[AutoRoutes] Tick error - disabling Auto Routes", e);
            disableAfterError("tick error (see log)");
        }
    }

    private static void tickInner(Minecraft client) {
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        LocalPlayer player = client.player;
        // First, whatever else returns early: the camera the route held while it turned his body comes back here.
        RouteExecutor.tickView(client);

        if (client.level != lastLevel) {
            lastLevel = client.level;
            resetForWorld("world change");
            RoutePathPlanner.cancelProofs();
        }
        int mapGeneration = DungeonModel.resetGeneration();
        if (mapGeneration != lastMapGeneration) {
            LOGGER.info("[AutoRoutes] Live map reset (generation {} -> {}): new run, latches cleared", lastMapGeneration,
                    mapGeneration);
            lastMapGeneration = mapGeneration;
            resetForRun();
        }
        if (!plays(cfg)) {
            gate("Auto Routes is off");
            if (RouteExecutor.isRunning() || RouteRecorder.isRecording() || editMode) {
                resetForWorld("Auto Routes turned off");
                editMode = false;
            }
            hidden = true;
            // Kill Mimic also serves Auto Clear's trapped-chest clicks with Auto Routes off.
            if (MimicKiller.worksWithoutRoutes() && player != null && client.level != null) {
                AwaitEvents.tick(client);
                MimicKiller.tick(client);
            }
            return;
        }
        if (player == null || client.level == null) {
            hidden = true;
            gate("no player / level");
            return;
        }
        // A dungeon ghost (dead until the run revives him) drives nothing: no node arms, a running route stops.
        if (DungeonState.isInDungeon() && com.killer560.hub.leapmenu.PartyTracker.selfDead(client)) {
            hidden = true;
            gate("inert: you are a ghost");
            if (RouteExecutor.isRunning()) {
                RouteExecutor.stop("you died");
            }
            return;
        }
        // Before the route's own tick: what an await counts, and Kill Mimic, which holds the route while it works.
        AwaitEvents.tick(client);
        MimicKiller.tick(client);

        // The Interactive Map is one of the mod's own screens, so routes run under it as under no screen. Its warps are interlock 5 below.
        hidden = false;

        // A start-node trip whose last landing the server has just confirmed ends now, so the node can arm this tick.
        ClearExecutor.finishArrivalEarly(client);
        // landcast-1201: a start-node trip whose last warp is still in flight starts the route on that landing.
        if (ClearExecutor.isBusy() && !RouteExecutor.isRunning() && AutoRoutesConfig.getInstance().isStartOnLanding()
                && startOnLanding(client, player)) {
            return;
        }
        // Interlock 5: Blood Rush (or any Interactive Map teleport in flight) -> inert.
        // isSteering() covers the ticks a map goal spends QUEUED behind a canceled path, where isBusy() is false and a node underfoot would arm against the coming warp.
        if (Activities.isRunning("mapwarps") || InteractiveMapFeature.isSteering()) {
            gate("inert: " + (Activities.isRunning("mapwarps") ? "Interactive Map teleport in flight" : "Interactive Map steering"));
            if (RouteExecutor.isRunning()) {
                RouteExecutor.stop("Interactive Map teleport");
            }
            mapArrivalGuard = true;
            addedToFire = null;
            // The teleport we are waiting on IS a room change: latch it so the room-change branch knows the arrival was a teleport, not a door.
            arrivedByTeleport = true;
            teleportSettleTicks = TELEPORT_SETTLE_TICKS;
            return;
        }
        // Interlock 6: an auto puzzle is working -> inert; a node the puzzle walks or warps him through must not arm and warp him off it.
        if (Activities.isRunning("autopuzzles")) {
            String puzzle = Activities.label("autopuzzles");
            gate("inert: " + puzzle + " is working");
            if (RouteExecutor.isRunning()) {
                RouteExecutor.stop(puzzle + " is working");
            }
            addedToFire = null;
            return;
        }
        if (teleportSettleTicks > 0 && --teleportSettleTicks == 0) {
            // A same-room warp (the map click onto your own start node) never produces a room change, so clear the flag once the teleport has settled.
            arrivedByTeleport = false;
            LOGGER.info("[AutoRoutes] Map teleport settled: arrivedByTeleport cleared, start-only hold still {}, tick={}",
                    mapArrivalGuard, AwaitEvents.now());
        }
        if (arrivalHoldTicks > 0) {
            arrivalHoldTicks--;
            gate("settling after the map's warp onto the start node (it does not open with a warp)");
            return;
        }
        if (externalTeleport) {
            // Our start-node / Go-to warp ended without its completion callback (no path found): release the queue.
            LOGGER.info("[AutoRoutes] Start-node / Go To warp ended without its arrival callback: lastPathFailed={} tick={}",
                    ClearExecutor.lastPathFailed(), AwaitEvents.now());
            externalTeleport = false;
            ClearExecutor.setExternalOwner(false);
            reportGotoFailed();
        }

        boolean inClear = DungeonState.isInDungeon() && !DungeonModel.isInBoss();
        RouteCoords.Frame frame = inClear ? RouteCoords.Frame.current() : null;
        if (frame != null && !roomPlays(frame.roomName()) && !RouteExecutor.isRunning()) {
            gate("Auto Routes is off (Auto Trap plays only trap rooms)");
            lastRoom = null;
            return;
        }
        if (frame == null) {
            gate(inClear ? "room not identified (no Frame from the live map)"
                    : notInClearGate(DungeonState.isInDungeon(), DungeonModel.isInBoss()));
            if (RouteExecutor.isRunning()) {
                RouteExecutor.stop(inClear ? "room unknown" : "not in a dungeon room");
            }
            if (RouteRecorder.isRecording()) {
                RouteRecorder.tick(client); // lets the recorder end itself cleanly on a room change
            }
            lastRoom = null;
            RouteExecutor.clearBreakerLinger("left the dungeon room");
            return;
        }
        if (frame.roomName().equals(lastRoom) && !frame.sameRoom(lastLoggedFrame)) {
            // Same room, but its rotation or origin moved under us: say so, since every node moves with it.
            lastLoggedFrame = frame;
            LOGGER.info("[AutoRoutes] Room {} frame changed - rotation {}, origin (clay) {},{}", frame.roomName(),
                    frame.rotation(), frame.clayX(), frame.clayZ());
        }
        if (!frame.roomName().equals(lastRoom)) {
            RouteExecutor.clearBreakerLinger("room change");
            if (lastRoom != null && RouteExecutor.isRunning()) {
                RouteExecutor.stop("left the room");
            }
            lastRoom = frame.roomName();
            lastLoggedFrame = frame;
            LOGGER.info("[AutoRoutes] Room {} - rotation {}, origin (clay) {},{}, sim y offset {}", frame.roomName(),
                    frame.rotation(), frame.clayX(), frame.clayZ(), DungeonLayout.simYOffset());
            // One line per room entry so he can see in latest.log whether a route was found for the room (the store
            // is keyed by the room database name exactly as the map gives it).
            Route entered = RouteStore.getInstance().forRoom(frame.roomName());
            LOGGER.info("[AutoRoutes] Route lookup on entry: room \"{}\", key \"{}\" - {}", frame.roomName(),
                    frame.roomName(), entered == null || entered.nodes().isEmpty() ? "no route saved"
                            : "route found (" + entered.nodes().size() + " node(s), start node "
                            + (entered.startNode() == null ? "none" : "#" + (entered.indexOf(entered.startNode()) + 1))
                            + ")");
            RoutePathPlanner.repair(entered, frame);
            latchedNode = null;
            // A go-back's warp from another room queues its node on the tick this room change is seen: a node queued for THIS room's route stays.
            if (addedToFireRoute == null || addedToFireRoute != entered) {
                addedToFire = null;
                addedToFireRoute = null;
            }
            // New room, clean slate - see resetForWorld.
            boolean wasStopped = RouteExecutor.wasStoppedByUser();
            RouteExecutor.clearStoppedByUser();
            boolean guardBefore = mapArrivalGuard;
            if (!externalTeleport && !arrivedByTeleport) {
                mapArrivalGuard = false; // walked in through a door: mid-route entry is the toggle's call again
            }
            LOGGER.info("[AutoRoutes] Room entry {} by {}: start-only hold {} -> {}, stoppedByUser {} -> false,"
                            + " justFinished={}, tick={}", frame.roomName(),
                    externalTeleport || arrivedByTeleport ? "teleport (map / Blood Rush)" : "walking in",
                    guardBefore, mapArrivalGuard, wasStopped, RouteExecutor.justFinished(), AwaitEvents.now());
            arrivedByTeleport = false;
            if (editMode) {
                pickEditBreakerNode();
            }
        }

        if (RouteRecorder.isRecording()) {
            gate("recording");
            RouteRecorder.tick(client);
            return;
        }
        // In edit mode the route does nothing (no arming, no just-added node firing, a started route is stopped), so the only digs are his own clicks.
        if (editMode) {
            RouteExecutor.clearBreakerLinger("edit mode");
            if (RouteExecutor.isRunning()) {
                RouteExecutor.stop("edit mode");
            }
            addedToFire = null;
            addedToFireRoute = null;
            gate("edit mode");
            return;
        }
        RouteExecutor.prePlanTrapWalks(client, player, frame);
        // A finished breaker node keeps mining its blocks as they come into reach (falling through the hole it made)
        // until another node fires - RouteExecutor.tickBreakerLinger.
        RouteExecutor.tickBreakerLinger(client);
        if (RouteExecutor.isRunning()) {
            addedToFire = null;
            gate("running");
            chargedChainBurst(client);
            RouteExecutor.tick(client);
            return;
        }
        if (tickAddedNode(client, player, frame, cfg)) {
            return;
        }
        arm(client, player, frame, cfg, null);
    }

    /**
     * landcast-1201: the trip's last landing is as certain as its chained hops ({@link ClearExecutor#landingAhead}) and
     * a bare etherwarp start node of this room's route holds it: the trip ends and the route starts now, from there.
     * @return true when the route started
     */
    private static boolean startOnLanding(Minecraft client, LocalPlayer player) {
        Vec3 land = com.killer560.hub.modules.Modules.installed("autoclear") && com.killer560.hub.autosecret.AutoSecretFeature.startNodeTripActive()
                ? ClearExecutor.landingAhead() : null;
        RouteCoords.Frame frame = land == null || DungeonModel.isInBoss() ? null : RouteCoords.Frame.current();
        if (frame == null) {
            return false;
        }
        arm(client, player, frame, AutoRoutesConfig.getInstance(), land);
        return RouteExecutor.isRunning();
    }

    /**
     * Charged Chain: while a chain is mid-flight and Blink Charge has ticks banked, run the route's next ticks NOW, one banked tick
     * each (each its own whole tick on the wire, so Grim sees one warp per tick) until the chain or the bank ends. Never a tick past the bank.
     */
    private static void chargedChainBurst(Minecraft client) {
        // Only while GrimAC covers the bank: spent after a teleport's answers went early, the burst draws TimerLimit until the still ticks back it.
        int max = com.killer560.hub.zpew.ZeroPingEtherwarp.chainMax();
        if (!AutoRoutesConfig.getInstance().isChargedChain()) {
            return;
        }
        if (max < 2) {
            if (RouteExecutor.chargedChainReady()) {
                com.killer560.hub.zpew.ZeroPingEtherwarp.chainWentSingle(com.killer560.hub.zpew.ZpewSource.AUTO_ROUTES);
            }
            return;
        }
        int bank0 = com.killer560.hub.blink.BlinkCharge.banked();
        int fired = 0;
        int spent = 0;
        int idle = 0;
        int chained0 = RouteExecutor.zeroPingChained();
        while (RouteExecutor.isRunning() && RouteExecutor.chargedChainReady() && spent < max) {
            int before = RouteExecutor.zeroPingChained();
            if (!com.killer560.hub.blink.BlinkCharge.splitTick(() -> RouteExecutor.tick(client))) {
                if (spent == 0) {
                    com.killer560.hub.zpew.ZeroPingEtherwarp.splitFellBack("the Auto Routes chain");
                    com.killer560.hub.zpew.ZeroPingEtherwarp.chainWentSingle(com.killer560.hub.zpew.ZpewSource.AUTO_ROUTES);
                }
                break;
            }
            spent++;
            if (RouteExecutor.zeroPingChained() > before) {
                fired++;
                idle = 0;
            } else if (++idle >= 3) {
                // The chain is waiting on something else: keep the rest of the bank.
                break;
            }
        }
        if (spent > 0) {
            com.killer560.hub.blink.BlinkCharge.endSpend();
            LOGGER.info("[AutoRoutes] Charged Chain: {} warp(s) fired in one tick from Blink's bank ({} tick(s) spent, "
                            + "{} banked left; {} chained this burst)", fired, spent,
                    com.killer560.hub.blink.BlinkCharge.banked(), RouteExecutor.zeroPingChained() - chained0);
            if (fired > 1) com.killer560.hub.zpew.ZeroPingEtherwarp.chainSent(com.killer560.hub.zpew.ZpewSource.AUTO_ROUTES, fired, bank0);
        }
    }

    /** Whether the open screen holds Auto Routes back: every screen but the mod's own ({@code util/ModScreens}), and its own node editor (a half-edited node must not fire). */
    public static boolean screenBlocks(Minecraft client) {
        return com.killer560.hub.util.ModScreens.blocksRoute(client)
                || McCompat.screen(client) instanceof AutoRoutesEditScreen;
    }

    /** Breaker nodes re-fired during the current stand on their tile (cleared when he steps off every node). */
    private static final java.util.Set<RouteNode> refired =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /**
     * Where normal arming would NOT fire (the tile is latched), a DUNGEON_BREAKER node on his tile fires again on its own when one
     * of its blocks is standing. Once per stand: again only after all its blocks were seen gone or he stepped off; one dig per
     * standing block per fire, taking the tick through ActionGate. @return true when it fired
     */
    private static boolean breakerRefire(Minecraft client, Route route, RouteCoords.Frame frame, RouteNode inside) {
        if (RouteExecutor.wasStoppedByUser()) {
            // He took the controls back (a movement key, /ar stop): nothing fires again until he steps off every node and back on.
            return false;
        }
        // Most tiles hold no breaker node: say so without the sorted stack list (this runs every tick he stands in a node).
        boolean anyBreaker = false;
        for (RouteNode n : route.nodes()) {
            if (n.type == RouteNode.Type.DUNGEON_BREAKER && !n.breakerBlocks.isEmpty() && (n == inside || n.sameTile(inside))) {
                anyBreaker = true;
                break;
            }
        }
        if (!anyBreaker) {
            return false;
        }
        boolean latched = inside == latchedNode || inside.sameTile(latchedNode) || RouteExecutor.justFinished();
        for (RouteNode n : route.stackOf(inside)) {
            if (n.type != RouteNode.Type.DUNGEON_BREAKER || n.breakerBlocks.isEmpty()) {
                continue;
            }
            int standing = 0;
            for (BlockPos rel : n.breakerBlocks) {
                BlockPos p = RouteCoords.toRealBlock(frame, rel);
                if (client.level != null && client.level.isLoaded(p) && !client.level.getBlockState(p).isAir()) {
                    standing++;
                }
            }
            if (standing == 0) {
                refired.remove(n);   // all gone: the next regrow may fire it again
                continue;
            }
            if (!latched || refired.contains(n)) {
                continue;   // the normal arming fires it, or it already fired for these blocks
            }
            if (!com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.ROUTE)) {
                logRefireHeld(AwaitEvents.now(), "gate#" + (route.indexOf(n) + 1), "breaker node #" + (route.indexOf(n) + 1)
                        + " re-fire waits: another feature has this tick's action (" + standing + " block(s) standing)");
                return true;   // someone else has this tick; try again next one
            }
            refired.add(n);
            Route single = new Route(route.roomName());
            single.nodes().add(n);
            gate("re-firing breaker node #" + (route.indexOf(n) + 1) + " - " + standing + " of its block(s) standing");
            LOGGER.info("[AutoRoutes] Breaker node #{}: {} of its {} block(s) standing while he is on it - breaking them"
                    + " again", route.indexOf(n) + 1, standing, n.breakerBlocks.size());
            RouteExecutor.start(single, frame, n);
            return true;
        }
        return false;
    }

    /** Starts the room's route when the player stands in its START node (or, when allowed, any node). */
    /** @param ahead null, or the landing a start-node trip's last warp is in flight to: arms from there (landcast-1201) */
    private static void arm(Minecraft client, LocalPlayer player, RouteCoords.Frame frame, AutoRoutesConfig cfg, Vec3 ahead) {
        Route route = RouteStore.getInstance().forRoom(frame.roomName());
        if (ahead != null && (route == null || route.nodes().isEmpty() || !route.path().isEmpty() || screenBlocks(client))) {
            return;
        }
        if (route == null || route.nodes().isEmpty()) {
            gate(noRouteGate(frame.roomName()));
            latchedNode = null;
            suppressArm = false;
            return;
        }
        if (screenBlocks(client)) {
            gate("a screen is open");
            // Nothing arms under a screen, but the latch is kept: clearing it undid /ar add's latch while the chat was open.
            return;
        }
        AABB playerBox = ahead == null ? player.getBoundingBox() : player.getBoundingBox().move(ahead.subtract(player.position()));
        double height = cfg.getHeight();
        // "Start node only" applies only to a route that HAS a start node; without one every node arms.
        List<RouteNode> nodes = route.nodes();
        boolean hasStartNode = false;
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).start) {
                hasStartNode = true;
                break;
            }
        }
        boolean startOnly = hasStartNode && (cfg.isStartFromStartNodeOnly() || mapArrivalGuard);
        // The first node (path order, lowest pathIndex, ties to the earlier in the list) whose ring he is in; every node on its tile fires with it as one stack
        // (RouteExecutor.beginStack / Route#stackOf). One pass over the list with no copy, sort or stream: this runs every tick he stands in a room with a route.
        RouteNode inside = null;
        for (int i = 0; i < nodes.size(); i++) {
            RouteNode node = nodes.get(i);
            if (startOnly && !node.start) {
                continue;
            }
            if ((inside == null || node.pathIndex < inside.pathIndex) && node.containsIn(frame, height, playerBox)) {
                inside = node;
            }
        }
        if (ahead != null && (inside == null || !inside.start || inside.type != RouteNode.Type.ETHERWARP
                || inside.awaitEnabled || route.stackOf(inside).size() != 1 || inside == latchedNode
                || inside.sameTile(latchedNode) || RouteExecutor.justFinished() || RouteExecutor.wasStoppedByUser()
                || RouteExecutor.jumpCooldownLeft(inside) > 0)) {
            return;   // only a bare etherwarp start node starts on a landing not yet answered: anything else waits for it
        }
        if (inside == null) {
            ringNode = null;
        } else if (ringNode == null || !inside.sameTile(ringNode)) {
            ringNode = inside;
            ringEnteredAt = AwaitEvents.now();
            LOGGER.info("[AutoRoutes] Entered node #{}'s ring ({}) at tick {}", route.indexOf(inside) + 1, inside.type,
                    ringEnteredAt);
        }
        if (suppressArm) {
            suppressArm = false;
            if (inside != null) {
                latchedNode = inside;
                gate("in node #" + (route.indexOf(inside) + 1) + " right after an edit - latched until you step off");
                return;
            }
        }
        if (inside == null) {
            gate(idleGate(route, frame, startOnly));
            latchedNode = null;
            refired.clear();
            // Clear of every node: a route the player stopped by hand, or that just finished on top of one, may arm again.
            RouteExecutor.clearStoppedByUser();
            RouteExecutor.clearJustFinished();
            return;
        }
        // A jump node that just finished holds its tile for 3 s (RouteExecutor.JUMP_COOLDOWN_MS) on top of the latch rules: the jump lifts him out of the ring.
        long cooldown = RouteExecutor.jumpCooldownLeft(inside);
        if (cooldown > 0) {
            String prefix = "in node #" + (route.indexOf(inside) + 1) + " - jump cooldown ";
            if (lastGate == null || !lastGate.startsWith(prefix)) {   // once per cooldown, not every tick's countdown
                gate(prefix + String.format(java.util.Locale.US, "%.1fs left", cooldown / 1000.0));
            }
            return;
        }
        if (breakerRefire(client, route, frame, inside)) {
            return;
        }
        // Latched per TILE (every node on it fires as one stack): "/ar add" latches the node it just placed, which on an occupied tile need not be the one found first.
        if (inside == latchedNode || inside.sameTile(latchedNode)) {
            if (standingGateChanged(1, route, inside, startOnly)) {
                gate("in node #" + (route.indexOf(inside) + 1) + " but latched (just placed it, or the last run "
                        + "started / ended here) - step off and back on [latched #" + (route.indexOf(latchedNode) + 1)
                        + ", justFinished=" + RouteExecutor.justFinished() + ", stoppedByUser="
                        + RouteExecutor.wasStoppedByUser() + ", startOnly=" + startOnly + "]");
                standingGateText = lastGate;
            }
            return; // still standing where the last run started / ended
        }
        if (RouteExecutor.justFinished()) {
            if (standingGateChanged(2, route, inside, startOnly)) {
                gate("in node #" + (route.indexOf(inside) + 1) + " where the last run finished - latched");
                standingGateText = lastGate;
            }
            // Latch where the route ended without starting anything, or the last node's action runs again the moment it finishes.
            latchedNode = inside;
            return;
        }
        if (RouteExecutor.wasStoppedByUser()) {
            if (standingGateChanged(3, route, inside, startOnly)) {
                gate("in node #" + (route.indexOf(inside) + 1) + " after you stopped the route - walk clear first");
                standingGateText = lastGate;
            }
            // The player took the controls back inside a node: re-arming here would restart the route on every key release; they must walk clear first.
            latchedNode = inside;
            return;
        }
        if (com.killer560.hub.modules.Modules.installed("autoclear") && com.killer560.hub.autoclear.AutoClearFeature.isBusy()) {
            // An Auto Clear hop that lands in a node's ring must not run the room's route mid-clear. Latched like a
            // finished run: it arms once he steps off and back on, or when a start-node trip lands on it.
            gate("in node #" + (route.indexOf(inside) + 1) + " while Auto Clear is clearing - latched");
            latchedNode = inside;
            return;
        }
        if (TrapEntry.holdsArm(inside)) {
            return; // its walk hands over a few steps on
        }
        RouteNode previousLatch = latchedNode;
        latchedNode = inside;
        boolean guardBefore = mapArrivalGuard;
        if (inside.start || !hasStartNode) {
            mapArrivalGuard = false;
        }
        gate("armed node #" + (route.indexOf(inside) + 1) + " (" + inside.type + (inside.start ? ", start" : "") + ")");
        LOGGER.info("[AutoRoutes] Node #{} armed {} tick(s) after you entered its ring", route.indexOf(inside) + 1,
                AwaitEvents.now() - ringEnteredAt);
        Vec3 armedAt = RouteCoords.toReal(frame, inside.relativePos());
        LOGGER.info("[AutoRoutes] Fire: room {} rotation {} clay {},{} node #{} ({}{}) at {} stack={} player {}"
                        + " startOnly={} (toggle={} mapHold {} -> {}) hasStartNode={} previousLatch={} tick={}",
                frame.roomName(), frame.rotation(), frame.clayX(), frame.clayZ(), route.indexOf(inside) + 1, inside.type,
                inside.start ? ", start" : "",
                String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", armedAt.x, armedAt.y, armedAt.z),
                route.stackOf(inside).size(),
                String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", player.getX(), player.getY(), player.getZ()),
                startOnly, cfg.isStartFromStartNodeOnly(), guardBefore, mapArrivalGuard, hasStartNode,
                previousLatch == null ? "none" : "#" + (route.indexOf(previousLatch) + 1), AwaitEvents.now());
        if (ahead != null) {
            // The trip ends on the landing in flight and the route's first warp aims from it, as a chained warp does.
            RouteExecutor.adoptLanding(inside, ClearExecutor.landingsInFlight(), ClearExecutor.ticksSinceLastWarp());
            ClearExecutor.finishArrivalAhead(client);
        }
        RouteExecutor.start(route, frame, inside);
    }

    private static void onRenderFrame(net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext ctx) {
        if (renderFailed) {
            return;
        }
        try {
            AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
            if (!plays(cfg)) {
                return;
            }
            RouteExecutor.tickFrame();
            if (hidden) {
                return;
            }
            RouteCoords.Frame frame = RouteRecorder.isRecording() ? RouteRecorder.recordingFrame() : RouteCoords.Frame.current();
            if (frame == null || !roomPlays(frame.roomName())) {
                return;
            }
            Route route = RouteRecorder.isRecording() ? RouteRecorder.recordingRoute()
                    : RouteStore.getInstance().forRoom(frame.roomName());
            // Trap rooms show no nodes; editing and recording a route still need them.
            if (route == null || !editMode && !RouteRecorder.isRecording()
                    && com.killer560.hub.autotrap.AutoTrap.TRAPS.contains(frame.roomName())) {
                return;
            }
            AutoRoutesRenderer.render(ctx, route, frame, editMode, RouteExecutor.activeNode());
        } catch (Exception e) {
            renderFailed = true;
            LOGGER.error("[AutoRoutes] Render error - disabling Auto Routes", e);
            disableAfterError("render error (see log)");
        }
    }

    /** Logs an arming decision once per change, so a node that never fires names its own reason in the log. */
    /** Whether the arm gate last said he stands in no node of the room's route. */
    public static boolean standsInNoNode() {
        return lastGate != null && lastGate.startsWith("in no node of ");
    }

    private static void gate(String state) {
        if (!state.equals(lastGate)) {
            lastGate = state;
            LOGGER.info("[AutoRoutes] Arming: {} (tick {})", state, AwaitEvents.now());
        }
    }

    /** The standing-in-a-node gate text last logged and its inputs, so an unchanged state builds nothing every tick. */
    private static String standingGateText;
    private static int standingGateKind;
    private static RouteNode standingGateInside;
    private static RouteNode standingGateLatched;
    private static boolean standingGateFinished;
    private static boolean standingGateStopped;
    private static boolean standingGateStartOnly;
    private static int standingGateCount;

    /** True when that gate's text has to be built and logged: its inputs changed, or another gate was logged since. */
    private static boolean standingGateChanged(int kind, Route route, RouteNode inside, boolean startOnly) {
        boolean finished = RouteExecutor.justFinished();
        boolean stopped = RouteExecutor.wasStoppedByUser();
        int count = route.nodes().size();
        if (standingGateText != null && lastGate == standingGateText && kind == standingGateKind
                && inside == standingGateInside && latchedNode == standingGateLatched && finished == standingGateFinished
                && stopped == standingGateStopped && startOnly == standingGateStartOnly && count == standingGateCount) {
            return false;
        }
        standingGateKind = kind;
        standingGateInside = inside;
        standingGateLatched = latchedNode;
        standingGateFinished = finished;
        standingGateStopped = stopped;
        standingGateStartOnly = startOnly;
        standingGateCount = count;
        return true;
    }

    private static String lastRefireKey;
    private static long lastRefireTick;

    /** A breaker re-fire held back by another feature's tick: once per key per 20 ticks. */
    private static void logRefireHeld(long now, String key, String detail) {
        if (key.equals(lastRefireKey) && now - lastRefireTick < 20) {
            return;
        }
        lastRefireKey = key;
        lastRefireTick = now;
        LOGGER.info("[AutoRoutes] Re-fire held: {} (tick {})", detail, now);
    }

    /** Standing in no node: name the start node and where it really is, so a coordinate mismatch shows. Built from the route only, so it is stable. */
    private static String idleGate(Route route, RouteCoords.Frame frame, boolean startOnly) {
        RouteNode start = route.startNode();
        // Rebuilt only when one of its inputs changed: gate() throws away an unchanged text.
        int startIdx = start == null ? -1 : route.indexOf(start);
        int shift = com.killer560.hub.livemap.DungeonLayout.simYOffset();
        if (idleGateText != null && route == idleGateRoute && frame.equals(idleGateFrame) && startOnly == idleGateStartOnly
                && route.nodes().size() == idleGateCount && start == idleGateStart && startIdx == idleGateStartIdx
                && shift == idleGateShift
                && (start == null || start.x == idleGateSX && start.y == idleGateSY && start.z == idleGateSZ)) {
            return idleGateText;
        }
        idleGateRoute = route;
        idleGateFrame = frame;
        idleGateStartOnly = startOnly;
        idleGateCount = route.nodes().size();
        idleGateStart = start;
        idleGateStartIdx = startIdx;
        idleGateShift = shift;
        if (start != null) {
            idleGateSX = start.x;
            idleGateSY = start.y;
            idleGateSZ = start.z;
        }
        idleGateText = buildIdleGate(route, frame, startOnly, start);
        return idleGateText;
    }

    /** The "not in a dungeon clear" gate text, one constant per case instead of a concatenation every tick. */
    private static String notInClearGate(boolean inDungeon, boolean boss) {
        return inDungeon ? (boss ? "not in a dungeon clear (isInDungeon=true, boss=true)"
                : "not in a dungeon clear (isInDungeon=true, boss=false)")
                : (boss ? "not in a dungeon clear (isInDungeon=false, boss=true)"
                : "not in a dungeon clear (isInDungeon=false, boss=false)");
    }

    /** "no route for <room>", rebuilt only when the room changes (it ran every tick in every room without a route). */
    private static String noRouteGate(String room) {
        if (!room.equals(noRouteRoom)) {
            noRouteRoom = room;
            noRouteText = "no route for " + room;
        }
        return noRouteText;
    }

    private static String noRouteRoom;
    private static String noRouteText;

    private static String idleGateText;
    private static Route idleGateRoute;
    private static RouteCoords.Frame idleGateFrame;
    private static boolean idleGateStartOnly;
    private static int idleGateCount;
    private static RouteNode idleGateStart;
    private static int idleGateStartIdx;
    private static int idleGateShift;
    private static double idleGateSX;
    private static double idleGateSY;
    private static double idleGateSZ;

    private static String buildIdleGate(Route route, RouteCoords.Frame frame, boolean startOnly, RouteNode start) {
        String where = start == null ? "no start node, so every node arms"
                : String.format(java.util.Locale.US, "start node #%d at %s", route.indexOf(start) + 1,
                        RouteCoords.toReal(frame, start.relativePos()));
        return "in no node of " + frame.roomName() + " (" + route.nodes().size() + " node(s), "
                + (startOnly ? "start only" : "any node") + ", " + where + ")";
    }

    /**
     * A new run without a world change (the live map was reset: a dungeon entered, a sim floor or room built): the rooms are new, so
     * the latches go and a running route stops. Edit mode and a recording stay; a world change ({@link #resetForWorld}) drops those.
     */
    private static void resetForRun() {
        LOGGER.info("[AutoRoutes] Reset for new run: running={} stoppedByUser={} justFinished={} lastRoom={} tick={}",
                RouteExecutor.isRunning(), RouteExecutor.wasStoppedByUser(), RouteExecutor.justFinished(), lastRoom,
                AwaitEvents.now());
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("new run");
        }
        RouteExecutor.clearStoppedByUser();
        RouteExecutor.clearJustFinished();
        latchedNode = null;
        TrapEntry.reset();
        lastRoom = null;
        gotoNode = null;
        gotoRoute = null;
        addedToFire = null;
        addedToFireRoute = null;
    }

    private static void resetForWorld(String reason) {
        LOGGER.info("[AutoRoutes] Reset ({}): running={} recording={} editMode={} mapHold={} lastRoom={} tick={}", reason,
                RouteExecutor.isRunning(), RouteRecorder.isRecording(), editMode, mapArrivalGuard, lastRoom,
                AwaitEvents.now());
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop(reason);
        }
        RouteRecorder.discard();
        // Edit mode swallows every block right-click, so it must not survive into the next dungeon.
        editMode = false;
        AutoRoutesEditInput.reset();
        editBreakerNode = null;
        arrivedByTeleport = false;
        teleportSettleTicks = 0;
        latchedNode = null;
        TrapEntry.reset();
        lastRoom = null;
        mapArrivalGuard = false;
        externalTeleport = false;
        renderFailed = false;
        gotoNode = null;
        gotoRoute = null;
        addedToFire = null;
        addedToFireRoute = null;
    }

    /** Never let a tick/render exception take the frame down: switch the feature off (persisted) and say so. */
    static void disableAfterError(String reason) {
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        resetForWorld(reason);
        editMode = false;
        cfg.setEnabled(false);
        cfg.save();
        chat(ModChat.bad("Disabled"), ModChat.dim(" - " + reason));
    }

    private static Route currentRoute() {
        // While recording, the live route is the recorder's: reading the saved one showed the previous route's nodes in /ar list.
        Route recording = RouteRecorder.recordingRoute();
        if (recording != null) {
            return recording;
        }
        RouteCoords.Frame frame = RouteCoords.Frame.current();
        return frame == null ? null : RouteStore.getInstance().forRoom(frame.roomName());
    }

    /** The breaker node most recently placed with /ar add breaker. */
    private static RouteNode lastAddedBreaker;

    static void noteAddedBreaker(RouteNode node) {
        lastAddedBreaker = node;
    }

    /** The breaker node edit mode targets: the breaker just added with /ar add breaker while it is still in this
     *  room's route, else the nearest in the room. */
    private static void pickEditBreakerNode() {
        editBreakerNode = null;
        Minecraft client = Minecraft.getInstance();
        RouteCoords.Frame frame = RouteCoords.Frame.current();
        Route route = frame == null || trapLocked(frame.roomName()) ? null : RouteStore.getInstance().forRoom(frame.roomName());
        if (route == null || client.player == null) {
            return;
        }
        if (lastAddedBreaker != null && lastAddedBreaker.type == RouteNode.Type.DUNGEON_BREAKER
                && route.indexOf(lastAddedBreaker) >= 0) {
            editBreakerNode = lastAddedBreaker;
            return;
        }
        Vec3 pos = client.player.position();
        double best = Double.MAX_VALUE;
        for (RouteNode node : route.nodes()) {
            if (node.type != RouteNode.Type.DUNGEON_BREAKER) {
                continue;
            }
            double d = RouteCoords.toReal(frame, node.relativePos()).distanceTo(pos);
            if (d < best) {
                best = d;
                editBreakerNode = node;
            }
        }
    }

    /** 1-BASED, to match /ar list, /ar delete and the settings tab: every number the player sees for a node must agree. */
    private static int breakerIndex() {
        Route route = currentRoute();
        return route == null || editBreakerNode == null ? -1 : route.indexOf(editBreakerNode) + 1;
    }

    static void chat(Component... parts) {
        ModChat.send(CHAT, parts);
    }

    /** A progress line: logged word for word, never shown. */
    static void note(Component... parts) {
        ModChat.log(CHAT, parts);
    }

    static void chatInfo(String text) {
        ModChat.send(CHAT, ModChat.text(text));
    }

    static void chatBad(String text) {
        ModChat.send(CHAT, ModChat.bad(text));
    }
}
