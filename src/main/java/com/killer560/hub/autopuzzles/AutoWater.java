package com.killer560.hub.autopuzzles;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.puzzlesolvers.WaterSolverFeature;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * Auto Water Board: on the lever floor it flips the soonest due lever (from {@link WaterSolverFeature}'s timings for it, the solver's card on or off) with a
 * no-rotate interact, turning the body to the next lever early so the click goes on the tick the countdown reaches it.
 * With "Etherwarp Reposition" on it walks or warps to a spot that reaches each lever, then to the chest spot (on foot only when
 * that arrives before the lever is due); on a fresh room
 * visit it first walks to the room's start spot via {@link AutoPuzzleUtil#pathIfMapOn} (needs Interactive Map on).
 */
public final class AutoWater {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String ROOM = "Water Board";
    /** Measured block reach, squared. */
    private static final double REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;
    /** AutoClearUtils' own "Water Board" room override - the doorway-side spot, not a guess. */
    private static final int[] START_SPOT_RELATIVE = com.killer560.hub.livemap.autoclear.AutoClearUtils.roomOverride(ROOM);

    private static final AutoGuard GUARD = new AutoGuard("Auto Water Board", "Water Board Solver");
    /** Held from the first reposition warp until the chest spot (see {@link FreeCam}). */
    private static final FreeCam CAMERA = new FreeCam("Water");
    private static final AutoReposition REPOSITION = new AutoReposition("Water", CAMERA, true);
    /** The reward chest at relative (15, 56, 22). Hypixel keeps it locked until the last gate ({@link WaterGates}) is
     *  out of the way; it is clicked that tick and again only when the server answers "locked" or not at all. */
    private static final RewardChest CHEST = new RewardChest("Water Board", new int[]{15, 56, 22},
            new int[]{0, 50, 0, 30, 64, 30}, 1, AutoWater::chestUnlocked);
    /** testkit: forces the unlock signal (null = the real one). */
    private static Boolean unlockForTest;

    /**
     * True once the last gate is out of the way ({@link WaterGates}) or Hypixel calls the puzzle done (tab list check or
     * cleared map room). Null when nothing can say yet.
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
                || DungeonModel.hasRoomStates() ? Boolean.FALSE : null;
    }

    public static void setUnlockForTest(Boolean unlocked) {
        unlockForTest = unlocked;
    }

    public static int chestClicksForTest() {
        return CHEST.clicks();
    }

    /** testkit (a Grim session, no dungeon room): claim the chest at {@code pos}; tick it with {@link #chestTickForTest}. */
    public static void chestStartAtForTest(net.minecraft.core.BlockPos pos) {
        CHEST.startAt(pos);
    }

    public static void chestTickForTest() {
        AutoPuzzleUtil.turnTick(Minecraft.getInstance());
        CHEST.tick(Minecraft.getInstance());
    }

    private static final String WALKER = "Auto Water";
    /** Ticks on top of a walk's own estimate: it runs up to 5 over (the first ticks still sneaking), then the turn and the click. */
    private static final int WALK_SPARE = 9;
    /** Where the walk under way ends, and whether it is the one to the chest spot. */
    private static BlockPos walkTo;
    private static boolean walkChest;
    /** A walk that got stuck, fell behind or met his keys: the next move is a warp. */
    private static boolean walkRefused;

    private static boolean walking() {
        return ShortWalk.isActive(WALKER);
    }

    /** Ticks until {@code click} is due; 0 before the water, when every tick counts. */
    private static long dueIn(WaterSolverFeature.NextClick click) {
        long opened = WaterSolverFeature.getOpenedWaterTick();
        return opened == -1 ? 0L : opened + Math.round(click.time() * 20) - WaterSolverFeature.getTickCounter();
    }

    /** Walks onto {@code floor} when the walk is surely over {@code ticks} from now; a warp is left otherwise. */
    private static boolean walkOnto(Minecraft client, LocalPlayer player, BlockPos floor, long ticks, boolean chest) {
        if (ticks <= WALK_SPARE || walkRefused || !ShortWalk.mixinApplied() || Activities.isRunning("shortwalk")
                || !player.onGround() && AutoPuzzleUtil.settledFeet(player) == player.getY() || hisKeys(client)) {
            return false;
        }
        ShortWalk.Plan plan = ShortWalk.plan(client.level, player, floor.above(), null);
        if (plan == null || plan.ticks() + WALK_SPARE + com.killer560.hub.util.ServerLag.expectedDelayTicks() > ticks
                || !onFloor(client.level, player.position(), plan, floor.getY() + 1)) {
            return false;
        }
        AutoReposition.releaseSneak(client);
        if (client.options.keyShift.isDown()) {
            return false; // he holds sneak himself
        }
        CAMERA.engage(player);
        walkTo = floor;
        walkChest = chest;
        ShortWalk.start(plan, WALKER);
        ShortWalk.keepFlat();
        LOGGER.info("[AutoPuzzles] Water: walking onto {} ({} tick(s) estimated, {} until due), no warp tick={}",
                AutoPuzzleUtil.fmt(floor), plan.ticks(), ticks, nowTick());
        stepWalk(client, player, ticks);
        return true;
    }

    /** Whether the walk stays on the lever floor: a step off it is a fall into the water channels, with no way back up. */
    private static boolean onFloor(Level level, Vec3 from, ShortWalk.Plan plan, double feet) {
        if (plan.jumps() > 0) {
            return false;
        }
        for (Vec3 to : plan.points()) {
            if (Math.abs(to.y - feet) > 0.1) {
                return false;
            }
            if (!ShortWalk.floored(level, from, to)) return false;
            from = to;
        }
        return true;
    }

    private static boolean hisKeys(Minecraft client) {
        return client.options.keyUp.isDown() || client.options.keyDown.isDown() || client.options.keyLeft.isDown()
                || client.options.keyRight.isDown() || client.options.keyJump.isDown();
    }

    /** One tick of the walk, {@code ticks} before what it is for is due. */
    private static void stepWalk(Minecraft client, LocalPlayer player, long ticks) {
        double left = Math.hypot(walkTo.getX() + 0.5 - player.getX(), walkTo.getZ() + 0.5 - player.getZ());
        double need = left / Math.max(0.05, ShortWalk.topSpeed(player)) + 2.0; // the turn and its click
        if (hisKeys(client)) {
            endWalk("his own keys", true);
        } else if (need > ticks) {
            endWalk(String.format(java.util.Locale.US, "behind: %.1f blocks left, %d tick(s) until due", left, ticks), true);
        } else {
            ShortWalk.Status status = ShortWalk.tick(client.level, player,
                    yaw -> AutoPuzzleUtil.rotateCamera(player, yaw, player.getXRot()));
            if (status != ShortWalk.Status.WALKING) {
                endWalk(status.name().toLowerCase(java.util.Locale.ROOT), status != ShortWalk.Status.ARRIVED);
            }
        }
    }

    private static void endWalk(String why, boolean refuse) {
        if (walking()) {
            ShortWalk.stop(why);
            LOGGER.info("[AutoPuzzles] Water: walk onto {} over - {} tick={}", AutoPuzzleUtil.fmt(walkTo), why, nowTick());
        }
        walkRefused |= refuse;
    }

    /** testkit (a Grim session, no room): the lever walk onto the floor block {@code floor}, and one tick of it. */
    public static boolean walkForTest(net.minecraft.core.BlockPos floor) {
        Minecraft client = Minecraft.getInstance();
        walkRefused = false;
        return walkOnto(client, client.player, floor, 1000, false);
    }

    public static boolean walkTickForTest() {
        Minecraft client = Minecraft.getInstance();
        if (walking()) {
            stepWalk(client, client.player, 1000);
        }
        return walking();
    }

    /** testkit (a Grim session, no room): one lever click as the lever step sends it, on {@code pos}. */
    public static boolean leverClickForTest(net.minecraft.core.BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        AutoPuzzleUtil.turnTick(client);
        return AutoPuzzleUtil.gateWorldClick(client, pos) && AutoPuzzleUtil.interactBlock(client, pos);
    }

    public static boolean chestActiveForTest() {
        return CHEST.isActive();
    }

    private static boolean atChest = false;
    /** Where to stand for the chest he left locked after the last lever ({@code ClearHooks.leaveForChest}), else null. */
    private static BlockPos chestLeft;
    private static long chestDueTick;
    /** Ticks from the last lever to the last door by the solver's plan. */
    private static int chestWait;
    private static final int MAX_LAST_WAIT_TICKS = 200;
    /** The same before the board's plan is known: 19 to 159 on 58 real boards, 47 in the middle. */
    public static final int LAST_WAIT_TICKS = 47;

    /** The spot to open the chest from that he left for later, or null. */
    public static BlockPos chestLeft() {
        return chestLeft;
    }

    /** Ticks until the chest he left should unlock, 0 once it is due. */
    public static int chestDueIn() {
        return (int) Math.max(0, chestDueTick - nowTick());
    }

    private static boolean stoppedThisRoom = false;
    private static boolean wasInRoom = false;
    /** Whether the one-shot "walk to the start area" has been attempted for this room visit yet. */
    private static boolean startAreaAttempted = false;

    /** Whether the auto plays the board here, its chest included ({@link PuzzleHooks#waterChest}). */
    static boolean playsBoard() {
        return AutoPuzzlesConfig.getInstance().isAutoWaterEnabled() && !stoppedThisRoom && GUARD.fresh();
    }

    /** Logging only: the tick this room visit began. */
    private static long roomStartTick = 0L;

    private static long nowTick() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    private AutoWater() {
    }

    static void levelChanged(Minecraft client) {
        GUARD.levelChanged();
        endWalk("world change", false);
        CAMERA.drop();
        reset(client);
        chestLeft = null;
    }

    static void tick(Minecraft client, String roomName) {
        // nextClick() walks every lever's times: only run it while the guard can learn from it or the auto runs.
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
            }
            wasInRoom = false;
            return;
        }
        if (!observing) {
            next = WaterSolverFeature.nextClick();
        }
        if (!wasInRoom) {
            roomStartTick = nowTick();
            atChest = chestLeft != null;
            LOGGER.info("[AutoPuzzles] Water: entered the room - counted={} next={} reposition={} tick={}{}",
                    WaterSolverFeature.getCountedClicks(), next == null ? "none" : AutoPuzzleUtil.fmt(next.pos()),
                    cfg.isEtherwarpReposition(), roomStartTick, !atChest ? "" : ", for the chest left "
                            + (roomStartTick - chestDueTick + chestWait) + " tick(s) ago");
        }
        wasInRoom = true;
        if (com.killer560.hub.autoclear.ClearHooks.gapAway.getAsBoolean()) {
            if (chestLeft != null) {
                WaterSolverFeature.keepBoardWhileAway(); // every tick: he may also pass through on the way elsewhere
            }
            endWalk("out on a puzzle gap", false);
            CAMERA.release(client.player);
            return; // out on a puzzle gap: marking the room's activity again would hold the clear
        }
        CAMERA.keep(client.player);
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        // Over the lever floor (its y 58 + 1, room-relative: the sim shifts every room); a warp lands him 0.05 over it for one tick.
        double over = client.player.getY() - (59.0 + com.killer560.hub.livemap.DungeonLayout.simYOffset());
        if (!startAreaAttempted && !atChest && cr != null && com.killer560.hub.util.ModScreens.automationMayRun(client)) {
            // Pure navigation, tried once per room visit regardless of the solver state below.
            BlockPos start = START_SPOT_RELATIVE == null ? null
                    : PuzzleCoords.real(START_SPOT_RELATIVE[0], START_SPOT_RELATIVE[1], START_SPOT_RELATIVE[2], cr);
            if (start == null) {
                LOGGER.info("[AutoPuzzles] Water: start-area walk skipped - no room override spot for {}", ROOM);
                startAreaAttempted = true; // no known spot for this room name - nothing to walk to, don't retry forever
            } else if (AutoPuzzleUtil.at(client.player, start) || over == 0.0
                    || cfg.isEtherwarpReposition() && over > 0.0 && over < AutoPuzzleUtil.LANDING_HOVER) {
                // Already on the lever floor: the lever logic warps him wherever each lever needs him.
                LOGGER.info("[AutoPuzzles] Water: start-area walk not needed - already on the lever floor at {}",
                        client.player.blockPosition().toShortString());
                startAreaAttempted = true;
            } else if (AutoPuzzleUtil.pathIfMapOn(start, null)) {
                LOGGER.info("[AutoPuzzles] Water: start-area walk queued to {} from {} tick={}", AutoPuzzleUtil.fmt(start),
                        client.player.blockPosition().toShortString(), nowTick());
                startAreaAttempted = true;
            }
        }
        if (Activities.isRunning("mapwarps")) {
            waitFor("the Interactive Map is moving him (start-area walk or another)");
            return; // still walking to the start area (ours or someone else's) - the levers can wait
        }
        if (stoppedThisRoom || !GUARD.fresh()) {
            waitFor(stoppedThisRoom ? "stopped for this room" : "the solver's data predates this world");
            endWalk("stopped", false);
            CAMERA.release(client.player);
            return;
        }
        if (recovery(client)) {
            return;
        }
        LocalPlayer player = client.player;
        if (atChest) {
            // Secret Aura leaves the chest to the auto (playsBoard).
            if (cr != null) {
                WaterGates.arm(cr);
            }
            CHEST.start();
            CHEST.tick(client);
            if (CHEST.isFinished()) {
                chestLeft = null;
            }
            return;
        }
        if (cr == null || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            waitFor(cr == null ? "the room's rotation is not known yet" : "a screen is open");
            endWalk("a screen is open", false);
            return;
        }
        if (REPOSITION.isActive()) {
            REPOSITION.tick(client);
            if (REPOSITION.isActive()) {
                return;
            }
            // Landed this tick: carry on below - the body turns to the next lever now, so the click can go next tick.
        }
        if (walking()) {
            stepWalk(client, player, walkChest ? chestDueTick - nowTick() : next == null ? 0 : dueIn(next));
            if (walking()) {
                return;
            }
        }
        double feet = AutoPuzzleUtil.settledFeet(player) - (59.0 + com.killer560.hub.livemap.DungeonLayout.simYOffset());
        if (feet < 0.0 || feet >= AutoPuzzleUtil.LANDING_HOVER) { // a carpet on the floor is 0.0625 high
            waitFor(String.format(java.util.Locale.US, "not on the lever floor (feet y %.2f, the floor is %d)",
                    player.getY(), 59 + com.killer560.hub.livemap.DungeonLayout.simYOffset()));
            return;
        }
        boolean reposition = cfg.isEtherwarpReposition();
        if (next == null) {
            if (WaterSolverFeature.getCountedClicks() > 0) {
                // The reference chest: all clicks done - warp to the chest spot and let go of sneak.
                BlockPos chestSpot = PuzzleCoords.real(15, 58, 22, cr);
                // A warp onto the chest spot that cannot start is skipped; the chest step gets him into reach itself.
                if (reposition && !AutoPuzzleUtil.at(player, chestSpot)
                        && walkOnto(client, player, chestSpot, chestDueTick - nowTick(), true)) {
                    return;
                }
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
            if (opened != -1) {
                waitLeft = (long) Math.ceil(remaining);
                waitAt = nowTick();
            }
            waitFor("next lever " + AutoPuzzleUtil.fmt(next.pos()) + " (" + (next.water() ? "water" : "timed")
                    + ", at " + next.time() + " s) not due yet - water " + (opened == -1 ? "not opened"
                    : "opened at solver tick " + opened));
            return; // standing on its spot with the body already on the lever (prepare): it goes the tick it is due
        }
        // To the BOX, not the center: the server's 4.5 limit is measured to the box.
        double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), next.pos());
        if (AutoReposition.mustStandFor(player)) {
            // A sneaking click with such an item in hand is a use of the item. A landing has let its sneak go already (heard this tick);
            // one he holds himself is let up for the click, which goes next tick: a timed lever cannot wait for him.
            AutoReposition.sneakUp(client);
            aimBody(player, next.pos());
            waitFor("letting go of sneak before the click on " + AutoPuzzleUtil.fmt(next.pos()));
            return;
        }
        if (distSq > REACH_SQ) {
            waitFor(String.format(java.util.Locale.US, "not clicking %s - out of reach (%.2f blocks)",
                    AutoPuzzleUtil.fmt(next.pos()), Math.sqrt(distSq)));
            AutoPuzzleActivity.waitsForHim(CAMERA);
            return;
        }
        if (!aimedAt(player, next.pos())
                || !AutoPuzzleUtil.heardLookMeets(player, AutoPuzzleUtil.settledEye(player), next.pos())) {
            // Normally done ahead of time by prepare(). Turn here ourselves: gateWorldClick's TurnFirst would read this auto's
            // free camera as another turn and wait 10 ticks. The click waits for the turn to be HEARD (the movement packet
            // that reports it), or the server still holds the warp's look and rejects the click.
            aimBody(player, next.pos()); // a no-op when the body already looks at it
            waitFor("turning to " + AutoPuzzleUtil.fmt(next.pos()) + " (the click goes next tick, once the turn is heard)");
            return;
        }
        if (WaterSolverFeature.doorsMoving()) {
            waitFor("the wool is still moving into place");
            return;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, next.pos())) {
            return; // gate held this tick back (or the body was turned to it) - the lever stays due, nothing marked
        }
        int countedBefore = WaterSolverFeature.getCountedClicks();
        if (!AutoPuzzleUtil.interactBlock(client, next.pos())) {
            LOGGER.warn("[AutoPuzzles] Water: no clickable shape at {} - stopping for this room", next.pos());
            stoppedThisRoom = true;
            AutoPuzzleActivity.gaveUp(ROOM);
            return;
        }
        loggedWait = null;
        walkRefused = false;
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
            AutoPuzzleActivity.gaveUp(ROOM);
            return;
        }
        // No gap: this same tick the body turns to what comes next (next lever or the warp toward it), so the use
        // goes the very next tick; the movement packet reporting the turn leaves after the click.
        WaterSolverFeature.NextClick after = WaterSolverFeature.nextClick();
        if (after != null) {
            LOGGER.info("[AutoPuzzles] Water: next after the click: lever {} at {} s ({} in reach from here)",
                    AutoPuzzleUtil.fmt(after.pos()), after.time(), inReach(player.getEyePosition(), after.pos()) ? "is"
                            : "not");
            prepare(client, player, cr, after, reposition);
        } else {
            BlockPos chestSpot = PuzzleCoords.real(15, 58, 22, cr);
            chestLeft = chestSpot;
            long finish = WaterSolverFeature.finishTick();
            chestWait = finish < 0 ? LAST_WAIT_TICKS : (int) Math.clamp(finish - WaterSolverFeature.getTickCounter(), 0, MAX_LAST_WAIT_TICKS);
            chestDueTick = nowTick() + chestWait;
            if (!WaterSolverFeature.planning() && com.killer560.hub.autoclear.ClearHooks.leaveForChest.test(() -> {
                AutoReposition.releaseSneak(client);
                CAMERA.release(player);
            })) {
                return;
            }
            chestLeft = null;
            if (reposition && !AutoPuzzleUtil.at(player, chestSpot)
                    && !(finish >= 0 && walkOnto(client, player, chestSpot, chestWait, true))) {
                boolean started = REPOSITION.start(client, chestSpot, false, false, false);
                LOGGER.info("[AutoPuzzles] Water: last lever clicked - warp to the chest spot {} {}",
                        AutoPuzzleUtil.fmt(chestSpot), started ? "started" : "could not start (retried next tick)");
            } else if (!walking()) {
                LOGGER.info("[AutoPuzzles] Water: last lever clicked - {}", reposition ? "already on the chest spot"
                        : "reposition off, staying here");
            }
        }
    }

    /**
     * Gets him ready for {@code next}: when out of reach (and Etherwarp Reposition is on) starts a warp onto a spot that
     * reaches it and returns true; otherwise turns the body onto the lever unless the reported look already meets it.
     */
    private static boolean prepare(Minecraft client, LocalPlayer player, int[] cr, WaterSolverFeature.NextClick next,
                                   boolean reposition) {
        int z = spotZ(next.relativeZ());
        if (z == Integer.MIN_VALUE) {
            waitFor("next lever " + AutoPuzzleUtil.fmt(next.pos()) + " has an unknown relative z " + next.relativeZ());
            return true;
        }
        Vec3 eye = AutoPuzzleUtil.settledEye(player); // the landing's own tick still has the crouched one
        BlockPos follow = reposition ? soonAfter(next) : null;
        if (follow != null && inReach(eye, next.pos()) && !inReach(eye, follow) && warpFits(next)) {
            // The lever due right after this one leaves no time for a warp between: he goes now where both are in reach.
            if (walkToSpot(client, player, cr, next, z, follow, true)) {
                return true;
            }
            BlockPos spot = leverSpot(client, cr, next.pos(), z, follow, true);
            if (spot != null && REPOSITION.start(client, spot, false, false, false)) {
                LOGGER.info("[AutoPuzzles] Water: warping onto {} for levers {} and {}, due close together, tick={}", AutoPuzzleUtil.fmt(spot),
                        AutoPuzzleUtil.fmt(next.pos()), AutoPuzzleUtil.fmt(follow), nowTick());
                return true;
            }
        }
        if (reposition && !inReach(eye, next.pos())) {
            // Warp only when the lever is NOT already in reach, and onto a spot from which it is: the center line (15,58,z)
            // is 4.52-4.54 from the side levers, past the 4.5 limit. See leverSpot.
            if (walkToSpot(client, player, cr, next, z, follow, false)) {
                return true;
            }
            BlockPos spot = leverSpot(client, cr, next.pos(), z, follow, false);
            if (spot == null) {
                waitFor("no standable spot on the lever floor has " + AutoPuzzleUtil.fmt(next.pos()) + " in reach");
                return true;
            }
            if (!AutoPuzzleUtil.at(player, spot)) {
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
        if (inReach(eye, next.pos()) && !aimedAt(player, next.pos())) {
            aimBody(player, next.pos());
        }
        return false;
    }

    /** The lever spot's z for the spot (15, 58, z): the lever's own z for 20/15, 9 for 10/5. */
    private static int spotZ(int relativeZ) {
        return switch (relativeZ) {
            case 20, 15 -> relativeZ;
            case 10, 5 -> 9;
            default -> Integer.MIN_VALUE;
        };
    }

    /** Whether a warp to another spot is over before {@code next} is due: the water lever that starts the clock waits for him. */
    private static boolean warpFits(WaterSolverFeature.NextClick next) {
        long opened = WaterSolverFeature.getOpenedWaterTick();
        return opened == -1 ? next.water() : opened + Math.round(next.time() * 20) - WaterSolverFeature.getTickCounter() >= WARP_TICKS;
    }

    /** Ticks from a lever click to one from another spot, 5 to 8 on Hypixel: what Auto Water Board's own clicks leave between two spots. */
    private static final int WARP_TICKS = 8;

    /**
     * The click of another lever after {@code next}, when it is due too soon for a warp in between: the wait from the click to the use, the
     * server's round trip and any stall, and a tick to turn onto the lever. A spot reaching both saves that warp. Null when there is time.
     * Before the water nothing is due, and a spot reaching both levers always saves one.
     */
    private static BlockPos soonAfter(WaterSolverFeature.NextClick next) {
        java.util.List<WaterSolverFeature.NextClick> upcoming = WaterSolverFeature.upcomingClicks();
        int at = 1;
        while (at < upcoming.size() && upcoming.get(at).pos().equals(next.pos())) {
            at++; // the same lever again, from the same spot
        }
        if (at >= upcoming.size()) {
            return null;
        }
        WaterSolverFeature.NextClick then = upcoming.get(at);
        int travel = REPOSITION.lastTravelTicks() >= 0 ? REPOSITION.lastTravelTicks() : 4;
        long budget = com.killer560.hub.util.ClickGap.CLICK_TO_WARP_TICKS + travel + com.killer560.hub.util.ServerLag.expectedDelayTicks() + 1;
        double gapTicks = (then.time() - upcoming.get(at - 1).time()) * 20.0;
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
    /** The same for a spot walked to, where he stops up to half a block off its middle. */
    private static final double WALK_REACH = 4.0;

    private static boolean inReach(Vec3 eye, BlockPos lever) {
        return com.killer560.hub.util.BlockHits.boxDistanceSq(eye, lever) <= REACH_SQ;
    }

    /** Starts a walk to a lever spot that is over before {@code next} is due, the spot reaching the most first. */
    private static boolean walkToSpot(Minecraft client, LocalPlayer player, int[] cr, WaterSolverFeature.NextClick next,
                                      int spotZ, BlockPos follow, boolean both) {
        long ticks = dueIn(next);
        if (ticks <= WALK_SPARE || walkRefused || com.killer560.hub.autoclear.ClearHooks.waitsSpent.getAsBoolean()) {
            return false; // no walk is that short: spare the search
        }
        java.util.List<BlockPos> spots = spots(client, cr, next.pos(), spotZ, follow, both, WALK_REACH, player.position());
        for (int i = 0; i < spots.size() && i < 3; i++) {
            if (!AutoPuzzleUtil.at(player, spots.get(i)) && walkOnto(client, player, spots.get(i), ticks, false)) {
                return true;
            }
        }
        return false;
    }

    /** The first of {@link #spots} by the middle of the lever's row that he is on or can etherwarp onto. */
    private static BlockPos leverSpot(Minecraft client, int[] cr, BlockPos lever, int spotZ, BlockPos follow, boolean both) {
        for (BlockPos floor : spots(client, cr, lever, spotZ, follow, both, SPOT_REACH, null)) {
            if (AutoPuzzleUtil.at(client.player, floor)
                    || AutoPuzzleUtil.etherwarpAim(client.level, client.player, floor) != null) {
                return floor;
            }
        }
        return null;
    }

    /**
     * The spots around {@code (15, 58, spotZ)} whose STANDING eye is within {@code reach} of the lever's box, read off the
     * world, so it is the same on Hypixel and in the sim. Best first: reaching {@code follow}, then for a warp
     * ({@code from} null) the row's middle, for a walk the most of the clicks after this one in a row (each a move saved)
     * and then the nearest to {@code from}.
     */
    private static java.util.List<BlockPos> spots(Minecraft client, int[] cr, BlockPos lever, int spotZ, BlockPos follow,
                                                  boolean both, double reach, Vec3 from) {
        java.util.List<WaterSolverFeature.NextClick> upcoming = WaterSolverFeature.upcomingClicks();
        java.util.List<Object[]> found = new java.util.ArrayList<>();
        for (int rx = 11; rx <= 19; rx++) {
            for (int rz = spotZ - 3; rz <= spotZ + 3; rz++) {
                BlockPos floor = PuzzleCoords.real(rx, 58, rz, cr);
                double stand = MazeWalk.standHeight(client.level, floor.getX(), floor.getY() + 1, floor.getZ());
                if (Double.isNaN(stand) || Math.abs(stand - (floor.getY() + 1)) > 1.0e-6) {
                    continue; // he must end on the floor itself: the auto clicks only at that exact height
                }
                Vec3 eye = new Vec3(floor.getX() + 0.5, stand + AutoPuzzleUtil.EYE_STANDING, floor.getZ() + 0.5);
                if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, lever) > reach * reach) {
                    continue;
                }
                // A click due right after this one, too soon for a warp between (soonAfter): a spot that reaches it
                // as well comes first, so both go from here.
                boolean misses = follow != null
                        && com.killer560.hub.util.BlockHits.boxDistanceSq(eye, follow) > reach * reach;
                if (both && misses) {
                    continue;
                }
                int run = 0; // ranks walking spots only: a warp's spot is what the lever waits spent elsewhere are priced from
                for (WaterSolverFeature.NextClick then : from == null ? java.util.List.<WaterSolverFeature.NextClick>of() : upcoming) {
                    if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, then.pos()) > reach * reach) {
                        break;
                    }
                    run++;
                }
                double rank = from == null ? (misses ? 100.0 : 0.0) + Math.abs(rx - 15) + Math.abs(rz - spotZ) * 1.01
                        : (misses ? 10000.0 : 0.0) - 100.0 * run
                        + Math.hypot(floor.getX() + 0.5 - from.x, floor.getZ() + 0.5 - from.z);
                found.add(new Object[]{rank, floor});
            }
        }
        found.sort((a, b) -> Double.compare((Double) a[0], (Double) b[0]));
        return found.stream().map(f -> (BlockPos) f[1]).toList();
    }

    /** The last measured wait for a lever ({@link #leverDueIn}): ticks left, and the client tick it was measured. */
    private static long waitLeft = -1L;
    private static long waitAt = Long.MIN_VALUE / 2;

    /**
     * Ticks until the next lever is due while the auto stands on that lever's spot with the water open and nothing else to
     * do (measured this tick or the last), else -1: the wait Dungeons Autopilot's Leave Rooms Early may spend elsewhere.
     * Nobody needs to stand there while the water flows; the lever only has to be clicked on its tick.
     */
    public static long leverDueIn() {
        long since = nowTick() - waitAt;
        return since <= 1 && wasInRoom && !atChest && !REPOSITION.isActive() && !walking() ? waitLeft - since : -1L;
    }

    /** What the auto last said it was waiting for, so a refusal is one INFO line per change, not one a tick. */
    private static String loggedWait = null;

    private static void waitFor(String why) {
        if (!why.equals(loggedWait)) {
            loggedWait = why;
            LOGGER.info("[AutoPuzzles] Water: waiting - {}", why);
        }
    }

    private static int planSeen;

    /** The solver replaced its clicks after a mistake: leave the chest for them. True while it still works them out. */
    private static boolean recovery(Minecraft client) {
        int plan = WaterSolverFeature.planSerial();
        if (plan != planSeen) {
            planSeen = plan;
            atChest = false;
            chestLeft = null;
            CHEST.reset(client);
            WaterGates.disarm();
            LOGGER.info("[AutoPuzzles] Water: the solver made a new plan - clicking it");
        }
        if (WaterSolverFeature.planning() && WaterSolverFeature.nextClick() == null) {
            waitFor("the solver's new clicks");
            return true;
        }
        return false;
    }

    private static void reset(Minecraft client) {
        planSeen = WaterSolverFeature.planSerial();
        loggedWait = null;
        REPOSITION.cancel(client);
        endWalk("reset", false);
        walkRefused = false;
        AutoReposition.releaseSneak(client);
        CAMERA.release(client.player);
        atChest = false;
        CHEST.reset(client);
        WaterGates.disarm();
        stoppedThisRoom = false;
        startAreaAttempted = false;
    }
}
