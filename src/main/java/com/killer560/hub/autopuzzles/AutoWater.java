package com.killer560.hub.autopuzzles;

import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.puzzlesolvers.WaterSolverConfig;
import com.killer560.hub.puzzlesolvers.WaterSolverFeature;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McCompat;

/**
 * Auto Water Board - port of 's {@code auto} on top of {@link WaterSolverFeature}'s
 * lever timings. Standing on the lever floor (y == 59), the soonest remaining click (the reference {@code solutionList} order:
 * all 0s clicks first by lever, then by time) is flipped with a no-rotate interact as soon as it is due: the water
 * lever when the water hasn't been opened yet (or its time is up), any other lever when
 * {@code openedWaterTick + time*20 - tick <= 0}. The click is counted by the solver's own {@code useItemOn} hook, which
 * advances to the next one.
 * <p>
 * Positioning: with "Etherwarp Reposition" on it warps to the lever spot (relative 15,58,z with z = lever z for
 * z 20/15, 9 for z 10/5) before each click and to the chest spot (15,58,22) when done; with it off it clicks from
 * wherever you stand as long as the lever is within reach (distance squared &lt;= 30). Safety additions: a timed (non-zero)
 * click never fires before the water lever was opened, and if a click isn't counted by the solver the auto stops for
 * this room rather than re-flipping the lever.
 * <p>
 * No fixed waits (killer560, 2026-10-15: "it flicks the levers very late from when my solver says they should be
 * flicked"). The body is turned onto the next lever as soon as he stands where it is in reach, so the click goes on the
 * tick the solver's countdown reaches it; in the tick of a click the body turns to what comes next (the next lever, or
 * the warp toward it with the sneak), so the warp's use goes the very next tick ({@link AutoReposition} next-tick mode).
 * Before, the click waited on TurnFirst, which read this auto's own free camera as someone else turning him and waited
 * 10 ticks (11 late on Hypixel), and each warp went 7 ticks after its click (200 ms, a 2-tick sneak wait, a turn tick).
 * <p>
 * killer560, 2026-09-27: "if i enter the room then it will auto etherwarp pathfind to the start area." On a fresh
 * room visit (once, before any lever logic) this walks you to {@code AutoClearUtils}'s own "Water Board" room
 * spot (relative 15,58,9 - the same doorway-side spot "Interactive Map" itself already uses to walk a player
 * INTO this room), via {@link AutoPuzzleUtil#pathIfMapOn} - so it only runs while Interactive Map is on, the same
 * engine every other auto-walk in this mod already depends on. This is separate from "Etherwarp Reposition"
 * above (a short in-room blink onto one lever), so it works even with that toggle off.
 */
final class AutoWater {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String ROOM = "Water Board";
    /** Measured block reach, squared - was 30.0 (5.48 blocks) to the center. */
    private static final double REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;
    /** AutoClearUtils' own "Water Board" room override - the doorway-side spot, not a guess. */
    private static final int[] START_SPOT_RELATIVE = com.killer560.hub.livemap.autoclear.AutoClearUtils.roomOverride(ROOM);

    private static final AutoGuard GUARD = new AutoGuard("Auto Water Board", "Water Board Solver");
    /** Held from the first reposition warp until the chest spot (see {@link FreeCam}). */
    private static final FreeCam CAMERA = new FreeCam("Water");
    private static final AutoReposition REPOSITION = new AutoReposition("Water", CAMERA, true);
    /** The reward chest at relative (15, 56, 22), under the chest spot (see {@link RewardChest}). Hypixel keeps it
     *  locked until the last gate on the walkway is out of the way ({@link WaterGates}); it is clicked in the tick that
     *  happens and again only when the server answers "locked" or not at all. */
    private static final RewardChest CHEST = new RewardChest("Water Board", new int[]{15, 56, 22},
            new int[]{0, 50, 0, 30, 64, 30}, 1, AutoWater::chestUnlocked);
    /** testkit: forces the unlock signal (null = the real one). */
    private static Boolean unlockForTest;

    /**
     * The chest is unlocked the tick the last gate is out of the way ({@link WaterGates}, measured on his sessions), or
     * once Hypixel calls the puzzle done: the tab list's Water Board line reads ✔ (or ✖), or the dungeon map shows the
     * room cleared - the rule Secret Aura waits on for this room. Null when nothing can say (the gate cells not loaded,
     * the tab read only for Score Calculator or the map's Extra Info, the map only once calibrated).
     */
    private static Boolean chestUnlocked() {
        if (unlockForTest != null) {
            return unlockForTest;
        }
        if (com.killer560.hub.cheatutils.SecretAuraFeature.puzzleDone(ROOM)) {
            return Boolean.TRUE;
        }
        Boolean gates = WaterGates.clear(Minecraft.getInstance().level);
        if (gates != null) {
            return gates;
        }
        return com.killer560.hub.scorecalc.ScoreCalculatorFeature.estimateWanted()
                || LiveMapFeature.hasRoomStates() ? Boolean.FALSE : null;
    }

    public static void setUnlockForTest(Boolean unlocked) {
        unlockForTest = unlocked;
    }

    public static int chestClicksForTest() {
        return CHEST.clicks();
    }

    /** testkit (a Grim session, no dungeon room): claim the chest at {@code pos}; tick it with {@link #chestTickForTest}. */
    public static void chestStartAtForTest(net.minecraft.core.BlockPos pos) {
        CHEST.startAtForTest(pos);
    }

    public static void chestTickForTest() {
        AutoPuzzleUtil.turnTick(Minecraft.getInstance()); // as the puzzle dispatcher does first each tick
        CHEST.tick(Minecraft.getInstance());
    }

    /** testkit (a Grim session, no room): one lever click as the lever step and the reset clicks send it (ActionGate's gate,
     *  then the use) on {@code pos}; ticked like {@link #chestTickForTest}. */
    public static boolean leverClickForTest(net.minecraft.core.BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        AutoPuzzleUtil.turnTick(client);
        return AutoPuzzleUtil.gateWorldClick(client, pos) && AutoPuzzleUtil.interactBlock(client, pos);
    }

    public static boolean chestActiveForTest() {
        return CHEST.isActive();
    }

    private static boolean atChest = false;
    private static boolean stoppedThisRoom = false;
    private static boolean wasInRoom = false;
    /** Whether the one-shot "walk to the start area" has been attempted for this room visit yet. */
    private static boolean startAreaAttempted = false;

    /** Logging only: the tick this room visit began. */
    private static long roomStartTick = 0L;

    private static long nowTick() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    private AutoWater() {
    }

    static void levelChanged(Minecraft client) {
        GUARD.levelChanged();
        CAMERA.drop();
        reset(client);
    }

    static void tick(Minecraft client, String roomName) {
        // nextClick() walks every lever's times and looks the room up: only while the guard can still learn from it or
        // the auto runs (fps-auto-1015). It has no side effects, so reading it after the gate gives the same answer.
        boolean observing = GUARD.observing();
        WaterSolverFeature.NextClick next = observing ? WaterSolverFeature.nextClick() : null;
        if (observing) {
            GUARD.observe(next == null && WaterSolverFeature.getCountedClicks() == 0);
        }
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        if (!cfg.isAutoWaterEnabled() || !ROOM.equals(roomName)) {
            if (wasInRoom) {
                LOGGER.info("[AutoPuzzles] Water: left the room (room={} enabled={}) - reset: counted={} atChest={}"
                                + " stopped={} elapsedTicks={}", roomName, cfg.isAutoWaterEnabled(),
                        WaterSolverFeature.getCountedClicks(), atChest, stoppedThisRoom, nowTick() - roomStartTick);
                reset(client);
                GUARD.leftRoom();
            }
            wasInRoom = false;
            return;
        }
        if (!observing) {
            next = WaterSolverFeature.nextClick();
        }
        if (!wasInRoom) {
            roomStartTick = nowTick();
            LOGGER.info("[AutoPuzzles] Water: entered the room - counted={} next={} reposition={} tick={}",
                    WaterSolverFeature.getCountedClicks(), next == null ? "none" : AutoPuzzleUtil.fmt(next.pos()),
                    cfg.isEtherwarpReposition(), roomStartTick);
        }
        wasInRoom = true;
        CAMERA.keep(client.player);
        int[] cr = LiveMapFeature.currentRoomClayAndRotation();
        if (!startAreaAttempted && cr != null && com.killer560.hub.util.ModScreens.automationMayRun(client)) {
            // Pure navigation, no solver data involved - tried once per room visit regardless of the solver/GUARD
            // state below, same as walking OUT of Boulder/Teleport Maze doesn't wait on their solvers either.
            BlockPos start = START_SPOT_RELATIVE == null ? null
                    : PuzzleCoords.real(START_SPOT_RELATIVE[0], START_SPOT_RELATIVE[1], START_SPOT_RELATIVE[2], cr);
            if (start == null) {
                LOGGER.info("[AutoPuzzles] Water: start-area walk skipped - no room override spot for {}", ROOM);
                startAreaAttempted = true; // no known spot for this room name - nothing to walk to, don't retry forever
            } else if (AutoPuzzleUtil.at(client.player, start) || client.player.onGround() && client.player.getY()
                    == 59.0 + com.killer560.hub.livemap.DungeonLayout.simYOffset()) {
                // Already on the lever floor (a map press now lands beside the spot, which is a stair and no landing):
                // the lever logic warps him wherever each lever needs him from here.
                LOGGER.info("[AutoPuzzles] Water: start-area walk not needed - already on the lever floor at {}",
                        client.player.blockPosition().toShortString());
                startAreaAttempted = true;
            } else if (AutoPuzzleUtil.pathIfMapOn(start, null)) {
                LOGGER.info("[AutoPuzzles] Water: start-area walk queued to {} from {} tick={}", AutoPuzzleUtil.fmt(start),
                        client.player.blockPosition().toShortString(), nowTick());
                startAreaAttempted = true;
            }
            // else: Interactive Map is off, or another path is already running - leave startAreaAttempted false
            // and just try again next tick; cheap to check.
        }
        if (com.killer560.hub.livemap.autoclear.ClearExecutor.isBusy()) {
            waitFor("the Interactive Map is moving him (start-area walk or another)");
            return; // still walking to the start area (ours or someone else's) - the levers can wait
        }
        if (!GUARD.solverOn(WaterSolverConfig.getInstance().isEnabled()) || stoppedThisRoom || !GUARD.fresh()) {
            waitFor(!WaterSolverConfig.getInstance().isEnabled() ? "Water Board Solver is off"
                    : stoppedThisRoom ? "stopped for this room" : "the solver's data predates this world");
            CAMERA.release(client.player);
            return;
        }
        if (recovery(client)) {
            return;
        }
        LocalPlayer player = client.player;
        // 59 IS A ROOM-RELATIVE HEIGHT, and in the sim the whole floor moves. Water Board's lever floor is
        // relative y 58 (AutoClearUtils' own override for this room is {15, 58, 9}), so standing on it is 59 -
        // on Hypixel, where relative and absolute y are the same number. The sim shifts every room by one
        // offset, so the literal 59 could never be true in there and Auto Water declined every click without
        // saying anything. Same fault, same shape, as Auto Creeper Beams' "y == 75".
        if (atChest) {
            // Secret Aura waits in this room until the tab list or the map says the puzzle is over, so on Hypixel
            // nothing ever opened the chest the auto had just stood over (killer560, 2026-10-15). It opens it itself.
            if (!WaterGates.armed() && cr != null) {
                WaterGates.arm(cr);
            }
            CHEST.start();
            CHEST.tick(client);
            return;
        }
        if (cr == null || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            waitFor(cr == null ? "the room's rotation is not known yet" : "a screen is open");
            return;
        }
        if (REPOSITION.isActive()) {
            REPOSITION.tick(client);
            if (REPOSITION.isActive()) {
                return;
            }
            // Landed this tick: carry on below - the body turns to the next lever now, so the click can go next tick.
        }
        if (REPOSITION.keepSneak && player.getPose() == net.minecraft.world.entity.Pose.CROUCHING) {
            player.setPose(net.minecraft.world.entity.Pose.STANDING); // the held sneak: reach and aim checks read the standing eye the click is judged from
        }
        if (player.getY() != 59.0 + com.killer560.hub.livemap.DungeonLayout.simYOffset()) {
            waitFor(String.format(java.util.Locale.US, "not on the lever floor (feet y %.2f, the floor is %d)",
                    player.getY(), 59 + com.killer560.hub.livemap.DungeonLayout.simYOffset()));
            return;
        }
        boolean reposition = cfg.isEtherwarpReposition();
        if (next == null) {
            if (WaterSolverFeature.getCountedClicks() > 0) {
                // The reference chest: all clicks done - warp to the chest spot and let go of sneak.
                BlockPos chestSpot = PuzzleCoords.real(15, 58, 22, cr);
                REPOSITION.keepSneak = false; // the chest click is a plain unsneaked one
                // A warp onto the chest spot that cannot start (no line onto it) used to return here every tick for
                // good - the auto sat on the lever floor saying nothing. The chest step gets him into reach itself.
                if (reposition && !AutoPuzzleUtil.at(player, chestSpot)
                        && REPOSITION.start(client, chestSpot, false, false, false)) {
                    LOGGER.info("[AutoPuzzles] Water: all {} clicks counted - warping to the chest spot {} tick={}",
                            WaterSolverFeature.getCountedClicks(), AutoPuzzleUtil.fmt(chestSpot), nowTick());
                    return;
                }
                LOGGER.info("[AutoPuzzles] Water: all {} clicks counted - done at {} (chest spot {}, {}), opening the"
                                + " reward chest elapsedTicks={}", WaterSolverFeature.getCountedClicks(),
                        player.blockPosition().toShortString(), AutoPuzzleUtil.fmt(chestSpot),
                        !reposition ? "reposition off" : AutoPuzzleUtil.at(player, chestSpot) ? "on it"
                                : "no warp onto it", nowTick() - roomStartTick);
                AutoReposition.releaseSneak(client);
                CAMERA.release(player);
                atChest = true;
                ModChat.log(AutoPuzzlesFeature.CHAT, ModChat.text("Water Board: "), ModChat.good("done"), ModChat.text("."));
            } else {
                waitFor("the solver has no lever click yet (none counted)");
            }
            return;
        }
        if (prepare(client, player, cr, next, reposition)) {
            return; // a warp toward the lever's spot started (sneak and look this tick, the use next tick)
        }

        long tick = WaterSolverFeature.getTickCounter();
        long opened = WaterSolverFeature.getOpenedWaterTick();
        double remaining = opened - tick + next.time() * 20;
        boolean due = next.water()
                ? (opened == -1 || remaining <= 0)
                : (remaining <= 0 && (next.time() == 0.0 || opened != -1));
        if (!due) {
            waitFor("next lever " + AutoPuzzleUtil.fmt(next.pos()) + " (" + (next.water() ? "water" : "timed")
                    + ", at " + next.time() + " s) not due yet - water " + (opened == -1 ? "not opened"
                    : "opened at solver tick " + opened));
            return; // standing on its spot with the body already on the lever (prepare): it goes the tick it is due
        }
        // To the BOX, not the center. The limit is 4.5 to the box; measuring to the center reads up to half
        // a block further, so pairing the two made this stricter than the server is and the auto
        // refused reachable blocks. Caught 2026-09-29 on Auto Water Board, which opened the water and
        // then stalled on every other lever at a measured 5.08-5.2 to center.
        double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), next.pos());
        String blocker = player.isShiftKeyDown() && !REPOSITION.keepSneak ? "sneaking"
                : distSq > REACH_SQ ? String.format(java.util.Locale.US, "out of reach (%.2f blocks)", Math.sqrt(distSq)) : null;
        if (blocker != null) {
            waitFor("not clicking " + AutoPuzzleUtil.fmt(next.pos()) + " - " + blocker);
            return;
        }
        if (!aimedAt(player, next.pos())
                || !AutoPuzzleUtil.heardLookMeets(player, AutoPuzzleUtil.settledEye(player), next.pos())) {
            // Normally done ahead of time by prepare(); only a lever due by the tick he lands gets here. Turning
            // here ourselves rather than leaving it to gateWorldClick's TurnFirst matters: that one sees this auto's own
            // free camera as "somebody else turning him" and waits up to 10 ticks for it - the 11 ticks late of
            // killer560's 2026-10-15 run.
            // The click waits for the turn to be HEARD, not just made: prepare() turns the body earlier in this same
            // tick when the lever is already due as he lands, and the click used to go straight after it, before the
            // movement packet that reports the turn. His Hypixel run 2026-10-18 19:25:17 and 19:25:19 clicked the levers
            // at relative (10, 61, 15) and (10, 61, 20) that way, with the server still holding the warp's look (0.00 and
            // -180.00 yaw, 14.57 down, three blocks off the lever), and the reward chest stayed locked.
            aimBody(player, next.pos()); // a no-op when the body already looks at it
            waitFor("turning to " + AutoPuzzleUtil.fmt(next.pos()) + " (the click goes next tick, once the turn is heard)");
            return;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, next.pos())) {
            return; // gate held this tick back (or the body was turned to it) - the lever stays due, nothing marked
        }
        int countedBefore = WaterSolverFeature.getCountedClicks();
        if (!clickBetweenSneaks(client, player, next.pos())) {
            LOGGER.warn("[AutoPuzzles] Water: no clickable shape at {} - stopping for this room", next.pos());
            stoppedThisRoom = true;
            return;
        }
        loggedWait = null;
        LOGGER.info("[AutoPuzzles] Water: clicked {} lever at {} - due at {} s, {} tick(s) after the water opened{}",
                next.water() ? "the water" : "a", AutoPuzzleUtil.fmt(next.pos()), next.time(),
                opened == -1 ? 0 : tick - opened, opened == -1 ? "" : String.format(java.util.Locale.ROOT,
                        " (%d tick(s) late)", (long) Math.max(0, -remaining)));
        LOGGER.info("[AutoPuzzles] Water: click detail: boxDist={} reach={} from {} counted {} -> {} elapsedTicks={}"
                        + " tick={}", String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)),
                String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(REACH_SQ)), player.blockPosition().toShortString(),
                countedBefore, WaterSolverFeature.getCountedClicks(), nowTick() - roomStartTick, nowTick());
        if (WaterSolverFeature.getCountedClicks() <= countedBefore) {
            stoppedThisRoom = true;
            LOGGER.warn("[AutoPuzzles] Water: click at {} was not counted by the solver - stopping for this room", next.pos());
            ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Water Board: a lever click "), ModChat.bad("didn't register"),
                    ModChat.text(" - auto stopped for this room."));
            return;
        }
        // No gap: in this same tick the body turns to whatever comes next - the next lever if it is in reach, or the
        // warp toward it (sneak down with the turn), so the use goes the very next tick. The movement packet that
        // reports the turn leaves after the click, like a player who clicks and then looks away.
        WaterSolverFeature.NextClick after = WaterSolverFeature.nextClick();
        if (after != null) {
            LOGGER.info("[AutoPuzzles] Water: next after the click: lever {} at {} s ({} in reach from here)",
                    AutoPuzzleUtil.fmt(after.pos()), after.time(), inReach(player.getEyePosition(), after.pos()) ? "is"
                            : "not");
            prepare(client, player, cr, after, reposition);
        } else {
            BlockPos chestSpot = PuzzleCoords.real(15, 58, 22, cr);
            REPOSITION.keepSneak = false;
            if (reposition && !AutoPuzzleUtil.at(player, chestSpot)) {
                boolean started = REPOSITION.start(client, chestSpot, false, false, false);
                LOGGER.info("[AutoPuzzles] Water: last lever clicked - warp to the chest spot {} {}",
                        AutoPuzzleUtil.fmt(chestSpot), started ? "started" : "could not start (retried next tick)");
            } else {
                LOGGER.info("[AutoPuzzles] Water: last lever clicked - {}", reposition ? "already on the chest spot"
                        : "reposition off, staying here");
            }
        }
    }

    /**
     * Gets him ready for {@code next}: when it is out of reach (and Etherwarp Reposition is on), starts the warp onto a
     * spot that reaches it - at once, whatever its time, so the landing is as early as the server allows - and returns
     * true. Otherwise turns the body onto the lever unless the reported look already meets it (the click then goes on the
     * tick it is due, with no turn in between) and returns false.
     */
    private static boolean prepare(Minecraft client, LocalPlayer player, int[] cr, WaterSolverFeature.NextClick next,
                                   boolean reposition) {
        int z = quoiZ(next.relativeZ());
        if (z == Integer.MIN_VALUE) {
            waitFor("next lever " + AutoPuzzleUtil.fmt(next.pos()) + " has an unknown relative z " + next.relativeZ());
            return true;
        }
        if (reposition && !inReach(player.getEyePosition(), next.pos())) {
            // Only warp when the lever is NOT already in reach from where he stands - and then onto a spot from
            // which it IS. The spot (15,58,z) is the board's center line, five blocks from every side lever:
            // eye-to-box 4.52-4.54, past the 4.5 measured on Hypixel (2026-10-04 93-solve: "4.516 vs 4.5", the
            // lever at z 10 never clicked and nothing was logged). See leverSpot.
            BlockPos follow = soonAfter(next);
            BlockPos spot = leverSpot(client, cr, next.pos(), z, follow);
            if (spot == null) {
                waitFor("no standable spot on the lever floor has " + AutoPuzzleUtil.fmt(next.pos()) + " in reach");
                return true;
            }
            if (!AutoPuzzleUtil.at(player, spot)) {
                REPOSITION.keepSneak = true;
                boolean started = REPOSITION.start(client, spot, false, false, false);
                if (started) {
                    LOGGER.info("[AutoPuzzles] Water: lever {} out of reach from {} - warping onto {}{} tick={}",
                            AutoPuzzleUtil.fmt(next.pos()), player.blockPosition().toShortString(),
                            AutoPuzzleUtil.fmt(spot), follow == null ? "" : " (also reaches the next, "
                                    + AutoPuzzleUtil.fmt(follow) + ", due soon after)", nowTick());
                } else {
                    waitFor("warp onto " + AutoPuzzleUtil.fmt(spot) + " for lever " + AutoPuzzleUtil.fmt(next.pos())
                            + " did not start");
                }
                return true;
            }
        }
        if (inReach(player.getEyePosition(), next.pos()) && !aimedAt(player, next.pos())) {
            aimBody(player, next.pos());
        }
        return false;
    }

    /** The lever spot's z for the spot (15, 58, z): the lever's own z for 20/15, 9 for 10/5. */
    private static int quoiZ(int relativeZ) {
        return switch (relativeZ) {
            case 20, 15 -> relativeZ;
            case 10, 5 -> 9;
            default -> Integer.MIN_VALUE;
        };
    }

    /**
     * The click after {@code next}, when it is due too soon after it for a warp in between: the use a tick after the
     * click, the server's round trip (the last warp's measured landing, or 4 ticks before one was measured) and any stall
     * in progress, and a tick to let go of sneak. A spot that reaches both saves that warp. Null when there is time.
     */
    private static BlockPos soonAfter(WaterSolverFeature.NextClick next) {
        java.util.List<WaterSolverFeature.NextClick> upcoming = WaterSolverFeature.upcomingClicks();
        if (upcoming.size() < 2 || next.time() <= 0.0) {
            return null;
        }
        WaterSolverFeature.NextClick then = upcoming.get(1);
        if (then.pos().equals(next.pos()) || then.time() <= 0.0) {
            return null;
        }
        int travel = REPOSITION.lastTravelTicks() >= 0 ? REPOSITION.lastTravelTicks() : 4;
        int budget = 1 + travel + com.killer560.hub.util.ServerLag.expectedDelayTicks() + 1;
        double gapTicks = (then.time() - next.time()) * 20.0;
        return gapTicks <= budget ? then.pos() : null;
    }

    /** Whether the look the server was last told (the body's) meets the lever within reach - see AutoPuzzleUtil. */
    private static boolean aimedAt(LocalPlayer player, BlockPos lever) {
        return AutoPuzzleUtil.aimedAt(player, lever);
    }

    /** Turns the BODY onto the lever (the camera stays on the held view - {@link #CAMERA}); reported this tick. */
    private static void aimBody(LocalPlayer player, BlockPos lever) {
        AutoPuzzleUtil.aimBodyAt(player, lever, CAMERA);
    }

    /** Standing eye to the lever's box, with a little margin under the 4.5 the server enforces. */
    private static final double SPOT_REACH = 4.3;

    private static boolean inReach(Vec3 eye, BlockPos lever) {
        return com.killer560.hub.util.BlockHits.boxDistanceSq(eye, lever) <= REACH_SQ;
    }

    /**
     * Where to stand for a lever: the standable block on the lever floor (relative y 58, standing on it) nearest
     * The spot {@code (15, 58, quoiZ)} whose STANDING eye is within {@link #SPOT_REACH} of the lever's box
     * and onto which an etherwarp can aim. Read off the world, so it is the same answer on Hypixel and in the sim.
     */
    private static BlockPos leverSpot(Minecraft client, int[] cr, BlockPos lever, int quoiZ, BlockPos follow) {
        java.util.List<Object[]> found = new java.util.ArrayList<>();
        for (int rx = 11; rx <= 19; rx++) {
            for (int rz = quoiZ - 3; rz <= quoiZ + 3; rz++) {
                BlockPos floor = PuzzleCoords.real(rx, 58, rz, cr);
                double stand = MazeWalk.standHeight(client.level, floor.getX(), floor.getY() + 1, floor.getZ());
                if (Double.isNaN(stand) || Math.abs(stand - (floor.getY() + 1)) > 1.0e-6) {
                    continue; // he must end on the floor itself: the auto clicks only at that exact height
                }
                Vec3 eye = new Vec3(floor.getX() + 0.5, stand + AutoPuzzleUtil.EYE_STANDING, floor.getZ() + 0.5);
                if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, lever) > SPOT_REACH * SPOT_REACH) {
                    continue;
                }
                // A click due right after this one, too soon for a warp between (soonAfter): a spot that reaches it
                // as well comes first, so both go from here.
                double penalty = follow != null
                        && com.killer560.hub.util.BlockHits.boxDistanceSq(eye, follow) > SPOT_REACH * SPOT_REACH ? 100.0 : 0.0;
                found.add(new Object[]{penalty + Math.abs(rx - 15) + Math.abs(rz - quoiZ) * 1.01, floor});
            }
        }
        found.sort((a, b) -> Double.compare((Double) a[0], (Double) b[0]));
        for (Object[] f : found) {
            BlockPos floor = (BlockPos) f[1];
            if (AutoPuzzleUtil.at(client.player, floor)
                    || AutoPuzzleUtil.etherwarpAim(client.level, client.player, floor) != null) {
                return floor;
            }
        }
        return null;
    }

    /** What the auto last said it was waiting for, so a refusal is one INFO line per change, not one a tick. */
    private static String loggedWait = null;

    private static void waitFor(String why) {
        if (!why.equals(loggedWait)) {
            loggedWait = why;
            LOGGER.info("[AutoPuzzles] Water: waiting - {}", why);
        }
    }

    /** Resets of a failed board this visit before the auto gives up on it (killer560 11-29: "make backups if it does fail"). */
    static final int MAX_RECOVERIES = 2;
    private static int recoverySeen;
    private static int recoveryTries;

    /**
     * The solver found the board failed ({@link WaterSolverFeature#recoverySerial} moved): leave the chest and click its reset
     * levers, up to {@link #MAX_RECOVERIES} times a visit, then stop for this room so Autopilot moves on. True while the water
     * drains after a reset (nothing to click), and on the tick it gives up.
     */
    private static boolean recovery(Minecraft client) {
        int serial = WaterSolverFeature.recoverySerial();
        if (serial != recoverySeen) {
            recoverySeen = serial;
            atChest = false;
            CHEST.reset(client);
            WaterGates.disarm();
            if (++recoveryTries > MAX_RECOVERIES) {
                stoppedThisRoom = true;
                CAMERA.release(client.player);
                AutoReposition.releaseSneak(client);
                AutoPuzzleActivity.gaveUp(ROOM);
                AutoPuzzleActivity.ended();
                LOGGER.info("[AutoPuzzles] Water: board failed again after {} resets - stopping for this room", MAX_RECOVERIES);
                ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Water Board: "), ModChat.bad("still not solved after "
                        + MAX_RECOVERIES + " resets"), ModChat.text(" - auto stopped for this room."));
                return true;
            }
            LOGGER.info("[AutoPuzzles] Water: board failed - clicking its levers back (reset {} of {})", recoveryTries,
                    MAX_RECOVERIES);
            ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Water Board: "), ModChat.bad("board failed"),
                    ModChat.text(" - resetting it (" + recoveryTries + " of " + MAX_RECOVERIES + ")."));
        }
        if (WaterSolverFeature.recovering() && WaterSolverFeature.nextClick() == null) {
            waitFor("the water to drain after the reset");
            return true;
        }
        return false;
    }


    /**
     * The lever click, with a sneak the last warp left down: an unshift packet before it and the sneak again right after,
     * all in this tick, so the server takes the click unsneaked (a sneaking click with an item is an item use) yet its
     * eye stays crouched and the next warp can go the tick after, aimed from the crouched eye.
     */
    private static boolean clickBetweenSneaks(Minecraft client, LocalPlayer player, BlockPos pos) {
        var in = player.getLastSentInput();
        if (!in.shift() || client.getConnection() == null) {
            return AutoPuzzleUtil.interactBlock(client, pos);
        }
        var up = new net.minecraft.world.entity.player.Input(in.forward(), in.backward(), in.left(), in.right(), in.jump(),
                false, in.sprint());
        var conn = client.getConnection();
        com.killer560.hub.zpew.ZeroPingEtherwarp.keepSneakAge(() -> conn.send(
                new net.minecraft.network.protocol.game.ServerboundPlayerInputPacket(up)));
        var keys = player.input.keyPresses; // the click runs unsneaked here too, as it does at the server
        player.input.keyPresses = up;
        boolean ok;
        try {
            ok = AutoPuzzleUtil.interactBlock(client, pos);
        } finally {
            player.input.keyPresses = keys;
        }
        com.killer560.hub.zpew.ZeroPingEtherwarp.keepSneakAge(() -> conn.send(
                new net.minecraft.network.protocol.game.ServerboundPlayerInputPacket(in)));
        REPOSITION.useNotBefore(com.killer560.hub.util.ActionGate.currentTick() + 1); // see useNotBefore
        LOGGER.info("[AutoPuzzles] Water: lever click sent between an unshift and a reshift packet tick={}", nowTick());
        return ok;
    }

    private static void reset(Minecraft client) {
        recoverySeen = WaterSolverFeature.recoverySerial();
        recoveryTries = 0;
        loggedWait = null;
        REPOSITION.cancel(client);
        REPOSITION.keepSneak = false;
        AutoReposition.releaseSneak(client);
        CAMERA.release(client.player);
        atChest = false;
        CHEST.reset(client);
        WaterGates.disarm();
        stoppedThisRoom = false;
        startAreaAttempted = false;
    }
}
