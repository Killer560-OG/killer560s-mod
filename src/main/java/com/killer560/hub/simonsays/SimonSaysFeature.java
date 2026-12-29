package com.killer560.hub.simonsays;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.terminals.TerminalLayouts;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McRender;

/**
 * F7/M7 boss-fight Simon Says solver. The button grid is a 4x4 wall at x=110 with a sea-lantern wall at x=111
 * (y 120-123, z 92-95) and the start button at (110, 121, 91). Detection polls block states once a tick and diffs
 * against the previous snapshot.
 */
public final class SimonSaysFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-simonsays");

    private static final BlockPos START_BUTTON = new BlockPos(110, 121, 91);
    private static final double ACTIVE_RANGE_SQ = 30.0 * 30.0;

    // "SS 3/5": the wire format other implementations send too. Digits are bounded because other players type this and
    // a throw out of a raw receive listener disconnects.
    private static final Pattern PROGRESS_PATTERN = Pattern.compile("(?:^|[:>\\]]\\s*)(\\S+?)\\s*:\\s*SS (\\d{1,3})/(\\d{1,3})");
    private static final Pattern PROGRESS_PATTERN_SIMPLE = Pattern.compile("SS (\\d{1,3})/(\\d{1,3})");

    // Chat line marking the start of the SS device's phase; matched on text with formatting stripped.
    private static final Pattern AUTO_START_TRIGGER_PATTERN =
            Pattern.compile("^\\[BOSS] Goldor: Who dares trespass into my domain\\?$");

    private static final List<BlockPos> GRID_LANTERNS = buildGrid(111);
    private static final List<BlockPos> GRID_BUTTONS = buildGrid(110);
    // Center of the button grid: idle's look target between Auto Start's burst and the first light.
    private static final Vec3 GRID_CENTER_LOOK = new Vec3(109.95, 122.0, 94.0);

    private static List<BlockPos> buildGrid(int x) {
        List<BlockPos> list = new ArrayList<>();
        for (int y = 120; y <= 123; y++) {
            for (int z = 92; z <= 95; z++) {
                list.add(new BlockPos(x, y, z));
            }
        }
        return list;
    }

    // --- solve state ---
    private static final List<BlockPos> clickInOrder = new ArrayList<>();
    private static int clickNeeded = 0;
    private static boolean firstPhase = true;
    // Ticks since the last lantern step; firstPhase clears by timeout (10 ticks with the grid back to buttons), not only after a full click-through.
    private static int lastLanternChangeTick = -1;
    private static BlockState lastStartButtonState = null;
    private static final Map<BlockPos, BlockState> lastGridStates = new HashMap<>();
    /** Every server change to the lantern wall or button grid since the last tick, in arrival order: a frozen client applies a backlog the per-tick poll would misread. Filled by SimonSaysGridMixin only while watched; bounded. */
    private record GridEvent(BlockPos pos, BlockState old, BlockState now) {}
    private static final java.util.ArrayDeque<GridEvent> gridEvents = new java.util.ArrayDeque<>();
    private static boolean gridEventsWanted;
    /** The button grid as last seen, for the reset edge; unlike lastGridStates a reset does not clear it. */
    private static final BlockState[] buttonSeen = new BlockState[16];
    private static boolean wasActive = false;
    private static boolean wasGridReset = false;
    /** Lanterns lit (bit = buttonIndex) and those lit 3+ ticks before the last grid reset: a stale one going dark in the new
     *  show is the cut-off old show (the stray round 1 after a wrong press), not a step. The age spares a show's first
     *  lantern whose packet a frame split from the grid's. */
    private static int litMask, staleLit, gridTick;
    // gridTick of the newest recorded step: a dark grid for a while before the next light is a show the start button cut.
    private static int lastRecordedTick;
    private static final int[] litTick = new int[16];
    private static int staleDarkSkipped = 0;

    // Whole-device timer: first click of round 1 to the last click, whoever clicks. Reset only at firstPhase's two trigger points, not per round.
    private static long deviceStartedAtMs = 0L;
    private static int totalClicksThisAttempt = 0;

    private static boolean announceKeyWasDown = false;

    // Start-button click timing, hooked via SimonSaysMisclickMixin: a pressed stone button stays powered for about a second, so block-state polling only sees the first click of a burst.
    private static long lastStartButtonPressAtMs = 0L;
    // True during this mod's own synthetic useItemOn calls, so onRealBlockInteractAttempt can tell them from a player click.
    private static boolean syntheticClickInProgress = false;

    // --- auto-start pacing ---
    private static boolean autoStartRunning = false;
    // True while the burst is a RESTART (Auto Restart SS / Restart Key) rather than the Goldor-line trigger: runs with Auto Start off and waits for interact range.
    private static boolean autoStartIsRestart = false;
    // When and in which world Goldor's line began the burst: a burst that waited for him to walk up is dropped in another world, or when the device already runs (a lantern lit or buttons up).
    private static long autoStartBegunAtMs = 0L;
    private static int autoStartLevelId = 0;
    private static int autoStartRunsSeenTicks = 0;
    private static final long AUTO_START_FRESH_MS = 3000L;
    // Device-break detection: after a lit lantern, this many consecutive ticks with no lantern lit and all 16 buttons gone mean the device broke (long enough that a slow reveal handoff never false-triggers).
    private static final int BREAK_CONFIRM_TICKS = 30;
    // Any player's "completed a device!" line (no rank prefix; no chat prefix can fake the name group).
    private static final Pattern DEVICE_COMPLETE_PATTERN =
            Pattern.compile("^[A-Za-z0-9_]{1,16} completed a device! \\(\\d{1,2}/\\d{1,2}\\)(?:\\s.*)?$");
    // How close to round 4's last click the completion line must be to count as this device's.
    private static final long DEVICE_LINE_MATCH_MS = 3000L;
    // An old device lights round 5 about 2.7 s after round 4's last click; 5 s with nothing lit means it ended at round 4.
    private static final int ROUND_VERDICT_TIMEOUT_TICKS = 100;
    private static boolean roundVerdictPending = false;
    private static int roundVerdictTicks = 0;
    private static long roundVerdictCompletedAtMs = 0L;
    private static long deviceCompleteLineAtMs = 0L;
    // Round 4's "SS 4/N" announce, held until the verdict decides N.
    private static boolean roundVerdictAnnounce = false;
    private static final int AUTO_RESTART_SETTLE_TICKS = 10;
    private static boolean breakArmed = false;
    // A teammate's "completed a device!" line while this player clicked nothing: the grid going blank is that device ending, not a break.
    private static boolean doneByOthers = false;
    private static int blankGridTicks = 0;
    private static boolean restartKeyWasDown = false;
    private static int autoStartClicksSent = 0;
    private static int autoStartTicksUntilNextClick = 0;
    // A start press lost to lag can leave the device stopped after the burst: no light this long after it starts it again.
    private static final int START_RETRY_TICKS = 20;
    // A light the client sees just after the burst can be the show the last press reset, so a light then a dark device waits longer.
    private static final int START_RETRY_AFTER_LIGHT_TICKS = 40;
    private static final int START_RETRIES = 2;
    private static int startWatchTicks = -1;
    private static boolean startWatchLit;
    private static boolean startWatchPressed;
    private static int startRetries = 0;
    // Logs the interact-range gate only on state transitions.
    private static boolean lastAutoStartTooFarLogged = false;

    // --- auto-solve pacing (Target +/- Variance over the whole device attempt) ---
    // A whole device is totalClicksFrom(1) clicks: round N has N steps (TerminalLayouts.simonRounds() rounds).
    // Reveal overhead per round boundary (1->2, 2->3, 3->4, 4->5) grows with the round; only transitions still ahead are
    // reserved from the time left, never subtracted from the deadline (elapsed reveal time already shows in the time left).
    // Index 3 (4->5) exists only on the old 5-round device.
    private static final long[] TRANSITION_OVERHEAD_MS = {1400L, 2150L, 2450L, 2800L};
    // p3sim.net's quicker transitions (5-round device); seeds that server's learned estimates.
    private static final long[] P3SIM_TRANSITION_MS = {1400L, 1750L, 2150L, 2550L};
    private static int currentRoundNumber = 1;
    // The round this attempt started on (a skip can start after round 1); the click total is recomputed at every click so a mid-attempt fifth round extends the plan.
    private static int attemptStartRound = 1;

    /** Sum of {@link #TRANSITION_OVERHEAD_MS} for every round transition still ahead of the current round. */
    private static long estimatedRemainingRevealMs() {
        double[] estimates = transitionEstimates();
        double total = 0.0;
        int transitions = Math.min(estimates.length, TerminalLayouts.simonRounds() - 1);
        for (int i = currentRoundNumber - 1; i < transitions; i++) {
            if (i >= 0) {
                total += estimates[i] * attemptRevealScale;
            }
        }
        return (long) total;
    }

    // Transitions differ by server, so the reserve adapts: per-server learned estimates (table seed, averaged toward each
    // observed transition) and, within one device, remaining reveals scaled by observed/expected so far.
    private static final Map<String, double[]> learnedTransitionMs = new HashMap<>();
    private static double attemptRevealScale = 1.0;
    private static double attemptObservedTransitionMs = 0.0;
    private static double attemptExpectedTransitionMs = 0.0;
    // This attempt's measured round transitions ("2->3 2148, 3->4 2398"), for the completion log line.
    private static final StringBuilder attemptTransitionsLog = new StringBuilder();

    private static String serverKey() {
        Minecraft client = Minecraft.getInstance();
        return client.getCurrentServer() != null ? client.getCurrentServer().ip.toLowerCase(Locale.ROOT) : "local";
    }

    private static long finishLagMs() {
        Long learned = learnedFinishLagMs.get(serverKey());
        if (learned != null) return learned;
        // The sim's device completes 6 ticks after the last press.
        if (Minecraft.getInstance().hasSingleplayerServer()) return 350L;
        // Before the first learned one: the round trip plus half a server tick.
        int ping = com.killer560.hub.util.PingTracker.bestMs();
        return ping < 0 ? 100L : ping + 25L;
    }

    /** Prints the waiting completion message with {@code endMs} as the device's end, and learns the finish lag. */
    private static void settlePendingDone(long endMs) {
        java.util.function.LongConsumer done = pendingDone;
        if (done == null) return;
        pendingDone = null;
        long lag = endMs - pendingDoneClickAtMs;
        if (endMs == ownLineAtMs && pendingDoneClickAtMs > 0 && lag >= 0 && lag <= 1000) {
            learnedFinishLagMs.put(serverKey(), (finishLagMs() + lag) / 2);
        }
        done.accept(endMs);
    }

    private static double[] transitionEstimates() {
        String server = serverKey();
        return learnedTransitionMs.computeIfAbsent(server, key -> {
            long[] seed = key.contains("p3sim") ? P3SIM_TRANSITION_MS : TRANSITION_OVERHEAD_MS;
            double[] initial = new double[seed.length];
            for (int i = 0; i < initial.length; i++) {
                initial[i] = seed[i];
            }
            return initial;
        });
    }

    /** A real round transition into round {@code nowOnRound} took {@code observedMs}. */
    private static void learnTransition(int nowOnRound, long observedMs) {
        attemptTransitionsLog.append(attemptTransitionsLog.length() == 0 ? "" : ", ")
                .append(nowOnRound - 1).append("->").append(nowOnRound).append(' ').append(observedMs);
        int index = nowOnRound - 2; // index 0 = round 1 -> 2
        double[] estimates = transitionEstimates();
        if (index < 0 || index >= estimates.length || observedMs <= 0 || observedMs > 10_000L) return;
        double expected = estimates[index];
        attemptObservedTransitionMs += observedMs;
        attemptExpectedTransitionMs += expected;
        attemptRevealScale = Mth.clamp(attemptObservedTransitionMs / attemptExpectedTransitionMs, 0.6, 1.4);
        estimates[index] = expected * 0.5 + observedMs * 0.5;
    }

    private static void resetRevealScale() {
        attemptTransitionsLog.setLength(0);
        attemptRevealScale = 1.0;
        attemptObservedTransitionMs = 0.0;
        attemptExpectedTransitionMs = 0.0;
    }

    /** Total clicks from {@code startRound} through the device's last round (round N has N steps). */
    private static int totalClicksFrom(int startRound) {
        int total = 0;
        for (int r = startRound; r <= TerminalLayouts.simonRounds(); r++) {
            total += r;
        }
        return total;
    }
    private static long lastAutoClickAtMs = 0L;
    /** Fixed Delay's random extra for the next click, drawn when the last one is booked. */
    private static int fixedDelayExtraMs = 0;
    private static BlockPos lastAutoClickedPos = null;
    private static long autoSolveDeadlineMs = 0L;
    private static long autoSolveNextClickAtMs = 0L;
    private static boolean autoSolveArmed = false;
    private static int autoSolveClicksDoneThisAttempt = 0;
    // Rolling estimate of the per-click time Rotate Mode's camera turn takes beyond the schedule (actual gap minus scheduled),
    // reserved for the remaining clicks like reveal overhead. Seeded at ~100 ms; 0 over-funded the first clicks.
    private static final long APPROACH_OVERHEAD_EMA_SEED_MS = 100L;
    private static long autoApproachOverheadEmaMs = APPROACH_OVERHEAD_EMA_SEED_MS;
    private static long lastScheduledDelayMs = 0L;
    // Diagnostic: warns when a click has been due for 2 s on the same target without tickRotateClick firing it.
    private static BlockPos autoSolveStallTarget = null;
    private static long autoSolveStallSinceMs = 0L;
    private static boolean autoSolveStallLogged = false;
    // Logs tickAutoSolveAndTriggerBot's gating decisions only on change (see logAutoSolveState).
    private static String lastLoggedAutoSolveState = "";
    // True once Auto Start or the player sent 2+ clicks on the start button this phase (reset at firstPhase's two trigger
    // points). Tells a landed skip (drop the first light) from the normal round-1 flash quirk (drop the middle). It is its
    // own flag because clickNeeded/totalClicksThisAttempt count grid clicks only, never start-button presses.
    private static boolean autoStartClickedThisPhase = false;
    /** This round's first light was dropped by the skip re-light rule (detectGridChanges); the size-3 drop then stays off. */
    private static boolean skipDropped = false;
    private static BlockPos skipDroppedLantern = null;
    // Testkit counters: first lights dropped by the re-light rule, and presses on a light the sequence did not hold.
    private static int skipRelightDrops = 0;
    private static final int CUT_SHOW_DARK_TICKS = 3;
    private static int skipCutShows = 0;
    /** Test hook: first shows dropped because the start button cut them (a skip that did not land). */
    public static int skipCutShows() { return skipCutShows; }
    private static int unknownPresses = 0;
    private static int realStartButtonPressCountThisPhase = 0;

    // --- Rotate Mode: turns the camera toward the target button over several frames and clicks once the real crosshair raycast
    // confirms aim near center (the button's true hitbox). Rotation runs per render frame (a 20 Hz tick update looks stepped);
    // the tick callers still decide when a click is due and the target, and poll rotateClickFiredFor to learn it landed. ---
    private static BlockPos rotateInProgressTarget = null;
    private static float rotateSmoothingThisApproach = 0.30f;
    private static float rotateOvershootYawRemaining = 0f;
    private static float rotateOvershootPitchRemaining = 0f;
    private static boolean rotateCurveOnThisApproach = false;
    private static float rotateCurveSign = 1f;
    private static float rotateApproachElapsedTicks = 0f;
    private static long rotateLastFrameAtNanos = 0L;
    // Feint: peak yaw/pitch offset toward the NEXT button, rolled once per approach in beginRotateApproach; applyRotateApproachFrame applies it as a rise-then-fade envelope each frame.
    private static float rotateFeintYawOffset = 0f;
    private static float rotateFeintPitchOffset = 0f;
    // Logs the gating values once an approach has sat on a target suspiciously long without firing.
    private static boolean rotateApproachStallLogged = false;
    // Set by the frame-driven approach when a click fires; polled and cleared by the tick caller that owns the target, so bookkeeping runs once per click.
    private static BlockPos rotateClickFiredFor = null;
    // Wall-clock time of that fire, so pacing books the click at its real moment.
    private static long rotateClickFiredAtMs = 0L;
    // Start-button burst spacing is wall-clock exact: after a fire with burst left, the frame side keeps aiming and fires on the first frame at or past fire + Delay x 50 ms. 0 = no hold.
    private static long rotateFireNotBeforeMs = 0L;
    // The camera is already turning to the round's next button while the last click awaits its confirmation; nothing fires until tickRotateClick takes the target.
    private static boolean rotatePreAim = false;
    // Target mode clicks booked this attempt, and how many of them had no time to spare.
    private static int attemptPlannedClicks = 0;
    private static int attemptFlatOutClicks = 0;
    // Each grid button's box from when it last existed: between rounds all 16 buttons are air, and idle's look at the remembered button must not use the full-block center (about 5 degrees of pitch off). See aimBoxFor.
    private static final Map<BlockPos, AABB> lastSeenGridButtonBoxes = new HashMap<>();
    // Persists across a fire (unlike rotateInProgressTarget), so tickRotateClick can tell repeat-clicking the same button (the start-button burst) from a new target.
    private static BlockPos rotateLastFiredTarget = null;
    // --- Stim and Momentum, Rotate mode only; see SimonSaysConfig. ---
    // Stim: the buttons still to retrace between rounds (look only, never clicked), the one it is on, and how long it
    // has rested on that one. Armed when a round's last click is confirmed (onButtonPressed), ended by the next reveal's
    // first light, by finishing, or by STIM_MAX_MS.
    private static final List<BlockPos> stimQueue = new ArrayList<>();
    private static int stimIndex = 0;
    private static float stimDwellTicks = 0f;
    private static long stimArmedAtMs = 0L;
    private static final long STIM_MAX_MS = 4000L;
    // 1.5 degrees counts as on a button, one tick on it, and a stronger ease than an approach's 0.45 per tick.
    private static final float STIM_ON_TARGET_DEG = 1.5f;
    private static final float STIM_DWELL_TICKS = 1f;
    private static final double STIM_SMOOTHING = 0.7;
    // Testkit counters: buttons a rehearsal queued, rehearsals begun, buttons reached, rehearsals cut short by a reveal.
    private static int stimButtonsQueued = 0;
    private static int stimRehearsalsStarted = 0;
    private static int stimButtonsTraced = 0;
    private static int stimCutShort = 0;
    // Momentum: the camera's angular speed (degrees per tick) on the last frame that turned it, and the share of it
    // still being carried into the turn after a click, which decays every frame (MOMENTUM_CARRY_DECAY per tick).
    private static float momentumVelYaw = 0f;
    private static float momentumVelPitch = 0f;
    private static float momentumCarryYaw = 0f;
    private static float momentumCarryPitch = 0f;
    private static final double MOMENTUM_CARRY_DECAY = 0.55;
    private static final float MOMENTUM_CARRY_GAIN = 1.0f;
    // A click with Momentum on needs the crosshair inside this fraction of the button face from its center, both axes.
    private static final float MOMENTUM_FACE_FRACTION = 0.6f;
    // Testkit counters: clicks fired on the face before settling, frames gliding on after a click, frames carrying speed.
    private static int momentumFaceFires = 0;
    private static int momentumGlideFrames = 0;
    private static int momentumCarryFrames = 0;
    // With no click due, the camera looks at the first grid button with a slight idle sway, only near the device
    // (IDLE_LOOK_RANGE_SQ) and after the Goldor phase-start line. Idle runs whenever nothing is being approached
    // (checked in tickRotateFrame) unless suppressed: after a whole-device completion until the next phase start, and for
    // the whole of an Auto Start run, so the camera holds still on the start button between its clicks.
    private static boolean idleSuppressedAfterCompletion = false;
    private static boolean goldorLineSeenThisPhase = false;
    private static final Vec3 IDLE_LOOK_ANCHOR = new Vec3(108.0, 120.0, 94.0);
    // The solver keeps the wider ACTIVE_RANGE_SQ (30 blocks) so highlights show on the walk up; everything that clicks or moves the camera needs this radius.
    private static final double IDLE_LOOK_RANGE_SQ = 2.0 * 2.0;
    // Idle sway (see applyIdleSwayFrame): two fast sine waves clamped to a fraction of the button's angular size, toggled on/off on a random timer so it sometimes holds still.
    private static boolean idleSwayActive = true;
    private static long idleSwayPhaseEndsAtMs = 0L;
    // The button last confirmed as the current round's first, idle's fallback look target; clickInOrder is cleared every round, so without it idle reverted to the start button at each boundary. Cleared only at a full SS reset.
    private static BlockPos rememberedFirstButton = null;
    // The approach gate: when the walk-up countdown may start. Looser than the reach limit so idle-look can pre-aim (the click itself is refused past MEASURED_MAX_REACH in sendNoRotateInteract).
    private static final double REAL_INTERACT_RANGE_SQ = 6.0 * 6.0;
    // Wall-clock time of the last reveal-delay accounting tick (unconditional, not Auto Solve only); reset with the other per-attempt fields.
    private static long lastBlockedTrackAtMs = 0L;
    // Total time spent blocked (reveal-settle windows and waiting between rounds) over the whole attempt.
    private static long autoSolveBlockedMsThisAttempt = 0L;
    // Per-transition log: the previous tick's blocked state (edge detect) and when the previous round's last click landed (see onButtonPressed).
    private static boolean wasBlockedByReveal = false;
    private static long lastRoundCompletedAtMs = 0L;

    // --- Start anchor: an SS time runs from S1's start (the Goldor line, when the start clicks follow it at once, which is what
    // Hypixel's own "completed a device!" time counts) or else the first start-button click, to the server's completion line.
    // Timer Target and the "Whole device solved" message both use it. Set by the first start-button click of an attempt (real or Auto Start, see
    // noteStartButtonClick); cleared with the other attempt state except in tickStartButton's press-edge reset. ---
    private static long startClickAnchorMs = 0L;
    private static long lastStartButtonClickAtMs = 0L;
    // Clicks of one skip burst are at most ~1.2 s apart; later is a fresh start.
    private static final long START_BURST_MAX_GAP_MS = 1500L;
    // A first grid click this long after the anchor is not the same start; anchor on the grid click instead.
    private static final long START_ANCHOR_MAX_AGE_MS = 10_000L;
    private static final long S1_START_WINDOW_MS = 1500L;
    private static long goldorLineAtMs = 0L;
    private static boolean anchoredOnS1 = false;
    // Last grid click to this player's completion line, per server: Timer Target aims the last click that much early.
    private static final Map<String, Long> learnedFinishLagMs = new HashMap<>();
    private static long ownLineAtMs = 0L;
    /** A finished device's message, waiting for the completion line that ends its time. */
    private static java.util.function.LongConsumer pendingDone = null;
    private static long pendingDoneAtMs = 0L;
    private static long pendingDoneClickAtMs = 0L;

    private static void noteStartButtonClick(long atMs, String source) {
        boolean freshStart = startClickAnchorMs == 0L || totalClicksThisAttempt > 0
                || atMs - lastStartButtonClickAtMs > START_BURST_MAX_GAP_MS;
        if (freshStart) {
            anchoredOnS1 = goldorLineAtMs > 0 && atMs >= goldorLineAtMs && atMs - goldorLineAtMs <= S1_START_WINDOW_MS;
            startClickAnchorMs = anchoredOnS1 ? goldorLineAtMs : atMs;
        }
        lastStartButtonClickAtMs = atMs;
    }

    // --- Diagnostics: logging only, never read by a pacing, aim or click decision.
    // The most recent synthetic grid click still awaiting server confirmation (see onButtonPressed).
    private static BlockPos diagPendingConfirmButton = null;
    private static long diagPendingConfirmFiredAtMs = 0L;
    private static long diagPendingConfirmFirstFiredAtMs = 0L;
    private static int diagPendingConfirmFires = 0;
    private static long diagLastIdleLogAtMs = 0L;
    private static long diagLastDispatchTimingLogAtMs = 0L;
    private static long diagApproachBeganAtMs = 0L;
    private static boolean diagApproachReaim = false;
    private static boolean diagApproachOvershootRolled = false;
    private static boolean diagApproachCurveRolled = false;
    private static boolean diagApproachFeintRolled = false;

    // --- trigger bot debounce ---
    private static BlockPos lastTriggerBotTarget = null;
    // Trigger Bot delay: the button the crosshair settled on and the client tick (ActionGate.currentTick) it got there.
    // The delay is whole ticks, rounded up (ActionGate.delayTicks).
    private static BlockPos triggerAimTarget = null;
    private static long triggerAimSinceTick = 0L;
    // Rotate Mode: the button a settled approach frame found under the crosshair, clicked at the start of the next tick
    // (fireReadyRotateClick) and the deltas it settled with, for the fire log line.
    private static BlockPos rotateFireReadyFor = null;
    private static float rotateFireReadyYawDelta = 0f;
    private static float rotateFireReadyPitchDelta = 0f;

    // --- party progress tracker: sender name -> progress ---
    private static final Map<String, PartyProgress> partyProgress = new HashMap<>();

    private SimonSaysFeature() {
    }

    public static void register() {
        com.killer560.hub.util.PingTracker.register();
        com.killer560.hub.util.PingTracker.addDemand(() -> SimonSaysConfig.getInstance().isMachineryRaw());
        ClientReceiveMessageEvents.CHAT.register(
                (message, signedMessage, sender, params, receptionTimestamp) -> onChatMessage(message));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> onChatMessage(message));
        // With the switch off, tick() only gives back a turned body and clears state; the gate lets the first off tick through for that.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimonSaysFeature",
                com.killer560.hub.util.FeatureBits.register("Simon Says tick", () -> SimonSaysConfig.getInstance().isMachineryRaw()),
                client -> tick()));
        com.killer560.hub.util.ChatObserver.subscribe(message -> {
            if (!DungeonState.isF7OrM7()) return;
            String plain = com.killer560.hub.util.ChatObserver.strip(message);
            if (DEVICE_COMPLETE_PATTERN.matcher(plain).matches()) {
                net.minecraft.client.player.LocalPlayer self = Minecraft.getInstance().player;
                if (self != null && plain.startsWith(self.getGameProfile().name() + " ")) {
                    ownLineAtMs = System.currentTimeMillis();
                    settlePendingDone(ownLineAtMs);
                }
                onDeviceCompleteLine();
            }
            if (AUTO_START_TRIGGER_PATTERN.matcher(plain).find()) {
                goldorLineSeenThisPhase = true;
                goldorLineAtMs = System.currentTimeMillis();
                SimonSaysConfig c = SimonSaysConfig.getInstance();
                if (c.isAutoStartEnabled()) {
                    beginAutoStart(c);
                }
            }
        });
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("Simon Says render", () -> SimonSaysConfig.getInstance().isEnabledRaw() && SimonSaysConfig.getInstance().isSolverEnabledRaw()), SimonSaysFeature::onWorldRender));
        // Only the camera turns per frame: clicks (a settled approach's, and Trigger Bot's) go from tick(), since a click sent from a frame follows the tick's movement packet (GrimAC Post).
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(context -> tickRotateFrame());
    }

    /** High-frequency diagnostics, written only with Diagnostic Logging on; summaries, click lines and warnings are always on. */
    private static void verboseLog(String format, Object... args) {
        if (SimonSaysConfig.getInstance().isDiagnosticLoggingEnabled()) {
            LOGGER.info(format, args);
        }
    }

    /** Rotation needs Auto Solve on (the Rotate mode stays saved when it is off); otherwise Auto Start clicks aura-style and the camera is never touched. */
    private static boolean rotateActive(SimonSaysConfig cfg) { return cfg.isAutoSolveEnabled() && cfg.isAutoSolveRotate(); }

    private static boolean isDeviceInRange(Minecraft client) {
        return DungeonState.isF7OrM7() && client.player != null
                && client.player.distanceToSqr(Vec3.atCenterOf(START_BUTTON)) <= ACTIVE_RANGE_SQ;
    }

    /** One of the Simon Says device's buttons (the 4x4 grid or its start button). */
    public static boolean isDeviceButton(BlockPos pos) {
        return pos != null && (START_BUTTON.equals(pos) || GRID_BUTTONS.contains(pos));
    }

    /** Full Block "Ignore Useless Blocks" dynamic rule (fullblock-ignore-1130), read from this tracker and never a second
     *  one: true while the device is being tracked (in range, Simon Says on). */
    public static boolean fullBoxTracking() { return wasActive; }

    /** Changes whenever the buttons that still need a click change: the recorded sequence, how far it is clicked, or
     *  whether the attempt has started. */
    public static int fullBoxKey() {
        return 31 * (31 * clickInOrder.hashCode() + clickNeeded) + (totalClicksThisAttempt == 0 ? 1 : 0);
    }

    /** The buttons that still need a click: the start button before the attempt's first click, then every button of
     *  the shown sequence from the next click on, in order. A clicked button drops out. */
    public static void fullBoxNeeded(java.util.function.LongConsumer out) {
        if (clickInOrder.isEmpty()) {
            if (totalClicksThisAttempt == 0) out.accept(START_BUTTON.asLong());
            return;
        }
        for (int i = clickNeeded; i < clickInOrder.size(); i++) out.accept(clickInOrder.get(i).west().asLong());
    }

    /** For SimonSaysMisclickMixin (Prevent Misclicks): blocks a click on a grid button that is not the next needed; shift overrides, the start button and an untracked device are never blocked. */
    public static boolean shouldBlockClick(BlockPos pos, boolean shiftDown) {
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isPreventMisclicksEnabled() || !wasActive || shiftDown) return false;
        if (!GRID_BUTTONS.contains(pos)) return false;
        // No known sequence (a missed reveal or misread skip) means no opinion; otherwise every click would be blocked.
        if (clickInOrder.isEmpty()) return false;
        boolean block = clickNeeded >= clickInOrder.size() || !pos.equals(clickInOrder.get(clickNeeded).west());
        // After a skip attempt the first light may be the round the skip already satisfied, so the second is let through
        // until the first click lands; onButtonPressed then follows whichever was pressed.
        if (block && clickNeeded == 0 && totalClicksThisAttempt == 0 && autoStartClickedThisPhase
                && clickInOrder.size() >= 2 && pos.equals(clickInOrder.get(1).west())) {
            LOGGER.info("[SimonSays] Prevent Misclicks: let the second light {} through - a skip was attempted, the"
                    + " first may be the satisfied round", pos);
            block = false;
        }
        // The mixin returns FAIL silently, so log a blocked bot click.
        if (block && syntheticClickInProgress) {
            LOGGER.warn("[SimonSays] Prevent Misclicks BLOCKED this mod's own synthetic click on {} "
                            + "(clickNeeded={} clickInOrder.size={}).", pos, clickNeeded, clickInOrder.size());
        }
        return block;
    }

    /** For SimonSaysMisclickMixin: called for every real useItemOn attempt; logs the gap between real start-button attempts and ignores synthetic clicks. */
    public static void onRealBlockInteractAttempt(BlockPos pos) {
        if (syntheticClickInProgress || !pos.equals(START_BUTTON)) return;
        long now = System.currentTimeMillis();
        if (lastStartButtonPressAtMs > 0) {
            verboseLog("[SimonSays] Real start-button click attempt - {}ms since previous.", now - lastStartButtonPressAtMs);
        } else {
            verboseLog("[SimonSays] Real start-button click attempt (first this attempt).");
        }
        lastStartButtonPressAtMs = now;
        noteStartButtonClick(now, "real click");
        // One press is not a skip attempt; a skip needs rapid repeats.
        realStartButtonPressCountThisPhase++;
        if (realStartButtonPressCountThisPhase >= 2) {
            autoStartClickedThisPhase = true;
        }
    }

    // Chat

    private static void onChatMessage(Component message) {
        String raw = com.killer560.hub.util.ChatObserver.raw(message);
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();

        if (cfg.isDiagnosticLoggingEnabled() && raw.toLowerCase(Locale.ROOT).contains("simon says")) {
            LOGGER.info("[SimonSays] Chat line mentioning Simon Says: \"{}\"", raw);
        }

        // The Goldor trigger is in ChatObserver (see register); party progress stays here because it matches anywhere in the line and must not see this mod's own "SS n/5" messages.

        if (!cfg.isPartyProgressTrackerEnabled() || !raw.contains("SS ")) {
            return; // both patterns need "SS "; this runs on every chat and action bar line
        }
        Matcher m = PROGRESS_PATTERN.matcher(raw);
        String sender;
        int progress;
        int total;
        try {
            if (m.find()) {
                sender = m.group(1);
                progress = Integer.parseInt(m.group(2));
                total = Integer.parseInt(m.group(3));
            } else {
                Matcher simple = PROGRESS_PATTERN_SIMPLE.matcher(raw);
                if (!simple.find()) return;
                sender = raw.length() > 20 ? raw.substring(0, 20).trim() : raw.trim();
                progress = Integer.parseInt(simple.group(1));
                total = Integer.parseInt(simple.group(2));
            }
        } catch (RuntimeException e) {
            // A throw on a raw packet listener disconnects, so do not rely on the regex bounds alone.
            return;
        }
        if (!DungeonState.isF7OrM7()) {
            return; // a lobby's "SS 3/5" is not a run in progress
        }
        long now = System.currentTimeMillis();
        // Bounded: names are an open set; anything not updated in ten minutes is no longer a run in progress.
        if (partyProgress.size() > 64) {
            long cutoff = now - 600_000L;
            partyProgress.entrySet().removeIf(en -> en.getValue().lastUpdateMs < cutoff);
            if (partyProgress.size() > 64 && !partyProgress.containsKey(sender)) {
                return; // a flood of distinct names inside ten minutes: a party is five, drop the rest
            }
        }
        PartyProgress p = partyProgress.computeIfAbsent(sender, s -> new PartyProgress());
        if (progress <= p.progress || p.total != total) {
            p.startedAtMs = now;
            p.startProgress = progress;
        }
        p.progress = progress;
        p.total = total;
        p.lastUpdateMs = now;
    }

    // Tick: detection, auto-start pacing, auto-solve pacing, trigger bot, announce key

    /** The body turn for a button the reported look does not reach (util/TurnFirst); the camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst();

    private static void tick() {
        if (pendingDone != null && System.currentTimeMillis() - pendingDoneAtMs > 1000) settlePendingDone(pendingDoneAtMs);
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        TURN.tick(client.player); // first, always: a body turned for a click is given back the tick after
        boolean active = cfg.isMachineryOn() && client.player != null && client.level != null && isDeviceInRange(client);

        tickAnnounceKeybind(client, cfg);

        if (!active) {
            if (wasActive) {
                resetSolveState();
                lastStartButtonState = null;
                lastStartButtonPressAtMs = 0L;
                goldorLineSeenThisPhase = false;
                idleSuppressedAfterCompletion = false;
                rotateInProgressTarget = null;
                rotateLastFiredTarget = null;
                autoStartClickedThisPhase = false;
                realStartButtonPressCountThisPhase = 0;
                rememberedFirstButton = null;
            }
            rotateClickFiredFor = null;
            rotateFireReadyFor = null;
            stimQueue.clear();
            momentumCarryYaw = 0f;
            momentumCarryPitch = 0f;
            startClickAnchorMs = 0L;
            breakArmed = false;
            doneByOthers = false;
            blankGridTicks = 0;
            roundVerdictPending = false;
            gridEventsWanted = false;
            gridEvents.clear();
            java.util.Arrays.fill(buttonSeen, null);
            litMask = staleLit = 0;
            wasActive = false;
            return;
        }
        if (!wasActive) {
            // A fresh encounter with the device: one of firstPhase's two trigger points (see resetSolveState); also re-arms Auto Solve's once-per-attempt pacing window.
            firstPhase = true;
            autoSolveArmed = false;
            autoSolveClicksDoneThisAttempt = 0;
            lastBlockedTrackAtMs = 0L;
            autoSolveBlockedMsThisAttempt = 0L;
            autoApproachOverheadEmaMs = APPROACH_OVERHEAD_EMA_SEED_MS;
            lastScheduledDelayMs = 0L;
            wasBlockedByReveal = false;
            lastRoundCompletedAtMs = 0L;
            currentRoundNumber = 1;
            attemptStartRound = 1;
            deviceStartedAtMs = 0L;
            totalClicksThisAttempt = 0;
            resetRevealScale();
            startClickAnchorMs = 0L;
            rotateInProgressTarget = null;
            rotateLastFiredTarget = null;
            autoStartClickedThisPhase = false;
            realStartButtonPressCountThisPhase = 0;
            idleSuppressedAfterCompletion = false;
            rememberedFirstButton = null;
        }
        wasActive = true;

        // First, before detectGridChanges (see consumeFiredRotateClick).
        consumeFiredRotateClick(cfg);
        tickStartButton(client, cfg);

        detectGridChanges(client, cfg);
        tickRoundVerdict();
        tickBreakDetection(client, cfg);
        tickRestartKeybind(client, cfg);
        tickAutoStart(client, cfg);
        tickStartRetry(client, cfg);
        tickAutoSolveAndTriggerBot(client, cfg);
        fireReadyRotateClick(client);
        // A click fired just now is booked in its own tick, so the next one is planned (and aimed) a tick sooner.
        consumeFiredRotateClick(cfg);
    }

    private static void tickAnnounceKeybind(Minecraft client, SimonSaysConfig cfg) {
        if (cfg.getAnnounceKeyCode() == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            announceKeyWasDown = false;
            return;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), cfg.getAnnounceKeyCode());
        // No screen open (typing the bound letter in chat must not send), and F7/M7 only: the key is a party message.
        if (down && !announceKeyWasDown && McCompat.screen(client) == null && cfg.isEnabled()
                && DungeonState.isF7OrM7()) {
            if (client.player != null) {
                com.killer560.hub.util.OutgoingChat.command("pc " + cfg.getResetMessageText());
            }
        }
        announceKeyWasDown = down;
    }

    /** Time of the last reset party-chat line sent by "Auto Message" (see maybeAutoAnnounceReset). */
    private static long lastResetAnnounceAtMs = 0L;
    // Test hooks: reset lines sent, and start presses that were not announced (a skip, no grid click yet).
    private static volatile int resetAnnounces = 0;
    private static volatile int resetAnnouncesSkipped = 0;

    public static int resetAnnounces() { return resetAnnounces; }

    public static int resetAnnouncesSkipped() { return resetAnnouncesSkipped; }

    private static void maybeAutoAnnounceReset(Minecraft client, SimonSaysConfig cfg) {
        long now = System.currentTimeMillis();
        if (now - lastResetAnnounceAtMs < 5_000L) return;
        if (cfg.isAutoSendResetMessage() && client.player != null) {
            lastResetAnnounceAtMs = now;
            resetAnnounces++;
            com.killer560.hub.util.OutgoingChat.command("pc " + cfg.getResetMessageText());
        }
    }

    /** The sim's fresh device or Restart button: the solver forgets the attempt (rounds, clicks, reveal memory) like a real
     *  start press. */
    public static void resetForSimRestart() {
        if (autoStartRunning) return; // Goldor's line, just before, already reset all this and began Auto Start
        resetSolveState();
        firstPhase = true;
        autoSolveArmed = false;
        roundVerdictPending = false;
        // The fresh device goes blank: a restart, not a break.
        breakArmed = false;
        doneByOthers = false;
        blankGridTicks = 0;
        resetForNextAttempt();
    }

    private static void resetSolveState() {
        clickInOrder.clear();
        clickNeeded = 0;
        skipDropped = false;
        skipDroppedLantern = null;
        // Does NOT touch firstPhase: this also runs on the per-round grid reset, and the reveal-order quirk applies to round 1 only.
        // firstPhase is set only on entering device range and on a start-button press.
        lastLanternChangeTick = -1;
        lastGridStates.clear();
        autoStartRunning = false;
        autoStartIsRestart = false;
        autoStartClicksSent = 0;
        autoStartTicksUntilNextClick = 0;
        // Does NOT touch autoSolveArmed/autoSolveClicksDoneThisAttempt either: one Target +/- Variance window spans all rounds,
        // reset only at firstPhase's two trigger points.
        lastAutoClickedPos = null;
        lastTriggerBotTarget = null;
        triggerAimTarget = null;
        // An approach in progress aims at a stale button once the round resets.
        rotateInProgressTarget = null;
        rotateFireNotBeforeMs = 0L;
        autoSolveStallTarget = null;
    }

    /** Start-button press edge: firstPhase's other trigger point (the attempt restarts, so the reveal-order quirk applies again). Also fires "Auto Message". */
    private static void tickStartButton(Minecraft client, SimonSaysConfig cfg) {
        BlockState now = client.level.getBlockState(START_BUTTON);
        BlockState old = lastStartButtonState;
        lastStartButtonState = now;
        if (old == null) return;
        boolean nowPowered = now.is(Blocks.STONE_BUTTON) && now.getValue(BlockStateProperties.POWERED);
        boolean oldPowered = old.is(Blocks.STONE_BUTTON) && old.getValue(BlockStateProperties.POWERED);
        if (nowPowered && !oldPowered) {
            // Auto Start's own first click powers this button; resetting here would end its burst after one click.
            if (autoStartRunning) return;
            // This edge only catches the first click of a burst (the button stays powered); click timing is in onRealBlockInteractAttempt.
            // A skip is a burst of start presses before any grid click: not a reset to announce.
            boolean hadProgress = totalClicksThisAttempt > 0 || !clickInOrder.isEmpty();
            resetSolveState();
            // A new attempt's lanterns are not a fifth round: drop a round-4 verdict still waiting.
            roundVerdictPending = false;
            firstPhase = true;
            autoSolveArmed = false;
            autoSolveClicksDoneThisAttempt = 0;
            lastBlockedTrackAtMs = 0L;
            autoSolveBlockedMsThisAttempt = 0L;
            autoApproachOverheadEmaMs = APPROACH_OVERHEAD_EMA_SEED_MS;
            lastScheduledDelayMs = 0L;
            wasBlockedByReveal = false;
            lastRoundCompletedAtMs = 0L;
            currentRoundNumber = 1;
            attemptStartRound = 1;
            deviceStartedAtMs = 0L;
            totalClicksThisAttempt = 0;
            resetRevealScale();
            rotateInProgressTarget = null;
            rotateLastFiredTarget = null;
            // Does NOT reset autoStartClickedThisPhase/realStartButtonPressCountThisPhase (unlike the other two reset points):
            // this edge is the burst's first click, and clearing would wipe its contribution to skip detection.
            idleSuppressedAfterCompletion = false;
            rememberedFirstButton = null;
            if (hadProgress) {
                maybeAutoAnnounceReset(client, cfg);
            } else {
                resetAnnouncesSkipped++;
            }
        }
    }

    /** A lantern going lit to dark records the next step; a button turning powered advances progress. Round-1 reveal quirk: size 2 reverses; size 3 drops the middle, or the first when a skip landed (the first is the round the skip satisfied). */
    private static void detectGridChanges(Minecraft client, SimonSaysConfig cfg) {
        // The server's own changes first, in the order they came: a backlog applied in one frame loses nothing.
        gridEventsWanted = true;
        gridTick++;
        for (GridEvent e; (e = gridEvents.pollFirst()) != null; ) {
            lastGridStates.put(e.pos(), e.now());
            if (e.pos().getX() == LANTERN_X) {
                lanternChanged(e.pos(), e.old(), e.now(), cfg);
            } else {
                buttonSeen[buttonIndex(e.pos())] = e.now();
                buttonChanged(e.pos(), e.old(), e.now(), cfg, client);
                gridResetEdge(cfg, buttonAirSeen());
            }
        }
        // The poll stays as a net for a change that came some other way.
        for (BlockPos pos : GRID_LANTERNS) {
            BlockState now = client.level.getBlockState(pos);
            BlockState old = lastGridStates.put(pos, now);
            if (old != null) {
                lanternChanged(pos, old, now, cfg);
            }
        }
        int stoneButtonCount = 0;
        for (BlockPos pos : GRID_BUTTONS) {
            BlockState now = client.level.getBlockState(pos);
            BlockState old = lastGridStates.put(pos, now);
            buttonSeen[buttonIndex(pos)] = now;
            if (now.is(Blocks.STONE_BUTTON)) {
                stoneButtonCount++;
            }
            if (old != null) {
                buttonChanged(pos, old, now, cfg, client);
            }
        }
        settleAndReset(cfg, stoneButtonCount, buttonAirSeen());
    }

    private static final int LANTERN_X = 111;

    /** Called by SimonSaysGridMixin for every block the server sets, before it is applied; cheap for every other block. */
    public static void onServerBlock(net.minecraft.client.multiplayer.ClientLevel level, BlockPos pos, BlockState now) {
        int x = pos.getX();
        if (!gridEventsWanted || (x != LANTERN_X && x != LANTERN_X - 1)) {
            return;
        }
        int y = pos.getY();
        int z = pos.getZ();
        BlockState old;
        if (y < 120 || y > 123 || z < 92 || z > 95 || (old = level.getBlockState(pos)) == now) {
            return;
        }
        if (gridEvents.size() >= 256) {
            gridEvents.pollFirst();
        }
        gridEvents.addLast(new GridEvent(pos.immutable(), old, now));
    }

    private static int buttonIndex(BlockPos pos) {
        return (pos.getY() - 120) * 4 + (pos.getZ() - 92);
    }

    private static int buttonAirSeen() {
        int n = 0;
        for (BlockState s : buttonSeen) {
            if (s != null && s.isAir()) {
                n++;
            }
        }
        return n;
    }

    private static void buttonChanged(BlockPos pos, BlockState old, BlockState now, SimonSaysConfig cfg, Minecraft client) {
        boolean nowPowered = now.is(Blocks.STONE_BUTTON) && now.getValue(BlockStateProperties.POWERED);
        boolean oldPowered = old.is(Blocks.STONE_BUTTON) && old.getValue(BlockStateProperties.POWERED);
        if (nowPowered && !oldPowered) {
            onButtonPressed(pos, cfg, client);
        }
    }

    private static void lanternChanged(BlockPos pos, BlockState old, BlockState now, SimonSaysConfig cfg) {
        int bit = 1 << buttonIndex(pos);
        if (now.is(Blocks.SEA_LANTERN) && old.is(Blocks.OBSIDIAN)) {
            // A skip whose reset reached the server after the first show began: that show was cut, the grid stayed dark, and
            // the device now shows round 1 of a new pattern (which may start on the same lamp, so that one is recorded anew
            // when it goes out). A landed skip lights its next lamp in the tick the first goes out.
            if (firstPhase && clickNeeded == 0 && autoStartClickedThisPhase && !skipDropped
                    && clickInOrder.size() == 1 && gridTick - lastRecordedTick >= CUT_SHOW_DARK_TICKS) {
                LOGGER.info("[SimonSays] Skip did not land: the first show's light {} was cut {} ticks before {} lit - the"
                        + " device restarted at round 1, the cut light is not a step", clickInOrder.get(0), gridTick - lastRecordedTick, pos);
                clickInOrder.clear();
                skipCutShows++;
                updateRememberedFirstButton(pos);
            }
            litMask |= bit;
            litTick[buttonIndex(pos)] = gridTick;
            staleLit &= ~bit;
        } else if (now.is(Blocks.OBSIDIAN) && old.is(Blocks.SEA_LANTERN)) {
            litMask &= ~bit;
            if ((staleLit & bit) != 0) {
                staleLit &= ~bit;
                staleDarkSkipped++;
                LOGGER.info("[SimonSays] {} went dark after the grid reset but lit before it - the old show's, not a step", pos);
                return;
            }
        }
        {
            if (now.is(Blocks.SEA_LANTERN) && old.is(Blocks.OBSIDIAN) && clickInOrder.contains(pos) && firstPhase
                    && clickNeeded == 0 && autoStartClickedThisPhase && !skipDropped && clickInOrder.size() >= 2) {
                // A recorded lantern lighting again before any click after a skip attempt is the device replaying from the top:
                // the skip landed, so drop the first light now rather than waiting for a third that may come after the reveal settles.
                BlockPos dropped = clickInOrder.remove(0);
                skipDropped = true;
                skipDroppedLantern = dropped.immutable();
                skipRelightDrops++;
                updateRememberedFirstButton(clickInOrder.get(0));
                LOGGER.info("[SimonSays] Skip: {} lit again before any click after a skip attempt - the skip landed;"
                        + " dropped the first light {}, next is {}", pos, dropped, clickInOrder.get(0));
            }
            // A light already recorded showing after the dropped one lit again proves a replay from the top: the dropped
            // light, recorded again as its relight ended, is then not a step. With no such light it is one (a new pattern
            // can hold the old first light further on).
            if (now.is(Blocks.SEA_LANTERN) && old.is(Blocks.OBSIDIAN) && firstPhase && clickNeeded == 0 && skipDropped
                    && !pos.equals(skipDroppedLantern) && clickInOrder.contains(pos)) {
                clickInOrder.remove(skipDroppedLantern);
            }
            if (now.is(Blocks.OBSIDIAN) && old.is(Blocks.SEA_LANTERN) && !clickInOrder.contains(pos)) {
                clickInOrder.add(pos.immutable());
                lastLanternChangeTick = 0;
                lastRecordedTick = gridTick;
                if (clickInOrder.size() >= TerminalLayouts.OLD_SIMON_ROUNDS) {
                    TerminalLayouts.noteSimonRounds(TerminalLayouts.OLD_SIMON_ROUNDS, "a fifth step was revealed");
                }
                if (firstPhase) {
                    if (clickInOrder.size() == 2 && !skipDropped) {
                        // A skip needs the list left in arrival order so the size-3 drop removes the true first; reverse only the ordinary case.
                        if (autoStartClickedThisPhase) {
                            // The second light survives a "drop the first" once a third confirms it: track it tentatively.
                            updateRememberedFirstButton(clickInOrder.get(clickInOrder.size() - 1));
                        } else {
                            java.util.Collections.reverse(clickInOrder);
                            updateRememberedFirstButton(clickInOrder.get(0));
                        }
                    } else if (clickInOrder.size() == 3 && !skipDropped) {
                        // Both cases look identical until start-button clicks are counted: only after a skip attempt drop the first, else the middle.
                        if (autoStartClickedThisPhase) {
                            clickInOrder.remove(0);
                        } else {
                            clickInOrder.remove(clickInOrder.size() - 2);
                        }
                        // Definitive answer once the third light resolves which survives; may correct the tentative guess.
                        updateRememberedFirstButton(clickInOrder.get(0));
                    }
                }
                if (cfg.isDiagnosticLoggingEnabled()) {
                    LOGGER.info("[SimonSays] Recorded step {} at {}", clickInOrder.size(), pos);
                }
            }
        }

    }

    private static void settleAndReset(SimonSaysConfig cfg, int stoneButtonCount, int airCount) {
        // Counts every round (isStillRevealing gates Auto Solve on it); only the firstPhase clear below is round-1 only.
        // 10 ticks after the last lantern change with the grid back to buttons, the reveal quirk is over for this device.
        if (lastLanternChangeTick >= 0) {
            lastLanternChangeTick++;
        }
        if (firstPhase && lastLanternChangeTick > 10 && stoneButtonCount > 8) {
            firstPhase = false;
            // A single-step round 1 never reaches size 2, so the lone recorded light is the first button.
            if (rememberedFirstButton == null && !clickInOrder.isEmpty()) {
                updateRememberedFirstButton(clickInOrder.get(0));
            }
            if (cfg.isDiagnosticLoggingEnabled()) {
                LOGGER.info("[SimonSays] Reveal flash settled - firstPhase quirk correction now off for this device.");
            }
        }
        gridResetEdge(cfg, airCount);
    }

    private static void gridResetEdge(SimonSaysConfig cfg, int airCount) {
        boolean gridReset = airCount > 8;
        // Edge-triggered: resetSolveState() clears lastGridStates, so running it every tick while 8+ slots read as air would wipe the old state before a transition could be compared.
        // No Auto Message here: the device blanks its grid between every round; the start-button press (tickStartButton) is the real reset signal.
        if (gridReset && !wasGridReset) {
            // The grid blanks after a press only when the device took the round: it runs.
            if (startWatchPressed && startWatchTicks >= 0) {
                startWatchTicks = -1;
                startRetries = 0;
            }
            if (cfg.isDiagnosticLoggingEnabled()) {
                LOGGER.info("[SimonSays] Grid reset detected ({} air blocks).", airCount);
            }
            // The grid is first read (blank) on walking up: that must not end a burst Goldor's line already began.
            boolean burst = autoStartRunning, burstRestart = autoStartIsRestart;
            int burstSent = autoStartClicksSent, burstWait = autoStartTicksUntilNextClick;
            resetSolveState();
            if (burst) {
                autoStartRunning = true;
                autoStartIsRestart = burstRestart;
                autoStartClicksSent = burstSent;
                autoStartTicksUntilNextClick = burstWait;
            }
            staleLit = 0;
            for (int i = 0; i < 16; i++) {
                if ((litMask & 1 << i) != 0 && gridTick - litTick[i] >= 3) {
                    staleLit |= 1 << i;
                }
            }
            // totalClicksThisAttempt is 0 only when no click of this attempt ever landed: a fresh-attempt boundary (first
            // encounter, after a completion, or an abandoned retry), not a between-round reset. Whole-device completion
            // alone does not re-arm firstPhase for an abandoned retry.
            if (totalClicksThisAttempt == 0) {
                firstPhase = true;
                // idleSuppressedAfterCompletion is not cleared here (this fires right after completion, before any light
                // reveals); updateRememberedFirstButton lifts it once a real button is known. Clear the stale remembered button.
                rememberedFirstButton = null;
                // Also re-arm the pacing state, or a retry inherits the failed attempt's expired deadline and every click gets a 0 ms window.
                autoSolveArmed = false;
                autoSolveClicksDoneThisAttempt = 0;
                lastBlockedTrackAtMs = 0L;
                autoSolveBlockedMsThisAttempt = 0L;
                autoApproachOverheadEmaMs = APPROACH_OVERHEAD_EMA_SEED_MS;
                lastScheduledDelayMs = 0L;
                wasBlockedByReveal = false;
                lastRoundCompletedAtMs = 0L;
                currentRoundNumber = 1;
                attemptStartRound = 1;
                deviceStartedAtMs = 0L;
                resetRevealScale();
            }
        }
        wasGridReset = gridReset;
    }

    /** Updates idle's remembered first button and lifts {@link #idleSuppressedAfterCompletion}: the one point a real button becomes known for a new attempt. */
    private static void updateRememberedFirstButton(BlockPos lanternPos) {
        BlockPos button = lanternPos.west();
        if (!button.equals(rememberedFirstButton)) {
            verboseLog("[SimonSays][RotateFrame] rememberedFirstButton updated: {} -> {}", rememberedFirstButton, button);
            rememberedFirstButton = button;
        }
        idleSuppressedAfterCompletion = false;
    }

    /** True within 10 ticks of the last lantern reveal of the current round (any round); gates Auto Solve so it never clicks mid-reveal. */
    private static boolean isStillRevealing() { return lastLanternChangeTick >= 0 && lastLanternChangeTick <= 10; }

    private static void onButtonPressed(BlockPos buttonPos, SimonSaysConfig cfg, Minecraft client) {
        startWatchPressed = true;
        if (startWatchTicks > 0) startWatchTicks = 0;
        // Server-confirmation latency of this mod's synthetic click (fire to this tick-polled edge, up to ~50 ms of poll delay).
        if (buttonPos.equals(diagPendingConfirmButton)) {
            long confirmedAtMs = System.currentTimeMillis();
            long latencyMs = confirmedAtMs - diagPendingConfirmFiredAtMs;
            verboseLog("[SimonSays] Click on {} server-confirmed {}ms after fire ({} fire(s), {}ms since first fire).",
                    buttonPos, latencyMs, diagPendingConfirmFires, confirmedAtMs - diagPendingConfirmFirstFiredAtMs);
            diagPendingConfirmButton = null;
        }
        BlockPos lanternPos = buttonPos.east();
        int index = clickInOrder.indexOf(lanternPos);
        if (index < 0) {
            // A press the device took on a light the mod did not have means the mod misread this reveal. It counts as a click
            // and ends the first reveal's corrections, so the next round is recorded fresh instead of getting round 1's reverse/drop.
            totalClicksThisAttempt++;
            unknownPresses++;
            if (deviceStartedAtMs == 0L) {
                deviceStartedAtMs = System.currentTimeMillis();
            }
            if (firstPhase) {
                firstPhase = false;
            }
            LOGGER.info("[SimonSays] Press on {} that the recorded sequence {} does not hold (override) - the next reveal"
                    + " is read fresh", buttonPos, clickInOrder);
            return;
        }
        if (index > clickNeeded) {
            LOGGER.info("[SimonSays] Press on step {} while step {} was next - following the press ({} skipped)",
                    index + 1, clickNeeded + 1, index - clickNeeded);
        }
        clickNeeded = index + 1;
        totalClicksThisAttempt++;
        if (deviceStartedAtMs == 0L) {
            deviceStartedAtMs = System.currentTimeMillis();
        }
        if (clickNeeded >= clickInOrder.size()) {
            // Marks when this round's last click landed, so the next round becoming clickable can measure the gap.
            lastRoundCompletedAtMs = System.currentTimeMillis();
            // Whole-device completion is judged by the round number (clickInOrder.size() is the round, so a skip is covered), never a click total.
            // The device is 5 or 4 rounds (TerminalLayouts); which one comes from a fifth step being revealed, or the device
            // completing right after round 4 ("completed a device!" line, or no fifth round within ROUND_VERDICT_TIMEOUT_TICKS).
            // Round 4 is checked even on a server believed to run 5 rounds (a finished 4-round device would read as a break).
            // The "SS 4/5" announce still goes out at once then (expectFive); only the decision waits.
            boolean wholeDeviceCompleted = false;
            boolean awaitRoundVerdict = false;
            boolean expectFive = false;
            int roundsDone = clickInOrder.size();
            if (roundsDone >= TerminalLayouts.OLD_SIMON_ROUNDS) {
                wholeDeviceCompleted = true;
            } else if (roundsDone == TerminalLayouts.NEW_SIMON_ROUNDS) {
                if (TerminalLayouts.simonRounds() == TerminalLayouts.NEW_SIMON_ROUNDS && TerminalLayouts.simonRoundsSeen()) {
                    wholeDeviceCompleted = true;
                } else if (System.currentTimeMillis() - deviceCompleteLineAtMs <= DEVICE_LINE_MATCH_MS) {
                    TerminalLayouts.noteSimonRounds(TerminalLayouts.NEW_SIMON_ROUNDS,
                            "\"completed a device!\" arrived with round 4's last click");
                    wholeDeviceCompleted = true;
                } else {
                    awaitRoundVerdict = true;
                    expectFive = TerminalLayouts.simonRounds() == TerminalLayouts.OLD_SIMON_ROUNDS;
                }
            }
            // "pc SS n/total" goes out on the last click of a round, after the round count was decided above. While a round-4
            // verdict is pending the total is unknown, so the announce waits (tickRoundVerdict / settleRoundVerdictAsFour).
            roundVerdictAnnounce = cfg.isAnnounceProgress() && awaitRoundVerdict && !expectFive;
            if (cfg.isAnnounceProgress() && client.player != null && (!awaitRoundVerdict || expectFive)) {
                com.killer560.hub.util.OutgoingChat.command("pc SS " + roundsDone + "/" + TerminalLayouts.simonRounds());
            }
            if (wholeDeviceCompleted && client.player != null) {
                announceWholeDeviceCompleted(System.currentTimeMillis());
            }
            // Stim: the round just seen, captured before resetSolveState clears it; not after the last round, nor after a
            // round 4 that is probably the last.
            if (!wholeDeviceCompleted && !(awaitRoundVerdict && !expectFive) && rotateActive(cfg) && cfg.isAutoSolveStim()) {
                armStim(cfg);
            } else {
                stimQueue.clear();
            }
            resetSolveState();
            firstPhase = false;
            if (wholeDeviceCompleted) {
                resetForNextAttempt();
            }
            if (awaitRoundVerdict) {
                // Round count not seen yet: hold the whole-device decision and break detection (see tickRoundVerdict).
                roundVerdictPending = true;
                roundVerdictTicks = 0;
                roundVerdictCompletedAtMs = System.currentTimeMillis();
            }
            // Idle-look does not retarget the start button here: a switch mid-ease would splice two eases into a bent path.
            rotateInProgressTarget = null;
        }
    }

    /** Queues every button of the round that just ended, first to last in the order they were clicked, then the round's
     *  first button again (the next round starts there). Look only: nothing here ever clicks. */
    private static void armStim(SimonSaysConfig cfg) {
        stimQueue.clear();
        stimIndex = 0;
        stimDwellTicks = 0f;
        int size = clickInOrder.size();
        if (size == 0) return;
        for (int i = 0; i < size; i++) {
            stimQueue.add(clickInOrder.get(i).west().immutable());
        }
        BlockPos first = clickInOrder.get(0).west().immutable();
        if (!stimQueue.get(stimQueue.size() - 1).equals(first)) {
            stimQueue.add(first);
        }
        stimArmedAtMs = System.currentTimeMillis();
        stimRehearsalsStarted++;
        stimButtonsQueued += stimQueue.size();
        verboseLog("[SimonSays][Stim] Rehearsing {} button(s) of round {}: {}", stimQueue.size(), size, stimQueue);
    }

    // Auto-start - real trigger + settings

    /** The whole device is done: idle look / break detection stand down, and the completion message (Terminal Timers'
     *  Simon Says time) goes out once the completion line has ended the time. {@code completedAtMs} is when the last
     *  click landed. */
    private static void announceWholeDeviceCompleted(long completedAtMs) {
        long startedAt = deviceStartedAtMs;
        long anchor = startClickAnchorMs;
        boolean fromS1 = anchoredOnS1;
        long blocked = autoSolveBlockedMsThisAttempt;
        String transitions = attemptTransitionsLog.length() == 0 ? "none" : attemptTransitionsLog.toString();
        // Every planned click went as soon as it could: a time over the target was the fastest possible, not a miss.
        int flatOutTargetMs = attemptPlannedClicks > 0 && attemptFlatOutClicks == attemptPlannedClicks
                ? SimonSaysConfig.getInstance().getClickTimerTargetMs() : 0;
        attemptPlannedClicks = 0;
        pendingDone = endMs -> sendDoneMessage(endMs, startedAt, anchor, fromS1, blocked, transitions, flatOutTargetMs);
        pendingDoneAtMs = completedAtMs;
        pendingDoneClickAtMs = lastAutoClickAtMs >= startedAt && startedAt > 0 ? lastAutoClickAtMs : 0L;
        // The line can be handled just before the press edge is.
        if (ownLineAtMs >= completedAtMs - 500) settlePendingDone(ownLineAtMs);
        // Suppresses idle only after the whole device finishes, not after each round.
        idleSuppressedAfterCompletion = true;
        breakArmed = false; // a finished device goes blank for good - that's not a break
    }

    private static void sendDoneMessage(long endMs, long startedAt, long anchor, boolean fromS1, long blockedMs,
                                        String transitions, int flatOutTargetMs) {
        long deviceTookMs = startedAt > 0 ? endMs - startedAt : 0;
        // -1 if neither S1's start nor a start click was seen (entered range mid-device).
        long fromStartMs = anchor > 0 && anchor <= endMs ? endMs - anchor : -1L;
        LOGGER.info("[SimonSays] Whole device completed in {} ms from {}, {} ms from first grid click ({} ms of that was real reveal/transition delay; transitions {}; {} rounds).",
                fromStartMs, fromS1 ? "S1 start" : "first start-button click", deviceTookMs, blockedMs, transitions,
                TerminalLayouts.simonRounds());
        boolean outOfReach = flatOutTargetMs > 0 && fromStartMs - flatOutTargetMs > 150;
        if (outOfReach) {
            LOGGER.info("[SimonSays] Timer Target {} ms was out of reach: every click went as soon as the device allowed.", flatOutTargetMs);
        }
        // Client-side only. The reveal delay is shown only when Auto Solve's Target/Variance mode measured one.
        if (!(com.killer560.hub.modules.Modules.installed("splittimers")
                && com.killer560.hub.splittimers.TerminalTimersConfig.getInstance().isSimonSaysTime())) {
            // Terminal Timers' switch is off; the log line above still records it.
        } else if (fromStartMs >= 0) {
            com.killer560.hub.util.ModChat.send("Simon Says",
                    com.killer560.hub.util.ModChat.text("Whole device solved in "),
                    com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", fromStartMs / 1000.0)),
                    com.killer560.hub.util.ModChat.dim(fromS1 ? " from S1 start (" : " from start click ("),
                    com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", deviceTookMs / 1000.0)),
                    com.killer560.hub.util.ModChat.dim(" from first grid click, "),
                    com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", blockedMs / 1000.0)),
                    com.killer560.hub.util.ModChat.dim(" reveal delay)"));
            if (outOfReach) {
                com.killer560.hub.util.ModChat.send("Simon Says",
                        com.killer560.hub.util.ModChat.text("Timer Target "),
                        com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", flatOutTargetMs / 1000.0)),
                        com.killer560.hub.util.ModChat.dim(" was out of reach: every click went as soon as the device allowed, so this is the fastest it gets here."));
            }
        } else if (blockedMs > 0) {
            com.killer560.hub.util.ModChat.send("Simon Says",
                    com.killer560.hub.util.ModChat.text("Whole device solved in "),
                    com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", deviceTookMs / 1000.0)),
                    com.killer560.hub.util.ModChat.dim(" ("),
                    com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", blockedMs / 1000.0)),
                    com.killer560.hub.util.ModChat.dim(" reveal delay)"));
        } else {
            com.killer560.hub.util.ModChat.send("Simon Says",
                    com.killer560.hub.util.ModChat.text("Whole device solved in "),
                    com.killer560.hub.util.ModChat.value(String.format(Locale.US, "%.2fs", deviceTookMs / 1000.0)));
        }
    }

    /** Per-attempt bookkeeping after a whole device completes, so the next attempt starts clean. */
    private static void resetForNextAttempt() {
        // A new attempt follows a completion without leaving range or pressing start, so re-arm firstPhase and the per-attempt
        // bookkeeping like a fresh encounter (tick()'s entered-range branch). Runs after onButtonPressed's firstPhase=false.
        // idleSuppressedAfterCompletion and rememberedFirstButton are idle-look state and survive until the next reveal.
        firstPhase = true;
        autoSolveArmed = false;
        autoSolveClicksDoneThisAttempt = 0;
        lastBlockedTrackAtMs = 0L;
        autoSolveBlockedMsThisAttempt = 0L;
        autoApproachOverheadEmaMs = APPROACH_OVERHEAD_EMA_SEED_MS;
        lastScheduledDelayMs = 0L;
        wasBlockedByReveal = false;
        lastRoundCompletedAtMs = 0L;
        currentRoundNumber = 1;
        attemptStartRound = 1;
        deviceStartedAtMs = 0L;
        totalClicksThisAttempt = 0;
        resetRevealScale();
        startClickAnchorMs = 0L;
        autoStartClickedThisPhase = false;
        realStartButtonPressCountThisPhase = 0;
    }

    /** Settles a round-4 verdict (see awaitRoundVerdict in onButtonPressed) every tick: a fifth step means 5 rounds; the "completed a device!" line or {@link #ROUND_VERDICT_TIMEOUT_TICKS} without one means 4. */
    private static void tickRoundVerdict() {
        if (!roundVerdictPending) {
            roundVerdictAnnounce = false; // a verdict dropped without an answer (new attempt, left range) says nothing
            return;
        }
        if (!clickInOrder.isEmpty()) {
            roundVerdictPending = false;
            TerminalLayouts.noteSimonRounds(TerminalLayouts.OLD_SIMON_ROUNDS, "a fifth round was revealed");
            sendHeldRoundFourAnnounce();
            return;
        }
        if (++roundVerdictTicks >= ROUND_VERDICT_TIMEOUT_TICKS) {
            settleRoundVerdictAsFour("no fifth round lit within " + ROUND_VERDICT_TIMEOUT_TICKS + " ticks of round 4");
        }
    }

    private static void sendHeldRoundFourAnnounce() {
        Minecraft client = Minecraft.getInstance();
        if (roundVerdictAnnounce && client.player != null) {
            com.killer560.hub.util.OutgoingChat.command("pc SS " + TerminalLayouts.NEW_SIMON_ROUNDS + "/" + TerminalLayouts.simonRounds());
        }
        roundVerdictAnnounce = false;
    }

    private static void settleRoundVerdictAsFour(String why) {
        roundVerdictPending = false;
        TerminalLayouts.noteSimonRounds(TerminalLayouts.NEW_SIMON_ROUNDS, why);
        sendHeldRoundFourAnnounce();
        if (Minecraft.getInstance().player != null) {
            announceWholeDeviceCompleted(roundVerdictCompletedAtMs);
        }
        resetForNextAttempt();
    }

    /** ChatObserver: any player's "completed a device!" line while at the Simon Says device. */
    private static void onDeviceCompleteLine() {
        if (!wasActive) return;
        deviceCompleteLineAtMs = System.currentTimeMillis();
        if (totalClicksThisAttempt == 0) {
            doneByOthers = true;
            breakArmed = false;
        }
        if (roundVerdictPending) {
            settleRoundVerdictAsFour("\"completed a device!\" right after round 4");
        }
    }

    private static boolean anyLanternLit(Minecraft client) {
        for (BlockPos lantern : GRID_LANTERNS) {
            if (client.level.getBlockState(lantern).is(Blocks.SEA_LANTERN)) return true; // an unloaded grid is not a lit one
        }
        return false;
    }

    private static boolean allButtonsGone(Minecraft client) {
        for (BlockPos button : GRID_BUTTONS) {
            if (!client.level.getBlockState(button).isAir()) return false;
        }
        return true;
    }

    /** "SS broke" detection - see {@link #BREAK_CONFIRM_TICKS}. Restarts it when Auto Restart SS is on. */
    private static void tickBreakDetection(Minecraft client, SimonSaysConfig cfg) {
        if (com.killer560.hub.fastleap.Floor7Tracker.beforeGoldor()) { // a lit lantern in P1/P2 is not the device running
            breakArmed = false;
            blankGridTicks = 0;
            return;
        }
        if (anyLanternLit(client)) {
            breakArmed = !doneByOthers;
            blankGridTicks = 0;
            return;
        }
        doneByOthers = false; // the finished device went blank; the next attempt arms normally
        boolean allButtonsGone = allButtonsGone(client);
        // A blank grid while a round-4 verdict is pending is the device possibly having ENDED (4-round layout),
        // not a break - tickRoundVerdict settles it first.
        if (!breakArmed || autoStartRunning || !allButtonsGone || roundVerdictPending) {
            blankGridTicks = 0;
            return;
        }
        if (++blankGridTicks < BREAK_CONFIRM_TICKS) return;
        breakArmed = false;
        blankGridTicks = 0;
        LOGGER.warn("[SimonSays] Device BROKE - no lit lantern and no buttons for {} ticks (round {}, {} of {} steps clicked, "
                        + "{} clicks this attempt). Auto Restart SS={}.", BREAK_CONFIRM_TICKS, currentRoundNumber, clickNeeded,
                clickInOrder.size(), totalClicksThisAttempt, cfg.isAutoRestartEnabled());
        if (cfg.isAutoRestartEnabled()) {
            com.killer560.hub.util.ModChat.send("Simon Says", com.killer560.hub.util.ModChat.bad("Device broke"),
                    com.killer560.hub.util.ModChat.text(" - restarting."));
            maybeAutoAnnounceReset(client, cfg);
            beginAutoStart(cfg, "auto restart after break", AUTO_RESTART_SETTLE_TICKS);
        } else {
            com.killer560.hub.util.ModChat.send("Simon Says", com.killer560.hub.util.ModChat.bad("Device broke."));
        }
    }

    /** Manual restart keybind (only while at the device, and not while a menu/chat is open). */
    private static void tickRestartKeybind(Minecraft client, SimonSaysConfig cfg) {
        int key = cfg.getRestartKeyCode();
        // The key is Auto Simon Says's row: with that switch off it must not click.
        if (!(com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && cfg.isAutoSimonSaysEnabled())
                || key == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            restartKeyWasDown = false;
            return;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), key);
        if (down && !restartKeyWasDown && McCompat.screen(client) == null) {
            if (!autoStartRunning) {
                maybeAutoAnnounceReset(client, cfg);
                beginAutoStart(cfg, "manual restart key", 0);
            }
        }
        restartKeyWasDown = down;
    }

    private static void tickAutoStart(Minecraft client, SimonSaysConfig cfg) {
        if (!isWithinAutoAnchor(client)) {
            return; // out of the 2-block anchor: solver only, nothing clicks
        }
        if (!cfg.isAutoSimonSaysEnabled() || (!cfg.isAutoStartEnabled() && !autoStartIsRestart) || !autoStartRunning) return;
        if (autoStartClicksSent >= cfg.getAutoStartClicks()) {
            autoStartRunning = false;
            autoStartIsRestart = false;
            // A grid press already sent means the device runs: the dark gap between rounds is not a stop.
            startWatchTicks = autoSolveClicksDoneThisAttempt > 0 ? -1 : 0;
            startWatchLit = false;
            startWatchPressed = false;
            // Wakes idle once this device's skip burst finishes (grid-center look until a real light exists); no-op if not suppressed.
            idleSuppressedAfterCompletion = false;
            return;
        }
        // A line burst that waited for him to arrive: never in another world, and never onto a device someone already started (a start press resets it).
        if (autoStartClicksSent == 0 && !autoStartIsRestart) {
            boolean otherWorld = System.identityHashCode(client.level) != autoStartLevelId;
            boolean runs = System.currentTimeMillis() - autoStartBegunAtMs > AUTO_START_FRESH_MS
                    && (anyLanternLit(client) || !allButtonsGone(client));
            // One or two such ticks can be a chunk still arriving: hold the press, drop only on the third.
            if (otherWorld || runs && ++autoStartRunsSeenTicks >= 3) {
                LOGGER.info("[SimonSays] Auto Start dropped: Goldor's line is stale (another world, or the device already runs).");
                autoStartRunning = false;
                return;
            }
            if (runs) return;
        }
        // The countdown starts only within interact range (not the 30-block tracking zone), or the first click waits on a large turn; this also lets idle-look pre-aim on the walk up.
        if (rotateActive(cfg) || autoStartIsRestart) {
            // Eye to the block's box, not feet to a point inside it (4.50-to-box reads 5.08-to-center).
            double distSqToStart = com.killer560.hub.util.BlockHits.boxDistanceSq(
                    client.player.getEyePosition(), START_BUTTON);
            boolean tooFar = distSqToStart > REAL_INTERACT_RANGE_SQ;
            if (tooFar != lastAutoStartTooFarLogged) {
                verboseLog("[SimonSays][AutoStart] Interact-range gate {} (distSq={}, need<={}).",
                        tooFar ? "BLOCKING (too far)" : "PASSED (close enough)", String.format(Locale.US, "%.1f", distSqToStart),
                        REAL_INTERACT_RANGE_SQ);
                lastAutoStartTooFarLogged = tooFar;
            }
            if (tooFar) return;
        }
        if (autoStartTicksUntilNextClick > 0) {
            autoStartTicksUntilNextClick--;
            return;
        }
        // Click mode follows Auto Solve's Mode: Rotate turns the camera and fires once the crosshair raycast confirms the
        // button (see applyRotateApproachFrame); No Rotate is the instant aura click. Either lands on the button's center.
        if (rotateActive(cfg)) {
            if (!tickRotateClick(client, START_BUTTON, null)) return;
        } else if (!sendNoRotateInteract(client, START_BUTTON)) {
            // ActionGate held the tick back and nothing was sent: do not book a burst click for it.
            return;
        }
        // Fire time of this click (the frame it fired in, for rotate).
        long autoStartFiredAtMs = rotateActive(cfg) ? rotateClickFiredAtMs : System.currentTimeMillis();
        noteStartButtonClick(autoStartFiredAtMs, "Auto Start");
        autoStartClicksSent++;
        autoStartClickedThisPhase = true;
        // Rotate: the frame side already holds the next click for Delay x 50 ms (rotateFireNotBeforeMs). Aura fires from this
        // tick loop, which decrements-and-returns once per tick, so Delay - 1 here waits exactly Delay ticks.
        autoStartTicksUntilNextClick = rotateActive(cfg) ? 0 : cfg.getAutoStartClickDelayTicks() - 1;
    }

    /** After a burst: a light or a blanked grid after a grid press means the device runs; dark that long means it stopped, and the burst goes again. */
    private static void tickStartRetry(Minecraft client, SimonSaysConfig cfg) {
        if (startWatchTicks < 0 || autoStartRunning) return;
        if (!isWithinAutoAnchor(client) || deviceCompleteLineAtMs > autoStartBegunAtMs) {
            startWatchTicks = -1;
            return;
        }
        if (anyLanternLit(client)) {
            if (startWatchPressed) {
                startWatchTicks = -1;
                startRetries = 0;
            } else {
                startWatchLit = true;
                startWatchTicks = 0;
            }
            return;
        }
        if (++startWatchTicks < (startWatchLit ? START_RETRY_AFTER_LIGHT_TICKS : START_RETRY_TICKS)) return;
        startWatchTicks = -1;
        // Auto Solve off, so no press will tell: buttons up means it runs, round 1 was shown before the burst ended. With it on,
        // its missing press decides (buttons can come back on a device a press reset mid-show).
        if (!cfg.isAutoSolveEnabled() && !allButtonsGone(client)) {
            startRetries = 0;
            return;
        }
        // After a light only Auto Solve's missing press tells a stopped device from his own slow one.
        if (startRetries >= START_RETRIES || startWatchLit && !cfg.isAutoSolveEnabled()) return;
        startRetries++;
        LOGGER.info("[SimonSays] Auto Start again: the device stayed dark after the start presses.");
        beginAutoStart(cfg, "no light after the start presses", 0);
    }

    /** On Goldor's trigger line (see {@link #AUTO_START_TRIGGER_PATTERN}) begin the start-button burst; it only clicks once {@link #tickAutoStart} sees the device in range. */
    private static void beginAutoStart(SimonSaysConfig cfg) { beginAutoStart(cfg, null, 0); }

    /** @param restartReason non-null for Auto Restart SS / Restart Key (runs even with Auto Start off);
     *  @param extraInitialTicks extra wait before the first click (lets a just-broken device settle). */
    private static void beginAutoStart(SimonSaysConfig cfg, String restartReason, int extraInitialTicks) {
        // A retry booked before the switch went off must not press.
        if (!cfg.isAutoSimonSaysEnabled()) return;
        // The Goldor line (or a restart) always starts a new attempt, but tickStartButton's reset is skipped while a burst runs
        // and the grid-reset fallback needs zero landed clicks; reset here what a start-button press resets, before the burst.
        resetSolveState();
        firstPhase = true;
        autoSolveArmed = false;
        autoSolveClicksDoneThisAttempt = 0;
        lastBlockedTrackAtMs = 0L;
        autoSolveBlockedMsThisAttempt = 0L;
        autoApproachOverheadEmaMs = APPROACH_OVERHEAD_EMA_SEED_MS;
        lastScheduledDelayMs = 0L;
        wasBlockedByReveal = false;
        lastRoundCompletedAtMs = 0L;
        currentRoundNumber = 1;
        attemptStartRound = 1;
        deviceStartedAtMs = 0L;
        totalClicksThisAttempt = 0;
        // A new attempt's lanterns are not a fifth round: drop a round-4 verdict still waiting.
        roundVerdictPending = false;
        resetRevealScale();
        startClickAnchorMs = 0L;
        rotateInProgressTarget = null;
        rotateLastFiredTarget = null;
        rotateClickFiredFor = null;
        autoStartClickedThisPhase = false;
        realStartButtonPressCountThisPhase = 0;
        idleSuppressedAfterCompletion = false;
        rememberedFirstButton = null;
        autoStartClicksSent = 0;
        // The first click waits the configured delay too, so the burst is evenly spaced.
        autoStartTicksUntilNextClick = cfg.getAutoStartClickDelayTicks() + Math.max(0, extraInitialTicks);
        autoStartRunning = true;
        autoStartIsRestart = restartReason != null;
        autoStartBegunAtMs = System.currentTimeMillis();
        autoStartLevelId = System.identityHashCode(Minecraft.getInstance().level);
        autoStartRunsSeenTicks = 0;
        breakArmed = false;
        blankGridTicks = 0;
    }

    // Auto-solve (no-rotate) + trigger bot

    /** Logs the state only when it changes. See {@link #lastLoggedAutoSolveState}. */
    private static void logAutoSolveState(java.util.function.Supplier<String> stateSupplier) {
        // Built only with Diagnostic Logging on: this runs every tick inside the anchor and DISPATCH is a String.format.
        if (!SimonSaysConfig.getInstance().isDiagnosticLoggingEnabled()) return;
        String state = stateSupplier.get();
        if (!state.equals(lastLoggedAutoSolveState)) {
            verboseLog("[SimonSays][AutoSolve] {}", state);
            lastLoggedAutoSolveState = state;
        }
    }

    private static void tickAutoSolveAndTriggerBot(Minecraft client, SimonSaysConfig cfg) {
        if (!isWithinAutoAnchor(client)) {
            return; // out of the 2-block anchor: solver only, nothing clicks
        }
        long now = System.currentTimeMillis();
        boolean noStepsPending = clickNeeded >= clickInOrder.size();
        // Every round has a reveal-settle window, not just round 1.
        boolean blockedByReveal = firstPhase || isStillRevealing();

        // Time blocked on a reveal (or between rounds), for the completion message and the per-transition log, whoever clicks.
        // Counted only once the attempt started (deviceStartedAtMs), the same window as deviceTookMs, so it can never exceed it.
        if (lastBlockedTrackAtMs > 0 && deviceStartedAtMs > 0 && (noStepsPending || blockedByReveal)) {
            autoSolveBlockedMsThisAttempt += now - lastBlockedTrackAtMs;
        }
        lastBlockedTrackAtMs = now;
        // Per-transition timing, independent of any automation.
        if (wasBlockedByReveal && !(noStepsPending || blockedByReveal) && lastRoundCompletedAtMs > 0) {
            long transitionMs = now - lastRoundCompletedAtMs;
            learnTransition(clickInOrder.size(), transitionMs);
            lastRoundCompletedAtMs = 0L;
        }
        wasBlockedByReveal = noStepsPending || blockedByReveal;

        if (noStepsPending) {
            logAutoSolveState(() -> "NO_STEPS_PENDING clickNeeded=" + clickNeeded + " clickInOrder.size=" + clickInOrder.size());
            triggerAimTarget = null; // gate closed: the Trigger Bot path must not fire on a stale aim
            return;
        }
        BlockPos nextLantern = clickInOrder.get(clickNeeded);
        BlockPos nextButton = nextLantern.west();
        // Feint (Rotate Mode): reaches toward the NEXT button before correcting back. Only on a round's 2nd-4th click
        // (clickNeeded 1..3) and with a Timer Target over 10.5 s, since it adds settle time; null when the next position is unknown.
        int rotateFeintPeekIndex = clickNeeded + 1;
        boolean rotateFeintEligiblePosition = clickNeeded >= 1 && clickNeeded <= 3
                && cfg.getClickTimerTargetMs() > 10_500;
        BlockPos rotateNextHint = rotateFeintEligiblePosition && rotateFeintPeekIndex < clickInOrder.size()
                ? clickInOrder.get(rotateFeintPeekIndex).west() : null;

        // The round number is clickInOrder.size() once the reveal settles (round N has N steps), so a skip is covered.
        // attemptStartRound is set once per attempt, detected via totalClicksThisAttempt (counts any click source, unlike autoSolveClicksDoneThisAttempt).
        if (clickNeeded == 0) {
            currentRoundNumber = clickInOrder.size();
            if (totalClicksThisAttempt == 0) {
                attemptStartRound = currentRoundNumber;
            }
        }
        // Also gates Trigger Bot: a click in round 1's quirk window could fire on a position about to be reinterpreted.
        if (blockedByReveal) {
            logAutoSolveState(() -> "BLOCKED_BY_REVEAL target=" + nextButton + " firstPhase=" + firstPhase
                    + " isStillRevealing=" + isStillRevealing());
            triggerAimTarget = null;
            return;
        }
        // This and tickAutoStart share rotateInProgressTarget/rotateClickFiredFor via tickRotateClick; wait for Auto Start to finish or each stomps the other's target.
        if (autoStartRunning) {
            logAutoSolveState(() -> "BLOCKED_BY_AUTOSTART target=" + nextButton);
            triggerAimTarget = null;
            return;
        }
        // Config and gating state before dispatch; the changing ms values are a separate line throttled to once a second.
        logAutoSolveState(() -> String.format(Locale.US,
                "DISPATCH target=%s autoSolveEnabled=%b autoSolveRotate=%b autoSolveFixedDelay=%b "
                        + "triggerBotEnabled=%b autoSolveArmed=%b",
                nextButton, cfg.isAutoSolveEnabled(), cfg.isAutoSolveRotate(), cfg.isAutoSolveFixedDelayMode(),
                cfg.isTriggerBotEnabled(), autoSolveArmed));
        if (now - diagLastDispatchTimingLogAtMs >= 1000L) {
            diagLastDispatchTimingLogAtMs = now;
            verboseLog("[SimonSays][AutoSolve] DISPATCH timing target={} now-autoSolveNextClickAtMs={}ms "
                            + "now-lastAutoClickAtMs={}ms deadline in {}ms",
                    nextButton, now - autoSolveNextClickAtMs, now - lastAutoClickAtMs,
                    autoSolveArmed ? autoSolveDeadlineMs - now : -1);
        }

        if (cfg.isAutoSolveEnabled()) {
            triggerAimTarget = null; // Auto Solve owns clicking: Trigger Bot must not also fire from the frame path
            // This block only decides when to start the next click; bookkeeping is in bookAutoSolveClick, with the real clicked button and fire time.
            // Fixed-delay mode is flat ms between clicks; the other mode is the Target/Variance window.
            boolean sameTarget = nextButton.equals(lastAutoClickedPos);
            boolean dueNow;
            if (cfg.isAutoSolveFixedDelayMode()) {
                long minDelayFixed = Math.max(cfg.getAutoSolveFixedDelayMs() + fixedDelayExtraMs, sameTarget ? 300 : 0);
                dueNow = now - lastAutoClickAtMs >= minDelayFixed;
            } else {
                // The window arms on the attempt's first click (bookAutoSolveClick); until then the first click is due at once.
                // sameTarget's 300 ms guard covers a click fired but not yet confirmed: re-click only after it confirms or 300 ms (a lost click).
                long minDelay = sameTarget ? 300 : 0;
                dueNow = (!autoSolveArmed || now >= autoSolveNextClickAtMs) && now - lastAutoClickAtMs >= minDelay;
            }
            if (!dueNow) return;
            if (!cfg.isAutoSolveRotate()) {
                // Book only a click that went out: booking a refused one skips a button and fails the device.
                if (fireInstantClick(client, nextButton)) {
                    bookAutoSolveClick(cfg, nextButton, now);
                }
                return;
            }
            // Rotate mode: starts or continues the turn; the frame side fires once aim is confirmed and the next tick's consumeFiredRotateClick books it.
            tickRotateClick(client, nextButton, rotateNextHint);
            // Stall detector (see autoSolveStallTarget); bookAutoSolveClick clears it when a click lands.
            if (!nextButton.equals(autoSolveStallTarget)) {
                autoSolveStallTarget = nextButton;
                autoSolveStallSinceMs = now;
                autoSolveStallLogged = false;
            } else if (!autoSolveStallLogged && now - autoSolveStallSinceMs > 2000L) {
                LOGGER.warn("[SimonSays] Auto-solve click stalled - due for {}ms on target {} but "
                                + "no rotate click has fired. rotateInProgressTarget={} "
                                + "rotateClickFiredFor={} rotateLastFiredTarget={} autoStartRunning={} "
                                + "blockedByReveal={} rotateEnabled={}.",
                        now - autoSolveStallSinceMs, nextButton, rotateInProgressTarget, rotateClickFiredFor,
                        rotateLastFiredTarget, autoStartRunning, blockedByReveal, cfg.isAutoSolveRotate());
                autoSolveStallLogged = true;
            }
            return;
        }

        if (cfg.isTriggerBotEnabled() && client.hitResult instanceof BlockHitResult blockHit
                && blockHit.getBlockPos().equals(nextButton) && !nextButton.equals(lastTriggerBotTarget)) {
            // The real hitResult only confirms aim (Full Block can enlarge the hitbox); the click lands on the block's center.
            if (!nextButton.equals(triggerAimTarget)) {
                triggerAimTarget = nextButton;
                triggerAimSinceTick = ActionGate.currentTick();
            }
            fireTriggerBotIfDue(client, cfg);
        } else if (!(client.hitResult instanceof BlockHitResult bh) || !bh.getBlockPos().equals(nextButton)) {
            lastTriggerBotTarget = null;
            triggerAimTarget = null;
        }
    }

    /** Clicks the aimed button once it has been under the crosshair for the configured Trigger Bot delay. */
    private static void fireTriggerBotIfDue(Minecraft client, SimonSaysConfig cfg) {
        BlockPos target = triggerAimTarget;
        if (target == null
                || ActionGate.currentTick() - triggerAimSinceTick < ActionGate.delayTicks(cfg.getTriggerBotDelayMs())) {
            return;
        }
        if (!sendNoRotateInteract(client, target)) {
            // ActionGate held the tick back: keep the aim so the button fires on the next allowed tick.
            return;
        }
        lastTriggerBotTarget = target;
        triggerAimTarget = null;
    }

    /** Books a pending Rotate Mode click at the very start of every tick, before detectGridChanges: the click fired in a
     *  frame, so clickInOrder/clickNeeded still describe its round and no reset from its confirmation can precede the booking.
     *  Auto Start's start-button clicks are consumed by tickAutoStart by exact position (see tickRotateClick). */
    private static void consumeFiredRotateClick(SimonSaysConfig cfg) {
        BlockPos fired = rotateClickFiredFor;
        if (fired == null) return;
        if (fired.equals(START_BUTTON)) {
            // Left for tickAutoStart, unless its run was canceled mid-burst (nothing would consume it).
            if (!autoStartRunning) {
                rotateClickFiredFor = null;
            }
            return;
        }
        rotateClickFiredFor = null;
        if (cfg.isAutoSolveEnabled()) {
            bookAutoSolveClick(cfg, fired, rotateClickFiredAtMs);
        }
    }

    /** Auto Solve's per-click bookkeeping and pacing (Fixed Delay and Target +/- Variance), keyed on the button actually clicked and its fire time, not on clickNeeded. */
    private static void bookAutoSolveClick(SimonSaysConfig cfg, BlockPos clickedButton, long clickedAtMs) {
        long sincePreviousMs = lastAutoClickAtMs > 0 ? clickedAtMs - lastAutoClickAtMs : 0;
        autoSolveStallTarget = null;
        if (clickedButton.equals(lastAutoClickedPos)) {
            // The 300 ms guard expired before confirmation: a retry of the same step (a round never repeats a button). Restart the guard only.
            lastAutoClickAtMs = clickedAtMs;
            return;
        }
        int clickedIndex = clickInOrder.indexOf(clickedButton.east());
        if (clickedIndex < 0) {
            // A stale click across a reset must not count toward or arm the current attempt.
            return;
        }
        // The next button in this round, if known (null for a round's last click).
        BlockPos followingButton = clickedIndex + 1 < clickInOrder.size()
                ? clickInOrder.get(clickedIndex + 1).west() : null;
        lastAutoClickAtMs = clickedAtMs;
        lastAutoClickedPos = clickedButton;
        autoSolveClicksDoneThisAttempt++;

        if (cfg.isAutoSolveFixedDelayMode()) {
            fixedDelayExtraMs = java.util.concurrent.ThreadLocalRandom.current().nextInt(cfg.getAutoSolveFixedDelayRandomMs() + 1);
            return;
        }

        if (!autoSolveArmed) {
            // Arm the Target +/- Variance window once per device attempt, on its first click; the deadline is the raw target
            // (reveal overhead is reserved dynamically below).
            int variance = cfg.getClickTimerVarianceMs();
            long jitter = variance <= 0 ? 0 : (long) ((Math.random() * 2 - 1) * variance);
            // Anchored on the first start-button click when seen (what Hypixel's timer measures), so the burst and first reveal count against the target.
            boolean anchoredOnStart = startClickAnchorMs > 0 && startClickAnchorMs <= clickedAtMs
                    && clickedAtMs - startClickAnchorMs <= START_ANCHOR_MAX_AGE_MS;
            long anchorMs = anchoredOnStart ? startClickAnchorMs : clickedAtMs;
            // The target is the whole SS time, which ends at the completion line: the last click goes that lag earlier.
            autoSolveDeadlineMs = anchorMs + cfg.getClickTimerTargetMs() + jitter - finishLagMs();
            autoSolveArmed = true;
            attemptPlannedClicks = 0;
            attemptFlatOutClicks = 0;
        } else if (lastScheduledDelayMs > 0 && clickedIndex > 0) {
            // Approach overhead is sampled only between clicks of the same round: the gap before a round's first click is its reveal, reserved separately.
            long observedOverheadMs = Math.max(0L, sincePreviousMs - lastScheduledDelayMs);
            autoApproachOverheadEmaMs = (autoApproachOverheadEmaMs * 3 + observedOverheadMs) / 4;
        }

        int remainingAfter = Math.max(1, totalClicksFrom(attemptStartRound) - autoSolveClicksDoneThisAttempt);
        long windowLeftMs = autoSolveDeadlineMs - clickedAtMs;
        // Reserve only the reveal overhead of transitions still ahead plus the per-click approach overhead; elapsed reveal time already shrank windowLeftMs.
        long activeWindowLeftMs = Math.max(0L, windowLeftMs - estimatedRemainingRevealMs()
                - autoApproachOverheadEmaMs * remainingAfter);
        long baseDelayMs = activeWindowLeftMs / remainingAfter;
        // Distance weighting: closer hops get less time, farther more (typical hop ~2.5 blocks). Weights only redistribute the
        // remaining window: this hop gets window * weight / sum of weights still ahead (real distance weights in this round,
        // 1.0 for clicks in unrevealed rounds), so nothing piles onto the last click. The last click is never weighted.
        long delayMs = baseDelayMs;
        if (remainingAfter > 1 && clickedIndex >= 0) {
            double nextWeight = 1.0;
            double weightSum = 0.0;
            int knownHops = 0;
            for (int i = clickedIndex; i + 1 < clickInOrder.size() && knownHops < remainingAfter; i++) {
                double distance = Math.sqrt(clickInOrder.get(i).distSqr(clickInOrder.get(i + 1)));
                double weight = Mth.clamp(distance / 2.5, 0.5, 1.8);
                if (i == clickedIndex) {
                    nextWeight = weight;
                }
                weightSum += weight;
                knownHops++;
            }
            // Round-opening clicks of unrevealed rounds get weight 0: they wait on the reveal anyway, so their share goes to clicks that can use it.
            int futureRoundOpeners = Math.max(0, TerminalLayouts.simonRounds() - currentRoundNumber);
            int unknownClicks = Math.max(0, remainingAfter - knownHops);
            weightSum += Math.max(0, unknownClicks - futureRoundOpeners);
            if (knownHops == 0 && futureRoundOpeners > 0) {
                nextWeight = 0.0; // the next click opens the next round
            }
            delayMs = weightSum > 0 ? (long) (activeWindowLeftMs * (nextWeight / weightSum)) : 0L;
        }
        autoSolveNextClickAtMs = clickedAtMs + Math.max(50, delayMs);
        lastScheduledDelayMs = autoSolveNextClickAtMs - clickedAtMs;
        attemptPlannedClicks++;
        if (delayMs <= 50) {
            attemptFlatOutClicks++;
            // No time to spare: the camera starts for this round's next button now, not after this click's confirmation.
            if (followingButton != null && rotateActive(cfg) && !autoStartRunning && rotateInProgressTarget == null) {
                beginRotateApproach(followingButton, null);
                rotatePreAim = true;
            }
        }
    }

    /** No Rotate mode's instant click - booked by the caller via bookAutoSolveClick in the same tick.
     *  @return false if {@link ActionGate} held this tick back (nothing sent); the caller must NOT book it. */
    private static boolean fireInstantClick(Minecraft client, BlockPos pos) { return sendNoRotateInteract(client, pos); }

    /** Rotate Mode's tick-side half: points the frame-driven approach ({@link #tickRotateFrame()}) at the target via
     *  {@link #rotateInProgressTarget}, and for Auto Start's start-button clicks returns true once per fired click
     *  ({@link #rotateClickFiredFor}). Grid clicks are booked by {@link #consumeFiredRotateClick} instead. */
    private static boolean tickRotateClick(Minecraft client, BlockPos buttonPos, BlockPos nextHint) {
        if (client.player == null) return false;
        rotatePreAim = false;
        // Exact-position match only: grid clicks are booked in consumeFiredRotateClick, so only the start button, whose position never changes, is consumed here.
        if (buttonPos.equals(rotateClickFiredFor)) {
            rotateClickFiredFor = null;
            return true;
        }
        if (!buttonPos.equals(rotateInProgressTarget)) {
            rotateFireNotBeforeMs = 0L;
            if (buttonPos.equals(rotateLastFiredTarget)) {
                // Re-clicking the same button (the Auto Start burst): rolling a fresh humanized approach would add random settle time and break the even spacing, so keep aiming; the delta is ~0.
                rotateInProgressTarget = buttonPos;
                // Clear leftover feint/curve/overshoot so nothing swings the camera off while re-aiming.
                rotateFeintYawOffset = 0f;
                rotateFeintPitchOffset = 0f;
                rotateCurveOnThisApproach = false;
                rotateOvershootYawRemaining = 0f;
                rotateOvershootPitchRemaining = 0f;
                // Begin marker for the "Approach fired" log (re-aim = no fresh roll).
                diagApproachBeganAtMs = System.currentTimeMillis();
                diagApproachReaim = true;
                diagApproachOvershootRolled = false;
                diagApproachCurveRolled = false;
                diagApproachFeintRolled = false;
            } else {
                beginRotateApproach(buttonPos, nextHint);
            }
        }
        return false;
    }

    /** Rolls a fresh approach's humanization (turn speed, overshoot, curve, feint) so no two turns are identical. */
    private static void beginRotateApproach(BlockPos buttonPos, BlockPos nextHint) {
        verboseLog("[SimonSays][RotateFrame] Beginning approach to {} (was {}).", buttonPos, rotateInProgressTarget);
        rotateInProgressTarget = buttonPos;
        rotateApproachElapsedTicks = 0f;
        rotateApproachStallLogged = false;
        // Turn speed is fast enough to reach low Timer Targets. Overshoot and curve are small and rare so an approach tracks the target with only an occasional waver.
        rotateSmoothingThisApproach = 0.45f + (float) (Math.random() * 0.20);
        if (Math.random() < 0.2) {
            rotateOvershootYawRemaining = (float) ((Math.random() * 2 - 1) * 1.0);
            rotateOvershootPitchRemaining = (float) ((Math.random() * 2 - 1) * 0.8);
        } else {
            rotateOvershootYawRemaining = 0f;
            rotateOvershootPitchRemaining = 0f;
        }
        rotateCurveOnThisApproach = Math.random() < 0.2;
        rotateCurveSign = Math.random() < 0.5 ? 1f : -1f;
        // Feint: 30% chance, only when the next button is known; reaches 85% of the angular difference.
        rotateFeintYawOffset = 0f;
        rotateFeintPitchOffset = 0f;
        if (nextHint != null && Math.random() < 0.3) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                Vec3 eyePos = mc.player.getEyePosition();
                float[] toTarget = yawPitchTo(eyePos, realBlockCenter(mc, buttonPos));
                float[] toNext = yawPitchTo(eyePos, realBlockCenter(mc, nextHint));
                rotateFeintYawOffset = Mth.wrapDegrees(toNext[0] - toTarget[0]) * 0.85f;
                rotateFeintPitchOffset = Mth.wrapDegrees(toNext[1] - toTarget[1]) * 0.85f;
            }
        }
        // Captured at roll time, since overshoot/feint decay to 0 before the fire.
        diagApproachBeganAtMs = System.currentTimeMillis();
        diagApproachReaim = false;
        diagApproachOvershootRolled = rotateOvershootYawRemaining != 0f || rotateOvershootPitchRemaining != 0f;
        diagApproachCurveRolled = rotateCurveOnThisApproach;
        diagApproachFeintRolled = rotateFeintYawOffset != 0f || rotateFeintPitchOffset != 0f;
    }

    // Logs state transitions only (not every frame), to show which gate blocks idle or what an approach is chasing.
    private static String lastLoggedRotateFrameState = "";

    /** Per-frame rotation step on AFTER_TRANSLUCENT_FEATURES: elapsed time in tick-equivalents scales every per-tick constant so convergence speed is framerate independent. */
    private static void tickRotateFrame() {
        Minecraft client = Minecraft.getInstance();
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        if (client.player == null || !cfg.isMachineryOn() || !rotateActive(cfg) || !isWithinAutoAnchor(client)) {
            // The camera only moves within the idle-look radius, so the anchor check is here, not only on the click paths.
            rotateLastFrameAtNanos = 0L;
            return;
        }
        long now = System.nanoTime();
        double dtTicks = rotateLastFrameAtNanos == 0L ? 1.0 : (now - rotateLastFrameAtNanos) / 50_000_000.0;
        rotateLastFrameAtNanos = now;
        dtTicks = Mth.clamp(dtTicks, 0.0, 3.0); // guard against a lag spike/alt-tab producing one huge jump
        // Momentum's carried speed fades every frame, whatever state follows (only APPROACH and PRE_DRIFT apply it).
        if (momentumCarryYaw != 0f || momentumCarryPitch != 0f) {
            float fade = (float) Math.pow(MOMENTUM_CARRY_DECAY, dtTicks);
            momentumCarryYaw *= fade;
            momentumCarryPitch *= fade;
            if (Math.abs(momentumCarryYaw) < 0.01f && Math.abs(momentumCarryPitch) < 0.01f) {
                momentumCarryYaw = 0f;
                momentumCarryPitch = 0f;
            }
        }

        // rememberedFirstButton is updated in detectGridChanges where the answer is known; rounds 2+ replay the same first button.

        // rotateInProgressTarget is null for several frames after a click until the next tick sets the next target; solveStepsPending
        // (a click is due in this round once the reveal finished) stops idle from easing toward button 1 and back in that gap.
        boolean revealStillBlocking = firstPhase || isStillRevealing();
        boolean solveStepsPending = !revealStillBlocking && !clickInOrder.isEmpty() && clickNeeded < clickInOrder.size();

        // The state text is only for the log line, so it is built only with Diagnostic Logging on (this runs every frame).
        final boolean logState = cfg.isDiagnosticLoggingEnabled();
        String state = "";
        if (rotateInProgressTarget != null) {
            state = logState ? "APPROACH target=" + rotateInProgressTarget : "";
            applyRotateApproachFrame(client, rotateInProgressTarget, dtTicks);
        } else {
            boolean nearAnchor = isNearIdleLookAnchor(client);
            // While a click is due but not yet permitted (solveStepsPending), the camera keeps easing toward that button instead of freezing, so the committed approach settles at once. Not during an Auto Start run (the camera stays on the start button).
            // Stim (look-only rehearsal between rounds) ends when the next reveal shows its first light or after STIM_MAX_MS; clickInOrder is empty for the whole gap.
            if (!stimQueue.isEmpty() && (!clickInOrder.isEmpty()
                    || System.currentTimeMillis() - stimArmedAtMs > STIM_MAX_MS)) {
                if (stimIndex < stimQueue.size()) {
                    stimCutShort++;
                    verboseLog("[SimonSays][Stim] Cut short at {}/{} ({}).", stimIndex, stimQueue.size(),
                            clickInOrder.isEmpty() ? "timed out" : "next reveal began");
                }
                stimQueue.clear();
            }
            if (!stimQueue.isEmpty() && !autoStartRunning && !idleSuppressedAfterCompletion) {
                state = logState ? "STIM target=" + stimQueue.get(stimIndex) : "";
                applyStimFrame(client, dtTicks);
            } else if (solveStepsPending && !autoStartRunning) {
                BlockPos preDriftTarget = clickInOrder.get(clickNeeded).west();
                // Momentum: the click has gone out but is not confirmed yet; carry on toward the round's next button.
                if (momentumFraction(SimonSaysConfig.getInstance()) > 0f && preDriftTarget.equals(rotateLastFiredTarget)
                        && clickNeeded + 1 < clickInOrder.size()
                        && System.currentTimeMillis() - rotateClickFiredAtMs < 400L) {
                    preDriftTarget = clickInOrder.get(clickNeeded + 1).west();
                    momentumGlideFrames++;
                }
                state = logState ? "PRE_DRIFT target=" + preDriftTarget : "";
                applyPreDriftFrame(client, preDriftTarget, dtTicks);
            } else if (!autoStartRunning && !idleSuppressedAfterCompletion && goldorLineSeenThisPhase && nearAnchor
                    && !solveStepsPending
                    // The device's "done" line is a round trip behind the 4th click: the camera stays put until it.
                    && !(roundVerdictPending && TerminalLayouts.simonRounds() == TerminalLayouts.NEW_SIMON_ROUNDS)) {
                state = logState ? "IDLE target=" + (rememberedFirstButton != null ? rememberedFirstButton : START_BUTTON) : "";
                applyIdleSwayFrame(client, dtTicks);
                if (rememberedFirstButton != null) {
                    logIdleAimThrottled(client);
                }
            } else {
                // The distance is bucketed to whole blocks: a per-frame value in the state string would log every frame. Nothing is formatted with diagnostic logging off.
                double distSq = client.player.position().distanceToSqr(IDLE_LOOK_ANCHOR);
                state = !logState ? "" : String.format(Locale.US,
                        "BLOCKED autoStartRunning=%b idleSuppressedAfterCompletion=%b goldorLineSeen=%b nearAnchor=%b (dist~%.0f blocks, need<=%.1f) solveStepsPending=%b rememberedFirstButton=%s clickInOrder.size=%d clickNeeded=%d",
                        autoStartRunning, idleSuppressedAfterCompletion, goldorLineSeenThisPhase, nearAnchor,
                        Math.floor(Math.sqrt(distSq)), Math.sqrt(IDLE_LOOK_RANGE_SQ), solveStepsPending,
                        rememberedFirstButton, clickInOrder.size(), clickNeeded);
            }
        }
        if (logState && !state.equals(lastLoggedRotateFrameState)) {
            verboseLog("[SimonSays][RotateFrame] {}", state);
            lastLoggedRotateFrameState = state;
        }
    }

    /** Diagnostic, at most once a second while IDLE on rememberedFirstButton: angular offset to the aim point, the box aimBoxFor uses, and whether the crosshair raycast is on it. */
    private static void logIdleAimThrottled(Minecraft client) {
        long nowMs = System.currentTimeMillis();
        if (nowMs - diagLastIdleLogAtMs < 1000L || client.level == null
                || !SimonSaysConfig.getInstance().isDiagnosticLoggingEnabled()) {
            return;
        }
        diagLastIdleLogAtMs = nowMs;
        var player = client.player;
        BlockPos target = rememberedFirstButton;
        BlockState state = client.level.getBlockState(target);
        String boxSource = !state.getShape(client.level, target).isEmpty() ? "live"
                : lastSeenGridButtonBoxes.containsKey(target) ? "lastSeen" : "vanillaFallback";
        Vec3 eyePos = player.getEyePosition();
        Vec3 aim = realBlockCenter(client, target);
        float[] toAim = yawPitchTo(eyePos, aim);
        float dYaw = Mth.wrapDegrees(toAim[0] - player.getYRot());
        float dPitch = Mth.wrapDegrees(toAim[1] - player.getXRot());
        float[] half = realButtonAngularHalfExtents(client, target, eyePos);
        boolean withinFace = Math.abs(dYaw) <= half[0] && Math.abs(dPitch) <= half[1];
        boolean raycastOnTarget = client.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(target);
        verboseLog("[SimonSays][Idle] target={} air={} box={} aim=({}) dYaw={} dPitch={} halfExtent=({}) "
                        + "withinFace={} raycastOnTarget={} realHit={} swayActive={}",
                target, state.isAir(), boxSource,
                String.format(Locale.US, "%.3f, %.3f, %.3f", aim.x, aim.y, aim.z),
                String.format(Locale.US, "%.2f", dYaw), String.format(Locale.US, "%.2f", dPitch),
                String.format(Locale.US, "%.2f, %.2f", half[0], half[1]), withinFace, raycastOnTarget,
                client.hitResult instanceof BlockHitResult hit2 ? hit2.getBlockPos() : "none", idleSwayActive);
    }

    /** The 2-block gate every automated click and every camera move has to pass (see IDLE_LOOK_RANGE_SQ).
     *  Standing further away means the solver still draws, and nothing acts. */
    private static boolean isWithinAutoAnchor(Minecraft client) { return isNearIdleLookAnchor(client); }

    private static boolean isNearIdleLookAnchor(Minecraft client) {
        return client.player != null && client.player.position().distanceToSqr(IDLE_LOOK_ANCHOR) <= IDLE_LOOK_RANGE_SQ;
    }

    /** Eases the camera toward where the next click will land, without clicking or any approach humanization; stateless, runs every frame the schedule makes the caller wait. */
    private static void applyPreDriftFrame(Minecraft client, BlockPos target, double dtTicks) {
        var player = client.player;
        Vec3 eyePos = player.getEyePosition();
        float[] toTarget = yawPitchTo(eyePos, realBlockCenter(client, target));
        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();
        float yawDelta = Mth.wrapDegrees(toTarget[0] - currentYaw);
        float pitchDelta = Mth.wrapDegrees(toTarget[1] - currentPitch);
        float frameSmoothing = 1f - (float) Math.pow(1.0 - 0.5, dtTicks);
        float stepYaw = yawDelta * frameSmoothing;
        float stepPitch = pitchDelta * frameSmoothing;
        if (momentumFraction(SimonSaysConfig.getInstance()) > 0f && GRID_BUTTONS.contains(target)) {
            applyMomentumStep(player, currentYaw, currentPitch, stepYaw, stepPitch, dtTicks);
            return;
        }
        turnTo(player, currentYaw, currentPitch, currentYaw + stepYaw, currentPitch + stepPitch);
    }

    /** Sets the look of a smooth Rotate-mode turn, rounded to Fingerprint Scramble's fake sensitivity step when that is on. */
    private static void turnTo(net.minecraft.client.player.LocalPlayer player, float curYaw, float curPitch,
                               float wantYaw, float wantPitch) {
        float[] r = com.killer560.hub.privacy.LookDither.humanized(curYaw, curPitch, wantYaw, wantPitch);
        player.setYRot(r[0]);
        player.setXRot(Mth.clamp(r[1], -90f, 90f));
    }

    /** 0 (off) to 1: the Momentum setting, only while Rotate mode is what is aiming. */
    private static float momentumFraction(SimonSaysConfig cfg) {
        return rotateActive(cfg) ? cfg.getAutoSolveMomentum() / (float) SimonSaysConfig.MAX_MOMENTUM : 0f;
    }

    /** A turn step with Momentum on: the eased step plus whatever speed is still carried from before the last click,
     *  then that frame's speed remembered for the next click to carry. Rotation only; yaw runs free (never wrapped),
     *  pitch stays inside -90..90. */
    private static void applyMomentumStep(net.minecraft.client.player.LocalPlayer player, float currentYaw,
                                          float currentPitch, float stepYaw, float stepPitch, double dtTicks) {
        if (momentumCarryYaw != 0f || momentumCarryPitch != 0f) {
            stepYaw += momentumCarryYaw * (float) dtTicks;
            stepPitch += momentumCarryPitch * (float) dtTicks;
            momentumCarryFrames++;
        }
        if (dtTicks > 0.0) {
            momentumVelYaw = stepYaw / (float) dtTicks;
            momentumVelPitch = stepPitch / (float) dtTicks;
        }
        turnTo(player, currentYaw, currentPitch, currentYaw + stepYaw, currentPitch + stepPitch);
    }

    /** With Momentum on, a click needs the crosshair ON the button face, inside {@link #MOMENTUM_FACE_FRACTION} of it
     *  from the center on both axes, along the rotation the player has right now, and a fresh pick along that same
     *  rotation must hit the button. Never looser than the face itself, so it can never click early. */
    private static boolean crosshairOnInnerFace(Minecraft client, BlockPos buttonPos) {
        var player = client.player;
        if (player == null || client.level == null) return false;
        if (!(player.pick(com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH, 1f, false) instanceof BlockHitResult hit)
                || !hit.getBlockPos().equals(buttonPos)) {
            return false;
        }
        Vec3 eyePos = player.getEyePosition();
        float[] toCenter = yawPitchTo(eyePos, realBlockCenter(client, buttonPos));
        float[] half = realButtonAngularHalfExtents(client, buttonPos, eyePos);
        float limit = Math.min(half[0], half[1]) * MOMENTUM_FACE_FRACTION;
        return Math.abs(Mth.wrapDegrees(toCenter[0] - player.getYRot())) <= limit
                && Math.abs(Mth.wrapDegrees(toCenter[1] - player.getXRot())) <= limit;
    }

    /** Stim: eases the aim onto each queued button in turn, rests a moment on it, then moves on - look only, it never
     *  clicks. Same per-frame easing as an approach, so it moves like the rest of Rotate mode. */
    private static void applyStimFrame(Minecraft client, double dtTicks) {
        var player = client.player;
        BlockPos target = stimQueue.get(stimIndex);
        float[] to = yawPitchTo(player.getEyePosition(), realBlockCenter(client, target));
        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();
        float yawDelta = Mth.wrapDegrees(to[0] - currentYaw);
        float pitchDelta = Mth.wrapDegrees(to[1] - currentPitch);
        float frameSmoothing = 1f - (float) Math.pow(1.0 - STIM_SMOOTHING, dtTicks);
        turnTo(player, currentYaw, currentPitch, currentYaw + yawDelta * frameSmoothing, currentPitch + pitchDelta * frameSmoothing);
        if (Math.abs(yawDelta) < STIM_ON_TARGET_DEG && Math.abs(pitchDelta) < STIM_ON_TARGET_DEG) {
            stimDwellTicks += (float) dtTicks;
            if (stimDwellTicks >= STIM_DWELL_TICKS) {
                stimButtonsTraced++;
                stimIndex++;
                stimDwellTicks = 0f;
                if (stimIndex >= stimQueue.size()) {
                    verboseLog("[SimonSays][Stim] Rehearsal done ({} button(s)).", stimQueue.size());
                    stimQueue.clear();
                    stimIndex = 0;
                }
            }
        }
    }

    private static void applyRotateApproachFrame(Minecraft client, BlockPos buttonPos, double dtTicks) {
        var player = client.player;
        rotateApproachElapsedTicks += (float) dtTicks;

        Vec3 eyePos = player.getEyePosition();
        Vec3 target = realBlockCenter(client, buttonPos);
        float[] rawTarget = yawPitchTo(eyePos, target);
        float rawTargetYaw = rawTarget[0];
        float rawTargetPitch = rawTarget[1];

        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();

        if (rotateCurveOnThisApproach) {
            boolean yawDominant = Math.abs(Mth.wrapDegrees(rawTargetYaw - currentYaw))
                    >= Math.abs(Mth.wrapDegrees(rawTargetPitch - currentPitch));
            // Rise-then-fade envelope in elapsed tick-equivalents (frame-rate independent): up over 3 ticks, decaying at overshoot's rate after; 1 degree peak.
            float t = rotateApproachElapsedTicks;
            float curveMagnitude = t <= 3f ? (t / 3f) * 1.0f : (float) (1.0 * Math.pow(0.35, t - 3f));
            float curveOffset = curveMagnitude * rotateCurveSign;
            if (yawDominant) {
                rawTargetPitch += curveOffset;
            } else {
                rawTargetYaw += curveOffset;
            }
        }

        rawTargetYaw += rotateOvershootYawRemaining;
        rawTargetPitch += rotateOvershootPitchRemaining;
        // Exponential decay scaled by dtTicks so the wall-clock decay speed is framerate independent; a click waits on this tail, so it is fast (0.35 per tick).
        double overshootDecay = Math.pow(0.35, dtTicks);
        rotateOvershootYawRemaining *= (float) overshootDecay;
        rotateOvershootPitchRemaining *= (float) overshootDecay;
        if (Math.abs(rotateOvershootYawRemaining) < 0.05f) {
            rotateOvershootYawRemaining = 0f;
        }
        if (Math.abs(rotateOvershootPitchRemaining) < 0.05f) {
            rotateOvershootPitchRemaining = 0f;
        }

        // Feint: pulls rawTarget toward the next button, then fades back. The offset holds the peak and the contribution is a
        // rise (4 ticks) then slow fade (0.7 per tick) envelope, so neither the reach nor the return snaps.
        if (rotateFeintYawOffset != 0f || rotateFeintPitchOffset != 0f) {
            float ft = rotateApproachElapsedTicks;
            float feintEnvelope = ft <= 4f ? (ft / 4f) : (float) Math.pow(0.7, ft - 4f);
            rawTargetYaw += rotateFeintYawOffset * feintEnvelope;
            rawTargetPitch += rotateFeintPitchOffset * feintEnvelope;
            if (feintEnvelope < 0.03f) {
                rotateFeintYawOffset = 0f;
                rotateFeintPitchOffset = 0f;
            }
        }

        float yawDelta = Mth.wrapDegrees(rawTargetYaw - currentYaw);
        float pitchDelta = Mth.wrapDegrees(rawTargetPitch - currentPitch);
        // A large delta well into an approach (past 2 ticks) means the target moved; log the state. An active feint is excluded since it creates one on purpose.
        if (rotateApproachElapsedTicks > 2f && (Math.abs(yawDelta) > 20f || Math.abs(pitchDelta) > 20f)
                && rotateFeintYawOffset == 0f && rotateFeintPitchOffset == 0f) {
            LOGGER.warn("[SimonSays][RotateFrame] Large mid-approach jump - target={} elapsedTicks={} "
                            + "rawTargetYaw={} rawTargetPitch={} currentYaw={} currentPitch={} yawDelta={} "
                            + "pitchDelta={} overshootYaw={} overshootPitch={} curveOn={} dtTicks={} "
                            + "autoStartRunning={}.",
                    buttonPos, rotateApproachElapsedTicks, rawTargetYaw, rawTargetPitch, currentYaw,
                    currentPitch, yawDelta, pitchDelta, rotateOvershootYawRemaining, rotateOvershootPitchRemaining,
                    rotateCurveOnThisApproach, dtTicks, autoStartRunning);
        }
        // Same decay identity keeps the ease speed per tick regardless of frames per tick.
        float frameSmoothing = 1f - (float) Math.pow(1.0 - rotateSmoothingThisApproach, dtTicks);
        // Momentum (grid buttons only; the start-button burst stays locked): the eased step plus the speed carried from the last click.
        boolean momentumOn = momentumFraction(SimonSaysConfig.getInstance()) > 0f && GRID_BUTTONS.contains(buttonPos);
        if (momentumOn) {
            applyMomentumStep(player, currentYaw, currentPitch, yawDelta * frameSmoothing, pitchDelta * frameSmoothing, dtTicks);
        } else {
            turnTo(player, currentYaw, currentPitch, currentYaw + yawDelta * frameSmoothing, currentPitch + pitchDelta * frameSmoothing);
        }

        // Fires only when the raycast confirms the block AND the delta is within 1.5 degrees (not at an edge); residual overshoot under 0.3 degrees counts as gone (the decay tail is long).
        boolean settledNearCenter = Math.abs(yawDelta) < 1.5f && Math.abs(pitchDelta) < 1.5f
                && Math.abs(rotateOvershootYawRemaining) < 0.3f && Math.abs(rotateOvershootPitchRemaining) < 0.3f;
        // rotateClickFiredFor must be consumed first so two fires can never collapse into one booked click,
        // and a held Auto Start click waits for its exact spacing time (see rotateFireNotBeforeMs).
        boolean fireAllowed = rotateClickFiredFor == null && !rotatePreAim && System.currentTimeMillis() >= rotateFireNotBeforeMs;
        if (momentumOn) {
            // Momentum: ready once the crosshair is on the button face (inner part, fresh pick along the rotation just
            // set), without waiting for the turn to settle. fireReadyRotateClick checks the same again at the tick.
            if (fireAllowed && crosshairOnInnerFace(client, buttonPos)) {
                rotateFireReadyFor = buttonPos;
                rotateFireReadyYawDelta = yawDelta;
                rotateFireReadyPitchDelta = pitchDelta;
            } else {
                rotateFireReadyFor = null;
            }
        } else if (settledNearCenter && fireAllowed
                && client.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(buttonPos)) {
            // The click waits for the next tick (fireReadyRotateClick): from a frame it would follow the tick's movement packet (GrimAC Post).
            rotateFireReadyFor = buttonPos;
            rotateFireReadyYawDelta = yawDelta;
            rotateFireReadyPitchDelta = pitchDelta;
        } else {
            rotateFireReadyFor = null;
        }
        if (rotateFireReadyFor == null && !rotateApproachStallLogged && rotateApproachElapsedTicks > 30f) {
            // 30 ticks (~1.5 s) is well beyond a normal settle.
            boolean raycastOnTarget = client.hitResult instanceof BlockHitResult hit2 && hit2.getBlockPos().equals(buttonPos);
            LOGGER.warn("[SimonSays][RotateFrame] Approach stuck without firing - target={} elapsedTicks={} "
                            + "yawDelta={} pitchDelta={} overshootYaw={} overshootPitch={} curveOn={} "
                            + "feintYaw={} feintPitch={} raycastOnTarget={} realHitPos={}.",
                    buttonPos, rotateApproachElapsedTicks, yawDelta, pitchDelta, rotateOvershootYawRemaining,
                    rotateOvershootPitchRemaining, rotateCurveOnThisApproach, rotateFeintYawOffset,
                    rotateFeintPitchOffset, raycastOnTarget,
                    client.hitResult instanceof BlockHitResult hit3 ? hit3.getBlockPos() : "none");
            rotateApproachStallLogged = true;
        }
    }

    /**
     * Rotate Mode's click, at the start of the tick after an approach frame settled on the button (rotateFireReadyFor).
     * Everything the frame checked is checked again, since frames ran since. The camera still turns every frame; only
     * the packet waits for the tick, as a vanilla click does.
     */
    private static void fireReadyRotateClick(Minecraft client) {
        BlockPos buttonPos = rotateFireReadyFor;
        if (buttonPos == null) return;
        // Frames do not clear this when Auto Solve / Rotate goes off or the anchor is left; a stale "ready" would send one more click.
        if (!rotateActive(SimonSaysConfig.getInstance()) || !isWithinAutoAnchor(client)) {
            rotateFireReadyFor = null;
            return;
        }
        if (!buttonPos.equals(rotateInProgressTarget) || rotateClickFiredFor != null
                || System.currentTimeMillis() < rotateFireNotBeforeMs || client.player == null
                || !(client.player.pick(com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH, 1f, false) instanceof BlockHitResult hit)
                || !hit.getBlockPos().equals(buttonPos)) {
            // Fresh pick along the current rotation (what this tick's movement packet reports); client.hitResult predates the last frame's turn.
            rotateFireReadyFor = null;
            return;
        }
        // Momentum fires before the turn settles: the crosshair must still be on the inner face along this tick's rotation.
        boolean momentumOn = momentumFraction(SimonSaysConfig.getInstance()) > 0f && GRID_BUTTONS.contains(buttonPos);
        if (momentumOn && !crosshairOnInnerFace(client, buttonPos)) {
            rotateFireReadyFor = null;
            return;
        }
        if (!sendNoRotateInteract(client, buttonPos)) {
            // ActionGate held this tick back: stay ready, the next tick tries again.
            return;
        }
        rotateFireReadyFor = null;
        rotateClickFiredFor = buttonPos;
        rotateClickFiredAtMs = System.currentTimeMillis();
        if (momentumOn) {
            momentumFaceFires++;
            float share = momentumFraction(SimonSaysConfig.getInstance()) * MOMENTUM_CARRY_GAIN;
            momentumCarryYaw = momentumVelYaw * share;
            momentumCarryPitch = momentumVelPitch * share;
        }
        verboseLog("[SimonSays][RotateFrame] Approach fired on {} {}ms after {} (elapsedTicks={}, "
                        + "overshootRolled={} curveRolled={} feintRolled={}, final yawDelta={} pitchDelta={}).",
                buttonPos, diagApproachBeganAtMs > 0 ? rotateClickFiredAtMs - diagApproachBeganAtMs : -1,
                diagApproachReaim ? "re-aim begin (same target, no roll)" : "approach begin",
                String.format(Locale.US, "%.1f", rotateApproachElapsedTicks), diagApproachOvershootRolled,
                diagApproachCurveRolled, diagApproachFeintRolled, String.format(Locale.US, "%.2f", rotateFireReadyYawDelta),
                String.format(Locale.US, "%.2f", rotateFireReadyPitchDelta));
        rotateLastFiredTarget = buttonPos;
        rotateInProgressTarget = null;
        rotateApproachElapsedTicks = 0f;
        rotateApproachStallLogged = false;
        rotateFireNotBeforeMs = 0L;
        SimonSaysConfig spacingCfg = SimonSaysConfig.getInstance();
        // autoStartClicksSent counts consumed clicks only, so this fire is click autoStartClicksSent + 1 of the burst.
        if (buttonPos.equals(START_BUTTON) && autoStartRunning
                && autoStartClicksSent + 1 < spacingCfg.getAutoStartClicks()) {
            rotateInProgressTarget = START_BUTTON;
            rotateFireNotBeforeMs = rotateClickFiredAtMs + spacingCfg.getAutoStartClickDelayTicks() * 50L;
            diagApproachBeganAtMs = rotateClickFiredAtMs;
            diagApproachReaim = true;
        }
    }

    /** Idle look at the current sequence's first grid button (not the start button) with a slight resting sway: two
     *  sine waves, clamped every frame to a fraction of the button's angular size. Uses rememberedFirstButton; with
     *  nothing revealed yet (or after a reset) it looks at the grid's center instead. */
    private static void applyIdleSwayFrame(Minecraft client, double dtTicks) {
        var player = client.player;
        Vec3 eyePos = player.getEyePosition();
        Vec3 target = rememberedFirstButton != null ? realBlockCenter(client, rememberedFirstButton) : GRID_CENTER_LOOK;
        float[] rawTarget = yawPitchTo(eyePos, target);
        float rawTargetYaw = rawTarget[0];
        float rawTargetPitch = rawTarget[1];

        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();

        // Far from the raw target (no sway) the camera eases in fast; close, it uses slow sway-chasing smoothing.
        // The threshold scales with maxSway so the sway itself never triggers the fast path.
        float maxSway = 0f;
        if (rememberedFirstButton != null) {
            float[] halfExtents = realButtonAngularHalfExtents(client, rememberedFirstButton, eyePos);
            // 25% of the smaller half-extent for both axes: the diagonal worst case stays near the middle, and
            // the projection distorts one axis at steep angles.
            maxSway = Math.min(halfExtents[0], halfExtents[1]) * 0.25f;
        }
        float rawYawDeltaNoSway = Mth.wrapDegrees(rawTargetYaw - currentYaw);
        float rawPitchDeltaNoSway = Mth.wrapDegrees(rawTargetPitch - currentPitch);
        float catchUpThreshold = Math.max(3.0f, maxSway * 1.5f);
        boolean stillCatchingUp = Math.abs(rawYawDeltaNoSway) > catchUpThreshold
                || Math.abs(rawPitchDeltaNoSway) > catchUpThreshold;

        // Two sine waves at different frequencies (a Lissajous path) so the drift direction keeps changing.
        double t = System.currentTimeMillis() / 1000.0;
        float swayYaw = (float) Math.sin(t * 2.6);
        float swayPitch = (float) Math.sin(t * 1.9 + 1.1);
        // The clamp to the button's angular size (not the +-1 degree sine) sets the visible motion, so it never leaves the face.
        if (rememberedFirstButton != null) {
            swayYaw = Mth.clamp(swayYaw, -maxSway, maxSway);
            swayPitch = Mth.clamp(swayPitch, -maxSway, maxSway);
        } else {
            swayYaw *= 0.03f;
            swayPitch *= 0.02f;
        }
        // Random timer toggles between a moving phase and a still phase (sway zeroed), 0.8-4 s each.
        long nowMsForCalm = System.currentTimeMillis();
        if (nowMsForCalm >= idleSwayPhaseEndsAtMs) {
            idleSwayActive = !idleSwayActive;
            long durationMs = idleSwayActive ? (1500L + (long) (Math.random() * 2500.0))
                    : (800L + (long) (Math.random() * 2000.0));
            idleSwayPhaseEndsAtMs = nowMsForCalm + durationMs;
        }
        if (!idleSwayActive) {
            swayYaw = 0f;
            swayPitch = 0f;
        }

        float yawDelta = Mth.wrapDegrees(rawTargetYaw + swayYaw - currentYaw);
        float pitchDelta = Mth.wrapDegrees(rawTargetPitch + swayPitch - currentPitch);
        float perTickSmoothing = stillCatchingUp ? 0.35f : 0.08f;
        float frameSmoothing = 1f - (float) Math.pow(1.0 - perTickSmoothing, dtTicks);
        turnTo(player, currentYaw, currentPitch, currentYaw + yawDelta * frameSmoothing, currentPitch + pitchDelta * frameSmoothing);
    }

    /** A stone button is a thin box flush against its wall, so aim at its real shape's center, not the full block's. */
    private static Vec3 realBlockCenter(Minecraft client, BlockPos pos) { return aimBoxFor(client, pos).getCenter(); }

    /** The box to aim at for {@code pos}: its live shape, else for a grid button that is currently air (removed
     *  between rounds) the box it last had, else vanilla's unpressed west-facing wall button box (6x4x2 px at x=111). */
    private static AABB aimBoxFor(Minecraft client, BlockPos pos) {
        BlockState state = client.level.getBlockState(pos);
        var shape = state.getShape(client.level, pos);
        boolean gridButton = GRID_BUTTONS.contains(pos);
        if (!shape.isEmpty()) {
            AABB box = shape.bounds().move(pos);
            if (gridButton && state.is(Blocks.STONE_BUTTON)) {
                lastSeenGridButtonBoxes.put(pos.immutable(), box);
            }
            return box;
        }
        if (gridButton) {
            AABB seen = lastSeenGridButtonBoxes.get(pos);
            if (seen != null) return seen;
            return new AABB(pos.getX() + 14.0 / 16.0, pos.getY() + 6.0 / 16.0, pos.getZ() + 5.0 / 16.0,
                    pos.getX() + 1.0, pos.getY() + 10.0 / 16.0, pos.getZ() + 11.0 / 16.0);
        }
        return new AABB(pos);
    }

    /** Yaw/pitch in degrees from {@code eyePos} to look directly at {@code target}. */
    private static float[] yawPitchTo(Vec3 eyePos, Vec3 target) {
        Vec3 diff = target.subtract(eyePos);
        double horizontalDist = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        float yaw = (float) (Mth.atan2(diff.z, diff.x) * (180.0 / Math.PI)) - 90.0f;
        float pitch = (float) -(Mth.atan2(diff.y, horizontalDist) * (180.0 / Math.PI));
        return new float[] {yaw, pitch};
    }

    /** Half the button's angular spread (yaw, pitch) from the eye, from its 8 projected box corners; the sway clamp. */
    private static float[] realButtonAngularHalfExtents(Minecraft client, BlockPos pos, Vec3 eyePos) {
        AABB box = aimBoxFor(client, pos);
        double minYaw = Double.POSITIVE_INFINITY;
        double maxYaw = Double.NEGATIVE_INFINITY;
        double minPitch = Double.POSITIVE_INFINITY;
        double maxPitch = Double.NEGATIVE_INFINITY;
        for (int cx = 0; cx < 2; cx++) {
            double x = cx == 0 ? box.minX : box.maxX;
            for (int cy = 0; cy < 2; cy++) {
                double y = cy == 0 ? box.minY : box.maxY;
                for (int cz = 0; cz < 2; cz++) {
                    double z = cz == 0 ? box.minZ : box.maxZ;
                    double dx = x - eyePos.x;
                    double dy = y - eyePos.y;
                    double dz = z - eyePos.z;
                    double horizontalDist = Math.sqrt(dx * dx + dz * dz);
                    double yaw = Mth.atan2(dz, dx) * (180.0 / Math.PI) - 90.0;
                    double pitch = -(Mth.atan2(dy, horizontalDist) * (180.0 / Math.PI));
                    minYaw = Math.min(minYaw, yaw);
                    maxYaw = Math.max(maxYaw, yaw);
                    minPitch = Math.min(minPitch, pitch);
                    maxPitch = Math.max(maxPitch, pitch);
                }
            }
        }
        return new float[] {(float) ((maxYaw - minYaw) / 2.0), (float) ((maxPitch - minPitch) / 2.0)};
    }

    /** The "no rotate" click: sends the interact packet through a synthetic {@link BlockHitResult} without aiming
     *  the camera, and is Rotate Mode's final fire step. Callers must be behind a cheat-build check.
     *  <p>
     *  Single chokepoint for every Simon Says click, so {@link ActionGate} is asked here for the tick's one
     *  automated interaction (two callers run from render frames). A false return means nothing was sent: the
     *  caller keeps its cooldown, target and schedule state and retries on a later tick.
     *  @return false if the gate held this tick back (nothing sent) */
    private static boolean sendNoRotateInteract(Minecraft client, BlockPos pos) {
        if (client.player == null || client.gameMode == null) return false;
        // Reach check here, not per caller: eye to the block's box within MEASURED_MAX_REACH (see BlockHits).
        if (com.killer560.hub.util.BlockHits.boxDistanceSq(client.player.getEyePosition(), pos)
                > com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH
                        * com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH) {
            return false;
        }
        // No click on a missing button (the device removes them between rounds): that is GrimAC AirLiquidPlace.
        if (!(client.level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.ButtonBlock)) return false;
        if (!ActionGate.tryAct(ActionGate.Actor.SIMON_SAYS)) return false;
        // A surface hit from the eye; a point inside the block draws PositionPlace (see BlockHits).
        BlockHitResult hitResult = com.killer560.hub.util.BlockHits.surfaceOrCentre(
                client.level, pos, client.player.getEyePosition());
        // A button the reported look misses gets the body turned to it this tick and is clicked next tick (util/TurnFirst); otherwise RotationPlace.
        if (!TURN.readyBlock(client.player, client.level, pos, hitResult.getLocation(),
                client.player.getEyePosition().distanceTo(hitResult.getLocation()) + 1.0)) {
            return false;
        }
        // Lets onRealBlockInteractAttempt ignore this as the mod's own click.
        syntheticClickInProgress = true;
        try {
            ActionGate.holdHisUse(client);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hitResult);
        } finally {
            syntheticClickInProgress = false;
        }
        com.killer560.hub.compat.McCompat.swingUse(client.player);
        diagNoteGridClickFired(pos, System.currentTimeMillis());
        return true;
    }

    /** Remembers a grid click's fire time so onButtonPressed can log its confirmation latency; warns if the previous was never confirmed. */
    private static void diagNoteGridClickFired(BlockPos pos, long firedAtMs) {
        if (!GRID_BUTTONS.contains(pos)) return;
        if (pos.equals(diagPendingConfirmButton)) {
            diagPendingConfirmFires++;
            diagPendingConfirmFiredAtMs = firedAtMs;
            return;
        }
        if (diagPendingConfirmButton != null) {
            LOGGER.warn("[SimonSays] Click on {} never got a server-confirmed POWERED edge ({} fire(s), last {}ms ago) "
                            + "- now firing on {}.", diagPendingConfirmButton, diagPendingConfirmFires,
                    firedAtMs - diagPendingConfirmFiredAtMs, pos);
        }
        diagPendingConfirmButton = pos.immutable();
        diagPendingConfirmFiredAtMs = firedAtMs;
        diagPendingConfirmFirstFiredAtMs = firedAtMs;
        diagPendingConfirmFires = 1;
    }

    // Rendering

    private static void onWorldRender(LevelRenderContext context) {
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isSolverEnabled() || clickInOrder.isEmpty()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;

        for (int index = clickNeeded; index < clickInOrder.size(); index++) {
            BlockPos lanternPos = clickInOrder.get(index);
            double x = lanternPos.getX();
            double y = lanternPos.getY();
            double z = lanternPos.getZ();
            AABB box = new AABB(x + 0.05, y + 0.37, z + 0.3, x - 0.15, y + 0.63, z + 0.7);

            int colorArgb = switch (index - clickNeeded) {
                case 0 -> cfg.getFirstColor();
                case 1 -> cfg.getSecondColor();
                default -> cfg.getThirdColor();
            };
            float[] rgba = WorldRenderUtils.argbToFloats(colorArgb);

            switch (cfg.getStyle()) {
                case FILLED -> WorldRenderUtils.renderFilledBox(context, box, rgba[0], rgba[1], rgba[2], rgba[3]);
                case OUTLINE -> WorldRenderUtils.renderOutlineBox(context, box, rgba[0], rgba[1], rgba[2], 1f, 2f);
                case FILLED_OUTLINE -> {
                    WorldRenderUtils.renderFilledBox(context, box, rgba[0], rgba[1], rgba[2], rgba[3] * 0.5f);
                    WorldRenderUtils.renderOutlineBox(context, box, rgba[0], rgba[1], rgba[2], 1f, 2f);
                }
            }

            if (cfg.isNumberOverlay()) {
                // The label is the button's fixed place in the sequence, drawn flat on its west face (x=110.875).
                renderNumber(context, lanternPos.getX() - 0.135, y + 0.5, z + 0.5, index + 1, cfg.getNumberScale());
            }
        }
    }

    /** Text flat on the button face toward the player side (-X), not a billboard: the orientation of a camera looking
     *  due east with zero pitch, so the (+s, -s, +s) text transform is right. */
    private static void renderNumber(LevelRenderContext context, double worldX, double worldY, double worldZ,
                                      int number, float scaleMultiplier) {
        Minecraft client = Minecraft.getInstance();
        Font font = client.font;
        Vec3 cam = McRender.cameraPos(context);
        String text = String.valueOf(number);
        float scale = 0.02f * scaleMultiplier;

        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.translate(worldX - cam.x, worldY - cam.y, worldZ - cam.z);
        com.killer560.hub.compat.McRender.rotate(poseStack, new org.joml.Quaternionf().rotationYXZ((float) (Math.PI + Math.PI / 2.0), 0f, 0f));
        // Positive X scale: a -X mirror flips the glyph winding and the text pipelines cull the back face.
        poseStack.scale(scale, -scale, scale);

        float width = McRender.textWidth(font, text);
        int background = 0;
        // SEE_THROUGH: the button's own geometry would depth-occlude the number. -lineHeight/2 centers it vertically.
        McRender.drawText(context, font, text, -width / 2f, -font.lineHeight / 2f, 0xFFFFFFFF, false, poseStack, Font.DisplayMode.SEE_THROUGH, background, 0xF000F0);

        poseStack.popPose();
    }

    // Party progress tracker HUD

    private static final class PartyProgress {
        int progress;
        int total;
        /** The count the timing starts from: the rounds before it were not seen. */
        int startProgress;
        long startedAtMs;
        long lastUpdateMs;
    }

    public static final class PartyProgressHudElement extends BasicHud {
        public PartyProgressHudElement() {
            super("simonsays_party_progress", "Simon Says Party Progress", 200, 300);
        }

        @Override
        public int width() {
            // The widest drawn line; 180 with nothing to show, so the HUD editor has something to grab.
            List<String> shown = lines();
            if (shown.isEmpty()) return 180;
            int w = 1;
            for (String line : shown) {
                w = Math.max(w, Minecraft.getInstance().font.width(line));
            }
            return w;
        }

        @Override
        public int height() { return com.killer560.hub.hud.HudText.height(lines().size(), 12); }

        private static String lineText(Map.Entry<String, PartyProgress> e, long now) {
            PartyProgress p = e.getValue();
            String eta = "";
            int steps = p.progress - p.startProgress;
            if (steps > 0) {
                long remainingMs = (p.lastUpdateMs - p.startedAtMs) * (p.total - p.progress) / steps - (now - p.lastUpdateMs);
                eta = String.format(Locale.US, " (~%.1fs)", Math.max(0, remainingMs) / 1000.0);
            }
            return String.format(Locale.US, "%s: %d/%d%s", e.getKey(), p.progress, p.total, eta);
        }

        private List<String> cachedLines = List.of();
        private long cachedAtMs;

        /** The drawn lines, rebuilt at most every 200 ms (width, height and render each asked every frame: two String.formats a row). */
        private List<String> lines() {
            long now = System.currentTimeMillis();
            if (now - cachedAtMs >= 200) {
                List<String> out = new ArrayList<>();
                for (Map.Entry<String, PartyProgress> e : visibleEntries()) {
                    out.add(lineText(e, now));
                }
                cachedLines = out;
                cachedAtMs = now;
            }
            return cachedLines;
        }

        private List<Map.Entry<String, PartyProgress>> visibleEntries() {
            long now = System.currentTimeMillis();
            List<Map.Entry<String, PartyProgress>> entries = new ArrayList<>();
            for (Map.Entry<String, PartyProgress> e : partyProgress.entrySet()) {
                if (now - e.getValue().lastUpdateMs < 30_000 && e.getValue().progress < e.getValue().total) {
                    entries.add(e);
                }
            }
            return entries;
        }

        @Override
        public boolean isEnabledInSettings() {
            // Setting only - F7/M7 is the draw stamp's half of the answer.
            return SimonSaysConfig.getInstance().isPartyProgressTrackerEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            if (!SimonSaysConfig.getInstance().isPartyProgressTrackerEnabled() || HudVisibility.hidesHud()) return;
            int lineY = y;
            for (String line : lines()) {
                graphics.text(Minecraft.getInstance().font, line, x, lineY, 0xFFFFFFFF, false);
                lineY += 12;
            }
            if (lineY != y) {
                HudSeen.markDrawn(id());
            }
        }
    }
}
