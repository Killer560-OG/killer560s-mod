package com.killer560.hub.autopuzzles;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.IcePathSolverConfig;
import com.killer560.hub.puzzlesolvers.IcePathSolverFeature;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.List;

/**
 * Auto Ice Path - port of 's {@code auto(...)} on top of {@link IcePathSolverFeature}.
 * Standing on the silverfish's cell (x/z of the silverfish, the ice's y), it shoots straight down (pitch 90) with the
 * yaw of the board direction toward the next stop, so the arrow knocks the silverfish that way, paced by the Shoot
 * cooldown. While the silverfish slides it waits. With "Etherwarp Reposition" on it also warps onto the silverfish's
 * cell (and, while it slides, onto the next stop); with it off you stand there yourself.
 * Safety addition: only fires while holding a shortbow (the reference relied on its reposition having swapped to one).
 * <p>
 * Miss cooldown removed (killer560, 2026-09-27: "For auto puzzles remove the miss cooldown."): it used to hold
 * every shot for an extra {@code missCooldownMs} on top of the Shoot cooldown in case that shot missed and the
 * silverfish never started sliding. Now the Shoot cooldown alone paces the next attempt, hit or miss.
 * <p>
 * <b>Every decline is logged</b> (2026-10-04, "auto ice path isn't working" with not one line from this class in
 * his log): each gate names itself once per change of reason, and every shot is logged with its yaw and target.
 */
final class AutoIcePath {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String ROOM = "Ice Path";
    /** Shots at one resting cell before it is worth a WARN that the silverfish is not moving. */
    private static final int STUCK_SHOTS = 3;

    private static final AutoGuard GUARD = new AutoGuard("Auto Ice Path", "Ice Path Solver");
    /** Held from the first aim until the silverfish reaches the exit (see {@link FreeCam}). */
    private static final FreeCam CAMERA = new FreeCam("IcePath");
    private static final AutoReposition REPOSITION = new AutoReposition("IcePath", CAMERA);
    /** The reward chest in the alcove past the exit gap (row -1 is relative z 25; see {@link RewardChest}). */
    private static final RewardChest CHEST = new RewardChest("Ice Path", new int[]{15, 67, 27},
            new int[]{4, 60, 23, 26, 76, 31}, 1);
    /** The auto shot the silverfish at least once on this visit - so a silverfish that is gone is one it got out. */
    private static boolean shotThisVisit = false;
    /** Stops left when the last shot went - 1 means that shot sends it out of the exit. */
    private static int stopsLeftAtShot = Integer.MAX_VALUE;

    private static long lastShotTime = 0L;
    private static boolean wasInRoom = false;
    private static String lastSaid = null;
    private static BlockPos shotCell = null;
    private static int shotsAtCell = 0;

    private AutoIcePath() {
    }

    static void levelChanged(Minecraft client) {
        GUARD.levelChanged();
        CAMERA.drop();
        reset(client);
        CHEST.levelChanged();
    }

    /** One INFO line per change of state, so a per-tick decline is one line, not twenty a second. */
    private static void say(String what) {
        if (what.equals(lastSaid)) {
            return;
        }
        lastSaid = what;
        LOGGER.info("[AutoIcePath] {} (tick {})", what, com.killer560.hub.util.SessionRecorderSink.tick());
    }

    /** Tick of the first shot this visit, for elapsed-tick lines on the finish; -1 before it. */
    private static long firstShotTick = -1L;

    static void tick(Minecraft client, String roomName) {
        // Only read while the guard can still learn from it or the auto runs (fps-auto-1015).
        List<Vec3> path = GUARD.observing() ? IcePathSolverFeature.getPath() : null;
        if (path != null) {
            GUARD.observe(path.isEmpty());
        }
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        if (!ROOM.equals(roomName)) {
            if (wasInRoom) {
                reset(client);
                GUARD.leftRoom();
            }
            wasInRoom = false;
            lastSaid = null;
            return;
        }
        if (!cfg.isAutoIcePathEnabled()) {
            if (wasInRoom) {
                reset(client);
            }
            wasInRoom = false;
            if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
                say("in Ice Path - Auto Ice Path is off in settings");
            }
            return;
        }
        if (path == null) {
            path = IcePathSolverFeature.getPath();
        }
        if (!wasInRoom) {
            say("in Ice Path - auto on, reposition " + (cfg.isEtherwarpReposition() ? "on" : "off"));
        }
        wasInRoom = true;
        CAMERA.keep(client.player);
        if (!GUARD.solverOn(IcePathSolverConfig.getInstance().isEnabled())) {
            say("waiting: Ice Path Solver is off");
            CAMERA.release(client.player);
            return;
        }
        Silverfish fish = IcePathSolverFeature.getSilverfish();
        LocalPlayer player = client.player;
        if (!GUARD.fresh()) {
            say("waiting: solver data predates this world");
            return;
        }
        if (CHEST.isActive() || CHEST.isOwed()) {
            CHEST.start();
            CHEST.tick(client);
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            say("waiting: a screen is open");
            return;
        }
        if (shotThisVisit && !CHEST.isFinished() && ((fish == null && stopsLeftAtShot <= 1) || path.size() == 1)) {
            // Solved: the silverfish is out (Hypixel takes it away at the exit). Nothing opened the reward chest
            // after this before (killer560, 2026-10-15) - Secret Aura skips Ice Path entirely.
            LOGGER.info("[AutoIcePath] solved: fish={} stopsLeftAtShot={} pathSize={} shots at last cell={} -"
                            + " starting the reward chest, {} tick(s) since the first shot (tick {})",
                    fish == null ? "gone" : AutoPuzzleUtil.fmt(fish.blockPosition()), stopsLeftAtShot, path.size(),
                    shotsAtCell, firstShotTick < 0 ? -1 : com.killer560.hub.util.SessionRecorderSink.tick() - firstShotTick,
                    com.killer560.hub.util.SessionRecorderSink.tick());
            CAMERA.release(player);
            REPOSITION.cancel(client);
            AutoReposition.releaseSneak(client);
            CHEST.start();
            CHEST.tick(client);
            return;
        }
        if (fish == null) {
            say("waiting: the solver has no silverfish");
            // The silverfish leaving the board is how a solved Ice Path ends (93-solve-icepath: "the silverfish is
            // out", then no fish and no path) - hand the camera back rather than hold it until he leaves the room.
            CAMERA.release(player);
            return;
        }
        if (path.size() < 2) {
            say(path.isEmpty() ? "waiting: the solver has no path yet" : "done: the silverfish is at the exit");
            if (!path.isEmpty()) {
                CAMERA.release(player);
            }
            return;
        }
        if (REPOSITION.isActive()) {
            REPOSITION.tick(client);
            if (REPOSITION.isActive() || !AutoReposition.landedThisTick()) {
                say(REPOSITION.isActive() ? "waiting: etherwarp reposition under way"
                        : "waiting: etherwarp reposition ended without a landing this tick");
                return;
            }
            LOGGER.info("[AutoIcePath] reposition landed at {} (tick {})", AutoPuzzleUtil.fmt(player.blockPosition()),
                    com.killer560.hub.util.SessionRecorderSink.tick());
            // Landed this tick: carry on below, so a second warp (onto the cell after a hop that sees it) is started in
            // this tick - its sneak taken straight back, its use next tick - while the shot waits for the next tick.
        }
        boolean reposition = cfg.isEtherwarpReposition();
        long now = System.currentTimeMillis();
        BlockPos nextSpot = BlockPos.containing(path.get(1));

        if (IcePathSolverFeature.isSilverfishMoving()) {
            if (reposition && !AutoPuzzleUtil.at(player, nextSpot)) {
                boolean started = REPOSITION.start(client, nextSpot, true, false, false);
                say("waiting: the silverfish is sliding - reposition onto the next stop " + AutoPuzzleUtil.fmt(nextSpot)
                        + (started ? " started" : " refused (no etherwarp line)"));
            } else {
                say("waiting: the silverfish is sliding");
            }
            return;
        }
        if (!AttackCooldown.shotReady(client, now - lastShotTime)) {
            return;
        }
        BlockPos fishPos = fish.blockPosition();
        // THE SOLVER'S OWN HEIGHT, not a literal 66 plus a correction.
        //
        // Every point in `path` is the solver's `PuzzleCoords.real(col, 66, row)`, so its y already IS the ice's
        // world height - whole-floor shift, per-room nudge and all. Re-deriving it here from the literal 66 meant
        // two expressions that had to stay equal, and they had already drifted apart once (the sim's floor shift
        // was missing) and would have drifted again the moment a room needed a nudge. `path.size() < 2` has
        // already been checked above, so element 0 exists.
        BlockPos currSpot = new BlockPos(fishPos.getX(), (int) Math.floor(path.get(0).y), fishPos.getZ());
        if (!AutoPuzzleUtil.at(player, currSpot)) {
            getOnto(client, player, currSpot, reposition);
            return;
        }
        if (AutoReposition.landedThisTick()) {
            LOGGER.info("[AutoIcePath] on the silverfish's cell {} - landed this tick, shot waits a tick (tick {})",
                    AutoPuzzleUtil.fmt(currSpot), com.killer560.hub.util.SessionRecorderSink.tick());
            return; // the shot goes the tick after the landing, not in it
        }
        AutoPuzzleUtil.BowState bow = AutoPuzzleUtil.holdShortbow(client, player);
        if (bow != AutoPuzzleUtil.BowState.HELD) {
            say(bow == AutoPuzzleUtil.BowState.NONE
                    ? "waiting: no shortbow (\"" + AutoPuzzleUtil.SHORTBOW_LORE + "\" in its lore) in the hotbar"
                    : "swapping to the shortbow");
            return; // fire on a later tick, once the swap has gone through
        }
        // The yaw of the BOARD direction, cell center to cell center - exactly along a row or a column.
        //
        // This was the yaw of `etherwarpDirection(nextSpot)`, the aim at whatever point on the next stop's block an
        // etherwarp ray could reach. From on top of the board the top-face center never matches (it is filed under
        // the air above) and the point used is one 0.001 from an EDGE of the next block, so the yaw was off the
        // board axis by up to 45 degrees for a stop one cell away - a coin toss between two directions on Hypixel
        // too - and the shot was refused outright whenever no such point was visible. The direction of a shove is a
        // board direction; no ray is needed to know it.
        float yaw = AutoPuzzleUtil.direction(Vec3.atCenterOf(currSpot), Vec3.atCenterOf(nextSpot))[0];
        CAMERA.engage(player); // before the aim turns him
        if (!AutoPuzzleUtil.useItemRotated(client, player, yaw, 90f)) {
            say("held: the action gate refused the shot from " + AutoPuzzleUtil.fmt(currSpot) + " toward "
                    + AutoPuzzleUtil.fmt(nextSpot));
            return; // gate held this tick back - no shot, so lastShotTime must not move
        }
        if (firstShotTick < 0) {
            firstShotTick = com.killer560.hub.util.SessionRecorderSink.tick();
        }
        lastShotTime = now;
        AttackCooldown.shotFired(client);
        shotThisVisit = true;
        stopsLeftAtShot = path.size() - 1;
        if (!currSpot.equals(shotCell)) {
            shotCell = currSpot;
            shotsAtCell = 0;
        }
        shotsAtCell++;
        lastSaid = null; // whatever it waits on after a shot is news again
        LOGGER.info("[AutoIcePath] shot {} from {} toward the next stop {} (yaw {}, pitch 90, item {}), {} stop(s)"
                        + " left, fish at {} (tick {})",
                shotsAtCell, AutoPuzzleUtil.fmt(currSpot), AutoPuzzleUtil.fmt(nextSpot),
                String.format(java.util.Locale.US, "%.1f", yaw), player.getMainHandItem().getHoverName().getString(),
                path.size() - 1, AutoPuzzleUtil.fmt(fishPos), com.killer560.hub.util.SessionRecorderSink.tick());
        if (shotsAtCell == STUCK_SHOTS) {
            LOGGER.warn("[AutoIcePath] {} shots from {} and the silverfish has not moved - the shots are landing"
                    + " (or not) without shoving it", STUCK_SHOTS, AutoPuzzleUtil.fmt(currSpot));
        }
    }

    /**
     * Gets him onto the silverfish's cell, the one spot the straight-down shot works from.
     *
     * <p>the reference only ever etherwarped there directly, and gave up (silently, until 2026-10-04) whenever that cell's top
     * face could not be seen. From the board itself it often cannot: the eye is 1.27 above the ice, so the ray to a
     * cell more than a few blocks off runs along the maze's own one-block pillars - the 93-solve run of 2026-10-04
     * stood at the room's spawn, six cells from the fish, and never moved. Three ways on, best first:
     * <ol>
     *   <li>one etherwarp straight onto the cell;</li>
     *   <li>two: onto an open board cell he CAN see, from which the fish's cell can be seen - checked from that
     *       cell's own sneaking eye, the way {@link AutoReposition} will aim from it. A neighbor of the fish's cell
     *       always qualifies when he can see it, because the aim from one cell away is steep enough to clear any
     *       pillar;</li>
     *   <li>a walk, through the Interactive Map's pathing ({@link AutoPuzzleUtil#pathIfMapOn}, which honors the
     *       auto-puzzle pathing toggle), to the block above the cell.</li>
     * </ol>
     * Each refusal names itself once, so a stall says which of the three ran out.
     */
    private static void getOnto(Minecraft client, LocalPlayer player, BlockPos currSpot, boolean reposition) {
        if (Activities.isRunning("mapwarps")) {
            say("waiting: a map walk is under way toward " + AutoPuzzleUtil.fmt(currSpot));
            return; // a walk this started is still under way
        }
        if (reposition) {
            if (REPOSITION.start(client, currSpot, true, false, false)) {
                say("repositioning onto the silverfish's cell " + AutoPuzzleUtil.fmt(currSpot));
                return;
            }
            BlockPos hop = hopToward(client, player, currSpot);
            if (hop != null && REPOSITION.start(client, hop, false, false, false)) {
                say("no line onto the silverfish's cell " + AutoPuzzleUtil.fmt(currSpot) + " - warping to "
                        + AutoPuzzleUtil.fmt(hop) + " first, which can see it");
                return;
            }
        }
        if (AutoPuzzleUtil.pathIfMapOn(currSpot, null)) {
            say("walking to the silverfish's cell " + AutoPuzzleUtil.fmt(currSpot) + " (reposition "
                    + (reposition ? "found no warp" : "is off") + ")");
            return;
        }
        say("waiting: cannot get onto the silverfish's cell " + AutoPuzzleUtil.fmt(currSpot) + " - "
                + (reposition ? "no etherwarp line onto it or onto a cell that sees it" : "Etherwarp Reposition is off")
                + ", and pathing / the Interactive Map is off");
        AutoPuzzleActivity.waitsForHim();
    }

    /**
     * The open board cell nearest the target that he can etherwarp onto and from which the target can be
     * etherwarped onto, or null. Board cells only: the ice at the solver's own height, with the maze layer above
     * it clear - the same read {@link IcePathSolverFeature} makes.
     */
    private static BlockPos hopToward(Minecraft client, LocalPlayer player, BlockPos target) {
        int[] cr = com.killer560.hub.dungeon.DungeonModel.currentRoomClayAndRotation();
        if (cr == null || client.level == null) {
            return null;
        }
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int row = 0; row < 17; row++) {
            for (int col = 0; col < 17; col++) {
                BlockPos ice = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(23 - col, 66, 24 - row, cr);
                if (ice.getY() != target.getY() || ice.equals(target)
                        || !client.level.getBlockState(ice.above()).isAir()) {
                    continue;
                }
                double d = ice.distSqr(target);
                if (d >= bestDist) {
                    continue;
                }
                Vec3 eyeThere = new Vec3(ice.getX() + 0.5, ice.getY() + 1 + AutoPuzzleUtil.EYE_SNEAKING,
                        ice.getZ() + 0.5);
                if (com.killer560.hub.livemap.autoclear.TeleportUtils.getEtherwarpDirection(eyeThere, target, 57.0)
                        == null) {
                    continue;
                }
                if (AutoPuzzleUtil.etherwarpAim(client.level, player, ice) == null) {
                    continue;
                }
                best = ice;
                bestDist = d;
            }
        }
        return best;
    }

    private static void reset(Minecraft client) {
        if (shotThisVisit || shotsAtCell > 0) {
            LOGGER.info("[AutoIcePath] reset: left the room, switched off or changed world after {} shot(s) at the last"
                            + " cell, {} tick(s) since the first shot, chest finished={} (tick {})",
                    shotsAtCell, firstShotTick < 0 ? -1 : com.killer560.hub.util.SessionRecorderSink.tick() - firstShotTick,
                    CHEST.isFinished(), com.killer560.hub.util.SessionRecorderSink.tick());
        }
        firstShotTick = -1L;
        REPOSITION.cancel(client);
        AutoReposition.releaseSneak(client);
        CAMERA.release(client.player);
        lastShotTime = 0L;
        shotThisVisit = false;
        stopsLeftAtShot = Integer.MAX_VALUE;
        CHEST.reset(client);
        shotCell = null;
        shotsAtCell = 0;
    }
}
