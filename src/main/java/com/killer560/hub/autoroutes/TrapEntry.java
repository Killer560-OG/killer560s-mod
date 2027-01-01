package com.killer560.hub.autoroutes;

import com.killer560.hub.autosecret.AutoSecretFeature;
import com.killer560.hub.autotrap.AutoTrap;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.pathfinding.EtherwarpHopper;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Auto Trap from wherever he comes into a trap room (or stands in its doorway) off the start node: prices the walk to a
 * start, and the warp back in from just outside the door, takes the quicker, and hands over to the room's route. An ender
 * pearl only when neither gets there. Once a visit: a run that ends or that he stops is not started again until he leaves.
 * On the start node itself nothing here acts.
 */
public final class TrapEntry {
    private static final Logger LOGGER = ModLog.get("killer560smod-autotrap");
    private static final String WHO = "Auto Trap";
    private static final BodyAim BODY = new BodyAim(() -> { });
    /** Ticks a warp from outside takes (sneak, use, the server's answer), and an align onto a node that is not a walk. */
    private static final int WARP_TICKS = 8;
    private static final int ALIGN_TICKS = 9;
    private static final int PEARL_TICKS = 20;
    private static final int WARP_WAIT = 60;
    private static final int TRIES = 3;

    private enum State { WAIT, WALK, DOOR, WARP, OFF }

    /** A way to start: the node the route goes on from, and the walk there (null with {@code door}: warp back in). */
    private record Way(RouteNode node, ShortWalk.Plan walk, boolean door, double ticks) {
    }

    private static String visit;
    private static State state = State.OFF;
    private static Way way;
    private static AutoRoutesFeature.RoomRoute room;
    private static DungeonLayout layout;
    private static int roomIndex;
    private static int stateTicks;
    private static int tries;
    private static int keysBefore;
    /** Rooms whose route got him through this run, and those a warp back in failed for. */
    private static final Set<String> done = new HashSet<>();
    private static final Set<String> noWarp = new HashSet<>();

    private TrapEntry() {
    }

    public static void reset() {
        stopWalk("new run");
        done.clear();
        noWarp.clear();
        visit = null;
        state = State.OFF;
    }

    /** The route of {@code room} got him through: a way back in does not run it again. */
    public static void finished(String roomName) {
        done.add(roomName);
    }

    /** The walk to the start is under way: a ring the route would fire from a standstill waits for the walk to hand over. */
    static boolean holdsArm(RouteNode inside) {
        return state == State.WALK && inside.type != RouteNode.Type.PATH;
    }

    /** Client tick start, before the input. {@code here}: the trap room he is in or stands in the doorway of, or null. */
    public static void tick(Minecraft client, String here) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            visit = null;
            state = State.OFF;
            return;
        }
        BODY.tick(player, state == State.WALK || state == State.DOOR);
        boolean leftOnPurpose = state == State.DOOR || state == State.WARP;
        if (!leftOnPurpose && visit != null && !visit.equals(here)) {
            stopWalk("left the room");
            visit = null;
            state = State.OFF;
        }
        if (visit == null) {
            if (here == null) {
                return;
            }
            visit = here;
            state = State.WAIT;
            tries = 0;
        }
        int keys = movementKeys(client);
        stateTicks++;
        switch (state) {
            case WAIT -> begin(client, player, keys);
            case WALK, DOOR -> walk(client, player, keys);
            case WARP -> warp(player);
            default -> {
            }
        }
        keysBefore = keys;
    }

    private static void begin(Minecraft client, LocalPlayer player, int keys) {
        if (!Modules.installed("pathfinding") || !AutoTrap.plays(visit)) {
            return;
        }
        // Auto Secret, Autopilot and Auto Clear take their own way through a trap; a route already playing needs no start.
        if (Modules.installed("autoclear") && AutoSecretFeature.isRunning() || RouteExecutor.isRunning() || clearing()
                || AutoRoutesFeature.isEditMode() || RouteRecorder.isRecording()) {
            state = State.OFF;
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksRoute(client) || ClearExecutor.isBusy() || AutoRoutesFeature.warpingToStart() != null
                || !player.onGround() || com.killer560.hub.macrostop.MacroStop.automationHeld()) {
            return;
        }
        RoomStatus.Room status = RoomStatus.room(visit);
        // The sim marks a room cleared the moment he enters it.
        if (done.contains(visit) || status != null && status.cleared() && !com.killer560.hub.dungeon.SimHooks.isActive()) {
            state = State.OFF;
            return;
        }
        layout = DungeonLayout.current();
        roomIndex = -1;
        for (RoomStatus.Room r : RoomStatus.rooms()) {
            if (visit.equals(r.name())) {
                roomIndex = r.room();
            }
        }
        room = roomIndex < 0 ? null : AutoRoutesFeature.roomRoute(layout, roomIndex);
        if (room == null) {
            return; // not identified yet
        }
        if (room.start().containsIn(room.frame(), AutoRoutesConfig.getInstance().getHeight(), player.getBoundingBox())) {
            state = State.OFF; // on the start node: it arms there as ever
            return;
        }
        String lacks = AutoTrap.missingItem(visit);
        if (lacks != null) {
            say(visit + " needs " + lacks + " in your hotbar");
            return;
        }
        Way best = price(client.level, player);
        if (best == null) {
            if (!pearlIn(player)) {
                say("No way to the start of " + visit + " from here");
            }
            return;
        }
        if (best.walk() != null && against(player, keys, best.walk())) {
            return; // he is walking somewhere else: wait for his keys
        }
        way = best;
        stateTicks = 0;
        keysBefore = keys;
        RouteExecutor.clearStoppedByUser();
        LOGGER.info("[AutoTrap] {}: {} to #{} ({} ticks priced) from ({}, {}, {})", visit,
                best.door() ? "out by the door and warp in" : "walking", room.route().indexOf(best.node()) + 1,
                Math.round(best.ticks()), String.format(java.util.Locale.ROOT, "%.2f", player.getX()),
                String.format(java.util.Locale.ROOT, "%.2f", player.getY()),
                String.format(java.util.Locale.ROOT, "%.2f", player.getZ()));
        if (best.walk() == null) {
            startWarp(player);
        } else {
            ShortWalk.start(best.walk(), WHO);
            state = best.door() ? State.DOOR : State.WALK;
        }
    }

    private static boolean clearing() {
        return Modules.installed("autoclear") && com.killer560.hub.autoclear.AutoClearFeature.isBusy();
    }

    /** The quickest way to a start: the start node, a later node everything before it allows, or the warp back in. */
    private static Way price(Level level, LocalPlayer player) {
        Route route = room.route();
        List<RouteNode> order = route.runOrder(room.start(), false);
        int first = order.indexOf(room.start());
        double speed = Math.max(0.05, ShortWalk.topSpeed(player));
        Way best = null;
        for (int i = first; i < order.size(); i++) {
            RouteNode node = order.get(i);
            if (i == first || !node.sameTile(order.get(i - 1))) {
                ShortWalk.Plan plan = plan(level, player, RouteCoords.toReal(room.frame(), node.relativePos()), null);
                if (plan != null) {
                    double ticks = plan.ticks() + (node.type == RouteNode.Type.PATH ? 0 : ALIGN_TICKS) + rest(order, i, speed);
                    if (best == null || ticks < best.ticks()) {
                        best = new Way(node, plan, false, ticks);
                    }
                }
            }
            if (!skippable(level, node)) {
                break;
            }
        }
        if (Modules.installed("pathfinding") && !noWarp.contains(visit) && EtherwarpHopper.hotbarItem() != null) {
            double ticks = WARP_TICKS + rest(order, first, speed);
            ShortWalk.Plan out = null;
            if (DungeonLayout.inServerRoom(player.getX(), player.getZ())) {
                out = plan(level, player, RouteExecutor.trapDoorAt(room.frame()),
                        feet -> !DungeonLayout.inServerRoom(feet.x, feet.z));
                ticks = out == null ? Double.MAX_VALUE : ticks + out.ticks();
            }
            if (ticks < Double.MAX_VALUE && (best == null || ticks < best.ticks())) {
                best = new Way(order.get(first), out, true, ticks);
            }
        }
        return best;
    }

    /** Ticks from node {@code i} to where the walking part of the route ends, on the straight lines between its spots. */
    private static double rest(List<RouteNode> order, int i, double speed) {
        double ticks = 0;
        for (int k = i; k + 1 < order.size(); k++) {
            RouteNode a = order.get(k);
            if (a.type == RouteNode.Type.USE_ITEM) {
                ticks += PEARL_TICKS;
            } else if (a.type != RouteNode.Type.DUNGEON_BREAKER) {
                RouteNode b = order.get(k + 1);
                ticks += Math.hypot(a.x - b.x, a.z - b.z) / speed;
            } else {
                break; // past the pearl's landing every start shares the rest
            }
        }
        return ticks;
    }

    /** Nothing at {@code node} is needed by what comes after: a walk, a pearl he can walk past, a dig already dug. */
    private static boolean skippable(Level level, RouteNode node) {
        if (node.awaitEnabled) {
            return false;
        }
        return switch (node.type) {
            case PATH, WALK, USE_ITEM -> true;
            case DUNGEON_BREAKER -> !node.breakerBlocks.isEmpty() && node.breakerBlocks.stream()
                    .allMatch(b -> level.getBlockState(RouteCoords.toRealBlock(room.frame(), b)).isAir());
            default -> false;
        };
    }

    private static ShortWalk.Plan plan(Level level, LocalPlayer player, Vec3 to, java.util.function.Predicate<Vec3> done) {
        BlockPos goal = BlockPos.containing(to.x, to.y + 0.01, to.z);
        ShortWalk.Plan plan = ShortWalk.plan(level, player, goal, done);
        return plan != null ? plan : ShortWalk.plan(level, player, goal, done, true);
    }

    private static void walk(Minecraft client, LocalPlayer player, int keys) {
        if (!ShortWalk.isActive(WHO)) {
            state = State.OFF; // something else stopped it
            return;
        }
        if ((keys & ~keysBefore) != 0) {
            stopWalk("you moved");
            state = State.OFF;
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksRoute(client) || !AutoTrap.plays(visit)) {
            stopWalk("a screen or the switch");
            state = State.WAIT;
            return;
        }
        if (state == State.DOOR) {
            if (!DungeonLayout.inServerRoom(player.getX(), player.getZ()) && player.onGround()) {
                stopWalk("out of the room");
                startWarp(player);
                return;
            }
        } else {
            if (RouteExecutor.isRunning()) {
                stopWalk("the route started");
                state = State.OFF;
                return;
            }
            Vec3 at = RouteCoords.toReal(room.frame(), way.node().relativePos());
            if (player.onGround() && Math.abs(at.y - player.getY()) < 0.6
                    && Math.hypot(at.x - player.getX(), at.z - player.getZ()) <= handOver(way.node())) {
                stopWalk("at the node");
                RouteExecutor.startByWalk(room.route(), room.frame(), way.node());
                state = State.OFF;
                return;
            }
        }
        ShortWalk.Status s = ShortWalk.tick(client.level, player, yaw -> BODY.turn(player, yaw, player.getXRot()));
        if (s != ShortWalk.Status.WALKING) {
            stopWalk(s.name());
            if (state == State.WALK && s == ShortWalk.Status.ARRIVED) {
                RouteExecutor.startByWalk(room.route(), room.frame(), way.node());
                state = State.OFF;
            } else if (++tries >= TRIES) {
                say("No way to the start of " + visit + " from here");
            } else {
                state = State.WAIT;
            }
        }
    }

    /** How near its node the walk hands to the route's own align (a walk node's ring starts the route by itself). */
    private static double handOver(RouteNode node) {
        return node.type == RouteNode.Type.PATH ? 0.3 : 1.2;
    }

    private static void startWarp(LocalPlayer player) {
        stateTicks = 0;
        if (AutoRoutesFeature.warpToStartNode(DungeonLayout.current(), roomIndex)) {
            state = State.WARP;
        } else {
            noWarp.add(visit);
            state = State.WAIT;
        }
    }

    private static void warp(LocalPlayer player) {
        if (RouteExecutor.isRunning()) {
            state = State.OFF;
        } else if (stateTicks > WARP_WAIT) {
            LOGGER.info("[AutoTrap] {}: the warp back in did not start the route - walking instead", visit);
            noWarp.add(visit);
            state = State.WAIT;
        }
    }

    private static boolean pearlIn(LocalPlayer player) {
        int slot = ItemIdentity.findHotbarSlot(player, "ENDER_PEARL");
        if (slot < 0 || tries >= TRIES) {
            return false;
        }
        Route route = room.route();
        List<RouteNode> order = route.runOrder(room.start(), false);
        for (RouteNode node : order) {
            float[] look = PearlAim.toward(player, RouteCoords.toReal(room.frame(), node.relativePos()));
            if (look != null) {
                Vec3 at = RouteCoords.toRelative(room.frame(), player.position());
                Route pearl = new Route(route.roomName());
                RouteNode use = new RouteNode(RouteNode.Type.USE_ITEM, at.x, at.y, at.z,
                        RouteCoords.toRelativeYaw(room.frame(), look[0]), look[1], 0);
                use.item = "ENDER_PEARL";
                use.start = true;
                pearl.nodes().add(use);
                pearl.nodes().addAll(order.subList(order.indexOf(node), order.size()));
                tries++;
                LOGGER.info("[AutoTrap] {}: no walk from here - pearling to #{}", visit, route.indexOf(node) + 1);
                state = State.OFF;
                RouteExecutor.clearStoppedByUser();
                RouteExecutor.start(pearl, room.frame(), use);
                return true;
            }
            if (!skippable(Minecraft.getInstance().level, node)) {
                break;
            }
        }
        return false;
    }

    private static void say(String line) {
        ModChat.send("Auto Trap", ModChat.bad(line));
        state = State.OFF;
    }

    private static void stopWalk(String why) {
        if (ShortWalk.isActive(WHO)) {
            ShortWalk.stop(why);
        }
    }

    private static int movementKeys(Minecraft client) {
        return (client.options.keyUp.isDown() ? 1 : 0) | (client.options.keyDown.isDown() ? 2 : 0)
                | (client.options.keyLeft.isDown() ? 4 : 0) | (client.options.keyRight.isDown() ? 8 : 0);
    }

    /** The keys he holds point away from where the walk starts: forward or back, left or right of his view. */
    private static boolean against(LocalPlayer player, int keys, ShortWalk.Plan walk) {
        int forward = (keys & 1) - (keys >> 1 & 1);
        int left = (keys >> 2 & 1) - (keys >> 3 & 1);
        if (forward == 0 && left == 0 || walk.points().isEmpty()) {
            return false;
        }
        double yaw = Math.toRadians(player.getYRot());
        double x = -Math.sin(yaw) * forward + Math.cos(yaw) * left;
        double z = Math.cos(yaw) * forward + Math.sin(yaw) * left;
        Vec3 to = walk.points().get(Math.min(walk.points().size() - 1, 2)).subtract(player.position());
        return x * to.x + z * to.z < 0;
    }
}
