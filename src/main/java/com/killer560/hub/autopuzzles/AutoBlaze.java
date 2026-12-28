package com.killer560.hub.autopuzzles;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.puzzlesolvers.BlazeSolverConfig;
import com.killer560.hub.puzzlesolvers.BlazeSolverFeature;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Auto Blaze - port of 's {@code auto} (TickEvent.End) logic on top of this mod's
 * {@link BlazeSolverFeature} kill order. Each tick: wait out the previous shot's arrow travel time (dist/2.5*50ms,
 * or until the target blaze dies); take the next blaze; build the hitboxes (target 0.35x0.8 half-extents,
 * others 0.75x1.45, centered 1 block under the stand); try 7 aim points on the target with the arrow simulation and
 * accept the first whose simulated arrow reaches the target before any other blaze or a block AND whose every arrow
 * (Terminator: the center and both +-5 degree side arrows) misses every other blaze for its whole flight, with the
 * target treated as not there - any one of them may be the one that kills it, and the others fly on; shoot with the held shortbow once the Shoot cooldown
 * allows. With "Etherwarp Reposition" on, it also cycles the standing spots when there's no clean shot (and on
 * Higher Blaze below y=75).
 * <p>
 * Miss cooldown removed (killer560, 2026-09-27: "For auto puzzles remove the miss cooldown."): it used to add an
 * extra {@code missCooldownMs} on top of the arrow's travel time before trying again in case that shot missed.
 * Now the wait after a shot is just the travel time itself (or the target dying), then the Shoot cooldown alone
 * paces the next attempt, hit or miss.
 * <p>
 * killer560, 2026-09-27, two more Blaze-specific requests:
 * <ul>
 *   <li>"have an option for auto secret ... it needs to pathfind to the secret once it finishes doing the puzzle
 *   if the puzzle is done and you have auto higher lower on" ("Higher or Lower" is the puzzle's own in-game name
 *   for this Blaze-shooting room). Once every blaze is dead, {@link #tickSecret} walks (Interactive-Map-gated,
 *   {@link AutoPuzzleUtil#pathIfMapOn}) to the nearest secret this room's real database entry
 *   ({@link RoomEntry#secretCoords}) actually knows about, then auras it itself if it's a chest - never
 *   {@code SecretAuraFeature}, same reasoning as Auto Boulder.</li>
 *   <li>"for blaze by default can you have my characters head face more toward the middle when put into the
 *   freecam view" - {@link #engageCamera} takes the run's {@link FreeCam} facing the room's own horizontal
 *   center, using {@link LiveMapFeature#roomWorldBounds}.</li>
 * </ul>
 * killer560, 2026-10-06: "make higher lower blaze enter a free cam state right now it just snaps my camera around
 * everywhere. It should be the same state used for ap3." The camera is held by {@link FreeCam} from the first aim
 * (shot or reposition) to the last shot, renewed every tick, and handed back with the body turned under it.
 * <p>
 * killer560, 2026-10-06, Auto Secret: the trip starts the tick after the volley at the last blaze leaves the bow
 * ({@link #earlyPending}), not after the kill; it walks to a block within aura reach of the chest on the exit side
 * ({@link #auraSpots}), not onto it; and a miss found on the way is shot again only after the secret is taken.
 */
final class AutoBlaze {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String LOWER = "Lower Blaze";
    private static final String HIGHER = "Higher Blaze";
    private static final BlockPos[] HIGHER_SPOTS = {
            new BlockPos(10, 94, 19), new BlockPos(22, 88, 17), new BlockPos(10, 118, 23), new BlockPos(20, 85, 11)
    };
    private static final BlockPos[] LOWER_SPOTS = {
            new BlockPos(24, 62, 14), new BlockPos(9, 45, 18), new BlockPos(10, 68, 23),
            new BlockPos(24, 29, 16), new BlockPos(13, 50, 8), new BlockPos(24, 48, 17)
    };
    /** The measured block reach, squared - was 36.0 (6.0 blocks) measured to the center. */
    private static final double AURA_REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;
    private static final long SECRET_WALK_TIMEOUT_MS = 20_000L; // these rooms are tall - the pathfinder needs longer
    private static final int MAX_AURA_ATTEMPTS = 3;

    record BlazeHitbox(AABB aabb, boolean isTarget) {
    }

    private record SecretCandidate(RoomEntry.Pos relative, boolean chest) {
    }

    private static final AutoGuard GUARD = new AutoGuard("Auto Blaze", "Blaze Solver");
    /** Held from the first aim (shot or reposition) to the last shot - see {@link FreeCam} for why a per-rotation
     *  lease was not enough. */
    private static final FreeCam CAMERA = new FreeCam("Blaze");
    private static final AutoReposition REPOSITION = new AutoReposition("Blaze", CAMERA);
    /** The secret trip's own last-leg warp and its camera, held only for that warp (see {@link #walkToSecret}). */
    private static final FreeCam SECRET_CAM = new FreeCam("Blaze secret");
    private static final AutoReposition SECRET_WARP = new AutoReposition("Blaze secret", SECRET_CAM);
    private static final java.util.Set<BlockPos> directTried = new java.util.HashSet<>();

    /** Client tick ({@code ActionGate.currentTick}) of the last shot: the Shoot cooldown is counted in whole ticks,
     *  rounded up ({@code ActionGate.delayTicks}) - a wall-clock 500 ms read at the start of a tick came out at 10 or 11
     *  ticks by jitter. */
    private static long lastShotTick = Long.MIN_VALUE / 2;
    private static boolean waitingForUpdate = false;
    /** Set once a move to the next blaze's spot has been decided (or found unneeded) while this volley flies. */
    private static boolean movedAhead = false;
    private static boolean movedAheadSaid = false;
    /** The room is done (the solver's list empty for good); {@link AutoPuzzleActivity#ended} goes once the trip is too. */
    private static boolean roomDone = false;
    private static boolean endedSent = false;
    private static Entity currentTarget = null;
    /** The second blaze of a piercing shot in the air until the first is dead (then it is {@link #currentTarget}). */
    private static Entity pierced = null;
    private static AABB piercedBox = null;
    private static int piercedFlight = 0;
    /** The last shot was a piercing one. */
    private static boolean pierceShot = false;
    /** The pierce plan's last warp and how many blazes were left at it. */
    private static BlockPos pierceTo = null;
    private static int pierceToLeft = 0;
    private static int currentSpot = 0;
    private static boolean wasInRoom = false;
    private static int lastBlazeCount = 0;
    /** What the INFO log last said, so a line is written when something changes rather than every tick. */
    private static Entity loggedTarget = null;
    private static Entity loggedNoShot = null;
    private static boolean loggedNotShortbow = false;
    /** The last refusal logged by {@link #say}, so a per-tick refusal is one INFO line, not twenty a second. */
    private static String lastSaid = null;
    /** Shots at the current target from {@link #shotsFrom}; past {@link #MAX_SHOTS_HERE} that spot is given up. */
    private static int shotsHere = 0;
    private static BlockPos shotsFrom = null;
    /** The last shot's aim, the target's label and spot then: the same aim at the same unchanged target is a miss that
     *  will repeat (acstall-1201n: three identical volleys at a stationary blaze, 25-30 ticks). */
    private static float[] lastShotAim = null;
    /** The same stand: a sneak or a fall of under a block moves the block under his feet by one without moving him. */
    private static boolean sameSpot(BlockPos a, BlockPos b) {
        return b != null && a.getX() == b.getX() && a.getZ() == b.getZ() && Math.abs(a.getY() - b.getY()) <= 1;
    }

    /** True when the shot about to go out repeats the last one that missed: same spot, same aim, unmoved target, no arrow struck. */
    static boolean repeatsMiss(int shots, BlockPos standing, BlockPos from, float[] aim, float[] last, boolean untouched) {
        return shots >= 1 && sameSpot(standing, from) && last != null && untouched
                && Math.abs(Mth.wrapDegrees(aim[0] - last[0])) < 0.5f && Math.abs(aim[1] - last[1]) < 0.5f;
    }

    public static boolean repeatsMissForTest(BlockPos standing, BlockPos from, float yaw, float pitch) {
        return repeatsMiss(1, standing, from, new float[] {yaw, pitch}, new float[] {yaw, pitch}, true);
    }
    /** The spot last given up for {@link #leftFor}, and the ticks spent on it since with no move under way. */
    private static BlockPos leftSpot = null;
    private static Entity leftFor = null;
    private static int leftWait = 0;
    private static final int LEAVE_WAIT_TICKS = 10;
    private static String lastShotLabel = null;
    private static Vec3 lastShotTargetPos = null;
    /** A Terminator volley has no spread: the same aim from the same block flies the same way, so a spot whose shot
     *  missed three times will miss again (93-solve-lowerblaze-speed, 2026-10-16: four identical volleys, 20 ticks,
     *  before the move). Was 4; not 2, which a refused final volley plus its resume shot already reach (93-solve-
     *  blazemiss-lower). */
    private static final int MAX_SHOTS_HERE = 3;
    /** Spots given up on for the current target - never chosen again for it. */
    private static final java.util.Set<BlockPos> badSpots = new java.util.HashSet<>();
    /** The spot the last reposition went to because it had a shot at the current target, or null. */
    private static BlockPos movedForShot = null;
    /** The blaze {@link #movedForShot} was chosen for. */
    private static Entity movedForBlaze = null;
    /** Consecutive ticks the solver's list has been empty since it last held blazes - see {@link #DONE_TICKS}. */
    private static int emptyTicks = 0;
    /** util/ServerLag readings for the empty-list wait and the chest wait: a server stall extends each by its length. */
    private static long emptyLag = 0L;
    private static long auraWaitLag = 0L;
    /**
     * Ticks the list must stay empty before the room is called done. The solver's list goes empty for a moment
     * whenever the label stands are replaced - a chain rebuilt after a fail drops every stand on one tick and puts
     * the new ones up on a later one - and "Blaze: done." was announced (and the secret walk started) in that gap.
     * A real finish stays empty for good, so waiting a second and a half costs nothing.
     */
    private static final int DONE_TICKS = 30;

    private enum SecretStage { NONE, FIND, WALK, AURA, DONE }

    private static SecretStage secretStage = SecretStage.NONE;
    private static BlockPos secretReal = null;
    private static boolean secretIsChest = false;
    private static int secretAuraAttempts = 0;
    private static long secretLegStartMs = 0L;
    private static boolean noSecretWarned = false;
    private static boolean secretMapOffWarned = false;

    /**
     * Early secret (killer560, 2026-10-06): "the second the arrows that are going to hit the last blaze are shot leave
     * the bow it pathfinds to the secret. It doesn't need to wait at all." Set on the tick the volley at the LAST
     * listed blaze leaves the bow - the auto gives every blaze exactly one volley and only shoots again once that
     * volley's simulated flight is over with the blaze still listed, so the volley at the last one is the one that
     * finishes the room. The trip starts on the NEXT tick, after that tick's movement packet has reported the aim
     * (see {@link AutoPuzzleUtil#useItemRotated}: turning the body back under the camera in the shot's own tick
     * would leave the aim unreported, which GrimAC flags as BadPacketsJ).
     */
    private static boolean earlyPending = false;
    /** Ticks of this room visit, a clock for the log and for {@link #testProbe}. */
    private static int ticks = 0;
    private static int finalReleaseTick = -1;
    private static int secretWalkTick = -1;
    private static int secretAuraTick = -1;
    private static int resumeTick = -1;
    /** The trip ended with a blaze still listed (the final volley missed); the next shot is the resume. */
    private static boolean resumePending = false;
    /** The block he stood on for the final volley, and - after a miss - where he goes back to shoot again. */
    private static BlockPos finalShotFrom = null;
    private static BlockPos returnTo = null;
    private static long returnStartMs = 0L;
    private static boolean returnPathIssued = false;
    /** Where he stood when he came into the room - the doorway, on Hypixel; the exit side when no door is known. */
    private static Vec3 entryPos = null;
    /**
     * Standable blocks within aura reach of a chest secret, best exit first (killer560, 2026-10-06: "for going to the
     * secret it doesn't need to go on top of it it just needs to be within aura range on whatever block gives the
     * best exit angle"). {@link #standIdx} moves on when the planner finds no path to one.
     */
    private static List<BlockPos> standSpots = List.of();
    private static int standIdx = 0;
    private static boolean walkIssued = false;
    /** The spots and the block {@link #findStandSpot} last searched from, and whether that search is still out. */
    private static List<BlockPos> askedSpots;
    private static BlockPos askedFrom;
    private static boolean spotPending;
    private static long auraWaitStartMs = 0L;
    /** How long to wait at the chest for it to appear, or for the landing sneak to let go. */
    private static final long CHEST_WAIT_MS = 6_000L;

    private AutoBlaze() {
    }

    static void levelChanged(Minecraft client) {
        GUARD.levelChanged();
        CAMERA.drop();
        SECRET_CAM.drop();
        owed = null;
        reset(client);
    }

    private static List<Entity> liveBlazes() {
        return BlazeSolverFeature.getOrderedBlazes(); // dead ones (stand gone or mob dead) already left out
    }

    static void tick(Minecraft client, String roomName) {
        closeSecretWindow(client); // before the room check: the click's window arrives after he may have left
        // The solver's order, less any blaze whose kill the server has already reported: the solver re-reads the room after
        // this tick, so its list still holds the one just killed, and aiming at that one sends the volley through its
        // empty spot at the next blaze up, out of order. Dropping it here moves on to the next in order at once.
        // Only built when the guard can still learn from it or the auto will use it (fps-auto-1015: a list copy and a
        // stream every tick with the auto off).
        List<Entity> blazes = GUARD.observing() ? liveBlazes() : null;
        if (blazes != null) {
            GUARD.observe(blazes.isEmpty());
        }
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        boolean inRoom = LOWER.equals(roomName) || HIGHER.equals(roomName);
        if (!cfg.isAutoBlazeEnabled() || !inRoom) {
            if (wasInRoom) {
                LOGGER.info("[AutoPuzzles] Blaze: visit over ({}) after {} tick(s): room done={}, secret stage {},"
                                + " blazes last listed {}", !cfg.isAutoBlazeEnabled() ? "switched off" : "left the room",
                        ticks, roomDone, secretStage, lastBlazeCount);
                reset(client);
                GUARD.leftRoom();
            }
            wasInRoom = false;
            return;
        }
        BlazeSolverFeature.scanNow(client); // after the guard's look: it must see the list empty first
        blazes = liveBlazes();
        LocalPlayer player = client.player;
        if (!wasInRoom && player != null) {
            entryPos = player.position();
            LOGGER.info("[AutoPuzzles] Blaze: entered {} with the auto on at {} - {} blaze(s) listed, terminator {},"
                            + " reposition {}, auto secret {}, shot interval {} t (tick {})", roomName,
                    fmt(entryPos), blazes.size(), AutoPuzzleUtil.hasTerminator(player), cfg.isEtherwarpReposition(),
                    cfg.isAutoBlazeSecretEnabled(), com.killer560.hub.util.AttackCooldown.shotTicks(client),
                    com.killer560.hub.util.SessionRecorderSink.tick());
        }
        wasInRoom = true;
        ticks++;
        // Every tick of the run, whatever this tick goes on to do (wait out an arrow, a cooldown, a screen, a warp's
        // landing): the camera stays free from the first aim to the last shot.
        CAMERA.keep(player);
        if (!GUARD.solverOn(BlazeSolverConfig.getInstance().isEnabled())) {
            say("waiting: Blaze Solver is off (or the guard has not trusted it yet)");
            CAMERA.release(player);
            return;
        }
        if (waitingForUpdate && client.level != null) {
            // Every tick of the wait, whatever this tick goes on to do: a move ahead holds him in its warp, and after the
            // final volley the secret trip runs instead of the shooting, but the volley's arrows must still be picked up
            // as they leave his eye - they are how "the last blaze died to our volley" is known (done, below).
            VOLLEY.pickUp(client);
            if (pierced != null && (currentTarget == null || BlazeSolverFeature.isDead(currentTarget))) {
                currentTarget = pierced; // the first is dead: the same arrow's result at the second is what is waited for
                pierced = null;
                VOLLEY.onTo(currentTarget, piercedBox, piercedFlight);
            }
        }
        if (earlyPending) {
            earlyPending = false;
            if (cfg.isAutoBlazeSecretEnabled() && secretStage == SecretStage.NONE) {
                // The final volley left the bow last tick and its aim has been reported: hand the camera back
                // (body turned under his view, as at the end of a run) and set off for the secret.
                REPOSITION.cancel(client);
                AutoReposition.releaseSneak(client);
                CAMERA.release(player);
                secretStage = SecretStage.FIND;
                LOGGER.info("[AutoPuzzles] Blaze: final volley released at tick {} - going for the secret now "
                        + "(tick {}), not waiting for the kill", finalReleaseTick, ticks);
            }
        }
        if (blazes.isEmpty() && AutoPuzzleActivity.failedByHim(roomName)) {
            // He failed the room (Hypixel takes the blazes away): an empty list is not "done". A restart under way
            // brings ten new blazes; with none coming, hand back at once, as not done.
            if (!endedSent && !PuzzleRestart.pending(roomName)) {
                endedSent = true;
                lastBlazeCount = 0;
                LOGGER.info("[AutoPuzzles] Blaze: the puzzle failed and no restart is coming - handing back, the room"
                        + " is not done (visit tick {})", ticks);
                REPOSITION.cancel(client);
                AutoReposition.releaseSneak(client);
                CAMERA.release(player);
                AutoPuzzleActivity.ended();
            }
            return;
        }
        if (blazes.isEmpty()) {
            if (lastBlazeCount > 0) {
                if (++emptyTicks == 1) {
                    emptyLag = com.killer560.hub.util.ServerLag.mark();
                }
                // The last blaze went to OUR volley at it: the list went from one to none with that blaze's stand gone
                // and an arrow of the volley struck. That is the finish itself - the 30-tick wait is for a failed
                // chain's stands all dropping at once (several listed, none shot), which this cannot be.
                // killer560, 2026-10-19: "if you have shot every mob then it is done" - the last shot's kill counts however many
                // were listed, so a room whose blazes all fell to our volleys is done at once.
                // killer560, 2026-10-19: the 23:06 run waited 30 ticks on a last blaze whose volley the client never saw an
                // arrow of, so the struck test is dropped: the target being gone with the list empty is the kill.
                // Only when that target was the one blaze left: a list that drops several at once is the room's stands
                // being sent again or a failed chain going, never our kill (2026-11-27: "done" one tick after a shot at
                // the first of six, with ten alive).
                boolean ourKill = lastBlazeCount <= (pierceShot ? 2 : 1) && currentTarget != null && BlazeSolverFeature.isDead(currentTarget);
                if (!ourKill
                        && emptyTicks < DONE_TICKS + com.killer560.hub.util.ServerLag.ticksSince(emptyLag)) {
                    // The list also goes empty for a moment when a failed chain's stands are replaced, so the room
                    // is only called done once it has stayed empty; a secret trip already under way carries on.
                    say("the solver's list is empty - waiting " + DONE_TICKS + " ticks before calling the room done");
                } else {
                    if (ourKill) {
                        LOGGER.info("[AutoPuzzles] Blaze: done - the volley at the last blaze killed it ({} tick(s) "
                                + "after the shot, visit tick {})", com.killer560.hub.util.ActionGate.currentTick() - lastShotTick,
                                ticks);
                        if (pierceShot) {
                            pierceShot = false;
                            BlazePierce.result(true);
                        }
                    } else {
                        LOGGER.info("[AutoPuzzles] Blaze: done - the solver has listed no blaze for {} ticks (waited {},"
                                + " visit tick {})", DONE_TICKS, emptyTicks, ticks);
                    }
                    REPOSITION.cancel(client);
                    AutoReposition.releaseSneak(client);
                    CAMERA.release(player); // the last shot has landed: body back under his view, camera handed back
                    if (cfg.isAutoBlazeSecretEnabled() && secretStage == SecretStage.NONE) {
                        secretStage = SecretStage.FIND;
                    }
                    lastBlazeCount = 0;
                    roomDone = true;
                }
            }
            if (owed != null && !secretCareful && !secretTripActive() && !AutoPuzzleActivity.endPending() && !owedAnswered()) {
                LOGGER.info("[AutoPuzzles] Blaze: the secret chest at {} never answered its click - going for it again",
                        AutoPuzzleUtil.fmt(owed));
                secretCareful = true; // still owed: a warp already under way may take him out before the click goes again
                roomDone = true;
                endedSent = false;
                secretStage = SecretStage.FIND;
                AutoPuzzleActivity.note("Blaze"); // back in a room the map calls done: he stays until the chest is taken
            }
            if (secretTripActive()) {
                tickSecret(client, player, blazes);
            }
            if (roomDone && !endedSent && !secretTripActive() && !SECRET_WARP.isActive()) {
                // Every blaze dead and the secret trip over: the last step is done, so Auto Secret, Autopilot and Auto
                // Routes carry on this tick, not AutoPuzzleActivity's 40-tick grace later (his 2026-10-16 log: "Blaze:
                // done" 30 ticks after the last kill, "carrying on" 40 after that).
                endedSent = true;
                LOGGER.info("[AutoPuzzles] Blaze: room finished and the secret trip over (stage {}) - handing back after"
                        + " {} tick(s) in the room", secretStage, ticks);
                if (owed != null && !secretCareful) {
                    AutoPuzzleActivity.endedPending(AutoBlaze::owedAnswered, AutoPuzzleUtil.answerWindow());
                } else {
                    owed = null;
                    AutoPuzzleActivity.ended();
                }
            }
            return;
        }
        emptyTicks = 0;
        lastBlazeCount = blazes.size();
        roomDone = false;
        endedSent = false;
        if (secretTripActive()) {
            // killer560, 2026-10-06: "If while it goes to get the secret it realizes it missed a blaze then it can get
            // it again after getting the secret." So a miss never cuts the trip short: the walk and the aura run to
            // the end, and only then does the shooting below pick the survivor up again.
            tickSecret(client, player, blazes);
            if (secretTripActive()) {
                return;
            }
            resumePending = true;
            returnTo = finalShotFrom;
            returnStartMs = System.currentTimeMillis();
            returnPathIssued = false;
            LOGGER.info("[AutoPuzzles] Blaze: secret trip over at tick {} with {} blaze(s) still alive - the final "
                    + "volley missed, shooting again", ticks, blazes.size());
        }
        if (!GUARD.fresh()) {
            return; // AutoGuard logs this one itself
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            say("waiting: a screen is open");
            return;
        }
        if (REPOSITION.isActive()) {
            REPOSITION.tick(client);
            LOGGER.debug("[AutoPuzzles] Blaze: reposition under way (visit tick {})", ticks);
            return;
        }
        if (walkDone != null) {
            stepWalk(client, player);
            return;
        }
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        boolean reposition = cfg.isEtherwarpReposition() && cr != null;
        boolean higher = HIGHER.equals(roomName);

        // Relative 75, not absolute 75: "am I up on Higher Blaze's top level yet". The sim shifts the whole
        // floor - and for a floor holding Higher Blaze it shifts it UP, to put the ceiling under the build
        // limit - so the bare literal is the wrong question in there. See AutoWater and AutoBeams for the same
        // fault; this one failed the other way round, skipping the reposition instead of repeating it.
        if (higher && player.getY() <= 75 + com.killer560.hub.livemap.DungeonLayout.simYOffset()) {
            if (reposition) {
                engageCamera(player);
                if (!pierceMove(client, player, pierceStep(client, player, blazes, cr, higher), blazes)) {
                    cyclePosition(client, player, blazes, cr, higher, true);
                }
            } else {
                say("waiting: below Higher Blaze's top level and Etherwarp Reposition is off");
                AutoPuzzleActivity.waitsForHim(CAMERA);
            }
            return;
        }

        long now = System.currentTimeMillis();
        Entity target = currentTarget;
        if (waitingForUpdate && (target == null || BlazeSolverFeature.isDead(target))) {
            LOGGER.info("[AutoPuzzles] Blaze: the volley's target is {} - {} tick(s) after the shot, {} blaze(s) listed",
                    target == null ? "unset" : "gone", com.killer560.hub.util.ActionGate.currentTick() - lastShotTick,
                    blazes.size());
            waitingForUpdate = false;
            currentTarget = null;
            if (pierceShot) {
                pierceShot = false;
                BlazePierce.result(true);
            }
        }
        if (waitingForUpdate) {
            // Never a second volley before the first one's result is known: a second shot sent while the first is in
            // the air flies on through the space the first just emptied and kills the next blaze up out of order
            // (93-solve, Mod Only Test captures, 2026-10-04: 28.8 blocks at pitch -84). The result is what the server
            // reports (VolleyWatch): the target gone, or every arrow of the volley ended - a miss at once, a hit once
            // the server has reported what it did to the target. No fixed margin (killer560, 2026-10-15; it was the
            // simulated flight plus 4 ticks).
            if (VOLLEY.resolved(client, target)) {
                waitingForUpdate = false;
                if (pierceShot) {
                    pierceShot = false;
                    pierced = null;
                    BlazePierce.result(false);
                }
            } else {
                LOGGER.debug("[AutoPuzzles] Blaze: waiting for the volley at '{}' ({} tick(s) after the shot)",
                        nameOf(target), com.killer560.hub.util.ActionGate.currentTick() - lastShotTick);
                if (reposition && !movedAhead) {
                    moveAhead(client, player, blazes, cr, higher);
                }
                return;
            }
        }

        if (!BlazeSolverFeature.isListSettled()) {
            // The room's blazes are still arriving (a teleport entry): the first of a partial list is not the first of
            // the room, and a shot at it fails the puzzle.
            say("waiting: " + blazes.size() + " blaze(s) listed and the list may still be growing");
            return;
        }
        Entity blaze = blazes.get(0);
        List<BlazeHitbox> hitboxes = hitboxes(blazes, blaze);
        if (blaze != loggedTarget) {
            loggedTarget = blaze;
            shotsHere = 0;
            badSpots.clear();
            leftFor = null;
            sureTicks = 0;
            LOGGER.info("[AutoPuzzles] Blaze: target 1 of {} is '{}', stand at {}, aiming at y {}", blazes.size(),
                    nameOf(blaze), fmt(blaze.position()), String.format("%.2f", hitboxes.get(0).aabb().getCenter().y));
        }
        boolean terminator = AutoPuzzleUtil.hasTerminator(player);
        // A blaze already shot at once is left to the usual flow.
        BlazePierce.Step step = cfg.isEtherwarpReposition() && shotsHere == 0 ? pierceStep(client, player, blazes, cr, higher) : null;
        if (pierceMove(client, player, step, blazes)) {
            return;
        }
        float[] pierceDir = pierceAim(client, player, step, blazes);
        float[] hitDir = pierceDir != null ? pierceDir : canHit(client, player, player.getEyePosition(), hitboxes, terminator, true);
        boolean sure = hitDir != null;
        if (!sure) {
            hitDir = canHit(client, player, player.getEyePosition(), hitboxes, terminator, false);
        }
        boolean last = blazes.size() == (pierceDir != null ? 2 : 1); // the shot that finishes the room
        BlockPos standing = BlockPos.containing(player.getX(), Math.ceil(player.getY() - 1.0), player.getZ());
        boolean sameMiss = hitDir != null && repeatsMiss(shotsHere, standing, shotsFrom, hitDir, lastShotAim, !VOLLEY.struck() && VOLLEY.flew()
                && nameOf(blaze).equals(lastShotLabel) && blaze.position().equals(lastShotTargetPos));
        if (hitDir != null && (shotsHere >= MAX_SHOTS_HERE || sameMiss) && sameSpot(standing, shotsFrom)) {
            // The arrows from here are not landing, whatever the simulation says. Count this spot out for this
            // blaze and move, rather than shoot at it for the rest of the run.
            LOGGER.info("[AutoPuzzles] Blaze: {} shots at '{}' from {} and it is still alive - trying another spot",
                    shotsHere, nameOf(blaze), AutoPuzzleUtil.fmt(standing));
            badSpots.add(standing);
            shotsHere = 0;
            hitDir = null;
            leftSpot = standing;
            leftFor = blaze;
            leftWait = 0;
        } else if (hitDir != null && leftFor == blaze && sameSpot(standing, leftSpot) && ++leftWait <= LEAVE_WAIT_TICKS) {
            // Still on the spot just given up: the move may start a tick late (a landing hold, a swap), and a shot now
            // repeats the miss. Only once no move has started for a while is the shot from here tried again.
            hitDir = null;
            say("holding the shot: " + AutoPuzzleUtil.fmt(standing) + " was just given up for '" + nameOf(blaze)
                    + "' and the move off it has not started");
        }
        if (hitDir == null && returnTo != null) {
            // Back from the secret with the last blaze still alive. The chest ledge is usually somewhere no listed spot
            // or searched ledge is one warp from (93-solve-blazemiss-higher, 2026-10-06: it stood there for a minute),
            // but the spot the final volley left from had a clean shot at this very blaze moments ago, and the walk
            // out came from there - so go back to it.
            if (AutoPuzzleUtil.at(player, returnTo) || returnPathIssued
                    && !Activities.isRunning("mapwarps")
                    || System.currentTimeMillis() - returnStartMs > SECRET_WALK_TIMEOUT_MS) {
                LOGGER.info("[AutoPuzzles] Blaze: return to {} over - {} after {} ms", AutoPuzzleUtil.fmt(returnTo),
                        AutoPuzzleUtil.at(player, returnTo) ? "standing on it"
                                : System.currentTimeMillis() - returnStartMs > SECRET_WALK_TIMEOUT_MS ? "timed out"
                                : "the map walk ended elsewhere", System.currentTimeMillis() - returnStartMs);
                returnTo = null; // there, or the walk back is over - from here on the usual reposition decides
            } else if (Activities.isRunning("mapwarps")) {
                say("waiting: the Interactive Map is walking him back to " + AutoPuzzleUtil.fmt(returnTo));
                return; // the Interactive Map is walking him back
            } else {
                engageCamera(player);
                if (REPOSITION.start(client, returnTo, true, false, false)) {
                    say("going back to " + AutoPuzzleUtil.fmt(returnTo) + ", where the final volley was shot from");
                } else if (AutoPuzzleUtil.pathIfMapOn(returnTo, null, true)) {
                    returnPathIssued = true;
                    say("asking the Interactive Map to path back to " + AutoPuzzleUtil.fmt(returnTo)
                            + ", where the final volley was shot from");
                } else {
                    LOGGER.info("[AutoPuzzles] Blaze: no warp and no map path back to {} - the usual reposition takes"
                            + " over", AutoPuzzleUtil.fmt(returnTo));
                    returnTo = null; // no way back from here: the usual reposition below takes over
                }
                if (returnTo != null) {
                    return;
                }
            }
        }
        if (hitDir != null) {
            returnTo = null;
        }
        if (hitDir == null && movedForShot != null && movedForBlaze == blaze && !REPOSITION.isActive()
                && AutoPuzzleUtil.at(player, movedForShot)) {
            // Chosen for its shot at this blaze, and from the spot itself there is none. Left a candidate, it was
            // chosen again from the next spot over, and he warped between the two for seven minutes (fullclear-1016
            // run 041, Lower Blaze spot 5 and a link on the way to spot 3).
            LOGGER.info("[AutoPuzzles] Blaze: {} was chosen for its shot at '{}' and has none from the spot - not "
                    + "choosing it again for this blaze", AutoPuzzleUtil.fmt(movedForShot), nameOf(blaze));
            badSpots.add(movedForShot);
            movedForShot = null;
        }
        if (hitDir == null) {
            if (blaze != loggedNoShot) {
                loggedNoShot = blaze;
                LOGGER.info("[AutoPuzzles] Blaze: no clean shot at '{}' from {} (terminator {}) - {}", nameOf(blaze),
                        fmt(player.position()), terminator, reposition ? "repositioning" : "reposition is off, waiting");
            }
            if (reposition) {
                engageCamera(player);
                cyclePosition(client, player, blazes, cr, higher, false);
            }
            return;
        }
        if (!sure && reposition && sureDone != blaze && movedBareFor != blaze) {
            engageCamera(player);
            if (seekSure(client, player, blazes, cr, higher, true)) {
                return;
            }
        }
        AutoPuzzleUtil.BowState bow = AutoPuzzleUtil.holdShortbow(client, player);
        if (bow != AutoPuzzleUtil.BowState.HELD) {
            if (!loggedNotShortbow) {
                loggedNotShortbow = true;
                LOGGER.info("[AutoPuzzles] Blaze: holding '{}', which is not a shortbow - {}",
                        player.getMainHandItem().getHoverName().getString(),
                        bow == AutoPuzzleUtil.BowState.NONE ? "and no shortbow in the hotbar, not shooting"
                                : "swapping to the shortbow");
            }
            return; // shoot on a later tick, once the swap has gone through
        }
        loggedNotShortbow = false;
        if (!com.killer560.hub.util.AttackCooldown.shotReady(client,
                Math.min(com.killer560.hub.util.ActionGate.currentTick() - lastShotTick, 1000L) * 50L)) {
            if (last && cfg.isAutoBlazeSecretEnabled() && secretStage == SecretStage.NONE
                    && !standing.equals(plannedFrom)) {
                // The last shot goes from here, and the trip to the chest the tick after it: searched while the bow cools down.
                plannedFrom = standing;
                if (pickSecret(client, player) && secretIsChest) {
                    findStandSpot(player);
                }
            }
            return;
        }
        lastSaid = null;
        Vec3 eye = player.getEyePosition();
        Vec3 finalTarget = eye.add(AutoPuzzleUtil.look(hitDir[0], hitDir[1]).scale(10.0));
        float[] dir = AutoPuzzleUtil.direction(eye, finalTarget);
        engageCamera(player); // before the aim turns him
        if (!AutoPuzzleUtil.useItemRotated(client, player, dir[0], dir[1])) {
            held("gate" + blaze.getId(), "the action gate held the shot at '" + nameOf(blaze) + "' from " + fmt(eye));
            return; // gate held this tick back - no shot, so lastShotTick / waitingForUpdate must not move
        }
        lastShotTick = com.killer560.hub.util.ActionGate.currentTick();
        com.killer560.hub.util.AttackCooldown.shotFired(client);
        waitingForUpdate = true;
        movedAhead = false;
        movedAheadSaid = false;
        currentTarget = blaze;
        shotFlightMs = flightTicks(AutoPuzzleUtil.arrowOrigin(eye, hitDir[0], terminator), hitDir[0], hitDir[1],
                hitboxes.get(0).aabb().getCenter()) * 50L;
        VOLLEY.shot(eye, blaze, hitboxes.get(0).aabb(), (int) (shotFlightMs / 50L));
        pierceShot = pierceDir != null;
        pierced = pierceShot ? blazes.get(1) : null;
        if (pierceShot) {
            piercedBox = hitboxes.get(1).aabb();
            piercedFlight = flightTicks(AutoPuzzleUtil.arrowOrigin(eye, hitDir[0], terminator), hitDir[0], hitDir[1],
                    piercedBox.getCenter());
            BlazePierce.shot();
            LOGGER.info("[AutoPuzzles] Blaze: the same arrow goes on to '{}' (id {}), flight {} tick(s)", nameOf(pierced),
                    pierced.getId(), piercedFlight);
        }
        if (!sameSpot(standing, shotsFrom)) {
            shotsFrom = standing;
            shotsHere = 0;
        }
        shotsHere++;
        if (!sure) {
            unsureShots++;
        }
        lastShotAim = new float[] {hitDir[0], hitDir[1]};
        lastShotLabel = nameOf(blaze);
        lastShotTargetPos = blaze.position();
        LOGGER.info("[AutoPuzzles] Blaze: shot at '{}' (id {}, 1 of {}) from {}, yaw {} pitch {}, {} blocks, holding {}"
                        + " (terminator {}), shot {} from this spot, simulated flight {} tick(s), gate tick {}, visit tick {}"
                        + (sure ? "" : ", with no margin"),
                nameOf(blaze), blaze.getId(), blazes.size(),
                fmt(eye), String.format("%.1f", dir[0]), String.format("%.1f", dir[1]),
                String.format("%.1f", eye.distanceTo(blaze.position())),
                player.getMainHandItem().getHoverName().getString(), terminator, shotsHere, shotFlightMs / 50L,
                lastShotTick, ticks);
        if (resumePending) {
            resumePending = false;
            resumeTick = ticks;
        }
        if (last && cfg.isAutoBlazeSecretEnabled() && secretStage == SecretStage.NONE) {
            earlyPending = true;
            finalReleaseTick = ticks;
            finalShotFrom = returnSpot(standing);
            LOGGER.info("[AutoPuzzles] Blaze: that was the volley at the last blaze - secret trip starts next tick, back"
                    + " spot {} (visit tick {})", AutoPuzzleUtil.fmt(finalShotFrom), ticks);
        }
    }

    /** The pierce plan's next step for {@code left}, null to play on as without Piercing. */
    private static BlazePierce.Step pierceStep(Minecraft client, LocalPlayer player, List<Entity> left, int[] cr, boolean higher) {
        return !BlazeSolverFeature.isListSettled() ? null : BlazePierce.next(client, player, left, cr, higher,
                AutoPuzzleUtil.hasTerminator(player), com.killer560.hub.util.ActionGate.currentTick() - lastShotTick);
    }

    /** Starts the step's warp. @return false when it is no move, or the warp would not start. */
    private static boolean pierceMove(Minecraft client, LocalPlayer player, BlazePierce.Step step, List<Entity> left) {
        if (step == null || step.here()) {
            return false;
        }
        boolean failed = step.spot().equals(pierceTo) && left.size() == pierceToLeft; // he would stand there otherwise
        pierceTo = step.spot();
        pierceToLeft = left.size();
        engageCamera(player);
        if (!failed && REPOSITION.start(client, step.spot(), true, false, false)) {
            BlazePierce.moving();
            say("moving to " + AutoPuzzleUtil.fmt(step.spot()) + " for the Piercing plan");
            return true;
        }
        BlazePierce.ban(step);
        return false;
    }

    /** The aim of the step's piercing shot from where he stands, null when it is none or the live room does not allow it. */
    private static float[] pierceAim(Minecraft client, LocalPlayer player, BlazePierce.Step step, List<Entity> left) {
        if (step == null || !step.here() || step.pair() == null) {
            return null;
        }
        float[] aim = BlazePierce.aim(client, player, step, left, AutoPuzzleUtil.hasTerminator(player));
        if (aim == null) {
            LOGGER.info("[AutoPuzzles] Blaze: no safe piercing line from {} - not used", AutoPuzzleUtil.fmt(step.spot()));
            BlazePierce.ban(step);
        }
        return aim;
    }

    /**
     * A block the Interactive Map's planner will take as a goal, at or right beside {@code standing} - where to go
     * back to after a miss. The block he stands on is not always one: the final volley of 93-solve-blazemiss-higher
     * left from a carpet-topped ledge the planner calls "not etherwarpable", and the walk back never started.
     */
    private static BlockPos returnSpot(BlockPos standing) {
        for (int dy : new int[]{0, -1, 1}) {
            for (int dx : new int[]{0, -1, 1}) {
                for (int dz : new int[]{0, -1, 1}) {
                    BlockPos b = standing.offset(dx, dy, dz);
                    if (com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.isEtherwarpable(b)) {
                        return b;
                    }
                }
            }
        }
        return standing;
    }

    private static boolean secretTripActive() {
        return secretStage == SecretStage.FIND || secretStage == SecretStage.WALK || secretStage == SecretStage.AURA;
    }

    /**
     * For the testkit: {ticks, final release tick, secret walk start tick, secret aura tick, resume shot tick}, -1 for
     * what has not happened in this room visit.
     */
    static int[] testProbe() {
        return new int[]{ticks, finalReleaseTick, secretWalkTick, secretAuraTick, resumeTick};
    }

    /** For the testkit: {the secret, the block he walks to for it}, either null. */
    static BlockPos[] testSecretPos() {
        return new BlockPos[]{secretReal, standGoal()};
    }

    /** One INFO line per change of reason - every place this auto declines to act says why, once. */
    private static void say(String what) {
        if (what.equals(lastSaid)) {
            return;
        }
        lastSaid = what;
        LOGGER.info("[AutoPuzzles] Blaze: {} (visit tick {})", what, ticks);
    }

    /** When {@link #held} last logged each key: a repeat of the same key logs at most once a second, even when two
     *  keys take turns in one tick. Cleared on reset, and whenever it grows past a few hundred keys. */
    private static final java.util.Map<String, Long> HELD_AT = new java.util.HashMap<>();

    /** For refusals that can repeat every tick beside a {@link #say} line (kept apart so the two never alternate). */
    private static void held(String key, String detail) {
        long now = com.killer560.hub.util.SessionRecorderSink.tick();
        Long last = HELD_AT.get(key);
        if (last != null && now - last < 20) {
            return;
        }
        if (HELD_AT.size() > 256) {
            HELD_AT.clear();
        }
        HELD_AT.put(key, now);
        LOGGER.info("[AutoPuzzles] Blaze: held: {} (visit tick {})", detail, ticks);
    }

    /** How long the last shot's arrow needs to reach its target, simulated - {@link VolleyWatch}'s fallback only. */
    private static long shotFlightMs = 0L;

    private static final VolleyWatch VOLLEY = new VolleyWatch();

    /**
     * The last volley's result as the server reports it (killer560, 2026-10-15: continue the moment the volley's result
     * is known). The volley's arrows are the arrows that appear near his eye in the ticks right after the shot. The
     * result is known when the target is gone (its kill reported) or when none of them can still reach it: each one
     * removed by the server (a hit - the server reports what the hit did in the same update - or a refused one), stuck
     * in a block, or flown on past the target (a Terminator's side arrows). Liveness only, never the normal path: with
     * no arrow of the volley seen at all it falls back to the simulated flight, and an arrow still short of the target
     * 40 ticks past that is let go with a log line. (Was: the simulated flight plus a fixed 4 ticks.)
     */
    private static final class VolleyWatch {
        private final java.util.Map<net.minecraft.world.entity.projectile.arrow.AbstractArrow, Boolean> arrows =
                new java.util.IdentityHashMap<>();
        private long shotTick;
        private int flightTicks;
        private Vec3 eye = Vec3.ZERO;
        private Vec3 targetCentre = Vec3.ZERO;
        private String targetLabel;
        private long struckTick = -1;
        private boolean logged;
        /** An arrow of this volley has been removed by the server (it struck something). */
        private boolean struckSeen;
        /** An arrow of this volley was seen: false means the server fired nothing (the click fell inside its fire rate). */
        private boolean flew;

        void shot(Vec3 eye, Entity target, AABB targetBox, int flightTicks) {
            arrows.clear();
            this.targetLabel = target == null ? null : nameOf(target);
            this.struckTick = -1;
            this.shotTick = com.killer560.hub.util.ActionGate.currentTick();
            this.flightTicks = flightTicks;
            this.eye = eye;
            this.targetCentre = targetBox.getCenter();
            this.logged = false;
            this.struckSeen = false;
            this.flew = false;
        }

        boolean flew() {
            return flew;
        }

        /** The volley's result is waited for at {@code target} from here on: its arrow has gone through the one before. */
        void onTo(Entity target, AABB targetBox, int flightTicks) {
            targetLabel = nameOf(target);
            targetCentre = targetBox.getCenter();
            this.flightTicks = flightTicks;
            struckTick = -1;
            struckSeen = false;
            logged = false;
        }

        /** The volley's arrows, picked up as they appear by his eye in the first ticks after the shot - every tick of
         *  the wait, including ticks a move ahead holds him in its warp. */
        void pickUp(Minecraft client) {
            long since = com.killer560.hub.util.ActionGate.currentTick() - shotTick;
            if (since <= 3 && client.level != null) {
                for (var a : client.level.getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class,
                        // No older than the shot: the last volley's arrows may still lie this close.
                        new AABB(eye, eye).inflate(4.0), a -> a.tickCount <= since + 1)) {
                    arrows.putIfAbsent(a, Boolean.TRUE);
                    flew = true;
                }
            }
            for (var a : arrows.keySet()) {
                struckSeen |= a.isRemoved();
            }
        }

        /** Whether an arrow of the last volley has been removed by the server - it hit something. */
        boolean struck() {
            for (var a : arrows.keySet()) {
                struckSeen |= a.isRemoved();
            }
            return struckSeen;
        }

        boolean resolved(Minecraft client, Entity target) {
            return resolved(client, target, true);
        }

        /**
         * @param killGrace wait the server's next update after an arrow struck with the target's label unchanged (its
         *                  kill may be a tick behind) - for the next SHOT, which would otherwise aim at a blaze already
         *                  dead. The secret chest does not need it: on Hypixel it only stands once the room is done.
         */
        boolean resolved(Minecraft client, Entity target, boolean killGrace) {
            long since = com.killer560.hub.util.ActionGate.currentTick() - shotTick;
            if (target == null || BlazeSolverFeature.isDead(target)) {
                struck();
                return done("the target is gone", since);
            }
            if (client.level == null) {
                return true;
            }
            pickUp(client); // the volley leaves his eye: its arrows are picked up as they appear
            if (arrows.isEmpty()) {
                // No arrow seen (he warped on, or the spawn packet is still on its way): the kill report comes one
                // round trip after the arrow lands, so a verdict before flight + round trip calls a hit a miss and
                // costs a warp off a working spot (his 2026-12-02 Higher Blaze: three false misses).
                return since > 3 && since >= flightTicks + roundTripTicks()
                        && done("no arrow of the volley was seen - its simulated flight and the round trip are over", since);
            }
            boolean struck = false;
            for (var a : arrows.keySet()) {
                boolean removed = a.isRemoved();
                struck |= removed;
                boolean ended = removed
                        || ((com.killer560.hub.util.mixin.AbstractArrowInGroundAccessor) a).killer560smod$isInGround();
                // Flying away from the target (past it, a Terminator side arrow falling short or veering off): an arrow
                // does not turn, so it can no longer be the one that hits it.
                boolean past = a.getDeltaMovement().dot(targetCentre.subtract(a.position())) <= 0.0;
                if (!ended && !past) {
                    return since > flightTicks + 40
                            && done("an arrow of the volley is still short of the target 40 ticks past its flight", since);
                }
            }
            if (killGrace && struck && targetLabel != null && targetLabel.equals(nameOf(target))) {
                // An arrow the server removed struck something. If it was the target, what it did (the kill, the health
                // left) comes in the server's same update or the next; shooting on a solver list that has not had it
                // yet aims at a blaze already dead and through it at the next one up. So: the target's label changing
                // or the target going settles it at once, and otherwise the update after the removal does.
                if (struckTick < 0) {
                    struckTick = com.killer560.hub.util.ActionGate.currentTick();
                    return false;
                }
                if (com.killer560.hub.util.ActionGate.currentTick() <= struckTick) {
                    return false;
                }
            }
            return done("no arrow of the volley can still reach the target" + (struck ? " (one struck something)" : ""),
                    since);
        }

        private boolean done(String why, long since) {
            if (!logged) {
                logged = true;
                LOGGER.info("[AutoPuzzles] Blaze: volley result known {} tick(s) after the shot (simulated flight {}) - {}",
                        since, flightTicks, why);
            }
            arrows.clear();
            return true;
        }
    }

    /** The measured round trip in ticks, plus one for the server tick the arrow's hit is judged in. */
    private static int roundTripTicks() {
        return (com.killer560.hub.util.PingTracker.automationMsLagFree() + 49) / 50 + 1;
    }

    /** Ticks until a 3.0 / 0.99 drag / 0.05 gravity arrow comes closest to {@code target} - the flight model. */
    private static int flightTicks(Vec3 from, float yaw, float pitch, Vec3 target) {
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double px = from.x, py = from.y, pz = from.z;
        double mx = -Math.sin(yawRad) * Math.cos(pitchRad) * 3.0;
        double my = -Math.sin(pitchRad) * 3.0;
        double mz = Math.cos(yawRad) * Math.cos(pitchRad) * 3.0;
        double best = Double.MAX_VALUE;
        int bestTick = 0;
        for (int tick = 1; tick <= 100; tick++) {
            px += mx;
            py += my;
            pz += mz;
            double d = sq(px - target.x) + sq(py - target.y) + sq(pz - target.z);
            if (d > best) {
                break;
            }
            best = d;
            bestTick = tick;
            mx *= 0.99;
            my = my * 0.99 - 0.05;
            mz *= 0.99;
        }
        return bestTick;
    }

    private static String nameOf(Entity e) {
        String raw = e.getName().getString();
        String plain = net.minecraft.ChatFormatting.stripFormatting(raw);
        return plain != null ? plain : raw;
    }

    private static String fmt(Vec3 v) {
        return String.format("%.1f,%.1f,%.1f", v.x, v.y, v.z);
    }

    static List<BlazeHitbox> hitboxes(List<Entity> blazes, Entity target) {
        List<BlazeHitbox> out = new ArrayList<>(blazes.size());
        for (Entity e : blazes) {
            boolean isTarget = e == target;
            Vec3 c = e.getBoundingBox().getCenter();
            double cy = c.y - 1.0;
            double w = isTarget ? 0.35 : 0.75;
            double h = isTarget ? 0.8 : 1.45;
            out.add(new BlazeHitbox(new AABB(c.x - w, cy - h, c.z - w, c.x + w, cy + h, c.z + w), isTarget));
        }
        return out;
    }

    /** Pitch and yaw a shot with a margin must also reach its target at, either way. */
    static final float MARGIN_DEG = 0.4f;
    /** While set, {@link #canHit} only takes shots with a margin: the spot choosers run under it for {@link #seekSure}. */
    private static boolean sureOnly = false;
    /** The blaze the search for a shot with a margin is over for (moved once for it, or nothing found), and its ticks spent. */
    private static Entity sureDone = null;
    /** The blaze he already moved for while the volley before it flew: its shot goes from there, no second move. */
    private static Entity movedBareFor = null;
    private static int sureTicks = 0;
    private static final int SURE_TICKS = 10;
    private static int sureMoves = 0;
    private static int unsureShots = 0;

    /** For the testkit: {a shot at the next blaze due from where he stands, one with a margin}. */
    static boolean[] testShot() {
        Minecraft client = Minecraft.getInstance();
        List<Entity> blazes = new ArrayList<>(liveBlazes());
        if (waitingForUpdate) {
            blazes.remove(currentTarget);
        }
        if (client.player == null || blazes.isEmpty()) {
            return new boolean[2];
        }
        List<BlazeHitbox> boxes = hitboxes(blazes, blazes.get(0));
        boolean terminator = AutoPuzzleUtil.hasTerminator(client.player);
        Vec3 eye = client.player.getEyePosition();
        return new boolean[]{canHit(client, client.player, eye, boxes, terminator, false) != null,
                canHit(client, client.player, eye, boxes, terminator, true) != null};
    }

    /**
     * A shot that only just passes the arrow model can miss, so before one goes he moves once to a spot whose shot holds
     * with {@link #MARGIN_DEG} to spare (walk, listed spot or searched ledge, one warp at most).
     * @return true while looking or moving; false when the shot from here is all there is
     */
    private static boolean seekSure(Minecraft client, LocalPlayer player, List<Entity> blazes, int[] cr, boolean higher,
                                    boolean counted) {
        Entity blaze = blazes.get(0);
        sureOnly = true;
        try {
            cyclePosition(client, player, blazes, cr, higher, false);
        } finally {
            sureOnly = false;
        }
        if (REPOSITION.isActive() || walkDone != null) {
            sureDone = blaze;
            sureMoves++;
            LOGGER.info("[AutoPuzzles] Blaze: the shot at '{}' from {} has no margin - moving first (visit tick {})",
                    nameOf(blaze), fmt(player.position()), ticks);
            return true;
        }
        if (searchSpots != null && searchFor == blaze && searchIndex >= searchSpots.size()
                || counted && ++sureTicks > SURE_TICKS) {
            sureDone = blaze;
            LOGGER.info("[AutoPuzzles] Blaze: no spot one move away has a shot with a margin at '{}' - shooting from {}"
                    + " (visit tick {})", nameOf(blaze), fmt(player.position()), ticks);
            return false;
        }
        return true;
    }

    private static float[] canHit(Minecraft client, LocalPlayer player, Vec3 eyePos, List<BlazeHitbox> hitboxes, boolean terminator) {
        return canHit(client, player, eyePos, hitboxes, terminator, sureOnly);
    }

    private static boolean reachesWithMargin(Minecraft client, LocalPlayer player, Vec3 origin, float yaw, float pitch,
                                             List<BlazeHitbox> hitboxes) {
        return reachesTarget(client, player, origin, yaw, pitch + MARGIN_DEG, hitboxes)
                && reachesTarget(client, player, origin, yaw, pitch - MARGIN_DEG, hitboxes)
                && reachesTarget(client, player, origin, yaw + MARGIN_DEG, pitch, hitboxes)
                && reachesTarget(client, player, origin, yaw - MARGIN_DEG, pitch, hitboxes);
    }

    static float[] canHit(Minecraft client, LocalPlayer player, Vec3 eyePos, List<BlazeHitbox> hitboxes, boolean terminator,
                                  boolean margin) {
        BlazeHitbox target = null;
        for (BlazeHitbox h : hitboxes) {
            if (h.isTarget()) {
                target = h;
                break;
            }
        }
        if (target == null) {
            return null;
        }
        Vec3 c = target.aabb().getCenter();
        Vec3[] testPoints = {
                c, new Vec3(c.x, c.y + 0.6, c.z), new Vec3(c.x, c.y - 0.6, c.z),
                new Vec3(c.x + 0.2, c.y, c.z), new Vec3(c.x - 0.2, c.y, c.z),
                new Vec3(c.x, c.y, c.z + 0.2), new Vec3(c.x, c.y, c.z - 0.2)
        };
        for (Vec3 point : testPoints) {
            float[] dir = AutoPuzzleUtil.arrowDirection(eyePos, point, terminator);
            Vec3 origin = AutoPuzzleUtil.arrowOrigin(eyePos, dir[0], terminator);
            // The center arrow must reach the target before anything else...
            if (!reachesTarget(client, player, origin, dir[0], dir[1], hitboxes)
                    || margin && !reachesWithMargin(client, player, origin, dir[0], dir[1], hitboxes)) {
                continue;
            }
            // ...and EVERY arrow the bow fires must then clear every other blaze for its whole flight, as if the
            // target were not there. Only one arrow is needed to kill it, and an arrow flies straight through a
            // blaze that is already dying: when one of a shot's three arrows killed the target, a sibling that had
            // been judged safe because it "hit the target" flew on up the shaft into the next blaze.
            if (!volleyClear(client, player, origin, dir[0], dir[1], hitboxes, terminator)) {
                continue;
            }
            return dir;
        }
        if (!terminator) {
            return null;
        }
        // The Terminator's side arrows (+-5 degrees of yaw, same pitch and origin - the sim logs which of the three
        // killed, "yaw-5 side arrow"): a volley whose SIDE arrow reaches the target first, with all three clear of every
        // other blaze, is as good a shot as one whose center arrow does. It finds a shot from spots where the center
        // arrow's line is blocked or crosses another blaze, so fewer of them need a warp (killer560, 2026-10-16).
        for (Vec3 point : testPoints) {
            float[] dir = AutoPuzzleUtil.arrowDirection(eyePos, point, true);
            Vec3 origin = AutoPuzzleUtil.arrowOrigin(eyePos, dir[0], true);
            // With a little to spare in pitch: a side-arrow shot is taken only where the center arrow had no line, often
            // past a ledge's edge, and one that only just reached missed in 93-solve-higherblaze-speed (2026-10-16).
            if (!reachesTarget(client, player, origin, dir[0], dir[1], hitboxes)
                    || !reachesWithMargin(client, player, origin, dir[0], dir[1], hitboxes)) {
                continue;
            }
            for (float side : new float[]{5f, -5f}) {
                float fire = dir[0] - side; // the side arrow flies at fire + side = dir[0]
                if (!volleyClear(client, player, origin, fire, dir[1], hitboxes, true)) {
                    continue;
                }
                return new float[]{fire, dir[1]};
            }
        }
        return null;
    }

    /**
     * How many blazes in a row, from the first, a volley from {@code eye} can kill in order - each judged with the ones
     * before it already dead - up to {@code cap}. A spot that covers more of them is a spot he stays on longer.
     */
    private static int coverage(Minecraft client, LocalPlayer player, Vec3 eye, List<Entity> blazes, boolean terminator,
                                int cap) {
        int n = 0;
        for (int k = 0; k < Math.min(cap, blazes.size()); k++) {
            List<Entity> left = blazes.subList(k, blazes.size());
            List<BlazeHitbox> boxes = hitboxes(left, left.get(0));
            if (canHit(client, player, eye, boxes, terminator) == null) {
                break;
            }
            // A blaze after the first counts only with a shot that also holds from an eye 0.15 higher and lower: a
            // spot chosen for shots that only just pass the arrow model kept missing them (93-solve-lowerblaze-speed,
            // 2026-10-16: long steep shots from one Lower spot, two misses per blaze, then a move).
            // The first blaze needs only the 0.05 an etherwarp landing sits over its block: a shot found at the exact spot
            // eye was gone on arrival (his Higher Blaze spot 3, two wasted warps).
            double margin = k > 0 ? 0.15 : 0.05;
            if (canHit(client, player, eye.add(0, margin, 0), boxes, terminator) == null
                    || canHit(client, player, eye.add(0, -margin, 0), boxes, terminator) == null) {
                break;
            }
            n++;
        }
        return n;
    }

    /** Blazes looked ahead when ranking standing spots (each is up to 35 simulated volleys per spot). */
    private static final int COVER_CAP = 4;

    /**
     * While the volley at the current blaze flies: if the NEXT blaze in order has no clean shot from here, warp now to
     * a spot that has one (killer560, 2026-10-16: "blaze finished needs to be faster"). The arrows already in the air
     * fly on whatever he does, and the wait for their result and the Shoot cooldown are spent landing on the next spot,
     * so the shot at the next blaze goes the tick the kill is known instead of a warp later. Never on the shot's own
     * tick (its look goes out in that tick's movement packet first), and only once per volley. Nothing about the order
     * changes: the next volley still waits for this one's result.
     */
    private static void moveAhead(Minecraft client, LocalPlayer player, List<Entity> blazes, int[] cr, boolean higher) {
        if (com.killer560.hub.util.ActionGate.currentTick() - lastShotTick < 1) {
            return;
        }
        if (cr == null || currentTarget == null || blazes.size() < 2) {
            movedAhead = true;
            return;
        }
        if (Activities.isRunning("mapwarps")) {
            return;
        }
        List<Entity> rest = new ArrayList<>(blazes);
        rest.remove(currentTarget);
        rest.remove(pierced);
        if (rest.isEmpty() || rest.size() == blazes.size()) {
            movedAhead = true; // the target is not listed any more: the usual flow decides
            return;
        }
        BlazePierce.Step step = pierceStep(client, player, rest, cr, higher);
        if (pierceMove(client, player, step, rest)) {
            return;
        }
        if (pierceAim(client, player, step, rest) != null) {
            movedAhead = true;
            return;
        }
        boolean terminator = AutoPuzzleUtil.hasTerminator(player);
        List<BlazeHitbox> restBoxes = hitboxes(rest, rest.get(0));
        if (canHit(client, player, player.getEyePosition(), restBoxes, terminator, true) != null || sureDone == rest.get(0)) {
            movedAhead = true; // the next one is shot from here
            return;
        }
        engageCamera(player);
        if (canHit(client, player, player.getEyePosition(), restBoxes, terminator, false) != null) {
            movedAhead = !seekSure(client, player, rest, cr, higher, false);
        } else {
            cyclePosition(client, player, rest, cr, higher, false);
            if (REPOSITION.isActive() || walkDone != null) {
                movedBareFor = rest.get(0);
            }
        }
        // Not marked done: a route of two warps (the first onto a link spot) takes its second hop on the tick after the
        // first landing, still under the volley, not after its result (93-solve-lowerblaze-timing, 2026-10-16: 4 ticks).
        if ((REPOSITION.isActive() || Activities.isRunning("mapwarps")) && !movedAheadSaid) {
            movedAheadSaid = true;
            LOGGER.info("[AutoPuzzles] Blaze: no clean shot at the next blaze '{}' from here - moving while the volley "
                    + "at '{}' flies ({} tick(s) after the shot)", nameOf(rest.get(0)), nameOf(currentTarget),
                    com.killer560.hub.util.ActionGate.currentTick() - lastShotTick);
        }
    }

    /**
     * Whether every arrow of the shot clears every blaze but the target. 2+ Terror pieces: Hydra Strike adds an arrow 5
     * degrees outside each end and speeds them up by as much as 30%, so those lanes and both ends of the speed range are
     * checked too (acalpha-1202: a +10 degree arrow at 3.9 killed blaze 8 when 6 was due and Higher Blaze failed).
     */
    private static boolean volleyClear(Minecraft client, LocalPlayer player, Vec3 from, float yaw, float pitch,
                                       List<BlazeHitbox> hitboxes, boolean terminator) {
        boolean terror = com.killer560.hub.modules.Modules.installed("i4sensors")
                && com.killer560.hub.i4sensors.TerrorAim.pieces(player) >= 2;
        int side = (terminator ? 1 : 0) + (terror ? 1 : 0);
        for (int lane = -side; lane <= side; lane++) {
            if (!clearOfOthers(client, player, from, yaw + lane * 5f, pitch, hitboxes, 3.0)
                    || terror && !clearOfOthers(client, player, from, yaw + lane * 5f, pitch, hitboxes, HYDRA_SPEED)) {
                return false;
            }
        }
        return true;
    }

    /** Arrow speed at 10 Hydra Strike stacks. */
    private static final double HYDRA_SPEED = 3.0 * (1 + com.killer560.hub.dungeon.SimHooks.HYDRA_STACKS
            * com.killer560.hub.dungeon.SimHooks.HYDRA_ARROW_SPEED_PER_STACK);

    /**
     * Whether an arrow fired with this yaw and pitch touches no blaze but the target from leaving the bow until it
     * lands in a block. The target is ignored rather than counted as the end of the flight - see {@link #canHit}.
     */
    static boolean clearOfOthers(Minecraft client, LocalPlayer player, Vec3 from, float yaw, float pitch,
                                         List<BlazeHitbox> hitboxes, double speed) {
        double px = from.x, py = from.y, pz = from.z;
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double mx = -Math.sin(yawRad) * Math.cos(pitchRad) * speed;
        double my = -Math.sin(pitchRad) * speed;
        double mz = Math.cos(yawRad) * Math.cos(pitchRad) * speed;
        for (int tick = 0; tick <= 100; tick++) {
            Vec3 currPos = new Vec3(px, py, pz);
            Vec3 nextPos = new Vec3(px + mx, py + my, pz + mz);
            boolean lands = !AutoPuzzleUtil.isPathClear(client.level, player, currPos, nextPos);
            for (BlazeHitbox box : hitboxes) {
                // Checked on the landing step too: the arrow can cross a blaze before reaching the wall. (A blaze
                // behind the wall it lands in reads as a hit here - over-cautious, never unsafe.)
                if (!box.isTarget() && box.aabb().clip(currPos, nextPos).isPresent()) {
                    return false;
                }
            }
            if (lands) {
                return true;
            }
            px = nextPos.x;
            py = nextPos.y;
            pz = nextPos.z;
            mx *= 0.99;
            my = my * 0.99 - 0.05;
            mz *= 0.99;
        }
        return true;
    }

    /** Vanilla spawns an arrow at eye - 0.1, arrowOrigin's model at eye - 0.01: a line that grazes his own ledge from one
     *  hits it from the other, so the shot must reach from both. */
    private static final double LOW_ORIGIN = 0.09;

    /** The check for the center arrow: it reaches the target's box before any other blaze or a block. */
    private static boolean reachesTarget(Minecraft client, LocalPlayer player, Vec3 from, float yaw, float pitch,
                                         List<BlazeHitbox> hitboxes) {
        return reachesFrom(client, player, from, yaw, pitch, hitboxes)
                && reachesFrom(client, player, from.add(0, -LOW_ORIGIN, 0), yaw, pitch, hitboxes);
    }

    private static boolean reachesFrom(Minecraft client, LocalPlayer player, Vec3 from, float yaw, float pitch,
                                       List<BlazeHitbox> hitboxes) {
        BlazeHitbox target = null;
        for (BlazeHitbox h : hitboxes) {
            if (h.isTarget()) {
                target = h;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        Vec3 center = target.aabb().getCenter();
        double dist = sq(center.x - from.x) + sq(center.z - from.z);
        double px = from.x, py = from.y, pz = from.z;
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double mx = -Math.sin(yawRad) * Math.cos(pitchRad) * 3.0;
        double my = -Math.sin(pitchRad) * 3.0;
        double mz = Math.cos(yawRad) * Math.cos(pitchRad) * 3.0;
        for (int tick = 0; tick <= 100; tick++) {
            Vec3 currPos = new Vec3(px, py, pz);
            Vec3 nextPos = new Vec3(px + mx, py + my, pz + mz);
            if (!AutoPuzzleUtil.isPathClear(client.level, player, currPos, nextPos)) {
                return false;
            }
            for (BlazeHitbox box : hitboxes) {
                if (box.aabb().clip(currPos, nextPos).isPresent()) {
                    return box.isTarget();
                }
            }
            px = nextPos.x;
            py = nextPos.y;
            pz = nextPos.z;
            double currDist = sq(px - from.x) + sq(pz - from.z);
            // Past the target and still flying: a miss. Where it goes from here is clearOfOthers' question.
            if (currDist > dist + 30.0) {
                break;
            }
            mx *= 0.99;
            my = my * 0.99 - 0.05;
            mz *= 0.99;
        }
        return false;
    }

    /**
     * Moves to one of the standing spots that has a clean shot at the next blaze.
     *
     * <p>Three faults made this a loop onto the same spot about four times a second (93-solve, 2026-10-04):
     * <ul>
     *   <li>the shot from a candidate spot was judged from {@code spot.getY() + 1.62} - but a spot is the block he
     *       stands ON, so that eye sat 0.38 below the top of the block, and a bow reposition arrives sneaking (the reference
     *       keeps sneak held) with the eye 1.27 over the top. A spot could pass here and fail the very next tick
     *       from the spot itself;</li>
     *   <li>the spot he was already standing on was a candidate, so "warp onto where you stand" counted as a move;</li>
     *   <li>with no spot passing, it warped to the first visible spot as a "fallback" - every time, with the bow
     *       swapped out for the AOTV and nothing to swap it back, which is the "left holding the AOTV" report.</li>
     * </ul>
     * Now the eye is the real sneaking one, his own spot is skipped, and with no listed spot that has a shot the
     * room's own ledges are searched ({@link #searchRoom}); only when that runs out too does he stay put, with the
     * bow back in hand, and say so.
     */
    private static void cyclePosition(Minecraft client, LocalPlayer player, List<Entity> blazes, int[] cr, boolean higher,
                                      boolean mustMove) {
        if (REPOSITION.isActive() || blazes.isEmpty()) {
            return;
        }
        if (Activities.isRunning("mapwarps")) {
            // The Interactive Map is moving him (a path this asked for): a warp of our own on top of its warps never sees
            // its own landing and times out 40 ticks later (93-solve-blazemiss-lower-timing, 2026-10-15: landing to the
            // next shot 41 ticks, on main too). Pick the next spot once he is where the map put him.
            return;
        }
        BlockPos[] spots = higher ? HIGHER_SPOTS : LOWER_SPOTS;
        List<BlazeHitbox> hitboxes = hitboxes(blazes, blazes.get(0));
        boolean terminator = AutoPuzzleUtil.hasTerminator(player);
        if (!mustMove && walkToShot(client, player, blazes, hitboxes, terminator)) {
            return;
        }
        // First choice: the listed spot one warp away that kills the most blazes in a row from the next one on - fewer
        // warps over the whole room than the first spot in the cyclic order with a shot at the next one alone.
        int bestCover = 0;
        int bestI = -1;
        for (int j = 0; j < spots.length; j++) {
            int i = (currentSpot + j + 1) % spots.length;
            BlockPos realSpot = PuzzleCoords.real(spots[i], cr);
            if (AutoPuzzleUtil.at(player, realSpot) || badSpots.contains(realSpot)
                    || AutoPuzzleUtil.etherwarpAim(client.level, player, realSpot) == null) {
                continue;
            }
            Vec3 spotEye = new Vec3(realSpot.getX() + 0.5, realSpot.getY() + 1.05 + AutoPuzzleUtil.EYE_SNEAKING,
                    realSpot.getZ() + 0.5);
            int cover = coverage(client, player, spotEye, blazes, terminator, COVER_CAP);
            if (cover > bestCover) {
                bestCover = cover;
                bestI = i;
            }
        }
        if (bestI >= 0) {
            BlockPos realSpot = PuzzleCoords.real(spots[bestI], cr);
            currentSpot = bestI;
            movedForShot = realSpot;
            movedForBlaze = blazes.get(0);
            say("moving to standing spot " + bestI + " " + AutoPuzzleUtil.fmt(realSpot) + ", which has a shot at '"
                    + nameOf(blazes.get(0)) + "' and " + (bestCover - 1) + " more in order after it");
            if (!REPOSITION.start(client, realSpot, true, false, false)) {
                held("repos" + realSpot, "the reposition refused to start onto spot " + bestI + " "
                        + AutoPuzzleUtil.fmt(realSpot));
            }
            return;
        }
        for (int j = 0; j < spots.length; j++) {
            int i = (currentSpot + j + 1) % spots.length;
            BlockPos realSpot = PuzzleCoords.real(spots[i], cr);
            if (AutoPuzzleUtil.at(player, realSpot) || badSpots.contains(realSpot)) {
                continue; // already here, and the shot from here was just found wanting
            }
            Vec3 spotEye = new Vec3(realSpot.getX() + 0.5, realSpot.getY() + 1.05 + AutoPuzzleUtil.EYE_SNEAKING,
                    realSpot.getZ() + 0.5);
            if (canHit(client, player, spotEye, hitboxes, terminator) == null) {
                continue;
            }
            if (AutoPuzzleUtil.etherwarpAim(client.level, player, realSpot) != null) {
                currentSpot = i;
                movedForShot = realSpot;
                movedForBlaze = blazes.get(0);
                say("moving to standing spot " + i + " " + AutoPuzzleUtil.fmt(realSpot) + ", which has a shot at '"
                        + nameOf(blazes.get(0)) + "'");
                if (!REPOSITION.start(client, realSpot, true, false, false)) {
                    held("repos" + realSpot, "the reposition refused to start onto spot " + i + " "
                            + AutoPuzzleUtil.fmt(realSpot));
                }
                return;
            }
            for (BlockPos link : sureOnly ? new BlockPos[0] : spots) {
                BlockPos realLink = PuzzleCoords.real(link, cr);
                if (AutoPuzzleUtil.at(player, realLink)
                        || AutoPuzzleUtil.etherwarpAim(client.level, player, realLink) == null) {
                    continue;
                }
                Vec3 linkEye = new Vec3(realLink.getX() + 0.5, realLink.getY() + 1 + AutoPuzzleUtil.EYE_SNEAKING,
                        realLink.getZ() + 0.5);
                if (com.killer560.hub.livemap.autoclear.TeleportUtils.getEtherwarpDirection(linkEye, realSpot, 57.0)
                        != null) {
                    currentSpot = i;
                    say("moving to standing spot " + AutoPuzzleUtil.fmt(realLink) + " on the way to spot " + i);
                    if (!REPOSITION.start(client, realLink, true, false, false)) {
                        held("repos" + realLink, "the reposition refused to start onto link " + AutoPuzzleUtil.fmt(realLink));
                    }
                    return;
                }
            }
        }
        if (mustMove) {
            // Below Higher Blaze's top level nothing can be shot from where he is, so any spot up there beats staying.
            for (int j = 0; j < spots.length; j++) {
                int i = (currentSpot + j + 1) % spots.length;
                BlockPos realSpot = PuzzleCoords.real(spots[i], cr);
                if (!AutoPuzzleUtil.at(player, realSpot)
                        && AutoPuzzleUtil.etherwarpAim(client.level, player, realSpot) != null) {
                    currentSpot = i;
                    say("climbing to standing spot " + i + " " + AutoPuzzleUtil.fmt(realSpot));
                    if (!REPOSITION.start(client, realSpot, true, false, false)) {
                        held("repos" + realSpot, "the reposition refused to start the climb onto " + AutoPuzzleUtil.fmt(realSpot));
                    }
                    return;
                }
            }
        }
        // None of the spots has a shot. Look through the room's own ledges, a few a tick.
        BlockPos found = searchRoom(client, player, blazes, hitboxes, terminator, higher);
        if (found != null) {
            say("no listed spot has a clean shot at '" + nameOf(blazes.get(0)) + "' - moving to "
                    + AutoPuzzleUtil.fmt(found) + ", found by searching the room (candidate " + searchIndex + " of "
                    + searchSpots.size() + ")");
            if (!REPOSITION.start(client, found, true, false, false)) {
                held("repos" + found, "the reposition refused to start onto searched spot " + AutoPuzzleUtil.fmt(found));
            }
            return;
        }
        if (sureOnly) {
            return;
        }
        // Nowhere better. Stay, hold the bow, and wait for the solver's next scan rather than warping somewhere
        // with no shot.
        if (searchSpots != null && searchIndex >= searchSpots.size() && !farSpots.isEmpty()) {
            // Spots with a shot exist but no single warp reaches them (the shaft floor from the top landing). First a
            // two-warp route through any searched block that sees one of them, then - once per spot - the
            // Interactive Map's planner.
            for (BlockPos far : farSpots) {
                if (!AutoPuzzleUtil.at(player, far) && !badSpots.contains(far)
                        && AutoPuzzleUtil.etherwarpAim(client.level, player, far) != null) {
                    say("moving to " + AutoPuzzleUtil.fmt(far) + ", which has a shot at '" + nameOf(blazes.get(0)) + "'");
                    if (!REPOSITION.start(client, far, true, false, false)) {
                        held("repos" + far, "the reposition refused to start onto far spot " + AutoPuzzleUtil.fmt(far));
                    }
                    return;
                }
            }
            BlockPos hop = hopToFar(client, player);
            if (hop != null) {
                say("the only spots with a shot at '" + nameOf(blazes.get(0)) + "' are out of one warp's reach - "
                        + "warping to " + AutoPuzzleUtil.fmt(hop) + " first, which sees " + AutoPuzzleUtil.fmt(farSpots.get(farIdx)));
                if (!REPOSITION.start(client, hop, true, false, false)) {
                    held("repos" + hop, "the reposition refused to start onto hop " + AutoPuzzleUtil.fmt(hop));
                }
                return;
            }
            if (farIdx < farSpots.size()) {
                LOGGER.debug("[AutoPuzzles] Blaze: two-warp search at far spot {} of {}, via {} of {}", farIdx,
                        farSpots.size(), hopIdx, searchSpots.size());
                return; // the two-warp search is still going
            }
            if (Activities.isRunning("mapwarps")) {
                return;
            }
            for (BlockPos far : farSpots) {
                if (pathTried.add(far) && AutoPuzzleUtil.pathIfMapOn(far, null)) {
                    say("no two-warp route to a spot with a shot at '" + nameOf(blazes.get(0)) + "' - asking the "
                            + "Interactive Map to path to " + AutoPuzzleUtil.fmt(far));
                    return;
                }
            }
        }
        AutoPuzzleUtil.holdShortbow(client, player);
        if (searchSpots != null && searchIndex >= searchSpots.size()) {
            say("no standing spot in the room has a clean shot at '" + nameOf(blazes.get(0)) + "' - staying at "
                    + fmt(player.position()) + " and waiting");
        }
    }

    /** Standing eye height: a walk ends standing, the warps stood sneaking ({@link AutoPuzzleUtil#EYE_SNEAKING}). */
    private static final double STAND_EYE = 1.62;
    /** Walks a blaze may cost before it is warped to instead; the blaze they were for, and the walk's end test (null: none). */
    private static final int MAX_WALKS = 2;
    private static Entity walkFor = null;
    private static int walkTries = 0;
    private static int walkWait = 0;
    /** The blaze and block a walk was last judged for, and the step the straight way to a neighbor block is sampled at. */
    private static long walkKey = Long.MIN_VALUE;
    private static long walkHoldKey = Long.MIN_VALUE;
    private static final double WALK_SAMPLE = 0.2;
    private static java.util.function.Predicate<Vec3> walkDone = null;

    /**
     * killer560, 2026-12-02: "it should be able to walk around to reposition as well, if that would be better than ether
     * warping somewhere. Because maybe it only needs to walk a quarter of a block and then it can fully see everything."
     * Looks at the blocks within two of him for one a clean shot at the first blaze is seen from, and walks
     * ({@link ShortWalk}, Auto Clear's Walk When Stuck switch) when that costs fewer ticks than one warp; the walk ends the
     * tick he stands where {@link #canHit} sees the shot, and the shot is judged from where he really is, so a walk
     * that ends short only means a warp. Twice per blaze.
     * @return true when a walk was started
     */
    private static boolean walkToShot(Minecraft client, LocalPlayer player, List<Entity> blazes, List<BlazeHitbox> hitboxes,
                                      boolean terminator) {
        BlockPos feet = player.blockPosition();
        // A warp lands him 0.05 over the block, off the ground for that tick: judge from the block top, and hold one tick
        // for the landing when a walk is found, or the reposition warps on before a walk is ever looked at.
        boolean landing = !player.onGround() && player.getY() - feet.getY() <= 0.06
                && !AutoPuzzleUtil.isPassable(client.level.getBlockState(feet.below()));
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !player.onGround() && !landing || Activities.isRunning("shortwalk")
                || !ShortWalk.mixinApplied() || !com.killer560.hub.autoclear.AutoClearConfig.getInstance().isWalkWhenFaster()) {
            return false;
        }
        if (walkFor != blazes.get(0)) {
            walkFor = blazes.get(0);
            walkTries = 0;
        }
        boolean margin = sureOnly;
        long key = (walkFor.getId() * 31L + feet.asLong()) * 2 + (margin ? 1 : 0);
        if (walkTries >= MAX_WALKS || key == walkKey) {
            return false; // judged from this block for this blaze already
        }
        java.util.function.Predicate<Vec3> sees = at -> canHit(client, player, at.add(0, STAND_EYE, 0), hitboxes, terminator, margin) != null;
        Vec3 from = new Vec3(player.getX(), landing ? feet.getY() : player.getY(), player.getZ());
        walkKey = key;
        if (sees.test(from)) {
            return false; // only the sneak is in the way: standing up in place is no walk, and a shot judged from the standing eye goes out before the server stands him
        }
        // The nearest point toward each neighbor block where the shot is seen: a quarter of a block is often enough.
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos goal = feet.offset(dx, 0, dz);
                if ((dx == 0 && dz == 0) || AutoPuzzleUtil.isPassable(client.level.getBlockState(goal.below()))
                        || !AutoPuzzleUtil.isPassable(client.level.getBlockState(goal))
                        || !AutoPuzzleUtil.isPassable(client.level.getBlockState(goal.above()))) {
                    continue;
                }
                Vec3 to = Vec3.atBottomCenterOf(goal);
                int steps = (int) Math.ceil(from.distanceTo(to) / WALK_SAMPLE);
                for (int i = 1; i <= steps; i++) {
                    Vec3 at = from.lerp(to, i / (double) steps);
                    if (sees.test(at)) {
                        if (from.distanceTo(at) < bestD) {
                            bestD = from.distanceTo(at);
                            best = goal;
                        }
                        break;
                    }
                }
            }
        }
        if (best == null) {
            return false;
        }
        if (landing && walkHoldKey != key) {
            walkHoldKey = key;
            walkKey = Long.MIN_VALUE; // judge again next tick, on the ground
            return true;
        }
        ShortWalk.Plan plan = ShortWalk.plan(client.level, player, best, sees);
        int ticks = plan == null ? Integer.MAX_VALUE : 2 + (int) Math.ceil(bestD / Math.max(0.05, plan.topSpeed()));
        if (ticks + com.killer560.hub.autoclear.ClearHooks.WALK_MARGIN_TICKS
                >= com.killer560.hub.autoclear.ClearHooks.ETHER_FIXED_TICKS + 2) {
            return false;
        }
        walkTries++;
        walkDone = sees;
        walkWait = 0;
        engageCamera(player);
        AutoReposition.releaseSneak(client);
        ShortWalk.start(plan, "Auto Blaze");
        say("walking to " + AutoPuzzleUtil.fmt(best) + " (" + String.format(java.util.Locale.ROOT, "%.2f", bestD)
                + " blocks, ~" + ticks + " ticks), which has a shot at '" + nameOf(blazes.get(0)) + "', instead of warping");
        return true;
    }

    /** One tick of the walk: it waits out the sneak's release, ends where {@link #walkDone} sees the shot, and a walk
     *  that gets stuck or off its way ends for the warps to take over. */
    private static void stepWalk(Minecraft client, LocalPlayer player) {
        if (player.isShiftKeyDown() && ++walkWait <= 4) {
            return;
        }
        if (player.onGround() && walkDone.test(player.position())) {
            endWalk("in sight of the blaze");
            return;
        }
        ShortWalk.Status status = ShortWalk.tick(client.level, player, yaw -> {
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
        });
        if (status != ShortWalk.Status.WALKING) {
            endWalk(status.name().toLowerCase(java.util.Locale.ROOT));
        }
    }

    private static void endWalk(String why) {
        if (Activities.isRunning("shortwalk")) {
            Activities.stop("shortwalk", why);
            LOGGER.info("[AutoPuzzles] Blaze: walk ended - {} (visit tick {})", why, ticks);
        }
        walkDone = null;
    }

    /** Candidate ledges for {@link #searchFor}, nearest first, and how far through them the search has got. */
    private static List<BlockPos> searchSpots = null;
    private static Entity searchFor = null;
    private static boolean searchSure = false;
    /** The nearest searched spot with a shot that no single warp from here reaches, for the planner. */
    private static final List<BlockPos> farSpots = new ArrayList<>();
    /** Far spot being tried by {@link #hopToFar}, and how far through {@link #searchSpots} that try has got. */
    private static int farIdx = 0;
    private static int hopIdx = 0;
    private static final java.util.Set<BlockPos> pathTried = new java.util.HashSet<>();
    private static final int MAX_FAR = 6;
    private static final int HOPS_PER_TICK = 40;

    /**
     * A searched block he can warp onto from which one of {@link #farSpots} can be warped onto, or null (still
     * searching, or none). At least {@value #HOPS_PER_TICK} candidates a tick, more while the tick's search budget lasts.
     */
    private static BlockPos hopToFar(Minecraft client, LocalPlayer player) {
        int budget = HOPS_PER_TICK;
        long t0 = System.nanoTime();
        while (farIdx < farSpots.size() && (budget > 0 || System.nanoTime() - t0 < SEARCH_BUDGET_NS)) {
            BlockPos far = farSpots.get(farIdx);
            while (hopIdx < searchSpots.size() && (budget-- > 0 || System.nanoTime() - t0 < SEARCH_BUDGET_NS)) {
                BlockPos via = searchSpots.get(hopIdx++);
                if (via.equals(far) || AutoPuzzleUtil.at(player, via)) {
                    continue;
                }
                Vec3 eye = new Vec3(via.getX() + 0.5, via.getY() + 1 + AutoPuzzleUtil.EYE_SNEAKING, via.getZ() + 0.5);
                if (com.killer560.hub.livemap.autoclear.TeleportUtils.oneHop(eye, far, 57.0)
                        && AutoPuzzleUtil.etherwarpAim(client.level, player, via) != null) {
                    return via;
                }
            }
            if (hopIdx >= searchSpots.size()) {
                farIdx++;
                hopIdx = 0;
            }
        }
        return null;
    }
    private static int searchIndex = 0;
    /** Candidates judged per tick at the least: each is up to 21 simulated arrow flights. */
    private static final int SEARCH_PER_TICK = 12;
    /** More are judged in a tick while it has spent under this: 12 a tick left him standing 36 ticks for candidate 503 of 754 (blazemiss-landing36-1204). */
    private static final long SEARCH_BUDGET_NS = 3_000_000L;

    /**
     * Any standable block in the room he can etherwarp onto and shoot the next blaze cleanly from.
     *
     * <p>the six Lower and four Higher spots were picked for the blazes where the authors met them. When none
     * of them has a clean shot - in the 93-solve run of 2026-10-04 the fifth blaze of Lower Blaze floated a block
     * over the shaft floor, below the lowest listed spot, and Auto Blaze stood still for 55 s - this walks the room's
     * own standable blocks (solid, two clear above) within 24 blocks of the blaze and 14 below to 24 above it,
     * nearest first, judging {@value #SEARCH_PER_TICK} a tick with the same {@link #canHit} the listed spots get. The
     * list is built once per target. Returns null while the search is still going or when it has run out.
     */
    private static BlockPos searchRoom(Minecraft client, LocalPlayer player, List<Entity> blazes,
                                       List<BlazeHitbox> hitboxes, boolean terminator, boolean higher) {
        Entity target = blazes.get(0);
        boolean fresh = target != searchFor || searchSpots == null;
        if (fresh || searchSure != sureOnly) {
            searchFor = target;
            searchSure = sureOnly;
            searchIndex = 0;
            if (fresh) {
                searchSpots = candidates(client, target, higher);
            }
            farSpots.clear();
            farIdx = 0;
            hopIdx = 0;
            pathTried.clear();
            LOGGER.info("[AutoPuzzles] Blaze: searching {} standable block(s) in the room for a shot at '{}'",
                    searchSpots.size(), nameOf(target));
        }
        int minEnd = searchIndex + SEARCH_PER_TICK;
        long t0 = System.nanoTime();
        for (; searchIndex < searchSpots.size() && (searchIndex < minEnd || System.nanoTime() - t0 < SEARCH_BUDGET_NS); searchIndex++) {
            BlockPos spot = searchSpots.get(searchIndex);
            if (AutoPuzzleUtil.at(player, spot) || badSpots.contains(spot)) {
                continue;
            }
            Vec3 eye = new Vec3(spot.getX() + 0.5, spot.getY() + 1 + AutoPuzzleUtil.EYE_SNEAKING, spot.getZ() + 0.5);
            if (canHit(client, player, eye, hitboxes, terminator) != null) {
                if (AutoPuzzleUtil.etherwarpAim(client.level, player, spot) != null) {
                    searchIndex++;
                    return spot;
                }
                if (farSpots.size() < MAX_FAR) {
                    farSpots.add(spot);
                }
            }
        }
        return null;
    }

    private static List<BlockPos> candidates(Minecraft client, Entity target, boolean higher) {
        List<BlockPos> out = new ArrayList<>();
        int idx = DungeonModel.currentRoomIndex();
        int[] bounds = idx < 0 ? null : DungeonModel.roomWorldBounds(idx);
        if (bounds == null || client.level == null) {
            return out;
        }
        BlockPos t = target.blockPosition();
        int minY = t.getY() - 14;
        if (higher) {
            // Never below Higher Blaze's top level: tick() sends him straight back up from there, and a spot down
            // in the shaft turned the two into a ping-pong (93-solve, 2026-10-04).
            minY = Math.max(minY, 75 + com.killer560.hub.livemap.DungeonLayout.simYOffset());
        }
        int maxY = t.getY() + 24;
        for (int x = Math.max(bounds[0], t.getX() - 24); x <= Math.min(bounds[2], t.getX() + 24); x++) {
            for (int z = Math.max(bounds[1], t.getZ() - 24); z <= Math.min(bounds[3], t.getZ() + 24); z++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (AutoPuzzleUtil.isPassable(client.level.getBlockState(pos))
                            || !client.level.getBlockState(pos.above()).isAir()
                            || !client.level.getBlockState(pos.above(2)).isAir()) {
                        continue;
                    }
                    out.add(pos);
                }
            }
        }
        out.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(t)));
        return out;
    }

    private static double sq(double v) {
        return v * v;
    }

    /**
     * Takes the run's free camera, once, before its first aim - facing the room's horizontal center (killer560,
     * 2026-09-27: "for blaze by default can you have my characters head face more toward the middle when put into
     * the freecam view"), or where he is looking when the room's bounds are not known.
     * <p>
     * This used to be {@code seedDefaultView}, called EVERY tick and holding a fresh 400 ms lease whenever none was
     * held. Nothing renewed that lease, so it lapsed every 400 ms and was immediately re-seeded: the camera dropped
     * onto his body (facing the last blaze) for a frame and was then thrown back to the room center, wiping out
     * whatever his mouse had done - half of the "snaps my camera around everywhere" of 2026-10-06.
     */
    private static void engageCamera(LocalPlayer player) {
        if (CAMERA.isEngaged()) {
            return;
        }
        int idx = DungeonModel.currentRoomIndex();
        int[] bounds = idx < 0 ? null : DungeonModel.roomWorldBounds(idx);
        if (bounds == null || PuzzleRestart.takeKeepView()) {
            CAMERA.engage(player);
            return;
        }
        double centerX = (bounds[0] + bounds[2]) / 2.0;
        double centerZ = (bounds[1] + bounds[3]) / 2.0;
        Vec3 eye = player.getEyePosition();
        float[] dir = AutoPuzzleUtil.direction(eye, new Vec3(centerX, eye.y, centerZ));
        // On his running yaw, not the wrapped one, so the held view does not start a whole turn away from his body.
        CAMERA.engage(player, player.getYRot() + Mth.wrapDegrees(dir[0] - player.getYRot()), dir[1]);
    }

    // ------------------------------------------------------------------ Auto Secret (killer560, 2026-09-27)

    private static void tickSecret(Minecraft client, LocalPlayer player, List<Entity> blazes) {
        // Renewed every tick of the trip, AURA included: the chest can take seconds to appear (the final volley still in
        // the air), and a lapsed lease drops the camera onto a body turned at the chest (93-solve-lowerblaze's camera
        // check, 2026-10-15).
        SECRET_CAM.keep(player);
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            held("secretscreen", "secret trip (" + secretStage + ") waits - a screen is open");
            return;
        }
        switch (secretStage) {
            case FIND -> {
                findSecret(client, player);
                if (secretStage == SecretStage.WALK) {
                    walkToSecret(client, player); // same tick: the walk starts the tick the secret is picked
                }
            }
            case WALK -> walkToSecret(client, player);
            case AURA -> auraSecret(client, player, blazes);
            default -> {
            }
        }
        if (secretStage != SecretStage.AURA && !SECRET_WARP.isActive()) {
            // Held only for the last-leg warp and the chest click it readies. A blaze still listed means shooting resumes
            // (the final volley missed): the shooting's camera takes the hold over as it is, view unmoved
            // (93-solve-blazemiss-*: a release then a fresh engage facing the room's center swung the view 135 degrees).
            if (!blazes.isEmpty()) {
                SECRET_CAM.handTo(CAMERA, player);
            } else {
                SECRET_CAM.release(player);
            }
        }
    }

    private static void findSecret(Minecraft client, LocalPlayer player) {
        if (!pickSecret(client, player)) {
            return;
        }
        secretLegStartMs = System.currentTimeMillis();
        walkIssued = false;
        auraWaitStartMs = 0L;
        directTried.clear();
        secretStage = SecretStage.WALK;
    }

    /** The nearest secret and the blocks to take it from. False: the room is not known yet, or no secret is (the trip is over then). */
    private static boolean pickSecret(Minecraft client, LocalPlayer player) {
        RoomEntry entry = DungeonModel.currentRoomEntry();
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (entry == null || cr == null) {
            held("secretfind", "secret: " + (entry == null ? "the room has no database entry yet"
                    : "the live map has no clay corner/rotation yet"));
            return false; // room identity/rotation not known yet - retry next tick
        }
        List<SecretCandidate> candidates = new ArrayList<>();
        if (entry.secretCoords != null) {
            addCandidates(candidates, entry.secretCoords.chest, true);
            addCandidates(candidates, entry.secretCoords.item, false);
            addCandidates(candidates, entry.secretCoords.wither, false);
            addCandidates(candidates, entry.secretCoords.bat, false);
        }
        if (candidates.isEmpty()) {
            if (!noSecretWarned) {
                noSecretWarned = true;
                LOGGER.warn("[AutoPuzzles] Blaze: no secret coordinates known for this room in the room database "
                        + "- Auto Secret can't find one, stopping for this room visit");
                ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Blaze: "),
                        ModChat.bad("no secret position known"), ModChat.text(" for this room."));
            }
            secretStage = SecretStage.DONE;
            return false;
        }
        BlockPos bestReal = null;
        boolean bestIsChest = false;
        double bestDistSq = Double.MAX_VALUE;
        for (SecretCandidate c : candidates) {
            // PuzzleCoords, not RoomDatabase - see its RoomEntry.Pos overload: the raw call drops the sim's
            // floor shift, so this picked "nearest secret" by distance to a point at Hypixel's height.
            BlockPos real = PuzzleCoords.real(c.relative(), cr);
            double distSq = player.position().distanceToSqr(Vec3.atCenterOf(real));
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestReal = real;
                bestIsChest = c.chest();
            }
        }
        secretReal = bestReal;
        secretIsChest = bestIsChest;
        List<BlockPos> spots = secretIsChest ? auraSpots(client, player, secretReal) : List.of();
        if (!spots.equals(standSpots)) {   // else the spot already found for them stands
            standSpots = spots;
            standIdx = 0;
            spotPending = false;
        }
        LOGGER.info("[AutoPuzzles] Blaze: secret {} at {} (nearest of {} known, {} blocks); {} standable block(s) within"
                        + " aura reach, walking to {} (visit tick {})",
                secretIsChest ? "chest" : "item", AutoPuzzleUtil.fmt(secretReal), candidates.size(),
                String.format(java.util.Locale.ROOT, "%.1f", Math.sqrt(bestDistSq)), standSpots.size(),
                AutoPuzzleUtil.fmt(standGoal()), ticks);
        return true;
    }

    /**
     * Moves {@link #standIdx} to the first spot a warp path really lands on, searched on the planner thread. From the
     * foot of Lower Blaze's shaft the first three have none, and each tried by a walk cost 16 ticks (his 2026-12-26 runs).
     */
    private static void findStandSpot(LocalPlayer player) {
        List<BlockPos> spots = standSpots;
        if (spots.isEmpty() || spots == askedSpots && player.blockPosition().equals(askedFrom)) {
            return;
        }
        askedSpots = spots;
        askedFrom = player.blockPosition();
        spotPending = true;
        if (!AutoPuzzleUtil.planFirstIfMapOn(spots, goal -> {
            if (standSpots == spots) {
                standIdx = spots.indexOf(goal);
                spotPending = false;
            }
        })) {
            spotPending = false;
        }
    }

    /** The block the walk is heading for: the best aura spot still in play, or the secret itself. */
    private static BlockPos standGoal() {
        return standIdx < standSpots.size() ? standSpots.get(standIdx) : secretReal;
    }

    /**
     * Standable blocks (solid, two clear above, inside the room) from which BOTH his standing and his sneaking eye
     * reach the chest's box within {@link #AURA_REACH_SQ} - the measured 4.5-block reach Secret Aura is capped at and
     * {@link #auraSecret} clicks with - and see it unobstructed, ordered by distance to the room's exit: the door he
     * will leave by, so the trip ends on the way out rather than on top of the chest.
     */
    private static List<BlockPos> auraSpots(Minecraft client, LocalPlayer player, BlockPos chest) {
        List<BlockPos> out = new ArrayList<>();
        if (client.level == null) {
            return out;
        }
        int idx = DungeonModel.currentRoomIndex();
        int[] bounds = idx < 0 ? null : DungeonModel.roomWorldBounds(idx);
        Vec3 exit = exitPoint(player);
        Vec3 chestCentre = Vec3.atCenterOf(chest);
        int r = (int) Math.ceil(Math.sqrt(AURA_REACH_SQ)) + 1;
        for (int x = chest.getX() - r; x <= chest.getX() + r; x++) {
            for (int z = chest.getZ() - r; z <= chest.getZ() + r; z++) {
                if (bounds != null && (x < bounds[0] || x > bounds[2] || z < bounds[1] || z > bounds[3])) {
                    continue;
                }
                for (int y = chest.getY() - r - 1; y <= chest.getY() + r - 1; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (pos.equals(chest) || AutoPuzzleUtil.isPassable(client.level.getBlockState(pos))
                            || !client.level.getBlockState(pos.above()).isAir()
                            || !client.level.getBlockState(pos.above(2)).isAir()
                            || !com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.isEtherwarpable(pos)) {
                        continue;
                    }
                    if (!reachesChest(client, player, pos, AutoPuzzleUtil.EYE_SNEAKING, chest, chestCentre)
                            || !reachesChest(client, player, pos, 1.62, chest, chestCentre)) {
                        continue;
                    }
                    out.add(pos);
                }
            }
        }
        out.sort(java.util.Comparator.comparingDouble((BlockPos b) -> Vec3.atCenterOf(b).distanceToSqr(exit))
                .thenComparingDouble(b -> b.distSqr(chest)));
        return out;
    }

    private static boolean reachesChest(Minecraft client, LocalPlayer player, BlockPos stand, double eyeHeight,
                                        BlockPos chest, Vec3 chestCentre) {
        Vec3 eye = new Vec3(stand.getX() + 0.5, stand.getY() + 1 + eyeHeight, stand.getZ() + 0.5);
        if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, chest) > AURA_REACH_SQ) {
            return false;
        }
        net.minecraft.world.phys.HitResult hit = client.level.clip(new net.minecraft.world.level.ClipContext(eye,
                chestCentre, net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                || (hit instanceof net.minecraft.world.phys.BlockHitResult b && b.getBlockPos().equals(chest));
    }

    /**
     * Where he leaves the room: the center of the room's door nearest where he came in (a puzzle room has one door),
     * or where he came in when the map knows no door, or where he stands.
     */
    private static Vec3 exitPoint(LocalPlayer player) {
        Vec3 from = entryPos != null ? entryPos : player.position();
        int idx = DungeonModel.currentRoomIndex();
        if (idx < 0) {
            return from;
        }
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.capture();
        int grid = com.killer560.hub.livemap.DungeonLayout.GRID;
        int gx = idx % grid;
        int gz = idx / grid;
        int[][] around = {{gx + 1, gz}, {gx - 1, gz}, {gx, gz + 1}, {gx, gz - 1}};
        Vec3 best = null;
        for (int[] c : around) {
            if (c[0] < 0 || c[0] >= grid || c[1] < 0 || c[1] >= grid) {
                continue;
            }
            int door = c[1] * grid + c[0];
            if (!layout.isDoor(door)) {
                continue;
            }
            Vec3 centre = com.killer560.hub.livemap.DungeonLayout.doorCentre(door);
            if (best == null || centre.distanceToSqr(from) < best.distanceToSqr(from)) {
                best = centre;
            }
        }
        return best != null ? best : from;
    }

    private static void addCandidates(List<SecretCandidate> out, List<RoomEntry.Pos> src, boolean chest) {
        if (src == null) {
            return;
        }
        for (RoomEntry.Pos p : src) {
            out.add(new SecretCandidate(p, chest));
        }
    }

    private static void walkToSecret(Minecraft client, LocalPlayer player) {
        if (secretReal == null) {
            LOGGER.info("[AutoPuzzles] Blaze: secret walk has no secret position - trip over");
            secretStage = SecretStage.DONE;
            return;
        }
        SECRET_CAM.keep(player);
        if (SECRET_WARP.isActive()) {
            SECRET_WARP.tick(client);
            if (SECRET_WARP.isActive()) {
                return;
            }
            LOGGER.info("[AutoPuzzles] Blaze: secret warp ended at {} (visit tick {})", fmt(player.position()), ticks);
            // Landed: the camera is handed back by tickSecret unless the chest click is next (see below).
        }
        BlockPos goal = standGoal();
        // Our own walk is over on its confirmed landing: no settle, and its sneak lets go by itself in time for the chest click.
        boolean busy = Activities.isRunning("mapwarps")
                && !(walkIssued && com.killer560.hub.livemap.autoclear.ClearExecutor.finishArrivalEarly(client));
        boolean inReach = secretIsChest && !busy && com.killer560.hub.util.BlockHits.boxDistanceSq(
                player.getEyePosition(), secretReal) <= AURA_REACH_SQ;
        if (AutoPuzzleUtil.at(player, goal) || inReach) {
            secretMapOffWarned = false;
            if (busy) {
                // On the block while the walk is still settling (an "off the plan" re-plan warped him off it again
                // after the chest was taken, 93-solve-blazemiss-higher): he is where he needs to be, so it is over.
                Activities.stop("mapwarps", "");
            }
            LOGGER.info("[AutoPuzzles] Blaze: at {} for the secret at {} (tick {})", fmt(player.position()),
                    AutoPuzzleUtil.fmt(secretReal), ticks);
            secretStage = secretIsChest ? SecretStage.AURA : SecretStage.DONE;
            if (secretIsChest) {
                // The body turns onto the chest now, under the camera, so the click goes next tick with no turn tick of
                // its own (main: the landing's 2-tick sneak wait, then a turn, then the click - 4 ticks after landing).
                BlockPos chest = AutoPuzzleUtil.nearestChest(client, player, AURA_REACH_SQ);
                aimAtChest(client, player, chest != null ? chest : secretReal);
            }
            return;
        }
        if (busy) {
            LOGGER.debug("[AutoPuzzles] Blaze: walking to {} for the secret", goal);
            return; // already walking there
        }
        if (System.currentTimeMillis() - secretLegStartMs > SECRET_WALK_TIMEOUT_MS) {
            LOGGER.warn("[AutoPuzzles] Blaze: walk to the secret at {} timed out after {} ms - giving up for this room"
                            + " (stand spot {} of {}, {} direct warp(s) tried, player at {})", secretReal,
                    SECRET_WALK_TIMEOUT_MS, standIdx, standSpots.size(), directTried.size(), fmt(player.position()));
            secretStage = SecretStage.DONE;
            return;
        }
        // The last leg is one etherwarp of the auto's own onto the best-exit spot it can see from here: the Interactive
        // Map's planner works on a coarse graph, and for a ledge block it often lands "near" it - up to five blocks
        // off, out of the chest's reach (93-solve-higherblaze, 2026-10-06: five plans in a row before one landed).
        if (AutoPuzzlesConfig.getInstance().isAutoPuzzlePathingEnabled()) {
            for (BlockPos spot : standSpots) {
                if (directTried.contains(spot) || AutoPuzzleUtil.etherwarpAim(client.level, player, spot) == null) {
                    continue;
                }
                directTried.add(spot);
                if (SECRET_WARP.start(client, spot, false, false, false)) {
                    if (secretWalkTick < 0) {
                        secretWalkTick = ticks;
                    }
                    LOGGER.info("[AutoPuzzles] Blaze: warping onto {} for the secret (tick {})", AutoPuzzleUtil.fmt(spot),
                            ticks);
                    return;
                }
                LOGGER.info("[AutoPuzzles] Blaze: secret warp onto {} refused to start - trying the next spot",
                        AutoPuzzleUtil.fmt(spot));
            }
        }
        if (!walkIssued) {
            if (spotPending) {
                return;   // the search begun on the last shot's cooldown is about to name the spot
            }
            goal = standGoal();
        }
        if (walkIssued && standIdx < standSpots.size()) {
            // The walk to that block is over and did not bring him within reach (no path, or the planner's "near"
            // landing beside it): the next best one, planned from where he is now.
            LOGGER.info("[AutoPuzzles] Blaze: {} {} - trying the next spot in aura reach",
                    com.killer560.hub.livemap.autoclear.ClearExecutor.lastPathFailed() ? "no path to" : "did not reach",
                    AutoPuzzleUtil.fmt(goal));
            standIdx++;
            goal = standGoal();
        }
        walkIssued = AutoPuzzleUtil.pathIfMapOn(goal, null, secretIsChest, secretIsChest && AutoPuzzleUtil.tripFollows());
        if (walkIssued && secretWalkTick < 0) {
            secretWalkTick = ticks;
            LOGGER.info("[AutoPuzzles] Blaze: walking to {} for the secret (tick {})", AutoPuzzleUtil.fmt(goal), ticks);
        }
        if (!walkIssued && !secretMapOffWarned) {
            LOGGER.info("[AutoPuzzles] Blaze: no warp line onto a spot in aura reach and pathing / the Interactive Map"
                    + " refused the walk to {} - waiting", AutoPuzzleUtil.fmt(goal));
            secretMapOffWarned = true;
            ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Secret needs "), ModChat.value("Interactive Map"),
                    ModChat.text(" on to walk to it."));
        }
    }

    static final AABB CHEST_BOX = new AABB(0.0625, 0, 0.0625, 0.9375, 0.875, 0.9375);

    /** The body onto the chest, or onto where it will stand while it has not appeared: its click then goes the tick it does. */
    private static void aimAtChest(Minecraft client, LocalPlayer player, BlockPos chest) {
        if (client.level.getBlockState(chest).getShape(client.level, chest).isEmpty()) {
            AutoPuzzleUtil.aimBodyAt(player, CHEST_BOX.move(chest), SECRET_CAM);
        } else {
            AutoPuzzleUtil.aimBodyAt(player, chest, SECRET_CAM);
        }
    }

    /** Whether the secret chest he left on ({@link #owed}) has answered its click, wherever he is by now. */
    private static boolean owedAnswered() {
        Minecraft client = Minecraft.getInstance();
        if (owed != null && client.level != null && (com.killer560.hub.util.ChestWindows.since(owedMark)
                || RewardChest.taken(client, owed))) {
            owed = null;
        }
        return owed == null;
    }

    private static void auraSecret(Minecraft client, LocalPlayer player, List<Entity> blazes) {
        if (secretClickPos != null) {
            // The click is done only once the server answers it (as Teleport Maze's chest); unanswered, it goes again.
            String how = com.killer560.hub.util.ChestWindows.since(secretClickMark) ? "its window came"
                    : com.killer560.hub.cheatutils.SecretAuraFeature.isDone(secretClickPos) ? "Secret Aura saw it taken"
                    : com.killer560.hub.util.ChestWindows.lidOpen(client.level, secretClickPos) ? "its lid opened" : null;
            if (how != null) {
                LOGGER.info("[AutoPuzzles] Blaze: secret chest click confirmed - {}", how);
                secretClickPos = null;
                secretStage = SecretStage.DONE;
                return;
            }
            if (com.killer560.hub.util.ServerLag.serverMsSince(secretClickMs, secretClickLag) < CHEST_RECLICK_MS) {
                return;
            }
            LOGGER.info("[AutoPuzzles] Blaze: no answer to the secret chest click in {} ms - clicking again", CHEST_RECLICK_MS);
            secretClickPos = null;
        }
        if (secretAuraAttempts >= MAX_AURA_ATTEMPTS) {
            LOGGER.info("[AutoPuzzles] Blaze: secret at {} - used all {} attempt(s), trip over (visit tick {})",
                    AutoPuzzleUtil.fmt(secretReal), MAX_AURA_ATTEMPTS, ticks);
            secretStage = SecretStage.DONE;
            return;
        }
        long now = System.currentTimeMillis();
        if (auraWaitStartMs == 0L) {
            auraWaitStartMs = now;
            auraWaitLag = com.killer560.hub.util.ServerLag.mark();
        }
        boolean alive = !blazes.isEmpty();
        if (alive && waitingForUpdate && !VOLLEY.resolved(client, currentTarget, false)) {
            held("secretvolley", "at the chest - the final volley's result is not in yet ("
                    + blazes.size() + " blaze(s) listed)");
            return; // the final volley's result is not in yet: a chest may only open once the room is done
        }
        BlockPos target = AutoPuzzleUtil.nearestChest(client, player, AURA_REACH_SQ);
        if (target == null) {
            target = secretReal;
        }
        net.minecraft.world.level.block.state.BlockState state = client.level.getBlockState(target);
        boolean chestThere = state.is(net.minecraft.world.level.block.Blocks.CHEST)
                || state.is(net.minecraft.world.level.block.Blocks.TRAPPED_CHEST);
        if (!chestThere) {
            if (alive) {
                // Missed, and no chest until the room is done: shoot again, and come back for it at the end.
                LOGGER.info("[AutoPuzzles] Blaze: no chest at {} yet and a blaze is still alive - shooting again, the "
                        + "secret is fetched once the room is done", AutoPuzzleUtil.fmt(target));
                secretStage = SecretStage.NONE;
                return;
            }
            if (com.killer560.hub.util.ServerLag.serverMsSince(auraWaitStartMs, auraWaitLag) > CHEST_WAIT_MS) {
                LOGGER.warn("[AutoPuzzles] Blaze: no chest appeared at {} in {} ms - giving up for this room",
                        AutoPuzzleUtil.fmt(target), CHEST_WAIT_MS);
                secretStage = SecretStage.DONE;
            } else {
                held("secretnochest", "at the chest spot - no chest at " + AutoPuzzleUtil.fmt(target) + " yet ("
                        + state.getBlock() + "), waiting up to " + CHEST_WAIT_MS + " ms");
                aimAtChest(client, player, target);
            }
            return; // arrived early: wait for it
        }
        if (AutoReposition.mustStandFor(player)) {
            // The etherwarp landing's sneak lets go a tick or two after the walk ends; a sneaking click on a chest
            // with an item in hand does not open it, so wait rather than burn an attempt.
            if (com.killer560.hub.util.ServerLag.serverMsSince(auraWaitStartMs, auraWaitLag) > CHEST_WAIT_MS) {
                secretAuraAttempts++;
                LOGGER.info("[AutoPuzzles] Blaze: still sneaking at the chest after {} ms - attempt {}/{} burned",
                        CHEST_WAIT_MS, secretAuraAttempts, MAX_AURA_ATTEMPTS);
            } else {
                held("secretsneak", "at the chest - waiting for the landing's sneak to let go");
            }
            return;
        }
        // To the box, like the picker above - measuring the gate one way and the choice another is how a
        // module ends up clicking at something it cannot reach.
        double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), target);
        if (distSq > AURA_REACH_SQ) {
            secretAuraAttempts++;
            LOGGER.info("[AutoPuzzles] Blaze: chest at {} out of reach ({} > {}) from {} - attempt {}/{} burned",
                    AutoPuzzleUtil.fmt(target), String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)),
                    String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(AURA_REACH_SQ)), fmt(player.position()),
                    secretAuraAttempts, MAX_AURA_ATTEMPTS);
            return;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, target)) {
            held("secretgate", "the action gate held the chest click at " + AutoPuzzleUtil.fmt(target));
            return; // gate held this tick back (or the body was turned to it) - not burned, retried next tick
        }
        secretAuraAttempts++;
        int windowMark = com.killer560.hub.util.ChestWindows.count();
        // With a trip to follow the click ends the room: its lid is watched for on the way (as RewardChest's), not waited for here.
        boolean quick = roomDone && !secretCareful && AutoPuzzleUtil.tripFollows() && AutoPuzzleUtil.handForLastClick(client, player);
        if (!AutoPuzzleUtil.interactBlock(client, target)) {
            LOGGER.warn("[AutoPuzzles] Blaze: no clickable shape at {} (attempt {}/{})", target, secretAuraAttempts, MAX_AURA_ATTEMPTS);
            return;
        }
        secretAuraTick = ticks;
        secretWindowMark = windowMark;
        secretWindowSeq = com.killer560.hub.util.RightClick.lastUseOnSequence();
        secretWindowMs = System.currentTimeMillis();
        LOGGER.info("[AutoPuzzles] Blaze: aura'd the secret at {} from {} (tick {}), {} from his eye, attempt {}/{},"
                        + " holding {}", AutoPuzzleUtil.fmt(target),
                fmt(player.position()), ticks, String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)),
                secretAuraAttempts, MAX_AURA_ATTEMPTS, player.getMainHandItem().getHoverName().getString());
        if (quick) {
            owed = target;
            owedMark = windowMark;
            secretStage = SecretStage.DONE;
            return;
        }
        secretClickPos = target;
        secretClickMark = windowMark;
        secretClickMs = System.currentTimeMillis();
        secretClickLag = com.killer560.hub.util.ServerLag.mark();
    }

    /** The secret chest clicked and not yet answered (window, lid or Secret Aura), and when; null once answered. */
    private static BlockPos secretClickPos;
    private static int secretClickMark;
    private static long secretClickMs;
    private static long secretClickLag;
    private static final long CHEST_RECLICK_MS = 600L;
    /** The secret chest whose click ended the room, until it answers; kept when he leaves. {@code ChestWindows.count} before that click. */
    private static BlockPos owed;
    private static int owedMark;
    /** {@link #owed} never answered: this time the click is waited for. */
    private static boolean secretCareful;
    /** The block the walk to the secret was last searched ahead from. */
    private static BlockPos plannedFrom;

    /** {@code ChestWindows.count} before the secret chest click, -1 once its window is closed or 2 s went by. */
    private static int secretWindowMark = -1;
    private static long secretWindowMs;
    private static int secretWindowSeq = -1;

    /**
     * Closes the chest window the secret click opened, once (blazechest-1202): left open (Auto Close Chest off) it releases
     * the sneak and every etherwarp after it waits on a sneak the server never hears. Only a window that ARRIVED after
     * the click is ours; a chest window he opens himself later is never closed (the mark is spent after one close).
     */
    private static void closeSecretWindow(Minecraft client) {
        if (secretWindowMark < 0) {
            return;
        }
        if (System.currentTimeMillis() - secretWindowMs > 2_000L) {
            secretWindowMark = -1;
        } else if (com.killer560.hub.util.RightClick.lastUseOnSequence() != secretWindowSeq) {
            secretWindowMark = -1; // a block click of his went out after ours: the window on screen may be his, never closed
        } else if (com.killer560.hub.util.ChestWindows.since(secretWindowMark)) {
            int arrived = com.killer560.hub.util.ChestWindows.count() - secretWindowMark;
            if (arrived > 1) {
                secretWindowMark = -1; // two windows since our click: his is one of them, and one is what stays on screen
            } else if (com.killer560.hub.util.ChestWindows.acked(secretWindowSeq)) {
                // Ours only if it came ahead of the ack of our click (the server sends the window first, the ack at its tick's end)
                if (com.killer560.hub.util.ChestWindows.openedBeforeAck(secretWindowSeq)
                        && com.killer560.hub.util.ChestWindows.closeOwn(client)) {
                    secretWindowMark = -1;
                } else if (!com.killer560.hub.util.ChestWindows.openedBeforeAck(secretWindowSeq)) {
                    secretWindowMark = -1; // a window of his that came after our click was answered
                }
            }
        }
    }

    /** testkit (a Grim session, no room): the secret click on {@code pos} as {@link #auraSecret} sends it, arming the close. */
    static boolean secretClickForTest(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        int mark = com.killer560.hub.util.ChestWindows.count();
        if (!AutoPuzzleUtil.gateWorldClick(client, pos) || !AutoPuzzleUtil.interactBlock(client, pos)) {
            return false;
        }
        secretAuraTick = ticks;
        secretWindowMark = mark;
        secretWindowSeq = com.killer560.hub.util.RightClick.lastUseOnSequence();
        secretWindowMs = System.currentTimeMillis();
        return true;
    }

    /** testkit: one tick of the window close, at START where the autos run. */
    static void closeTickForTest() {
        closeSecretWindow(Minecraft.getInstance());
    }

    private static void reset(Minecraft client) {
        endWalk("reset");
        walkFor = null;
        walkKey = Long.MIN_VALUE;
        REPOSITION.cancel(client);
        AutoReposition.releaseSneak(client);
        CAMERA.release(client.player);
        lastShotTick = Long.MIN_VALUE / 2;
        waitingForUpdate = false;
        movedAhead = false;
        roomDone = false;
        endedSent = false;
        currentTarget = null;
        pierced = null;
        pierceShot = false;
        pierceTo = null;
        BlazePierce.reset();
        currentSpot = 0;
        lastBlazeCount = 0;
        shotsHere = 0;
        shotsFrom = null;
        badSpots.clear();
        leftFor = null;
        movedForShot = null;
        movedForBlaze = null;
        searchSpots = null;
        farSpots.clear();
        farIdx = 0;
        hopIdx = 0;
        pathTried.clear();
        searchFor = null;
        searchIndex = 0;
        sureDone = null;
        movedBareFor = null;
        sureTicks = 0;
        sureMoves = 0;
        unsureShots = 0;
        emptyTicks = 0;
        lastSaid = null;
        loggedTarget = null;
        loggedNoShot = null;
        loggedNotShortbow = false;
        secretStage = SecretStage.NONE;
        secretReal = null;
        secretIsChest = false;
        secretAuraAttempts = 0;
        secretClickPos = null;
        secretCareful = false;
        plannedFrom = null;
        secretLegStartMs = 0L;
        noSecretWarned = false;
        secretMapOffWarned = false;
        earlyPending = false;
        ticks = 0;
        finalReleaseTick = -1;
        secretWalkTick = -1;
        secretAuraTick = -1;
        resumeTick = -1;
        resumePending = false;
        standSpots = List.of();
        standIdx = 0;
        walkIssued = false;
        askedSpots = null;
        spotPending = false;
        auraWaitStartMs = 0L;
        SECRET_WARP.cancel(client);
        SECRET_CAM.release(client.player);
        directTried.clear();
        finalShotFrom = null;
        returnTo = null;
        returnStartMs = 0L;
        HELD_AT.clear();
    }
}
