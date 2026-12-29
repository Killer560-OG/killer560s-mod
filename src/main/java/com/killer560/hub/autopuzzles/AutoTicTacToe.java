package com.killer560.hub.autopuzzles;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.puzzlesolvers.TicTacToeSolverConfig;
import com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.TicTacToeSecret;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;

/**
 * Auto Tic Tac Toe: whenever the solver has a best move within reach (eye distance squared &lt;= 30) it interacts that
 * board cell, at most 3 attempts per move, never while sneaking or with a screen open. Only a retry of the same square
 * waits 500 ms. It etherwarps onto the block in front of the board ({@link #boardSpot}) and ends when the game is over
 * ({@link TicTacToeSolverFeature#isGameOver}).
 * <p>
 * Optional "Grab Secret" ({@link AutoPuzzlesConfig#isTicTacToeAuraChestEnabled()}, default off): after a placement, while
 * the computer thinks, one etherwarp next to the room's secret chest, Secret Aura's click on it and one etherwarp back;
 * clicking then resumes. Where a lever by the board shuts the chest away ({@link TicTacToeSecret}) the lever goes first
 * and he plays on until its door is open. With the game over he leaves from the chest.
 */
public final class AutoTicTacToe {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String ROOM = "Tic Tac Toe";
    /** Measured block reach, squared - was 30.0 (5.48 blocks) to the center. */
    private static final double REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;
    private static final long CLICK_GAP_MS = 500L;
    /** Ticks his last square's answer (the board read as over) may take, under {@link #CLICK_GAP_MS}: a retry goes unsneaked. */
    private static final int LAST_MOVE_ANSWER_TICKS = 8;
    private static final int MAX_ATTEMPTS = 3;
    /** The measured block reach, squared - was 36.0 (6.0 blocks) measured to the center. */
    private static final double AURA_REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;
    private static final long WALK_TIMEOUT_MS = 15_000L;
    private static final int MAX_AURA_ATTEMPTS = 3;
    /** AutoClearUtils' own "Tic Tac Toe" room spot - the interior standing spot, not a guess. */
    private static final int[] ROOM_SPOT_RELATIVE = AutoClearUtils.roomOverride(ROOM);

    private static final AutoGuard GUARD = new AutoGuard("Auto Tic Tac Toe", "Tic Tac Toe Solver");
    /** Held while one of this auto's own warps turns him (see {@link FreeCam}). */
    private static final FreeCam CAMERA = new FreeCam("TicTacToe");
    /** This auto's own etherwarps: onto the board spot, next to the secret, and back. */
    private static final AutoReposition WARP = new AutoReposition("TicTacToe", CAMERA);
    /** Every board square within this of his standing eye's box distance - a little inside the 4.5 limit. */
    private static final double BOARD_REACH = 4.2;
    /**
     * From where Secret Aura takes the secret chest: its rule exactly (standing eye to the chest's box within his Aura
     * Range, capped at 4.5, no line-of-sight test), less a hair for where the landing settles.
     */
    private static double chestSpotReach() {
        double max = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH;
        // The lever is in reach from the board: no trip nearer to it for the sake of a short Aura Range.
        return (chestStage == ChestStage.LEVER ? max
                : Math.min(com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().getAuraRange(), max)) - 0.05;
    }

    private static double boxDistance(LocalPlayer player, BlockPos pos) {
        return Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), pos));
    }
    /** Ticks Secret Aura gets for the lever or the chest once he stands in reach of it, before the auto clicks it itself; and a click of the auto's gets for its answer. */
    private static final int AURA_TICKS = 10;
    /** The computer replies about 62 ticks after his square and the trip to the chest and back takes about 20: started later than this it would hold up his next one. */
    private static final int TRIP_BY_TICKS = 36;
    /** The door is gone some 25 ticks after its lever; not open by now, the chest is tried as it stands. */
    private static final long DOOR_TIMEOUT_MS = 3_000L;
    /** A chest that is only there while he is near it comes within a few ticks. */
    private static final long CHEST_APPEARS_MS = 1_000L;
    /** The chest's window shows within this of its packet. */
    private static final long CHEST_WINDOW_MS = 500L;

    private static BlockPos attemptPos = null;
    private static int attempts = 0;
    /** The solver's move as last seen, and the square last clicked: a click on the same square again is a retry. */
    private static BlockPos seenBest = null;
    private static BlockPos lastClickedPos = null;
    private static long lastClickMs = 0L;
    private static boolean wasInRoom = false;
    private static boolean roomSpotAttempted = false;
    private static int totalPlaced = 0;
    /** The client tick of the last square clicked this visit, -1 before any ({@link #replyWaitTicks}). */
    private static long lastClickTick = -1L;
    private static long walkTripClick = -1L;
    /** The room's secret chest trip is over on this floor: a visit after leaving mid-game does not walk to it again. */
    private static boolean chestDoneThisFloor = false;
    /** One attempt per room visit, so a board that reads as finished for many ticks queues a single walk. */
    /** {@link AutoPuzzleActivity#ended} has gone for this visit's finished game. */
    private static boolean endedSent = false;
    /** The square of his last move while the end sent with its click is unanswered (the server takes the button away), else null. */
    private static BlockPos lastMove = null;
    /** The end went with his last move's click on this floor: a later visit that finds the game over ends at once. */
    private static boolean endedOnClick = false;

    /** LEVER: the lever that shuts the chest away. DOOR: it is down and its door still in the way, he plays on meanwhile. */
    private enum ChestStage { NONE, LEVER, DOOR, WALK_TO_CHEST, AURA, WALK_BACK, DONE }

    private static ChestStage chestStage = ChestStage.NONE;
    private static BlockPos chestReal = null;
    private static long chestLegStartMs = 0L;
    private static int chestAuraAttempts = 0;
    private static boolean noChestWarned = false;
    private static boolean chestMapOffWarned = false;

    private AutoTicTacToe() {
    }

    /** The secret has him: the board waits. */
    private static boolean onTrip() {
        return chestStage != ChestStage.NONE && chestStage != ChestStage.DOOR && chestStage != ChestStage.DONE;
    }

    private static boolean gameOver() {
        char tab = com.killer560.hub.scorecalc.ScoreCalculatorFeature.puzzleState(ROOM);
        return TicTacToeSolverFeature.isGameOver() || tab == '✔' || tab == '✖';
    }

    static void levelChanged() {
        GUARD.levelChanged();
        reset();
        chestDoneThisFloor = false;
        lastMove = null;
        endedOnClick = false;
    }

    /** The server took his last move: its button is gone. */
    private static boolean lastMoveTaken() {
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        return level != null && lastMove != null
                && !(level.getBlockState(lastMove).getBlock() instanceof net.minecraft.world.level.block.ButtonBlock);
    }

    static void tick(Minecraft client, String roomName) {
        BlockPos best = TicTacToeSolverFeature.getBestMove();
        GUARD.observe(best == null);
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        if (!cfg.isAutoTicTacToeEnabled() || !ROOM.equals(roomName)) {
            if (wasInRoom) {
                LOGGER.info("[AutoPuzzles] TicTacToe: visit over ({}) after {} tick(s): {} placed, chest stage {},"
                                + " game over sent={}", !cfg.isAutoTicTacToeEnabled() ? "switched off" : "left the room",
                        sinceVisit(), totalPlaced, chestStage, endedSent);
                reset();
                GUARD.leftRoom();
            }
            wasInRoom = false;
            return;
        }
        if (!wasInRoom) {
            visitStartTick = com.killer560.hub.util.SessionRecorderSink.tick();
            LOGGER.info("[AutoPuzzles] TicTacToe: entered the room with the auto on - solver move {}, grab secret {},"
                            + " reposition {} (tick {})", best == null ? "none" : AutoPuzzleUtil.fmt(best),
                    cfg.isTicTacToeAuraChestEnabled(), cfg.isEtherwarpReposition(),
                    visitStartTick);
        }
        wasInRoom = true;
        boolean gameOver = gameOver();
        if (approaching || onTrip() || gameOver && chestStage == ChestStage.DOOR) {
            AutoPuzzleActivity.note("Tic Tac Toe");
        }
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        CAMERA.keep(client.player);
        // The grabbed secret's window, closed ahead of the next warp: it shows a tick after its packet was counted, and open it refuses every use.
        if ((chestStage == ChestStage.WALK_BACK || chestStage == ChestStage.DONE
                && System.currentTimeMillis() - chestLegStartMs < CHEST_WINDOW_MS)
                && com.killer560.hub.util.ChestWindows.closeOwn(client)) {
            return;
        }
        if (WARP.isActive()) {
            WARP.tick(client);
            if (WARP.isActive()) {
                AutoPuzzleActivity.note("Tic Tac Toe");
                return;
            }
            // Landed this tick. Onto the board spot with a move to make: the body turns onto it now and the click goes next tick.
            // Anywhere else (by the secret, where Secret Aura turns on its own) the camera goes back now, so a hold of ours is not
            // read as somebody else turning him.
            boolean onBoard = !onTrip() || chestStage == ChestStage.WALK_BACK;
            if (onBoard && best != null && com.killer560.hub.util.BlockHits.boxDistanceSq(new Vec3(client.player.getX(),
                    client.player.getY() + AutoPuzzleUtil.EYE_STANDING, client.player.getZ()), best) <= REACH_SQ) {
                LOGGER.info("[AutoPuzzles] TicTacToe: warp landed at {} (stage {}) - turning the body onto move {}, click"
                                + " next tick (tick {})", AutoPuzzleUtil.fmt(client.player.blockPosition()), chestStage,
                        AutoPuzzleUtil.fmt(best), com.killer560.hub.util.SessionRecorderSink.tick());
                AutoPuzzleUtil.aimBodyAt(client.player, best, CAMERA);
            } else {
                LOGGER.info("[AutoPuzzles] TicTacToe: warp landed at {} (stage {}, move {}) - camera released (tick {})",
                        AutoPuzzleUtil.fmt(client.player.blockPosition()), chestStage,
                        best == null ? "none" : AutoPuzzleUtil.fmt(best), com.killer560.hub.util.SessionRecorderSink.tick());
                CAMERA.release(client.player);
            }
        }
        if (!roomSpotAttempted && cr != null && com.killer560.hub.util.ModScreens.automationMayRun(client) && !Activities.isRunning("mapwarps")) {
            // Right in front of the board: the standable block nearest the Interactive Map's spot from which every square is in
            // reach: one etherwarp of the auto's own when there is a line onto it, else the Interactive Map. Once per visit.
            if (allSquaresInReach(client.player.getEyePosition(), cr)) {
                roomSpotAttempted = true;
                LOGGER.info("[AutoPuzzles] TicTacToe: board spot not needed - every square already within {} of {}",
                        BOARD_REACH, AutoPuzzleUtil.fmt(client.player.blockPosition()));
            } else {
                BlockPos spot = boardSpot(client, cr);
                if (spot == null || AutoPuzzleUtil.at(client.player, spot)) {
                    roomSpotAttempted = true;
                    LOGGER.info("[AutoPuzzles] TicTacToe: board spot {} - {}", spot == null ? "none" : AutoPuzzleUtil.fmt(spot),
                            spot == null ? "no standable block has every square in reach" : "already standing on it");
                } else if (AutoPuzzlesConfig.getInstance().isEtherwarpReposition()
                        && AutoPuzzleUtil.etherwarpAim(client.level, client.player, spot) != null
                        && WARP.start(client, spot, false, false, false)) {
                    roomSpotAttempted = true;
                    LOGGER.info("[AutoPuzzles] TicTacToe: etherwarping in front of the board onto {}",
                            AutoPuzzleUtil.fmt(spot));
                    return;
                } else {
                    // Pathing or the Interactive Map off (nothing else refuses with no path running): once only.
                    roomSpotAttempted = true;
                    if (AutoPuzzleUtil.pathIfMapOn(spot, null, true)) {
                        LOGGER.info("[AutoPuzzles] TicTacToe: Interactive Map to {} in front of the board",
                                AutoPuzzleUtil.fmt(spot));
                    } else {
                        LOGGER.info("[AutoPuzzles] TicTacToe: no way to the board spot {} - reposition {}, and pathing /"
                                        + " the Interactive Map refused; staying at {}", AutoPuzzleUtil.fmt(spot),
                                AutoPuzzlesConfig.getInstance().isEtherwarpReposition() ? "had no line or did not start"
                                        : "is off", AutoPuzzleUtil.fmt(client.player.blockPosition()));
                    }
                }
            }
        }
        if (onTrip()) {
            stopApproach(client, "the chest trip");
            tickChest(client, client.player, cr);
            if (onTrip()) {
                return; // the click logic below waits its turn until the side trip is over
            }
        }
        if (Activities.isRunning("mapwarps")) {
            stopApproach(client, "the Interactive Map is moving him");
            return; // walking (room spot, or our own chest trip's ClearExecutor leg)
        }
        if (lastMove != null) {
            if (!lastMoveTaken() && AutoPuzzleActivity.endPending()) {
                return; // the end is sent: nothing more goes out here until the answer, or until the end is taken back
            }
            endedSent = endedSent && lastMoveTaken();
            lastMove = null;
        }
        if (gameOver && (totalPlaced > 0 || endedOnClick) && !endedSent && chestStage != ChestStage.DOOR && !WARP.isActive() && !approaching) {
            // The game is over and nothing of ours is left (the secret trip is over - its stages return above): Auto Secret and Autopilot carry on now, not 40 ticks later.
            endedSent = true;
            CAMERA.release(client.player);
            AutoPuzzleActivity.ended();
            LOGGER.info("[AutoPuzzles] TicTacToe: game over ({}, tab '{}') - done after {} tick(s), {} placed",
                    TicTacToeSolverFeature.isGameOver() ? "board" : "tab list",
                    com.killer560.hub.scorecalc.ScoreCalculatorFeature.puzzleState(ROOM), sinceVisit(), totalPlaced);
        }
        if (approaching && best == null) {
            stopApproach(client, "no move left");
        }
        if (chestStage == ChestStage.DOOR && best == null && (gameOver
                || com.killer560.hub.util.SessionRecorderSink.tick() - lastClickTick <= TRIP_BY_TICKS
                && !walkTrip(client, client.player, cr))) {
            grab(client, client.player, cr, "its door is open");
            if (onTrip()) {
                return;
            }
        }
        if (!GUARD.solverOn(TicTacToeSolverConfig.getInstance().isEnabled()) || best == null || !GUARD.fresh()) {
            hold(!TicTacToeSolverConfig.getInstance().isEnabled() ? "Tic Tac Toe Solver is off"
                    : best == null ? (gameOver ? "game over, no move" : "no move from the solver (computer's turn or no board)")
                    : "the guard holds it (solver data predates this world, or not trusted yet)");
            return;
        }
        LocalPlayer player = client.player;
        long now = System.currentTimeMillis();
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client) || player.isShiftKeyDown()) {
            hold((com.killer560.hub.util.ModScreens.blocksAutomation(client) ? "a screen is open" : "sneaking") + " - move " + AutoPuzzleUtil.fmt(best)
                    + " waits");
            if (approaching) {
                stopApproach(client, com.killer560.hub.util.ModScreens.blocksAutomation(client) ? "a screen opened" : "sneaking");
            }
            if (!com.killer560.hub.util.ModScreens.blocksAutomation(client)
                    && com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), best) <= REACH_SQ) {
                AutoPuzzleUtil.aimBodyAt(player, best, CAMERA); // heard with the sneak's release
            }
            return;
        }
        if (!java.util.Objects.equals(best, seenBest)) {
            // A new move (the computer replied, or a new round): a fresh problem - no retry gap, a fresh set of attempts.
            LOGGER.info("[AutoPuzzles] TicTacToe: solver move {} -> {} ({} placed so far, {} tick(s) into the visit)",
                    seenBest == null ? "none" : AutoPuzzleUtil.fmt(seenBest), AutoPuzzleUtil.fmt(best), totalPlaced,
                    sinceVisit());
            loggedHold = null;
            loggedWait = null;
            seenBest = best;
            lastClickedPos = null;
            attemptPos = best;
            attempts = 0;
        }
        // CLICK_GAP_MS paces a RETRY of the same square only (the reference re-clicks every 500 ms until the board changes). A new
        // move goes the tick it is read: main held every move 500 ms after the last click, which on Hypixel (a reply a
        // second or two later) was mostly hidden and in the sim (a reply 5 ticks later) never was.
        boolean retry = best.equals(lastClickedPos);
        if (retry && client.level.getBlockState(best).isAir()) {
            return; // the click was taken (its button is gone): the mark is on its way
        }
        if (retry && now - lastClickMs < CLICK_GAP_MS && !approaching) {
            LOGGER.debug("[AutoPuzzles] TicTacToe: retry gap on {}: {} of {} ms", best, now - lastClickMs, CLICK_GAP_MS);
            return;
        }
        // To the BOX, matching the limit - see the note in AutoWater.
        if (com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), best) > REACH_SQ) {
            if (approach(client, player, best)) {
                return; // walking closer
            }
            // approach() already named "pathing is off"; a second waitFor here would alternate with it every tick.
            if (AutoPuzzlesConfig.getInstance().isAutoPuzzlePathingEnabled()) waitFor("next move " + AutoPuzzleUtil.fmt(best) + " is out of reach from "
                    + AutoPuzzleUtil.fmt(player.blockPosition()) + String.format(java.util.Locale.US, " (%.2f blocks)",
                    Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), best))));
            return;
        }
        if (approaching) {
            stopApproach(client, "the move at " + AutoPuzzleUtil.fmt(best) + " is in reach");
        }
        if (retry && now - lastClickMs < CLICK_GAP_MS) {
            LOGGER.debug("[AutoPuzzles] TicTacToe: retry gap on {} after the approach: {} of {} ms", best,
                    now - lastClickMs, CLICK_GAP_MS);
            return;
        }
        // Attempts reset on a new round as well as a new cell: the move changing at all (through "no move" while the computer
        // replies) means a different problem, not a retry. Comparing totalPlaced never worked, since every click moves it.
        if (attempts >= MAX_ATTEMPTS) {
            waitFor("used all " + MAX_ATTEMPTS + " clicks on " + AutoPuzzleUtil.fmt(best) + " and the board did not change");
            return;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, best, AutoPuzzleUtil.freshClick())) {
            hold("the action gate held the click on " + AutoPuzzleUtil.fmt(best) + " (or the body turned to it first)");
            return; // gate held this tick back (or the body was turned to it) - nothing burned, gap untouched
        }
        loggedHold = null;
        attempts++;
        lastClickMs = now;
        lastClickedPos = best;
        // The computer fills the ninth square with nobody there, so his last move's click is the last thing here. A retry waits for the board.
        boolean last = AutoPuzzleUtil.tripFollows() && !retry && !endedOnClick && TicTacToeSolverFeature.isLastMove() && !WARP.isActive()
                && (chestDoneThisFloor || !cfg.isTicTacToeAuraChestEnabled()) && AutoPuzzleUtil.handForLastClick(client, player);
        if (!AutoPuzzleUtil.interactBlock(client, best)) {
            LOGGER.warn("[AutoPuzzles] TicTacToe: no clickable shape at {} (state={})", best, client.level.getBlockState(best));
            attempts = MAX_ATTEMPTS;
            return;
        }
        totalPlaced++;
        lastClickTick = com.killer560.hub.util.SessionRecorderSink.tick();
        LOGGER.info("[AutoPuzzles] TicTacToe: clicked {} ({}) holding {}, attempt {}/{}{}, {} placed, box distance {}"
                        + " from {} (tick {}, {} tick(s) into the visit)", best,
                client.level.getBlockState(best),
                player.getMainHandItem().getHoverName().getString(), attempts, MAX_ATTEMPTS, retry ? " (retry)" : "",
                totalPlaced, String.format(java.util.Locale.ROOT, "%.2f",
                        Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), best))),
                AutoPuzzleUtil.fmt(player.blockPosition()), com.killer560.hub.util.SessionRecorderSink.tick(), sinceVisit());
        if (cfg.isTicTacToeAuraChestEnabled() && !chestDoneThisFloor) {
            // In this same tick: the warp toward the secret turns him and puts sneak down now, after the click, and its use
            // goes as soon as util/ClickGap lets it (the click's own tick reports the new look, so it is not read as the click's tail).
            grab(client, player, cr, "a move is placed");
        } else if (TicTacToeSolverFeature.isLastMove()) {
            AutoPuzzleActivity.lastClickSent(LAST_MOVE_ANSWER_TICKS);
        }
        if (!WARP.isActive()) {
            CAMERA.release(player); // a body readied for this click under the camera goes back under his view
        }
        if (last) {
            lastMove = best;
            endedSent = true;
            endedOnClick = true;
            AutoPuzzleActivity.endedPending(AutoTicTacToe::lastMoveTaken, AutoPuzzleUtil.answerWindow());
        }
    }

    /**
     * Walking closer to a move that is out of reach: the Interactive Map's spot (relative 11,68,16) does not reach the
     * whole board. Picks the nearest spot on his floor whose eye is within {@link #APPROACH_EYE} of the button's box and
     * walks it ({@link MazeWalk}) with camera and forward key only; no etherwarp, since an AOTV click would press a button.
     */
    private static final MazeWalk APPROACH = new MazeWalk();
    /** A little inside the 4.5 the server enforces, so the spot is still in reach after the walk's overshoot. */
    private static final double APPROACH_EYE = 4.0;
    private static final int MAX_APPROACHES = 3;
    private static boolean approaching = false;
    private static long approachStartMs = 0L;
    private static long approachTimeoutMs = 0L;
    private static BlockPos approachFor = null;
    private static int approachTries = 0;

    /** @return true while a walk toward {@code target} is running (the caller waits) */
    private static boolean approach(Minecraft client, LocalPlayer player, BlockPos target) {
        if (!target.equals(approachFor)) {
            if (approaching) {
                stopApproach(client, "the move changed");
            }
            approachFor = target;
            approachTries = 0;
        }
        if (approaching) {
            if (System.currentTimeMillis() - approachStartMs > approachTimeoutMs) {
                stopApproach(client, "timed out after " + approachTimeoutMs + " ms");
                return false;
            }
            if (AutoPuzzleUtil.userMoving(client)) { // puzzle-walks-takeover-1202: his own key ends the walk for good
                approachTries = MAX_APPROACHES;
                stopApproach(client, "he pressed a movement key");
                return false;
            }
            if (APPROACH.tick(client)) {
                return true;
            }
            stopApproach(client, "walk finished");
            return false;
        }
        if (!AutoPuzzlesConfig.getInstance().isAutoPuzzlePathingEnabled()) {
            waitFor("move " + AutoPuzzleUtil.fmt(target) + " is out of reach and auto-puzzle pathing is off");
            return false;
        }
        if (approachTries >= MAX_APPROACHES || !player.onGround()) {
            return false;
        }
        approachTries++;
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        BlockPos front = cr == null ? null : boardSpot(client, cr);
        if (approachTries == 1 && front != null && !AutoPuzzleUtil.at(player, front)
                && AutoPuzzlesConfig.getInstance().isEtherwarpReposition()
                && WARP.start(client, front, false, false, false)) {
            LOGGER.info("[AutoPuzzles] TicTacToe: move {} is out of reach - etherwarping in front of the board onto {}",
                    AutoPuzzleUtil.fmt(target), AutoPuzzleUtil.fmt(front));
            return true;
        }
        BlockPos spot = MazeWalk.planToSpot(client.level, player.position(), target, 6,
                eye -> com.killer560.hub.util.BlockHits.boxDistanceSq(eye, target) <= APPROACH_EYE * APPROACH_EYE,
                APPROACH);
        if (spot == null) {
            LOGGER.info("[AutoPuzzles] TicTacToe: move {} is out of reach and no walkable spot within {} blocks of it"
                    + " is in reach (try {}/{})", AutoPuzzleUtil.fmt(target), APPROACH_EYE, approachTries,
                    MAX_APPROACHES);
            return false;
        }
        approaching = true;
        approachStartMs = System.currentTimeMillis();
        approachTimeoutMs = 2000L + (long) (APPROACH.length(player.position()) / 3.5 * 1000.0);
        LOGGER.info("[AutoPuzzles] TicTacToe: move {} is out of reach - walking to {} ({} leg(s), {} blocks, try {}/{})",
                AutoPuzzleUtil.fmt(target), AutoPuzzleUtil.fmt(spot), APPROACH.legs(),
                String.format(java.util.Locale.US, "%.1f", APPROACH.length(player.position())), approachTries,
                MAX_APPROACHES);
        return APPROACH.tick(client);
    }

    private static void stopApproach(Minecraft client, String why) {
        if (!approaching) {
            return;
        }
        approaching = false;
        client.options.keyUp.setDown(false);
        LOGGER.info("[AutoPuzzles] TicTacToe: stopped walking - {}", why);
    }

    /** What the auto last said it was waiting for, so a reason is logged once per change. */
    private static String loggedWait = null;

    private static void waitFor(String why) {
        if (!why.equals(loggedWait)) {
            loggedWait = why;
            LOGGER.info("[AutoPuzzles] TicTacToe: waiting - {} (tick {})", why, com.killer560.hub.util.SessionRecorderSink.tick());
        }
    }

    /** The click-logic hold last logged (screen, sneak, gate), apart from {@link #loggedWait} for the same reason. */
    private static String loggedHold = null;

    private static void hold(String why) {
        if (!why.equals(loggedHold)) {
            loggedHold = why;
            LOGGER.info("[AutoPuzzles] TicTacToe: held - {} (tick {})", why, com.killer560.hub.util.SessionRecorderSink.tick());
        }
    }

    /** Tick this room visit began (first tick in the room with the auto on); -1 outside. */
    private static long visitStartTick = -1L;

    private static long sinceVisit() {
        return visitStartTick < 0 ? -1 : com.killer560.hub.util.SessionRecorderSink.tick() - visitStartTick;
    }

    /** Every board square within {@link #BOARD_REACH} of {@code eye}. */
    private static boolean allSquaresInReach(Vec3 eye, int[] cr) {
        for (int i = 0; i < 9; i++) {
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, TicTacToeSolverFeature.cellPos(i, cr))
                    > BOARD_REACH * BOARD_REACH) {
                return false;
            }
        }
        return true;
    }

    /**
     * The block in front of the board to stand on: standable, etherwarpable, every square within {@link #BOARD_REACH} of
     * both his standing and sneaking eye, nearest the Interactive Map's spot. One he can warp onto from here first; else null.
     */
    private static BlockPos boardSpot(Minecraft client, int[] cr) {
        List<BlockPos> squares = new java.util.ArrayList<>(9);
        for (int i = 0; i < 9; i++) {
            squares.add(TicTacToeSolverFeature.cellPos(i, cr));
        }
        Vec3 prefer = ROOM_SPOT_RELATIVE == null ? null : Vec3.atCenterOf(PuzzleCoords.real(ROOM_SPOT_RELATIVE[0],
                ROOM_SPOT_RELATIVE[1], ROOM_SPOT_RELATIVE[2], cr));
        List<BlockPos> spots = AutoPuzzleUtil.reachSpots(client, squares, BOARD_REACH, false, prefer);
        for (BlockPos b : spots) {
            if (AutoPuzzleUtil.at(client.player, b) || AutoPuzzleUtil.etherwarpAim(client.level, client.player, b) != null) {
                return b;
            }
        }
        return spots.isEmpty() ? null : spots.get(0);
    }

    // ---- grab the secret (chest side trip)
    // One etherwarp onto the nearest block with the chest in reach and in sight, Secret Aura's click (or this auto's own
    // when the aura will not take it), and one etherwarp back in front of the board. The chest block itself is not landable.

    private static int auraTicks = 0;
    /** Walking the last blocks to the secret (no warp line in reach of it). */
    private static boolean chestWalking = false;
    private static boolean walkTried = false;
    /** Two-warp detours taken on this leg (see {@link AutoPuzzleUtil#hopToward}). */
    private static int hops = 0;
    private static final java.util.Set<BlockPos> chestSpotsTried = new java.util.HashSet<>();
    /** {@code util/ChestWindows.count} as the chest stage began: a chest window in the AURA stage is the secret's, shown
     *  or not (Auto Close Chest cancels the screen, so the window check below never saw it). */
    private static int chestStageWindows = 0;

    /** The grab-secret hold last logged; reset on every stage change so each stage's first hold logs at once. */
    private static String loggedChestHold = null;

    private static void chestHold(String why) {
        if (!why.equals(loggedChestHold)) {
            loggedChestHold = why;
            LOGGER.info("[AutoPuzzles] TicTacToe: grab secret {} held - {} (tick {})", chestStage, why,
                    com.killer560.hub.util.SessionRecorderSink.tick());
        }
    }

    /** No warp reaches the chest: the walk takes about the whole computer turn, so it starts right after a square. */
    private static boolean walkTrip(Minecraft client, LocalPlayer player, int[] cr) {
        if (walkTripClick == lastClickTick) {
            return true;
        }
        // Not findChest: from the board a chest the server has not sent yet would read as taken.
        RoomEntry entry = DungeonModel.currentRoomEntry();
        List<RoomEntry.Pos> chests = entry == null || cr == null ? null : TicTacToeSecret.chests(entry, cr[0], cr[1], cr[2]);
        BlockPos chest = chestReal != null ? chestReal
                : chests == null || chests.isEmpty() ? null : PuzzleCoords.real(chests.get(0), cr);
        if (chest == null || boxDistance(player, chest) <= chestSpotReach()) {
            return false;
        }
        for (BlockPos spot : AutoPuzzleUtil.reachSpots(client, List.of(chest), chestSpotReach(), false,
                Vec3.atCenterOf(chest), true)) {
            if (AutoPuzzleUtil.etherwarpAim(client.level, player, spot) != null) {
                return false;
            }
        }
        walkTripClick = lastClickTick;
        return true;
    }

    /** On to the next step to the secret as its room stands now: the lever that shuts it away, that lever's door, or the chest. */
    private static void grab(Minecraft client, LocalPlayer player, int[] cr, String why) {
        TicTacToeSecret.Locked l = TicTacToeSecret.locked();
        boolean doorDue = chestStage != ChestStage.DOOR || System.currentTimeMillis() - chestLegStartMs <= DOOR_TIMEOUT_MS;
        ChestStage next = l == null ? ChestStage.WALK_TO_CHEST : l.shut() ? ChestStage.LEVER
                : !l.doorOpen() && doorDue ? ChestStage.DOOR : ChestStage.WALK_TO_CHEST;
        if (next == chestStage) {
            return;
        }
        advanceChest(next, why);
        chestAuraAttempts = 0;
        auraTicks = 0;
        if (onTrip()) {
            tickChest(client, player, cr);
        }
    }

    private static void tickChest(Minecraft client, LocalPlayer player, int[] cr) {
        AutoPuzzleActivity.note("Tic Tac Toe");
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            if (chestStage == ChestStage.AURA) {
                advanceChest(ChestStage.WALK_BACK, "the chest's window opened");
            } else {
                chestHold("a screen is open");
            }
            return;
        }
        if (chestStage == ChestStage.AURA && com.killer560.hub.util.ChestWindows.since(chestStageWindows)) {
            advanceChest(ChestStage.WALK_BACK, "the chest's window arrived (not shown)");
            tickChest(client, player, cr); // the warp back starts this tick, as for an open lid
            return;
        }
        if (System.currentTimeMillis() - chestLegStartMs > WALK_TIMEOUT_MS) {
            LOGGER.warn("[AutoPuzzles] TicTacToe: grab secret {} timed out after {} ms - carrying on (chest {}, {} click(s),"
                            + " {} path(s), {} hop(s), player at {})", chestStage, WALK_TIMEOUT_MS,
                    chestReal == null ? "unknown" : AutoPuzzleUtil.fmt(chestReal), chestAuraAttempts, legPaths, hops,
                    AutoPuzzleUtil.fmt(player.blockPosition()));
            if (Activities.isRunning("mapwarps")) {
                Activities.stop("mapwarps", "");
            }
            advanceChest(chestStage == ChestStage.WALK_BACK ? ChestStage.DONE : ChestStage.WALK_BACK, "timed out");
            return;
        }
        switch (chestStage) {
            case LEVER -> {
                TicTacToeSecret.Locked l = TicTacToeSecret.locked();
                if (l == null || !l.shut()) {
                    grab(client, player, cr, "the lever is down");
                } else if (inReachOf(client, player, l.lever(), "the lever")) {
                    auraClick(client, player, l.lever(), "lever", com.killer560.hub.cheatutils.SecretAuraFeature.leverRefusal(
                            client, l.lever(), boxDistance(player, l.lever())));
                }
            }
            case WALK_TO_CHEST -> {
                if (chestReal == null && !findChest(client, cr)) {
                    if (chestStage == ChestStage.WALK_TO_CHEST) {
                        chestHold(cr == null ? "the live map has no clay corner/rotation for this room"
                                : "the room has no database entry yet");
                    }
                    return;
                }
                if (inReachOf(client, player, chestReal, "the secret")) {
                    auraTicks = 0;
                    advanceChest(ChestStage.AURA, "the secret is in reach ("
                            + String.format(java.util.Locale.ROOT, "%.2f of %.2f from %s", boxDistance(player, chestReal),
                            chestSpotReach(), AutoPuzzleUtil.fmt(player.blockPosition())) + ")");
                }
            }
            case AURA -> auraChest(client, player);
            case WALK_BACK -> {
                if (gameOver()) {
                    advanceChest(ChestStage.DONE, "the game is over");
                    return;
                }
                BlockPos spot = cr == null ? null : boardSpot(client, cr);
                if (spot == null || (cr != null && allSquaresInReach(player.getEyePosition(), cr))) {
                    advanceChest(ChestStage.DONE, "back in front of the board");
                    return;
                }
                if (AutoPuzzleUtil.at(player, spot)) {
                    advanceChest(ChestStage.DONE, "on the board spot");
                    return;
                }
                if (Activities.isRunning("mapwarps")) {
                    chestHold("the Interactive Map is walking him back to " + AutoPuzzleUtil.fmt(spot));
                    return;
                }
                if (AutoPuzzleUtil.etherwarpAim(client.level, player, spot) != null
                        && WARP.start(client, spot, false, false, false)) {
                    LOGGER.info("[AutoPuzzles] TicTacToe: etherwarping back in front of the board onto {}",
                            AutoPuzzleUtil.fmt(spot));
                    return;
                }
                if (legPaths < MAX_LEG_PATHS && AutoPuzzleUtil.pathIfMapOn(spot, null, true)) {
                    legPaths++;
                    LOGGER.info("[AutoPuzzles] TicTacToe: no warp line back - Interactive Map path {}/{} to {}", legPaths,
                            MAX_LEG_PATHS, AutoPuzzleUtil.fmt(spot));
                } else if (legPaths < MAX_LEG_PATHS) {
                    chestHold("no warp line back onto " + AutoPuzzleUtil.fmt(spot)
                            + " and pathing / the Interactive Map refused");
                } else if (legPaths >= MAX_LEG_PATHS) {
                    advanceChest(ChestStage.DONE, "cannot get back to the board spot");
                }
            }
            default -> {
            }
        }
    }

    /** Whether {@code target} is in reach with his feet on the ground; while it is not, the way there: a warp, or the last blocks on foot. */
    private static boolean inReachOf(Minecraft client, LocalPlayer player, BlockPos target, String label) {
        boolean near = boxDistance(player, target) <= chestSpotReach();
        if (chestWalking) {
            if (AutoPuzzleUtil.userMoving(client)) { // puzzle-walks-takeover-1202
                advanceChest(ChestStage.DONE, "he pressed a movement key");
                return false;
            }
            if (!near && APPROACH.tick(client)) {
                return false;
            }
            LOGGER.info("[AutoPuzzles] TicTacToe: walk to {} ended at {} ({} from its box)", label,
                    AutoPuzzleUtil.fmt(player.blockPosition()),
                    String.format(java.util.Locale.ROOT, "%.2f", boxDistance(player, target)));
            chestWalking = false;
            client.options.keyUp.setDown(false);
        }
        if (!near) {
            warpNear(client, player, target, label);
        }
        return near && player.onGround();
    }

    /** One etherwarp onto the best block that has {@code target} in reach and in sight; the Interactive Map when none
     *  has a line from here. */
    private static void warpNear(Minecraft client, LocalPlayer player, BlockPos target, String label) {
        if (Activities.isRunning("mapwarps")) {
            chestHold("the Interactive Map is walking him toward " + label);
            return;
        }
        // Every block his STANDING eye has it within Secret Aura's reach from, walls or not, nearest the chest first.
        List<BlockPos> spots = AutoPuzzleUtil.reachSpots(client, List.of(target), chestSpotReach(), false,
                Vec3.atCenterOf(target), true);
        if (spots.isEmpty()) {
            advanceChest(ChestStage.WALK_BACK, "no block to stand on has " + label + " in reach");
            return;
        }
        for (BlockPos spot : spots) {
            if (chestSpotsTried.contains(spot) || AutoPuzzleUtil.etherwarpAim(client.level, player, spot) == null) {
                continue;
            }
            chestSpotsTried.add(spot);
            if (WARP.start(client, spot, false, false, false)) {
                LOGGER.info("[AutoPuzzles] TicTacToe: etherwarping onto {} for {} at {} ({} spot(s) in reach of it,"
                                + " reach {}, tick {})", AutoPuzzleUtil.fmt(spot), label, AutoPuzzleUtil.fmt(target),
                        spots.size(), String.format(java.util.Locale.ROOT, "%.2f", chestSpotReach()),
                        com.killer560.hub.util.SessionRecorderSink.tick());
                return;
            }
            LOGGER.info("[AutoPuzzles] TicTacToe: warp onto {} for {} refused by the reposition - trying the next spot",
                    AutoPuzzleUtil.fmt(spot), label);
        }
        // No warp line onto a spot in reach of it (a covered alcove): the last few blocks on foot, on his own floor,
        // before any detour - as close as a warp gets is where he already stands.
        if (!walkTried && player.onGround()) {
            BlockPos spot = MazeWalk.planToSpot(client.level, player.position(), target, 8,
                    eye -> com.killer560.hub.util.BlockHits.boxDistanceSq(eye, target)
                            <= chestSpotReach() * chestSpotReach(), APPROACH);
            walkTried = true;
            if (spot == null) {
                LOGGER.info("[AutoPuzzles] TicTacToe: no walk on his floor to a spot in reach of {}", label);
            }
            if (spot != null) {
                chestWalking = true;
                LOGGER.info("[AutoPuzzles] TicTacToe: no warp line in reach of {} - walking the last {} block(s) to {}",
                        label, String.format(java.util.Locale.ROOT, "%.1f", APPROACH.length(player.position())),
                        AutoPuzzleUtil.fmt(spot));
                APPROACH.tick(client);
                return;
            }
        }
        // No line onto any of them from here (a covered alcove): one warp onto a block that has a line onto one.
        if (hops < 2) {
            BlockPos hop = AutoPuzzleUtil.hopToward(client, player, spots);
            if (hop != null && !AutoPuzzleUtil.at(player, hop) && WARP.start(client, hop, false, false, false)) {
                hops++;
                LOGGER.info("[AutoPuzzles] TicTacToe: no warp line onto a spot by {} - warping to {} first, which has one",
                        label, AutoPuzzleUtil.fmt(hop));
                return;
            }
        }
        if (legPaths >= MAX_LEG_PATHS) {
            // Name the cause once: what stands over the secret and where the spots in reach of it are.
            StringBuilder around = new StringBuilder();
            for (int dy = 1; dy <= 4; dy++) {
                around.append(" y+").append(dy).append('=').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                        .getKey(client.level.getBlockState(target.above(dy)).getBlock()).getPath());
            }
            LOGGER.info("[AutoPuzzles] TicTacToe: no way into reach of {} at {}:{}; {} spot(s) in reach, nearest {}",
                    label, AutoPuzzleUtil.fmt(target), around, spots.size(),
                    spots.subList(0, Math.min(3, spots.size())).stream().map(AutoPuzzleUtil::fmt).toList());
            advanceChest(ChestStage.WALK_BACK, "cannot get within reach of " + label + " after " + legPaths + " path(s)");
            return;
        }
        if (AutoPuzzleUtil.pathIfMapOn(spots.get(0), null, true)) {
            legPaths++;
            LOGGER.info("[AutoPuzzles] TicTacToe: no warp line in reach of {} - Interactive Map path {}/{} to {}", label,
                    legPaths, MAX_LEG_PATHS, AutoPuzzleUtil.fmt(spots.get(0)));
        } else if (!chestMapOffWarned) {
            LOGGER.info("[AutoPuzzles] TicTacToe: no warp line in reach of {} and pathing / the Interactive Map refused"
                    + " the walk to {} - waiting", label, AutoPuzzleUtil.fmt(spots.get(0)));
            chestMapOffWarned = true;
            ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Tic Tac Toe has no warp line to " + label
                    + " and needs "), ModChat.value("Interactive Map"), ModChat.text(" on to walk there."));
        }
    }

    /** @return false if it isn't resolved yet and the caller should just retry next tick. */
    private static boolean findChest(Minecraft client, int[] cr) {
        RoomEntry entry = DungeonModel.currentRoomEntry();
        if (entry == null || cr == null) {
            return false;
        }
        List<RoomEntry.Pos> chests = TicTacToeSecret.chests(entry, cr[0], cr[1], cr[2]);
        if (chests == null || chests.isEmpty()) {
            if (!noChestWarned) {
                noChestWarned = true;
                LOGGER.warn("[AutoPuzzles] TicTacToe: no chest secret coordinates known for this room - skipping the secret");
                ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Tic Tac Toe: "),
                        ModChat.bad("no secret position known"), ModChat.text(" for this room."));
            }
            chestStage = ChestStage.DONE;
            return false;
        }
        // PuzzleCoords, not RoomDatabase - the raw call drops the sim's floor shift.
        chestReal = PuzzleCoords.real(chests.get(0), cr);
        LOGGER.info("[AutoPuzzles] TicTacToe: secret chest at {}", AutoPuzzleUtil.fmt(chestReal));
        if (noChestAt(client) || chestTaken(client)) {
            advanceChest(ChestStage.DONE, "no chest on the secret's block, or taken already");
            return false;
        }
        return true;
    }

    /**
     * The secret's block is loaded and is something else, so no click can open a chest there: the trip is skipped, or cut
     * short. Air is no such answer - on a real server the chest is there only once he has been some seven blocks from it.
     */
    private static boolean noChestAt(Minecraft client) {
        if (chestReal == null || client.level == null || !client.level.isLoaded(chestReal)) {
            return false;
        }
        net.minecraft.world.level.block.state.BlockState st = client.level.getBlockState(chestReal);
        if (st.isAir() || st.getBlock() instanceof net.minecraft.world.level.block.ChestBlock) {
            return false;
        }
        LOGGER.info("[AutoPuzzles] TicTacToe: no chest at {} ({}) - skipping the secret", AutoPuzzleUtil.fmt(chestReal),
                st.getBlock().getName().getString());
        return true;
    }

    /** Paths issued on the current leg; reset whenever the stage moves on. */
    private static int legPaths = 0;
    /** A leg that has asked for this many paths and is still not there cannot get closer. */
    private static final int MAX_LEG_PATHS = 3;

    private static void advanceChest(ChestStage next, String why) {
        LOGGER.info("[AutoPuzzles] TicTacToe: grab secret {} -> {} ({}) after {} ms in {} (tick {})", chestStage, next, why,
                chestLegStartMs == 0L ? 0 : System.currentTimeMillis() - chestLegStartMs, chestStage,
                com.killer560.hub.util.SessionRecorderSink.tick());
        loggedChestHold = null;
        chestStage = next;
        chestDoneThisFloor |= next == ChestStage.DONE;
        chestStageWindows = com.killer560.hub.util.ChestWindows.count();
        chestLegStartMs = System.currentTimeMillis();
        legPaths = 0;
        hops = 0;
        walkTried = false;
        if (chestWalking) {
            chestWalking = false;
            Minecraft.getInstance().options.keyUp.setDown(false);
        }
        chestMapOffWarned = false;
        chestSpotsTried.clear();
    }

    private static boolean chestTaken(Minecraft client) {
        if (chestReal == null) {
            return false;
        }
        return com.killer560.hub.cheatutils.SecretAuraFeature.isDone(chestReal)
                || com.killer560.hub.util.ChestWindows.lidOpen(client.level, chestReal);
    }

    private static void auraChest(Minecraft client, LocalPlayer player) {
        if (chestTaken(client)) {
            advanceChest(ChestStage.WALK_BACK, "the chest is open");
            tickChest(client, player, DungeonModel.currentRoomClayAndRotation()); // the warp back starts this tick
            return;
        }
        if (noChestAt(client)) {
            advanceChest(ChestStage.WALK_BACK, "no chest on the secret's block - nothing to open");
            return;
        }
        if (client.level.getBlockState(chestReal).isAir()) {
            if (System.currentTimeMillis() - chestLegStartMs > CHEST_APPEARS_MS) {
                advanceChest(ChestStage.WALK_BACK, "no chest came");
            } else {
                chestHold("the chest is not there yet");
            }
            return;
        }
        auraClick(client, player, chestReal, "secret chest", com.killer560.hub.cheatutils.SecretAuraFeature.chestRefusal(client,
                boxDistance(player, chestReal)));
    }

    /**
     * The click on the lever or the chest from where he stands: Secret Aura's when it will ({@code refusal} null), otherwise or when it has not
     * in {@link #AURA_TICKS} the auto's own. Each click of its own gets as long to show, for a second one would put a lever back up.
     */
    private static void auraClick(Minecraft client, LocalPlayer player, BlockPos pos, String what, String refusal) {
        double dist = boxDistance(player, pos);
        if ((refusal == null || chestAuraAttempts > 0) && auraTicks++ < AURA_TICKS) {
            chestHold(String.format(java.util.Locale.ROOT, "%s the %s at %s for up to %d tick(s) (%.2f from his eye)",
                    chestAuraAttempts > 0 ? "waiting for" : "leaving Secret Aura", what, AutoPuzzleUtil.fmt(pos), AURA_TICKS, dist));
            return; // Secret Aura clicks what is in reach on its next tick
        }
        if (chestAuraAttempts >= MAX_AURA_ATTEMPTS) {
            advanceChest(ChestStage.WALK_BACK, "the " + what + " did not open after " + chestAuraAttempts + " click(s)");
            return;
        }
        if (AutoReposition.mustStandFor(player) || dist > Math.sqrt(AURA_REACH_SQ)) {
            chestHold(AutoReposition.mustStandFor(player) ? "sneaking - letting go of sneak before the click"
                    : "the " + what + " is " + String.format(java.util.Locale.ROOT, "%.2f", dist) + " away, past "
                    + String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(AURA_REACH_SQ)));
            AutoReposition.releaseSneak(client);
            return;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, pos)) {
            chestHold("the action gate held the click on the " + what);
            return;
        }
        chestAuraAttempts++;
        auraTicks = 0;
        int windowsBefore = com.killer560.hub.util.ChestWindows.count();
        if (!AutoPuzzleUtil.interactBlock(client, pos)) {
            LOGGER.warn("[AutoPuzzles] TicTacToe: no clickable shape at {}", pos);
            advanceChest(ChestStage.WALK_BACK, "no clickable " + what);
            return;
        }
        com.killer560.hub.util.ChestWindows.armAutomation(client, pos, windowsBefore); // he may have left when it shows
        LOGGER.info("[AutoPuzzles] TicTacToe: clicked the {} at {} ({} from his eye{}), click {}/{}, holding {} (tick {})",
                what, AutoPuzzleUtil.fmt(pos), String.format(java.util.Locale.ROOT, "%.2f", dist),
                refusal == null ? ", Secret Aura had not" : ", Secret Aura will not take it: " + refusal, chestAuraAttempts,
                MAX_AURA_ATTEMPTS, player.getMainHandItem().getHoverName().getString(),
                com.killer560.hub.util.SessionRecorderSink.tick());
    }

    /**
     * Ticks since his last square while the computer's reply is still due (or about to be: {@link #clickStands}) and nothing
     * of the auto's own is under way, else -1: the wait Dungeons Autopilot's Leave Rooms Early may spend elsewhere. Nothing
     * times his own move.
     */
    public static long replyWaitTicks() {
        BlockPos best = TicTacToeSolverFeature.getBestMove();
        if (!wasInRoom || lastClickTick < 0 || approaching || WARP.isActive() || onTrip() || TicTacToeSolverFeature.isGameOver()
                || best != null && (!best.equals(lastClickedPos) || TicTacToeSolverFeature.endsTheGame())) {
            return -1L;
        }
        return com.killer560.hub.util.SessionRecorderSink.tick() - lastClickTick;
    }

    /**
     * The last square's button is still there with the board unchanged: the server has not taken the click, or lost it. The
     * button goes 1 to 4 ticks after a click that counts, the mark on its frame only after 4 to 6.
     */
    public static boolean clickStands() {
        Minecraft client = Minecraft.getInstance();
        BlockPos best = TicTacToeSolverFeature.getBestMove();
        return client.level != null && best != null && best.equals(lastClickedPos) && !client.level.getBlockState(best).isAir();
    }

    private static void reset() {
        endedSent = false;
        stopApproach(Minecraft.getInstance(), "left the room");
        approachFor = null;
        approachTries = 0;
        attemptPos = null;
        attempts = 0;
        seenBest = null;
        lastClickedPos = null;
        lastClickMs = 0L;
        roomSpotAttempted = false;
        totalPlaced = 0;
        lastClickTick = -1L;
        walkTripClick = -1L;
        chestStage = ChestStage.NONE;
        chestReal = null;
        chestLegStartMs = 0L;
        chestAuraAttempts = 0;
        noChestWarned = false;
        chestMapOffWarned = false;
        legPaths = 0;
        auraTicks = 0;
        chestSpotsTried.clear();
        WARP.cancel(Minecraft.getInstance());
        CAMERA.release(Minecraft.getInstance().player);
        loggedWait = null;
        loggedHold = null;
        loggedChestHold = null;
        visitStartTick = -1L;
    }
}
