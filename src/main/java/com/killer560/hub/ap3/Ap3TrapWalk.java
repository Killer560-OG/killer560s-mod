package com.killer560.hub.ap3;

import com.killer560.hub.pathfinding.TrapWalk.Drive;
import com.killer560.hub.pathfinding.TrapWalk.Phase;
import com.killer560.hub.pathfinding.TrapWalk.SavedStep;
import com.killer560.hub.pathfinding.TrapWalk.SavedWalk;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * An Auto Routes PATH pair walked by AP3 inside a trap room, where no ability works and the pair cannot fly its saved
 * etherwarps.
 * <p>
 * It is AP3's Path node ({@link Ap3RouteRunner}) with one gate: the same world snapshot ({@link Ap3RouteRunner.Snap}),
 * planner ({@link Ap3RoutePlanner}, on a worker thread, first plan with the big budget and a 4x retry when it only ran
 * out of clock), movement model ({@link Ap3Executor#routeModel}) and drift handling (re-plan from the predicted state
 * at {@link #DRIFT_LIMIT}, hold still until the re-plan lands at {@link #LOST_LIMIT}, re-sync every
 * {@link #REPLAN_EVERY} ticks). Each tick it hands back one planned step (a real key combination at a yaw, plus jump
 * and sprint) which Auto Routes installs through its own input mixin; nothing writes a position or a velocity.
 * <p>
 * A first plan that completes is handed to the caller ({@link SavedWalk}) to keep on the route's node; a later run
 * that starts where it started, at about the same speed (within 0.5 blocks and 0.15 blocks/tick, AP3's reuse rule),
 * plays it without searching. Re-plans mid-walk are never saved. A pair with no saved walk is planned ahead on room
 * entry ({@link #prePlan}), and a start near a saved walk's start that does not fit it aligns onto that start first.
 * <p>
 * The finish is an AP3 align: once the plan has carried the player into the second node, the camera-method align
 * ({@link Ap3DiscretePlanner#plan}, yaw turned at most {@link Ap3Executor#ALIGN_YAW_STEP_FOR_WALK} a tick, sprint off)
 * brings him to rest on the node's point within the Align Tolerance, held {@link Ap3Executor#ALIGN_SETTLE_TICKS}.
 * <p>
 * Refused, never guessed: a destination with no ground AP3 can stand on, or a plan the search cannot complete, ends in
 * {@link Phase#REFUSED} with the reason, and Auto Routes stops the route with it in chat.
 */
public final class Ap3TrapWalk {

    private static final Logger LOGGER = ModLog.get("killer560smod-autotrap");

    /** Ap3RouteRunner's numbers, for the same reasons (see there). */
    private static final double DRIFT_LIMIT = 0.35;
    private static final double LOST_LIMIT = 1.5;
    /** Ticks pushed against a block with no ground gained before a walk is dropped and planned again. */
    private static final int PIN_TICKS = 3;
    private static int pinTicks;
    private static final int PLAN_LATENCY = 6;
    private static final int REPLAN_EVERY = 20;
    private static final int RETRY_EVERY = 20;
    /** Ticks a walk out keeps its last keys when it ends short of the way out, before it is planned again. */
    private static final int RUN_ON_TICKS = 3;
    private static final double REASK_MOVED = 1.5;
    private static final long BRUTE_FORCE_MS = 4000;
    /** Ap3RouteRunner.takePrePlan: how close a saved plan's start must be, in place and in speed, to be replayed. */
    private static final double SAVED_MAX_OFF = 0.5;
    private static final double SAVED_MAX_SPEED_OFF = 0.15;
    /** Ap3Executor.ALIGN_REACH: an align starts only this close to its point; further out the walk plans again. */
    private static final double ALIGN_REACH = 4.0;
    private static final int LAND_WAIT_TICKS = 40;
    /** A warp lands him this close above its block; higher is a fall. */
    private static final double LAND_GAP = 0.3;

    /** A walk's keys only fit the speed they were planned at: this far off (a part of it) it is planned again. */
    private static final double SPEED_FIT = 0.01;

    /**
     * A saved walk is planned at one movement speed and runs out early at a slower one. True when it was planned at
     * another speed than his now; for a walk saved without its speed, when its steps run on flat ground at his speed end
     * more than {@link #ALIGN_REACH} short of {@code to} (horizontally).
     */
    public static boolean endsShort(LocalPlayer player, SavedWalk w, Vec3 to) {
        Ap3DiscretePlanner.Model m = Ap3Executor.routeModel(player);
        if (w.speed() > 0) {
            // Flat ground misjudges a walk that jumps up steps (it stays in the air there), so the speed decides.
            return Math.abs(m.baseSpeedAttr - w.speed()) > w.speed() * SPEED_FIT;
        }
        Ap3RouteMath.RouteState s = new Ap3RouteMath.RouteState();
        s.x = w.x();
        s.z = w.z();
        s.vx = w.vx();
        s.vy = w.vy();
        s.vz = w.vz();
        s.onGround = w.onGround();
        for (SavedStep st : w.steps()) {
            Ap3RouteMath.step(s, new Ap3DiscretePlanner.Action(st.fw(), st.st(), st.sneak()), st.yaw(), st.jump(), st.sprint(), m,
                    Ap3RouteMath.FLAT_GROUND);
        }
        return Math.hypot(to.x - s.x, to.z - s.z) > ALIGN_REACH;
    }

    private Ap3TrapWalk() {
    }

    private static Phase phase = Phase.IDLE;
    private static String refusal;
    private static String label = "";
    private static Ap3RoutePlanner.Gate gate;
    private static Ap3RoutePlanner.Plan plan;
    private static int stepIndex;
    private static int lastPlanStep;
    private static int retryIn;
    /** Re-plans in a row that came back incomplete: each doubles the next one's clock, so a slow PC still gets there. */
    private static int stalls;
    private static boolean firstPlanDone;
    /** begin() found him falling onto the saved walk's start: nothing is planned until he lands (see tick). */
    private static boolean landWait;
    private static Consumer<SavedWalk> refitTo;
    private static SavedWalk walkSaved;
    private static Ap3RouteMath.RouteState planStart;
    private static Ap3RouteMath.RouteState predicted;
    private static Ap3DiscretePlanner.Model planModel;
    private static volatile Ap3RoutePlanner.Terrain snapshot;
    private static volatile Ap3RoutePlanner.Plan pending;
    private static volatile Ap3RouteMath.RouteState pendingFrom;
    private static volatile int pendingAt;
    private static volatile int pendingSeq = -1;
    private static volatile boolean pendingFirst;
    private static volatile boolean planning;
    private static int acceptFrom;
    private static final java.util.concurrent.atomic.AtomicInteger SEQ = new java.util.concurrent.atomic.AtomicInteger();
    private static final Object PUBLISH = new Object();
    private static Thread worker;
    private static long startedMs;
    private static int ticks;
    private static Consumer<SavedWalk> onPlanned;
    /** The align finish: its ticks, ticks at rest on the point, and the sneak the last tick installed. */
    private static int alignTicks;
    private static int settleTicks;
    /** The align's closest error so far and its tick, and the walks planned again from an align a block held. */
    private static double alignBest;
    private static int alignBestAt;
    private static int rewalks;
    /** A run-out that would coast to rest further than this beside the doorway's line aligns first. */
    private static final double EXIT_SIDE = 0.3;
    /** An align that has not come 0.01 closer in this many ticks while a block holds him walks again (at most twice). */
    private static final int STUCK_TICKS = 10;
    /** With no block: an align that circles the node this long without closing in lets go and coasts to rest. */
    private static final int CIRCLING_TICKS = 30;
    private static boolean coasting;
    /** Ticks at rest in the node with nothing left to press before the align ends there. */
    private static final int REST_TICKS = 5;
    private static int restTicks;
    private static final int MAX_REWALKS = 2;
    private static boolean lastSneak;
    /** A saved walk led into by an align onto its start ({@link #endLead}), and the pair's own gate meanwhile. */
    private static SavedWalk lead;
    /** The second node is a way out, crossed at speed ({@link #begin}'s passThrough). */
    private static boolean through;
    private static Ap3RoutePlanner.Gate walkGate;
    /**
     * The crossings a search goes through in order (TrapPrePlans.crossings: New Trap's pit exit), how many he has run
     * through, the snapshot of the leg to the next one (read at each search) and of each leg after crossing i (to the next
     * crossing or the gate, read once), and the pair's bundled walk, whose part past the first crossing a re-plan in the
     * pit plays on.
     */
    private static volatile Ap3RoutePlanner.Gate[] chain;
    private static volatile int passed;
    /** A way-out walk ran through its gate's box (the walk ends only then, never short of it). */
    private static boolean crossedGate;
    private static volatile Ap3RoutePlanner.Terrain chainIn;
    private static volatile Ap3RoutePlanner.Terrain[] chainLegs;
    private static volatile SavedWalk bundled;
    /** How the last {@link #planVia} went (legs, ticks, ms), for the walk log. */
    private static volatile String lastVia = "";

    public static Phase phase() {
        return phase;
    }

    /** Why the walk was refused (set with {@link Phase#REFUSED}). */
    public static String refusal() {
        return refusal;
    }

    public static boolean active() {
        return phase == Phase.PLANNING || phase == Phase.WALKING || phase == Phase.ALIGNING;
    }

    /**
     * Starts a walk from where he stands to {@code to} (feet, real coordinates), arriving inside a square of half size
     * {@code half} and then aligning onto {@code to} itself. {@code what} names the pair in the log ("Path #3 -> #4 in
     * Old Trap"). {@code saved} is the walk kept from an earlier run (null for none); {@code planned} receives a fresh
     * first plan that completed, on the client thread, to be kept with the route.
     */
    /** Set by the caller after {@link #begin}: the walk only leads out of the room, so it ends where its plan ends. */
    private static boolean runOut;

    public static void runOut() {
        runOut = true;
    }

    public static void begin(Minecraft client, LocalPlayer player, Vec3 to, double half, String what, SavedWalk saved,
                             Consumer<SavedWalk> planned) {
        begin(client, player, to, half, half, what, saved, planned, null, false, null);
    }

    /**
     * {@link #begin} with a gate of its own half size per axis (real x and z). {@code refit} receives a walk planned
     * from where he stands when {@code saved} does not carry from there ({@link #strays}). {@code passThrough}: the
     * second node is a way OUT of the room (New Trap's pit exit past the door), so the walk crosses its box at speed and
     * no align stops him. {@code viaReal}: crossings ({x, y, z, half x, half z} each, or null) a search goes through one
     * leg each.
     */
    public static void begin(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what,
                             SavedWalk saved, Consumer<SavedWalk> planned, Consumer<SavedWalk> refit,
                             boolean passThrough, double[][] viaReal) {
        double half = Math.max(halfX, halfZ);
        cancel(null);
        Ap3RoutePlanner.Gate[] c = null;
        if (viaReal != null) {
            c = new Ap3RoutePlanner.Gate[viaReal.length];
            for (int i = 0; i < c.length; i++) {
                double[] v = viaReal[i];
                c[i] = gateAt(new Vec3(v[0], v[1], v[2]), v[3], v[4], true);
            }
        }
        chain = c;
        passed = 0;
        crossedGate = false;
        chainIn = null;
        chainLegs = null;
        bundled = saved;
        label = what == null ? "" : what;
        onPlanned = planned;
        refitTo = refit;
        through = passThrough;
        gate = gateAt(to, halfX, halfZ, passThrough);
        phase = Phase.PLANNING;
        refusal = null;
        firstPlanDone = false;
        startedMs = System.currentTimeMillis();
        ticks = 0;
        alignTicks = 0;
        settleTicks = 0;
        rewalks = 0;
        lastSneak = false;
        retryIn = RETRY_EVERY;
        stalls = 0;
        pinTicks = 0;
        acceptFrom = SEQ.get() + 1;
        Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
        LOGGER.info("[TrapWalk] {}: walk starts at ({}, {}, {}) to ({}, {}, {}), {} blocks, arriving within {} - AP3 path "
                        + "planning, no etherwarp", label, f(from.x), f(from.y), f(from.z), f(to.x), f(to.y), f(to.z),
                f(Math.hypot(to.x - from.x, to.z - from.z)), f(Math.min(halfX, halfZ)));
        double above = saved == null || saved.steps().isEmpty()
                || Math.hypot(from.x - saved.x(), from.z - saved.z()) > SAVED_MAX_OFF ? 0 : from.y - saved.y();
        // A warp lands him 0.05 above the floor with the ground flag of where he stood before (ground or air
        // acceleration on the first tick), a fall has him in the air: either way he lands first, then the walk plays from rest.
        landWait = above > 0.01 && above <= LAND_GAP || above > LAND_GAP && above < 6 && !player.onGround() && from.vy < 0;
        if (landWait) {
            LOGGER.info("[TrapWalk] {}: falling {} above the saved walk's start - waiting for the landing", label, f(from.y - saved.y()));
            walkSaved = saved;
            return;
        }
        startFrom(client, player, from, saved);
    }

    /** The walk's start from where he stands: the saved walk when it fits, an align onto it, else the first plan's search. */
    private static void startFrom(Minecraft client, LocalPlayer player, Ap3RouteMath.RouteState from, SavedWalk saved) {
        if (!readWorld(client, player, from, true)) {
            return;
        }
        if (saved != null && !saved.steps().isEmpty()) {
            if (replay(player, saved, true)) {
                return;
            }
            double off = Math.hypot(from.x - saved.x(), from.z - saved.z());
            if (refitTo != null && off <= SAVED_MAX_OFF && Math.abs(from.y - saved.y()) < 0.6) {
                // He stands on the node, off the spot the walk was planned from: keep one planned from here for next time.
                prePlan(client, player, new Vec3(from.x, from.y, from.z), gate, label, refitTo);
            }
            if (off <= ALIGN_REACH && Math.abs(from.y - saved.y()) < 0.6
                    && Math.hypot(saved.vx(), saved.vz()) <= SAVED_MAX_SPEED_OFF) { // a walk planned from rest
                // He stands near the saved walk's start or is still moving: a fresh search would stand him there for
                // 50+ ticks, so align onto the saved start (about 10 ticks) and then play the saved walk.
                lead = saved;
                walkGate = gate;
                gate = gateAt(new Vec3(saved.x(), saved.y(), saved.z()), SAVED_MAX_OFF / 2, SAVED_MAX_OFF / 2, false);
                phase = Phase.ALIGNING;
                LOGGER.info("[TrapWalk] {}: {} off the saved walk's start at speed {} - aligning onto it, then playing it",
                        label, f(off), f(Math.hypot(from.vx, from.vz)));
                return;
            }
            LOGGER.info("[TrapWalk] {}: the saved walk was planned from ({}, {}, {}) at speed {} - he is {} away at speed {}"
                            + ", planning afresh", label, f(saved.x()), f(saved.y()), f(saved.z()),
                    f(Math.hypot(saved.vx(), saved.vz())), f(off), f(Math.hypot(from.vx, from.vz)));
        }
        startPlanning(player, from, 0, true);
    }

    /**
     * Starts an AP3 align with no walk before it (the Auto Routes ALIGN node), with the same finish as a walk's
     * ({@link #tickAlign}): onto {@code to} (feet, real coordinates) within the Align Tolerance, at rest, held the
     * settle ticks. {@code halfX} / {@code halfZ} are the node's W x L box in real axes; an align that times out at
     * rest inside it still counts as arrived. Refused at once when he stands further than
     * {@code ALIGN_REACH + W/2 + L/2} from the point. A correction is honored and the align carries on
     * ({@link #onCorrection}).
     */
    public static void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what) {
        beginAlign(client, player, to, halfX, halfZ, what, false);
    }

    /**
     * {@link #beginAlign} for the align that ends a route's own walk onto a node ({@code rewalk}): the align steers a
     * straight line and knows no blocks, so one that a block holds is planned as a walk from there, as a walk's own
     * align is.
     */
    public static void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what,
                                  boolean rewalk) {
        cancel(null);
        label = what == null ? "" : what;
        onPlanned = null;
        Ap3RoutePlanner.Gate g = gateAt(to, halfX, halfZ, false);
        through = false;
        chain = null;
        bundled = null;
        gate = g;
        refusal = null;
        firstPlanDone = true; // nothing to save: a re-plan after a correction is never kept
        startedMs = System.currentTimeMillis();
        ticks = 0;
        alignTicks = 0;
        settleTicks = 0;
        rewalks = rewalk ? 0 : MAX_REWALKS;   // an ALIGN node has no walk to plan again
        lastSneak = false;
        retryIn = RETRY_EVERY;
        acceptFrom = SEQ.get() + 1;
        double dist = Math.hypot(to.x - player.getX(), to.z - player.getZ());
        double reach = ALIGN_REACH + g.halfW + g.halfL;
        phase = Phase.ALIGNING;
        LOGGER.info("[TrapWalk] {}: align starts at ({}, {}, {}) onto ({}, {}, {}), {} off (reach {}) - AP3 camera-method "
                        + "align", label, f(player.getX()), f(player.getY()), f(player.getZ()), f(to.x), f(to.y), f(to.z),
                f(dist), f(reach));
        if (dist > reach) {
            refuse(String.format(Locale.US, "too far from the align point (%.1f blocks, reach %.1f)", dist, reach));
        }
    }

    /**
     * Plays {@code saved} from where he stands when it fits (AP3's reuse rule: within {@link #SAVED_MAX_OFF} and
     * {@link #SAVED_MAX_SPEED_OFF} of where it was planned). @return false when it does not fit.
     */
    /** He is off {@code from} (where a plan was asked from) by the drift limit in place or the saved-walk limit in speed. */
    private static boolean movedSince(LocalPlayer player, Ap3RouteMath.RouteState from) {
        Vec3 v = player.getDeltaMovement();
        return Math.hypot(player.getX() - from.x, player.getZ() - from.z) > DRIFT_LIMIT
                || Math.abs(v.horizontalDistance() - Math.hypot(from.vx, from.vz)) > SAVED_MAX_SPEED_OFF;
    }

    /** How far a saved walk played from where he stands may leave its planned line, beyond his offset at the start. */
    private static final double STRAY_LIMIT = 0.2;

    /**
     * A saved walk is keys and yaws played blind: started off its planned spot, every step lands that far off too, and a
     * corner the plan passed by less than that blocks him. True when, run through the world from {@code from}, it leaves
     * the line it draws from its own start by more than his offset plus {@link #STRAY_LIMIT}.
     */
    private static boolean strays(SavedWalk w, Ap3RouteMath.RouteState from, Ap3DiscretePlanner.Model m) {
        Ap3RouteMath.RouteState a = from.copy();
        Ap3RouteMath.RouteState b = from.copy();
        b.x = w.x();
        b.y = w.y();
        b.z = w.z();
        b.vx = w.vx();
        b.vy = w.vy();
        b.vz = w.vz();
        b.onGround = w.onGround();
        double limit = Math.hypot(a.x - b.x, a.z - b.z) + STRAY_LIMIT;
        Ap3RouteCollide.Shapes world = world();
        for (SavedStep st : w.steps()) {
            Ap3DiscretePlanner.Action keys = new Ap3DiscretePlanner.Action(st.fw(), st.st(), st.sneak());
            Ap3RouteMath.step(a, keys, st.yaw(), st.jump(), st.sprint(), m, world);
            Ap3RouteMath.step(b, keys, st.yaw(), st.jump(), st.sprint(), m, world);
            if (Math.hypot(a.x - b.x, a.z - b.z) > limit) {
                return true;
            }
        }
        return false;
    }

    /** {@code check}: refuse a walk that {@link #strays} from here (the caller then aligns onto its start first). */
    private static boolean replay(LocalPlayer player, SavedWalk saved, boolean check) {
        Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
        double off = Math.hypot(from.x - saved.x(), from.z - saved.z());
        double speedOff = Math.abs(Math.hypot(from.vx, from.vz) - Math.hypot(saved.vx(), saved.vz()));
        if (off > SAVED_MAX_OFF || Math.abs(from.y - saved.y()) >= 0.6 || speedOff > SAVED_MAX_SPEED_OFF) {
            return false;
        }
        if (!check) {
            from.crouching = false; // the lead-in align let go of sneak this tick; the walk starts standing
        } else if (strays(saved, from, Ap3Executor.routeModel(player))) {
            LOGGER.info("[TrapWalk] {}: the saved walk would leave its line from here ({} off its start)", label, f(off));
            return false;
        }
        Ap3RoutePlanner.Plan p = new Ap3RoutePlanner.Plan();
        p.steps = new Ap3RoutePlanner.Step[saved.steps().size()];
        for (int i = 0; i < p.steps.length; i++) {
            SavedStep s = saved.steps().get(i);
            p.steps[i] = new Ap3RoutePlanner.Step(new Ap3DiscretePlanner.Action(s.fw(), s.st(), s.sneak()),
                    s.yaw(), s.jump(), s.sprint());
        }
        p.ticks = p.steps.length;
        p.complete = true;
        plan = p;
        stepIndex = 0;
        lastPlanStep = 0;
        planStart = from;
        planModel = Ap3Executor.routeModel(player);
        predicted = from.copy();
        firstPlanDone = true;
        phase = Phase.WALKING;
        LOGGER.info("[TrapWalk] {}: using the saved {}-tick walk ({} from where it was planned, speed {} off) - "
                + "no search; he is at y {} vy {} on ground {}, it was planned at y {} vy {} on ground {}", label, p.ticks,
                f(off), f(speedOff), f(from.y), f(from.vy), from.onGround, f(saved.y()), f(saved.vy()), saved.onGround());
        return true;
    }

    /**
     * The lead-in align onto a saved walk's start is done (or ran out): back to the pair's own gate, then the saved walk
     * when it fits from here, else the first plan's search from here.
     */
    private static void endLead(LocalPlayer player, String how) {
        SavedWalk saved = lead;
        lead = null;
        gate = walkGate;
        walkGate = null;
        alignTicks = 0;
        settleTicks = 0;
        LOGGER.info("[TrapWalk] {}: on the saved walk's start after {} tick(s) ({})", label, ticks, how);
        if (player != null && replay(player, saved, false)) {
            return;
        }
        phase = Phase.PLANNING;
        Ap3RouteMath.RouteState from = player == null ? null : Ap3RouteRunner.stateOf(player);
        if (from != null && readWorld(Minecraft.getInstance(), player, from, false)) {
            startPlanning(player, from, 0, true);
        }
    }

    /** Ends the walk ({@code why} logged when it was still going; null = a silent reset). */
    public static void cancel(String why) {
        if (active() && why != null) {
            LOGGER.info("[TrapWalk] {}: walk stopped after {} tick(s) at step {}/{} ({}) - {}", label, ticks, stepIndex,
                    plan == null ? 0 : plan.steps.length, phase, why);
        }
        phase = Phase.IDLE;
        runOut = false;
        landWait = false;
        walkSaved = null;
        refitTo = null;
        lead = null;
        walkGate = null;
        plan = null;
        predicted = null;
        pending = null;
        stepIndex = 0;
        planning = false;
        onPlanned = null;
        acceptFrom = SEQ.get() + 1; // no answer to an older request may drive the next walk
        Thread t = worker;
        worker = null;
        if (t != null) {
            t.interrupt();
        }
    }

    /**
     * The server moved him (a correction): the schedule means nothing from there. Drop it and plan again from where he
     * is now - the walk carries on, it never stops for a correction. The align finish re-plans from the measured state
     * every tick anyway, so it carries on as it is unless the correction took him out of an align's reach.
     */
    public static void onCorrection(Minecraft client, LocalPlayer player) {
        if (!active()) {
            return;
        }
        if (lead != null) {
            lead = null;
            gate = walkGate;
            walkGate = null;
        }
        if (phase == Phase.ALIGNING
                && Math.hypot(gate.x - player.getX(), gate.z - player.getZ()) <= ALIGN_REACH) {
            LOGGER.info("[TrapWalk] {}: server correction while aligning - the align carries on from ({}, {}, {})", label,
                    f(player.getX()), f(player.getY()), f(player.getZ()));
            settleTicks = 0;
            return;
        }
        LOGGER.info("[TrapWalk] {}: server correction at step {} - re-planning from ({}, {}, {}), carrying on", label,
                stepIndex, f(player.getX()), f(player.getY()), f(player.getZ()));
        if (phase == Phase.ALIGNING) {
            phase = Phase.WALKING;
        }
        plan = null;
        predicted = null;
        pending = null;
        planning = false;
        acceptFrom = SEQ.get() + 1;
        retryIn = 0;
        Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
        if (readWorld(client, player, from, false)) {
            startPlanning(player, from, 0, !firstPlanDone);
        }
    }

    /**
     * One tick (Auto Routes calls it at the START of the client tick, before the player's own tick moves him): the keys to
     * hold this tick, or null for none (planning, holding still while lost, or done - see {@link #phase}).
     */
    public static Drive tick(Minecraft client, LocalPlayer player) {
        if (!active() || player == null || client.level == null) {
            return null;
        }
        ticks++;
        if (landWait) {
            // a ground flag left from before a warp reads true while he is still above the walk's floor
            double above = player.getY() - walkSaved.y();
            if (!(player.onGround() && (above < 0.01 || above > LAND_GAP)) && ticks <= LAND_WAIT_TICKS) {
                return null;
            }
            landWait = false;
            startFrom(client, player, Ap3RouteRunner.stateOf(player), walkSaved);
            if (phase != Phase.WALKING) {
                return null;
            }
        }
        if (phase == Phase.ALIGNING) {
            return tickAlign(player);
        }
        Ap3RoutePlanner.Gate[] c = chain;
        if (c != null && passed < c.length && ranThrough(player, c[passed])) {
            passed++;
        }
        if (through && !crossedGate && gate != null && ranThrough(player, gate)) {
            crossedGate = true;
        }
        if (ticks > Ap3Config.getInstance().getRouteTimeoutTicks()) {
            refuse("AP3 could not walk it in " + Ap3Config.getInstance().getRouteTimeoutTicks()
                    + " ticks (AP3 Route Timeout)");
            return null;
        }
        if (plan == null && planning && planStart != null && !firstPlanDone
                && Math.hypot(player.getX() - planStart.x, player.getZ() - planStart.z) > REASK_MOVED) {
            LOGGER.info("[TrapWalk] {}: moved {} blocks while the first search ran - asking again from here", label,
                    f(Math.hypot(player.getX() - planStart.x, player.getZ() - planStart.z)));
            planning = false;
            acceptFrom = SEQ.get() + 1;
            Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
            if (readWorld(client, player, from, false)) {
                startPlanning(player, from, 0, true);
            }
            return null;
        }
        Ap3RoutePlanner.Plan fresh = pendingSeq >= acceptFrom ? pending : null;
        if (fresh != null && plan != null && stepIndex < pendingAt) {
            fresh = null; // a re-plan begins at the step it was planned for, so it is kept until then
        }
        if (fresh != null) {
            pending = null;
            boolean wasFirst = pendingFirst;
            Ap3RouteMath.RouteState from = pendingFrom;
            if (!firstPlanDone) {
                firstPlanDone = true;
                if (!fresh.complete) {
                    String why = fresh.unreachable
                            ? "no walkable way there - nothing AP3 can stand on joins the two nodes"
                            : "AP3 found no walk there (" + (fresh.note.isEmpty() ? "no route" : fresh.note) + ")";
                    if (!fresh.diagnosis.isEmpty()) {
                        LOGGER.info("[TrapWalk] {}: why: {}", label, fresh.diagnosis);
                    }
                    refuse(why);
                    return null;
                }
                phase = Phase.WALKING;
                LOGGER.info("[TrapWalk] {}: planned {} ticks ({} jump(s)) in {} ms - walking", label, fresh.ticks,
                        jumps(fresh), System.currentTimeMillis() - startedMs);
                if (wasFirst && onPlanned != null && from != null) {
                    // Kept with the route, like a path's warps: the next run from here plays it without a search.
                    List<SavedStep> steps = new ArrayList<>(fresh.steps.length);
                    for (Ap3RoutePlanner.Step s : fresh.steps) {
                        steps.add(new SavedStep(s.keys().fw(), s.keys().st(), s.keys().sneak(), s.yaw(), s.jump(),
                                s.sprint()));
                    }
                    onPlanned.accept(new SavedWalk(from.x, from.y, from.z, from.vx, from.vy, from.vz, from.onGround,
                            planModel == null ? 0 : planModel.baseSpeedAttr, steps));
                }
            } else if (fresh.steps.length == 0 && !fresh.complete) {
                LOGGER.info("[TrapWalk] {}: the re-plan got nowhere ({}) - keeping the current plan", label, fresh.note);
                fresh = null;
            }
            if (!wasFirst && fresh != null) {
                stalls = fresh.complete ? 0 : stalls + 1;
            } else if (!wasFirst) {
                stalls++;
            }
            if (fresh != null && plan == null && !wasFirst && from != null && movedSince(player, from)) {
                // A re-plan asked with no plan running starts at step 0 from where he stood when asked, but he coasts
                // on while it runs and its keys would overshoot. Ask again from where he is now; at rest the next fits.
                LOGGER.info("[TrapWalk] {}: the re-plan was made from ({}, {}) - he has moved {} since; asking again from here",
                        label, f(from.x), f(from.z), f(Math.hypot(player.getX() - from.x, player.getZ() - from.z)));
                fresh = null;
                retryIn = 0;
            }
            if (fresh != null && (plan == null || stepIndex >= pendingAt)) {
                int late = plan == null ? 0 : Math.max(0, stepIndex - pendingAt);
                if (late < fresh.steps.length) {
                    plan = fresh;
                    stepIndex = late;
                    lastPlanStep = late;
                    predicted = Ap3RouteRunner.stateOf(player);
                } else {
                    LOGGER.info("[TrapWalk] {}: the re-plan arrived {} tick(s) late, all its steps past - keeping the "
                            + "current one", label, late);
                }
            }
        }
        if (plan == null) {
            if (!planning && --retryIn <= 0) {
                // Nobody is working on one (a re-plan that got nowhere, a lost hold, or a first search that threw):
                // ask again, at most once every RETRY_EVERY ticks, as AP3 does.
                retryIn = RETRY_EVERY;
                Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
                if (readWorld(client, player, from, false)) {
                    startPlanning(player, from, 0, !firstPlanDone);
                }
            }
            return null; // still planning: no keys, he coasts
        }
        retryIn = 0;
        if (stepIndex >= plan.steps.length) {
            if (!plan.complete) {
                plan = null; // a partial re-plan that ran out: ask for the rest (rate limited above)
                predicted = null;
                return null;
            }
            double off = Math.hypot(player.getX() - gate.x, player.getZ() - gate.z);
            if (through) {
                if (crossedGate) {
                    arrive("crossed the way out at speed " + f(player.getDeltaMovement().horizontalDistance()));
                    return null;
                }
                if (stepIndex < plan.steps.length + RUN_ON_TICKS && plan.steps.length > 0) {
                    // A walk ends on the tick it crosses: a hair slower than the model and he is one tick short of it.
                    if (stepIndex++ == plan.steps.length) {
                        LOGGER.info("[TrapWalk] {}: {} from the way out at the walk's end - its last keys run on", label, f(off));
                    }
                    return drive(plan.steps[plan.steps.length - 1], false);
                }
                // the walk ran out short of the way out (a block in the way, a step it did not climb): never call
                // that crossed - plan on from here
                LOGGER.info("[TrapWalk] {}: the plan ran out {} from the way out - re-planning", label, f(off));
                plan = null;
                predicted = null;
                retryIn = 0;
                return null;
            }
            if (off > ALIGN_REACH) {
                LOGGER.info("[TrapWalk] {}: the plan ran out {} from the second node - re-planning", label, f(off));
                plan = null;
                predicted = null;
                retryIn = 0;
                return null;
            }
            // Run on only when he stays in the doorway line (a braked walk can drift back out of it): else the walk node
            // after clips the door frame.
            if (runOut && (gate.halfW == gate.halfL
                    || Math.abs(gate.halfW < gate.halfL ? gate.x - player.getX() - 2.2 * player.getDeltaMovement().x
                    : gate.z - player.getZ() - 2.2 * player.getDeltaMovement().z) <= EXIT_SIDE)) {
                arrive("ran on out of the room, " + f(off) + " from the second node - no align");
                return null;
            }
            phase = Phase.ALIGNING;
            alignTicks = 0;
            settleTicks = 0;
            restTicks = 0;
            coasting = false;
            LOGGER.info("[TrapWalk] {}: walk plan done after {} tick(s), {} from the second node at speed {} - aligning "
                            + "onto it like an AP3 align", label, ticks, f(off),
                    String.format(Locale.US, "%.4f", player.getDeltaMovement().horizontalDistance()));
            return tickAlign(player);
        }
        boolean drifted = false;
        boolean lost = false;
        double off = 0;
        if (predicted != null) {
            off = Math.hypot(player.getX() - predicted.x, player.getZ() - predicted.z);
            drifted = off > DRIFT_LIMIT;
            lost = off > LOST_LIMIT;
            if (drifted) {
                LOGGER.info("[TrapWalk] {}: {} blocks off the plan at step {} - re-planning{}; he is at ({}, {}, {}) on "
                                + "ground {} hit {}, the plan had ({}, {}, {}) on ground {}", label, f(off), stepIndex,
                        lost ? " (lost - holding still)" : "", f(player.getX()), f(player.getY()), f(player.getZ()),
                        player.onGround(), player.horizontalCollision, f(predicted.x), f(predicted.y), f(predicted.z),
                        predicted.onGround);
            }
        }
        // Pinned on a wall or stair edge (no ground gained for PIN_TICKS while keys push): the walk does not fit this
        // world; drop it and plan from where he stands this tick.
        Ap3RoutePlanner.Step next = plan.steps[stepIndex];
        boolean pushing = next.keys().fw() != 0 || next.keys().st() != 0;
        if (pushing && player.horizontalCollision && Math.hypot(player.getX() - player.xo, player.getZ() - player.zo) < 0.02) {
            pinTicks++;
        } else {
            pinTicks = 0;
        }
        if (pinTicks >= PIN_TICKS) {
            pinTicks = 0;
            LOGGER.info("[TrapWalk] {}: pinned at ({}, {}) at step {} - planning again from here", label,
                    f(player.getX()), f(player.getZ()), stepIndex);
            plan = null;
            predicted = null;
            planning = false;
            acceptFrom = SEQ.get() + 1;
            Ap3RouteMath.RouteState here = Ap3RouteRunner.stateOf(player);
            if (readWorld(client, player, here, false)) {
                startPlanning(player, here, 0, false);
            }
            return null;
        }
        boolean worth = drifted || !plan.complete || off > 0.05;
        if (!planning && worth && (drifted || stepIndex - lastPlanStep >= REPLAN_EVERY)) {
            lastPlanStep = stepIndex;
            Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
            int at = stepIndex;
            for (int i = 0; i < PLAN_LATENCY && stepIndex + i < plan.steps.length; i++) {
                Ap3RoutePlanner.Step st = plan.steps[stepIndex + i];
                Ap3RouteMath.step(from, st.keys(), st.yaw(), st.jump(), st.sprint(), planModel, world());
                at = stepIndex + i + 1;
            }
            startPlanning(player, from, at, false);
        }
        if (lost) {
            plan = null;
            predicted = null;
            return null;
        }
        Ap3RoutePlanner.Step s = plan.steps[stepIndex++];
        if (predicted != null) {
            Ap3RouteMath.step(predicted, s.keys(), s.yaw(), s.jump(), s.sprint(), planModel, world());
        }
        return drive(s, s.jump());
    }

    private static Drive drive(Ap3RoutePlanner.Step s, boolean jump) {
        Ap3DiscretePlanner.Action a = s.keys();
        lastSneak = a.sneak();
        return new Drive(a.fw() > 0, a.fw() < 0, a.st() > 0, a.st() < 0, jump, a.sneak(), s.sprint() && a.fw() > 0, s.yaw());
    }

    /**
     * The finish, as Ap3Executor.tickAlign does it for a camera-method ALIGN: done when both axes are within the Align
     * Tolerance and the velocity is under the zeroing line, held for the settle ticks; otherwise the discrete planner's
     * key combination for this tick at a yaw at most ALIGN_YAW_STEP from the current one, sprint off. Timed out by the
     * AP3 Align Timeout: inside the second node's ring that is where the walk ends (logged with the error); outside it,
     * refused.
     */
    private static Drive tickAlign(LocalPlayer player) {
        alignTicks++;
        double ex = gate.x - player.getX();
        double ez = gate.z - player.getZ();
        double err = Math.max(Math.abs(ex), Math.abs(ez));
        Ap3Config cfg = Ap3Config.getInstance();
        Vec3 vel = player.getDeltaMovement();
        boolean still = Ap3AlignMath.horizontalZeroed(vel.x, vel.z);
        if (err <= cfg.getAlignTolerance() && still) {
            if (++settleTicks >= Ap3Executor.ALIGN_SETTLE_TICKS) {
                arrive(String.format(Locale.US, "aligned in %d tick(s), %+.5f / %+.5f off", alignTicks,
                        player.getX() - gate.x, player.getZ() - gate.z));
            }
            lastSneak = false;
            return null;
        }
        settleTicks = 0;
        boolean inNode = Math.abs(ex) <= gate.halfW && Math.abs(ez) <= gate.halfL;
        if (coasting) {
            if (!still) {
                lastSneak = false;
                return null;
            }
            coasting = false;
            if (inNode) {
                arrive(String.format(Locale.US, "at rest %.4f off after %d align tick(s), the align circled the node",
                        err, alignTicks));
                return null;
            }
            alignBest = err;
            alignBestAt = alignTicks;
        }
        if (alignTicks == 1 || err < alignBest - 0.01) {
            alignBest = err;
            alignBestAt = alignTicks;
        } else if (!player.horizontalCollision && !still && alignTicks - alignBestAt >= CIRCLING_TICKS) {
            // At a high speed the full taps can circle the point without closing in: let go and take where he stops.
            coasting = true;
            lastSneak = false;
            return null;
        } else if (lead == null && rewalks < MAX_REWALKS && player.horizontalCollision
                && alignTicks - alignBestAt >= STUCK_TICKS) {
            // The align steers a straight line and knows no blocks, so a walk that ended off its line can leave him
            // pressed on a block face. The walk planner sees the blocks and stops short: plan the rest from here.
            rewalks++;
            LOGGER.info("[TrapWalk] {}: the align is held by a block at ({}, {}), {} off for {} tick(s) - walking it"
                    + " again ({} of {})", label,
                    f(player.getX()), f(player.getZ()), String.format(Locale.US, "%.4f", err),
                    alignTicks - alignBestAt, rewalks, MAX_REWALKS);
            phase = Phase.WALKING;
            plan = null;
            predicted = null;
            planning = false;
            retryIn = 0;
            acceptFrom = SEQ.get() + 1;
            return null;
        }
        if (alignTicks > cfg.getAlignTimeoutTicks()) {
            if (still && inNode) {
                arrive(String.format(Locale.US, "align timed out after %d tick(s) at rest %.4f off, inside the node",
                        alignTicks, err));
            } else {
                LOGGER.info("[TrapWalk] {}: align gives up at ({}, {}, {}) onto ({}, {}), speed {}, against a block {}, on"
                                + " the ground {}, body yaw {}, sneak {}, closest {} at tick {}", label, f(player.getX()),
                        f(player.getY()), f(player.getZ()), f(gate.x), f(gate.z),
                        String.format(Locale.US, "%.4f", vel.horizontalDistance()), player.horizontalCollision,
                        player.onGround(), f(player.getYRot()), lastSneak, String.format(Locale.US, "%.4f", alignBest),
                        alignBestAt);
                refuse(String.format(Locale.US, "couldn't align on the node (%.4f blocks off after %d ticks)",
                        err, alignTicks));
            }
            return null;
        }
        Ap3DiscretePlanner.Model m = Ap3Executor.alignModel(player);
        Ap3DiscretePlanner.State s = new Ap3DiscretePlanner.State();
        s.ex = ex;
        s.ez = ez;
        s.vx = vel.x;
        s.vz = vel.z;
        s.sprinting = player.isSprinting();
        s.crouching = lastSneak;
        s.sentYaw = player.getYRot();
        Ap3DiscretePlanner.Plan p = Ap3DiscretePlanner.plan(s, m);
        // At rest in the node with no key or turn left to try: the keys get no closer at this speed. Waiting out the
        // timeout would end the same way, seconds later.
        if (still && p.action.none() && Math.abs(Mth.wrapDegrees(p.yaw - player.getYRot())) < 0.01 && inNode) {
            if (++restTicks >= REST_TICKS) {
                arrive(String.format(Locale.US, "at rest %.4f off after %d align tick(s), the keys get no closer", err,
                        alignTicks));
                lastSneak = false;
                return null;
            }
        } else {
            restTicks = 0;
        }
        float step = (float) Ap3Executor.ALIGN_YAW_STEP_FOR_WALK;
        float yaw = player.getYRot() + Mth.clamp(Mth.wrapDegrees(p.yaw - player.getYRot()), -step, step);
        Ap3DiscretePlanner.Action a = p.action;
        lastSneak = a.sneak();
        return new Drive(a.fw() > 0, a.fw() < 0, a.st() > 0, a.st() < 0, false, a.sneak(), false, yaw);
    }

    private static void arrive(String how) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (lead != null) {
            endLead(p, how);
            return;
        }
        phase = Phase.ARRIVED;
        LOGGER.info("[TrapWalk] {}: walk ends at ({}, {}, {}) after {} tick(s) ({} ms) - {}", label,
                f(p == null ? Double.NaN : p.getX()), f(p == null ? Double.NaN : p.getY()),
                f(p == null ? Double.NaN : p.getZ()), ticks, System.currentTimeMillis() - startedMs, how);
    }

    private static void refuse(String why) {
        if (lead != null) {
            endLead(Minecraft.getInstance().player, "the lead-in align " + why);
            return;
        }
        refusal = why;
        LOGGER.info("[TrapWalk] {}: refused after {} tick(s) - {}", label, ticks, why);
        cancel(null);
        phase = Phase.REFUSED;
    }

    private static Ap3RouteCollide.Shapes world() {
        Ap3RoutePlanner.Terrain t = snapshot;
        return t == null ? Ap3RouteMath.FLAT_GROUND : t.shapes();
    }

    /**
     * Reads the world around the walk on the client thread (Ap3RouteRunner.Snap - the drift prediction runs through it
     * even when a saved plan is replayed). On the first read the second node must be ground AP3 can stand on, else the
     * walk is refused. @return false when refused.
     */
    private static boolean readWorld(Minecraft client, LocalPlayer player, Ap3RouteMath.RouteState start, boolean first) {
        if (client.level == null || gate == null) {
            return false;
        }
        Ap3RouteRunner.Snap snap = Ap3RouteRunner.Snap.of(client.level, player, List.of(gate), start);
        snapshot = snap;
        Ap3RoutePlanner.Gate[] c = chain;
        if (c != null) {
            int k = nextCrossing(c, gate, start);
            passed = k;
            chainIn = k < c.length ? Ap3RouteRunner.Snap.of(client.level, player, List.of(c[k]), start) : null;
            if (chainLegs == null) {
                chainLegs = legSnaps(client.level, player, c, gate, start);
            }
        }
        if (first && !through) {
            double floor = snap.floorAt(gate.x, gate.z);
            if (Double.isNaN(floor) || Math.abs(floor - gate.y) > 1.0) {
                refuse("the second node is not on ground AP3 can stand on (floor there: "
                        + (Double.isNaN(floor) ? "none" : f(floor)) + ", node at y " + f(gate.y) + ")");
                return false;
            }
        }
        return true;
    }

    /** Ap3RouteRunner.startPlanning for one gate, with no chain to avoid (a dungeon room has none). */
    private static void startPlanning(LocalPlayer player, Ap3RouteMath.RouteState start, int at, boolean first) {
        Ap3RoutePlanner.Terrain snap = snapshot;
        if (planning || gate == null || snap == null) {
            return;
        }
        List<Ap3RoutePlanner.Gate> gates = new ArrayList<>(List.of(gate));
        Ap3DiscretePlanner.Model model = Ap3Executor.routeModel(player);
        Ap3RoutePlanner.Options options = options(model, start, gate, first);
        planStart = start;
        planModel = model;
        pending = null;
        pendingAt = at;
        planning = true;
        final Ap3RouteMath.RouteState from = start.copy();
        final int seq = SEQ.incrementAndGet();
        final Ap3RoutePlanner.Gate[] c = chain;
        final int k = passed;
        final Ap3RoutePlanner.Terrain in = chainIn;
        final Ap3RoutePlanner.Terrain[] legs = chainLegs;
        final boolean viaNow = c != null && k < c.length && in != null && legs != null;
        final SavedWalk tail = bundled;
        final Ap3RoutePlanner.Gate to = gate;
        worker = new Thread(() -> {
            try {
                if (viaNow) {
                    Ap3RoutePlanner.Gate v = c[k];
                    LOGGER.info("[TrapWalk] {}: {} at ({}, {}, {}) - planning through it ({} crossing(s) left)", label,
                            k == 0 ? "below the crossing" : "next crossing " + (k + 1), f(v.x), f(v.y), f(v.z), c.length - k);
                }
                Ap3RoutePlanner.Plan p = viaNow ? planVia(start, c, k, in, legs, to, model, first, 1.0, 0, k == 0 ? tail : null)
                        : first ? fullPlan(start, gates, snap, model, options)
                        : Ap3RoutePlanner.plan(start, gates, List.of(), snap, model, options);
                if (viaNow) {
                    LOGGER.info("[TrapWalk] {}: through the crossing - {}", label, lastVia);
                }
                synchronized (PUBLISH) {
                    if (seq >= pendingSeq) {
                        pendingFrom = from;
                        pendingFirst = first;
                        pending = p;
                        pendingSeq = seq;
                    }
                }
                LOGGER.info("[TrapWalk] {}plan: {} ticks{}, from ({}, {}) splicing at step {}", first ? "first " : "re-",
                        p.ticks, p.complete ? "" : " INCOMPLETE - " + p.note, f(start.x), f(start.z), at);
            } catch (Throwable t) {
                LOGGER.warn("[TrapWalk] planning failed", t);
            } finally {
                planning = false;
            }
        }, "killer560smod-trapwalk");
        worker.setDaemon(true);
        worker.start();
    }

    /** The search options: {@code full} is the first plan's big budget and portfolio, else a re-plan's quick one. */
    /** Dev only: the pre-plan generator's searches never walk (hold forward without sprint): vanilla's W double-tap sprints a re-pressed forward tick whatever the key says, so a table walk that pulses cannot be trusted. */
    static volatile boolean genNoWalk;

    static Ap3RoutePlanner.Options options(Ap3DiscretePlanner.Model model, Ap3RouteMath.RouteState start,
                                                   Ap3RoutePlanner.Gate to, boolean full) {
        Ap3Config cfg = Ap3Config.getInstance();
        Ap3RoutePlanner.Options options = new Ap3RoutePlanner.Options();
        options.allowJump = cfg.isRouteAllowJumps();
        options.scanPad = cfg.getRouteScanPad();
        options.beam = full ? Math.min(4000, cfg.getRouteBeam() * 3) : cfg.getRouteBeam();
        double span = Math.hypot(to.x - start.x, to.z - start.z);
        double top = Math.max(0.2, Ap3RouteMath.topSpeed(model, options.allowJump));
        options.maxTicks = (int) Math.max(160, Math.min(900, span / top * 3.0 + 60));
        long scaled = (long) (BRUTE_FORCE_MS * Math.max(1.0, Math.min(8.0, span / 15.0)));
        options.budgetMs = full ? Math.max(cfg.getRouteBudgetMs(), scaled) : Math.min(cfg.getRouteBudgetMs(), 300L << Math.min(stalls, 3));
        options.portfolio = full;
        options.allowWalking = !genNoWalk;
        return options;
    }

    /** His last tick's travel ran through {@code v}'s box at its height (as the planner's own gate test). */
    private static boolean ranThrough(LocalPlayer player, Ap3RoutePlanner.Gate v) {
        return Ap3RoutePlanner.segmentHitsBox(player.xo, player.zo, player.getX(), player.getZ(), v.x - v.halfW,
                v.z - v.halfL, v.x + v.halfW, v.z + v.halfL)
                && Math.abs(player.getY() - v.y) <= Ap3RoutePlanner.GATE_Y_TOLERANCE;
    }

    /**
     * The first crossing of {@code c} still ahead of him at {@code s}: none passed while below the first (in the pit),
     * else at least {@link #passed}, and past the nearest one when he is nearer to what follows it than it is (a walk
     * that went round a box, or a re-plan on the walkway).
     */
    private static int nextCrossing(Ap3RoutePlanner.Gate[] c, Ap3RoutePlanner.Gate to, Ap3RouteMath.RouteState s) {
        if (below(s, c[0])) {
            return 0;
        }
        int near = 0;
        for (int i = 1; i < c.length; i++) {
            if (Math.hypot(s.x - c[i].x, s.z - c[i].z) < Math.hypot(s.x - c[near].x, s.z - c[near].z)) {
                near = i;
            }
        }
        Ap3RoutePlanner.Gate after = near + 1 < c.length ? c[near + 1] : to;
        if (Math.hypot(s.x - after.x, s.z - after.z) < Math.hypot(c[near].x - after.x, c[near].z - after.z)) {
            near++;
        }
        return Math.max(passed, near);
    }

    /** He stands more than a block below the crossing {@code v} (in New Trap's pit). */
    private static boolean below(Ap3RouteMath.RouteState s, Ap3RoutePlanner.Gate v) {
        return s.y < v.y - 1.0;
    }

    /**
     * The snapshot of each leg after crossing i of {@code c} (anchored at crossing i and the next crossing, or {@code to}
     * after the last), read on the client thread.
     */
    static Ap3RoutePlanner.Terrain[] legSnaps(net.minecraft.client.multiplayer.ClientLevel level, LocalPlayer player,
                                              Ap3RoutePlanner.Gate[] c, Ap3RoutePlanner.Gate to, Ap3RouteMath.RouteState like) {
        Ap3RoutePlanner.Terrain[] out = new Ap3RoutePlanner.Terrain[c.length];
        for (int i = 0; i < c.length; i++) {
            Ap3RouteMath.RouteState there = like.copy();
            there.x = c[i].x;
            there.y = c[i].y;
            there.z = c[i].z;
            out[i] = Ap3RouteRunner.Snap.of(level, player, List.of(i + 1 < c.length ? c[i + 1] : to), there);
        }
        return out;
    }

    /**
     * A walk from {@code start} through the crossings {@code c[k..]} to {@code to}, one leg per crossing, each searched in
     * its own snapshot ({@code in} for the leg to {@code c[k]}, {@code legs[i]} for the leg after crossing i). Past
     * {@code c[k]} it plays on with {@code tail} - the pair's bundled walk from where that walk crossed - when there is one.
     * {@code full}: every leg gets the first plan's budget; else (a re-plan, standing still) a leg tries the quick search
     * first and the full one only if that fails, and the first leg only the quick one.
     */
    static Ap3RoutePlanner.Plan planVia(Ap3RouteMath.RouteState start, Ap3RoutePlanner.Gate[] c, int k,
                                        Ap3RoutePlanner.Terrain in, Ap3RoutePlanner.Terrain[] legs, Ap3RoutePlanner.Gate to,
                                        Ap3DiscretePlanner.Model m, boolean full, double budgetScale, double wallCost,
                                        SavedWalk tail) {
        List<Ap3RoutePlanner.Step> all = new ArrayList<>();
        Ap3RouteMath.RouteState mid = start.copy();
        StringBuilder log = new StringBuilder();
        for (int i = k; i <= c.length; i++) {
            Ap3RoutePlanner.Gate target = i < c.length ? c[i] : to;
            Ap3RoutePlanner.Terrain t = i == k ? in : legs[i - 1];
            long t0 = System.nanoTime();
            Ap3RoutePlanner.Plan b = null;
            if (!full) {
                Ap3RoutePlanner.Options oq = options(m, mid, target, false);
                oq.wallCost = wallCost;
                b = Ap3RoutePlanner.plan(mid, List.of(target), List.of(), t, m, oq);
            }
            if (i > k || full) {
                if (b == null || !b.complete || b.steps.length == 0) {
                    Ap3RoutePlanner.Options ob = options(m, mid, target, true);
                    ob.budgetMs = (long) (ob.budgetMs * budgetScale);
                    ob.wallCost = wallCost;
                    b = fullPlan(mid, List.of(target), t, m, ob);
                }
            }
            log.append(i == k ? "" : ", ").append(i < c.length ? "to crossing " + (i + 1) : "to the gate").append(' ')
                    .append(b.steps.length).append(" ticks").append(b.complete ? "" : " INCOMPLETE").append(" in ")
                    .append((System.nanoTime() - t0) / 1_000_000).append(" ms");
            if (!b.complete || b.steps.length == 0) {
                lastVia = log.toString();
                return b;
            }
            for (Ap3RoutePlanner.Step st : b.steps) {
                all.add(st);
                Ap3RouteMath.step(mid, st.keys(), st.yaw(), st.jump(), st.sprint(), m, t.shapes());
            }
            if (i == k && tail != null && i < c.length) {
                List<Ap3RoutePlanner.Step> rest = pastCrossing(tail, c[i], m, in, log);
                if (rest != null) {
                    log.append(", then the bundled walk's last ").append(rest.size()).append(" steps");
                    all.addAll(rest);
                    break;
                }
                log.append(", the bundled walk never crosses it here - searching on");
            }
        }
        lastVia = log.toString();
        Ap3RoutePlanner.Plan p = new Ap3RoutePlanner.Plan();
        p.steps = all.toArray(new Ap3RoutePlanner.Step[0]);
        p.ticks = p.steps.length;
        p.complete = true;
        return p;
    }

    /** The steps of {@code w} after the tick it first crosses {@code v}, or null when it never does. */
    private static List<Ap3RoutePlanner.Step> pastCrossing(SavedWalk w, Ap3RoutePlanner.Gate v, Ap3DiscretePlanner.Model m,
                                                           Ap3RoutePlanner.Terrain t, StringBuilder log) {
        Ap3RouteMath.RouteState s = new Ap3RouteMath.RouteState();
        s.x = w.x();
        s.y = w.y();
        s.z = w.z();
        s.vx = w.vx();
        s.vy = w.vy();
        s.vz = w.vz();
        s.onGround = w.onGround();
        List<Ap3RoutePlanner.Step> steps = new ArrayList<>(w.steps().size());
        for (SavedStep st : w.steps()) {
            steps.add(new Ap3RoutePlanner.Step(new Ap3DiscretePlanner.Action(st.fw(), st.st(), st.sneak()), st.yaw(),
                    st.jump(), st.sprint()));
        }
        double near = Double.MAX_VALUE;
        double nearY = 0;
        for (int i = 0; i < steps.size(); i++) {
            Ap3RoutePlanner.Step st = steps.get(i);
            double px = s.x;
            double pz = s.z;
            Ap3RouteMath.step(s, st.keys(), st.yaw(), st.jump(), st.sprint(), m, t.shapes());
            // the tick's whole travel counts, as the planner's own gate test (a walk at speed steps over a small box)
            if (Ap3RoutePlanner.segmentHitsBox(px, pz, s.x, s.z, v.x - v.halfW, v.z - v.halfL, v.x + v.halfW, v.z + v.halfL)
                    && Math.abs(s.y - v.y) <= Ap3RoutePlanner.GATE_Y_TOLERANCE) {
                return i + 1 < steps.size() ? steps.subList(i + 1, steps.size()) : null;
            }
            double d = Math.hypot(s.x - v.x, s.z - v.z);
            if (d < near) {
                near = d;
                nearY = s.y - v.y;
            }
        }
        log.append(" (nearest ").append(f(near)).append(" off, y ").append(f(nearY)).append(')');
        return null;
    }

    /** The full first search, with the 4x retry when it only ran out of clock (as AP3's first plan). */
    static Ap3RoutePlanner.Plan fullPlan(Ap3RouteMath.RouteState start, List<Ap3RoutePlanner.Gate> gates,
                                                 Ap3RoutePlanner.Terrain snap, Ap3DiscretePlanner.Model model,
                                                 Ap3RoutePlanner.Options options) {
        Ap3RoutePlanner.Plan p = Ap3RoutePlanner.plan(start, gates, List.of(), snap, model, options);
        if (!p.complete && p.note.contains("time budget") && !p.unreachable) {
            Ap3RoutePlanner.Options more = options.copy();
            more.budgetMs = options.budgetMs * 4;
            LOGGER.info("[TrapWalk] out of time at {} ms - trying once more with {} ms", options.budgetMs, more.budgetMs);
            Ap3RoutePlanner.Plan longer = Ap3RoutePlanner.plan(start, gates, List.of(), snap, model, more);
            if (longer.complete || longer.gatesReached > p.gatesReached) {
                p = longer;
            }
        }
        return p;
    }

    private static volatile boolean prePlanning;

    /** A pre-plan is running (one at a time). */
    public static boolean prePlanning() {
        return prePlanning;
    }

    /**
     * Plans a trap walk ahead, off the client thread: the full first search from the pair's first node {@code from}
     * (feet, real coordinates), standing still on it, to {@code to}, so the run that reaches the node replays it at
     * once instead of standing there while it searches. The world is read here, on the client
     * thread; {@code done} gets the walk on the client thread, only when the search completed. Low priority, one at a
     * time ({@link #prePlanning}); bounded by the first plan's budget. @return false when nothing was started (no
     * world, or no ground to stand on at either node).
     */
    public static boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Vec3 to, double half, String what,
                                  Consumer<SavedWalk> done) {
        return prePlan(client, player, from, gateAt(to, half, half, false), what, done);
    }

    private static boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Ap3RoutePlanner.Gate g, String what,
                                   Consumer<SavedWalk> done) {
        if (prePlanning || client.level == null || player == null) {
            return false;
        }
        Ap3RouteMath.RouteState start = new Ap3RouteMath.RouteState();
        start.x = from.x;
        start.y = from.y;
        start.z = from.z;
        start.vy = -0.0784; // at rest on the ground, as a walk saved standing still records it
        start.yaw = player.getYRot();
        Ap3RouteRunner.Snap snap = Ap3RouteRunner.Snap.of(client.level, player, List.of(g), start);
        double floor = snap.floorAt(from.x, from.z);
        double dest = snap.floorAt(g.x, g.z);
        if (Double.isNaN(floor) || Math.abs(floor - from.y) > 1.0 || Double.isNaN(dest) || Math.abs(dest - g.y) > 1.0) {
            LOGGER.info("[TrapWalk] {}: no pre-plan - no ground to stand on at a node", what);
            return false;
        }
        start.y = floor;
        Ap3DiscretePlanner.Model model = Ap3Executor.routeModel(player);
        Ap3RoutePlanner.Options options = options(model, start, g, true);
        List<Ap3RoutePlanner.Gate> gates = List.of(g);
        prePlanning = true;
        long t0 = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            try {
                Ap3RoutePlanner.Plan p = fullPlan(start, gates, snap, model, options);
                LOGGER.info("[TrapWalk] {}: planned ahead {} ticks{} in {} ms", what, p.ticks,
                        p.complete ? "" : " INCOMPLETE - " + p.note, System.currentTimeMillis() - t0);
                if (p.complete && p.steps.length > 0) {
                    List<SavedStep> steps = new ArrayList<>(p.steps.length);
                    for (Ap3RoutePlanner.Step s : p.steps) {
                        steps.add(new SavedStep(s.keys().fw(), s.keys().st(), s.keys().sneak(), s.yaw(), s.jump(),
                                s.sprint()));
                    }
                    SavedWalk w = new SavedWalk(start.x, start.y, start.z, 0, start.vy, 0, true, model.baseSpeedAttr, steps);
                    client.execute(() -> done.accept(w));
                }
            } catch (Throwable e) {
                LOGGER.warn("[TrapWalk] pre-plan failed", e);
            } finally {
                prePlanning = false;
            }
        }, "killer560smod-trapwalk-ahead");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
        return true;
    }

    /** The gate a walk or an align ends on: {@code to} (feet), a W x L box of half sizes, landing on it. */
    static Ap3RoutePlanner.Gate gateAt(Vec3 to, double halfX, double halfZ, boolean passThrough) {
        Ap3RoutePlanner.Gate g = new Ap3RoutePlanner.Gate();
        g.x = to.x;
        g.y = to.y;
        g.z = to.z;
        g.halfW = Math.max(0.05, halfX);
        g.halfL = Math.max(0.05, halfZ);
        g.exactTol = Ap3Config.getInstance().getRouteExactTolerance();
        g.captureBlocks();
        g.group = 1;
        g.mustLand = !passThrough; // the walk ends standing on the second node, like an AP3 route's last gate
        return g;
    }

    private static int jumps(Ap3RoutePlanner.Plan p) {
        int n = 0;
        for (Ap3RoutePlanner.Step s : p.steps) {
            if (s.jump()) {
                n++;
            }
        }
        return n;
    }

    private static String f(double v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
