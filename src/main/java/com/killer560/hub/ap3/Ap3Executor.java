package com.killer560.hub.ap3;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.autoroutes.RouteRotation;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.fastleap.Floor7Tracker.Phase;
import com.killer560.hub.fastleap.FastLeapConfig;
import com.killer560.hub.fastleap.FastLeapConfig.LeapTarget;
import com.killer560.hub.fastleap.LeapManager;
import com.killer560.hub.fastleap.PosmsgTargets;
import com.killer560.hub.fastleap.Teammates;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCorrections;
import com.killer560.hub.util.SlotLoan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.witherdragons.ServerTickClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.killer560.hub.compat.McCompat;

/**
 * Performs AP3 nodes. CHEAT BUILD ONLY - only ever ticked by {@link Ap3Feature} behind {@link Ap3Config#isEnabled()}
 * and the BOSS-ONLY gate (any boss phase, one node set for the whole boss room - {@link Ap3Area}).
 * <p>
 * <b>Every node is armed on its own; there is no sequence.</b> killer560 (2026-09-20): "if i hit node one, then
 * node two, then node 4, then node 18, they should all fire even though they arent in sequential order. The order
 * never matters in that sence." Walking into a node's trigger box ({@link Ap3Node#contains}) fires THAT node,
 * whichever one it is. A node that has fired does not fire again while you stay inside its box - it re-arms when
 * you leave (a rising edge on entry), so standing in one never machine-guns it.
 * <p>
 * <b>Universal priority, one node per tick.</b> When more than one node triggers on the same tick, they fire one per
 * tick in this order (killer560: "stop should go first, then align, then look, then walk, then boom, then leap. So
 * if i hit a boom and leap node on the same tick then it should boom then the next tick leap"):
 * {@code STOPWATCH > STOP > ALIGN / AXIS_ALIGN > LOOK > TERMINAL / BLINK_CHARGE > LEAP_COUNTER > WALK / RUN >
 * USE / BLOCK / BLINK_RELEASE > BOOM > LEAP}
 * ({@link Ap3Node.Type#priority()}). Since 2026-10-06 LOOK, STOPWATCH, USE, and (unless a STOP / align / leap / path
 * owns the movement) WALK / RUN / JUMP / EDGE do not wait at all: they fire on the tick their box is entered, beside
 * whatever is being performed - see {@link #fireInstant}. A triggered node waits in the {@link #queue} until the executor is free (the
 * previous node finished and any {@code wait:} modifier has elapsed) and then fires - <b>even if you have left its
 * box by then</b> (killer560: "yes it should still fire even if you leave the box by then"). Entering a box queues a
 * node once: it cannot be queued twice by a quick exit and re-entry while it is still waiting or being performed.
 * <p>
 * <b>What clears the queue</b> (a queued node is never fired somewhere it no longer makes sense): you take control
 * (a movement key, the mouse while a LOOK turns the camera, any key or button in test mode), a screen the active
 * node did not ask for opens, a node fails, {@code /ap3 stop}, leaving the boss, the area changing, a p3sim
 * restart, a world change, AP3 being turned off, the file being reloaded or a node being edited - and <b>a leap
 * landing</b>: whatever was queued was for where you were, and killer560's leap rule (below) says nothing moves on
 * the far side until a node THERE fires. Every one of those goes through {@link #stop} or {@link #onLeapHappened}.
 * <p>
 * <b>Held walk.</b> A WALK / RUN sets a <b>held</b> walk in its recorded world direction and completes at once; the
 * hold carries you along until a node that is about movement fires - killer560 (2026-10-06): "hitting a node doesnt
 * stop another node unless it is something like i am using a run and hit a walk i should start walking or if i hit a
 * stop node or align node". So a WALK / RUN replaces it, a STOP or an align ends it, a LEAP drops it (a teleport) and a
 * PATH takes it over; every other node fires with the walk still going ({@link Ap3Node.Type#keepsHold()}). With
 * nothing after it a walk keeps you moving until you take control. While a screen a node asked for is open (a
 * terminal) the walk is kept but presses nothing.
 * <p>
 * <b>Leaping drops all movement</b> - killer560 (2026-09-20): "if it even encounters a leap node, it should stop all
 * movement when it goes to leap, so that tick it would look like drops all movement, leaps, and then no movement
 * on the other side unless it hits a node", and "Make sure that also happens if I am using auto leap and auto leap
 * goes off during it even if it isnt a node." A LEAP node releases every input first and THEN asks for the leap
 * ({@link #tickLeap}); a leap from anywhere else - Fast Leap / Auto Leap, a manual Spirit Leap click, a boss
 * teleport - is observed by {@link #onLeapHappened} and gets the same treatment: the hold is dropped for good, the
 * queue is cleared, and nothing moves again until a node at the destination fires. AP3 only ever OBSERVES Fast
 * Leap's leap; it never cancels, delays or re-triggers it.
 * <p>
 * <b>Your hands win - except for an align.</b> A physical movement key ends everything AP3 is doing (mixin path:
 * the untouched {@code keyPresses}; fallback path: the physical keys through {@code KeyMappingKeyAccessor}). A node
 * you walk into while holding a key does not fire under your hands: it fires the moment you let go while still
 * inside the box, once, and not again until you leave and come back - so walking onto a node with W held and
 * releasing is the natural hand-over, and tapping a key on a node you already fired does not fire it again. An
 * ALIGN / AXIS_ALIGN is the exception - killer560 (2026-09-21): "if I am holding a movement key and run into them
 * then it should make me stop holding my key and align me." Entering one fires it at once, hands or no hands, and
 * while it is queued or being performed {@link #isInputOverridden()} has the input mixin replace his keys with
 * AP3's own input (the physical keys are never touched), so they count as released; the moment the align completes
 * (or a stop / leap / teleport ends it) his keys are his again and, if still held, move him on the next tick.
 * <p>
 * <b>Interactions go through {@link ActionGate}</b> as {@link ActionGate.Actor#ROUTE}: the boom's hotbar swap and
 * its destroy tap, and the leap request. AP3 already fires at most one node per tick and performs one node at a
 * time, so it asks the gate at most once per tick; a refused tick simply retries the same step next tick. The two
 * rules compose: AP3's priority decides WHICH node has the executor, the gate decides WHETHER that node's packet
 * goes out this tick alongside every other feature's.
 * <p>
 * <b>Movement</b> is written as the analog {@code moveVector} through {@code mixin/Ap3InputMixin} (falling back to
 * holding the key mappings when the mixin config is not loaded, exactly like {@code RouteExecutor}). A held walk
 * moves in the world direction its yaw was recorded in <b>without turning the camera</b> by projecting that fixed
 * world direction into the player's LIVE facing frame every tick ({@link #writeMove}).
 * <p>
 * <b>Rotation</b> (LOOK only) is a wrapped delta on the running yaw through {@link RouteRotation} (Rotation 360
 * rule); nothing in this class ever calls {@code setYRot}. The camera step is bounded to one per rendered frame
 * and the node to a real-time timeout - see {@link #tickFrame()} and {@link #tickLook}.
 * <p>
 * <b>The server-side yaw is locked to the walk</b> - killer560 (2026-09-21): "serverside I am always looking in the
 * proper angle for 45 degree strafing, but client side I am not ... essentially a freecam style." Whenever a held
 * walk drives, a separate running {@link #serverYaw} is what the server receives instead of the camera yaw
 * ({@code mixin/Ap3RotationSendMixin} swaps it in around {@code sendPosition} only); it starts from the live yaw and
 * moves in bounded per-tick steps to the walk direction +-45 degrees with the "45 Degree Strafe" toggle on (the key
 * record the server sees is then W+A / W+D against THAT yaw - "always pressing w and some other movement key ... so I
 * can effectively be sprinting"), or to the walk direction exactly with it off (W only). The sprint is kept alive
 * whatever the camera does ({@code mixin/Ap3StrafeImpulseMixin}). The camera and the movement frame never see it;
 * the THIRD-PERSON model of the local player does ({@code mixin/Ap3ThirdPersonMixin}, {@link #thirdPersonModelYaw}):
 * "If I go into f5 it still looks like my head is facing the way my actual crosshair is pointed when it should be at
 * whatever angle is most optimal." When the walk ends both glide back onto the camera the same way - see
 * {@link #tickStrafe}.
 * <p>
 * <b>Modifiers</b> on any node: {@code wait:<ms>} holds the NEXT queued node that long after this one
 * ({@link #waitUntilMs}); {@code close} makes the node perform only on a manual left click or once a GUI that was
 * open has closed ({@link Step#GATE}). ANY wait - a waiting node (LEAP, LEAP_COUNTER, TERMINAL), a close gate, a
 * wait: modifier - ends on a manual LEFT-CLICK ({@link #pollClick}), read straight from GLFW: this class never
 * presses the mouse, so a press can only be the player's.
 * <p>
 * <b>Test mode</b> ({@code /ap3 testmode}): nodes run without waiting on anything the arena would have to provide
 * (terminals, teammates, close gates; a failed leap is skipped), and ANY key or mouse button stops everything.
 */
public final class Ap3Executor {

    private static final Logger LOGGER = ModLog.get("killer560smod-ap3");
    private static final String CHAT = "AP3";

    /** Mixin/steer thresholds: the 8-way key record that best matches an analog direction. */
    private static final double KEY_THRESHOLD = 0.38;
    /** A plain W press reaches {@code LocalPlayer.modifyInput}'s square mapping at 0.98 - see {@link #writeMove}. */
    private static final double VANILLA_INPUT_SCALE = 0.98;
    /** Ticks an align must sit inside the tolerance with zero velocity and no input before it counts as done. */
    /** Ticks at rest before an align counts as done. "At rest" already means under vanilla's 0.003 zeroing line,
     *  so the next tick cannot move him; one tick is enough (was 2, 2026-09-21 - regular aligns took ~9 ticks). */
    private static final int SETTLE_TICKS = 1;
    /** How far an align node may pull you in from. A queued align fires even after you walked out of its box; past
     *  this it fails instead of dragging you across the room. */
    private static final double ALIGN_REACH = 4.0;
    private static final double WALL_TOUCH = 0.02;
    private static final long LOOK_TIMEOUT_MS = 3000L;
    /** At most one camera step per 2 ms of wall time, whatever fires the render hook. */
    private static final long MIN_FRAME_STEP_NANOS = 2_000_000L;
    private static final int LEAP_TIMEOUT = 200;
    private static final int LEAP_FAIL_GRACE = 3;
    private static final int LEAP_CLICKED_GRACE = 30;
    private static final double LEAP_ARRIVED = 4.0;
    /** Ticks a Leap node lets a held-back section lever click go first; a lever still unflipped then is left behind. */
    private static final int LEAP_LEVER_WAIT = 10;
    /** A position jump of this much in ONE tick is a teleport, never running: sprinting at the 500 speed cap is
     *  ~1.4 blocks/tick. Used both for teammates leaping to you and for noticing that YOU were moved. */
    private static final double TELEPORT_JUMP = 8.0;
    private static final int BRAKE_TIMEOUT = 40;
    private static final int SWAP_TIMEOUT = 10;
    private static final int BOOM_TIMEOUT = 40;
    private static final double BOOM_REACH = 4.5;
    private static final String[] BOOM_IDS = {"INFINITE_SUPERBOOM_TNT", "SUPERBOOM_TNT"};
    private static final int GLFW_FIRST_KEY = com.killer560.hub.util.Keys.FIRST;
    private static final int GLFW_LAST_KEY = com.killer560.hub.util.Keys.LAST;
    /** 45 Degree Strafe: the server-side yaw sits this far off the walk direction (W+A / W+D strafing). */
    private static final float STRAFE_ANGLE = 45f;
    /** The server-side yaw never moves more than this in one tick - a fast flick, still a hand's flick. */
    private static final float STRAFE_MAX_STEP = 40f;
    /** Within this of its target the server-side yaw takes the (sub-half-degree) remainder and is done. */
    private static final float STRAFE_DONE = 0.5f;
    /** Most the sent yaw turns in one tick while an align steers it (a flick a hand does; under STRAFE_MAX_STEP). */
    private static final double ALIGN_YAW_STEP = 30.0;

    // ---- server-side yaw lock (a running value; the mixin sends it in place of the camera yaw) ----
    /** True while {@link #serverYaw} is what goes to the server (driving, or gliding back onto the camera yaw). */
    private static boolean strafeLock;
    /** The walk ended: gliding the server-side yaw back onto the camera yaw before letting go. */
    private static boolean strafeReturning;
    /** The running server-side yaw. Seeded from the player's own live yaw, only ever moved by wrapped deltas. */
    private static float serverYaw;
    /** {@link #serverYaw} as it was before this tick's step - the render interpolation's other end. */
    private static float serverYawO;
    // ---- the local player's third-person model (F5), drawn at the server-side yaw while it is locked ----
    /** The yaw the model was last drawn at; after the lock lets go it glides from here onto vanilla's body yaw. */
    private static float modelYaw;
    /** True from the first locked frame until the after-glide has met vanilla's body yaw. */
    private static boolean modelOwned;
    private static long modelLastNanos;
    /** +1 = server yaw is the walk direction + 45 (the server sees W+A), -1 = -45 (W+D). Picked once per hold. */
    private static int strafeSide;
    /** Per-tick fraction of the remaining turn, rolled per lock so no two turns decay identically. */
    private static float strafeSmoothing = 0.55f;
    /** The hold this lock's side was picked for (identity) - a new WALK node re-picks. */
    private static Vec3 strafeHold;
    private static boolean rotationMixinApplied;
    private static boolean sprintMixinApplied;
    /** The world unit direction the last {@link #writeMove} drove along (for re-deriving the key record). */
    private static double driveX;
    private static double driveZ;

    // ---- dev-only align timer (BuildVariant.DEV_TOOLS) ----
    /** Align nodes whose box was entered and not yet completed: {tick, wall-clock ms} at entry (identity). */
    private static final Map<Ap3Node, long[]> alignEntered = new IdentityHashMap<>();
    private static long tickCounter;

    /** GATE = waiting for the close modifier; the rest are the per-type phases. */
    private enum Step { GATE, PREP, SWAP, AIM, DO, CONFIRM }

    /** The nodes of the area you stand in, all armed; null between sections / outside the boss. */
    private static Ap3Chain chain;
    /** Nodes whose box you were inside last tick (identity) - the edge detector's memory. */
    private static final Set<Ap3Node> inside = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Nodes you entered with a movement key held: they fire the moment you let go while still inside. */
    private static final Set<Ap3Node> unfired = Collections.newSetFromMap(new IdentityHashMap<>());
    /**
     * STOP and TERM_AURA nodes that have fired during his current stay in their box (killer560, 2026-11-01: "if i hit a
     * stop node and stay in it dont have it keep overriding other nodes it should fire once then not work again till i
     * reenter it"). {@link #trigger} refuses them, whatever asks - the edge detector, a re-arm on arrival, a route
     * hand-over - and {@link #tick} drops a node the first END he is seen outside its box. Kept through
     * {@link #arm}/{@link #disarm}, so a re-arm while he stands in one cannot fire it again; emptied in a new world.
     */
    private static final Set<Ap3Node> stopSpent = Collections.newSetFromMap(new IdentityHashMap<>());
    /** The world {@link #stopSpent} belongs to (its identity hash: no reference kept to an old level). */
    private static int stopSpentLevel;
    /** Nodes with the {@code ss} modifier entered before Simon Says was done: they fire the tick it is, if he is still
     *  inside (killer560, 2026-10-18: "only trigger that node after ss finishes"). */
    private static final Set<Ap3Node> ssWaiting = Collections.newSetFromMap(new IdentityHashMap<>());
    /** WALK / RUN boxes he is inside but less centered in than another WALK / RUN he is inside: each fires the tick he
     *  becomes more centered in it than in any other (killer560, 2026-10-18: "lets say I am in two run nodes at the same
     *  time ... WHichever one i am more in the center of is the one that should toggle on that tick"). */
    private static final Set<Ap3Node> moverDeferred = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Triggered nodes waiting their turn, kept in priority order (ties keep trigger order). */
    private static final List<Ap3Node> queue = new ArrayList<>();
    /** Stopwatches entered while an align on their block was running or queued: they fire the tick it ends. */
    private static final List<Ap3Node> swHeld = new ArrayList<>();
    /** Scratch: the nodes {@link #scanBoxes} triggered this tick, for the "queued behind" report. */
    private static final List<Ap3Node> triggeredThisTick = new ArrayList<>();
    private static Vec3 lastSelfPos;
    /** His positions over the last {@value #LAGBACK_TICKS} ticks (ring): a jump back onto one is a server lagback. */
    private static final int LAGBACK_TICKS = 60;
    private static final Vec3[] recentPos = new Vec3[LAGBACK_TICKS];
    private static int recentAt;
    private static final double LAGBACK_MATCH = 0.75;

    private static Ap3Node activeNode;
    private static Step step;
    private static int stepTicks;
    private static String stopReason;
    /** An align has just finished; the route it hands over to is worth planning at once. */
    private static boolean prePlanAfterAlign;
    private static double prePlanAfterAlignX, prePlanAfterAlignZ;

    private static int cameraGraceTicks;
    private static boolean testMode;

    // ---- held walk (WALK / RUN until any other node fires) ----
    private static Vec3 holdDir;
    private static boolean holdSprint;

    private static long waitUntilMs;
    private static boolean gateSawScreen;

    // ---- manual click (the player's physical left button) ----
    private static volatile boolean clickLatch;
    private static boolean leftWasDown;

    // ---- test mode: any key / button = the player taking over ----
    private static final boolean[] keyWasDown = new boolean[GLFW_LAST_KEY + 1];
    private static final boolean[] mouseWasDown = new boolean[com.killer560.hub.util.Keys.MOUSE_LAST + 1];

    private static int selfCompletions;
    private static int terminalBaseline;
    /** Completions when a Term Aura opened a terminal (-1 none): a node between the aura and its TERMINAL (a Blink Charge banking while it is solved) must not make the terminal done before TERMINAL looks. */
    private static int termAuraOpenedAt = -1;

    // ---- leap / leap counter / look ----
    private static long leapStartMs;
    private static Vec3 leapOrigin;
    /** Ticks the active Leap node has stood back for a lever click (see {@link #LEAP_LEVER_WAIT}). */
    private static int leapLeverWait;
    private static final Map<UUID, Vec3> lastPositions = new HashMap<>();
    private static final Set<UUID> counted = new HashSet<>();
    private static int arrived;
    private static boolean lookHeld;
    private static float lookYaw;
    private static float lookPitch;
    private static long lastFrameStepNanos;

    private static BlockPos boomTarget;
    private static final Map<BlockPos, BlockState> boomBefore = new HashMap<>();
    /** Set by {@link #onGateDestroyed()} from the chat hook: Hypixel's own confirmation that a boom worked. */
    private static volatile boolean boomChatConfirmed;
    /** Half-extent of the cube of blocks a boom snapshots for its block-change confirmation. A Superboom's blast is
     *  bigger than one block, so the 6 face-neighbors the first cut sampled could all be unchanged even when the
     *  gate really broke (killer560, 2026-09-20: the gate WAS destroyed but AP3 said it wasn't). */
    private static final int BOOM_SCAN_RADIUS = 2;
    /** The P3 gate (1-3) the current boom is beside, or 0: its arch is then all the boom watches (ee3boomcheck-1124). */
    private static int boomGate;
    /** How near (blocks) a P3 gate's box the boom must stand to count as that gate's boom. */
    private static final double BOOM_GATE_REACH = 6;

    // ---- stopwatch (survives across areas; reset on world change) ----
    private static long stopwatchStartMs;
    private static long lastStopwatchMs = -1L;
    private static long stopwatchStoppedAtMs = -1L;

    private static int settleTicks;
    /** The sneak flag of the record installed THIS tick (= the crouch multiplier the NEXT travel uses). */
    private static boolean lastSneakSent;

    private static boolean mixinApplied;
    private static boolean fallbackKeysHeld;
    private static boolean warnedFallback;
    private static boolean driving;
    private static float moveX;
    private static float moveY;
    private static boolean wantForward;
    private static boolean wantBackward;
    private static boolean wantLeft;
    private static boolean wantRight;
    private static boolean wantSneak;
    /** Server ticks left of a node's {@code crouch:<n>} hold (sneak while above 0). A tick of {@link ServerTickClock}
     *  counts only if a server ping came in since the last one counted: while the server stalls the clock falls back to
     *  client ticks, and the hold then counts nothing, so lag only ever makes it longer (killer560 12-03: Spring Boots
     *  charge per server tick, "so if it lags it wont mess up"). */
    private static int crouchLeft;
    private static boolean crouchPing;
    /** A record with this hold's sneak has gone out: only a ping after that counts, so crouch:n always sends n sneak
     *  records (ap3-newroutes-1203: a ping landing between the node and the next record used to end crouch:1 unsent). */
    private static boolean crouchSent;
    private static boolean wantSprint;

    private Ap3Executor() {
    }

    /** True while AP3 is doing something: performing a node, holding a walk, or holding triggered nodes in the
     *  queue. Nodes stay ARMED regardless - this is "busy", not "armed". */
    public static boolean isRunning() {
        return activeNode != null || holdDir != null || !queue.isEmpty() || actNode != null || leapGate != null
                || edgeBrakeTicks > 0
                || jumpPendingTicks > 0 || edgeArmedTicks > 0 || wantJump;
    }

    /** True while an area's nodes are armed (you are in a boss area that has nodes). */
    public static boolean isArmed() {
        return chain != null && !chain.isEmpty();
    }

    public static boolean isTestMode() {
        return testMode;
    }

    /** {@code /ap3 testmode}: session-only, never saved - a test mode that survived a restart would surprise him. */
    public static void setTestMode(boolean on) {
        testMode = on;
        if (on) {
            snapshotButtons(Minecraft.getInstance()); // keys already down (the Enter that sent the command) are not a takeover
        }
    }

    /** Milliseconds the stopwatch has been running, or -1 when it is not. */
    public static long stopwatchRunningMs() {
        return stopwatchStartMs == 0L ? -1L : System.currentTimeMillis() - stopwatchStartMs;
    }

    /** The last stopped time in milliseconds, or -1 when none yet. */
    public static long lastStopwatchMs() {
        return lastStopwatchMs;
    }

    /**
     * Ends everything AP3 is doing: the active node, the held walk, every queued node, every key. Tells the user why
     * (chat, when chat feedback is on) if anything was actually going on. Safe to call when idle. The nodes stay
     * armed - the ones you are standing in do not fire again until you leave and re-enter their box.
     */
    public static void stop(String reason) {
        boolean wasBusy = isRunning();
        stopReason = reason;
        Ap3Node boom = actNode != null && actNode.type == Ap3Node.Type.BOOM ? actNode
                : activeNode != null && activeNode.type == Ap3Node.Type.BOOM ? activeNode : null;
        if (boom != null) {
            boomLog(boom, (actNode == boom && !actFired ? "canceled before its use went out" : "ended") + " by: " + reason);
        }
        pendingUserStop = null;
        traceEnd();
        if (com.killer560.hub.modules.Modules.installed("springboots")) {
            com.killer560.hub.dungeonalerts.SpringBootsOverlay.setCountForAp3(false);
        }
        activeNode = null;
        step = null;
        alignPredValid = false;
        lookHeld = false;
        holdDir = null;
        bendPX = bendPZ = bendVX = bendVZ = 0;
        bendDir = null;
        steerLogs = turnLogs = 0;
        waitUntilMs = 0L;
        queue.clear(); swHeld.clear();
        lastTerminalDone = null;
        if (leapGate != null) {
            LOGGER.info("[AP3] leap gate: {} #{} dropped ({}) at {}/{} leaps", leapGate.type.label(), number(leapGate),
                    reason, leapGateArrived, leapGate.leapCounter);
            droppedGate = leapGate; // a left click while he still stands in its box fires it (takeLeapGateClick)
        }
        leapGate = null;
        leapCleared.clear();
        triggeredAt.clear();
        chargeAlignPulled.clear();
        if (com.killer560.hub.blink.BlinkCharge.inShotLoop() && wasBusy) {
            shotAbort = reason == null ? "stopped" : reason; // the shot under this stop ends at its next tick
            shotAbortSerial = com.killer560.hub.blink.BlinkCharge.shotSerial();
        }
        releaseWatch = null;
        releaseResumeBy = -1L;
        blinkFreezeNext = false;
        blinkHoldPaused = false;
        releaseWaiting = false;
        // A charge AP3's Blink nodes started survives AP3 stopping (a leap, a death, a screen, his movement) only while a
        // later Blink Release node in the chain can spend it (killer560 2026-10-27: "the blink should always be saved
        // through leaps"): it is handed back to his Charge key with its bank until AP3 takes it back. With no release ahead
        // it ends here and the held answers go out: a charge handed to a Toggle key that was on held every answer ~1 s for
        // the rest of his route (his 26.3, 2026-12-01 14:55; Boom and Fast Align failed behind it).
        if (reason != null && reason.contains("AP3 turned off") || !releaseFollows(lastBlinkNode)) {
            com.killer560.hub.blink.BlinkCharge.endFor(BLINK_OWNER, "AP3 stopped (" + reason + ")");
        } else {
            com.killer560.hub.blink.BlinkCharge.handBack(BLINK_OWNER, "AP3 stopped (" + reason + ")");
        }
        underTerminalCharge = null;
        Ap3RouteRunner.stop();
        // A Block's swap still to undo: sent at once inside a tick, else by vanilla's next game-mode tick.
        BLOCK_HAND.giveBack(Minecraft.getInstance(), Minecraft.getInstance().player);
        endAim(Minecraft.getInstance().player);
        actNode = null;
        actFired = false;
        actPending = false;
        actPendingHit = null;
        termAuraStand = null;
        termAuraScreen = null;
        termAuraByFeature = false;
        placedGraceTicks = 0;
        placedBlocking = false;
        blockWatchPos = null;
        jumpPendingTicks = 0;
        edgeArmedTicks = 0;
        crouchLeft = 0;
        edgeBrakeTicks = 0; // or isRunning() stays true and every later tick says Stopped again
        boomBg = null; // its snapshot goes below, so the check could only report a false miss
        boomChatConfirmed = false;
        releaseKeys();
        RouteRotation.clear();
        lastPositions.clear();
        counted.clear();
        boomBefore.clear();
        alignEntered.clear();
        // The strafe lock is NOT dropped here: with the hold gone, tickStrafe glides the server-side yaw back onto
        // the camera yaw over the next ticks (never a snap). Only a teleport lets go at once - see onLeapHappened.
        if (wasBusy) {
            LOGGER.info("[AP3] Stopped: {}", reason);
            if (reason != null && Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.bad("Stopped"), ModChat.dim(" - " + reason));
            }
        }
    }

    public static String stopReason() {
        return stopReason;
    }

    /** The node currently being performed (for the renderer's active highlight and a bug report), or null. */
    public static Ap3Node activeNode() {
        return activeNode;
    }

    /** The armed node set, or null. */
    static Ap3Chain armedChain() {
        return chain;
    }

    /** World change: the stopwatch belongs to the fight, not the client session. */
    static void resetStopwatch() {
        stopwatchStartMs = 0L;
        lastStopwatchMs = -1L;
        stopwatchStoppedAtMs = -1L;
    }

    /** Wall-clock time the stopwatch last stopped, or -1 (the HUD hides 10 s after it - Ap3Feature.STOPWATCH_HUD). */
    public static long stopwatchStoppedAtMs() {
        return stopwatchStoppedAtMs;
    }

    /**
     * Arms {@code nodes} (the area you just entered, or the freshly reloaded file). {@code seedFromPosition} = the
     * boxes you are standing in right now count as already entered, so nothing fires until you step out and back
     * in - the rule after every placement / edit / reload only ("adding a node at your feet must not drive you").
     * Arriving in a new area - walking, leaping or teleported - never seeds: a box you arrive in fires at once.
     */
    private static void arm(Ap3Chain nodes, boolean seedFromPosition, LocalPlayer player) {
        chain = nodes;
        queue.clear(); swHeld.clear();
        inside.clear();
        unfired.clear();
        ssWaiting.clear();
        moverDeferred.clear();
        if (nodes != null && seedFromPosition && player != null) {
            Vec3 pos = player.position();
            for (Ap3Node n : nodes.nodes()) {
                if (n.contains(pos)) {
                    inside.add(n);
                }
            }
        }
    }

    /** After a placement / edit / reload: whatever box you stand in counts as already entered (see {@link #arm}).
     *  Also drops anything queued - the queued nodes may no longer exist. */
    static void resync() {
        queue.clear(); swHeld.clear();
        LocalPlayer player = Minecraft.getInstance().player;
        arm(chain, true, player);
    }

    /** Leaving the boss / AP3 off / world change: stop everything and forget the armed set. */
    static void disarm(String reason) {
        stop(reason);
        chain = null;
        lastBlinkNode = null;
        inside.clear();
        unfired.clear();
        ssWaiting.clear();
        moverDeferred.clear();
        triggeredThisTick.clear();
        lastSelfPos = null;
        java.util.Arrays.fill(recentPos, null);
    }

    /** The input mixin asks this before touching anything. */
    public static boolean isSessionActive() {
        return isRunning();
    }

    public static void onMixinApplied() {
        mixinApplied = true;
    }

    /** {@code mixin/Ap3RotationSendMixin} reports in on every {@code sendPosition} - the strafe lock is refused
     *  until it has, so a W+A key record can never go out against a yaw the server never receives. */
    public static void onRotationMixinApplied() {
        rotationMixinApplied = true;
    }

    /** {@code mixin/Ap3StrafeImpulseMixin} reports in. Without it the lock still works; the client just cannot
     *  sprint while the camera points away from the walk (the server then sees a slower, still coherent, strafe). */
    public static void onSprintMixinApplied() {
        sprintMixinApplied = true;
    }

    /**
     * From {@code mixin/Ap3RotationSendMixin}: the yaw to put in this tick's movement packet in place of the camera
     * yaw, or NaN when the camera yaw goes out as normal. A running value (Rotation 360 rule): seeded from the
     * player's own live yaw and only ever moved by bounded wrapped deltas, never wrapped itself.
     */
    public static float strafeServerYaw() {
        return strafeLock ? serverYaw : Float.NaN;
    }

    /** From {@code mixin/Ap3StrafeImpulseMixin}: the lock is driving a held walk right now (not gliding back). */
    public static boolean isStrafeDriving() {
        return strafeLockedForHold() && driving;
    }

    /**
     * From {@code mixin/Ap3ThirdPersonMixin}, once per frame the local player's model is drawn (F5): the yaw to
     * draw the body AND head at, or NaN to leave vanilla's. While the lock holds it is {@link #serverYaw}
     * interpolated across the tick, so his own third-person view shows what the server (and everyone else) is
     * told; once the lock lets go the model glides from where it was drawn last onto vanilla's body yaw with the
     * same fraction-per-tick / degrees-per-tick bounds the server-side yaw uses ({@link #stepServerYaw}), scaled to
     * the real time between frames - no pop. Render-only: nothing here is written to the player or sent anywhere.
     */
    public static float thirdPersonModelYaw(float vanillaBodyYaw, float partialTick) {
        long now = System.nanoTime();
        if (strafeLock) {
            modelYaw = serverYawO + Mth.wrapDegrees(serverYaw - serverYawO) * Mth.clamp(partialTick, 0f, 1f);
            modelOwned = true;
            modelLastNanos = now;
            return modelYaw;
        }
        if (!modelOwned) {
            return Float.NaN;
        }
        float delta = Mth.wrapDegrees(vanillaBodyYaw - modelYaw);
        if (Math.abs(delta) <= STRAFE_DONE) {
            modelOwned = false;
            return Float.NaN;
        }
        // Frames are not ticks: the per-tick glide (fraction s, at most STRAFE_MAX_STEP) sampled at dt ticks is
        // 1 - (1 - s)^dt of the remainder, capped at STRAFE_MAX_STEP * dt. dt is capped at one tick so a model that
        // was not drawn for a while (first person) does not take one big step when it next is.
        float dtTicks = Mth.clamp((now - modelLastNanos) / 50_000_000f, 0f, 1f);
        modelLastNanos = now;
        float fraction = 1f - (float) Math.pow(1.0 - strafeSmoothing, dtTicks);
        float cap = STRAFE_MAX_STEP * dtTicks;
        modelYaw += Mth.clamp(delta * fraction, -cap, cap);
        return modelYaw;
    }

    /** The lock is on for the current hold (not gliding back). Read inside {@link #writeMove}, i.e. BEFORE this
     *  tick's {@code driving} is set, which is why it does not look at that flag. */
    private static boolean strafeLockedForHold() {
        return strafeLock && !strafeReturning && holdDir != null;
    }

    /** From the input mixin: the player pressed a movement key themselves. Ends whatever AP3 is doing - the player
     *  taking the controls back always wins. Nodes stay armed; the ones you stand in re-fire only on re-entry. */
    public static void onUserMovementInput() {
        if (!isRunning()) {
            return;
        }
        if (actNode != null && actNode.type == Ap3Node.Type.BOOM && !actFired) {
            // A boom that is turning / about to use runs to its use (killer560, 2026-10-26: "if boom is actively looking
            // dont let other nodes override it"). His keys are his - the input hook leaves them alone - and the stop he
            // asked for comes the moment the use has gone out (finishAct).
            if (pendingUserStop == null) {
                boomLog(actNode, "you moved while it was aiming: your keys move you, the use still goes out, then AP3 stops");
            }
            pendingUserStop = "you moved";
            return;
        }
        stop("you moved");
    }

    /** A stop he asked for (a movement key) while a boom was aiming, carried out once its use has gone out. */
    private static String pendingUserStop;

    /** Whether a boom has started and its use has not gone out yet: nothing else may turn him meanwhile. */
    private static boolean boomAiming() {
        return (actNode != null && actNode.type == Ap3Node.Type.BOOM && !actFired)
                || (activeNode != null && activeNode.type == Ap3Node.Type.BOOM && step != Step.CONFIRM);
    }

    /** One line per boom event, so a boom that did nothing says where it stopped (2026-10-26). */
    private static void boomLog(Ap3Node node, String what) {
        LOGGER.info("[AP3] boom #{}: {}", number(node), what);
    }

    /** Driving the player this tick (the mixin asks this). Sneak alone (braking / the last bit of an alignment)
     *  still counts. */
    public static boolean isDriving() {
        return driving || wantSneak || wantJump || crouching();
    }

    /**
     * From the input mixin: an align owns the input right now, so his held movement keys are replaced by AP3's
     * own input instead of counting as a takeover (see the class doc). True from the tick an ALIGN / AXIS_ALIGN
     * is triggered - queued behind a higher-priority node or already active, gate wait included - until it
     * finishes or is ended by a stop / leap / teleport (both clear the active node and the queue).
     */
    public static boolean isInputOverridden() {
        if (activeNode != null && activeNode.type.isAlign()) {
            return true;
        }
        for (Ap3Node q : queue) {
            if (q.type.isAlign()) {
                return true;
            }
        }
        return false;
    }

    /** The {@code Input} record the mixin installs: the 8-way keys nearest the analog direction, so the
     *  {@code ServerboundPlayerInputPacket} the server sees is the plausible one for the way we move. */
    public static Input drivenInput() {
        crouchSent |= crouchLeft > 0;
        return new Input(wantForward, wantBackward, wantLeft, wantRight, wantJump, wantSneak || crouching(), wantSprint);
    }

    /**
     * The server sends its copy of his shared flags byte back to him whenever any flag in it changes (ServerEntity
     * sendDirtyEntityData goes to the player too), e.g. the sneak flag a tick after an align's crouch. That copy carries
     * the server's sprint bit of that moment, so just after he stopped sprinting he reads {@code isSprinting()} again
     * with no sprint speed modifier: vanilla then neither restarts the sprint ({@code canStartSprinting} needs it off)
     * nor moves at sprint speed, and the first RUN move after such an align went at walk speed (r1trace-1203g: 0.531
     * a tick instead of 0.690, route 1 fell at x83). From the input mixin, right before aiStep's sprint decision, while
     * a RUN drives (never in an align: its tick replica plans with whatever the live speed is, and clearing the other
     * case, the modifier left on under a flag the copy turned off, cost r1a5's align 5 ticks in r1trace-1203h): a sprint
     * flag with no modifier is cleared, and vanilla decides the sprint from the keys as it does without the echo.
     * Nothing is sent from here (aiStep's own sprint command goes out as usual).
     */
    public static void clearEchoedSprint() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || p.isInWater()) {
            return;
        }
        if (isInputOverridden()) {
            if (tickPlayedAt == tickCounter && !tickOff) {
                echoInTickAlign(p);
            }
            return;
        }
        if (!p.isSprinting()) {
            return;
        }
        AttributeInstance a = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (a != null && !a.hasModifier(SPRINT_MODIFIER)) {
            p.setSprinting(false);
            echoSprintClears++;
        }
    }

    private static final boolean AUTO_SPRINT = com.killer560.hub.modules.Modules.installed("autosprint");

    /**
     * The same echo between a tick-exact plan's tick and aiStep. Where the planned push is still the one the server expects,
     * the sprint the plan started from goes back and the plan holds. Where it is not (an old flags byte took the sprint flag
     * and this tick was to stop the sprint: no stop happens, the modifier stays and both sides move him at sprint speed),
     * putting it back moved him at the other speed and GrimAC flagged Simulation by 0.3 of a walk push. That tick goes at its
     * real speed and END plans again from where it leaves him.
     */
    private static void echoInTickAlign(LocalPlayer p) {
        AttributeInstance a = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (a == null) {
            return;
        }
        boolean sprint = p.isSprinting(), mod = a.hasModifier(SPRINT_MODIFIER);
        if (sprint == tickFrom.sprint && mod == tickFrom.mod) {
            return;
        }
        if (wantForward != playedFw > 0 || wantBackward != playedFw < 0 || wantLeft != playedSt > 0 || wantRight != playedSt < 0
                || wantSneak != playedSh || wantSprint != playedSk) {
            return; // a guard changed the plan's keys: the live sprint is the one both sides use
        }
        if (Ap3TickAlign.sameSpeed(sprint, mod, tickExpect)) {
            repairSprint(p, tickFrom.sprint);
            echoSprintClears++;
            return;
        }
        tickFrom.sprint = sprint;
        tickFrom.mod = mod;
        tickExpect.set(tickFrom);
        Ap3TickAlign.step(tickExpect, playedFw, playedSt, playedSh, playedSk, playedYaw);
        boolean drop = !supportedAt(p, tickExpect.x, p.getY(), tickExpect.z) || hazardAt(p, tickExpect.x, p.getY(), tickExpect.z);
        if (drop) { // the other push leaves the floor: no keys this tick
            clearMovement();
            playedFw = playedSt = 0;
            playedSh = playedSk = false;
            tickExpect.set(tickFrom);
            Ap3TickAlign.step(tickExpect, 0, 0, false, false, playedYaw);
        }
        LOGGER.info("[AP3] Fast Align: the server's late copy of his sprint changed this tick's speed (sprint {}, modifier {}){}",
                sprint, mod, drop ? " - no keys, its move would leave the floor" : "");
    }

    private static void repairSprint(LocalPlayer p, boolean sprint) {
        if (AUTO_SPRINT) {
            com.killer560.hub.autosprint.AutoSprintFeature.restoreSprint(p, sprint);
        } else {
            p.setSprinting(sprint);
        }
    }

    /** How often {@link #clearEchoedSprint} acted since boot (testkit: proof the repair ran). */
    private static int echoSprintClears;

    public static int echoSprintClears() {
        return echoSprintClears;
    }

    private static boolean crouching() {
        return crouchLeft > 0;
    }

    /** A node's {@code crouch:<n>}: sneak from this tick until n server ticks have passed (testkit 1203-logic-ap3-crouch-servertick). */
    static void startCrouch(int serverTicks) {
        crouchLeft = serverTicks;
        crouchPing = false; // a ping from before the node fired is not one of its ticks
        crouchSent = false;
    }

    /** {@link ServerTickClock#subscribeRawPing}: a server ping came in. */
    static void onServerPing() {
        crouchPing = crouchSent;
    }

    /** {@link ServerTickClock#subscribe}: one clock tick; it counts for the crouch hold only behind a real ping. */
    static void onServerTick() {
        if (crouchLeft > 0 && crouchPing) {
            crouchLeft--;
            crouchPing = false;
        }
    }

    /** Analog input, LEFT positive (vanilla's {@code calculateImpulse(left, right)} order). NOT unit length - the
     *  length is the speed, see {@link #writeMove}. */
    public static float moveVectorX() {
        return moveX;
    }

    /** Analog input, FORWARD positive. */
    public static float moveVectorY() {
        return moveY;
    }

    /**
     * From {@code mixin/Ap3RotationSendMixin}: true while a LOOK node's client-side-only rotation must not be sent
     * to the server. Lifted the moment the player turns the camera themselves - from then on it is their rotation
     * and it goes out normally.
     */
    public static boolean isRotationSendSuppressed() {
        if (!lookHeld) {
            return false;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return false;
        }
        if (!Activities.isRunning("autoroutes.rotation") && (Math.abs(Mth.wrapDegrees(player.getYRot() - lookYaw)) > 0.05f
                || Math.abs(player.getXRot() - lookPitch) > 0.05f)) {
            lookHeld = false;
            return false;
        }
        return true;
    }

    /** From {@link Ap3Feature}'s chat hook: YOU completed/activated a terminal, lever or device. */
    static void onSelfCompletedTerminal() {
        selfCompletions++;
    }

    /**
     * From {@link Ap3Feature}'s chat hook: Hypixel's "The gate has been destroyed!" line. This is the authoritative
     * confirmation for a boom - a Superboom's block-change can arrive a tick late or outside the sampled cube, but
     * the chat line means the gate is down (killer560, 2026-09-20: the line came through yet AP3 reported failure).
     */
    static void onGateDestroyed() {
        if (activeNode != null && activeNode.type == Ap3Node.Type.BOOM || boomBg != null) {
            boomChatConfirmed = true;
        }
    }

    /**
     * A leap (or any teleport of you) just happened, whoever caused it: AP3's own LEAP node, Fast Leap / Auto Leap
     * firing on its own, a manual Spirit Leap click, a boss teleport. Fed by {@link Ap3Feature}'s chat hook
     * (Hypixel's "You have teleported to Name!" - the same line {@code leapcounter/LeapTracker} keys its own-leap
     * suppression on) and by {@link #tick}'s own-position jump check, which also covers p3sim if it prints nothing.
     * <p>
     * killer560: "drops all movement, leaps, and then no movement on the other side unless it hits a node" - and
     * "Make sure that also happens if I am using auto leap and auto leap goes off during it even if it isnt a node."
     * So: the held walk is dropped for good (never resumed on the far side), the queue is cleared (it was for where
     * you were), every key is released, and a node mid-way (an align, a stop) is canceled - you are not there any
     * more. The one exception is AP3's own LEAP node waiting to confirm its landing: that IS this leap, so it is left
     * to finish. Nothing here touches Fast Leap: AP3 observes the leap, it never cancels, delays or re-triggers it.
     */
    /** When Hypixel's "You have teleported to Name!" (your own leap) last arrived. */
    static volatile long lastLeapLineMs;

    /** Hypixel said YOU leapt (Ap3Feature's anchored line). */
    static void onLeapLine() {
        lastLeapLineMs = System.currentTimeMillis();
    }

    /** True when another player stands within 1.5 blocks of him: a leap lands on its target. */
    private static boolean landedOnPlayer(LocalPlayer player) {
        for (net.minecraft.world.entity.player.Player other : player.level().players()) {
            if (other != player && other.distanceToSqr(player) <= 1.5 * 1.5) {
                return true;
            }
        }
        return false;
    }

    /** A jump that lands within {@value #LAGBACK_MATCH} blocks of where he stood in the last few seconds, with no leap
     *  of his (Hypixel's leap line, a landing on a player, AP3's own leap) behind it. */
    private static boolean isLagback(LocalPlayer player, Vec3 pos) {
        if (System.currentTimeMillis() - lastLeapLineMs < 3000L || landedOnPlayer(player)
                || (activeNode != null && activeNode.type == Ap3Node.Type.LEAP && step == Step.CONFIRM)) {
            return false;
        }
        for (Vec3 p : recentPos) {
            if (p != null && p.distanceToSqr(pos) <= LAGBACK_MATCH * LAGBACK_MATCH) {
                return true;
            }
        }
        return false;
    }

    static void onLeapHappened(String why) {
        RouteRotation.rebase(); // the teleport's own camera change is not the player's mouse
        // The server just set our rotation itself (a teleport carries one), so the running server-side yaw is
        // stale: let go now rather than glide a value the server no longer holds back onto the camera.
        releaseStrafeNow();
        boolean ownLeapConfirming = activeNode != null && activeNode.type == Ap3Node.Type.LEAP && step == Step.CONFIRM;
        if (!ownLeapConfirming) {
            stop(why);
            return;
        }
        holdDir = null;
        queue.clear(); swHeld.clear();
        jumpPendingTicks = 0;
        edgeArmedTicks = 0;
        crouchLeft = 0;
        clearMovement();
        releaseKeys();
    }

    /**
     * Per render frame: the smooth camera step (LOOK) and a frame-rate poll of the mouse button so a short click
     * between two ticks is never missed.
     * <p>
     * killer560 (2026-09-20): "I used the look node and instantly my game dropped to sub 1fps ... Make sure it isn't
     * making me look thousands of times a second." The step is taken only while a LOOK is actually turning the
     * camera, at most once per {@value #MIN_FRAME_STEP_NANOS} ns however many times the level-render hook fires in
     * a frame, and the node itself ends after {@value #LOOK_TIMEOUT_MS} ms of wall time even if the controller
     * never reports settled - so a LOOK can neither spin nor stay armed.
     */
    static void tickFrame() {
        if (Activities.isRunning("autoroutes.rotation") && activeNode != null && activeNode.type == Ap3Node.Type.LOOK) {
            long now = System.nanoTime();
            if (now - lastFrameStepNanos >= MIN_FRAME_STEP_NANOS) {
                lastFrameStepNanos = now;
                RouteRotation.frame();
            }
        }
        pollClick(Minecraft.getInstance());
    }

    /**
     * Call at the END of every client tick while AP3 is enabled and the boss gate is open (the feature applies both
     * first). {@code current} is the node set for the boss room (null when AP3 is not live); {@code arrival} is true
     * on the tick the area changed - which, since the boss room became ONE area (2026-09-23), means entering or
     * leaving the boss rather than crossing between sections.
     * <p>
     * That change fixed a bug worth recording, because the mechanism is not obvious. An arrival re-arms WITHOUT
     * seeding ({@code arm(current, !arrival, player)}), so every box he is standing in fires again on the next
     * tick. While each P3 section was its own area, crossing a section boundary was an arrival - so a STOPWATCH
     * sitting inside a FAST_ALIGN at the END of a section fired once on entry and again on the re-arm, which is
     * killer560's "it proc's the stopwatch twice" (2026-09-27), and swapping the chain is the "lag for a minor
     * second" he saw with it. A stopwatch in any other fast align never sat on a boundary, which is exactly why
     * that one behaved. One area for the whole room means no mid-fight arrival, so it cannot happen again.
     */
    static void tick(Minecraft client, Ap3Chain current, boolean arrival) {
        tickCounter++;
        tickBoomBackground(client);
        trackTerminalClose(client);
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            disarm("world change");
            return;
        }
        // YOU were moved 8+ blocks in one tick: a leap (auto, manual or ours), an etherwarp, a boss teleport. With
        // no previous position (first tick in the boss, a rejoin) the origin is unknown and treated the same way.
        Vec3 pos = player.position();
        if (System.identityHashCode(client.level) != stopSpentLevel) {
            stopSpentLevel = System.identityHashCode(client.level); // a new world (the next run's boss): nothing is spent there
            stopSpent.clear();
        }
        if (!stopSpent.isEmpty()) {
            stopSpent.removeIf(n -> !n.contains(pos)); // he left its box: the next entry fires it again
        }
        // A Blink shot runs this tick once per shot tick (Ap3Feature's shot-tick END hook), so a shot never moves him 8
        // blocks between two of these: the line holds inside a shot too.
        boolean jumped = lastSelfPos == null || pos.distanceTo(lastSelfPos) >= TELEPORT_JUMP;
        if (current != chain) {
            // A new area, or the file was reloaded (new objects). The held walk and the node being performed carry
            // on - a walk from S1's last node has to survive the gap into S2 - but whatever was queued was for the
            // old area. Arriving in a new area, whether you walked, leapt or were teleported into it: the boxes you
            // are in fire at once - killer560 (2026-09-21): "it should always continue the second you hit a node no
            // matter what section you are supposed to be in" (the old Continue Into Next Section toggle is gone).
            // A reload is different: nothing you stand in fires until you re-enter.
            arm(current, !arrival, player);
        }
        if (lastSelfPos != null && jumped && isLagback(player, pos)) {
            // Only his own teleports cancel the route (killer560 12-12, option A): a server lagback onto a spot he
            // stood on moments ago is reported by onServerPositionPacket and AP3 carries on from there.
            LOGGER.info("[AP3] {} block jump back onto a recent position: a server lagback, carrying on",
                    String.format(Locale.US, "%.1f", pos.distanceTo(lastSelfPos)));
        } else if (lastSelfPos != null && jumped) {
            onLeapHappened("you leapt");
            // Only a LEAP pulls him into an align beside the landing (killer560, 2026-10-27: "only have leaps pull me
            // to aligns not the others"): Hypixel's own leap line just now, or a landing on another player (a leap
            // always puts you on one; p3sim prints no line). Other teleports and Blink releases do not pull.
            if (System.currentTimeMillis() - lastLeapLineMs < 3000L || landedOnPlayer(player)) {
                arrivalPullTicks = ARRIVAL_PULL_TICKS;
                arrivalPullWhy = "a leap";
            }
        }
        lastSelfPos = pos;
        recentPos[recentAt] = pos;
        recentAt = (recentAt + 1) % LAGBACK_TICKS;
        tickReleaseWatch(client, player);
        if (player.isDeadOrDying() || player.isSpectator() || com.killer560.hub.leapmenu.PartyTracker.selfDead(client)
                || McCompat.screen(client) instanceof net.minecraft.client.gui.screens.DeathScreen) {
            stop("you died");
            applyFallbackKeys(client);
            return;
        }
        boolean busy = isRunning();
        // A mod screen is no screen (util/ModScreens), except AP3's own route editor: a node half edited there must not run.
        boolean screenOpen = com.killer560.hub.util.ModScreens.blocksRoute(client) || McCompat.screen(client) instanceof Ap3EditScreen;
        if (busy) {
            if (screenOpen && !screenAllowed() && !gateOnlyWaiting()) {
                stop("a screen opened");
                return;
            }
            if (!screenOpen && !Ap3FreezeState.isFrozen() && userPressedMovementKeyInFallback(client)) {
                stop("you moved");
                return;
            }
        }
        if (testMode) {
            // Polled every tick so the snapshot stays fresh; only a press while something is going on is a takeover.
            // (Frozen: the step keys are presses too, and never a takeover.)
            boolean pressed = anyNewButton(client) && !Ap3FreezeState.isFrozen();
            if (pressed && busy && McCompat.screen(client) == null) {
                stop("you took control (test mode)");
                return;
            }
        }
        if (cameraGraceTicks > 0) {
            cameraGraceTicks--;
        } else if (Activities.isRunning("autoroutes.rotation") && RouteRotation.userMovedCamera(player)) {
            stop("you moved the camera");
            return;
        }
        pollClick(client);
        if (clickLatch) {
            clickLatch = false;
            if (isRunning()) {
                if (testMode) {
                    stop("you took control (test mode)");
                    return;
                }
                consumeClick(client); // a click with nothing waiting is just a click
            }
        }
        try {
            droveLastTick = isDriving(); // before clearMovement: did AP3 drive the tick just played (the approach steer asks)
            clearMovement(); // every node writes its own input; the held walk fills in below when none did
            finishAct(player); // a USE / BLOCK / BOOM sent this tick (just ahead of the movement packet that carried its aim)
            // With a screen the active node did not ask for open (chat, inventory, the mod menu) nothing new is
            // entered or begun - a box is "walked into" when you can act; the edge is seen once the screen closes.
            // The same while a sim landing is still settling: a node begun before the floor has reached the client falls a tick
            // and is put back mid-start (s4menustart-1202).
            boolean canAct = (!screenOpen || screenAllowed()) && !com.killer560.hub.dungeon.SimHooks.arrivalHolding();
            triggeredThisTick.clear();
            if (canAct) {
                scanBoxes(client, player);
            }
            if (waitUntilMs > 0L) {
                if (System.currentTimeMillis() < waitUntilMs) {
                    reportQueued();
                    applyJumps(player);
                    applyHold(player);
                    applyFallbackKeys(client);
                    return;
                }
                waitUntilMs = 0L;
            }
            tickLeapGate(client, player);
            if (canAct && leapGate != null) {
                chargeUnderTerminal(player, leapGate); // he stands still for the wait: a charge queued behind it banks meanwhile
            }
            endStrayTerminalCharge(player);
            dropLeftTerminal(client, player);
            if (canAct && leapGate == null) {
                // LOOK, STOPWATCH, WALK / RUN, JUMP, EDGE and USE do not wait for the executor - see fireInstant.
                fireInstant(client, player);
            }
            if (canAct && activeNode != null && activeNode.type == Ap3Node.Type.BOOM && step == Step.CONFIRM
                    && queuedAlign() != null) {
                // His live log (2026-10-27 15:11:04 and 15:11:40): Fast Align #34 queued while boom #39 waited 40 ticks for
                // its gate, then the boom's "didn't break anything" stopped AP3 and the align went with it. The use has
                // gone out; waiting to see the gate break aims at nothing - it goes on in the background.
                boomToBackground(queuedAlign());
            }
            if (canAct && arrivalPullTicks > 0) {
                arrivalPullTicks--;
                if (activeNode == null && holdDir == null && actNode == null && leapGate == null) {
                    Ap3Node near = alignBeside(player);
                    if (near != null && !queue.contains(near)) {
                        arrivalPullTicks = 0;
                        LOGGER.info("[AP3] {} landed you {} blocks beside align #{} (not in its box) - pulling you into it",
                                arrivalPullWhy, String.format(Locale.US, "%.2f", near.horizontalDistance(player.position())),
                                number(near));
                        trigger(near);
                    }
                }
            }
            if (activeNode == null && !queue.isEmpty() && canAct && actNode == null) {
                // ONE node per tick, highest priority first; the rest wait for the following ticks. Not while a USE
                // aimed this tick is waiting for its START: a BLOCK / BOOM / align beginning now would turn him away
                // from the rotation the use is about to carry.
                Ap3Node next = nextToBegin(player);
                if (next != null) {
                    beginNode(next, player);
                }
            }
            reportQueued();
            if (activeNode != null) {
                tickNode(client, player);
            }
            if (canAct && !swHeld.isEmpty()) {
                releaseStopwatches(); // the align that held them ended in tickNode: they go in this same tick
            }
            if (chargeDoneThisTick) {
                // killer560 (2026-10-27): charge, release and run in one block - "the tick it is charged it should release
                // while holding the run". The charge finished in tickNode above, after this END's fireInstant and begin:
                // without a second pass the Run and the Release waited for the next END, and a whole real tick went by
                // between the full bank and the shot (testkit 1027-ap3-blink-combo-*, jar s2ee3-d).
                chargeDoneThisTick = false;
                if (activeNode == null && canAct && leapGate == null) {
                    fireInstant(client, player);
                    if (activeNode == null && !queue.isEmpty() && actNode == null) {
                        Ap3Node next = nextToBegin(player);
                        if (next != null) {
                            beginNode(next, player);
                            if (activeNode != null) {
                                tickNode(client, player);
                            }
                        }
                    }
                }
            }
            applyJumps(player); // first: the held walk faces straight ahead on a jump tick (see applyHoldRealYaw)
            applyHold(player);
            tickEdgeBrake(player);
            if (activeNode == null && chain != null && prePlanAfterAlign) {
                // The align that just finished is the best possible moment to start the search.
                prePlanAfterAlign = false;
                Ap3RouteRunner.prePlanNow(client, player, chain.nodes(), prePlanAfterAlignX, prePlanAfterAlignZ);
            } else if (activeNode == null && queue.isEmpty() && chain != null) {
                // Walking up to a route: plan it in the background so stepping on the first Path node moves at once.
                Ap3RouteRunner.prePlan(client, player, chain.nodes());
            }
        } catch (Exception e) {
            LOGGER.error("[AP3] Node error", e);
            stop("internal error (see log)");
            return;
        }
        applyFallbackKeys(client);
        traceAlignTick(client, player);
    }

    /**
     * The edge detector: entering a node's box (from outside) triggers it; staying inside does nothing; leaving
     * re-arms it. A box entered with a movement key held is remembered in {@link #unfired} and triggers the tick
     * you let go while still inside - once - EXCEPT an align, which fires on entry regardless and takes the keys
     * over ({@link #isInputOverridden()}). The player's keys are read physically so this is right on both the
     * mixin path (where the key mappings are untouched) and the fallback path (where AP3 holds the mappings).
     */
    private static void scanBoxes(Minecraft client, LocalPlayer player) {
        if (chain == null) {
            return;
        }
        try {
            scanBoxesNodes(client, player);
        } finally {
            lastKeys = player.input.keyPresses;
            lastYaw = player.getYRot();
            lastPitch = player.getXRot();
        }
    }

    private static void scanBoxesNodes(Minecraft client, LocalPlayer player) {
        Vec3 pos = player.position();
        boolean handsOn = !Ap3FreezeState.isFrozen() && physicalMovementKeyDown(client);
        // The WALK / RUN he is most centered in this tick, of all he stands in (killer560, 2026-10-18: two run nodes
        // slightly offset, "WHichever one i am more in the center of is the one that should toggle on that tick").
        double bestMover = Double.MAX_VALUE;
        for (Ap3Node node : chain.nodes()) {
            if (node.type.isMover() && !Ap3RouteRunner.owns(node) && node.contains(pos)) {
                bestMover = Math.min(bestMover, node.edgeFraction(pos));
            }
        }
        for (Ap3Node node : chain.nodes()) {
            if (node.type == Ap3Node.Type.NO_GO || Ap3RouteRunner.owns(node)) {
                continue; // No Go is planner data; a Path node the route is already driving must not re-queue
            }
            boolean was = inside.contains(node);
            boolean in = node.contains(pos) || node.type == Ap3Node.Type.FAST_ALIGN && (was
                    ? tickNode == node && tickCounter < tickEntryEnd // fired ahead of its box: still on its way in
                    : !alignOwnsKeys(player, handsOn) && (entersNextTick(player, node) || preSteerFires(player, node)));
            if (in && !was) {
                inside.add(node);
                if (node.type.isAlign() && Ap3Config.getInstance().isAlignTimerDev()) {
                    // Dev timer: "from the moment I enter an align to the moment it is fully aligned" - the clock
                    // starts on the entry edge, whether the node fires now, waits its turn, or waits for his hands.
                    alignEntered.put(node, new long[]{tickCounter, System.currentTimeMillis()});
                    traceStart();
                }
                if (handsOn && !node.type.isAlign() && node.type != Ap3Node.Type.STOPWATCH) {
                    unfired.add(node);
                } else {
                    fire(node, pos, bestMover);
                }
            } else if (!in && was) {
                inside.remove(node);
                unfired.remove(node);
                ssWaiting.remove(node);
                moverDeferred.remove(node);
            } else if (in && !handsOn && unfired.remove(node)) {
                fire(node, pos, bestMover);
            } else if (in && !handsOn && moverDeferred.contains(node)
                    && node.edgeFraction(pos) <= bestMover + MOVER_CENTRE_EPS) {
                // He is now more centered in this one than in the walk / run that fired before it: it takes over.
                moverDeferred.remove(node);
                triggerUnlessSs(node);
            } else if (in && ssWaiting.contains(node) && !ssPending(node)) {
                ssWaiting.remove(node);
                if (handsOn && !node.type.isAlign()) {
                    unfired.add(node); // Simon Says is done but his hands are on the keys: it fires when he lets go
                } else {
                    trigger(node);
                }
            }
        }
    }

    /** The tick an align last finished (it stopped him on its point). */
    private static long alignLandedTick = Long.MIN_VALUE;

    /**
     * The look-ahead reads the keys of the tick just played, but the keys of an align that has just landed him are its
     * braking keys, not a walk: stopped on its point with no walk held and no key down, nothing is approaching, so no other
     * align may fire from outside its box on them (ap3fwdback-1204: after Fast Align #289 stopped him at 53.3 the stale
     * keys "entered" Fast Align #248 1.5 blocks behind him, steered him back to it, and Run #290 never ran).
     * The same holds while an align is still driving: its keys steer him onto its own point, so they say nothing about
     * where he goes next (ap3-maxor-align-1204: #248's first keys read as a walk into Fast Align #289's box 1.5 blocks on,
     * #289 was queued ahead of the crystal-wait Run #288 and, the moment #248 stopped him, walked him over and dropped
     * #288). A box an align really carries him into still fires through {@code node.contains}.
     */
    private static boolean alignOwnsKeys(LocalPlayer p, boolean handsOn) {
        return activeNode != null && activeNode.type.isAlign()
                || tickCounter - alignLandedTick <= 1 && holdDir == null && !handsOn
                && p.getDeltaMovement().horizontalDistanceSqr() < 1.0e-3;
    }

    /** Two overlapping WALK / RUN boxes this close in {@link Ap3Node#edgeFraction} count as equally centered. */
    private static final double MOVER_CENTRE_EPS = 1e-6;

    /**
     * A box was entered (or his hands came off inside it): a WALK / RUN he is less centered in than another one he is
     * also inside waits in {@link #moverDeferred} until he is more centered in it; everything else goes on to
     * {@link #triggerUnlessSs}.
     */
    private static void fire(Ap3Node node, Vec3 pos, double bestMover) {
        if (com.killer560.hub.macrostop.MacroStop.automationHeld()) {
            return; // the Emergency Cancel Key hold or Map Cycler: no node starts while it lasts
        }
        if (node.type.isMover() && node.edgeFraction(pos) > bestMover + MOVER_CENTRE_EPS) {
            moverDeferred.add(node);
            return;
        }
        triggerUnlessSs(node);
    }

    /** {@link #trigger}, unless the node has the {@code ss} modifier and Simon Says is not done: then it waits in
     *  {@link #ssWaiting} and fires the tick it is, if he is still inside. */
    private static void triggerUnlessSs(Ap3Node node) {
        if (ssPending(node)) {
            if (ssWaiting.add(node) && Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.value("#" + number(node) + " " + node.type.label()), ModChat.dim(" waits for Simon Says"));
            }
            return;
        }
        trigger(node);
    }

    /** Test hook: nodes waiting for Simon Says, and WALK / RUN boxes waiting until he is more centered in them. */
    public static int ssWaitingCount() {
        return ssWaiting.size();
    }

    public static int moverDeferredCount() {
        return moverDeferred.size();
    }

    /** Test hook: this STOP / TERM_AURA has fired during his current stay in its box ({@link #stopSpent}). */
    public static boolean isStopSpent(Ap3Node node) {
        return stopSpent.contains(node);
    }

    /**
     * Fire a node because the ROUTE arrived on it, not because he walked into it.
     * <p>
     * killer560 (2026-09-23): "if i have a run node or something on a path end node then it will instead of
     * stopping on the path it will just keep doing whatever that secondary node is."
     * <p>
     * This deliberately goes round {@link #scanBoxes}'s edge detector, which cannot be relied on here for two
     * reasons: the route drove him into the box, so the entry edge may already have been spent on an earlier
     * tick, and entering a box with a movement key physically held parks the node in {@link #unfired} until he
     * lets go - which he never does, because he is running. The route reaching its end IS the trigger.
     */
    static void handOver(Ap3Node node) {
        if (node == null) {
            return;
        }
        inside.add(node);      // he is standing on it; do not let the edge detector fire it a second time
        unfired.remove(node);
        triggerUnlessSs(node);
        LOGGER.info("[AP3] Route ended on {} - carrying on with it instead of stopping.", node.describe());
    }

    /**
     * A finished route's node he stands in counts as entered. The box scan skips the nodes a route drives, so it would
     * read his standing there as a fresh entry and run the end node again as a route of its own, with one more key tick
     * while he still slides.
     */
    static void reached(Ap3Node node, LocalPlayer player) {
        if (node.contains(player.position())) {
            inside.add(node);
        }
    }

    /** Queues a triggered node in priority order. A node already waiting or being performed is not queued again -
     *  stepping out and back in while it waits its turn must not fire it twice. */
    private static void trigger(Ap3Node node) {
        if (node == activeNode || node == actNode) {
            return;
        }
        if (node.skippedForBlinkOff()) {
            LOGGER.info("[AP3] {} #{} skipped: Blink is off", node.type.label(), number(node));
            return;
        }
        if (stopSpent.contains(node)) {
            LOGGER.info("[AP3] {} #{}: already fired while you are in its box - fires again only after you leave and re-enter",
                    node.type.label(), number(node));
            return;
        }
        for (Ap3Node q : queue) {
            if (q == node) {
                return;
            }
        }
        if (node.crouchTicks > 0) {
            // crouch:<n> (ap3-newroutes-1203): sneak from the next installed record on, the tick the node fires
            startCrouch(node.crouchTicks);
            LOGGER.info("[AP3] {} #{}: crouch {} server ticks", node.type.label(), number(node), node.crouchTicks);
        }
        int p = node.type.priority();
        int at = queue.size();
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).type.priority() > p) {
                at = i;
                break;
            }
        }
        queue.add(at, node);
        triggeredThisTick.add(node);
        triggeredAt.put(node, tickCounter);
    }

    /** The nodes triggered this tick that did NOT fire this tick - say so, so a boom that fires "late" is
     *  understood as the priority (or a wait) at work, not a miss. */
    private static void reportQueued() {
        if (triggeredThisTick.isEmpty()) {
            return;
        }
        for (Ap3Node node : triggeredThisTick) {
            boolean waiting = false;
            for (Ap3Node q : queue) {
                if (q == node) {
                    waiting = true;
                    break;
                }
            }
            if (!waiting) {
                continue;
            }
            String behind = activeNode != null ? "behind #" + number(activeNode) + " " + activeNode.type.label()
                    : waitUntilMs > 0L ? "behind a wait" : "(" + queue.size() + " waiting)";
            if (Ap3Config.getInstance().isChatFeedback()
                    && Ap3Config.getInstance().getMessageDetail() == Ap3Config.MessageDetail.DETAILED) {
                chat(ModChat.dim("Queued "), ModChat.value("#" + number(node) + " " + node.type.label()), ModChat.dim(" " + behind));
            }
        }
        triggeredThisTick.clear();
    }

    /** A manual left click ends whatever is waiting: the wait: modifier, a close gate, or a waiting node.
     *  killer560: "if I ever left click manually, then it should act like the terminal was completed. Same thing
     *  for leaps or any other type of wait modifier." One mechanism for every kind of wait. */
    private static boolean consumeClick(Minecraft client) {
        boolean feedback = Ap3Config.getInstance().isChatFeedback();
        if (waitUntilMs > 0L) {
            waitUntilMs = 0L;
            if (feedback) {
                chat(ModChat.text("Skipped wait"), ModChat.dim(" - you clicked"));
            }
            return true;
        }
        if (activeNode != null && step == Step.GATE) {
            releaseGate("you clicked");
            return true;
        }
        if (activeNode != null && activeNode.type.isWaiting()) {
            Ap3Node skipped = activeNode;
            if (feedback) {
                chat(ModChat.text("Skipped "), ModChat.value("#" + number(skipped) + " " + skipped.type.label()),
                        ModChat.dim(" - you clicked"));
            }
            finishNode();
            applyFallbackKeys(client);
            return true;
        }
        return false;
    }

    private static boolean screenAllowed() {
        if (termAuraScreenOpen()) {
            return true;
        }
        if (leapGate != null && leapGate.closeGate) {
            return true; // the terminal the close gate is waiting on
        }
        if (activeNode == null) {
            return false;
        }
        if (activeNode.type == Ap3Node.Type.TERM_AURA) {
            // The terminal it clicked opened (a container): tickTermAura finishes on it this tick. Chat or the menu
            // still stops it, as before.
            return McCompat.screen(Minecraft.getInstance())
                    instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>;
        }
        // The terminal GUI is the whole point of a TERMINAL node; the leap menu may show while LeapManager clicks it;
        // a close-gated node is waiting for exactly a GUI to open and close.
        return activeNode.type == Ap3Node.Type.TERMINAL
                || (activeNode.type == Ap3Node.Type.LEAP && Activities.isRunning("leap"))
                || step == Step.GATE;
    }

    /** The terminal a Term Aura node opened, while it is still the open screen: AP3 asked for it, so the chain carries
     *  on under it (a TERMINAL node after it waits for it to be done) instead of stopping on "a screen opened". Until
     *  2026-10-07 the node's own success stopped everything, a tick after the terminal opened (testkit 416/417). */
    private static boolean termAuraScreenOpen() {
        net.minecraft.client.gui.screens.Screen now = McCompat.screen(Minecraft.getInstance());
        if (termAuraScreen != null && now != termAuraScreen) {
            termAuraScreen = null;
            termAuraByFeature = false;
        }
        if (termAuraScreen == null && now instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                && com.killer560.hub.util.AutoHooks.termAura != null
                && com.killer560.hub.util.AutoHooks.termAura.clickedWithinMs(1000L)) {
            // Terminal Aura clicked a stand while he walked (ap3auralook-1116, "My auras can never affect my movement"): the
            // terminal it opened must not stop the route, so the walk carries on under it like a Term Aura node's.
            termAuraScreen = now;
            termAuraByFeature = true;
        }
        return termAuraScreen != null;
    }

    private static void beginNode(Ap3Node node, LocalPlayer player) {
        if (node.type == Ap3Node.Type.STOP || node.type == Ap3Node.Type.TERM_AURA) {
            stopSpent.add(node); // once per entry: not again until he has left its box
        }
        activeNode = node;
        stepTicks = 0;
        settleTicks = 0;
        leapLeverWait = 0;
        gateSawScreen = false;
        if (!node.type.isMover() && !node.keepsHoldNow()) {
            // "keep me walking until i hit a different node" - this is that node, whatever it is. A WALK / RUN
            // replaces the hold with its own instead; a JUMP / EDGE jumps without ending it.
            holdDir = null;
        }
        if (!node.keepsHoldNow()) {
            // A jump / edge armed by a walk's modifier belongs to that walk - it ends here (a new WALK / RUN re-arms its
            // own from its modifier when it finishes).
            jumpPendingTicks = 0;
            edgeArmedTicks = 0;
        }
        // The close suffix is held by the node gate before the node begins (nextToBegin), not by a step of its own.
        step = Step.PREP;
    }

    /**
     * The {@code ss} modifier and Simon Says not done yet this run (the S1 device's "completed a device!" line,
     * {@code leveraura.P3SectionTracker}). Never in test mode, which waits on nothing the arena provides.
     */
    private static boolean ssPending(Ap3Node node) {
        return node.ssGate && !testMode && !com.killer560.hub.leveraura.P3SectionTracker.ssCompleted();
    }

    /** A node failed: it ends, and so does everything else (the hold, the queue) - the nodes behind it were placed
     *  assuming it worked, and standing down is the only safe default. Re-enter a box to go again. */
    private static void failNode(String reason) {
        stop(reason);
    }

    private static void finishNode() {
        if (activeNode != null && activeNode.type.isAlign()) {
            traceEnd();
            // An align has just put him exactly where a route would start. Ask for that route now rather than when
            // he reaches its first node - see Ap3RouteRunner.prePlanNow.
            prePlanAfterAlignX = activeNode.x;
            prePlanAfterAlignZ = activeNode.z;
            prePlanAfterAlign = true;
            dropMoversBefore(activeNode);
            alignLandedTick = tickCounter;
        }
        if (activeNode != null && activeNode.type == Ap3Node.Type.CRYSTAL
                && com.killer560.hub.modules.Modules.installed("springboots")) {
            com.killer560.hub.dungeonalerts.SpringBootsOverlay.setCountForAp3(false);
        }
        // Release the camera as soon as the node is done - a finished LOOK must not keep pulling the view back.
        RouteRotation.clear();
        // ...and drop the grace window with it. Click-skipping a LEAP used to leave 205 ticks of grace
        // running, which silently made the next LOOK node uninterruptible by the mouse (2026-09-16 review).
        cameraGraceTicks = 0;
        applyModifiers(activeNode);
        activeNode = null;
        step = null;
    }

    /** A node is done: its jump / edge and {@code wait:} modifiers take effect (the active node's, or an instant one's). */
    private static void applyModifiers(Ap3Node node) {
        if (node != null && node.jumpMod != Ap3Node.JumpMod.NONE) {
            // The jump / edge modifier: the node has done its part (a walk is now held, an align has landed) -
            // arm the jump exactly like a JUMP / EDGE node would.
            if (node.jumpMod == Ap3Node.JumpMod.EDGE) {
                edgeArmedTicks = EDGE_WAIT_TICKS;
            } else {
                jumpPendingTicks = JUMP_WAIT_TICKS;
            }
        }
        if (node != null && node.waitAfterMs > 0) {
            // "/ap3 add walk wait:1000 waits 1000ms after that node" - the next queued node waits that long; a
            // held walk keeps going meanwhile.
            waitUntilMs = System.currentTimeMillis() + node.waitAfterMs;
        }
    }

    /**
     * The nodes that do not wait for the executor (killer560, 2026-10-06: "look nodes mean that the second I hit the
     * look node I should be looking that direction tick 1" and "Same concept for use nodes they should go off the
     * tick i enter it"). Run on the tick their box is entered, straight after the scan, whatever node is being
     * performed or queued ahead of them - one node per tick still holds for everything else:
     * <ul>
     * <li>LOOK and STOPWATCH: always. A look only moves the view, a stopwatch is a timestamp.</li>
     * <li>WALK / RUN, JUMP, EDGE: unless a node that owns the movement (STOP, an align, LEAP, PATH) is being
     *     performed or is queued ahead of them - "stop, then walk" in one box still brakes first.</li>
     * <li>USE: unless something else is aiming or turning him (an align, BLOCK / BOOM, PATH, a leap, a terminal, a
     *     pre-aim, another USE) - the aim cannot serve two nodes in one tick, so it waits its turn instead.</li>
     * </ul>
     * A STOP or align that has to wait for the active node still ends the held walk the tick it is hit ("if i hit a
     * stop node or align node" it stops) - its own braking / aligning waits its turn. A node with the {@code close}
     * modifier always takes the normal path (its gate is the point), and so does everything behind a {@code wait:}.
     */
    private static boolean gated(Ap3Node node) {
        return ((node.closeGate || node.sectionDone > 0 || node.crystalWait > 0 || phaseWaits(node)) && !testMode)
                || (node.leapCounter > 0 && !leapCleared.contains(node));
    }

    /**
     * A WALK / RUN queued while an align owned movement stays queued after he leaves its box, so when the align ends
     * every queued mover fires and the last one wins (ap3setback-1116: an align crossed WALK #38 then RUN #39, and RUN
     * #39's direction from the align spot ran him off the platform). Such a mover yields to a queued one he still stands in.
     */
    /**
     * An align just landed: a WALK / RUN that comes BEFORE it in the chain and was queued on the way in (its box crossed
     * while the align owned movement) is spent, not a walk to start from the align point. ap3-eeend-jitter-1201: his EE3
     * ended on Fast Align #118 entered through RUN #116's box; #116 fired when the align ended, and its walk, steered back
     * at the align point by fallSteer, threw him back and forth 0.5 blocks every tick until he took over.
     */
    private static void dropMoversBefore(Ap3Node align) {
        if (chain == null) {
            return;
        }
        int at = chain.nodes().indexOf(align);
        if (at < 0) {
            return;
        }
        queue.removeIf(q -> {
            int qi = q.type.isMover() ? chain.nodes().indexOf(q) : -1;
            boolean stale = qi >= 0 && qi < at;
            if (stale) {
                LOGGER.info("[AP3] {} #{} dropped: crossed on the way into align #{}, which it comes before",
                        q.type.label(), number(q), number(align));
            }
            return stale;
        });
    }

    private static Ap3Node moverHeIsIn(Ap3Node node, Vec3 pos) {
        if (node.contains(pos)) return null;
        for (Ap3Node q : queue) {
            if (q != node && q.type.isMover() && q.contains(pos) && !gated(q)) return q;
        }
        return null;
    }

    private static void fireInstant(Minecraft client, LocalPlayer player) {
        boolean movementOwned = activeNode != null && activeNode.ownsMovementNow();
        releaseStopwatches();
        Ap3Node firedIn = null; // a WALK / RUN fired this pass that he stands in
        for (int i = 0; i < queue.size(); ) {
            Ap3Node node = queue.get(i);
            if (node.type == Ap3Node.Type.STOPWATCH && alignOver(node)) {
                queue.remove(i); // an align is working on this block: the stopwatch goes the tick it is done
                swHeld.add(node);
                continue;
            }
            boolean gated = gated(node);
            boolean fire = !gated && switch (node.type) {
                case STOPWATCH -> true;
                case LOOK -> !boomAiming(); // it would turn him off the boom's look before its use: it waits its turn
                case WALK, RUN, JUMP, EDGE -> !movementOwned;
                case USE -> !aimBusy(client);
                default -> false;
            };
            if (!fire) {
                if (node.ownsMovementNow()) {
                    movementOwned = true;
                    if (node.type != Ap3Node.Type.LEAP && node.type != Ap3Node.Type.PATH) {
                        endHold(); // a STOP / align still ends the run now, even if its own work waits its turn
                    }
                }
                i++;
                continue;
            }
            queue.remove(i);
            if (node.type == Ap3Node.Type.STOPWATCH) {
                fireStopwatch(node);
                continue;
            }
            switch (node.type) {
                case LOOK -> doLook(player, node);
                case WALK, RUN -> {
                    Ap3Node other = firedIn != null && !node.contains(player.position()) ? firedIn
                            : moverHeIsIn(node, player.position());
                    if (other == null && node.contains(player.position())) firedIn = node;
                    if (other != null) {
                        LOGGER.info("[AP3] {} #{} dropped: it waited while you left its box, and {} #{} that you are in"
                                + " goes instead", node.type.label(), number(node), other.type.label(), number(other));
                        continue;
                    }
                    jumpPendingTicks = 0;
                    edgeArmedTicks = 0;
                    holdDir = node.dir();
                    holdNode = node;
                    holdStartY = player.getY();
                    holdSprint = node.type == Ap3Node.Type.RUN;
                }
                case JUMP -> jumpPendingTicks = JUMP_WAIT_TICKS;
                case EDGE -> edgeArmedTicks = EDGE_WAIT_TICKS;
                case USE -> {
                    if (!armAct(node, player)) {
                        return; // failed: everything stopped
                    }
                    continue; // modifiers apply when it has gone out (finishUse)
                }
                default -> {
                }
            }
            applyModifiers(node);
            if (waitUntilMs > 0L) {
                return; // its wait: holds whatever is behind it
            }
        }
    }

    // ---- the leapcounter: suffix (killer560, 2026-10-26) ----------------------------------------------------------
    //
    // "if i have a leapcounter on a node then it shouldnt be able to fire any node other than align till that counter
    // goes off": a node carrying leapcounter:<n> is taken off the queue when its turn comes and held (leapGate) until n
    // teammates have leapt to him, counted the way the Leap Counter node always counted (a teammate who moves 8+ blocks
    // in one tick and lands within the Leap Detect Radius). While it holds, his walk is ended (he stays where he is),
    // nothing fires on entry, and only aligns are begun; every other node reached meanwhile waits in the queue, in its
    // order. On the count the held node goes back to the front of the queue and runs, then the rest.

    /** The node holding everything for its leap count, or null. */
    private static Ap3Node leapGate;
    private static int leapGateArrived;
    /** Nodes whose count has come: they begin normally (once). */
    private static final java.util.Set<Ap3Node> leapCleared =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** Test hook (testkit 1026-ap3-leapgate-*): count a teleporting player whatever its UUID version - the testkit's fake
     *  players have name-based (version 3) UUIDs, which the counter otherwise skips as NPCs. */
    private static boolean leapCountAnyPlayer;

    public static void setLeapCountAnyPlayerForTest(boolean any) {
        leapCountAnyPlayer = any;
    }

    /** The node the leap gate is holding, or null (testkit). */
    public static Ap3Node leapGateNode() {
        return leapGate;
    }

    /** His queued left clicks, taken before vanilla sees them, and the attack key let go. */
    private static boolean takeAttackClick(Minecraft client) {
        boolean clicked = false;
        while (client.options.keyAttack.consumeClick()) {
            clicked = true;
        }
        if (clicked) {
            HeldKeys.press(client.options.keyAttack, false);
        }
        return clicked;
    }

    /**
     * START: his real left click while a leapcounter: node waits means "fire now" (killer560, 2026-10-26: "on a
     * leapcounter node if i left click it should fire as well"). Taken the way Auto Routes takes a skip click
     * (RouteExecutor.takeSkipClick): the attack key's queued clicks are consumed before vanilla's handleKeybinds sees
     * them, never under a screen, so no swing or dig goes out. The count is treated as met; tickLeapGate releases the
     * node at END and the nodes held behind it follow in order. The GLFW click latch is cleared too, so the same press
     * does not also skip whatever begins next.
     */
    private static void takeLeapGateClick(Minecraft client) {
        if (McCompat.screen(client) != null || client.options == null) {
            return;
        }
        if (leapGate == null) {
            takeDroppedGateClick(client);
            return;
        }
        if (!takeAttackClick(client)) {
            return;
        }
        clickLatch = false;
        leftWasDown = true;
        leapGateArrived = Math.max(leapGateArrived, leapGate.leapCounter);
        gateCloseDone = true;
        gateSectionSkipped = true;
        gateCrystalSkipped = true;
        if (leapGate.sectionDone > 0) {
            LOGGER.info("[AP3] section gate: {} #{} sectiondone:{} skipped by left click", leapGate.type.label(),
                    number(leapGate), leapGate.sectionDone);
        }
        if (leapGate.leapCounter > 0) {
            LOGGER.info("[AP3] leap gate: {} #{} leap counter skipped by left click ({}/{} counted)", leapGate.type.label(),
                    number(leapGate), leapGateCountedReal, leapGate.leapCounter);
        }
        if (leapGate.closeGate) {
            LOGGER.info("[AP3] close gate: {} #{} close skipped by left click", leapGate.type.label(), number(leapGate));
        }
        if (Ap3Config.getInstance().isChatFeedback()) {
            chat(ModChat.text("Wait skipped"), ModChat.dim(" - you clicked (#" + number(leapGate) + ")"));
        }
    }

    // ---- the close suffix (killer560, 2026-10-27: "ap3 needs a close suffix to only go after a terminal is closed") ----
    //
    // A node carrying `close` is held by the same gate as leapcounter: (only aligns run meanwhile, a left click skips)
    // until a terminal screen - matched by title the way the terminal solver matches it (terminals/TerminalType.match) -
    // goes from open to closed AFTER the node was reached. A terminal he finished while standing in the node's box before
    // its turn came counts too. So "walk close" at a terminal: he walks in, does the terminal, closes it, and goes.

    /** tickCounter at the last END a terminal screen had just closed; -1 = never. */
    private static long lastTerminalCloseTick = -1L;
    private static boolean terminalWasOpen;
    /** When each queued node was reached (triggered). */
    private static final java.util.Map<Ap3Node, Long> triggeredAt = new java.util.IdentityHashMap<>();
    private static boolean gateCloseDone;
    private static long gateSinceTick;

    /** Every END, AP3 running or not: notes the tick a terminal screen closed. */
    private static void trackTerminalClose(Minecraft client) {
        net.minecraft.client.gui.screens.Screen sc = McCompat.screen(client);
        boolean open = sc instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                && com.killer560.hub.terminals.TerminalType.match(sc.getTitle().getString()) != null;
        if (terminalWasOpen && !open) {
            lastTerminalCloseTick = tickCounter;
            if (leapGate != null && leapGate.closeGate) {
                LOGGER.info("[AP3] close gate: a terminal closed at tick {}", tickCounter);
            }
        }
        terminalWasOpen = open;
    }

    // ---- the sectiondone:<n> suffix (killer560, 2026-10-27: "add a suffix for leap on section end ... it should be any
    // section not just the one I am actively standing in") ----
    //
    // Held by the same gate until P3 section n (1-4) is complete this run, read from leveraura.P3SectionTracker, which
    // follows Hypixel's own "(n/m)" objective lines (name group [A-Za-z0-9_]{1,16}, anchored), the gate line and the core
    // line, resets on Goldor's opening line and on a world change, and clears its count when the section changes - so a
    // finished S1 count can never answer for S2. No position check: he can wait in S4 for S3 to end.
    private static boolean gateSectionSkipped;
    private static boolean gateSectionLogged;

    /** The gate a stop dropped while it waited (a screen, a movement key...). He is often still standing in its box,
     *  where nothing re-fires until he re-enters: a left click there fires it (2026-10-27, "sometimes left clicking
     *  didn't make it skip and I would have to walk off the node and back onto it"). */
    private static Ap3Node droppedGate;

    /** True while the only thing AP3 is doing is a gate waiting: nothing moves, aims or uses for it. */
    private static boolean gateOnlyWaiting() {
        return leapGate != null && activeNode == null && holdDir == null && actNode == null;
    }

    private static String gateKind(Ap3Node node) {
        return node.leapCounter > 0 ? "leap" : node.closeGate ? "close" : node.sectionDone > 0 ? "section" : node.crystalWait > 0 ? "crystal" : node.phaseWait ? "phase" : "leap";
    }

    /** What a gate waits for, in words: "2 leaps", "a terminal to close", "section 3 to be done", joined by "and". */
    private static String waitWords(Ap3Node node) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (node.leapCounter > 0) {
            parts.add(node.leapCounter + (node.leapCounter == 1 ? " leap" : " leaps"));
        }
        if (node.closeGate) {
            parts.add("a terminal to close");
        }
        if (node.sectionDone > 0) {
            parts.add("section " + node.sectionDone + " to be done");
        }
        if (node.crystalWait > 0) {
            parts.add(node.crystalWait + (node.crystalWait == 1 ? " crystal" : " crystals") + " to be placed");
        }
        if (node.phaseWait) {
            parts.add("the next phase to finish");
        }
        return parts.isEmpty() ? "nothing" : String.join(" and ", parts);
    }

    /** START with no gate holding: a left click while he stands in the box of a gate a stop dropped fires that node. */
    private static void takeDroppedGateClick(Minecraft client) {
        Ap3Node node = droppedGate;
        if (node == null) {
            return;
        }
        if (chain == null || !chain.nodes().contains(node) || !inside.contains(node)) {
            droppedGate = null; // he left it (or the route changed): an ordinary re-entry fires it again
            return;
        }
        if (activeNode != null || holdDir != null || actNode != null || !queue.isEmpty()) {
            return; // something else is running: this click is not for the dropped gate
        }
        if (!takeAttackClick(client)) {
            return;
        }
        clickLatch = false;
        leftWasDown = true;
        droppedGate = null;
        leapCleared.add(node);
        queue.add(0, node);
        LOGGER.info("[AP3] leap gate: {} #{} (dropped earlier, you are still in its box) fired by left click",
                node.type.label(), number(node));
        if (Ap3Config.getInstance().isChatFeedback()) {
            chat(ModChat.text("Wait skipped"), ModChat.dim(" - you clicked (#" + number(node) + ")"));
        }
    }

    /** Leaps really counted for the gate (the log line's "k/n", unchanged by a click). */
    private static int leapGateCountedReal;

    /** The node to begin this tick: aligns only while the gate holds; a node with an uncounted leapcounter: engages it. */
    private static Ap3Node nextToBegin(LocalPlayer player) {
        if (leapGate != null) {
            if (!crystalsOk(leapGate)) {
                return null; // a crystal wait holds him on its pad: no align behind it may walk him off (ap3crystalgate-1204)
            }
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).type.isAlign()) {
                    return queue.remove(i);
                }
            }
            return null;
        }
        Ap3Node next = queue.remove(0);
        if ((next.leapCounter > 0 || ((next.closeGate || next.sectionDone > 0 || next.crystalWait > 0 || phaseWaits(next)) && !testMode)) && !leapCleared.remove(next)) {
            engageLeapGate(next, player);
            // A wait already met as he arrives (the section already done, a terminal already closed in the box) goes on
            // this tick, not the next: the owner's "if section N is already complete when he steps on the node, fire at
            // once" (testkit 1027-ap3-section-already released one tick late before this).
            tickLeapGate(Minecraft.getInstance(), player);
            if (leapGate == null && !queue.isEmpty() && queue.get(0) == next) {
                queue.remove(0);
                leapCleared.remove(next);
                return next;
            }
            return null;
        }
        return next;
    }

    /** The crystal suffix: a left click on the wait sets it; the finished phases come from MaxorCrystalsFeature (one "2/2 Energy Crystals are now active!" line each). */
    private static boolean gateCrystalSkipped;

    /** Phases finished so far this run: P3 sections done (1-4) plus Maxor crystal phases. Never drops within a run. */
    private static int phasesFinished() {
        int n = com.killer560.hub.modules.Modules.installed("maxor") ? com.killer560.hub.maxor.MaxorCrystalsFeature.phasesDone() : 0;
        for (int s = 1; s <= 4; s++) {
            if (com.killer560.hub.leveraura.P3SectionTracker.sectionDone(s)) {
                n++;
            }
        }
        return n;
    }

    /** The phase suffix: {@link #phasesFinished()} when the gate engaged; any rise releases (a left click on the wait sets it too). */
    private static int gatePhaseBase;

    /** A phase wait on a node inside a P3 section that has already begun has nothing left to wait for: the node is plain. */
    private static boolean phaseWaits(Ap3Node node) {
        if (!node.phaseWait) {
            return false;
        }
        int s = com.killer560.hub.modules.Modules.installed("p3nav")
                ? com.killer560.hub.p3nav.P3NavFeature.sectionAt(node.x, node.y, node.z) : 0;
        int now = com.killer560.hub.leveraura.P3SectionTracker.section();
        return s == 0 || now < s || !(now > 4 || com.killer560.hub.leveraura.P3SectionTracker.running());
    }

    private static boolean phaseOk(Ap3Node node) {
        return !node.phaseWait || gateCrystalSkipped || testMode || phasesFinished() > gatePhaseBase;
    }

    private static boolean crystalsOk(Ap3Node node) {
        return node.crystalWait == 0 || gateCrystalSkipped || testMode
                || !com.killer560.hub.modules.Modules.installed("maxor")
                || com.killer560.hub.maxor.MaxorCrystalsFeature.phasesDone() >= node.crystalWait;
    }

    private static void engageLeapGate(Ap3Node node, LocalPlayer player) {
        leapGate = node;
        gateSinceTick = tickCounter;
        leapGateArrived = 0;
        leapGateCountedReal = 0;
        // close: a terminal that closed after the node was reached (he stood in its box doing it) already counts.
        Long reached = triggeredAt.get(node);
        gateCloseDone = node.closeGate && reached != null && lastTerminalCloseTick >= reached;
        gateSectionSkipped = false;
        gateSectionLogged = false;
        gateCrystalSkipped = false;
        gatePhaseBase = phasesFinished();
        lastPositions.clear();
        counted.clear();
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) {
            for (AbstractClientPlayer p : client.level.players()) {
                lastPositions.put(p.getUUID(), p.position());
            }
        }
        if (holdDir != null) {
            endHold(); // he waits where he is
            releaseKeys();
        }
        String what = waitWords(node);
        LOGGER.info("[AP3] {} gate: {} #{} holds for {} - only aligns run until then ({} queued behind it){}{}",
                gateKind(node), node.type.label(), number(node), what, queue.size(),
                gateCloseDone ? "; a terminal already closed while you were in its box" : "",
                node.sectionDone > 0 ? String.format(Locale.US, "; P3 tracker: section %d %d/%d, section %d done %s",
                        com.killer560.hub.leveraura.P3SectionTracker.section(),
                        com.killer560.hub.leveraura.P3SectionTracker.sectionCurrent(),
                        com.killer560.hub.leveraura.P3SectionTracker.sectionTotal(), node.sectionDone,
                        com.killer560.hub.leveraura.P3SectionTracker.sectionDone(node.sectionDone)) : "");
        if (Ap3Config.getInstance().isChatFeedback()) {
            chat(ModChat.text("Waiting for "), ModChat.value(what), ModChat.dim(" - #" + number(node)));
        }
    }

    /** Every END while the gate holds: count the leaps; on the count the held node goes back to the front. */
    private static void tickLeapGate(Minecraft client, LocalPlayer player) {
        if (leapGate == null) {
            return;
        }
        Ap3Node node = leapGate;
        if (node.closeGate && !gateCloseDone && lastTerminalCloseTick >= gateSinceTick) {
            gateCloseDone = true;
            LOGGER.info("[AP3] close gate: {} #{} - the terminal closed", node.type.label(), number(node));
        }
        if (testMode) {
            leapGateArrived = node.leapCounter; // test mode waits on nothing the arena would provide
            gateCloseDone = true;
            gateSectionSkipped = true;
        } else if (node.leapCounter > 0) {
            for (String name : newLeapers(client, player, false)) {
                leapGateArrived++;
                leapGateCountedReal++;
                LOGGER.info("[AP3] leap gate: {} leapt to you ({}/{})", name, leapGateArrived, node.leapCounter);
                if (Ap3Config.getInstance().isChatFeedback()) {
                    chat(ModChat.value(name), ModChat.text(" leapt to you "),
                            ModChat.dim("(" + leapGateArrived + "/" + node.leapCounter + ")"));
                }
            }
        }
        boolean sectionOk = node.sectionDone == 0 || gateSectionSkipped
                || com.killer560.hub.leveraura.P3SectionTracker.sectionDone(node.sectionDone);
        if (node.sectionDone > 0 && sectionOk && !gateSectionSkipped && !gateSectionLogged) {
            gateSectionLogged = true;
            LOGGER.info("[AP3] section gate: {} #{} - section {} is done (tracker section {} {}/{})", node.type.label(),
                    number(node), node.sectionDone, com.killer560.hub.leveraura.P3SectionTracker.section(),
                    com.killer560.hub.leveraura.P3SectionTracker.sectionCurrent(),
                    com.killer560.hub.leveraura.P3SectionTracker.sectionTotal());
        }
        if (leapGateArrived >= node.leapCounter && (!node.closeGate || gateCloseDone) && sectionOk
                && crystalsOk(node) && phaseOk(node)) {
            leapGate = null;
            droppedGate = null;
            leapCleared.add(node);
            queue.add(0, node);
            LOGGER.info("[AP3] {} gate: released - {} #{} runs now, then the {} node(s) behind it",
                    gateKind(node), node.type.label(), number(node), queue.size() - 1);
        }
    }

    /** The WALK / RUN that set the current held walk, and his feet height when it did. */
    private static Ap3Node holdNode;
    private static double holdStartY = Double.NaN;

    /**
     * The held-walk half of the ledge rule (killer560, 2026-10-27: "sometimes the ap3 will walk off still"): a WALK / RUN
     * may take him down only where the route itself goes down. Each tick, if the next tick's position (his velocity
     * plus a full push along the walk) has no floor within 0.5 below where the walk began AND the route's next node
     * after the walk's own is not lower than that, the walk stops at the edge (no keys, sneak) and says so once. When
     * that next node is an align within reach, it is begun from there - his "it needs to pull me back into it" for
     * align #34, whose 1x1 box the RUN #33 line passes beside rather than through.
     * True when it stopped the walk.
     */
    private static boolean walkLedgeGuard(LocalPlayer player) {
        if (holdNode == null || chain == null || Double.isNaN(holdStartY)) {
            return false;
        }
        Ap3Node next = nextInChain(holdNode);
        // No pass-beside takeover (killer560, 2026-10-27): a run passing near the next run or align without entering
        // its box changed his run nodes ("dont do that"), and only a leap pulls him into an align. Nodes fire only
        // from their own boxes. passedBeside stays for reference but is not called.
        if (PASS_BESIDE_TAKEOVER && next != null && (next.type.isAlign() || next.type == Ap3Node.Type.WALK
                || next.type == Ap3Node.Type.RUN) && !inside.contains(next) && passedBeside(player, next)) {
            return true;
        }
        if (!WALK_EDGE_STOP || !player.onGround()) {
            return false;
        }
        if (next != null && next.y < holdStartY - WALK_FALL_GUARD) {
            return false; // the route goes down from here on purpose
        }
        if (jumpAhead(holdNode) || jumpPendingTicks > 0 || edgeArmedTicks > 0 || wantJump) {
            return false; // a jump / edge jump the route asks for leaves the floor on purpose
        }
        Vec3 pos = player.position();
        Vec3 v = player.getDeltaMovement();
        double len = Math.hypot(holdDir.x, holdDir.z);
        if (len < 1.0e-6) {
            return false;
        }
        double push = 0.35; // more than one tick's push at any walking speed he uses
        // Where he would come to rest if the keys let go now: this tick's move, then the ground slide (friction
        // 0.546 per tick sums to 1.2 x the velocity). Looking only one tick ahead stopped a 0.5-speed run too late to
        // hold at the edge (testkit 1027-ap3-s2ee3-run-0.5-+0.45 fell 28 blocks on jar s2ee3-c).
        double ahead = 1.0 + SLIDE_FACTOR;
        double nx = pos.x + v.x * ahead + holdDir.x / len * push;
        double nz = pos.z + v.z * ahead + holdDir.z / len * push;
        // Only a real fall stops a held walk: a step or ledge down up to WALK_FALL_GUARD is ordinary running (0.5 stopped
        // his run nodes at every small drop and jiggled him at the edge, killer560 2026-10-27).
        if (supportedWithin(player, nx, pos.y, nz, holdStartY, WALK_FALL_GUARD) && !hazardAt(player, nx, pos.y, nz)) {
            return false;
        }
        Ap3Node from = holdNode;
        endHold();
        clearMovement();
        wantSneak = true;
        edgeBrakeTicks = EDGE_BRAKE_TICKS; // keep braking at the edge until he has stopped (one tick of sneak was not enough)
        LOGGER.info("[AP3] held walk from {} #{}: the next step at ({}, {}) leaves the floor more than {} below where it began"
                        + " (y {}) and the route's next node{} is not lower - stopped at the edge", from.type.label(),
                number(from), String.format(Locale.US, "%.2f", nx), String.format(Locale.US, "%.2f", nz), WALK_FALL_GUARD,
                String.format(Locale.US, "%.3f", holdStartY), next == null ? "" : " #" + number(next));
        if (next != null && next.type.isAlign() && next.horizontalDistance(pos) <= ALIGN_REACH) {
            LOGGER.info("[AP3] held walk: pulling you into align #{} ({} blocks away) from the edge", number(next),
                    String.format(Locale.US, "%.2f", next.horizontalDistance(pos)));
            trigger(next);
        }
        return true;
    }

    /** Ground slide after the keys let go, as a multiple of the current velocity: 0.546 / (1 - 0.546). */
    private static final double SLIDE_FACTOR = 1.2;

    /** True when the route has a JUMP / EDGE node, or the walk itself a jump / edge modifier, before its next place. */
    private static boolean jumpAhead(Ap3Node hold) {
        if (hold.jumpMod != Ap3Node.JumpMod.NONE) {
            return true;
        }
        java.util.List<Ap3Node> nodes = chain.nodes();
        int i = nodes.indexOf(hold);
        for (int k = i + 1; i >= 0 && k < nodes.size(); k++) {
            Ap3Node n = nodes.get(k);
            if (n.type == Ap3Node.Type.JUMP || n.type == Ap3Node.Type.EDGE || n.jumpMod != Ap3Node.JumpMod.NONE) {
                return true;
            }
            if (n.type.isMover() || n.type.isAlign() || n.type == Ap3Node.Type.STOP || n.type == Ap3Node.Type.PATH
                    || n.type == Ap3Node.Type.LEAP || n.type == Ap3Node.Type.TERMINAL) {
                return false;
            }
        }
        return false;
    }

    /** Ticks left of braking at an edge a held walk was stopped at: sneak, and the key against his velocity. */
    private static int edgeBrakeTicks;
    private static final int EDGE_BRAKE_TICKS = 20;

    /** Each tick after the walk stopped at an edge: until he is still, sneak (vanilla's clip holds him at a drop of
     *  0.6 or more) and press the key against his velocity. Ends as soon as anything else drives him. */
    private static void tickEdgeBrake(LocalPlayer player) {
        if (edgeBrakeTicks <= 0) {
            return;
        }
        if (driving || holdDir != null || (activeNode != null && activeNode.type.ownsMovement())) {
            edgeBrakeTicks = 0;
            return;
        }
        Vec3 v = player.getDeltaMovement();
        if (Math.hypot(v.x, v.z) < 0.003 && player.onGround()) {
            edgeBrakeTicks = 0;
            return;
        }
        edgeBrakeTicks--;
        // Sneak with no key: vanilla's sneak clip holds him at the drop and friction stops him. Pressing the key against
        // his velocity overshot at sneak speed and swung him left and right for the whole brake (his log, 2026-10-27).
        writeDiscrete(player, 0, 0, true, false, player.getYRot(), modelFor(player, false), lastSneakSent);
    }

    /** Closest the current held walk has come to its route's next align, and to which align. */
    private static double passMin = Double.MAX_VALUE;
    private static Ap3Node passAlign;
    /** A walk passing within this of its next align without entering the box pulls him into it. */
    private static final double PASS_PULL_DISTANCE = 2.5;

    /**
     * killer560, 2026-10-27, align #34: "it needs to pull me back into it ... if i walk into it then it works". A RUN
     * line that passes BESIDE its next align's small box (his RUN #33 at yaw 140 misses the 1x1 box of #34 by about 1.4
     * blocks) never triggers it, and the run goes on. When the held walk has come within {@link #PASS_PULL_DISTANCE} of
     * the next align and is now getting farther away, it has passed it: the walk ends and the align is begun from where he
     * is (it pulls him back within ALIGN_REACH). True when it did.
     */
    private static boolean passedBeside(LocalPlayer player, Ap3Node align) {
        if (passAlign != align) {
            passAlign = align;
            passMin = Double.MAX_VALUE;
        }
        double d = align.horizontalDistance(player.position());
        if (d < passMin) {
            passMin = d;
            return false;
        }
        if (passMin > PASS_PULL_DISTANCE || d < passMin + 0.05 || Math.abs(player.getY() - align.y) > Ap3Node.BOX_Y_TOLERANCE) {
            return false;
        }
        Ap3Node from = holdNode;
        boolean mover = !align.type.isAlign();
        if (!mover) {
            endHold();
            clearMovement();
        }
        // A WALK / RUN the run passed beside (2026-10-27, walk stop off: a lead-in that missed #33's 1x1 box ran on off
        // the floor - testkit 1027-ap3-s2ee3-run-0.5-+-0.45): it takes over the hold from here, as if entered.
        LOGGER.info("[AP3] held walk from {} #{} passed beside {} #{} (closest {} blocks, not in its box) - {}",
                from == null ? "?" : from.type.label(), from == null ? 0 : number(from), align.type.label(), number(align),
                String.format(Locale.US, "%.2f", passMin), mover ? "it takes over from here" : "pulling you into it");
        passAlign = null;
        trigger(align);
        return true;
    }

    /** The next node after {@code node} in the chain's order that he goes TO (see the loop). */
    private static Ap3Node nextInChain(Ap3Node node) {
        java.util.List<Ap3Node> nodes = chain.nodes();
        int i = nodes.indexOf(node);
        if (i < 0) {
            return null;
        }
        for (int k = i + 1; k < nodes.size(); k++) {
            Ap3Node n = nodes.get(k);
            // The next place the route takes him: a walk, an align, a stop, a path, a leap or a terminal. Nodes that
            // act where he already is (a look, a use, a boom, a block, a blink release or charge, a jump, a stopwatch)
            // are passed over - his Blink route has a release between RUN #33 and align #34.
            boolean place = n.type.isMover() || n.type.isAlign() || n.type == Ap3Node.Type.STOP
                    || n.type == Ap3Node.Type.PATH || n.type == Ap3Node.Type.LEAP || n.type == Ap3Node.Type.TERMINAL;
            if (!place) {
                continue;
            }
            return n;
        }
        return null;
    }

    // ---- a boom's gate check in the background, and the pull into an align he lands beside (2026-10-27) ----

    /** A BOOM whose use has gone out and whose gate check runs in the background while an align goes; null = none. */
    private static Ap3Node boomBg;
    private static int boomBgTicks;
    /** Ticks after a LEAP landing in which an align beside him pulls him in (only leaps, killer560 2026-10-27). */
    private static int arrivalPullTicks;
    private static String arrivalPullWhy = "";
    private static final int ARRIVAL_PULL_TICKS = 5;

    /** The first align waiting in the queue, or null. */
    private static Ap3Node queuedAlign() {
        for (Ap3Node n : queue) {
            if (n.type.isAlign()) {
                return n;
            }
        }
        return null;
    }

    private static void boomToBackground(Ap3Node align) {
        boomBg = activeNode;
        boomBgTicks = stepTicks;
        boomLog(boomBg, "use sent, gate check goes on in the background - align #" + number(align) + " goes now");
        activeNode = null;
        step = null;
    }

    /** Hypixel's "gate destroyed" line is proof enough on its own; else any block of the snapshot changed. */
    private static boolean boomGateBroke(Minecraft client) {
        return boomChatConfirmed || com.killer560.hub.util.BlockHits.changed(client.level, boomBefore, false) > 0;
    }

    /** Every END: the background boom's gate check; its result is logged and said, and stops nothing. */
    private static void tickBoomBackground(Minecraft client) {
        Ap3Node node = boomBg;
        if (node == null || client.level == null) {
            return;
        }
        if (boomGateBroke(client)) {
            boomLog(node, "result: the gate broke (checked in the background)");
        } else if (++boomBgTicks > BOOM_TIMEOUT) {
            boomLog(node, "result: nothing broke in " + BOOM_TIMEOUT + " ticks (checked in the background; the route went on)");
            chat(ModChat.value("#" + number(node) + " Boom"), ModChat.bad(" - the superboom didn't break anything"));
        } else {
            return;
        }
        boomBg = null;
        boomBefore.clear();
        boomChatConfirmed = false;
    }

    /**
     * The align he is beside but not in: within {@link #PASS_PULL_DISTANCE} of its point, within a block of its height,
     * not already at it. killer560 (2026-10-27): "that 34 fast align still isnt pulling me in" - any align type, after a
     * leap, a teleport or a Blink release lands him next to it.
     */
    private static Ap3Node alignBeside(LocalPlayer player) {
        if (chain == null) {
            return null;
        }
        Vec3 pos = player.position();
        Ap3Node best = null;
        double bestD = Double.MAX_VALUE;
        for (Ap3Node n : chain.nodes()) {
            if (!n.type.isAlign() || inside.contains(n) || Math.abs(n.y - pos.y) > 1.0) {
                continue;
            }
            double d = n.horizontalDistance(pos);
            if (d > 1.0e-3 && d <= PASS_PULL_DISTANCE && d < bestD) {
                best = n;
                bestD = d;
            }
        }
        return best;
    }

    /** The held walk ends (a STOP / align was hit): the run, and the jump / edge its modifier armed. */
    private static void endHold() {
        holdDir = null;
        holdNode = null;
        passAlign = null;
        jumpPendingTicks = 0;
        edgeArmedTicks = 0;
    }

    /** Something is aiming or turning him, or a screen is open: a USE waits for the normal path. */
    private static boolean aimBusy(Minecraft client) {
        if (actNode != null || aiming || com.killer560.hub.util.ModScreens.blocksRoute(client)) {
            return true;
        }
        if (activeNode == null) {
            return false;
        }
        return switch (activeNode.type) {
            case ALIGN, AXIS_ALIGN, FAST_ALIGN, BLOCK, PATH, LEAP, TERMINAL, TERM_AURA, USE -> true;
            case BOOM -> step != Step.CONFIRM; // waiting for the gate to break aims at nothing
            default -> false;
        };
    }

    private static void tickNode(Minecraft client, LocalPlayer player) {
        Ap3Node node = activeNode;
        stepTicks++;
        if (step == Step.GATE) {
            tickGate(client);
            return;
        }
        switch (node.type) {
            case ALIGN, FAST_ALIGN -> tickAlign(client, player, node);
            case PATH -> tickPath(client, player, node);
            case NO_GO -> finishNode(); // planner data only - it never drives anything
            case TERM_AURA -> tickTermAura(client, player, node);
            case AXIS_ALIGN -> tickAxisAlign(client, player, node);
            case WALK, RUN -> {
                // The direction and speed persist until any other node fires - the node itself is done at once.
                holdDir = node.dir();
                holdNode = node;
                holdStartY = player.getY();
                holdSprint = node.type == Ap3Node.Type.RUN;
                finishNode();
            }
            case LEAP -> tickLeap(client, player, node);
            case LEAP_COUNTER -> tickLeapCounter(client, player, node);
            case TERMINAL -> tickTerminal(player, node);
            case STOP -> tickStop(player);
            case LOOK -> tickLook(player, node);
            case BOOM -> tickBoom(client, player, node);
            case USE -> tickUse(client, player, node);
            case BLOCK -> tickBlock(client, player, node);
            case BLINK_CHARGE -> tickBlinkCharge(player, node);
            case BLINK_RELEASE -> tickBlinkRelease(player, node);
            case CRYSTAL -> tickCrystal(client, player, node);
            case STOPWATCH -> {
                toggleStopwatch(node);
                finishNode();
            }
            case JUMP -> {
                // "Jump will jump the second it hits the node" - pressed on the next tick (the soonest any input can
                // go in), waiting for the ground if he is in the air; the node itself is done at once.
                jumpPendingTicks = JUMP_WAIT_TICKS;
                finishNode();
            }
            case EDGE -> {
                // "edge jumps on the last tick it is on a block" - armed until that tick comes (see applyJumps).
                edgeArmedTicks = EDGE_WAIT_TICKS;
                finishNode();
            }
        }
    }

    /**
     * USE: right-click whatever is in his hand, along the angle the node was made at.
     *
     * <p>killer560 (2026-09-29): "add a use node for things to ap3 that uses an item at the angle the player
     * was looking when they made the node."
     *
     * <p>The angle is the node's OWN recorded yaw and pitch, fed through the same aim path BOOM uses - so the
     * server sees the rotation before the use, and the camera is put back afterward rather than left pointing
     * wherever the node said. Nothing is swapped: it uses what is held, because "uses an item" is about the
     * action, and which item is his to choose by putting it in his hand.
     *
     * <p>A block under the ray gets {@code useItemOn} at the real hit, so a lever, a button or a chest behaves
     * as it would under a real click; nothing under it gets a plain {@code useItem}, which is what firing a
     * wand or an ender pearl at the sky needs.
     */
    private static void tickUse(Minecraft client, LocalPlayer player, Ap3Node node) {
        // Reached through the normal path only (a close-gated USE, or one that waited for an aim to finish); the
        // instant path arms it from fireInstant. Either way: armed here, sent at the next START, finished at the
        // END after that (finishUse). The DO step has nothing left to do on its own.
        if (step == Step.PREP || step == Step.SWAP || step == Step.AIM) {
            if (armAct(node, player)) {
                step = Step.DO;
                stepTicks = 0;
            }
        }
    }

    // ---- USE, on the entry tick -------------------------------------------------------------------------------
    //
    // killer560 (2026-10-06): "Same concept for use nodes they should go off the tick i enter it."
    //
    // AP3 ticks at END_CLIENT_TICK, so the box is entered at END of tick t, after t's movement packet - the one that
    // puts him in it. The use goes out at START of t+1: the very next thing on the wire after that movement packet,
    // before anything else of t+1 (no movement packet in between - the testkit's 63-ap3-use-* prove it). It cannot
    // go earlier without firing before he is in the box, and sending it at END t, after the movement packet, is the
    // GrimAC Post order (Breaker Aura: 808 violations at END, 0 at START, 2026-09-27).
    //
    // The rotation: armUse aims at END t (the walk's keys for t+1 are re-picked for the aimed yaw, so the run stays on
    // its line), the use packet carries that rotation, and t+1's movement packet carries the same one - the order a
    // hand produces when it flicks and right-clicks in one tick, and exactly what GrimAC's BadPacketsJ asks (a use's
    // yaw/pitch must be what the next movement packet reports). The aim is let go at END t+1, after that packet.
    //
    // The swap: a recorded item in another hotbar slot is selected at START t+1 just before the use, through the
    // game mode's own ensureHasSentCarriedItem - slot packet then use packet, the order a hotbar key and a right
    // click in the same tick produce, sent once (a hand-made slot packet is sent twice: GrimAC BadPacketsA).
    //
    // Until 2026-10-06 the use went out at END t+1 (one movement packet late, three with a swap), and endAim ran
    // BEFORE the use, so the packet carried the pitch he had before the node instead of the node's own.

    /** The USE armed for the next START (actFired false) or sent at this tick's START (actFired true); null = none. */
    private static Ap3Node actNode;
    private static boolean actFired;
    /** Hotbar slot to select just before the use, or -1 to use what is held. */
    private static int actSlot = -1;
    /** BLOCK: his slot, put back after the place (finishAct) or on a stop. */
    private static final SlotLoan BLOCK_HAND = new SlotLoan();
    private static int actWaitTicks;

    /** END of the entry tick: find the item, aim. False when it failed (everything was stopped). USE, BLOCK and BOOM
     *  all go this way (BLOCK and BOOM since 2026-10-06: they sent from END with a hand-made slot packet - GrimAC Post
     *  and BadPacketsA on every one, testkit 63-ap3-hold-block / -boom). */
    private static boolean armAct(Ap3Node node, LocalPlayer player) {
        int slot = -1;
        if (node.type == Ap3Node.Type.BLOCK) {
            slot = findBlockSlot(player);
            if (slot < 0) {
                failNode("no block or slab in the hotbar");
                return false;
            }
        } else if (node.type == Ap3Node.Type.BOOM) {
            slot = ItemIdentity.findHotbarSlotById(player, BOOM_IDS);
            if (slot < 0) {
                failNode("no Superboom in the hotbar");
                return false;
            }
        } else if (node.useItemId != null && !node.useItemId.isBlank()) {
            // The item he was HOLDING when he made the node (killer560, 2026-09-29: "make sure it will swap to the
            // proper item as well"). A node made with an empty hand has no id and uses whatever is held.
            slot = ItemIdentity.findHotbarSlotById(player, node.useItemId);
            if (slot < 0) {
                failNode("no " + node.useItemId + " in the hotbar for use #" + number(node));
                return false;
            }
        }
        beginAim(player);
        aimAt(player, node);
        actNode = node;
        actSlot = slot;
        actFired = false;
        actWaitTicks = 0;
        return true;
    }

    /**
     * START_CLIENT_TICK (from {@link Ap3Feature}): the armed USE / BLOCK / BOOM takes this tick's ActionGate turn and
     * finds what the rotation set at the previous END looks at; its packets (hotbar change first if it needs one, then
     * the click) go out later in this same tick, right ahead of the movement packet ({@link #beforeSendPosition}). A
     * Term Aura click goes out here.
     */
    static void tickStart(Minecraft client) {
        takeLeapGateClick(client);
        if (actNode == null || actFired || Ap3FreezeState.isFrozen()) {
            return;
        }
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.gameMode == null || com.killer560.hub.util.ModScreens.blocksRoute(client)) {
            return; // finishUse times it out
        }
        // A turned click waits one more tick: the turn was made at END, after that tick's movement packet, so the
        // first packet to report it is the NEXT one. Clicking at this START put the interact on the wire before any
        // packet had said he faces the stand, and after testkit 415's Hitboxes flag GrimAC let none of those reach
        // the server (416, 2026-10-07). Now: turned move, interact, turned move, then the body is given back - the
        // order Terminal Aura's own Turn To Terminal sends (414).
        boolean turned = actNode.type == Ap3Node.Type.TERM_AURA && termAuraTurnTick >= 0L;
        // His attack while the body is turned to the stand is GrimAC Hitboxes on what his crosshair is on (it judges his
        // hit by this tick's movement packet, which still carries the turn): it waits until the body is given back.
        if (turned && ActionGate.hisClickQueued(client.options.keyAttack)) {
            holdHisHand(client);
        }
        if (turned && tickCounter <= termAuraTurnTick) {
            return;
        }
        // A USE goes along the look the server last HEARD in a movement packet (Hypixel's 1.8 server, and the sim, fire a
        // Bonzo / Jerry staff along it; a use_item_on carries no look at all), so a USE whose aim has not been reported
        // yet waits one tick: this tick's movement packet reports it, the use goes at the head of the next one (still
        // ahead of a movement packet carrying the same look: BadPacketsJ). Sent at once, the Bonzo ball of his S4 route
        // flew along the walk's yaw and pitch 0 instead of the node's -225/-20 (s4-ap3-use-look-1201).
        if (actNode.type == Ap3Node.Type.USE && actWaitTicks < 2 && com.killer560.hub.util.RightClick.heardLook() != null
                && !com.killer560.hub.util.RightClick.heard(player, player.getYRot(), player.getXRot())) {
            return;
        }
        // His own click, dig or use held the act back last tick: this tick it goes and his hand waits (holdHisHand).
        if (handWaited) {
            handWaited = false;
            holdHisHand(client);
        }
        // The gate decides whether this tick's one automated interaction is ours; a refused tick tries again next one.
        if (!ActionGate.tryAct(ActionGate.Actor.ROUTE)) {
            handWaited = ActionGate.hisClickQueued(client.options.keyAttack);
            return;
        }
        if (actNode.type == Ap3Node.Type.TERM_AURA) {
            actFired = true;
            fireTermAura(client, player);
            return;
        }
        // The ray is the rotation the packet will carry: the aim set at END (the node's angle, or one that hits the
        // same block - chooseAim), from the eye where it is now - the position the server, and GrimAC, hold for him
        // until this tick's movement packet, and the one both judge the click from.
        Ap3Node node = actNode;
        Vec3 eye = player.getEyePosition();
        double reach = node.type == Ap3Node.Type.USE ? USE_REACH : BOOM_REACH;
        Vec3 look = lookVector(player.getYRot(), player.getXRot()).scale(reach);
        HitResult hit = client.level.clip(new ClipContext(eye, eye.add(look), ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, player));
        BlockHitResult b = hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK ? bh : null;
        if (b == null && node.type == Ap3Node.Type.BOOM) {
            // Its look meets no block from here: aim again at END (from where he is then) and try at the next START;
            // finishAct gives up after SWAP_TIMEOUT ticks.
            boomLog(node, String.format(Locale.US, "look %.2f/%.2f from (%.2f, %.2f, %.2f) meets no block in %.1f - re-aiming",
                    player.getYRot(), player.getXRot(), eye.x, eye.y, eye.z, reach));
            actReaim = true;
            return;
        }
        if (b == null && node.type == Ap3Node.Type.BLOCK) {
            actFired = true;
            failNode("block #" + number(node) + " isn't looking at a block to place against");
            return;
        }
        if (node.type == Ap3Node.Type.BOOM) {
            boomLog(node, String.format(Locale.US, "turn done: look %.2f/%.2f meets %s (%s face)", player.getYRot(),
                    player.getXRot(), b.getBlockPos().toShortString(), b.getDirection().getName()));
        }
        if (rotationMixinApplied) {
            // Sent from beforeSendPosition, right ahead of this tick's movement packet - see actPending.
            actPending = true;
            actPendingHit = b;
            return;
        }
        sendAct(client, player, node, b); // the sendPosition mixin has not reported in: send here, as before
    }

    /**
     * An armed USE / BLOCK / BOOM whose START has passed the gate and computed its hit, waiting for this tick's
     * {@code sendPosition} ({@code mixin/Ap3RotationSendMixin} calls {@link #beforeSendPosition}) to go out right ahead
     * of the movement packet. A use-on-block (a BLOCK's place) carries no rotation: GrimAC 2.3.74
     * ({@code CheckManagerListener.handleQueuedPlaces}) gives it the rotation of the NEXT movement packet only when that
     * packet arrives within 15 ms of it, and otherwise judges it by the rotation before it - the run's heading, which
     * never looks at the block - so RotationPlace "post-flying", and then "pre-flying" on every later place (its buffer
     * never drains). Sent at START, everything Minecraft.tick does before the player tick (game mode, key binds, GUI,
     * the level's entity tick) sits between the two, and a slow tick put them more than 15 ms apart (63-ap3-block-*,
     * 2026-10-18). Same tick, same order (hotbar change, click, movement packet carrying the aim), no gap.
     */
    private static boolean actPending;
    private static BlockHitResult actPendingHit;

    /** From {@code mixin/Ap3RotationSendMixin} at the head of {@code LocalPlayer#sendPosition}: the pending act goes out. */
    public static void beforeSendPosition(LocalPlayer self) {
        if (!actPending) {
            return;
        }
        actPending = false;
        BlockHitResult b = actPendingHit;
        actPendingHit = null;
        Minecraft client = Minecraft.getInstance();
        if (actNode == null || actFired || client.player != self || client.level == null || client.gameMode == null) {
            return;
        }
        // His own use / click already went this tick: a hotbar change after it is GrimAC PacketOrderE (and a place after
        // his use PacketOrderN), so the act waits for the next tick (START arms it again; SWAP_TIMEOUT bounds it).
        // His own dig went this tick too (handleKeybinds runs first): a second dig, or our click after it, in one server
        // tick is GrimAC MultiBreak / PacketOrder, so the act waits likewise - and holds his hand next tick.
        // A block click after his bare use in one server tick is experimental PacketOrderN, with or without a swap.
        boolean placeAfterHisUse = b != null && actNode.type != Ap3Node.Type.BOOM
                && com.killer560.hub.util.HotbarSelect.usesInWireTick() > 0; // an interact on a mob trails his use_item
        if (com.killer560.hub.util.HandDigAim.digThisTick() || placeAfterHisUse || (actSlot >= 0
                && self.getInventory().getSelectedSlot() != actSlot && com.killer560.hub.util.HotbarSelect.swapWouldFlag())) {
            handWaited = true;
            return;
        }
        // Written, not flushed: the movement packet sendPosition sends next flushes them with it, one write, so the
        // server reads the place and the packet carrying its aim together however loaded either side is (holdFlush).
        holdFlush = true;
        flushOwed = true;
        try {
            sendAct(client, self, actNode, b);
        } finally {
            holdFlush = false;
        }
    }

    /**
     * True while {@link #beforeSendPosition} sends the armed act on the render thread: {@code mixin/Ap3SendTogetherMixin}
     * then writes those packets without a flush. Two flushes reached the server as two reads, and on a loaded machine
     * (testkit 63-ap3 block cases, 2026-10-27, ~90% CPU) the second read came 15 ms or more after the first: GrimAC
     * 2.3.74 ({@code CheckManagerListener.handleQueuedPlaces}, server {@code currentTimeMillis} at each read) then judged
     * the place by the rotation BEFORE it - RotationPlace post-flying - though the client sent the two 0.04-0.5 ms apart.
     */
    private static boolean holdFlush;
    /** Set when {@link #beforeSendPosition} held a flush: {@link #afterSendPosition} flushes if no movement packet did. */
    private static boolean flushOwed;

    /** For {@code mixin/Ap3SendTogetherMixin}: hold this send's flush (only AP3's own act, only on the render thread). */
    public static boolean holdFlush() {
        return holdFlush && Minecraft.getInstance().isSameThread();
    }

    /** Packets whose flush {@code mixin/Ap3SendTogetherMixin} held (testkit reads it: the mixin applied and acted). */
    private static int heldFlushes;

    public static void noteHeldFlush() {
        heldFlushes++;
    }

    public static int heldFlushes() {
        return heldFlushes;
    }

    /** From {@code mixin/Ap3RotationSendMixin} at the RETURN of {@code LocalPlayer#sendPosition}: a held flush goes now
     *  (normally the movement packet already flushed it; with no movement packet this tick nothing else would). */
    public static void afterSendPosition(LocalPlayer self) {
        if (!flushOwed) {
            return;
        }
        flushOwed = false;
        if (self.connection != null && self.connection.getConnection().isConnected()) {
            self.connection.getConnection().flushChannel();
        }
    }

    /**
     * Set when his own input held the armed act back a tick (his queued left click at the gate, his dig or use ahead of
     * it in the tick). Holding a key down sends that input every tick, and the act then never went: boom #26 timed out
     * and AP3 STOPPED under a held dig or right click (1109-boss-ee3route-same-dig / -same-use, ap3holddig-1110). So
     * his input goes first once, and the next tick is the act's.
     */
    private static boolean handWaited;
    /** The tick his hand waits for the act ({@link #holdsHisHand}), and his clicks queued for it, given back at END. */
    private static long handHeldTick = -1L;
    private static int heldAttackClicks, heldUseClicks;
    private static int handHolds;

    /** START, before the gate: his queued clicks wait for the next tick, his held dig and use pause this one. */
    private static void holdHisHand(Minecraft client) {
        handHeldTick = tickCounter;
        heldAttackClicks += moveClicks(client.options.keyAttack, 0);
        heldUseClicks += moveClicks(client.options.keyUse, 0);
        if (++handHolds <= 20 || handHolds % 100 == 0) {
            LOGGER.info("[AP3] {} #{} goes this tick - his own click / dig / use waits a tick (#{})", actNode.type,
                    number(actNode), handHolds);
        }
    }

    /** Sets {@code key}'s queued clicks to {@code n}; returns how many it had. */
    private static int moveClicks(net.minecraft.client.KeyMapping key, int n) { return ActionGate.setClicks(key, n); }

    /** END_CLIENT_TICK (from {@link Ap3Feature}): the clicks held this tick are queued again for the next. */
    static void giveBackHand(Minecraft client) {
        if ((heldAttackClicks | heldUseClicks) == 0) return;
        moveClicks(client.options.keyAttack, moveClicks(client.options.keyAttack, 0) + heldAttackClicks);
        moveClicks(client.options.keyUse, moveClicks(client.options.keyUse, 0) + heldUseClicks);
        heldAttackClicks = heldUseClicks = 0;
    }

    /** His own dig, attack or use must not go now: AP3's held-back act has this tick ({@code LeftClickEtherwarpMinecraftMixin},
     *  {@code Ap3HandHoldMixin}). Ends when the act is sent. */
    public static boolean holdsHisHand() { return handHeldTick == tickCounter && actNode != null && !actFired; }

    /** Ticks his hand waited for an act (only goes up) - read by the testkit. */
    public static int handHolds() { return handHolds; }

    /** The armed act's packets: hotbar change first if it needs one, then the click along the aim. */
    private static void sendAct(Minecraft client, LocalPlayer player, Ap3Node node, BlockHitResult b) {
        if (node.type == Ap3Node.Type.BLOCK) {
            BLOCK_HAND.mark(player);
        }
        if (actSlot >= 0) {
            com.killer560.hub.util.HotbarSelect.select(client, player, actSlot);
        }
        // No wait for a block click before a plain use (util/RightClick): with a block under the ray the use below is
        // vanilla's own two-packet right click (useItemOn first), which pairs on Hypixel; with none, the server's ray along
        // the same look meets nothing either, and a use in the air fires.
        actFired = true;
        actSentTick = tickCounter;
        switch (node.type) {
            case BLOCK -> {
                // gameMode.useItemOn places client-side at once - the ghost block - whatever the server decides.
                net.minecraft.world.InteractionResult r = client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, b);
                blockWatchPos = b.getBlockPos().relative(b.getDirection()).immutable();
                blockWatchTicks = 0;
                placedWasSolid = false;
                placedBlocking = false;
                placedGraceTicks = 0;
                if (r.consumesAction()) {
                    com.killer560.hub.compat.McCompat.swingUse(player);
                }
            }
            case BOOM -> {
                boomTarget = b.getBlockPos(); // never null here: tickStart failed the node instead
                boomBefore.clear();
                // Beside a P3 gate only its arch counts: a cube around the hit also held Breaker Aura's picks, whose digs
                // read as "the gate broke" (ee3boomcheck-1124). Elsewhere a cube around the hit block, not just its 6
                // faces - a Superboom breaks a wider area.
                for (BlockPos p : boomGate > 0 ? com.killer560.hub.dungeon.P3Gates.arch(client.level, boomGate) : List.<BlockPos>of()) {
                    boomBefore.put(p, client.level.getBlockState(p));
                }
                int r = boomBefore.isEmpty() ? BOOM_SCAN_RADIUS : -1; // the gate's arch, or the cube
                for (int dx = -r; dx <= r; dx++) {
                    for (int dy = -r; dy <= r; dy++) {
                        for (int dz = -r; dz <= r; dz++) {
                            BlockPos p = boomTarget.offset(dx, dy, dz);
                            boomBefore.put(p, client.level.getBlockState(p));
                        }
                    }
                }
                // Same tap Auto Routes' superboom sends: a START on the face the eye sees, and the ABORT with the face
                // vanilla sends (DOWN) - any other abort face is GrimAC PositionBreakB on every later dig. The START goes
                // through vanilla's block-prediction sequence (BoomTap): sent bare it carried sequence 0, and GrimAC's
                // BadPacketsH (experimental) wants every START/use to carry the last sequence + 1 (gridexp-1102).
                // Already at the head of sendPosition: queueing would send it at the next tick's start, ahead of his dig (MultiBreak).
                com.killer560.hub.util.BoomTap.send(client, player, boomTarget, b.getDirection());
                com.killer560.hub.compat.McCompat.swingAttack(player);
                boomLog(node, String.format(Locale.US, "use sent: Superboom tap on %s from (%.2f, %.2f, %.2f) at look %.2f/%.2f",
                        boomTarget.toShortString(), player.getX(), player.getY(), player.getZ(), player.getYRot(),
                        player.getXRot()));
            }
            default -> {
                // USE: a block under the ray gets useItemOn at the real hit (a lever, a chest); nothing under it gets a
                // plain useItem (a wand or a pearl at the sky).
                net.minecraft.world.InteractionResult r;
                com.killer560.hub.zpew.ZpewSource zpew = com.killer560.hub.zpew.ZeroPingEtherwarp.sending(com.killer560.hub.zpew.ZpewSource.AP3);
                try {
                    int windowsBefore = com.killer560.hub.util.ChestWindows.count();
                    r = b != null
                            ? client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, b)
                            : client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                    if (b != null) {
                        com.killer560.hub.util.ChestWindows.armAutomation(client, b.getBlockPos(), windowsBefore);
                    }
                    // A block the item does nothing to (a staff at a wall): vanilla's right click then sends the use half
                    // too, which the server pairs with the block click. Without it the click stayed unpaired, and the
                    // server could take the route's NEXT use as its second half and drop it.
                    if (b != null && !r.consumesAction() && !(r instanceof net.minecraft.world.InteractionResult.Fail)) {
                        r = client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                    }
                } finally {
                    com.killer560.hub.zpew.ZeroPingEtherwarp.done(zpew);
                }
                if (r.consumesAction()) {
                    com.killer560.hub.compat.McCompat.swingUse(player);
                }
            }
        }
    }

    /** END, first thing: a use sent at this tick's START is done - its rotation went out with the movement packet in
     *  between, so the aim is let go now. One that could not go out within {@link #SWAP_TIMEOUT} ticks fails. */
    private static void finishAct(LocalPlayer player) {
        if (actNode == null) {
            return;
        }
        Ap3Node node = actNode;
        if (actPending) {
            // No sendPosition this tick (none ran between START and here): never send it now, after the tick's
            // movement packet (GrimAC Post) - START asks again next tick.
            actPending = false;
            actPendingHit = null;
        }
        if (!actFired) {
            if (++actWaitTicks > SWAP_TIMEOUT) {
                failNode(node.type == Ap3Node.Type.BOOM
                        ? "boom #" + number(node) + " couldn't go out (no block on its look for " + SWAP_TIMEOUT + " ticks)"
                        : "use #" + number(node) + " couldn't go out");
                return;
            }
            if (actReaim && player != null) {
                actReaim = false;
                aimAt(player, node);
                if (node.type == Ap3Node.Type.BOOM) {
                    boomLog(node, String.format(Locale.US, "turn start (again): to %.2f/%.2f", aimYaw, aimPitch));
                }
            }
            return;
        }
        actReaim = false;
        actNode = null;
        actFired = false;
        endAim(player);
        if (pendingUserStop != null) {
            String why = pendingUserStop;
            pendingUserStop = null;
            if (node.type == Ap3Node.Type.BOOM) {
                boomLog(node, "its use is out; now stopping for the key you pressed");
            }
            stop(why);
            return;
        }
        if (node.type == Ap3Node.Type.TERM_AURA) {
            return; // the node itself waits for the terminal to open, or retries (tickTermAura)
        }
        // BLOCK: back to what he held. finishAct runs at END, so HotbarSelect only selects it and the game mode's own tick
        // sends it at the next START - before that tick's movement packet, once, the way a hotbar key's change goes out.
        BLOCK_HAND.giveBack(Minecraft.getInstance(), player);
        if (node == activeNode && node.type == Ap3Node.Type.BOOM) {
            step = Step.CONFIRM; // tickBoom waits for the gate to break
            stepTicks = 0;
        } else if (node == activeNode) {
            finishNode();
        } else {
            applyModifiers(node);
        }
    }

    /** How far a USE node's ray looks for a block before treating the use as "at the air". */
    private static final double USE_REACH = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH;

    /** A JUMP waits this long for the ground before giving up (a node hit mid-air). */
    private static final int JUMP_WAIT_TICKS = 20;
    /** An EDGE stays armed this long waiting for the edge. */
    private static final int EDGE_WAIT_TICKS = 100;
    private static int jumpPendingTicks;
    private static int edgeArmedTicks;
    /** The jump key for the next tick - a real key, part of the record the server sees. */
    private static boolean wantJump;

    /**
     * Called after this tick's movement (the node's own or the held walk) has been decided. JUMP: press jump now if
     * on the ground. EDGE: jump on the coyote tick - see {@link #leavesGroundNextTick}.
     */
    private static void applyJumps(LocalPlayer player) {
        if (jumpPendingTicks > 0) {
            jumpPendingTicks--;
            if (player.onGround()) {
                wantJump = true;
                jumpPendingTicks = 0;
            }
        }
        if (edgeArmedTicks > 0) {
            edgeArmedTicks--;
            if (player.onGround() && (leavesGroundNextTick(player) || edgeNearerNow(player))) {
                wantJump = true;
                edgeArmedTicks = 0;
            }
        }
    }

    /**
     * The edge moment, WITH vanilla's one tick of coyote time (killer560, 2026-09-21: "remember minecraft has coyote
     * jumps for 1 tick"): {@code Entity.collide} resolves the Y axis before X/Z, so on the tick the feet walk off
     * the block the downward move still hits it first and {@code onGround} stays true after the box has left - the
     * NEXT tick can still jump, from further out. So the jump goes in on the first tick that starts with the box
     * already clear of every block below while {@code onGround} is still true: the latest possible jump.
     */
    /**
     * A floor this far under the feet is a step down, not an edge (MAX_LEDGE_DROP plus a hair). leverjump-strafe-1111: with
     * Strafe node 30's EDGE armed while he walked along the low half of a stair beside its floor, read the 0.5 step as the
     * edge and jumped at once, short of node 31's landing.
     */
    private static final double EDGE_DROP = 0.5 + 1.0e-3; // MAX_LEDGE_DROP (declared below) + epsilon

    private static boolean leavesGroundNextTick(LocalPlayer player) {
        if (!player.onGround()) {
            return false;
        }
        net.minecraft.world.phys.AABB box = player.getBoundingBox();
        if (noFloor(player, box, EDGE_DROP)) {
            return true;
        }
        // Off his floor with only a half step under him: a run crosses a stair's low half inside one tick and never lands
        // on it, so it is the edge when two more moves leave nothing within a further step.
        Vec3 v = player.getDeltaMovement();
        double h = Math.hypot(v.x, v.z);
        if (h < 1e-3 || !noFloor(player, box, 1e-3)) {
            return false;
        }
        double k = 2.0 * nextMoveScale(player, h);
        return noFloor(player, box.move(v.x * k, 0.0, v.z * k), EDGE_DROP + 0.5);
    }

    private static boolean noFloor(LocalPlayer player, net.minecraft.world.phys.AABB box, double drop) {
        return player.level().noCollision(player, box.move(0.0, -drop, 0.0).setMaxY(box.minY));
    }

    /** This tick's move over his velocity {@code h}: the ground push along it added. */
    private static double nextMoveScale(LocalPlayer player, double h) {
        return 1.0 + Ap3AlignMath.groundSpeed((float) player.getSpeed(), blockFriction(player)) / h;
    }

    /**
     * The edge is nearer now than it will be on the coyote tick: half of next tick's move (this tick's velocity plus
     * the ground push along it) already leaves the box clear below. At a run of 1.5 blocks a tick the coyote tick can
     * land up to a whole move past the edge, and where a step stands just beyond the edge the jump tick's move runs
     * into it and the step-up eats the jump (ap3strafe-1110: 45 Degree Strafe put him 0.3 further on, the coyote jump
     * from x 38.80 hit the block at x 36, he stood at y 131, skipped the next 1x1 RUN box and walked into the lava).
     * So EDGE jumps on whichever grounded tick is nearer the edge, but ONLY when the coyote tick's jump would run into a
     * block: everywhere else the coyote tick stays, which routes are planned on (leverjump-1111: the earlier jump on the
     * open EE3 route put him short of two landings, at node 23 with 45 Degree Strafe and before EE3 without it).
     */
    private static boolean edgeNearerNow(LocalPlayer player) {
        Vec3 v = player.getDeltaMovement();
        double h = Math.hypot(v.x, v.z);
        if (h < 1e-3) {
            return false;
        }
        double k = nextMoveScale(player, h);
        net.minecraft.world.phys.AABB box = player.getBoundingBox();
        if (!noFloor(player, box.move(v.x * k * 0.5, 0.0, v.z * k * 0.5), EDGE_DROP)) {
            return false;
        }
        // The coyote tick's jump: up 0.42 first (vanilla resolves Y before X/Z), then one move plus the 0.2 boost.
        double b = 1.0 + 0.2 / (h * k);
        net.minecraft.world.phys.AABB coyote = box.move(v.x * k, 0.42, v.z * k);
        return !player.level().noCollision(player, coyote.expandTowards(v.x * k * b, 0.0, v.z * k * b));
    }

    // ---- close gate: "only fires on left click, or after a terminal closes" ------------------------------------

    private static void tickGate(Minecraft client) {
        if (com.killer560.hub.util.ModScreens.blocksRoute(client)) {
            gateSawScreen = true;
        } else if (gateSawScreen) {
            releaseGate("the screen closed");
        }
        // the click half lives in consumeClick()
    }

    private static void releaseGate(String why) {
        if (Ap3Config.getInstance().isChatFeedback()) {
            chat(ModChat.text("#" + number(activeNode) + " " + activeNode.type.label() + " released"), ModChat.dim(" - " + why));
        }
        step = Step.PREP;
        stepTicks = 0;
        gateSawScreen = false;
    }

    // ---- ALIGN: onto the node's point with DISCRETE keys, by one of three methods -----------------------------
    //
    // killer560 on real Hypixel, fda6ad4 (2026-09-21 19:02): 14 server position corrections in 2 seconds during ONE
    // align - fractional stick values matched no key combination. 316516f: discrete keys, but every tap made under a
    // sent yaw that differed from the camera (the silent strafe lock, 17-35 degrees off) was corrected on the first
    // tap. So every tick's movement is one of the 17 real key combinations, and HOW the direction is chosen is a
    // setting he can A/B on an alt (Ap3Config.AlignMethod, each reporting its corrections in the dev line):
    //   Keys + Sneak (default) - camera yaw only, sent == camera always; exhaustive sneak-tap search (a keyboard's best);
    //   Sent-Yaw Planner       - the two-tap planner steering the sent yaw (exact; corrected on Hypixel in his test);
    //   Camera Planner         - the two-tap planner turning his REAL camera by bounded deltas on the live yaw, so the
    //                            sent yaw always equals the camera and nothing is hidden (exact; expected to pass).
    // NOTHING writes position or velocity. If the server corrects the position anyway, the align is abandoned at once
    // and never retried without re-entering the box (onServerPositionPacket), and two corrections in ten seconds
    // switch AP3 off.

    private static void tickAlign(Minecraft client, LocalPlayer player, Ap3Node node) {
        Vec3 pos = player.position();
        double ex = node.x - pos.x;
        double ez = node.z - pos.z;
        double err = Math.max(Math.abs(ex), Math.abs(ez));
        Ap3Config cfg = Ap3Config.getInstance();
        boolean fast = node.type == Ap3Node.Type.FAST_ALIGN;
        // Fast Align always steers the real (camera) yaw - its planner snaps it freely, one delta per tick.
        Ap3Config.AlignMethod method = fast ? Ap3Config.AlignMethod.CAMERA : cfg.getAlignMethod();
        // Fast Align used to be clamped to 0.001 here no matter what the setting said, which made the setting a
        // lie for this node type and put a hard floor 30,000x looser than the .00000003 killer560 is aiming at
        // (2026-09-28). The configured value is now honored; Ap3Config.MIN_ALIGN_TOLERANCE is the only floor,
        // and the default is unchanged, so nothing moves unless he tightens it himself.
        alignTolerance = cfg.getAlignTolerance();
        if (step == Step.PREP) {
            double dist = Math.sqrt(ex * ex + ez * ez);
            if (dist > ALIGN_REACH + node.length / 2.0 + node.width / 2.0) {
                failNode(String.format(Locale.US, "too far from align #%d (%.1f blocks)", number(node), dist));
                return;
            }
            step = Step.DO;
            alignModelReset();
            Ap3FastAlign.reset();
            tickNode = null;
            alignWall = null;
            Vec3 entryVel = player.getDeltaMovement();
            alignEntryDist = dist;
            alignEntrySpeed = Math.hypot(entryVel.x, entryVel.z);
            startAlignClock(node);
            ledgeInit(player, node);
            if (method == Ap3Config.AlignMethod.SENT_YAW) {
                // The sent yaw is the keys' frame for the whole align: take it over now (seeded from the live yaw).
                engageYawLock(player);
            }
        }
        Vec3 vel = player.getDeltaMovement();
        boolean still = Ap3AlignMath.horizontalZeroed(vel.x, vel.z);
        alignObserve(player);
        observePush(player);
        if (alignWall == null && (!fast || tickNode == node && tickOff)) {
            alignWall = pointWall(client.level, player, ex, ez);
            if (alignWall != null) {
                axisKey = null;
                LOGGER.info("[AP3] Align #{}: its point is on the wall he touches ({}) - sliding along it", number(node),
                        alignWall.getName());
            }
        }
        boolean pinned = alignWall != null && touching(client.level, player, alignWall);
        if (pinned) {
            // The wall holds the axis into it; only the along-wall error counts.
            err = alignWall.getAxis() == Direction.Axis.X ? Math.abs(ez) : Math.abs(ex);
        }
        if (keysBestEffort && still) {
            // Keys + Sneak could not get inside the tolerance and nothing in its search gets closer: done as it is.
            clearMovement();
            if (++settleTicks >= SETTLE_TICKS) {
                if (cfg.isChatFeedback()) {
                    chat(ModChat.text("Align "), ModChat.value("#" + number(node)), ModChat.dim(String.format(Locale.US,
                            " - keys-only best: %.4f off (turn on a planner method for exact)", err)));
                }
                reportAlignTimer(node, pos.x - node.x, pos.z - node.z, null);
                finishNode();
            }
            return;
        }
        // Done: both axes inside the tolerance and no velocity the game will still apply, held SETTLE_TICKS with no
        // input so it is really at rest.
        if (err <= alignTolerance && still) {
            clearMovement();
            if (++settleTicks >= SETTLE_TICKS) {
                if (tickNode == node && tickPlanned) {
                    LOGGER.info("[AP3] Fast Align #{}: on its point and stopped {} tick(s) after entering{} (X off {}, Z off {})",
                            number(node), tickCounter - tickEntryEnd, tickOff ? ", finished by the regular Fast Align" : "",
                            String.format(Locale.US, "%+.6f", pos.x - node.x), String.format(Locale.US, "%+.6f", pos.z - node.z));
                }
                reportAlignTimer(node, pos.x - node.x, pos.z - node.z, null);
                finishNode();
            }
            return;
        }
        settleTicks = 0;
        if (stepTicks > cfg.getAlignTimeoutTicks()) {
            // Never a direct correction: if the keys cannot land it in time, the node fails, as it always did.
            failNode(String.format(Locale.US, "couldn't align on #%d (%.4f blocks off)", number(node), err));
            return;
        }
        if (method != Ap3Config.AlignMethod.SENT_YAW && strafeLock
                && Math.abs(Mth.wrapDegrees(serverYaw - player.getYRot())) > STRAFE_DONE) {
            // A walk's lock is still gliding the sent yaw back to the camera: nothing moves under a sent yaw that is
            // not the camera on these methods. tickStrafe glides faster while an align waits (2-3 ticks).
            clearMovement();
            alignPhase = "waiting for the sent yaw to reach the camera";
            return;
        }
        if (player.isInLava() || hazardAt(player, pos.x, pos.y, pos.z)) {
            // Already in it: no plan can be trusted here (lava's own drag and Hypixel's lava bounce), and fighting it is
            // what lagged him (2026-10-26 23:15:15-18 and 23:17:07-18: 60-180 ms ticks, ten of them per frame). The align
            // lets go, says so once, and he gets himself out.
            clearMovement();
            String what = player.isInLava() ? "lava" : "a hazard (fire, cactus, berry bush, magma or powder snow)";
            LOGGER.info("[AP3] Align #{}: you are in {} - the align stops here and leaves getting out to you", number(node), what);
            ModChat.log("AP3", ModChat.text("Align #" + number(node) + ": you are in " + what + " - stopped aligning"));
            finishNode();
            return;
        }
        if (ledgeSettle(player, node, pos, still)) {
            return;
        }
        if (alignWall != null) {
            // Both planners model open ground: their plans push into the wall, it eats that move and they start over
            // (node #353, 2 s of jitter). The axis align's wall slide steers the free axis alone.
            Vec3 wall = new Vec3(alignWall.getStepX(), 0.0, alignWall.getStepZ());
            Vec3 tan = new Vec3(-wall.z, 0.0, wall.x);
            alignPredValid = false;
            tickWallSlide(player, wall, tan, ex * tan.x + ez * tan.z, vel.x * tan.x + vel.z * tan.z, pinned);
            return;
        }
        Ap3DiscretePlanner.startBudget();
        try {
            boolean done = fast && (driveTick(player, node) || driveFast(player, ex, ez));
            if (!done) {
                // Fast Align found nothing (or spent the budget looking): the regular planner gets a budget of its own,
                // so the tick always ends with a plan. Until 2026-10-27 it inherited a spent budget and its search
                // returned before scoring anything - "coarse best 1.8e+308", no keys, the align stalled 0.5 off its point
                // and ended after 20 ticks (testkit 1026-boss-ap3-lights-run on a loaded machine).
                Ap3DiscretePlanner.startBudget();
                driveDiscrete(player, ex, ez, method);
            }
            ledgeGuard(player, node);
            stepUpUnsneaked(player, node); // a rest start that would step up on its first tick (GrimAC's skipped tick)
        } finally {
            Ap3DiscretePlanner.endBudget();
        }
        if (Ap3DiscretePlanner.budgetSpent()) {
            budgetSpentTicks++;
            if (budgetSpentTicks == 1) {
                LOGGER.info("[AP3] Align #{}: planning ran out of its {} ms on tick {} - using the best found", number(node),
                        Ap3DiscretePlanner.PLAN_BUDGET_NANOS / 1_000_000L, stepTicks);
            }
            if (budgetSpentTicks >= BUDGET_GIVE_UP) {
                clearMovement();
                String msg = String.format(Locale.US, "Align #%d: no plan converged in %d ticks (%.3f off) - stopped aligning",
                        number(node), budgetSpentTicks, err);
                LOGGER.info("[AP3] {}", msg);
                ModChat.log("AP3", ModChat.text(msg));
                finishNode();
            }
        } else {
            budgetSpentTicks = 0;
        }
    }

    /** The wall the running align's point sits against (it slides along it), or null on open ground. */
    private static Direction alignWall;
    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    /** A side he touches whose wall the point is on (no farther from it than the tolerance), or null. */
    private static Direction pointWall(Level level, LocalPlayer player, double ex, double ez) {
        for (Direction d : SIDES) {
            double toward = ex * d.getStepX() + ez * d.getStepZ();
            if (toward > -alignTolerance && touching(level, player, d)) {
                return d;
            }
        }
        return null;
    }

    /** Ticks in a row the align's planning ran out of time; at {@link #BUDGET_GIVE_UP} the align ends. */
    private static int budgetSpentTicks;
    private static final int BUDGET_GIVE_UP = 20;

    /**
     * Whether a player standing at (x, feetY, z) would be touching something that hurts: lava, fire, soul fire, a lit
     * campfire, cactus, a sweet berry bush, powder snow (any of them overlapping his box, grown a hair as vanilla's
     * contact check is), or magma under his feet. Read straight off the blocks; nothing is sent.
     */
    static boolean hazardAt(LocalPlayer player, double x, double feetY, double z) {
        net.minecraft.world.level.Level level = player.level();
        double hw = player.getBbWidth() / 2.0;
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(x - hw, feetY, z - hw, x + hw,
                feetY + player.getBbHeight(), z + hw).inflate(0.001);
        int x0 = net.minecraft.util.Mth.floor(box.minX), x1 = net.minecraft.util.Mth.floor(box.maxX);
        int y0 = net.minecraft.util.Mth.floor(box.minY), y1 = net.minecraft.util.Mth.floor(box.maxY);
        int z0 = net.minecraft.util.Mth.floor(box.minZ), z1 = net.minecraft.util.Mth.floor(box.maxZ);
        net.minecraft.core.BlockPos.MutableBlockPos bp = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int by = y0; by <= y1; by++) {
                    net.minecraft.world.level.block.state.BlockState st = level.getBlockState(bp.set(bx, by, bz));
                    if ((st.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)
                            && box.minY < by + st.getFluidState().getHeight(level, bp))
                            || st.is(net.minecraft.world.level.block.Blocks.FIRE)
                            || st.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
                            || st.is(net.minecraft.world.level.block.Blocks.CACTUS)
                            || st.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
                            || st.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                            || (st.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                                && st.getValue(net.minecraft.world.level.block.CampfireBlock.LIT))) {
                        return true;
                    }
                }
                // Magma burns from under the feet.
                net.minecraft.world.level.block.state.BlockState below = level.getBlockState(
                        bp.set(bx, net.minecraft.util.Mth.floor(feetY - 0.01), bz));
                if (below.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- the ledge guard (killer560, 2026-10-26: "sometimes align will send me flying off of a small ledge that I am on
    // while trying to align me. it should never be able to take me off of more than half a block height wise from my
    // position") ---------------------------------------------------------------------------------------------------
    //
    // After the planner has chosen this tick's keys, the position they lead to (its own one-step model, alignPredX/Z)
    // is checked for a floor: some collision box within MAX_LEDGE_DROP under the feet anywhere under his footprint. None
    // there while he stands on the ground: Sneak goes down with the same keys. Vanilla's own edge protection
    // (Player.maybeBackOffFromEdge, on isShiftKeyDown - which LocalPlayer reads from this tick's input, javap 26.1.2)
    // then clips the move at the edge, momentum included, exactly as it does for a player holding shift - so the guard
    // never writes a position and the server sees an ordinary sneak. A target that itself has no floor under it is
    // aligned to as close as is safe and then left (ledgeSettle), with a log line.

    /** The largest drop below his feet an align may take him off (killer560's half block). */
    static final double MAX_LEDGE_DROP = 0.5;
    /** Ticks the guard has held him at an edge in the current align, and whether it was said in the log. */
    private static int ledgeGuardTicks;
    private static boolean ledgeTargetUnsupported;

    /**
     * The feet height the current align started from (its first tick on the ground), or NaN until then. Every floor test
     * is against THIS, not the feet of the tick: a staircase of half steps would otherwise pass "a floor within 0.5" on
     * every tick and add up to any drop (killer560, 2026-10-26: "sometimes fastalign still goes off of stairs").
     */
    private static double ledgeStartY = Double.NaN;
    /** The current align's point height (its node's y). */
    private static double ledgeTargetY = Double.NaN;

    /**
     * Whether a player at (x, z) has a floor no lower than {@code startY - MAX_LEDGE_DROP} under his footprint: some
     * collision box reaching into [startY - 0.5, feetY). The bottom edge is inclusive (a half step exactly 0.5 down is
     * allowed), which the first cut's open bottom was not.
     */
    static boolean supportedAt(LocalPlayer player, double x, double feetY, double z, double startY) {
        double hw = player.getBbWidth() / 2.0 - 1.0e-7;
        double bottom = startY - MAX_LEDGE_DROP - 1.0e-3;
        double top = Math.max(feetY, startY) - 1.0e-4;
        if (top <= bottom) {
            return false;
        }
        net.minecraft.world.phys.AABB probe = new net.minecraft.world.phys.AABB(x - hw, bottom, z - hw, x + hw, top, z + hw);
        return !player.level().noCollision(player, probe);
    }

    /**
     * Off (killer560, 2026-10-27): the held-walk edge stop fired on his run node over a gap the run crosses ("run nodes
     * now ... walk left and right repeatedly"): a run between two floors at the same height looks like "no floor" for a
     * tick. Runs go where he placed them again; the pull into a passed align stays.
     */
    static final boolean WALK_EDGE_STOP = false;

    /** Off for good (killer560, 2026-10-27): a run never hands over to, or pulls into, a node whose box it missed. */
    static final boolean PASS_BESIDE_TAKEOVER = false;

    /** A held walk stops only where the floor ahead is more than this far below where the walk began. */
    static final double WALK_FALL_GUARD = 3.0;

    /** {@link #supportedAt} with a deeper allowed drop: some floor no lower than {@code startY - drop}. */
    static boolean supportedWithin(LocalPlayer player, double x, double feetY, double z, double startY, double drop) {
        double hw = player.getBbWidth() / 2.0 - 1.0e-7;
        double bottom = startY - drop - 1.0e-3;
        double top = Math.max(feetY, startY) - 1.0e-4;
        if (top <= bottom) {
            return false;
        }
        net.minecraft.world.phys.AABB probe = new net.minecraft.world.phys.AABB(x - hw, bottom, z - hw, x + hw, top, z + hw);
        return !player.level().noCollision(player, probe);
    }

    static boolean supportedAt(LocalPlayer player, double x, double feetY, double z) {
        return supportedAt(player, x, feetY, z, feetY);
    }

    /**
     * Where (dx, dz) the next {@code ticks} ticks take him from here: the first with these keys, the rest braking as
     * hard as a key can - i.e. whether he can still stop short after this press - the planner's own movement model (the same one alignPredX/Z come from), at the frame yaw the keys go out at.
     */
    private static double[][] ledgePredict(LocalPlayer player, int fw, int st, boolean sneak, float yaw, int ticks) {
        Ap3DiscretePlanner.Model m = modelFor(player, true);
        Ap3DiscretePlanner.State s = new Ap3DiscretePlanner.State();
        Vec3 vel = player.getDeltaMovement();
        s.ex = 0;
        s.ez = 0;
        s.vx = vel.x;
        s.vz = vel.z;
        s.sprinting = sprintLikely(player);
        s.crouching = lastSneakSent;
        s.sentYaw = yaw;
        double[][] out = new double[ticks][];
        for (int i = 0; i < ticks; i++) {
            Ap3DiscretePlanner.Action a;
            if (i == 0) {
                a = new Ap3DiscretePlanner.Action(fw, st, sneak);
            } else if (Math.hypot(s.vx, s.vz) > 1.0e-3) {
                // After this press: the hardest stop a key can make (the key against his velocity), not a coast - the
                // planner brakes on its next ticks, and a coast refused every press near an edge (lava beside, 1026).
                int[] k = nearestKey8(-s.vx, -s.vz, yaw);
                a = new Ap3DiscretePlanner.Action(k[0], k[1], false);
            } else {
                a = Ap3DiscretePlanner.NONE;
            }
            Ap3DiscretePlanner.step(s, a, yaw, m);
            out[i] = new double[]{-s.ex, -s.ez, s.vx, s.vz};
        }
        return out;
    }

    /**
     * Whether pressing (fw, st, sneak) now keeps every predicted position over a floor no lower than start - 0.5
     * (killer560's rule), AND - wherever a predicted position is over a LOWER floor than his feet - whether the fall onto
     * it stays over that floor too. Stepping down is a short fall: three ticks in the air where no key can brake him, so
     * a stair's half-block-wide low half can pass under him before he reaches its height (his 2026-10-26 23:15:14 and
     * 23:17:06 falls). Those ticks are predicted as the air does them (velocity times 0.91 a tick, no push) and each must
     * still have a floor.
     * <p>
     * Until 2026-10-27 the rule was stricter - no stepping down at all unless the point was lower - and it stranded him
     * (his 09:25:55 align #34: started on the stair's low half, stepped up, then every press toward the point crossed the
     * low half and was refused; he stood 0.78 from the point for 50 ticks). Crossing a low half that he lands on is fine.
     */
    private static boolean ledgeSafe(LocalPlayer player, int fw, int st, boolean sneak, float yaw) {
        return ledgeSafe(player, fw, st, sneak, yaw, ledgeStartY); // a floor no lower than start - 0.5
    }

    private static boolean ledgeSafe(LocalPlayer player, int fw, int st, boolean sneak, float yaw, double floorLine) {
        Vec3 pos = player.position();
        for (double[] d : ledgePredict(player, fw, st, sneak, yaw, LEDGE_LOOKAHEAD)) {
            double x = pos.x + d[0];
            double z = pos.z + d[1];
            if (!supportedAt(player, x, pos.y, z, floorLine) || hazardAt(player, x, pos.y, z)) {
                return false;
            }
            if (!supportedAt(player, x, pos.y, z, pos.y)) {
                // Over a lower floor here: he drops onto it. Follow the drift through the fall.
                double vx = d[2];
                double vz = d[3];
                for (int k = 0; k < LEDGE_FALL_TICKS; k++) {
                    vx *= AIR_DRAG;
                    vz *= AIR_DRAG;
                    x += vx;
                    z += vz;
                    if (!supportedAt(player, x, pos.y, z, floorLine) || hazardAt(player, x, pos.y, z)) {
                        return false;
                    }
                }
                return true; // landed: the presses after the landing are planned from there
            }
        }
        return true;
    }

    /** Ticks a 0.5 step down keeps him in the air (0.078 + 0.155 + 0.230 > 0.5). */
    private static final int LEDGE_FALL_TICKS = 3;
    /** Horizontal drag in the air per tick. */
    private static final double AIR_DRAG = 0.91;

    /** This tick plus the braking after it: a press that is fine now but leaves too much speed to stop is not fine. */
    private static final int LEDGE_LOOKAHEAD = 3;

    private static void ledgeGuard(LocalPlayer player, Ap3Node node) {
        if (!player.onGround()) {
            return; // in the air a press can no longer change where he lands
        }
        if (Double.isNaN(ledgeStartY)) {
            ledgeStartY = player.getY(); // the align began in the air: its start is where it first stood
        }
        if (player.getY() < ledgeStartY - MAX_LEDGE_DROP - 1.0e-3) {
            return; // already below the line (a server correction, a ledge the guard never saw): nothing to keep
        }
        float yaw = player.getYRot();
        int fw = (wantForward ? 1 : 0) - (wantBackward ? 1 : 0);
        int st = (wantLeft ? 1 : 0) - (wantRight ? 1 : 0);
        if (ledgeSafe(player, fw, st, wantSneak, yaw)) {
            return;
        }
        // The planner's press (or its coast) leads off the edge. Sneak alone is not enough: vanilla's edge back-off
        // (Player.maybeBackOffFromEdge) only stops a drop of maxUpStep (0.6) or more, so it lets him onto a half step and
        // off the far side of it - his 2026-10-26 23:15:14 fall. Take the first replacement whose predicted path stays
        // over the floor: no keys with sneak, then the key combination against his velocity with sneak, then without.
        Vec3 v = player.getDeltaMovement();
        int[] brake = Math.hypot(v.x, v.z) > 1.0e-3 ? nearestKey8(-v.x, -v.z, yaw) : new int[]{0, 0};
        int[][] tries;
        if (Math.hypot(v.x, v.z) < 0.02 && node != null) {
            // Standing still with the planner's press refused: no keys would keep him there forever (his 09:25:55 align #34
            // stood 50 ticks). A sneak-held step toward the point goes first - slow, and checked like any press.
            Vec3 pos = player.position();
            int[] toward = nearestKey8(node.x - pos.x, node.z - pos.z, yaw);
            tries = new int[][]{{toward[0], toward[1], 1}, {0, 0, 1}};
        } else {
            tries = new int[][]{{0, 0, 1}, {brake[0], brake[1], 1}, {brake[0], brake[1], 0}};
        }
        int[] pick = null;
        for (int[] t : tries) {
            if (ledgeSafe(player, t[0], t[1], t[2] == 1, yaw)) {
                pick = t;
                break;
            }
        }
        if (pick == null) {
            pick = new int[]{brake[0], brake[1], 1}; // nothing predicted safe: brake as hard as a key can, sneak down
        }
        writeDiscrete(player, pick[0], pick[1], pick[2] == 1, false, yaw, modelFor(player, true), lastSneakSent);
        if (pick[0] == 0 && pick[1] == 0) {
            clearMovement();
            wantSneak = pick[2] == 1;
        }
        // The planner's push expectation was for its own press; do not let this tick teach it a wrong push scale.
        pushPending = false;
        predictedSprintValid = false;
        alignPredValid = false;
        if (ledgeGuardTicks++ == 0) {
            LOGGER.info("[AP3] Align #{}: the planned press would take you more than {} below where the align started (y {})"
                            + " or into a hazard - pressing {}{}{}{}{} instead", number(node), MAX_LEDGE_DROP,
                    String.format(Locale.US, "%.3f", ledgeStartY), wantForward ? "W" : "", wantBackward ? "S" : "",
                    wantLeft ? "A" : "", wantRight ? "D" : "", wantSneak ? " sneak" : " nothing");
        }
        alignPhase = alignPhase + " [ledge guard]";
    }

    /**
     * No step-up on the first moving tick from rest (killer560's #34 from the stair's low half, 2026-10-27). GrimAC 2.3.74's
     * own per-tick debug (grim consoledebug, testkit 1027-ap3-lowrep: 17 of 24 runs flagged before this) shows why: a
     * player at rest sends no position packets, so GrimAC checks the first moving tick as a possibly skipped tick
     * ("t-0.03-t", couldSkipTick / skippedTickInActualMovement). That tick passes on uncertainty, but its own prediction
     * of it neither stepped up nor moved the full press ("P: -0.0500 0.0004 -0.4144 / A: -0.1508 0.5 -0.4144"), so the
     * next tick starts from the wrong velocity: Simulation 0.43-0.53 and setbacks. Taking the sneak off the press changed
     * nothing (jar s2ee3-g: same P and A, 14 of 24 still flagged). Once he is moving GrimAC predicts the step-up exactly
     * (O 1e-15 on the later step-up ticks). So: at rest, a press whose first move would run into a higher floor is
     * replaced by the nearest key (no sneak) whose first move does not - he starts along the low half, and the step-up
     * comes on a later tick that GrimAC sees whole. If every key would, nothing is pressed this tick.
     */
    private static void stepUpUnsneaked(LocalPlayer player, Ap3Node node) {
        if (node == null || !player.onGround()) {
            return;
        }
        Vec3 v = player.getDeltaMovement();
        if (Math.hypot(v.x, v.z) >= 0.003) {
            return; // moving: his position packets go out every tick and GrimAC predicts a step-up exactly
        }
        int fw = (wantForward ? 1 : 0) - (wantBackward ? 1 : 0);
        int st = (wantLeft ? 1 : 0) - (wantRight ? 1 : 0);
        if (fw == 0 && st == 0) {
            return;
        }
        float yaw = player.getYRot();
        if (!firstMoveStepsUp(player, fw, st, yaw)) {
            return;
        }
        double want = Math.atan2(-st, fw);
        int[] pick = null;
        double best = Double.MAX_VALUE;
        for (int kf = -1; kf <= 1; kf++) {
            for (int ks = -1; ks <= 1; ks++) {
                if (kf == 0 && ks == 0) {
                    continue;
                }
                double diff = Math.abs(Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-ks, kf) - want)));
                if (diff < best && !firstMoveStepsUp(player, kf, ks, yaw) && ledgeSafe(player, kf, ks, false, yaw)) {
                    best = diff;
                    pick = new int[]{kf, ks};
                }
            }
        }
        if (pick == null || best > 100.0) {
            clearMovement(); // no key starts him without the step: a still tick
            wantSneak = false;
        } else {
            writeDiscrete(player, pick[0], pick[1], false, false, yaw, modelFor(player, true), lastSneakSent);
        }
        pushPending = false;
        predictedSprintValid = false;
        alignPredValid = false;
        if (stepUpTicks++ == 0) {
            LOGGER.info("[AP3] Align #{}: at rest below a step - the first press goes {} so the step-up is not on GrimAC's"
                    + " skipped-tick check", number(node), pick == null || best > 100.0 ? "nowhere (a still tick)"
                    : String.format(Locale.US, "%.0f degrees off the plan, along the low floor", best));
        }
        alignPhase = alignPhase + " [rest step]";
    }

    /** Whether the first tick of keys (fw, st) from rest would run his box into something (a step up, or a wall). */
    private static boolean firstMoveStepsUp(LocalPlayer player, int fw, int st, float yaw) {
        double rel = Math.atan2(-st, fw);
        double dirYaw = Math.toRadians(yaw) + rel;
        // From rest the first tick moves about speed x 1.0 on the ground (0.44 at speed 0.45 in the testkit trace).
        double d = Math.max(0.1, player.getSpeed()) * 1.05;
        double dx = -Math.sin(dirYaw) * d;
        double dz = Math.cos(dirYaw) * d;
        return !player.level().noCollision(player, player.getBoundingBox().move(dx, 0.0, dz));
    }

    private static int stepUpTicks;

    /**
     * An align whose target has no floor within half a block under it can never land without the drop: once the guard
     * has stopped him at the edge and he is at rest, the align ends there, as close as was safe, and says so.
     */
    private static boolean ledgeSettle(LocalPlayer player, Ap3Node node, Vec3 pos, boolean still) {
        double moved = Math.hypot(pos.x - ledgeLastX, pos.z - ledgeLastZ);
        ledgeLastX = pos.x;
        ledgeLastZ = pos.z;
        if (!ledgeTargetUnsupported || ledgeGuardTicks == 0 || !player.onGround()) {
            return false;
        }
        if (ledgeHoldTicks == 0 && moved > 0.003 && ledgeGuardTicks < 3) {
            return false; // still closing in along the edge
        }
        // At the edge: no more presses, sneak kept down while friction takes the speed the planner built up (the
        // edge clip stops the move, not the velocity), then done. The guard still checks that coast (a half step's
        // edge is no edge to vanilla's clip) and brakes instead when it would carry him off.
        clearMovement();
        wantSneak = true;
        ledgeGuard(player, node);
        ledgeHoldTicks++;
        if (!still && ledgeHoldTicks < 40) {
            return true;
        }
        double off = Math.max(Math.abs(pos.x - node.x), Math.abs(pos.z - node.z));
        String msg = String.format(Locale.US, "Align #%d: settled as close as is safe, %.3f from its point (the point is"
                + " past a drop of more than %.1f)", number(node), off, MAX_LEDGE_DROP);
        LOGGER.info("[AP3] {}", msg);
        ModChat.log("AP3", ModChat.text(msg));
        reportAlignTimer(node, pos.x - node.x, pos.z - node.z, null);
        finishNode();
        return true;
    }

    /** The align's first tick: forget the last align's edge, and find out whether this one's point has a floor. */
    private static void ledgeInit(LocalPlayer player, Ap3Node node) {
        Vec3 pos = player.position();
        ledgeGuardTicks = 0;
        stepUpTicks = 0;
        ledgeHoldTicks = 0;
        ledgeLastX = pos.x;
        ledgeLastZ = pos.z;
        ledgeStartY = player.onGround() ? pos.y : Double.NaN;
        ledgeTargetY = node.y;
        ledgeTargetUnsupported = player.onGround() && (!supportedAt(player, node.x, pos.y, node.z, pos.y)
                || hazardAt(player, node.x, pos.y, node.z));
        budgetSpentTicks = 0;
        if (ledgeTargetUnsupported) {
            LOGGER.info("[AP3] Align #{}: its point ({}, {}) has no floor within {} under it - it will stop as close as"
                            + " is safe", number(node), String.format(Locale.US, "%.3f", node.x),
                    String.format(Locale.US, "%.3f", node.z), MAX_LEDGE_DROP);
        }
    }

    private static int ledgeHoldTicks;
    private static double ledgeLastX;
    private static double ledgeLastZ;

    /**
     * Fast Align (killer560, 2026-09-22: "one more attempt at making a faster align node... the sole focus is making it
     * as fast as possible"): {@link Ap3FastAlign} plans the fewest ticks until you are AT REST on the point - the last
     * presses brake (any key combo, sneak included, at any yaw) instead of coasting down to vanilla's 0.003 zeroing line.
     * Its first press goes out at its yaw, reached with ONE delta on the live running yaw (never wrapped or clamped to
     * 0-360; not capped at the regular align's 30 degrees). Re-planned every tick from the measured state; it reuses last
     * tick's schedule while that still lands. False = no plan found: the regular planner drives this tick.
     */
    // ---- Fast Align, tick-exact (align12-1110) ----------------------------------------------------------------------
    //
    // killer560 (2026-11-10): "its only goal should be 2 tick align - 1 tick align", 0.0002 on each axis of the box,
    // counted from the tick that enters the box ("that tick wouldnt count"). Ap3TickAlign replays the game's own ground
    // tick exactly and solves the keys and a free yaw for the shortest stop on the point. scanBoxes' look-ahead fires the
    // node on the END of the tick before he would enter, so the entering tick is the plan's first and is steered too. A
    // tick on which the real client leaves the replica (a wall, a ledge, a server push, an effect) hands the rest of the
    // align to the regular Fast Align below.

    private static final Ap3TickAlign.S tickState = new Ap3TickAlign.S();
    private static final Ap3TickAlign.S tickExpect = new Ap3TickAlign.S(), tickFrom = new Ap3TickAlign.S();
    /** The tick last played, for the hand-off line. */
    private static int playedFw, playedSt;
    /** tickCounter when a plan's tick was last played. */
    private static long tickPlayedAt = -1;
    private static boolean playedSh, playedSk;
    private static float playedYaw;
    private static final Ap3TickAlign.Plan tickPlan = new Ap3TickAlign.Plan();
    private static final Ap3TickAlign.Box tickBox = new Ap3TickAlign.Box();
    private static final Identifier SPRINT_MODIFIER = Identifier.withDefaultNamespace("sprinting");
    private static final long TICK_BUDGET_NS = 8_000_000L;
    /** The align the plan is for (null: none yet this firing), the next plan tick, and the tickCounter at the END of the
     *  entering tick. */
    private static Ap3Node tickNode;
    private static int tickAt;
    private static long tickEntryEnd;
    /** The replica lost him this align: the regular Fast Align finishes it. */
    private static boolean tickOff;
    private static boolean tickExpectValid;
    /** A plan was found this align; ticks the search ran out of time (the regular Fast Align plays those). */
    private static boolean tickPlanned;
    private static int tickMisses;
    /** Idle ticks played while the ground flag was off after a teleport (see driveTick). */
    private static int tickSettle;

    /** The replica's start state from the player at the END of a tick; false where the replica does not apply. */
    private static boolean tickCapture(LocalPlayer p, Ap3TickAlign.S s) {
        return tickCapture(p, s, false);
    }

    /** {@code anyGround}: the ground flag is not asked (the tick after a teleport, see driveTick). */
    private static boolean tickCapture(LocalPlayer p, Ap3TickAlign.S s, boolean anyGround) {
        if (!anyGround && !p.onGround() || p.isInWater() || p.isInLava() || p.isPassenger() || p.isUsingItem() || p.getAbilities().flying
                || p.isFallFlying() || p.horizontalCollision || blockFriction(p) != 0.6f) {
            return false;
        }
        AttributeInstance a = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (a == null) {
            return false;
        }
        boolean sprintMod = a.hasModifier(SPRINT_MODIFIER);
        Vec3 v = p.getDeltaMovement();
        s.x = p.getX();
        s.z = p.getZ();
        s.vx = v.x;
        s.vz = v.z;
        s.sprint = p.isSprinting();
        s.mod = sprintMod;
        s.shiftPrev = p.input.keyPresses.shift();
        s.fwdPrev = p.input.hasForwardImpulse();
        s.speed = p.getSpeed();
        s.u = sprintMod ? a.getValue() / (1.0 + Ap3TickAlign.SPRINT_AMT) : a.getValue();
        s.trig = ((com.killer560.hub.ap3.mixin.Ap3SprintTriggerAccessor) p).killer560$sprintTriggerTime();
        s.canSprint = p.getFoodData().getFoodLevel() > 6 || p.getAbilities().mayfly;
        s.driven = true;
        // getSpeed() (his last tick's, so maybe from before a late sprint copy) must be what the replica computes, or something
        // it does not know is changing the speed
        return Math.abs(s.speed - Ap3TickAlign.attrSpeed(s.u, sprintMod)) < 1.0e-6f
                || Math.abs(s.speed - Ap3TickAlign.attrSpeed(s.u, !sprintMod)) < 1.0e-6f;
    }

    /** Which part of {@link #tickCapture}'s test said no (cold path: the hand-off line). */
    private static String tickWhy(LocalPlayer p) {
        return !p.onGround() ? "off the ground" : p.horizontalCollision ? "against a wall" : p.isUsingItem() ? "using an item"
                : blockFriction(p) != 0.6f ? "block friction " + blockFriction(p) : p.isInWater() || p.isInLava() || p.isPassenger()
                || p.getAbilities().flying || p.isFallFlying() ? "in water, riding or flying"
                : "speed " + p.getSpeed() + " is not what its attribute gives";
    }

    /** The look-ahead: would the next tick, on the keys and yaw of the tick just played, take him into (or across) this box? */
    private static boolean entersNextTick(LocalPlayer p, Ap3Node node) {
        if (node.horizontalDistance(p.position()) > 2.5 || Math.abs(p.getY() - node.y) > Ap3Node.BOX_Y_TOLERANCE
                || !tickCapture(p, tickState)) {
            return false;
        }
        Input k = p.input.keyPresses;
        double ax = tickState.x, az = tickState.z;
        tickState.driven = AUTO_SPRINT && com.killer560.hub.autosprint.AutoSprintFeature.modDriving();
        Ap3TickAlign.step(tickState, (k.forward() ? 1 : 0) - (k.backward() ? 1 : 0), (k.left() ? 1 : 0) - (k.right() ? 1 : 0),
                k.shift(), k.sprint(), p.getYRot());
        return tickBoxFor(node).crossed(ax, az, tickState.x, tickState.z);
    }

    private static Ap3TickAlign.Box tickBoxFor(Ap3Node node) {
        net.minecraft.world.phys.AABB b = node.triggerBox(0.1);
        return tickBox.set(b.minX, b.minZ, b.maxX, b.maxZ);
    }

    /** One tick of the tick-exact Fast Align; false hands this tick, and the rest of the align, to {@link #driveFast}. */
    private static boolean driveTick(LocalPlayer player, Ap3Node node) {
        if (tickNode != node) {
            tickNode = node;
            tickAt = 0;
            tickPlan.n = 0;
            tickOff = false;
            tickExpectValid = false;
            tickPlanned = false;
            tickMisses = 0;
            tickSettle = 0;
            tickPrePending = preFired != node ? 0 : Float.isNaN(pre.best2) ? 1 : 2;
            if (tickPrePending > 0) { // copied now: a search for the next node may restart pre
                tickPlan.copyFrom(pre.plan);
                tickPreYaw1 = pre.best;
                tickPreYaw2 = pre.best2;
            }
            tickEntryEnd = tickCounter + (node.contains(player.position()) ? 0 : 1 + tickPrePending);
            preFired = null;
        }
        if (tickOff) {
            return false;
        }
        if (!player.onGround() && !tickPlanned && tickSettle++ < 2 && Math.abs(player.getY() - node.y) < 0.01
                && Math.abs(player.getDeltaMovement().y) < 0.1) {
            // A teleport (a leap into the box) leaves the ground flag off for one tick, so that tick would move him by air
            // physics, which the replica does not model: it plays idle (his own yaw) and the plan starts from the state
            // after it, on the ground again.
            tickExpectValid = false;
            alignPhase = "settling after a teleport";
            // The idle tick leaves a resting player where he is, so the plan for the tick after it is searched now (its own
            // budget); the next tick plays it, or searches again on other first directions.
            if (tickCapture(player, tickState, true) && tickState.vx * tickState.vx + tickState.vz * tickState.vz < 1.0e-8) {
                tickState.mod &= !tickState.sprint;
                tickState.sprint = false;
                tickState.shiftPrev = false;
                tickState.fwdPrev = false;
                tickState.trig = Math.max(0, tickState.trig - 1);
                tickState.speed = Ap3TickAlign.attrSpeed(tickState.u, tickState.mod);
                if (!tickSolve(player.getYRot(), node, Math.min(Ap3TickAlign.TOL, alignTolerance), 1)) {
                    tickPlan.n = 0;
                    tickMisses++;
                }
            }
            writeDiscrete(player, 0, 0, false, false, player.getYRot(), null, player.input.keyPresses.shift());
            return true;
        }
        if (!tickCapture(player, tickState)) {
            return tickLost(node, "not walking on flat ground at his plain speed (" + tickWhy(player) + ")");
        }
        if (tickExpectValid) {
            double miss = Math.max(Math.max(Math.abs(tickState.x - tickExpect.x), Math.abs(tickState.z - tickExpect.z)),
                    Math.max(Math.abs(tickState.vx - tickExpect.vx), Math.abs(tickState.vz - tickExpect.vz)));
            if (miss > 1.0e-7) {
                return tickLost(node, String.format(Locale.US, "the game moved him %.2g off the replica%s [played keys %d/%d%s%s at"
                                + " yaw %.4f, yaw now %.4f; from sprint %b trig %d fwd %b; expected d(%+.5f, %+.5f) sprint %b trig %d, got"
                                + " d(%+.5f, %+.5f) sprint %b trig %d; can sprint %b]", miss, tickState.sprint != tickExpect.sprint ? " (sprint differs)" : "",
                        playedFw, playedSt, playedSh ? " sneak" : "", playedSk ? " sprintkey" : "", playedYaw, player.getYRot(),
                        tickFrom.sprint, tickFrom.trig, tickFrom.fwdPrev, tickExpect.x - tickFrom.x, tickExpect.z - tickFrom.z,
                        tickExpect.sprint, tickExpect.trig, tickState.x - tickFrom.x, tickState.z - tickFrom.z, tickState.sprint,
                        tickState.trig, tickState.canSprint));
            }
            // where the plan said, only the sprint state not: a late copy; echoInTickAlign settles it when the tick runs
            tickState.sprint = tickExpect.sprint;
            tickState.mod = tickExpect.mod;
        }
        float yaw = player.getYRot();
        if (tickPrePending > 0) {
            // the approach tick(s): his keys, our yaw; the plan from the entering tick on was found by the approach search
            boolean first = !tickPlanned;
            float y = Ap3TickAlign.turnTo(yaw, first ? tickPreYaw1 : tickPreYaw2);
            if (first) {
                tickPlanned = true;
                LOGGER.info("[AP3] Fast Align #{}: tick-exact plan, approach tick steered {} deg{}, on its point {} tick(s) after entering{}",
                        number(node), String.format(Locale.US, "%+.2f", y - yaw), tickPrePending == 2
                                ? String.format(Locale.US, " and the next %+.2f (enters a tick later)", Mth.wrapDegrees(tickPreYaw2 - tickPreYaw1))
                                : "", tickPlan.counted(), refusedNote());
            }
            tickPrePending--;
            tickAt = 0;
            return tickPlay(player, yaw, y, pre.fw, pre.st, pre.shift, pre.sprintKey, "approach tick");
        }
        double tol = Math.min(Ap3TickAlign.TOL, alignTolerance);
        if (tickAt >= tickPlan.n || !Ap3TickAlign.holds(tickState, tickPlan, tickAt, yaw, node.x, node.z, tol)) {
            if (!tickSolve(yaw, node, tol, 0)) {
                // Out of time (or no stop in 3): the regular Fast Align plays this tick, the search tries again next tick.
                tickPlan.n = 0;
                tickExpectValid = false;
                return ++tickMisses > 6 ? tickLost(node, "no stop within 3 ticks found on 6 ticks") : false;
            }
        }
        int c = tickPlan.c[tickAt];
        int fw = Ap3TickAlign.fw(c), st = Ap3TickAlign.st(c);
        float y = Ap3TickAlign.turnTo(yaw, Ap3TickAlign.yawFor(tickPlan.phi[tickAt], fw, st, tickState.shiftPrev));
        tickAt++;
        return tickPlay(player, yaw, y, fw, st, Ap3TickAlign.shift(c), Ap3TickAlign.sprintKey(c), "tick-exact align");
    }

    /** Searches a plan from tickState into tickPlan; the log counts from the entering tick, the plan starting {@code lag} ticks on. */
    private static boolean tickSolve(float yaw, Ap3Node node, double tol, int lag) {
        Ap3TickAlign.Box box = tickBoxFor(node);
        Ap3TickAlign.phiOff = (tickMisses & 1) * 0.5;
        Ap3TickAlign.refusedOneTick = false;
        if (!Ap3TickAlign.solve(tickState, yaw, node.x, node.z, !box.in(tickState.x, tickState.z) ? box : null, tol,
                System.nanoTime() + TICK_BUDGET_NS, tickPlan)) {
            return false;
        }
        tickAt = 0;
        tickPlanned = true;
        LOGGER.info("[AP3] Fast Align #{}: tick-exact plan, on its point {} tick(s) after entering{}", number(node),
                tickCounter + lag + tickPlan.n - tickEntryEnd, refusedNote());
        return true;
    }

    /** Testkit 1110-align12 reads it: a 1-tick stop it refused lets the align take 2 (Ap3TickAlign.holds). */
    private static String refusedNote() {
        return Ap3TickAlign.refusedOneTick ? "; a 1-tick stop was refused (its last move too small to send)" : "";
    }

    /**
     * Every tick of the found approach steer has a floor under him within half a block (the search assumes one), and the
     * ledge guard would let its first press go: r34f's EE3 align #76 steered +31 degrees at 0.72 a tick, the guard refused
     * that press on the approach tick, and its brake walked him off the corner into the lava.
     */
    private static boolean preOnFloor(LocalPlayer p) {
        if (!ledgeSafe(p, pre.fw, pre.st, pre.shift, Ap3TickAlign.turnTo(p.getYRot(), pre.best), p.getY())) {
            return false;
        }
        double[] xz = Ap3TickAlign.prePath(pre);
        for (int i = 0; i + 1 < xz.length && !Double.isNaN(xz[i]); i += 2) {
            if (!supportedAt(p, xz[i], p.getY(), xz[i + 1])) {
                return false;
            }
        }
        return true;
    }

    /** Plays one tick: the yaw y (from yaw) and the keys, and the replica's expectation for the next check. */
    private static boolean tickPlay(LocalPlayer player, float yaw, float y, int fw, int st, boolean shift, boolean sprintKey,
            String phase) {
        if (Float.isNaN(viewYaw) && freezeViewWanted()) {
            viewYaw = yaw;
        }
        if (y != yaw) {
            player.setYRot(y);
            RouteRotation.rebase(); // our turn is not the player's mouse
        }
        tickExpect.set(tickState);
        tickFrom.set(tickState);
        Ap3TickAlign.step(tickExpect, fw, st, shift, sprintKey, y);
        tickExpectValid = true;
        tickPlayedAt = tickCounter;
        playedFw = fw;
        playedSt = st;
        playedSh = shift;
        playedSk = sprintKey;
        playedYaw = y;
        alignPhase = phase;
        writeDiscrete(player, fw, st, shift, sprintKey, y, null, tickState.shiftPrev);
        return true;
    }

    // ---- steering the approach tick (killer560 2026-11-10: "For the steering only have it do that if ap3 is controlling
    // it. Otherwise only have it take control if no human interactions") ----------------------------------------------
    //
    // On the ticks before he reaches a Fast Align's box, the yaw search for the approach tick (the one before the entering
    // tick) runs a slice a tick on the state he will have at the END of the tick before it, predicted on the keys and yaw
    // just played. On that decision tick the node fires with the approach tick steered when AP3 drove the tick just played,
    // or when he changed no key and did not move the look in it; else the align starts on the entering tick as before.

    private static final Ap3TickAlign.PreSearch pre = new Ap3TickAlign.PreSearch();
    private static final Ap3TickAlign.S preState = new Ap3TickAlign.S();
    private static Ap3Node preNode;
    /** The node that fired on its decision tick, for driveTick. */
    private static Ap3Node preFired;
    /** Approach ticks still to play before the plan (0, 1, or 2 when the search entered a tick later). */
    private static int tickPrePending;
    private static float tickPreYaw1, tickPreYaw2;
    private static boolean droveLastTick;
    private static Input lastKeys;
    private static float lastYaw, lastPitch;
    private static long preSliceTick = -1;
    /** Ticks of prediction ahead the search starts (one slice each), and the reach that asks for them. */
    private static final int PRE_LEAD = 6;
    private static final double PRE_REACH = 9.0; // 4+ slices at 600 sprint (1.7 blocks a tick)

    /** The search slice for this tick; true on the decision tick when the node fires with the approach tick steered. */
    private static boolean preSteerFires(LocalPlayer p, Ap3Node node) {
        if (tickPrePending > 0 || node.horizontalDistance(p.position()) > PRE_REACH
                || Math.abs(p.getY() - node.y) > Ap3Node.BOX_Y_TOLERANCE || !tickCapture(p, preState)) {
            return false;
        }
        Input k = p.input.keyPresses;
        int fw = (k.forward() ? 1 : 0) - (k.backward() ? 1 : 0), st = (k.left() ? 1 : 0) - (k.right() ? 1 : 0);
        float yaw = p.getYRot();
        Ap3TickAlign.Box box = tickBoxFor(node);
        // ticks until he enters (or steps across) the box on these keys and this yaw; the decision state is two before that
        int e = 0;
        boolean hit = false;
        tickState.set(preState);
        while (!hit && e < PRE_LEAD) {
            double ax = tickState.x, az = tickState.z;
            Ap3TickAlign.step(tickState, fw, st, k.shift(), k.sprint(), yaw);
            e++;
            hit = box.crossed(ax, az, tickState.x, tickState.z);
        }
        if (!hit || e < 2) {
            return false; // in on the next tick: entersNextTick's case, nothing to steer
        }
        for (int i = 0; i < e - 2; i++) {
            Ap3TickAlign.step(preState, fw, st, k.shift(), k.sprint(), yaw);
        }
        if (preNode != node || !pre.same(preState, yaw, fw, st, k.shift(), k.sprint(), node.x, node.z)) {
            preNode = node;
            pre.start(preState, yaw, fw, st, k.shift(), k.sprint(), node.x, node.z, box, Math.min(Ap3TickAlign.TOL, alignTolerance));
        }
        if (preSliceTick != tickCounter) { // one slice a tick, however many aligns are near
            preSliceTick = tickCounter;
            pre.run(System.nanoTime() + TICK_BUDGET_NS);
        }
        if (e > 2 || !pre.found) {
            return false;
        }
        // the decision tick: AP3 is driving, or he gave no input this tick
        if (!droveLastTick && !(k.equals(lastKeys) && yaw == lastYaw && p.getXRot() == lastPitch)) {
            return false;
        }
        preNode = null;
        if (!preOnFloor(p)) {
            LOGGER.info("[AP3] Fast Align #{}: approach steer not used - its path leaves the floor", number(node));
            return false;
        }
        preFired = node;
        return true;
    }

    private static boolean tickLost(Ap3Node node, String why) {
        if (!tickOff) {
            tickOff = true;
            LOGGER.info("[AP3] Fast Align #{}: tick-exact align handed to the regular Fast Align - {}", number(node), why);
        }
        return false;
    }

    private static boolean driveFast(LocalPlayer player, double ex, double ez) {
        Vec3 vel = player.getDeltaMovement();
        Ap3DiscretePlanner.Model m = modelFor(player, true);
        Ap3DiscretePlanner.State s = new Ap3DiscretePlanner.State();
        s.ex = ex;
        s.ez = ez;
        s.vx = vel.x;
        s.vz = vel.z;
        s.sprinting = sprintLikely(player);
        s.crouching = lastSneakSent;
        s.sentYaw = player.getYRot();
        Ap3FastAlign.Result r = Ap3FastAlign.solve(s, m, alignTolerance);
        if (r == null) {
            return false;
        }
        alignPhase = String.format(Locale.US, "fast align %d press(es), rest in %d, %.1e", r.presses, r.ticks, r.error);
        if (Float.isNaN(viewYaw) && freezeViewWanted()) {
            viewYaw = seenYaw(player);
        }
        Ap3DiscretePlanner.Action a = r.action;
        if (!a.none()) {
            float delta = Mth.wrapDegrees(r.yaw - player.getYRot());
            if (Math.abs(delta) > 1e-4f) {
                player.setYRot(player.getYRot() + delta);
                RouteRotation.rebase(); // our turn is not the player's mouse
            }
        }
        float frameYaw = player.getYRot();
        Ap3DiscretePlanner.State pred = s.copy();
        Ap3DiscretePlanner.step(pred, a, frameYaw, m);
        Vec3 pos = player.position();
        alignPredX = pos.x + (ex - pred.ex);
        alignPredZ = pos.z + (ez - pred.ez);
        alignPredValid = true;
        // Report the push against the velocity `step` actually used. It zeroes a horizontal axis under 0.003
        // before adding the push, and observePush measures against that same zeroed value - so subtracting the RAW
        // velocity here reported `push - v` while the measurement reported `push`. That is only wrong on ticks
        // where the speed is inside the zeroing band, which is precisely the endgame ticks of every align, and it
        // dragged pushScale by up to 8% on exactly the ticks that decide whether it lands on 0.001.
        double v0x = Ap3AlignMath.horizontalZeroed(s.vx, s.vz) ? 0.0 : s.vx;
        double v0z = Ap3AlignMath.horizontalZeroed(s.vx, s.vz) ? 0.0 : s.vz;
        expectPush(player, pred.vx / m.friction() - v0x, pred.vz / m.friction() - v0z, m,
                a.fw() > 0, a.fw() > 0 && (s.sprinting || m.sprintKeyHeld));
        writeDiscrete(player, a.fw(), a.st(), a.sneak(), false, frameYaw, m, s.crouching);
        return true;
    }

    /**
     * Dev builds only: how long this align took from box entry to aligned and where it settled on EACH axis - signed,
     * feet minus target, so "-0.0003" means it stopped on the negative side of the point (killer560: "off in x axis
     * and off in z axis") - plus the method, the worst one-tick prediction miss and the server corrections seen. For
     * an axis align the wall axis is marked: that axis is set by the wall and is the only one it aligns.
     */
    private static void reportAlignTimer(Ap3Node node, double offX, double offZ, Direction.Axis wallAxis) {
        reportAlignTimer(node, alignEntered.remove(node), offX, offZ, wallAxis, null);
    }

    /** {@code entered} = {tick, ms} of the first tick AP3 had control (see {@link #startAlignClock}); the report is
     *  made on the tick he is at rest on the point, so the count is control-to-rest (killer560, 2026-09-21: "from the
     *  first tick of movement control till it rests at the desired area"). */
    private static void reportAlignTimer(Ap3Node node, long[] entered, double offX, double offZ,
                                         Direction.Axis wallAxis, String note) {
        if (entered == null || !Ap3Config.getInstance().isAlignTimerDev()) {
            return;
        }
        long ticks = tickCounter - entered[0];
        double seconds = (System.currentTimeMillis() - entered[1]) / 1000.0;
        String xTag = wallAxis == Direction.Axis.X ? " (wall)" : "";
        String zTag = wallAxis == Direction.Axis.Z ? " (wall)" : "";
        String offs = String.format(Locale.US, "X off %+.4f%s, Z off %+.4f%s", offX, xTag, offZ, zTag);
        String model = String.format(Locale.US,
                "%s, entered %.3f blocks out at %.4f/tick, worst miss %.5f, server corrections %d%s",
                wallAxis != null ? "wall" : "planner", alignEntryDist, alignEntrySpeed, alignWorstMiss,
                alignCorrections, note == null ? "" : ", " + note);
        LOGGER.info("[AP3 dev] {} #{} took {} ({} ticks) - {} ({})", node.type.label(), number(node),
                String.format(Locale.US, "%.2fs", seconds), ticks, offs, model);
        ModChat.send("AP3 dev", ModChat.text(node.type.label() + " "), ModChat.value("#" + number(node)),
                ModChat.text(" took "), ModChat.value(String.format(Locale.US, "%.2fs", seconds)),
                ModChat.dim(String.format(Locale.US, " (%d ticks) - ", ticks)),
                ModChat.text("X off "), ModChat.value(String.format(Locale.US, "%+.4f", offX)), ModChat.dim(xTag + ", "),
                ModChat.text("Z off "), ModChat.value(String.format(Locale.US, "%+.4f", offZ)), ModChat.dim(zTag),
                ModChat.dim(" (" + model + ")"));
    }

    // ---- Path: the optimized route (see Ap3RouteRunner) -----------------------------------------------------------

    private static void tickPath(Minecraft client, LocalPlayer player, Ap3Node node) {
        if (step == Step.PREP) {
            step = Step.DO;
        }
        if (stepTicks > Ap3Config.getInstance().getRouteTimeoutTicks()) {
            Ap3RouteRunner.stop();
            failNode("route #" + number(node) + " ran out of time");
            return;
        }
        observePush(player); // the route learns the real push the same way an align does
        boolean running = Ap3RouteRunner.tick(client, player, node, s -> driveRouteStep(player, s));
        if (!running) {
            // The last node of a route ends it like a Stop node - killer560 (2026-09-22): "It should just stop
            // holding any movement key just like hitting a stop node." The plan already lands him on it rather
            // than crossing it mid-jump (Gate.mustLand); this lets go of everything the last step was holding
            // instead of leaving it pressed for whatever comes next to inherit.
            wantJump = false;
            releaseKeys();
            finishNode();
        }
    }

    /** One planned tick: the real yaw turns onto the plan's yaw, then its key combination goes in (plus the jump). */
    private static void driveRouteStep(LocalPlayer player, Ap3RoutePlanner.Step s) {
        // Freeze View, same as an align or a walk: the route turns the REAL yaw, his screen keeps the view he had.
        if (Float.isNaN(viewYaw) && freezeViewWanted()) {
            viewYaw = seenYaw(player);
        }
        float delta = Mth.wrapDegrees(s.yaw() - player.getYRot());
        if (Math.abs(delta) > 1e-4f) {
            player.setYRot(player.getYRot() + delta);
            RouteRotation.rebase();
        }
        if (s.jump()) {
            wantJump = true;
        }
        Ap3DiscretePlanner.Action a = s.keys();
        Ap3DiscretePlanner.Model m = modelFor(player, false);
        if (!a.none()) {
            double eff = Ap3DiscretePlanner.effectiveLength(a, lastSneakSent, m.sneakMul);
            boolean sprinting = s.sprint() && a.fw() > 0;
            double mag = m.tickSpeed(sprinting) * eff;
            double rad = Math.toRadians(player.getYRot());
            double norm = Math.sqrt(a.fw() * a.fw() + a.st() * a.st());
            double ux = a.st() / norm;
            double uz = a.fw() / norm;
            expectPush(player, mag * (ux * Math.cos(rad) - uz * Math.sin(rad)),
                    mag * (uz * Math.cos(rad) + ux * Math.sin(rad)), m, a.fw() > 0, sprinting);
        }
        // Sprint is whatever the plan asked for on this tick - a walking tick simply does not hold the key.
        writeDiscrete(player, a.fw(), a.st(), a.sneak(), s.sprint() && a.fw() > 0, player.getYRot(), m,
                lastSneakSent);
    }

    // ---- Term Aura: one click at the node, retried a couple of ticks later ----------------------------------------

    /** killer560 (2026-09-22): "click it to open it once. If it doesn't open then it should click again 2 packets
     *  later" - so the retry is two ticks apart, and the node gives up after a few rather than spamming interacts. */
    private static final int TERM_AURA_TRIES = 3;
    private static final int TERM_AURA_GAP = 2;
    /** Ticks after a click before its retry: the round trip ({@link #placedGraceTicks}, which adds 2) plus 4 for the
     *  server's own wait before the window opens (3 ticks in the S4 sim trace) - an earlier retry turned the body and
     *  armed a second click while the first window was still on its way (ap3termdouble-1115). */
    private static int termAuraRetryTicks() {
        return placedGraceTicks() + 4;
    }
    private static int termAuraTries;
    private static int termAuraGap;

    /** The terminal stand the armed Term Aura click is for (sent at the next START by {@link #tickStart}). */
    private static net.minecraft.world.entity.decoration.ArmorStand termAuraStand;
    /** {@link #tickCounter} when the body was turned for the armed click, or -1 when no turn was needed. */
    private static long termAuraTurnTick = -1L;
    /** Turn To Terminal off and the look misses: the armed click goes after a packet carrying the aim (util/PacketLook). */
    private static boolean termAuraOneLook;
    /** Ticks the one-packet look has been asked for without a grounded packet carrying it; gives up past {@link #TERM_AURA_LOOK_WAIT}. */
    private static int termAuraLookWaits;
    private static final int TERM_AURA_LOOK_WAIT = 40;
    /** The terminal screen a Term Aura node opened: AP3 carries on under it (see {@link #screenAllowed}). */
    private static net.minecraft.client.gui.screens.Screen termAuraScreen;
    /** {@link #termAuraScreen} was opened by Terminal Aura beside the walk, not by a node: the held walk goes on under it. */
    private static boolean termAuraByFeature;
    /** The click part of the running Term Aura node is over (opened, gave up, nothing in range): it only brakes now. */
    private static boolean termAuraClickDone;
    /** {@link #tickCounter} of the last Term Aura click (a new run waits out its window open before clicking). */
    private static long termAuraSentTick = -100L;

    /** The click part is over: from here the node is a STOP - it ends once the slide has died out (see tickStop). */
    private static void termAuraFinish(LocalPlayer player) {
        termAuraClickDone = true;
        tickStop(player);
    }

    /**
     * The click goes the way every other AP3 interaction does since 2026-10-06 ({@link #armAct}): chosen and aimed at END
     * of the tick, sent at the next START, the aim let go at the END after that. Until 2026-10-07 it was sent from here,
     * at END - after that tick's movement packet - and with the look ray it happened to have.
     * <p>
     * A terminal the look ray misses (one behind him) gets the BODY turned to it, never the camera - the same rule as
     * Terminal Aura's Turn To Terminal (TerminalAuraConfig, read here too, so switching the turn off switches it off for
     * the node as well): the interact names an entity, and GrimAC's Hitboxes check flags one the reported rotation does
     * not point at (testkit 414/415, and 416/418 for this node). The camera is held for the aim and the body is given
     * straight back to it once the following movement packet has reported the turned rotation (endAim). The Terminal
     * Aura setting itself is never read: the node works with it off (see TerminalAuraFeature.nearest). With Turn To
     * Terminal off the aim rides one movement packet (util/PacketLook) and the click is armed only once one has carried it.
     */
    private static void tickTermAura(Minecraft client, LocalPlayer player, Ap3Node node) {
        if (step == Step.PREP) {
            step = Step.DO;
            termAuraTries = 0;
            termAuraGap = (int) Math.max(0L, termAuraSentTick + termAuraRetryTicks() - tickCounter); // a second run inside the first click's wait
            termAuraClickDone = false;
            termAuraLookWaits = 0;
        }
        // It stops him like a STOP (killer560, 2026-11-01): the held walk ended when it began (keepsHold false), nothing
        // is pressed, and the node holds until the slide has died out - the click goes out meanwhile, unchanged.
        clearMovement();
        if (termAuraClickDone) {
            tickStop(player);
            return;
        }
        net.minecraft.client.gui.screens.Screen screen = McCompat.screen(client);
        if (screen != null && !com.killer560.hub.util.ModScreens.walkInventory.test(screen)) {
            // It opened - that was the whole job. A click still armed is dropped (it would only time out under the
            // screen), and the screen is one AP3 asked for, so the chain carries on under it.
            if (actNode == node) {
                actNode = null;
                actFired = false;
                termAuraStand = null;
                endAim(player);
            }
            termAuraScreen = screen;
            termAuraOpenedAt = selfCompletions;
            termAuraByFeature = false;
            termAuraFinish(player);
            return;
        }
        if (actNode == node) {
            if (termAuraOneLook && !actFired && termAuraStand != null && com.killer560.hub.util.AutoHooks.termAura != null) {
                packetLook(player, com.killer560.hub.util.AutoHooks.termAura, termAuraStand); // a refused START: the aim goes out again
            }
            return; // armed: goes out at the next START, let go at the END after it (finishAct)
        }
        if (termAuraGap > 0) {
            termAuraGap--;
            return;
        }
        if (termAuraTries >= TERM_AURA_TRIES) {
            LOGGER.info("[AP3] Term Aura #{}: no terminal opened after {} tries", number(node), termAuraTries);
            termAuraFinish(player);
            return;
        }
        com.killer560.hub.util.AutoHooks.TermAura ta = com.killer560.hub.util.AutoHooks.termAura;
        com.killer560.hub.util.AutoHooks.TermTarget t = ta == null ? null : ta.nearest(client, player);
        boolean turn = t != null && !t.lookHits() && ta.turnToTerminal();
        boolean oneLook = t != null && !t.lookHits() && !turn;
        if ((turn || oneLook) && strafeLock) {
            return; // the sent yaw is still gliding back after a Sent-Yaw align: the turn would not be what goes out
        }
        if (oneLook) {
            // Turn To Terminal off: no body turn. The aim rides one movement packet and the click goes at the START after
            // it, so the look the server heard last meets the stand (a missing one is GrimAC Hitboxes); grounded only.
            net.minecraft.world.phys.AABB box = t.stand().getBoundingBox();
            if (!com.killer560.hub.util.PacketLook.struck(player, (a, b) -> box.contains(a) || box.clip(a, b).isPresent(), 6.0)
                    || !com.killer560.hub.util.PacketLook.standSafe()) {
                if (++termAuraLookWaits > TERM_AURA_LOOK_WAIT) {
                    LOGGER.info("[AP3] Term Aura #{}: no grounded packet carried the look in {} ticks", number(node), TERM_AURA_LOOK_WAIT);
                    termAuraFinish(player);
                    return;
                }
                packetLook(player, ta, t.stand());
                return;
            }
        }
        termAuraTries++;
        if (t == null) {
            if (termAuraTries == 1) {
                if (Ap3Config.getInstance().isChatFeedback()) {
                    chat(ModChat.text("Term Aura "), ModChat.value("#" + number(node)),
                            ModChat.dim(" - no terminal in range"));
                }
                termAuraFinish(player);
                return;
            }
            termAuraGap = TERM_AURA_GAP;
            return;
        }
        termAuraTurnTick = -1L;
        if (turn) {
            float[] aim = ta.aimAt(player, t.stand());
            beginAim(player, true);
            aimBody(player, node, aim[0], aim[1]);
            termAuraTurnTick = tickCounter;
        }
        termAuraStand = t.stand();
        termAuraOneLook = oneLook;
        if (oneLook) {
            packetLook(player, ta, t.stand()); // a START the gate refuses still has the aim in the packet before the next
        }
        actNode = node;
        actSlot = -1;
        actFired = false;
        actWaitTicks = 0;
        // The retry waits for the open to come back (termAuraRetryTicks, never the old 2): a retry armed while the first
        // open is still on its way replaced the terminal window and stopped AP3 on "a screen opened" (ap3termdouble-1115).
        termAuraGap = termAuraRetryTicks();
    }

    private static void packetLook(LocalPlayer player, com.killer560.hub.util.AutoHooks.TermAura ta,
                                   net.minecraft.world.entity.decoration.ArmorStand stand) {
        float[] aim = ta.aimAt(player, stand);
        com.killer560.hub.util.PacketLook.request(player, aim[0], aim[1]);
    }

    /** The armed Term Aura click, at START (from {@link #tickStart}, which has asked the ActionGate). */
    private static void fireTermAura(Minecraft client, LocalPlayer player) {
        actSentTick = termAuraSentTick = tickCounter;
        net.minecraft.world.entity.decoration.ArmorStand stand = termAuraStand;
        termAuraStand = null;
        com.killer560.hub.util.AutoHooks.TermAura ta = com.killer560.hub.util.AutoHooks.termAura;
        if (stand != null && !(ta != null && ta.clickNow(client, player, stand))) {
            LOGGER.info("[AP3] Term Aura: click not sent - stand alive={} removed={}, {} blocks from the eye",
                    stand.isAlive(), stand.isRemoved(), String.format(java.util.Locale.ROOT, "%.2f",
                            Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(),
                                    stand.getBoundingBox()))));
        }
    }

    /** Restarts a node's dev clock on the first tick AP3 controls the movement (it was started on box entry). */
    private static void startAlignClock(Ap3Node node) {
        if (alignEntered.containsKey(node)) {
            alignEntered.put(node, new long[]{tickCounter, System.currentTimeMillis()});
        }
    }

    // ---- the movement model's bookkeeping (per align) ----
    private static boolean alignPredValid;
    private static double alignPredX, alignPredZ;
    private static double alignWorstMiss;
    /**
     * How far out and how fast he was on the tick AP3 took control. Logged because the tick count is decided
     * here rather than by the planner: measured 2026-09-28, at his real speed the planner already returns the
     * fewest ticks that are physically possible, so an align that takes four instead of two is one that began
     * further out or faster, and nothing in the solver can win that back. Without these two numbers the log
     * says an align was slow but not why, and the only remaining lever - what the approach hands over - cannot
     * be aimed.
     */
    private static double alignEntryDist;
    private static double alignEntrySpeed;
    /** What the planner decided last tick, for the trace. */
    private static String alignPhase = "";

    /** Keys + Sneak gave up improving: finish at rest with the achieved error (see driveDiscrete). */
    private static boolean keysBestEffort;

    /**
     * NOTE, 2026-09-22: a review pointed out that pushScale, sprintRestarts and sprintEvidence survive this reset,
     * so an align inherits whatever the previous node taught the model - including route ticks, where every
     * forward press is priced as a sprint even when it is a sneaking one. That is very likely a real source of
     * first-press error. It is NOT fixed here on purpose: clearing the learned scale changes what every align
     * starts from, four previous changes to this model each looked better on paper and aligned worse in game, and
     * there is no way to tell which way this one goes without running it. Try it WITH him watching the tick
     * counts, not on the strength of the argument.
     */
    private static void alignModelReset() {
        alignPredValid = false;
        alignWorstMiss = 0.0;
        alignCorrections = 0;
        alignPhase = "";
        keysBestEffort = false;
    }

    /** Compares last tick's predicted position with where the player really is now (debug log in dev builds; the
     *  worst miss goes on the dev line). A miss is a fact the model did not know: a collision, a push, a correction. */
    private static void alignObserve(LocalPlayer player) {
        if (!alignPredValid) {
            return;
        }
        alignPredValid = false;
        Vec3 pos = player.position();
        double missX = pos.x - alignPredX;
        double missZ = pos.z - alignPredZ;
        alignWorstMiss = Math.max(alignWorstMiss, Math.max(Math.abs(missX), Math.abs(missZ)));
        if (com.killer560.hub.BuildVariant.DEV_TOOLS && LOGGER.isDebugEnabled()) {
            LOGGER.debug("[AP3 dev] align model: predicted ({}, {}) actual ({}, {}) miss ({}, {})",
                    String.format(Locale.US, "%.5f", alignPredX), String.format(Locale.US, "%.5f", alignPredZ),
                    String.format(Locale.US, "%.5f", pos.x), String.format(Locale.US, "%.5f", pos.z),
                    String.format(Locale.US, "%.6f", missX), String.format(Locale.US, "%.6f", missZ));
        }
    }

    // ---- server corrections (mixin/Ap3PositionPacketMixin): chat line + alarm, never a stop ----
    /** Server position packets seen during the current align and the 10 ticks after it. */
    private static int alignCorrections;

    /**
     * From {@code mixin/Ap3PositionPacketMixin}, BEFORE vanilla applies the packet: the server is moving us by this
     * delta from where the client is. While AP3 is moving him that is Hypixel rejecting the movement (killer560:
     * "spit me out right back the way I entered it", 14 of them in one align on fda6ad4). Mod-wide rule (killer560,
     * 2026-10-06: "Nothing in this mod should stop from server corrections ever - just have it send a chat message
     * and make noises"): a chat line and the correction alarm ({@link ServerCorrections#report}), and AP3 carries on
     * from where the server put him - the align planners and the route runner plan from the live position every tick,
     * and a node box he is put back into fires again as any entered box does. Until then a correction stopped AP3,
     * blocked the node for a second, and two in 10 s switched AP3 off ("Stop On Server Corrections", removed).
     * Nothing is changed about the packet; vanilla applies it as always, so the corrected position is honored.
     *
     * <p>Ordinary teleports during normal play - every warp, every leap - print nothing: only a packet while AP3 is
     * moving him counts.
     */
    public static void onServerPositionPacket(double dx, double dy, double dz) {
        if (activeNode != null && activeNode.type == Ap3Node.Type.LEAP && step == Step.CONFIRM
                && LeapManager.lastLeapMs() >= leapStartMs) {
            // The clicked leap's own teleport: as quiet as any other warp or leap.
            LOGGER.info("[AP3] leap #{}: the leap's own teleport ({} blocks), not a correction", number(activeNode),
                    String.format(Locale.US, "%.2f", Math.sqrt(dx * dx + dy * dy + dz * dz)));
            return;
        }
        boolean moving = activeNode != null || holdDir != null || driving;
        boolean inAlign = activeNode != null && activeNode.type.isAlign();
        if (inAlign || traceActive) {
            alignCorrections++;
        }
        if (moving || traceActive) {
            LOGGER.info("[AP3] Server correction #{}{}: delta ({}, {}, {}) blocks", alignCorrections,
                    moving ? " while AP3 was moving you" : " (align tail)",
                    String.format(Locale.US, "%.4f", dx), String.format(Locale.US, "%.4f", dy),
                    String.format(Locale.US, "%.4f", dz));
        }
        if (!moving) {
            return;
        }
        if (ServerCorrections.lastMoveOwn()) {
            LOGGER.info("[AP3] position packet landing along your last item use's look: its own teleport, no correction alarm");
            return;
        }
        String doing = activeNode != null ? "during " + activeNode.type.name().toLowerCase(Locale.ROOT).replace('_', ' ')
                : driving ? "on the route" : "while walking";
        ServerCorrections.report("AP3", doing + " - carrying on", Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    // ---- the per-tick trace, dev builds ----
    /** True from the tick an align box is entered until 10 ticks after the align ended (dev builds, timer on). */
    private static boolean traceActive;
    /** Ticks of trace still to log after the align ended; -1 while it is still going. */
    private static int traceCountdown = -1;
    private static int traceTick;

    /** Entry edge of an align box: start the trace (dev builds with the align timer on). */
    private static void traceStart() {
        if (!com.killer560.hub.BuildVariant.DEV_TOOLS || !Ap3Config.getInstance().isAlignTimerDev()) {
            return;
        }
        if (!traceActive) {
            traceTick = 0;
            alignCorrections = 0;
        }
        traceActive = true;
        traceCountdown = -1;
    }

    /** The align ended (done, failed, stopped): keep logging for 10 more ticks so the tail is on record. */
    private static void traceEnd() {
        if (traceActive && traceCountdown < 0) {
            traceCountdown = 10;
        }
    }

    /**
     * One INFO line per tick, dev builds only, from the moment an align box is entered until 10 ticks after the align
     * ended: what was measured, what keys and yaw go out for the next tick, what the planner decided, what the model
     * predicts, and whether the override / lock were on - so the next test log shows exactly where anything comes from.
     */
    private static void traceAlignTick(Minecraft client, LocalPlayer player) {
        if (!traceActive) {
            return;
        }
        traceTick++;
        try {
            Vec3 pos = player.position();
            Vec3 vel = player.getDeltaMovement();
            String input = driving
                    ? String.format(Locale.US, "keys[%s%s%s%s%s%s] move(%.3f,%.3f)",
                            wantForward ? "W" : "", wantBackward ? "S" : "", wantLeft ? "A" : "", wantRight ? "D" : "",
                            wantSneak ? " sneak" : "", wantSprint ? " sprint" : "", moveX, moveY)
                    : "none" + (wantSneak ? " (sneak)" : "");
            String predicted = alignPredValid ? String.format(Locale.US, "(%.5f, %.5f)", alignPredX, alignPredZ) : "-";
            float sent = strafeServerYaw();
            String phase = activeNode != null && activeNode.type.isAlign()
                    ? "ALIGN #" + number(activeNode) + " " + step + (alignPhase.isEmpty() ? "" : " " + alignPhase)
                    : traceCountdown >= 0 ? "after +" + (10 - traceCountdown) : "queued";
            LOGGER.info("[AP3 dev] trace t{} {} [{}] | pos ({}, {}, {}) vel ({}, {}) | input {} | vanilla sprint={} crouch={} onGround={} | predicted next {} | override={} lock={} sentYaw={} camYaw={} | corrections {}",
                    traceTick, phase, Ap3Config.getInstance().getAlignMethod().label,
                    String.format(Locale.US, "%.5f", pos.x), String.format(Locale.US, "%.3f", pos.y), String.format(Locale.US, "%.5f", pos.z),
                    String.format(Locale.US, "%.5f", vel.x), String.format(Locale.US, "%.5f", vel.z),
                    input, player.isSprinting(), player.isCrouching(), player.onGround(), predicted,
                    isInputOverridden(), strafeLock,
                    Float.isNaN(sent) ? "camera" : String.format(Locale.US, "%.2f", sent),
                    String.format(Locale.US, "%.2f", player.getYRot()), alignCorrections);
        } catch (RuntimeException e) {
            LOGGER.warn("[AP3 dev] trace line failed", e);
        }
        if (traceCountdown > 0) {
            traceCountdown--;
        } else if (traceCountdown == 0) {
            traceActive = false;
            traceCountdown = -1;
        }
    }

    /** The game's own trig table, so the planner's directions are the ones {@code getInputVector} produces. */
    private static final Ap3DiscretePlanner.Trig MTH = new Ap3DiscretePlanner.Trig() {
        @Override
        public float cos(float rad) {
            return Mth.cos(rad);
        }

        @Override
        public float sin(float rad) {
            return Mth.sin(rad);
        }
    };

    /** The friction of the block under the feet ({@code getBlockPosBelowThatAffectsMyMovement}), as the game reads it. */
    private static float blockFriction(LocalPlayer player) {
        try {
            BlockState below = player.level().getBlockState(player.getBlockPosBelowThatAffectsMyMovement());
            return below.getBlock().getFriction();
        } catch (Throwable t) {
            return 0.6f;
        }
    }

    private static double sneakSpeed(LocalPlayer player) {
        try {
            double v = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SNEAKING_SPEED);
            return v > 0.01 && v <= 1.0 ? v : 0.3;
        } catch (Throwable t) {
            return 0.3;
        }
    }

    /** Everything the planner needs to know about what the game will do with a key, read from the player now. */
    /** The movement model for the route planner: the same one an align uses, with the yaw free to be steered. */
    static Ap3DiscretePlanner.Model routeModel(LocalPlayer player) {
        Ap3DiscretePlanner.Model m = modelFor(player, true);
        m.sprintKeyHeld = true; // the route presses sprint itself on every forward tick (see driveRouteStep)
        return m;
    }

    /** {@link #routeModel} for a trap walk: the sprint modifier can stay on the speed a tick after the sprint itself ends. */
    static Ap3DiscretePlanner.Model trapModel(LocalPlayer player) {
        Ap3DiscretePlanner.Model m = routeModel(player);
        var speed = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        if (!player.isSprinting() && speed != null && speed.hasModifier(SPRINT_MODIFIER)) {
            m.baseSpeedAttr /= Ap3AlignMath.SPRINT_MULTIPLIER;
        }
        return m;
    }

    /**
     * The movement model a regular camera-method ALIGN plans its finish with ({@link #driveDiscrete}), at the configured
     * Align Tolerance, for a caller that holds sprint off itself (Ap3TrapWalk's stop on a trap walk's second node).
     */
    static Ap3DiscretePlanner.Model alignModel(LocalPlayer player) {
        Ap3DiscretePlanner.Model m = modelFor(player, true);
        m.tolerance = Ap3Config.getInstance().getAlignTolerance();
        m.sprintKeyHeld = false;
        return m;
    }

    /** {@link #ALIGN_YAW_STEP}: the most a camera-method align turns the yaw in one tick. */
    static final double ALIGN_YAW_STEP_FOR_WALK = ALIGN_YAW_STEP;

    /** {@link #SETTLE_TICKS}: ticks an align holds at rest on the point before it is done. */
    static final int ALIGN_SETTLE_TICKS = SETTLE_TICKS;

    private static Ap3DiscretePlanner.Model modelFor(LocalPlayer player, boolean yawSteerable) {
        Ap3DiscretePlanner.Model m = new Ap3DiscretePlanner.Model();
        double attr = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);

        // pushScale: what the last ticks actually did, divided by what the model said they would (see observePush).
        // It absorbs anything the model cannot see - his own sprint key re-arming sprint mid-align, a speed change,
        // a different floor - so the plan is built on the push the game IS giving rather than the one it should.
        m.baseSpeedAttr = (player.isSprinting() ? attr / Ap3AlignMath.SPRINT_MULTIPLIER : attr) * pushScale;
        m.blockFriction = blockFriction(player);
        m.onGround = player.onGround();
        m.sneakMul = sneakSpeed(player);
        m.maxUpStep = Ap3RouteCollide.stepOf(player.maxUpStep());
        m.tolerance = alignTolerance;
        m.trig = MTH;
        m.yawSteerable = yawSteerable;
        m.yawStepCap = ALIGN_YAW_STEP;
        // Learned from the pushes we measured, not read from the key - AP3 overwrites the key itself every tick.
        // Whether a forward press will be a SPRINTING one. Learned from evidence by default (sprintRestarts),
        // because AP3 writes the sprint key itself on the fallback path and reading it there only reports what we
        // just wrote. When the input mixin is doing the driving nothing overwrites the mapping, so the key is a
        // FACT and guessing at it is strictly worse - and a wrong guess is a 30% error in that tick's push, which
        // is what had a Fast Align oscillating for 59 ticks with the sprint state flapping every tick
        // (2026-09-22). The switch is here so it can be turned off in-session if it turns out worse in the hand.
        m.sprintKeyHeld = Ap3Config.getInstance().isAlignSprintFromKey() && !fallbackKeysHeld
                && Minecraft.getInstance().options != null
                ? Minecraft.getInstance().options.keySprint.isDown()
                : sprintRestarts;
        return m;
    }

    /**
     * Whether the next forward press will be a SPRINTING one. Vanilla starts sprinting from the sprint key, and his
     * own key is re-read from the keyboard every frame - so during a hand-entered align the game sprints even though
     * AP3 asked for no sprint (seen in his 2026-09-22 log: the plan predicted a non-sprint push and the game moved
     * 0.11 further). Planning with this instead of {@code isSprinting()} alone stops the align chasing its own tail.
     */
    private static boolean sprintLikely(LocalPlayer player) {
        Minecraft client = Minecraft.getInstance();
        return player.isSprinting() || (client.options != null && client.options.keySprint.isDown());
    }

    /** What the model's push has to be multiplied by to match what the game really did; 1 until something differs. */
    private static double pushScale = 1.0;
    private static final double PUSH_SCALE_MIN = 0.5;
    private static final double PUSH_SCALE_MAX = 2.0;
    /** Half a tick's evidence at a time: fast enough to catch a sprint flip, slow enough not to chase noise. */
    private static final double PUSH_SCALE_ALPHA = 0.5;
    private static boolean pushPending;
    private static double pushModelX, pushModelZ, pushBeforeX, pushBeforeZ, pushFriction;
    /** The movement speed the pending push was priced at. */
    private static double pushSpeed;
    private static boolean pushAssumedSprint, pushForward;
    /**
     * Whether a forward press RESTARTS a sprint here. It cannot be read from the sprint key: AP3 writes that key's
     * state itself every tick, so {@code keySprint.isDown()} only reports what we just wrote. It is learned instead -
     * a forward press the model costed as a walk that lands 1.3x harder means the sprint came back (his key held, or
     * the game's Toggle Sprint), and the next plan is built knowing that.
     */
    private static boolean sprintRestarts;
    /**
     * Evidence for that, not a single reading. One press that happens not to sprint used to flip the flag straight
     * back off, and the align after it mispredicted again - which is the random 7-tick align among the 3s. It takes
     * two readings the other way to change its mind now.
     */
    private static int sprintEvidence;
    private static final int SPRINT_EVIDENCE_MAX = 3;

    /** Records what the model expects this tick's press to add, so the next tick can measure what it really added. */
    private static void expectPush(LocalPlayer player, double px, double pz, Ap3DiscretePlanner.Model m) {
        expectPush(player, px, pz, m, false, false);
    }

    private static void expectPush(LocalPlayer player, double px, double pz, Ap3DiscretePlanner.Model m,
                                   boolean forward, boolean assumedSprint) {
        predictedSprint = assumedSprint;
        predictedSprintValid = true;
        Vec3 v = player.getDeltaMovement();
        pushForward = forward;
        pushAssumedSprint = assumedSprint;
        pushModelX = px;
        pushModelZ = pz;
        pushBeforeX = Ap3AlignMath.horizontalZeroed(v.x, v.z) ? 0.0 : v.x;
        pushBeforeZ = Ap3AlignMath.horizontalZeroed(v.x, v.z) ? 0.0 : v.z;
        pushFriction = m.friction();
        pushSpeed = Ap3RouteRunner.speedOf(player);
        pushPending = Math.hypot(px, pz) > 1e-6;
    }

    /**
     * One tick later: {@code v_now = (v_before + push) * friction}, so the push the game really applied is
     * {@code v_now / friction - v_before}. Its length against the model's is the scale the next plan uses.
     */
    /** What the last plan expected this tick's sprint to be, so the next tick can say whether it was right. */
    private static boolean predictedSprint;
    private static boolean predictedSprintValid;

    private static void observePush(LocalPlayer player) {
        if (predictedSprintValid) {
            predictedSprintValid = false;
            if (predictedSprint != player.isSprinting() && Ap3Config.getInstance().isAlignTimerDev()) {
                // A wrong sprint guess is a 30% error in the tick's push - far and away the biggest thing that can
                // go wrong in an align, and invisible without this. killer560's 59-tick align on 2026-09-22 had
                // the sprint column flapping true/false on nearly every tick.
                LOGGER.info("[AP3 dev] sprint predicted {} but the game says {}", predictedSprint,
                        player.isSprinting());
            }
        }
        if (!pushPending) {
            return;
        }
        pushPending = false;
        if (pushFriction < 1e-6 || !player.onGround()) {
            return;
        }
        if (player.horizontalCollision) {
            // A wall (or a stair riser) zeroes the collided axis, so v_now says nothing about how hard the press
            // pushed. Reading it anyway is what dragged the scale 0.909 -> 0.705 in one tick at the top of
            // killer560's staircase on 2026-09-22 (model 0.59104, "actual" 0.00006) and then mis-drove everything
            // after it. There is no measurement on a tick the world ate - so do not take one.
            return;
        }
        if (Math.abs(Ap3RouteRunner.speedOf(player) - pushSpeed) > pushSpeed * 1.0E-6) {
            // His speed changed under the press, and the model reads the new one itself: learned here too it counts twice.
            return;
        }
        Vec3 v = player.getDeltaMovement();
        double actualX = v.x / pushFriction - pushBeforeX;
        double actualZ = v.z / pushFriction - pushBeforeZ;
        double actual = Math.hypot(actualX, actualZ);
        double model = Math.hypot(pushModelX, pushModelZ);
        if (model < 1e-6 || actual < 1e-6) {
            return;
        }
        double raw = actual / model;
        if (pushForward && (raw > 1.15 || raw < 0.85)) {
            // A walk-priced press that lands a sprint-sized push says forward restarts the sprint here, and the other
            // way round says it does not. Two readings the same way to change the answer.
            int before = sprintEvidence;
            if (!pushAssumedSprint && raw > 1.15) {
                sprintEvidence = Math.min(SPRINT_EVIDENCE_MAX, sprintEvidence + 1);
            } else if (pushAssumedSprint && raw < 0.85) {
                sprintEvidence = Math.max(-SPRINT_EVIDENCE_MAX, sprintEvidence - 1);
            }
            boolean now = sprintEvidence > 0;
            if (now != sprintRestarts) {
                sprintRestarts = now;
                LOGGER.info("[AP3 dev] forward {} restart the sprint (model {}, actual {}, evidence {} -> {})",
                        now ? "does" : "does not", String.format(Locale.US, "%.5f", model),
                        String.format(Locale.US, "%.5f", actual), before, sprintEvidence);
            }
        }
        double ratio = Math.max(PUSH_SCALE_MIN, Math.min(PUSH_SCALE_MAX, raw));
        double next = pushScale * (1 - PUSH_SCALE_ALPHA) + ratio * PUSH_SCALE_ALPHA;
        double scaled = Math.max(PUSH_SCALE_MIN, Math.min(PUSH_SCALE_MAX, next));
        if (Math.abs(scaled - pushScale) > 0.01 && Ap3Config.getInstance().isAlignTimerDev()) {
            LOGGER.info("[AP3 dev] push scale {} -> {} (model {}, actual {})",
                    String.format(Locale.US, "%.3f", pushScale), String.format(Locale.US, "%.3f", scaled),
                    String.format(Locale.US, "%.5f", model), String.format(Locale.US, "%.5f", actual));
        }
        pushScale = scaled;
    }

    /** The tolerance of the align being performed; set at the top of every align tick, read by {@link #modelFor}. */
    private static double alignTolerance = Ap3Config.DEFAULT_ALIGN_TOLERANCE;

    //
    // killer560 (2026-09-21): "for that camera change one, do the same freecam style we used for walk nodes so client
    // side I stay looking the same way." The walk lock's way - sending the server a yaw that is not the player's -
    // is exactly what Hypixel corrected on the Sent-Yaw Planner, so this is the other way round: the REAL yaw still
    // makes every turn (physics, packets and F5 model all agree - what passed 8/8), and only the camera is drawn from
    // a separate running view yaw (mixin/Ap3ViewYawMixin) that his mouse steers instead (mixin/Ap3MouseYawMixin).
    // When the align ends the real yaw glides back under the view in bounded wrapped steps, then the freeze lets go
    // with nothing visible changing. Display only: never sent, never used for movement.

    /** The yaw the camera shows instead of the real yaw, or NaN when not frozen. */
    private static float viewYaw = Float.NaN;
    /** ...and the pitch, only while a Block node has turned the real pitch; NaN otherwise. */
    private static float viewPitch = Float.NaN;

    public static float frozenViewPitch() {
        return viewPitch;
    }

    /** A mouse pitch turn while a Block node holds the pitch: moves the view. False when not held. */
    public static boolean onMousePitch(float deltaDegrees) {
        if (Float.isNaN(viewPitch)) {
            return false;
        }
        viewPitch = Mth.clamp(viewPitch + deltaDegrees, -90f, 90f);
        return true;
    }
    private static boolean viewMixinApplied;

    public static void onViewMixinApplied() {
        viewMixinApplied = true;
    }

    public static float frozenViewYaw() {
        return viewYaw;
    }

    /** A mouse yaw turn (degrees): steers the frozen view instead of the real yaw. False when not frozen. */
    public static boolean onMouseYaw(float deltaDegrees) {
        if (Float.isNaN(viewYaw)) {
            return false;
        }
        viewYaw += deltaDegrees;
        return true;
    }

    private static boolean freezeViewWanted() {
        Ap3Config cfg = Ap3Config.getInstance();
        return viewMixinApplied && cfg.isAlignFreezeView() && cfg.getAlignMethod() == Ap3Config.AlignMethod.CAMERA;
    }

    /** Every client tick, last (from Ap3Feature, like tickStrafe): holds the freeze while a Camera Planner align runs,
     *  otherwise glides the real yaw back under the view and lets go. A driving node must be in the holding list or
     *  this glide turns the real yaw up to 30 degrees a tick UNDER it: a running route then walks off at an angle to
     *  its own plan (killer560, 2026-09-22: the route veered and stopped, drifting a block within four ticks). */
    static void tickView(Minecraft client) {
        LocalPlayer player = client.player;
        tickBlockWatch(client);
        if (Float.isNaN(viewYaw)) {
            return;
        }
        if (player == null || client.level == null || player.isPassenger()) {
            viewYaw = Float.NaN;
            return;
        }
        if (Activities.isRunning("autoroutes.rotation")) {
            // A LOOK turns the real camera to an absolute angle - show it; the view simply rejoins the real yaw.
            releaseView(player, 0f);
            return;
        }
        boolean holding = (freezeViewWanted() && (holdDir != null
                || (activeNode != null && step == Step.DO && activeNode.type.isAlign())
                || (activeNode != null && activeNode.type == Ap3Node.Type.PATH)
                || (activeNode != null && (activeNode.type == Ap3Node.Type.BLOCK || activeNode.type == Ap3Node.Type.BOOM))))
                // A LOOK's view during a walk, whatever the freeze setting; and any aim (a USE too - until 2026-10-06
                // a USE's aim was glided back under the view before its movement packet went out).
                || (lookView && holdDir != null) || aiming;
        // His dig borrowed the body this tick (HandDigAim gives it back at the next tick's start): gliding or letting go
        // now would show the borrowed look and then the given-back one, a jump on his screen (1110-align12-same-dig).
        if (!holding && !com.killer560.hub.util.HandDigAim.turnedThisTick()) {
            float delta = Mth.wrapDegrees(viewYaw - player.getYRot());
            if (Math.abs(delta) <= ALIGN_YAW_STEP) {
                releaseView(player, delta);
                return;
            }
            player.setYRot(player.getYRot() + Math.copySign((float) ALIGN_YAW_STEP, delta));
            RouteRotation.rebase();
        }
        // First-person hand sway chases the yaw it is drawn against: follow the view, not the real yaw, the same
        // half-a-tick chase LocalPlayer.aiStep does (yBobO already holds last tick's value).
        player.yBob = player.yBobO + (viewYaw - player.yBobO) * 0.5f;
    }

    /** A server teleport that sets his look (absolute yaw, or a relative turn) while nothing of AP3 holds the view any
     *  more: the glide of the body back under the old frozen view ends, so the camera shows the server's look and the body
     *  stays on it. Until ap3grp2-1110 a stopped LOOK's view kept turning the body 30 degrees a tick after a teleport, away
     *  from the look the server had just set (testkit 63-ap3-look-queued walked off its lane). */
    public static void onServerLook(boolean setsLook) {
        if (!setsLook || Float.isNaN(viewYaw) || activeNode != null || holdDir != null || aiming) {
            return;
        }
        viewYaw = Float.NaN;
        viewPitch = Float.NaN;
        lookView = false;
    }

    /** Adds {@code delta} to the real yaw (wrapped, so it lands on the view modulo 360) and ends the freeze. The hand
     *  sway is shifted by the same whole turns so it does not spin to catch up. */
    private static void releaseView(LocalPlayer player, float delta) {
        if (delta != 0f) {
            player.setYRot(player.getYRot() + delta);
            RouteRotation.rebase();
        }
        float shift = player.getYRot() - viewYaw;
        player.yBob += shift;
        player.yBobO += shift;
        // The frames until the next tick draw the yaw lerped from yRotO, which still holds the body's yaw from this tick's
        // start (a glide step behind): start them at the view he saw, or his crosshair swings back up to 30 degrees and
        // slides forward again on the tick the view is let go (ssnap-1112, his S1 and SS aligns).
        player.yRotO = player.getYRot() - Mth.wrapDegrees(shift);
        viewYaw = Float.NaN;
        if (lookView && !aiming && !Float.isNaN(viewPitch)) {
            player.setXRot(viewPitch); // a LOOK's pitch: the real pitch joins the view with the yaw
            player.xRotO = viewPitch;
            viewPitch = Float.NaN;
        }
        lookView = false;
    }

    /** The yaw on his screen when AP3's view freeze starts: an aura's held camera (util/ViewFreeze) if one is up, since
     *  its body is turned to the aura's target (viewback-1201: AP3's camera jumped to the aim and kept it), else the body. */
    private static float seenYaw(LocalPlayer player) {
        float v = com.killer560.hub.util.ViewFreeze.viewYaw();
        return Float.isNaN(v) ? player.getYRot() : v;
    }

    /** Takes the sent yaw over for a Sent-Yaw align (seeded from the live yaw when it is not already ours). */
    private static void engageYawLock(LocalPlayer player) {
        if (!mixinApplied || !rotationMixinApplied) {
            return; // no coherent frame to steer: the align runs keys-only at the camera yaw
        }
        if (!strafeLock) {
            serverYaw = player.getYRot();
            serverYawO = serverYaw;
            strafeSmoothing = 0.5f + (float) (Math.random() * 0.2);
        }
        strafeLock = true;
        strafeReturning = false;
        strafeHold = null;
        lookHeld = false;
    }

    /**
     * One tick of the discrete align: asks {@link Ap3DiscretePlanner} for this tick's keys (and, on the planner
     * methods, the yaw they are to be sent at) from the measured state, applies the yaw as a bounded delta on the
     * running value - the sent yaw (Sent-Yaw Planner) or his real camera yaw (Camera Planner) - and installs exactly
     * those keys. The record the server sees is the keys; the moveVector the client uses is the same keys, turned
     * from the sent frame into the camera frame only when the two differ (Sent-Yaw Planner); on the other two
     * methods the frame IS the camera and the raw key vector goes in.
     */
    private static void driveDiscrete(LocalPlayer player, double ex, double ez, Ap3Config.AlignMethod method) {
        Vec3 vel = player.getDeltaMovement();
        boolean sentYawMethod = method == Ap3Config.AlignMethod.SENT_YAW && strafeLock && mixinApplied && rotationMixinApplied;
        boolean cameraMethod = method == Ap3Config.AlignMethod.CAMERA;
        Ap3DiscretePlanner.Model m = modelFor(player, sentYawMethod || cameraMethod);
        Ap3DiscretePlanner.State s = new Ap3DiscretePlanner.State();
        s.ex = ex;
        s.ez = ez;
        s.vx = vel.x;
        s.vz = vel.z;
        s.sprinting = sprintLikely(player);
        s.crouching = lastSneakSent; // the multiplier the next travel uses = the shift of the record installed this tick
        s.sentYaw = sentYawMethod ? serverYaw : player.getYRot();

        Ap3DiscretePlanner.Plan plan = Ap3DiscretePlanner.plan(s, m);
        alignPhase = plan.phase + (plan.reaches ? " ok" : " best") + String.format(Locale.US, " %.1e in %d", plan.restError, plan.ticks);
        double errNow = Math.max(Math.abs(ex), Math.abs(ez));
        if (method == Ap3Config.AlignMethod.KEYS_SNEAK && !plan.reaches && Ap3AlignMath.horizontalZeroed(vel.x, vel.z)
                && plan.restError >= errNow - 1e-9) {
            // Keys + Sneak, at rest, and no key sequence the search can find lands closer: that is a keyboard's honest
            // best here. The node ends as done with the achieved error on the dev line and in chat - not a failure,
            // the chain goes on - rather than tapping around until the timeout.
            keysBestEffort = true;
            clearMovement();
            return;
        }
        float frameYaw = s.sentYaw;
        if (sentYawMethod) {
            // A bounded delta on the running sent yaw (the planner never asks for more than the cap).
            float delta = Mth.clamp(Mth.wrapDegrees(plan.yaw - serverYaw), -STRAFE_MAX_STEP, STRAFE_MAX_STEP);
            serverYawO = serverYaw;
            serverYaw += delta;
            frameYaw = serverYaw;
        } else if (cameraMethod) {
            // His real camera turns by a bounded delta on the live running yaw - the same primitive a LOOK uses
            // (RouteRotation), never an assignment - so the yaw the server receives is the real yaw, and it is the
            // frame the keys go out in. With Freeze View on his SCREEN keeps the view he had (see tickView).
            if (Float.isNaN(viewYaw) && freezeViewWanted()) {
                viewYaw = seenYaw(player);
            }
            float delta = Mth.clamp(Mth.wrapDegrees(plan.yaw - player.getYRot()), -(float) ALIGN_YAW_STEP, (float) ALIGN_YAW_STEP);
            if (Math.abs(delta) > 1e-4f) {
                player.setYRot(player.getYRot() + delta);
                RouteRotation.rebase(); // our turn is not the player's mouse
            }
            frameYaw = player.getYRot();
        }
        Ap3DiscretePlanner.Action a = plan.action;
        // prediction for the trace / miss log: one exact step of the model at the yaw that will go out
        Ap3DiscretePlanner.State pred = s.copy();
        Ap3DiscretePlanner.step(pred, a, frameYaw, m);
        Vec3 pos = player.position();
        alignPredX = pos.x + (ex - pred.ex);
        alignPredZ = pos.z + (ez - pred.ez);
        alignPredValid = true;
        // Report the push against the velocity `step` actually used. It zeroes a horizontal axis under 0.003
        // before adding the push, and observePush measures against that same zeroed value - so subtracting the RAW
        // velocity here reported `push - v` while the measurement reported `push`. That is only wrong on ticks
        // where the speed is inside the zeroing band, which is precisely the endgame ticks of every align, and it
        // dragged pushScale by up to 8% on exactly the ticks that decide whether it lands on 0.001.
        double v0x = Ap3AlignMath.horizontalZeroed(s.vx, s.vz) ? 0.0 : s.vx;
        double v0z = Ap3AlignMath.horizontalZeroed(s.vx, s.vz) ? 0.0 : s.vz;
        expectPush(player, pred.vx / m.friction() - v0x, pred.vz / m.friction() - v0z, m,
                a.fw() > 0, a.fw() > 0 && (s.sprinting || m.sprintKeyHeld));
        writeDiscrete(player, a.fw(), a.st(), a.sneak(), false, frameYaw, m, s.crouching);
    }

    /** The nearest of the eight key directions at {@code yaw} to the world direction {@code (dx, dz)}: {fw, st}. */
    private static int[] nearestKey8(double dx, double dz, float yaw) {
        double dirYaw = Math.toDegrees(Math.atan2(-dx, dz));
        float rel = Mth.wrapDegrees((float) (dirYaw - yaw));
        int octant = Math.round(rel / 45f);
        switch (((octant % 8) + 8) % 8) {
            case 0: return new int[]{1, 0};      // W
            case 1: return new int[]{1, -1};     // W+D
            case 2: return new int[]{0, -1};     // D
            case 3: return new int[]{-1, -1};    // S+D
            case 4: return new int[]{-1, 0};     // S
            case 5: return new int[]{-1, 1};     // S+A
            case 6: return new int[]{0, 1};      // A
            default: return new int[]{1, 1};     // W+A
        }
    }

    /**
     * Installs one real key combination for the next tick. The record the server sees is exactly {@code (fw, st,
     * sneak, sprint)}. The client moveVector is the same keys: their world direction at {@code frameYaw} (what the
     * server is told), turned into the camera frame through the exact inverse of vanilla's pipeline, so the player
     * moves exactly as the server expects. When the frame IS the camera the raw key vector is installed as is.
     */
    private static void writeDiscrete(LocalPlayer player, int fw, int st, boolean sneak, boolean sprint, float frameYaw,
                                      Ap3DiscretePlanner.Model m, boolean crouchingNow) {
        if (fw == 0 && st == 0) {
            clearMovement();
            wantSneak = sneak;
            return;
        }
        double norm = Math.sqrt(fw * fw + st * st);
        float camYaw = player.getYRot();
        if (Math.abs(Mth.wrapDegrees(frameYaw - camYaw)) < 1e-4f) {
            moveX = (float) (st / norm);
            moveY = (float) (fw / norm);
        } else {
            Ap3DiscretePlanner.Action a = new Ap3DiscretePlanner.Action(fw, st, sneak);
            double eff = Ap3DiscretePlanner.effectiveLength(a, crouchingNow, m.sneakMul);
            double speed = m.tickSpeed(sprint || (player.isSprinting() && fw > 0));
            float fr = frameYaw * Ap3AlignMath.DEG_TO_RAD;
            double c = Mth.cos(fr), sn = Mth.sin(fr);
            double ux = st / norm, uz = fw / norm;
            double dvx = speed * eff * (ux * c - uz * sn);
            double dvz = speed * eff * (uz * c + ux * sn);
            float cr = camYaw * Ap3AlignMath.DEG_TO_RAD;
            float[] mv = Ap3AlignMath.moveVectorFor(dvx, dvz, speed, Mth.cos(cr), Mth.sin(cr), crouchingNow ? m.sneakMul : 1.0);
            moveX = mv[0];
            moveY = mv[1];
        }
        float fr = frameYaw * Ap3AlignMath.DEG_TO_RAD;
        double c = Mth.cos(fr), sn = Mth.sin(fr);
        driveX = (st / norm) * c - (fw / norm) * sn;
        driveZ = (fw / norm) * c + (st / norm) * sn;
        wantForward = fw > 0;
        wantBackward = fw < 0;
        wantLeft = st > 0;
        wantRight = st < 0;
        wantSneak = sneak;
        wantSprint = sprint;
        driving = true;
    }

    // ---- AXIS_ALIGN: walk into the wall; the collision pins the wall axis exactly ---------------------------------
    //
    // killer560 (2026-09-21): "the axis align logic should be different since it should align touching the wall, it
    // should be a lot more precise, a lot easier." An axis align needs ONLY the wall axis: one key held toward the
    // wall at the camera yaw (the nearest of the eight directions, sprinting on the way in when it is W) until the
    // collision stops him - the block face pins that coordinate exactly (.300 / .700) with no fine control at all -
    // then keep leaning for the settle ticks. The along-wall axis is left alone. Camera yaw only, discrete keys only.

    private static void tickAxisAlign(Minecraft client, LocalPlayer player, Ap3Node node) {
        Vec3 wall = node.wallVector();
        if (wall == null) {
            tickAlign(client, player, node); // a hand-written node with no wall recorded degrades to a plain ALIGN
            return;
        }
        Vec3 pos = player.position();
        double dist = node.horizontalDistance(pos);
        if (step == Step.PREP) {
            if (dist > ALIGN_REACH + node.length / 2.0 + node.width / 2.0) {
                failNode(String.format(Locale.US, "too far from axis align #%d (%.1f blocks)", number(node), dist));
                return;
            }
            step = Step.DO;
            alignModelReset();
            startAlignClock(node);
            axisKey = null;
        }
        Ap3Config cfg = Ap3Config.getInstance();
        boolean touching = touching(client.level, player, node.wallDir);
        alignPredValid = false; // the wall zeroes the axis; nothing to predict
        Direction.Axis axis = node.wallDir.getAxis();
        Vec3 vel = player.getDeltaMovement();
        double wallVel = axis == Direction.Axis.X ? vel.x : vel.z;
        boolean stopped = Ap3AlignMath.horizontalZeroed(vel.x, vel.z);
        // The along-wall axis is aligned too (killer560, 2026-09-21: "it isn't doing a very good job on whatever
        // coordinate is tangential to the wall. It never has it to .5 or anything near").
        Vec3 tan = new Vec3(-wall.z, 0.0, wall.x);
        double eT = (node.x - pos.x) * tan.x + (node.z - pos.z) * tan.z;
        double vT = vel.x * tan.x + vel.z * tan.z;
        double tol = cfg.getAlignTolerance();
        if (touching && Math.abs(wallVel) < 1e-9 && stopped && Math.abs(eT) <= tol) {
            // Pinned by the block face, stopped, and on the point along it. No keys: a lean at any angle but
            // square-on would push him along the wall, and nothing moves him off it.
            clearMovement();
            if (++settleTicks >= SETTLE_TICKS) {
                reportAlignTimer(node, pos.x - node.x, pos.z - node.z, axis);
                finishNode();
            }
            return;
        }
        settleTicks = 0;
        if (stepTicks > cfg.getAlignTimeoutTicks()) {
            failNode(String.format(Locale.US, "couldn't align on axis align #%d (%s, %.4f off along the wall)",
                    number(node), touching ? "on the wall" : "not on the wall", eT));
            return;
        }
        tickWallSlide(player, wall, tan, eT, vT, touching);
    }

    /** Most the lean key is tilted off square-on to the wall, degrees. */
    private static final double WALL_MAX_TILT = 75.0;
    /** The four straight keys: {fw, st, the yaw offset of the direction they push, relative to the facing}. */
    private static final int[][] LEAN_KEYS = {{1, 0, 0}, {0, 1, -90}, {0, -1, 90}, {-1, 0, 180}};

    /**
     * On the wall, the along-wall coordinate is steered with ONE straight key that always points into the wall,
     * tilted by an angle t off square-on: the wall stops the into-wall part (the collision zeroes that axis every
     * tick, so the wall coordinate stays pinned), and what is left is an along-wall push of exactly
     * {@code a * sin(t)} - a continuous control from a single real key, not a lattice of taps. Each tick solves, on
     * vanilla's exact 1-D step (friction and the 0.003 zeroing included), the push that makes the slide stop on the
     * point, turns the REAL yaw toward the tilt that gives it (bounded, a delta on the live yaw; Freeze View hides
     * it), and presses the key once the yaw is there. Re-solved from the measured state every tick.
     */
    /** The lean key of the axis align being performed, chosen once when it starts (re-choosing every tick flipped
     *  keys as the tilt passed 45 degrees and spun him in circles - 2026-09-21 log). */
    private static int[] axisKey;

    private static void tickWallSlide(LocalPlayer player, Vec3 wall, Vec3 tan, double eT, double vT, boolean touching) {
        if (Float.isNaN(viewYaw) && freezeViewWanted()) {
            viewYaw = seenYaw(player);
        }
        Ap3DiscretePlanner.Model m = modelFor(player, true);
        float yaw = player.getYRot();
        float wallYaw = (float) Math.toDegrees(Math.atan2(-wall.x, wall.z));
        if (axisKey == null) {
            float bestOff = Float.MAX_VALUE;
            for (int[] k : LEAN_KEYS) {
                float off = Math.abs(Mth.wrapDegrees(yaw + k[2] - wallYaw));
                if (off < bestOff) {
                    bestOff = off;
                    axisKey = k;
                }
            }
        }
        int[] key = axisKey;
        boolean sprintNow = player.isSprinting() && key[0] > 0;
        double eff = Ap3DiscretePlanner.effectiveLength(new Ap3DiscretePlanner.Action(key[0], key[1], false), lastSneakSent, m.sneakMul);
        double a = m.tickSpeed(sprintNow) * eff;
        double f = m.friction();
        // Off the wall the tilt is kept to 60 so at least half the push still carries him in.
        double maxTilt = touching ? WALL_MAX_TILT : 60.0;
        double uMax = a * Math.sin(Math.toRadians(maxTilt));
        double u = solveWallPush(eT, vT, f, uMax);
        // Which way a positive tilt pushes along tan: the direction the key faces at wallYaw + 10 degrees.
        float probe = (float) Math.toRadians(wallYaw + 10f);
        double sign = (-Mth.sin(probe) * tan.x + Mth.cos(probe) * tan.z) >= 0 ? 1.0 : -1.0;
        double tilt = a > 1e-9 ? sign * Math.toDegrees(Math.asin(Mth.clamp(u / a, -1.0, 1.0))) : 0.0;
        float want = (float) (wallYaw + tilt - key[2]);
        float delta = Mth.clamp(Mth.wrapDegrees(want - yaw), -(float) ALIGN_YAW_STEP, (float) ALIGN_YAW_STEP);
        if (Math.abs(delta) > 1e-4f) {
            player.setYRot(yaw + delta);
            RouteRotation.rebase();
        }
        float tiltNow = Mth.wrapDegrees(player.getYRot() + key[2] - wallYaw);
        boolean press;
        if (Math.abs(tiltNow) > 80f) {
            press = false; // the key no longer points into the wall
        } else if (!touching) {
            press = true; // still has to get to the wall
        } else {
            // Mid-turn on the wall: press only if the push at the CURRENT tilt ends nearer the point than coasting -
            // coasting through a turn is how he slid off the end of a short wall.
            double uNow = sign * a * Math.sin(Math.toRadians(tiltNow));
            press = Math.abs(wallRest(vT, uNow, f) - eT) < Math.abs(wallRest(vT, 0.0, f) - eT) - 1e-9;
        }
        alignPhase = String.format(Locale.US, "%s tilt %.3f (want %.3f)%s", touching ? "wall" : "in", tiltNow, tilt,
                press ? "" : " coast");
        if (!press) {
            clearMovement();
            return;
        }
        writeDiscrete(player, key[0], key[1], false, key[0] > 0 && !touching && Math.abs(tiltNow) < 10f,
                player.getYRot(), m, lastSneakSent);
    }

    /** The along-wall push this tick (|u| <= uMax) whose slide, with square-on leaning after it, stops on the point. */
    private static double solveWallPush(double e, double v, double f, double uMax) {
        if (wallRest(v, -uMax, f) >= e) {
            return -uMax;
        }
        if (wallRest(v, uMax, f) <= e) {
            return uMax;
        }
        double lo = -uMax, hi = uMax;
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) * 0.5;
            if (wallRest(v, mid, f) < e) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return (lo + hi) * 0.5;
    }

    /** Vanilla's 1-D slide along the wall: zeroing at tick start (the wall axis is already 0), push, move, friction. */
    private static double wallRest(double v, double u, double f) {
        double vv = Math.abs(v) < Ap3AlignMath.ZERO_VELOCITY ? 0.0 : v;
        vv += u;
        double x = vv;
        vv *= f;
        for (int i = 0; i < 400 && Math.abs(vv) >= Ap3AlignMath.ZERO_VELOCITY; i++) {
            x += vv;
            vv *= f;
        }
        return x;
    }

    /** Whether the player's box is pressed against a collidable block on that side (within {@value #WALL_TOUCH}). */
    static boolean touching(Level level, LocalPlayer player, Direction side) {
        if (level == null || side == null) {
            return false;
        }
        AABB probe = player.getBoundingBox().move(side.getStepX() * WALL_TOUCH, 0.0, side.getStepZ() * WALL_TOUCH);
        return !level.noCollision(player, probe);
    }

    /**
     * At placement: the world side of the wall the player is pressed against, or null when none. killer560: an axis
     * align "cannot be placed unless you are actually touching a wall". Front first, so a corner picks the wall you
     * are facing.
     */
    static Direction touchingWall(Level level, LocalPlayer player) {
        Direction front = Ap3Node.nearestHorizontal(player.getYRot());
        Direction[] order = {front, front.getOpposite(), front.getCounterClockWise(), front.getClockWise()};
        for (Direction d : order) {
            if (touching(level, player, d)) {
                return d;
            }
        }
        return null;
    }

    /**
     * killer560: "it should stop all movement when it goes to leap, so that tick it would look like drops all
     * movement, leaps, and then no movement on the other side unless it hits a node." In that order, here:
     * <ol>
     * <li>drop all movement - the held walk is ended for good (nothing resumes it on the far side), the analog
     *     input is cleared and, on the fallback path, the key mappings are let go NOW;</li>
     * <li>then leap - through the gate, then {@link #requestLeap};</li>
     * <li>on the far side nothing moves: {@link #onLeapHappened} (fed by the landing) clears anything queued, and
     *     only a node at the destination can start movement again.</li>
     * </ol>
     * If the leap fails or is canceled (no target, menu never opened, timeout) the movement stays released - the
     * hold was dropped before the request, and a failure ends in {@link #stop}, never in a resumed walk.
     */
    private static void tickLeap(Minecraft client, LocalPlayer player, Ap3Node node) {
        switch (step) {
            case PREP -> {
                // 1. drops all movement
                holdDir = null;
                clearMovement();
                releaseKeys();
                // A section lever click held back this tick goes out first, or the leap takes him out of its reach with the
                // lever unflipped. The gate is not asked meanwhile: the lever's aura would yield its next tick to this node.
                if (leapLeverWait < LEAP_LEVER_WAIT && com.killer560.hub.leveraura.LeverAuraFeature.leverHeld()) {
                    if (leapLeverWait++ == 0) {
                        LOGGER.info("[AP3] leap #{}: a section lever click is waiting, it goes first", number(node));
                    }
                    return;
                }
                // 2. leaps - one interaction, through the mod-wide gate like every other automated click
                if (!ActionGate.tryAct(ActionGate.Actor.ROUTE)) {
                    return; // standing still; ask again next tick
                }
                leapOrigin = player.position();
                leapStartMs = System.currentTimeMillis();
                if (!requestLeap(node)) {
                    return; // requestLeap stopped (or, in test mode, skipped) the node with the reason
                }
                step = Step.CONFIRM;
                stepTicks = 0;
                cameraGraceTicks = LEAP_TIMEOUT + 5; // the teleport's own camera change is not the player's mouse
            }
            case CONFIRM -> {
                // 3. no movement on the other side: holdDir stays null; a node at the destination has to fire.
                boolean clicked = LeapManager.lastLeapMs() >= leapStartMs;
                if (clicked && player.position().distanceTo(leapOrigin) > LEAP_ARRIVED) {
                    RouteRotation.rebase();
                    cameraGraceTicks = 3;
                    finishNode();
                } else if (clicked && stepTicks > LEAP_CLICKED_GRACE) {
                    // The menu was clicked but we never moved 4+ blocks: the target was standing next to us (a
                    // real, short teleport) - the leap happened as far as the game is concerned, so move on.
                    LOGGER.info("[AP3] Leap clicked but no teleport seen within {} ticks - continuing", LEAP_CLICKED_GRACE);
                    RouteRotation.rebase();
                    cameraGraceTicks = 3;
                    finishNode();
                } else if (!clicked && !Activities.isRunning("leap") && stepTicks > LEAP_FAIL_GRACE) {
                    leapFailed(node, "leap failed (see the Fast Leap message)");
                } else if (stepTicks > LEAP_TIMEOUT) {
                    leapFailed(node, "leap timed out");
                }
            }
            default -> finishNode();
        }
    }

    /** In test mode a leap that cannot happen (no party, nobody of that class) is skipped, not fatal. Either way
     *  the movement released before the request stays released. */
    private static void leapFailed(Ap3Node node, String why) {
        if (testMode) {
            if (Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.text("Skipped "), ModChat.value("#" + number(node) + " Leap"), ModChat.dim(" - test mode, " + why));
            }
            finishNode();
        } else {
            failNode(why);
        }
    }

    /**
     * Submits the leap. With no modifier: whoever Fast Leap's target for this area resolves to - the same
     * resolution as {@code FastLeapFeature.leapToConfigured} (Name / Class / Posmsg-then-name-then-class), which is
     * package-private, so it is mirrored here on the public {@code FastLeapConfig} / {@code PosmsgTargets} /
     * {@code LeapManager} API. Class targets resolve through {@code Teammates.firstAliveOfClass}, which reads
     * {@code ClassOverrides} - so a manual override wins here exactly as it does for Fast Leap.
     * @return false when the node was ended here (stopped, or skipped in test mode)
     */
    private static boolean requestLeap(Ap3Node node) {
        FastLeapConfig cfg = FastLeapConfig.getInstance();
        boolean block = cfg.isBlockInputs();
        boolean fast = cfg.isFastMode();
        boolean swap = false; // AP3 finishes the node on the click and its next node picks its own item; a Return To swap could land after it
        switch (node.leapMode) {
            case CLASS -> {
                if (node.leapClass == null) {
                    leapFailed(node, "leap #" + number(node) + " has no class");
                    return false;
                }
                LeapManager.leap(node.leapClass, block, fast, swap);
                return true;
            }
            case IGN -> {
                if (node.leapIgn == null || node.leapIgn.isBlank()) {
                    leapFailed(node, "leap #" + number(node) + " has no IGN");
                    return false;
                }
                LeapManager.leap(node.leapIgn, block, fast, swap);
                return true;
            }
            default -> {
                // Fast Leap's target for WHERE HE IS LEAPING FROM. This used to come off the chain's own area,
                // which worked while there was a chain per section; with one chain for the whole boss room
                // (2026-09-23) the chain no longer says where in the fight the node sits, so the live phase and
                // section do. Same answer as before for any node, and it now follows him through the fight
                // instead of being fixed when the node was filed.
                //
                // P2 has five targets (predev, green, yellow, purple, py) and S5 none, so neither has a single
                // default - those leaps need a class or IGN.
                Phase phase = com.killer560.hub.fastleap.Floor7Tracker.currentPhase();
                LeapTarget target = switch (phase) {
                    case P1 -> LeapTarget.P1;
                    case P3 -> switch (com.killer560.hub.fastleap.Floor7Tracker.currentSectionNumber()) {
                        case 1 -> LeapTarget.S1;
                        case 2 -> LeapTarget.S2;
                        case 3 -> LeapTarget.S3;
                        case 4 -> LeapTarget.S4;
                        default -> null;
                    };
                    case P4 -> LeapTarget.P4;
                    case P5 -> LeapTarget.RELIC;
                    default -> null;
                };
                if (target == null) {
                    leapFailed(node, "Fast Leap has no single target where you are"
                            + (phase == Phase.UNKNOWN ? "" : " (" + phase.name()
                                    + (phase == Phase.P3 ? " S" + com.killer560.hub.fastleap.Floor7Tracker.currentSectionNumber() : "") + ")")
                            + " - give leap #" + number(node) + " a class or IGN");
                    return false;
                }
                String name = cfg.getTargetName(target);
                DungeonClass clazz = cfg.getTargetClass(target);
                switch (cfg.getTargetMode(target)) {
                    case PER_LEAP -> {
                        if (!cfg.isTargetByClass(target)) {
                            if (name.isBlank()) {
                                leapFailed(node, "Fast Leap " + target.label + " has no name set");
                                return false;
                            }
                            LeapManager.leap(name, block, fast, swap);
                            return true;
                        }
                        if (clazz == null) {
                            leapFailed(node, "Fast Leap " + target.label + " has no class set");
                            return false;
                        }
                        LeapManager.leap(clazz, block, fast, swap);
                        return true;
                    }
                    default -> {
                        String sender = PosmsgTargets.sender(target);
                        if (sender != null && LeapManager.resolveName(sender) != null) {
                            LeapManager.leap(sender, block, fast, swap);
                            return true;
                        }
                        if (!name.isBlank()) {
                            LeapManager.leap(name, block, fast, swap);
                            return true;
                        }
                        if (clazz != null) {
                            LeapManager.leap(clazz, block, fast, swap);
                            return true;
                        }
                        leapFailed(node, "no one has announced " + target.label + " yet");
                        return false;
                    }
                }
            }
        }
    }

    // ---- LEAP_COUNTER: N teammates have leapt TO you ---------------------------------------------------------

    /**
     * Hypixel prints no chat line when someone leaps to you (nothing in {@code LeapManager} / {@code ChatObserver}
     * sees one), so this counts arrivals by what a Spirit Leap physically is - a teleport: a teammate whose
     * position jumps by {@value #TELEPORT_JUMP}+ blocks in one tick (or who appears from unloaded) and lands within
     * the configured radius of you. Someone walking up to you never jumps that far in a tick, so they don't count.
     */
    private static void tickLeapCounter(Minecraft client, LocalPlayer player, Ap3Node node) {
        if (step == Step.PREP) {
            if (testMode) {
                skipForTest(node);
                return;
            }
            lastPositions.clear();
            counted.clear();
            arrived = 0;
            for (AbstractClientPlayer p : client.level.players()) {
                lastPositions.put(p.getUUID(), p.position());
            }
            step = Step.CONFIRM;
            return;
        }
        for (String name : newLeapers(client, player, true)) {
            arrived++;
            LOGGER.info("[AP3] {} leapt to you ({}/{})", name, arrived, node.leapCount);
            if (Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.value(name), ModChat.text(" leapt to you "), ModChat.dim("(" + arrived + "/" + node.leapCount + ")"));
            }
        }
        if (arrived >= node.leapCount) {
            finishNode();
        }
    }

    /** Teammates that teleported next to {@code player} since the last call (each is added to {@code counted}). A player
     *  seen for the first time counts as having teleported only when {@code firstSightCounts}. */
    private static List<String> newLeapers(Minecraft client, LocalPlayer player, boolean firstSightCounts) {
        double radius = Ap3Config.getInstance().getLeapDetectRadius();
        Vec3 me = player.position();
        String self = Teammates.selfName();
        List<String> names = new ArrayList<>();
        for (AbstractClientPlayer p : client.level.players()) {
            UUID id = p.getUUID();
            Vec3 now = p.position();
            Vec3 prev = lastPositions.put(id, now);
            if (p == player || counted.contains(id) || (!com.killer560.hub.util.PlayerKind.isPersonId(id) && !leapCountAnyPlayer)) {
                continue;
            }
            String name = ChatObserver.strip(p.getGameProfile().name());
            if (name.equalsIgnoreCase(self) || (Teammates.isKnown() && Teammates.byName(name) == null)) {
                continue;
            }
            boolean teleported = prev == null ? firstSightCounts : prev.distanceTo(now) >= TELEPORT_JUMP;
            if (teleported && now.distanceTo(me) <= radius) {
                counted.add(id);
                names.add(name);
            }
        }
        return names;
    }

    // ---- TERMINAL: only a completion by YOU, never a GUI close --------------------------------------------

    private static void tickTerminal(LocalPlayer player, Ap3Node node) {
        if (step == Step.PREP) {
            if (testMode) {
                skipForTest(node);
                return;
            }
            terminalBaseline = termAuraOpenedAt >= 0 ? termAuraOpenedAt : selfCompletions;
            termAuraOpenedAt = -1;
            step = Step.CONFIRM;
            if (!terminalSolved(node)) {
                return;
            }
        }
        // killer560: "which will only go if it completed the terminal, not just if the terminal gets closed."
        // The counter only moves on Hypixel's own "<you> completed a terminal!" line (Ap3Feature.onChat).
        if (selfCompletions > terminalBaseline) {
            if (Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.good("Terminal done"), ModChat.dim(" - #" + number(node)));
            }
            finishNode();
            lastTerminalDone = node;
            // The charge begun under this terminal runs its node in this same END, on the spot it banked on: a live
            // tick in between can carry him out of the charge's box, and the bank was dropped.
            chargeDoneThisTick |= underTerminalCharge != null;
            walkOnAfterTerminal(player);
            return;
        }
        if (terminalSolved(node)) {
            LOGGER.info("[AP3] Terminal #{}: the terminal here is already solved, nothing to wait for", number(node));
            finishNode();
            lastTerminalDone = node;
            // The charge begun under this terminal runs its node in this same END, on the spot it banked on: a live
            // tick in between can carry him out of the charge's box, and the bank was dropped.
            chargeDoneThisTick |= underTerminalCharge != null;
            walkOnAfterTerminal(player);
            return;
        }
        chargeUnderTerminal(player, node);
    }

    /**
     * A Blink Charge waiting behind this terminal in a box he stands in banks WHILE he does the terminal (killer560,
     * 2026-12-03: "it should be charging Blink as it does the terminal in S4"); it used to start only once the terminal
     * was done and cost a second there. He stands still in the terminal, so the still ticks bank with no physics paused;
     * once done, the charge node finds its bank full and the route goes on in that same tick.
     */
    private static void chargeUnderTerminal(LocalPlayer player, Ap3Node terminal) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !com.killer560.hub.blink.BlinkConfig.getInstance().isEnabled()
                || (Activities.isRunning("blinkcharge") && BLINK_OWNER.equals(com.killer560.hub.blink.BlinkCharge.owner()))) {
            return;
        }
        for (Ap3Node n : queue) {
            if (n.type == Ap3Node.Type.BLINK_CHARGE && !n.blinkStop && !n.skippedForBlinkOff() && n.contains(player.position())) {
                String why = com.killer560.hub.blink.BlinkCharge.beginFor(BLINK_OWNER, blinkChargeTarget(n));
                if (why == null) {
                    underTerminalCharge = n;
                    LOGGER.info("[AP3] blinkcharge #{}: charge started under {} #{} - banking while the {}", number(n),
                            terminal == leapGate ? "the wait of" : "terminal", number(terminal),
                            terminal == leapGate ? "route waits" : "terminal is done");
                }
                return;
            }
        }
    }

    /** The charge node whose charge {@link #chargeUnderTerminal} started; null once that node runs or the charge ends. */
    private static Ap3Node underTerminalCharge;

    /**
     * A charge begun under a terminal belongs to its charge node's box (s4midair-1204: pushed out by a lava bounce, the
     * terminal dropped and the charge, still his, banked 12 blocks away in the air). Once he is outside that box the charge
     * ends (its held answers go out) and the queued node is dropped; it charges only when he is on its box again.
     */
    private static void endStrayTerminalCharge(LocalPlayer player) {
        Ap3Node n = underTerminalCharge;
        if (n == null || n.contains(player.position())) {
            return;
        }
        underTerminalCharge = null;
        queue.remove(n);
        if (Activities.isRunning("blinkcharge") && BLINK_OWNER.equals(com.killer560.hub.blink.BlinkCharge.owner())) {
            com.killer560.hub.blink.BlinkCharge.endFor(BLINK_OWNER, "left the box of #" + number(n) + " it charged under");
        }
        LOGGER.info("[AP3] blinkcharge #{}: you left its box - the charge begun under the terminal ended, #{} charges only on its box",
                number(n), number(n));
    }

    /** The TERMINAL that finished last; {@link #walkOnAfterTerminal} restarts the walk from it once nothing waits. */
    private static Ap3Node lastTerminalDone;

    /**
     * A terminal (and any charge behind it) is done, nothing is queued and no walk is held: the RUN / WALK after that
     * terminal whose box he stands in starts again. Its box was entered before or under the terminal, so the entry edge
     * that fires it is spent, and the route would stand there.
     */
    private static void walkOnAfterTerminal(LocalPlayer player) {
        Ap3Node term = lastTerminalDone;
        if (term == null || chain == null || activeNode != null || holdDir != null || !queue.isEmpty() || leapGate != null) {
            return;
        }
        lastTerminalDone = null;
        Vec3 at = player.position();
        if (Math.abs(at.x - term.x) > term.width / 2.0 + TERMINAL_LEFT || Math.abs(at.z - term.z) > term.length / 2.0 + TERMINAL_LEFT
                || physicalMovementKeyDown(Minecraft.getInstance())) {
            return;
        }
        java.util.List<Ap3Node> nodes = chain.nodes();
        int from = nodes.indexOf(term);
        Ap3Node best = null;
        double bestF = Double.MAX_VALUE;
        for (int k = from + 1; from >= 0 && k < nodes.size(); k++) {
            Ap3Node n = nodes.get(k);
            if (n.type.isMover() && !Ap3RouteRunner.owns(n) && !gated(n) && n.contains(at) && n.edgeFraction(at) < bestF) {
                best = n;
                bestF = n.edgeFraction(at);
            }
        }
        if (best != null) {
            LOGGER.info("[AP3] {} #{}: walks on after terminal #{} (you stand in its box)", best.type.label(), number(best), number(term));
            trigger(best);
        }
    }

    /** How far from a TERMINAL node its own terminal's stand can be. */
    private static final double TERMINAL_STAND_RANGE = 6.0;
    /** How far past a TERMINAL node's box he has to be to have left it for good (a slide out of the box is not leaving). */
    private static final double TERMINAL_LEFT = 2.0;

    /**
     * No screen is open and the terminal nearest the node already reads "Terminal Active" (a rerun of a section he has done,
     * or a teammate did it): no completion line can ever come. killer560 (2026-12-02): "there should be no reset needed ever
     * it just runs whatever node it steps onto the tick it steps onto it" - it waited forever and held the USE behind it.
     */
    private static boolean terminalSolved(Ap3Node node) {
        Minecraft client = Minecraft.getInstance();
        return !com.killer560.hub.util.ModScreens.blocksRoute(client) && client.level != null
                && com.killer560.hub.terminalaura.TerminalStands.nearestIsSolved(client.level,
                        new Vec3(node.x, node.y, node.z), TERMINAL_STAND_RANGE);
    }

    /** He walked on without doing the terminal and stepped onto another node: that node goes this tick, the wait is over. */
    private static void dropLeftTerminal(Minecraft client, LocalPlayer player) {
        if (activeNode == null || activeNode.type != Ap3Node.Type.TERMINAL || step != Step.CONFIRM
                || triggeredThisTick.isEmpty() || com.killer560.hub.util.ModScreens.blocksRoute(client)) {
            return;
        }
        Vec3 at = player.position();
        if (Math.abs(at.x - activeNode.x) <= activeNode.width / 2.0 + TERMINAL_LEFT
                && Math.abs(at.z - activeNode.z) <= activeNode.length / 2.0 + TERMINAL_LEFT
                && Math.abs(at.y - activeNode.y) <= TERMINAL_LEFT) {
            return;
        }
        LOGGER.info("[AP3] Terminal #{} dropped: you left it and stepped onto #{}", number(activeNode),
                number(triggeredThisTick.get(0)));
        finishNode();
    }

    private static void skipForTest(Ap3Node node) {
        if (Ap3Config.getInstance().isChatFeedback()) {
            chat(ModChat.text("Skipped "), ModChat.value("#" + number(node) + " " + node.type.label()), ModChat.dim(" - test mode"));
        }
        finishNode();
    }

    // ---- STOP: "stops all movement. Exactly that, nothing else." ------------------------------------------

    private static void tickStop(LocalPlayer player) {
        // The held walk was already ended when this node began; no input of any kind; holds until the slide a RUN
        // leaves behind has died out (ground friction), so whatever follows starts from a standstill.
        clearMovement();
        Vec3 vel = player.getDeltaMovement();
        double speed = Math.sqrt(vel.x * vel.x + vel.z * vel.z);
        if (speed <= Ap3AlignMath.ZERO_VELOCITY || stepTicks > BRAKE_TIMEOUT) {
            finishNode();
        }
    }

    // ---- CRYSTAL (killer560, 2026-11-01) ---------------------------------------------------------------------------
    //
    // "add a crystal node. It should work for getting crystals with spring boots. Itll hold crouch once it hits that node
    // till it has enough height to get the crystal then release crouch." Spring Boots charge while he crouches: Hypixel
    // plays a note per charge level and the jump goes off when the crouch is let go. The height those notes add up to is
    // the Spring Boots HUD's count (dungeonalerts.SpringBootsOverlay, the table), so the node crouches - nothing else
    // pressed, the walk ended - until that count reaches the height it needs, then lets go: the next tick's input has no
    // sneak. The height is the node's own (/ap3 add crystal 30), else what puts his body (1.8 tall) at the nearest end
    // crystal above the node, else the full charge (the count stops growing).

    /** Ticks with no charge note before the node gives up (no Spring Boots, or not on Hypixel). */
    static final int CRYSTAL_NO_NOTE_TICKS = 40;
    /** Full-charge mode: the count has not grown for this many ticks. */
    static final int CRYSTAL_FULL_TICKS = 12;
    /** The longest a crystal node crouches. */
    static final int CRYSTAL_MAX_TICKS = 200;
    /** How far (horizontally) from the node an end crystal counts as its crystal. */
    static final double CRYSTAL_SEARCH_XZ = 6.0;
    /** The height charged to, NaN = full charge. */
    private static double crystalNeed;
    private static float crystalLastHeight;
    private static int crystalSameTicks;
    /** Crystal nodes that let go of the crouch on their height since launch - read by the testkit. */
    private static int crystalReleases;
    private static float crystalReleasedAt;

    public static int crystalReleases() {
        return crystalReleases;
    }

    public static float crystalReleasedAt() {
        return crystalReleasedAt;
    }

    public static double crystalNeed() {
        return crystalNeed;
    }

    private static void tickCrystal(Minecraft client, LocalPlayer player, Ap3Node node) {
        if (!com.killer560.hub.modules.Modules.installed("springboots")) {
            failNode("crystal #" + number(node) + " needs Spring Boots, which is not in this jar");
            return;
        }
        if (step == Step.PREP) {
            com.killer560.hub.dungeonalerts.SpringBootsOverlay.setCountForAp3(true);
            crystalNeed = node.crystalHeight > 0 ? node.crystalHeight : crystalAbove(client, player, node);
            crystalLastHeight = 0f;
            crystalSameTicks = 0;
            LOGGER.info("[AP3] crystal #{}: crouching to charge the Spring Boots to {} (feet y {}, wearing them: {})",
                    number(node), Double.isNaN(crystalNeed) ? "the full charge (no crystal above, no height set)"
                            : String.format(Locale.US, "%.1f blocks%s", crystalNeed, node.crystalHeight > 0 ? "" : " (the crystal above)"),
                    String.format(Locale.US, "%.3f", player.getY()),
                    com.killer560.hub.dungeonalerts.SpringBootsOverlay.wearing(player));
            step = Step.DO;
            stepTicks = 0;
        }
        float h = com.killer560.hub.dungeonalerts.SpringBootsOverlay.chargedHeight();
        crystalSameTicks = h > 0f && h == crystalLastHeight ? crystalSameTicks + 1 : 0;
        crystalLastHeight = h;
        boolean enough = Double.isNaN(crystalNeed) ? h > 0f && crystalSameTicks >= CRYSTAL_FULL_TICKS : h >= crystalNeed;
        if (enough || (h > 0f && stepTicks >= CRYSTAL_MAX_TICKS)) {
            crystalReleases++;
            crystalReleasedAt = h;
            LOGGER.info("[AP3] crystal #{}: charged to {} blocks after {} tick(s){} - letting go of the crouch", number(node),
                    String.format(Locale.US, "%.1f", h), stepTicks, enough ? "" : " (the longest it crouches)");
            finishNode(); // the next tick's input carries no sneak: the jump goes
            return;
        }
        if (h <= 0f && stepTicks > CRYSTAL_NO_NOTE_TICKS) {
            failNode(String.format(Locale.US, "crystal #%d heard no Spring Boots charge in %d ticks (wearing Spring Boots: %s)",
                    number(node), CRYSTAL_NO_NOTE_TICKS,
                    com.killer560.hub.dungeonalerts.SpringBootsOverlay.wearing(player) ? "yes" : "no"));
            return;
        }
        clearMovement();
        wantSneak = true;
    }

    /** The height that puts his body at the nearest end crystal above the node, NaN when there is none. */
    private static double crystalAbove(Minecraft client, LocalPlayer player, Ap3Node node) {
        if (client.level == null) {
            return Double.NaN;
        }
        double feet = player.getY();
        net.minecraft.world.phys.AABB around = new net.minecraft.world.phys.AABB(node.x - CRYSTAL_SEARCH_XZ, feet,
                node.z - CRYSTAL_SEARCH_XZ, node.x + CRYSTAL_SEARCH_XZ, feet + Ap3Node.MAX_CRYSTAL_HEIGHT + 2.0,
                node.z + CRYSTAL_SEARCH_XZ);
        double best = Double.NaN;
        double bestDist = Double.MAX_VALUE;
        for (net.minecraft.world.entity.boss.enderdragon.EndCrystal c
                : client.level.getEntitiesOfClass(net.minecraft.world.entity.boss.enderdragon.EndCrystal.class, around)) {
            double d = Math.hypot(c.getX() - node.x, c.getZ() - node.z);
            // His box (1.8 tall) reaches the crystal's bottom when his feet are 1.8 under it; a block of margin over that.
            double need = c.getY() - feet - 1.0;
            if (need > 0.5 && d < bestDist) {
                bestDist = d;
                best = need;
            }
        }
        return best;
    }

    // ---- BLINK_CHARGE / BLINK_RELEASE (killer560, 2026-10-26) ---------------------------------------------------
    //
    // "add a blink node to ap3. there should be a /ap3 add blinkcharge and /ap3 add blinkrelease. for both if i do /ap3
    // add blinkcharge 3 it should charge 3 packets while frozen then /blinkrelease 3 would release 3. if no number have it
    // go to the max. it should freeze on that node though for the charge". Blink Charge banks only ticks he stands still
    // in, so the charge node ends the walk (keepsHold false) and presses nothing until the bank holds its count; Blink is
    // driven through BlinkCharge.beginFor / shootFor, never through his Charge key, so a bound or unbound key changes
    // nothing. The bank outlives the node; a release fires part or all of it along the movement AP3 makes at that moment.

    /** The name AP3 drives Blink Charge under ({@link com.killer560.hub.blink.BlinkCharge#beginFor}). */
    static final String BLINK_OWNER = "AP3";
    /** The node already said in chat why it waits (Blink off): once per node run. */
    private static boolean blinkWaitSaid;
    private static String blinkWaitWhy;
    private static int blinkLastBank;
    private static Vec3 blinkReleaseFrom;

    /** Blink can act for a Blink node; if not, says why once (chat and log) and the node waits. */
    private static boolean blinkReady(Ap3Node node) {
        String why = !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? "not in this build"
                : !com.killer560.hub.blink.BlinkConfig.getInstance().isEnabled() ? "Blink is off" : null;
        if (why == null) {
            return true;
        }
        blinkWait(node, why);
        return false;
    }

    private static void blinkWait(Ap3Node node, String why) {
        if (blinkWaitSaid && why.equals(blinkWaitWhy)) {
            return;
        }
        blinkWaitSaid = true;
        blinkWaitWhy = why;
        LOGGER.info("[AP3] {} #{}: waiting - {} (the route waits here; turn Blink on and it carries on)",
                node.type.label(), number(node), why);
        chat(ModChat.value("#" + number(node) + " " + node.type.label()), ModChat.bad(" waits: " + why),
                ModChat.dim(" - turn Blink on and it carries on"));
    }

    /** Blink went off under a running Blink node (or it began after): end it with no brake, key or look change. */
    private static boolean skipBlinkNode(Ap3Node node) {
        if (!node.skippedForBlinkOff()) {
            return false;
        }
        blinkFreezeNext = false;
        blinkHoldPaused = false;
        releaseWaiting = false;
        LOGGER.info("[AP3] {} #{} skipped: Blink is off", node.type.label(), number(node));
        finishNode();
        return true;
    }

    /** The bank a charge node fills: its number, or Blink's Charge Ticks setting; at most 20 (19 on Hypixel). */
    private static int blinkChargeTarget(Ap3Node node) {
        return node.blinkTicks > 0
                ? com.killer560.hub.blink.BlinkCharge.limit(Math.min(Ap3Node.MAX_BLINK_TICKS, node.blinkTicks))
                : com.killer560.hub.blink.BlinkCharge.settingsCap();
    }

    private static void tickBlinkCharge(LocalPlayer player, Ap3Node node) {
        if (skipBlinkNode(node)) {
            return;
        }
        lastBlinkNode = node;
        if (node == underTerminalCharge) {
            underTerminalCharge = null; // the node runs now: the charge is its own, in its box or not
        }
        blinkFreezeNext = false;
        if (step == Step.PREP && stepTicks == 1) {
            blinkWaitSaid = false;
            blinkWaitStop = !node.blinkStop && waitQueued();
        }
        boolean stop = node.blinkStop || blinkWaitStop;
        blinkHoldPaused = blinkWaitStop;
        if (stop) {
            // The plain stop: the walk was ended when it began, and nothing is pressed (Blink banks only still ticks).
            clearMovement();
        }
        if (!blinkReady(node)) {
            step = Step.PREP;
            blinkHoldPaused = true; // waiting for Blink: he brakes on the node (momentum can only be kept while banking)
            clearMovement();
            return;
        }
        int want = blinkChargeTarget(node);
        if (step == Step.PREP) {
            // Only an align whose box he is IN goes first (killer560, 2026-10-27: "nodes should only ever fire if i am
            // inside the node"); an align merely beside the charge is never fired from here.
            Ap3Node align = null;
            {
                for (Ap3Node n : inside) {
                    // Only an align of this chain whose box he really stands in (inside can hold a stale node: a
                    // test's earlier chain sent the charge after "align #0", 11 blocks off).
                    if (n.type.isAlign() && chain != null && chain.nodes().contains(n) && n.contains(player.position())
                            && n.horizontalDistance(player.position()) > 1.0e-3) {
                        align = n; // standing in its box, not yet on its point
                        break;
                    }
                }
            }
            if (align != null && chargeAlignPulled.add(align)) {
                // killer560 (2026-10-27): "for blink make sure the align takes priority over it charging". The align
                // lands on its point first; the charge (back in the queue behind it) begins after, from the point.
                LOGGER.info("[AP3] blinkcharge #{}: align #{} is not done ({} blocks from its point) - it goes first, the"
                        + " charge after", number(node), number(align),
                        String.format(Locale.US, "%.3f", align.horizontalDistance(player.position())));
                activeNode = null;
                step = null;
                trigger(align);
                trigger(node);
                return;
            }
            String why = com.killer560.hub.blink.BlinkCharge.beginFor(BLINK_OWNER, want);
            if (why != null) {
                blinkWait(node, why);
                blinkHoldPaused = true;
                clearMovement();
                return;
            }
            blinkLastBank = com.killer560.hub.blink.BlinkCharge.banked();
            blinkBrakeSaid = false;
            blinkFrozenTicks = 0;
            Vec3 v = player.getDeltaMovement();
            LOGGER.info("[AP3] blinkcharge #{}: charge started - banking {} tick(s){} at {}, velocity ({}, {}, {}), {}, "
                            + "bank {}", number(node), want, node.blinkTicks > 0 ? "" : " (the Charge Ticks setting)",
                    fmtPos(player.position()), String.format(Locale.ROOT, "%.5f", v.x), String.format(Locale.ROOT, "%.5f", v.y),
                    String.format(Locale.ROOT, "%.5f", v.z), stop ? "plain stop: banking starts once he has stopped"
                            : "momentum frozen: his physics pauses while each tick banks, " + (player.onGround() ? "on the ground"
                            : "in the air") + (player.isSprinting() ? ", sprinting" : ""), blinkLastBank);
            step = Step.CONFIRM;
            stepTicks = 0;
        }
        if (!Activities.isRunning("blinkcharge")
                || !BLINK_OWNER.equals(com.killer560.hub.blink.BlinkCharge.owner())) {
            // Blink ended the charge under the node (switched off, a world change, his Hold key): start it again.
            LOGGER.info("[AP3] blinkcharge #{}: the charge was ended under the node - starting it again", number(node));
            step = Step.PREP;
            blinkHoldPaused = true;
            clearMovement();
            return;
        }
        int bank = com.killer560.hub.blink.BlinkCharge.banked();
        if (bank != blinkLastBank) {
            LOGGER.info("[AP3] blinkcharge #{}: bank {}/{}", number(node), bank, want);
            blinkLastBank = bank;
        } else if (stepTicks % 40 == 0) {
            LOGGER.info("[AP3] blinkcharge #{}: still waiting, bank {}/{} after {} tick(s) ({})", number(node), bank, want,
                    stepTicks, com.killer560.hub.blink.BlinkCharge.settling() ? "Blink settles after a teleport"
                            : !player.onGround() ? "in the air" : "moving or acting");
        }
        if (bank >= want || terminalDoneBehind(node)) {
            Vec3 v = player.getDeltaMovement();
            LOGGER.info("[AP3] blinkcharge #{}: charged - {} tick(s) banked after {} tick(s) on the node, at {}, velocity "
                    + "({}, {}, {}){}; the route moves on with the bank kept", number(node), bank, stepTicks,
                    fmtPos(player.position()), String.format(Locale.ROOT, "%.5f", v.x), String.format(Locale.ROOT, "%.5f", v.y),
                    String.format(Locale.ROOT, "%.5f", v.z), stop ? "" : " (momentum kept: "
                            + blinkFrozenTicks + " tick(s) of his physics paused)");
            if (Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.good("Charged "), ModChat.value(bank + (bank == 1 ? " tick" : " ticks")),
                        ModChat.dim(" - #" + number(node)));
            }
            finishNode();
            chargeDoneThisTick = true; // what waits behind it begins in this same END (tick())
            walkOnAfterTerminal(player);
            return;
        }
        if (!stop) {
            // Momentum kept (killer560, 2026-10-27): his next tick's physics is skipped (Ap3FreezeMixin) and the tick
            // banks, so neither he nor the server's copy of him moves, and the run goes on afterwards from the same
            // velocity. Only when that tick will bank: a skipped tick that went out would tell the server he stood still
            // with his velocity unspent. Until Blink can bank (it settles about a second after a teleport) he brakes, as
            // the plain stop does, rather than run on past the node.
            // His last tick went crouched (his own sneak, still held from the etherwarp onto the node) and the route does not
            // sneak here: vanilla decides a tick's crouch from the tick before, so frozen now, the shot's first tick ran at
            // sneak speed, reached the jump a tick late and he slid off S4's step into the lava (killer560 12-04 02:13:33).
            // One live tick without the sneak first, standing.
            boolean crouchHeld = player.input.keyPresses.shift() && !wantSneak && !crouching();
            if (com.killer560.hub.blink.BlinkCharge.canBankNow() && !crouchHeld) {
                blinkFreezeNext = true;
            } else if (crouchHeld) {
                blinkHoldPaused = true;
                clearMovement();
                if (!blinkBrakeSaid) {
                    blinkBrakeSaid = true;
                    LOGGER.info("[AP3] blinkcharge #{}: his last tick was crouched - one tick standing before the bank, or the "
                            + "shot's first tick would go at sneak speed", number(node));
                }
            } else {
                blinkHoldPaused = true;
                clearMovement();
                if (!blinkBrakeSaid) {
                    blinkBrakeSaid = true;
                    LOGGER.info("[AP3] blinkcharge #{}: Blink cannot bank yet ({}) - braking until it can, momentum is not "
                            + "kept for this wait", number(node), com.killer560.hub.blink.BlinkCharge.settling()
                            ? "settling after a teleport" : "not charging yet");
                }
            }
        }
    }

    /**
     * The terminal this charge sits beside is done (Term Aura's, the TERMINAL node follows): the charge ends with what it
     * holds, so the release behind the terminal goes the tick it completes, never after a wait for a full bank (killer560,
     * 2026-12-03: "if the terminal finishes, the tick that it finishes, it will blink out of the terminal, even if the charge
     * isn't full").
     */
    private static boolean terminalDoneBehind(Ap3Node node) {
        int i = chain == null ? -1 : chain.nodes().indexOf(node);
        return i >= 0 && i + 1 < chain.nodes().size() && chain.nodes().get(i + 1).type == Ap3Node.Type.TERMINAL
                && termAuraOpenedAt >= 0 && selfCompletions > termAuraOpenedAt;
    }

    /** A wait is queued behind this charge: momentum cannot be kept into a wait, so the charge brakes first and he waits where it banked. */
    private static boolean blinkWaitStop;

    private static boolean waitQueued() {
        for (int i = 0; i < queue.size(); i++) {
            Ap3Node n = queue.get(i);
            if (gated(n) && !leapCleared.contains(n)) {
                return true;
            }
        }
        return false;
    }

    /** A Blink Charge finished in this END's tickNode: tick() gives the queue a second pass in the same END. */
    private static boolean chargeDoneThisTick;
    /** Aligns a charge already sent ahead of itself this run (once each, so an align that cannot land never loops). */
    private static final java.util.Set<Ap3Node> chargeAlignPulled =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** A momentum-keeping Blink Charge skips his next physics tick (consumed by Ap3FreezeMixin). */
    private static boolean blinkFreezeNext;
    /** The charge brakes this tick (Blink cannot bank yet): the held walk presses nothing. */
    private static boolean blinkHoldPaused;
    private static boolean blinkBrakeSaid;
    private static int blinkFrozenTicks;

    /**
     * Ap3FreezeMixin, at the head of the local player's {@code aiStep}: true when this tick's physics is to be skipped for
     * a momentum-keeping Blink Charge (once; the charge asks again for the next). Nothing is written: position and
     * velocity simply are not ticked, and Blink banks the tick ({@code BlinkCharge.noteFrozenTick}).
     */
    public static boolean takeBlinkFreeze() {
        if (!blinkFreezeNext) {
            return false;
        }
        blinkFreezeNext = false;
        if (com.killer560.hub.blink.BlinkCharge.inShotLoop() || activeNode == null
                || activeNode.type != Ap3Node.Type.BLINK_CHARGE || !com.killer560.hub.blink.BlinkCharge.canBankNow()) {
            return false;
        }
        blinkFrozenTicks++;
        com.killer560.hub.blink.BlinkCharge.noteFrozenTick();
        return true;
    }

    /** Test hook: ticks of his physics a momentum-keeping charge has skipped. */
    public static int blinkFrozenTicks() {
        return blinkFrozenTicks;
    }

    private static void tickBlinkRelease(LocalPlayer player, Ap3Node node) {
        if (skipBlinkNode(node)) {
            return;
        }
        lastBlinkNode = node;
        if (step == Step.PREP && stepTicks == 1) {
            blinkWaitSaid = false;
        }
        if (releaseWaiting) {
            // The release waits for GrimAC to cover the kept bank (after a leap / teleport, campaign-blink-1027): he stands
            // on the node; the tick the bank is covered the node finishes, the next node's walk goes in, and the shot fires
            // along it at the next tick start.
            if (!com.killer560.hub.blink.BlinkCharge.shotWouldWait() || !com.killer560.hub.blink.BlinkCharge.shotPending()) {
                releaseWaiting = false;
                blinkHoldPaused = false;
                LOGGER.info("[AP3] blinkrelease #{}: the bank is covered after {} tick(s) on the node - the shot fires now",
                        number(node), stepTicks);
                finishNode();
                return;
            }
            blinkHoldPaused = true;
            clearMovement();
            return;
        }
        if (!blinkReady(node)) {
            step = Step.PREP;
            return;
        }
        if (step == Step.PREP) {
            if (com.killer560.hub.blink.BlinkCharge.shotPending()) {
                return; // the last release is still running (split over two ticks)
            }
            int bank = Activities.isRunning("blinkcharge") ? com.killer560.hub.blink.BlinkCharge.banked() : 0;
            String asked = node.blinkTicks > 0 ? node.blinkTicks + " tick(s)" : "everything";
            if (bank <= 0) {
                LOGGER.info("[AP3] blinkrelease #{}: release asked for {} - nothing fired: {}", number(node), asked,
                        !Activities.isRunning("blinkcharge") ? "Blink is not charging"
                                : "nothing is banked");
                if (Ap3Config.getInstance().isChatFeedback()) {
                    chat(ModChat.value("#" + number(node) + " Blink Release"), ModChat.dim(" - nothing banked, nothing fired"));
                }
                finishNode();
                return;
            }
            com.killer560.hub.blink.BlinkCharge.takeBack(BLINK_OWNER); // a charge kept through a leap is AP3's again
            int k = com.killer560.hub.blink.BlinkCharge.shootFor(BLINK_OWNER, node.blinkTicks);
            blinkReleaseFrom = player.position();
            LOGGER.info("[AP3] blinkrelease #{}: release asked for {} - {} banked, {} fire at the next tick start along "
                            + "{} (speed {}) from {}; AP3 steers every shot tick", number(node), asked, bank, k,
                    holdDir == null ? "no AP3 walk" : String.format(Locale.ROOT, "the %s at yaw %.1f", holdSprint ? "run" : "walk",
                            Math.toDegrees(Math.atan2(-holdDir.x, holdDir.z))),
                    String.format(Locale.ROOT, "%.4f", horizontalSpeed(player)), fmtPos(blinkReleaseFrom));
            // The node is done once the shot is asked for: the shot's ticks are AP3 ticks (the shot-tick END hook), and
            // the nodes he reaches inside it must be free to begin. The result is logged when the shot has run.
            releaseWatch = node;
            releaseAsk = k;
            releaseFired = 0;
            releaseResumeBy = -1L;
            releaseWatchFrom = blinkReleaseFrom;
            if (k > 0 && com.killer560.hub.blink.BlinkCharge.shotWouldWait()) {
                // The shot will wait at the next tick start (BlinkCharge.shoot: cover or Hypixel's quiet time after a
                // teleport): hold here meanwhile, or the route walks on live and Hypixel sets the shot back.
                releaseWaiting = true;
                blinkHoldPaused = true;
                clearMovement();
                LOGGER.info("[AP3] blinkrelease #{}: the kept bank is not covered yet or Hypixel's quiet time after a "
                        + "teleport runs - he holds on the node until the shot can fire", number(node));
                return;
            }
            finishNode();
        }
    }

    /** A Blink Release node's shot waits for cover: he holds on the node. */
    private static boolean releaseWaiting;

    // ---- a release's shot, watched from AP3's tick (2026-10-27) -----------------------------------------------
    //
    // killer560's S2 (Mod Only Test log 00:15:34): blinkrelease #39 fired 20 ticks on the keys AP3 had chosen at the
    // END before, frozen for the whole shot, and ran him 18.75 blocks straight off the platform (y 132 -> 115, a server
    // correction). Every shot tick now runs AP3's END work (Ap3Feature's shot-tick hook) and asks shotStopReason first, so
    // the shot follows the route as the same ticks would in real time.

    /** The release whose shot is running or asked for; null when none. */
    private static Ap3Node releaseWatch;
    private static int releaseAsk;
    private static int releaseFired;
    private static Vec3 releaseWatchFrom;
    /** A shot a node stopped (a use, a boom...) resumes once that node is done, until this tick; -1 = not waiting. */
    private static long releaseResumeBy = -1L;
    /** The last stop reason given was a node that needs the server: the shot may resume after it. */
    private static boolean lastStopResumable;
    /** AP3 stopped inside a shot tick: the shot ends at its next tick, whoever's bank it is. */
    private static String shotAbort;
    private static long shotAbortSerial;
    private static final int RELEASE_RESUME_TICKS = 40;

    /** Each AP3 tick (real or shot tick): logs a release's shot once it has run, and resumes one a node stopped. */
    private static void tickReleaseWatch(Minecraft client, LocalPlayer player) {
        if (!com.killer560.hub.blink.BlinkCharge.inShotLoop()) {
            shotAbort = null;
        }
        Ap3Node node = releaseWatch;
        if (node == null || com.killer560.hub.blink.BlinkCharge.shotPending()) {
            return;
        }
        if (releaseResumeBy < 0L) {
            int fired = com.killer560.hub.blink.BlinkCharge.lastReleaseTicks();
            releaseFired += fired;
            String stopped = com.killer560.hub.blink.BlinkCharge.lastShotStoppedBy();
            int left = com.killer560.hub.blink.BlinkCharge.banked();
            Vec3 to = player.position();
            double moved = releaseWatchFrom == null ? 0 : releaseWatchFrom.distanceTo(to);
            LOGGER.info("[AP3] blinkrelease #{}: fired {} tick(s), moved {} blocks from {} to {}; {} banked tick(s) left{}",
                    number(node), releaseFired, String.format(Locale.ROOT, "%.3f", moved), fmtPos(releaseWatchFrom),
                    fmtPos(to), left, stopped == null ? "" : "; the shot ended early: " + stopped);
            if (Ap3Config.getInstance().isChatFeedback()) {
                chat(ModChat.good("Released "), ModChat.value(releaseFired + (releaseFired == 1 ? " tick" : " ticks")),
                        ModChat.dim(String.format(Locale.ROOT, " - %.1f blocks, #%d", moved, number(node))));
            }
            if (stopped != null && lastStopResumable && releaseFired < releaseAsk && left > 0) {
                releaseResumeBy = tickCounter + RELEASE_RESUME_TICKS;
                LOGGER.info("[AP3] blinkrelease #{}: {} tick(s) of the release wait for that node to be done (up to {} "
                        + "ticks), then fire", number(node), releaseAsk - releaseFired, RELEASE_RESUME_TICKS);
                return;
            }
            endReleaseWatch(left);
            return;
        }
        // Waiting to resume after a node that needed the server.
        int left = com.killer560.hub.blink.BlinkCharge.banked();
        if (left <= 0 || !Activities.isRunning("blinkcharge")) {
            LOGGER.info("[AP3] blinkrelease #{}: not resumed - nothing banked any more", number(node));
            endReleaseWatch(left);
            return;
        }
        if (leapGate != null) {
            releaseResumeBy = tickCounter + RELEASE_RESUME_TICKS; // a held gate may take any time: the clock starts when it lets go
        }
        if (tickCounter > releaseResumeBy) {
            LOGGER.info("[AP3] blinkrelease #{}: not resumed in {} ticks ({}); {} tick(s) stay banked", number(node),
                    RELEASE_RESUME_TICKS, String.valueOf(shotStopReason(client)), left);
            endReleaseWatch(left);
            return;
        }
        String why = shotStopReason(client);
        if (why == null && (driving || holdDir != null || (activeNode != null && activeNode.type.isAlign()))) {
            int want = Math.min(left, releaseAsk - releaseFired);
            int k = com.killer560.hub.blink.BlinkCharge.shootFor(BLINK_OWNER, want);
            releaseResumeBy = -1L;
            LOGGER.info("[AP3] blinkrelease #{}: resumed - {} more tick(s) fire at the next tick start", number(node), k);
        }
    }

    private static void endReleaseWatch(int left) {
        Ap3Node node = releaseWatch;
        releaseWatch = null;
        releaseResumeBy = -1L;
        if (left <= 0 || !releaseFollows(node)) {
            // The bank is spent, or no later Blink Release can spend what is left: AP3's charge ends, so the server's
            // pings are answered on time again (a partial release once kept holding for the rest of his route).
            com.killer560.hub.blink.BlinkCharge.endFor(BLINK_OWNER, left <= 0 ? "the bank is spent"
                    : "no Blink Release follows, " + left + " banked tick(s) not owed");
        }
    }

    /** The last Blink Charge or Release node AP3 ran (stop and a finished release ask whether a release follows it). */
    private static Ap3Node lastBlinkNode;

    /** Whether a Blink Release node follows {@code from} in the armed chain, across sections. */
    private static boolean releaseFollows(Ap3Node from) {
        if (chain == null || from == null) {
            return false;
        }
        List<Ap3Node> nodes = chain.nodes();
        for (int i = nodes.indexOf(from) + 1; i > 0 && i < nodes.size(); i++) {
            if (nodes.get(i).type == Ap3Node.Type.BLINK_RELEASE) {
                return true;
            }
        }
        return false;
    }

    /**
     * Blink's shot guard, asked before each shot tick (Ap3Feature registers it): why the shot must end here - the rest
     * stays banked - or null to go on. Only while AP3 runs or the shot is AP3's. The nodes that end a shot early are the
     * ones whose next tick needs the server or the real clock: a USE / BLOCK / BOOM / Term Aura sending (and a BOOM
     * waiting for its gate), a LEAP, a Terminal, a Leap Counter or leapcounter: gate, a Blink Charge, a Path (the route
     * planner), a wait: modifier; also a screen, AP3 having stopped, and him having come to rest.
     */
    public static String shotStopReason(Minecraft client) {
        lastStopResumable = false;
        if (shotAbort != null && shotAbortSerial == com.killer560.hub.blink.BlinkCharge.shotSerial()) {
            return "AP3 stopped (" + shotAbort + ")";
        }
        boolean ours = releaseWatch != null;
        if (!ours && !isRunning()) {
            return null;
        }
        LocalPlayer player = client.player;
        if (player == null) {
            return "no player";
        }
        if (!isRunning()) {
            // Nothing left to drive him (a Stop finished, the route is done): the rest waits in the bank.
            return horizontalSpeed(player) <= Ap3AlignMath.ZERO_VELOCITY && player.onGround() ? "he has stopped"
                    : "AP3 has nothing more to drive";
        }
        if (com.killer560.hub.util.ModScreens.blocksRoute(client)) {
            return "a screen is open";
        }
        if (actNode != null) {
            lastStopResumable = true;
            return "#" + number(actNode) + " " + actNode.type.label() + " sends to the server";
        }
        if (leapGate != null) {
            lastStopResumable = true; // the release goes on the tick the gate lets go
            return "#" + number(leapGate) + " waits for leaps";
        }
        if (waitUntilMs > 0L) {
            return "a wait: modifier runs on the real clock";
        }
        if (activeNode != null) {
            switch (activeNode.type) {
                case USE, BLOCK, BOOM, TERM_AURA -> {
                    lastStopResumable = true;
                    return "#" + number(activeNode) + " " + activeNode.type.label() + " needs the server";
                }
                case LEAP, LEAP_COUNTER, TERMINAL, BLINK_CHARGE, PATH -> {
                    return "#" + number(activeNode) + " " + activeNode.type.label() + " needs the server or real time";
                }
                default -> {
                }
            }
        }
        if (activeNode == null && holdDir == null && !driving && horizontalSpeed(player) <= Ap3AlignMath.ZERO_VELOCITY
                && player.onGround()) {
            return "he has stopped";
        }
        return null;
    }

    private static String fmtPos(Vec3 v) {
        return v == null ? "?" : String.format(Locale.ROOT, "(%.3f, %.3f, %.3f)", v.x, v.y, v.z);
    }

    private static double horizontalSpeed(LocalPlayer player) {
        Vec3 v = player.getDeltaMovement();
        return Math.sqrt(v.x * v.x + v.z * v.z);
    }

    // ---- LOOK: client-side rotation only ----------------------------------------------------------------------

    private static void tickLook(LocalPlayer player, Ap3Node node) {
        // Only a close-gated LOOK gets here; every other one is done by fireInstant on the tick its box is entered.
        doLook(player, node);
        finishNode();
    }

    /**
     * The LOOK itself: an instant snap of the VIEW to the node's angle (killer560, 2026-10-05: "the look node should
     * be an instant snap"; 2026-10-06: "the second I hit the look node I should be looking that direction tick 1"),
     * done at END of the tick the box is entered, so the very next frame is drawn at the node's angle.
     * <p>
     * Two cases, because a held walk owns the real yaw - {@link #applyHoldRealYaw} snaps it onto the walk every tick,
     * and the walk is kept now (a LOOK no longer ends it):
     * <ul>
     * <li>A view freeze is up (a held walk, an align, an aim) or a walk is held: the frozen VIEW is turned to the
     *     node's angle (yaw by a wrapped delta on the running view yaw, pitch too) and the real rotation is left to the
     *     walk - nothing is sent. When the walk ends the real yaw glides under the view as after any freeze, and the
     *     pitch joins it ({@link #releaseView}). Until 2026-10-06 this case turned the REAL yaw, which tickView then
     *     pulled straight back under the frozen view: a LOOK during a run never showed.</li>
     * <li>Nothing holds the view: the real rotation, client-side only as before - {@code Ap3RotationSendMixin} keeps it
     *     off the wire while {@link #lookHeld}, lifted the moment he turns the camera himself.</li>
     * </ul>
     */
    private static void doLook(LocalPlayer player, Ap3Node node) {
        float pitch = Mth.clamp(node.pitch, -90f, 90f);
        if (!Float.isNaN(viewYaw) || (holdDir != null && viewMixinApplied)) {
            if (Float.isNaN(viewYaw)) {
                viewYaw = seenYaw(player);
            }
            viewYaw += Mth.wrapDegrees(node.yaw - viewYaw);
            viewPitch = pitch;
            lookView = true;
            return;
        }
        float yaw = player.getYRot();
        player.setYRot(yaw + Mth.wrapDegrees(node.yaw - yaw));
        player.setXRot(pitch);
        RouteRotation.rebase();
        RouteRotation.clearUserMoved();
        lookHeld = true;
        lookYaw = player.getYRot();
        lookPitch = player.getXRot();
    }

    /** A LOOK turned the frozen view (see {@link #doLook}): hold it while the walk runs, then let the real rotation
     *  - pitch included - join it. */
    private static boolean lookView;

    // ---- BOOM: superboom where the node was looking, from where you stand ---------------------------------

    // ---- BLOCK: place a block where the node looks ------------------------------------------------------------
    //
    // killer560 (2026-09-21): "a block node. This should work essentially the same as the boom node but meant for
    // things like slabs and actual blocks. It will be useful for me to run on slabs as ghost blocks for a few frames
    // to make faster AP3s." Same shape as BOOM - swap, one interaction along the node's recorded yaw/pitch from the
    // live eye (the camera is not turned) - but the interaction is a block PLACE through the game's own
    // gameMode.useItemOn, so the block appears client-side at once (the ghost block) whatever the server decides.
    // It does not end a held walk (Type.keepsHold) and swaps back to the slot you had afterward.

    /** Dev diagnostics: the spot the last Block node placed into, watched for a second. */
    private static BlockPos blockWatchPos;
    private static int blockWatchTicks;
    /** The placed block is solid and you are pressed against it: the walk stops pushing into it (Grim sees your
     *  keys - holding W into a block the server may not have is a mismatch). */
    private static boolean placedBlocking;
    private static boolean placedWasSolid;
    /** Ticks left to stand still after the placed block vanished next to you, so the server has removed it too. */
    private static int placedGraceTicks;

    /** Ticks to stand still after a placed block vanished against him: the measured round trip ({@link
     *  com.killer560.hub.util.PingTracker#automationMs}) in whole ticks + 2, at most a second - 2 locally, 6 at 200 ms.
     *  Until 2026-10-11 the tab-list latency, about 1 ms on Hypixel, so it was 2 whatever the ping. */
    static int placedGraceTicks() {
        Minecraft client = Minecraft.getInstance();
        int ping = client.getConnection() == null || client.player == null ? 0
                : com.killer560.hub.util.PingTracker.automationMs();
        return Math.min(20, ping / 50 + 2);
    }

    private static void tickBlockWatch(Minecraft client) {
        if (blockWatchPos == null || client.level == null || client.player == null) {
            return;
        }
        if (placedGraceTicks > 0) {
            placedGraceTicks--;
        }
        if (++blockWatchTicks > 60 && placedGraceTicks <= 0 && !placedBlocking) {
            blockWatchPos = null;
            return;
        }
        boolean solid = !client.level.getBlockState(blockWatchPos).getCollisionShape(client.level, blockWatchPos).isEmpty();
        boolean touching = client.player.getBoundingBox().inflate(0.05).intersects(new net.minecraft.world.phys.AABB(blockWatchPos));
        if (placedWasSolid && !solid && touching) {
            // It vanished while you were against it: wait out the server before moving into it.
            placedGraceTicks = placedGraceTicks();
        }
        placedWasSolid = solid;
        // Only a block that really stops you counts: taller than a step up above your feet (a slab you run onto is
        // not) - the walk direction check is done in applyHold.
        double top = solid ? blockWatchPos.getY()
                + client.level.getBlockState(blockWatchPos).getCollisionShape(client.level, blockWatchPos).max(net.minecraft.core.Direction.Axis.Y)
                : 0.0;
        placedBlocking = solid && touching && top - client.player.getY() > 0.6;
    }
    private static float aimPrevPitch;
    private static boolean aiming;

    /**
     * BLOCK and BOOM actually FACE what they use (killer560, 2026-09-21: "it looks like it is auraing the block place,
     * it needs to actually face where it is going to place" / "make sure the same applies to boom"). beginAim
     * remembers the pitch and starts the view freeze (yaw and pitch, so the screen does not move); aimAt snaps the
     * real yaw (a delta on the live value, never wrapped) and pitch to the node's angle - the NEXT tick's movement
     * packet carries that rotation, and the use goes out the tick after, so the server sees you looking at it;
     * endAim puts the pitch back (where you moved the frozen view to, if you did). The yaw is left to the walk, which
     * snaps it onto its own angle, or to the view freeze's glide back.
     */
    // The BLOCK / BOOM look-ahead (preAim, 2026-09-21) is gone (2026-10-06): it turned and swapped one tick early so
    // the place could go out at END of the entry tick - after that tick's movement packet, which GrimAC flags as Post,
    // with a hand-made slot packet the game mode then sent again (BadPacketsA). Every interaction now aims at END of the
    // entry tick and goes out at the next START (armAct / tickStart), which is the same packet position without
    // either flag and without guessing where he will be.

    private static void beginAim(LocalPlayer player) {
        beginAim(player, false);
    }

    /**
     * {@code holdView}: the camera is held for this aim whatever the freeze setting, and - when nothing else was holding
     * it - given straight back by {@link #endAim} (the body joins it) instead of gliding back. A Term Aura turn: the
     * body turns to a terminal, the camera never does.
     */
    private static void beginAim(LocalPlayer player, boolean holdView) {
        if (aiming) {
            return; // already aimed: keep the pitch / view to return to from the FIRST aim
        }
        aimPrevPitch = player.getXRot();
        aiming = true;
        if (holdView || freezeViewWanted() || !Float.isNaN(viewYaw)) {
            if (Float.isNaN(viewYaw)) {
                viewYaw = seenYaw(player);
                aimOwnsView = holdView;
            }
            if (Float.isNaN(viewPitch)) {
                viewPitch = Float.isNaN(com.killer560.hub.util.ViewFreeze.viewPitch()) ? player.getXRot()
                        : com.killer560.hub.util.ViewFreeze.viewPitch(); // a LOOK's frozen pitch stays what he sees
            }
        }
    }

    private static void aimAt(LocalPlayer player, Ap3Node node) {
        chooseAim(player, node);
        float yaw = player.getYRot();
        player.setYRot(yaw + Mth.wrapDegrees(aimYaw - yaw));
        player.setXRot(aimPitch);
        RouteRotation.rebase();
        aimLock = true;
    }

    /**
     * Aims the body at an angle chosen elsewhere (a Term Aura node's terminal): a wrapped delta on the running yaw, pitch
     * within +-90. A held walk presses the key combination nearest the walk at that yaw for the aim tick
     * ({@link #applyAimedHold}), as for a USE.
     */
    private static void aimBody(LocalPlayer player, Ap3Node node, float yaw, float pitch) {
        aimNode = node;
        aimYaw = yaw;
        aimPitch = Mth.clamp(pitch, -90f, 90f);
        aimKey = holdDir == null ? null : nearestKey8(holdDir.x, holdDir.z, aimYaw);
        float cur = player.getYRot();
        player.setYRot(cur + Mth.wrapDegrees(aimYaw - cur));
        player.setXRot(aimPitch);
        RouteRotation.rebase();
        aimLock = true;
    }

    // ---- the aim that keeps a held walk dead straight ----
    //
    // killer560 (2026-09-21): "It does need to adjust what keys it is holding to perfectly keep moving in the direction
    // of a walk node though. I know it is going to drop the 45 degree but I want it to still stay in its perfectly
    // straight line while carrying as much speed as possible." The node's own angle almost never lines a key up with
    // the walk. But any angle whose ray hits the SAME face of the SAME block places the same block, so: for each key
    // combination, in speed order (W+A / W+D - full speed and sprint; W; A / D; the backward ones), take the yaw that
    // points that combination exactly along the walk, and look for a pitch at that yaw whose ray (from where the eye
    // will be) hits the node's block face. The first that does is the aim and those keys are held for the aim ticks.
    // None found: the node's own angle with the closest key combination (full speed, at most 22.5 degrees off for that
    // one tick). The aim lasts exactly ONE tick of movement: the use goes out on the entry tick and the walk takes the
    // yaw and keys straight back.

    private static float aimYaw;
    private static float aimPitch;
    private static Ap3Node aimNode;
    /** Keys held while aimed (null = coast), and whether the aim owns the yaw instead of the walk. */
    private static int[] aimKey;
    private static boolean aimLock;
    /** {fw, st, key yaw offset}: where each combination pushes relative to the facing, fastest first. */
    private static final int[][] AIM_KEYS = {
            {1, 1, -45}, {1, -1, 45}, {1, 0, 0}, {0, 1, -90}, {0, -1, 90}, {-1, 1, -135}, {-1, -1, 135}, {-1, 0, 180}};

    private static void chooseAim(LocalPlayer player, Ap3Node node) {
        aimNode = node;
        aimYaw = node.yaw;
        aimPitch = Mth.clamp(node.pitch, -90f, 90f);
        aimKey = null;
        if (player.level() == null) {
            return;
        }
        boolean boom = node.type == Ap3Node.Type.BOOM;
        if (holdDir == null) {
            if (boom) {
                BlockHitResult ref = boomRef(player, node);
                if (ref != null) {
                    aimStraightAt(player, player.getEyePosition(), ref);
                }
            }
            return;
        }
        // The click goes out at the next START, before that tick's move: from the eye where it is now. (Until
        // 2026-10-06 it went out after the move and this predicted the eye one push ahead.)
        Vec3 eye = player.getEyePosition();
        // A boom's block is the one its angle meets from where the node was MADE: entered at the box's edge at sprint
        // speed, or a little above it while falling in, the same angle from his own eye can pass the gate and meet
        // nothing ("boom #31 isn't looking at a block", killer560's 2026-10-26 log, five times).
        BlockHitResult ref = boom ? boomRef(player, node) : rayAt(player, eye, node.yaw, node.pitch);
        float walkYaw = (float) Math.toDegrees(Math.atan2(-holdDir.x, holdDir.z));
        // Fallback when nothing lines up exactly (killer560: "it slows down way too much now. It needs to keep moving
        // no slow down"): coasting cost almost half the speed in one ground tick, so hold the key combination closest to
        // the walk at the node's own angle instead - full push, at most 22.5 degrees off for the one aim tick.
        aimKey = nearestKey8(holdDir.x, holdDir.z, node.yaw);
        if (ref == null) {
            return;
        }
        for (int[] k : AIM_KEYS) {
            float yaw = walkYaw - k[2]; // the facing that points this combination along the walk
            for (int i = 0; i <= 360; i++) {
                // center-out search from the node's own pitch
                float step = (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 0.5f;
                float pitch = node.pitch + step;
                if (pitch < -90f || pitch > 90f) {
                    continue;
                }
                BlockHitResult hit = rayAt(player, eye, yaw, pitch);
                if (hit != null && sameTarget(node, hit, ref)) {
                    aimYaw = yaw;
                    aimPitch = pitch;
                    aimKey = new int[]{k[0], k[1]};
                    return;
                }
            }
        }
        if (boom) {
            aimStraightAt(player, eye, ref);
        }
    }

    /**
     * The block a Boom is for: what the node's own yaw and pitch meet from where it was made (its point, at his eye
     * height), else - a node made against nothing from there - what they meet from his eye now. Null: neither meets a block.
     */
    private static BlockHitResult boomRef(LocalPlayer player, Ap3Node node) {
        Vec3 made = new Vec3(node.x, node.y + player.getEyeHeight(), node.z);
        BlockHitResult ref = rayAt(player, made, node.yaw, node.pitch);
        return ref != null ? ref : rayAt(player, player.getEyePosition(), node.yaw, node.pitch);
    }

    /** Whether a look from his eye now can strike the boom's block: the node's own angle does, or a point on its surface
     *  is in reach. */
    private static boolean boomReachable(LocalPlayer player, Ap3Node node, BlockHitResult ref) {
        Vec3 eye = player.getEyePosition();
        BlockHitResult own = rayAt(player, eye, node.yaw, node.pitch);
        if (own != null && own.getBlockPos().equals(ref.getBlockPos())) {
            return true;
        }
        BlockHitResult s = com.killer560.hub.util.BlockHits.surface(player.level(), ref.getBlockPos(), eye);
        return s != null && eye.distanceTo(s.getLocation()) <= BOOM_REACH - 0.05;
    }

    /** No key line-up found for the boom's block: aim straight at a point on its surface from {@code eye} (unless the
     *  angle already chosen meets it), keys nearest the walk at that yaw. */
    private static void aimStraightAt(LocalPlayer player, Vec3 eye, BlockHitResult ref) {
        BlockHitResult cur = rayAt(player, eye, aimYaw, aimPitch);
        if (cur != null && cur.getBlockPos().equals(ref.getBlockPos())) {
            return;
        }
        BlockHitResult s = com.killer560.hub.util.BlockHits.surface(player.level(), ref.getBlockPos(), eye);
        if (s == null || eye.distanceTo(s.getLocation()) > BOOM_REACH) {
            return;
        }
        Vec3 d = s.getLocation().subtract(eye);
        aimYaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        aimPitch = Mth.clamp((float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))), -90f, 90f);
        if (holdDir != null) {
            aimKey = nearestKey8(holdDir.x, holdDir.z, aimYaw);
        }
    }

    /** Ticks a triggered Boom keeps trying to get its block into reach before it gives up. */
    private static final int BOOM_REACH_WAIT = 20;
    /** A boom's look met no block at START: aim again at END. */
    private static boolean actReaim;

    /** A Block node places into hit.pos + face: any ray that ends in the same placement spot is as good (a different
     *  face of a neighboring block included). A Boom needs the same block. */
    private static boolean sameTarget(Ap3Node node, BlockHitResult hit, BlockHitResult ref) {
        if (node.type == Ap3Node.Type.BLOCK) {
            // Same spot AND the same half (killer560, 2026-09-21: "it is important that it is on the bottom or top half
            // of a block but that is it for the placing. Otherwise it can be anywhere on that part of it") - a slab
            // goes top or bottom by where on the face you click.
            return hit.getBlockPos().relative(hit.getDirection()).equals(ref.getBlockPos().relative(ref.getDirection()))
                    && topHalf(hit) == topHalf(ref);
        }
        return hit.getBlockPos().equals(ref.getBlockPos());
    }

    /** Whether a place from this hit makes a TOP slab: clicking a block's underside, or the upper half of a side. */
    private static boolean topHalf(BlockHitResult hit) {
        return switch (hit.getDirection()) {
            case DOWN -> true;
            case UP -> false;
            default -> hit.getLocation().y - Math.floor(hit.getLocation().y) > 0.5;
        };
    }

    private static BlockHitResult rayAt(LocalPlayer player, Vec3 eye, float yaw, float pitch) {
        Vec3 end = eye.add(lookVector(yaw, pitch).scale(BOOM_REACH));
        HitResult hit = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b : null;
    }

    /** While aimed, the held walk presses the chosen keys (or nothing) instead of turning to its own angle. */
    private static boolean applyAimedHold(LocalPlayer player) {
        if (!aimLock || (aimNode != activeNode && aimNode != actNode)) {
            return false; // no aim, or a stale one left from a node that never ran - walk normally
        }
        if (aimKey == null) {
            clearMovement();
        } else {
            boolean sprint = holdSprint && aimKey[0] > 0 && !player.isInWater();
            writeDiscrete(player, aimKey[0], aimKey[1], false, sprint, player.getYRot(), modelFor(player, false), lastSneakSent);
            aimKeysYaw = player.getYRot();
        }
        return true;
    }

    /** The yaw {@link #applyAimedHold}'s keys were picked at; NaN when it pressed none. */
    private static float aimKeysYaw = Float.NaN;

    private static void endAim(LocalPlayer player) {
        if (!aiming) {
            return;
        }
        aiming = false;
        aimLock = false;
        aimNode = null;
        if (player != null) {
            player.setXRot(Float.isNaN(viewPitch) ? aimPrevPitch : viewPitch);
        }
        viewPitch = Float.NaN;
        if (aimOwnsView) {
            // The aim held the camera itself (beginAim's holdView): the body goes straight back to it - where his
            // mouse has steered the held view, if it did - and the camera is let go, nothing on screen moving.
            aimOwnsView = false;
            if (player != null && !Float.isNaN(viewYaw)) {
                releaseView(player, Mth.wrapDegrees(viewYaw - player.getYRot()));
            } else {
                viewYaw = Float.NaN;
            }
        }
    }

    /** {@link #beginAim} took the camera hold for this aim and {@link #endAim} gives it back. */
    private static boolean aimOwnsView;

    private static void tickBlock(Minecraft client, LocalPlayer player, Ap3Node node) {
        // Armed here (aim at END of the entry tick), placed at the next START by tickStart, finished by finishAct.
        if (step == Step.PREP || step == Step.SWAP || step == Step.AIM) {
            if (armAct(node, player)) {
                step = Step.DO;
                stepTicks = 0;
            }
        }
    }

    /** The held item if it is a placeable block, else the first slab in the hotbar, else the first other block.
     *  Heads are skipped - Skyblock uses them for items, not blocks. */
    private static int findBlockSlot(LocalPlayer player) {
        int held = player.getInventory().getSelectedSlot();
        if (isPlaceableBlock(player.getInventory().getItem(held))) {
            return held;
        }
        int any = -1;
        for (int i = 0; i < 9; i++) {
            net.minecraft.world.item.ItemStack st = player.getInventory().getItem(i);
            if (!isPlaceableBlock(st)) {
                continue;
            }
            if (((net.minecraft.world.item.BlockItem) st.getItem()).getBlock() instanceof net.minecraft.world.level.block.SlabBlock) {
                return i;
            }
            if (any < 0) {
                any = i;
            }
        }
        return any;
    }

    private static boolean isPlaceableBlock(net.minecraft.world.item.ItemStack st) {
        return st != null && !st.isEmpty() && st.getItem() instanceof net.minecraft.world.item.BlockItem bi
                && !(bi.getBlock() instanceof net.minecraft.world.level.block.AbstractSkullBlock);
    }

    private static void tickBoom(Minecraft client, LocalPlayer player, Ap3Node node) {
        switch (step) {
            case PREP, SWAP, AIM -> {
                // Armed here, the Superboom tap goes out at the next START (tickStart); finishAct moves it to CONFIRM.
                boomChatConfirmed = false;
                if (stepTicks == 1) {
                    boomLog(node, String.format(Locale.US, "triggered at (%.2f, %.2f, %.2f)", player.getX(), player.getY(),
                            player.getZ()));
                    // His 11-24 sim run: the gate was already down (blown on an earlier try, or by a teammate), so the boom
                    // could break nothing and the route stopped 40 ticks later. A blown gate needs no boom: skip it.
                    // Only in the F7/M7 boss: elsewhere the gate boxes' coordinates mean nothing (a boom near them in
                    // another world read as "gate already down" and was skipped; train lane 1124-1745, 26.2).
                    boomGate = com.killer560.hub.secrets.DungeonState.isBossPhaseActive()
                            ? com.killer560.hub.dungeon.P3Gates.near(player.blockPosition(), BOOM_GATE_REACH) : 0;
                    if (boomGate > 0 && (com.killer560.hub.dungeon.P3Gates.blown(client.level, boomGate)
                            || com.killer560.hub.leveraura.P3SectionTracker.section() == boomGate
                            && com.killer560.hub.leveraura.P3SectionTracker.gateDestroyed())) {
                        boomLog(node, "skipped: gate " + boomGate + " is already down");
                        chat(ModChat.value("#" + number(node) + " Boom"), ModChat.text(" - gate already down, skipped"));
                        finishNode();
                        return;
                    }
                }
                BlockHitResult ref = boomRef(player, node);
                if (ref == null || !boomReachable(player, node, ref)) {
                    // Its block is not on any look from here yet (entered at the box's far edge, or still falling into
                    // it): keep going and try every tick rather than fail on the entry tick.
                    if (stepTicks > BOOM_REACH_WAIT) {
                        failNode(ref == null ? "boom #" + number(node) + " isn't looking at a block"
                                : "boom #" + number(node) + "'s block " + ref.getBlockPos().toShortString() + " is out of reach");
                    }
                    return;
                }
                if (armAct(node, player)) {
                    boomLog(node, String.format(Locale.US, "turn start: to %.2f/%.2f for %s", aimYaw, aimPitch,
                            ref.getBlockPos().toShortString()));
                    step = Step.DO;
                    stepTicks = 0;
                }
            }
            case DO -> {
                // The tap is armed but not out yet (ActionGate gave this START to a settle or another actor): wait for it.
                // finishAct moves the boom to CONFIRM once it is out, or fails it after SWAP_TIMEOUT. Until 11-24 DO fell
                // to finishNode here, so a tap that went out a tick or more late was never checked (ee3sim-boom-wall-1124).
                if (actNode != node) {
                    finishNode();
                } else if (stepTicks == 1) {
                    boomLog(node, "tap armed, waiting for its turn to go out");
                }
            }
            case CONFIRM -> {
                if (boomGateBroke(client)) {
                    boomLog(node, "result: the gate broke");
                    boomBefore.clear();
                    boomChatConfirmed = false;
                    finishNode();
                } else if (stepTicks > BOOM_TIMEOUT) {
                    boomLog(node, "result: nothing broke in " + BOOM_TIMEOUT + " ticks");
                    if (testMode) {
                        skipForTest(node);
                    } else {
                        failNode("superboom didn't break anything");
                    }
                }
            }
            default -> finishNode();
        }
    }

    /** Unit look vector for a yaw/pitch pair - the stored angles are only ever read, never written to the player. */
    private static Vec3 lookVector(float yaw, float pitch) {
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        double cp = Math.cos(pr);
        return new Vec3(-Math.sin(yr) * cp, -Math.sin(pr), Math.cos(yr) * cp);
    }

    /** A stopwatch node that fired in the last second is not fired again (walking off and back on over it for an align
     *  must not restart the timer). */
    private static void fireStopwatch(Ap3Node node) {
        long nowMs = System.currentTimeMillis();
        if (nowMs - node.lastStopwatchFiredMs >= STOPWATCH_REFIRE_LOCK_MS) {
            node.lastStopwatchFiredMs = nowMs;
            toggleStopwatch(node);
        }
    }

    /** Whether an align that is active or queued shares its block with this stopwatch (killer560, 2026-11-10:
     *  "stopwatches shouldnt fire while align is working"). */
    private static boolean alignOver(Ap3Node sw) {
        if (activeNode != null && activeNode.type.isAlign() && overlaps(activeNode, sw)) {
            return true;
        }
        for (Ap3Node q : queue) {
            if (q.type.isAlign() && overlaps(q, sw)) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlaps(Ap3Node a, Ap3Node b) {
        return a.contains(new Vec3(b.x, b.y, b.z)) || b.contains(new Vec3(a.x, a.y, a.z));
    }

    /** Fires every held stopwatch whose align is done. */
    private static void releaseStopwatches() {
        for (int i = 0; i < swHeld.size(); ) {
            Ap3Node sw = swHeld.get(i);
            if (alignOver(sw)) {
                i++;
            } else {
                swHeld.remove(i);
                fireStopwatch(sw);
            }
        }
    }

    /** How long after a stopwatch node fires before it can fire again (killer560, 2026-10-22: one second). */
    static final long STOPWATCH_REFIRE_LOCK_MS = 1000L;

    /** First node starts it, the next prints the time (client-side only), the one after starts it again. */
    private static void toggleStopwatch(Ap3Node node) {
        long now = System.currentTimeMillis();
        if (stopwatchStartMs == 0L) {
            stopwatchStartMs = now;
            // Only the STARTING node's name counts (killer560: "it should only matter for the start one").
            stopwatchName = node == null ? null : node.name;
            chat(ModChat.text("Stopwatch " + (stopwatchName == null ? "" : stopwatchName + " ")), ModChat.good("started"));
        } else {
            lastStopwatchMs = now - stopwatchStartMs;
            stopwatchStartMs = 0L;
            stopwatchStoppedAtMs = now;
            String time = formatStopwatch(lastStopwatchMs);
            chat(ModChat.text("Stopwatch" + (stopwatchName == null ? "" : " " + stopwatchName) + ": "), ModChat.value(time));
            if (Ap3Config.getInstance().isStopwatchToParty()) {
                // "have the option to send in chat to my party my stopwatch s3 took :x"
                LocalPlayer p = Minecraft.getInstance().player;
                if (p != null) {
                    com.killer560.hub.util.OutgoingChat.command("pc " + (stopwatchName == null ? "Stopwatch" : stopwatchName) + " took " + time);
                }
            }
            stopwatchName = null;
        }
    }

    /** The name of the node that started the running stopwatch, or null. */
    private static String stopwatchName;

    public static String formatStopwatch(long ms) {
        return String.format(Locale.US, "%.3fs", ms / 1000.0);
    }

    /**
     * The held walk (WALK / RUN) when no node wrote its own input this tick. DISCRETE: the movement is exactly the
     * key combination the server is told, at the yaw it is told - W+A / W+D (45 Degree Strafe on) or W at the
     * locked server-side yaw, which is the walk's recorded direction once the lock has settled there (a curve of a
     * few degrees for the 2-4 ticks it takes); without the lock (mixins missing) the nearest of the eight key
     * directions at the camera yaw. Never the recorded direction as a fractional stick vector.
     */
    /**
     * Whether the held walk pushes (nearly) straight into the face of {@code pos} you're touching - within ~17 degrees,
     * i.e. less than 0.3 of the walk runs along the face. A walk that slides along the block (killer560, 2026-09-22:
     * "if I run into the side of the chest quickly just to align myself ... and then continue running parallel with
     * the base of the block, something like that doesn't stop all of my movement") is left alone.
     */
    private static boolean headOnInto(LocalPlayer player, BlockPos pos) {
        net.minecraft.world.phys.AABB me = player.getBoundingBox();
        net.minecraft.world.phys.AABB b = new net.minecraft.world.phys.AABB(pos);
        double gapX = Math.max(b.minX - me.maxX, me.minX - b.maxX);
        double gapZ = Math.max(b.minZ - me.maxZ, me.minZ - b.maxZ);
        double len = Math.sqrt(holdDir.x * holdDir.x + holdDir.z * holdDir.z);
        if (len < 1e-6) {
            return false;
        }
        double wx = holdDir.x / len;
        double wz = holdDir.z / len;
        boolean touchX = gapX > -0.01 && gapX < 0.06 && gapZ < 0.0; // against an X face
        boolean touchZ = gapZ > -0.01 && gapZ < 0.06 && gapX < 0.0; // against a Z face
        if (touchX) {
            boolean into = (b.minX >= me.maxX - 0.01) ? wx > 0 : wx < 0;
            return into && Math.abs(wz) < 0.3;
        }
        if (touchZ) {
            boolean into = (b.minZ >= me.maxZ - 0.01) ? wz > 0 : wz < 0;
            return into && Math.abs(wx) < 0.3;
        }
        return false;
    }

    private static void applyHold(LocalPlayer player) {
        if (driving || holdDir == null) {
            return;
        }
        if (blinkHoldPaused && activeNode != null && (activeNode.type == Ap3Node.Type.BLINK_CHARGE
                || activeNode.type == Ap3Node.Type.BLINK_RELEASE)) {
            clearMovement(); // a momentum-keeping charge waiting for Blink to bank: brake, the walk resumes after
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksRoute(Minecraft.getInstance()) && !(termAuraScreenOpen() && termAuraByFeature)) {
            // (A terminal Terminal Aura opened beside the walk is not the route's: the walk goes on under it, since an
            // aura never changes his movement - killer560 2026-11-16.)
            // A screen the node asked for is open (a TERMINAL's GUI, a close gate, the leap menu): the run is kept
            // but nothing moves under it - vanilla releases every key when a screen opens, and moving with a
            // container open is the inventory walk he declined. It carries on when the screen closes.
            clearMovement();
            return;
        }
        boolean ahead = placedBlocking && blockWatchPos != null && headOnInto(player, blockWatchPos);
        if (placedGraceTicks > 0 || ahead) {
            // A Block node's block is in the way (or just vanished from in front of you): no keys, like a player who
            // stops when they hit something - see placedBlocking. killer560 (2026-09-22): running into the placed chest
            // by hand never flagged; only AP3's walk, which kept holding W into it, did. (The grace counts down in
            // tickBlockWatch.)
            clearMovement();
            return;
        }
        if (walkLedgeGuard(player)) {
            return; // the walk would take him off a drop its route does not go down: it stopped there
        }
        if (!WALK_USES_SENT_YAW) {
            applyHoldRealYaw(player);
            return;
        }
        if (strafeLockedForHold()) {
            boolean diag = Ap3Config.getInstance().isStrafe45();
            float keyYaw = diag ? serverYaw - strafeSide * STRAFE_ANGLE : serverYaw;
            double r = Math.toRadians(keyYaw);
            writeMove(player, -Math.sin(r), Math.cos(r), holdSprint, diag);
            return;
        }
        float walkYaw = (float) Math.toDegrees(Math.atan2(-holdDir.x, holdDir.z));
        float rel = Mth.wrapDegrees(walkYaw - player.getYRot());
        int octant = Math.round(rel / 45f);
        double r = Math.toRadians(player.getYRot() + octant * 45f);
        writeMove(player, -Math.sin(r), Math.cos(r), holdSprint, (octant & 1) != 0);
    }

    /** The silent server-side yaw lock for walks: OFF. killer560's 2026-09-21 p3sim test - every walk under it was
     *  set back 3-3.5 blocks within half a second (and worse when he moved the mouse, which changed the camera frame
     *  the fractional stick vector was projected into). Hypixel corrected the same idea on aligns. */
    private static final boolean WALK_USES_SENT_YAW = false;

    /**
     * The held walk the way the align passed: the REAL yaw turns (bounded wrapped deltas on the live value, never an
     * assignment) until W+A / W+D - or W with 45 Degree Strafe off - points exactly along the walk, and the keys are
     * always one of the eight real combinations at that yaw with nothing fractional. Until the turn arrives (1-3
     * ticks) the nearest of the eight directions is used. Freeze View keeps his screen where it was and his mouse
     * steers only the view, so moving the crosshair can no longer bend the walk.
     */
    private static void applyHoldRealYaw(LocalPlayer player) {
        if (Float.isNaN(viewYaw) && freezeViewWanted()) {
            viewYaw = seenYaw(player);
        }
        if (applyAimedHold(player)) {
            return; // a Block / Boom owns the yaw this tick - keys chosen to stay on the walk line
        }
        if (com.killer560.hub.util.TurnFirst.anyTurnOut()) {
            // An aura (Lights Device, Lever Aura, Secret Aura...) has the body turned to something it is about to click.
            // Snapping back to the walk's yaw here undid that turn every tick, so the aura turned him again at the next
            // START - and the keys picked for the walk's yaw then moved him along the AURA's yaw: backwards at his nodes
            // 16/17 beside the Lights levers (killer560, 2026-10-26: "it makes me run backwards"). Leave the turn alone
            // and press the keys that go along the walk at the yaw he has; the aura gives the body back after its click.
            float steer = fallSteer(player, walkYawDeg());
            writeHeldKeysAt(player, player.getYRot(), Float.isNaN(steer) ? walkYawDeg() : steer);
            return;
        }
        snapToWalk(player);
    }

    /**
     * Turns the real yaw onto the held walk. SNAP, not a glide (killer560, 2026-09-21: "my head doesn't snap it is smooth
     * rotating, so the walk will be slightly off kilter every time. It should snap"): the whole wrapped delta in one tick,
     * added to the live yaw, so the very first key press already points exactly along the walk. Freeze View hides it.
     * On the tick a jump goes in, face the walk and hold W only (killer560, 2026-09-21: "the run needs to be readjusted
     * whenever falling/in the air, it always pulls the way of the strafe"): vanilla's sprint-jump boost pushes 0.2 along
     * the FACING, 45 degrees off the walk during a strafe. In the air it strafes again ("I want that movespeed buff"):
     * W+A moves at yaw - 45, W+D at yaw + 45, whichever is the shorter turn.
     */
    /** The most a use's look may sit off the walk and still be kept on a snap (PlaceRotationGuard nudges by 0.01 steps). */
    private static final float USE_LOOK_KEPT = 0.1f;

    private static float snapToWalk(LocalPlayer player) {
        float yaw = player.getYRot();
        float walkYaw = walkYawDeg();
        // On a jump tick the walk is steered onto real floor (jumpSteer); otherwise a fall is (fallSteer); keys follow it.
        float steer = wantJump ? jumpSteer(player, walkYaw) : fallSteer(player, walkYaw);
        if (!Float.isNaN(steer)) {
            walkYaw = steer;
        }
        float delta = Mth.wrapDegrees(walkFacing(yaw, walkYaw) - yaw);
        // His use went this tick at a look PlaceRotationGuard moved a few hundredths off the walk: the movement packet
        // must report that look (GrimAC BadPacketsJ), and so little moves a jump by under 0.001 blocks (ee3-rowfix-1125:
        // r34a's jump ticks under his right click drew BadPacketsJ x2 on both Grim configs). The keys still face the walk.
        if (Math.abs(delta) > 1e-4f && !(Math.abs(delta) <= USE_LOOK_KEPT
                && com.killer560.hub.util.PlaceRotationGuard.useSinceMove())) {
            player.setYRot(yaw + delta);
            RouteRotation.rebase();
        }
        writeHeldKeysAt(player, player.getYRot(), walkYaw);
        return player.getYRot();
    }

    /** Footprint offsets a landing is scored on: the body's corners, edge middles and center. */
    private static final double[] FOOT = {-0.29, -0.145, 0, 0.145, 0.29};
    private static final int FOOT_ALL = FOOT.length * FOOT.length;
    private static boolean fallSteerLogged;
    /** The walk-into-align aim held while that align's approach search runs (see fallSteer), the align it was taken for
     *  and the last tick it was used on: only an aim taken for this align on the tick before is held. */
    private static float toAlignAim = Float.NaN;
    private static Ap3Node toAlignNode;
    private static long toAlignTick = -2;

    /**
     * In the air on a held walk whose route drops to its next node: the move direction, within 30 degrees of the walk,
     * whose fall (vanilla's air physics: push, move, gravity 0.08 x 0.98, drag 0.91) lands with the most of his footprint
     * on a real floor at that node's height; NaN when the walk itself lands fully supported or nothing does better.
     * leverjump-strafe-1111: with 45 Degree Strafe he reached node 23's jump 0.1 blocks a tick faster (node 18's edge
     * jump came a tick sooner) and fell past the corner of node 24's platform into the lava; the platform there is not
     * the node's box, so the steer scores real collision floors, not the box or its center.
     */
    private static float fallSteer(LocalPlayer p, float walkYaw) {
        if (holdNode == null || chain == null || p.isInWater()) {
            return Float.NaN;
        }
        Ap3Node next = nextInChain(holdNode);
        if (p.onGround()) {
            fallSteerLogged = false;
            // A step below the next node's floor (a stair's low half beside the route's level): walk AT that node, so the move
            // runs into the step and climbs it. leverjump-strafe-1111: with Strafe he left node 29 0.8 blocks east of the
            // recorded line, came down on the low half of the stairs beside node 30's floor, and node 29's own yaw led along
            // that half until it ended over the lava. (Aiming at every next node broke the walks around the walls before
            // node 24, and at the next node whenever the floor ahead thins walked him into the first wall: only the step.)
            // Only while he stands more than a step BELOW his own node's level (he fell off it): node 19's walk climbs the
            // stairs to node 20 on the recorded line, and aiming at node 20 there moved Strafe OFF's node 24 jump 0.2 blocks,
            // short of node 25.
            // The walk into an align point (node 31 to the align at 32) also aims at it: with Strafe he landed 1.9 blocks past
            // node 31, and node 31's own yaw from there ran off the floor's side beside the align.
            if (next == null) {
                return Float.NaN;
            }
            double up = next.y - p.getY();
            boolean step = up >= 0.05 && up <= 0.6 && p.getY() < holdNode.y - 0.6;
            boolean toAlign = next.type.isAlign() && Math.abs(up) <= 0.6
                    && Math.hypot(next.x - p.getX(), next.z - p.getZ()) > 0.5
                    && supportedAt(p, next.x, p.getY(), next.z, p.getY()) && !hazardAt(p, next.x, p.getY(), next.z);
            if (!step && !toAlign) {
                return Float.NaN;
            }
            // While the approach-tick search for that Fast Align runs (preSteerFires, a slice a tick on a state predicted
            // with this yaw), keep the aim it started with: re-aiming every tick changed the yaw, restarted the search
            // each tick, and AP3-driven approaches lost the steered tick (align12-remerge-1117: 0 of 10 steered, 2-4 ticks).
            // Only an aim taken for THIS align on the tick before: the search starts on the first tick in reach, and holding
            // whatever aim was left from an earlier walk there turned r35b's run 56 degrees off at plan t79 into the pit
            // (ee3-r35b-earlydig-1125: a stale 100.05 where the align lay at 155.95).
            if (toAlign && next == preNode && next == toAlignNode && toAlignTick >= tickCounter - 1
                    && preSliceTick >= tickCounter - 1) {
                toAlignTick = tickCounter;
                return toAlignAim;
            }
            toAlignAim = (float) Math.toDegrees(Math.atan2(p.getX() - next.x, next.z - p.getZ()));
            toAlignNode = next;
            toAlignTick = tickCounter;
            return toAlignAim;
        }
        if (next == null || next.y > p.getY() - 1.0) {
            return Float.NaN;
        }
        return bestSteer(p, walkYaw, next, false);
    }

    /**
     * The jump tick of a held walk whose route drops to its next node: the facing (vanilla's sprint-jump boost, 0.2 a tick,
     * goes along it, ten times what air control can add later) within 30 degrees of the walk whose fall lands with the
     * most of his footprint on that node's floor. leverjump-strafe-1111: with 45 Degree Strafe he reached node 23's jump
     * still carrying -0.28 b/t across the walk, and no air steer could reach node 24's platform from there.
     */
    private static float jumpSteer(LocalPlayer p, float walkYaw) {
        if (!p.onGround() || holdNode == null || chain == null || p.isInWater()) {
            return Float.NaN;
        }
        Ap3Node next = nextInChain(holdNode);
        if (next == null || next.y > p.getY() - 1.0) {
            return Float.NaN;
        }
        return bestSteer(p, walkYaw, next, true);
    }

    private static float bestSteer(LocalPlayer p, float walkYaw, Ap3Node next, boolean jump) {
        int base = fallScore(p, walkYaw, walkYaw, jump, next.y);
        if (base == FOOT_ALL) {
            return Float.NaN;
        }
        int best = base;
        float bestD = 0;
        // The jump's facing up to 60 degrees off the walk: its 0.2 boost is what can take out a sideways speed he carries in
        // from the node before (node 23's walk left him -0.8 b/t across node 24's jump). In the air only 30: the keys follow it.
        for (int i = 1; i <= (jump ? 24 : 12) && best < FOOT_ALL; i++) {
            for (int s = -1; s <= 1; s += 2) {
                float d = s * i * 2.5f;
                int sc = fallScore(p, walkYaw + d, jump ? walkYaw : walkYaw + d, jump, next.y);
                if (sc > best) {
                    best = sc;
                    bestD = d;
                }
            }
        }
        if (bestD == 0) {
            return Float.NaN;
        }
        if (jump || !fallSteerLogged) {
            fallSteerLogged = true;
            LOGGER.info("[AP3] held walk: the {} onto #{} lands {}/{} on its floor along the walk - steering {} degrees ({}/{})",
                    jump ? "jump" : "fall", number(next), base, FOOT_ALL, String.format(Locale.US, "%.1f", bestD), best, FOOT_ALL);
        }
        return walkYaw + bestD;
    }

    /** How many footprint points of the landing at {@code floorY} have a floor, falling with a constant push at {@code moveYaw}. */
    private static int fallScore(LocalPlayer p, float faceYaw, float moveYaw, boolean jump, double floorY) {
        Vec3 v = p.getDeltaMovement();
        double x = p.getX(), y = p.getY(), z = p.getZ(), vx = v.x, vy = v.y, vz = v.z;
        if (jump) { // Player.jumpFromGround (0.42, the sprint boost along the facing), then one ground tick of W at the facing
            double f = Math.toRadians(faceYaw), fx = -Math.sin(f), fz = Math.cos(f);
            double boost = p.isSprinting() ? 0.2 : 0.0;
            double g = Ap3AlignMath.groundSpeed((float) p.getSpeed(), blockFriction(p));
            float fr = Ap3AlignMath.frictionMultiplier(blockFriction(p), true);
            vx += fx * (boost + g);
            vz += fz * (boost + g);
            x += vx;
            y += 0.42;
            z += vz;
            vy = (0.42 - 0.08) * 0.98;
            vx *= fr;
            vz *= fr;
        }
        // The walk's sprint, not this tick's: an aura's turn can drop it for a tick or two, and the rest of the fall sprints.
        double a = holdSprint ? Ap3AlignMath.AIR_SPEED_SPRINTING : Ap3AlignMath.AIR_SPEED;
        double r = Math.toRadians(moveYaw), ux = -Math.sin(r) * a, uz = Math.cos(r) * a;
        for (int t = 0; t < 60; t++) {
            vx += ux;
            vz += uz;
            if (vy < 0 && y + vy <= floorY) {
                break; // vanilla moves Y first: he lands on (or falls past) the floor at the x/z he starts this tick at
            }
            x += vx;
            y += vy;
            z += vz;
            vy = (vy - 0.08) * 0.98;
            vx *= Ap3AlignMath.FRICTION_SCALE;
            vz *= Ap3AlignMath.FRICTION_SCALE;
        }
        return support(p, x, z, floorY - 0.6, floorY + 0.1);
    }

    /** How many footprint points at x/z have a block between heights {@code lo} and {@code hi}. */
    private static int support(LocalPlayer p, double x, double z, double lo, double hi) {
        int n = 0;
        for (double ox : FOOT) {
            for (double oz : FOOT) {
                if (!p.level().noCollision(p, new net.minecraft.world.phys.AABB(x + ox - 0.01, lo, z + oz - 0.01, x + ox + 0.01, hi, z + oz + 0.01))) {
                    n++;
                }
            }
        }
        return n;
    }

    /** The held walk's keys: the real key combination nearest the walk at {@code yaw} (the body's), remembered so the
     *  input hook can tell when the body was turned after they were picked ({@link #beforeInputInstall}). */
    private static void writeHeldKeysAt(LocalPlayer player, float yaw) {
        writeHeldKeysAt(player, yaw, walkYawDeg());
    }

    private static void writeHeldKeysAt(LocalPlayer player, float yaw, float moveYaw) {
        double mr = Math.toRadians(moveYaw);
        int[] key = nearestKey8(-Math.sin(mr), Math.cos(mr), yaw);
        boolean sprint = holdSprint && key[0] > 0 && !player.isInWater();
        writeDiscrete(player, key[0], key[1], false, sprint, yaw, modelFor(player, false), lastSneakSent);
        heldKeysYaw = yaw;
        heldKeysValid = true;
    }

    /**
     * For {@code util/TurnFirst.registerYawConstraint}: while a held walk drives (and nothing of AP3's own is aiming or
     * aligning - those own the body outright), the yaws at which one of the eight key combinations walks exactly along
     * the walk, fastest first (W+A, W+D, W keep the sprint). An aura turning him to one of these for a click leaves the
     * path unchanged: the walk re-picks that combination for the turned yaw (beforeInputInstall / applyHoldRealYaw).
     * Null = no constraint.
     */
    public static float[] walkKeyedYaws() {
        if (!isRunning() || holdDir == null || aiming || aimLock || actNode != null || isInputOverridden() || activeNode != null && activeNode.type.ownsMovement()) {
            return null;
        }
        float walkYaw = (float) Math.toDegrees(Math.atan2(-holdDir.x, holdDir.z));
        if (wantJump) {
            // A jump goes in this tick: the sprint-jump boost (0.2) goes along the FACING, so only W at the walk's own yaw
            // keeps the path (ap3holddig-1110: his dig turned to the W+D yaw on the jump tick threw him 0.15 blocks aside).
            return new float[]{walkYaw};
        }
        // Only the combinations the walk itself uses: one without W drops the sprint (testkit 1027-boss-ap3-lights-path,
        // 0.65 blocks off with D allowed), and W+A / W+D push 2% harder than W alone (input 1.00 against 0.98), so a dig
        // held on the W+D yaw for ten ticks put him 0.07 ahead and he missed the step before the lava (ap3holddig-1110).
        // None of these meets the target this tick: the click waits for one that does.
        if (!Ap3Config.getInstance().isStrafe45()) {
            return new float[]{walkYaw};
        }
        return new float[]{walkYaw - AIM_KEYS[0][2], walkYaw - AIM_KEYS[1][2]};
    }

    /** The yaw the held walk faces for a body at {@code yaw}: the walk on a jump tick, else (45 Degree Strafe) its W+A / W+D yaw nearer. */
    private static float walkFacing(float yaw) {
        return walkFacing(yaw, walkYawDeg());
    }

    private static float walkFacing(float yaw, float target) {
        if (Ap3Config.getInstance().isStrafe45() && !wantJump) {
            float wa = target + 45f, wd = target - 45f;
            target = Math.abs(Mth.wrapDegrees(wa - yaw)) <= Math.abs(Mth.wrapDegrees(wd - yaw)) ? wa : wd;
        }
        return target;
    }

    /**
     * For {@code util/TurnFirst.registerHandBack}: where an aura's hand-back puts the body while a held walk drives, the
     * walk's facing as END would snap it (an armed Boom / Use still lets the walk face; AP3's own aim or align does not).
     */
    public static Float handBackYaw(Float from) {
        if (!isRunning() || holdDir == null || aiming || aimLock || isInputOverridden() || activeNode != null && activeNode.type.ownsMovement()) {
            return Float.NaN;
        }
        return walkFacing(from);
    }

    /** The yaw the held walk's keys were picked at this tick; valid only while {@link #heldKeysValid}. */
    private static float heldKeysYaw;
    private static boolean heldKeysValid;

    /**
     * From {@code mixin/Ap3InputMixin}, inside the player's own tick, just before AP3's keys are installed: the keys of a
     * held walk were picked at END of the last tick against the body's yaw then. A feature that turns the body at START
     * (an aura's turn-first) changes the yaw the move is made at, and the same keys then push somewhere else - straight
     * backwards when the turn is about 180 degrees (the 2026-10-26 nodes 16/17 report, traced to Lights Device). Re-pick
     * them at the yaw the move will really use, so he always moves along the walk; the record the server sees is those
     * real keys at that real yaw.
     */
    public static void beforeInputInstall() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (aimLock && holdDir != null && player != null && Math.abs(player.getYRot() - aimKeysYaw) > 1e-4f
                && (aimNode == activeNode || aimNode == actNode) && aimKey != null) {
            // His dig was let go ahead of the aimed act and turned the body to his view: the aim's keys pushed 50 degrees
            // off the walk for that tick, and in the fall after boom #26 the 0.1 blocks it put on him missed the corner the
            // route slides past and took him into the lava (ap3holddig-1110, every same-dig run). The walk's keys at that yaw.
            writeHeldKeysAt(player, player.getYRot());
            aimKeysYaw = player.getYRot();
        }
        if (!heldKeysValid || holdDir == null || aimLock) {
            bendPX = bendPZ = bendVX = bendVZ = 0;
            return;
        }
        if (player == null) {
            return;
        }
        if (bendDir != holdDir) {
            // A new walk starts where its node fired him, which his position decides: being behind along the old walk
            // only fires it later, so that part of the bend is not an offset of the new walk - only the old side one is
            // (ap3holddig-1110: carried over, a dig's 0.3 blocks of lag read as 0.3 sideways and steered 30 degrees off).
            if (bendDir != null) {
                double along = bendPX * bendDir.x + bendPZ * bendDir.z;
                bendPX -= along * bendDir.x;
                bendPZ -= along * bendDir.z;
            }
            bendDir = holdDir;
        }
        float yaw = player.getYRot();
        boolean ground = player.onGround();
        double push = ground ? player.getSpeed() : player.isSprinting() ? Ap3AlignMath.AIR_SPEED_SPRINTING : Ap3AlignMath.AIR_SPEED;
        double friction = ground ? 0.6 * Ap3AlignMath.FRICTION_SCALE : Ap3AlignMath.FRICTION_SCALE;
        boolean digTurn = com.killer560.hub.util.HandDigAim.turnedThisTick() || com.killer560.hub.modules.Modules.installed("dungeonextras")
                && com.killer560.hub.dungeonextras.BreakerAim.turnedThisTick();
        // A jump under an aura's turn made on an EARLIER tick: the keys were already re-picked at the turned yaw, so the
        // yaw looks unchanged here, but the sprint-jump boost would still follow it (leverjump-1111: Lever Aura turned
        // him at tick 274, flicked at 275 as node 23's jump went, and the jump at yaw 88.7 put him in the lava).
        boolean jumpUnderTurn = wantJump && !digTurn && com.killer560.hub.util.TurnFirst.anyTurnOut()
                && Math.abs(Mth.wrapDegrees(walkYawDeg() - yaw)) > 1e-4f;
        // Compared wrapped: a server correction hands the same look back 360 degrees away (228.5 -> -131.5), which is no turn.
        if (Math.abs(Mth.wrapDegrees(yaw - heldKeysYaw)) < 1e-4f && !jumpUnderTurn) {
            steerOutDigBend(player, yaw, push, friction);
            return;
        }
        float was = heldKeysYaw;
        boolean snapped = false; // snapToWalk wrote the (steered) keys itself
        if (wantJump && !digTurn) {
            // A jump goes in this tick under an aura's turn (or its hand-back): face the walk for it as applyHoldRealYaw
            // does on a jump tick, or the sprint-jump boost goes along the aura's yaw and throws the route off (leverap3-1109:
            // a lever turn on the platform jump put him in the lava). The aura's click misses this look and turns again.
            yaw = snapToWalk(player);
            snapped = true;
        } else if (!digTurn && !com.killer560.hub.util.TurnFirst.anyTurnOut()
                && !ActionGate.hisUseGoesThisTick(Minecraft.getInstance()) && !useWentThisTick()) {
            // An aura's hand-back: it puts back the yaw from before its turn, which is the OLD walk's when a node changed the
            // walk under the turn, and the keys re-picked there lost W and the sprint on that tick (ap3holddig-1110: Lever
            // Aura's 2-tick dwell put the hand-back on the landing tick before the 110.5 walk, 0.2 blocks off at boom #26 and
            // into the lava, every time). With no turn out the body is the walk's again: face it now, as END would.
            yaw = snapToWalk(player);
            snapped = true;
        }
        if (!snapped) {
            writeHeldKeysAt(player, yaw);
        }
        // Any foreign turn bends the walk: the keys re-picked at the turned yaw push off the walk by up to 22.5 degrees
        // (eight key directions), and his dig's look can do more. Count the sideways push it adds against the walk itself
        // (never against the last tick's keys: on a tick the walk changes direction they are the old walk, and the bend
        // counted was the turn of the route) - and on a jump tick the sprint-jump boost along the turned facing - so later
        // ticks steer it back out (ap3holddig-1110: a Lever Aura turn's keys bent the walk 10-12 degrees, and 0.1 blocks
        // off at the boom put about 4 runs in 10 into the lava before EE3).
        double[] now = moveDir(yaw);
        double hl = Math.hypot(holdDir.x, holdDir.z);
        double ax = push * (now[0] - holdDir.x / hl), az = push * (now[1] - holdDir.z / hl);
        if (wantJump && player.isSprinting()) {
            double w = Math.toRadians(walkYawDeg()), f = Math.toRadians(yaw);
            ax += 0.2 * (-Math.sin(f) + Math.sin(w));
            az += 0.2 * (Math.cos(f) - Math.cos(w));
        }
        bendStep(ax, az, friction);
        if (++turnLogs <= 40) { // a held dig turns the body every tick
            LOGGER.info("[AP3] held walk: the body was turned from {} to {} before the move (another feature's turn) - keys"
                            + " re-picked for that yaw: {}{}{}{}{}",
                    String.format(Locale.US, "%.2f", was), String.format(Locale.US, "%.2f", yaw),
                    wantForward ? "W" : "", wantBackward ? "S" : "", wantLeft ? "A" : "", wantRight ? "D" : "", ground ? "" : " (in the air)");
        }
    }

    /**
     * Where his dig turns have put the held walk against the walk without them: position and velocity difference (blocks),
     * carried with vanilla's own per-tick physics (push, move, friction), so later ticks can steer it back out.
     */
    private static double bendPX, bendPZ, bendVX, bendVZ;
    /** The walk the bend above is counted against (a node's {@code dir()}, a new object each time a walk starts). */
    private static Vec3 bendDir;
    /** The most a steering tick turns the body off the walk (W stays held, so the sprint is kept). */
    private static final double STEER_MAX_SIN = Math.sin(Math.toRadians(30));

    /** One tick of the difference: this tick's extra push, the move, then friction (LivingEntity.travelInAir's order). */
    private static void bendStep(double ax, double az, double friction) {
        if (bendPX == 0 && bendPZ == 0 && ax == 0 && az == 0) {
            return;
        }
        bendVX += ax;
        bendVZ += az;
        bendPX += bendVX;
        bendPZ += bendVZ;
        bendVX *= friction;
        bendVZ *= friction;
    }

    private static float walkYawDeg() {
        return (float) Math.toDegrees(Math.atan2(-holdDir.x, holdDir.z));
    }

    /** The unit direction this tick's held keys push at body yaw {@code yawDeg} (vanilla's input vector, normalized). */
    private static double[] moveDir(float yawDeg) {
        double x = (wantLeft ? 1 : 0) - (wantRight ? 1 : 0), z = (wantForward ? 1 : 0) - (wantBackward ? 1 : 0);
        double len = Math.hypot(x, z);
        if (len < 1e-6) {
            return new double[]{0, 0};
        }
        double r = Math.toRadians(yawDeg), sin = Math.sin(r), cos = Math.cos(r);
        return new double[]{(x * cos - z * sin) / len, (z * cos + x * sin) / len};
    }

    /**
     * A tick nothing else turns the body: while his dig turns have put the held walk off to the side, turn the body (keys
     * kept, so the push turns with it, at most 30 degrees) by what cancels the side offset it will end with - the
     * open-loop walk then ends where it would have without the digs (ap3digrot-1109). Never on a jump tick, a tick his dig
     * or use goes (the movement packet's look is theirs) or while another feature's turn is out.
     */
    private static void steerOutDigBend(LocalPlayer player, float yaw, double push, double friction) {
        if (bendPX == 0 && bendPZ == 0) {
            return;
        }
        double w = Math.toRadians(walkYawDeg()), nx = -Math.cos(w), nz = -Math.sin(w); // d(direction)/d(yaw)
        double side = bendPX * nx + bendPZ * nz, sideV = bendVX * nx + bendVZ * nz;
        if (Math.abs(side) < 0.001 && Math.abs(sideV) < 0.0005) { // 0.01 left runs 0.01-0.02 off at the boom (ap3holddig-1110)
            bendPX = bendPZ = bendVX = bendVZ = 0;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (wantJump || push <= 0 || com.killer560.hub.util.HandDigAim.digThisTick() || com.killer560.hub.util.TurnFirst.anyTurnOut()
                || com.killer560.hub.util.TurnFirst.bodyOwned() || ActionGate.hisUseGoesThisTick(mc) || useWentThisTick()) {
            bendStep(0, 0, friction);
            return;
        }
        // The side offset it ends with as it is: side + sideV*f/(1-f); a push a now ends a/(1-f) further.
        double want = -(side * (1 - friction) + sideV * friction);
        double[] before = moveDir(yaw);
        float turned = yaw + (float) Math.toDegrees(Math.asin(Mth.clamp(want / push, -STEER_MAX_SIN, STEER_MAX_SIN)));
        player.setYRot(turned);
        RouteRotation.rebase();
        double[] after = moveDir(turned);
        bendStep(push * (after[0] - before[0]), push * (after[1] - before[1]), friction);
        if (++steerLogs <= 40) {
            LOGGER.info("[AP3] held walk: steering a bend back out - body {} -> {} (side {} blocks, {} a tick)",
                    String.format(Locale.US, "%.2f", yaw), String.format(Locale.US, "%.2f", turned),
                    String.format(Locale.US, "%.3f", side), String.format(Locale.US, "%.3f", sideV));
        }
    }

    /** Held-walk log lines this run (turn re-picks, steering), capped at 40 each; reset in stop(). */
    private static int steerLogs;
    private static int turnLogs;

    /** A use already went out this tick, ahead of its movement packet (a use from START, outside his keys): a look
     *  change in that packet is GrimAC BadPacketsJ (ap3holddig-1110: 12 in a run with a use every tick). */
    private static boolean useWentThisTick() {
        String o = com.killer560.hub.util.HotbarSelect.orderConflict();
        return o != null && o.startsWith("use_item");
    }

    /**
     * Whether AP3 is steering the body's rotation itself right now, so another feature must not turn it
     * ({@code util/TurnFirst.registerBodyOwner}): an align (active, or queued and already holding the keys) plans every
     * press against the body's yaw, and an aimed Boom / Use / Block must keep its look until its use has gone out. A
     * held walk does NOT own it - an aura may turn him for a click mid-run; the walk yields (see applyHoldRealYaw).
     */
    /**
     * His own dig needs the body this tick ({@code util/HandDigAim}, ap3digrot-1109): an aimed node lets it go - its act,
     * if armed for this tick's movement packet, waits a tick (START aims again from the body HandDigAim gives back) - but
     * an align, or an act already sent this tick (its packets carry this tick's look), never does.
     */
    public static boolean yieldBodyToHand() {
        if (!isRunning()) return true;
        if (isInputOverridden() || actSentTick == tickCounter || holdsHisHand()) return false;
        if (actPending) {
            actPending = false;
            actPendingHit = null;
            handWaited = true;
            LOGGER.info("[AP3] his own dig takes this tick's look - {} #{} waits a tick", actNode == null ? "act" : actNode.type,
                    actNode == null ? 0 : number(actNode));
        }
        return true;
    }

    private static long actSentTick = -1L;

    public static boolean ownsBodyRotation() {
        if (!isRunning()) {
            return false;
        }
        if (actNode != null || aiming || aimLock) {
            return true;
        }
        if (isInputOverridden()) {
            return true; // an align, active or queued
        }
        if (activeNode != null) {
            return switch (activeNode.type) {
                case BOOM -> step != Step.CONFIRM;
                case BLOCK, USE, LOOK -> true;
                default -> false;
            };
        }
        return false;
    }

    /**
     * Writes the analog input that moves the player along the WORLD vector {@code (wx, wz)} at the LIVE camera yaw,
     * without touching the camera. The yaw is read, never written.
     * <p>
     * What "walk at the 45 degree angle that gets the approximately 2% speed boost" really is in 26.1.2, read from
     * the game's own bytecode (javap on the 26.1.2 jar, {@code LocalPlayer.modifyInput}): the key-derived
     * {@code moveVector} is normalized, scaled by 0.98, then passed through {@code modifyInputSpeedForSquareMovement}
     * = {@code unit * min(length * distanceToUnitSquare(unit), 1)}, where the unit-square distance is 1 for a
     * straight input and sqrt(2) for a 45-degree one. So a plain W press ends at 0.98 and a W+A press at
     * min(0.98 * 1.414, 1) = 1.00 - the ~2%. Since this class writes the vector itself, the length it writes decides
     * which of those the player gets, for ANY travel direction and with the camera left alone:
     * <ul>
     * <li>45 Degree Strafe ON: length 1/0.98, so the mapping lands on 1.00 - exactly the real W+A speed the server
     * expects from the W+A / W+D record it is sent.</li>
     * <li>OFF: length 1/d for this direction's own unit-square distance d, so the mapping lands on 0.98 - exactly
     * the plain-W speed the server expects from the W record, even when the direction happens to be off-axis
     * relative to the camera.</li>
     * </ul>
     * The 8-way {@code Input} record the server sees is the nearest real key combination for the direction against
     * the yaw the server receives (see {@link #writeKeys}). Sprinting can only start with a forward component
     * ({@code ClientInput.hasForwardImpulse}: {@code y > 1e-5}); while the server-side yaw is locked the
     * {@code Ap3StrafeImpulseMixin} supplies that, so a walk sprints whatever the camera does.
     */
    private static void writeMove(LocalPlayer player, double wx, double wz, boolean sprint, boolean diagonalKey) {
        double h = Math.sqrt(wx * wx + wz * wz);
        if (h < 1e-4) {
            clearMovement();
            return;
        }
        double ux = wx / h;
        double uz = wz / h;
        double mag = 1.0;
        // The analog vector is ALWAYS camera-relative: LivingEntity.travel turns it back into the world through the
        // live yaw, so this is what makes the movement go the recorded way whatever the camera does.
        double yr = Math.toRadians(player.getYRot());
        double fx = -Math.sin(yr);
        double fz = Math.cos(yr);
        double lx = Math.cos(yr);
        double lz = Math.sin(yr);
        double fwd = ux * fx + uz * fz;
        double lft = ux * lx + uz * lz;
        double ax = Math.abs(lft);
        double ay = Math.abs(fwd);
        double ratio = ay > ax ? (ay == 0 ? 0 : ax / ay) : (ax == 0 ? 0 : ay / ax);
        double unitSquare = Math.sqrt(1.0 + ratio * ratio);
        boolean locked = strafeLockedForHold();
        // The speed is the one the key combination the server sees really gets: a diagonal (W+A / W+D) maps to
        // 1.00, a straight key (W) to 0.98 - vanilla's own square mapping, reproduced for the rotated vector.
        double scale = diagonalKey ? 1.0 / VANILLA_INPUT_SCALE : 1.0 / unitSquare;
        scale *= mag;
        moveX = (float) (lft * scale);
        moveY = (float) (fwd * scale);
        driveX = ux;
        driveZ = uz;
        // The key record the SERVER sees is relative to the yaw the server receives: the camera yaw normally, the
        // strafe yaw while locked (W+A / W+D). Vanilla can only sprint with a forward component, so an unlocked
        // walk whose direction is behind the camera walks; a locked one sprints (Ap3StrafeImpulseMixin).
        boolean sprintOk = sprint && !player.isInWater() && (locked ? sprintMixinApplied || fwd > 0.05 : fwd > 0.05);
        writeKeys(locked ? serverYaw : player.getYRot(), sprintOk);
        driving = true;
    }

    /** The 8-way key record for the current drive direction against {@code yaw} (what the server is told). */
    private static void writeKeys(float yaw, boolean sprint) {
        double yr = Math.toRadians(yaw);
        double fwd = driveX * -Math.sin(yr) + driveZ * Math.cos(yr);
        double lft = driveX * Math.cos(yr) + driveZ * Math.sin(yr);
        wantForward = fwd > KEY_THRESHOLD;
        wantBackward = fwd < -KEY_THRESHOLD;
        wantLeft = lft > KEY_THRESHOLD;
        wantRight = lft < -KEY_THRESHOLD;
        wantSprint = sprint;
    }

    private static void clearMovement() {
        lastSneakSent = wantSneak;
        heldKeysValid = false;
        driving = false;
        moveX = 0f;
        moveY = 0f;
        wantForward = wantBackward = wantLeft = wantRight = wantSneak = wantSprint = false;
        wantJump = false;
    }

    // ------------------------------------------------------------------------------------------- server-side yaw lock

    /**
     * Every client tick, AFTER the executor has decided this tick's movement ({@link Ap3Feature} calls it last,
     * whether or not the executor itself ran - a glide has to finish even after AP3 is turned off or the boss is
     * left). Three states:
     * <ol>
     * <li>a held walk is driving: lock (seed {@link #serverYaw} from the live yaw and, with 45 Degree Strafe on,
     *     pick the side - +45 (W+A) or -45 (W+D) - that is the shorter turn from where the server-side yaw is now),
     *     then step the server-side yaw toward the walk direction +-45 (toggle on) or the walk direction itself
     *     (toggle off) by a bounded wrapped delta, and re-derive the key record against it;</li>
     * <li>the hold ended (any other node, a stop, his hands): glide the server-side yaw back onto the live camera
     *     yaw the same way, chasing it if he keeps turning, and let go once within {@value #STRAFE_DONE} degrees;</li>
     * <li>no lock: nothing - the camera yaw goes out untouched.</li>
     * </ol>
     * Both mixins must have reported in (the sendPosition swap is what makes the key record coherent); the
     * no-mixin fallback path never locks. Rotation 360 rule: the only assignment to {@link #serverYaw} that is not
     * {@code serverYaw += delta} is the seed from {@code player.getYRot()}, itself the running value.
     */
    static void tickStrafe(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            releaseStrafeNow();
            return;
        }
        if (strafeLock && activeNode != null && activeNode.type.isAlign()) {
            if (Ap3Config.getInstance().getAlignMethod() == Ap3Config.AlignMethod.SENT_YAW) {
                // The Sent-Yaw Planner steers the sent yaw itself (driveDiscrete) - no glide, no release, until it ends.
                return;
            }
            // The other methods wait for the sent yaw to be the camera again: glide back faster (0.8 of what is left
            // a tick, still capped) so the wait is 2-3 ticks.
            strafeSmoothing = 0.8f;
        }
        boolean wanted = WALK_USES_SENT_YAW && holdDir != null && driving && mixinApplied && rotationMixinApplied;
        boolean strafe45 = Ap3Config.getInstance().isStrafe45();
        if (wanted) {
            if (!strafeLock || strafeReturning) {
                if (!strafeLock) {
                    serverYaw = player.getYRot();
                    strafeSmoothing = 0.5f + (float) (Math.random() * 0.2);
                }
                strafeLock = true;
                strafeReturning = false;
                strafeHold = null;
                lookHeld = false; // a walk's explicit yaw supersedes a finished LOOK's client-only hold
            }
            serverYawO = serverYaw;
            float walkYaw = (float) Math.toDegrees(Math.atan2(-holdDir.x, holdDir.z));
            if (strafeHold != holdDir) {
                strafeHold = holdDir;
                float toA = Math.abs(Mth.wrapDegrees(walkYaw + STRAFE_ANGLE - serverYaw));
                float toD = Math.abs(Mth.wrapDegrees(walkYaw - STRAFE_ANGLE - serverYaw));
                strafeSide = toA <= toD ? 1 : -1;
            }
            // ON: the strafe angle, so the record derived below is W plus A or D once there ("always pressing w and
            // some other movement key"). OFF: the walk direction itself, so the record is W alone.
            stepServerYaw(walkYaw + (strafe45 ? strafeSide * STRAFE_ANGLE : 0f));
            // The movement AND the key record have to be the keys at the yaw that goes out with them: rewrite the
            // hold against the stepped value (applyHold ran earlier this tick against last tick's yaw).
            driving = false;
            applyHold(player);
            return;
        }
        if (!strafeLock) {
            return;
        }
        if (!strafeReturning) {
            strafeReturning = true;
            strafeHold = null;
        }
        serverYawO = serverYaw;
        float cameraYaw = player.getYRot();
        stepServerYaw(cameraYaw);
        if (Math.abs(Mth.wrapDegrees(cameraYaw - serverYaw)) <= STRAFE_DONE) {
            // Within half a degree of the camera: the next packet carries the camera yaw itself, a step no bigger
            // than that. Not a snap - and not an assignment of a wrapped value to anything.
            releaseStrafeNow();
        }
    }

    /** One bounded step of the running server-side yaw toward {@code target} (the target is DATA; only its wrapped
     *  delta from the running value is ever used). */
    private static void stepServerYaw(float target) {
        float delta = Mth.wrapDegrees(target - serverYaw);
        float step = Math.abs(delta) <= STRAFE_DONE ? delta
                : Mth.clamp(delta * strafeSmoothing, -STRAFE_MAX_STEP, STRAFE_MAX_STEP);
        serverYaw += step;
    }

    /** Drops the lock at once: the next packet carries the live camera yaw. Only for the moments the server has
     *  just set our rotation itself (a teleport) or there is no player to speak of. */
    private static void releaseStrafeNow() {
        strafeLock = false;
        strafeReturning = false;
        strafeHold = null;
    }

    /** Without the input mixin (config not loaded) hold the key mappings instead, the way AutoWalker does. Only the
     *  8-way approximation survives on this path - analog direction and the diagonal-walk setting do not. */
    private static void applyFallbackKeys(Minecraft client) {
        if (mixinApplied) {
            return;
        }
        boolean any = driving || wantSneak || wantJump;
        if (!any) {
            // Idle: the mappings are the player's own - only let go of what WE were holding, never write them.
            if (fallbackKeysHeld) {
                releaseKeys();
            }
            return;
        }
        HeldKeys.set(client, wantForward, wantBackward, wantLeft, wantRight, wantJump, wantSneak, wantSprint);
        fallbackKeysHeld = true;
    }

    private static void releaseKeys() {
        clearMovement();
        if (!fallbackKeysHeld) {
            return;
        }
        fallbackKeysHeld = false;
        Minecraft client = Minecraft.getInstance();
        HeldKeys.releaseAll(client);
    }

    /**
     * Without the input mixin the executor drives by holding the key MAPPINGS, which means {@code KeyMapping.isDown()}
     * reports the bot's own state and the player's real keypresses become invisible (the Auto Routes 2026-09-16
     * review bug). Poll the physical keys through GLFW via {@code KeyMappingKeyAccessor} instead, and warn once
     * that the fallback is in use - a walk that cannot be stopped is the worst failure this feature has.
     */
    private static boolean userPressedMovementKeyInFallback(Minecraft client) {
        if (mixinApplied || !fallbackKeysHeld) {
            return false;
        }
        if (!warnedFallback) {
            warnedFallback = true;
            LOGGER.warn("[AP3] Input mixin did not apply - driving with key mappings instead (8-way only). "
                    + "Movement keys are polled directly so you can still stop it.");
        }
        return physicalMovementKeyDown(client);
    }

    /** Whether any movement key (WASD / jump) is physically down right now - GLFW state, so it is the player's own
     *  hand on both input paths. */
    private static boolean physicalMovementKeyDown(Minecraft client) {
        var options = client.options;
        var window = client.getWindow();
        return rawDown(window, options.keyUp) || rawDown(window, options.keyDown)
                || rawDown(window, options.keyLeft) || rawDown(window, options.keyRight)
                || rawDown(window, options.keyJump);
    }

    private static boolean rawDown(com.mojang.blaze3d.platform.Window window, net.minecraft.client.KeyMapping mapping) {
        try {
            com.mojang.blaze3d.platform.InputConstants.Key key =
                    ((com.killer560.hub.util.mixin.KeyMappingKeyAccessor) (Object) mapping).killer560smod$getKey();
            if (!com.killer560.hub.compat.McInput.isKeyboard(key)) {
                return false;
            }
            return com.killer560.hub.compat.McInput.isNativeKeyDown(window, key.getValue());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Edge-triggered poll of the physical left mouse button. Clicks inside a GUI (a terminal being solved) are
     *  the player working, not an override, so a screen being open masks them. */
    private static void pollClick(Minecraft client) {
        boolean down = leftButtonDown(client);
        if (down && !leftWasDown && McCompat.screen(client) == null) {
            clickLatch = true;
        }
        leftWasDown = down;
    }

    private static boolean leftButtonDown(Minecraft client) {
        try {
            var window = client.getWindow();
            return window != null && com.killer560.hub.compat.McInput.isStoredButtonDown(window, com.killer560.hub.util.Keys.MOUSE_LEFT);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Test mode's "any button": records what is down right now so only a NEW press counts. */
    private static void snapshotButtons(Minecraft client) {
        try {
            var window = client.getWindow();
            for (int k = GLFW_FIRST_KEY; k <= GLFW_LAST_KEY; k++) {
                keyWasDown[k] = com.killer560.hub.util.KeyUtil.isKeyDown(window, k);
            }
            for (int b = 0; b <= com.killer560.hub.util.Keys.MOUSE_LAST; b++) {
                mouseWasDown[b] = com.killer560.hub.compat.McInput.isStoredButtonDown(window, b);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Test mode: a rising edge on any keyboard key or mouse button since the last tick. Cheap - GLFW answers
     *  from its own state table, no events involved. */
    private static boolean anyNewButton(Minecraft client) {
        try {
            var window = client.getWindow();
            boolean pressed = false;
            for (int k = GLFW_FIRST_KEY; k <= GLFW_LAST_KEY; k++) {
                boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(window, k);
                if (down && !keyWasDown[k]) {
                    pressed = true;
                }
                keyWasDown[k] = down;
            }
            for (int b = 0; b <= com.killer560.hub.util.Keys.MOUSE_LAST; b++) {
                boolean down = com.killer560.hub.compat.McInput.isStoredButtonDown(window, b);
                if (down && !mouseWasDown[b]) {
                    pressed = true;
                }
                mouseWasDown[b] = down;
            }
            return pressed;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 1-BASED, to match /ap3 list, /ap3 delete, the world labels and the tab. */
    private static int number(Ap3Node node) {
        return chain == null ? -1 : chain.numberOf(node);
    }

    private static void chat(Component... parts) {
        ModChat.send(CHAT, parts);
    }
}
