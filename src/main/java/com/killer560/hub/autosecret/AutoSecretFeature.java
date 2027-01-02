package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.AutoClearFeature;
import com.killer560.hub.autoclear.KeyRooms;
import com.killer560.hub.autopuzzles.AutoPuzzlesFeature;
import com.killer560.hub.autopuzzles.AutoWater;
import com.killer560.hub.autoroutes.AutoRoutesConfig;
import com.killer560.hub.autoroutes.AutoRoutesFeature;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteExecutor;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeoninfo.DungeonInfoFeature;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.HeldMap;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.livemap.MapInference;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.DungeonMapPathfinder;
import com.killer560.hub.livemap.autoclear.LevelEtherGrid;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModSounds;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Auto Secret - CHEAT BUILD ONLY (killer560, 2026-10-06). Secrets the whole floor with his own recorded Auto Routes:
 * picks the reachable room with the most unfound secrets, warps to its route's START node the way the Interactive
 * Map's "Go + Secret" does ({@link AutoRoutesFeature#warpToStartNode}), lets the route play, and moves on.
 *
 * <p>It owns no movement of its own. Every warp is the Interactive Map's planner and executor ({@code ClearExecutor},
 * with its "land near the centre without extra warps" tile rule via {@link AutoClearUtils#pathToRoom}); every route
 * is {@link RouteExecutor}; Ice Fill is Auto Ice Fill. So the safety rules (real key presses, running yaw, BodyAim,
 * packet order) are theirs and unchanged - this class only decides where to go next.
 *
 * <p>Order of a run, re-decided after every step from a fresh {@link DungeonLayout} (so a door a teammate opened is
 * seen at once):
 * <ol>
 * <li>Ice Fill, early, when the floor has it and Auto Ice Fill is on.</li>
 * <li>Insta clears: an uncleared room the {@link InstaClearTracker} has a KNOWN-good entry for is warped into through
 * that entry - never a guessed one.</li>
 * <li>Secrets: the reachable room (no closed wither/blood door on the way - only teammates open doors) with the most
 * unfound secrets, ignoring traps and every puzzle. A room with no recorded route is skipped with a chat line, once
 * a run.</li>
 * <li>Endgame: unfinished puzzles nobody else is standing in; then an uncleared room (handed to Auto Clear when
 * "Auto Clear Rooms" is on and Auto Clear is in the build); then it hands control back.</li>
 * </ol>
 * Stops on any movement key he presses, the boss, the run ending, or every secret found. A server correction does
 * NOT stop it (killer560, 2026-10-06, mod-wide: "Nothing in this mod should stop from server corrections ever - just
 * have it send a chat message and make noises"): it says what happened and where, sounds the alarm and re-plans
 * from where the server put him.
 */
public final class AutoSecretFeature {
    /** Secret Then Clear still has a secret to get, so no clear may start but an insta clear (stcback-1202). */
    public static boolean stcSecretsLeft() {
        return Autopilot.stcSecretsLeft();
    }


    static final String CHAT = "Auto Secret";
    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");

    enum Phase { IDLE, DECIDE, TRAVEL, AWAIT_ROUTE, ROUTE, ICE_FILL, PUZZLE_WAIT, CHEST, SETTLE, AUTO_CLEAR, WAITING, DOOR,
        KEY_WAIT, QUIZ, FETCH_WAIT }

    /** What a TRAVEL is for, so its arrival knows what comes next. */
    enum Trip { START_NODE, WALK_NODE, ICE_FILL, INSTA_FROM, INSTA_INTO, PUZZLE, CLEAR, FINAL, DOOR, EXPLORE, KEY, TO_KEY, QUIZ, RECOVER, FETCH, CHEST }

    /** Ticks to wait for a route to arm once he has landed on its start node. */
    private static final int ARM_TIMEOUT_TICKS = 40;
    /** Ticks standing still outside every node of the route before its start is given up on (acloss-1203). */
    private static final int ARM_STILL_TICKS = 6;
    /** A trip that has not finished in this long is given up on. */
    private static final int TRAVEL_TIMEOUT_TICKS = 30 * 20;
    private static final int ICE_FILL_TIMEOUT_TICKS = 60 * 20;
    /** Position packets this soon after anything of ours moved him are that thing's own landings. */
    private static final int CORRECTION_GRACE_TICKS = 20;
    private static final int MAX_TRIP_FAILURES = 2;
    private static final int SETTLE_TICKS = 10;

    private static Phase phase = Phase.IDLE;
    private static Trip trip;
    private static String target;
    private static int targetRoomId = -1;
    private static int phaseTicks;
    private static boolean busySeen;
    private static int failSeqAtStart;
    private static int arrivalSeqAtStart;
    private static int routeActions;
    private static int routeIdleTicks;
    private static BlockPos instaLanding;
    /** The closed wither door it is opening (a map cell), where it stands for it, and its lock block. */
    private static int doorCell = -1;
    /** The door it is at is the blood door (Dungeon Autopilot, or Auto Secret's Blood First). */
    private static boolean doorBlood;
    /** The dropped key it is going to pick up, where it stands for it, and its distance from him last tick. */
    private static com.killer560.hub.doorkeys.DungeonKeys.Dropped keyTarget;
    /** The key the last {@link Trip#TO_KEY} went toward, by entity id, and how many such trips it had before that one. */
    private static int farKey;
    private static int farTrips;
    /** More trips than any way across a floor takes: a room that puts him on a fixed spot could be picked again for ever. */
    private static final int MAX_FAR_TRIPS = 12;
    private static BlockPos keyGoal;
    private static double keyLastDist = -1;
    private static int keyWitherBefore;
    private static int keyBloodBefore;
    /** Ticks to stand by a key for it to be picked up before calling the try failed. */
    private static final int KEY_WAIT_TICKS = 40;
    /** Within this many blocks a key vanishing from the client means it was taken (by him or a teammate). */
    private static final double KEY_GONE_NEAR = 12.0;
    private static BlockPos doorGoal;
    private static BlockPos doorLock;
    private static int doorClicks;
    /** The team's key count for this door's kind at our last click (a key picked up after a used-up round earns a new one). */
    private static int doorClickKeys = Integer.MIN_VALUE;
    private static int doorLastClickTick;
    private static String lastDoorSaid;
    private static boolean noKeySaid;
    /** The wait for the mobs behind the door was logged (KeyRooms.unmadeBehind). */
    private static boolean unmadeSaid;
    /** The phase tick the door's blocks turned to barriers after our click (Hypixel took it), or -1. */
    private static int doorOpeningTick = -1;
    /** Secret rooms behind a closed door, from the last decision (waited on only when nothing else is left). */
    private static String blockedSecrets;
    private static String instaFrom;
    private static int runId;
    /** The room he was last in by the map, for a decision made from a doorway (which reads as no room). */
    private static String lastRoomName;
    /** This run is Dungeon Autopilot's: {@link Autopilot} decides, this class carries it out. */
    private static boolean pilot;
    private static Object level;
    private static String status = "Off";

    /** Rooms whose route ran (or could not) this run - never targeted again. */
    private static final Set<String> secreted = new HashSet<>();
    private static final Set<String> noRouteSaid = new HashSet<>();
    private static final Set<String> instaTried = new HashSet<>();
    /** Key rooms (and their door) the "insta clear skipped" line was logged for this run. */
    private static final Set<String> instaKeySaid = new HashSet<>();
    private static final Set<String> puzzlesDone = new HashSet<>();
    private static final Set<String> clearsDone = new HashSet<>();
    private static final Map<String, Integer> tripFailures = new HashMap<>();
    /** Door cells whose own stand was refused as a pocket nothing warps out of: their next trip lands beside it. */
    private static final Set<Integer> doorSealed = new HashSet<>();
    /** Times this run's finish took given-up wither doors back because rooms were still behind them. */
    private static int doorRevives;
    /** Main tile of the room being explored ({@link #exploredRead}), or -1. */
    private static int exploredTile = -1;
    private static final int MAX_DOOR_REVIVES = 2;
    private static boolean iceFillTried;
    /** Ice Fill stopped between sections for a Quiz that showed on the map (autopilot-quiz-after-icefill-section-1126). */
    private static boolean iceFillYielded;
    private static String lastWaiting;
    /** The room in front of the blood door while it is held back for last (decideSecrets), else null. */
    private static RoomStatus.Room heldPreBlood;
    /** The held room last logged, so the hold is said once. */
    private static String preBloodSaid;

    private static int seenPositionPackets;
    private static int seenCorrections;
    private static int quietTicks;

    // ---- the hand-over from a route to the next trip (killer560, 2026-10-15) ----
    /** At most this many ticks a decision waits for its trips to be searched before it estimates them instead. */
    private static final int TOUR_WAIT_TICKS = 10;
    /** {@link RouteExecutor#completions()} when the trip to the target's start node began. */
    private static int routeCompletionsSeen;
    /** {@link RouteExecutor#starts()} when the trip began: a start since then with nothing running ended on its own tick. */
    private static int routeStartsSeen;
    /** Ticks a path-less route has stood waiting for a walk to its next node, with him still. */
    private static int walkWaitTicks;
    /** The room whose last secrets the next trip's first warp is held for, and the ticks held so far. */
    private static String leaveWaitRoom;
    private static int leaveWaitTicks;
    /** A clear handed to Auto Clear during that wait, started the tick the wait lets go ({@link #handToAutoClear}). */
    private static String clearAfterWait;
    private static int tourWaitTicks;

    /** Movement keys held when it started stay ignored until released: only a fresh press is him taking over. */
    private static final boolean[] latchedKeys = new boolean[5];
    private static final boolean[] keyWasDown = new boolean[5];

    private AutoSecretFeature() {
    }

    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoSecretFeature.tick", client -> {
            tick(client);
            if (pilot && phase != Phase.IDLE) {
                Autopilot.playAhead();
            }
        }));
        // Escape, the chat key and the Emergency Cancel Key stop it too (killer560, 2026-11-01: movement macros stop on
        // "any movement key or escape or chat or the emergency cancel key"); its own movement-key watch stays below.
        com.killer560.hub.macrostop.MacroStop.register("Auto Secret", com.killer560.hub.macrostop.MacroStop.Kind.MOVEMENT, AutoSecretFeature::isRunning,
                why -> stop("you pressed " + why, true));
        // START, after Auto Routes' tick and before the Interactive Map runner's (registration order): a route that ends
        // this tick hands over to the next trip this same tick, and a held first warp is let go the tick it may go.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoSecretFeature.tickStart",
                AutoSecretFeature::tickStart));
        com.killer560.hub.autopuzzles.AutoPuzzleActivity.onEnded(AutoSecretFeature::onPuzzleEnded);
        com.killer560.hub.util.AfterStartup.run(FinishPlan::warmUpAsync);
        com.killer560.hub.autopuzzles.AutoPuzzleActivity.onLastClick(AutoSecretFeature::sneakForNextTrip);
        com.killer560.hub.autopuzzles.AutoPuzzleActivity.onLastStep(AutoSecretFeature::planFromLastStep);
        WitherDoorOpener.register();
        AutoStatusHud.register();
    }

    /** A sale's command waits for him to stand. A door click does not: Hypixel opens a door for a crouched click. */
    public static boolean standDue() {
        return SellWhenFull.holding();
    }

    public static boolean isRunning() {
        return phase != Phase.IDLE;
    }

    /** Running as Dungeon Autopilot (rather than Auto Secret on its own). */
    public static boolean isAutopilot() {
        return phase != Phase.IDLE && pilot;
    }

    /** Dungeon Autopilot: secrets, clears and puzzles under one planner ({@link Autopilot}). @return true when it started */
    public static boolean startAutopilot() {
        return start(true);
    }

    /** The autopilot's HUD lines: {mode + action, score + why}. */
    public static String[] autopilotHud() {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        String mode = cfg.getRunMode() == AutoSecretConfig.RunMode.PARTY ? "Party" : "Solo";
        if (cfg.isBloodRushOn()) {
            mode += ", Blood Rush";
        }
        String why = phase == Phase.DOOR || phase == Phase.WAITING || phase == Phase.AUTO_CLEAR ? status : Autopilot.hudWhy();
        return new String[]{"[" + mode + "] " + Autopilot.hudAction(), Autopilot.hudScore() + (why.isEmpty() ? "" : " | " + why)};
    }

    /** For the testkit: rooms to treat as having a teammate in them. */
    public static void testSetTeammateRooms(java.util.Collection<String> names) {
        Autopilot.testSetTeammateRooms(names);
    }

    static void sayAutopilot(String text) {
        say(ModChat.dim(text));
    }

    private static String chatName() {
        return pilot ? "Autopilot" : CHAT;
    }

    // ---- read by the shared Status HUD (AutoStatusHud) on the client tick, never per frame ----

    static Phase hudPhase() {
        return phase;
    }

    static Trip hudTrip() {
        return trip;
    }

    /** The room (or key, door) the current step is for; null between steps. */
    static String hudTarget() {
        return target;
    }

    /** The room a finished route is still waiting on for its last secrets, or null. */
    static String hudLeaveWait() {
        return leaveWaitRoom;
    }

    /** Trips to the current target that already failed (above 0: this trip is a retry). */
    static int hudTripFailures() {
        Integer n = target == null ? null : tripFailures.get(target);
        return n == null ? 0 : n;
    }

    /** The door the current step is for is the blood door (else a wither door). */
    static boolean hudDoorBlood() {
        return doorBlood;
    }

    static boolean hudPilot() {
        return pilot;
    }

    /** {found, total} of {@code room}'s secrets as Auto Secret counts them, or null when it has none. */
    static int[] hudRoomCount(String room) {
        return room == null ? null : roomCount(room);
    }

    /** One line for the tab: what it is doing now. */
    public static String statusText() {
        return status;
    }

    /** The phase's name, for the testkit. */
    public static String phaseName() {
        return phase.name();
    }

    public static void toggle() {
        if (isRunning()) {
            stop("you switched it off", true);
        } else {
            start();
        }
    }

    /** @return true when it started */
    public static boolean start() {
        return start(false);
    }

    private static boolean start(boolean withPilot) {
        Minecraft client = Minecraft.getInstance();
        if (phase != Phase.IDLE) {
            return false;
        }
        pilot = withPilot;
        if (com.killer560.hub.macrostop.MacroStop.movementHeld()) {
            say(ModChat.bad("Waits while Map Cycler is working."));
            return false;
        }
        if (!AutoSecretConfig.allowed()) {
            say(ModChat.bad("Cheat build and Skyblock only."));
            return false;
        }
        if (client.player == null || !DungeonState.isInDungeon()) {
            say(ModChat.bad("Not in a dungeon."));
            return false;
        }
        if (DungeonModel.isInBoss()) {
            say(ModChat.bad("Not in the boss."));
            return false;
        }
        if (!withPilot && !AutoRoutesConfig.getInstance().isEnabled()) {
            say(ModChat.bad("Turn Auto Routes on first - Auto Secret plays your routes."));
            return false;
        }
        if (ArmedStart.defer(withPilot ? "Dungeon Autopilot" : CHAT, () -> start(withPilot))) {
            return false;   // the green room: armed (or disarmed), started by the run's own start
        }
        runId++;
        lastRoomName = null;
        secreted.clear();
        revisited.clear();
        sweptAgain.clear();
        fetchTried.clear();
        fetchShort.clear();
        SecretFetch.reset();
        fetchGo = null;
        fetchSecret = null;
        waitTaking = false;
        missingItem.clear();
        planSaid.clear();
        skippedSecrets.clear();
        pendingSecret = null;
        puzzleHoldSaid = null;
        puzzleHoldRoom = null;
        puzzleHoldsSaid.clear();
        noRouteSaid.clear();
        noBoomSaid.clear();
        BoomPlan.clear();
        instaTried.clear();
        instaKeySaid.clear();
        keysSeenAtDoor.clear();
        puzzlesDone.clear();
        BlessingChests.reset();
        backTo = null;
        clearsDone.clear();
        reopenedForKey.clear();
        clearsGivenUp.clear();
        clearsToReopen.clear();
        clearsStuck.clear();
        stuckWaitEnd = -1;
        tripFailures.clear();
        shutTargets.clear();
        shutTimes.clear();
        LevelEtherGrid.forgetShut();
        doorSealed.clear();
        PocketBreakOut.reset();
        shutWalked.clear();
        leavingShut = false;
        stuckSaid = false;
        shutInOver();
        doorRevives = 0;
        noWayOver();
        lastArrival = null;
        AutoClearFeature.clearStands();
        iceFillTried = false;
        iceFillYielded = false;
        QuizPlan.reset();
        wayNotes.clear();
        keyRoomSent = null;
        keyRoomTries.clear();
        tttGapRoom = null;
        tttGapDoor = -1;
        clearAhead = null;
        tttGapWeighed = -1L;
        PuzzleWaits.reset();
        quizIdleTicks = 0;
        quizSpotHops = 0;
        java.util.Arrays.fill(QUIZ_IDLE_BY_QUESTION, 0);
        lastWaiting = null;
        leaveWaitRoom = null;
        clearAfterWait = null;
        tourWaitTicks = 0;
        ClearExecutor.setHold(false);
        RoomTour.reset();
        resetDoor();
        lastDoorSaid = null;
        witherKeyGone = null;
        keyGoneSaid = false;
        keyStandsFailed.clear();
        keyWalked.clear();
        blockedSecrets = null;
        level = client.level;
        seenPositionPackets = ClearExecutor.positionPackets();
        seenCorrections = ClearExecutor.serverCorrections();
        quietTicks = 0;
        latchHeldKeys(client);
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        heldPreBlood = null;
        preBloodSaid = null;
        AutopilotScore.setSweep(false);   // or a plain run keeps a pilot run's and skips no secret
        AutopilotScore.setUndone(0);
        if (withPilot) {
            Autopilot.reset();   // its key memory (keys given up on) is the Blood Rush backstop's too
        }
        setPhase(Phase.DECIDE);
        status = "Starting";
        LOGGER.info("[AutoSecret] started (floor {}){}", DungeonState.getFloor(), withPilot ? " as Dungeon Autopilot: "
                + cfg.getRunMode() + (cfg.isBloodRushOn() ? ", Blood Rush" : "") + (cfg.isDoPuzzles() ? ", puzzles" : "") : "");
        say(ModChat.good("Started"), ModChat.dim((withPilot ? " (" + cfg.getRunMode().label()
                + (cfg.isBloodRushOn() ? ", Blood Rush" : "") + ")" : "") + " - press a movement key to take over"));
        return true;
    }

    /**
     * Hide When Low: lets go of the step at a safe point - never with a warp of the map's in flight, a route running, or a
     * puzzle, Quiz or door step mid-way - and leaves the run in DECIDE, held while it hides, so it decides again from the
     * safe room. @return true when it let go (or nothing of it runs)
     */
    static boolean yieldForHide() {
        if (phase == Phase.IDLE) {
            return true;
        }
        if (SellWhenFull.holding()) {
            SellWhenFull.cancel("low health");   // its menu is closed first
            return false;
        }
        if (ClearExecutor.warpInFlight() || Activities.isRunning("autoroutes") || phase == Phase.ROUTE || phase == Phase.ICE_FILL
                || phase == Phase.PUZZLE_WAIT || phase == Phase.QUIZ || phase == Phase.DOOR
                || Activities.isRunning("autopuzzles")) {
            return false;
        }
        if (phase == Phase.TRAVEL) {
            if (Activities.isRunning("mapwarps")) {
                Activities.stop("mapwarps", "");
            }
            ClearExecutor.setExternalOwner(false);
        }
        if (phase == Phase.AUTO_CLEAR && Activities.isRunning("autoclear")) {
            Activities.stop("autoclear", "");
        }
        if (leaveWaitRoom != null) {
            leaveWaitRoom = null;
            ClearExecutor.setHold(false);
        }
        keyTarget = null;
        if (pilot) {
            Autopilot.dropCurrent("Hide When Low: low health");
        }
        LOGGER.info("[AutoSecret] let go of {} {} for Hide When Low", phase, target);
        setPhase(Phase.DECIDE);
        status = "Hiding: low health";
        return true;
    }

    /** Why it last stopped (Dungeon Autopilot's "off:" line names it). */
    private static String lastStopReason = "";

    public static String lastStopReason() {
        return lastStopReason;
    }

    /** Stops it, saying why. {@code cancelOurs}: also stop the warp / route / clear it started. */
    public static void stop(String reason, boolean cancelOurs) {
        if (phase == Phase.IDLE) {
            return;
        }
        Phase was = phase;
        phase = Phase.IDLE;
        HideWhenLow.cancelHome(Minecraft.getInstance(), reason);
        BlessingChests.cancel();
        AutoClearFeature.princeLast(false);
        com.killer560.hub.autoroutes.RunPlan.clear(com.killer560.hub.autoroutes.RunPlan.Source.AUTO_SECRET);
        com.killer560.hub.autoroutes.RunPlan.clear(com.killer560.hub.autoroutes.RunPlan.Source.AUTOPILOT);
        keyTarget = null;
        clearAfterWait = null;
        if (leaveWaitRoom != null) {
            leaveWaitRoom = null;
            ClearExecutor.setHold(false);
        }
        WitherDoorOpener.cancel();
        SellWhenFull.cancel(reason);
        AutoPuzzlesFeature.holdIceFillAfterSection(false);   // a stop asked for the Quiz trip ends with this run
        if (pilot) {
            Autopilot.onStopped();
            Autopilot.setHud("Stopped", reason);
        }
        AutoStatusHud.stopped(reason);
        runId++;
        cancelStep(was, cancelOurs, "Auto Secret stopped");
        lastStopReason = reason;
        status = "Stopped: " + reason;
        LOGGER.info("[AutoSecret] stopped: {}", reason);
        if (quietStop || reason.startsWith("nothing left to do")) {
            // The run finished on its own: log only (killer560, 2026-10-17: "remove the stopped: nothing left to do line").
            ModChat.log(chatName(), ModChat.bad("Stopped"), ModChat.dim(" - " + reason));
        } else {
            ModChat.send(chatName(), ModChat.bad("Stopped"), ModChat.dim(" - " + reason));
        }
    }

    /** The trip, route or clear of phase {@code was}: stopped when {@code cancelOurs}, and the map's runner handed back. */
    private static void cancelStep(Phase was, boolean cancelOurs, String why) {
        if (cancelOurs) {
            if (was == Phase.TRAVEL && Activities.isRunning("mapwarps")) {
                Activities.stop("mapwarps", "");
            }
            if (Activities.isRunning("autoroutes") && (was == Phase.ROUTE || was == Phase.AWAIT_ROUTE)) {
                Activities.stop("autoroutes", why);
            }
            if (was == Phase.AUTO_CLEAR && Activities.isRunning("autoclear")) {
                Activities.stop("autoclear", "");
            }
        }
        if (was == Phase.TRAVEL) {
            ClearExecutor.setExternalOwner(false);
        }
    }

    /** The puzzle left on its auto's SENT last step (Creeper Beams' last hit), until that step is answered or not. */
    private static String leftOnSentStep;
    /** Gone back to for an unanswered last step: the map or the solved line calling it done does not take him away. */
    private static String backTo;

    /**
     * {@link com.killer560.hub.autopuzzles.AutoPuzzleActivity#ended}'s listener, in the tick the auto ended (its START, before
     * this tick's input): the puzzle is left and the next trip decided now, so its sneak goes in this tick's input and its
     * first warp the next tick (beams-exit-1129: the decision waited for the END and then for him to land).
     */
    private static void onPuzzleEnded() {
        Minecraft client = Minecraft.getInstance();
        boolean quizSent = com.killer560.hub.puzzlesolvers.QuizState.answerPending();
        if (phase != Phase.PUZZLE_WAIT && phase != Phase.ICE_FILL && !(phase == Phase.QUIZ && quizSent) || client.player == null
                || stopChecks(client) || playerTookOver(client) || holdForMimic()) {
            return;
        }
        if (quizSent) {
            leftOnSentStep = "Quiz";
        }
        if (phase == Phase.QUIZ) {
            tickQuiz();
        } else if (!iceFillYieldsToQuiz(true)) {
            if (phase == Phase.ICE_FILL) {
                tickIceFill();
            } else {
                tickPuzzleWait();
            }
        }
        if (phase == Phase.DECIDE) {
            sameTickDecides++;
            decide(client);
        }
    }

    /**
     * The sent last step that the puzzle was left on got no answer (Creeper Beams' last hit missed): whatever was started
     * after it is stopped and the puzzle is gone back to, where its auto plays it again as before.
     */
    private static void goBackIfStepMissed() {
        String room = leftOnSentStep;
        if (room == null) {
            return;
        }
        if (!com.killer560.hub.autopuzzles.AutoPuzzleActivity.takeRevoked(room)) {
            if (!com.killer560.hub.autopuzzles.AutoPuzzleActivity.endPending()) {
                leftOnSentStep = null;   // answered
            }
            return;
        }
        leftOnSentStep = null;
        LOGGER.info("[AutoSecret] puzzle {}: its last step got no answer - going back to it (phase {})", room, phase);
        cancelStep(phase, true, "Auto Secret: back to " + room);
        forgetCutStep();
        RoomStatus.Room r = roomNamed(room);
        puzzlesDone.remove(room);
        if (r == null || "Quiz".equals(room) && (r.failed() || QuizPlan.wanted())) {
            setPhase(Phase.DECIDE);
            return;
        }
        backTo = "Quiz".equals(room) ? null : room;   // Oruo's own line says when the Quiz is done
        goPuzzle(DungeonLayout.capture(), r, Map.of());
    }

    /** The step just stopped was marked done as it began: it is not, so it is offered again. */
    private static void forgetCutStep() {
        boolean tripThere = phase == Phase.TRAVEL || phase == Phase.SETTLE;
        if (phase == Phase.AUTO_CLEAR || tripThere && (trip == Trip.CLEAR || trip == Trip.FINAL)) {
            clearsDone.remove(target);
        } else if (tripThere && trip == Trip.PUZZLE) {
            puzzlesDone.remove(target);
        }
        if (pilot) {
            Autopilot.dropCurrent("cut short");
        }
    }

    /**
     * The nearest mob room he can reach that Auto Clear was sent to and the map still shows uncleared, open again (once a room
     * and run), or null: its last starred mob may hold the key a shut wither door wants.
     */
    private static String reopenUncleared(DungeonLayout layout, Map<Integer, Integer> dist) {
        String best = null;
        int near = Integer.MAX_VALUE;
        for (String name : clearsDone) {
            int room = roomIdOf(layout, name);
            Integer away = dist.get(room);
            if (away != null && away < near && !reopenedForKey.contains(name) && AutoClearFeature.isMobRoom(layout, room)
                    && !com.killer560.hub.autoclear.AutoClearTargets.isClearedOnMap(layout, room)) {
                best = name;
                near = away;
            }
        }
        if (best != null) {
            reopenedForKey.add(best);
            clearsDone.remove(best);
        }
        return best;
    }

    /** Rooms {@link #reopenUncleared} gave back this run. */
    private static final Set<String> reopenedForKey = new HashSet<>();

    private static void tick(Minecraft client) {
        endTicks++;
        if (phase == Phase.IDLE || stopChecks(client) || playerTookOver(client) || HideWhenLow.holding() || SellWhenFull.holding()) {
            return;
        }
        goBackIfStepMissed();
        watchCorrections(client);
        if (pilot) {
            BlessingChests.watch(client);
        }
        // Before the puzzle hold: the chest step marks itself as a puzzle at work.
        if (phase == Phase.CHEST) {
            if (BlessingChests.claim(client)) {
                permitLeaveHere();
                setPhase(Phase.DECIDE);
            }
            return;
        }
        if (pilot && endTicks % 5 == 0 && client.player != null) {
            Autopilot.keepPriced(client.player);
        }
        if (pilot && AutoSecretConfig.getInstance().isAutoCrypt()) {
            AutoCrypt.read(client.level, DungeonLayout.current());
        }
        // Before the puzzle hold: Auto Ice Fill's own run holds everything here, so asked after it this never ran.
        if (iceFillYieldsToQuiz(false)) {
            return;
        }
        // Ahead of the puzzle hold: Auto Quiz is at work all through its countdown.
        if (phase == Phase.QUIZ && com.killer560.hub.puzzlesolvers.QuizState.awaitingAnswer() && SellWhenFull
                .holdsWait(client, com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable())) {
            return;
        }
        if (holdForPuzzle() || holdForMimic()) {
            return;
        }
        if (AutoRoutesFeature.screenBlocks(client) && (phase == Phase.TRAVEL || phase == Phase.AWAIT_ROUTE || phase == Phase.FETCH_WAIT)) {
            phaseTicks = 0;   // his open menu holds the warps, the route and Secret Aura: what this waits for is not late
        } else {
            phaseTicks++;
        }
        if (keyTarget != null && (phase == Phase.TRAVEL || phase == Phase.KEY_WAIT) && keyGone(client)) {
            return;
        }
        gapRecall();
        stopAtSecretNeed();
        if (phase == Phase.ROUTE || phase == Phase.AWAIT_ROUTE || startNodeTripActive()) {
            planClearAhead();
        }
        Phase entry = phase;
        switch (phase) {
            case DECIDE -> decide(client);
            case TRAVEL -> tickTravel(client);
            case AWAIT_ROUTE -> tickAwaitRoute();
            case ROUTE -> tickRoute();
            case ICE_FILL -> tickIceFill();
            case PUZZLE_WAIT -> tickPuzzleWait();
            case QUIZ -> tickQuiz();
            case SETTLE -> {
                if (!gateHold(client)
                        && (phaseTicks >= settleTicks(client) || Autopilot.finishHoldOver(client) || wayMayHaveOpened(client)
                        || exploredRead())) {
                    setPhase(Phase.DECIDE);
                }
            }
            case DOOR -> tickDoor();
            case KEY_WAIT -> tickKeyWait();
            case FETCH_WAIT -> tickFetchWait();
            case WAITING -> {
                if (phaseTicks >= 20) {
                    setPhase(Phase.DECIDE);
                }
            }
            case AUTO_CLEAR -> {
                // Auto Clear calls back. It waits while a route runs, so a route that armed under him meanwhile (a node
                // he was put on) is stopped - the clear is what this step is for.
                if (Activities.isRunning("autoroutes")) {
                    LOGGER.info("[AutoSecret] a route started under him while Auto Clear clears {} - stopping it", target);
                    AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
                }
                if (pilot && Autopilot.badRoomTry(target) && badRoomMissed()) {
                    LOGGER.info("[AutoSecret] insta clear of {} missed: still uncleared {} ticks after he stood in it - leaving"
                            + " it to the Mode", target, BAD_ROOM_GIVE_UP_TICKS);
                    Activities.stop("autoclear", "");
                    setPhase(Phase.DECIDE);
                }
            }
            default -> {
            }
        }
        if (phase == Phase.DECIDE && entry != Phase.DECIDE) {
            // A step that ended in this handler decides now (tl1127-sneak-after-impact): DECIDE waited for the next END,
            // a dead tick before every such trip (45 in his 11-27 session), and its swap and sneak a tick after that.
            sameTickDecides++;
            decide(client);
        }
    }

    /** A room's step under way: a route, a clear, or a trip to one ({@link #STEP_TRIPS}). */
    private static boolean inStep() {
        return phase == Phase.ROUTE || phase == Phase.AWAIT_ROUTE || phase == Phase.AUTO_CLEAR
                || phase == Phase.TRAVEL && trip != null && STEP_TRIPS.contains(trip);
    }

    /** Stops the room's step under way ({@link #inStep}) and decides again this tick. */
    private static void stopStep(String why) {
        if (Activities.isRunning("autoroutes")) {
            Activities.stop("autoroutes", why);
        }
        if (phase == Phase.AUTO_CLEAR && Activities.isRunning("autoclear")) {
            Activities.stop("autoclear", "");
        }
        if (phase == Phase.TRAVEL) {
            if (Activities.isRunning("mapwarps")) {
                Activities.stop("mapwarps", "");
            }
            ClearExecutor.setExternalOwner(false);
        }
        setPhase(Phase.DECIDE);
    }

    /** Found secrets and route actions at the last {@link #stopAtSecretNeed} check: it reads the floor only when one moves. */
    private static long needCheckKey = -1;

    /**
     * A Dungeon Autopilot route's crypt node has nothing to do: every crypt that scores is counted, and no Prince the
     * route opens is still wanted.
     */
    public static boolean pilotNeedsNoCrypt() {
        DungeonLayout layout = pilot && isRunning() ? DungeonLayout.current() : null;   // a route can fire its first node before the trip to it is over
        return layout != null && AutopilotScore.cryptGain(Autopilot.scoreState(layout, RoomStatus.rooms()), 1) <= 0
                && !AutoCrypt.routeAheadOfPrince(layout, target);
    }

    public static boolean pilotDrives() {
        return pilot && isRunning();
    }

    /** {@link BoomPlan#of}: what {@code room}'s route runs without, null for nothing. */
    public static com.killer560.hub.autoroutes.RouteBooms.Part withoutBooms(String room) {
        return BoomPlan.of(room);
    }

    /** {@link BoomPlan#leaves}. */
    public static com.killer560.hub.autoroutes.RouteBooms.Part leavesBoom(Route route,
            com.killer560.hub.autoroutes.RouteCoords.Frame frame, RouteNode boom, boolean held) {
        return BoomPlan.leaves(route, frame, boom, held);
    }

    /**
     * Solo: a secret route stops the tick the S+ needs no more of its secrets (ap-score-overshoot-1129, killer560 11-30:
     * "why does it keep finishing so far above 300 score?"). The calculator reads under 300 then (blood, a puzzle or a clear
     * still to come), so the route waited while the route took 3-6 spare secrets to its end. A route with a crypt
     * node left that the bonus still pays for, or that opens the Prince's tomb, runs on; a trap room's Auto Trap route always does.
     */
    private static void stopAtSecretNeed() {
        if (!pilot || phase != Phase.ROUTE || !Activities.isRunning("autoroutes")
                || AutoSecretConfig.getInstance().getRunMode() == AutoSecretConfig.RunMode.PARTY
                || !Autopilot.currentIsSecretRoute()) {
            needStopHeld = false;
            return;
        }
        if (needStopHeld) {
            if (routeMayStopHere("the S+ needs no more secrets")) {
                needStopHeld = false;
                LOGGER.info("[AutoSecret] out of the pocket - stopping the route in {} for the secrets found", target);
                Activities.stop("autoroutes", "Auto Secret: secrets for 300 found");
                Autopilot.notePaused();
                setPhase(Phase.DECIDE);
            }
            return;
        }
        com.killer560.hub.scorecalc.ScoreCalculator.Inputs in = com.killer560.hub.scorecalc.ScoreCalculatorFeature.currentInputs();
        long key = ((long) (in == null ? -1 : in.secretsFound()) << 32) | RouteExecutor.actionsBegun();
        if (key == needCheckKey || DungeonLayout.current() == null) {
            return;
        }
        needCheckKey = key;
        AutopilotScore.State s = Autopilot.scoreState(DungeonLayout.current(), RoomStatus.rooms());
        if (!AutopilotScore.routeDoneAtNeed(s, false, RouteExecutor.cryptNodesLeft())
                || AutoCrypt.routeAheadOfPrince(DungeonLayout.current(), target)) {
            return;
        }
        if (!routeMayStopHere("the S+ needs no more secrets")) {
            needStopHeld = true;
            return;
        }
        LOGGER.info("[AutoSecret] the S+ needs no more secrets ({} found, score {}) - stopping the route in {}",
                s.secretsFound(), s.currentTotal(), target);
        Activities.stop("autoroutes", "Auto Secret: secrets for 300 found");
        Autopilot.notePaused();
        setPhase(Phase.DECIDE);
    }

    /** A {@link #stopAtSecretNeed} stop that waits for the route to carry him out of a pocket. */
    private static boolean needStopHeld;
    /** The stand block of the last way-out check and its answer: one ray fan a block, asked only while a stop waits. */
    private static BlockPos escapeBlock;
    private static boolean escapeOk;
    private static boolean escapeHeld;
    private static int pocketHolds;

    /**
     * Never cut a route where he cannot get out (autopilot-pauses-1130, killer560 11-30: "make sure it can never stop a
     * secret route in a spot that it cannot get out of"): a route stops early (300, or the S+ needs no more secrets) only
     * with him on the ground on a block an etherwarp leaves ({@link com.killer560.hub.livemap.autoclear.TeleportUtils#hasWayOut}); in the air or in a pocket
     * the route runs on to its next spot and the stop is asked again there. Auto Clear and trips plan their own landings
     * the same way, so only route phases are held.
     */
    private static boolean routeMayStopHere(String why) {
        if (phase != Phase.ROUTE && phase != Phase.AWAIT_ROUTE || !Activities.isRunning("autoroutes")) {
            escapeHeld = false;
            return true;
        }
        boolean ok = standEscapable(Minecraft.getInstance());
        if (!ok && !escapeHeld) {
            pocketHolds++;
            LOGGER.info("[AutoSecret] {} in {} - not stopping the route here (in the air or no way out of {}), it runs on"
                    + " to a spot he can leave", why, target, escapeBlock);
        }
        escapeHeld = !ok;
        return ok;
    }

    /** On the ground on a block some etherwarp leaves; true with no player. */
    private static boolean standEscapable(Minecraft client) {
        if (client.player == null) {
            return true;
        }
        if (!client.player.onGround()) {
            return false;
        }
        BlockPos stand = BlockPos.containing(client.player.getX(), client.player.getY() - 0.2, client.player.getZ());
        if (!stand.equals(escapeBlock)) {
            escapeBlock = stand.immutable();
            escapeOk = com.killer560.hub.livemap.autoclear.TeleportUtils.hasWayOut(stand);
        }
        return escapeOk;
    }

    /** Testkit: whether a route could be cut where he stands now, and how many route stops were held for a pocket. */
    public static boolean routeStopEscapableHere() {
        escapeBlock = null;
        return standEscapable(Minecraft.getInstance());
    }

    public static int pocketHolds() {
        return pocketHolds;
    }

    /** Trips to a room's own work, which 300 makes pointless (never the blood door, a key or the Quiz). */
    private static final java.util.Set<Trip> STEP_TRIPS = java.util.EnumSet.of(Trip.START_NODE, Trip.WALK_NODE, Trip.CLEAR,
            Trip.EXPLORE, Trip.INSTA_FROM, Trip.INSTA_INTO);

    /** Decisions made in the END handler that ended the step before, or at the START after it, ever - for the testkit. */
    private static int sameTickDecides = 0;
    /** END handler calls, and the one the last decision was made in (a START decides only a DECIDE set after that END). */
    private static long endTicks;
    private static long decideEnd = -1;

    public static int sameTickDecides() {
        return sameTickDecides;
    }

    // ------------------------------------------------------------------------------------------- route -> next trip

    /**
     * START of the tick, after Auto Routes has ticked and before the Interactive Map's runner does: the route that just
     * ran to its end hands over to the next trip at once (decided and, when it was planned ahead, running this same tick),
     * and a first warp held for the room's last secrets is let go the tick they count.
     */
    private static void tickStart(Minecraft client) {
        HideWhenLow.tickStart();
        SellWhenFull.tickStart(client);
        if ((WalkOut.active() || PocketBreakOut.active())
                && (phase != Phase.TRAVEL || trip != Trip.RECOVER && trip != Trip.KEY && (trip != Trip.FETCH || fetchGo == null))) {
            WalkOut.end(client.player, "Auto Secret moved on");
            PocketBreakOut.end(client.player, "Auto Secret moved on");
        }
        if (phase == Phase.IDLE || client.player == null || HideWhenLow.holding() || SellWhenFull.holding()) {
            // The trip home is queued behind the last node's hold: its wait runs on, or only the safety timeout lets it go.
            if (leaveWaitRoom != null && phase != Phase.IDLE && client.player != null && HideWhenLow.holding()) {
                tickLeaveWait();
            }
            return;
        }
        if (WalkOut.active()) {
            int w = WalkOut.tick(client);
            if (w != WalkOut.DONE_NOT && trip == Trip.FETCH) {
                fetchStepped(client, w == WalkOut.DONE_DECIDE);
            } else if (w != WalkOut.DONE_NOT) {
                if (w == WalkOut.DONE_DECIDE && leavingShut) {
                    restoreShutIn();
                }
                leavingShut = false;
                if (trip == Trip.KEY) {
                    keyTarget = null;   // the decision looks at what lies now
                }
                // Out of the post: decided below in this tick, so the next trip's sneak goes in this tick's input.
                setPhase(w == WalkOut.DONE_DECIDE ? Phase.DECIDE : Phase.SETTLE);
            }
        }
        if (PocketBreakOut.active()) {
            int w = PocketBreakOut.tick(client);
            if (w != PocketBreakOut.DONE_NOT && trip == Trip.FETCH) {
                fetchStepped(client, true);
            } else if (w == PocketBreakOut.DONE_MOVE) {
                recoverTo(PocketBreakOut.moveTo(), true);
            } else if (w != PocketBreakOut.DONE_NOT) {
                if (w == PocketBreakOut.DONE_DECIDE) {
                    restoreShutIn();
                }
                // What still finds no way from here goes straight to the next block to open, not back to the warp first.
                deadBlocks.add(client.player.blockPosition());
                setPhase(w == PocketBreakOut.DONE_DECIDE ? Phase.DECIDE : Phase.SETTLE);
                // Nothing here to open: still the settle of the trip that found no way, which a block change ends early.
                settleNoWay = w == PocketBreakOut.DONE_FAILED && noWayAt != null;
            }
        }
        if (leaveWaitRoom != null) {
            tickLeaveWait();
        }
        if (routeJustCompleted() && !Activities.isRunning("autopuzzles")) {
            onRouteDone(client);
        }
        if (phase == Phase.TRAVEL && (trip == Trip.DOOR || trip == Trip.CLEAR)) {
            // Taken here, not at END, so the turn to the door or Auto Clear's first step goes out in the landing's own tick.
            ClearExecutor.finishArrivalEarly(client);
            if (ClearExecutor.arrivalSeq() != arrivalSeqAtStart) {
                tickTravel(client);
            }
        }
        if ((phase == Phase.QUIZ && quizMovedOn() || phase == Phase.ROUTE && walkWaitTicks == WALK_WAIT_TICKS - 1 && walkWaiting())
                && !stopChecks(client) && !playerTookOver(client) && !holdForPuzzle() && !holdForMimic()) {
            // Oruo's line came in, or he still stands before a walk gap after Auto Routes' own tick: known now, so the trip
            // starts in this tick instead of at its END.
            if (phase == Phase.QUIZ) {
                tickQuiz();
            } else {
                tickRoute();
            }
        }
        sneakForNextTrip();
        if (phase == Phase.DOOR && doorCell >= 0 && !DungeonLayout.doorShut(doorCell, doorBlood) && !stopChecks(client)
                && !playerTookOver(client) && !holdForPuzzle() && !holdForMimic()) {
            // The door's blocks went before this tick: asked at END the next warp stood a tick in an open doorway.
            doorDone(client, false);
        }
        if (phase == Phase.DECIDE && decideEnd != endTicks && !stopChecks(client) && !holdForPuzzle() && !holdForMimic()) {
            // DECIDE set after the last END (Auto Clear's hand-back runs after this handler's END): decided now, so the
            // trip's sneak goes in this tick's input instead of a tick after the next END (tl1127-sneak-after-impact).
            sameTickDecides++;
            decide(client);
        }
        if (phase == Phase.SETTLE) {
            sneakAhead(client);
        }
        AutoClearFeature.stepIfJustBegun(client);
    }

    /**
     * A trip comes once this wait is over: its sneak goes down now, since a burst of warps leaves only once the server has
     * heard the sneak for some ticks (ClearExecutor.SNEAK_HEARD_TICKS). Not while the mod clicks, casts or sells here.
     */
    private static void sneakAhead(Minecraft client) {
        if (!SellWhenFull.holding() && !clickComing(client) && !Activities.isRunning("autopuzzles")
                && !Activities.isRunning("autoroutes.mimic")) {
            ClearExecutor.primeSneak();
        }
    }

    /** The next trip's sneak goes down in this tick's input, once nothing but that trip is next ({@link #leavesNext}). */
    private static void sneakForNextTrip() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || HideWhenLow.holding()) {
            return;
        }
        if (phase == Phase.ROUTE && !clickComing(client) && com.killer560.hub.pathfinding.TrapWalk.sneakOut()) {
            // He leaves the trap room with this tick's keys or the next one's: the server takes the trip's first warp from the
            // start of the tick after that on.
            ClearExecutor.leavingTrap();
            if (com.killer560.hub.pathfinding.TrapWalk.ticksToOut() == 0) {
                ClearExecutor.primeNextWarp();
            } else {
                ClearExecutor.primeSneak();
            }
        } else if (leavesNext(client)) {
            ClearExecutor.primeSneak();
            planFromLastStep(client.player.position());
        }
    }

    /** The puzzle ({@link #puzzleSince}) and the spot {@link #planFromLastStep} last planned for. */
    private static int plannedPuzzle = -1;
    private static net.minecraft.world.phys.Vec3 plannedSpot;

    /**
     * The puzzle's last step goes from {@code spot} in a tick or two, or only its answer is still out there: what the tour has
     * next is planned from that spot now, so its first warp leaves the tick after that step on a finished plan.
     */
    private static void planFromLastStep(net.minecraft.world.phys.Vec3 spot) {
        AutopilotPlanner.Candidate next = pilot && phase == Phase.PUZZLE_WAIT && !QuizPlan.running() ? Autopilot.nextInTour() : null;
        if (next == null || plannedPuzzle == puzzleSince && plannedSpot.distanceToSqr(spot) < 1.0) {
            return;
        }
        plannedPuzzle = puzzleSince;
        plannedSpot = spot;
        if (next.kind() == AutopilotPlanner.Kind.CLEAR && AutoClearFeature.planAhead(next.room(), spot)) {
            return;
        }
        RoomTour.Site site = Autopilot.siteOf(next.room());
        if (site != null) {
            LOGGER.info(String.format(Locale.US, "[AutoSecret] planning ahead from %s's last step (%.1f %.1f %.1f): %s",
                    target, spot.x, spot.y, spot.z, next.describe()));
            RoomTour.request(spot, List.of(site), true, false, "before " + target + "'s last step");
        }
    }

    /**
     * The next thing is a trip and nothing of the mod's clicks here before it: a puzzle's last click waits for its answer,
     * Oruo has yet to begin, or a route waits for a walk. Its sneak goes down now, since a burst of warps leaves only
     * once the server has heard the sneak for {@code ClearExecutor.SNEAK_HEARD_TICKS}.
     */
    private static boolean leavesNext(Minecraft client) {
        boolean next = switch (phase) {
            case PUZZLE_WAIT, ICE_FILL -> com.killer560.hub.autopuzzles.AutoPuzzleActivity.onlyAnswerLeft();
            case QUIZ -> (AutoSecretConfig.getInstance().leavesQuiz() || com.killer560.hub.puzzlesolvers.QuizState.answeredCount() > 1)
                    && (!quizWaitStarted || com.killer560.hub.autopuzzles.AutoPuzzleActivity.onlyAnswerLeft());
            case ROUTE -> RouteExecutor.awaitingWalk() && client.player.getDeltaMovement().horizontalDistanceSqr() < 1.0E-4
                    && !com.killer560.hub.autotrap.AutoTrap.isTrapRoom(RouteExecutor.runningRoom());
            default -> false;
        };
        return next && !clickComing(client);
    }

    /** True while Dungeon Autopilot's trip onto a route's start node is under way (landcast-1201). */
    public static boolean startNodeTripActive() {
        return phase == Phase.TRAVEL && trip == Trip.START_NODE;
    }

    /** The target's route ran to its end since its trip began (on its arming tick too, for a one-node route). */
    private static boolean routeJustCompleted() {
        boolean waiting = phase == Phase.ROUTE || phase == Phase.AWAIT_ROUTE
                || phase == Phase.TRAVEL && (trip == Trip.START_NODE || trip == Trip.WALK_NODE);
        return waiting && !Activities.isRunning("autoroutes") && RouteExecutor.completions() != routeCompletionsSeen
                && target != null && target.equals(RouteExecutor.lastCompletedRoom());
    }

    /**
     * The last-node wait (killer560's rule, 2026-10-20: wait at most 20 ticks, and only when a secret is close; when none
     * is, leave at once - it replaced 2026-10-15's flat 6-tick wait for any room not fully counted). The route is over: the
     * next trip is decided now. With nothing of the room's still being taken where he stands ({@link #takingHere}: a secret
     * Secret Aura has in reach and has not seen taken, an item by his feet, the mimic) its first warp goes this tick,
     * counted or not - a secret the route left out of reach does not come any nearer by waiting. With one, the first warp
     * is held ({@link ClearExecutor#setHold}) until it registers or {@link #TAKE_TIMEOUT_TICKS} have passed.
     */
    private static void onRouteDone(Minecraft client) {
        routeCompletionsSeen = RouteExecutor.completions();
        String room = target;
        if (phase != Phase.ROUTE) {
            LOGGER.info("[AutoSecret] route {} started", room);   // it armed and ended on the same tick
        }
        secreted.add(room);
        long tick = ClearExecutor.clientTick();
        LOGGER.info("[AutoSecret] route {} finished (tick {})", room, tick);
        note(ModChat.good("Route done"), ModChat.dim(" - " + room));
        int[] counted = roomCount(room);
        String taking = takingHere(client, room, counted, 0);
        if (taking == null) {
            if (counted != null && BoomPlan.of(room) == null) {
                com.killer560.hub.autoroutes.SecretCoverage.learn(room, RouteStore.getInstance().forRoom(room), counted[1], counted[0]);
            }
            if (counted == null || counted[0] >= counted[1]) {
                LOGGER.info("[AutoSecret] {}: every secret counted at the route's end{} - leaving this tick", room,
                        counted == null ? " (no secrets to count)" : " (" + counted[0] + "/" + counted[1] + ", run "
                                + fmtPercent(DungeonInfoFeature.secretsFoundPercent()) + "%)");
            } else {
                LOGGER.info("[AutoSecret] {}: {}/{} secret(s) counted at the route's end and none close - leaving this"
                        + " tick (run {}%)", room, counted[0], counted[1], fmtPercent(DungeonInfoFeature.secretsFoundPercent()));
            }
            leaveWaitRoom = null;
            ClearExecutor.setHold(false);
            permitLeaveHere();
            if (fetchNext(client, room)) {
                return;   // Solo from 300: what still lies in the room is fetched before the next trip
            }
        } else if (pilot && SecretFetch.on() && !SecretFetch.wanted(room).isEmpty()) {
            // Stays for what the route leaves, so what is still being taken is waited for here.
            fetchGo = null;
            fetchSpot = null;
            waitTaking = true;
            permitLeaveHere();
            setPhase(Phase.FETCH_WAIT);
            return;
        } else {
            LOGGER.info("[AutoSecret] {}: {} secret(s) counted at the route's end, and {} is close and still being taken"
                    + " - the next warp waits for it to register (up to {} tick(s))", room,
                    counted == null ? "all" : counted[0] + "/" + counted[1], taking, TAKE_TIMEOUT_TICKS);
            leaveWaitRoom = room;
            leaveWaitTicks = 0;
            leaveWaitLag = com.killer560.hub.util.ServerLag.mark();
            leaveTakingSaid = taking;
            ClearExecutor.setHold(true);
            boolean click = clickComing(client);
            ClearExecutor.setHoldSneak(!click);
            if (click && !com.killer560.hub.util.HotbarSelect.swapWouldFlag() && !Activities.isRunning("blinkcharge")) {
                com.killer560.hub.cheatutils.SecretAuraFeature.turnAhead(client);   // clicked next tick
            }
            status = "Waiting at the end of " + room + " for its last secrets";
        }
        permitLeaveHere();
        setPhase(Phase.DECIDE);
        decide(client);
    }

    /** One START tick of the last-node wait: let the held warp go once nothing close is still being taken, or at the cap. */
    private static void tickLeaveWait() {
        leaveWaitTicks++;
        Minecraft client = Minecraft.getInstance();
        int[] counted = roomCount(leaveWaitRoom);
        boolean done = counted == null || counted[0] >= counted[1];
        int answered = leaveWaitTicks - com.killer560.hub.util.ServerLag.ticksSince(leaveWaitLag);
        String taking = takingHere(client, leaveWaitRoom, counted, answered);
        boolean timedOut = answered >= TAKE_TIMEOUT_TICKS;
        if (taking != null && !timedOut) {
            // A secret in reach is still being taken: no cap but the timeout, and no sneak under its click.
            ClearExecutor.setHoldSneak(!clickComing(client));
            if (clearAfterWait != null) {
                sneakAhead(client);
            }
            if (!taking.equals(leaveTakingSaid)) {
                leaveTakingSaid = taking;
                LOGGER.info("[AutoSecret] {}: waiting for {} to register ({} tick(s) in)", leaveWaitRoom, taking,
                        leaveWaitTicks);
            }
            return;
        }
        ClearExecutor.setHoldSneak(true);
        String why;
        if (taking != null) {
            why = "not every secret registered: " + taking + " - the " + TAKE_TIMEOUT_TICKS + "-tick limit";
            ModChat.send(chatName(), ModChat.bad("Leaving " + leaveWaitRoom), ModChat.dim(" - " + taking
                    + " never registered in " + leaveWaitTicks + " ticks"));
        } else if (done) {
            why = "every secret counted";
        } else {
            why = "not every secret counted (" + counted[0] + "/" + counted[1] + ") and none close any more";
        }
        LOGGER.info("[AutoSecret] {}: {} after {} tick(s) of the last-node wait (tick {}) - the next warp goes now (run {}%)",
                leaveWaitRoom, why, leaveWaitTicks, ClearExecutor.clientTick(), fmtPercent(DungeonInfoFeature.secretsFoundPercent()));
        leaveWaitRoom = null;
        leaveTakingSaid = null;
        ClearExecutor.setHold(false);
        String clear = clearAfterWait;
        clearAfterWait = null;
        if (clear != null && phase == Phase.AUTO_CLEAR && clear.equals(target)) {
            startClear(clear);
        }
    }

    /**
     * A click of Secret Aura's is coming: the held warp lets its sneak up, since a sneaking right click with the AOTV in
     * hand is the AOTV's (the server warps him onto the block instead of opening it). Once the click has gone the sneak
     * goes back down, so the warp can go the tick the secret registers.
     */
    private static boolean clickComing(Minecraft client) {
        return leaveWaitRoom != null ? com.killer560.hub.cheatutils.SecretAuraFeature.standDue(client)
                : com.killer560.hub.cheatutils.SecretAuraFeature.clickDue(client);
    }

    /**
     * Ticks at most that a secret close by and still being taken holds the next warp (plus any server stall since the
     * wait began) - killer560's 20 (2026-10-20). It was 50 so a Secret Aura re-try (1 s after a click that did not take)
     * could land too; a secret that has not registered in a second is left.
     */
    static final int TAKE_TIMEOUT_TICKS = 20;
    private static long leaveWaitLag;
    private static String leaveTakingSaid;
    /** An item secret is due when his body is this close to its block (the sim's spawn range, killer560's number). */
    public static final double ITEM_DUE_RANGE = SecretSpots.ITEM_DUE_RANGE;
    /** Ticks an item secret by his feet is waited for before it has appeared (it appears after 5 in range). */
    public static final int ITEM_APPEAR_TICKS = SecretSpots.ITEM_APPEAR_TICKS;

    /** For the testkit: the room database's chest spots (a sim arena has none); null reads the real ones. */
    public static void chestSpotsForTest(java.util.List<net.minecraft.core.BlockPos> spots) { SecretSpots.chestSpotsForTest = spots; }

    /**
     * A database chest in Secret Aura's reach that is still air, while {@code waited} is under {@link #ITEM_APPEAR_TICKS}, or
     * null: a secret chest spawns in once he has been near it a moment, as a bat does, so right after a landing the aura
     * has nothing to see (two of five were left behind at a route's end; his Pit #8 await let go 1 tick after landing).
     */
    public static String chestNotThereYet(Minecraft client, long waited) {
        return SecretSpots.chestNotThereYet(client, waited);
    }

    public static double bodyDistanceSq(net.minecraft.world.phys.AABB body, net.minecraft.core.BlockPos at) {
        return SecretSpots.bodyDistanceSq(body, at);
    }

    /**
     * killer560, 2026-10-15: "it will leave a room before a secret is grabbed and registered". What, at the end of
     * {@code room}'s route, is still being taken where he stands, or null. Only in a room not fully counted (a click counts
     * at once): a secret Secret Aura has in reach and has not clicked, or an item secret of the room's
     * database by his feet that he has not picked up (it appears a moment after he arrives and is picked up a moment
     * after that). A secret the route left out of reach is not waited for at all: the warp goes at once.
     */
    private static String takingHere(Minecraft client, String room, int[] counted, int waited) {
        if (client.player == null) {
            return null;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int id = roomIdOf(layout, room);
        if (id < 0 || layout.roomAtWorld(client.player.getX(), client.player.getZ()) != id) {
            return null;
        }
        // The mimic of a trapped chest just opened here (Kill Mimic fighting it): the chest counts on the click, but its
        // +2 needs the kill, and warping away left the sceptre firing at the floor of the next room for its whole 5 s
        // (fullclear-1016 run 008, Arrow Trap). Waited like a secret still being taken.
        if (Activities.isRunning("autoroutes.mimic")) {
            return "the mimic (Kill Mimic is fighting it)";
        }
        if (counted == null || counted[0] >= counted[1]) {
            return null;
        }
        String aura = com.killer560.hub.cheatutils.SecretAuraFeature.takingBeforeLeaving(client);
        if (aura != null) {
            return aura;
        }
        // The route's last warp is still in flight (his Chains 12-04: the final PATH node ended with the chest 4.4 from its
        // landing, the first warp out went the same tick, and the aura saw the chest two ticks later, from a room he had
        // left): the chests in reach of that landing are waited for too, as the aura holds the warp once he stands there.
        net.minecraft.world.phys.Vec3 land = RouteExecutor.endLandingUnreached();
        if (land != null && waited < TAKE_TIMEOUT_TICKS && client.player.position().distanceTo(land) > 0.5) {
            String coming = com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().isAuraChests()
                    ? chestInReachOf(land, client.player.getEyeHeight(),
                    com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().getAuraRange(),
                    com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomChestSecrets(),
                    com.killer560.hub.cheatutils.SecretAuraFeature::isDone) : null;
            if (coming == null) {
                coming = SecretSpots.essenceInReachOf(client, land);
            }
            if (coming != null) {
                return coming;
            }
        }
        // Still falling at the route's end (playtest-1127am, his Cages 11-27 10:43:48: the last Dungeon Breaker node broke
        // the floor and dropped him onto the room's last chest, which was out of reach the tick the route ended): waited
        // until he lands, while an uncounted chest or item secret is near his feet; the aura's scan above then holds it.
        if (fallingOntoSecret(client.player)) {
            return "you (still falling onto a secret)";
        }
        String chest = chestNotThereYet(client, waited);
        if (chest == null) {
            chest = SecretSpots.essenceNotThereYet(client, waited);
        }
        if (chest != null) {
            return chest;
        }
        net.minecraft.world.phys.AABB body = client.player.getBoundingBox();
        for (net.minecraft.core.BlockPos at : com.killer560.hub.secretwaypoints.SecretWaypointsFeature
                .currentRoomItemSecrets()) {
            net.minecraft.world.phys.Vec3 centre = net.minecraft.world.phys.Vec3.atCenterOf(at);
            if (bodyDistanceSq(body, at) > ITEM_DUE_RANGE * ITEM_DUE_RANGE
                    || com.killer560.hub.autoroutes.RouteRunMemory.gotNear("item", centre, 2.5)) {
                continue;
            }
            // Before it appears, only for as long as an item takes to appear: one that never does (taken by a teammate,
            // or a database position the room does not have) is not waited for past that.
            List<net.minecraft.world.entity.item.ItemEntity> there = client.level == null ? List.of()
                    : client.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(centre, centre).inflate(2.5));
            boolean lying = !there.isEmpty();
            // A full inventory: what lies in reach stays there until something is sold.
            if (lying && there.stream().allMatch(e -> com.killer560.hub.util.PickupRoom.cannotTake(client.player, e, waited))) {
                continue;
            }
            if (lying || waited < SecretSpots.itemAppearTicks()) {
                return "the item at " + at.toShortString() + (lying ? "" : " (not there yet)");
            }
        }
        return null;
    }

    /** The first chest of {@code chests} not yet taken that Secret Aura reaches (to its box) from a landing at {@code land}, from
     *  the eye he has there or the standing one, as the wait's text; null when none. */
    static String chestInReachOf(net.minecraft.world.phys.Vec3 land, double eyeHeight, double range,
                                 List<net.minecraft.core.BlockPos> chests,
                                 java.util.function.Predicate<net.minecraft.core.BlockPos> done) {
        net.minecraft.world.phys.Vec3 eye = land.add(0, eyeHeight, 0);
        net.minecraft.world.phys.Vec3 standing = land.add(0, net.minecraft.world.entity.player.Player.DEFAULT_EYE_HEIGHT, 0);
        for (net.minecraft.core.BlockPos at : chests) {
            if (Math.min(com.killer560.hub.util.BlockHits.boxDistanceSq(eye, at),
                    com.killer560.hub.util.BlockHits.boxDistanceSq(standing, at)) <= range * range && !done.test(at)) {
                return "the chest at " + at.toShortString() + " (in reach of the landing)";
            }
        }
        return null;
    }

    /** Blocks from his feet a secret may be for a fall to be waited out: a broken floor drops him a few blocks. */
    private static final double FALL_SECRET_RANGE = 6.0;

    /** Falling (moving down in the air, or nothing under his feet; not in water) with a chest or item secret of this room near his feet. */
    private static boolean fallingOntoSecret(net.minecraft.client.player.LocalPlayer p) {
        if (p.isInWater() || p.getAbilities().flying) {
            return false;
        }
        // The tick the last Dungeon Breaker node broke the block under him he still reads as on the ground and has no
        // fall speed yet (the route ends in that tick): nothing under his feet counts as falling too.
        boolean falling = p.onGround() ? p.level().noCollision(p, p.getBoundingBox().move(0, -0.06, 0))
                : p.getDeltaMovement().y < 0;
        if (!falling) {
            return false;
        }
        net.minecraft.world.phys.Vec3 feet = p.position();
        double r = FALL_SECRET_RANGE * FALL_SECRET_RANGE;
        for (net.minecraft.core.BlockPos at : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomChestSecrets()) {
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(feet, at) <= r) return true;
        }
        for (net.minecraft.core.BlockPos at : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomItemSecrets()) {
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(feet, at) <= r
                    && !com.killer560.hub.autoroutes.RouteRunMemory.gotNear("item", net.minecraft.world.phys.Vec3.atCenterOf(at), 2.5)) {
                return true;
            }
        }
        return false;
    }

    /** {found, total} of a room's secrets as the map counts them, or null when it has none to count (or is not on the map). */
    private static int[] roomCount(String name) {
        RoomStatus.Room r = roomNamed(name);
        if (r == null || r.secrets() <= 0) {
            return null;
        }
        return new int[]{DungeonInfoFeature.secretsFoundPercent() >= 100.0 ? r.secrets() : r.secrets() - r.unfound(), r.secrets()};
    }

    /** The auto puzzle last waited under, for the "is done - carrying on" log line. */
    private static String puzzleHoldSaid;
    /**
     * Every hold reason already said in chat for {@link #puzzleHoldRoom}: a reason is said once per room, however often
     * the hold comes and goes or the name it carries changes (killer560, 2026-10-15: "Waiting for Auto Ice Path chest to
     * finish" and "Waiting for Auto Puzzles to finish" posted to his chat every tick, alternating). The status line
     * ({@link #status}, the HUD) shows the current one throughout.
     */
    private static final java.util.Set<String> puzzleHoldsSaid = new java.util.HashSet<>();
    private static String puzzleHoldRoom;

    /**
     * While an auto puzzle is working, nothing here starts a trip, a route or a door, and no wait times out
     * (killer560, 2026-10-14: "auto clear related things need to realize when an auto puzzle is working to stop making
     * it etherwarp back to the start"). A trip already in flight, a playing route and a hand-off to Auto Clear are left
     * alone (Auto Routes and Auto Clear hold themselves). {@code phaseTicks} does not count under it, so the puzzle
     * wait, the Ice Fill wait and the start node's arm wait all start counting again where they were.
     * @return true while holding
     */
    private static boolean holdForPuzzle() {
        // A Tic Tac Toe gap is weighed as soon as the square is placed: the auto's own working grace (~2 s after its
        // click) would leave only ~20 of the reply's 62 ticks (1129-sim-tttgaps' first run), and the gap's trips go on
        // past that grace.
        // Another puzzle visited on a gap is waited for like any: its auto may still be fetching its secret after the map's
        // check, and a trip begun then takes the landing of that walk for its own arrival.
        boolean otherPuzzle = phase == Phase.PUZZLE_WAIT && !gapPuzzle.equals(target);
        if (pilot && (tttGapRoom != null && !otherPuzzle || phase == Phase.PUZZLE_WAIT && gapLeave())) {
            return false;
        }
        if (!Activities.isRunning("autopuzzles")
                || phase == Phase.TRAVEL || phase == Phase.ROUTE || phase == Phase.AUTO_CLEAR
                || com.killer560.hub.autopuzzles.AutoPuzzleActivity.stuckWithoutReposition(target)
                && (phase == Phase.PUZZLE_WAIT || phase == Phase.ICE_FILL)) {
            if (puzzleHoldSaid != null && !Activities.isRunning("autopuzzles")) {
                LOGGER.info("[AutoSecret] {} is done - carrying on ({})", puzzleHoldSaid, phase);
                if (leftOnSentStep == null) {   // held outside the puzzle wait: still come back if the step misses
                    leftOnSentStep = com.killer560.hub.autopuzzles.AutoPuzzleActivity.pendingRoom();
                }
                puzzleHoldSaid = null;
                if (phase == Phase.DECIDE) {
                    ClearExecutor.primeNextWarp();   // the trip is planned for a tick or two: its sneak and the AOTV are ready by then
                }
            }
            return false;
        }
        String puzzle = Activities.label("autopuzzles");
        status = "Waiting: " + puzzle + " is working";
        if (!java.util.Objects.equals(target, puzzleHoldRoom)) {
            puzzleHoldRoom = target;
            puzzleHoldsSaid.clear();
        }
        // Once per hold, not per name: Auto Water and Auto Puzzles mark the same run in turn, and saying so on every
        // change of name logged the wait several times a tick (his 2026-10-15 log, 22:43:19).
        if (puzzleHoldSaid == null) {
            puzzleHoldSaid = puzzle;
            if (puzzleHoldsSaid.add(puzzle)) {
                LOGGER.info("[AutoSecret] waiting: {} is working (phase {})", puzzle, phase);
                note(ModChat.dim("Waiting for " + puzzle + " to finish"));
            }
        }
        return true;
    }

    private static boolean mimicHoldSaid;

    /**
     * While Auto Routes' Kill Mimic is at work on a trapped chest he clicked (by hand or Secret Aura's click, a route or
     * not), no trip starts: the mimic is a secret of this room, and its sceptre uses and the map's warps are two actors on
     * one body. stall-1020: Secret Aura took Dueces' trapped chest under Auto Clear, Auto Secret warped him to Staircase
     * the tick the clear ended, and Kill Mimic spent its 5 s timeout firing straight down there with Staircase's route
     * standing behind it. A trip or route already under way, and Auto Clear, are left alone (as for a puzzle).
     */
    private static boolean holdForMimic() {
        if (!Activities.isRunning("autoroutes.mimic")
                || phase == Phase.TRAVEL || phase == Phase.ROUTE || phase == Phase.AUTO_CLEAR) {
            if (mimicHoldSaid && !Activities.isRunning("autoroutes.mimic")) {
                LOGGER.info("[AutoSecret] Kill Mimic is done - carrying on ({})", phase);
                mimicHoldSaid = false;
            }
            return false;
        }
        status = "Waiting: Kill Mimic is working";
        if (!mimicHoldSaid) {
            mimicHoldSaid = true;
            LOGGER.info("[AutoSecret] waiting: Kill Mimic is working (phase {})", phase);
        }
        return true;
    }

    /** @return true when it stopped */
    private static boolean stopChecks(Minecraft client) {
        if (!AutoSecretConfig.allowed()) {
            stop("cheat build and Skyblock only", true);
            return true;
        }
        if (client.player == null || client.level != level) {
            stop("the world changed", false);
            return true;
        }
        if (!DungeonState.isInDungeon()) {
            stop("the run ended", true);
            return true;
        }
        if (DungeonModel.isInBoss()) {
            stop("the boss was entered", true);
            return true;
        }
        double percent = DungeonInfoFeature.secretsFoundPercent();
        if (percent >= 100.0 && !pilot) {
            // Every room must be cleared too (300 needs them): with a mob room still to clear and Auto Clear on it carries
            // on - the endgame then takes the clears (and puzzles) and ends with "nothing left to do". Until 2026-10-20 it
            // stopped here and left them (sim floors with mobs: 15-16 rooms uncleared on two floors of four).
            boolean clears = AutoSecretConfig.getInstance().isAutoClearRooms() && AutoClearFeature.isAvailable()
                    && unclearedMobRoomLeft();
            // The endgame's puzzles too (stall-1020: his Lots Of Floors floor found every secret at 124 s now that its
            // routes stop stalling, and it stopped there with Lower Blaze, Teleport Maze and Boulder never done).
            boolean puzzles = !clears && unfinishedPuzzleLeft();
            if (clears || puzzles) {
                if (planSaid.add("all-secrets")) {
                    LOGGER.info("[AutoSecret] every secret found ({}%) - carrying on for the {} still to do",
                            fmtPercent(percent), clears ? "rooms" : "puzzles");
                }
            } else {
                stop("all secrets found (" + fmtPercent(percent) + "%)", true);
                return true;
            }
        }
        if (client.player.isDeadOrDying() || com.killer560.hub.leapmenu.PartyTracker.selfDead(client)) {
            stop("you died", true);
            return true;
        }
        return false;
    }

    private static KeyMapping[] movementKeys(Minecraft client) {
        var o = client.options;
        return new KeyMapping[]{o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump};
    }

    private static void latchHeldKeys(Minecraft client) {
        KeyMapping[] keys = movementKeys(client);
        for (int i = 0; i < keys.length; i++) {
            latchedKeys[i] = physicallyDown(client, keys[i]);
            keyWasDown[i] = latchedKeys[i];
        }
    }

    /**
     * A FRESH press of a movement key is him taking over (a key already held when it started is ignored until he lets
     * go), and only with no screen open: the Return that ran the start command, typing in chat, the settings tab -
     * none of those is him moving (CLAUDE.md, the "any key stops it" lesson). Polled physically through GLFW, as
     * Auto Routes' fallback does, so a route holding the mappings cannot hide it.
     */
    private static boolean playerTookOver(Minecraft client) {
        if (McCompat.screen(client) != null) {
            return false;
        }
        KeyMapping[] keys = movementKeys(client);
        for (int i = 0; i < keys.length; i++) {
            boolean down = physicallyDown(client, keys[i]);
            if (!down) {
                latchedKeys[i] = false;
            }
            boolean fresh = down && !keyWasDown[i] && !latchedKeys[i];
            keyWasDown[i] = down;
            if (fresh) {
                stop("you pressed " + keyName(keys[i]), true);
                return true;
            }
        }
        // A route the player stopped himself ("you moved", the camera, /ar stop) is him taking over too.
        if (phase == Phase.ROUTE && !Activities.isRunning("autoroutes") && RouteExecutor.wasStoppedByUser()) {
            stop("you took over the route (" + RouteExecutor.stopReason() + ")", false);
            return true;
        }
        return false;
    }

    private static String keyName(KeyMapping mapping) {
        try {
            return ((com.killer560.hub.util.mixin.KeyMappingKeyAccessor) (Object) mapping).killer560smod$getKey()
                    .getDisplayName().getString();
        } catch (Throwable t) {
            return "a movement key";
        }
    }

    private static boolean physicallyDown(Minecraft client, KeyMapping mapping) {
        try {
            com.mojang.blaze3d.platform.InputConstants.Key key =
                    ((com.killer560.hub.util.mixin.KeyMappingKeyAccessor) (Object) mapping).killer560smod$getKey();
            if (!com.killer560.hub.compat.McInput.isKeyboard(key) || client.getWindow() == null) {
                return false;
            }
            return com.killer560.hub.compat.McInput.isNativeKeyDown(client.getWindow(), key.getValue());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * A server correction never stops anything (killer560, 2026-10-06). Two kinds are seen: one the Interactive Map's
     * executor caught on a path of ours (it plans again from where he was put, by itself), and a position packet while
     * nothing of ours was moving him. Both are said in chat with where he is, the alarm sounds, and the run re-plans.
     */
    private static void watchCorrections(Minecraft client) {
        boolean busy = Activities.isRunning("mapwarps") || Activities.isRunning("autoroutes") || phase == Phase.ICE_FILL
                || phase == Phase.PUZZLE_WAIT || phase == Phase.AUTO_CLEAR
                || Activities.isRunning("autopuzzles");
        quietTicks = busy ? 0 : quietTicks + 1;
        int corrections = ClearExecutor.serverCorrections();
        if (corrections != seenCorrections) {
            seenCorrections = corrections;
            correction(client, "the server moved you off the warp path (it plans again from here)");
        }
        int packets = ClearExecutor.positionPackets();
        if (packets != seenPositionPackets) {
            seenPositionPackets = packets;
            if (!busy && quietTicks > CORRECTION_GRACE_TICKS) {
                if (com.killer560.hub.util.ServerCorrections.lastMoveOwn()) {
                    LOGGER.info("[AutoSecret] his own item's teleport - deciding again from here");
                } else {
                    correction(client, "the server moved you");
                }
                if (phase == Phase.AWAIT_ROUTE || phase == Phase.SETTLE || phase == Phase.WAITING) {
                    setPhase(Phase.DECIDE);
                }
            }
        }
    }

    private static void correction(Minecraft client, String what) {
        String where = client.player == null ? "?" : client.player.blockPosition().toShortString();
        LOGGER.warn("[AutoSecret] correction: {} at {} (phase {}, target {})", what, where, phase, target);
        ModChat.send(chatName(), ModChat.bad("Server correction: "), ModChat.text(what), ModChat.dim(" at " + where
                + " - carrying on"));
        ModSounds.playCorrectionAlarm();
    }

    private static void decide(Minecraft client) {
        if (SellWhenFull.holdsStep(client, leaveWaitRoom != null)) {
            status = "Selling: the inventory is nearly full";
            if (pilot) {
                Autopilot.closeAction();   // the step before it is over: its learned time ends here
                Autopilot.setHud("Selling", "inventory nearly full");
            }
            return;
        }
        decideEnd = endTicks;
        exploredTile = -1;
        blockedSecrets = null;
        // killer560, 2026-10-14: "if i have already used auto routes in a room during auto clear then it should treat
        // it as though I got every secret in the room even if it is missing one, since some rooms auto routes will
        // leave it missing a secret because it is so unoptimal to do." A room whose route ran to its end this run -
        // by this run, an earlier one of Auto Secret's, or by hand - is never a secret target again.
        for (String routed : com.killer560.hub.autoroutes.RouteRunMemory.routedRooms()) {
            if (!revisited.contains(routed) && secreted.add(routed)) {
                LOGGER.info("[AutoSecret] {}: its route already ran to the end this run - every secret counts as got",
                        routed);
            }
        }
        // killer560's chest rule: a room counted as cleared for its secret chest that the map still does not show cleared
        // 30 s on may be come back to, once - so a clear already sent there is forgotten.
        for (String back : com.killer560.hub.autoclear.ChestClearRule.drainReturns()) {
            boolean had = clearsDone.remove(back);
            if (had) {
                Autopilot.clearOwed();
            }
            LOGGER.info("[AutoSecret] {}: not cleared 30 s after its secret chest - {}", back,
                    had ? "may send Auto Clear back to it (once)" : "it counts as uncleared again (once)");
        }
        // A clear ended at the room's last death that the map still has not shown: a mob never seen is still there.
        for (String back : AutoClearFeature.drainHandBackReturns()) {
            clearsDone.remove(back);
            Autopilot.clearOwed();
            LOGGER.info("[AutoSecret] {}: not cleared on the map after Auto Clear ended at its last death - may send"
                    + " Auto Clear back to it", back);
        }
        DungeonLayout layout = DungeonLayout.capture();
        int here = layout.currentRoom();
        if (here >= 0) {
            lastRoomName = layout.name(here);
        } else if (lastRoomName != null) {
            // Standing in a doorway's connector cell (the spot two blocks back from a door it just opened, in
            // 142-sim-autopilot2) reads as no room, and it waited there for good. The warp planner works from where he
            // really stands; the room graph only needs the room he was in a moment ago.
            here = roomIdOf(layout, lastRoomName);
        }
        // A clear given up on is open again once he stands somewhere else.
        clearsToReopen.entrySet().removeIf(e -> {
            if (e.getValue().equals(lastRoomName) || e.getKey().equals(lastRoomName) || !clearsDone.remove(e.getKey())) {
                return false;
            }
            LOGGER.info("[AutoSecret] {}: open again after Auto Clear gave it up", e.getKey());
            return true;
        });
        if (AutoClearUtils.isTrap(layout, here) && DungeonLayout.inServerRoom(client.player.getX(), client.player.getZ())) {
            // killer560 (docs/SIM.md "Trap rooms take your abilities"): no etherwarp, teleport or ability works in a trap
            // room, so no trip can start here - waiting would be forever.
            String trapName = layout.name(here);
            if (!client.player.onGround() && phaseTicks < TRAP_LAND_TICKS) {
                status = "Landing in " + trapName;
                return;
            }
            // Off the trap route's start node inside the room (a start warp that landed short): the route walks onto it and
            // runs (trap-runs-1130, his Old Trap 11-30 07:11:58). A route that is done with, or was given up, leaves him in
            // here: he walks out by the door and the run goes on.
            if (!secreted.contains(trapName) && AutoRoutesFeature.walkOntoTrapStart(layout, here)
                    || trapWalkOuts++ < MAX_TRAP_WALK_OUTS && AutoRoutesFeature.walkOutOfTrap(layout, here)) {
                target = trapName;
                beginRoute();
                return;
            }
            stop("in " + layout.name(here) + ", a trap room: no etherwarp or ability works in one, so it can't warp out -"
                    + " walk out and start it again (a trap route should end outside the room)", false);
            return;
        }
        trapWalkOuts = 0;
        if (AutoClearUtils.etherwarpRefusedHere()) {
            int in = layout.roomAtWorld(client.player.getX(), client.player.getZ());
            status = "Walking out of " + layout.name(in);
            // At once, then every half second: a walk that could not be planned is not searched for every tick.
            if ((phaseTicks < 3 || phaseTicks % 10 == 0)
                    && !com.killer560.hub.autopuzzles.AutoBoulder.holdsHim(AutoClearUtils.roomDone(layout, in))
                    && WalkOut.leave(client, layout, in)) {
                beginTravel(Trip.RECOVER);
            }
            return;
        }
        if (here < 0 || !AutoClearUtils.canPath(layout)) {
            status = "Waiting to be able to path from here";
            if (phaseTicks == 100) {
                LOGGER.info("[AutoSecret] can't path from here: room {} ({})", here, here >= 0 ? layout.name(here) : "none");
                say(ModChat.dim("Can't start a path from here yet (a maze, Boulder or past a trap's start)."));
            }
            return;
        }
        List<RoomStatus.Room> rooms = RoomStatus.rooms();
        reopenUnstuck(layout, rooms);
        Map<Integer, Integer> dist = roomDistances(layout, rooms, here);

        if (pilot) {
            decidePilot(layout, rooms, dist, here);
            return;
        }
        // The Quiz before everything, Blood First included (killer560, 2026-10-20: "It should have focused quiz from the
        // start prioritizing opening it as fast as possible"), except while the rush owes the blood door (rushFirst).
        if (decideQuiz(layout, rooms, dist) || decideIceFill(layout, rooms, dist) || decideClearHere(layout, rooms, here) || decideInstaClear(layout, rooms, dist, here) || decideSecrets(layout, rooms, dist)) {
            return;
        }
        decideEndgame(layout, rooms, dist);
    }

    /**
     * The room on the near side of the blood door (the room "before blood"), or -1 while the blood door is not on the map
     * or neither side of it is known to be the blood room (known by its door before anything has scanned it).
     */
    static int preBloodRoom(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        int door = layout.bloodDoor();
        if (door < 0) {
            return -1;
        }
        int[] sides = HeldMap.sides(door);
        int a = layout.roomOfCell(sides[0]);
        int b = layout.roomOfCell(sides[1]);
        int blood = MapInference.bloodTile(false);
        boolean aBlood = sides[0] == blood || isBloodRoom(layout, rooms, a);
        boolean bBlood = sides[1] == blood || isBloodRoom(layout, rooms, b);
        if (aBlood == bBlood) {
            return -1;
        }
        return aBlood ? b : a;
    }

    /** Save Room Before Blood: the room whose secrets wait for every other room, or -1 (off, or not on the map yet). */
    static int savedRoom(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        return AutoSecretConfig.getInstance().isSaveRoomBeforeBlood() ? preBloodRoom(layout, rooms) : -1;
    }

    private static boolean isBloodRoom(DungeonLayout layout, List<RoomStatus.Room> rooms, int room) {
        if (room < 0) {
            return false;
        }
        if (layout.entry(room) != null && "BLOOD".equalsIgnoreCase(layout.entry(room).type)) {
            return true;
        }
        for (RoomStatus.Room r : rooms) {
            if (r.room() == room && r.isType("BLOOD")) {
                return true;
            }
        }
        return false;
    }

    private static boolean eligibleForSecrets(RoomStatus.Room r) {
        // Trap rooms only through Auto Trap (killer560, 2026-10-06: "it will use auto trap to do trap rooms").
        return !"Unknown".equals(r.name()) && !r.isType("PUZZLE") && !r.isType("BLOOD")
                && (!r.isType("TRAP") || com.killer560.hub.autotrap.AutoTrap.usable(r.name()))
                && !r.isType("ENTRANCE") && r.unfound() > 0 && !secreted.contains(r.name());
    }

    /**
     * The Blood Rush still owes the Blood door, so nothing else runs: no Quiz (not even the answers of one already
     * started), no Ice Fill or other puzzle, no yellow room, no come-back, no detour of any kind. A puzzle room on the way
     * is only crossed, as any room is. False from the tick the server takes the door away, and while the rush cannot go on
     * ({@link Autopilot#rushOwed}).
     */
    public static boolean rushFirst(DungeonLayout layout) {
        int blood = layout.bloodDoor();
        if (com.killer560.hub.doorkeys.DungeonKeys.bloodDoorOpened()
                || blood >= 0 && (!layout.isLocked(blood) || DungeonLayout.doorOpening(blood))) {
            return false;
        }
        return AutoClearFeature.isRushRun() || pilot && Autopilot.rushOwed();
    }

    /**
     * The room the Autopilot's next priority trip goes to by Auto Secret's own walk (not the planner's tour): the Quiz while
     * Quiz First has not started it, else Ice Fill while Ice Fill First would go now; null when neither would (or the
     * rush goes first). The same conditions as {@link #decideQuiz} / {@link #decideIceFill}, without their state.
     */
    private static RoomStatus.Room priorityTrip(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        if (rushFirst(layout)) {
            return null;
        }
        boolean quizTrip = QuizPlan.wanted() && !QuizPlan.gaveUp() && !com.killer560.hub.puzzlesolvers.QuizState.done()
                && !com.killer560.hub.puzzlesolvers.QuizState.started();
        boolean iceTrip = !iceFillTried && AutoSecretConfig.getInstance().isIceFillFirst()
                && AutoSecretConfig.getInstance().isDoPuzzles() && com.killer560.hub.autopuzzles.AutoPuzzlesConfig.getInstance().isAutoIceFillEnabled()
                && !Autopilot.iceFillWaitsForQuiz(rooms, true);
        RoomStatus.Room ice = null;
        for (RoomStatus.Room r : rooms) {
            if (r.cleared() || r.failed() || !dist.containsKey(r.room()) || com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(r.name()) != null) {
                continue;   // done, out of reach, or a teammate's (in it first)
            }
            if (quizTrip && "Quiz".equals(r.name())) {
                return r;
            }
            if (iceTrip && "Ice Fill".equals(r.name())) {
                ice = r;
            }
        }
        return quizTrip ? null : ice;
    }

    private static boolean decideIceFill(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        if (rushFirst(layout)) {
            return false;
        }
        if (iceFillTried || !AutoSecretConfig.getInstance().isIceFillFirst()
                || pilot && !AutoSecretConfig.getInstance().isDoPuzzles()
                || !com.killer560.hub.autopuzzles.AutoPuzzlesConfig.getInstance().isAutoIceFillEnabled() || Autopilot.iceFillWaitsForQuiz(rooms, pilot)) {
            return false;
        }
        for (RoomStatus.Room r : rooms) {
            if (!"Ice Fill".equals(r.name()) || r.cleared() || com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(r.name()) != null) {
                continue;
            }
            if (!dist.containsKey(r.room())) {
                // Not while a question's countdown runs: a key, a door and the trip back do not fit in it.
                return !QuizPlan.running() && !Autopilot.puzzleFinished(r) && openWay(layout, rooms, dist, r, "Ice Fill first");
            }
            iceFillTried = true;
            LOGGER.info("[AutoSecret] Ice Fill first: {} room(s) away", dist.get(r.room()));
            note(ModChat.text("Going to "), ModChat.value("Ice Fill"), ModChat.dim(" first - Auto Ice Fill does it"));
            if (layout.currentRoom() == r.room()) {
                beginIceFill();
                return true;
            }
            // Named before the trip: a failed Ice Fill trip was "trip to null", and its give-up never took Ice Fill
            // out, so Auto Secret went "Ice Fill first" for the whole test (fullclear-1016 run 036, 480 s).
            target = r.name();
            return pathToRoom(layout, r, Trip.ICE_FILL);
        }
        return false;
    }

    /**
     * killer560, 2026-10-17: "have it open quiz as its first goal if the setting is on. Then after that go do ice fill then
     * come back and answer it, then go secret a room then come back and answer it till it finishes". With Quiz First and
     * Auto Quiz on: first a step into the Quiz, which starts Oruo's countdown (killer560, 2026-10-18: "quiz starts once you
     * walk in"), and straight out again; then, while a question's cooldown runs
     * ({@link QuizState}), Ice Fill during the first, else the room with the most unfound secrets whose whole round trip -
     * the trip there, its route, the trip back to the answer spot, each by {@link RoomTour}'s estimates - fits in the time
     * left; with nothing that fits, back to the Quiz to wait. Re-decided after every step, so he is back by the time the
     * question opens, late only by what the estimates missed.
     *
     * @return true when this decision is the Quiz's
     */
    private static boolean decideQuiz(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        if (rushFirst(layout)) {
            return false;
        }
        if (!QuizPlan.wanted() || QuizPlan.gaveUp() || com.killer560.hub.puzzlesolvers.QuizState.done()) {
            return false;
        }
        RoomStatus.Room quiz = null;
        for (RoomStatus.Room r : rooms) {
            if ("Quiz".equals(r.name()) && !r.cleared() && !r.failed() && dist.containsKey(r.room())) {
                quiz = r;
            }
        }
        if (quiz == null) {
            return decideQuizWay(layout, rooms, dist);
        }
        boolean here = layout.currentRoom() == quiz.room();
        if (!com.killer560.hub.puzzlesolvers.QuizState.started()) {
            if (RoomStatus.teammateInside(quiz.cells()) && !here) {
                QuizPlan.giveUp("a teammate is in it");
                LOGGER.info("[AutoSecret] Quiz: a teammate is in it - left to them");
                return false;
            }
            if (!here && noPathFromHere(quiz.name())) {
                return false;   // the search from this block just failed: on with what else there is, and there from the next stand
            }
            if (!QuizPlan.tryStart()) {
                QuizPlan.giveUp("the Quiz never began");
                LOGGER.info("[AutoSecret] Quiz: Oruo never began after {} walk-ins - left to the rest of the run",
                        QuizPlan.MAX_START_TRIES);
                say(ModChat.bad("Couldn't start the Quiz"), ModChat.dim(" - Oruo never began"));
                return false;
            }
            target = quiz.name();
            targetRoomId = quiz.room();
            status = "Starting the Quiz";
            LOGGER.info("[AutoSecret] Quiz first: {} room(s) away - walking in starts it", dist.get(quiz.room()));
            note(ModChat.text("Going to the "), ModChat.value("Quiz"), ModChat.dim(" first - walking in starts it"));
            if (here) {
                beginQuizWait();
                return true;
            }
            return goToQuiz(layout, quiz);
        }
        if (!here && com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther("Quiz") != null) {
            return false; // a teammate is answering it: Auto Quiz will not click there
        }
        long left = com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable();
        boolean leave = AutoSecretConfig.getInstance().leavesQuiz();   // off: he stays for every question
        // Ice Fill while the first question's long cooldown runs (it is done whatever the estimate: his order).
        if (leave && com.killer560.hub.puzzlesolvers.QuizState.question() == 1
                && com.killer560.hub.puzzlesolvers.QuizState.awaitingAnswer() && left > 0
                && decideIceFill(layout, rooms, dist)) {
            LOGGER.info("[AutoSecret] Quiz: question 1 opens in {} tick(s) - Ice Fill meanwhile", left);
            return true;
        }
        boolean plans = pilot && Autopilot.plansWaits();
        if (leave && plans && (left > 0 || !here) && quizGapPlan(layout, rooms, dist, quiz, left)) {
            return true;
        }
        if (leave && left > 0 && (plans ? quizGapDoor(layout, rooms, dist, left) : quizGapClearHere(layout, rooms, quiz, left))) {
            return true;
        }
        if (leave && left > 0 && !plans) {
            if (pilot) {
                PartyLoop.plan(layout, rooms);
            }
            RoomStatus.Room pick = quizGapRoom(layout, rooms, dist, quiz, left);
            if (pick != null && quizGapClearsFirst(layout, pick, dist)) {
                return true;
            }
            if (pick != null && quizTripSparesInsta(quizGapSlack)
                    && instaOnTheWay(layout, rooms, dist, pick, "the Quiz gap trip to " + pick.name(), false)) {
                return true;
            }
            if (pick != null && goSecret(layout, pick, dist, "-", "-")) {
                tellParty("SECRET:" + Autopilot.keyOf(pick));
                return true;
            }
            if (quizGapMobClear(layout, rooms, dist, quiz, left) || quizGapDoor(layout, rooms, dist, left)) {
                return true;
            }
            if (pick == null && quizGapLoose != null && (quizGapLooseTotal <= left
                || left > quizTripBackTicks() + QUIZ_GAP_CLEAR_SPARE_TICKS)) {
                LOGGER.info("[AutoSecret] Quiz: {} tick(s) until question {} opens; {} {} - going rather than standing at"
                        + " the Quiz", left, com.killer560.hub.puzzlesolvers.QuizState.nextQuestion(), quizGapLoose.name(),
                        quizGapLooseTotal <= left ? "fits only without the spare"
                                : "is back " + Math.round(quizGapLooseTotal - left) + " tick(s) late");
                if (quizGapClearsFirst(layout, quizGapLoose, dist)) {
                    return true;
                }
                if (goSecret(layout, quizGapLoose, dist, "-", "-")) {
                    tellParty("SECRET:" + Autopilot.keyOf(quizGapLoose));
                    return true;
                }
            }
        }
        quizWorkLeft = false;
        int saved = savedRoom(layout, rooms);
        for (RoomStatus.Room r : rooms) {
            quizWorkLeft |= r.room() != quiz.room() && dist.containsKey(r.room())
                    && (needsClear(layout, r) || eligibleForSecrets(r) && r.unfound() > 0 && r.room() != saved);
        }
        quizWorkLeft |= WitherDoorOpener.haveKey(Minecraft.getInstance().player) && witherDoorPick(layout, rooms, dist, 0) != null;
        quizWorkLeft &= leave;
        tellParty("PUZZLE:Quiz");
        target = quiz.name();
        targetRoomId = quiz.room();
        status = "At the Quiz: " + com.killer560.hub.puzzlesolvers.QuizState.describe();
        if (here && (AutoPuzzlesFeature.quizAnswerSpot() == null || atQuizSpot())) {
            beginQuizWait();
            return true;
        }
        if (leave && quizTripSparesInsta(left - quizTripBackTicks()) && instaOnTheWay(layout, rooms, dist, quiz, "the trip back to the Quiz", plans)) {
            return true;
        }
        LOGGER.info("[AutoSecret] Quiz: question {} opens in {} tick(s) - back to the Quiz (the trip back ~{}, work left {})",
                com.killer560.hub.puzzlesolvers.QuizState.nextQuestion(), left, Math.round(quizTripBackTicks()), quizWorkLeft);
        return goToQuiz(layout, quiz);
    }

    /** The Quiz is on the map behind a shut door: true when this decision opens the way to it ({@link #openWay}). */
    private static boolean decideQuizWay(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        for (RoomStatus.Room r : rooms) {
            if ("Quiz".equals(r.name()) && !r.cleared() && !r.failed()) {
                return openWay(layout, rooms, dist, r, "Quiz first");
            }
        }
        return false;
    }

    /** The reasons the way to the Quiz or Ice Fill could not be opened yet, each logged once a run. */
    private static final Set<String> wayNotes = new HashSet<>();

    /**
     * Quiz First and Ice Fill First with {@code to} behind shut wither doors: a key held goes into the first of them, one
     * lying in reach is picked up ({@link Autopilot#doorToward}), and with neither the room that holds it is cleared
     * ({@link #clearForKey}), door after door with nothing else between. With only the blood door on the way, or no key to
     * be had, the run goes on and this is asked again every decision.
     * @return true when this decision opens the way
     */
    private static boolean openWay(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                   RoomStatus.Room to, String label) {
        boolean quiz = "Quiz".equals(to.name());
        String name = quiz ? "the Quiz" : to.name();
        Autopilot.Order o = Autopilot.doorToward(layout, to.room(), dist, label);
        if (o == null) {
            int door = Autopilot.witherDoorToward(layout, to.room());
            if (door >= 0 && DungeonLayout.doorOpening(door)) {
                goToDoor(layout, door, false, label + ": the way to " + name + " is opening");
                return true;
            }
            if (door >= 0 && !secreted.contains(doorName(door)) && clearForKey(layout, rooms, dist, to, door, label)) {
                return true;
            }
            String why = name + (door < 0 ? " is behind the blood door, or no way to it is on the map"
                    : " is behind wither door " + door + " and no key for it can be had now");
            if (wayNotes.add(why)) {
                LOGGER.info("[AutoSecret] {}: {} - the rest meanwhile, asked again every decision", label, why);
            }
            return false;
        }
        keyRoomSent = null;
        if (o.type() == Autopilot.Type.KEY && o.key() != null) {
            LOGGER.info("[AutoSecret] {}", o.why());
            goKey(o.key(), o.why());
            return true;
        }
        if (o.type() != Autopilot.Type.DOOR) {
            return false;
        }
        if (o.door() == openingDoor) {
            return true;
        }
        if (secreted.contains(doorName(o.door())) || o.door() == doorCell && doorClicks >= DOOR_CLICKS) {
            if (quiz) {
                QuizPlan.giveUp("the way to it stayed shut");
            } else {
                iceFillTried = true;
            }
            LOGGER.info("[AutoSecret] {}: the wither door at cell {} on the way {} - left to the rest of the run", label,
                    o.door(), secreted.contains(doorName(o.door())) ? "is out of reach" : "stayed shut");
            say(ModChat.bad("Couldn't open the way to " + name), ModChat.dim(" - carrying on"));
            resetDoor();
            return false;
        }
        LOGGER.info("[AutoSecret] {}: opening the wither door at cell {} - the way to {}", label, o.door(), name);
        note(ModChat.text("Opening the way to "), ModChat.value(name), ModChat.dim(" first"));
        goToDoor(layout, o.door(), false, o.why());
        return true;
    }

    /** The room {@link #clearForKey} sent Auto Clear to last, until its key was looked for. */
    private static String keyRoomSent;
    /** How often each room was sent for its key: one it never gets into is left to the rest of the run. */
    private static final Map<String, Integer> keyRoomTries = new HashMap<>();

    /**
     * Clears the room that holds the key to the shut wither {@code door} on the way to {@code to} ({@link KeyRooms#roomFor}).
     * One that Auto Clear gave up on or never got into, that gave no key, or that a teammate is in is not gone to: false,
     * the run goes on.
     */
    private static boolean clearForKey(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                       RoomStatus.Room to, int door, String label) {
        if (keyRoomSent != null && clearsDone.contains(keyRoomSent)) {
            if (Autopilot.holdFinishForKey(Minecraft.getInstance())) {
                setPhase(Phase.SETTLE);   // its key shows a few ticks after its last death
                return true;
            }
            LOGGER.info("[AutoSecret] {}: no key for wither door {} from {}", label, door, keyRoomSent);
        }
        keyRoomSent = null;
        if (pilot) {
            PartyLoop.plan(layout, rooms);
        }
        int id = !AutoClearFeature.isAvailable() ? -1 : KeyRooms.roomFor(layout, door, n -> clearsGivenUp.contains(n)
                || keyRoomTries.getOrDefault(n, 0) > MAX_TRIP_FAILURES
                || clearsDone.contains(n) && !com.killer560.hub.autoclear.ChestClearRule.clearedInItsEyes(n));
        for (RoomStatus.Room r : rooms) {
            if (r.room() != id || !dist.containsKey(id) || noPathFromHere(r.name()) || Autopilot.teammateInside(r)
                    || gapTheirs("CLEAR:", r)) {
                continue;
            }
            if (com.killer560.hub.autoclear.ChestClearRule.returnNow(r.name(), "it holds the key to wither door " + door)) {
                setPhase(Phase.DECIDE);   // open to a clear from the next decision on
                return true;
            }
            if (needsClear(layout, r)) {
                keyRoomSent = r.name();
                keyRoomTries.merge(keyRoomSent, 1, Integer::sum);
                if (pilot) {
                    Autopilot.showPlan(layout, rooms, dist, secreted, clearsDone, puzzlesDone);
                }
                goClear(layout, r, dist, label + " (the key to wither door " + door + "): ");
                if (pilot) {
                    PartyLoop.setTask("CLEAR:" + Autopilot.keyOf(r), List.of("PUZZLE:" + Autopilot.keyOf(to)));
                }
                return true;
            }
        }
        return false;
    }

    /** A party member's Autopilot has {@code r}: a Quiz gap leaves it to them, as the decisions between do. */
    private static boolean gapTheirs(String kind, RoomStatus.Room r) {
        return pilot && PartyLoop.takenByOther(kind + Autopilot.keyOf(r));
    }

    /** What a Quiz gap does now, for the party's Autopilots; the Quiz stays his next task. */
    private static void tellParty(String task) {
        if (pilot) {
            PartyLoop.setTask(task, "PUZZLE:Quiz".equals(task) ? List.of() : List.of("PUZZLE:Quiz"));
        }
    }

    /**
     * What the Quiz's countdown goes to in Solo 300: the first room of the plan over everything left with the Quiz's own answers in
     * it ({@link Autopilot#inWait}), so a room far off waits for a later way past it and a short puzzle next door counts like any
     * other room. With the question already open the plan finishes only the room he stands in first; the run played on goes by its end. The last one ({@link QuizPlan#lastFree})
     * starts no countdown: open or not it waits for its place in that plan, and a puzzle with waits of its own may come before it.
     */
    private static boolean quizGapPlan(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                       RoomStatus.Room quiz, long left) {
        int next = com.killer560.hub.puzzlesolvers.QuizState.nextQuestion();
        double[] waits = new double[Math.max(1, 4 - next)];
        java.util.Arrays.fill(waits, (com.killer560.hub.puzzlesolvers.QuizState.NEXT_LINE_TICKS
                + com.killer560.hub.puzzlesolvers.QuizState.LATER_LOCK_TICKS) / 20.0);
        waits[0] = Math.max(0, left) / 20.0;
        AutopilotPlanner.Choice c = Autopilot.inWait(layout, rooms, dist, secreted, clearsDone, puzzlesDone, quiz, waits,
                r -> (left > 0 || QuizPlan.lastFree() || r.room() == layout.currentRoom()) && gapRoom(layout, r, QuizPlan.lastFree()),
                r -> gapRoom(layout, r, QuizPlan.lastFree()));
        RoomStatus.Room to = c == null || c.pick() == null ? null : byKey(rooms, c.pick().room());
        if (to == null) {
            LOGGER.info("[AutoSecret] Quiz: {} tick(s) until question {} opens; nothing better than the Quiz ({})", left, next,
                    c == null ? "no work left" : c.why());
            return false;
        }
        boolean clear = c.pick().kind() == AutopilotPlanner.Kind.CLEAR;
        LOGGER.info("[AutoSecret] Quiz: {} tick(s) until question {} opens; {} {} meanwhile ({})", left, next, clear ? "clearing"
                : "doing", to.name(), c.why());
        if (dist.containsKey(to.room()) && quizTripSparesInsta(left - c.pick().seconds() * 20 - quizTripBackTicks())
                && instaOnTheWay(layout, rooms, dist, to, "the Quiz gap trip to " + to.name(), true)) {
            return true;
        }
        if (clear) {
            com.killer560.hub.autoclear.ChestClearRule.returnNow(to.name(), "it is cleared in the Quiz's countdown");
        }
        carryOut(layout, rooms, dist, layout.currentRoom(), Autopilot.beginInWait(layout, rooms, c, "the Quiz's countdown"));
        tellParty(c.pick().kind() + ":" + c.pick().room());
        return true;
    }

    private static RoomStatus.Room byKey(List<RoomStatus.Room> rooms, String key) {
        for (RoomStatus.Room r : rooms) {
            if (Autopilot.keyOf(r).equals(key)) {
                return r;
            }
        }
        return null;
    }

    /**
     * A room the plan may send a puzzle's wait to: no teammate in it, no other key room to clear on the way, no puzzle with
     * waits of its own unless the step left starts none ({@code anyPuzzle}).
     */
    private static boolean gapRoom(DungeonLayout layout, RoomStatus.Room r, boolean anyPuzzle) {
        RoomStatus.Room key = keyRoomFirst(layout, r);
        return (key == null || key.room() == r.room()) && !RoomStatus.teammateInside(r.cells()) && (!r.isType("PUZZLE")
                || (anyPuzzle ? !"Quiz".equals(r.name()) && !puzzlesDone.contains(r.name()) && Autopilot.puzzleOpen(r)
                : gapPuzzle(r) && !"Water Board".equals(r.name()) && !"Tic Tac Toe".equals(r.name())));
    }

    /** Ticks kept in hand when a clear fills a Quiz gap (the clear's estimate is a straight-line one). */
    public static final int QUIZ_GAP_CLEAR_SPARE_TICKS = 20;
    /**
     * A countdown trip (the Quiz gap's room, the trip back) that would show a room worth an insta clear on the map clears
     * it first (acplay2-1201, his 12-01 runs: Catwalk before the Quiz, Layers): the planner's own rule for a priority trip
     * ({@link Autopilot#instaOnTheWay}), taken only with {@link #QUIZ_GAP_PART_MIN_LEFT} ticks of the countdown to spare,
     * since an insta clear takes a few seconds. Autopilot only.
     */
    private static boolean instaOnTheWay(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                         RoomStatus.Room target, String what, boolean planned) {
        if (!pilot) {
            return false;
        }
        Autopilot.Order o = Autopilot.instaOnTheWay(layout, rooms, dist, secreted, clearsDone, puzzlesDone, target, what, planned);
        if (o == null || o.room() == null) {
            return false;
        }
        LOGGER.info("[AutoSecret] Quiz countdown: {} first - on the way ({})", o.room().name(), what);
        goClear(layout, o.room(), dist, "Quiz countdown: ");
        return true;
    }

    /**
     * A Quiz-gap room's round trip: the trip there, its route's work and the trip back. A room still to clear is cleared on
     * the same visit ({@code clear} = {@link AutoClearFeature#estimateClearOrGuess}'s trip and clear), so the clear REPLACES the
     * walk there (acplay-1201, his 12-01 run 3: Quartz Knight, Withermancer and Red Blue were secreted in the gaps and
     * visited again for their clears).
     */
    static double quizGapTotal(double[] clear, double fromHere, double work, double back) {
        return (clear != null ? clear[0] : fromHere) + work + back;
    }

    /** For the testkit (1201-logic-acplay2-samevisit): {@link #quizGapTotal}. */
    public static double quizGapTotalForTest(double[] clear, double fromHere, double work, double back) {
        return quizGapTotal(clear, fromHere, work, back);
    }

    /** A countdown trip may stop for an insta clear when this much of the countdown is left over after the trip itself. */
    static boolean quizTripSparesInsta(double leftOver) {
        return leftOver >= QUIZ_GAP_PART_MIN_LEFT;
    }

    /** For the testkit (1201-logic-acplay2-instatrip). */
    public static boolean quizTripSparesInstaForTest(double leftOver) {
        return quizTripSparesInsta(leftOver);
    }

    /** Ticks quizGapRoom's pick leaves free in the countdown (left less its round trip), 0 with no pick. */
    private static double quizGapSlack;

    /** A clear that does not fit whole is started only with this much of the countdown left (a clear is finished once started). */
    private static final int QUIZ_GAP_PART_MIN_LEFT = 100;
    /**
     * Fastest Total between two Quiz answers: the room he just secreted in a gap, still uncleared, is cleared now when
     * the clear and the trip back to the Quiz fit in the ticks left (by {@link AutoClearFeature#estimateClear}, with
     * {@link #QUIZ_GAP_CLEAR_SPARE_TICKS} in hand) - else it waits for a later visit, as before.
     */
    private static boolean quizGapClearHere(DungeonLayout layout, List<RoomStatus.Room> rooms, RoomStatus.Room quiz,
                                            long left) {
        Minecraft client = Minecraft.getInstance();
        int here = layout.currentRoom();
        if (!fastestTotal() || client.player == null || here < 0 || here == quiz.room() || Autopilot.holdsWaitClears()) {
            return false;
        }
        RoomStatus.Room r = null;
        for (RoomStatus.Room x : rooms) {
            if (x.room() == here) {
                r = x;
            }
        }
        if (r == null || !needsClear(layout, r) || secretsPending(r)) {
            return false;
        }
        double[] est = AutoClearFeature.estimateClear(client.player.position(), r.name());
        if (est == null) {
            return false;
        }
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        BlockPos q = spot != null ? spot : DungeonLayout.cellCenter(quiz.mainTile());
        double back = AutoClearFeature.etherTicks(new net.minecraft.world.phys.Vec3(est[1], est[2], est[3]),
                net.minecraft.world.phys.Vec3.atBottomCenterOf(q.above()));
        boolean fits = est[0] + back + QUIZ_GAP_CLEAR_SPARE_TICKS <= left;
        LOGGER.info(String.format(Locale.US, "[AutoSecret] Quiz: %d tick(s) to the next question; clearing %s here ~%.0f"
                + " + back to the Quiz ~%.0f - %s", left, r.name(), est[0], back, fits ? "fits, clearing it now"
                : "does not fit"));
        if (!fits) {
            return false;
        }
        LOGGER.info("[AutoSecret] clear here: {} - between two Quiz answers, before he goes back", r.name());
        clearsDone.add(r.name());
        target = r.name();
        targetRoomId = r.room();
        status = "Clearing " + r.name() + " (Quiz gap)";
        clearFromHere();
        return true;
    }

    /** He stands on Auto Quiz's answer spot (or a block from it). */
    private static boolean atQuizSpot() {
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        Minecraft client = Minecraft.getInstance();
        return spot != null && client.player != null && client.player.blockPosition().below().distSqr(spot) <= 2;
    }

    /** The trip to the Quiz: onto Auto Quiz's answer spot once it is known, else into the room. */
    private static boolean goToQuiz(DungeonLayout layout, RoomStatus.Room quiz) {
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        target = quiz.name();
        targetRoomId = quiz.room();
        if (spot != null) {
            AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
            ClearExecutor.setExternalOwner(true);
            ClearExecutor.etherPathExact(spot, null);
            beginTravel(Trip.QUIZ);
            return true;
        }
        return pathToRoom(layout, quiz, Trip.QUIZ);
    }

    /**
     * The secret room to do before the next Quiz question opens: of the rooms Auto Secret would secret, the one with the
     * most unfound secrets (then the quickest) whose trip there, route and trip back to the Quiz all fit in {@code left}
     * ticks by {@link RoomTour}'s estimates. Null when none fits. The trips are also handed to RoomTour's search, so a
     * later decision has them searched.
     */
    private static RoomStatus.Room quizGapRoom(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                               Map<Integer, Integer> dist, RoomStatus.Room quiz, long left) {
        Minecraft client = Minecraft.getInstance();
        quizGapLoose = null;
        if (client.player == null) {
            return null;
        }
        RoomTour.Site quizSite = quizSite(quiz);
        if (quizSite == null) {
            return null;
        }
        // The Autopilot with the S+'s secrets in hand: a secret room is not worth the Quiz's wait (ap-quizfirst-filler-1130);
        // a clear or a door fills it instead.
        boolean trapsOnly = pilot && AutopilotScore.usefulSecrets(Autopilot.scoreState(layout, rooms)) <= 0;
        if (trapsOnly && rooms.stream().noneMatch(AutoSecretFeature::trapLeft)) {
            LOGGER.info("[AutoSecret] Quiz: {} tick(s) to question {} - no secret is still worth score, no secret room for it",
                    left, com.killer560.hub.puzzlesolvers.QuizState.nextQuestion());
            return null;
        }
        List<RoomTour.Site> sites = new ArrayList<>();
        List<RoomStatus.Room> cands = new ArrayList<>();
        int saved = savedRoom(layout, rooms);   // the Quiz is still to come, so the saved room waits
        for (RoomStatus.Room r : rooms) {
            if (!eligibleForSecrets(r) || trapsOnly && !trapLeft(r) || !dist.containsKey(r.room()) || r.room() == saved
                    || gapTheirs("SECRET:", r)) {
                continue;
            }
            Route route = RouteStore.getInstance().forRoom(r.name());
            if (route == null || route.startNode() == null) {
                continue;
            }
            // goSecret clears an unentered key room on the way first, a trip the round trip below does not count: the
            // 11-22 sim took Purple Flags at 138 ticks, cleared Mossy first and answered question 2 73 ticks late.
            RoomStatus.Room key = keyRoomFirst(layout, r);
            if (key != null) {
                LOGGER.info("[AutoSecret] Quiz: {} left out of the countdown - {} would be cleared first", r.name(), key.name());
                continue;
            }
            RoomTour.Site s = secretSite(layout, r, r.unfound(), Autopilot.keyOf(r));
            if (s != null) {
                sites.add(s);
                cands.add(r);
            }
        }
        if (sites.isEmpty()) {
            LOGGER.info("[AutoSecret] Quiz: {} tick(s) to question {} and no secret room left to fill them", left,
                    com.killer560.hub.puzzlesolvers.QuizState.nextQuestion());
            return null;
        }
        sites.add(quizSite);
        net.minecraft.world.phys.Vec3 from = client.player.position();
        if (!RoomTour.isBusy() && !RoomTour.fromReady(from, sites)) {
            RoomTour.request(from, sites, false, false, "the Quiz's cooldown");
        }
        RoomTour.Matrix m = RoomTour.matrix(from, sites, false, layout);
        int q = sites.size() - 1;
        double[] totals = new double[q];
        int[] unfound = new int[q];
        StringBuilder why = new StringBuilder();
        quizGapClear.clear();
        for (int i = 0; i < q; i++) {
            // A room still to clear is cleared in the same visit (acplay-1201, his 12-01 run 3: Quartz Knight, Withermancer
            // and Red Blue were secreted in the Quiz's gaps and visited again later for their clears): the trip there is
            // the clear's own (estimateClearOrGuess counts it), then the route from inside.
            double[] clear = quizGapClearCost(layout, cands.get(i), from);
            if (clear != null) {
                quizGapClear.add(cands.get(i).name());
            }
            double work = m.work()[i];
            double there = clear != null ? clear[0] : m.fromHere()[i];
            totals[i] = quizGapTotal(clear, m.fromHere()[i], work, m.between()[i][q]);
            unfound[i] = cands.get(i).unfound();
            why.append(String.format(Locale.US, "%s %s%.0f+%.0f+%.0f=%.0f%s; ", cands.get(i).name(), clear != null ? "clear " : "", there,
                    work, m.between()[i][q], totals[i], totals[i] + QUIZ_GAP_CLEAR_SPARE_TICKS <= left ? ""
                            : totals[i] + QUIZ_GAP_LOOSE_SPARE_TICKS <= left ? " (only without the spare)" : " (too long)"));
        }
        int pick = quizGapPick(totals, unfound, left, false);
        // The room he stands in (its clear just done by the gap) keeps its route now if it fits: never a second visit.
        for (int i = 0; i < q; i++) {
            if (cands.get(i).room() == layout.currentRoom() && totals[i] + QUIZ_GAP_CLEAR_SPARE_TICKS <= left) {
                pick = i;
            }
        }
        int loose = pick < 0 ? quizGapPick(totals, unfound, left, true) : -1;
        quizGapLoose = loose < 0 ? null : cands.get(loose);
        quizGapSlack = pick < 0 ? 0 : left - totals[pick];
        quizGapLooseTotal = loose < 0 ? 0 : totals[loose];
        LOGGER.info("[AutoSecret] Quiz: {} tick(s) until question {} opens; round trips (there + route + back): {}-> {}",
                left, com.killer560.hub.puzzlesolvers.QuizState.nextQuestion(), why, pick >= 0 ? cands.get(pick).name()
                        : loose >= 0 ? "none fits with the spare; " + cands.get(loose).name() + " if nothing else fills it"
                        : "none fits, waiting at the Quiz");
        return pick < 0 ? null : cands.get(pick);
    }

    /**
     * The unentered key room goSecret clears before {@code r}'s route (killer560, 2026-10-20: the warp to a start node must
     * not be the first entry into a room holding a key), when Auto Clear can take rooms; else null.
     */
    static RoomStatus.Room keyRoomFirst(DungeonLayout layout, RoomStatus.Room r) {
        int here = layout.currentRoom();
        int key = com.killer560.hub.autoclear.KeyRooms.mustNotWarpInto(layout, r.room()) ? r.room()
                : com.killer560.hub.autoclear.KeyRooms.unenteredKeyRoomOnTheWay(layout, here, r.room());
        if (key < 0 || key == here || !AutoSecretConfig.getInstance().isAutoClearRooms() || !AutoClearFeature.isAvailable()) {
            return null;
        }
        for (RoomStatus.Room k : RoomStatus.rooms()) {
            if (k.room() == key && needsClear(layout, k)) {
                return k;
            }
        }
        return null;
    }

    /** quizGapRoom's rooms whose round trip includes their clear: cleared first, the route follows on the next decision. */
    private static final Set<String> quizGapClear = new HashSet<>();

    /** The trip to {@code r} and its clear ({@link AutoClearFeature#estimateClearOrGuess}), when the Quiz gap clears it on
     *  the same visit: a mob room still to clear that Auto Clear can take (Party without Clear Room Before Secreting leaves
     *  route rooms' clears to the team). Null otherwise. */
    private static double[] quizGapClearCost(DungeonLayout layout, RoomStatus.Room r, net.minecraft.world.phys.Vec3 from) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        if (Autopilot.holdsWaitClears() || !needsClear(layout, r) || !AutoClearFeature.isAvailable() || !cfg.isAutoClearRooms()
                || cfg.getRunMode() == AutoSecretConfig.RunMode.PARTY && !cfg.isClearBeforeSecret()) {
            return null;
        }
        return AutoClearFeature.estimateClearOrGuess(from, r.name(), layout);
    }

    /** The Quiz gap's pick still to clear: cleared now, and its route is taken from inside on the next decision. */
    private static boolean quizGapClearsFirst(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist) {
        if (!quizGapClear.contains(r.name()) || !needsClear(layout, r)) {
            return false;
        }
        LOGGER.info("[AutoSecret] Quiz: {} is cleared on the same visit as its route", r.name());
        goClear(layout, r, dist, "Quiz gap: ");
        tellParty("CLEAR:" + Autopilot.keyOf(r));
        return true;
    }

    /** Spare a Quiz-gap route needs when nothing else fills the countdown: half the usual (1017 sim 11-22: an exact fit came back 22 late). */
    static final int QUIZ_GAP_LOOSE_SPARE_TICKS = QUIZ_GAP_CLEAR_SPARE_TICKS / 2;
    /** quizGapRoom's room that fits only with the smaller spare, else the least late one: taken when no clear or door fills the countdown either. */
    private static RoomStatus.Room quizGapLoose;
    /** {@link #quizGapLoose}'s round trip in ticks. */
    private static double quizGapLooseTotal;

    /** Ticks from where he stands to Auto Quiz's answer spot (0 when it is not known): going back sooner only means standing. */
    private static double quizTripBackTicks() {
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        return spot == null || p == null ? 0 : AutoClearFeature.etherTicks(p.position(),
                net.minecraft.world.phys.Vec3.atBottomCenterOf(spot.above())) + AutoClearFeature.ETHER_FIXED_TICKS;
    }

    /**
     * Which round trip fills a Quiz countdown of {@code left} ticks: of those that fit with {@link #QUIZ_GAP_CLEAR_SPARE_TICKS}
     * in hand, the most unfound secrets, then the quickest. {@code loose} (none fits so): the one closest to the countdown
     * that fits with {@link #QUIZ_GAP_LOOSE_SPARE_TICKS}, because such a route beats standing at the Quiz for the rest
     * of it (his 11-22 run: 94 left, Steps 79 "too long" for the spare, then 83 ticks stood there). -1 when none.
     */
    static int quizGapPick(double[] totals, int[] unfound, long left, boolean loose) {
        int best = -1;
        int shortest = -1;
        for (int i = 0; i < totals.length; i++) {
            if (shortest < 0 || totals[i] < totals[shortest]) {
                shortest = i;
            }
            if (loose ? totals[i] + QUIZ_GAP_LOOSE_SPARE_TICKS > left : totals[i] + QUIZ_GAP_CLEAR_SPARE_TICKS > left) {
                continue;
            }
            double d = Math.abs(totals[i] - left);
            boolean better = best < 0 || (loose ? d < Math.abs(totals[best] - left)
                    || d == Math.abs(totals[best] - left) && totals[i] < totals[best]
                    : unfound[i] > unfound[best] || unfound[i] == unfound[best] && totals[i] < totals[best]);
            if (better) {
                best = i;
            }
        }
        // quiz-early-1126 (killer560 11-23: "rather it get back a second late than a second early ... no time limit"):
        // with none in time, the least late route beats standing at the Quiz (decideQuiz takes it only while the stand it
        // saves is over a second: the countdown is longer than the trip back plus the 20-tick spare).
        return best >= 0 || !loose ? best : shortest;
    }

    /** For the testkit (1122-logic-quizgap-pick): {@link #quizGapPick} with his countdowns. */
    public static int quizGapPickForTest(double[] totals, int[] unfound, long left, boolean loose) {
        return quizGapPick(totals, unfound, left, loose);
    }

    /**
     * No secret room fits the countdown (acquiz2-1118, his 11-18 run: three countdowns of 176, 138 and 138 ticks stood at the
     * Quiz while Multicolored, a 25-tick clear next door, and others were uncleared): an uncleared mob room with no secrets
     * to route is cleared meanwhile when the trip, the clear (a room out of sight priced by
     * {@link AutoClearFeature#estimateClearOrGuess}) and the trip back fit in {@code left} with the spare in hand; the longest
     * that fits, else one up to {@link AutoClearFeature#QUIZ_GAP_LATE_TICKS} over, finished once started (never cut for the trip back). Re-decided after each clear, so
     * the countdown keeps being filled and he is back just in time.
     */
    private static boolean quizGapMobClear(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                           RoomStatus.Room quiz, long left) {
        Minecraft client = Minecraft.getInstance();
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        if (client.player == null || spot == null || !AutoClearFeature.isAvailable()
                || !AutoSecretConfig.getInstance().isAutoClearRooms()) {
            return false;
        }
        net.minecraft.world.phys.Vec3 back = net.minecraft.world.phys.Vec3.atBottomCenterOf(spot.above());
        if (left <= quizTripBackTicks()) {
            return false;   // the answer opens about as he would get there
        }
        RoomStatus.Room best = null;
        RoomStatus.Room late = null;
        RoomStatus.Room team = null;
        double bestTicks = 0;
        double teamOver = AutoClearFeature.QUIZ_GAP_LATE_TICKS;
        double lateBy = AutoClearFeature.QUIZ_GAP_LATE_TICKS;
        // No whole route fitted (quizGapRoom ran first), so a room with a secret route may still be cleared now: its
        // clear is score too, and standing at the Quiz is worth nothing (acplan-1121, audit S3). Party without Clear Room
        // Before Secreting leaves its route rooms' clears to the team, as before.
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        boolean routeRooms = cfg.getRunMode() != AutoSecretConfig.RunMode.PARTY || cfg.isClearBeforeSecret();
        for (RoomStatus.Room r : rooms) {
            if (r.room() == quiz.room() || !dist.containsKey(r.room()) || !gapClear(layout, r) || gapTheirs("CLEAR:", r)) {
                continue;
            }
            double[] est = AutoClearFeature.estimateClearOrGuess(client.player.position(), r.name(), layout);
            if (est == null) {
                continue;
            }
            double over = est[0] + AutoClearFeature.etherTicks(new net.minecraft.world.phys.Vec3(est[1], est[2], est[3]),
                    back) + QUIZ_GAP_CLEAR_SPARE_TICKS - left;
            if (!routeRooms && eligibleForSecrets(r) && RouteStore.getInstance().forRoom(r.name()) != null) {
                // The team's route room: only when no other room is left to clear meanwhile, cut short for the trip
                // back, rather than standing at the Quiz (his 'never late' and no idle; acplan2-1121 round 9: 83 ticks).
                if (over <= teamOver && (over <= 0 || left >= QUIZ_GAP_PART_MIN_LEFT)) {
                    team = r;
                    teamOver = over;
                }
                continue;
            }
            // One that does not fit whole is still started while the countdown holds real work time: the clear is cut when
            // only the trip back is left (tickQuizGapClear), so he is never late, and its dead mobs stay dead.
            if (over <= 0 && est[0] > bestTicks) {
                best = r;
                bestTicks = est[0];
            } else if (over > 0 && over <= lateBy && best == null && left >= QUIZ_GAP_PART_MIN_LEFT) {
                late = r;
                lateBy = over;
            }
        }
        RoomStatus.Room pick = best != null ? best : late != null ? late : team;
        if (pick == null) {
            return false;
        }
        LOGGER.info("[AutoSecret] Quiz: {} tick(s) until question {} opens; clearing {} meanwhile ({})", left,
                com.killer560.hub.puzzlesolvers.QuizState.nextQuestion(), pick.name(),
                pick == best || pick == team && teamOver <= 0 ? "back in time" : "finishing it before going back");
        com.killer560.hub.autoclear.ChestClearRule.returnNow(pick.name(), "it is cleared in the Quiz's countdown");
        goClear(layout, pick, dist, "Quiz gap: ");
        tellParty("CLEAR:" + Autopilot.keyOf(pick));
        return true;
    }

    /**
     * Nothing on this side fills the countdown and a Wither Key is in hand: the wither door with work behind it is opened
     * meanwhile when the trip there and back fits with the spare in hand, so the next decision can fill the rest beyond it
     * (acplan2-1121 round 10: 84 ticks stood before answer 3 with 13 rooms behind a door two rooms away).
     */
    private static boolean quizGapDoor(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                       long left) {
        Minecraft client = Minecraft.getInstance();
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        DoorPick pick = client.player == null || spot == null ? null : witherDoorPick(layout, rooms, dist, 0);
        if (pick == null) {
            return false;
        }
        if (!WitherDoorOpener.haveKey(client.player)) {
            // No key, but one lies in reach (a countdown room clear just dropped it): pick it up now, so the next
            // countdown can open the door instead of standing at the Quiz (quiz-tracker-combined-1127, return-pinned).
            com.killer560.hub.doorkeys.DungeonKeys.Dropped k = lyingWitherKey(client, layout, dist);
            if (k == null) {
                return false;
            }
            net.minecraft.world.phys.Vec3 at = new net.minecraft.world.phys.Vec3(k.x(), k.y(), k.z());
            double trip = AutoClearFeature.etherTicks(client.player.position(), at) + AutoClearFeature.etherTicks(at,
                    net.minecraft.world.phys.Vec3.atBottomCenterOf(spot.above())) + 2 * AutoClearFeature.ETHER_FIXED_TICKS;
            if (trip + QUIZ_GAP_CLEAR_SPARE_TICKS > left) {
                return false;
            }
            LOGGER.info(String.format(Locale.US, "[AutoSecret] Quiz: %d tick(s) until question %d opens; picking up Wither Key"
                    + " #%d meanwhile (for the door at cell %d, ~%.0f ticks there and back)", left,
                    com.killer560.hub.puzzlesolvers.QuizState.nextQuestion(), k.id(), pick.cell(), trip));
            goKey(k, "a Quiz countdown: the key for the wither door");
            return true;
        }
        net.minecraft.world.phys.Vec3 door = net.minecraft.world.phys.Vec3.atBottomCenterOf(
                DungeonMapPathfinder.getDoorPos(layout, layout.currentRoom(), pick.cell()));
        double trip = AutoClearFeature.etherTicks(client.player.position(), door) + AutoClearFeature.etherTicks(door,
                net.minecraft.world.phys.Vec3.atBottomCenterOf(spot.above())) + 2 * AutoClearFeature.ETHER_FIXED_TICKS;
        if (trip + QUIZ_GAP_CLEAR_SPARE_TICKS > left) {
            return false;
        }
        LOGGER.info(String.format(Locale.US, "[AutoSecret] Quiz: %d tick(s) until question %d opens; opening the wither door at"
                + " cell %d meanwhile (%s beyond it, ~%.0f ticks there and back)", left,
                com.killer560.hub.puzzlesolvers.QuizState.nextQuestion(), pick.cell(), pick.what(), trip));
        goToDoor(layout, pick.cell(), false, null);
        return true;
    }

    /** The Quiz as a trip's end: Auto Quiz's answer spot (exact), else a landing in its tile. */
    private static RoomTour.Site quizSite(RoomStatus.Room quiz) {
        BlockPos spot = AutoPuzzlesFeature.quizAnswerSpot();
        if (spot != null) {
            return new RoomTour.Site("Quiz", spot, -1, true, net.minecraft.world.phys.Vec3.atBottomCenterOf(spot.above()),
                    0, 0);
        }
        BlockPos centre = DungeonLayout.cellCenter(quiz.mainTile());
        BlockPos land = com.killer560.hub.livemap.autoclear.TeleportUtils.etherwarpableInTile(centre,
                net.minecraft.world.phys.Vec3.atCenterOf(centre));
        return land == null ? null : new RoomTour.Site("Quiz", land, quiz.mainTile(), false,
                net.minecraft.world.phys.Vec3.atBottomCenterOf(land.above()), 0, 0);
    }

    /** {@link com.killer560.hub.puzzlesolvers.QuizState#answeredCount()} and whether Oruo had begun, when the wait began. */
    private static int quizWaitAnswered;
    private static boolean quizWaitStarted;
    private static long quizWaitLag;
    /** The last Quiz wait was decided with work still reachable (a room to clear or secret, or a door a held key opens). */
    private static boolean quizWorkLeft;
    /** Ticks at the Quiz waiting for its cooldown with work still reachable, this run (for the testkit's idle bound). */
    private static int quizIdleTicks;
    /** The same by countdown: [0] before the first answer, [1] the second, [2] the third. */
    private static final int[] QUIZ_IDLE_BY_QUESTION = new int[3];
    /** {@link RoomTour#finished()} when the wait began: new trip costs re-decide it. */
    private static int quizWaitSearches;
    /**
     * While he waits at the Quiz with this much of the countdown left, the wait is decided again every
     * {@link #QUIZ_RECHECK_TICKS} (or {@link #QUIZ_RECHECK_SOONEST} after new trip costs came in): the decision that sent
     * him back was made on estimates, and the searches that would have sent him out again landed after he arrived (his
     * 11-21 run: back with about 9 s left, then stood there). Less than a trip out, any work and the trip back never fits.
     */
    private static final int QUIZ_RECHECK_MIN_LEFT = 2 * (int) RoomTour.TRIP_FIXED_TICKS + QUIZ_GAP_CLEAR_SPARE_TICKS;
    private static final int QUIZ_RECHECK_TICKS = 40;
    private static final int QUIZ_RECHECK_SOONEST = 10;
    /** Without Oruo's first line this long after walking in (his logs: 0-1 s), the start is tried again. */
    private static final int QUIZ_START_WAIT_TICKS = 5 * 20;
    /** Oruo began 0-1 s after he walked in (his logs): this long off the answer spot without him, it warps onto it. */
    private static final int QUIZ_SPOT_GRACE_TICKS = 20;
    private static final int MAX_QUIZ_SPOT_HOPS = 2;
    private static int quizSpotHops;

    private static void beginQuizWait() {
        target = "Quiz";
        quizWaitAnswered = com.killer560.hub.puzzlesolvers.QuizState.answeredCount();
        quizWaitStarted = com.killer560.hub.puzzlesolvers.QuizState.started();
        quizWaitLag = com.killer560.hub.util.ServerLag.mark();
        quizWaitSearches = RoomTour.finished();
        status = "At the Quiz: " + com.killer560.hub.puzzlesolvers.QuizState.describe();
        LOGGER.info("[AutoSecret] at the Quiz ({})", com.killer560.hub.puzzlesolvers.QuizState.describe());
        setPhase(Phase.QUIZ);
    }

    /** Oruo began, or an answer counted, since this wait at the Quiz began: there is a next thing to go to. */
    private static boolean quizMovedOn() {
        return !quizWaitStarted && com.killer560.hub.puzzlesolvers.QuizState.started()
                || com.killer560.hub.puzzlesolvers.QuizState.done()
                || com.killer560.hub.puzzlesolvers.QuizState.answeredCount() > quizWaitAnswered;
    }

    /**
     * At the Quiz: Auto Quiz answers. The next decision comes on the line that changes things - Oruo beginning as he walks
     * in (go and do Ice Fill), an answer counting (go and do a room) or the last answer.
     */
    private static void tickQuiz() {
        status = "At the Quiz: " + com.killer560.hub.puzzlesolvers.QuizState.describe();
        if (!quizWaitStarted && com.killer560.hub.puzzlesolvers.QuizState.started()) {
            LOGGER.info("[AutoSecret] Quiz: Oruo began after {} tick(s) here - {}", phaseTicks,
                    com.killer560.hub.puzzlesolvers.QuizState.describe());
            setPhase(Phase.DECIDE);
            return;
        }
        if (com.killer560.hub.puzzlesolvers.QuizState.done()
                || com.killer560.hub.puzzlesolvers.QuizState.answeredCount() > quizWaitAnswered) {
            LOGGER.info("[AutoSecret] Quiz: {} after {} tick(s) here", com.killer560.hub.puzzlesolvers.QuizState.done()
                    ? "every question answered" : "question " + com.killer560.hub.puzzlesolvers.QuizState.answeredCount()
                    + " answered", phaseTicks);
            setPhase(Phase.DECIDE);
            return;
        }
        RoomStatus.Room r = roomNamed("Quiz");
        if (r != null && (r.failed() || r.cleared())) {
            LOGGER.info("[AutoSecret] Quiz: the map shows it {} - carrying on", r.failed() ? "failed" : "done");
            setPhase(Phase.DECIDE);
            return;
        }
        if (com.killer560.hub.puzzlesolvers.QuizState.awaitingAnswer()
                && !com.killer560.hub.puzzlesolvers.QuizState.answerable() && quizWorkLeft) {
            quizIdleTicks++;
            QUIZ_IDLE_BY_QUESTION[Math.min(2, com.killer560.hub.puzzlesolvers.QuizState.answeredCount())]++;
        }
        if (quizWaitStarted && AutoSecretConfig.getInstance().leavesQuiz()
                && com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable() > QUIZ_RECHECK_MIN_LEFT
                && (phaseTicks >= QUIZ_RECHECK_TICKS
                || phaseTicks >= QUIZ_RECHECK_SOONEST && RoomTour.finished() != quizWaitSearches)) {
            setPhase(Phase.DECIDE);
            return;
        }
        if (!quizWaitStarted && phaseTicks >= QUIZ_SPOT_GRACE_TICKS && quizSpotHops < MAX_QUIZ_SPOT_HOPS && !atQuizSpot()
                && AutoPuzzlesFeature.quizAnswerSpot() != null) {
            // In the room but off the answer spot, and Oruo silent (his 11-29 17:05 F7: the walk-in went before the spot was
            // known, stopped 2.5 blocks inside the room's edge, Oruo never began, and the retry only waited again there):
            // onto the spot, in the room's middle, which is a fresh walk-in and where the answers are pressed anyway.
            RoomStatus.Room quiz = roomNamed("Quiz");
            if (quiz != null) {
                quizSpotHops++;
                LOGGER.info("[AutoSecret] Quiz: Oruo has not begun after {} tick(s) here, off the answer spot - warping onto it",
                        phaseTicks);
                goToQuiz(DungeonLayout.capture(), quiz);
                return;
            }
        }
        if (!quizWaitStarted && phaseTicks > QUIZ_START_WAIT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(quizWaitLag)) {
            LOGGER.info("[AutoSecret] Quiz: Oruo has not begun in {} s here - trying again", QUIZ_START_WAIT_TICKS / 20);
            setPhase(Phase.DECIDE);
        }
    }

    /** For the testkit: ticks this run stood at the Quiz waiting out a cooldown. */
    public static int quizIdleTicks() {
        return quizIdleTicks;
    }

    /** For the testkit: {@link #quizIdleTicks()} by countdown (before answers 1, 2 and 3). */
    public static int[] quizIdleByQuestion() {
        return QUIZ_IDLE_BY_QUESTION.clone();
    }

    /**
     * Before secreting: every uncleared room the Insta Clear tracker has a KNOWN entry for (only an entry
     * {@link InstaClearTracker#knownToInstaClear} says works - never a guess). Each known key carries its own landing
     * ({@link InstaClearTracker#realLandingFor}); the from-room is the near room (one or two rooms off) whose
     * {@link InstaClearTracker#entryKeyFor} gives that same key back. Getting to the from-room is a map trip; the last
     * warp is planned by the map's planner from there, which normally goes straight in. Each room is tried once a run.
     */
    private static boolean decideInstaClear(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                            int here) {
        if (!AutoSecretConfig.getInstance().isInstaClear()) {
            return false;
        }
        for (RoomStatus.Room r : rooms) {
            if (r.cleared() || "Unknown".equals(r.name()) || instaTried.contains(r.name())
                    || r.isType("PUZZLE") || r.isType("TRAP") || r.isType("BLOOD") || r.isType("ENTRANCE")
                    || r.isType("FAIRY")) {
                continue;
            }
            // A room the map already shows is no insta clear attempt (instaclear-pick-1127: its kill visits no longer
            // count against an entry, so they must not be tried as one either).
            if (InstaClearTracker.knownEntries(r.name()).isEmpty()
                    || !com.killer560.hub.dungeon.SimHooks.isActive() && !Autopilot.unshown(layout, r)) {
                continue;
            }
            com.killer560.hub.autoclear.KeyRooms.Guard guard = com.killer560.hub.autoclear.KeyRooms.guardOf(layout, r.room());
            if (guard != null) {
                // killer560, 2026-10-20: "Any room before a wither door is insta cleared, then you can no longer get a
                // wither key." Its key drops at its last starred death, so it is cleared by its mobs (Auto Clear) instead.
                if (instaKeySaid.add(r.name() + "|" + guard.door())) {
                    LOGGER.info("[InstaClear] skipped {}: it {} - an insta clear would lose the key", r.name(),
                            com.killer560.hub.autoclear.KeyRooms.describe(guard));
                }
                continue;
            }
            // The target needs no door path (the warp goes over the wall, so a room behind a closed door is the usual
            // target, acplan-insta-warptile-fix-1126); only the room warped FROM must be reachable.
            // Each known key names its own landing (realLandingFor) and the map tile he warped from; the from-room is
            // whichever reachable room sits on that tile, so the key compared is the tracker's own, built its way. The
            // warp goes over the wall, so no door path between the two rooms is needed, and a room the map has not
            // named yet ("Unknown") is as good a place to warp from (acplan-1121: every known entry in his 11-21 runs
            // read "none matched", because the old 1-2 door-step filter and the name lookup threw the right room out).
            for (String known : InstaClearTracker.knownEntries(r.name())) {
                BlockPos landing = InstaClearTracker.realLandingFor(r.name(), known);
                if (landing == null) {
                    continue; // a walk-in entry: needs a door, and Auto Secret only warps
                }
                for (RoomStatus.Room f : rooms) {
                    if (f.room() == r.room() || !dist.containsKey(f.room())) {
                        continue;
                    }
                    String key = InstaClearTracker.entryKeyFor(layout, r.name(), landing, f.room());
                    if (!known.equals(key) || !InstaClearTracker.knownToInstaClear(r.name(), key)) {
                        continue;
                    }
                    instaTried.add(r.name());
                    LOGGER.info("[AutoSecret] insta clear {}: entry {} (land {} from {})", r.name(), key, landing, f.name());
                    note(ModChat.text("Insta clearing "), ModChat.value(r.name()), ModChat.dim(" from " + f.name()));
                    instaLanding = landing;
                    instaFrom = f.name();
                    target = r.name();
                    targetRoomId = r.room();
                    return f.room() == here ? etherPathTo(landing, Trip.INSTA_INTO) : pathToRoom(layout, f, Trip.INSTA_FROM);
                }
            }
            if (instaKeySaid.add("miss|" + r.name())) {
                LOGGER.info("[AutoSecret] insta clear {}: {} known entr(ies), no reachable room on their warp tiles yet",
                        r.name(), InstaClearTracker.knownEntries(r.name()).size());
            }
        }
        return false;
    }

    private static boolean decideSecrets(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        List<RoomStatus.Room> open = new ArrayList<>();
        List<RoomStatus.Room> blocked = new ArrayList<>();
        heldPreBlood = null;
        int preBlood = savedRoom(layout, rooms);
        RoomStatus.Room preBloodRoom = null;
        for (RoomStatus.Room r : rooms) {
            if (!eligibleForSecrets(r)) {
                continue;
            }
            if (r.room() == preBlood) {
                preBloodRoom = r;
                continue;
            }
            (dist.containsKey(r.room()) ? open : blocked).add(r);
        }
        // The saved room joins the lists only once no other room with secrets is left, open or behind a door. Until then the
        // endgame alone takes it, when nothing but a wait at a door is left (decideEndgame).
        if (preBloodRoom != null) {
            if (open.isEmpty() && blocked.isEmpty()) {
                (dist.containsKey(preBloodRoom.room()) ? open : blocked).add(preBloodRoom);
            } else {
                heldPreBlood = preBloodRoom;
                if (!preBloodRoom.name().equals(preBloodSaid)) {
                    preBloodSaid = preBloodRoom.name();
                    LOGGER.info("[AutoSecret] {} is the room in front of the blood door - held until it is the last room"
                            + " with secrets ({} open, {} behind a door before it)", preBloodRoom.name(), open.size(),
                            blocked.size());
                }
            }
        }
        open.sort(Comparator.comparingInt((RoomStatus.Room r) -> -r.unfound()).thenComparingInt(r -> dist.get(r.room())));
        String blockedText = describe(blocked);
        // A room with no route is said once and left out, as goSecret does when it comes to one.
        List<RoomStatus.Room> routed = new ArrayList<>();
        for (RoomStatus.Room r : open) {
            Route route = RouteStore.getInstance().forRoom(r.name());
            if (route == null || route.startNode() == null) {
                goSecret(layout, r, dist, describe(open), blockedText);
            } else {
                routed.add(r);
            }
        }
        routed = skipUnneeded(layout, rooms, routed);
        // Fastest Total: the rooms with nothing left but a clear are stops on the same tour (not the endgame's, one by
        // one once every secret is done) - while there are secrets left to tour; after that the endgame clears them.
        List<RoomStatus.Room> clearOnly = routed.isEmpty() ? List.of() : clearOnlyRooms(layout, rooms, dist, routed);
        List<Stop> order = tourOrder(layout, routed, clearOnly);
        if (order == null) {
            return true;   // the trips from here are being searched (a few ticks at most)
        }
        List<RoomStatus.Room> secretOrder = new ArrayList<>();
        for (Stop s : order) {
            if (!s.clear()) {
                secretOrder.add(s.room());
            }
        }
        // The Progress HUD shows the tour order it will actually take, then the rooms behind shut doors and the held room
        // in front of blood (autopilot-tracker-alldoors-1126: every room still planned, timed with the doors).
        List<RoomStatus.Room> after = new ArrayList<>(blocked);
        if (heldPreBlood != null) {
            after.add(heldPreBlood);
        }
        publishPlan(secretOrder, after, layout, dist);
        for (Stop s : order) {
            if (s.clear()) {
                goClear(layout, s.room(), dist, "clear stop (its turn on the tour, Fastest Total): ");
                return true;
            }
            if (decideClearFirst(layout, s.room()) || goSecret(layout, s.room(), dist, describe(open), blockedText)) {
                return true;
            }
        }
        // Secret rooms behind a closed door are NOT waited on here (killer560, 2026-10-06: never wait at a door
        // while there is anything else useful to do) - the endgame does the useful things first, then the door.
        blockedSecrets = blocked.isEmpty() ? null : blockedText;
        return false;
    }

    /**
     * The rooms it will secret, in the order it will try them, for the Auto Routes Progress HUD
     * ({@link com.killer560.hub.autoroutes.RunPlan}): the open rooms {@link #decideSecrets} just sorted, minus any with no
     * recorded route (it skips those), then {@code after} (behind a shut door, or held to the last) with the wither doors'
     * time added. Rooms done = those it has finished that have a route.
     */
    private static void publishPlan(List<RoomStatus.Room> open, List<RoomStatus.Room> after, DungeonLayout layout,
                                    Map<Integer, Integer> dist) {
        List<String> names = new ArrayList<>();
        // The time it all takes (killer560, 2026-10-18: "an estimated time till completion that counts down"): in tour
        // order, the etherwarp trip from where he is (then from room to room) as Autopilot and Auto Clear price one, and
        // each route as RouteTimes prices it.
        double eta = 0.0;
        Minecraft client = Minecraft.getInstance();
        net.minecraft.world.phys.Vec3 at = client.player == null ? null : client.player.position();
        List<Integer> behind = new ArrayList<>();
        List<RoomStatus.Room> all = new ArrayList<>(open);
        all.addAll(after);
        for (RoomStatus.Room r : all) {
            Route route = RouteStore.getInstance().forRoom(r.name());
            if (route != null && route.startNode() != null) {
                names.add(r.name());
                if (!dist.containsKey(r.room())) {
                    behind.add(r.room());
                }
                net.minecraft.core.BlockPos c = com.killer560.hub.livemap.DungeonLayout.cellCenter(r.mainTile());
                net.minecraft.world.phys.Vec3 centre = new net.minecraft.world.phys.Vec3(c.getX() + 0.5, c.getY(), c.getZ() + 0.5);
                if (at != null) {
                    double dx = at.x - centre.x;
                    double dz = at.z - centre.z;
                    int steps = names.size() == 1 ? dist.getOrDefault(r.room(), 1) : 1;
                    eta += com.killer560.hub.autoroutes.RunPlan.tripSeconds(Math.sqrt(dx * dx + dz * dz), steps);
                }
                eta += com.killer560.hub.autoroutes.RouteTimes.seconds(route);
                at = centre;
            }
        }
        eta += com.killer560.hub.autoclear.AutoClearFeature.witherDoorSeconds(client, layout, behind);
        int done = 0;
        for (String s : secreted) {
            if (RouteStore.getInstance().forRoom(s) != null) {
                done++;
            }
        }
        com.killer560.hub.autoroutes.RunPlan.publish(com.killer560.hub.autoroutes.RunPlan.Source.AUTO_SECRET, names, null,
                done, client.player == null ? Double.NaN : eta);
    }

    /**
     * The rooms in the order to secret them (killer560, 2026-10-15: "focus more on not etherwarping all the way across
     * the map"): {@link TourPlanner} over the Interactive Map's real trip costs between them ({@link RoomTour}), each
     * room worth its unfound secrets. Null while the trips from here are still being searched (at most
     * {@link #TOUR_WAIT_TICKS}; a trip planned ahead from here is taken at once).
     */
    /** One stop of Auto Secret's tour: a room's secrets (its route), or - Fastest Total - a room's clear alone. */
    record Stop(RoomStatus.Room room, boolean clear) {
    }

    private static List<Stop> stops(List<RoomStatus.Room> rooms, boolean clear) {
        List<Stop> out = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            out.add(new Stop(r, clear));
        }
        return out;
    }

    private static List<Stop> tourOrder(DungeonLayout layout, List<RoomStatus.Room> routed, List<RoomStatus.Room> clearOnly) {
        Minecraft client = Minecraft.getInstance();
        if (routed.size() + clearOnly.size() <= 1 || client.player == null) {
            tourWaitTicks = 0;
            List<Stop> out = stops(pendingFirst(routed), false);
            out.addAll(stops(clearOnly, true));
            return out;
        }
        List<RoomTour.Site> sites = new ArrayList<>();
        List<Stop> withSite = new ArrayList<>();
        List<Stop> rest = new ArrayList<>();
        // Ice Fill held for the Quiz (Autopilot.iceFillWaitsForQuiz) goes last, out of the search (acplan-mw-1203: his 12-03
        // tour put it 2nd, "Gold > Ice Fill", an order the executor then refused).
        boolean iceHeld = Autopilot.iceFillWaitsForQuiz(RoomStatus.rooms(), pilot);
        List<Stop> held = new ArrayList<>();
        for (RoomStatus.Room r : routed) {
            if (iceHeld && "Ice Fill".equals(r.name())) {
                held.add(new Stop(r, false));
                continue;
            }
            RoomTour.Site s = secretSite(layout, r, r.unfound(), Autopilot.keyOf(r));
            if (s == null) {
                rest.add(new Stop(r, false));
            } else {
                sites.add(new RoomTour.Site(s.key(), s.arrive(), s.tile(), s.exact(), s.leave(), s.weight(), 0));
                withSite.add(new Stop(r, false));
            }
        }
        for (RoomStatus.Room r : clearOnly) {
            BlockPos c = DungeonLayout.cellCenter(r.mainTile());
            sites.add(new RoomTour.Site(CLEAR_KEY + Autopilot.keyOf(r), c, r.mainTile(), false,
                    net.minecraft.world.phys.Vec3.atBottomCenterOf(c), 0, 0));
            withSite.add(new Stop(r, true));
        }
        if (pendingSecret != null) {
            // The second half of a room it cleared first (decideClearFirst): its route now, whatever the tour says.
            for (int i = 0; i < withSite.size(); i++) {
                Stop s = withSite.get(i);
                if (!s.clear() && s.room().name().equals(pendingSecret)) {
                    LOGGER.info("[AutoSecret] {}: cleared first - its route goes now", pendingSecret);
                    List<Stop> out = new ArrayList<>();
                    out.add(s);
                    for (Stop o : withSite) {
                        if (o != s) {
                            out.add(o);
                        }
                    }
                    out.addAll(rest);
                    out.addAll(held);
                    return out;
                }
            }
            pendingSecret = null;
        }
        net.minecraft.world.phys.Vec3 from = client.player.position();
        String ahead = RoomTour.aheadPick(from);
        if (ahead == null && !RoomTour.fromReady(from, sites)) {
            if (tourWaitTicks == 0) {
                RoomTour.request(from, sites, false, true, "deciding from here");
            }
            // Worth a few ticks only once the floor graph is warm (its searches are milliseconds then); before that the
            // straight-line estimate decides at once.
            if (com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.graphWarm() && tourWaitTicks++ < TOUR_WAIT_TICKS) {
                status = "Working out the room order";
                return null;
            }
        }
        tourWaitTicks = 0;
        RoomTour.Matrix m = RoomTour.matrix(from, sites, true, layout);
        // The best order the search has found so far: at the first decision the nearest room next improved by moves, while the
        // search (no time limit) goes on in the background; every later decision takes whatever better order it has found by then.
        RoomTour.Choice choice = RoomTour.secretOrder(m, sites);
        int[] idx = choice.order().clone();
        String aheadNote = "";
        if (ahead != null) {
            // Planned ahead from here with every trip searched: that pick's trip is already waiting. It is left
            // only for an order the search has since found with strictly less travel.
            for (int k = 0; k < idx.length; k++) {
                if (sites.get(idx[k]).key().equals(ahead) && k > 0) {
                    int[] aheadFirst = idx.clone();
                    int v = aheadFirst[k];
                    System.arraycopy(aheadFirst, 0, aheadFirst, 1, k);
                    aheadFirst[0] = v;
                    double tBest = TourPlanner.travel(idx, m.fromHere(), m.between());
                    double tAhead = TourPlanner.travel(aheadFirst, m.fromHere(), m.between());
                    if (tBest < tAhead - 1e-9) {
                        aheadNote = String.format(Locale.US, " | planned ahead: %s, left for the search's better order"
                                + " (%.0f ticks against %.0f)", ahead, tBest, tAhead);
                    } else {
                        idx = aheadFirst;
                    }
                    break;
                }
            }
            if (aheadNote.isEmpty()) {
                aheadNote = " | planned ahead: " + ahead;
            }
        }
        LOGGER.info("[AutoSecret] room order (least travel): {} | travel {} ticks, {} ({}); {}{}",
                RoomTour.describe(sites, idx), Math.round(TourPlanner.travel(idx, m.fromHere(), m.between())),
                choice.proven() ? "proven optimal" : "not proven yet", choice.method(),
                RoomTour.compare(m, idx, RoomTour.byWeight(m), "most unfound first"), aheadNote);
        List<Stop> out = new ArrayList<>();
        for (int i : idx) {
            out.add(withSite.get(i));
        }
        out.addAll(rest);
        out.addAll(held);
        logPlan(layout, from, out, sites, idx, withSite);
        return out;
    }

    /** A clear-only stop's site key: the room's key with this in front (never a room's own key). */
    private static final String CLEAR_KEY = "clear:";

    /** The room cleared first whose route must go next (Fastest Total), or null. */
    private static String pendingSecret;

    private static List<RoomStatus.Room> pendingFirst(List<RoomStatus.Room> routed) {
        if (pendingSecret == null) {
            return routed;
        }
        List<RoomStatus.Room> out = new ArrayList<>();
        for (RoomStatus.Room r : routed) {
            if (r.name().equals(pendingSecret)) {
                out.add(0, r);
            } else {
                out.add(r);
            }
        }
        if (out.isEmpty() || !out.get(0).name().equals(pendingSecret)) {
            pendingSecret = null;
        }
        return out;
    }

    /**
     * The Room Plan is Fastest Total and Auto Clear can take rooms (killer560, 2026-10-19: "It doesn't need to clear a room
     * first or secret it first; it can do either, or skip secreting a room it deems slow to secret in exchange for
     * clearing or secreting other rooms, so it can get 300 faster").
     */
    private static boolean fastestTotal() {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        return cfg.getRoomPlan() == AutoSecretConfig.RoomPlan.FASTEST_TOTAL && cfg.isAutoClearRooms()
                && AutoClearFeature.isAvailable();
    }

    /** A mob room the map shows uncleared that Auto Clear has not been sent to this run. */
    private static boolean needsClear(DungeonLayout layout, RoomStatus.Room r) {
        return !clearedForUs(layout, r) && !"Unknown".equals(r.name()) && !clearsDone.contains(r.name())
                && !r.isType("PUZZLE") && !r.isType("TRAP") && !r.isType("BLOOD") && !r.isType("ENTRANCE")
                && !r.isType("FAIRY") && AutoClearFeature.isMobRoom(layout, r.room());
    }

    /**
     * Cleared as far as Auto Secret is concerned: on the map, or by killer560's chest rule (its secret chest grabbed under
     * Auto Clear or Auto Secret a few seconds ago, and not yet 30 s without the map agreeing - autoclear/ChestClearRule).
     */
    private static boolean clearedForUs(DungeonLayout layout, RoomStatus.Room r) {
        return r.cleared() || com.killer560.hub.autoclear.ChestClearRule.clearedInItsEyes(layout, r.room());
    }

    /** The map is read and no mob room is left to clear: Sell When Nearly Full starts no sale from here on. */
    static boolean fullClearDone() {
        return RoomStatus.rooms().stream().anyMatch(r -> !"Unknown".equals(r.name())) && !unclearedMobRoomLeft();
    }

    /**
     * A clear is under way (the trip to it or Auto Clear itself), or a mob room the map shows uncleared is left that Auto
     * Clear has not given up on. One it was already sent to counts: the trip to the last room is when every secret tends
     * to be found, and stopping then left that room uncleared (8 sim floors, 2026-10-20: 7 of them).
     */
    private static boolean unclearedMobRoomLeft() {
        if (phase == Phase.AUTO_CLEAR || phase == Phase.TRAVEL && trip == Trip.CLEAR) {
            return true;
        }
        DungeonLayout layout = DungeonLayout.capture();
        for (RoomStatus.Room r : RoomStatus.rooms()) {
            if (!clearedForUs(layout, r) && !"Unknown".equals(r.name()) && !r.isType("PUZZLE") && !r.isType("TRAP")
                    && !r.isType("BLOOD") && !r.isType("ENTRANCE") && !r.isType("FAIRY")
                    && AutoClearFeature.isMobRoom(layout, r.room()) && !clearsDone.contains(r.name())) {
                return true;
            }
        }
        return false;
    }

    /**
     * A puzzle the endgame would still go to ({@link #decideEndgame}'s own test: not done or failed on the map, not
     * already tried this run), or one it is on its way to or waiting at now.
     */
    private static boolean unfinishedPuzzleLeft() {
        if (phase == Phase.PUZZLE_WAIT || phase == Phase.TRAVEL && trip == Trip.PUZZLE) {
            return true;
        }
        for (RoomStatus.Room r : RoomStatus.rooms()) {
            if (r.isType("PUZZLE") && !r.cleared() && !r.failed() && !"Unknown".equals(r.name())
                    && !puzzlesDone.contains(r.name())) {
                return true;
            }
        }
        return false;
    }

    /** Its secrets are still to take through its route (it has one, and unfound secrets, and it is not skipped). */
    private static boolean secretsPending(RoomStatus.Room r) {
        if (!eligibleForSecrets(r) || skippedSecrets.contains(r.name())) {
            return false;
        }
        Route route = RouteStore.getInstance().forRoom(r.name());
        return route != null && route.startNode() != null;
    }

    /**
     * Fastest Total: the room he stands in, once its secrets are done with (its route ran, it has none to take, or they
     * are not needed), is cleared before he leaves it - the trip back into it later is what this saves. A finished
     * route's last-node wait (its last secrets registering) runs first. @return true when it is clearing it (or waiting
     * to)
     */
    private static boolean decideClearHere(DungeonLayout layout, List<RoomStatus.Room> rooms, int here) {
        if (here < 0 || !fastestTotal()) {
            return false;
        }
        RoomStatus.Room r = null;
        for (RoomStatus.Room x : rooms) {
            if (x.room() == here) {
                r = x;
            }
        }
        if (r == null || !needsClear(layout, r) || secretsPending(r)) {
            return false;
        }
        if (leaveWaitRoom != null) {
            status = "Waiting for the last secrets of " + leaveWaitRoom + ", then clearing " + r.name();
            return true;
        }
        LOGGER.info("[AutoSecret] clear here: {} - {}, so Auto Clear clears it before he leaves (no trip back into it)",
                r.name(), secreted.contains(r.name()) ? "its route is done" : skippedSecrets.contains(r.name())
                        ? "its secrets are not needed" : "it has no secrets to route");
        clearsDone.add(r.name());
        target = r.name();
        targetRoomId = r.room();
        status = "Clearing " + r.name();
        note(ModChat.text("Clearing "), ModChat.value(r.name()));
        clearFromHere();
        return true;
    }

    /** Fastest Total: a clear this much cheaper by the estimate than the route-first order is worth going first. */
    static final double CLEAR_FIRST_MARGIN_TICKS = 4.0;

    /**
     * Fastest Total, before going to {@code r}'s route: secrets first (the route, then the clear from where it ends) or
     * the clear first (from here, then the trip to the start node), by {@link AutoClearFeature#estimateClear} over the
     * room's starred mobs in sight. Mobs not in sight yet: secrets first. Logged either way. @return true when it is
     * clearing first
     */
    private static boolean decideClearFirst(DungeonLayout layout, RoomStatus.Room r) {
        Minecraft client = Minecraft.getInstance();
        if (!fastestTotal() || client.player == null || !needsClear(layout, r) || r.name().equals(pendingSecret)) {
            return false;
        }
        AutoRoutesFeature.RoomRoute rr = AutoRoutesFeature.roomRoute(layout, r.room());
        BlockPos goal = rr == null ? null : rr.goal();
        net.minecraft.world.phys.Vec3 end = rr == null ? null : rr.predictedEnd();
        if (goal == null || end == null) {
            return false;
        }
        net.minecraft.world.phys.Vec3 here = client.player.position();
        net.minecraft.world.phys.Vec3 start = net.minecraft.world.phys.Vec3.atBottomCenterOf(goal.above());
        double[] fromHere = AutoClearFeature.estimateClear(here, r.name());
        double[] fromEnd = AutoClearFeature.estimateClear(end, r.name());
        if (fromHere == null || fromEnd == null) {
            if (planSaid.add("first:" + r.name())) {
                LOGGER.info("[AutoSecret] plan for {}: secrets first - its starred mobs are not in sight to price a clear"
                        + " first", r.name());
            }
            return false;
        }
        double toStart = AutoClearFeature.etherTicks(here, start);
        double secretFirst = toStart + fromEnd[0];
        net.minecraft.world.phys.Vec3 clearEnd = new net.minecraft.world.phys.Vec3(fromHere[1], fromHere[2], fromHere[3]);
        double clearFirst = fromHere[0] + AutoClearFeature.etherTicks(clearEnd, start);
        boolean first = clearFirst + CLEAR_FIRST_MARGIN_TICKS < secretFirst;
        LOGGER.info(String.format(Locale.US, "[AutoSecret] plan for %s (%d mob(s) in sight): %s - clear first ~%.0f ticks"
                        + " (clear from here %.0f + trip to the start node %.0f) vs secrets first ~%.0f (trip to the start"
                        + " node %.0f + clear from the route's end %.0f), the route itself the same either way", r.name(),
                (int) fromHere[4], first ? "CLEAR FIRST" : "secrets first", clearFirst, fromHere[0], clearFirst - fromHere[0],
                secretFirst, toStart, fromEnd[0]));
        if (!first) {
            return false;
        }
        LOGGER.info("[AutoSecret] clear first: {} - Auto Clear, then its route", r.name());
        pendingSecret = r.name();
        clearsDone.add(r.name());
        target = r.name();
        targetRoomId = r.room();
        status = "Clearing " + r.name() + " first";
        note(ModChat.text("Clearing "), ModChat.value(r.name()), ModChat.dim(" first"));
        // Auto Clear goes to the mobs itself (straight to the block that reaches them, no trip into the room first).
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        handToAutoClear();
        return true;
    }

    /** Plan lines said once a run (by key), so a decision repeated every tick logs once. */
    private static final Set<String> planSaid = new HashSet<>();
    /** Rooms whose secrets Fastest Total leaves out for now (an S+ does not need them); recomputed every decision. */
    private static final Set<String> skippedSecrets = new HashSet<>();

    /**
     * Fastest Total's clear-only stops: uncleared mob rooms it can reach with nothing left to route (or whose secrets are
     * left out), other than the one he stands in (its clear is {@link #decideClearHere}'s) and the routed rooms (cleared
     * in the same visit).
     */
    private static List<RoomStatus.Room> clearOnlyRooms(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                       Map<Integer, Integer> dist, List<RoomStatus.Room> routed) {
        if (!fastestTotal()) {
            return List.of();
        }
        int here = layout.currentRoom();
        List<RoomStatus.Room> out = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (r.room() == here || !dist.containsKey(r.room()) || !needsClear(layout, r) || routed.contains(r)) {
                continue;
            }
            if (secretsPending(r) && !skippedSecrets.contains(r.name())) {
                continue;   // held (the room before blood) or behind the tour's own rules: its clear goes with its route
            }
            out.add(r);
        }
        return out;
    }

    /**
     * Fastest Total with Skip Unneeded Secrets: of the routed rooms, the cheapest set whose unfound secrets still cover
     * what an S+ needs (the Score Calculator's need, {@link AutopilotScore#usefulSecrets}, which keeps a margin of one);
     * the rest are left out for now. A room's price is its route's work, and - when it needs no clear visit anyway - the
     * trip to it and on (twice the trip from the nearest other stop). Every decision prices it again, so a short count
     * (a route that missed one) brings a left-out room back. No reading from the calculator: nothing is left out.
     */
    private static List<RoomStatus.Room> skipUnneeded(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                      List<RoomStatus.Room> routed) {
        skippedSecrets.clear();
        if (routed.isEmpty() || !fastestTotal() || !AutoSecretConfig.getInstance().isSkipUnneededSecrets()
                || com.killer560.hub.scorecalc.ScoreCalculatorFeature.currentResult() == null) {
            return routed;
        }
        AutopilotScore.State s = Autopilot.scoreState(layout, rooms);
        if (s.currentTotal() < 0 || s.totalSecrets() <= 0) {
            return routed;
        }
        int need = AutopilotScore.usefulSecrets(s);
        int have = 0;
        for (RoomStatus.Room r : routed) {
            have += Math.max(0, r.unfound());
        }
        if (need >= have) {
            return routed;
        }
        int n = routed.size();
        double[] cost = new double[n];
        int[] gain = new int[n];
        Minecraft client = Minecraft.getInstance();
        List<net.minecraft.world.phys.Vec3> starts = new ArrayList<>();
        for (RoomStatus.Room r : routed) {
            AutoRoutesFeature.RoomRoute rr = AutoRoutesFeature.roomRoute(layout, r.room());
            starts.add(rr == null || rr.goal() == null ? null
                    : net.minecraft.world.phys.Vec3.atBottomCenterOf(rr.goal().above()));
        }
        for (int i = 0; i < n; i++) {
            RoomStatus.Room r = routed.get(i);
            gain[i] = Math.max(0, r.unfound());
            Route route = RouteStore.getInstance().forRoom(r.name());
            cost[i] = routeWorkTicks(route);
            if (!needsClear(layout, r) && starts.get(i) != null) {
                double near = client.player == null ? Double.MAX_VALUE
                        : AutoClearFeature.etherTicks(client.player.position(), starts.get(i));
                for (int j = 0; j < n; j++) {
                    if (j != i && starts.get(j) != null) {
                        near = Math.min(near, AutoClearFeature.etherTicks(starts.get(j), starts.get(i)));
                    }
                }
                cost[i] += near == Double.MAX_VALUE ? 0 : 2 * near;
            }
        }
        boolean[] keep = cheapestCover(cost, gain, need);
        if (keep == null) {
            return routed;
        }
        List<RoomStatus.Room> out = new ArrayList<>();
        List<String> left = new ArrayList<>();
        double saved = 0;
        for (int i = 0; i < n; i++) {
            RoomStatus.Room r = routed.get(i);
            if (keep[i]) {
                out.add(r);
            } else {
                skippedSecrets.add(r.name());
                left.add(String.format(Locale.US, "%s (%d unfound, ~%.0f ticks)", r.name(), gain[i], cost[i]));
                saved += cost[i];
            }
        }
        String key = "skip:" + String.join(",", left) + "|" + need;
        if (!left.isEmpty() && planSaid.add(key)) {
            LOGGER.info(String.format(Locale.US, "[AutoSecret] skipping the secrets of %s - the S+ needs %d more (with a"
                            + " margin of %d; %d of %d found, bonus %d, score %d), the rooms kept hold %d of the %d"
                            + " routed; ~%.0f ticks saved", String.join(", ", left), need, AutopilotScore.SECRET_MARGIN,
                    s.secretsFound(), s.totalSecrets(), s.bonus(), s.currentTotal(), kept(gain, keep), have, saved));
        }
        return out;
    }

    private static int kept(int[] gain, boolean[] keep) {
        int t = 0;
        for (int i = 0; i < gain.length; i++) {
            if (keep[i]) {
                t += gain[i];
            }
        }
        return t;
    }

    /**
     * The cheapest set of items whose gains add up to at least {@code need} (a 0/1 knapsack over the count, capped at
     * {@code need}). @return which to keep, or null when even all of them fall short
     */
    static boolean[] cheapestCover(double[] cost, int[] gain, int need) {
        int n = cost.length;
        double[][] best = new double[n + 1][need + 1];
        boolean[][] took = new boolean[n + 1][need + 1];
        int[][] prev = new int[n + 1][need + 1];
        for (double[] row : best) {
            java.util.Arrays.fill(row, Double.MAX_VALUE);
        }
        best[0][0] = 0;
        for (int i = 0; i < n; i++) {
            for (int c = 0; c <= need; c++) {
                if (best[i][c] == Double.MAX_VALUE) {
                    continue;
                }
                if (best[i][c] < best[i + 1][c]) {
                    best[i + 1][c] = best[i][c];
                    took[i + 1][c] = false;
                    prev[i + 1][c] = c;
                }
                int nc = Math.min(need, c + Math.max(0, gain[i]));
                if (best[i][c] + cost[i] < best[i + 1][nc]) {
                    best[i + 1][nc] = best[i][c] + cost[i];
                    took[i + 1][nc] = true;
                    prev[i + 1][nc] = c;
                }
            }
        }
        if (best[n][need] == Double.MAX_VALUE) {
            return null;
        }
        boolean[] keep = new boolean[n];
        int c = need;
        for (int i = n; i > 0; i--) {
            keep[i - 1] = took[i][c];
            c = prev[i][c];
        }
        return keep;
    }

    /**
     * The plan's estimate beside the old one's, once per new order (killer560, 2026-10-19: "Print the estimate for the
     * chosen plan and for the best alternative in the log"): Fastest Total's tour - its trips, every routed room's clear
     * in the same visit - against Secrets Then Clears, the same secret rooms in the same order and then every uncleared
     * room again, nearest first, from where the last route ends. Trips at Auto Clear's etherwarp price
     * ({@link AutoClearFeature#etherTicks}), straight lines; route work and clear work are the same in both and left out.
     */
    private static void logPlan(DungeonLayout layout, net.minecraft.world.phys.Vec3 from, List<Stop> order,
                                List<RoomTour.Site> sites, int[] idx, List<Stop> withSite) {
        if (!fastestTotal()) {
            return;
        }
        double mine = 0;
        double old = 0;
        net.minecraft.world.phys.Vec3 at = from;
        net.minecraft.world.phys.Vec3 oldAt = from;
        List<net.minecraft.world.phys.Vec3> clearsLater = new ArrayList<>();
        int inPlace = 0;
        StringBuilder names = new StringBuilder();
        for (int i : idx) {
            RoomTour.Site s = sites.get(i);
            Stop st = withSite.get(i);
            net.minecraft.world.phys.Vec3 in = net.minecraft.world.phys.Vec3.atBottomCenterOf(s.arrive().above());
            mine += AutoClearFeature.etherTicks(at, in);
            at = s.leave();
            names.append(names.length() == 0 ? "" : " > ").append(st.clear() ? "clear " : "").append(st.room().name());
            if (st.clear()) {
                clearsLater.add(in);
                continue;
            }
            old += AutoClearFeature.etherTicks(oldAt, in);
            oldAt = s.leave();
            if (needsClear(layout, st.room())) {
                inPlace++;
                BlockPos c = DungeonLayout.cellCenter(st.room().mainTile());
                clearsLater.add(net.minecraft.world.phys.Vec3.atBottomCenterOf(c));
            }
        }
        // Secrets Then Clears: the uncleared rooms afterward, nearest first.
        List<net.minecraft.world.phys.Vec3> left = new ArrayList<>(clearsLater);
        while (!left.isEmpty()) {
            net.minecraft.world.phys.Vec3 next = null;
            double bestT = Double.MAX_VALUE;
            for (net.minecraft.world.phys.Vec3 v : left) {
                double t = AutoClearFeature.etherTicks(oldAt, v);
                if (t < bestT) {
                    bestT = t;
                    next = v;
                }
            }
            old += bestT;
            oldAt = next;
            left.remove(next);
        }
        String key = "plan:" + names;
        if (planSaid.add(key)) {
            LOGGER.info(String.format(Locale.US, "[AutoSecret] plan (Fastest Total): %s - ~%.0f ticks of trips, %d clear(s) in"
                            + " the same visit as the route; Secrets Then Clears: ~%.0f ticks of trips (%d room(s) entered"
                            + " again to clear) - ~%.0f ticks saved", names, mine, inPlace, old, clearsLater.size(),
                    old - mine));
        }
    }

    /**
     * Warps to {@code r}'s route start node (the route then plays). @return false when it cannot (no route, no warp) -
     * the room is then left out this run, with a chat line
     */
    private static boolean goSecret(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist, String openText,
                                    String blockedText) {
        if (pilot && r.isType("TRAP") && AutopilotScore.sweeping() && secreted.remove(r.name())) {
            sweptAgain.add(r.name());   // the sweep's one more go at a trap its route left uncleared (Autopilot.trapCandidate)
        }
        Route route = RouteStore.getInstance().forRoom(r.name());
        if (route == null || route.startNode() == null) {
            secreted.add(r.name());
            if (noRouteSaid.add(r.name())) {
                LOGGER.info("[AutoSecret] no route for {} ({} unfound) - skipped", r.name(), r.unfound());
                say(ModChat.bad("No route for "), ModChat.value(r.name()), ModChat.dim(" (" + r.unfound()
                        + " unfound) - skipped"));
            }
            return false;
        }
        // The warp to its start node must not be the first entry into a room holding a key (killer560, 2026-10-20): that
        // room is cleared first, by Auto Clear walking in, when it can take rooms.
        RoomStatus.Room k = keyRoomFirst(layout, r);
        if (k != null) {
            LOGGER.info("[AutoSecret] key room: {} before the route of {} - its key drops at its last starred death",
                    k.name(), r.name());
            goClear(layout, k, dist, "key room: ");
            return true;
        }
        target = r.name();
        targetRoomId = r.room();
        LOGGER.info("[AutoSecret] target {}: {} unfound, {} room(s) away; open {}; behind a closed door {}", r.name(),
                r.unfound(), dist.get(r.room()), openText, blockedText);
        status = "Secreting " + r.name() + " (" + r.unfound() + " unfound)";
        note(ModChat.text("Going to "), ModChat.value(r.name()), ModChat.dim(" (" + r.unfound() + " unfound)"));
        // Exactly what a Go + Secret press does before its goal runs (InteractiveMapFeature.queue): it clears the
        // "route just finished here" latch the last room's route left, which otherwise holds the next start node
        // un-armed under him (found in 102-sim-autosecret: every room after the first "did not arm").
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        routeCompletionsSeen = RouteExecutor.completions();
        routeStartsSeen = RouteExecutor.starts();
        walkWarps = 0;
        if (!AutoRoutesFeature.warpToStartNode(layout, r.room())) {
            secreted.add(r.name());
            LOGGER.info("[AutoSecret] {}: could not warp to its start node - skipped", r.name());
            say(ModChat.bad("Couldn't warp to the start node of "), ModChat.value(r.name()), ModChat.dim(" - skipped"));
            return false;
        }
        beginTravel(Trip.START_NODE);
        planAhead(layout, r, dist);
        return true;
    }

    /**
     * While he travels to {@code r} and its route runs: the trips from where that route will leave him to every room he
     * could take next, and the next room's trip in full, on the map's planner thread ({@link RoomTour}) - so the warp
     * out goes the tick the route is over.
     */
    private static void planAhead(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist) {
        clearAhead = null;
        if (QuizPlan.running()) {
            return;   // between two Quiz answers the trip after this room is the one back to the Quiz
        }
        clearAhead = null;
        AutoRoutesFeature.RoomRoute rr = AutoRoutesFeature.roomRoute(layout, r.room());
        net.minecraft.world.phys.Vec3 end = rr == null ? null : rr.predictedEnd();
        if (end == null) {
            return;
        }
        List<RoomTour.Site> sites = pilot ? Autopilot.sitesExcept(Autopilot.keyOf(r)) : secretSites(layout,
                openSecretRooms(RoomStatus.rooms(), dist, r.name()));
        if (sites.isEmpty()) {
            return;
        }
        String first = null;
        AutopilotPlanner.Candidate next = pilot ? Autopilot.nextAfter(Autopilot.keyOf(r)) : null;
        if (next != null && tttGapRoom != null && gapBoard != null && Autopilot.boardAfter(Autopilot.keyOf(r), gapPuzzle)) {
            BlockPos board = BlockPos.containing(gapBoard).below();
            sites.removeIf(s -> s.key().equals(gapPuzzle));
            sites.add(new RoomTour.Site(gapPuzzle, board, -1, true, gapBoard, 0, 0));
            first = gapPuzzle;
        } else if (next != null) {
            first = next.room();
            clearAhead = next.kind() == AutopilotPlanner.Kind.CLEAR ? first : null;
            clearAheadFrom = end;
            clearAheadDue = 0;
        }
        LOGGER.info(String.format(Locale.US, "[AutoSecret] planning ahead from the end of %s's route (%.1f %.1f %.1f):"
                + " %d room(s) to choose from, the plan's next %s", r.name(), end.x, end.y, end.z, sites.size(), first));
        RoomTour.request(end, sites, true, !pilot, "while " + r.name() + "'s route runs", first);
    }

    /** The room the plan clears after the route under way, and where that route ends; null: another kind of stop is next. */
    private static String clearAhead;
    private static net.minecraft.world.phys.Vec3 clearAheadFrom;
    /** Ticks between two looks at {@link #clearAhead}'s mobs: they come in sight as the route goes on. */
    private static final int CLEAR_AHEAD_TICKS = 20;
    private static long clearAheadDue;

    /** On the way to the route and while it runs: the next clear's kills and the path to the first of them are planned from where it ends. */
    private static void planClearAhead() {
        if (clearAhead == null || RoomTour.isBusy()) {
            return;
        }
        long tick = ClearExecutor.clientTick();
        if (tick >= clearAheadDue) {
            clearAheadDue = tick + CLEAR_AHEAD_TICKS;
            AutoClearFeature.planAhead(clearAhead, clearAheadFrom);   // nothing to plan for: the tile's path stays
        }
        AutoClearFeature.tripAhead(clearAheadFrom);
    }

    /** Rooms Auto Secret could secret next: eligible, reachable, other than {@code except}. */
    private static List<RoomStatus.Room> openSecretRooms(List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                                         String except) {
        List<RoomStatus.Room> out = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (eligibleForSecrets(r) && dist.containsKey(r.room()) && !r.name().equals(except)) {
                out.add(r);
            }
        }
        // The saved room is not planned ahead for while another room is left.
        int saved = savedRoom(DungeonLayout.capture(), rooms);
        if (out.size() > 1) {
            out.removeIf(r -> r.room() == saved);
        }
        return out;
    }

    /** Ticks a route takes, travel excluded. */
    static double routeWorkTicks(Route route) {
        return 20.0 * com.killer560.hub.autoroutes.RouteTimes.seconds(route);
    }

    /** One {@link RoomTour.Site} per room with a route: its start node block in, its route's end out, its secrets. */
    static List<RoomTour.Site> secretSites(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        List<RoomTour.Site> out = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            RoomTour.Site s = secretSite(layout, r, r.unfound(), Autopilot.keyOf(r));
            if (s != null) {
                // Auto Secret alone: secrets per tick of travel - every route takes as long whatever the order.
                out.add(new RoomTour.Site(s.key(), s.arrive(), s.tile(), s.exact(), s.leave(), s.weight(), 0));
            }
        }
        return out;
    }

    static RoomTour.Site secretSite(DungeonLayout layout, RoomStatus.Room r, double weight, String key) {
        AutoRoutesFeature.RoomRoute rr = AutoRoutesFeature.roomRoute(layout, r.room());
        BlockPos goal = rr == null ? null : rr.goal();
        net.minecraft.world.phys.Vec3 end = rr == null ? null : rr.predictedEnd();
        if (goal == null || end == null) {
            return null;
        }
        return new RoomTour.Site(key, goal, -1, true, end, weight, routeWorkTicks(rr.route()));
    }

    /** Rooms on the map's room path from {@code here}, by how many rooms away (0 for {@code here}); unreachable ones absent. */
    private static Map<Integer, Integer> roomDistances(DungeonLayout layout, List<RoomStatus.Room> rooms, int here) {
        Map<Integer, Integer> dist = new HashMap<>();
        for (RoomStatus.Room r : rooms) {
            if (r.room() == here) {
                dist.put(r.room(), 0);
                continue;
            }
            List<DungeonMapPathfinder.RoomStep> path = DungeonMapPathfinder.findPath(layout, here, r.room(), false);
            if (path != null) {
                dist.put(r.room(), path.size() - 1);
            }
        }
        return dist;
    }

    /**
     * Client ticks from his square to the computer's reply on Hypixel (18 replies measured: 64-67 ticks
     * click to click, the auto clicking 1-3 ticks after the reply shows).
     */
    static final int TTT_REPLY_TICKS = 62;
    /** A gap is taken only when it spares at least this many ticks of standing at the board (its trips are estimates). */
    private static final int TTT_GAP_MIN_TICKS = 10;
    /** The room a puzzle's gap left for; its visit goes by {@link #tttGapStage}: 0 clear, 1 route, 2 a puzzle near it, 3 back. */
    private static String tttGapRoom;

    /** A puzzle gap (Tic Tac Toe or Water Board) has the Autopilot out on a room, or it comes back
     *  for Water Board's chest later ({@link #leaveForChest}): the puzzle's auto holds still. */
    public static boolean gapAway() {
        boolean atWater = "Water Board".equals(target);
        return tttGapRoom != null ? !atWater || "Water Board".equals(gapPuzzle)
                : pilot && phase != Phase.IDLE && AutoWater.chestLeft() != null && !atWater;
    }

    /** Dungeons Autopilot spends Water Board's lever waits on rooms: a walk would eat into them. */
    public static boolean waitsSpent() {
        return pilot && PuzzleWaits.on();
    }

    /**
     * Water Board's last lever is clicked: only the chest is left, locked until the water is through with nobody
     * needed there, so the next step is decided now with the chest as one more pick ({@link Autopilot}). {@code letGo} frees
     * his keys and view for the trip. False keeps him there for the chest.
     */
    public static boolean leaveForChest(Runnable letGo) {
        Minecraft client = Minecraft.getInstance();
        if (!pilot || phase != Phase.PUZZLE_WAIT || !"Water Board".equals(target) || !PuzzleWaits.on() || QuizPlan.running()
                || client.player == null || stopChecks(client) || playerTookOver(client) || holdForMimic()) {
            return false;
        }
        letGo.run();
        com.killer560.hub.autopuzzles.AutoPuzzleActivity.release("Water Board: the chest is locked until the water is through");
        Autopilot.notePaused();
        permitLeaveHere();
        puzzlesDone.remove(target);
        setPhase(Phase.DECIDE);
        sameTickDecides++;
        decide(client);
        if (phase == Phase.IDLE) {
            return false;
        }
        if (!"Water Board".equals(target)) {
            LOGGER.info("[AutoSecret] Water: last lever clicked - on to {} while the water runs, its chest due in {} tick(s)",
                    target, AutoWater.chestDueIn());
            return true;
        }
        puzzlesDone.add(target);   // the chest is the best next step, or nothing can start yet
        setPhase(Phase.PUZZLE_WAIT);
        return false;
    }
    private static int tttGapStage;
    /** The puzzle a gap left (Tic Tac Toe or Water Board), and where he stood at it. */
    private static String gapPuzzle = "Tic Tac Toe";
    private static net.minecraft.world.phys.Vec3 gapBoard;
    /** The square whose reply wait was last weighed (its client tick), so each wait is weighed once. */
    private static long tttGapWeighed = -1L;
    /** His own squares still to come after that reply. */
    private static int tttSquares;

    /**
     * Leave Rooms Early: Tic Tac Toe. The computer takes about 3 s after each of his squares and nothing times his own, so while it
     * thinks he does work the tour still has (a room's clear and secret route, a trap, another puzzle) and comes back.
     * It saves min(its visit, the ticks left - the trip back): the visit is no longer paid later in the tour, and any
     * time over the reply is the only cost. Weighed once per square; false keeps him at the board.
     */
    private static boolean tttGapLeave() {
        long waited = com.killer560.hub.autopuzzles.AutoTicTacToe.replyWaitTicks();
        if (waited < 0 || !"Tic Tac Toe".equals(target) || !AutoSecretConfig.getInstance().leavesTicTacToe() || QuizPlan.running()) {
            return false;
        }
        long click = com.killer560.hub.util.SessionRecorderSink.tick() - waited;
        boolean stands = com.killer560.hub.autopuzzles.AutoTicTacToe.clickStands();
        if (click != tttGapWeighed) {
            tttGapWeighed = click;
            tttGapPlan = weighTttGap(waited);
        }
        if (tttGapPlan == null && tttGapDoor < 0) {
            return false;
        }
        if (stands) {
            // Weighed on the click: sneak and AOTV are got ready, the warp goes once the button is gone. A button still there
            // past that is a lost click: he stands up again and the auto clicks it anew.
            if (waited < TTT_TAKEN_BY_TICKS) {
                ClearExecutor.primeNextWarp();
            }
            return false;
        }
        RoomStatus.Room pick = tttGapPlan;
        tttGapPlan = null;
        if (pick == null ? !startDoorGap("Tic Tac Toe", tttGapDoor, TTT_REPLY_TICKS - waited, false) : !startGap("Tic Tac Toe", pick, TTT_REPLY_TICKS - waited, false, Minecraft.getInstance().player.position())) {
            return false;
        }
        ClearExecutor.primeNextWarp();   // the trip is planned a tick from now
        return true;
    }

    /** The gap room picked for the square weighed last, waiting for its button to go. */
    private static RoomStatus.Room tttGapPlan;
    /** The wither door that wait opens when no room is picked, or -1; while away at it, the door it went for. */
    private static int tttGapDoor = -1;
    /** Ticks a click's button is given to go before the sneak held for the leave is let up (1 to 4 on Hypixel). */
    private static final int TTT_TAKEN_BY_TICKS = 8;

    /** The room the computer's reply to this square is best spent on, or null to stay. */
    private static RoomStatus.Room weighTttGap(long waited) {
        tttGapDoor = -1;
        tttSquares = Math.max(1, com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature.squaresLeft());
        Minecraft client = Minecraft.getInstance();
        DungeonLayout layout = DungeonLayout.capture();
        int here = layout == null ? -1 : layout.currentRoom();
        if (client.player == null || here < 0) {
            return null;
        }
        List<RoomStatus.Room> rooms = RoomStatus.rooms();
        RoomStatus.Room pick = tttGapPick(layout, rooms, roomDistances(layout, rooms, here), here, "Tic Tac Toe",
                "the computer's reply", TTT_REPLY_TICKS - waited, false, client.player.position(), client.player.position());
        tttGapDoor = pick != null ? -1 : gapDoor(layout, rooms, "Tic Tac Toe", TTT_REPLY_TICKS - waited, false);
        return pick;
    }

    /** Ticks from his click on a wither door to the server's barriers in it. */
    private static final int DOOR_ANSWER_TICKS = 4;

    /**
     * The wither door the plan goes through right after {@code puzzle}, when opening it in this wait of {@code left} ticks ends the run
     * sooner than standing here: its fall then runs beside the wait, against what the trip there and back is late by and the mana it
     * takes ({@link Autopilot#doorSaves}). Back before the step is due when {@code strict}. Else -1.
     */
    private static int gapDoor(DungeonLayout layout, List<RoomStatus.Room> rooms, String puzzle, long left, boolean strict) {
        int door = pilot ? Autopilot.gapDoor(layout, rooms, puzzle, secreted) : -1;
        BlockPos stand = door < 0 || doorSealed.contains(door) ? null : DungeonMapPathfinder.getDoorPos(layout, layout.currentRoom(), door);
        if (stand == null) {
            return -1;
        }
        net.minecraft.world.phys.Vec3 here = Minecraft.getInstance().player.position();
        double back = PuzzleWaits.backTicks(net.minecraft.world.phys.Vec3.atBottomCenterOf(stand.above()), here, layout);
        double work = back + DOOR_ANSWER_TICKS;
        double mana = Autopilot.manaWait(2 * back, 0);
        double spares = Autopilot.doorSaves(layout, rooms, door, back, DOOR_ANSWER_TICKS, left);
        boolean go = spares >= TTT_GAP_MIN_TICKS && (!strict || PuzzleWaits.fits(work + mana, back, left));
        LOGGER.info(String.format(Locale.US, "[AutoSecret] %s gap: %d tick(s) left, the plan's next stop is behind the wither door at cell"
                + " %d - %s (there and back ~%.0f, spares ~%.0f tick(s))", puzzle, left, door, go ? "opening it meanwhile" : "left for later",
                work + back, spares));
        return go ? door : -1;
    }

    /** {@link #startGap} for the wither door {@code door}. */
    private static boolean startDoorGap(String puzzle, int door, long left, boolean strict) {
        tttGapDoor = door;
        tttGapRoom = doorName(door);
        return leaveForGap(puzzle, left, strict, Minecraft.getInstance().player.position());
    }

    /** A puzzle wait he may leave now (Tic Tac Toe's reply or Water Board's next lever). */
    private static boolean gapLeave() {
        return tttGapRoom == null && (tttGapLeave() || waterGapLeave());
    }

    /**
     * Leave Rooms Early: Water Board ({@link PuzzleWaits}). The water is open and the next lever is due in a known number
     * of ticks; a room whose visit and trip back fit in them is done meanwhile. Weighed once per lever.
     */
    private static boolean waterGapLeave() {
        long left = "Water Board".equals(target) && !QuizPlan.running() ? PuzzleWaits.waterWindow() : -1L;
        Minecraft client = Minecraft.getInstance();
        DungeonLayout layout = left < 0 || client.player == null ? null : DungeonLayout.capture();
        int here = layout == null ? -1 : layout.currentRoom();
        if (here < 0) {
            return false;
        }
        List<RoomStatus.Room> rooms = RoomStatus.rooms();
        RoomStatus.Room pick = tttGapPick(layout, rooms, roomDistances(layout, rooms, here), here, "Water Board",
                "the next lever", left, true, client.player.position(), client.player.position());
        int door = pick != null ? -1 : gapDoor(layout, rooms, "Water Board", left, true);
        return door >= 0 ? startDoorGap("Water Board", door, left, true)
                : pick != null && startGap("Water Board", pick, left, true, client.player.position());
    }

    /** Leaves {@code puzzle} for {@code pick} with {@code left} ticks to its next step (strict: back before it is due). */
    private static boolean startGap(String puzzle, RoomStatus.Room pick, long left, boolean strict,
                                    net.minecraft.world.phys.Vec3 board) {
        tttGapRoom = pick.name();
        tttGapDoor = -1;
        com.killer560.hub.autoclear.ChestClearRule.returnNow(tttGapRoom, "it is cleared while " + puzzle + " waits");
        return leaveForGap(puzzle, left, strict, board);
    }

    private static boolean leaveForGap(String puzzle, long left, boolean strict, net.minecraft.world.phys.Vec3 board) {
        tttGapStage = 0;
        gapPuzzle = puzzle;
        gapBoard = board;
        PuzzleWaits.back();
        if (strict) {
            PuzzleWaits.left(puzzle, left);
        }
        com.killer560.hub.autopuzzles.AutoPuzzleActivity.release(puzzle + " gap: " + tttGapRoom + " meanwhile");
        Autopilot.notePaused();
        permitLeaveHere();
        setPhase(Phase.DECIDE);
        return true;
    }

    /**
     * Out on a timed gap (Water Board) and the trip back would only just make the puzzle's next step: the clear or route
     * under way stops now and he goes back (an estimate that ran long must never make the puzzle late).
     */
    private static void gapRecall() {
        if (tttGapRoom == null || !inStep()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !PuzzleWaits.late(client.player.position(), gapBoard, 0)) {
            return;
        }
        LOGGER.info("[AutoSecret] {} gap: {} cut short ({} {}) - back in time for the puzzle's next step", gapPuzzle,
                tttGapRoom, phase, phase == Phase.TRAVEL ? trip : "");
        tttGapStage = 2;
        PuzzleWaits.back();
        stopStep("Auto Secret: back to " + gapPuzzle);
    }

    /** Out on a Leave Puzzle Waits gap that {@code ticks} more of work would make late for the puzzle's next step. */
    static boolean gapTooShort(double ticks) {
        Minecraft client = Minecraft.getInstance();
        return tttGapRoom != null && client.player != null && PuzzleWaits.late(client.player.position(), gapBoard, ticks);
    }

    /** {@link #needsClear}, or only the chest rule counts it as cleared: its mobs can still go in a puzzle's wait. */
    private static boolean gapClear(DungeonLayout layout, RoomStatus.Room r) {
        return !Autopilot.holdsWaitClears() && (needsClear(layout, r)
                || !r.cleared() && com.killer560.hub.autoclear.ChestClearRule.clearedInItsEyes(layout, r.room()));
    }

    /** A puzzle a Tic Tac Toe gap may do: open to this run, and not the Quiz or Ice Fill. */
    private static boolean gapPuzzle(RoomStatus.Room p) {
        return !"Quiz".equals(p.name()) && !"Ice Fill".equals(p.name()) && !puzzlesDone.contains(p.name())
                && Autopilot.puzzleOpen(p);
    }

    /**
     * The room a puzzle's wait is best spent on from {@code from}, ending at {@code back} (the board), with {@code left} ticks to its next step, or null:
     * its clear and the route the tour has for it. A wait nothing times (not {@code strict}) also takes what cannot be cut
     * short, a trap or another puzzle.
     */
    private static RoomStatus.Room tttGapPick(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                              int ttt, String puzzle, String until, long left, boolean strict,
                                              net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 back) {
        RoomStatus.Room best = null;
        double bestGain = TTT_GAP_MIN_TICKS;
        double bestWork = 0;
        double bestBack = 0;
        String bestWhat = "";
        String close = "";
        double closest = Double.MAX_VALUE;
        int[] skipped = new int[4]; // nothing to do, unreachable, key room first or teammate, no estimate
        double nearest = Double.MAX_VALUE;
        boolean clearsFirst = AutoSecretConfig.getInstance().getMode() == AutoSecretConfig.Mode.CLEAR_THEN_SECRET;
        boolean plans = !strict && Autopilot.plansWaits();
        RoomStatus.Room planned = plans ? tttPlanned(layout, rooms, dist, ttt, left) : null;
        if (planned != null && gapPrince != null) {
            LOGGER.info("[AutoSecret] {} gap: {} tick(s) to {} - the Prince in {} meanwhile", puzzle, left, until, planned.name());
            return planned;
        }
        for (RoomStatus.Room r : rooms) {
            boolean clear = gapClear(layout, r);
            boolean trap = r.isType("TRAP");
            boolean other = !strict && gapPuzzle(r) && !"Water Board".equals(r.name()) && Autopilot.inTour(r);
            boolean route = (trap ? !strict : clear || !clearsFirst) && tttGapRoute(r);
            if (r.room() == ttt || !clear && !route && !other) {
                skipped[0]++;
                continue;
            }
            if (!dist.containsKey(r.room()) || strict && dist.get(r.room()) > PuzzleWaits.MAX_ROOMS_AWAY) {
                skipped[1]++;
                continue;
            }
            if (RoomStatus.teammateInside(r.cells()) || keyRoomFirst(layout, r) != null) {
                skipped[2]++;
                continue;
            }
            double[] est = clear ? (strict ? AutoClearFeature.estimateClear(from, r.name())
                    : AutoClearFeature.estimateClearOrGuess(from, r.name(), layout)) : null;
            RoomTour.Site tile = clear && strict ? Autopilot.tileSite(r) : null;
            RoomTour.Site site = other ? Autopilot.tileSite(r) : route ? secretSite(layout, r, r.unfound(), Autopilot.keyOf(r))
                    : null;
            if (clear && (strict ? tile == null : est == null) || (route || other) && site == null) {
                skipped[3]++;
                continue;
            }
            double work = 0;
            double trips = 0;
            net.minecraft.world.phys.Vec3 end = from;
            if (clear && est != null) {
                work = est[0];
                end = new net.minecraft.world.phys.Vec3(est[1], est[2], est[3]);
                if (!strict && !route && AutoCrypt.princeWithClear(Autopilot.keyOf(r))) {
                    work += AutoCrypt.PRINCE_SECONDS * 20;   // the visit kills him too: that is no longer paid later either
                }
            }
            if (tile != null) {
                // A timed wait never trusts a plan for the mobs in sight alone: at least the trip in and the room's own
                // clear cost as the Autopilot prices it.
                trips = RoomTour.estimate(from, tile.arrive(), layout);
                work = Math.max(work, trips + Autopilot.clearTicks(r));
                end = est == null ? tile.leave() : end;
            }
            double clearing = work - trips;
            if (site != null) {
                work += AutoClearFeature.etherTicks(end, net.minecraft.world.phys.Vec3.atBottomCenterOf(site.arrive()))
                        + (other ? Autopilot.puzzleSeconds(r.name()) * 20 : site.work());
                end = site.leave();
            }
            double backTicks = PuzzleWaits.backTicks(end, back, layout);
            // Strict: the whole visit, what it waits for mana and the trip back fit with a margin, so the puzzle is never late.
            double gain = !strict ? Math.min(work, left - backTicks)
                    : PuzzleWaits.fits(work + Autopilot.manaWait(trips + backTicks, clearing), backTicks, left) ? work : 0;
            if (work + backTicks < closest) {
                closest = work + backTicks;
                close = String.format(Locale.US, ", least %s ~%.0f + back ~%.0f", r.name(), work, backTicks);
            }
            nearest = Math.min(nearest, backTicks);
            if (plans ? r == planned : gain > bestGain) {
                best = r;
                bestGain = gain;
                bestWork = work;
                bestBack = backTicks;
                bestWhat = other ? "puzzle" : (clear ? "clear" : "") + (clear && route ? " + " : "") + (route ? "route" : "");
            }
        }
        LOGGER.info(best == null
                ? String.format(Locale.US, "[AutoSecret] %s gap: %d tick(s) to %s - no room near"
                        + " enough to spare %d (%d with nothing to do, %d off the map path, %d behind a key room or"
                        + " taken, %d unknown; nearest trip back ~%.0f%s)", puzzle, left, until, TTT_GAP_MIN_TICKS, skipped[0],
                        skipped[1], skipped[2], skipped[3], nearest == Double.MAX_VALUE ? -1 : nearest, close)
                : String.format(Locale.US, "[AutoSecret] %s gap: %d tick(s) to %s - %s meanwhile"
                        + " (visit ~%.0f, back ~%.0f, spares ~%.0f tick(s); %s)", puzzle, left, until, best.name(), bestWork,
                        bestBack, bestGain, bestWhat));
        return best;
    }

    /** The plan of {@link #tttPlanned} when what it goes for in its room is the Prince, else null. */
    private static AutopilotPlanner.Choice gapPrince;

    /** The room Tic Tac Toe's reply wait goes to by the plan over everything left ({@link Autopilot#inWait}), or null to stay. */
    private static RoomStatus.Room tttPlanned(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                              int ttt, long left) {
        RoomStatus.Room board = rooms.stream().filter(r -> r.room() == ttt).findFirst().orElse(null);
        double[] waits = new double[tttSquares];
        java.util.Arrays.fill(waits, TTT_REPLY_TICKS / 20.0);
        waits[0] = Math.max(0, left) / 20.0;
        java.util.function.Predicate<RoomStatus.Room> can = r -> gapRoom(layout, r, false) && !"Unknown".equals(r.name());
        AutopilotPlanner.Choice c = board == null ? null : Autopilot.inWait(layout, rooms, dist, secreted, clearsDone, puzzlesDone,
                board, waits, can, can);
        if (c != null) {
            LOGGER.info("[AutoSecret] Tic Tac Toe gap, the plan: {}", c.why());
        }
        gapPrince = c != null && c.pick() != null && c.pick().kind() == AutopilotPlanner.Kind.PRINCE ? c : null;
        return c == null || c.pick() == null ? null : byKey(rooms, c.pick().room());
    }

    /** A trap room the tour still has a route for. */
    private static boolean trapLeft(RoomStatus.Room r) {
        return r.isType("TRAP") && tttGapRoute(r);
    }

    /** The tour has a route for {@code r}: its secrets, or a trap room's Auto Trap. */
    private static boolean tttGapRoute(RoomStatus.Room r) {
        Route route = eligibleForSecrets(r) && Autopilot.inTour(r) ? RouteStore.getInstance().forRoom(r.name()) : null;
        return route != null && route.startNode() != null;
    }

    /**
     * The puzzle to do before the board again, or null (aclastroom-1202, his 12-02 floor 3: Mural was a gap room with Boulder
     * next door; he went back to the board and came for Boulder last, alone in its corner, 1.4 s later than by way of it).
     * The computer's reply needs nobody there and nothing times his own squares, so only travel counts.
     */
    private static RoomStatus.Room tttGapPuzzle(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                                RoomStatus.Room ttt) {
        Minecraft mc = Minecraft.getInstance();
        RoomTour.Site board = Autopilot.tileSite(ttt);
        if (mc.player == null || board == null) {
            return null;
        }
        net.minecraft.world.phys.Vec3 here = mc.player.position();
        double back = RoomTour.estimate(here, board.arrive(), layout);
        RoomStatus.Room best = null;
        double bestGain = TTT_GAP_MIN_TICKS / 2.0;
        for (RoomStatus.Room p : rooms) {
            RoomTour.Site at = p.room() == ttt.room() || !dist.containsKey(p.room()) || !gapPuzzle(p)
                    ? null : Autopilot.tileSite(p);
            if (at == null) {
                continue;
            }
            List<RoomTour.Site> left = new ArrayList<>();
            for (RoomStatus.Room r : rooms) {
                RoomTour.Site s = r.room() == p.room() || r.room() == ttt.room() || r.cleared() || r.isType("BLOOD")
                        || r.isType("FAIRY") || r.isType("ENTRANCE") || layout.currentRoom() == r.room() ? null
                        : Autopilot.tileSite(r);
                if (s != null) {
                    left.add(s);
                }
            }
            double now = RoomTour.estimate(here, at.arrive(), layout)
                    + RoomTour.estimate(at.leave(), board.arrive(), layout) - back;
            double later = leastLater(left, board, at, (a, b) -> RoomTour.estimate(a.leave(), b.arrive(), layout));
            LOGGER.info(String.format(Locale.US, "[AutoSecret] Tic Tac Toe gap: %s from here adds %.0f tick(s) of travel, later"
                    + " at least %.0f", p.name(), now, later));
            if (later - now > bestGain) {
                best = p;
                bestGain = later - now;
            }
        }
        return best;
    }

    /** The least travel {@code p} adds to any order of {@code left} begun at {@code board}: between two of them, or last. */
    static <S> double leastLater(List<S> left, S board, S p, java.util.function.ToDoubleBiFunction<S, S> trip) {
        double least = left.isEmpty() ? trip.applyAsDouble(board, p) : Double.MAX_VALUE;
        double boardP = trip.applyAsDouble(board, p);
        for (S b : left) {
            double bp = trip.applyAsDouble(b, p);
            least = Math.min(least, Math.min(bp, boardP + bp - trip.applyAsDouble(board, b)));
            for (S a : left) {
                if (a != b) {
                    least = Math.min(least, trip.applyAsDouble(a, p) + bp - trip.applyAsDouble(a, b));
                }
            }
        }
        return least;
    }

    /** The next part of a gap's room {@code x}: its clear, then its route, or the puzzle. False once it is done. */
    private static boolean tttVisit(DungeonLayout layout, RoomStatus.Room x, Map<Integer, Integer> dist) {
        if (x == null || !dist.containsKey(x.room())) {
            return false;
        }
        if (tttGapStage == 0 && gapPrince != null && gapPrince.pick().room().equals(Autopilot.keyOf(x))) {
            tttGapStage = 2;
            carryOut(layout, RoomStatus.rooms(), dist, layout.currentRoom(),
                    Autopilot.beginInWait(layout, RoomStatus.rooms(), gapPrince, gapPuzzle + "'s wait"));
            gapPrince = null;
            return true;
        }
        if (tttGapStage == 0) {
            tttGapStage = x.isType("PUZZLE") ? 3 : 1;
            if (tttGapStage == 3) {
                goPuzzle(layout, x, dist);
                return true;
            }
            if (needsClear(layout, x)) {
                goClear(layout, x, dist, gapPuzzle + " gap: ");
                return true;
            }
        }
        if (tttGapStage == 1) {
            tttGapStage = 2;
            return tttGapRoute(x) && goSecret(layout, x, dist, "-", "-");
        }
        return false;
    }

    /** Out on a puzzle gap: the room's clear and route, then the next room of the plan, or a puzzle that is near ({@link #tttGapPuzzle}),
     *  then back to the board. False once none is under way. */
    private static boolean decideTttGap(DungeonLayout layout, Map<Integer, Integer> dist) {
        if (tttGapRoom == null) {
            return false;
        }
        Autopilot.closeAction();
        RoomStatus.Room ttt = roomNamed(gapPuzzle);
        RoomStatus.Room x = roomNamed(tttGapRoom);
        if (ttt == null || ttt.failed() || Autopilot.puzzleFinished(ttt) || !dist.containsKey(ttt.room())) {
            tttGapRoom = null;
            PuzzleWaits.back();
            return false;
        }
        if (tttGapDoor >= 0) {
            int door = tttGapDoor;
            tttGapDoor = -1;
            tttGapStage = 3;
            Autopilot.triedAhead(door);
            aheadNext = true;
            goToDoor(layout, door, false, "the plan's next stop is behind it and " + gapPuzzle + " waits");
            aheadNext = false;
            return true;
        }
        if (tttVisit(layout, x, dist)) {
            return true;
        }
        if ("Tic Tac Toe".equals(gapPuzzle) && AutoSecretConfig.getInstance().leavesTicTacToe() && Autopilot.plansWaits()) {
            RoomStatus.Room next = tttPlanned(layout, RoomStatus.rooms(), dist, ttt.room(), TTT_REPLY_TICKS
                    - (com.killer560.hub.util.SessionRecorderSink.tick() - tttGapWeighed));
            Integer falling = next == null || dist.containsKey(next.room()) ? null : Autopilot.fallingDoorTo(Autopilot.keyOf(next));
            if (falling != null) {
                tttGapStage = 3;
                goToDoor(layout, falling, false, next.name() + " is next, behind it, and it is falling");
                return true;   // picked again the tick it is gone
            }
            if (next != null) {
                LOGGER.info("[AutoSecret] {} gap: {} done - {} before the board", gapPuzzle, tttGapRoom, next.name());
                com.killer560.hub.autoclear.ChestClearRule.returnNow(next.name(), "it is cleared while " + gapPuzzle + " waits");
                tttGapRoom = next.name();
                tttGapStage = 0;
                if (tttVisit(layout, next, dist)) {
                    return true;
                }
            }
        } else if ("Water Board".equals(gapPuzzle)) {
            // What is left of the wait goes on one more room as long as that fits too (a visit cut short leaves none).
            net.minecraft.client.player.LocalPlayer me = Minecraft.getInstance().player;
            RoomStatus.Room next = me == null || gapBoard == null || PuzzleWaits.left() <= 0 ? null : tttGapPick(layout, RoomStatus.rooms(), dist, ttt.room(),
                    gapPuzzle, "the next lever", PuzzleWaits.left(), true, me.position(), gapBoard);
            if (next != null && !next.name().equals(tttGapRoom)) {
                LOGGER.info("[AutoSecret] {} gap: {} done - {} before the board", gapPuzzle, tttGapRoom, next.name());
                com.killer560.hub.autoclear.ChestClearRule.returnNow(next.name(), "it is cleared while " + gapPuzzle + " waits");
                tttGapRoom = next.name();
                tttGapStage = 0;
                if (tttVisit(layout, next, dist)) {
                    return true;
                }
            }
        } else if (tttGapStage <= 2) {
            tttGapStage = 3;
            RoomStatus.Room near = tttGapPuzzle(layout, RoomStatus.rooms(), dist, ttt);
            if (near != null) {
                goPuzzle(layout, near, dist);
                return true;
            }
        }
        LOGGER.info("[AutoSecret] {} gap: {} done - back to the board", gapPuzzle, tttGapRoom);
        tttGapRoom = null;
        PuzzleWaits.back();
        // Straight back onto the spot he left (the lever's spot, the board): the map can still name the puzzle's room the
        // tick a cut clear has walked him out of it (1129-sim-leavewaits-ttt stood in Bridges for 30 s), and the exact spot
        // spares Auto Water its own warp onto the lever.
        Minecraft mc = Minecraft.getInstance();
        boolean away = gapBoard != null && mc.player != null && mc.player.position().distanceTo(gapBoard) > 2;
        goPuzzle(layout, ttt, dist, away ? BlockPos.containing(gapBoard).below() : null);
        return true;
    }

    /** One decision as Dungeon Autopilot: a known insta clear first (Auto Secret's), then whatever {@link Autopilot} says. */
    private static void decidePilot(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist, int here) {
        Autopilot.holdTombs();
        if (tttGapRoom != null && "Tic Tac Toe".equals(gapPuzzle)) {
            // Its board waits as long as it has to: a key the gap's room gave opens the way to the Quiz or Ice Fill first.
            Autopilot.closeAction();
            // The Quiz's last answer is not what goes first: it waits for its place in the route.
            if (!QuizPlan.lastFree() && decideQuiz(layout, rooms, dist) || decideIceFill(layout, rooms, dist)) {
                LOGGER.info("[AutoSecret] {} gap: {} left for what goes first - back to the board later", gapPuzzle, tttGapRoom);
                tttGapRoom = null;
                PuzzleWaits.back();
                puzzlesDone.remove(gapPuzzle);
                Autopilot.setHud(status, "before the board");
                return;
            }
        }
        if (!rushFirst(layout) && decideTttGap(layout, dist)) {
            Autopilot.setHud(status, gapPuzzle + " gap");
            return;
        }
        // Quiz First runs the Autopilot too (killer560, 2026-10-20 F6: Dungeon Autopilot ranked the Quiz like any puzzle
        // and never went, its way being behind wither doors): the Quiz and the way to it come before anything it ranks.
        if (Autopilot.waitForMap()) {
            status = "Waiting for the dungeon map";
            return;   // still DECIDE: asked again next tick
        }
        Autopilot.closeAction();
        if (Autopilot.awaitKeyAfterClear(layout, dist)) {
            Autopilot.setHud("Waiting for the key", "Blood First: the room's key is dropping");
            setPhase(Phase.SETTLE);
            return;
        }
        Autopilot.rushAgain(layout, dist, secreted);
        // A priority trip (Quiz First's walk-in, Ice Fill First) that would show a room worth an insta clear on the map
        // clears that room first (autopilot-instaclear-roomcost-1126); then the trip goes as before.
        RoomStatus.Room prio = priorityTrip(layout, rooms, Autopilot.distOnceOpen(layout, rooms, dist));
        Autopilot.Order o = prio == null ? null : Autopilot.instaOnTheWay(layout, rooms, dist, secreted, clearsDone,
                puzzlesDone, prio, prio.name() + " first", false);
        if (o == null && prio != null && !dist.containsKey(prio.room())) {
            o = Autopilot.doorToward(layout, prio.room(), dist, prio.name() + " first");   // behind a door already falling
        }
        if (o == null) {
            if (decideQuiz(layout, rooms, dist)) {
                Autopilot.setHud(status, "Quiz first");
                return;
            }
            // Ice Fill First runs the Autopilot too: before, only the Quiz's first cooldown reached it, so an Ice Fill
            // found mid-run (or a floor with no Quiz) waited for its turn in the tour (his 11-22 F7: found 20:09:01, done
            // 83 s later).
            if (decideIceFill(layout, rooms, dist)) {
                Autopilot.setHud(status, "Ice Fill first");
                return;
            }
            // Insta clears are the planner's since autopilot-menu-1126 (Allow Insta Clearing, Autopilot.instaSavings):
            // the old known-entry warp here (decideInstaClear) stays for Auto Secret alone.
            reopenShut();
            o = Autopilot.decide(layout, rooms, dist, secreted, clearsDone, puzzlesDone);
        }
        if (o == Autopilot.WAIT_KEY) {
            setPhase(Phase.SETTLE);
            return;
        }
        if (o.type() == Autopilot.Type.DOOR_FIRST) {
            if (doorFirst(layout, rooms, dist, o.why())) {
                return;
            }
            o = Autopilot.beginDeferred();
        }
        // A crypt kill the tab has yet to show: it follows or runs out in a few seconds, and the plan is made again.
        if (o.type() == Autopilot.Type.FINISH && (openingDoor >= 0 || Autopilot.holdFinishForKey(Minecraft.getInstance())
                || com.killer560.hub.scorecalc.ScoreCalculatorFeature.cryptsHeard() > 0)) {
            setPhase(Phase.SETTLE);
            return;
        }
        if (o.type() != Autopilot.Type.FINISH && !rushFirst(layout)
                && goBlessingChest(layout, rooms, dist, here, o.room() != null ? o.room().room() : -1, false)) {
            return;
        }
        if (comeBackFirst(layout, rooms, dist, here, o)) {
            return;
        }
        carryOut(layout, rooms, dist, here, o);
    }

    /** Sets off on the Autopilot's {@code o}. */
    private static void carryOut(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist, int here,
                                 Autopilot.Order o) {
        RoomStatus.Room r = o.room();
        switch (o.type()) {
            case SECRET -> {
                if (!goSecret(layout, r, dist, "-", "-")) {
                    setPhase(Phase.SETTLE);
                }
            }
            case CLEAR -> goClear(layout, r, dist);
            case PUZZLE -> goPuzzle(layout, r, dist);
            case EXPLORE -> {
                target = Autopilot.keyOf(r);
                targetRoomId = r.room();
                exploredTile = r.mainTile();
                status = "Exploring an unidentified room";
                LOGGER.info("[AutoSecret] autopilot: exploring the unidentified room at tile {}", r.mainTile());
                note(ModChat.text("Exploring an unidentified room"));
                if (here == r.room()) {
                    setPhase(Phase.SETTLE);
                } else {
                    pathToRoom(layout, r, Trip.EXPLORE);
                }
            }
            case GO_BACK -> {
                if (!goBack(layout, r, dist, "autopilot", o.why())) {
                    setPhase(Phase.SETTLE);
                }
            }
            case DOOR -> goToDoor(layout, o.door(), o.blood(), o.why());
            case DOOR_AHEAD -> {
                aheadNext = true;
                goToDoor(layout, o.door(), false, o.why());
                aheadNext = false;
            }
            case FINISH -> finishPilot(layout, rooms, dist, o);
            case KEY -> goKey(o.key(), o.why());
            default -> setPhase(Phase.SETTLE);
        }
    }

    /**
     * killer560, 2026-10-20: "sometimes it is still leaving behind a random room uncleared and going back at the very end
     * way out of its way" (F6: Quartz Knight counted cleared for its chest, left, and due again 32 s later from across the
     * floor). Before the Autopilot's pick takes him two rooms or more from a room the chest rule counts as cleared but the
     * map does not, that room is cleared now; one already due that he is next to again goes ahead of the pick
     * ({@link com.killer560.hub.autoclear.ChestClearRule#comeBackNear}).
     * @return true when the come-back was started instead of the pick
     */
    private static boolean comeBackFirst(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                         int here, Autopilot.Order o) {
        if (!AutoClearFeature.isAvailable() || Autopilot.stcSecretsLeft() || rushFirst(layout)) {
            return false;   // Secret Then Clear: the come-back is a normal clear in the clears phase (stcback-1202)
        }
        int next = -1;
        if (o.room() != null) {
            next = o.room().room();
        } else if (o.key() != null) {
            next = layout.roomAtWorld(o.key().x(), o.key().z());
        }
        String back = com.killer560.hub.autoclear.ChestClearRule.comeBackNear(layout, here, next,
                id -> dist.containsKey(id) && AutoClearFeature.isMobRoom(layout, id));
        if (back == null) {
            return false;
        }
        RoomStatus.Room room = null;
        for (RoomStatus.Room x : rooms) {
            if (back.equals(x.name())) {
                room = x;
            }
        }
        if (room == null || room.cleared()) {
            return false;
        }
        String instead = o.type() + (o.room() != null ? " " + o.room().name() : o.door() >= 0 ? " cell " + o.door() : "");
        Autopilot.dropCurrent("the chest rule's come-back to " + back + " goes first, while it is near");
        clearsDone.remove(back);
        LOGGER.info("[AutoSecret] autopilot: clearing {} now, while it is near (the chest rule's come-back) - before {}",
                back, instead);
        Autopilot.setHud("Clearing " + back, "come-back while near (chest rule), before " + instead);
        goClear(layout, room, dist);
        return true;
    }

    /**
     * Clear First with no mob room left on this side, or Party with no secret left on it (Autopilot.wantsBehindDoor): the
     * wither door with that work behind it goes before the held-back pick. With no key in hand or lying, a held-back CLEAR
     * runs (its room may drop the key), else a key room still standing on this side is cleared first; otherwise
     * decideWitherDoor fetches or waits for the key (a key room just cleared drops it a moment later).
     *
     * @return true when it went for a key room or a door; false = begin the held-back pick
     */
    private static boolean doorFirst(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                     String pick) {
        int want = Autopilot.wantsBehindDoor();
        String what = want == Autopilot.DOOR_FOR_CLEARS ? "mob clears" : "secrets";
        if (!witherKeyNear(layout, dist)) {
            if (Autopilot.deferredKind() == AutopilotPlanner.Kind.CLEAR) {
                LOGGER.info("[AutoSecret] autopilot: no Wither Key for the door to the {} left - {} first (its room may"
                        + " drop one)", what, pick);
                return false;
            }
            for (com.killer560.hub.autoclear.KeyRooms.Guard g : com.killer560.hub.autoclear.KeyRooms.guards(layout)) {
                for (RoomStatus.Room k : rooms) {
                    if (!g.blood() && k.room() == g.room() && dist.containsKey(k.room()) && !clearsDone.contains(k.name())) {
                        LOGGER.info("[AutoSecret] autopilot: the {} left wait behind a wither door - clearing key room {}"
                                + " first (instead of {})", what, k.name(), pick);
                        goClear(layout, k, dist);
                        return true;
                    }
                }
            }
        }
        if (decideWitherDoor(layout, rooms, dist, want)) {
            LOGGER.info("[AutoSecret] autopilot: the {} left wait behind a wither door - opening it before {}", what, pick);
            return true;
        }
        return false;
    }

    /** Goes to the room Save Room Before Blood still holds back, when nothing else can be done first; false: none, or it cannot. */
    private static boolean goHeldBack(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        Autopilot.Order o = pilot ? Autopilot.beginHeldBack(layout, rooms) : null;
        return o != null && (o.type() == Autopilot.Type.SECRET ? goSecret(layout, o.room(), dist, "-", "-")
                : o.type() == Autopilot.Type.GO_BACK && goBack(layout, o.room(), dist, "autopilot", o.why()));
    }

    /** Sets off for a blessing chest ({@link BlessingChests#pick}), dropping the pick until it is had. */
    private static boolean goBlessingChest(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                           int here, int next, boolean end) {
        RoomStatus.Room r = BlessingChests.pick(layout, rooms, dist, here, next, end, puzzlesDone);
        if (r == null) {
            return false;
        }
        Autopilot.dropCurrent("the blessing chest in " + r.name() + " first");
        target = r.name();
        targetRoomId = r.room();
        status = "Getting the blessing chest in " + r.name();
        LOGGER.info("[AutoSecret] autopilot: blessing chest in {} ({} room(s) away{})", r.name(), dist.get(r.room()),
                end ? ", nothing else left" : "");
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        if (here == r.room()) {
            setPhase(Phase.CHEST);
            return true;
        }
        return pathToRoom(layout, r, Trip.CHEST);
    }

    /** A Wither Key is in his hands or lies where he can reach it. */
    static boolean witherKeyNear(DungeonLayout layout, Map<Integer, Integer> dist) {
        Minecraft client = Minecraft.getInstance();
        return WitherDoorOpener.haveKey(client.player) || lyingWitherKey(client, layout, dist) != null;
    }

    /** Nothing left the planner wants: a wither door with something behind it, then (Solo) the blood door, then hand back. */
    private static void finishPilot(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                    Autopilot.Order o) {
        // A puzzle left on its auto's end is not checked yet, and its own secret is planned only then: wait for that.
        if (rooms.stream().anyMatch(r -> r.isType("PUZZLE") && r.unfound() > 0
                && !Autopilot.puzzleFinished(r)
                && com.killer560.hub.autopuzzles.AutoPuzzleActivity.endedDoneWithin(r.name(), 100))) {
            return;
        }
        // Secrets the S+ still needs, in rooms whose route ended short of them: back for those first, nearest first, each
        // room once, as Auto Secret's own endgame does (ap-stop289-1122: it opened the blood door and stopped at 289).
        AutopilotScore.State s = Autopilot.scoreState(layout, rooms);
        if (s.currentTotal() >= 0 && AutopilotScore.usefulSecrets(s) > 0 && goBackForMissed(layout, rooms, dist)) {
            return;
        }
        if (o.tryWither() && decideWitherDoor(layout, rooms, dist, 0)) {
            return;
        }
        if (goHeldBack(layout, rooms, dist)
                || goBlessingChest(layout, rooms, dist, layout.currentRoom(), -1, true)) {
            return;
        }
        if (o.tryWither() && witherKeyGone != null) {
            // The only way on is a wither door no key can open any more: stop now, not after a stand at it.
            endRun(o.why() + " - no wither key left to get for the wither door, over to you");
            return;
        }
        if (o.tryWither() && reviveDoors(layout)) {
            return;
        }
        int blood = layout.bloodDoor();
        if (o.openBlood() && blood >= 0 && layout.isLocked(blood) && !secreted.contains(doorName(blood))) {
            LOGGER.info("[AutoSecret] autopilot: {} - the blood door is still shut at the end", o.why());
            note(ModChat.text(o.why() + " - "), ModChat.value("opening the blood door"),
                    ModChat.dim(" (still shut at the end)"));
            goToDoor(layout, blood, true, o.why() + ": the blood door at the end");
            return;
        }
        if (s.currentTotal() < 300 && waitForStuck()) {
            return;
        }
        String why = o.why() + (Autopilot.bloodOpened() ? " - blood door open, over to you for the blood camp"
                : " - over to you");
        logLeft(rooms);
        endRun(why);
    }

    /**
     * Dungeons Autopilot ran out of things to reach: a Solo run goes to the green room and ends there; a Party run stops
     * where it is, after getting clear of any trap that reaches him there.
     */
    private static void endRun(String why) {
        ClearEta.finished(DungeonState.getFloor());
        boolean party = AutoSecretConfig.getInstance().getRunMode() == AutoSecretConfig.RunMode.PARTY;
        if (party ? HideWhenLow.goSafe(Minecraft.getInstance(), why) : HideWhenLow.goHome(Minecraft.getInstance(), why)) {
            String where = party ? "out of the trap's reach" : "to the green room";
            say(ModChat.bad("Stopped"), ModChat.dim(" - " + why + " - going " + where));
            status = "Going " + where;
            Autopilot.setHud("Finishing", where);
            return;
        }
        stop(why, false);
    }

    /** Ends a run whose stop line is already in chat. */
    static void stopQuietly(String reason) {
        quietStop = true;
        stop(reason, true);
        quietStop = false;
    }

    private static boolean quietStop;

    /** In the room being explored, and the map has what the visit was for: which room it is and how it is turned. */
    private static boolean exploredRead() {
        DungeonLayout layout = exploredTile < 0 ? null : DungeonLayout.current();
        int room = layout == null ? -1 : layout.roomOfCell(exploredTile);
        return room >= 0 && layout.currentRoom() == room && layout.entry(room) != null && layout.clayRotation(room) != null;
    }

    /**
     * Never stops with rooms still behind a wither door it gave up on (ap-roompick-1130; his 11-30 R5: door 27's trip was
     * refused, three rooms sat behind it, the blood door's path crossed it, and the run ended "nothing left it can reach").
     * The given-up wither doors are tried again, twice a run at most, after walking off the block when that works.
     */
    private static boolean reviveDoors(DungeonLayout layout) {
        if (doorRevives >= MAX_DOOR_REVIVES || !Autopilot.roomsBehindDoors()) {
            return false;
        }
        String blood = doorName(layout.bloodDoor());
        List<String> doors = new ArrayList<>();
        for (String t : secreted) {
            if (t.startsWith("the door at cell ") && !t.equals(blood)) {
                doors.add(t);
            }
        }
        if (doors.isEmpty()) {
            return false;
        }
        doorRevives++;
        doors.forEach(d -> {
            secreted.remove(d);
            tripFailures.remove(d);
        });
        LOGGER.info("[AutoSecret] autopilot: rooms are still behind {} - trying again ({}/{})", String.join(", ", doors),
                doorRevives, MAX_DOOR_REVIVES);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && WalkOut.begin(mc)) {
            deadBlocks.add(mc.player.blockPosition());
            beginTravel(Trip.RECOVER);
        } else {
            setPhase(Phase.SETTLE);
        }
        return true;
    }

    /**
     * Goes to pick up a dropped key: an Interactive Map warp onto the standable block nearest to it
     * ({@link com.killer560.hub.livemap.autoclear.TeleportUtils#nearestEtherwarpable}), then waits there for the pickup.
     * Hypixel picks a key up by being near it; the wiki gives no range (only a minister perk's +5 blocks), so it stands
     * as close as a warp can put it rather than trusting a number, and logs how far it was when the key went - that
     * distance on Hypixel is the measurement.
     */
    private static void goKey(com.killer560.hub.doorkeys.DungeonKeys.Dropped k, String why) {
        Minecraft client = Minecraft.getInstance();
        com.killer560.hub.doorkeys.DungeonKeys.fetching(k.id());
        keyTarget = k;
        keyLastDist = -1;
        keyWitherBefore = com.killer560.hub.doorkeys.DungeonKeys.witherKeys();
        keyBloodBefore = com.killer560.hub.doorkeys.DungeonKeys.bloodKey();
        target = (k.blood() ? "the Blood Key" : "the Wither Key") + " #" + k.id();
        targetRoomId = -1;
        status = "Picking up " + target;
        note(ModChat.text("Picking up the "), ModChat.value(k.blood() ? "Blood Key" : "Wither Key"), ModChat.dim(" - " + why));
        BlockPos at = BlockPos.containing(k.x(), k.y(), k.z());
        net.minecraft.world.phys.Vec3 keyPos = new net.minecraft.world.phys.Vec3(k.x(), k.y(), k.z());
        if (client.level != null && client.player != null
                && !com.killer560.hub.util.ClientChunks.isLoadedAt(client.level, at.getX(), at.getZ())) {
            // A key remembered from far off whose blocks he does not have (nor kept): nothing to stand on is known. Into the
            // farthest room on the way he has blocks of, then planned again from there.
            DungeonLayout layout = DungeonLayout.capture();
            int here = layout.currentRoom();
            // His own room too: another tile of a long one may be nearer.
            int[] step = AutoClearFeature.loadedRoomOnPath(client, layout, -1, DungeonMapPathfinder.findPath(layout, here,
                    layout.roomAtWorld(k.x(), k.z()), false), at, -1);
            if (step != null && step[1] == DungeonLayout.tileCell(client.player.getX(), client.player.getZ())) {
                step = null;
            }
            keyTarget = null;
            farTrips = farKey == k.id() ? farTrips + 1 : 0;
            farKey = k.id();
            trip = Trip.TO_KEY;
            AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
            ClearExecutor.setExternalOwner(true);
            if (farTrips > MAX_FAR_TRIPS || step == null || !AutoClearUtils.pathToRoom(layout, step[0], step[1], 0)) {
                ClearExecutor.setExternalOwner(false);
                tripFailed("no loaded room on the way brings it nearer");
                return;
            }
            LOGGER.info("[AutoSecret] key: #{}'s chunk is not loaded here - trip toward it into {} (tile {})", farKey,
                    layout.name(step[0]), step[1]);
            beginTravel(Trip.TO_KEY);
            return;
        }
        double d = client.player == null ? 99 : client.player.position().distanceTo(keyPos);
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        double range = cfg.keyPickupRange();
        double reach = Math.max(1.0, range - KEY_RANGE_MARGIN);
        if (d <= reach) {
            // Already within the pickup range: no warp, just wait for it to be picked up.
            keyGoal = client.player.blockPosition().below();
            LOGGER.info(String.format(java.util.Locale.US, "[AutoSecret] key: the %s key is %.1f blocks away, inside the"
                    + " %.1f-block pickup range - no warp", k.blood() ? "blood" : "wither", d, range));
            beginKeyWait();
            return;
        }
        keyGoal = com.killer560.hub.livemap.autoclear.TeleportUtils.standForKey(client.player, keyPos, reach, keyStandsFailed);
        if (keyGoal == null) {
            keyGoal = com.killer560.hub.livemap.autoclear.TeleportUtils.nearestEtherwarpable(at);
        }
        LOGGER.info(String.format(java.util.Locale.US, "[AutoSecret] key: going for the %s key at %.1f %.1f %.1f (%.1f blocks"
                        + " away, pickup range %.1f), standing on %s (%.1f from the key)",
                k.blood() ? "blood" : "wither", k.x(), k.y(), k.z(), d, range,
                keyGoal == null ? "nothing found" : keyGoal.toShortString(), keyGoal == null ? -1.0
                        : keyPos.distanceTo(new net.minecraft.world.phys.Vec3(keyGoal.getX() + 0.5, keyGoal.getY() + 1.0,
                        keyGoal.getZ() + 0.5))));
        if (keyGoal == null) {
            beginKeyWait();
            return;
        }
        // The stand is the nearest to him in a straight line, not along the warps: a path there can pass in range of the
        // key first, and the trip then ends on that landing (ClearExecutor.etherPathWithin).
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        ClearExecutor.setExternalOwner(true);
        ClearExecutor.etherPathWithin(keyGoal, keyPos, reach, false, null);
        beginTravel(Trip.KEY);
    }

    /** Stay this far inside the pickup range: the landing is a block, the range a measurement of feet. */
    private static final double KEY_RANGE_MARGIN = com.killer560.hub.livemap.autoclear.TeleportUtils.STAND_MARGIN;

    /** Stands a key was not reached or taken from: the next try goes to another one (Auto Clear's keyStandsFailed). */
    private static final Set<BlockPos> keyStandsFailed = new HashSet<>();

    private static void keyMissed() {
        if (keyGoal != null) {
            keyStandsFailed.add(keyGoal.immutable());
        }
        // The planner calls him "already there" for a stand it cannot land on within five blocks each way of him. Still
        // out of reach of the key after a try, so none of those is asked for again.
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        boolean shortOf = player != null
                && player.position().distanceTo(keyVec()) > AutoSecretConfig.getInstance().keyPickupRange();
        if (shortOf) {
            BlockPos under = player.blockPosition().below();
            BlockPos.betweenClosed(under.offset(-5, -5, -5), under.offset(5, 5, 5))
                    .forEach(near -> keyStandsFailed.add(near.immutable()));
        }
        // Short of the key with a stand still untried: not a try against it, the next trip goes there.
        if (!shortOf || com.killer560.hub.livemap.autoclear.TeleportUtils.standWithin(keyVec(), keyReach(),
                player.position(), keyStandsFailed) == null) {
            Autopilot.keyNotTaken(keyTarget.id());
        }
        keyTarget = null;
    }

    private static net.minecraft.world.phys.Vec3 keyVec() {
        return new net.minecraft.world.phys.Vec3(keyTarget.x(), keyTarget.y(), keyTarget.z());
    }

    private static double keyReach() {
        return Math.max(1.0, AutoSecretConfig.getInstance().keyPickupRange() - KEY_RANGE_MARGIN);
    }

    /** Keys the walk was already tried for (once each). */
    private static final Set<Integer> keyWalked = new HashSet<>();
    /** Farthest beyond the reach a key is walked to after the warps came up short. */
    private static final double KEY_WALK_SLACK = 8.0;

    /** The warps left him just short of the key: the last blocks on foot. */
    private static boolean walkToKey() {
        Minecraft client = Minecraft.getInstance();
        if (keyTarget == null || client.player == null || client.level == null || keyWalked.contains(keyTarget.id())) {
            return false;
        }
        net.minecraft.world.phys.Vec3 key = keyVec();
        double reach = keyReach();
        double d = client.player.position().distanceTo(key);
        if (d <= AutoSecretConfig.getInstance().keyPickupRange() || d > reach + KEY_WALK_SLACK) {
            return false;
        }
        com.killer560.hub.pathfinding.ShortWalk.Plan plan = null;
        for (int down = 0; plan == null && down <= 2; down++) {
            plan = com.killer560.hub.pathfinding.ShortWalk.plan(client.level, client.player,
                    BlockPos.containing(key).below(down), at -> at.distanceTo(key) <= reach);
        }
        if (plan == null) {
            return false;
        }
        if (Activities.isRunning("mapwarps")) {
            Activities.stop("mapwarps", "");
        }
        if (!WalkOut.to(client, plan, p -> p.position().distanceTo(key) <= reach)) {
            return false;
        }
        keyWalked.add(keyTarget.id());
        ClearExecutor.setExternalOwner(false);
        LOGGER.info(String.format(java.util.Locale.US, "[AutoSecret] key: the warps ended %.1f blocks short of it -"
                + " walking the rest", d));
        beginTravel(Trip.KEY);
        return true;
    }

    private static void beginKeyWait() {
        setPhase(Phase.KEY_WAIT);
    }

    /** The key already stepped away from once. */
    private static int keySteppedOff = -1;

    private static void tickKeyWait() {
        net.minecraft.client.player.LocalPlayer him = Minecraft.getInstance().player;
        BlockPos off = him == null || keyTarget == null || keySteppedOff == keyTarget.id() ? null
                : com.killer560.hub.livemap.autoclear.TeleportUtils.stepOffKey(him, keyVec(), keyReach(), phaseTicks, keyStandsFailed);
        if (off != null) {
            LOGGER.info(String.format(java.util.Locale.US, "[AutoSecret] key: #%d not taken after %d ticks at %.2f blocks with no"
                    + " free slot - stepping off it onto %s", keyTarget.id(), phaseTicks, keyLastDist, off.toShortString()));
            keySteppedOff = keyTarget.id();
            keyGoal = off;
            ClearExecutor.setExternalOwner(true);
            ClearExecutor.etherPathFast(off, null);
            beginTravel(Trip.KEY);
            return;
        }
        if (phaseTicks > KEY_WAIT_TICKS && !walkToKey()) {
            LOGGER.info(String.format(java.util.Locale.US, "[AutoSecret] key: still lying there after %d ticks %.2f blocks"
                    + " away - not picked up from here", KEY_WAIT_TICKS, keyLastDist));
            say(ModChat.bad("The key was not picked up"), ModChat.dim(String.format(java.util.Locale.US,
                    " from %.1f blocks - trying something else", keyLastDist)));
            keyMissed();
            stepOver();
        }
    }

    /**
     * While going for a key: true (and the trip ends) once the key is gone from the world or the team's count went up -
     * picked up, by him or a teammate. Records the distance it went at.
     */
    private static boolean keyGone(Minecraft client) {
        net.minecraft.world.entity.Entity e = client.level == null ? null : client.level.getEntity(keyTarget.id());
        boolean counted = keyTarget.blood() ? com.killer560.hub.doorkeys.DungeonKeys.bloodKey() == 1 && keyBloodBefore != 1
                : com.killer560.hub.doorkeys.DungeonKeys.witherKeys() > keyWitherBefore;
        if (e != null && !e.isRemoved() && !counted) {
            keyLastDist = client.player.position().distanceTo(e.position());
            return false;
        }
        // Gone from the CLIENT is not picked up: a stand far off simply leaves the client's tracking range while the
        // path swings away (142-sim-autopilot2 run 2: "picked up" from 102 blocks, five times over). Only near it - well
        // inside any pickup range, a minister perk's +5 included - or with the team's count up is it taken.
        double gone = Math.max(KEY_GONE_NEAR, AutoSecretConfig.getInstance().keyPickupRange() + 4.0);
        if (!counted && (keyLastDist < 0 || keyLastDist > gone)) {
            return false;
        }
        String line = com.killer560.hub.doorkeys.DungeonKeys.lastPickupLine();
        // Where he stands NOW against where the key lay: mid-warp the tick before is a whole hop back (run 1 logged
        // 38.17 for a pickup the sim made at 6.32). The server took it somewhere between the two.
        double now = client.player.position().distanceTo(new net.minecraft.world.phys.Vec3(keyTarget.x(), keyTarget.y(),
                keyTarget.z()));
        LOGGER.info(String.format(java.util.Locale.US, "[AutoSecret] key: picked up (%s) - %.2f blocks from it now, %.2f the"
                        + " tick before (pickup range %.1f); team now %d wither key(s), blood %d; chat: %s",
                counted ? "the team's count went up" : "the key left the world", now, keyLastDist,
                AutoSecretConfig.getInstance().keyPickupRange(), com.killer560.hub.doorkeys.DungeonKeys.witherKeys(),
                com.killer560.hub.doorkeys.DungeonKeys.bloodKey(), line));
        note(ModChat.good(keyTarget.blood() ? "Blood Key" : "Wither Key"), ModChat.dim(" picked up"));
        WalkOut.end(client.player, "the key is picked up");
        if (phase == Phase.TRAVEL && Activities.isRunning("mapwarps")) {
            Activities.stop("mapwarps", "");
        }
        ClearExecutor.setExternalOwner(false);
        keyTarget = null;
        if (phase == Phase.KEY_WAIT) {
            stepOver();
        } else {
            setPhase(Phase.SETTLE);   // cut mid-path: a warp already sent may still be answered
        }
        return true;
    }

    private static void goClear(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist) {
        goClear(layout, r, dist, pilot ? "autopilot: " : "Blood First: ");
    }

    /** Rooms Auto Clear gave up on this run (one more try each), and those still waiting for it: room to where he stood. */
    private static final Set<String> clearsGivenUp = new HashSet<>();
    private static final Map<String, String> clearsToReopen = new HashMap<>();
    /** Rooms given up for a mob nothing can hit: offered again once it moved, and waited for at the end of a run. */
    private static final Map<String, AutoClearFeature.Stuck> clearsStuck = new HashMap<>();
    /** With nothing else left, the one wait a run spends on them; with the give up before it, under one old search. */
    private static final int STUCK_WAIT_TICKS = 100;
    private static long stuckWaitEnd = -1;

    /** The room Auto Clear was handed from afar, the trip there its own (null none): no way there is a failed trip. */
    private static String clearFromAfar;

    private static void goClear(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist, String label) {
        clearsDone.add(r.name());
        target = r.name();
        targetRoomId = r.room();
        status = "Going to clear " + r.name();
        LOGGER.info("[AutoSecret] {}clear {} ({} room(s) away) - Auto Clear", label, r.name(), dist.get(r.room()));
        note(ModChat.text("Clearing "), ModChat.value(r.name()));
        // A room next door (an open way in, by dist) goes straight to Auto Clear, which warps to the block that reaches its
        // mobs: a trip to the door first, then the map's flip (~10 ticks), only delayed the first shot (acslow-1121).
        // So does a room with known spawn spots at any distance an open way leads to: Auto Clear goes for those
        // (mobspots-1202). One with no open way stays a map trip, which fails and picks on; Auto Clear would wait at the door.
        Integer away = dist.get(r.room());
        clearFromAfar = null;
        // A tomb step goes by the map trip: from afar Auto Clear only answers that a cleared room is cleared.
        if (layout.currentRoom() == r.room() || !AutoClearFeature.princeGoing(r.name())
                && (keyRoomOnTheWay(layout, r.room()) || away != null && away <= 1)
                || away != null && !AutoClearFeature.princeGoing(r.name())
                && AutoClearFeature.hasSpawnSpots(layout, r.room())) {
            clearFromHere();
            return;
        }
        pathToRoom(layout, r, Trip.CLEAR);
    }

    /**
     * Hands {@link #target} to Auto Clear with nothing travelled yet. Not {@link #arrived}: he is nowhere new, so what
     * failed from this block stands until the clear gets done.
     */
    private static void clearFromHere() {
        Minecraft mc = Minecraft.getInstance();
        noWayOver();
        if (mc.player != null) {
            lastArrival = mc.player.blockPosition();
        }
        clearFromAfar = target;
        trip = Trip.CLEAR;
        handToAutoClear();
    }

    /**
     * A {@link com.killer560.hub.autoclear.KeyRooms} room nobody has been in is {@code room} or on the map trip to it: no
     * map trip goes there (an etherwarp in can insta clear it and lose the key - killer560, 2026-10-20); Auto Clear is
     * handed the room where he stands and walks in through the door itself.
     */
    private static boolean keyRoomOnTheWay(DungeonLayout layout, int room) {
        int here = layout.currentRoom();
        int key = com.killer560.hub.autoclear.KeyRooms.mustNotWarpInto(layout, room) ? room
                : com.killer560.hub.autoclear.KeyRooms.unenteredKeyRoomOnTheWay(layout, here, room);
        if (key < 0 || key == here) {
            return false;
        }
        LOGGER.info("[AutoSecret] key room: {} {} and nobody has been in it - Auto Clear walks in{}", layout.name(key),
                com.killer560.hub.autoclear.KeyRooms.describe(com.killer560.hub.autoclear.KeyRooms.guardOf(layout, key)),
                key == room ? "" : " on the way to " + layout.name(room));
        return true;
    }

    private static void goPuzzle(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist) {
        goPuzzle(layout, r, dist, "Water Board".equals(r.name()) && layout.currentRoom() != r.room() ? AutoWater.chestLeft() : null);
    }

    /** {@link #goPuzzle}, warping onto {@code spot} (the block to stand on) when it is given. */
    private static void goPuzzle(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist, BlockPos spot) {
        puzzlesDone.add(r.name());
        target = r.name();
        targetRoomId = r.room();
        puzzleSince = com.killer560.hub.autopuzzles.AutoPuzzleActivity.clock();
        status = "Going to the puzzle " + r.name();
        LOGGER.info("[AutoSecret] autopilot: puzzle {} ({} room(s) away) - its Auto Puzzles auto", r.name(),
                dist.get(r.room()));
        note(ModChat.text("Puzzle: "), ModChat.value(r.name()));
        if (spot != null) {
            etherPathTo(spot, Trip.PUZZLE);
            return;
        }
        if (layout.currentRoom() == r.room()) {
            setPhase(Phase.PUZZLE_WAIT);
            return;
        }
        pathToRoom(layout, r, Trip.PUZZLE);
    }

    /** Waits where he is for a door someone else must open (a blood door, a wither door with no reachable side). */
    private static void waitForTeammate(String what) {
        if (!what.equals(lastWaiting)) {
            lastWaiting = what;
            LOGGER.info("[AutoSecret] waiting: {} behind a closed door", what);
            say(ModChat.text("Waiting for a teammate to open the way to "), ModChat.value(what));
        }
        status = "Waiting for a door: " + what;
        setPhase(Phase.WAITING);
    }

    private static void decideEndgame(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        // Unfinished puzzles nobody else is doing, nearest first.
        List<RoomStatus.Room> puzzles = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (r.isType("PUZZLE") && !r.cleared() && !r.failed() && !"Unknown".equals(r.name())
                    && !puzzlesDone.contains(r.name()) && dist.containsKey(r.room())) {
                puzzles.add(r);
            }
        }
        if (rushFirst(layout)) {
            puzzles.clear();
        }
        puzzles.sort(Comparator.comparingInt(r -> dist.get(r.room())));
        // Fastest Total: puzzles and clears are one list, nearest first (an uncleared room next door before a puzzle across
        // the map, then back), instead of every puzzle first and the clears after.
        if (fastestTotal() && cfg.isAutoClearRooms()) {
            RoomStatus.Room nearClear = null;
            for (RoomStatus.Room r : rooms) {
                if (dist.containsKey(r.room()) && needsClear(layout, r)
                        && (nearClear == null || dist.get(r.room()) < dist.get(nearClear.room()))) {
                    nearClear = r;
                }
            }
            int nearPuzzle = Integer.MAX_VALUE;
            for (RoomStatus.Room p : puzzles) {
                if (!RoomStatus.teammateInside(p.cells())) {
                    nearPuzzle = Math.min(nearPuzzle, dist.get(p.room()));
                }
            }
            if (nearClear != null && dist.get(nearClear.room()) < nearPuzzle) {
                LOGGER.info("[AutoSecret] endgame: uncleared room {} ({} room(s) away) before the puzzles (nearest {} away)"
                        + " - Auto Clear (Fastest Total)", nearClear.name(), dist.get(nearClear.room()),
                        nearPuzzle == Integer.MAX_VALUE ? "-" : String.valueOf(nearPuzzle));
                goClear(layout, nearClear, dist, "endgame (Fastest Total): ");
                return;
            }
        }
        for (RoomStatus.Room r : puzzles) {
            puzzlesDone.add(r.name());
            if (RoomStatus.teammateInside(r.cells())) {
                LOGGER.info("[AutoSecret] puzzle {}: a teammate is in it - left to them", r.name());
                note(ModChat.value(r.name()), ModChat.dim(": a teammate is on it"));
                continue;
            }
            target = r.name();
            targetRoomId = r.room();
            puzzleSince = com.killer560.hub.autopuzzles.AutoPuzzleActivity.clock();
            LOGGER.info("[AutoSecret] endgame: puzzle {} ({} room(s) away)", r.name(), dist.get(r.room()));
            status = "Going to the puzzle " + r.name();
            note(ModChat.text("Secrets done - going to the puzzle "), ModChat.value(r.name()));
            if (layout.currentRoom() == r.room()) {
                setPhase(Phase.PUZZLE_WAIT);
                return;
            }
            if (pathToRoom(layout, r, Trip.PUZZLE)) {
                return;
            }
        }
        // An uncleared room.
        List<RoomStatus.Room> uncleared = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (!clearedForUs(layout, r) && !"Unknown".equals(r.name()) && !clearsDone.contains(r.name()) && dist.containsKey(r.room())
                    && !r.isType("PUZZLE") && !r.isType("TRAP") && !r.isType("BLOOD") && !r.isType("ENTRANCE")
                    && !r.isType("FAIRY")) {
                uncleared.add(r);
            }
        }
        uncleared.sort(Comparator.comparingInt(r -> dist.get(r.room())));
        boolean handOffRooms = cfg.isAutoClearRooms() && AutoClearFeature.isAvailable();
        if (!handOffRooms || uncleared.isEmpty()) {
            // Nothing left on this side but a closed door: open it (killer560, 2026-10-06).
            if (decideWitherDoor(layout, rooms, dist, 0)) {
                return;
            }
            // The room before blood, held back for last: everything else is done or waits on a teammate's door, so it
            // is the last thing Auto Secret itself can do - now it goes.
            if (heldPreBlood != null && dist.containsKey(heldPreBlood.room())) {
                RoomStatus.Room last = heldPreBlood;
                heldPreBlood = null;
                LOGGER.info("[AutoSecret] {} (in front of the blood door): the only rooms left wait behind a door - it is "
                        + "the last room now", last.name());
                if (goSecret(layout, last, dist, last.name(), blockedSecrets == null ? "none" : blockedSecrets)) {
                    return;
                }
            }
            if (blockedSecrets != null) {
                waitForTeammate(blockedSecrets);
                return;
            }
        }
        // Without Auto Clear the uncleared room is the last trip (it hands back there), so missed secrets come first: after
        // it the go-back below was never reached (goback-weigh-1127: 1127-sim-ap-goback-partial stopped at Bridges).
        if (!uncleared.isEmpty() && !handOffRooms && goBackForMissed(layout, rooms, dist)) {
            return;
        }
        if (!uncleared.isEmpty()) {
            RoomStatus.Room r = uncleared.get(0);
            clearsDone.add(r.name());
            target = r.name();
            targetRoomId = r.room();
            boolean handOff = cfg.isAutoClearRooms() && AutoClearFeature.isAvailable();
            LOGGER.info("[AutoSecret] endgame: uncleared room {} ({} room(s) away) - {}", r.name(), dist.get(r.room()),
                    handOff ? "Auto Clear" : "then hand back");
            status = "Going to the uncleared room " + r.name();
            note(ModChat.text("Going to the uncleared room "), ModChat.value(r.name()),
                    ModChat.dim(handOff ? " - Auto Clear clears it" : ""));
            Trip t = handOff ? Trip.CLEAR : Trip.FINAL;
            if (layout.currentRoom() == r.room() || handOff && keyRoomOnTheWay(layout, r.room())) {
                if (handOff) {
                    clearFromHere();
                } else {
                    arrived(t);
                }
                return;
            }
            if (pathToRoom(layout, r, t)) {
                return;
            }
        }
        if (goBackForMissed(layout, rooms, dist)) {
            return;
        }
        if (!waitForStuck()) {
            stop("nothing left to do - over to you", false);
        }
    }

    /** Offers a room given up for a stuck mob again once it can be hit; never from the blood room, where he is camping. */
    private static void reopenUnstuck(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        if (clearsStuck.isEmpty()
                || rooms.stream().anyMatch(r -> r.isType("BLOOD") && r.room() == layout.currentRoom())) {
            return;
        }
        clearsStuck.entrySet().removeIf(e -> {
            if (AutoClearFeature.stillStuck(layout, e.getKey(), e.getValue())) {
                return false;
            }
            clearsDone.remove(e.getKey());
            Autopilot.clearOwed();
            LOGGER.info("[AutoSecret] {}: open again - its mob can be hit now", e.getKey());
            return true;
        });
    }

    /** With nothing else left but such a room, the run looks again for a short while before ending. */
    private static boolean waitForStuck() {
        if (clearsStuck.isEmpty()) {
            return false;
        }
        if (stuckWaitEnd < 0) {
            stuckWaitEnd = endTicks + STUCK_WAIT_TICKS;
        }
        if (endTicks >= stuckWaitEnd) {
            return false;
        }
        String what = String.join(", ", clearsStuck.keySet());
        if (!what.equals(lastWaiting)) {
            lastWaiting = what;
            LOGGER.info("[AutoSecret] waiting: {} has a mob nothing can hit until it moves", what);
            say(ModChat.text("Waiting for a mob to move in "), ModChat.value(what));
        }
        status = "Waiting for a mob to move: " + what;
        setPhase(Phase.WAITING);
        return true;
    }

    /** Rooms sent back to once each, for a secret their route ended without (see {@link #goBackForMissed}). */
    private static final Set<String> revisited = new HashSet<>();
    /** RouteExecutor's stop reason for a USE_ITEM node whose item he does not carry. */
    private static final String MISSING_ITEM = " is not in the hotbar";
    /** Rooms whose route ended for an item not in his hotbar, with that item: no going back while it is still missing. */
    private static final Map<String, String> missingItem = new HashMap<>();

    /**
     * killer560, 2026-10-19: "if it gets to the end of a run for the auto clearer, has done puzzles and everything and not
     * enough secrets are collected go back to rooms it thinks it missed a secret in." Once the rest of the floor is done,
     * a room whose route ended with secrets still uncounted (the route ran to its end, so it was skipped as "got") is
     * visited once more for them, the cheapest per missing secret first. Each room is sent back to at most once. Under the
     * Autopilot the planner weighs go-backs with everything else ({@link Autopilot#decide}); this is its fallback.
     */
    private static boolean goBackForMissed(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        if (fastestTotal() && AutoSecretConfig.getInstance().isSkipUnneededSecrets()
                && com.killer560.hub.scorecalc.ScoreCalculatorFeature.currentResult() != null) {
            AutopilotScore.State s = Autopilot.scoreState(layout, rooms);
            if (s.currentTotal() >= 0 && s.totalSecrets() > 0 && AutopilotScore.usefulSecrets(s) <= 0) {
                if (planSaid.add("goBack")) {
                    LOGGER.info("[AutoSecret] endgame: no going back for missed secrets - the S+ needs no more ({} of {}"
                            + " found, score {})", s.secretsFound(), s.totalSecrets(), s.currentTotal());
                }
                return false;
            }
        }
        // The cheapest per missing secret first (goback-weigh-1127): the trip plus only the nodes that missed, so a far room
        // missing one secret waits behind a near one missing three.
        RoomStatus.Room best = null;
        double bestRate = -1;
        for (RoomStatus.Room r : rooms) {
            GoBack gb = dist.containsKey(r.room()) ? goBackNodes(r) : null;
            if (gb == null) {
                continue;
            }
            double rate = AutopilotPlanner.goBack(r.name(), gb.missing(), Autopilot.travelSeconds(layout, r, dist.get(r.room())),
                    AutopilotEstimates.goBackWork(r.name(), gb.nodes()), false, -1).rate();
            if (rate > bestRate) {
                best = r;
                bestRate = rate;
            }
        }
        return best != null && goBack(layout, best, dist, "endgame", String.format(Locale.US, "%.2f secrets a second",
                bestRate));
    }

    /** A room worth going back to: the secrets it is missing and the only nodes of its route that would run again. */
    record GoBack(int missing, List<RouteNode> nodes) {
    }

    /**
     * Whether a room whose route ran may be gone back to, and for what (null: never). Each room is sent back to at most
     * once; never the room whose last secret is still being taken where he stands, a room given up, one {@link
     * #worthGoingBack} refuses, one with every secret counted, or one where no node can be named for what is missing.
     */
    static GoBack goBackNodes(RoomStatus.Room r) {
        GoBack gb = goBackAll(r);
        com.killer560.hub.autoroutes.RouteBooms.Part part = gb == null || gb.nodes().isEmpty() ? null : BoomPlan.of(r.name());
        if (part == null) {
            return gb;
        }
        List<RouteNode> nodes = part.kept(gb.nodes());
        int missing = part.worth(gb.missing(), gb.nodes());
        return missing + BoomPlan.crypts(nodes) > 0 ? new GoBack(missing, nodes) : fetchBack(r);
    }

    /** {@link #goBackNodes} with a Superboom for every node of it. */
    static GoBack goBackAll(RoomStatus.Room r) {
        GoBack routed = routedGoBack(r);
        if (routed != null || !pilot || !SecretFetch.on() || !secreted.contains(r.name()) || revisited.contains(r.name())
                || r.name().equals(leaveWaitRoom) || r.isType("TRAP")) {
            return routed;
        }
        return fetchBack(r);
    }

    /** Only the secrets its route never takes, null without one. */
    private static GoBack fetchBack(RoomStatus.Room r) {
        int missed = pilot && SecretFetch.on() && !revisited.contains(r.name()) ? SecretFetch.count(r) : 0;
        return missed > 0 ? new GoBack(missed, List.of()) : null;
    }

    private static GoBack routedGoBack(RoomStatus.Room r) {
        if (routeShut(r.name()) || pilot && countComing(r)) {
            return null;
        }
        // A route that ran with none of the room's secrets taken (a clear's entry fired its start node) is gone back to
        // like the sweep does, once, while the S+ still needs secrets: from the room he is in it costs a fraction of the trip
        // the endgame would make (acblood-1204: Rare Overgrown's secret a 3 s trip at the end of floor 2, Multi Warp off).
        int[] none = pilot && !revisited.contains(r.name()) ? roomCount(r.name()) : null;
        if (pilot && (AutopilotScore.sweeping() || none != null && none[0] == 0
                && com.killer560.hub.autoroutes.RouteRunMemory.routeCompletedThisRun(r.name()))) {
            return sweepBack(r);
        }
        // Never the room whose last secret is still being taken where he stands (leaveWaitRoom): Deathmite, Staircase
        // and Melon ran their whole route again for a chest that registered 9 ticks later (acrun-1126-pm).
        if (!secreted.contains(r.name()) || revisited.contains(r.name()) || r.secrets() <= 0 || r.isType("TRAP")
                || r.name().equals(leaveWaitRoom)
                || com.killer560.hub.autoroutes.RouteRunMemory.givenUpIn(r.name()) || !worthGoingBack(r)) {
            return null;
        }
        int[] counted = roomCount(r.name());
        if (counted == null || counted[0] >= counted[1]) {
            return null;
        }
        Route route = RouteStore.getInstance().forRoom(r.name());
        int gettable = com.killer560.hub.autoroutes.SecretCoverage.reachable(r.name(), route, counted[1],
                counted[1] - counted[0]);
        List<RouteNode> missed = com.killer560.hub.autoroutes.RouteRunMemory.missedNodes(route);
        if (missed.isEmpty()) {
            if (planSaid.add("goBackAll:" + r.name())) {
                LOGGER.info("[AutoSecret] endgame: no going back to {} ({}/{}) - every node of its route ran and every"
                        + " secret wait in it was met, so no node can be named for the missing secret(s) and another"
                        + " run would find nothing new", r.name(), counted[0], counted[1]);
            }
            return null;
        }
        if (fetchOnly(r, route, missed)) {
            return fetchBack(r);
        }
        // A missed node is something the route has, whatever the room's coverage says.
        return new GoBack(gettable > 0 ? gettable : counted[1] - counted[0], missed);
    }

    /**
     * Every secret the room still reads short was taken just now and is not counted yet: a go-back on that reading runs
     * the route again for nothing.
     */
    static boolean countComing(RoomStatus.Room r) {
        return r.unfound() > 0 && com.killer560.hub.autoroutes.RouteRunMemory.uncountedInLast(r.name(), TAKE_TIMEOUT_TICKS)
                >= r.unfound();
    }

    /**
     * Solo from 300 (afterblood-1203, killer560 12-03: "it should have opened blood then gone to do more secrets left after
     * getting the 300"): a room the map still shows short of its secrets is gone back to once more in the sweep, whatever
     * ran before - for the nodes that missed, else its whole route (a click that never registered still counted its wait
     * as met: his Staircase skull, 12-03; a chest just out of reach of the crouched last node: his Chains), else, with no
     * route (a finished puzzle such as Tic Tac Toe), the room alone; what still lies there is then fetched
     * ({@link #fetchNext}). Once a room a sweep ({@link #sweptAgain}), never the blood room, the entrance or a trap room
     * (Autopilot.trapCandidate retries an uncleared one), nor a room short only of bats or crypts its route gave up on.
     */
    static GoBack sweepBack(RoomStatus.Room r) {
        String n = r.name();
        if (r.unfound() <= 0 || sweptAgain.contains(n) || n.equals(leaveWaitRoom) || "Unknown".equals(n)
                || r.isType("TRAP") || r.isType("BLOOD") || r.isType("ENTRANCE") || !worthGoingBack(r)
                || r.isType("PUZZLE") && !Autopilot.puzzleFinished(r)) {
            return null;
        }
        Route route = RouteStore.getInstance().forRoom(n);
        boolean routed = route != null && route.startNode() != null;
        int gettable = com.killer560.hub.autoroutes.SecretCoverage.reachable(n, route, r.secrets(), r.unfound());
        List<RouteNode> nodes = routed ? com.killer560.hub.autoroutes.RouteRunMemory.missedNodes(route) : List.of();
        if (gettable <= 0 && !nodes.isEmpty()) {
            gettable = r.unfound();   // a missed node is something the route has, whatever the room's coverage says
        }
        if (!secreted.contains(n) && !r.isType("PUZZLE")
                || gettable <= com.killer560.hub.autoroutes.RouteRunMemory.givenUpCount(route)) {
            return null;   // never run or tried, or short only of what it gave up on or cannot reach
        }
        // Every node ran: with Pick Up Missed Secrets on what is left is gone to on its own, not by the whole route again.
        if (routed && nodes.isEmpty() && !(pilot && SecretFetch.on() && SecretFetch.count(r) >= r.unfound())) {
            nodes = com.killer560.hub.autoroutes.RouteRunMemory.sweepNodes(route);
        }
        return new GoBack(gettable, fetchOnly(r, route, nodes) ? List.of() : nodes);
    }

    /** Every secret still short is one the route never takes, and no crypt is wanted of it: fetched on their own. */
    private static boolean fetchOnly(RoomStatus.Room r, Route route, List<RouteNode> nodes) {
        return pilot && SecretFetch.on() && !nodes.isEmpty() && SecretFetch.leftBy(route, r.name()) >= r.unfound()
                && (pilotNeedsNoCrypt() || BoomPlan.crypts(nodes) == 0);
    }

    /** Whether the sweep from 300 already went back to {@code room} once (see {@link #sweepBack}). */
    static boolean sweptAgain(String room) {
        return sweptAgain.contains(room);
    }

    /** Sends him back to {@code r} for its missed nodes, once ({@code by}: "endgame" or "autopilot", for the log). */
    private static boolean goBack(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist, String by,
                                  String why) {
        GoBack gb = goBackNodes(r);
        List<RouteNode> redo = gb != null ? gb.nodes() : com.killer560.hub.autoroutes.RouteRunMemory.missedNodes(
                RouteStore.getInstance().forRoom(r.name()));
        boolean sweep = pilot && AutopilotScore.sweeping() && sweptAgain.add(r.name());
        revisited.add(r.name());
        secreted.remove(r.name());
        LOGGER.info("[AutoSecret] {}: {} ended its route short of its secrets - going back for them ({} room(s) away; {}){}",
                by, r.name(), dist.get(r.room()), why, sweep ? " - the sweep's one more visit" : "");
        note(ModChat.text("Going back for the missed secrets in "), ModChat.value(r.name()));
        return goMissed(layout, r, dist, redo);
    }

    /**
     * The go-back trip: only the nodes of the room's route that missed (never fired, or a secret wait never met), from the
     * nearest of them, never the whole route again (killer560, 11-27: "itll miss a secret and redo the whole room wasting
     * a bunch of time"); the sweep's {@code redo} may be the whole route, or none (the room alone, then {@link #fetchNext}).
     */
    private static boolean goMissed(DungeonLayout layout, RoomStatus.Room r, Map<Integer, Integer> dist,
                                    List<RouteNode> redo) {
        target = r.name();
        targetRoomId = r.room();
        LOGGER.info("[AutoSecret] target {}: {} unfound, {} room(s) away; going back for {} node(s) of its route: {}",
                r.name(), r.unfound(), dist.get(r.room()), redo.size(), redo.stream().map(n -> n.type.name()).toList());
        status = "Secreting " + r.name() + " (" + r.unfound() + " unfound)";
        if (redo.isEmpty()) {
            secreted.add(r.name());   // no node to run: only what lies there is fetched
            return layout.currentRoom() == r.room() ? fetchNext(Minecraft.getInstance(), r.name())
                    : pathToRoom(layout, r, Trip.FETCH);
        }
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        routeCompletionsSeen = RouteExecutor.completions();
        routeStartsSeen = RouteExecutor.starts();
        walkWarps = 0;
        // Nothing of the route ran (his Pipes 12-04: all 23 nodes missed): the visit starts at the route's own start node, whose
        // landing the planner aims at exactly, not at the nearest node - #9's block only took a landing 5 blocks off and the
        // route never armed, twice.
        Route whole = RouteStore.getInstance().forRoom(r.name());
        if (whole != null && whole.startNode() != null && redo.size() >= whole.nodes().size()
                && AutoRoutesFeature.warpToStartNode(layout, r.room())) {
            LOGGER.info("[AutoSecret] {}: none of its route ran - the go-back starts at its start node", r.name());
            beginTravel(Trip.START_NODE);
            return true;
        }
        if (!AutoRoutesFeature.warpOntoMissed(layout, r.room(), redo)) {
            secreted.add(r.name());
            LOGGER.info("[AutoSecret] {}: no node it missed can be warped onto - skipped", r.name());
            return false;
        }
        beginTravel(Trip.WALK_NODE);
        return true;
    }

    /** Rooms the sweep from 300 went back to (once each, {@link #sweepBack}). */
    private static final Set<String> sweptAgain = new HashSet<>();
    /** Secret spots ({@link BlockPos#asLong}) the sweep went to this run: each once. */
    private static final Set<Long> fetchTried = new HashSet<>();
    /** Stands warped for that landed short of their secret: the next try takes another, {@link #FETCH_STANDS} at most. */
    private static final Set<BlockPos> fetchShort = new HashSet<>();
    private static final int FETCH_STANDS = 3;
    private static final double FETCH_WIDE_REACH = 4.3;
    private static BlockPos fetchStand;
    /** The spot of the secret being fetched ({@link #fetchNext}), or null for a trip into the room first. */
    private static BlockPos fetchSpot;
    /** Ticks a fetched secret is waited for at its stand: Secret Aura's re-try comes 1 s after a click that did not take. */
    private static final int FETCH_WAIT_TICKS = 40;
    /** Ticks a room he warped into for its leftovers is looked at: the client is told of its items after he lands. */
    private static final int FETCH_LOOK_TICKS = 3;
    /** Feet to an item's position for a pickup, and feet to a chest's or skull's center for Secret Aura's click. */
    private static final double FETCH_ITEM_REACH = 1.0;
    private static final double FETCH_NEAR_ROUTE = 6.0;
    private static final double FETCH_CLICK_REACH = 2.8;

    /**
     * Solo from 300, at the end of a route in a room the map still shows short (afterblood-1203): the nearest secret of
     * the room that still lies there - an item on the floor (his Staircase item 5 blocks from its stand, picked up by hand
     * after the stop), a shut secret chest or an essence skull Secret Aura has not seen taken - is gone to, a warp onto the
     * nearest stand in reach (the key trip's {@link com.killer560.hub.livemap.autoclear.TeleportUtils#standWithin}) or none when it is
     * already in reach, and the pickup or Secret Aura takes it ({@link Phase#FETCH_WAIT}). Each spot once a run, never a
     * stand outside the room. A chest a lever shuts away ({@link com.killer560.hub.secrets.TicTacToeSecret}) has its lever
     * gone to first. False when nothing is left to fetch.
     */
    /** Real positions of the nodes of {@code room}'s route while he stands in it; empty with no route. */
    private static List<net.minecraft.world.phys.Vec3> routeNodesHere(String room) {
        Route route = RouteStore.getInstance().forRoom(room);
        com.killer560.hub.autoroutes.RouteCoords.Frame f = com.killer560.hub.autoroutes.RouteCoords.Frame.current();
        if (route == null || f == null || !room.equals(f.roomName())) {
            return List.of();
        }
        List<net.minecraft.world.phys.Vec3> out = new ArrayList<>();
        for (RouteNode n : route.nodes()) {
            out.add(com.killer560.hub.autoroutes.RouteCoords.toReal(f, n.x(), n.y(), n.z()));
        }
        return out;
    }

    /**
     * A secret his route passes near (within {@link #FETCH_NEAR_ROUTE} of a node), or any secret in a room with no route.
     * A secret his route keeps away from is one he leaves on purpose (Bridges' far chest, killer560 12-02: "i will never do
     * that chest"), so the sweep never detours for it.
     */
    private static boolean nearRoute(List<net.minecraft.world.phys.Vec3> nodes, BlockPos at) {
        net.minecraft.world.phys.Vec3 c = net.minecraft.world.phys.Vec3.atCenterOf(at);
        return nodes.isEmpty() || nodes.stream().anyMatch(v -> v.distanceToSqr(c) <= FETCH_NEAR_ROUTE * FETCH_NEAR_ROUTE);
    }

    /** The step under way toward a secret the route leaves ({@link SecretFetch}), or null. */
    private static SecretFetch.Go fetchGo;
    /** The secret that step is for, when the first one began, and the lag mark of the wait for it. */
    private static com.killer560.hub.autoroutes.MissedSecrets.Secret fetchSecret;
    private static long fetchStarted;
    private static long fetchLag;
    /** A finished route's last secret is waited for before what it leaves is gone to. */
    private static boolean waitTaking;

    private static boolean fetchLeft(Minecraft client, String room) {
        RoomStatus.Room r = roomNamed(room);
        if (r == null || r.unfound() <= 0 || client.player == null || client.level == null) {
            return false;
        }
        DungeonLayout layout = DungeonLayout.capture();
        if (layout.currentRoom() != r.room()) {
            return false;
        }
        double perSecret = Double.MAX_VALUE;
        if (!AutopilotScore.sweeping() && !SecretFetch.lastNow) {
            AutopilotScore.State s = Autopilot.scoreState(layout, RoomStatus.rooms());
            if (s.currentTotal() >= 0 && s.totalSecrets() > 0 && AutopilotScore.usefulSecrets(s) <= 0) {
                return false;
            }
            perSecret = Autopilot.secondsPerSecret(s);
        }
        // A go-back was priced by the planner already; a detour from where he stands is priced here.
        boolean priced = !AutopilotScore.sweeping() && !revisited.contains(room);
        SecretFetch.Go go = SecretFetch.next(client, layout, r, priced, perSecret);
        if (go == null) {
            com.killer560.hub.autoroutes.MissedSecrets.fetching(null);
            fetchSecret = null;   // or one taken later is timed and named as the next room's
            return false;
        }
        if (!go.secret().equals(fetchSecret)) {
            fetchSecret = go.secret();
            fetchStarted = ClearExecutor.clientTick();
        }
        com.killer560.hub.autoroutes.MissedSecrets.fetching(go.secret());
        fetchGo = go;
        fetchSpot = go.spot();
        target = room;
        targetRoomId = r.room();
        status = "Fetching a missed " + go.secret().kind().name().toLowerCase(Locale.ROOT) + " in " + room;
        LOGGER.info("[MissedSecrets] {}: {} for {} from {}, it lies at {} (tick {})", room, go.how(), go.secret().name(),
                client.player.blockPosition().toShortString(), BlockPos.containing(go.at()).toShortString(),
                ClearExecutor.clientTick());
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        switch (go.how()) {
            case WAIT, LOOK -> {
                fetchLag = com.killer560.hub.util.ServerLag.mark();
                setPhase(Phase.FETCH_WAIT);
            }
            case WALK -> {
                beginTravel(Trip.FETCH);
                if (!WalkOut.to(client, go.walk(), p -> SecretFetch.arrived(p.position(), go.at(), go.reach()))) {
                    fetchStepped(client, false);
                }
            }
            case DIG -> {
                beginTravel(Trip.FETCH);
                if (!PocketBreakOut.digWalls(client, go.walls())) {
                    fetchStepped(client, true);
                }
            }
            case WARP -> {
                ClearExecutor.setExternalOwner(true);
                ClearExecutor.etherPathWithin(go.stand(), go.at(), go.reach() + SecretFetch.LANDING_SLACK, false, null);
                beginTravel(Trip.FETCH);
            }
        }
        return true;
    }

    /** A walk or a dig toward a missed secret ended: the next step, from where he is now. */
    private static void fetchStepped(Minecraft client, boolean ok) {
        if (!ok && fetchGo != null) {
            SecretFetch.noWalk(fetchGo.secret());
        }
        if (!fetchNext(client, target)) {
            stepOver();
        }
    }

    /** At the spot for a missed secret: until it is taken, its item moves off, or the wait runs out. */
    private static void tickFetchMissed(Minecraft mc) {
        SecretFetch.Go go = fetchGo;
        if (go.how() == SecretFetch.How.LOOK) {
            if ((mc.player.onGround() && phaseTicks >= 1 || phaseTicks > 10) && !fetchNext(mc, target)) {
                stepOver();
            }
            return;
        }
        boolean item = go.secret().kind() == com.killer560.hub.autoroutes.MissedSecrets.Kind.ITEM;
        boolean taken = com.killer560.hub.autoroutes.MissedSecrets.gotThisRun(go.secret())
                || !item && com.killer560.hub.cheatutils.SecretAuraFeature.isDone(go.spot());
        if (!taken) {
            net.minecraft.world.entity.item.ItemEntity lying = item ? SecretFetch.itemOf(mc.level, go.spot()) : null;
            if (noRoomFor(mc, lying)) {
                SecretFetch.noRoom(go.secret());
                LOGGER.info("[MissedSecrets] {}: {} left - the inventory is full", target, go.secret().name());
                if (!fetchNext(mc, target)) {
                    stepOver();
                }
                return;
            }
            // Seen only now, or fallen or pushed out of pickup range: on to where it lies.
            boolean moved = lying != null && phaseTicks >= 3
                    && (!go.seen() || mc.player.position().distanceTo(lying.position()) > 1.3)
                    && !waitedAbove(mc, go, lying.position());
            if (!moved && phaseTicks <= SecretFetch.waitTicks(go, fetchLag)) {
                return;
            }
            if (!moved) {
                SecretFetch.missed(go.secret());
                LOGGER.info("[MissedSecrets] {}: {} not taken after {} tick(s)", target, go.secret().name(), phaseTicks);
            }
        }
        if (!fetchNext(mc, target)) {
            stepOver();
        }
    }

    /** He waits by the spot for an item sunk under it that no stand gets him nearer to. */
    private static boolean waitedAbove(Minecraft mc, SecretFetch.Go go, net.minecraft.world.phys.Vec3 lying) {
        return SecretFetch.sunk(lying, go.spot())
                && SecretFetch.arrived(mc.player.position(), net.minecraft.world.phys.Vec3.atBottomCenterOf(go.spot()), go.reach())
                && com.killer560.hub.livemap.autoclear.TeleportUtils.standWithin(lying, go.reach(), mc.player.position()) == null;
    }

    /**
     * A lying item his full inventory will not take: Sell When Nearly Full sells here and now when it can, else it is not
     * waited for. @return true: give it up.
     */
    private static boolean noRoomFor(Minecraft mc, net.minecraft.world.entity.item.ItemEntity lying) {
        return lying != null && com.killer560.hub.util.PickupRoom.cannotTake(mc.player, lying, phaseTicks)
                && !SellWhenFull.holdsStep(mc, false);
    }

    private static void noteFetched() {
        if (fetchSecret == null || !com.killer560.hub.autoroutes.MissedSecrets.gotThisRun(fetchSecret)
                && !com.killer560.hub.cheatutils.SecretAuraFeature.isDone(fetchGo == null ? BlockPos.ZERO : fetchGo.spot())) {
            return;
        }
        double seconds = (ClearExecutor.clientTick() - fetchStarted) / 20.0;
        com.killer560.hub.autoroutes.MissedSecrets.fetched(fetchSecret, seconds);
        LOGGER.info("[MissedSecrets] {}: {} taken, {} s after setting off", fetchSecret.room(), fetchSecret.name(), seconds);
        com.killer560.hub.autoroutes.MissedSecrets.fetching(null);
        fetchSecret = null;
    }

    private static boolean fetchNext(Minecraft client, String room) {
        noteFetched();
        fetchSpot = null;
        fetchGo = null;
        fetchStand = null;
        if (pilot && SecretFetch.on() && fetchLeft(client, room)) {
            return true;
        }
        RoomStatus.Room r = roomNamed(room);
        if (!pilot || !AutopilotScore.sweeping() || r == null || r.unfound() <= 0 || client.player == null
                || client.level == null) {
            return false;
        }
        DungeonLayout layout = DungeonLayout.capture();
        if (layout.currentRoom() != r.room()) {
            return false;
        }
        net.minecraft.world.phys.Vec3 feet = client.player.position();
        List<BlockPos> items = com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomItemSecrets();
        List<BlockPos> spots = new ArrayList<>(items);
        spots.addAll(com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomSecretSpots());
        List<net.minecraft.world.phys.Vec3> nodes = routeNodesHere(room);
        BlockPos best = null;
        net.minecraft.world.phys.Vec3 bestAt = null;
        BlockPos held = SecretFetch.heldSpot(room);
        for (BlockPos spot : spots) {
            if (spot.equals(held)) {
                continue;
            }
            BlockPos at = com.killer560.hub.secrets.TicTacToeSecret.step(spot);
            net.minecraft.world.phys.Vec3 lies = fetchTried.contains(at.asLong()) || !nearRoute(nodes, spot) ? null
                    : leftAt(client, at, items.contains(at));
            if (lies != null && (bestAt == null || feet.distanceToSqr(lies) < feet.distanceToSqr(bestAt))) {
                best = at;
                bestAt = lies;
            }
        }
        if (best == null) {
            return false;
        }
        fetchTried.add(best.asLong());
        fetchSpot = best;
        target = room;
        targetRoomId = r.room();
        status = "Fetching a secret left in " + room;
        // After a short landing the close stands may be sealed off: any stand the aura still reaches from will do.
        double reach = items.contains(best) ? FETCH_ITEM_REACH : fetchShort.isEmpty() ? FETCH_CLICK_REACH : FETCH_WIDE_REACH;
        if (items.contains(best) && SecretFetch.sunk(bestAt, best)
                && com.killer560.hub.livemap.autoclear.TeleportUtils.standWithin(bestAt, reach, feet, fetchShort) == null) {
            bestAt = net.minecraft.world.phys.Vec3.atBottomCenterOf(best);
        }
        if (SecretFetch.arrived(feet, bestAt, reach)) {
            LOGGER.info("[AutoSecret] sweep: {} still has the secret at {} in reach ({} unfound) - waiting for it", room,
                    best.toShortString(), r.unfound());
            setPhase(Phase.FETCH_WAIT);
            return true;
        }
        BlockPos stand = com.killer560.hub.livemap.autoclear.TeleportUtils.standWithin(bestAt, reach, feet, fetchShort);
        fetchStand = stand;
        if (stand == null || layout.roomAtWorld(stand.getX() + 0.5, stand.getZ() + 0.5) != r.room()) {
            LOGGER.info("[AutoSecret] sweep: no stand in {} within {} of the secret at {} - left", room, reach,
                    best.toShortString());
            return fetchNext(client, room);
        }
        LOGGER.info("[AutoSecret] sweep: {} still has the secret at {} ({} unfound) - warping onto {} for it", room,
                best.toShortString(), r.unfound(), stand.toShortString());
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        ClearExecutor.setExternalOwner(true);
        ClearExecutor.etherPathWithin(stand, bestAt, reach + SecretFetch.LANDING_SLACK, false, null);
        beginTravel(Trip.FETCH);
        return true;
    }

    /** Where the secret of {@code at} still lies to be taken, or null: an item not picked up, a shut chest, a skull. */
    private static net.minecraft.world.phys.Vec3 leftAt(Minecraft client, BlockPos at, boolean item) {
        net.minecraft.world.phys.Vec3 c = net.minecraft.world.phys.Vec3.atCenterOf(at);
        if (item) {
            List<net.minecraft.world.entity.item.ItemEntity> lying = com.killer560.hub.autoroutes.RouteRunMemory.gotNear(
                    "item", c, 2.5) ? List.of() : client.level.getEntitiesOfClass(
                    net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(at).inflate(2.0));
            return lying.isEmpty() ? null : lying.get(0).position();
        }
        if (!client.level.isLoaded(at)) {
            return null;
        }
        net.minecraft.world.level.block.state.BlockState s = client.level.getBlockState(at);
        // Tic Tac Toe's chest is sent only once he is some seven blocks from it: air there is no sign that it is gone.
        com.killer560.hub.roomdatabase.RoomEntry in = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        if (s.isAir() && in != null && com.killer560.hub.secrets.TicTacToeSecret.ROOM.equals(in.name)
                && com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomChestSecrets().contains(at)) {
            return c;
        }
        if (s.is(net.minecraft.world.level.block.Blocks.LEVER)) {
            // Waited at until the chest it opens can be gone to, not only until it is down.
            com.killer560.hub.secrets.TicTacToeSecret.Locked l = com.killer560.hub.secrets.TicTacToeSecret.locked();
            return l != null && (l.shut() || !l.doorOpen()) ? c : null;
        }
        if (com.killer560.hub.cheatutils.SecretAuraFeature.isDone(at)) {
            return null;
        }
        boolean chest = s.is(net.minecraft.world.level.block.Blocks.CHEST)
                || s.is(net.minecraft.world.level.block.Blocks.TRAPPED_CHEST);
        boolean skull = s.is(net.minecraft.world.level.block.Blocks.PLAYER_HEAD)
                || s.is(net.minecraft.world.level.block.Blocks.PLAYER_WALL_HEAD);
        if (chest && com.killer560.hub.util.ChestWindows.lidOpen(client.level, at)) {
            return null;
        }
        return chest || skull ? c : null;
    }

    /** At a fetched secret's stand: the next one once it is taken, or after {@link #FETCH_WAIT_TICKS}. */
    private static void tickFetchWait() {
        Minecraft mc = Minecraft.getInstance();
        if (waitTaking) {
            if (phaseTicks <= TAKE_TIMEOUT_TICKS && takingHere(mc, target, roomCount(target), phaseTicks) != null) {
                return;
            }
            waitTaking = false;
            if (!fetchNext(mc, target)) {
                stepOver();
            }
            return;
        }
        if (fetchGo != null) {
            tickFetchMissed(mc);
            return;
        }
        if (fetchSpot == null && phaseTicks < FETCH_LOOK_TICKS) {
            return;
        }
        boolean taken = fetchSpot == null || mc.level == null || leftAt(mc, fetchSpot,
                com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomItemSecrets().contains(fetchSpot)) == null;
        // A warp may only land near its stand (an unreachable block): short of a chest's reach, another stand is tried.
        if (!taken && phaseTicks > 5 && fetchStand != null && fetchShort.size() < FETCH_STANDS && mc.player != null
                && mc.player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(fetchSpot))
                > FETCH_WIDE_REACH) {
            LOGGER.info("[AutoSecret] sweep: the warp for the secret at {} landed out of its reach - trying another stand",
                    fetchSpot.toShortString());
            fetchShort.add(fetchStand);
            fetchStand = null;
            fetchTried.remove(fetchSpot.asLong());
            if (!fetchNext(mc, target)) {
                stepOver();
            }
            return;
        }
        if (!taken && phaseTicks <= FETCH_WAIT_TICKS && !noRoomFor(mc, SecretFetch.itemOf(mc.level, fetchSpot))) {
            return;
        }
        LOGGER.info("[AutoSecret] sweep: {} in {} {} after {} tick(s)", fetchSpot == null ? "nothing seen"
                : "the secret at " + fetchSpot.toShortString(), target, fetchSpot == null ? "yet" : taken ? "is taken"
                : "was not taken - left", phaseTicks);
        if (!fetchNext(mc, target)) {
            stepOver();
        }
    }

    /** The rooms the map still shows short at the Autopilot's stop, and what was done there (afterblood-1203). */
    private static void logLeft(List<RoomStatus.Room> rooms) {
        List<String> left = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (r.unfound() > 0 && !"Unknown".equals(r.name())) {
                left.add(r.name() + " " + (r.secrets() - r.unfound()) + "/" + r.secrets() + " (" + r.type().toLowerCase(Locale.ROOT)
                        + (secreted.contains(r.name()) ? ", route done" : "") + (sweptAgain.contains(r.name())
                        ? ", gone back after 300" : "") + (r.cleared() ? "" : ", not cleared") + ")");
            }
        }
        if (!left.isEmpty()) {
            LOGGER.info("[AutoSecret] autopilot: stopping with secrets left in {}", String.join(", ", left));
        }
    }

    /**
     * Whether a room whose route ran is worth a trip back for its missed secrets (acrun-1126-noon, his F7 at 11:37:00:
     * New Trap's Just Cleared route had run, and the endgame took him back to it for its 2 other secrets, then to Ritual
     * whose route had stopped for a Bat Wand he does not carry, 13 s before the wither door to 6 rooms). Never a trap room
     * (killer560: "in trap, it will only ever do the one secret needed to clear the room"), never a room whose route
     * stopped for an item that is still not in his hotbar.
     */
    static boolean worthGoingBack(RoomStatus.Room r) {
        if (r.isType("TRAP")) {
            return false;
        }
        String item = missingItem.get(r.name());
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        return item == null || p != null && com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlot(p, item) >= 0;
    }

    /**
     * killer560, 2026-10-06: never wait at a door while anything else is useful; but when the ONLY thing left before it
     * can go further is a closed wither door, Auto Secret opens it - goes to it with the Interactive Map's own door
     * pathing ({@link AutoClearUtils#pathToDoor}, the Locked Door key's call, which stands two blocks back on this side
     * of a closed door) and right-clicks it ({@link WitherDoorOpener}) with the team's wither key; with no key it waits
     * there and says so; a teammate opening it first just lets it carry on. Of the closed wither doors it can reach,
     * the one whose far side holds the most: unfound secrets of identified rooms beyond it, plus one per unidentified or
     * uncleared room there, plus one when the map shows nothing past it yet; nearest first on a tie.
     *
     * {@code want} (Autopilot.DOOR_FOR_*) counts only that work beyond a door: mob rooms to clear, or unfound secrets
     * (an unidentified room counts for either); 0 counts both.
     *
     * @return true when it is going to a door or is at one
     */
    /** The shut wither door with the most work behind it ({@code want} as in decideWitherDoor), or null. */
    private record DoorPick(int cell, int rooms, String what) {
    }

    private static DoorPick witherDoorPick(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                           int want) {
        int here = layout.currentRoom();
        int best = -1;
        int bestScore = 0;
        int bestDist = Integer.MAX_VALUE;
        String bestWhat = null;
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (layout.doorType(idx) != DungeonLayout.DOOR_WITHER || !layout.isLocked(idx)
                    || secreted.contains(doorName(idx))) {
                continue;
            }
            int[] near = DungeonMapPathfinder.resolve(layout, here, idx, false);
            if (near == null || near[2] == Integer.MAX_VALUE) {
                continue; // another closed door is in front of this one
            }
            int farCell = 2 * idx - near[1];
            int far = farCell >= 0 && farCell < DungeonLayout.GRID * DungeonLayout.GRID ? layout.roomOfCell(farCell) : -1;
            int unfound = 0;
            int others = 0;
            if (far < 0) {
                others = 1; // the map shows nothing past it yet: assume more rooms
            } else {
                for (RoomStatus.Room r : rooms) {
                    if (dist.containsKey(r.room()) || r.isType("BLOOD")) {
                        continue;
                    }
                    if (r.room() != far && DungeonMapPathfinder.findPath(layout, far, r.room(), true) == null) {
                        continue;
                    }
                    if ("Unknown".equals(r.name())) {
                        others++;
                    } else {
                        unfound += want == Autopilot.DOOR_FOR_CLEARS ? 0 : r.unfound();
                        others += r.cleared() || want == Autopilot.DOOR_FOR_SECRETS || want != 0
                                && (r.isType("PUZZLE") || r.isType("FAIRY") || r.isType("TRAP")) ? 0 : 1;
                    }
                }
            }
            int score = unfound + others;
            if (score > 0 && DungeonLayout.doorOpening(idx)) {
                score += 1000;   // already on its way out: no key to spend, nothing to wait for
            }
            if (score > bestScore || score == bestScore && score > 0 && near[2] < bestDist) {
                best = idx;
                bestScore = score;
                bestDist = near[2];
                bestWhat = unfound + " unfound secret(s), " + others + " room(s) to explore or clear";
            }
        }
        return best < 0 || DungeonMapPathfinder.getDoorPos(layout, here, best) == null ? null
                : new DoorPick(best, bestDist, bestWhat);
    }

    private static boolean decideWitherDoor(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                            int want) {
        DoorPick pick = witherDoorPick(layout, rooms, dist, want);
        if (pick == null) {
            return false;
        }
        int best = pick.cell();
        int bestDist = pick.rooms();
        String bestWhat = pick.what();
        // A shut wither door and no key, while a Wither Key lies in a room it can reach: the key first (simmobs2-1101, a sim
        // floor with mobs: Auto Clear handed Multicolored back the tick its last mob died, before the key's stand reached
        // the client, and Auto Secret then waited at the door it opens for the rest of the run, 12 minutes).
        Minecraft client = Minecraft.getInstance();
        witherKeyGone = null;
        if (WitherDoorOpener.haveKey(client.player) || DungeonLayout.doorOpening(best)) {
            keyGoneSaid = false;
        } else {
            com.killer560.hub.doorkeys.DungeonKeys.Dropped lying = lyingWitherKey(client, layout, dist);
            if (lying != null) {
                LOGGER.info(String.format(Locale.US, "[AutoSecret] wither door at cell %d wants a key and Wither Key #%d lies"
                        + " in %s - picking it up first", best, lying.id(), layout.name(layout.roomAtWorld(lying.x(),
                        lying.z()))));
                goKey(lying, "the wither door on the way wants a key");
                return true;
            }
            if (Autopilot.holdFinishForKey(client)) {
                setPhase(Phase.SETTLE);   // the room just cleared shows the key its last mob dropped 2-5 ticks later
                return true;
            }
            // No key lying anywhere: a room on this side counted as cleared only for its chest may still hold a key (it
            // drops at the room's last starred death, and a Wither Key opens any wither door) - clear it now instead of
            // waiting at the door. Not only KeyRooms' guard of THIS door: the sim keys the room before Fairy or a puzzle
            // too (26.2 fullclear: Mossy, 25 s at door 27).
            for (int room : dist.keySet()) {
                String name = layout.name(room);
                if (name != null && com.killer560.hub.autoclear.ChestClearRule.clearedInItsEyes(layout, room)
                        && !com.killer560.hub.autoclear.AutoClearTargets.isClearedOnMap(layout, room)
                        && com.killer560.hub.autoclear.ChestClearRule.returnNow(name, "no Wither Key lies anywhere and the"
                        + " wither door at cell " + best + " is shut")) {
                    LOGGER.info("[AutoSecret] wither door at cell {} wants a key: {} counted as cleared only for its chest"
                            + " - clearing it first (its key drops at its last starred death)", best, name);
                    setPhase(Phase.DECIDE);
                    return true;
                }
            }
            String open = reopenUncleared(layout, dist);
            if (open != null) {
                LOGGER.info("[AutoSecret] wither door at cell {} wants a key: {} is not cleared on the map after all - back to"
                        + " it first", best, open);
                setPhase(Phase.DECIDE);
                return true;
            }
            if (want == 0 && goHeldBack(layout, rooms, dist)) {
                return true;   // a door nobody can open yet never costs him the saved room
            }
            // No key, none lying and no room left on this side that could drop one (ac-keyroom-1129: his 11-29 runs 7 and
            // 11 stood at the door "No wither key" until he stopped them, the key room insta cleared): said once, and the
            // door is not gone to - the caller carries on with what is left, or stops.
            witherKeyGone = witherKeyGone(client, layout, rooms, dist);
            if (witherKeyGone != null) {
                if (!keyGoneSaid) {
                    keyGoneSaid = true;
                    LOGGER.info("[AutoSecret] wither door at cell {} cannot be opened: no Wither Key and none left to get ({})"
                            + " - not waiting at it", best, witherKeyGone);
                    say(ModChat.bad("No wither key and none left to get"), ModChat.dim(" - " + witherKeyGone
                            + "; not waiting at the wither door"));
                }
                return false;
            }
        }
        String said = best + "|" + bestWhat;
        if (!said.equals(lastDoorSaid)) {
            lastDoorSaid = said;
            LOGGER.info("[AutoSecret] wither door at cell {}: {} beyond it, {} room(s) away - the only way on", best,
                    bestWhat, bestDist);
            note(ModChat.text("Nothing left on this side - going to the wither door"), ModChat.dim(" (" + bestWhat
                    + " beyond it)"));
        }
        goToDoor(layout, best, false, null);
        return true;
    }

    /** Why the last {@link #decideWitherDoor} found no Wither Key can be had any more, or null. */
    private static String witherKeyGone;
    /** The "none left to get" line was said (once, until a key is in hand again or a new run). */
    private static boolean keyGoneSaid;

    /**
     * Why no Wither Key can be had any more, or null while one still can: a teammate may bring one (Party, or the team's
     * count above 0), one lies somewhere, or a mob room he can reach is not cleared on the map yet (a key drops at a
     * room's last starred death, and the map's flip and the key's stand come a few ticks after it).
     */
    private static String witherKeyGone(Minecraft client, DungeonLayout layout, List<RoomStatus.Room> rooms,
                                        Map<Integer, Integer> dist) {
        if (AutoSecretConfig.getInstance().getRunMode() == AutoSecretConfig.RunMode.PARTY || keyTarget != null
                || com.killer560.hub.doorkeys.DungeonKeys.witherKeys() > 0) {
            return null;
        }
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.known(client)) {
            if (!k.blood() && !Autopilot.keyGivenUp(k.id())) {
                return null;
            }
        }
        for (RoomStatus.Room r : rooms) {
            if (dist.containsKey(r.room()) && !r.cleared()
                    && !com.killer560.hub.autoclear.AutoClearTargets.isClearedOnMap(layout, r.room())
                    && !r.isType("PUZZLE") && !r.isType("TRAP") && !r.isType("BLOOD") && !r.isType("ENTRANCE")
                    && !r.isType("FAIRY")) {
                return null;
            }
        }
        String lost = KeyRooms.lostAtDoor();
        return lost == null ? "every mob room on this side is cleared and no key dropped"
                : lost + " was insta cleared when its wither door opened";
    }

    /** Dropped Wither Keys a wait at a door has already re-decided for (each once). */
    private static final Set<Integer> keysSeenAtDoor = new HashSet<>();

    /** A dropped Wither Key this door wait has not re-decided for yet (once per key). */
    private static boolean keyAppearedAtDoor(Minecraft client) {
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.dropped(client)) {
            if (k.blood() == doorBlood && !Autopilot.keyGivenUp(k.id()) && keysSeenAtDoor.add(k.id())) {
                LOGGER.info("[AutoSecret] waiting at the {} door at cell {}: key #{} appeared - deciding again",
                        doorBlood ? "blood" : "wither", doorCell, k.id());
                return true;
            }
        }
        return false;
    }

    /** The nearest dropped Wither Key in a room it can reach now ({@code dist}), not given up on; null when none. */
    private static com.killer560.hub.doorkeys.DungeonKeys.Dropped lyingWitherKey(Minecraft client, DungeonLayout layout,
                                                                                Map<Integer, Integer> dist) {
        com.killer560.hub.doorkeys.DungeonKeys.Dropped best = null;
        double bestD = Double.MAX_VALUE;
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.known(client)) {
            if (k.blood() || Autopilot.keyGivenUp(k.id())) {
                continue;
            }
            int room = layout.roomAtWorld(k.x(), k.z());
            if (room < 0 || !dist.containsKey(room) || client.player == null) {
                continue;
            }
            double d = client.player.position().distanceToSqr(k.x(), k.y(), k.z());
            if (d < bestD) {
                bestD = d;
                best = k;
            }
        }
        return best;
    }

    /**
     * Goes to a door's near side with the Interactive Map's door pathing ({@link AutoClearUtils#pathToDoor}, two blocks
     * back from it) and then opens it in {@link Phase#DOOR}. {@code blood}: the blood door (Dungeon Autopilot only).
     */
    private static void goToDoor(DungeonLayout layout, int cell, boolean blood, String why) {
        if (cell == openingDoor) {
            return;   // the next work is behind the door he stands at: leaveOpeningDoor goes on waiting for it
        }
        int here = layout.currentRoom();
        BlockPos goal = here < 0 ? null : DungeonMapPathfinder.getDoorPos(layout, here, cell);
        if (cell != doorCell || blood != doorBlood) {
            resetDoor();
        }
        doorAhead = aheadNext;
        doorCell = cell;
        doorBlood = blood;
        doorGoal = goal;
        doorLock = DungeonLayout.doorBlock(cell);
        target = doorName(cell);
        targetRoomId = -1;
        if (why != null) {
            LOGGER.info("[AutoSecret] going to the {} door at cell {}: {}", blood ? "blood" : "wither", cell, why);
        }
        if (goal == null || failDoorTrips > 0) {
            failDoorTrips = Math.max(0, failDoorTrips - 1);
            tripFailed("no way to the door from here");
            return;
        }
        if (doorSealed.contains(cell)) {
            // Its own stand is a pocket (his 11-30 R5, door 27): the nearest stand beside it that a warp can leave.
            BlockPos beside = com.killer560.hub.livemap.autoclear.TeleportUtils.nearestWithWayOut(goal, doorLock, 4, 8);
            if (beside == null) {
                tripFailed("no stand by the door leads back out");
                return;
            }
            LOGGER.info("[AutoSecret] the door at cell {}: its own stand {} has no way out - landing on {} beside it", cell,
                    goal.toShortString(), beside.toShortString());
            doorGoal = beside;
            AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
            ClearExecutor.setExternalOwner(true);
            ClearExecutor.etherPath(beside, null);
            status = blood ? "Going to the blood door" : "Going to the wither door";
            beginTravel(Trip.DOOR);
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && client.player.blockPosition().distSqr(goal) <= 9) {
            beginDoor();
            return;
        }
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        ClearExecutor.setExternalOwner(true);
        if (!AutoClearUtils.pathToDoor(layout, cell, false)) {
            ClearExecutor.setExternalOwner(false);
            tripFailed("the map would not path to the door");
            return;
        }
        status = blood ? "Going to the blood door" : "Going to the wither door";
        beginTravel(Trip.DOOR);
    }

    /** For the testkit: this many door trips fail as if the map had no way there (a sim floor always has one). */
    private static int failDoorTrips;

    public static void failDoorTripsForTest(boolean on) {
        failDoorTrips = on ? Integer.MAX_VALUE : 0;
    }

    /** For the testkit: the next {@code n} door trips fail (ap-roompick-1130: a door given up, then taken back). */
    public static void failDoorTripsForTest(int n) {
        failDoorTrips = Math.max(0, n);
    }

    static String doorName(int cell) {
        return "the door at cell " + cell;
    }

    private static void resetDoor() {
        WitherDoorOpener.cancel();
        doorCell = -1;
        doorBlood = false;
        doorAhead = false;
        doorGoal = null;
        doorLock = null;
        doorClicks = 0;
        doorClickKeys = Integer.MIN_VALUE;
        doorLastClickTick = -1000;
        noKeySaid = false;
        unmadeSaid = false;
        doorOpeningTick = -1;
    }

    /** Face Door on Arrival: the Interactive Map's own turn to the wither or blood door, before this tick's click aims. */
    static void faceDoorOnArrival(int cell) {
        if (cell >= 0 && AutoSecretConfig.getInstance().isFaceDoorOnArrival()) {
            AutoClearUtils.faceDoor(cell);
        }
    }

    private static void beginDoor() {
        LOGGER.info("[AutoSecret] at the {} door at cell {}", doorBlood ? "blood" : "wither", doorCell);
        setPhase(Phase.DOOR);
        doorLastClickTick = -1000;
        faceDoorOnArrival(doorCell);
        if (AutoSecretConfig.getInstance().isFaceDoorOnArrival() && DungeonLayout.doorShut(doorCell, doorBlood)) {
            WitherDoorOpener.face(doorLock);   // faced on arrival, whether or not the click is held
        }
        tickDoor(); // the click is asked for in the arrival tick, not the next (acwaits-1121)
    }

    /**
     * The failsafe (killer560, 2026-10-20: a wither door "was tried too early, and failed"): while the door still reads
     * shut {@link #DOOR_CLICK_GAP_TICKS} after a click (counted from the tick {@link WitherDoorOpener} finished it), it
     * is clicked again, up to {@link #DOOR_CLICKS} (about a second), then one line and it waits for a teammate. Open is
     * only the map's door going unlocked (the server's blocks), so a late server answer is just the next try. Until then
     * it was three clicks 40 ticks apart.
     */
    private static final int DOOR_CLICKS = 12;
    /** Ticks a click needs for the server's blocks to show: 4-6 on a zero-ping server (which tick it lands on), plus the round trip;
     *  a retry sooner clicked a door that was already opening (1122-sim-ap-door-go, 6 ticks: two clicks). */
    private static final int DOOR_CLICK_GAP_TICKS = 7;
    private static int doorGapTicks() { return DOOR_CLICK_GAP_TICKS + (com.killer560.hub.util.PingTracker.automationMs() + 49) / 50; }
    /** Ticks after our click spent the key that the door is taken to be on its way out, not "no key". */
    private static final int DOOR_OPENING_TICKS = 40;

    /** Testkit only (docs/TESTING-HOOKS.md): one warp {@link #doorDone} makes in place of a decision, on a server with no map. */
    public static BlockPos doorNextForTest;

    /** The door it is at is gone (the blood door: going): carried on, decided in this tick. */
    private static void doorDone(Minecraft client, boolean opening) {
        LOGGER.info("[AutoSecret] the {} door at cell {} is {} ({} click(s) of ours, {} tick(s) at it) - carrying on{}",
                doorBlood ? "blood" : "wither", doorCell, opening ? "opening" : "open", doorClicks, phaseTicks,
                doorOpeningTick < 0 ? "" : " (barriers from tick " + doorOpeningTick + ")");
        note(ModChat.good(doorBlood ? "Blood door open" : "Wither door open"), ModChat.dim(" - carrying on"));
        if (doorBlood) {
            Autopilot.onBloodDoorOpened();
        }
        boolean opened = opening || doorOpeningTick >= 0;
        resetDoor();
        lastDoorSaid = null;
        setPhase(Phase.DECIDE);
        if (opened) {
            // acrev-door-1122: the next trip is planned on the tick the barriers go, not a tick later, and its first
            // warp (AOTV in hand, sneak heard while the door opened) goes on the same.
            if (!clickComing(client)) {
                ClearExecutor.primeNextWarp();
            }
            if (doorNextForTest != null) {
                ClearExecutor.setExternalOwner(true);
                ClearExecutor.etherDirectFast(doorNextForTest, null);
                return;
            }
            decide(client);
        }
    }

    /** At the door: open it if the team has a key; otherwise wait, saying so; carry on the moment it reads open. */
    private static void tickDoor() {
        Minecraft client = Minecraft.getInstance();
        // The door's own blocks, not a whole layout built every tick; open = the whole opening is clear, so the next
        // trip goes the same tick with nothing left to settle (acslow-1121: the 10-tick SETTLE after every door).
        // No step of the Autopilot lies behind the blood door, so that one is done with once the server takes it away.
        boolean opening = doorCell >= 0 && DungeonLayout.doorOpening(doorCell);
        if (doorCell < 0 || !DungeonLayout.doorShut(doorCell, doorBlood) || doorBlood && opening) {
            doorDone(client, opening);
            return;
        }
        if (WitherDoorOpener.isBusy()) {
            doorLastClickTick = phaseTicks; // the gap to the next try runs from the click going, not from asking for it
            return;
        }
        String kind = doorBlood ? "blood" : "wither";
        if ((doorBlood || pilot) && doorClicks > 0 && phaseTicks - doorLastClickTick < doorGapTicks() && !clickComing(client)) {
            ClearExecutor.primeNextWarp();   // the next trip goes on the server's answer to this click
        }
        if (opening && (doorClicks > 0 ? phaseTicks - doorLastClickTick : phaseTicks) < DOOR_OPENING_TICKS) {
            // Hypixel took our click: the door's blocks are barriers for ~14 ticks before they go (his log 11-22: click,
            // barriers 3 ticks on, air 14 after that). No second click; the next warp is made ready meanwhile. Barriers
            // on arrival with no click of ours: the door was opened on the way in (his 12-03 15:55:20, a key spent while
            // the trip flew; 14 ticks "No wither key" with the next warp not made ready) - the same wait.
            if (doorOpeningTick < 0) {
                doorOpeningTick = phaseTicks;
                LOGGER.info("[AutoSecret] the {} door at cell {} is opening ({}) - the next warp goes the tick it clears",
                        kind, doorCell, doorClicks > 0 ? (phaseTicks - doorLastClickTick) + " tick(s) after our click"
                                : "opened before he got there");
                if (leaveOpeningDoor(client)) {
                    return;
                }
            }
            status = "Opening the " + kind + " door";
            if (!clickComing(client)) {
                ClearExecutor.primeNextWarp();
            }
            return;
        }
        // The blood key is the team's sidebar tick; with no Keys line to read, one click is how to find out.
        boolean key = doorBlood ? com.killer560.hub.doorkeys.DungeonKeys.bloodKey() != 0
                : WitherDoorOpener.haveKey(client.player);
        // A visit ahead of the door's turn never waits: no key, an unmade room behind or a click not taken, and back to work.
        if (doorAhead && (doorClicks == 0 ? !key || KeyRooms.unmadeBehind(doorCell)
                : phaseTicks - doorLastClickTick >= doorGapTicks())) {
            LOGGER.info("[AutoSecret] the wither door at cell {} did not open on the way past - left for its turn", doorCell);
            resetDoor();
            setPhase(Phase.DECIDE);
            return;
        }
        // An unknown blood key count (-1) spends a round of clicks to find out; a key picked up after that round
        // (acgaps2-1121-fix: the Blood Key came after 12 clicks at the door, which then waited to the end of the run)
        // starts a new round.
        int keys = doorBlood ? com.killer560.hub.doorkeys.DungeonKeys.bloodKey()
                : com.killer560.hub.doorkeys.DungeonKeys.witherKeys();
        if (doorClicks >= DOOR_CLICKS && keys > 0 && keys > doorClickKeys) {
            LOGGER.info("[AutoSecret] a {} key came after {} click(s) at the door at cell {} - clicking again",
                    kind, doorClicks, doorCell);
            doorClicks = 0;
            noKeySaid = false;
        }
        if (key && doorClicks == 0 && !doorBlood && phaseTicks < KeyRooms.UNMADE_WAIT_TICKS
                && KeyRooms.unmadeBehind(doorCell)) {
            // Opened now, the room behind would be insta cleared and its key lost (KeyRooms.unmadeBehind).
            status = "Waiting for the mobs behind the wither door";
            if (!unmadeSaid) {
                unmadeSaid = true;
                LOGGER.info("[AutoSecret] the room behind the wither door at cell {} has no mobs yet - clicking once"
                        + " it does (an open door now would insta clear it and lose its key)", doorCell);
            }
            return;
        }
        if (key && doorClicks < DOOR_CLICKS && phaseTicks - doorLastClickTick >= doorGapTicks()) {
            if (unmadeSaid && doorClicks == 0) {
                LOGGER.info("[AutoSecret] the room behind the wither door at cell {} {} after {} tick(s) - clicking", doorCell,
                        KeyRooms.unmadeBehind(doorCell) ? "still shows no mobs" : "has its mobs", phaseTicks);
            }
            doorClicks++;
            doorClickKeys = keys;
            doorLastClickTick = phaseTicks;
            status = "Opening the " + kind + " door";
            LOGGER.info("[AutoSecret] opening the {} door at cell {} (click {} of {})", kind, doorCell, doorClicks,
                    DOOR_CLICKS);
            if (doorClicks == 1) {
                note(ModChat.text("Opening the " + kind + " door"));
            }
            if (!doorBlood && doorClicks == 1) {
                KeyRooms.noteDoorClick(doorCell);
            }
            WitherDoorOpener.click(doorLock, doorBlood);
            return;
        }
        if (!key && doorClicks > 0 && phaseTicks - doorLastClickTick < DOOR_OPENING_TICKS) {
            // Our click spent the key ("opened a WITHER door!") and the door is still on its way out.
            status = "Opening the " + kind + " door";
        } else if (!key && keyAppearedAtDoor(client)) {
            // A Wither Key dropped after the decision that brought him here (the room's last mob died that tick and its
            // key's stand came a tick later, simmobs2-1101): decide again now, not 5 s on, so it is picked up first.
            setPhase(Phase.DECIDE);
            return;
        } else if (!key) {
            status = "Waiting at " + kind + " door (no key)";
            if (!noKeySaid) {
                noKeySaid = true;
                LOGGER.info("[AutoSecret] waiting at the {} door at cell {}: no {} key", kind, doorCell, kind);
                if (rushLeavesDoor()) {
                    return;
                }
                say(ModChat.bad("No " + kind + " key"), ModChat.dim(" - waiting at the " + kind
                        + " door for a key or a teammate"));
            }
        } else if (doorClicks >= DOOR_CLICKS && phaseTicks - doorLastClickTick >= doorGapTicks()) {
            status = "Waiting at " + kind + " door";
            if (!noKeySaid) {
                noKeySaid = true;
                String why = WitherDoorOpener.lastResult();
                LOGGER.info("[AutoSecret] the {} door at cell {} stayed shut after {} click(s){}", kind, doorCell, doorClicks,
                        why == null ? "" : " (" + why + ")");
                if (rushLeavesDoor()) {
                    return;
                }
                say(ModChat.bad("The " + kind + " door stayed shut"), ModChat.dim(" - waiting there for a teammate"));
            }
        }
        if (phaseTicks % 100 == 99) {
            // Something else may have become useful (a teammate opened another way, the map showed more).
            setPhase(Phase.DECIDE);
        }
    }

    /** This door trip is a visit ahead of the door's turn ({@link Autopilot.Type#DOOR_AHEAD}). */
    private static boolean doorAhead;
    private static boolean aheadNext;

    /** The wither door he stands at while {@link #leaveOpeningDoor} picks the next work, or -1. */
    private static int openingDoor = -1;

    /**
     * The wither door he stands at is on its way out: the server took the key and the blocks stand ~14 ticks more. The next
     * work is picked now, a room behind the door priced from the tick it is gone ({@link Autopilot}): work on this side
     * starts at once, work behind it is waited for here and picked again as it clears. Only the Autopilot opens a door with
     * work left on this side, and not while Blood First owes the blood door (its way on is this door).
     * @return true when he is off to work on this side
     */
    private static boolean leaveOpeningDoor(Minecraft client) {
        if (!pilot || AutoSecretConfig.getInstance().isBloodRushOn() && !Autopilot.bloodOpened()) {
            return false;
        }
        int cell = doorCell;
        int ticksAt = phaseTicks;
        if (!clickComing(client)) {
            ClearExecutor.primeNextWarp();
        }
        openingDoor = cell;
        setPhase(Phase.DECIDE);
        decide(client);
        openingDoor = -1;
        if (doorCell == cell && (phase == Phase.DECIDE || phase == Phase.SETTLE)) {
            setPhase(Phase.DOOR);
            phaseTicks = ticksAt;
            target = doorName(cell);
            targetRoomId = -1;
            return false;
        }
        LOGGER.info("[AutoSecret] the wither door at cell {} stands {} tick(s) more, the next work is on this side of it -"
                + " not waiting for it", cell, Autopilot.doorFallLeft(cell));
        lastDoorSaid = null;
        if (doorCell == cell) {
            resetDoor();
        }
        return true;
    }

    /** The Blood Rush does not stand at a door it cannot open: decided again at once, and the rest runs until it can. */
    private static boolean rushLeavesDoor() {
        if (!pilot || !rushFirst(DungeonLayout.capture())) {
            return false;
        }
        noKeySaid = false;
        setPhase(Phase.DECIDE);
        return true;
    }

    /** The door stayed shut through a full round of our clicks and no key has come since. */
    static boolean doorRefused(int cell, boolean blood) {
        return cell == doorCell && doorClicks >= DOOR_CLICKS && (blood ? com.killer560.hub.doorkeys.DungeonKeys.bloodKey()
                : com.killer560.hub.doorkeys.DungeonKeys.witherKeys()) <= doorClickKeys;
    }

    private static String describe(List<RoomStatus.Room> rooms) {
        List<String> parts = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            parts.add(r.name() + "=" + r.unfound());
        }
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    private static boolean pathToRoom(DungeonLayout layout, RoomStatus.Room r, Trip t) {
        trip = t;   // a map path that fails at once is this trip's failure, not the last one's (tripFailed0)
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        ClearExecutor.setExternalOwner(true);
        if (!AutoClearUtils.pathToRoom(layout, r.room(), r.mainTile(), 0)) {
            ClearExecutor.setExternalOwner(false);
            tripFailed("the map would not path to " + r.name());
            return false;
        }
        beginTravel(t);
        return true;
    }

    private static boolean etherPathTo(BlockPos landing, Trip t) {
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        ClearExecutor.setExternalOwner(true);
        ClearExecutor.etherPath(landing, null);
        beginTravel(t);
        return true;
    }

    private static void beginTravel(Trip t) {
        // The insta-clear recorder labels the room entry this trip makes as ours, not his.
        InstaClearTracker.noteAutomatedEntry("Auto Secret");
        trip = t;
        tripQuizStarted = com.killer560.hub.puzzlesolvers.QuizState.started();
        busySeen = false;
        failSeqAtStart = ClearExecutor.failSeq();
        arrivalSeqAtStart = ClearExecutor.arrivalSeq();
        // Ends on the server's confirmed landing (tickTravel asks finishArrivalEarly), not after the ~9-tick settle.
        ClearExecutor.endOnLanding();
        setPhase(Phase.TRAVEL);
    }

    /** Whether Oruo had begun when this trip began (a Quiz trip that starts him ends there). */
    private static boolean tripQuizStarted;

    private static void tickTravel(Minecraft client) {
        if (WalkOut.active() || PocketBreakOut.active()) {
            return;   // walking out of a spot no warp leaves (tickStart drives it)
        }
        if (trip == Trip.QUIZ && !tripQuizStarted && com.killer560.hub.puzzlesolvers.QuizState.started()) {
            // Walking in started the countdown (killer560, 2026-10-18): out again at once - the rest of the trip, onto the
            // answer spot, is for when a question opens.
            if (Activities.isRunning("mapwarps")) {
                Activities.stop("mapwarps", "");
            }
            ClearExecutor.setExternalOwner(false);
            tripFailures.remove(target);
            LOGGER.info("[AutoSecret] Quiz: Oruo began {} tick(s) into the trip, as he walked in - leaving at once ({})",
                    phaseTicks, com.killer560.hub.puzzlesolvers.QuizState.describe());
            setPhase(Phase.DECIDE);
            return;
        }
        if ((trip == Trip.START_NODE || trip == Trip.WALK_NODE) && Activities.isRunning("autoroutes")) {
            // Already standing on it (the warp had nothing to do) and the route armed at once.
            beginRoute();
            return;
        }
        if (routeJustCompleted()) {
            onRouteDone(client);   // it armed and ran to its end before the trip's arrival was seen
            return;
        }
        busySeen |= Activities.isRunning("mapwarps");
        ClearExecutor.finishArrivalEarly(client);
        boolean busy = Activities.isRunning("mapwarps");
        if (busy && (phaseTicks < TRAVEL_TIMEOUT_TICKS || ClearExecutor.waitingForGate())) {
            // Never timed out while the trip waits for the run to start (the entrance gate, ClearExecutor's pre-run hold):
            // the countdown before a run can be long, and the trip goes the tick the gate opens.
            if (ClearExecutor.waitingForGate()) {
                phaseTicks = 0;
            }
            return;
        }
        if (busy) {
            Activities.stop("mapwarps", "");
            ClearExecutor.setExternalOwner(false);
            tripFailed("the trip took over " + TRAVEL_TIMEOUT_TICKS / 20 + " s");
            return;
        }
        if (!busySeen && phaseTicks < 10 && ClearExecutor.failSeq() == failSeqAtStart) {
            // The search is handed to the planner thread; give it a few ticks to show up as busy. One that already
            // answered "no plan" is not waited for (rlfc-noway: his Dome top, 11-27, 10 dead ticks a failed plan, twice).
            return;
        }
        if (ClearExecutor.lastPathFailed() && AutoClearUtils.etherwarpRefusedHere()) {
            // Pulled back into Boulder: not this trip's failure. Decided now, so the walk out starts this tick.
            ClearExecutor.setExternalOwner(false);
            setPhase(Phase.DECIDE);
            decide(client);
            return;
        }
        if (ClearExecutor.lastTripWayInOnly()) {
            // Only the way back into the rooms: not the goal, so no arrival and nothing counted against it.
            LOGGER.info("[AutoSecret] back inside - the trip to {} is planned again from here", target);
            ClearExecutor.setExternalOwner(false);
            Autopilot.notePaused();   // not a done action either
            setPhase(Phase.DECIDE);
            return;
        }
        boolean landed = ClearExecutor.arrivalSeq() != arrivalSeqAtStart;
        boolean arrived = landed;
        if (!arrived && (trip == Trip.START_NODE || trip == Trip.WALK_NODE) && ClearExecutor.lastPathFailed()) {
            // In the node's room is not on the node: a go-to with no warp chain onto it is a failed trip, not an arrival
            // that then waits 40 ticks for a start node he is not on (la-warpmiss-1126, his Pressure Plates ledge,
            // 2026-11-25 15:34:22: "did not arm - skipped" after four bare "Failed").
            if (!boomStartWall(client)) {
                tripFailed(NO_PATH);
            }
            return;
        }
        if (!arrived) {
            DungeonLayout layout = DungeonLayout.capture();
            int here = layout.currentRoom();
            arrived = trip == Trip.DOOR ? doorGoal != null && client.player != null
                    && client.player.blockPosition().distSqr(doorGoal) <= 9
                    : trip == Trip.KEY ? keyGoal != null && client.player != null
                    && (client.player.blockPosition().below().distSqr(keyGoal) <= 4 || keyTarget != null
                    && client.player.position().distanceTo(new net.minecraft.world.phys.Vec3(keyTarget.x(), keyTarget.y(),
                    keyTarget.z())) <= AutoSecretConfig.getInstance().keyPickupRange())
                    : trip == Trip.INSTA_INTO ? instaLanding != null && client.player != null
                    && client.player.blockPosition().below().distSqr(instaLanding) <= 4
                    : here >= 0 && here == roomIdOf(layout, trip == Trip.INSTA_FROM ? instaFrom : target);
        }
        if (trip == Trip.START_NODE && !AutoRoutesFeature.inStartNodeRing()) {
            // Off the start node it never arms, so nothing waits 40 ticks for it (ap-startnode-arm-1129). A chain that
            // stopped short is tried again from here (his Well 11-29 21:53:01: a hop could not be aimed, the chain ended
            // bare in the room, "did not arm - skipped" 2 s later); a landing the planner chose off it is left at once.
            if (landed && client.player != null && !client.player.onGround()) {
                return;   // a warp's landing is not on the ground yet: the wall check needs him standing
            }
            if (boomStartWall(client)) {
                return;
            }
            BlockPos goal = AutoRoutesFeature.startNodeFeet(DungeonLayout.capture(), targetRoomId);
            if (pilot && goal != null && shutTimes.merge(target, 1, Integer::sum) > 1) {
                leaveOutShut(goal, revisited.contains(target));   // a second landing beside it: the next is no nearer
            } else if (landed) {
                startNodeSkipped("landed off its start node (at " + client.player.blockPosition().toShortString() + ")");
            } else {
                tripFailed("the warp ended short of the start node");
            }
            return;
        }
        if (trip != Trip.START_NODE && trip != Trip.WALK_NODE) {
            ClearExecutor.setExternalOwner(false);
        }
        if (!arrived && trip == Trip.EXPLORE && !ClearExecutor.lastPathFailed()) {
            arrived = true;   // the room it went to may have regrouped once identified; the trip ran, that is enough
        }
        if (!arrived) {
            tripFailed(ClearExecutor.lastPathFailed() ? NO_PATH : "the warp ended short");
            return;
        }
        arrived(trip);
    }

    private static int roomIdOf(DungeonLayout layout, String name) {
        if (name == null) {
            return -1;
        }
        for (int i = 0; i < layout.roomCount(); i++) {
            if (name.equals(layout.name(i))) {
                return i;
            }
        }
        return -1;
    }

    private static void arrived(Trip t) {
        Minecraft mc = Minecraft.getInstance();
        // A recovery warp lands on the way out, not at the target: its failures still count, or two no-chain blocks that
        // each recover to the other retry the same unreachable room forever (argrim-origin-fails-1125).
        noWayOver();
        if (t != Trip.RECOVER) {
            if (stuckSaid) {
                restoreShutIn();
            }
            shutInOver();
            tripFailures.remove(target);
            if (mc.player != null) {
                lastArrival = mc.player.blockPosition();
            }
        }
        switch (t) {
            case RECOVER -> {
                if (PocketBreakOut.landed(mc.player)) {
                    beginTravel(Trip.RECOVER);   // on the stand the pocket opens from: the digging is the rest of this trip
                } else {
                    stepOver();
                }
            }
            case START_NODE, WALK_NODE -> setPhase(Phase.AWAIT_ROUTE);
            case ICE_FILL -> beginIceFill();
            case INSTA_FROM -> etherPathTo(instaLanding, Trip.INSTA_INTO);
            case INSTA_INTO -> {
                LOGGER.info("[AutoSecret] insta clear {}: landed", target);
                setPhase(Phase.SETTLE);
            }
            case PUZZLE -> setPhase(Phase.PUZZLE_WAIT);
            case CHEST -> setPhase(Phase.CHEST);
            case QUIZ -> beginQuizWait();
            case CLEAR -> handToAutoClear();
            case DOOR -> beginDoor();
            case FINAL -> stop("in " + target + ", which is left to clear - over to you", false);
            case EXPLORE, TO_KEY -> setPhase(Phase.SETTLE);
            case KEY -> beginKeyWait();
            case FETCH -> {
                if (fetchGo != null) {
                    // A landing short of the stand (the planner's "near"): that warp is not tried again.
                    if (fetchGo.how() == SecretFetch.How.WARP && mc.player != null && mc.player.position()
                            .distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(fetchGo.stand().above())) > 1.0) {
                        SecretFetch.noWarp(fetchGo);
                    }
                    if (!fetchNext(mc, target)) {
                        stepOver();
                    }
                } else if (fetchSpot != null || !fetchNext(mc, target)) {
                    setPhase(Phase.FETCH_WAIT);   // nothing seen on the landing tick itself: looked at once more
                }
            }
            default -> setPhase(Phase.DECIDE);
        }
    }

    private static final String NO_PATH = "no etherwarp path";
    /** The last block a trip found no warp chain out of, and the targets that failed that way since he got anywhere. */
    private static BlockPos noPathFrom;
    private static final Set<String> noPathTargets = new HashSet<>();
    /** Targets kept for later (not left out) after failing with no path; a pocket that exhausts it leaves them out. */
    private static int noPathDefers;
    private static final int MAX_NO_PATH_DEFERS = 8;

    /** He stands where the last no-path trip began, and {@code key} failed that way too (see {@link #tripFailed}). */
    static boolean noPathFromHere(String key) {
        Minecraft mc = Minecraft.getInstance();
        return noPathFrom != null && mc.player != null && noPathFrom.equals(mc.player.blockPosition())
                && noPathTargets.contains(key);
    }

    /** Where the last trip that got somewhere ended: the way back out of a spot with no warp chain (acquizlate2-1123). */
    private static BlockPos lastArrival;
    /** Blocks no warp chain led out of since he last got anywhere: never backed onto, each recovered from once. */
    private static final Set<BlockPos> deadBlocks = new HashSet<>();

    /**
     * A trip that did not get there. When it found no warp chain out of the block he stands on (a clear's last hop can
     * leave him on a block nothing leads out of: the Dragon room, 1121-sim-acquiz-return-party, 11-23, where every trip
     * failed from one block until "nothing left it can reach" ended the run), he first goes back to where the last trip
     * ended, once per block, and everything is planned again from there.
     */
    private static void tripFailed(String why) {
        if (trip == Trip.FETCH && fetchGo != null) {
            // A missed secret's warp is no room's failure: on foot or by the Breaker instead, or it is left.
            LOGGER.info("[MissedSecrets] {}: the warp toward {} failed ({})", target, fetchGo.secret().name(), why);
            SecretFetch.noWarp(fetchGo);
            if (Activities.isRunning("mapwarps")) {
                Activities.stop("mapwarps", "");
            }
            ClearExecutor.setExternalOwner(false);
            if (!fetchNext(Minecraft.getInstance(), target)) {
                stepOver();
            }
            return;
        }
        if (trip == Trip.KEY && walkToKey()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean noWay = NO_PATH.equals(why) && !goalSealed(why) && mc.player != null;
        // A secret in reach is still being taken (the last-node wait): his Dome lever, 11-27, drops the only door out of
        // the route's last node. A plan that found no way before it registered says nothing about the room it went to.
        // Nor one planned while a gate near him is in its barrier phase (his Dome door, 11-29: the oak door turns to
        // barrier 3 ticks after the lever and to air 25 later): that gate is the way out, and it is opening.
        boolean gate = noWay && com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateDropping(mc.player.blockPosition());
        // Outside the rooms with no warp back in, every trip fails the same way: no target is to blame.
        boolean outside = noWay && outsideRooms();
        boolean counted = !(outside || noWay && (leaveWaitRoom != null || gate) && trip != Trip.WALK_NODE);
        if (noWay && counted && targetShut()) {
            return;
        }
        boolean leaves = noWay && counted && pickShutWay(mc);
        tripFailed0(why, counted, leaves);
        if (noWay && phase == Phase.SETTLE) {
            BlockPos at = mc.player.blockPosition();
            if (!at.equals(noWayAt)) {
                noWayAt = at;
                noWayRetries = 0;
                noWayTargets.clear();
            }
            if (counted) {
                noWayTargets.add(String.valueOf(target));
            }
            noWayHits = com.killer560.hub.livemap.autoclear.LevelEtherGrid.watch(at);
            noWayLeaveWait = leaveWaitRoom != null;
            settleNoWay = true;
        }
        if (!counted) {
            return;
        }
        if (!NO_PATH.equals(why) || goalSealed(why) || mc.player == null) {
            return;
        }
        if (leaves && leaveShut(mc)) {
            return;
        }
        // The walk and the warp back did not lead out: a sealed pocket is opened with the breaker or a Superboom. So it is
        // when the warp onto the stand to open it from failed, or was answered too late: never back away from there.
        BlockPos at = mc.player.blockPosition();
        boolean again = !deadBlocks.add(at);
        if ((again || PocketBreakOut.moveTo() != null) && breakOut(mc) || again) {
            return;
        }
        // Back one warp to where Auto Clear's last trip left from (it got in that way), else to where the last trip ended.
        BlockPos back = AutoClearFeature.standAwayFrom(at);
        if (back != null && deadBlocks.contains(back)) {
            // Both blocks lead nowhere (a pocket warps lead into): going back only swaps between them, so dig out now.
            if (breakOut(mc)) {
                return;
            }
            back = null;
        }
        if (back == null && lastArrival != null && lastArrival.distSqr(at) > 4 && !deadBlocks.contains(lastArrival)) {
            back = lastArrival;
        }
        if (WalkOut.begin(mc)) {
            beginTravel(Trip.RECOVER);
        } else if (back != null) {
            LOGGER.info("[AutoSecret] no warp chain out of {} - going back to {} first", at, back);
            recoverTo(back, false);
        } else {
            breakOut(mc);
        }
    }

    /** Room work left out because no warp led to it from the open floor, by target: undone when its way may have opened. */
    private record Shut(BlockPos goal, Trip trip, boolean goBack, int times) { }
    private static final Map<String, Shut> shutTargets = new HashMap<>();
    /** Beside {@link #STEP_TRIPS}, the trips it is for. */
    private static final Set<Trip> SHUT_TRIPS = java.util.EnumSet.of(Trip.PUZZLE, Trip.QUIZ, Trip.ICE_FILL, Trip.FINAL, Trip.FETCH);
    /** Times each target was left out so; past {@link #MAX_TRIP_FAILURES} it stays out. */
    private static final Map<String, Integer> shutTimes = new HashMap<>();

    /** The way into {@code room}'s route was found shut: only what {@link SecretFetch} gets on its own is left there. */
    private static boolean routeShut(String room) {
        Shut s = shutTargets.get(room);
        return s != null && (s.trip() == Trip.START_NODE || s.trip() == Trip.WALK_NODE);
    }

    /**
     * The trip that found no path started where warps lead on into other rooms: its goal is shut in, and no other spot those warps
     * reach changes that, so it is not tried from one. A go-back enters by another node if it can; else the target is left out until a
     * block near its goal changes ({@link #reopenShut}). False when where he stands may be the trouble.
     */
    private static boolean targetShut() {
        BlockPos goal = ClearExecutor.shutGoal();
        if (!pilot || goal == null || target == null || !STEP_TRIPS.contains(trip) && !SHUT_TRIPS.contains(trip)) {
            return false;   // a key or a door is what opens the floor: tried as before
        }
        boolean goBack = (trip == Trip.WALK_NODE || trip == Trip.START_NODE) && revisited.contains(target);
        if (trip == Trip.WALK_NODE && !goBack) {
            return false;   // the walk gap of a route under way: left where it stands
        }
        if (trip == Trip.WALK_NODE && AutoRoutesFeature.goBackByAnotherWay()) {
            LOGGER.info("[AutoSecret] {}: no warp leads to {} - going back in by another node", target, goal.toShortString());
            beginTravel(Trip.WALK_NODE);
            return true;
        }
        shutTimes.merge(target, 1, Integer::sum);
        leaveOutShut(goal, goBack);
        return true;
    }

    private static void leaveOutShut(BlockPos goal, boolean goBack) {
        Autopilot.noteFailed();
        int times = shutTimes.get(target);
        LOGGER.info("[AutoSecret] trip to {} failed: no warp leads to {} from the open floor - left out{}", target, goal.toShortString(),
                times > MAX_TRIP_FAILURES ? "" : " until a block near it changes");
        if (trip == Trip.INSTA_FROM || trip == Trip.INSTA_INTO) {
            instaTried.add(target);
        } else if (trip == Trip.QUIZ) {
            QuizPlan.tripFailed(true);
        } else if (trip == Trip.ICE_FILL) {
            iceFillTried = true;
        } else if (trip != Trip.CLEAR && trip != Trip.FINAL && trip != Trip.PUZZLE) {
            secreted.add(target);
            if (trip == Trip.FETCH) {
                revisited.add(target);
            } else {
                revisited.remove(target);   // what lies beside its route may still be fetched
            }
        }
        LevelEtherGrid.watchShut(goal);
        if (trip != Trip.FETCH || !shutTargets.containsKey(target)) {
            shutTargets.put(target, new Shut(goal, trip, goBack, times));
        }
        stepOver();
    }

    /** Offers again what {@link #targetShut} left out and whose surroundings changed since. */
    private static void reopenShut() {
        shutTargets.entrySet().removeIf(e -> {
            Shut s = e.getValue();
            if (s.times() > MAX_TRIP_FAILURES || LevelEtherGrid.stillShut(s.goal())) {
                return false;
            }
            LOGGER.info("[AutoSecret] a block near {} changed - {} is offered again", s.goal().toShortString(), e.getKey());
            switch (s.trip()) {
                case CLEAR, FINAL -> clearsDone.remove(e.getKey());
                case QUIZ -> { }   // given up as its own first stop: a puzzle like the others from here
                case ICE_FILL -> iceFillTried = false;
                case PUZZLE -> puzzlesDone.remove(e.getKey());
                case INSTA_FROM, INSTA_INTO -> instaTried.remove(e.getKey());
                default -> {
                    revisited.remove(e.getKey());
                    sweptAgain.remove(e.getKey());
                    if (!s.goBack()) {
                        secreted.remove(e.getKey());
                    }
                }
            }
            return true;
        });
    }

    /** The recovery warp onto the block under {@code feet} (the stands are feet blocks); {@code exact}: no near landing. */
    private static void recoverTo(BlockPos feet, boolean exact) {
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        ClearExecutor.setExternalOwner(true);
        BlockPos on = feet.below();
        if (!ClearExecutor.etherDirectFast(on, null)) {
            if (exact) {
                ClearExecutor.etherPathExact(on, null);
            } else {
                ClearExecutor.etherPath(on, null);
            }
        }
        beginTravel(Trip.RECOVER);
    }

    /** The last failed trip was refused because he is outside the rooms. */
    private static boolean outsideRooms() {
        return com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.OUTSIDE.equals(ClearExecutor.lastFailReason());
    }

    private static final int OUTSIDE_SETTLE_TICKS = 40;

    /** The settle is longer while he still stands where no warp leads back into the rooms: the next trip fails the same way. */
    private static int settleTicks(Minecraft client) {
        return settleNoWay && outsideRooms() && client.player != null && client.player.blockPosition().equals(noWayAt)
                ? OUTSIDE_SETTLE_TICKS : SETTLE_TICKS;
    }

    /** The way {@link #pickShutWay} chose: one of the two. */
    private static com.killer560.hub.livemap.autoclear.DigOut.Way shutBoom;
    private static com.killer560.hub.pathfinding.ShortWalk.Plan shutWalk;
    /** Cells already walked to this run without the warps going on from there. */
    private static final Set<BlockPos> shutWalked = new HashSet<>();
    private static final int MAX_SHUT_WALKS = 12;
    /** Ticks a Superboom takes, from the swap to the hole: a walk up to that long goes first. */
    private static final int SHUT_BOOM_TICKS = 12;
    private static boolean leavingShut;
    /** The one line for a spot nothing leads out of is said; cleared once he got somewhere. */
    private static boolean stuckSaid;

    /** The quicker way out of a part of a room no warp leaves and nothing can be dug in; false with none. */
    private static boolean pickShutWay(Minecraft mc) {
        shutBoom = null;
        shutWalk = null;
        var shut = ClearExecutor.shutIn();
        if (shut == null) {
            return false;
        }
        for (BlockPos c : shut.walks()) {
            var plan = shutWalked.size() >= MAX_SHUT_WALKS || shutWalked.contains(c) ? null
                    : com.killer560.hub.pathfinding.ShortWalk.plan(mc.level, mc.player, c, null);
            if (plan != null && (shutWalk == null || plan.ticks() < shutWalk.ticks())) {
                shutWalk = plan;
            }
        }
        if ((shutWalk == null || shutWalk.ticks() > SHUT_BOOM_TICKS) && !shut.booms().isEmpty() && PocketBreakOut.canTry(mc.player)) {
            shutBoom = shut.booms().stream().filter(PocketBreakOut::open).findFirst().orElse(null);
        }
        return shutBoom != null || shutWalk != null;
    }

    private static boolean leaveShut(Minecraft mc) {
        if (shutBoom != null && PocketBreakOut.beginShut(mc.player, shutBoom)) {
            if (PocketBreakOut.moveTo() != null) {
                recoverTo(PocketBreakOut.moveTo(), true);
            } else {
                beginTravel(Trip.RECOVER);
            }
            return true;
        }
        BlockPos goal = shutWalk == null ? null : shutWalk.goal();
        if (goal == null || !WalkOut.to(mc, shutWalk, q -> q.onGround() && q.blockPosition().equals(goal))) {
            return false;
        }
        shutWalked.add(goal);
        leavingShut = true;
        beginTravel(Trip.RECOVER);
        return true;
    }

    /** He is out of a spot nothing led out of: what was counted or left out there gets its tries again. */
    private static void restoreShutIn() {
        forgetNoWay();
        shutIn.forEach(tripFailures::remove);
        secreted.removeAll(shutInLeft);
        instaTried.removeAll(shutInLeft);
        shutInOver();
        stuckSaid = false;
    }

    /** Opens the closed pocket he stands in: the search, the warp onto the stand it opens from, the dig. */
    private static boolean breakOut(Minecraft mc) {
        if (!PocketBreakOut.begin(mc)) {
            return false;
        }
        beginTravel(Trip.RECOVER);
        return true;
    }

    /** The block he stood on when a trip found no way out ({@link #wayMayHaveOpened}), and what was counted from it. */
    private static BlockPos noWayAt;
    private static final Set<String> noWayTargets = new HashSet<>();
    private static int noWayHits;
    private static int noWayRetries;
    private static boolean noWayLeaveWait;
    /** This SETTLE follows a trip that found no way from where he stands. */
    private static boolean settleNoWay;
    /** Early retries a block may have: a spot whose surroundings never stop changing falls back to the fixed settle. */
    private static final int MAX_NO_WAY_RETRIES = 6;

    /**
     * The settle after a trip that found no way out ends on the real signal instead of its 10 ticks (rlfc-noway; his Dome
     * top, 11-27 11:19 PM: two failed trips, two full settles, 47 ticks, while the lever's door was dropping): a block
     * changed within 32 blocks of him, a chunk came, or the last-node wait the failure fell in is over. What failed from
     * this block failed in the world as it was, so its count and the Autopilot's "not from here" list are dropped.
     */
    private static boolean wayMayHaveOpened(Minecraft client) {
        if (!settleNoWay || noWayAt == null || client.player == null || !noWayAt.equals(client.player.blockPosition())) {
            return false;
        }
        int hits = com.killer560.hub.livemap.autoclear.LevelEtherGrid.watchHits();
        boolean changed = hits != noWayHits;
        boolean waitOver = noWayLeaveWait && leaveWaitRoom == null;
        if (!changed && !waitOver || noWayRetries >= MAX_NO_WAY_RETRIES) {
            return false;
        }
        noWayRetries++;
        noWayHits = hits;
        noWayLeaveWait = false;
        forgetNoWay();
        LOGGER.info("[AutoSecret] no way out of {} a moment ago, and {} - planning again now ({} tick(s) into the settle,"
                + " early retry {}/{})", noWayAt.toShortString(), changed ? "a block near him changed"
                : "the last-node wait is over", phaseTicks, noWayRetries, MAX_NO_WAY_RETRIES);
        return true;
    }

    /** Targets no warp chain led to since he last got anywhere, and those of them left out for it ({@link PocketBreakOut}). */
    private static final Set<String> shutIn = new HashSet<>();
    private static final Set<String> shutInLeft = new HashSet<>();

    private static void shutInOver() {
        shutIn.clear();
        shutInLeft.clear();
        forgetDeadBlocks();
        noPathDefers = 0;
    }

    private static void forgetDeadBlocks() {
        deadBlocks.clear();
        noPathFrom = null;
        noPathTargets.clear();
    }

    /** The world around him changed: what found no way out of it before says nothing any more. */
    private static void forgetNoWay() {
        noWayTargets.forEach(tripFailures::remove);
        noWayTargets.clear();
        forgetDeadBlocks();
    }

    /**
     * A no-way settle waits while a gate near him is still barrier (domeledge-1129): planning again before it opens only
     * fails again, and each failed plan sent the Autopilot to its next pick (a clear handed to Auto Clear burned its 4
     * tries in 11 ticks and stopped). The gate's blocks going to air end the hold; {@code wayMayHaveOpened} then plans.
     */
    private static boolean gateHold(Minecraft client) {
        if (!settleNoWay || noWayAt == null || client.player == null || !noWayAt.equals(client.player.blockPosition())
                || !com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateDropping(noWayAt)) {
            gateHoldLogged = false;
            return false;
        }
        if (!gateHoldLogged) {
            gateHoldLogged = true;
            LOGGER.info("[AutoSecret] no way out of {}, and a gate near him is opening (barrier) - waiting for it ({} tick(s)"
                    + " into the settle)", noWayAt.toShortString(), phaseTicks);
        }
        return true;
    }

    private static boolean gateHoldLogged;

    /** He got somewhere, or the run is over: nothing is watched any more. */
    private static void noWayOver() {
        if (noWayAt != null) {
            noWayAt = null;
            noWayTargets.clear();
            com.killer560.hub.livemap.autoclear.LevelEtherGrid.watch(null);
        }
    }

    /**
     * The planner refused the trip's goal itself: no etherwarp leads back out of it (strand-cages-1126, a start node in
     * Cages' iron-bar cage). Where he stands is not the trouble and no retry changes it, so the target is left out at once.
     */
    private static boolean goalSealed(String why) {
        return NO_PATH.equals(why) && com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.NO_WAY_OUT
                .equals(ClearExecutor.lastFailReason());
    }

    /** A trip that did not get there. Two more tries from wherever he is, then that room is left out this run. */
    private static void tripFailed0(String why, boolean counted, boolean leaves) {
        if (trip == Trip.DOOR && doorAhead) {
            LOGGER.info("[AutoSecret] no way to the wither door at cell {} ahead of its turn ({})", doorCell, why);
            resetDoor();   // not a failure of the door: it is tried again when its turn comes
            setPhase(Phase.SETTLE);
            return;
        }
        if (pilot) {
            Autopilot.noteFailed();
        }
        if (trip == Trip.KEY && keyTarget != null) {
            keyMissed();
        }
        // A go-back that found no way from here keeps its room: the block may be at fault, not the room.
        boolean goingBack = (trip == Trip.WALK_NODE || trip == Trip.START_NODE || trip == Trip.FETCH)
                && revisited.contains(target) && NO_PATH.equals(why) && !goalSealed(why);
        if (trip == Trip.WALK_NODE && counted && !goingBack) {
            secreted.add(target);   // the route is left where its walk began, as before the warp was tried
            LOGGER.info("[AutoSecret] route {}: the warp onto its next node failed ({}) - moving on", target, why);
            setPhase(Phase.SETTLE);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean noPath = counted && pilot && target != null && mc.player != null && NO_PATH.equals(why) && !goalSealed(why);
        boolean repeat = false;
        if (noPath) {
            // The planner found no warp chain out of the spot he stands on: from here every retry of it fails the same way
            // (his 11-22 F7, 20:09:25-33: Hall three times in 2 s, then New Trap, Three Weirdos - all from one block in
            // Dome). The Autopilot plans around it until he stands somewhere else (Autopilot.candidates).
            noPathFrom = mc.player.blockPosition();
            repeat = !noPathTargets.add(target);
        }
        // Standing in a pocket nothing warps out of (banners-pocket-1202) is not the target's fault: the recovery below digs
        // or walks him out first, and only a pocket it can no longer open counts against the room.
        // The same target failing from a second block counts: otherwise two dead blocks never add up to a failure.
        boolean elsewhere = repeat && deadBlocks.stream().anyMatch(b -> !b.equals(mc.player.blockPosition()));
        boolean pocket = !elsewhere && counted && NO_PATH.equals(why) && !goalSealed(why) && mc.player != null && mc.player.onGround()
                && (leaves || !standEscapable(mc) && PocketBreakOut.canTry(mc.player));
        boolean noChain = counted && target != null && NO_PATH.equals(why) && !goalSealed(why);
        if (noChain) {
            shutIn.add(target);
        }
        // The first no-path failure of a target from a stand is its one search (banners-pocket-1202: two to four identical
        // searches per target from one pocket); the Autopilot plans around it while he stands there, a repeat counts.
        int n = counted && !pocket && !(noPath && !repeat) ? tripFailures.merge(String.valueOf(target), 1, Integer::sum) : 0;
        // A wither door's own stand refused as sealed: once more from a stand beside it (goToDoor) before it is left out.
        boolean giveUp = n > MAX_TRIP_FAILURES || goalSealed(why) && !(trip == Trip.DOOR && !doorBlood
                && doorSealed.add(doorCell));
        if (giveUp && noPath && noPathDefers < MAX_NO_PATH_DEFERS && trip != Trip.TO_KEY) {
            // No chain out of THIS block says nothing about the room (banners-pocket-1202: eleven rooms were left out for
            // good from one pocket): it is tried again from wherever he stands next. A stand nothing works from falls
            // back to leaving them out after a few.
            noPathDefers++;
            tripFailures.remove(String.valueOf(target));
            giveUp = false;
            LOGGER.info("[AutoSecret] trip to {} failed ({}) - kept for later, from another spot", target, why);
        } else
        LOGGER.info("[AutoSecret] trip to {} failed ({}){}", target, why, giveUp ? " - leaving it out" : counted
                ? " - trying again" : " - not counted: a secret here is still being taken or a gate is opening, and may open the"
                + " way, or he is outside the rooms");
        boolean stuck = noChain && !pocket && ClearExecutor.shutIn() != null;
        // Said once the same target failed twice from here: the give-up itself is put off for as long as he stands here.
        if (stuck && (giveUp || repeat) && !stuckSaid) {
            stuckSaid = true;
            say(ModChat.bad("Stuck at "), ModChat.value(mc.player.blockPosition().toShortString()),
                    ModChat.dim(" - no warp, block to break or walk leads out of here"));
        }
        if (giveUp && !stuck) { // a retry is logged above, not said (killer560, 2026-10-16: start/stop lines only)
            String because = NO_PATH.equals(why) && ClearExecutor.lastFailReason() != null
                    ? why + ": " + ClearExecutor.lastFailReason() : why;
            say(ModChat.bad("Couldn't get to "), ModChat.value(String.valueOf(target)),
                    ModChat.dim(" (" + because + ") - skipped"));
        }
        if (trip == Trip.QUIZ) {
            QuizPlan.tripFailed(giveUp);   // the Quiz is a puzzle: given up on, it is left to the endgame, not the secret list
            setPhase(Phase.SETTLE);
            return;
        }
        if (giveUp && trip == Trip.ICE_FILL) {
            iceFillTried = true;   // Ice Fill is a puzzle: left to the rest of the run, not to the secret list
        } else if (giveUp && trip == Trip.TO_KEY) {
            // A remembered key is listed until it is seen again: left in, the same trip was picked for ever.
            com.killer560.hub.doorkeys.DungeonKeys.forgetFar(farKey);
            tripFailures.remove(target);
        } else if (giveUp && target != null) {
            boolean left = secreted.add(target);
            left |= instaTried.add(target);
            if (noChain && left) {
                shutInLeft.add(target);
            }
        } else if (goingBack) {
            revisited.remove(target);   // as before it was sent: offered again once he is out
            sweptAgain.remove(target);
            secreted.add(target);
        } else if (trip == Trip.ICE_FILL) {
            iceFillTried = false;
        } else if (trip == Trip.PUZZLE && target != null) {
            puzzlesDone.remove(target);
        } else if ((trip == Trip.CLEAR || trip == Trip.FINAL) && target != null) {
            clearsDone.remove(target);
        }
        setPhase(Phase.SETTLE);
    }

    private static void tickAwaitRoute() {
        if (routeJustCompleted()) {
            onRouteDone(Minecraft.getInstance());
            return;
        }
        if (Activities.isRunning("autoroutes")) {
            beginRoute();
            return;
        }
        if (RouteExecutor.starts() != routeStartsSeen) {
            // It armed and stopped on the same tick (his routes: "BAT_WAND is not in the hotbar"); the arm timeout
            // below would wait 40 ticks for a start that already came (acwaits-1121: AWAIT_ROUTE 41 t x3).
            permitLeaveHere();
            secreted.add(target);
            String reason = RouteExecutor.stopReason();
            LOGGER.info("[AutoSecret] route {} started and ended at once: {} - moving on", target, reason);
            say(ModChat.bad("The route in "), ModChat.value(target), ModChat.dim(" ended: " + reason + " - moving on"));
            stepOver();
            return;
        }
        if (phaseTicks == 3 && !AutoRoutesFeature.inStartNodeRing() && boomStartWall(Minecraft.getInstance())) {
            return;   // landed near a start node that a cracked wall shuts in: no 40 ticks of waiting for it
        }
        // Landed and standing still outside every node of the route (acloss-1203, his 12-03 16:00 run: the trip to Buttons'
        // start could only land 4 blocks above it): nothing will arm it, so do not stand out the whole timeout.
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        boolean stuck = phaseTicks > ARM_STILL_TICKS && p != null && p.onGround() && p.getDeltaMovement().horizontalDistanceSqr() < 1e-4
                && AutoRoutesFeature.standsInNoNode();
        if ((phaseTicks > ARM_TIMEOUT_TICKS || stuck) && !boomStartWall(Minecraft.getInstance())) {
            startNodeSkipped(stuck ? "landed outside its start node" : "landed, but its start node did not arm");
        }
    }

    private static final Set<String> noBoomSaid = new HashSet<>();

    /**
     * The start node of the room is shut in by a cracked-brick wall (Silver Sword): the Superboom opens it, then the trip is
     * decided again. False when it is not, or he has no Superboom (said once; the room is then left out as before).
     */
    private static boolean boomStartWall(Minecraft mc) {
        BlockPos goal = trip == Trip.START_NODE && target != null ? AutoRoutesFeature.startNodeFeet(DungeonLayout.capture(), targetRoomId) : null;
        if (goal == null || !PocketBreakOut.beginWall(mc, goal)) {
            if (goal != null && PocketBreakOut.lackedBoom && noBoomSaid.add(target)) {
                LOGGER.info("[AutoSecret] {}: its start node is behind a cracked-brick wall and there is no Superboom in the hotbar",
                        target);
                say(ModChat.bad("The start node of "), ModChat.value(target),
                        ModChat.dim(" is behind a cracked wall - put a Superboom in the hotbar"));
            }
            return false;
        }
        if (PocketBreakOut.moveTo() != null) {
            recoverTo(PocketBreakOut.moveTo(), true);
        } else {
            beginTravel(Trip.RECOVER);
        }
        return true;
    }

    private static void startNodeSkipped(String why) {
        permitLeaveHere();
        secreted.add(target);
        LOGGER.info("[AutoSecret] {}: {} - skipped", target, why);
        say(ModChat.bad("The start node of "), ModChat.value(target), ModChat.dim(" did not arm - skipped"));
        setPhase(Phase.DECIDE);
    }

    /** Ticks Secret Aura may hold an await node's secret for want of a look before the route is left (ap-solo293-1122). */
    private static final int AURA_STUCK_TICKS = 40;
    /** A warp held this long with no look landing on its block will not be freed by waiting. */
    private static final int AIM_STUCK_TICKS = 60;

    /** Still ticks on the ground before a route that only his walk can go on is warped on (10 until arstall-1202). */
    private static final int WALK_WAIT_TICKS = 2;

    /** Walk warps in a row that fired no further node; past them the route is left ({@link #tickRoute}). */
    private static final int MAX_WALK_WARPS = 4;
    private static int firedAtWalkWarp;
    private static int walkWarps;

    /** A path-less route waits for a walk to its next node and he stands still on the ground (knockback drift is not a walk). */
    private static boolean walkWaiting() {
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        return p != null && RouteExecutor.awaitingWalk() && p.onGround()
                && p.getDeltaMovement().horizontalDistanceSqr() < 1.0E-4;
    }

    private static void beginRoute() {
        routeActions = RouteExecutor.actionsBegun();
        routeIdleTicks = 0;
        walkWaitTicks = 0;
        status = "Running the route in " + target;
        LOGGER.info("[AutoSecret] route {} started", target);
        setPhase(Phase.ROUTE);
    }

    /** Walks out of a trap room begun since he last left one, how many are tried, and the ticks a fall in one may take first. */
    private static int trapWalkOuts;
    private static final int MAX_TRAP_WALK_OUTS = 3;
    private static final int TRAP_LAND_TICKS = 40;

    private static void tickRoute() {
        com.killer560.hub.autotrap.AutoTrap.checkLeft();
        if (Activities.isRunning("autoroutes")) {
            int actions = RouteExecutor.actionsBegun();
            if (actions != routeActions) {
                routeActions = actions;
                routeIdleTicks = 0;
                walkWaitTicks = 0;
            } else if (AutoRoutesFeature.screenBlocks(Minecraft.getInstance())) {
                walkWaitTicks = 0;   // his open menu holds the route: it is neither stuck nor waiting for a walk
            } else if (++routeIdleTicks > AutoSecretConfig.getInstance().getRouteStallSeconds() * 20
                    || (walkWaitTicks = walkWaiting() ? walkWaitTicks + 1 : 0) >= WALK_WAIT_TICKS) {
                // A path-less route waits for him to walk to its next node; he is not going to while this runs it
                // (acwaits-1121: Pipes stood 112 t on "next #13 ETHERWARP (walk to it)" until he pressed S).
                boolean walk = walkWaitTicks >= WALK_WAIT_TICKS;
                walkWaitTicks = 0;
                if (walk) {
                    int fired = RouteExecutor.firedCount();
                    if (fired > firedAtWalkWarp) {
                        walkWarps = 0;
                    }
                    firedAtWalkWarp = fired;
                }
                boolean trap = walk && com.killer560.hub.autotrap.AutoTrap.isTrapRoom(RouteExecutor.runningRoom());
                // A block under him still waiting for a breaker charge is no failed walk: given up there, the dug shaft
                // around him closes again and he suffocates in it.
                if (trap && (RouteExecutor.lingerDigsInReach() || walkWarps++ < MAX_WALK_WARPS)
                        && RouteExecutor.walkGapInTrapRoom()) {
                    // No ability works in a trap room: the route walks him onto the node itself, never a warp
                    // (ac-trap-nowarp-1129: the warp was refused and the run stopped inside New Trap).
                    LOGGER.info("[AutoSecret] route {}: its next node needs a walk - the route walks onto it (trap room)",
                            target);
                    routeIdleTicks = 0;
                    return;
                }
                if (walk && !trap && walkWarps == 0 && RouteExecutor.dropOntoNext()) {
                    walkWarps++;   // once: a walk that does not drop him in leaves it to the warp
                    LOGGER.info("[AutoSecret] route {}: its next node lies in a hole beside him - walking into it", target);
                    routeIdleTicks = 0;
                    return;
                }
                if (walk && !trap && walkWarps++ < MAX_WALK_WARPS && AutoRoutesFeature.warpOntoWalkNode()) {
                    // The walk is a warp onto that node, and the route goes on from it (ap-stop289-1122: his Atlas,
                    // Archway, Bridges and Market routes were left here with 13 of the S+'s secrets in them).
                    LOGGER.info("[AutoSecret] route {}: its next node needs a walk - warping onto it", target);
                    routeStartsSeen = RouteExecutor.starts();
                    beginTravel(Trip.WALK_NODE);
                    return;
                }
                Activities.stop("autoroutes", walk ? "Auto Secret: the next node needs a walk"
                        : "Auto Secret: no node for " + AutoSecretConfig.getInstance().getRouteStallSeconds() + " s");
                secreted.add(target);
                LOGGER.info("[AutoSecret] route {} {} - moving on", target,
                        walk ? "waits for a walk to its next node" : "stalled (no node begun)");
                say(ModChat.bad("The route in "), ModChat.value(target), ModChat.dim(" stalled - moving on"));
                stepOver();
            } else if (RouteExecutor.secretAuraMayClick()
                    && com.killer560.hub.cheatutils.SecretAuraFeature.stuckTicks() > AURA_STUCK_TICKS) {
                // The node waits for a secret that Secret Aura has in reach but cannot click (no look reaches it): nothing
                // will change while he stands there, so the run goes on elsewhere instead of standing until Route Stall
                // (ap-solo293-1122: Solo stood 166 ticks at 293 on Lava Ravine's first node).
                RouteExecutor.giveUpActiveNode();
                Activities.stop("autoroutes", "Auto Secret: Secret Aura cannot reach the secret this node waits for");
                secreted.add(target);
                LOGGER.info("[AutoSecret] route {}: its secret await cannot be met by Secret Aura from here - moving on",
                        target);
                say(ModChat.bad("The route in "), ModChat.value(target), ModChat.dim(" waits for a secret out of reach - moving on"));
                stepOver();
            } else if (RouteExecutor.aimHoldTicks() > AIM_STUCK_TICKS) {
                RouteExecutor.giveUpActiveNode();
                RouteExecutor.stop("Auto Secret: no look from here lands on the warp's block");
                secreted.add(target);
                LOGGER.info("[AutoSecret] route {}: a warp has had no landing look for {} ticks - moving on", target, AIM_STUCK_TICKS);
                say(ModChat.bad("The route in "), ModChat.value(target), ModChat.dim(" cannot aim its warp - moving on"));
                stepOver();
            }
            return;
        }
        if (routeJustCompleted() && !Activities.isRunning("autopuzzles")) {
            onRouteDone(Minecraft.getInstance());   // normally seen at START already (tickStart)
            return;
        }
        routeCompletionsSeen = RouteExecutor.completions();
        secreted.add(target);
        String reason = RouteExecutor.stopReason();
        if (reason != null && reason.endsWith(MISSING_ITEM)) {
            missingItem.put(target, reason.substring(0, reason.length() - MISSING_ITEM.length()));
        }
        if (com.killer560.hub.autotrap.AutoTrap.LEFT.equals(reason)) {
            LOGGER.info("[AutoSecret] route {} finished: {}", target, reason);
            note(ModChat.good("Route done"), ModChat.dim(" - " + target));
            stepOver();
            return;
        }
        if (reason == null) {
            LOGGER.info("[AutoSecret] route {} finished", target);
            note(ModChat.good("Route done"), ModChat.dim(" - " + target));
        } else if (reason.startsWith("etherwarp didn't land")) {
            LOGGER.info("[AutoSecret] route {} ended: {}", target, reason);
            correction(Minecraft.getInstance(), "a route etherwarp landed somewhere else (" + reason + ")");
        } else {
            LOGGER.info("[AutoSecret] route {} ended: {}", target, reason);
            say(ModChat.bad("The route in "), ModChat.value(target), ModChat.dim(" ended: " + reason + " - moving on"));
        }
        if (pilot && reason != null) {
            Autopilot.noteNotDone();
        }
        setPhase(Phase.SETTLE);
    }

    private static void beginIceFill() {
        target = "Ice Fill";
        puzzleSince = com.killer560.hub.autopuzzles.AutoPuzzleActivity.clock();
        status = "Ice Fill (Auto Ice Fill)";
        setPhase(Phase.ICE_FILL);
    }

    /** The Quiz goes next: Ice Fill stopped between sections for it and the Quiz is not begun yet. */
    static boolean iceFillYieldedToQuiz() {
        return iceFillYielded && !com.killer560.hub.puzzlesolvers.QuizState.started()
                && !com.killer560.hub.puzzlesolvers.QuizState.done();
    }

    /**
     * The Quiz showed on the map during Ice Fill (killer560, 2026-11-26): Auto Ice Fill finishes the section it is on, then
     * this leaves for the Quiz and Ice Fill is taken up again after it (its rest fits the Quiz's question waits). Asked every
     * 5 ticks, and {@code now} in the tick Auto Ice Fill stops; true when it left.
     */
    private static boolean iceFillYieldsToQuiz(boolean now) {
        if (phase != Phase.ICE_FILL && !(phase == Phase.PUZZLE_WAIT && "Ice Fill".equals(target))
                || !now && ++iceFillAskTicks % 5 != 0) {
            return false;
        }
        boolean quiz = Autopilot.iceFillWaitsForQuiz(RoomStatus.rooms(), pilot);
        AutoPuzzlesFeature.holdIceFillAfterSection(quiz);
        int held = AutoPuzzlesFeature.iceFillHeldAfterSection();
        if (!quiz || held == 0) {
            return false;
        }
        LOGGER.info("[AutoSecret] Ice Fill: section {} done and the Quiz is on the map - opening the Quiz first, the rest"
                + " of Ice Fill after", held);
        note(ModChat.text("Ice Fill section " + held + " done - "), ModChat.value("Quiz"), ModChat.dim(" first, then the rest"));
        iceFillTried = false;
        iceFillYielded = true;
        puzzlesDone.remove("Ice Fill");
        Autopilot.dropCurrent("Ice Fill stopped between sections for the Quiz");
        permitLeaveHere();
        setPhase(Phase.DECIDE);
        return true;
    }

    /** Ticks {@link #iceFillYieldsToQuiz} was asked: its own clock, as phaseTicks stands still while Ice Fill works. */
    private static int iceFillAskTicks;

    private static void tickIceFill() {
        if (leftForLackOfReposition("Ice Fill")) {
            return;
        }
        String holder = com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther("Ice Fill");
        if (holder != null && !Activities.isRunning("autopuzzles")) {
            LOGGER.info("[AutoSecret] Ice Fill: {} was in it first - leaving it to them", holder);
            permitLeaveHere();
            setPhase(Phase.DECIDE);
            return;
        }
        boolean done = AutoPuzzlesFeature.isIceFillDone() || roomCleared("Ice Fill");
        if (done) {
            LOGGER.info("[AutoSecret] Ice Fill done after {} tick(s)", phaseTicks);
            note(ModChat.good("Ice Fill done"));
            // Done on Auto Ice Fill's own signal, before the map shows its check: without this the Autopilot picked the
            // puzzle again and stood at it for the check (3 ticks in his 11-27 run, as long as the map takes).
            puzzlesDone.add("Ice Fill");
            permitLeaveHere();   // done on its own signal, as a solved puzzle: the next decision now, not after a settle
            setPhase(Phase.DECIDE);
            return;
        }
        if (com.killer560.hub.autopuzzles.AutoPuzzleActivity.endedSince(target, puzzleSince)
                && com.killer560.hub.autopuzzles.AutoPuzzleActivity.endedUndone(target)) {
            LOGGER.info("[AutoSecret] Ice Fill: its auto gave up - leaving, not done, after {} tick(s)", phaseTicks);
            Autopilot.noteFailed();
            puzzlesDone.add(target);
            permitLeaveHere();
            setPhase(Phase.DECIDE);
            return;
        }
        if (phaseTicks > ICE_FILL_TIMEOUT_TICKS) {
            LOGGER.info("[AutoSecret] Ice Fill not done in {} s - moving on", ICE_FILL_TIMEOUT_TICKS / 20);
            say(ModChat.bad("Ice Fill not done in " + ICE_FILL_TIMEOUT_TICKS / 20 + " s"), ModChat.dim(" - moving on"));
            setPhase(Phase.SETTLE);
        }
    }

    /** {@link com.killer560.hub.autopuzzles.AutoPuzzleActivity#clock} when the puzzle {@link #target} was chosen. */
    private static int puzzleSince;

    /** Its auto waits for him to move and Etherwarp Reposition is off, which is his choice: other rooms meanwhile. */
    private static boolean leftForLackOfReposition(String puzzle) {
        if (!com.killer560.hub.autopuzzles.AutoPuzzleActivity.stuckWithoutReposition(puzzle)) {
            return false;
        }
        LOGGER.info("[AutoSecret] puzzle {}: its auto cannot go on without Etherwarp Reposition - left for him after {} "
                + "tick(s)", puzzle, phaseTicks);
        say(ModChat.value(puzzle), ModChat.dim(" needs Etherwarp Reposition - left for you"));
        if (pilot) {
            Autopilot.noteFailed();
        }
        puzzlesDone.add(puzzle);
        com.killer560.hub.autopuzzles.AutoPuzzleActivity.release("it only waits for him");
        permitLeaveHere();
        setPhase(Phase.DECIDE);
        return true;
    }

    private static void tickPuzzleWait() {
        status = "At the puzzle " + target;
        if (Autopilot.noArrowsFor(target)) {
            LOGGER.info("[AutoSecret] puzzle {}: no arrows - leaving it until there are", target);
            puzzlesDone.remove(target);
            backTo = null;
            permitLeaveHere();
            setPhase(Phase.DECIDE);
            return;
        }
        if (leftForLackOfReposition(target)) {
            return;
        }
        // A teammate was in it first and it is theirs (PartyOccupancy, built in): its auto never starts, so leave it to them.
        String holder = com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(target);
        if (holder != null && !Activities.isRunning("autopuzzles")) {
            LOGGER.info("[AutoSecret] puzzle {}: {} was in it first - leaving it to them", target, holder);
            permitLeaveHere();
            setPhase(Phase.DECIDE);
            return;
        }
        // Its auto has ended its last step here since the puzzle was chosen (everything held while it worked): nothing is
        // left for him to do, so waiting only waits for the map or tab list's check, which the puzzle gets either way
        // (killer560, 2026-10-20: Higher Blaze done at 09:55:27, the map's check at 09:55:34, handed back at 09:55:35) -
        // or, after an auto that gave up, for a timeout that changes nothing. Leave now, on the auto's own signal. The
        // Quiz's auto ends after every answer, not only the last, so it keeps the wait.
        boolean autoDone = !"Quiz".equalsIgnoreCase(target)
                && com.killer560.hub.autopuzzles.AutoPuzzleActivity.endedSince(target, puzzleSince);
        if (autoDone) {
            backTo = null;
            boolean failed = com.killer560.hub.autopuzzles.AutoPuzzleActivity.failedByHim(target);
            if (failed || com.killer560.hub.autopuzzles.AutoPuzzleActivity.endedUndone(target)) {
                // The puzzle failed and its auto handed back: not a done action (2026-11-27: "done PUZZLE Lower Blaze
                // in 2.4 s" for a failed room).
                LOGGER.info("[AutoSecret] puzzle {}: {} - leaving, not done, after {} tick(s)", target,
                        failed ? "failed" : "its auto gave up", phaseTicks);
                Autopilot.noteFailed();
                permitLeaveHere();
                setPhase(Phase.DECIDE);
                return;
            }
            LOGGER.info("[AutoSecret] puzzle {}: its auto ended its last step - leaving without waiting for the map's"
                    + " check, after {} tick(s)", target, phaseTicks);
            leftOnSentStep = com.killer560.hub.autopuzzles.AutoPuzzleActivity.endPending() ? target : null;
            permitLeaveHere();
            setPhase(Phase.DECIDE);
            return;
        }
        if (target.equals(backTo)) {
            // The step was found missed while he still stood here, but a warp already under way took him out: go in again.
            com.killer560.hub.roomdatabase.RoomEntry in = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
            RoomStatus.Room back = in == null || target.equals(in.name) || Activities.isRunning("mapwarps") ? null : roomNamed(target);
            if (back != null) {
                LOGGER.info("[AutoSecret] puzzle {}: carried out to {} before its step went again - going back in", target, in.name);
                goPuzzle(DungeonLayout.capture(), back, Map.of());
                return;
            }
        }
        if (pilot) {
            if (gapLeave()) {
                return;
            }
            RoomStatus.Room r = roomNamed(target);
            boolean finished = !target.equals(backTo) && r != null && Autopilot.puzzleFinished(r);
            if (finished || phaseTicks > Autopilot.puzzleTimeoutSeconds(target) * 20) {
                LOGGER.info("[AutoSecret] puzzle {}: {} after {} tick(s)", target,
                        finished ? "finished" : "not finished in time - moving on", phaseTicks);
                if (finished) {
                    // The map says it is done: the next decision now, as the solved path below (acwaits-1121).
                    permitLeaveHere();
                    setPhase(Phase.DECIDE);
                } else {
                    Autopilot.noteNotDone();
                    setPhase(Phase.SETTLE);
                }
            }
            return;
        }
        boolean solved = !target.equals(backTo)
                && (roomCleared(target) || com.killer560.hub.autopuzzles.AutoPuzzleActivity.solvedByHim(target));
        if (solved || phaseTicks > AutoSecretConfig.getInstance().getPuzzleWaitSeconds() * 20) {
            LOGGER.info("[AutoSecret] puzzle {}: {} after {} tick(s)", target, solved ? "done" : "moving on",
                    phaseTicks);
            if (solved) {
                // The map (or the auto) already says it is done: the next decision now, not after a settle.
                permitLeaveHere();
                setPhase(Phase.DECIDE);
            } else {
                setPhase(Phase.SETTLE);
            }
        }
    }

    private static RoomStatus.Room roomNamed(String name) {
        return RoomStatus.room(name);
    }

    private static boolean roomCleared(String name) {
        RoomStatus.Room r = RoomStatus.room(name);
        return r != null && r.cleared();
    }

    private static void handToAutoClear() {
        String room = target;
        status = "Auto Clear: " + room;
        // Auto Clear waits while any route runs, and a route stopped for stalling re-arms on the node he stands in a tick
        // later (Redstone Key, sim 2026-10-20: the clear then waited 13 minutes behind it). As before any map trip: stop
        // a running route and let only a START node arm until he has been through one.
        AutoRoutesFeature.cancelForInteractiveMap("Auto Secret");
        setPhase(Phase.AUTO_CLEAR);
        if (leaveWaitRoom != null) {
            // The last-node wait holds this clear as it holds a map trip's first warp: a running Auto Clear stops Secret
            // Aura's clicks, so the wait saw nothing being taken a tick later and the clear walked him out with the
            // secret in reach (killer560 11-25: Slabs, Carpets, Slime, Small Waterfall each left one behind).
            clearAfterWait = room;
            status = "Waiting for the last secrets of " + leaveWaitRoom + ", then clearing " + room;
            LOGGER.info("[AutoSecret] {} goes to Auto Clear once the last secrets of {} register", room, leaveWaitRoom);
            sneakAhead(Minecraft.getInstance());
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && !AutoClearUtils.standing(client.player)) {
            sneakAhead(client);   // on the ground it may open with a cast or a hop, which go standing; in a fall it warps
        }
        startClear(room);
    }

    /** Ticks after he stands in a bad room that an insta clear is still unread before its mobs are called loaded (the flip
     *  comes in under a second, quartiles 1.2 and 3.3 s for a kill clear off a landing). */
    private static final int BAD_ROOM_GIVE_UP_TICKS = 60;
    private static int badInsideTicks;

    /** acbadrooms-1202: he has stood in the bad room being insta cleared for {@link #BAD_ROOM_GIVE_UP_TICKS} ticks and it
     *  still does not read cleared. */
    private static boolean badRoomMissed() {
        badInsideTicks = DungeonLayout.capture().currentRoom() == targetRoomId ? badInsideTicks + 1 : 0;
        return badInsideTicks > BAD_ROOM_GIVE_UP_TICKS;
    }

    private static void startClear(String room) {
        int id = runId;
        int pickups = com.killer560.hub.doorkeys.DungeonKeys.pickups();
        LOGGER.info("[AutoSecret] handing {} to Auto Clear", room);
        AutoClearFeature.clearRoom(room, () -> Minecraft.getInstance().execute(() -> {
            if (id == runId && phase == Phase.AUTO_CLEAR) {
                LOGGER.info("[AutoSecret] Auto Clear cleared {} - back to secrets (tick {})", room, ClearExecutor.clientTick());
                note(ModChat.good("Cleared "), ModChat.value(room), ModChat.dim(" - back to secrets"));
                if (room.equals(clearFromAfar)) {   // what arrived() does for a map trip that got there
                    clearFromAfar = null;
                    noWayOver();
                    net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
                    if (p == null || !deadBlocks.contains(p.blockPosition())) {   // a room already clear moves nobody
                        shutInOver();
                    }
                    tripFailures.remove(room);
                }
                // Auto Clear ended on the map's own clear: nothing to settle (the 10-tick SETTLE before 2026-10-20 was
                // half a second of standing still after every room). The room is done with, so the map may path out.
                permitLeaveHere();
                Autopilot.holdForKey(KeyRooms.mayHoldKey(DungeonLayout.capture(), targetRoomId), pickups);
                setPhase(Phase.DECIDE);
            }
        }), why -> Minecraft.getInstance().execute(() -> {
            if (id == runId && phase == Phase.AUTO_CLEAR) {
                LOGGER.info("[AutoSecret] Auto Clear gave up on {}: {}", room, why);
                boolean afar = room.equals(clearFromAfar);
                clearFromAfar = null;
                // Never got into the room: a failed trip (tried again from elsewhere), not a room that is done with.
                if ((afar || room.equals(target)) && why != null && why.startsWith(NO_PATH)
                        && DungeonLayout.capture().currentRoom() != targetRoomId) {
                    trip = Trip.CLEAR;
                    tripFailed(NO_PATH);   // as the map trip it stands for: the way out of here, then the room again
                    return;
                }
                say(ModChat.bad("Auto Clear gave up on "), ModChat.value(room), ModChat.dim(": " + why));
                if (pilot) {
                    Autopilot.noteNotDone();   // his own stop of Auto Clear lands here too
                }
                AutoClearFeature.Stuck stuck = AutoClearFeature.stuckFor(room);
                if (stuck != null) {
                    clearsStuck.put(room, stuck);   // not one of its tries: it waits on the mob, not on where he stands
                } else if (clearsGivenUp.add(room)) {
                    clearsToReopen.put(room, String.valueOf(lastRoomName));
                }
                setPhase(Phase.SETTLE);
            }
        }));
    }

    /** The step is over for good (done, or its target left out) and nothing is on its way: the next decision goes now. */
    private static void stepOver() {
        permitLeaveHere();
        setPhase(Phase.DECIDE);
    }

    private static void setPhase(Phase p) {
        if (p == Phase.SETTLE) {
            permitLeaveHere();
        }
        settleNoWay = false;
        phase = p;
        phaseTicks = 0;
    }

    /**
     * Every SETTLE follows a step of ours that is over (a route, a puzzle, a clear, a landing): the room he is in is done
     * with, so the map may path out of it even when its name (Maze, Boulder, Trap) would refuse
     * ({@link AutoClearUtils#permitLeave}). Without this a trap route or a Teleport Maze stranded the run.
     */
    private static void permitLeaveHere() {
        DungeonLayout layout = DungeonLayout.capture();
        String name = layout.name(layout.currentRoom());
        if (name != null) {
            AutoClearUtils.permitLeave(name);
        }
    }

    private static void say(Component... parts) {
        if (AutoSecretConfig.getInstance().isChatFeedback()) {
            ModChat.send(chatName(), parts);
        }
    }

    /**
     * A progress line: logged word for word, never shown. killer560 (2026-10-16): "only have a message for started auto
     * clear or stopped auto clear type things" - chat keeps the start, the stop, corrections and real failures.
     */
    private static void note(Component... parts) {
        ModChat.log(chatName(), parts);
    }

    private static String fmtPercent(double p) {
        return String.format(Locale.US, "%.1f", p);
    }
}
