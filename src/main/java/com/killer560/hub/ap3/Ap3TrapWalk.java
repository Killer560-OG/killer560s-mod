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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

/**
 * An Auto Routes PATH pair walked by AP3 inside a trap room, where no ability works and the pair cannot fly its saved
 * etherwarps.
 * <p>
 * A walk is a list of real key combinations, one a tick, each at a yaw (nothing writes a position or a velocity), and it
 * plays blind: it only fits the spot and the movement speed it was made for. So every tick the rest of it is run through
 * AP3's movement model ({@link Ap3RouteMath}) from where he really is at the speed he really has. When it no longer gets
 * there as it was meant to (a blessing, a potion, a push, a correction, a start beside its spot) {@link Ap3WalkFit} makes the
 * best walk from here along the same way within that very tick, and goes on making it better on its own thread for a few
 * ticks. He never stands still for one. Only where no way is known at all, or none leads through any more, does AP3's
 * planner ({@link Ap3RoutePlanner}, on a worker thread) search for one.
 * <p>
 * A first plan that completes is handed to the caller ({@link SavedWalk}) to keep on the route's node; a later run plays it
 * without searching. A pair with no saved walk is planned ahead on room entry ({@link #prePlan}).
 * <p>
 * The finish is an AP3 align: once the walk has carried the player into the second node, the camera-method align
 * ({@link Ap3DiscretePlanner#plan}, yaw turned at most {@link Ap3Executor#ALIGN_YAW_STEP_FOR_WALK} a tick, sprint off)
 * brings him to rest on the node's point within the Align Tolerance, held {@link Ap3Executor#ALIGN_SETTLE_TICKS}. A walk out
 * of the room has none: it ends on the tick that takes him out.
 * <p>
 * Refused, never guessed: a destination with no ground AP3 can stand on, or a plan the search cannot complete, ends in
 * {@link Phase#REFUSED} with the reason, and Auto Routes stops the route with it in chat.
 */
public final class Ap3TrapWalk {

    private static final Logger LOGGER = ModLog.get("killer560smod-autotrap");

    private static final int RETRY_EVERY = 20;
    private static final long BRUTE_FORCE_MS = 4000;
    /** Blocks between where the last tick was to take him and where it did that the model cannot be off by itself. */
    private static final double MODEL_OFF = 0.02;
    /** Something moved him: the blocks around the way are read again, at most this often. */
    private static final int REREAD_TICKS = 5;
    /** Ticks a walk may turn out longer than it was to be before another one is looked for. */
    private static final double SLACK = 0.1;
    /** Ticks a walk that starts, or was changed, is made better for. */
    private static final int ROUNDS = 4;
    private static final long ROUND_NANOS = 45_000_000L;
    /** Ticks with no way through before the planner searches for another. */
    private static final int LOST_TICKS = 5;
    /** Speeds (thousandths) beside his whose bundled walks are tried too. */
    private static final int[] NEAR_SPEEDS = {0, 3, -3, 8, -8};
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
        Ap3DiscretePlanner.Model m = Ap3Executor.trapModel(player);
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
    private static int retryIn;
    /** begin() found him falling onto the saved walk's start: nothing is planned until he lands (see tick). */
    private static boolean landWait;
    private static SavedWalk walkSaved;
    /** Where the last tick's keys were to take him, and what the rest of the walk costs from there. */
    private static Ap3RouteMath.RouteState predicted;
    private static Ap3RouteMath.RouteState stepFrom;
    private static double expected;
    private static Ap3DiscretePlanner.Model planModel;
    /** The walk the way was taken from, the way itself ({@link Ap3WalkFit#lineOf}), and the pair's bundled walks around his speed. */
    private static Known followed;
    private static List<double[]> line;
    private static List<Known> known = List.of();
    private static int knownFor;
    private static IntFunction<SavedWalk> bySpeed;
    /** The blocks around {@link #line} for the walks' own thread, and the tick they were read. */
    private static Ap3RouteCollide.BoxWorld strip;
    private static int stripTick;
    /** The next tick's walk while it is made better, and for how many more ticks one is. */
    private static Job job;
    private static int rounds;
    private static int lostTicks;
    private static int saidAt;
    /** A speed on its way, the speed it was heard at, and when: the server says it ticks before it moves him by it. */
    private static double soon;
    private static double soonFrom;
    private static long soonMs;
    private static double walkingSpeed;
    /** The "+N Speed" of a blessing just found, and what one of it adds to the movement speed attribute. */
    private static double granted;
    private static double perGranted = 7.33E-4;
    private static final long SOON_MS = 500;
    private static final Pattern GRANTED_SPEED = Pattern.compile("^\\s*Granted you .*\\+([\\d.]+)\\W+Speed\\b");
    /** The region a search runs in, read only when one starts ({@link #readForSearch}). */
    private static volatile Ap3RoutePlanner.Terrain snapshot;
    /** The blocks as read when first asked for since the last {@link #readWorld}. */
    private static Ap3RouteRunner.TouchedBlocks touched;
    /** The running search; its thread writes only into its own one, so a dropped search can never drive a later walk. */
    private static Search search;
    private static long startedMs;
    private static int ticks;
    private static Consumer<SavedWalk> onPlanned;

    private record Known(List<Ap3RoutePlanner.Step> steps, List<double[]> line) {
    }

    private record Job(Ap3WalkFit fit, AtomicBoolean stop) {
    }

    private static final class Search {
        Ap3RouteMath.RouteState from;
        double speed;
        boolean first;
        volatile Ap3RoutePlanner.Plan plan;
        volatile boolean done;
    }

    /** One thread, gone when nobody walks; above the other planners, whose searches may keep every core busy. */
    private static final java.util.concurrent.ExecutorService FITTER = new java.util.concurrent.ThreadPoolExecutor(0, 1, 5,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "killer560smod-walkfit");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY + 2);
        return t;
    });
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
    /** The second node is a way out, crossed at speed ({@link #begin}'s passThrough). */
    private static boolean through;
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
     * {@link #begin} with a gate of its own half size per axis (real x and z). {@code walks} gives the pair's bundled walk for
     * a movement speed (thousandths), or null. {@code passThrough}: the second node is a way OUT of the room, so the walk
     * crosses its box at speed and no align stops him. {@code viaReal}: crossings ({x, y, z, half x, half z} each, or null)
     * a search goes through one leg each.
     */
    public static void begin(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what,
                             SavedWalk saved, Consumer<SavedWalk> planned, IntFunction<SavedWalk> walks,
                             boolean passThrough, double[][] viaReal) {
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
        bySpeed = walks;
        through = passThrough;
        gate = gateAt(to, halfX, halfZ, passThrough);
        phase = Phase.PLANNING;
        refusal = null;
        startedMs = System.currentTimeMillis();
        ticks = 0;
        alignTicks = 0;
        settleTicks = 0;
        rewalks = 0;
        lastSneak = false;
        retryIn = RETRY_EVERY;
        Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
        LOGGER.info("[TrapWalk] {}: walk starts at ({}, {}, {}) to ({}, {}, {}), {} blocks, arriving within {} - AP3 path "
                        + "planning, no etherwarp", label, f(from.x), f(from.y), f(from.z), f(to.x), f(to.y), f(to.z),
                f(Math.hypot(to.x - from.x, to.z - from.z)), f(Math.min(halfX, halfZ)));
        double above = saved == null || saved.steps().isEmpty()
                || Math.hypot(from.x - saved.x(), from.z - saved.z()) > ALIGN_REACH ? 0 : from.y - saved.y();
        // A warp lands him 0.05 above the floor with the ground flag of where he stood before (ground or air
        // acceleration on the first tick), a fall has him in the air: either way he lands first, then the walk plays from rest.
        landWait = above > 0.01 && above <= LAND_GAP || above > LAND_GAP && above < 6 && !player.onGround() && from.vy < 0;
        walkSaved = saved;
        if (landWait) {
            LOGGER.info("[TrapWalk] {}: falling {} above the saved walk's start - waiting for the landing", label, f(from.y - saved.y()));
            return;
        }
        startFrom(client, player);
    }

    /** The walk's start from where he stands: along the saved walk when he is near it, else the first plan's search. */
    private static void startFrom(Minecraft client, LocalPlayer player) {
        Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
        if (!readWorld(client, from, true)) {
            return;
        }
        SavedWalk saved = walkSaved;
        if (saved != null && !saved.steps().isEmpty()) {
            follow(player, startOf(saved), stepsOf(saved), saved.speed());
            double[] near = line.get(Ap3WalkFit.nearest(line, from.x, from.y, from.z, 0));
            double off = Math.hypot(near[0] - from.x, near[2] - from.z);
            if (off <= ALIGN_REACH && Math.abs(near[1] - from.y) < 2) {
                LOGGER.info("[TrapWalk] {}: using the saved {}-tick walk ({} from where it was planned, {} off its way, planned at "
                                + "speed {}, he has {}) - no search", label, saved.steps().size(),
                        f(Math.hypot(from.x - saved.x(), from.z - saved.z())), f(off), f4(saved.speed()),
                        f4(Ap3Executor.trapModel(player).baseSpeedAttr));
                return;
            }
            LOGGER.info("[TrapWalk] {}: he is {} off the saved walk's way - planning afresh", label, f(off));
            phase = Phase.PLANNING;
        } else if (through && chain != null && straightOut(player, from)) {
            return;
        }
        startPlanning(player, from, true);
    }

    /** Over open ground no search is needed: from crossing to crossing, as tight round their corners as he fits. */
    private static boolean straightOut(LocalPlayer player, Ap3RouteMath.RouteState from) {
        startOver();
        line = Ap3WalkFit.lineThrough(from, chain, gate);
        readStrip(from);
        Ap3WalkFit f = new Ap3WalkFit(from, Ap3Executor.trapModel(player), strip, gate, line);
        f.addChases();
        if (f.cost() >= Ap3WalkFit.UNFINISHED) {
            line = null;
            return false;
        }
        List<double[]> way = line;
        follow(player, from, List.of(f.best().steps), 0);
        line = way;
        followed = new Known(followed.steps, way);
        LOGGER.info("[TrapWalk] {}: straight out, {} tick(s) - no search", label, plan.steps.length);
        return true;
    }

    /** Goes the way of {@code steps}, a walk from {@code start} at {@code speed} (0 = his own): {@link #walk} fits it to him. */
    private static void follow(LocalPlayer player, Ap3RouteMath.RouteState start, List<Ap3RoutePlanner.Step> steps, double speed) {
        Ap3DiscretePlanner.Model m = Ap3Executor.trapModel(player);
        line = Ap3WalkFit.lineOf(start, steps, speed > 0 ? m.at(speed) : m, world(), gate);
        followed = new Known(steps, line);
        plan = new Ap3RoutePlanner.Plan();
        plan.steps = steps.toArray(new Ap3RoutePlanner.Step[0]);
        stepIndex = 0;
        planModel = null;
        startOver();
        walkingSpeed = player.getAbilities().getWalkingSpeed();
        phase = Phase.WALKING;
    }

    /** The walk is fitted anew at its next tick, in the blocks as they are then. */
    private static void startOver() {
        predicted = null;
        expected = -1;
        strip = null;
        lostTicks = 0;
        saidAt = Integer.MIN_VALUE / 2;
        dropJob();
    }

    private static void dropJob() {
        if (job != null) {
            job.stop.set(true);
            job = null;
        }
    }

    private static List<Ap3RoutePlanner.Step> stepsOf(SavedWalk w) {
        List<Ap3RoutePlanner.Step> out = new ArrayList<>(w.steps().size());
        for (SavedStep s : w.steps()) {
            out.add(new Ap3RoutePlanner.Step(new Ap3DiscretePlanner.Action(s.fw(), s.st(), s.sneak()), s.yaw(), s.jump(), s.sprint()));
        }
        return out;
    }

    private static Ap3RouteMath.RouteState startOf(SavedWalk w) {
        Ap3RouteMath.RouteState s = new Ap3RouteMath.RouteState();
        s.x = w.x();
        s.y = w.y();
        s.z = w.z();
        s.vx = w.vx();
        s.vy = w.vy();
        s.vz = w.vz();
        s.onGround = w.onGround();
        return s;
    }

    private static SavedWalk savedOf(Ap3RouteMath.RouteState from, double speed, Ap3RoutePlanner.Plan p) {
        List<SavedStep> steps = new ArrayList<>(p.steps.length);
        for (Ap3RoutePlanner.Step s : p.steps) {
            steps.add(new SavedStep(s.keys().fw(), s.keys().st(), s.keys().sneak(), s.yaw(), s.jump(), s.sprint()));
        }
        return new SavedWalk(from.x, from.y, from.z, from.vx, from.vy, from.vz, from.onGround, speed, steps);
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
        Ap3RoutePlanner.Gate g = gateAt(to, halfX, halfZ, false);
        through = false;
        chain = null;
        bundled = null;
        gate = g;
        refusal = null;
        startedMs = System.currentTimeMillis();
        ticks = 0;
        alignTicks = 0;
        settleTicks = 0;
        rewalks = rewalk ? 0 : MAX_REWALKS;   // an ALIGN node has no walk to plan again
        lastSneak = false;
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
        onPlanned = null;
        bySpeed = null;
        plan = null;
        stepIndex = 0;
        line = null;
        followed = null;
        known = List.of();
        knownFor = 0;
        rounds = 0;
        touched = null;
        startOver();
        search = null;
    }

    /**
     * The server moved him (a correction): the walk goes on from where he is now, in this same tick. The align finish
     * steers from the measured state every tick anyway, so it carries on as it is unless the correction took him out of an
     * align's reach.
     */
    public static void onCorrection(Minecraft client, LocalPlayer player) {
        if (!active()) {
            return;
        }
        boolean aligning = phase == Phase.ALIGNING;
        boolean near = aligning && Math.hypot(gate.x - player.getX(), gate.z - player.getZ()) <= ALIGN_REACH;
        LOGGER.info("[TrapWalk] {}: server correction at step {} - {} from ({}, {}, {})", label, stepIndex,
                near ? "the align carries on" : phase == Phase.PLANNING ? "searching again" : "walking on",
                f(player.getX()), f(player.getY()), f(player.getZ()));
        if (near) {
            settleTicks = 0;
        } else if (phase == Phase.PLANNING) {
            search = null;
            retryIn = 0;
        } else {
            walkAgain(client, player);
        }
    }

    /** Walks on from where he is: along the way there was, or straight at the second node when there was none. */
    private static void walkAgain(Minecraft client, LocalPlayer player) {
        Ap3RouteMath.RouteState now = Ap3RouteRunner.stateOf(player);
        readWorld(client, now, false);
        if (line == null) {
            follow(player, now, List.of(), 0);
        }
        startOver();
        phase = Phase.WALKING;
    }

    /**
     * One tick (Auto Routes calls it at the START of the client tick, before the player's own tick moves him): the keys to
     * hold this tick, or null for none (the first search, or done - see {@link #phase}).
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
            startFrom(client, player);
        }
        if (phase == Phase.ALIGNING) {
            return tickAlign(client, player);
        }
        Ap3RoutePlanner.Gate[] c = chain;
        if (c != null && passed < c.length && ranThrough(player, c[passed])) {
            passed++;
        }
        crossedGate |= through && ranThrough(player, gate);
        if (ticks > Ap3Config.getInstance().getRouteTimeoutTicks()) {
            refuse("AP3 could not walk it in " + Ap3Config.getInstance().getRouteTimeoutTicks()
                    + " ticks (AP3 Route Timeout)");
            return null;
        }
        Search s = search;
        if (s != null && s.done) {
            search = null;
            found(player, s);
        }
        if (phase == Phase.PLANNING && search == null && --retryIn <= 0) {
            // Nobody is working on it (a first search that threw): ask again, at most once every RETRY_EVERY ticks.
            retryIn = RETRY_EVERY;
            Ap3RouteMath.RouteState from = Ap3RouteRunner.stateOf(player);
            if (readWorld(client, from, false)) {
                startPlanning(player, from, true);
            }
        }
        if (phase != Phase.WALKING) {
            return null; // the first search: no way is known yet
        }
        double off = Math.hypot(player.getX() - gate.x, player.getZ() - gate.z);
        if (crossedGate) {
            arrive("crossed the way out at speed " + f(player.getDeltaMovement().horizontalDistance()));
            return null;
        }
        if (!through && plan.complete && stepIndex >= plan.steps.length && off <= ALIGN_REACH) {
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
            return tickAlign(client, player);
        }
        return walk(client, player);
    }

    /** A search came back: the walk goes its way from here, wherever he is by now. */
    private static void found(LocalPlayer player, Search s) {
        Ap3RoutePlanner.Plan p = s.plan;
        if (p != null && p.complete && p.steps.length > 0) {
            LOGGER.info("[TrapWalk] {}: {} {} ticks ({} jump(s)) in {} ms - walking", label, s.first ? "planned" : "another way, planned",
                    p.ticks, jumps(p), System.currentTimeMillis() - startedMs);
            if (s.first && onPlanned != null) {
                // Kept with the route, like a path's warps: the next run from here plays it without a search.
                onPlanned.accept(savedOf(s.from, s.speed, p));
            }
            touched = new Ap3RouteRunner.TouchedBlocks();
            snapshot = null;
            follow(player, s.from, List.of(p.steps), s.speed);
        } else if (p != null && s.first) {
            if (!p.diagnosis.isEmpty()) {
                LOGGER.info("[TrapWalk] {}: why: {}", label, p.diagnosis);
            }
            refuse(p.unreachable ? "no walkable way there - nothing AP3 can stand on joins the two nodes"
                    : "AP3 found no walk there (" + (p.note.isEmpty() ? "no route" : p.note) + ")");
        } else if (p != null) {
            LOGGER.info("[TrapWalk] {}: the search found no other way ({}) - going on along this one", label, p.note);
        }
    }

    /**
     * One tick of the walk. What is left of it is run through the model from where he is, at the speed he has, in the blocks
     * around the way: it plays on while it gets there as it was meant to, else the best one from here does, from this tick.
     */
    private static Drive walk(Minecraft client, LocalPlayer player) {
        Ap3RouteMath.RouteState now = Ap3RouteRunner.stateOf(player);
        Ap3DiscretePlanner.Model m = Ap3Executor.trapModel(player);
        double off = predicted == null ? 0
                : Math.hypot(Math.hypot(now.x - predicted.x, now.z - predicted.z), now.y - predicted.y);
        if (strip == null || off > 1 || off > MODEL_OFF && ticks >= stripTick + REREAD_TICKS) {
            readStrip(now);
        }
        hearSpeed(player, m);
        boolean sped = planModel != null && Math.abs(m.baseSpeedAttr - planModel.baseSpeedAttr) > 1.0E-6;
        double was = price(now, m);
        double cost = job == null ? was : take(job.fit, now, m, was);
        dropJob();
        if (sped || cost > expected + SLACK) {
            Ap3WalkFit f = new Ap3WalkFit(now, m, strip, gate, line);
            seed(f, rest(), followed, known(m));
            cost = take(f, now, m, cost);
            rounds = ROUNDS;
            if (sped || ticks >= saidAt + REREAD_TICKS) {
                saidAt = ticks;
                LOGGER.info("[TrapWalk] {}: {} at tick {} - {}", label, sped ? "speed " + f4(planModel.baseSpeedAttr) + " -> "
                                + f4(m.baseSpeedAttr) : predicted == null ? "walking from here" : f(off) + " off the walk", ticks,
                        cost < Ap3WalkFit.UNFINISHED ? plan.steps.length + " tick(s) to go"
                                + (was < Ap3WalkFit.UNFINISHED ? " (" + f(was) + " as it was)" : "")
                                : "no way through yet, " + f(cost - Ap3WalkFit.UNFINISHED) + " blocks left, going on along it");
            }
        }
        if (cost < Ap3WalkFit.UNFINISHED) {
            lostTicks = 0;
        } else if (search == null && lostTicks++ % RETRY_EVERY == LOST_TICKS && readWorld(client, now, false)) {
            startPlanning(player, now, false);
        }
        planModel = m;
        Ap3RoutePlanner.Step s = plan.steps[stepIndex++];
        stepFrom = now.copy();
        predicted = now;
        Ap3RouteMath.step(predicted, s.keys(), s.yaw(), s.jump(), s.sprint(), m, strip);
        expected = rest().isEmpty() ? 0 : price(predicted, m);
        improve(m);
        return drive(s, s.jump());
    }

    private static List<Ap3RoutePlanner.Step> rest() {
        return Arrays.asList(plan.steps).subList(Math.min(stepIndex, plan.steps.length), plan.steps.length);
    }

    /** What is left of the running walk from {@code now} ({@link Ap3WalkFit#price}); it ends where it gets there. */
    private static double price(Ap3RouteMath.RouteState now, Ap3DiscretePlanner.Model m) {
        List<Ap3RoutePlanner.Step> rest = rest();
        if (rest.isEmpty()) {
            return Double.MAX_VALUE;
        }
        int[] cut = new int[1];
        double cost = Ap3WalkFit.price(now, rest, m, strip, gate, line, cut);
        plan.complete = cost < Ap3WalkFit.UNFINISHED;
        if (plan.complete && cut[0] < rest.size()) {
            plan.steps = Arrays.copyOf(plan.steps, stepIndex + cut[0]);
        }
        return cost;
    }

    /** Plays {@code f}'s best walk from here on when it beats the running one, which costs {@code cost}. @return what the one that plays now costs */
    private static double take(Ap3WalkFit f, Ap3RouteMath.RouteState now, Ap3DiscretePlanner.Model m, double cost) {
        Ap3RoutePlanner.Plan p = f.best();
        if (p == null) {
            return cost;
        }
        double c = Ap3WalkFit.price(now, List.of(p.steps), m, strip, gate, line, new int[1]);
        // A walk that ends in an align gains nothing from a fraction of a tick, and its saved one is known to end well.
        if (c >= cost - (through || cost >= Ap3WalkFit.UNFINISHED ? 0.01 : 1)) {
            return cost;
        }
        plan = p;
        plan.complete = c < Ap3WalkFit.UNFINISHED;
        stepIndex = 0;
        return c;
    }

    /** The walks to start from: what is left of the running one, the one the way came from, the bundled ones around his speed, and straight along the way. */
    private static void seed(Ap3WalkFit f, List<Ap3RoutePlanner.Step> rest, Known way, List<Known> walks) {
        f.addWalk(rest, 0, null);
        f.addWalk(way.steps, -1, way.line);
        for (Known k : walks) {
            f.addWalk(k.steps, -1, k.line, 2);
        }
        f.addChases();
    }

    /** The pair's bundled walks for about this speed. */
    private static List<Known> known(Ap3DiscretePlanner.Model m) {
        int speed = (int) Math.round(m.baseSpeedAttr * 1000);
        if (bySpeed != null && speed != knownFor) {
            knownFor = speed;
            List<Known> out = new ArrayList<>(NEAR_SPEEDS.length);
            for (int d : NEAR_SPEEDS) {
                SavedWalk w = bySpeed.apply(speed + d);
                if (w != null) {
                    List<Ap3RoutePlanner.Step> steps = stepsOf(w);
                    out.add(new Known(steps, Ap3WalkFit.lineOf(startOf(w), steps, m.at(w.speed()), strip, gate)));
                }
            }
            known = out;
        }
        return known;
    }

    /** Makes the next tick's walk better on another thread until that tick takes it: at the speed he will have by then, when one is on its way. */
    private static void improve(Ap3DiscretePlanner.Model m) {
        List<Ap3RoutePlanner.Step> rest = rest();
        boolean comes = soon > 0 && System.currentTimeMillis() - soonMs < SOON_MS;
        if (rest.isEmpty() || rounds <= 0 && !comes && plan.complete) {
            return;
        }
        rounds--;
        Ap3DiscretePlanner.Model then = comes ? m.at(soon) : m;
        Ap3WalkFit f = new Ap3WalkFit(predicted, then, strip, gate, line);
        Known way = followed;
        List<Known> walks = known(then);
        AtomicBoolean stop = new AtomicBoolean();
        long until = System.nanoTime() + ROUND_NANOS;
        job = new Job(f, stop);
        FITTER.execute(() -> {
            seed(f, rest, way, walks);
            f.improve(until, stop::get);
        });
    }

    /** News of a speed that does not move him yet: the abilities' walking speed changes a tick or two before the attribute does. */
    private static void hearSpeed(LocalPlayer player, Ap3DiscretePlanner.Model m) {
        if (soon > 0 && Math.abs(m.baseSpeedAttr - soonFrom) > 1.0E-6) { // it is here
            if (granted > 0) {
                perGranted = Mth.clamp((m.baseSpeedAttr - soonFrom) / granted, 3.0E-4, 1.5E-3);
            }
            soon = 0;
            granted = 0;
        }
        double w = player.getAbilities().getWalkingSpeed();
        if (Math.abs(w - walkingSpeed) > 1.0E-5 && walkingSpeed > 0) {
            expectSpeed(m.baseSpeedAttr, m.baseSpeedAttr * w / walkingSpeed);
        }
        walkingSpeed = w;
    }

    private static void expectSpeed(double from, double to) {
        soonFrom = from;
        soon = to;
        soonMs = System.currentTimeMillis();
    }

    /** A chat line: a blessing that grants speed says so before it does. */
    static void onChat(String plain) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !plain.contains("Granted you ")) {
            return;
        }
        java.util.regex.Matcher g = GRANTED_SPEED.matcher(plain);
        if (g.find()) {
            granted = Double.parseDouble(g.group(1));
            double speed = Ap3Executor.trapModel(player).baseSpeedAttr;
            expectSpeed(speed, speed + granted * perGranted);
        }
    }

    /** Reads the blocks around the way, and between him and it. */
    private static void readStrip(Ap3RouteMath.RouteState now) {
        if (predicted != null) {
            touched = new Ap3RouteRunner.TouchedBlocks();
        }
        List<double[]> spots = new ArrayList<>(line);
        double[] near = line.get(Ap3WalkFit.nearest(line, now.x, now.y, now.z, 0));
        int n = 1 + (int) Math.hypot(near[0] - now.x, near[2] - now.z);
        for (int i = 0; i <= n; i++) {
            double at = (double) i / n;
            spots.add(new double[]{Mth.lerp(at, now.x, near[0]), Mth.lerp(at, now.y, near[1]), Mth.lerp(at, now.z, near[2])});
        }
        strip = touched.around(spots);
        stripTick = ticks;
    }

    /** Ticks after this one until the running walk is out of the room (0 = this tick's keys take him out), -1 when it leads to no way out. */
    public static int ticksToOut() {
        return phase == Phase.WALKING && through && plan.complete && predicted != null ? plan.steps.length - stepIndex : -1;
    }

    /**
     * The sneak for the warp that follows goes down with this tick's keys: always in the tick that takes him out, and one
     * sooner when he is still out as early. A sneak heard for two ticks needs no look that lands from the standing eye too
     * (RightClick.aimForBothEyes); it ends the sprint at once and slows him from the next tick on.
     */
    public static boolean sneakOut() {
        int left = ticksToOut();
        if (left < 0 || left > 1) {
            return false;
        }
        Ap3RouteMath.RouteState s = sneakStep(stepFrom, plan.steps[stepIndex - 1]);
        if (left == 1) {
            Ap3RouteMath.RouteState end = sneakStep(s, plan.steps[stepIndex]);
            if (!Ap3RoutePlanner.crosses(gate, s.x, s.z, end)) {
                return false;
            }
        }
        predicted = s;
        return true;
    }

    private static Ap3RouteMath.RouteState sneakStep(Ap3RouteMath.RouteState from, Ap3RoutePlanner.Step q) {
        Ap3RouteMath.RouteState s = from.copy();
        Ap3RouteMath.step(s, new Ap3DiscretePlanner.Action(q.keys().fw(), q.keys().st(), true), q.yaw(), q.jump(), q.sprint(),
                planModel, strip);
        return s;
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
    private static Drive tickAlign(Minecraft client, LocalPlayer player) {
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
        boolean rim = player.onGround() && player.getY() - gate.y > player.maxUpStep(); // over a drop onto the node
        boolean inNode = !rim && Math.abs(ex) <= gate.halfW && Math.abs(ez) <= gate.halfL;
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
        } else if (rewalks >= MAX_REWALKS && player.horizontalCollision ? alignTicks - alignBestAt >= STUCK_TICKS
                : !player.horizontalCollision && !still && alignTicks - alignBestAt >= CIRCLING_TICKS) {
            // At a high speed the full taps can circle the point without closing in, or bounce off a wall beside it for good
            // (the align knows no blocks, and walking it again did not help): let go and take where he stops.
            coasting = true;
            lastSneak = false;
            return null;
        } else if (rewalks < MAX_REWALKS && player.horizontalCollision && alignTicks - alignBestAt >= STUCK_TICKS) {
            // The align steers a straight line and knows no blocks, so a walk that ended off its line can leave him
            // pressed on a block face. A walk sees the blocks: the rest is walked from here.
            rewalks++;
            LOGGER.info("[TrapWalk] {}: the align is held by a block at ({}, {}), {} off for {} tick(s) - walking it"
                    + " again ({} of {})", label,
                    f(player.getX()), f(player.getZ()), f4(err), alignTicks - alignBestAt, rewalks, MAX_REWALKS);
            walkAgain(client, player);
            return walk(client, player);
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
        float step = (float) Ap3Executor.ALIGN_YAW_STEP_FOR_WALK;
        if (rim && still && alignTicks - alignBestAt >= REST_TICKS) {
            // No tap ends closer to the point, yet his box still rests on the edge: straight at the point until he drops.
            float turn = Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-ex, ez)) - player.getYRot());
            lastSneak = false;
            return new Drive(Math.abs(turn) <= step, false, false, false, false, false, false,
                    player.getYRot() + Mth.clamp(turn, -step, step));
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
        float yaw = player.getYRot() + Mth.clamp(Mth.wrapDegrees(p.yaw - player.getYRot()), -step, step);
        Ap3DiscretePlanner.Action a = p.action;
        // Sneaking, nobody steps off an edge: over a drop onto the node he would stand on its rim until the timeout.
        lastSneak = a.sneak() && !rim;
        return new Drive(a.fw() > 0, a.fw() < 0, a.st() > 0, a.st() < 0, false, lastSneak, false, yaw);
    }

    private static void arrive(String how) {
        LocalPlayer p = Minecraft.getInstance().player;
        dropJob();
        search = null;
        phase = Phase.ARRIVED;
        LOGGER.info("[TrapWalk] {}: walk ends at ({}, {}, {}) after {} tick(s) ({} ms) - {}", label,
                f(p == null ? Double.NaN : p.getX()), f(p == null ? Double.NaN : p.getY()),
                f(p == null ? Double.NaN : p.getZ()), ticks, System.currentTimeMillis() - startedMs, how);
    }

    private static void refuse(String why) {
        refusal = why;
        LOGGER.info("[TrapWalk] {}: refused after {} tick(s) - {}", label, ticks, why);
        cancel(null);
        phase = Phase.REFUSED;
    }

    private static Ap3RouteCollide.Shapes world() {
        Ap3RoutePlanner.Terrain t = snapshot;
        return t != null ? t.shapes() : touched != null ? touched : Ap3RouteMath.FLAT_GROUND;
    }

    /**
     * The world as it is now, for the walk that starts or is searched again here. On the first read the second node must
     * be ground AP3 can stand on, else the walk is refused. @return false when refused.
     */
    private static boolean readWorld(Minecraft client, Ap3RouteMath.RouteState start, boolean first) {
        if (client.level == null || gate == null) {
            return false;
        }
        snapshot = null;
        touched = new Ap3RouteRunner.TouchedBlocks();
        if (chain != null) {
            passed = nextCrossing(chain, gate, start);
        }
        if (first && !through) {
            double floor = Ap3RouteRunner.Snap.floorAtGate(client.level, gate, start);
            if (Double.isNaN(floor) || Math.abs(floor - gate.y) > 1.0) {
                refuse("the second node is not on ground AP3 can stand on (floor there: "
                        + (Double.isNaN(floor) ? "none" : f(floor)) + ", node at y " + f(gate.y) + ")");
                return false;
            }
        }
        return true;
    }

    /**
     * The snapshots a search from {@code start} runs in (its worker thread cannot read the world), unless this walk has
     * them already. 50-190 ms on the client thread, so a saved walk that plays through never pays for them.
     */
    private static void readForSearch(LocalPlayer player, Ap3RouteMath.RouteState start) {
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        if (snapshot != null || level == null) {
            return;
        }
        Ap3RoutePlanner.Gate[] c = chain;
        if (c != null) {
            int k = passed;
            chainIn = k < c.length ? Ap3RouteRunner.Snap.of(level, player, List.of(c[k]), start) : null;
            if (chainLegs == null) {
                chainLegs = legSnaps(level, player, c, gate, start);
            }
        }
        snapshot = Ap3RouteRunner.Snap.of(level, player, List.of(gate), start);
    }

    /** Ap3RouteRunner.startPlanning for one gate, with no chain to avoid (a dungeon room has none). */
    private static void startPlanning(LocalPlayer player, Ap3RouteMath.RouteState start, boolean first) {
        readForSearch(player, start);
        Ap3RoutePlanner.Terrain snap = snapshot;
        if (snap == null) {
            return;
        }
        Search s = new Search();
        s.from = start.copy();
        s.first = first;
        Ap3DiscretePlanner.Model model = Ap3Executor.trapModel(player);
        s.speed = model.baseSpeedAttr;
        Ap3RoutePlanner.Gate to = gate;
        Ap3RoutePlanner.Options options = options(model, start, to, true);
        options.firstComplete = true;
        Ap3RoutePlanner.Gate[] c = chain;
        int k = passed;
        Ap3RoutePlanner.Terrain in = chainIn;
        Ap3RoutePlanner.Terrain[] legs = chainLegs;
        boolean viaNow = c != null && k < c.length && in != null && legs != null;
        SavedWalk tail = k == 0 ? bundled : null;
        Thread t = new Thread(() -> {
            try {
                if (viaNow) {
                    Ap3RoutePlanner.Gate v = c[k];
                    LOGGER.info("[TrapWalk] {}: {} at ({}, {}, {}) - planning through it ({} crossing(s) left)", label,
                            k == 0 ? "below the crossing" : "next crossing " + (k + 1), f(v.x), f(v.y), f(v.z), c.length - k);
                }
                Ap3RoutePlanner.Plan p = viaNow ? planVia(s.from, c, k, in, legs, to, model, false, 1.0, 0, tail)
                        : fullPlan(s.from, List.of(to), snap, model, options);
                if (viaNow) {
                    LOGGER.info("[TrapWalk] {}: through the crossing - {}", label, lastVia);
                }
                LOGGER.info("[TrapWalk] {} plan: {} ticks{}, from ({}, {})", first ? "first" : "another",
                        p.ticks, p.complete ? "" : " INCOMPLETE - " + p.note, f(s.from.x), f(s.from.z));
                s.plan = p;
            } catch (Throwable e) {
                LOGGER.warn("[TrapWalk] planning failed", e);
            } finally {
                s.done = true;
            }
        }, "killer560smod-trapwalk");
        t.setDaemon(true);
        search = s;
        t.start();
    }

    /** Dev only: the pre-plan generator's searches never walk (hold forward without sprint): vanilla's W double-tap sprints a re-pressed forward tick whatever the key says, so a table walk that pulses cannot be trusted. */
    static volatile boolean genNoWalk;

    /** The search options: {@code full} is the big budget and portfolio, else one quick search. */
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
        options.budgetMs = full ? Math.max(cfg.getRouteBudgetMs(), scaled) : Math.min(cfg.getRouteBudgetMs(), 300L);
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
     * {@code full}: every leg gets the whole budget; else a leg tries the quick search first, and what gets there first
     * after it.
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
            if (b == null || !b.complete || b.steps.length == 0) {
                Ap3RoutePlanner.Options ob = options(m, mid, target, true);
                ob.budgetMs = (long) (ob.budgetMs * budgetScale);
                ob.wallCost = wallCost;
                ob.firstComplete = !full;
                b = fullPlan(mid, List.of(target), t, m, ob);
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
     * once instead of standing there while it searches. {@code done} gets the walk on the client thread, only when the
     * search completed. Low priority, one at a time ({@link #prePlanning}); bounded by the first plan's budget.
     * @return false when nothing was started (no world, or one is running).
     */
    public static boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Vec3 to, double half, String what,
                                  Consumer<SavedWalk> done) {
        return prePlan(client, player, from, gateAt(to, half, half, false), what, done);
    }

    private static boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Ap3RoutePlanner.Gate g, String what,
                                   Consumer<SavedWalk> done) {
        net.minecraft.client.multiplayer.ClientLevel level = client.level;
        if (prePlanning || level == null || player == null) {
            return false;
        }
        Ap3RouteMath.RouteState start = new Ap3RouteMath.RouteState();
        start.x = from.x;
        start.y = from.y;
        start.z = from.z;
        start.vy = -0.0784; // at rest on the ground, as a walk saved standing still records it
        start.yaw = player.getYRot();
        Ap3DiscretePlanner.Model model = Ap3Executor.trapModel(player);
        List<Ap3RoutePlanner.Gate> gates = List.of(g);
        prePlanning = true;
        long t0 = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            try {
                // Read here: the whole region is 50 ms and more, a dropped tick on the client thread.
                Ap3RouteRunner.Snap snap = Ap3RouteRunner.Snap.of(level, player, gates, start);
                double floor = snap.floorAt(from.x, from.z);
                double dest = snap.floorAt(g.x, g.z);
                if (Double.isNaN(floor) || Math.abs(floor - from.y) > 1.0 || Double.isNaN(dest) || Math.abs(dest - g.y) > 1.0) {
                    LOGGER.info("[TrapWalk] {}: no pre-plan - no ground to stand on at a node", what);
                    return;
                }
                start.y = floor;
                Ap3RoutePlanner.Plan p = fullPlan(start, gates, snap, model, options(model, start, g, true));
                LOGGER.info("[TrapWalk] {}: planned ahead {} ticks{} in {} ms", what, p.ticks,
                        p.complete ? "" : " INCOMPLETE - " + p.note, System.currentTimeMillis() - t0);
                if (p.complete && p.steps.length > 0) {
                    SavedWalk w = savedOf(start, model.baseSpeedAttr, p);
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

    private static String f4(double v) {
        return String.format(Locale.US, "%.4f", v);
    }
}
