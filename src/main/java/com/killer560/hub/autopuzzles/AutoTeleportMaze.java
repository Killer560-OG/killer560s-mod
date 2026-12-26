package com.killer560.hub.autopuzzles;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.puzzlesolvers.TeleportMazeSolverConfig;
import com.killer560.hub.puzzlesolvers.TeleportMazeSolverFeature;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCorrections;
import com.killer560.hub.util.ViewFreeze;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Auto Teleport Maze: once the first maze teleport has happened (you step on the start pad yourself), in the tick of
 * every landing it picks the next pad ({@link MazeRoute}), turns the camera to it and holds forward until the next
 * teleport. Stops on a screen, at the end, when you leave the room, or after 3 s of walking without a teleport.
 * <p>
 * At the final correct pad ("end", relative 15,69,14) it clicks the center cell's chest with its own interact (not
 * Secret Aura) from the first spot in reach, waits beside the end pad until the server confirms, steps onto the pad and
 * stands there until sent out, then walks to the room's doorway-side
 * spot ({@link AutoClearUtils#roomOverride}) so an etherwarp works again. No etherwarp or pathing: the maze's start
 * and end pads share a platform. See {@link #tickFinish}.
 */
final class AutoTeleportMaze {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String ROOM = "Teleport Maze";
    private static final long WALK_TIMEOUT_MS = 3000L;
    private static final long FINISH_WALK_TIMEOUT_MS = 5000L;
    /** Ticks on the end pad's walk with no teleport before it steps off and back on, again and again. */
    private static final int PAD_RETRY_AFTER = 30;
    /** The measured block reach, squared - was 36.0 (6.0 blocks) measured to the center. */
    private static final double AURA_REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;
    /** A rest this far inside the reach: a coast only closes on its end. */
    private static final double REST_REACH_SQ = Math.pow(Math.sqrt(AURA_REACH_SQ) - 0.01, 2);
    private static final double ARRIVE_SQ = 2.25; // 1.5 blocks - "close enough", same feel own pad hops
    // Same fixed relative layout TeleportMazeSolverFeature's own PADS array carries ("end"/"start", the two pads
    // outside every cell) - copied, not re-derived, so this can never disagree with what that solver detected.
    private static final int[] END_PAD_RELATIVE = {15, 69, 14};
    private static final int[] START_PAD_RELATIVE = {15, 69, 12};
    private static final int[] START_SIDE_RELATIVE = {15, 69, 11};

    private static final AutoGuard GUARD = new AutoGuard("Auto Teleport Maze", "Teleport Maze Solver");

    private static int lastSeq = -1;
    /** Teleports this visit; past {@link #MAX_HOPS} the auto gives up (re-taking diagonals must end somewhere). */
    private static int hops = 0;
    private static final int MAX_HOPS = 60;
    private static boolean walking = false;
    private static long walkStartMs = 0L;
    private static long walkTimeoutMs = WALK_TIMEOUT_MS;
    private static BlockPos walkTarget = null;
    /** True when the grid found no way round and the walk is the old straight one. */
    private static boolean walkStraight = false;
    private static final MazeWalk WALK = new MazeWalk();
    /** Blocks a second, walking - a little under a player's 4.3 so the timeout is generous. */
    private static final double WALK_SPEED = 3.5;
    /** The last Interactive Map arrival this auto has acted on (or chosen to ignore). */
    private static int consumedArrival = -1;
    /** Walking onto the start pad after a map arrival. */
    private static boolean startWalking = false;
    /** The teleport count when that walk began, or -1. */
    private static int startSeq = -1;
    private static boolean wasInRoom = false;

    /** GAVE_UP: nothing more this visit, and the maze is not done. */
    private enum FinishStage { NONE, CHEST, STEP_ON_END_PAD, WALK_OUT, DONE, GAVE_UP }
    /** The way out running now follows a {@link #giveUp}: the maze is not done at its end. */
    private static boolean leavingUndone = false;

    /** Further than this from the end pad in one tick and the pad has sent him out. */
    private static final double SENT_OUT_SQ = 36.0;
    /** The center chamber's interior, database-relative (walls at x 11/19, z 13/21; SIM.md) - the last cell. The
     *  end pad (15,69,14) is the only pad in it. */
    private static final int[] CENTRE_MIN_RELATIVE = {12, 68, 14};
    private static final int[] CENTRE_MAX_RELATIVE = {18, 71, 20};
    /** How long the walk to the chest may go without the server confirming a click before the auto stops. */
    private static final long CHEST_TIMEOUT_MS = 8000L;
    /** Between clicks at the chest while its answer has not come; and how many are sent at most. */
    private static final long CHEST_RECLICK_MS = 500L;
    private static final int MAX_CHEST_CLICKS = 4;
    /** The chest in the center cell, once found. */
    private static BlockPos finishChest = null;
    /** {@code ChestWindows.count} when the final step began: a chest window after it is this chest's answer. */
    private static int chestWindowMark = 0;
    private static long lastChestClickMs = 0L;
    private static int chestClicks = 0;
    /** Closes the window our own chest click opened, also with Auto Close Chest off (mazechest-1202). */
    private static final com.killer560.hub.util.ChestWindows.OwnClick OWN_CLICK = new com.killer560.hub.util.ChestWindows.OwnClick();
    private static boolean chestMissingLogged = false;
    /** His feet have left the end pad's block since he came to the last cell: a pad he landed on does nothing until then. */
    private static boolean offEndPad = false;
    /** Where on the end pad he stands, from its middle into the cell: the block behind the pad is higher, and on it no pad fires. */
    private static final double PAD_STAND = 0.15;
    /** Further behind the middle than this his box is over that higher block, and he steps up out of the pad's. */
    private static final double PAD_BEHIND = 0.18;
    /** The same for a pad he has to leave first. */
    private static final double PAD_LEAVE = 0.8;
    /** While the chest has not answered no key may let him coast this near the end pad's block. */
    private static final double PAD_MARGIN = 0.04;
    private static final int[] KEY_WAYS = {0, 1, -1};
    /** Where each tick of a coast has him, as a share of it: block friction leaves 0.546 of his speed every tick. */
    private static final double[] COAST = {0.0, 0.454, 0.702, 0.837, 1.0};
    /** This near the start pad (blocks, squared) the walk brakes onto it. */
    private static final double BRAKE_SQ = 16.0;
    /** The block before the start pad, on the side he comes from. */
    private static BlockPos startSide = null;

    /**
     * Whether the auto is running, and so holding the free camera ({@link ViewFreeze} through {@link FreeCam}): held every
     * tick from the first maze teleport until it stops, since the per-hop lease is shorter than a walk.
     */
    private static final FreeCam CAMERA = new FreeCam("TeleportMaze");
    /** His view on the tick before, so the hold starts from where he was looking BEFORE the first teleport
     *  turned him, not after. */
    private static float lastYaw = Float.NaN;
    private static float lastPitch = Float.NaN;

    private static FinishStage finishStage = FinishStage.NONE;
    private static long finishStageStartMs = 0L;
    /** Where he stood last tick while stepping on the end pad: a jump of more than 1.5 blocks in one tick is the pad's teleport. */
    private static Vec3 finishLastPos;
    /** util/ServerLag readings taken with finishStageStartMs and walkStartMs: a server stall never runs a wait for a
     *  pad's teleport out. */
    private static long finishStageLag = 0L;
    private static long walkLag = 0L;

    /** {@code ServerCorrections.packetCount} and the solver's teleport count as of the last tick, and the position packets sent by the server's last move. */
    private static int serverMoves = 0;
    private static int movesSeq = 0;
    private static int sentAtServerMove = -1;
    /** Last tick's keys were {@link #afterServerMove}'s, not the walk's. */
    private static boolean steppedAside = false;
    /** Less than this (blocks, squared) in a tick is not sent as a move. */
    private static final double MOVED_SQ = 1.0E-4;
    /** A longer jump in the last cell or after it is the end pad sending him out, not a correction. */
    private static final double CORRECTION_MAX = 1.5;

    // Logging only: tick stamps for elapsed-tick values, and the last reason a held state was logged.
    private static long walkStartTick = 0L;
    private static long finishStageStartTick = 0L;
    private static String lastHeldKey = null;
    private static long lastHeldTick = 0L;

    private static long nowTick() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    /** One line per change of reason, or at most once per 20 ticks for the same one. */
    private static void logHeld(String key, String detail) {
        long now = nowTick();
        if (key.equals(lastHeldKey) && now - lastHeldTick < 20) {
            return;
        }
        lastHeldKey = key;
        lastHeldTick = now;
        LOGGER.info("[AutoPuzzles] TeleportMaze: held: {} tick={}", detail, now);
    }

    /** One line per change of reason only - for guards that stay true for many ticks. */
    private static void logChange(String key, String detail) {
        if (key.equals(lastHeldKey)) {
            return;
        }
        lastHeldKey = key;
        lastHeldTick = nowTick();
        LOGGER.info("[AutoPuzzles] TeleportMaze: held: {} tick={}", detail, lastHeldTick);
    }

    private AutoTeleportMaze() {
    }

    /**
     * Forward and sprint together: abilities are refused in the maze, so every leg is on foot. Sprinting is about 30%
     * faster on every pad hop, the start-pad walk and the finish. Discrete key presses, same as Auto Boulder.
     */
    static void forward(Minecraft client, boolean on) {
        client.options.keyUp.setDown(on);
        client.options.keySprint.setDown(on);
    }

    /** This floor's maze is finished (walked out after the last cell): no start-pad or entrance walk again. */
    private static boolean mazeFinished = false;

    private static boolean mazeDone() {
        if (mazeFinished) {
            return true;
        }
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        for (int r = 0; layout != null && r < layout.roomCount(); r++) {
            if (ROOM.equals(layout.name(r))) {
                return com.killer560.hub.autoclear.AutoClearTargets.isClearedOnMap(layout, r);
            }
        }
        return false;
    }

    /** His own movement key ends every walk of this auto at once; the walk is not retried this visit. */
    private static void takeOver(Minecraft client) {
        LOGGER.info("[AutoPuzzles] TeleportMaze: he took over with his own movement key - walk stopped (startWalking={}"
                + " walking={} finishStage={}) tick={}", startWalking, walking, finishStage, nowTick());
        stop(client);
        net.minecraft.client.KeyMapping.setAll(); // the keys he really holds stay down
        if (finishStage != FinishStage.NONE) {
            entranceTried = true;
            finishStage = FinishStage.DONE;
        } else {
            // mazeleft-1202: still in the entrance when he lets go: the entrance walk starts again once his keys rest.
            entranceTried = false;
        }
        disengage();
    }

    static void levelChanged(Minecraft client) {
        mazeFinished = false;
        GUARD.levelChanged();
        CAMERA.drop();
        reset(client);
        consumedArrival = com.killer560.hub.livemap.autoclear.ClearExecutor.arrivalSeq();
        startSeq = -1;
    }

    static void tick(Minecraft client, String roomName) {
        boolean wasWalking = walking;
        FinishStage was = finishStage;
        if (steppedAside) {
            steppedAside = false;
            hold(client, 0, 0); // the walk itself only ever presses forward
        }
        play(client, roomName);
        afterServerMove(client, wasWalking, was);
    }

    /**
     * A correction is reported and the walk goes on from where the server put him. GrimAC refuses a step up in the first
     * position packet after any teleport, however many ticks later that goes out (at rest none does), and sets him back for it
     * again and again: until one has gone, keys that would step up give way to the nearest ones that move him without a step.
     */
    private static void afterServerMove(Minecraft client, boolean wasWalking, FinishStage was) {
        int seq = TeleportMazeSolverFeature.getTeleportSeq();
        int sent = com.killer560.hub.util.RightClick.positionsSent();
        if (serverMoves != ServerCorrections.packetCount()) {
            serverMoves = ServerCorrections.packetCount();
            sentAtServerMove = sent;
            double moved = ServerCorrections.lastMoveDistance();
            // A pad's own teleport counts a landing, and the end pad's jump is longer than any correction.
            if (wasWalking && seq == movesSeq && moved >= ServerCorrections.MIN_MOVE_BLOCKS
                    && (was == FinishStage.NONE || moved <= CORRECTION_MAX)) {
                ServerCorrections.report("Auto Teleport Maze", "- carrying on from here", moved);
            }
        }
        movesSeq = seq;
        LocalPlayer player = client.player;
        if (!walking || player == null || sent != sentAtServerMove) {
            return;
        }
        int nowAhead = way(client.options.keyUp, client.options.keyDown);
        int nowLeft = way(client.options.keyLeft, client.options.keyRight);
        if (clearMove(client, player, nowAhead, nowLeft) != null) {
            return;
        }
        Vec3 toward = push(player, nowAhead, nowLeft);
        double best = -Double.MAX_VALUE;
        int bestAhead = 0;
        int bestLeft = 0;
        for (int ahead : KEY_WAYS) {
            for (int left : KEY_WAYS) {
                Vec3 move = ahead == 0 && left == 0 ? null : clearMove(client, player, ahead, left);
                if (move != null && move.horizontalDistanceSqr() > MOVED_SQ && move.dot(toward) > best + 1.0E-9) {
                    best = move.dot(toward);
                    bestAhead = ahead;
                    bestLeft = left;
                }
            }
        }
        hold(client, bestAhead, bestLeft);
        steppedAside = true;
    }

    /** Where these keys move him this tick along the floor; null when he would step up onto something. */
    private static Vec3 clearMove(Minecraft client, LocalPlayer player, int ahead, int left) {
        Vec3 speed = player.getDeltaMovement();
        Vec3 move = push(player, ahead, left).add(speed.x, 0.0, speed.z);
        net.minecraft.world.phys.AABB box = player.getBoundingBox();
        Vec3 flat = Entity.collideBoundingBox(player, move, box, client.level, List.of());
        if (flat.equals(move)) {
            return flat;
        }
        Vec3 raised = Entity.collideBoundingBox(player, move, box.move(0.0, player.maxUpStep(), 0.0),
                client.level, List.of());
        return raised.horizontalDistanceSqr() > flat.horizontalDistanceSqr() + 1.0E-9 ? null : flat;
    }

    private static int way(net.minecraft.client.KeyMapping plus, net.minecraft.client.KeyMapping minus) {
        return (plus.isDown() ? 1 : 0) - (minus.isDown() ? 1 : 0);
    }

    private static void play(Minecraft client, String roomName) {
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        // A live view of the solver's set; only taken when something below can read it.
        Set<BlockPos> visited = GUARD.observing() || startWalking || cfg.isAutoTeleportMazeEnabled()
                ? TeleportMazeSolverFeature.getVisited() : null;
        if (visited != null) {
            GUARD.observe(visited.isEmpty());
        }
        if ((walking || startWalking || finishStage == FinishStage.CHEST || finishStage == FinishStage.STEP_ON_END_PAD
                || finishStage == FinishStage.WALK_OUT) && client.player != null && AutoPuzzleUtil.userMoving(client)) {
            takeOver(client);
            return;
        }
        // The walk onto the start pad after a map arrival runs before the room test: the map's spot for this room
        // is its doorway (AutoClearUtils' relative 15,68,-2), which the live map can file under the corridor or the
        // room next door rather than the maze.
        if (cfg.isAutoTeleportMazeEnabled() && finishStage == FinishStage.NONE && visited.isEmpty() && !mazeFinished
                && com.killer560.hub.util.ModScreens.automationMayRun(client) && client.player != null) {
            tickStartWalk(client, client.player);
        } else if (startWalking) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: start-pad walk stopped: enabled={} finishStage={} screen={}"
                            + " visitedEmpty={} elapsedTicks={}", cfg.isAutoTeleportMazeEnabled(), finishStage,
                    McCompat.screen(client) != null, visited == null ? "n/a" : visited.isEmpty(),
                    nowTick() - walkStartTick);
            stop(client);
            if (visited.isEmpty()) {
                disengage(); // a screen opened; with a teleport in, the maze walk below keeps the camera
            }
        }
        if (startWalking) {
            CAMERA.keep(client.player);
            return;
        }
        if (!cfg.isAutoTeleportMazeEnabled() || !ROOM.equals(roomName)) {
            if (wasInRoom) {
                LOGGER.info("[AutoPuzzles] TeleportMaze: left the maze (room={} enabled={}) - reset: hops={}"
                                + " finishStage={} walking={} tick={}", roomName, cfg.isAutoTeleportMazeEnabled(), hops,
                        finishStage, walking, nowTick());
                // Out of the maze after its last cell: that is the auto's last step, so the working spell ends now rather than after
                // the 40-tick grace.
                boolean finished = finishStage == FinishStage.STEP_ON_END_PAD || finishStage == FinishStage.WALK_OUT
                        || finishStage == FinishStage.DONE;
                boolean undone = leavingUndone;
                reset(client);
                if (finished && undone) {
                    tellGaveUp();
                } else if (finished) {
                    mazeFinished = true;
                    LOGGER.info("[AutoPuzzles] TeleportMaze: out after the last cell - done tick={}", nowTick());
                    AutoPuzzleActivity.ended(ROOM);
                }
                GUARD.leftRoom();
            }
            wasInRoom = false;
            return;
        }
        if (!wasInRoom) {
            // Only react to teleports made while in the room - or, after a start-pad walk, from when that walk
            // began, so the start pad's own teleport counts even if the room only read as the maze afterward.
            lastSeq = startSeq >= 0 ? startSeq : TeleportMazeSolverFeature.getTeleportSeq();
            LOGGER.info("[AutoPuzzles] TeleportMaze: entered the maze: baseSeq={} (from {}) tick={}", lastSeq,
                    startSeq >= 0 ? "the start-pad walk" : "the solver now", nowTick());
            startSeq = -1;
        }
        wasInRoom = true;

        CAMERA.keep(client.player);

        if (finishStage != FinishStage.NONE) {
            tickFinish(client);
            if (finishStage == FinishStage.DONE || finishStage == FinishStage.GAVE_UP) {
                disengage();
            }
            rememberView(client);
            return;
        }

        boolean ready = GUARD.solverOn(TeleportMazeSolverConfig.getInstance().isEnabled()) && GUARD.fresh();
        if (!ready || visited.isEmpty()) {
            if (!ready) {
                logChange("notReady", "solver not ready (solver off or its data predates this world) - not moving");
            } else if (walking) {
                logHeld("noVisited", "the solver's visited set emptied while walking - stopped");
            }
            stop(client);
            disengage();
            rememberView(client);
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            if (walking) {
                LOGGER.info("[AutoPuzzles] TeleportMaze: a screen opened ({}) - walk stopped: elapsedTicks={}",
                        McCompat.screen(client).getClass().getSimpleName(), nowTick() - walkStartTick);
            }
            stop(client);
            disengage();
            rememberView(client);
            return;
        }
        lastHeldKey = null;
        LocalPlayer player = client.player;
        int seq = TeleportMazeSolverFeature.getTeleportSeq();
        if (seq != lastSeq) {
            Vec3 landed = player.position();
            LOGGER.info("[AutoPuzzles] TeleportMaze: teleport landed: seq={} (was {}) hop={} at {} nearestPad={}"
                            + " target={} wasWalking={} elapsedTicks={}", seq, lastSeq, hops + 1,
                    String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", landed.x, landed.y, landed.z),
                    AutoPuzzleUtil.fmt(TeleportMazeSolverFeature.nearestPad(landed)),
                    walkTarget == null ? "none" : AutoPuzzleUtil.fmt(walkTarget), walking,
                    nowTick() - walkStartTick);
            lastSeq = seq;
            if (++hops > MAX_HOPS) {
                LOGGER.info("[AutoPuzzles] TeleportMaze: {} teleports without reaching the end - stopped: visited={}"
                                + " knownPads={} tick={}", MAX_HOPS, TeleportMazeSolverFeature.getVisited().size(),
                        TeleportMazeSolverFeature.getTpPads().size(), nowTick());
                finishStage = FinishStage.GAVE_UP;
                giveUp(client, client.player);
                return;
            }
            stop(client);
            engage(client);
            // The walk on starts in the landing tick: a teleport leaves him on the ground for one more tick, so a key down now
            // gives a full push, and the same key a tick later only the air's.
            BlockPos target = getPad(player.position());
            if (target != null) {
                startWalk(client, player, target, "pad " + AutoPuzzleUtil.fmt(target) + " (" + padReason + ", hop "
                        + hops + ")");
            } else if (isAtEndPad(player.position())) {
                LOGGER.info("[AutoPuzzles] TeleportMaze: final step reached - at the end pad {} after {} hop(s) tick={}",
                        AutoPuzzleUtil.fmt(TeleportMazeSolverFeature.nearestPad(player.position())), hops, nowTick());
                finishStage = FinishStage.CHEST;
                finishStageStartTick = nowTick();
                finishStageStartMs = System.currentTimeMillis();
                finishStageLag = com.killer560.hub.util.ServerLag.mark();
                finishChest = null;
                chestWindowMark = com.killer560.hub.util.ChestWindows.count();
                lastChestClickMs = 0L;
                chestClicks = 0;
                chestMissingLogged = false;
                offEndPad = false;
                tickFinish(client);
                // From the next tick on: the maze's own teleport is no leap that the click on the chest has to wait out.
                com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD,
                        com.killer560.hub.util.ActionGate.TELEPORT_SETTLE_TICKS);
            } else {
                LOGGER.info("[AutoPuzzles] TeleportMaze: no pad to walk to - stopped: at {} nearestPad={} hops={}"
                                + " knownPads={} visited={} exitCandidates={} best={} lastReason='{}' tick={}",
                        AutoPuzzleUtil.fmt(player.blockPosition()),
                        AutoPuzzleUtil.fmt(TeleportMazeSolverFeature.nearestPad(player.position())), hops,
                        TeleportMazeSolverFeature.getTpPads().size(), TeleportMazeSolverFeature.getVisited().size(),
                        TeleportMazeSolverFeature.getCorrectPortals().size(),
                        TeleportMazeSolverFeature.getBest() == null ? "none"
                                : AutoPuzzleUtil.fmt(TeleportMazeSolverFeature.getBest()), padReason, nowTick());
                giveUp(client, player);
            }
        } else if (walking) {
            tickWalk(client, player);
        }
        rememberView(client);
    }

    /**
     * Starts a walk onto {@code pad}: round whatever is in the way ({@link MazeWalk}), or - if the grid finds no way
     * at all - straight at it as before. The timeout grows with the planned length.
     */
    private static void startWalk(Minecraft client, LocalPlayer player, BlockPos pad, String label) {
        // The pad's own block is where his feet are once he is on it (an end portal frame is 13/16 tall).
        boolean planned = WALK.plan(client.level, player.position(), pad);
        walkStraight = !planned;
        walkTarget = pad;
        walkStartMs = System.currentTimeMillis();
        walkLag = com.killer560.hub.util.ServerLag.mark();
        walkTimeoutMs = planned
                ? Math.max(WALK_TIMEOUT_MS, (long) (WALK.length(player.position()) / WALK_SPEED * 1000.0) + 1500L)
                : WALK_TIMEOUT_MS;
        walking = true;
        walkStartTick = nowTick();
        LOGGER.info("[AutoPuzzles] TeleportMaze: walking to {} - {} (from {} timeout={}ms tick={})", label, planned
                ? WALK.legs() + " straight leg(s), " + String.format(java.util.Locale.US, "%.1f",
                WALK.length(player.position())) + " blocks"
                : "no way round found, straight at it", AutoPuzzleUtil.fmt(player.blockPosition()), walkTimeoutMs,
                walkStartTick);
        tickWalk(client, player);
    }

    private static void tickWalk(Minecraft client, LocalPlayer player) {
        if (com.killer560.hub.util.ServerLag.serverMsSince(walkStartMs, walkLag) > walkTimeoutMs) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: no teleport after {}ms of walking - stopped: target={} at {}"
                            + " straight={} startWalk={} hops={} elapsedTicks={}", walkTimeoutMs,
                    AutoPuzzleUtil.fmt(walkTarget), String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f",
                            player.getX(), player.getY(), player.getZ()), walkStraight, startWalking, hops,
                    nowTick() - walkStartTick);
            ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Teleport Maze: "),
                    ModChat.bad("could not reach the pad"), ModChat.text(" - stopped."));
            startSeq = -1;
            if (startWalking && !entranceTried && inMaze()) {
                stop(client);   // the walk from the map's spot: tickEntrance tries once more
                disengage();
            } else {
                giveUp(client, player);
            }
            return;
        }
        if (startWalking && WALK.onLastLeg()
                && player.position().distanceToSqr(Vec3.atBottomCenterOf(walkTarget)) < BRAKE_SQ) {
            // Forward held at its middle runs over this pad and back, and its check can miss him every time: come to rest on it.
            steer(client, player, walkTarget, startSide, true, false);
            return;
        }
        if (!walkStraight && WALK.tick(client)) {
            return;
        }
        // No planned way (or the planned points are used up, i.e. he is at the pad): straight at it.
        float[] dir = AutoPuzzleUtil.direction(player.getEyePosition(), Vec3.atCenterOf(walkTarget));
        AutoPuzzleUtil.rotateCamera(player, dir[0], dir[1]);
        forward(client, true);
    }

    /**
     * Walks from where the Interactive Map put him onto the start pad, which starts the maze. Triggered by a map arrival
     * ({@code ClearExecutor.arrivalSeq}) in this room before any maze teleport; walking in yourself never triggers it.
     */
    private static void tickStartWalk(Minecraft client, LocalPlayer player) {
        int arrival = com.killer560.hub.livemap.autoclear.ClearExecutor.arrivalSeq();
        if (arrival != consumedArrival && !startWalking) {
            if (System.currentTimeMillis() - com.killer560.hub.livemap.autoclear.ClearExecutor.arrivalMs() > 3000L) {
                LOGGER.debug("[AutoPuzzles] TeleportMaze: map arrival {} ignored - more than 3000ms old", arrival);
                consumedArrival = arrival; // too old to act on
                return;
            }
            if (Activities.isRunning("mapwarps") || !player.onGround()) {
                logHeld("arrivalSettle", "map arrival " + arrival + " not settled yet (mapBusy="
                        + Activities.isRunning("mapwarps") + " onGround=" + player.onGround()
                        + ")");
                return; // not settled yet - the 3 s window allows for it
            }
            consumedArrival = arrival;
            if (mazeDone()) {
                LOGGER.info("[AutoPuzzles] TeleportMaze: map arrival {} ignored - this maze is already done", arrival);
                return;
            }
            Vec3 arrivedAt = com.killer560.hub.livemap.autoclear.ClearExecutor.arrivalPos();
            int[] cr = mazeClayRotation();
            if (cr == null || arrivedAt == null || arrivedAt.distanceToSqr(player.position()) > 9.0) {
                if (cr == null) {
                    LOGGER.debug("[AutoPuzzles] TeleportMaze: map arrival {} ignored - no maze on this floor's layout",
                            arrival);
                } else {
                    LOGGER.info("[AutoPuzzles] TeleportMaze: map arrival {} ignored - {} tick={}", arrival,
                            arrivedAt == null ? "no arrival position" : "he moved "
                                    + String.format(java.util.Locale.ROOT, "%.2f",
                                    Math.sqrt(arrivedAt.distanceToSqr(player.position())))
                                    + " blocks since (over 3)", nowTick());
                }
                return; // no maze on this floor, or he has moved since - his walk, not ours
            }
            BlockPos startPad = roomBlock(START_PAD_RELATIVE, cr);
            BlockPos door = roomBlock(AutoClearUtils.roomOverride(ROOM), cr).above();
            BlockPos feet = player.blockPosition();
            boolean atDoor = Math.abs(feet.getX() - door.getX()) <= 3 && Math.abs(feet.getZ() - door.getZ()) <= 3;
            if (!atDoor && !inMaze()) {
                LOGGER.debug("[AutoPuzzles] TeleportMaze: map arrival {} elsewhere - feet {} door {}", arrival,
                        AutoPuzzleUtil.fmt(feet), AutoPuzzleUtil.fmt(door));
                return; // the map took him somewhere else
            }
            if (!TeleportMazeSolverConfig.getInstance().isEnabled() || !GUARD.fresh()) {
                LOGGER.info("[AutoPuzzles] TeleportMaze: map arrival at the maze but not walking onto the start pad -"
                                + " solverOn={} fresh={} tick={}", TeleportMazeSolverConfig.getInstance().isEnabled(),
                        !GUARD.observing(), nowTick());
                GUARD.solverOn(TeleportMazeSolverConfig.getInstance().isEnabled());
                return;
            }
            startSide = roomBlock(START_SIDE_RELATIVE, cr);
            startWalking = true;
            startSeq = TeleportMazeSolverFeature.getTeleportSeq();
            engage(client);
            startWalk(client, player, startPad, "the start pad (arrived by the Interactive Map)");
            return;
        }
        if (startWalking && walking) {
            tickWalk(client, player);
            if (!walking) {
                startWalking = false;
            }
            return;
        }
        if (!startWalking) {
            tickEntrance(client, player);
        }
    }

    /** Ticks in a row with none of his own movement keys down. */
    private static int idleTicks = 0;
    /** One entrance walk per visit to the room; re-armed when he leaves it or the world changes. */
    private static boolean entranceTried = false;
    /** The entrance walk's own reason for not starting, logged once per change. */
    private static String entranceWait = null;
    /** He must have stood still this long before the auto walks him - his own walk in is never taken over. */
    private static final int ENTRANCE_IDLE_TICKS = 10;
    /** The start pad is alone in the entrance chamber; further than this on foot and he is not in it. */
    private static final double ENTRANCE_MAX_WALK = 24.0;

    /**
     * Walks onto the start pad when he stands in the maze's entrance, not only after a map arrival: before any maze
     * teleport, on the ground, no movement key down for {@link #ENTRANCE_IDLE_TICKS} ticks, and a walk of at most
     * {@link #ENTRANCE_MAX_WALK} blocks to the start pad. Once per visit; his own keys win.
     */
    private static void tickEntrance(Minecraft client, LocalPlayer player) {
        boolean ownKeys = client.options.keyUp.isDown() || client.options.keyDown.isDown()
                || client.options.keyLeft.isDown() || client.options.keyRight.isDown()
                || client.options.keyJump.isDown() || AutoPuzzleUtil.userMoving(client);
        idleTicks = ownKeys ? 0 : idleTicks + 1;
        if (!inMaze()) {
            entranceTried = false;
            entranceWait = null;
            return;
        }
        if (entranceTried) {
            return;
        }
        if (mazeDone()) {
            entranceTried = true;
            LOGGER.info("[AutoPuzzles] TeleportMaze: not walking onto the start pad - this maze is already done");
            return;
        }
        String why = null;
        if (!player.onGround()) {
            why = "not on the ground";
        } else if (idleTicks < ENTRANCE_IDLE_TICKS) {
            why = "his movement keys are down";
        } else if (Activities.isRunning("mapwarps")) {
            why = "the Interactive Map is moving him";
        } else if (!TeleportMazeSolverConfig.getInstance().isEnabled()) {
            GUARD.solverOn(false);
            why = "Teleport Maze Solver is off";
        } else if (!GUARD.fresh()) {
            why = "the solver's data predates this world";
        }
        int[] cr = why == null ? DungeonModel.currentRoomClayAndRotation() : null;
        if (why == null && cr == null) {
            why = "the room's rotation is not known yet";
        }
        if (why != null) {
            if (!why.equals(entranceWait)) {
                entranceWait = why;
                LOGGER.info("[AutoPuzzles] TeleportMaze: not walking onto the start pad yet - {}", why);
            }
            return;
        }
        BlockPos startPad = PuzzleCoords.real(START_PAD_RELATIVE[0], START_PAD_RELATIVE[1], START_PAD_RELATIVE[2], cr);
        entranceTried = true;
        MazeWalk probe = new MazeWalk();
        if (!probe.plan(client.level, player.position(), startPad)
                || probe.length(player.position()) > ENTRANCE_MAX_WALK) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: in the maze but no walk of {} blocks or less onto the start pad {}"
                    + " - not walking onto it", ENTRANCE_MAX_WALK, AutoPuzzleUtil.fmt(startPad));
            giveUp(client, player);
            return;
        }
        startSide = PuzzleCoords.real(START_SIDE_RELATIVE[0], START_SIDE_RELATIVE[1], START_SIDE_RELATIVE[2], cr);
        startWalking = true;
        startSeq = TeleportMazeSolverFeature.getTeleportSeq();
        engage(client);
        startWalk(client, player, startPad, "the start pad (standing in the entrance)");
    }

    /**
     * The auto does nothing more at this maze. No ability works in here, so a run that goes on (Auto Secret, Autopilot)
     * could not leave from where this stopped: it is told once he is out, over the end pad from the center cell or on foot
     * where a walk leads to the door. With no run, or no such way, it is told at once.
     */
    private static void giveUp(Minecraft client, LocalPlayer player) {
        stop(client);
        int[] cr = Activities.isRunning("autosecret") && inMaze() ? DungeonModel.currentRoomClayAndRotation() : null;
        BlockPos door = outside(cr);
        boolean overEndPad = cr != null && inCentreCell(player, cr);
        if (!overEndPad && (door == null || !WALK.plan(client.level, player.position(), door.above()))) {
            disengage();
            tellGaveUp();
            return;
        }
        leavingUndone = true;
        finishStage = overEndPad ? FinishStage.STEP_ON_END_PAD : FinishStage.WALK_OUT;
        finishLastPos = null;
        finishStageStartTick = nowTick();
        finishStageStartMs = System.currentTimeMillis();
        finishStageLag = com.killer560.hub.util.ServerLag.mark();
        LOGGER.info("[AutoPuzzles] TeleportMaze: not done, leaving {} from {} tick={}", overEndPad ? "over the end pad"
                : "through the door", AutoPuzzleUtil.fmt(player.blockPosition()), finishStageStartTick);
        engage(client);
    }

    private static void tellGaveUp() {
        LOGGER.info("[AutoPuzzles] TeleportMaze: gave up on this maze tick={}", nowTick());
        AutoPuzzleActivity.gaveUp(ROOM);
    }

    /** The floor block outside the door where an etherwarp works again; null while the room's rotation is not known. */
    private static BlockPos outside(int[] cr) {
        int[] rel = AutoClearUtils.roomOverride(ROOM);
        return cr == null || rel == null ? null : PuzzleCoords.real(rel[0], rel[1], rel[2], cr);
    }

    private static boolean inMaze() {
        com.killer560.hub.roomdatabase.RoomEntry here = DungeonModel.currentRoomEntry();
        return here != null && ROOM.equals(here.name);
    }

    /** Takes the free camera from the view he had on the tick before this teleport - see {@link #CAMERA}. */
    private static void engage(Minecraft client) {
        if (CAMERA.isEngaged()) {
            return;
        }
        float yaw = Float.isNaN(lastYaw) ? client.player.getYRot() : lastYaw;
        float pitch = Float.isNaN(lastPitch) ? client.player.getXRot() : lastPitch;
        CAMERA.engage(client.player, yaw, pitch);
    }

    /** Hands the camera back, body turned under it first ({@link FreeCam#release}). Only a hold this auto took. */
    private static void disengage() {
        CAMERA.release(Minecraft.getInstance().player);
    }

    private static void rememberView(Minecraft client) {
        if (client.player != null && !CAMERA.isEngaged()) {
            lastYaw = client.player.getYRot();
            lastPitch = client.player.getXRot();
        }
    }

    /** The maze room's {@code [clayX, clayZ, rotation]} from the floor's layout - he need not be standing in it. */
    private static int[] mazeClayRotation() {
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        if (layout == null) {
            return null;
        }
        for (int r = 0; r < layout.roomCount(); r++) {
            if (ROOM.equals(layout.name(r))) {
                return layout.clayRotation(r);
            }
        }
        return null;
    }

    /** A database-relative block of the maze in the world, shifted with the sim's floor (zero on Hypixel) - the
     *  conversion AutoClearUtils.pathToRoom makes, which does not depend on the room he is standing in. */
    private static BlockPos roomBlock(int[] rel, int[] cr) {
        com.killer560.hub.roomdatabase.RoomEntry.Pos p = new com.killer560.hub.roomdatabase.RoomEntry.Pos();
        p.x = rel[0];
        p.y = rel[1];
        p.z = rel[2];
        return com.killer560.hub.roomdatabase.RoomDatabase.toRealCoord(p, cr[0], cr[1], cr[2])
                .above(com.killer560.hub.livemap.DungeonLayout.simYOffset());
    }

    private static boolean isAtEndPad(Vec3 pos) {
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (cr == null) {
            return false;
        }
        BlockPos endReal = PuzzleCoords.real(END_PAD_RELATIVE[0], END_PAD_RELATIVE[1], END_PAD_RELATIVE[2], cr);
        BlockPos landed = TeleportMazeSolverFeature.nearestPad(pos);
        return endReal.equals(landed);
    }

    /**
     * The last cell: click the chest, wait for the server's answer beside the only pad in that cell, step onto that pad (the
     * end pad), which sends him out, then walk out. A step starts in the tick the one before it ended.
     */
    private static void tickFinish(Minecraft client) {
        if (finishStage == FinishStage.CHEST) {
            String confirmed = chestClickConfirmed(client);
            if (confirmed != null) {
                chestConfirmed(client, confirmed);
            }
        }
        if (OWN_CLICK.tick(client)) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: closed the chest window it opened");
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            // The chest window this step's click opened is closed, not waited on for good (Auto Close Chest off, plain mode).
            if (finishStage != FinishStage.NONE && com.killer560.hub.util.ChestWindows.since(chestWindowMark)
                    && com.killer560.hub.util.ChestWindows.closeOwn(client)) {
                return;
            }
            finishStageStartMs = System.currentTimeMillis(); // time behind a screen is not the stage's
            finishStageLag = com.killer560.hub.util.ServerLag.mark();
            logHeld("finishScreen", "finish stage " + finishStage + " waits - a screen is open ("
                    + McCompat.screen(client).getClass().getSimpleName() + ")");
            return;
        }
        LocalPlayer player = client.player;
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (finishStage == FinishStage.CHEST) {
            tickChest(client, player, cr);
        }
        if (finishStage == FinishStage.STEP_ON_END_PAD) {
            stepOnEndPad(client, player, cr);
        }
        if (finishStage == FinishStage.WALK_OUT) {
            boolean done = walkFinishLeg(client, player, outside(cr), FinishStage.DONE, "the door");
            if (done && leavingUndone) {
                finishStage = FinishStage.GAVE_UP;
                tellGaveUp();
            } else if (done) {
                ModChat.log(AutoPuzzlesFeature.CHAT, ModChat.text("Teleport Maze: "), ModChat.good("done"),
                        ModChat.text("."));
                mazeFinished = true;
                AutoPuzzleActivity.ended(ROOM); // walked out: the last step is over
            }
        }
    }

    /**
     * Whether the server has answered a click on the center chest, and how: a chest window since the final step began
     * (counted as its packet arrives), a container screen, Secret Aura having seen it taken, or its lid open. Null while none.
     */
    private static String chestClickConfirmed(Minecraft client) {
        if (com.killer560.hub.util.ChestWindows.since(chestWindowMark)) {
            return "the server opened its window";
        }
        if (com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            return "its window is open";
        }
        if (finishChest == null || client.level == null) {
            return null;
        }
        if (com.killer560.hub.cheatutils.SecretAuraFeature.isDone(finishChest)) {
            return "Secret Aura saw it taken";
        }
        return com.killer560.hub.util.ChestWindows.lidOpen(client.level, finishChest) ? "its lid opened" : null;
    }

    /** The click is in: on to the only pad in the cell. */
    private static void chestConfirmed(Minecraft client, String how) {
        LOGGER.info("[AutoPuzzles] TeleportMaze: chest click confirmed - {} ({} click(s) of ours) chest={}"
                        + " elapsedTicks={} sinceLastClickMs={}", how, chestClicks, AutoPuzzleUtil.fmt(finishChest),
                nowTick() - finishStageStartTick,
                lastChestClickMs == 0L ? "none" : String.valueOf(System.currentTimeMillis() - lastChestClickMs));
        ModChat.log(AutoPuzzlesFeature.CHAT, ModChat.text("Teleport Maze: opened the "), ModChat.good("secret chest"),
                ModChat.text("."));
        stop(client);
        finishStage = FinishStage.STEP_ON_END_PAD;
        finishLastPos = null;
        finishStageStartTick = nowTick();
        finishStageStartMs = System.currentTimeMillis();
        finishStageLag = com.killer560.hub.util.ServerLag.mark();
    }

    /** Whether his feet are inside the center chamber. */
    private static boolean inCentreCell(LocalPlayer player, int[] cr) {
        BlockPos rel = PuzzleCoords.relative(player.blockPosition(), cr);
        return rel.getX() >= CENTRE_MIN_RELATIVE[0] && rel.getX() <= CENTRE_MAX_RELATIVE[0]
                && rel.getZ() >= CENTRE_MIN_RELATIVE[2] && rel.getZ() <= CENTRE_MAX_RELATIVE[2];
    }

    /**
     * Clicks the chest in the center cell from the first spot in reach, again every {@link #CHEST_RECLICK_MS}, and waits for
     * the answer beside the end pad ({@link #steer}). Gives up, and says why, after {@link #CHEST_TIMEOUT_MS}.
     */
    private static void tickChest(Minecraft client, LocalPlayer player, int[] cr) {
        if (com.killer560.hub.util.ServerLag.serverMsSince(finishStageStartMs, finishStageLag) > CHEST_TIMEOUT_MS) {
            String why = finishChest == null ? "no chest was found in the center cell"
                    : chestClicks == 0 ? "the chest at " + AutoPuzzleUtil.fmt(finishChest) + " never came in reach"
                    : "the server never answered " + chestClicks + " click(s) on the chest at "
                    + AutoPuzzleUtil.fmt(finishChest);
            LOGGER.info("[AutoPuzzles] TeleportMaze: chest click not confirmed after {}ms - {} - stopped:"
                            + " at {} elapsedTicks={}", CHEST_TIMEOUT_MS, why,
                    AutoPuzzleUtil.fmt(player.blockPosition()), nowTick() - finishStageStartTick);
            ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Teleport Maze: "),
                    ModChat.bad("the chest click was never confirmed"), ModChat.text(" - stopped."));
            finishStage = FinishStage.GAVE_UP;
            giveUp(client, player);
            return;
        }
        if (cr != null && !inCentreCell(player, cr)) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: sent out before the chest answered {} click(s) - now at {}, walking out"
                            + " elapsedTicks={}", chestClicks, AutoPuzzleUtil.fmt(player.blockPosition()),
                    nowTick() - finishStageStartTick);
            walkOut(client);
            return;
        }
        if (finishChest == null && cr != null) {
            List<BlockPos> chests = AutoPuzzleUtil.chestsInRoom(client.level, cr,
                    CENTRE_MIN_RELATIVE[0], CENTRE_MIN_RELATIVE[1], CENTRE_MIN_RELATIVE[2],
                    CENTRE_MAX_RELATIVE[0], CENTRE_MAX_RELATIVE[1], CENTRE_MAX_RELATIVE[2]);
            if (chests != null && !chests.isEmpty()) {
                Vec3 feet = player.position();
                BlockPos nearest = null;
                for (BlockPos c : chests) {
                    if (nearest == null || feet.distanceToSqr(Vec3.atCenterOf(c))
                            < feet.distanceToSqr(Vec3.atCenterOf(nearest))) {
                        nearest = c;
                    }
                }
                finishChest = nearest;
                LOGGER.info("[AutoPuzzles] TeleportMaze: the chest is at {} ({} chest(s) in the center cell, nearest"
                                + " picked), clicked from {} tick={}",
                        AutoPuzzleUtil.fmt(finishChest), chests.size(), AutoPuzzleUtil.fmt(player.blockPosition()),
                        nowTick());
            }
        }
        if (finishChest == null || cr == null) {
            if (!chestMissingLogged) {
                chestMissingLogged = true;
                LOGGER.info("[AutoPuzzles] TeleportMaze: no chest seen in the center cell yet - waiting ({}) tick={}",
                        cr == null ? "room rotation not known" : "scan found none or chunks not loaded", nowTick());
            }
            stop(client);
            return;
        }
        double distSq = chestDistanceSq(player.getEyePosition());
        long now = System.currentTimeMillis();
        {
            // Logging only: why no click goes this tick (the gate's own refusal is logged by AutoPuzzleUtil).
            String holdKey = distSq > AURA_REACH_SQ ? "reach" : player.isShiftKeyDown() ? "sneaking"
                    : chestClicks >= MAX_CHEST_CLICKS ? "clicksUsed" : null;
            String hold = holdKey == null ? null : switch (holdKey) {
                case "reach" -> "out of reach";
                case "sneaking" -> "sneaking";
                default -> "all " + MAX_CHEST_CLICKS + " clicks used, waiting for the answer";
            };
            if (hold != null) {
                logHeld("chest:" + holdKey, "no chest click: " + hold + " - boxDist="
                        + String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)) + " reach="
                        + String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(AURA_REACH_SQ)) + " clicks="
                        + chestClicks + " elapsedTicks=" + (nowTick() - finishStageStartTick));
            }
        }
        if (distSq <= AURA_REACH_SQ && !player.isShiftKeyDown()
                && chestClicks < MAX_CHEST_CLICKS && now - lastChestClickMs >= CHEST_RECLICK_MS
                && AutoPuzzleUtil.gateWorldClick(client, finishChest, AutoPuzzleUtil.freshClick())) {
            int windowsBefore = com.killer560.hub.util.ChestWindows.count();
            if (AutoPuzzleUtil.interactBlock(client, finishChest)) {
                OWN_CLICK.arm(windowsBefore);
                chestClicks++;
                lastChestClickMs = now;
                LOGGER.info("[AutoPuzzles] TeleportMaze: clicked the chest at {} (click {}), waiting for the server",
                        AutoPuzzleUtil.fmt(finishChest), chestClicks);
            } else {
                LOGGER.warn("[AutoPuzzles] TeleportMaze: no clickable shape at {}", AutoPuzzleUtil.fmt(finishChest));
            }
        }
        boolean due = chestClicks < MAX_CHEST_CLICKS && now - lastChestClickMs >= CHEST_RECLICK_MS;
        if (due) {
            // Never in a click's own tick: the movement packet after it has to report the look the click was made with.
            float[] dir = AutoPuzzleUtil.direction(player.getEyePosition(), Vec3.atCenterOf(finishChest));
            AutoPuzzleUtil.rotateCamera(player, dir[0], dir[1]);
        }
        steerEndPad(client, player, cr, false, due);
    }

    private static void steerEndPad(Minecraft client, LocalPlayer player, int[] cr, boolean onto, boolean click) {
        int[] rel = END_PAD_RELATIVE;
        steer(client, player, PuzzleCoords.real(rel[0], rel[1], rel[2], cr), PuzzleCoords.real(rel[0], rel[1], rel[2] + 1, cr),
                onto, click);
    }

    /**
     * Holds the movement keys, the look left alone, that bring him to rest nearest to where he should stand at a pad: on its
     * {@code block} ({@code onto}), or right beside it on {@code side}'s side and never coasting into it. {@code click}: a click
     * on the chest is due, so being in its reach next tick comes before that spot.
     */
    private static void steer(Minecraft client, LocalPlayer player, BlockPos block, BlockPos side, boolean onto, boolean click) {
        Vec3 pad = Vec3.atBottomCenterOf(block);
        Vec3 in = Vec3.atBottomCenterOf(side).subtract(pad);
        Vec3 at = player.position().subtract(pad);
        Vec3 speed = player.getDeltaMovement();
        boolean ground = player.onGround();
        double best = Double.MAX_VALUE;
        int bestAhead = 0;
        int bestLeft = 0;
        for (int ahead : KEY_WAYS) {
            for (int left : KEY_WAYS) {
                // Vanilla's own step: this tick's push on top of his speed, then 0.546 of it (block friction) every tick to rest.
                Vec3 step = push(player, ahead, left).add(speed.x, 0.0, speed.z);
                Vec3 end = at.add(step);
                Vec3 coast = step.scale((ground ? 0.546 : 0.91) / (1.0 - 0.546));
                Vec3 rest = end.add(coast);
                // Its ticks on the block count for more than where it ends: a push is long at high speed, and a rest just beside
                // the block he should be on, or just on the one he should leave, can be the nearest there is.
                int on = 0;
                for (double t : COAST) {
                    Vec3 p = end.add(coast.scale(t));
                    on += (onto ? offStand(p, in) <= 0.0 : offPad(p) <= PAD_MARGIN) ? 1 : 0;
                }
                double cost;
                if (onto) {
                    cost = rest.subtract(in.scale(PAD_STAND)).horizontalDistance() + COAST.length - on + offStand(at, in);
                } else if (offPad(at) == 0.0) {
                    cost = rest.subtract(in.scale(PAD_LEAVE)).horizontalDistance() + on;
                } else if (on > 0) {
                    cost = 20.0 - rest.dot(in);
                } else {
                    // The first click is urgent; a reclick is judged by where he comes to rest, so no sprint carries him away.
                    boolean again = chestClicks > 0;
                    double far = click ? chestDistanceSq(player.getEyePosition().add(again ? step.add(coast) : step)) : 0.0;
                    cost = far > (again ? REST_REACH_SQ : AURA_REACH_SQ) ? 10.0 + Math.sqrt(far) : offPad(rest);
                }
                if (cost < best - 1.0E-9) {
                    best = cost;
                    bestAhead = ahead;
                    bestLeft = left;
                }
            }
        }
        hold(client, bestAhead, bestLeft);
        walking = true;
    }

    /**
     * To the chest's box along the look at its middle, as the click's turn measures it. By its nearest corner he could come to
     * rest where that counted as in reach and the turn never did: no click ever went.
     */
    private static double chestDistanceSq(Vec3 eye) {
        double d = com.killer560.hub.util.BlockHits.entry(new net.minecraft.world.phys.AABB(finishChest), eye,
                Vec3.atCenterOf(finishChest).subtract(eye).normalize());
        return d * d;
    }

    /** What the keys (see {@link #hold}) add to his speed this tick. */
    private static Vec3 push(LocalPlayer player, int ahead, int left) {
        double walk = player.getAttributeValue(Attributes.MOVEMENT_SPEED) / (player.isSprinting() ? 1.3 : 1.0);
        double yaw = Math.toRadians(player.getYRot());
        double push = (player.onGround() ? walk * (ahead > 0 ? 1.3 : 1.0) : ahead > 0 ? 0.026 : 0.02)
                * (ahead == 0 || left == 0 ? 0.98 : Math.sqrt(0.5));
        return new Vec3(push * (left * Math.cos(yaw) - ahead * Math.sin(yaw)), 0.0,
                push * (ahead * Math.cos(yaw) + left * Math.sin(yaw)));
    }

    /** {@link #offPad} for standing on the end pad: the strip against the higher block behind it counts as off too. */
    private static double offStand(Vec3 at, Vec3 in) {
        return offPad(at) + Math.max(-at.dot(in) - PAD_BEHIND, 0.0);
    }

    /** How far {@code at}, counted from a pad's middle, lies outside the pad's block; 0 inside it. */
    private static double offPad(Vec3 at) {
        return Math.hypot(Math.max(Math.abs(at.x) - 0.5, 0.0), Math.max(Math.abs(at.z) - 0.5, 0.0));
    }

    /** The movement keys: {@code ahead} 1 forward (sprinting) and -1 back, {@code left} 1 left and -1 right, 0 neither. */
    private static void hold(Minecraft client, int ahead, int left) {
        forward(client, ahead > 0);
        client.options.keyDown.setDown(ahead < 0);
        client.options.keyLeft.setDown(left > 0);
        client.options.keyRight.setDown(left < 0);
    }

    /** Sent out of the last cell: on to the door. */
    private static void walkOut(Minecraft client) {
        stop(client);
        finishStage = FinishStage.WALK_OUT;
        finishStageStartTick = nowTick();
        finishStageStartMs = System.currentTimeMillis();
        finishStageLag = com.killer560.hub.util.ServerLag.mark();
    }

    /** Steps onto the end pad and stands there until it sends him out (the server checks four times a second). */
    private static void stepOnEndPad(Minecraft client, LocalPlayer player, int[] cr) {
        BlockPos pad = cr == null ? null
                : PuzzleCoords.real(END_PAD_RELATIVE[0], END_PAD_RELATIVE[1], END_PAD_RELATIVE[2], cr);
        // A jump of more than a block and a half in one tick is the pad's teleport, however near the pad it lands: the exit can
        // land six blocks back in the room, and the walk toward the pad then ran him back in.
        Vec3 here = player.position();
        boolean jumped = finishLastPos != null && here.distanceTo(finishLastPos) > 1.5;
        finishLastPos = here;
        boolean sentOut = pad == null || jumped || here.distanceToSqr(Vec3.atCenterOf(pad)) > SENT_OUT_SQ;
        if (sentOut) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: the end pad sent me out ({}) - now at {}, walking out"
                            + " elapsedTicks={}", pad == null ? "room rotation not known, assumed" : "teleported",
                    AutoPuzzleUtil.fmt(player.blockPosition()), nowTick() - finishStageStartTick);
            walkOut(client);
            return;
        }
        // The pad may not fire: after PAD_RETRY_AFTER ticks with no teleport, cycle 6 ticks off it, then on again, until a
        // teleport is seen.
        long waited = nowTick() - finishStageStartTick;
        int phase = waited < PAD_RETRY_AFTER ? -1 : (int) ((waited - PAD_RETRY_AFTER) % 26);
        boolean back = phase >= 0 && phase < 6;
        if (phase == 0) {
            LOGGER.warn("[AutoPuzzles] TeleportMaze: the end pad has not sent me out after {} ticks - stepping off and back on"
                            + " (at {}, dist {})", waited, AutoPuzzleUtil.fmt(player.blockPosition()),
                    String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(player.position().distanceToSqr(Vec3.atCenterOf(pad)))));
        }
        offEndPad |= offPad(here.subtract(Vec3.atBottomCenterOf(pad))) > 0.0;
        steerEndPad(client, player, cr, offEndPad && !back, false);
    }

    /** Rotates the camera toward {@code target} and holds forward until close, same primitive as the normal
     *  pad-to-pad walk above. @return true once this leg is over (arrived, no known target, or timed out) -
     *  callers must check {@code finishStage} afterward since a timeout still advances it. */
    private static boolean walkFinishLeg(Minecraft client, LocalPlayer player, BlockPos target, FinishStage nextStage, String label) {
        if (target == null) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: walk to {} skipped - its spot is not known (room rotation or"
                    + " override missing), next stage {} tick={}", label, nextStage, nowTick());
            finishStage = nextStage;
            finishStageStartTick = nowTick();
            finishStageStartMs = System.currentTimeMillis();
            finishStageLag = com.killer560.hub.util.ServerLag.mark();
            forward(client, false);
            walking = false;
            return true;
        }
        double distSq = player.position().distanceToSqr(Vec3.atCenterOf(target));
        if (distSq < ARRIVE_SQ) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: reached {} at {} (dist {}) - next stage {} elapsedTicks={}", label,
                    AutoPuzzleUtil.fmt(target), String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)),
                    nextStage, nowTick() - finishStageStartTick);
            forward(client, false);
            walking = false;
            finishStageStartTick = nowTick();
            finishStage = nextStage;
            finishStageStartMs = System.currentTimeMillis();
            finishStageLag = com.killer560.hub.util.ServerLag.mark();
            return true;
        }
        if (com.killer560.hub.util.ServerLag.serverMsSince(finishStageStartMs, finishStageLag) > FINISH_WALK_TIMEOUT_MS) {
            LOGGER.warn("[AutoPuzzles] TeleportMaze: walk to {} timed out - continuing anyway: target={} dist={}"
                            + " elapsedTicks={}", label, AutoPuzzleUtil.fmt(target),
                    String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)), nowTick() - finishStageStartTick);
            forward(client, false);
            walking = false;
            finishStageStartTick = nowTick();
            finishStage = nextStage;
            finishStageStartMs = System.currentTimeMillis();
            finishStageLag = com.killer560.hub.util.ServerLag.mark();
            return true;
        }
        walking = true;
        if (WALK.leadsTo(target.above()) && WALK.tick(client)) {
            return false;   // planned by giveUp: from anywhere in the entrance, not only straight ahead of the door
        }
        float[] dir = AutoPuzzleUtil.direction(player.getEyePosition(), Vec3.atCenterOf(target));
        AutoPuzzleUtil.rotateCamera(player, dir[0], dir[1]);
        forward(client, true);
        return false;
    }

    /** Why the last {@link #getPad} chose its pad, for the walking line. */
    private static String padReason = "";

    /**
     * The next pad, from {@link MazeRoute} over what this visit has learned (visited pads, exit candidates, best pad and
     * the links its teleports showed); see MazeRoute.
     */
    private static BlockPos getPad(Vec3 pos) {
        List<BlockPos> pads = new ArrayList<>(TeleportMazeSolverFeature.getTpPads());
        BlockPos currentPad = TeleportMazeSolverFeature.nearestPad(pos);
        int current = pads.indexOf(currentPad);
        if (current < 0) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: pad pick: not standing on a known pad (nearest {} of {} known) -"
                    + " no pick", AutoPuzzleUtil.fmt(currentPad), pads.size());
            return null;
        }
        int[][] xz = new int[pads.size()][];
        int[] cellOf = new int[pads.size()];
        java.util.Map<BlockPos, Integer> index = new java.util.HashMap<>();
        for (int i = 0; i < pads.size(); i++) {
            xz[i] = new int[]{pads.get(i).getX(), pads.get(i).getZ()};
            index.put(pads.get(i), i);
            cellOf[i] = -1;
        }
        List<Set<BlockPos>> cells = TeleportMazeSolverFeature.getRealCells();
        for (int c = 0; c < cells.size(); c++) {
            for (BlockPos p : cells.get(c)) {
                Integer i = index.get(p);
                if (i != null) {
                    cellOf[i] = c;
                }
            }
        }
        java.util.Map<Integer, Integer> links = new java.util.HashMap<>();
        TeleportMazeSolverFeature.getLinks().forEach((from, to) -> {
            Integer a = index.get(from);
            Integer b = index.get(to);
            if (a != null && b != null) {
                links.put(a, b);
            }
        });
        Set<Integer> visited = new java.util.HashSet<>();
        for (BlockPos p : TeleportMazeSolverFeature.getVisited()) {
            Integer i = index.get(p);
            if (i != null) {
                visited.add(i);
            }
        }
        Set<Integer> candidates = new java.util.LinkedHashSet<>();
        for (BlockPos p : TeleportMazeSolverFeature.getCorrectPortals()) {
            Integer i = index.get(p);
            if (i != null) {
                candidates.add(i);
            }
        }
        BlockPos bestPos = TeleportMazeSolverFeature.getBest();
        Integer best = bestPos == null ? null : index.get(bestPos);
        MazeRoute.Choice choice = MazeRoute.choose(current, xz, cellOf, links, visited, candidates,
                best == null ? -1 : best);
        if (choice == null) {
            LOGGER.info("[AutoPuzzles] TeleportMaze: pad pick: none from {} (cell {}) - pads={} visited={} links={}"
                            + " exitCandidates={} best={}", AutoPuzzleUtil.fmt(currentPad), cellOf[current], pads.size(),
                    visited.size(), links.size(), candidates.size(), best == null ? "none" : AutoPuzzleUtil.fmt(bestPos));
            return null;
        }
        LOGGER.info("[AutoPuzzles] TeleportMaze: pad pick: {} from {} (cell {} -> {}) - {}; visited={} links={}"
                        + " exitCandidates={} best={}", AutoPuzzleUtil.fmt(pads.get(choice.pad())),
                AutoPuzzleUtil.fmt(currentPad), cellOf[current], cellOf[choice.pad()], choice.reason(), visited.size(),
                links.size(), candidates.size(), best == null ? "none" : AutoPuzzleUtil.fmt(bestPos));
        padReason = choice.reason();
        return pads.get(choice.pad());
    }

    private static void stop(Minecraft client) {
        startWalking = false;
        if (walking) {
            hold(client, 0, 0);
            walking = false;
        }
    }

    /** testkit (a Grim session, no room): our chest click on {@code pos} as the puzzle sends it, arming the window close. */
    static boolean ownClickForTest(net.minecraft.core.BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        int before = com.killer560.hub.util.ChestWindows.count();
        if (!AutoPuzzleUtil.gateWorldClick(client, pos) || !AutoPuzzleUtil.interactBlock(client, pos)) {
            return false;
        }
        OWN_CLICK.arm(before);
        return true;
    }

    /** testkit: one tick of the window close, at START where the autos run. */
    static boolean closeTickForTest() {
        return OWN_CLICK.tick(Minecraft.getInstance());
    }

    private static void reset(Minecraft client) {
        stop(client);
        entranceTried = false;
        entranceWait = null;
        idleTicks = 0;
        disengage();
        lastYaw = Float.NaN;
        lastPitch = Float.NaN;
        lastSeq = -1;
        hops = 0;
        finishStage = FinishStage.NONE;
        leavingUndone = false;
        finishStageStartMs = 0L;
        finishChest = null;
        chestClicks = 0;
        lastChestClickMs = 0L;
        chestMissingLogged = false;
    }
}
