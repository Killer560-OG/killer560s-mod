package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapConfig;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCorrections;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.ServerLag;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Port of the {@code ClearExecutor} (+ the one-swap-per-tick guard of {@code SwapManager} and
 * {@code PlayerUtils.useItem(yaw, pitch)}): runs a list of {@link ClearNode}s.
 * <ul>
 * <li>Client tick start: send the queued rotated item use, tick the delays, then execute whichever node the predicted
 * position sits on (one hop per tick, positions predicted from the raycast, not waited on).
 * <li>While an etherwarp node is current or next, sneak is forced (the reference {@code KeyEvent.Input} shift = true) through
 * {@code livemap.mixin.LiveMapKeyboardInputMixin}.
 * <li>After the last node: wait for the server's position packet ({@code LiveMapPacketListenerMixin}), then ~8 more
 * ticks, then run the completion callback (e.g. "Face door on arrival").
 * </ul>
 * The item use sends the target yaw as an equivalent of the player's current running yaw (never wrapped to 0-360),
 * see the Rotation 360 rule.
 */
public final class ClearExecutor {

    static final String CHAT = "Interactive Map";
    private static final Logger LOGGER = ModLog.get("killer560smod-interactivemap");
    /** Trip searches waiting for the planner thread: it takes them before anything else queued ({@link #plan}). */
    private static final java.util.Queue<java.util.concurrent.FutureTask<?>> TRIPS =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final ExecutorService PLANNER = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "killer560smod-etherplanner");
        t.setDaemon(true);
        EtherwarpPathfinder.bindPlannerThread(t);
        return t;
    }) {
        @Override
        protected void beforeExecute(Thread t, Runnable next) {
            for (java.util.concurrent.FutureTask<?> trip = TRIPS.poll(); trip != null; trip = TRIPS.poll()) {
                trip.run();
            }
        }
    };

    /** Plans other features queued or running on {@link #PLANNER} - the warm-up gives way to them as to a click. */
    private static final java.util.concurrent.atomic.AtomicInteger externalPlans =
            new java.util.concurrent.atomic.AtomicInteger();

    /** Those of {@link #externalPlans} a route or the player stands waiting on, not searches planning ahead for later. */
    private static final java.util.concurrent.atomic.AtomicInteger plansWaitedOn =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Runs {@code task} on the Interactive Map's planner thread, the only thread the floor graph may be used from
     * ({@link EtherwarpPathfinder#findDungeonPath} and the warm-up share one graph, which is not thread-safe). The
     * warm-up yields to it at its next slice and searches planning ahead stop for it ({@link #tripSearchWaiting}), as
     * they do for a map click.
     */
    public static void onPlanner(Runnable task) {
        plansWaitedOn.incrementAndGet();
        try {
            onPlannerSlice(() -> {
                try {
                    task.run();
                } finally {
                    plansWaitedOn.decrementAndGet();
                }
            });
        } catch (RuntimeException e) {
            plansWaitedOn.decrementAndGet();
            throw e;
        }
    }

    /** {@link #onPlanner} for one slice of a search planning ahead: the warm-up yields to it, it yields to every other plan. */
    public static void onPlannerSlice(Runnable task) {
        externalPlans.incrementAndGet();
        try {
            PLANNER.submit(() -> {
                long t0 = System.nanoTime();
                try {
                    task.run();
                } finally {
                    externalPlans.decrementAndGet();
                    plannerRan("another feature's plan", t0, task.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException e) {
            externalPlans.decrementAndGet();
            throw e;
        }
    }

    /**
     * Runs {@code task} on the planner thread as background work: it does not count as a plan somebody is waiting for,
     * so the warm-up keeps its turns (TripCache's precomputing, a few milliseconds a task, interleaves with it). The task
     * itself must give way to {@link #tripSearchWaiting}.
     */
    static void onPlannerBackground(Runnable task) {
        PLANNER.submit(() -> {
            long t0 = System.nanoTime();
            try {
                task.run();
            } finally {
                plannerRan("trip cache", t0, "");
            }
        });
    }

    /** The last thing the planner thread ran before a trip search (planner thread only): what, when, and a detail. */
    private static String ranWhat = "";
    private static long ranFrom;
    private static long ranTo;

    /** Planner thread: {@code what} ran from {@code from} to now - said by a trip search that had to queue behind it. */
    public static void plannerRan(String what, long from, String detail) {
        ranWhat = detail.isEmpty() ? what : what + " (" + detail + ")";
        ranFrom = from;
        ranTo = System.nanoTime();
    }

    private static List<ClearNode> nodes = null;
    private static int syncDelay = 0;
    private static int compDelay = 0;
    private static int globalDelay = 0;
    private static int hypeDelay = 0;
    private static boolean active = false;
    private static float[] pendingInteract = null;
    private static double[] position = null;
    private static ClearNode activeNode = null;
    private static Runnable onComplete = null;
    private static Runnable pendingCompletion = null;
    private static volatile boolean positionPacketSeen = false;
    private static int syncWaitTicks = 0;
    private static volatile boolean pathPending = false;
    private static volatile boolean lastPathFailed = false;
    private static volatile int generation = 0;
    private static boolean hasSwappedThisTick = false;
    private static Object lastLevel = null;
    private static volatile boolean sneakMixinApplied = false;
    private static boolean forcedSneakKey = false;
    // 2026-09-15: set while another feature (Pathfinding's Auto Fairy Souls) owns the queue, so its hops are not
    // canceled just because the Interactive Map's own "Teleport Pathing"/"Auto Blood Rush" toggles are off.
    // Nothing else changes: when it is false this class behaves exactly as before.
    private static volatile boolean externalOwner = false;

    // ---- keeping a path honest (killer560, 2026-10-04: "just sometimes it is getting stuck and breaking") ----
    // The queue used to trust its own prediction completely: a hop was "done" the tick its use packet went out, the
    // next one was cast from where the prediction said he now stood, and nothing compared that with where the
    // server actually put him. So a hop the server refused sent every later hop from the wrong spot (his log: nine
    // "no etherwarp target there" in one second), and a path whose first spot he was no longer on when it arrived
    // sat in the queue for ever - isBusy() true, Auto Routes inert, nothing moving, nothing said. Now every landing
    // is checked against the server's position packets, nothing waits more than a second without progress, and a
    // path that goes wrong is planned again from where he really is (or stops, saying why).

    /** Where each hop issued on this path should land, in order. */
    private static final List<Vec3> issued = new ArrayList<>();
    /** The running queue started on the landing of a warp still in flight ({@link #startFeet}). */
    private static boolean flightStart;
    /** The queue's first hop leaves from a landing that has not arrived: what the server last heard is behind it. */
    private static boolean flightAhead() {
        return flightStart && confirmed == 0;
    }

    /** How many of {@link #issued} the server has put him on. */
    private static int confirmed = 0;
    /** The spot the path started from, or the last confirmed landing - a packet leaving him there is ignored. */
    private static Vec3 lastGood = null;
    private static volatile int positionPackets = 0;
    private static int positionPacketsSeen = 0;
    private static int ticksSinceProgress = 0;
    /** This tick runs in the same frame as the last one: after a frozen frame up to ten do, with no packet handled between
     *  them, so a landing cannot be seen and the wait for one does not count them. */
    private static boolean catchUpTick;
    /** {@code Minecraft.getFrameTimeNs} at the last tick: set anew by every frame drawn. */
    private static long tickFrame;
    /** {@link ServerLag#mark()} when the queue last made progress (and when the arrival sync began): a server stall
     *  since then extends {@link #STALL_TICKS} (and the sync fallback) by its length, so a lagging server is never
     *  read as "warp N never landed" (killer560, 2026-10-15). */
    private static long progressLag = 0L;
    private static long syncLag = 0L;
    private static long strayLag = 0L;
    /** Why the queue is not moving this tick, for the message when it gives up. */
    private static String waitReason = null;
    /** The goal of the Interactive Map path being run, so a path that went wrong can be planned again. */
    private static BlockPos goalTo = null;
    private static int goalTile = -1;
    private static Runnable goalComplete = null;
    private static int replans = 0;
    private static boolean replanPending = false;
    private static int replanWaitTicks = 0;
    /** The goal is planned again only once he stands: nothing was found from where he was in the air. */
    private static boolean replanStanding;
    /** ... or only once the floor graph is warm ({@link #REPLAN_WAIT_TICKS} at most). */
    private static boolean replanWarm;
    /** Not planned again before this many position packets have come, or this tick: warps already sent still move him, and
     *  one sent ahead of their landings starts from a spot he is moved off, as does each plan after it. */
    private static int replanPackets;
    private static long replanBy;
    private static long replanLag;
    private static int pathPendingTicks = 0;
    /** The generation of the search that set {@link #pathPending}. */
    private static int pendingGen = -1;
    /** Bumped each time a path ends with him where it planned to put him. */
    private static int arrivalSeq = 0;
    private static long arrivalMs = 0L;
    private static Vec3 arrivalPos = null;
    private static long lastAlreadyThereMs = 0L;
    private static BlockPos lastAlreadyThereGoal = null;
    /** Where he stood before the first server position packet since the last tick looked (null: none since). */
    private static Vec3 moveFrom = null;
    /** The generation of a search the server moved him during: its plan starts where he no longer is. */
    private static int searchMovedGen = Integer.MIN_VALUE;
    /** Position packets seen, and where he stood, when the latest search started: older packets are not its business
     *  (an Auto Clear hop landing drained in the same frame as the trip it led to). */
    private static int planPackets = 0;
    private static Vec3 planFrom = null;
    /** Warps a dropped queue sent that the server had not answered yet: their landings may still arrive. */
    private static int strayWarps = 0;
    private static long strayUntilMs = 0L;
    /** A position packet moving him less than this left him where he was (Auto Clear's rule too). */
    private static final double CORRECTION_MIN_MOVE = 0.3;

    /** Hops in flight the server has not answered yet before the queue waits for it. */
    private static final int MAX_LEAD = 6;
    /** ... at one warp a tick a slow answer holds more of them on the way: a wait at any fixed count under the round trip
     *  costs a long trip most of a second round trip. */
    private static int maxLead() {
        return Math.max(MAX_LEAD, PingTracker.roundTripTicks());
    }
    /** Hops in flight a chain's one burst goes up to (Charged Chain): Blink's 21. */
    private static final int BURST_LEAD = 21;
    /** Ticks without progress before a path is given up on (and planned again). */
    private static final int STALL_TICKS = 20;
    /** Ticks he may stand off the path's first spot before it is planned again from where he is. */
    private static final int OFF_START_TICKS = 5;
    private static final int MAX_REPLANS = 2;
    /** The same for a warp refused at the server's ack: known in half the time, and what refused it can outlast the round
     *  trip, so the tries reach as far on as {@link #MAX_REPLANS} timed ones. */
    private static final int MAX_REFUSED_REPLANS = 4;
    private static final int REPLAN_WAIT_TICKS = 60;
    private static final int PATH_SEARCH_LIMIT_TICKS = 200;
    /** A landing counts as reached within this horizontally, and this vertically (he starts falling at once). */
    private static final double LAND_XZ = 0.6;
    private static final double LAND_Y = 1.3;

    private ClearExecutor() {
    }

    /** The client tick is counted first of all START handlers, so every feature reads the same tick number in it. */
    private static final net.minecraft.resources.Identifier TICK_COUNT_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "client_tick_count");

    public static void register() {
        com.killer560.hub.macrostop.MacroStop.register("Interactive Map warps", com.killer560.hub.macrostop.MacroStop.Kind.EMERGENCY, ClearExecutor::isActive,
                why -> cancel());
        ClientTickEvents.START_CLIENT_TICK.addPhaseOrdering(TICK_COUNT_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        ClientTickEvents.START_CLIENT_TICK.register(TICK_COUNT_PHASE, client -> {
            clientTicks++;
            catchUpTick = client.getFrameTimeNs() == tickFrame;
            tickFrame = client.getFrameTimeNs();
            itemUsesAtTickStart = com.killer560.hub.util.RightClick.itemUsesSent();
            boolean sneakSent = client.player != null && client.player.getLastSentInput().shift();
            if (!sneakSent) {
                sneakSentAt = -1;
            } else if (sneakSentAt < 0) {
                sneakSentAt = clientTicks;
            }
        });
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("ClearExecutor.onTickStart", ClearExecutor::onTickStart));
        // START: this sends the interactions at the end of a walk leg. Named onTickEnd from when it ran at
        // the end of the tick; the name is left alone so every reference to it keeps working.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("ClearExecutor.onTickEnd", ClearExecutor::onTickEnd));
        TripCache.register();
        PingTracker.register();
        PingTracker.addDemand(() -> com.killer560.hub.livemap.LiveMapConfig.getInstance().isInteractiveMapEnabled()
                && com.killer560.hub.secrets.DungeonState.isInDungeon());
    }

    public static boolean isActive() {
        return active;
    }

    /** A hop of this path is out and the server has not put him on its landing yet (Hide When Low never lets go then). */
    public static boolean warpInFlight() {
        return issued.size() > confirmed;
    }

    /** True while a path is being searched, queued, executed or waiting for its completion sync. */
    public static boolean isBusy() {
        return pathPending || (nodes != null && !nodes.isEmpty()) || syncDelay != 0 || pendingCompletion != null
                || replanPending || gateRetry != null;
    }

    /**
     * Bumped every time a path finishes with him standing where it planned to put him (after the arrival sync).
     * Lets a feature react to "the Interactive Map just brought me here" - Auto Teleport Maze walks onto the start
     * pad on it.
     */
    public static int arrivalSeq() {
        return arrivalSeq;
    }

    /** When {@link #arrivalSeq} last moved, in {@code System.currentTimeMillis()}. */
    public static long arrivalMs() {
        return arrivalMs;
    }

    /** Where the path behind {@link #arrivalSeq} put him, or null. */
    public static Vec3 arrivalPos() {
        return arrivalPos;
    }

    /** Why this request's plan found nothing (the planner's words); null when it failed otherwise, or has not. */
    private static volatile String lastFailReason;
    /** {@link EtherwarpPathfinder#lastReach} of the plan that found nothing, and its goal. */
    private static volatile java.util.Set<Long> failReach;
    private static volatile BlockPos failGoal;
    private static volatile DigOut.Shut failShut;

    /** The last trip failed because no warp leaves the part of the room he is in: the ways out by Superboom or on foot; else null. */
    public static DigOut.Shut shutIn() {
        return lastPathFailed ? failShut : null;
    }

    /** The pocket the last trip's goal is shut in, after {@link EtherwarpPathfinder#SEALED}. */
    public static it.unimi.dsi.fastutil.longs.LongOpenHashSet failSealed() {
        return failSealed;
    }

    private static it.unimi.dsi.fastutil.longs.LongOpenHashSet failSealed;

    /** Whether he can dig his way out of a spot no warp leaves (the planner then plans through the block). */
    public static boolean canDigOut(LocalPlayer player) {
        return digSlot(player) >= 0;
    }

    /** The goal of the trip that just found no path, when warps lead from where he stands into other rooms but not to it; else null. */
    public static BlockPos shutGoal() {
        return lastPathFailed && failReach != null ? failGoal : null;
    }

    /** Whether the search behind {@link #shutGoal} reached {@code goal} or a landing beside it (the graph keeps one in four). */
    public static boolean failReached(BlockPos goal) {
        java.util.Set<Long> reach = failReach;
        for (int dx = -1; reach != null && dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (reach.contains(EtherSearch.pack(goal.getX() + dx, goal.getY(), goal.getZ() + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** He was told that no warp leads back into the rooms ({@link EtherwarpPathfinder#OUTSIDE}). */
    private static boolean outsideSaid;

    public static String lastFailReason() {
        return lastFailReason;
    }

    public static boolean lastPathFailed() {
        return lastPathFailed;
    }

    /** The warps running only bring him back inside the rooms, not to their goal: their end is no arrival. */
    private static boolean queueWayIn;

    /** The last trip ended (or is ending) that way: nothing is counted against its goal, plan again from here. */
    public static boolean lastTripWayInOnly() {
        return queueWayIn && !lastPathFailed;
    }

    /** Warp queues started (a plan run, a replan), and the last one's warps: Auto Clear prices a trip by its real route. */
    private static int queueSeq = 0;
    private static int queueWarps = 0;

    public static int queueSeq() {
        return queueSeq;
    }

    public static int queueWarps() {
        return queueWarps;
    }

    /** Only goes up while a hop waits for something other than the last landing (mana, a click, his menu, a check). */
    private static int hopsHeld = 0;

    public static int hopsHeld() {
        return hopsHeld;
    }

    /** Searches that handed back no plan, ever: a caller that started a trip sees its plan fail the tick it does,
     *  busy or not in between (Auto Secret, rlfc-noway: a search answered inside one tick never showed as busy). */
    private static int failSeq;

    public static int failSeq() {
        return failSeq;
    }

    /** Server position packets that put him somewhere a running path did not plan (a correction), ever. Only goes
     *  up, so a caller compares it with the value it last saw - Auto Secret reports each one. */
    private static int serverCorrections = 0;

    public static int serverCorrections() {
        return serverCorrections;
    }

    /** Every server position packet seen, ever (only goes up): lets a feature notice one while no path runs. */
    public static int positionPackets() {
        return positionPackets;
    }

    public static EtherwarpPathfinder.PathConfig pathConfig() {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        return new EtherwarpPathfinder.PathConfig(cfg.getYawStep(), cfg.getPitchStep(), cfg.getHWeight(),
                cfg.getTimeoutMs());
    }

    /** killer560: "make it so ... it shows a small circle at each etherwarp spot ... and a line from one spot
     *  to another" - the world positions of the currently queued hops, in order, for
     *  {@link com.killer560.hub.livemap.MapPainter} to draw on the Interactive Map. Snapshotted (not the live
     *  list) since it is read from the render thread while {@link #nodes} can be mutated by the tick handler. */
    public static List<Vec3> plannedHopPositions() {
        List<ClearNode> current = nodes;
        if (current == null || current.isEmpty()) {
            return List.of();
        }
        List<Vec3> out = new ArrayList<>(current.size());
        for (ClearNode node : current) {
            out.add(node.pos);
        }
        return out;
    }

    /** {@link TeleportUtils#hopRange}. */
    public static double hopRange() {
        return TeleportUtils.hopRange();
    }

    /** The reference {@code etherPath}: search on a background thread, then run the smoothed path. */
    public static void etherPath(BlockPos to, Runnable complete) {
        armHandBack(false);
        goalExact = false;
        goalFastArrival = false;
        trimGoal = null;
        etherPath(to, -1, complete);
    }

    /**
     * {@link #etherPath} for a caller that needs THAT block and gains nothing from the planner's "near" landing (up to
     * five blocks off): when the floor graph can only land near it, the room-by-room planner is asked for the block
     * itself before the near landing is settled for. Auto Blaze's walk to a block within aura reach of a ledge chest,
     * where a near landing is out of reach and costs a second plan (2026-10-06).
     */
    public static void etherPathExact(BlockPos to, Runnable complete) {
        armHandBack(true);
        goalExact = true;
        goalFastArrival = false;
        trimGoal = null;
        etherPath(to, -1, complete);
    }

    /**
     * {@link #etherPathExact} onto a route's start node (Auto Routes' {@code warpToStartNode}): the trip is over - its
     * completion runs and {@link #isBusy} goes false - on the tick the server's position packet confirms the last
     * landing ({@link #finishArrivalEarly}), not after the ~9-tick arrival settle. killer560, 2026-10-15: routes must go
     * as fast as possible; that settle was the route waiting on the map for nothing once the landing was the server's.
     */
    public static void etherPathArrive(BlockPos to, Runnable complete) {
        armHandBack(false);
        goalExact = true;
        goalFastArrival = true;
        trimGoal = null;
        etherPath(to, -1, complete);
    }

    /** {@link #etherPathArrive} onto a block in the green room itself, before the start: no hold for the shut gate. */
    public static void etherPathArriveInRoom(BlockPos to) {
        nextInRoom = true;
        etherPathArrive(to, null);
        nextInRoom = false;
    }

    private static boolean nextInRoom;

    /**
     * The next trip leaves his item in hand until the tick its first hop goes (doInteract swaps then, after his queued
     * right click has gone), and gives his slot back once its hops are out ({@link #tickHandBack}): GreenRoomStart, and
     * every {@link #etherPathExact} trip (the Quiz answer spot, Autopilot trips), where he may right click with his own
     * item. Swapped at the trip's start and left in hand, every click of his rode the AOTV (1126-hx-greenwarp-same-use;
     * 1129-hx-quizwarp-same-use: 115 AOTV uses for 12 legs, 27 warps landed).
     */
    public static void swapAtFirstHop(boolean on) {
        nextHandBack = on;
    }

    private static boolean nextHandBack;
    /** The running trip swaps at its first hop and gives his slot back ({@link #swapAtFirstHop}). */
    private static boolean handBack;
    /** His slot before a hand-back trip's swap to its item, -1 for none; given back by {@link #tickHandBack}. */
    private static int backSlot = -1;
    /** The client tick of that swap: a hop sent from it on means the item has been used. */
    private static long backSwapTick;

    /** A trip's start: whether it is a hand-back trip; a trip that is not keeps the item in hand (no slot to give back). */
    private static void armHandBack(boolean exact) {
        handBack = exact || nextHandBack;
        nextHandBack = false;
        if (!handBack) {
            backSlot = -1;
        }
    }

    /**
     * His slot back after a hand-back trip, once its last hop is out (or it ended with none) and never behind a use, click
     * or swap of this server tick (PacketOrderE). A hop sent again swaps to the item itself (doInteract).
     */
    private static void tickHandBack(Minecraft client, LocalPlayer player) {
        if (backSlot < 0) {
            return;
        }
        if (player.getInventory().getSelectedSlot() == backSlot || !holdingAny(AOTV) && !manaHeld(player)) {
            backSlot = -1;   // back already, or he scrolled himself
            return;
        }
        boolean used = !hopSends.isEmpty() && hopSends.get(hopSends.size() - 1) >= backSwapTick;
        if (pendingInteract != null || (nodes != null && !nodes.isEmpty()) || !used && isBusy() || hasSwappedThisTick
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag() || !com.killer560.hub.util.HotbarSelect.inTick()) {
            return;
        }
        com.killer560.hub.util.HotbarSelect.select(client, player, backSlot);
        hasSwappedThisTick = true;
        swappedOnTick = clientTicks;
        backSlot = -1;
    }

    /**
     * {@link #etherPath} (the planner's landing, near allowed) that ends on the confirmed last landing as
     * {@link #etherPathArrive} does, with no ~9-tick arrival settle - for a caller that asks {@link #finishArrivalEarly}
     * every tick. Auto Clear's trips onto a mob's block (2026-10-19): every one of them waited the settle out before the
     * bat could go, 9 of the 14-16 ticks a one-to-three-warp trip took in that day's log.
     */
    public static void etherPathFast(BlockPos to, Runnable complete) {
        etherPathFast(to, complete, null);
    }

    /** {@link #etherPathFast} that refuses a plan ending near {@code to} on a block {@code nearVeto} rejects (Auto Clear:
     *  a block no way leads back out of, acquizlate3-1123); the trip then fails as one with no path. */
    public static void etherPathFast(BlockPos to, Runnable complete, java.util.function.Predicate<BlockPos> nearVeto) {
        nextNearVeto = nearVeto;
        armHandBack(false);
        goalExact = false;
        goalFastArrival = true;
        trimGoal = null;
        etherPath(to, -1, complete);
    }

    /** {@link #etherPathFast} that ends itself at the START of the tick its last landing is confirmed, so the completion
     *  (a turn to a door) goes out in the landing's own tick; for a trip no feature asks {@link #finishArrivalEarly} for. */
    public static void etherPathLand(BlockPos to, Runnable complete) {
        etherPathFast(to, complete);
        goalFinishSelf = true;
    }

    private static boolean goalFinishSelf;

    /** A warp from {@code at} onto {@code to} never landed before (TripCache's refused hops): the direct trip would send it
     *  again, so the planner (which plans around it) takes the trip (acrev-refused-direct: Wizard, 6 sends of one warp). */
    static boolean directRefused(Vec3 at, BlockPos to) {
        java.util.Set<Long> refused = TripCache.refusedLandings(at);
        return refused != null && refused.contains(EtherSearch.pack(to.getX(), to.getY(), to.getZ()));
    }

    /**
     * {@link #etherPathArrive} in one warp with no search, when one sneaking look from where he stands lands on {@code to}
     * (and holds within the planner's margin, {@link TeleportUtils#getEtherwarpDirection}): the queue is that one hop, run
     * as a path planned ahead ({@link #runPlanned} - the item swapped at once, the hop sent the tick the sneak is heard, the
     * trip over on the server's answer to the landing). Auto Clear's in-room trips (autoclear-speed-1020): a search handed
     * back a tick or two after the ask, and the floor graph's plan was often two or three warps where one line lands.
     * @return false (nothing started) when no such look exists, a search is already pending, or he has no player
     */
    public static boolean etherDirectFast(BlockPos to, Runnable complete) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null || pathPending || replanPending || testSearchEveryTrip
                || AutoClearUtils.etherwarpRefusedHere()) {
            return false;
        }
        Vec3 at = startFeet(player);
        Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z);
        TeleportUtils.Rotation rot = TeleportUtils.getEtherwarpDirection(eye, to, hopRange() + 1.0);
        if (rot == null || directRefused(at, to)) {
            return false;
        }
        EtherwarpPathfinder.Node hop = new EtherwarpPathfinder.Node(at.x, at.y, at.z, BlockPos.containing(at).below(),
                rot.yaw(), rot.pitch());
        armHandBack(false);
        goalExact = true;
        goalFastArrival = true;
        trimGoal = null;
        replans = 0;
        heldReplans = 0;
        replanPending = false;
        resetGoal();
        if (!runPlanned(List.of(hop), at, to, -1, complete, player, "direct, one warp", to)) {
            goalFastArrival = false;
            return false;
        }
        return true;
    }

    /**
     * {@link #etherPath} to {@code to} that ends at the first planned landing whose feet are within {@code reach} of
     * {@code point}, should the plan pass one before it gets to {@code to}. A dropped key's trip (Auto Secret): its stand is
     * the block in pickup range nearest to him in a straight line, and the warps there can come through the key's own spot
     * first - 142-sim-autopilot2 (2026-10-20) took the key 0.05 from it on warp 10 of 11, and warp 11 was a warp for nothing.
     * Replans and in-flight improvements to the same goal are cut the same way. {@code fast}: ends on the confirmed last
     * landing, as {@link #etherPathFast} does (Auto Clear's key trip). From within the planner's near radius of {@code to} it
     * asks for the block itself: a near landing there is where he stands already, still out of reach.
     */
    public static void etherPathWithin(BlockPos to, Vec3 point, double reach, boolean fast, Runnable complete) {
        etherPathWithin(to, point, reach, fast, false, complete);
    }

    /** {@code block}: ask for {@code to} itself, however far he is. */
    public static void etherPathWithin(BlockPos to, Vec3 point, double reach, boolean fast, boolean block,
                                       Runnable complete) {
        armHandBack(false);
        LocalPlayer player = Minecraft.getInstance().player;
        goalExact = block || player != null
                && TeleportUtils.standBlock(player.position()).distChessboard(to) <= EtherwarpPathfinder.NEAR_RADIUS;
        goalFastArrival = fast;
        trimGoal = to.immutable();
        trimPoint = point;
        trimReach = reach;
        etherPath(to, -1, complete);
    }

    /** {@link #etherPathWithin}'s goal, point and reach; the cut applies only while {@link #goalTo} is that goal. */
    private static BlockPos trimGoal;
    private static Vec3 trimPoint;
    private static double trimReach;

    /** {@code list} up to the first landing within {@link #trimReach} of {@link #trimPoint}, for that goal; else as is. */
    private static List<ClearNode> trimmedForGoal(List<ClearNode> list) {
        if (trimGoal == null || list == null || !trimGoal.equals(goalTo)) {
            return list;
        }
        for (int j = 1; j < list.size(); j++) {
            if (list.get(j).pos.distanceTo(trimPoint) <= trimReach) {
                LOGGER.info("[Path] warp {} of {} lands {} from {} (within {}) - the trip ends there", j, list.size(),
                        String.format(java.util.Locale.ROOT, "%.2f", list.get(j).pos.distanceTo(trimPoint)), fmt(trimPoint),
                        String.format(java.util.Locale.ROOT, "%.2f", trimReach));
                return new ArrayList<>(list.subList(0, j));
            }
        }
        return list;
    }

    /** Set by {@link #etherPathExact}, read by every {@link #plan} for that goal (replans too). */
    private static boolean goalExact = false;
    /** Set by {@link #etherPathArrive}: this goal ends on its confirmed landing, with no arrival settle. */
    private static boolean goalFastArrival = false;

    /**
     * The goal just started (any {@code etherPath*}, also through AutoClearUtils) ends on its confirmed landing like
     * {@link #etherPathArrive}, provided the caller asks {@link #finishArrivalEarly} each tick. Auto Secret's door,
     * room and spot trips: the ~9-tick settle stood him still after every landing the server had already confirmed
     * (acwaits2-1121). The map's own clicks never call it.
     */
    public static void endOnLanding() {
        goalFastArrival = true;
    }

    /**
     * A map click on a tile: fewest warps to ANY landing in that tile at its floor height (see
     * {@link EtherwarpPathfinder#findDungeonPathToTile}); {@code to} is the tile's own block, used if none of
     * them can be reached.
     */
    public static void etherPathToTile(BlockPos to, int tileIdx, Runnable complete) {
        armHandBack(false);
        goalExact = false;
        goalFastArrival = false;
        trimGoal = null;
        etherPath(to, tileIdx, complete);
    }

    private static void etherPath(BlockPos to, int tileIdx, Runnable complete) {
        java.util.function.Predicate<BlockPos> veto = nextNearVeto;
        int warmWait = nextWarmWait;
        nextWarmWait = 0;
        nextNearVeto = null;   // dropped with a request that does not start, never left for the next goal
        if (pathPending || replanPending) {
            return;
        }
        replans = 0;
        heldReplans = 0;
        resetGoal();
        goalNearVeto = veto;
        goalWarmWait = warmWait;
        plan(to, tileIdx, complete);
    }

    /** A new goal (or none): no finish-on-landing, no near veto. */
    private static void resetGoal() {
        goalFinishSelf = false;
        goalNearVeto = null;
        nextNearVeto = null;
        goalWarmWait = 0;
    }

    /** {@link #etherPathExact} for a feature with no other goal to turn to: a search the warming floor graph cut short is made
     *  once more when the graph is warm, and the trip fails after {@code ticks} without that. */
    public static void etherPathExactWarm(BlockPos to, int ticks) {
        nextWarmWait = ticks;
        etherPathExact(to, null);
    }

    private static int goalWarmWait;
    private static int nextWarmWait;

    /** The caller's veto on a plan that ends NEAR its block instead of on it (set for one goal, its replans included). */
    private static java.util.function.Predicate<BlockPos> goalNearVeto;
    private static java.util.function.Predicate<BlockPos> nextNearVeto;

    /** Where a trip starts: the landing of a stopped Auto Route's warp still in flight (the server casts the trip's first
     *  warp from there, having run that one first), else where he stands. */
    private static Vec3 startFeet(LocalPlayer player) {
        Vec3 at = player.position();
        Vec3 land = com.killer560.hub.modules.Modules.installed("autoroutes")
                ? com.killer560.hub.autoroutes.RouteExecutor.stoppedWarpLanding(at) : null;
        return land != null ? land : at;
    }

    /** One search toward a goal: {@link #etherPath} for a new goal, {@link #tickReplan} for the same one again. */
    private static void plan(BlockPos to, int tileIdx, Runnable complete) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        if (BlockPos.containing(player.position()).equals(to)) {
            if (complete != null) {
                complete.run();
            }
            alreadyThere(to);
            return;
        }
        if (pathPending) {
            return;
        }
        if (AutoClearUtils.etherwarpRefusedHere()) {
            failSeq++;
            lastFailReason = NO_WARP_HERE;
            refuseHere();
            return;
        }
        // Before the run starts the green room's gate is shut: no trip can leave yet, and a plan made in that world
        // fails ("it will obviously always fail"). Plan through the gate now and hold the first warp until it opens.
        // A trip that stays in the green room (GreenRoomStart's warps to the gate) plans in the world as it is.
        boolean falling = fallingGate != null && to.equals(fallingTo);
        java.util.List<BlockPos> gate = falling ? fallingGate : nextInRoom ? null : closedEntranceGate(client, DungeonLayout.current());
        nextInRoom = false;
        fallingGate = null;
        gateFalls = falling;
        boolean air = gate == null && !AutoClearUtils.standing(player);
        if (gate != null && !falling && gateBricksUnderMap) {
            // The start's own tick (autopilot-prerun-1126): the map is in hand and the bricks still stand. Hypixel turns
            // them into barriers next tick for ~15 more (then this plans through them and holds), the sim into air (then
            // it plans in the open world). Either is a better plan than one through bricks about to go: press again then.
            gateRetry = new GateRetry(to, tileIdx, complete, goalExact, gate, clientTicks + 1);
            LOGGER.info("[Path] the run starts this tick with the entrance gate's bricks still up - planning {} next tick",
                    to.toShortString());
            return;
        }
        gateRetry = null;
        if (gate == null && leaveTall(to, tileIdx, complete, player)) {
            return;
        }
        if (gate == null && adoptPreplan(to, tileIdx, complete, player)) {
            return;
        }
        inHand = null;
        if (gate == null && adoptCached(to, tileIdx, complete, player)) {
            return;
        }
        Inflight f = inflight;
        if (f != null && awaiting == null && (tileIdx >= 0 ? f.tileIdx() == tileIdx
                : f.tileIdx() < 0 && f.to().equals(to) && (f.exact() || !goalExact))
                && player.position().distanceTo(f.from()) <= 3.0) {
            // Its path is being searched ahead on the planner thread right now: a second search would only queue
            // behind it. This trip takes that path the moment it comes (offerPreplan).
            awaiting = new Awaiting(to, tileIdx, goalExact, complete, generation);
            goalTo = to;
            goalTile = tileIdx;
            goalComplete = complete;
            pathPending = true;
            searchSneak = true;
            pendingGen = generation;
            pathPendingTicks = 0;
            lastPathFailed = false;
            lastFailReason = null;
            LOGGER.info("[Path] the path to {} is being planned ahead - this trip waits for it", to.toShortString());
            return;
        }
        goalTo = to;
        goalTile = tileIdx;
        goalComplete = complete;
        pressNanos = System.nanoTime();
        long pressAt = pressNanos;
        Vec3 from = startFeet(player);
        int packetsAtPlan = positionPackets;
        planPackets = packetsAtPlan;
        planFrom = from;
        DungeonLayout layout = DungeonLayout.capture();
        EtherwarpPathfinder.PathConfig cfg = pathConfig();
        // The planner's hop range. One number in the sim and on Hypixel: the sim's server gives an etherwarp
        // 57 blocks plus one per Transmission Tuner, as Hypixel does - see hopRange().
        double hopRange = hopRange();
        int gen = generation;
        boolean exact = goalExact;
        boolean asksSealed = goalWarmWait > 0;
        pathPending = true;
        pendingGen = gen;
        pathPendingTicks = 0;
        lastPathFailed = false;
        lastFailReason = null;
        tripQueued.incrementAndGet();
        EtherwarpPathfinder.hurryHelpers(true);
        searchSneak = gate == null;
        List<EtherwarpPathfinder.Node> hand = inHand;
        int digTicks = gate == null && canDigOut(player) ? Math.max(2, WarpPace.slowestRecentLanding()) : -1;
        com.killer560.hub.dungeon.BoomWalls.rooms();   // for the planner thread, which may not read the map
        java.util.concurrent.atomic.AtomicReference<Runnable> back = new java.util.concurrent.atomic.AtomicReference<>();
        searchBack = back;
        java.util.concurrent.FutureTask<?> search = new java.util.concurrent.FutureTask<>(() -> {
            long start = System.currentTimeMillis();
            long queuedNanos = System.nanoTime() - pressAt;
            if (queuedNanos > 5_000_000L) {
                // One line a wait, so the ledger can name what a trip stood behind (rlfe-searchtime-1128).
                LOGGER.info("[Path] the search to {} waited {} ms for the planner thread; it last ran {} for {} ms, ending"
                                + " {} ms before this search began", to.toShortString(),
                        String.format(java.util.Locale.ROOT, "%.1f", queuedNanos / 1e6), ranWhat.isEmpty() ? "nothing known"
                                : ranWhat, (ranTo - ranFrom) / 1_000_000L, (System.nanoTime() - ranTo) / 1_000_000L);
            }
            List<EtherwarpPathfinder.Node> path = null;
            EtherwarpPathfinder.lastRefusal = null;
            EtherwarpPathfinder.lastReach = null;
            EtherwarpPathfinder.lastWayInOnly = false;
            EtherwarpPathfinder.tripInHand = hand;
            EtherwarpPathfinder.lastShut = null;
            EtherwarpPathfinder.lastSealed = null;
            EtherwarpPathfinder.askSealed = asksSealed;
            EtherwarpPathfinder.digTicks = digTicks;
            EtherwarpPathfinder.mayDig = TallExit::breakable;
            try {
                // Landings are planned at block top + 1.05, the figure for Hypixel - and the sim's server now
                // lands an etherwarp there too (SimAbilities.ETHERWARP_LANDING_OFFSET), so there is one value.
                if (gen != generation) {
                    LOGGER.info("[Path] the trip to {} was dropped before its search began", to.toShortString());
                } else if (gate != null) {
                    path = EtherwarpPathfinder.findDungeonPathThrough(from, to, tileIdx, cfg, hopRange, layout, exact,
                            packed(gate), EtherwarpPathfinder.PATH_EXACT_NANOS);
                } else {
                    path = tileIdx >= 0
                            ? EtherwarpPathfinder.findDungeonPathToTile(from, to, tileIdx, cfg, hopRange, layout)
                            : EtherwarpPathfinder.findDungeonPath(from, to, cfg, hopRange, layout, exact);
                }
            } catch (Throwable e) {
                // Throwable, not RuntimeException: anything else escaping here skipped the hand-back below, which
                // left pathPending set for good and every later click silently refused.
                LOGGER.warn("[InteractiveMap] Path search failed: {}", e.toString());
            } finally {
                EtherwarpPathfinder.tripInHand = null;
                EtherwarpPathfinder.digTicks = -1;
                EtherwarpPathfinder.askSealed = false;
            }
            DigOut.Shut shut = EtherwarpPathfinder.lastShut;
            var sealed = EtherwarpPathfinder.lastSealed;
            long took = System.currentTimeMillis() - start;
            tripQueued.decrementAndGet();   // searched: work that gave way to it may go on while the client thread takes the plan
            String refused = EtherwarpPathfinder.lastRefusal;
            boolean wayIn = EtherwarpPathfinder.lastWayInOnly;
            java.util.Set<Long> reach = EtherwarpPathfinder.lastReach;
            boolean miss = testColdMiss && !EtherwarpPathfinder.graphWarm();
            testColdMiss &= !miss;
            List<EtherwarpPathfinder.Node> result = miss ? null : path;
            boolean cold = miss || EtherwarpPathfinder.lastColdMiss;
            sleepIfTestLate();
            back.set(() -> {
                if (gen == pendingGen) {
                    pathPending = false; // only the search that set it clears it
                }
                if (gen != generation) {
                    return;
                }
                LocalPlayer now = client.player;
                int unjudged = positionPackets - Math.max(positionPacketsSeen, packetsAtPlan);
                if (unjudged > 0 && now != null) {
                    // A position packet drained in the same batch as this result, before any tick looked at it -
                    // testkit 131-sim-auto-clear, 2026-10-07: the search took 0.17 ms, so the server's teleport and the plan
                    // arrived together, and startQueue would have taken the packet as already seen.
                    moveFrom = null;
                    positionPacketsSeen = positionPackets;
                    if (movedWhilePlanning(unjudged, now.position(), from, true)) {
                        searchMovedGen = gen;
                    }
                }
                if (searchMovedGen == gen) {
                    // The server moved him while this was searched (movedWhilePlanning said so): the plan starts
                    // where he no longer is. Plan the same goal again from here - not a failed try.
                    searchMovedGen = Integer.MIN_VALUE;
                    LOGGER.info("[Path] the plan from {} is stale (the server moved you) - planning again from {}",
                            fmt(from), now == null ? "?" : fmt(now.position()));
                    replanGoal(to, tileIdx, complete, false);
                    return;
                }
                boolean fell = result != null && !result.isEmpty() && gate == null && now != null
                        && fellWhilePlanning(now.position(), from);
                // Its first warp still has a look from where he has fallen to: it goes from there.
                ClearNode.EtherNode first = fell ? aimedFrom(now.position(), ClearNode.toEther(result.get(0))) : null;
                if (fell && first == null) {
                    // tl1127-sneak-after-impact: searched from the air as he came down onto the block below (Auto Clear
                    // leaves while he settles) and handed back ticks later: he is under the plan's first spot, which stood
                    // OFF_START_TICKS and then counted as a failed try (14 ticks for a 6 tick trip, 1127-sim-ac-tripfirstuse
                    // on a landing half a block above a slab). Planned again from where he lands - not a failed try.
                    fellReplans++;
                    LOGGER.info("[Path] the plan from {} is stale (he came down to {} while it was searched) - planning again",
                            fmt(from), fmt(now.position()));
                    replanGoal(to, tileIdx, complete, false);
                    return;
                }
                if (result == null && air) {
                    // Nothing from where he was in the air says nothing about the block he comes down on.
                    LOGGER.info("[Path] no plan to {} from {} in the air - planning again once he stands", to.toShortString(),
                            fmt(from));
                    replanGoal(to, tileIdx, complete, true);
                    return;
                }
                if (result != null && result.isEmpty()) {
                    // Already standing where the click asked for (in the clicked tile, or on the block).
                    alreadyThere(to);
                    goalTo = null;
                    goalComplete = null;
                    if (complete != null) {
                        complete.run();
                    }
                    return;
                }
                if (result == null && gate == null && now != null && LevelEtherGrid.gateDropping(BlockPos.containing(from))) {
                    // Shut in by a room's gate a lever is just dropping: planned through it now, gone the tick it opens.
                    fallingGate = LevelEtherGrid.gateBlocks().stream().map(p -> new BlockPos(WarpGraph.unpackX(p),
                            WarpGraph.unpackY(p), WarpGraph.unpackZ(p))).toList();
                    fallingTo = to;
                    plan(to, tileIdx, complete);
                    return;
                }
                if (result == null && gate != null) {
                    // Nothing found through the shut gate in the time given: planned again the tick it opens.
                    gateRetry = new GateRetry(to, tileIdx, complete, exact, gate, -1);
                    goalTo = null;
                    goalComplete = null;
                    LOGGER.info("[Path] no plan to {} through the {} gate in {} ms - planning again when it opens",
                            to.toShortString(), falling ? "falling" : "shut entrance", took);
                    ModChat.log(CHAT, ModChat.text(falling ? "Waiting for the gate" : "Waiting for the run to start"));
                    return;
                }
                if (result == null && cold && (externalOwner ? goalWarmWait > 0 && replans == 0 : replans < MAX_REPLANS)) {
                    // Auto Clear and Autopilot plan again themselves, maybe to another goal, unless the trip asked for this.
                    replans++;
                    LOGGER.info("[Path] no plan to {} in {} ms while the floor is still being mapped - planning again"
                            + " once it is", to.toShortString(), took);
                    replanGoal(to, tileIdx, complete, false);
                    replanWarm = true;
                    searchSneak = false;   // up to 3 s: he may walk meanwhile, the next plan sneaks again
                    return;
                }
                if (result == null) {
                    // Says why (la-warpmiss-1126: four bare "Failed after 1ms" on a Pressure Plates ledge, 2026-11-25).
                    // Auto Secret and Auto Clear say their own failure and plan again, so here it is only logged while they run.
                    lastPathFailed = true;
                    failSeq++;
                    lastFailReason = refused;
                    failReach = reach;
                    failShut = shut;
                    failSealed = sealed;
                    failGoal = to.immutable();
                    goalTo = null;
                    goalComplete = null;
                    net.minecraft.network.chat.Component[] line = {ModChat.bad("Failed"), ModChat.dim(" after "),
                            ModChat.value(took + "ms"), ModChat.dim(refused == null ? "" : ": " + refused)};
                    // Except that he is outside the rooms, which only he can end: said once until a path is found again.
                    boolean stuckOutside = EtherwarpPathfinder.OUTSIDE.equals(refused) && !outsideSaid;
                    outsideSaid |= stuckOutside;
                    if (!stuckOutside && (Activities.isRunning("autosecret") || Activities.isRunning("autoclear"))) {
                        ModChat.log(CHAT, line);
                    } else {
                        ModChat.send(CHAT, line);
                    }
                    return;
                }
                List<ClearNode> list = new ArrayList<>();
                for (EtherwarpPathfinder.Node n : result) {
                    list.add(ClearNode.toEther(n));
                }
                if (first != null) {
                    LOGGER.info("[Path] he came down from {} to {} while the plan was searched - its first warp goes from there",
                            fmt(from), fmt(now.position()));
                    list.set(0, first);
                }
                // A plan through the shut gate is checked when the gate opens (tickGate): checked now, its first warp
                // stops on the gate's own blocks and it would be refused every time.
                String impossible = gate != null ? null : implausible(first != null ? first.pos : from, list, hopRange);
                if (impossible != null) {
                    // Never run a plan that cannot happen: plan again from here, or stop and say why.
                    LOGGER.warn("[Path] refused an impossible plan of {} warp(s) from {} to {}: {}", list.size(),
                            fmt(from), to, impossible);
                    goalTo = to;
                    goalTile = tileIdx;
                    goalComplete = complete;
                    offPath("the plan was impossible (" + impossible + ")", complete);
                    return;
                }
                BlockPos land = landing(list.get(list.size() - 1));
                if (!wayIn && gate == null && endsOffGoal(land, to, tileIdx)) {
                    planGoalAgain();
                    return;
                }
                if (!wayIn && goalNearVeto != null && land != null && !land.equals(to) && goalNearVeto.test(land)) {
                    LOGGER.info("[Path] refused a plan of {} warp(s) to {}: it ends near it on {}, which the caller refuses",
                            list.size(), to.toShortString(), land.toShortString());
                    lastPathFailed = true;
                    failSeq++;
                    goalTo = null;
                    goalComplete = null;
                    return;
                }
                outsideSaid = false;
                ModChat.log(CHAT, ModChat.text("Found path in "), ModChat.value(took + "ms"), ModChat.dim(" ("
                        + result.size() + " warps)"));
                LOGGER.info("[Path] running {} warp(s) from {} to {}{} - {} ms from the press to the first warp's turn"
                                + " (queued {} ms, searched {} ms)", list.size(), fmt(from), to, replans > 0
                                ? " (planned again, " + replans + ")" : "",
                        String.format(java.util.Locale.ROOT, "%.1f", (System.nanoTime() - pressNanos) / 1e6),
                        String.format(java.util.Locale.ROOT, "%.1f", queuedNanos / 1e6), took);
                startQueue(list, wayIn ? null : complete);
                queueWayIn = wayIn;
                if (gate != null) {
                    gateHold = gate;
                    gateHoldTicks = 0;
                    LOGGER.info("[Path] planned {} warp(s) through the {} gate ({} block(s)) - the first waits for it to open",
                            list.size(), falling ? "falling" : "shut entrance", gate.size());
                    ModChat.log(CHAT, ModChat.text("Route planned - waiting for the door"));
                    fewestThroughGate(result, to, tileIdx, layout, packed(gate));
                } else if (!wayIn && result.stream().allMatch(n -> n.dug.isEmpty())) {
                    improveInBackground(result, to, tileIdx, layout);
                }
            });
            client.execute(() -> {
                if (back.get() != null) {
                    runHandBack(back);
                    handedBackLate = true;   // between ticks: the next START sends it (lateSearchStart)
                }
            });
        }, null);
        searchFuture = search;
        TRIPS.add(search);
        PLANNER.execute(() -> {
        });   // wakes the thread when it has nothing else
    }

    /** {@link #improveGen} of the queue whose last hop waits for the rest of its trip ({@link #leaveTall}). */
    private static int exitGen = -1;
    /** That search is back and found nothing: the trip is planned again from the last stand. */
    private static boolean exitFailed;
    /** Ticks the block in the next hop's line has been dug at, and until when no way is dug again after one failed. */
    private static int digTicks;
    /** The tick a dig last went out: the block is given its round trip before it is dug at again. */
    private static long digSentAt = -1;
    private static long noDigUntil;
    private static final int MAX_DIG_TICKS = 12;
    /** Ticks a dig has waited for the breaker's next charge, and the most it does (two come back in a second at the slowest). */
    private static int chargeTicks;
    private static final int MAX_CHARGE_TICKS = 60;
    private static final int DIG_PAUSE_TICKS = 200;
    /** Charges a dug way leaves in the breaker for the route after it. */
    private static final int SPARE_CHARGES = 10;
    private static final String[] BREAKER = {com.killer560.hub.autoroutes.ItemIdentity.BREAKER_ID};

    /** Leaves the top of a tall room by a known way ({@link TallExit}) this tick; what comes after it is searched meanwhile. */
    private static boolean leaveTall(BlockPos to, int tileIdx, Runnable complete, LocalPlayer player) {
        Vec3 from = startFeet(player);
        DungeonLayout layout = DungeonLayout.capture();
        long t0 = System.nanoTime();
        TallExit.Way way = replans > 1 ? null : TallExit.find(from, to, layout, hopRange(), digCost(player));
        if (way == null) {
            return false;
        }
        goalTo = to;
        goalTile = tileIdx;
        goalComplete = complete;
        pressNanos = t0;
        lastPathFailed = false;
        lastFailReason = null;
        LOGGER.info("[Path] running {} warp(s) from {} to {} - no search, the known way out of the room by {} ({} dig(s),"
                + " worked out in {} ms)", way.hops().size(), fmt(from), to, way.end().toShortString(), way.digs(),
                String.format(java.util.Locale.ROOT, "%.1f", (System.nanoTime() - t0) / 1e6));
        startQueue(way.hops(), complete);
        if (nodes == null || nodes.size() != way.hops().size()) {
            return true;   // not run, or it ends on the way
        }
        int gen = improveGen;
        exitGen = gen;
        exitFailed = false;
        digTicks = 0;
        digSentAt = -1;
        searchPastExit(way, to, tileIdx, layout, gen);
        sendFromThisTick(way.hops());
        return true;
    }

    /** Ticks a dug hop costs over a chained one, or -1: no breaker with charges to spare, or Multi Warps sends the undug way at once. */
    private static int digCost(LocalPlayer player) {
        int slot = digSlot(player);
        if (slot < 0 || com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().multiWarpsFor(hopSource())
                && com.killer560.hub.blink.BlinkCharge.banked() > SPARE_CHARGES / 2 && com.killer560.hub.blink.BlinkCharge.shotCovered()) {
            return -1;
        }
        return com.killer560.hub.dungeonbreaker.BreakerCharges.charges(player.getInventory().getItem(slot))
                < SPARE_CHARGES + 2 ? -1 : Math.max(2, WarpPace.slowestRecentLanding());
    }

    /** The Dungeon Breaker's hotbar slot, -1 for none, for a jar that never digs, and for a while after a block would not go. */
    private static int digSlot(LocalPlayer player) {
        return !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || clientTicks < noDigUntil
                || !com.killer560.hub.modules.Modules.installed("autoroutes") ? -1
                : com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlotById(player, BREAKER[0]);
    }

    /** The trip from the way's last two stands on, the shorter of the two: it takes the last hop's place in the queue. */
    private static void searchPastExit(TallExit.Way way, BlockPos to, int tileIdx, DungeonLayout layout, int gen) {
        EtherwarpPathfinder.PathConfig cfg = pathConfig();
        double range = hopRange();
        boolean exact = goalExact;
        ClearNode last = way.hops().get(way.hops().size() - 1);
        Vec3 end = Vec3.upFromBottomCenterOf(way.end(), 1.05);
        tripQueued.incrementAndGet();
        EtherwarpPathfinder.hurryHelpers(true);
        TRIPS.add(new java.util.concurrent.FutureTask<>(() -> {
            List<ClearNode> best = null;
            try {
                for (Vec3 at : new Vec3[]{last.pos, end}) {
                    List<EtherwarpPathfinder.Node> path = gen != improveGen ? null : tileIdx >= 0
                            ? EtherwarpPathfinder.findDungeonPathToTile(at, to, tileIdx, cfg, range, layout)
                            : EtherwarpPathfinder.findDungeonPath(at, to, cfg, range, layout, exact);
                    if (path == null || EtherwarpPathfinder.lastWayInOnly) {
                        continue;
                    }
                    List<ClearNode> hops = new ArrayList<>();
                    if (at == end) {
                        hops.add(last);
                    }
                    path.forEach(n -> hops.add(ClearNode.toEther(n)));
                    if (!hops.isEmpty() && (best == null || hops.size() < best.size())) {
                        best = hops;
                    }
                }
            } catch (Throwable e) {
                LOGGER.warn("[InteractiveMap] Path search failed: {}", e.toString());
            }
            tripQueued.decrementAndGet();
            List<ClearNode> rest = best;
            Minecraft.getInstance().execute(() -> joinPastExit(rest, last, to, tileIdx, gen));
        }, null));
        PLANNER.execute(() -> {
        });   // wakes the thread when it has nothing else
    }

    private static void joinPastExit(List<ClearNode> rest, ClearNode last, BlockPos to, int tileIdx, int gen) {
        if (gen != improveGen || nodes == null || nodes.isEmpty() || nodes.get(nodes.size() - 1) != last) {
            return;
        }
        BlockPos land = rest == null ? null : landing(rest.get(rest.size() - 1));
        if (land == null || implausible(last.pos, rest, hopRange()) != null || endsOffGoal(land, to, tileIdx)
                || goalNearVeto != null && !land.equals(to) && goalNearVeto.test(land)) {
            exitFailed = true;
            return;
        }
        exitGen = -1;
        List<ClearNode> all = new ArrayList<>(nodes.subList(0, nodes.size() - 1));
        all.addAll(rest);
        queueWarps += rest.size() - 1;
        nodes = trimmedForGoal(all);
        LOGGER.info("[Path] past the known way out: {} more warp(s) to {}, {} left in all", rest.size(), to.toShortString(),
                nodes.size());
    }

    /**
     * A known way's own waits, ahead of the tick's hop: the block in the next hop's line is dug once the server has him on
     * its stand (the body turned to the hop while the warp there is still in flight), and a way whose rest was not found, or
     * whose block will not go, is planned again from where he is in this tick.
     */
    private static void tickExit(Minecraft client) {
        if (nodes == null || nodes.isEmpty() || !(nodes.get(0) instanceof ClearNode.EtherNode n) || syncDelay != 0
                || pendingInteract != null || eatenHop != null) {
            return;
        }
        LocalPlayer player = client.player;
        boolean landed = confirmed >= issued.size() && !flightAhead() && player.position().distanceTo(n.pos) < 0.3;
        if (nodes.size() == 1 && exitGen == improveGen && exitFailed && landed) {
            LOGGER.info("[Path] nothing found past the known way out - planning again from its last stand");
            exitGen = -1;
            planGoalAgain();
            tickReplan(client);
            return;
        }
        if (n.dig == null) {
            digTicks = 0;
            return;
        }
        while (client.level.getBlockState(n.dig).isAir()) {
            digSentAt = -1;
            digTicks = 0;
            chargeTicks = 0;
            ticksSinceProgress = 0;
            if (n.digNext.isEmpty()) {
                n.dig = null;   // the hop goes this tick
                return;
            }
            n.dig = n.digNext.get(0);
            n.digNext = n.digNext.subList(1, n.digNext.size());
        }
        active = true;
        boolean held = heldIsAny(BREAKER);
        int slot = com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlotById(player, BREAKER[0]);
        boolean empty = slot >= 0 && com.killer560.hub.dungeonbreaker.BreakerCharges.charges(player.getInventory().getItem(slot)) < 1;
        boolean charging = empty && landed && digSentAt < 0 && n.onlyWay && chargeTicks++ < MAX_CHARGE_TICKS;
        if (landed && !charging && ++digTicks > MAX_DIG_TICKS || !TallExit.breakable(client.level, n.dig) || slot < 0
                || empty && !charging && !(n.onlyWay && !landed) && digSentAt < 0) {
            LOGGER.info("[Path] the block at {} cannot be dug ({} tick(s), breaker slot {}, waited for {}) - planning again",
                    n.dig.toShortString(), digTicks, slot, waitReason);
            noDigUntil = clientTicks + DIG_PAUSE_TICKS;
            planGoalAgain();
            tickReplan(client);
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)
                || com.killer560.hub.util.ActionGate.hisAttackOrSwapQueued(client)) {
            waitReason = "his click";   // one after a dig of ours in this tick is GrimAC PacketOrderI
            return;
        }
        if (com.killer560.hub.util.RightClick.itemUsesSent() != itemUsesAtTickStart) {
            waitReason = "the end of the last warp's tick";   // its movement packet must carry that warp's look (BadPacketsJ)
            return;
        }
        BODY.turn(player, player.getYRot() + Mth.wrapDegrees(n.yaw - player.getYRot()), n.pitch);
        if (!held) {
            waitReason = "the breaker in hand";
            swapById(BREAKER);
            return;
        }
        if (charging) {
            waitReason = "the breaker's next charge";
            ticksSinceProgress = 0;
        } else if (!landed || hasSwappedThisTick) {
            waitReason = landed ? "the swap to the breaker" : "the landing";
        } else if (digSentAt >= 0 && clientTicks - digSentAt <= WarpPace.slowestRecentLanding() + 2) {
            waitReason = "the server's answer to the dig";
        } else if (!com.killer560.hub.util.DigWindow.mayDigOrHold(n.dig)
                || !com.killer560.hub.util.DigAim.heardOrHoldUse(client, player, n.dig)) {
            waitReason = "the server hearing the look";
        } else {
            LOGGER.info("[Path] digging {} out of the next warp's line", n.dig.toShortString());
            digSentAt = clientTicks;
            com.killer560.hub.autoroutes.RouteExecutor.digOut(client, player, n.dig);
        }
    }

    /** The block {@code hop} lands on, cast in the world as it is now, or null (a hop's own position is where it starts). */
    private static BlockPos landing(ClearNode hop) {
        if (hop instanceof ClearNode.EtherNode d && d.dig != null) {
            return d.behindDig();
        }
        TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(
                new Vec3(hop.pos.x, hop.pos.y + TeleportUtils.eyeHeight(true), hop.pos.z), hop.yaw, hop.pitch, 61.0);
        return hit.succeeded() ? hit.pos() : null;
    }

    /**
     * The last warp of a plan just searched lands ({@code land}) off its goal (a block came into its line during the search;
     * "arrived" only checks the server agreed with the cast). Plans again once per goal, so a planner fallback that always
     * ends further off still flies.
     */
    private static boolean endsOffGoal(BlockPos land, BlockPos to, int tileIdx) {
        if (heldReplans > 0 || land == null || !EtherwarpPathfinder.missesGoal(land, to, tileIdx)) {
            return false;
        }
        heldReplans++;
        LOGGER.info("[Path] the plan's last warp now ends on {}, not at its goal {} (the world changed while it was"
                + " searched) - planning again", land.toShortString(), to.toShortString());
        return true;
    }

    /** Straight down from where the search started, and out of its first spot's reach ({@link ClearNode#inside}). */
    private static boolean fellWhilePlanning(Vec3 at, Vec3 from) {
        double dx = at.x - from.x;
        double dy = from.y - at.y;
        double dz = at.z - from.z;
        return dy > 0 && dx * dx + dz * dz < 1.0e-4 && dy * dy > 0.1;
    }

    /** Plans thrown away because he came down while they were searched ({@link #fellWhilePlanning}) - for the testkit. */
    private static int fellReplans;

    public static int fellReplans() {
        return fellReplans;
    }

    /** A search's result was taken by the client thread's task queue between two ticks, not by a START's wait. */
    private static boolean handedBackLate;
    /** Test hook (docs/TESTING-HOOKS.md): every search hands its result back 60 ms late, between ticks. */
    private static volatile boolean testLateSearch;

    public static void testLateSearch(boolean on) {
        testLateSearch = on;
        handedBackLate = false;   // a search handed back before the switch is not counted after it
    }

    /** Test hook (docs/TESTING-HOOKS.md): the next search on a graph not warm finds nothing, out of time. */
    private static volatile boolean testColdMiss;

    private static void sleepIfTestLate() {
        if (!testLateSearch) {
            return;
        }
        try {
            Thread.sleep(60);   // testkit: the result misses the START's wait and comes between ticks
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Test hook (docs/TESTING-HOOKS.md): no one-warp trip skips the search ({@link #etherDirectFast} declines). */
    private static boolean testSearchEveryTrip;

    public static void testSearchEveryTrip(boolean on) {
        testSearchEveryTrip = on;
    }

    private static int lateSearchStarts;

    /** Searched trips taken between ticks whose first warp went from the next START (testkit 1127-sim-ac-tripfirstuse). */
    public static int lateSearchStarts() {
        return lateSearchStarts;
    }

    /**
     * tl1127-trip-firstuse: a search that outlasted the START's wait came in between ticks, and its queue then waited for
     * the hop it worked out to go from the START after (sendNow off): a tick standing still on the trip's first warp
     * (7 of 56 trips on 1127-sim-ac-tripfirstuse's floor, 3 ticks each). It goes as a search taken in the tick does: from
     * this START, its swap first. The sneak was down through the search (forceSneakNow), so the server has heard it.
     */
    private static void lateSearchStart() {
        if (!handedBackLate) {
            return;
        }
        handedBackLate = false;
        List<ClearNode> started = nodes;
        if (lastPressTick == clientTicks - 1 && started != null && !started.isEmpty() && gateHold == null && !sendNow
                && issued.isEmpty() && pendingInteract == null) {
            lateSearchStarts++;
            sendFromThisTick(started);
        }
    }

    /**
     * The search {@link #plan} started last and its hand-back (run once, by whichever comes first: the next tick's START
     * waiting for it, or the client thread's task queue). acoptimal-next2-1125: a searched trip took 1-4 ms on the planner
     * but its result reached the client thread only after the tick had ended, so every multi-warp trip after a kill left a
     * tick late (137 of 251 warps over the 1020-sim-ac-speed floors).
     */
    private static volatile java.util.concurrent.Future<?> searchFuture;
    private static volatile java.util.concurrent.atomic.AtomicReference<Runnable> searchBack;
    /** How long a tick's START waits for that search before letting the tick go without it (the result then comes next tick). */
    private static final long SEARCH_WAIT_NANOS = 4_000_000L;
    /** The pending search is an etherwarp trip's from where he stands (not one through the shut gate): its sneak may go down now. */
    private static boolean searchSneak;

    private static void runHandBack(java.util.concurrent.atomic.AtomicReference<Runnable> back) {
        Runnable r = back == null ? null : back.getAndSet(null);
        if (r != null) {
            r.run();
        }
    }

    /** Once per search, at the first START after it: wait up to {@link #SEARCH_WAIT_NANOS}, then take its result now. */
    private static void awaitSearch() {
        java.util.concurrent.Future<?> f = searchFuture;
        if (f == null) {
            return;
        }
        searchFuture = null;
        try {
            f.get(SEARCH_WAIT_NANOS, java.util.concurrent.TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException
                 | java.util.concurrent.CancellationException e) {
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        runHandBack(searchBack);
        List<ClearNode> started = nodes;
        if (lastPressTick == clientTicks && started != null && !started.isEmpty() && gateHold == null && !sendNow) {
            // Searched within the tick: it goes as a cached trip does, this tick (its swap first, then the use).
            searchesInTick++;
            sendFromThisTick(started);
        }
    }

    private static int searchesInTick;

    /** Searched trips whose result was taken in the START of the tick after the search began (testkit 1125-sim-ac-searchtick). */
    public static int searchesInTick() {
        return searchesInTick;
    }

    /**
     * killer560 (to-do Doc, 2026-11-01): "if i click on a room while in green room in interactive map before the dungeon
     * opens it will obviously always fail. same for if i activate the auto pilot. make those plan their route then but
     * wait till the door is open and can etherwarp through it to actually go." The gate blocks a trip was planned through
     * while its first warp waits; null when nothing waits on the gate.
     */
    private static java.util.List<BlockPos> gateHold;
    private static int gateHoldTicks;
    /** The room gate {@link #plan} may read as air for {@link #fallingTo}: a lever dropped it and nothing else leads out. */
    private static java.util.List<BlockPos> fallingGate;
    private static BlockPos fallingTo;
    /** The gate waited for is such a room gate, not the entrance's. */
    private static boolean gateFalls;
    /** Ticks before a falling gate opens that the sneak for the first warp goes down: he is free until then. */
    private static final int GATE_SNEAK_TICKS = 3;

    /** A trip that found no plan through the shut gate: planned again the tick the gate opens. */
    /** {@code atTick}: also planned again on that client tick (-1: only when the gate opens). */
    private record GateRetry(BlockPos to, int tileIdx, Runnable complete, boolean exact, java.util.List<BlockPos> gate,
                             long atTick) {
    }

    private static GateRetry gateRetry;

    /** Test hook: whether a trip is waiting on the entrance gate (planned and held, or waiting to plan). */
    public static boolean waitingForGate() {
        return gateHold != null || gateRetry != null;
    }

    /** Test hook: ticks the last gate hold lasted (or has lasted so far). */
    public static int gateHoldTicks() {
        return gateHoldTicks;
    }

    /**
     * The green room's gate while the run has not started, or null. Before the run there is no dungeon map (Hypixel hands
     * it over at the start, and the sim's stand-in follows it), and the Entrance's doorway is shut with the gate's
     * infested chiseled stone bricks (what DoorScanner knows an entrance door by on Hypixel, and what the sim builds).
     * Found from the layout's entrance door cell, never by searching the floor.
     */
    /** The last {@link #closedEntranceGate} found only bricks with the map in hand: the start's own tick. */
    private static boolean gateBricksUnderMap;

    static java.util.List<BlockPos> closedEntranceGate(Minecraft client, DungeonLayout layout) {
        if (client.level == null) {
            return null;
        }
        boolean map = com.killer560.hub.livemap.HeldMap.available();
        gateBricksUnderMap = false;
        java.util.List<BlockPos> out = new ArrayList<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (!entranceDoor(layout, idx)) {
                continue;
            }
            BlockPos c = DungeonLayout.doorBlock(idx);
            // acclears-1126 (his 11-26 runs, logger): 1 tick after Mort's line Hypixel turns the gate's bricks into
            // BARRIERS, and only about 15 ticks later into air. In between the map is in hand, and a trip planned then
            // met the barriers (no warp chain, "no way on foot" four ticks running): the barriers are the gate too, but
            // only while one stands in the doorway itself (a doorway is never shut for good).
            boolean barrierGate = client.level.getBlockState(c).is(net.minecraft.world.level.block.Blocks.BARRIER)
                    || client.level.getBlockState(c.above()).is(net.minecraft.world.level.block.Blocks.BARRIER);
            // autopilot-prerun-1126: on the start's own tick the map is in hand while the bricks still stand (the barriers
            // come a tick later), and the first trip planned in that world found nothing and failed (11 ticks lost after
            // the gate opened). Bricks in the doorway itself are the gate too.
            boolean brickGate = map && (com.killer560.hub.livemap.LiveMapFeature.realBlock.apply(client.level, c).is(net.minecraft.world.level.block.Blocks.INFESTED_CHISELED_STONE_BRICKS)
                    || com.killer560.hub.livemap.LiveMapFeature.realBlock.apply(client.level, c.above()).is(net.minecraft.world.level.block.Blocks.INFESTED_CHISELED_STONE_BRICKS));
            if (map && !barrierGate && !brickGate) {
                continue;
            }
            gateBricksUnderMap |= map && !barrierGate;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    for (int dy = -2; dy <= 5; dy++) {
                        m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                        net.minecraft.world.level.block.state.BlockState st = com.killer560.hub.livemap.LiveMapFeature.realBlock.apply(client.level, m);
                        if ((!map || brickGate) && st.is(net.minecraft.world.level.block.Blocks.INFESTED_CHISELED_STONE_BRICKS)
                                || barrierGate && st.is(net.minecraft.world.level.block.Blocks.BARRIER)) {
                            out.add(m.immutable());
                        }
                    }
                }
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** The green room's gate (its bricks before the start, its barriers just after) still shuts the Entrance. */
    public static boolean entranceGateShut() {
        Minecraft client = Minecraft.getInstance();
        return closedEntranceGate(client, DungeonLayout.current()) != null;
    }

    /** Is the Entrance's door: so typed, or a door with the Entrance room on a side (the map types it a normal door, and
     *  before the map an Entrance whose roof overhangs its doorway once left it no door at all, acclears-1126). */
    public static boolean entranceDoor(DungeonLayout layout, int idx) {
        if (layout.doorType(idx) == DungeonLayout.DOOR_ENTRANCE) {
            return true;
        }
        if (!layout.isDoor(idx)) {
            return false;
        }
        int gx = idx % DungeonLayout.GRID;
        int[] sides = gx % 2 == 1 ? new int[]{idx - 1, idx + 1} : new int[]{idx - DungeonLayout.GRID, idx + DungeonLayout.GRID};
        for (int cell : sides) {
            int room = cell < 0 || cell >= DungeonLayout.GRID * DungeonLayout.GRID ? -1 : layout.roomOfCell(cell);
            com.killer560.hub.roomdatabase.RoomEntry e = room < 0 ? null : layout.entry(room);
            if (e != null && "ENTRANCE".equals(e.type)) {
                return true;
            }
        }
        return false;
    }

    private static java.util.Set<Long> packed(java.util.List<BlockPos> blocks) {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (BlockPos p : blocks) {
            out.add(EtherSearch.pack(p.getX(), p.getY(), p.getZ()));
        }
        return out;
    }

    private static boolean gateOpen(Minecraft client, java.util.List<BlockPos> gate) {
        if (gateFalls && LevelEtherGrid.gateLeft() == 0) {
            return true;   // down, or long overdue: planned again from the world as it is
        }
        for (BlockPos p : gate) {
            if (!client.level.getBlockState(p).isAir()) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return true while a queue waits on the entrance gate this tick (nothing else of it runs). The tick the gate reads
     * open the first warp is re-aimed from where he stands and goes that same tick; a trip with no plan yet is planned.
     */
    private static boolean tickGate(Minecraft client) {
        GateRetry retry = gateRetry;
        if (retry != null && client.level != null && (gateOpen(client, retry.gate())
                || retry.atTick() >= 0 && clientTicks >= retry.atTick())) {
            gateRetry = null;
            LOGGER.info("[Path] the gate is open - planning the waiting trip to {}", retry.to().toShortString());
            goalExact = retry.exact();
            plan(retry.to(), retry.tileIdx(), retry.complete());
            return true;
        }
        java.util.List<BlockPos> gate = gateHold;
        if (gate == null) {
            return false;
        }
        List<ClearNode> current = nodes;
        if (current == null || current.isEmpty() || !issued.isEmpty() || client.level == null) {
            gateHold = null;
            return false;
        }
        gateHoldTicks++;
        if (gateOpen(client, gate)) {
            gateHold = null;
            reaimFirstHop(client);
            String impossible = client.player == null ? null : implausible(client.player.position(), nodes, hopRange());
            if (impossible != null) {
                // The world beyond the gate is not what it was planned in: plan again from here, at once.
                LOGGER.warn("[Path] the gate opened, but the plan made through it cannot happen: {}", impossible);
                offPath("the plan through the gate was impossible (" + impossible + ")", onComplete);
                return true;
            }
            LOGGER.info("[Path] the {} gate opened after {} tick(s) held - the first warp goes now", gateFalls ? "falling" : "entrance",
                    gateHoldTicks);
            // Planned ahead and primed while it waited: the warp goes on this tick, as a queue planned ahead does.
            sendNow = true;
            return false;
        }
        ticksSinceProgress = 0;
        waitReason = gateFalls ? "waiting for the gate to open" : "waiting for the run to start (the entrance gate is shut)";
        // Ready to go the tick the gate opens with the sneak down only: his own item stays in hand and his look his, so his
        // right clicks while it waits go with them (with the AOTV swapped in for the whole hold each was an AOTV use on his
        // look, 1126-hx-firsttrip-gate-same-use). The swap and the turn go in the warp's own tick, ahead of its use, as
        // any first hop's do (ClearNode.doTeleport, doInteract): no tick added.
        if (!gateFalls || LevelEtherGrid.gateLeft() <= GATE_SNEAK_TICKS) {
            primeFirstWarp(client, current, false);
        }
        return true;
    }

    /**
     * {@code hit} as the planner reads it, where the client's world gives another answer: nothing (nothing within 61
     * blocks, or a chunk the client does not have; refusing it kept his M7 Ice Fill trip from ever starting,
     * fullclear-1016 run 036), or a crusher wall standing now, which the send waits for.
     */
    static TeleportUtils.RaycastResult asPlanned(Vec3 eye, float yaw, float pitch, TeleportUtils.RaycastResult hit) {
        BlockPos at = hit.pos();
        if (Minecraft.getInstance().level == null || at != null && com.killer560.hub.crushers.CrusherField.planFlags(
                at.getX(), at.getY(), at.getZ(), 0, 1, 0) != 1) {
            return hit;
        }
        EtherSearch planned = new EtherSearch(new LevelEtherGrid(Minecraft.getInstance().level));
        double[] look = new double[3];
        EtherSearch.look(yaw, pitch, look);
        return planned.cast(eye.x, eye.y, eye.z, eye.x + look[0] * 61.0, eye.y + look[1] * 61.0,
                eye.z + look[2] * 61.0) != EtherSearch.LANDS ? hit
                : new TeleportUtils.RaycastResult(true, new BlockPos(planned.hitX, planned.hitY, planned.hitZ), null);
    }

    /**
     * Why a planned path cannot happen as planned, or null. Each hop is cast exactly as {@link ClearNode.EtherNode}
     * will cast it (its stand, sneaking eye, float yaw and pitch): it must land, within the hop range (the block's
     * center at most {@code range + 1} from the eye - the server refuses anything past its own reach), and on the
     * next hop's stand. The first hop must start where he is. Together that also bounds the warps against the
     * distance: no N-warp plan reaches further than N hop ranges. Client thread.
     */
    static String implausible(Vec3 from, List<ClearNode> path, double range) {
        if (path.isEmpty()) {
            return null;
        }
        if (path.get(0).pos.distanceTo(from) > 1.5) {
            return String.format(java.util.Locale.US, "its first warp starts %.1f blocks from him",
                    path.get(0).pos.distanceTo(from));
        }
        for (int i = 0; i < path.size(); i++) {
            ClearNode n = path.get(i);
            if (n instanceof ClearNode.EtherNode d && d.dig != null) {
                continue;   // cast by the planner with the block gone
            }
            Vec3 eye = new Vec3(n.pos.x, n.pos.y + TeleportUtils.eyeHeight(true), n.pos.z);
            TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(eye, n.yaw, n.pitch, 61.0);
            hit = asPlanned(eye, n.yaw, n.pitch, hit);
            if (!hit.succeeded() || hit.pos() == null) {
                return "warp " + (i + 1) + " lands nowhere" + (hit.pos() == null ? "" : " (stops at " + hit.pos().toShortString()
                        + (hit.state() == null ? "" : " " + hit.state().getBlock()) + ")") + String.format(java.util.Locale.US,
                        " - from %.2f, %.2f, %.2f look %.2f/%.2f", n.pos.x, n.pos.y, n.pos.z, n.yaw, n.pitch);
            }
            double reach = eye.distanceTo(Vec3.atCenterOf(hit.pos()));
            if (reach > range + 1.0) {
                return String.format(java.util.Locale.US, "warp %d reaches %.1f blocks, past the %.0f-block range",
                        i + 1, reach, range);
            }
            if (i + 1 < path.size()) {
                Vec3 next = path.get(i + 1).pos;
                Vec3 land = new Vec3(hit.pos().getX() + 0.5, hit.pos().getY() + 1.05, hit.pos().getZ() + 0.5);
                if (!landedOn(land, next, LAND_XZ, LAND_Y)) {
                    return String.format(java.util.Locale.US, "warp %d lands %.1f blocks from where warp %d starts",
                            i + 1, land.distanceTo(next), i + 2);
                }
            }
        }
        return null;
    }

    /**
     * A path searched before it is asked for (killer560, 2026-10-15: "it needs to predict when it is going to finish auto
     * routing a room that way the very next tick it starts etherwarping to the next room"). Auto Secret searches the trip
     * to the next room from where the route it is running will leave him, while the route runs; when that trip is then
     * asked for, {@link #plan} runs it at once instead of searching again.
     *
     * @param to      the goal block ({@link #etherPath}/{@link #etherPathExact}), or the tile's fallback block
     * @param tileIdx the tile of a tile trip ({@link #etherPathToTile}), -1 for a block
     * @param from    where the plan starts (the feet position it was searched from)
     */
    private record Preplan(BlockPos to, int tileIdx, boolean exact, Vec3 from, List<EtherwarpPathfinder.Node> path,
                           Object level, long madeMs) {
    }

    private static volatile Preplan preplan;
    /** The queue now running was planned ahead: each hop goes out on the tick it is worked out (see {@link #onTickStart}). */
    private static boolean sendNow = false;
    /** The tick a pre-planned queue swapped to its item on: no use goes out on that tick (held-item first, use next). */
    private static long swappedOnTick = Long.MIN_VALUE;
    /** The tick a swap went out at once from inside a tick ({@link #swapById}): ahead of that tick's use, so the use may follow. */
    private static long swappedInTickOn = Long.MIN_VALUE;
    /** A pre-planned trip may wait at most this long for the request that matches it. */
    private static final long PREPLAN_MAX_AGE_MS = 60_000L;

    /** The client tick, counted before any other START handler runs: the testkit and Auto Secret compare ticks with it. */
    public static long clientTick() {
        return clientTicks;
    }

    /**
     * Keeps {@code path} (searched on the planner thread from {@code from}) for the next {@link #plan} of the same goal.
     * Client thread. A newer offer replaces an older one.
     */
    public static void offerPreplan(Vec3 from, BlockPos to, int tileIdx, boolean exact, List<EtherwarpPathfinder.Node> path) {
        Minecraft client = Minecraft.getInstance();
        if (path == null || path.isEmpty() || client.level == null) {
            inflight = null;
            if (awaiting != null) {
                releaseAwaiting("the search planning ahead found nothing");
            }
            return;
        }
        preplan = new Preplan(to, tileIdx, exact, from, List.copyOf(path), client.level, System.currentTimeMillis());
        inflight = null;
        LOGGER.info("[Path] planned ahead: {} warp(s) from {} to {}{}", path.size(), fmt(from), to.toShortString(),
                tileIdx >= 0 ? " (tile " + tileIdx + ")" : "");
        if (awaiting != null) {
            Awaiting a = awaiting;
            awaiting = null;
            if (a.gen() == pendingGen) {
                pathPending = false;
            }
            if (a.gen() == generation && client.player != null) {
                goalExact = a.exact();
                if (!adoptPreplan(a.to(), a.tileIdx(), a.complete(), client.player)) {
                    plan(a.to(), a.tileIdx(), a.complete());
                }
            }
        }
    }

    /**
     * Plans the exact trip ahead, from where he stands, to the first of {@code goals} a plan really lands on: a near
     * landing is no use to a caller with several blocks to choose from, and each found out by a trip costs a search and the
     * ticks it takes. {@code chosen} gets that goal (the first when none is landed on) on the client thread.
     */
    public static void planAheadFirst(List<BlockPos> goals, java.util.function.Consumer<BlockPos> chosen) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            chosen.accept(goals.get(0));
            return;
        }
        Vec3 from = player.position();
        DungeonLayout layout = DungeonLayout.capture();
        EtherwarpPathfinder.PathConfig cfg = pathConfig();
        double range = hopRange();
        firstLandable(goals, 0, from, cfg, range, layout, chosen);
    }

    /**
     * One goal a turn, behind anything waited on. {@code i} counts the floor graph's look at each goal (it gives way to a
     * waiting trip), then, only if it lands none, the full search of each.
     */
    private static void firstLandable(List<BlockPos> goals, int i, Vec3 from, EtherwarpPathfinder.PathConfig cfg,
            double range, DungeonLayout layout, java.util.function.Consumer<BlockPos> chosen) {
        onPlannerSlice(() -> {
            int next = i + 1;
            BlockPos to = goals.get(i % goals.size());
            List<EtherwarpPathfinder.Node> path = null;
            try {
                if (tripSearchWaiting()) {
                    next = i;
                } else if (i < goals.size()) {
                    EtherwarpPathfinder.CachePlan plan =
                            EtherwarpPathfinder.planForCache(from, to, -1, cfg, range, layout, true);
                    if (plan != null && to.equals(plan.lastLanding())) {
                        path = plan.path();
                    } else if (EtherwarpPathfinder.gaveWay()) {
                        next = i;
                    }
                } else {
                    List<EtherwarpPathfinder.Node> found =
                            EtherwarpPathfinder.findDungeonPath(from, to, cfg, range, layout, true);
                    if (to.equals(EtherwarpPathfinder.lastLanding(found, range))) {
                        path = found;
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.warn("[InteractiveMap] Path search ahead failed: {}", e.toString());
            }
            if (path == null && next < 2 * goals.size()) {
                firstLandable(goals, next, from, cfg, range, layout, chosen);
                return;
            }
            BlockPos goal = path == null ? goals.get(0) : to;
            List<EtherwarpPathfinder.Node> found = path;
            Minecraft.getInstance().execute(() -> {
                if (found != null) {
                    offerPreplan(from, goal, -1, true, found);
                }
                chosen.accept(goal);
            });
        });
    }

    /**
     * Searches the tile trip that may be asked for in a tick or two, from where he stands, in a trip's turn on the planner
     * thread: that trip then starts on a finished path, or waits for this search. The floor graph only, and it gives way to any
     * other trip. Client thread.
     */
    static void planTileAhead(BlockPos to, int tileIdx, Vec3 from, DungeonLayout layout) {
        planAhead(to, tileIdx, false, from, layout);
    }

    private static Vec3 aheadFrom;
    private static BlockPos aheadTo;

    /** The same for the block {@code to} from {@link #landingAhead}, once per landing and block: {@link #goOnAhead} takes it. */
    public static void searchAhead(Vec3 land, BlockPos to) {
        if (land != aheadFrom || !to.equals(aheadTo)) {
            aheadFrom = land;
            aheadTo = to;
            planAhead(to, -1, true, land, DungeonLayout.capture());
        }
    }

    private static void planAhead(BlockPos to, int tileIdx, boolean exact, Vec3 from, DungeonLayout layout) {
        EtherwarpPathfinder.PathConfig cfg = pathConfig();
        double range = hopRange();
        inflight = new Inflight(to, tileIdx, exact, from);
        tripQueued.incrementAndGet();
        TRIPS.add(new java.util.concurrent.FutureTask<>(() -> {
            tripQueued.decrementAndGet();   // from here on only a real trip is one to give way to
            EtherwarpPathfinder.CachePlan plan = null;
            EtherwarpPathfinder.lastWayInOnly = false;
            try {
                if (!tripSearchWaiting()) {
                    plan = EtherwarpPathfinder.planForCache(from, to, tileIdx, cfg, range, layout, exact);
                    sleepIfTestLate();
                }
            } catch (Throwable e) {
                LOGGER.warn("[Path] the search ahead to {} failed: {}", to.toShortString(), e.toString());
            }
            List<EtherwarpPathfinder.Node> found = plan == null || EtherwarpPathfinder.lastWayInOnly ? null : plan.path();
            Minecraft.getInstance().execute(() -> offerPreplan(from, to, tileIdx, exact, found));
        }, null));
        PLANNER.execute(() -> {
        });
    }

    /** Drops a path planned ahead (its goal is no longer wanted). */
    public static void dropPreplan() {
        preplan = null;
        aheadTo = null;
        inflight = null;
        if (awaiting != null) {
            releaseAwaiting("the path planned ahead was dropped");
        }
    }

    /** A goal whose path is being planned ahead right now (on the planner thread), from where. */
    private record Inflight(BlockPos to, int tileIdx, boolean exact, Vec3 from) {
    }

    private static volatile Inflight inflight;

    /** A trip asked for while the path planned ahead for it was still being searched: it takes that path when it comes. */
    private record Awaiting(BlockPos to, int tileIdx, boolean exact, Runnable complete, int gen) {
    }

    private static Awaiting awaiting;

    /**
     * The planner thread has picked the goal it is planning ahead for: a trip to it asked for before the search is done
     * waits for that search instead of queueing a second one behind it. Any thread (posted to the client thread).
     */
    public static void preplanStarted(Vec3 from, BlockPos to, int tileIdx, boolean exact) {
        Minecraft.getInstance().execute(() -> inflight = new Inflight(to, tileIdx, exact, from));
    }

    /** The search planning ahead found nothing (or was abandoned): a trip waiting on it searches for itself. */
    public static void preplanFailed() {
        Minecraft.getInstance().execute(() -> {
            inflight = null;
            if (awaiting != null) {
                releaseAwaiting("the search planning ahead found nothing");
            }
        });
    }

    /** The trip that was waiting on a search planning ahead plans for itself after all. Client thread. */
    private static void releaseAwaiting(String why) {
        Awaiting a = awaiting;
        awaiting = null;
        if (a == null) {
            return;
        }
        if (a.gen() == pendingGen) {
            pathPending = false;
        }
        if (a.gen() != generation) {
            return;
        }
        LOGGER.info("[Path] {} - searching", why);
        goalExact = a.exact();
        plan(a.to(), a.tileIdx(), a.complete());
    }

    /** Whether a trip search of the map ({@link #etherPath} and its kin) or a plan a route waits on is queued or running:
     *  searches planning ahead for later give way to it. Any thread. */
    public static boolean tripSearchWaiting() {
        return tripQueued.get() > 0 || plansWaitedOn.get() > 0;
    }

    /** Whether a trip or another feature's plan is waited for, up to its result in the client thread's hands. Any thread. */
    private static boolean planWaiting() {
        return pathPending || tripSearchWaiting() || externalPlans.get() > 0;
    }

    /** {@link #plan} searches queued or running on the planner thread. Until its result was handed to the client
     *  thread {@link #pathPending} stays set, and a room order giving way to it spun (17,216 slices in 953 ms, his 11-21
     *  log). */
    private static final java.util.concurrent.atomic.AtomicInteger tripQueued =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Runs the path planned ahead for this goal, if there is one and it still starts where he stands: within a third of a
     * block of its start as planned, or else with its first warp aimed again from where he really is at the same landing
     * block (a route's last node leaves him anywhere in its ring). Checked like any plan ({@link #implausible}).
     * @return true when the queue started
     */
    private static boolean adoptPreplan(BlockPos to, int tileIdx, Runnable complete, LocalPlayer player) {
        Preplan p = preplan;
        if (p == null) {
            return false;
        }
        aheadTo = null;   // used or dropped below: a second pass through the room asks for it again
        boolean same = tileIdx >= 0 ? p.tileIdx() == tileIdx : p.tileIdx() < 0 && p.to().equals(to) && (p.exact() || !goalExact);
        Minecraft client = Minecraft.getInstance();
        if (!same || p.level() != client.level || System.currentTimeMillis() - p.madeMs() > PREPLAN_MAX_AGE_MS) {
            if (!same) {
                LOGGER.info("[Path] the path planned ahead was for {} - this trip goes to {}: searching", p.to().toShortString(),
                        to.toShortString());
            }
            preplan = null;
            return false;
        }
        preplan = null;
        return runPlanned(p.path(), p.from(), to, tileIdx, complete, player, "planned ahead", null);
    }

    /** Why the last {@link #runPlanned} would not run its path (for the cache's drop line). */
    private static String plannedRefusal = "";

    /**
     * Runs a path searched before it was asked for (a preplan, a precomputed trip) if it still holds from where he stands:
     * within a third of a block of its start as planned, or else with its first warp aimed again from where he really is
     * at the same landing block (a route's last node leaves him anywhere in its ring). Checked like any plan
     * ({@link #implausible}); with {@code lastLanding}, its last hop must still land on that block.
     * @return true when the queue started
     */
    private static boolean runPlanned(List<EtherwarpPathfinder.Node> path, Vec3 from, BlockPos to, int tileIdx,
                                      Runnable complete, LocalPlayer player, String source, BlockPos lastLanding) {
        Vec3 at = startFeet(player);
        List<ClearNode> list = new ArrayList<>();
        for (EtherwarpPathfinder.Node n : path) {
            list.add(ClearNode.toEther(n));
        }
        boolean reaimed = false;
        if (at.distanceTo(from) > 0.3) {
            ClearNode.EtherNode first = aimedFrom(at, ClearNode.toEther(path.get(0)));
            if (first == null) {
                plannedRefusal = "its first landing cannot be seen from where he stands";
                LOGGER.info("[Path] the path {} started {} blocks from where you are and its first landing cannot be seen"
                        + " from here - searching", source, String.format(java.util.Locale.ROOT, "%.1f", at.distanceTo(from)));
                return false;
            }
            list.set(0, first);
            reaimed = true;
        }
        String impossible = implausible(at, list, hopRange());
        if (impossible == null && EtherwarpPathfinder.refusesFirst(TripCache.refusedLandings(at), path, lastLanding)) {
            impossible = "its first warp never landed from here before";
        }
        if (impossible == null && lastLanding != null) {
            ClearNode last = list.get(list.size() - 1);
            Vec3 eye = new Vec3(last.pos.x, last.pos.y + TeleportUtils.eyeHeight(true), last.pos.z);
            TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(eye, last.yaw, last.pitch, 61.0);
            if (!hit.succeeded() || !lastLanding.equals(hit.pos())) {
                impossible = "its last warp lands on " + (hit.pos() == null ? "nothing" : hit.pos().toShortString())
                        + ", not " + lastLanding.toShortString();
            }
        }
        if (impossible != null) {
            plannedRefusal = impossible;
            LOGGER.info("[Path] the path {} does not hold from here ({}) - searching", source, impossible);
            return false;
        }
        goalTo = to;
        goalTile = tileIdx;
        goalComplete = complete;
        pressNanos = System.nanoTime();
        lastPathFailed = false;
        lastFailReason = null;
        String again = reaimed ? String.format(java.util.Locale.ROOT, " (first warp aimed again: he stands %.2f from its"
                + " planned start)", at.distanceTo(from)) : "";
        if (source.startsWith("planned ahead")) {
            LOGGER.info("[Path] running {} warp(s) {} from {} to {}{} - no search", list.size(), source, fmt(at), to, again);
        } else {
            // The same shape as a searched plan's line (the testkit reads "running N warp(s) from (...) to ..."), and why.
            LOGGER.info("[Path] running {} warp(s) from {} to {}{} - no search, {}", list.size(), fmt(at), to, again, source);
        }
        ModChat.log(CHAT, ModChat.text(source.startsWith("planned ahead") ? "Path planned ahead" : "Path precomputed"),
                ModChat.dim(" (" + list.size() + " warps)"));
        startQueue(list, complete);
        if (testGate != null) {
            // testkit 1126-hx-firsttrip-gate-same-*: held as a first trip through the shut gate is (tickGate primes it and
            // lets it go the tick the blocks are air).
            gateHold = testGate;
            gateFalls = false;
            gateHoldTicks = 0;
            testGate = null;
        } else {
            sendFromThisTick(list);
        }
        improveInBackground(path, to, tileIdx, DungeonLayout.capture());
        return true;
    }

    /** A queue that starts with no wait (planned ahead, cached, or searched within the tick): its hops go as worked out. */
    private static void sendFromThisTick(List<ClearNode> list) {
        sendNow = true;
        compDelay = 0;
        // The item now, on the tick the queue starts: the first warp then waits only for the sneak.
        boolean late = handBack;
        if (list.get(0) instanceof ClearNode.EtherNode && !holdingAny(AOTV) && !late) {
            // Asked for from a START handler (a route that just ended, an Auto Clear trip), the swap goes now and the
            // first use may follow it this tick (onTickStart). Asked for from an END handler (Auto Secret's decide, his
            // toggle key) or a task between ticks (a search planned ahead coming in), the swap goes with the NEXT tick (util/HotbarSelect: after this tick's
            // client_tick_end it was GrimAC Post, testkit 62-argrim-1016-autosecret-key), and that is the tick no use
            // goes on.
            boolean now = com.killer560.hub.util.HotbarSelect.inTick();
            if (swapById(AOTV)) {
                swappedOnTick = now ? clientTicks : clientTicks + 1;
            }
        }
    }

    /** The precomputed trip the running queue came from (TripCache), dropped if the queue goes wrong. */
    private static TripCache.Entry cachedRun;
    /** The client tick the last queue started on (a press answered at once starts it on the press's own tick). */
    private static long lastPressTick = -1;

    public static long lastPressTick() {
        return lastPressTick;
    }

    /**
     * Runs the precomputed trip for this goal from where he stands, if there is one and it holds now (TripCache): the
     * same checks as a path planned ahead, and its last warp must still land where it was planned. One that does not hold
     * is dropped and the trip is searched as usual, at once.
     */
    private static boolean adoptCached(BlockPos to, int tileIdx, Runnable complete, LocalPlayer player) {
        TripCache.Entry e = TripCache.find(startFeet(player), to, tileIdx, goalExact);
        if (e == null) {
            if (TripCache.counting()) {
                TripCache.miss();
            }
            return false;
        }
        if (e.outgrown()) {
            // Planned before the full graph knew as much as now: its fresh search (a few ms) can be warps shorter, and the
            // cache plans this trip again within the second (testkit 147). While the graph re-warms that search is one short
            // look, and this trip goes if it finds nothing.
            boolean warm = EtherwarpPathfinder.fullWarm();
            inHand = warm ? null : fromHere(e, startFeet(player));
            LOGGER.info("[Path] precomputed trip ({} warp(s)) is from before the full graph {} - searching", e.warps(),
                    warm ? "was warm" : "knew as much");
            if (TripCache.counting()) {
                TripCache.miss();
            }
            return false;
        }
        String source = String.format(java.util.Locale.ROOT, "precomputed (phase %d, %.1f s old%s)", e.phase(),
                e.ageMs() / 1000.0, e.stale() ? ", to be planned again" : "");
        if (!runPlanned(e.path(), e.from(), to, tileIdx, complete, player, source, e.lastLanding())) {
            TripCache.reject(e, plannedRefusal);
            return false;
        }
        TripCache.hit(e);
        cachedRun = e;
        return true;
    }

    /** The stored trip {@link #adoptCached} left for one quick look at the re-warming full graph: flown if that finds nothing. */
    private static List<EtherwarpPathfinder.Node> inHand;

    /** A stored trip's warps with the first aimed from {@code at}; null when its landing cannot be seen from there. */
    private static List<EtherwarpPathfinder.Node> fromHere(TripCache.Entry e, Vec3 at) {
        if (at.distanceTo(e.from()) <= 0.3) {
            return e.path();
        }
        EtherwarpPathfinder.Node n = e.path().get(0);
        ClearNode.EtherNode first = aimedFrom(at, ClearNode.toEther(n));
        if (first == null) {
            return null;
        }
        List<EtherwarpPathfinder.Node> path = new ArrayList<>(e.path());
        path.set(0, new EtherwarpPathfinder.Node(at.x, at.y, at.z, n.pos, first.yaw, first.pitch));
        return path;
    }

    /** Test hook (docs/TESTING-HOOKS.md): the next queue run without a search waits for these blocks to be air. */
    private static java.util.List<BlockPos> testGate;

    public static void testGate(java.util.List<BlockPos> blocks) {
        testGate = blocks;
    }

    private static final String[] AOTV = {"ASPECT_OF_THE_VOID"};

    /**
     * A queue planned ahead can be asked for on the very tick a warp landed him (the start node's route ended there at
     * once), standing 0.05 above the block, and a marginal look planned from the block's own height did not land from
     * there (2026-10-15, 144: "Failed from ..." and a fresh search) - as a route's own warp fired on its landing tick
     * re-aims (LESSONS-AUTOMATION, chain timing). So, about to send its first warp: that warp aimed again from exactly
     * where he is now at the landing block it was planned for (a look planned from a spot a few hundredths off can miss).
     * @return false when he has fallen from the plan's first spot to where that block is out of sight
     */
    private static boolean reaimFirstHop(Minecraft client) {
        List<ClearNode> current = nodes;
        if (current == null || current.isEmpty() || !(current.get(0) instanceof ClearNode.EtherNode first)
                || client.player == null || flightStart) {
            return true;
        }
        Vec3 at = client.player.position();
        if (at.distanceTo(first.pos) < 0.001) {
            return true;
        }
        position = null;   // aimed again or not, the hop is judged from where he is now (firstHopOffPlan)
        ClearNode.EtherNode aimed = aimedFrom(at, first);
        if (aimed == null) {
            return !fellWhilePlanning(at, first.pos);
        }
        List<ClearNode> swapped = new ArrayList<>(current);
        swapped.set(0, aimed);
        nodes = swapped;
        return true;
    }

    private static ClearNode.EtherNode noAimHop;
    private static Vec3 noAimAt;

    /** A plan's first warp aimed from {@code at} at the block it was planned for; null when he cannot see it from there. */
    private static ClearNode.EtherNode aimedFrom(Vec3 at, ClearNode.EtherNode first) {
        Vec3 eye0 = new Vec3(first.pos.x, first.pos.y + TeleportUtils.eyeHeight(true), first.pos.z);
        TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(eye0, first.yaw, first.pitch, 61.0);
        if (!hit.succeeded() || hit.pos() == null) {
            return null;
        }
        Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z);
        TeleportUtils.Rotation rot = TeleportUtils.getEtherwarpDirection(eye, hit.pos(), hopRange() + 1.0);
        // Settled off the planned height, the sample points can miss a sliver the planner's finer aim still sees: tried
        // once per hop and spot (a held hop asks every tick).
        if (rot == null && at.distanceToSqr(first.pos) <= 0.09 && (first != noAimHop || !at.equals(noAimAt))) {
            rot = TeleportUtils.reaim(eye, hit.pos(), hopRange() + 1.0, first.yaw, first.pitch);
            noAimHop = rot == null ? first : null;
            noAimAt = at;
        }
        // points[1] is the landing: hopHeld judges the way-out hold by its room.
        return rot == null ? null : new ClearNode.EtherNode(at, rot.yaw(), rot.pitch(), 0xFFA500,
                List.of(eye, Vec3.atLowerCornerOf(hit.pos())));
    }

    /**
     * Auto Secret's last-node wait (killer560, 2026-10-15: "It needs a wait timeout at the last node of 6 ticks at max if
     * all secrets are not collected by the time it hits that node. If during those 6 ticks the room is fully cleared then
     * it should leave the next tick"). While held, a queue that has not sent its first warp waits with the sneak down and
     * the item in hand, so the warp goes on the very tick it is let go. Released by {@link #setHold}(false), by any cancel,
     * or on its own after {@link #HOLD_MAX_TICKS}.
     */
    private static boolean hold = false;
    private static int holdTicks = 0;
    /** A safety net only: the holder lets go itself (Auto Secret's waits are bounded well inside this). */
    private static final int HOLD_MAX_TICKS = 200;
    /** Whether the held warp keeps the sneak down. Let go while a secret is taken: Hypixel gives a crouched click to a
     *  chest or lever, but a button or other click may still be the held item's. */
    private static boolean holdSneak = true;
    /** A route's UNSNEAK node let go: no hold presses the sneak again until the hold ends or the route sneaks itself. */
    private static boolean unsneaked;

    public static void setHold(boolean value) {
        hold = value;
        holdTicks = 0;
        unsneaked &= value;
        holdSneak = !unsneaked;
    }

    /** See {@link #holdSneak}. Only while held; {@link #setHold} puts it back on. */
    public static void setHoldSneak(boolean value) {
        holdSneak = value && !unsneaked;
    }

    public static boolean isHeld() {
        return hold;
    }

    /** A queue is held and has not sent its first warp: he has not been moved by it yet. */
    public static boolean heldAtStart() {
        return hold && issued.isEmpty() && syncDelay == 0;
    }

    /** @return true while the queue is held this tick (nothing else of it runs) */
    private static boolean tickHold(Minecraft client) {
        if (!hold) {
            return false;
        }
        if (++holdTicks > HOLD_MAX_TICKS) {
            LOGGER.info("[Path] a held queue was never let go - going after {} ticks", HOLD_MAX_TICKS);
            hold = false;
            return false;
        }
        List<ClearNode> current = nodes;
        if (current == null || current.isEmpty() || !issued.isEmpty() || syncDelay != 0) {
            return false;   // nothing waiting to start (or it already has): the hold only keeps a first warp back
        }
        ticksSinceProgress = 0;
        if (current.get(0) instanceof ClearNode.EtherNode first && firstHopKept(client.player, first)) {
            return true;
        }
        waitReason = "held for the room's last secrets";
        primeFirstWarp(client, current, true);
        return true;
    }

    /**
     * A held first warp made ready to go the tick it is let go: the AOTV in hand, the sneak down and the body turned to
     * its look, so the server has heard the look before the use. Used by both holds ({@link #tickHold}, {@link #tickGate});
     * without {@code inHand} (the gate hold) the sneak only.
     */
    private static void primeFirstWarp(Minecraft client, List<ClearNode> current, boolean inHand) {
        boolean screen = com.killer560.hub.util.ModScreens.blocksRoute(client);
        // Never under a container, and hands off while Kill Mimic fights the mimic of a chest just opened: the hold swapped
        // the AOTV back and turned the body to the first warp, so every sceptre use went out as an AOTV use at the warp's
        // pitch and the mimic never died (fullclear-1016 run 010, Cage).
        active = current.get(0) instanceof ClearNode.EtherNode && !screen && holdSneak
                && !Activities.isRunning("autoroutes.mimic");
        if (active && inHand && !holdingAny(AOTV) && !hasSwappedThisTick && swapById(AOTV)) {
            swappedOnTick = clientTicks;
        }
        // A secret clicked while held (Secret Aura, AOTV in hand) leaves that click unpaired, and the first warp would
        // spend a tick turning so the server hears its look first (util/RightClick). Turned now, while it waits - only
        // with no click coming (holdSneak), as the aura's own turn and click must not be moved under it.
        if (active && inHand && client.player != null) {
            reaimFirstHop(client);
            if (nodes != null && !nodes.isEmpty() && nodes.get(0) instanceof ClearNode.EtherNode first) {
                LocalPlayer player = client.player;
                float yaw = player.getYRot() + Mth.wrapDegrees(first.yaw - player.getYRot());
                float pitch = Mth.clamp(first.pitch, -90f, 90f);
                if (com.killer560.hub.util.RightClick.mustTurnFirst(player, null, yaw, pitch, null)) {
                    BODY.turn(player, yaw, pitch);
                }
            }
        }
    }

    /**
     * "Already there", said once per goal every couple of seconds. An auto that keeps asking for a block it can
     * never quite reach (Auto Tic Tac Toe's chest trip, 2026-10-04: a hundred of these in four seconds) no longer
     * floods the chat; the request is still answered every time.
     */
    private static void alreadyThere(BlockPos to) {
        queueWayIn = false;
        long now = System.currentTimeMillis();
        if (to.equals(lastAlreadyThereGoal) && now - lastAlreadyThereMs < 2000L) {
            return;
        }
        lastAlreadyThereGoal = to;
        lastAlreadyThereMs = now;
        ModChat.log(CHAT, ModChat.text("Already there"));
    }

    /** Runs a hop list another feature built itself (Etherwarp Hopper, Auto Fairy Souls). There is no goal to plan
     *  again to, so if it goes wrong it stops and says why. */
    public static void clearPath(List<ClearNode> path, Runnable complete) {
        goalTo = null;
        goalTile = -1;
        goalComplete = null;
        replans = 0;
        heldReplans = 0;
        replanPending = false;
        // Dungeon Autopilot's trips, Etherwarp Hopper, Auto Fairy Souls: a swap to the AOTV goes back after the hops, or
        // his clicks after landing rode it (1129-hx-beamsexit-same-use, legs 2-5: his click right after the warp).
        armHandBack(true);
        startQueue(path, complete);
    }

    /** When the plan now running was asked for (the press, or the replan), for the press-to-first-warp line. */
    private static long pressNanos;
    /** Bumped whenever a queue starts or stops: an improvement for an older one is thrown away. */
    private static volatile int improveGen;
    private static volatile EtherwarpPathfinder.Prover improving;
    /** How long one try at the rest of the trip may run before it starts again from further along. */
    private static final long IMPROVE_SLICE_NANOS = 1_500_000_000L;
    private static final ExecutorService IMPROVER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-mapimprove");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private static void stopImproving() {
        improveGen++;
        EtherwarpPathfinder.Prover p = improving;
        if (p != null) {
            p.cancel();
        }
        improving = null;
    }

    /**
     * killer560 (2026-10-11): "The interactive map must START moving near-instantly on a click [...] get it as close as
     * physically possible within that instant start." The press flies the floor graph's plan at once; meanwhile this
     * looks, off every game thread, for the rest of the trip in fewer warps - from the start of a warp he has not made
     * yet to the goal, with the exact search (EtherwarpPathfinder.remainderProver) - and swaps the rest of the queue
     * for it on the client thread if he has not reached that warp yet. A try that is not done in
     * {@link #IMPROVE_SLICE_NANOS} starts again from a warp further along (a smaller problem); a try that proves the rest
     * already the fewest ends it. A long trip is over before its rest is proved, so its next warps are searched a few at
     * a time first ({@link ExactWarpSearch#inFlight}). Client thread.
     */
    private static void improveInBackground(List<EtherwarpPathfinder.Node> plan, BlockPos to, int tileIdx,
                                            DungeonLayout layout) {
        if (plan.size() < 3) {
            return;   // two warps: the first is already going, and the second is one warp - it cannot get shorter
        }
        int gen = improveGen;
        long t0 = System.nanoTime();
        IMPROVER.submit(() -> {
            int k = 1;
            if (plan.size() > ExactWarpSearch.WINDOW + 1) {
                ExactWarpSearch.Shorter s;
                try {
                    s = EtherwarpPathfinder.shorterInFlight(plan, to, tileIdx, layout,
                            () -> gen == improveGen ? warpsMade(plan.size()) : plan.size());
                } catch (RuntimeException e) {
                    LOGGER.warn("[Path] improving the trip failed: {}", e.toString());
                    return;
                }
                if (s != null) {
                    double ms = (System.nanoTime() - t0) / 1e6;
                    Minecraft.getInstance().execute(() -> splice(gen, plan.get(s.at()).vec(),
                            EtherwarpPathfinder.toNodes(s.rest()), s.at(), plan.size() - s.at(), ms));
                    return;
                }
                k = warpsMade(plan.size()) + 1;
            }
            while (gen == improveGen) {
                int left = plan.size() - k;
                if (left < 2) {
                    return;
                }
                EtherwarpPathfinder.Prover p;
                try {
                    p = EtherwarpPathfinder.remainderProver(plan.get(k).vec(), to, tileIdx, left, layout);
                } catch (RuntimeException e) {
                    LOGGER.warn("[Path] improving the trip failed: {}", e.toString());
                    return;
                }
                if (p == null) {
                    return;
                }
                improving = p;
                if (gen != improveGen) {
                    p.cancel();
                    return;
                }
                List<EtherwarpPathfinder.Node> better;
                try {
                    better = p.run(System.nanoTime() + IMPROVE_SLICE_NANOS);
                } catch (RuntimeException e) {
                    LOGGER.warn("[Path] improving the trip failed: {}", e.toString());
                    return;
                }
                if (better != null) {
                    int from = k;
                    double ms = (System.nanoTime() - t0) / 1e6;
                    Minecraft.getInstance().execute(() -> splice(gen, plan.get(from).vec(), better, from, left, ms));
                    return;
                }
                if (p.proven()) {
                    LOGGER.info("[Path] the rest of the trip from warp {} ({} warp(s)) is already the fewest (proved"
                            + " in {} ms)", k + 1, left, String.format(java.util.Locale.ROOT, "%.0f",
                            (System.nanoTime() - t0) / 1e6));
                    return;
                }
                // Not done in its slice: again from the next warp he has not made, at least one further on.
                k = Math.max(k + 1, warpsMade(plan.size()) + 1);
            }
        });
    }

    /**
     * A plan through the shut entrance gate is made room by room (the floor graph reads the gate shut), often with more
     * warps than there need be, and the in-flight search never looks at the first ones. While it waits for the gate they
     * are searched with the gate read as air ({@link ExactWarpSearch#WINDOW} of a long trip), then the rest as any other
     * trip's. Client thread.
     */
    private static void fewestThroughGate(List<EtherwarpPathfinder.Node> plan, BlockPos to, int tileIdx,
                                          DungeonLayout layout, java.util.Set<Long> air) {
        if (plan.size() < 2) {
            return;
        }
        Vec3 from = plan.get(0).vec();
        int end = plan.size() > ExactWarpSearch.WINDOW + 1 ? ExactWarpSearch.WINDOW : plan.size();
        boolean whole = end == plan.size();
        int gen = improveGen;
        long t0 = System.nanoTime();
        IMPROVER.submit(() -> {
            List<EtherwarpPathfinder.Node> now = plan;
            try {
                EtherwarpPathfinder.Prover p = EtherwarpPathfinder.remainderProver(from, whole ? to : plan.get(end).pos,
                        whole ? tileIdx : -1, end, layout, air);
                if (p == null) {
                    return;
                }
                improving = p;
                if (gen != improveGen) {
                    p.cancel();
                    return;
                }
                List<EtherwarpPathfinder.Node> better = p.run(System.nanoTime() + IMPROVE_SLICE_NANOS);
                if (better != null && !EtherwarpPathfinder.refusesFirst(
                        com.killer560.hub.pathfinding.MoveHooks.refusedLandings.apply(from), better, whole ? to : plan.get(end).pos)) {
                    List<EtherwarpPathfinder.Node> joined = new ArrayList<>(better);
                    joined.addAll(plan.subList(end, plan.size()));
                    now = joined;
                    double ms = (System.nanoTime() - t0) / 1e6;
                    Minecraft.getInstance().execute(() -> splice(gen, from, joined, 0, plan.size(), ms));
                }
            } catch (RuntimeException e) {
                LOGGER.warn("[Path] improving the trip failed: {}", e.toString());
                return;
            }
            improveInBackground(now, to, tileIdx, layout);
        });
    }

    /** How many warps of a queue that started {@code planned} long are done. Any thread; {@link #splice} looks again. */
    private static int warpsMade(int planned) {
        List<ClearNode> now = nodes;
        return planned - (now == null ? 0 : now.size());
    }

    /** Client thread: the rest of the queue from the warp starting at {@code at} becomes {@code better}. */
    private static void splice(int gen, Vec3 at, List<EtherwarpPathfinder.Node> better, int k, int left, double ms) {
        List<ClearNode> current = nodes;
        if (gen != improveGen || current == null) {
            return;
        }
        int i = -1;
        for (int j = 0; j < current.size(); j++) {
            if (current.get(j).pos.distanceTo(at) < 0.01) {
                i = j;
                break;
            }
        }
        if (i < 0 || current.get(i) == activeNode) {
            LOGGER.info("[Path] a shorter rest of the trip ({} warp(s) for {}) came after he had passed warp {}", better
                    .size(), left, k + 1);
            return;
        }
        List<ClearNode> swapped = new ArrayList<>(current.subList(0, i));
        for (EtherwarpPathfinder.Node n : better) {
            swapped.add(ClearNode.toEther(n));
        }
        nodes = trimmedForGoal(swapped);
        LOGGER.info("[Path] improved the rest of the trip in flight: from warp {}, {} warp(s) instead of {} (found in {}"
                + " ms)", k + 1, better.size(), left, String.format(java.util.Locale.ROOT, "%.0f", ms));
    }

    private static void startQueue(List<ClearNode> path, Runnable complete) {
        if (com.killer560.hub.macrostop.MacroStop.movementHeld()) {
            LOGGER.info("[Path] {} warp(s) not run: Map Cycler is working", path.size());
            setExternalOwner(false);
            cancel();
            return;
        }
        cachedRun = null;
        lastPressTick = clientTicks;
        if (!holdingAny(AOTV)) {
            handBefore = -1;   // a replan with the warp item in hand keeps his slot
        }
        stopImproving();
        sendNow = false;
        if (syncDelay != 0) {
            finishSettleNow();
        }
        queueWayIn = false;
        nodes = new ArrayList<>(trimmedForGoal(path));
        queueWarps = nodes.size();
        queueSeq++;
        position = null;
        pendingInteract = null;
        onComplete = complete;
        pendingCompletion = null;
        issued.clear();
        confirmed = 0;
        usesAtQueueStart = com.killer560.hub.util.RightClick.usesSent();
        LocalPlayer player = Minecraft.getInstance().player;
        lastGood = player == null ? null : startFeet(player);
        // The route's landing: its teleport then reads as leaving him where the path starts, and the path is aimed there.
        flightStart = player != null && !lastGood.equals(player.position());
        if (flightStart) {
            position = new double[]{lastGood.x, lastGood.y, lastGood.z};
            LOGGER.info("[Path] starting from the landing of the route's warp still in flight {}", fmt(lastGood));
        }
        positionPacketsSeen = positionPackets;
        ticksSinceProgress = 0;
        waitReason = null;
    }

    /**
     * A new queue starts while the last trip still waits out its arrival settle (Auto Secret's next trip, asked for the
     * tick the route on that trip's landing ended): that trip is over - its arrival counts and its completion runs now,
     * instead of the new queue waiting behind the settle and the old completion being dropped by it.
     */
    private static void finishSettleNow() {
        Runnable callback = pendingCompletion;
        boolean owner = externalOwner;
        Vec3 expected = issued.isEmpty() ? null : issued.get(issued.size() - 1);
        syncDelay = 0;
        syncWaitTicks = 0;
        pendingCompletion = null;
        issued.clear();
        confirmed = 0;
        LocalPlayer player = Minecraft.getInstance().player;
        if (!queueWayIn && expected != null && player != null && landedOn(player.position(), expected, 1.5, 3.0)) {
            arrivalSeq++;
            arrivalMs = System.currentTimeMillis();
            arrivalPos = player.position();
        }
        LOGGER.info("[Path] the last trip's arrival settle was cut short by the next trip");
        if (callback != null) {
            callback.run();
        }
        externalOwner = owner;
    }

    /** Lets another feature run its own hop queue here while the Interactive Map's own toggles are off. */
    public static void setExternalOwner(boolean value) {
        externalOwner = value;
    }

    /**
     * Queues the next hop's use. {@code from} is the feet position the look was worked out from and {@code block} the
     * etherwarp block it lands on (null for a non-sneaking teleport): a hop held back by util/RightClick is aimed again
     * from where he stands when it goes (he falls while he waits - the hop is planned from a landing 1.05 up), the way Auto
     * Routes' {@code reaimIfMoved} does.
     */
    public static void queueInteract(float yaw, float pitch, Vec3 from, BlockPos block, String[] items) {
        pendingInteract = new float[]{yaw, pitch};
        pendingItems = items;
        pendingFrom = from;
        pendingBlock = block;
        pendingHeldTicks = 0;
        pendingQueuedTick = clientTicks;
    }

    private static Vec3 pendingFrom;
    private static BlockPos pendingBlock;
    /** The items the queued hop may use (its node's), checked in hand again when it goes. */
    private static String[] pendingItems;
    /** Quiet re-plans this goal has made for a held hop that had no ray left ({@link #MAX_HELD_REPLANS} at most). */
    private static int heldReplans;
    private static final int MAX_HELD_REPLANS = 2;

    /**
     * The hop held back by util/RightClick has no ray to its block from where he rests now (he stands 0.05 lower than
     * the landing it was planned from, and a marginal aim does not survive that). Nothing was sent for it, so this is not a
     * correction: the goal is planned again from here, no alarm and no chat line - at most {@link #MAX_HELD_REPLANS} times a
     * goal, then the planned look goes as it stands. False = no goal to plan again (a list another feature built), or the
     * cap: the caller sends the planned look.
     */
    private static boolean replanHeldHop(Vec3 at) {
        if (goalTo == null || heldReplans >= MAX_HELD_REPLANS) {
            return false;
        }
        heldReplans++;
        LOGGER.info("[Path] Warp: held {} tick(s), no ray from {} lands on {} - planning the goal again from here ({}/{})",
                pendingHeldTicks, fmt(at), pendingBlock.toShortString(), heldReplans, MAX_HELD_REPLANS);
        if (!issued.isEmpty()) {
            issued.remove(issued.size() - 1);   // the hop that never went out: its landing is not coming
        }
        return planGoalAgain();
    }

    /** {@code RightClick.usesSent} as the queue started: a teleport from a use up to this one is not its warp's. */
    private static int usesAtQueueStart;

    /** Drops the queue and plans its goal again from where he is: no alarm, no chat line, not counted. False = no goal. */
    private static boolean planGoalAgain() {
        if (goalTo == null) {
            return false;
        }
        BlockPos to = goalTo;
        int tile = goalTile;
        Runnable complete = goalComplete;
        dropQueue();
        replanGoal(to, tile, complete, false);
        return true;
    }

    /** Keeps a goal for {@link #tickReplan}, the sneak down meanwhile; {@code standing}: not before he stands. */
    private static void replanGoal(BlockPos to, int tile, Runnable complete, boolean standing) {
        goalTo = to;
        goalTile = tile;
        goalComplete = complete;
        replanPending = true;
        replanWaitTicks = 0;
        replanStanding = standing;
        replanWarm = false;
        replanPackets = positionPackets + (strayDue() ? strayWarps : 0);
        replanBy = lastHopTick() + WarpPace.landingDueTicks() + 1;
        replanLag = hopLags.isEmpty() ? ServerLag.mark() : hopLags.get(hopLags.size() - 1);
        searchSneak = true;
    }

    /** Ticks the queued hop has waited for the server to hear its look (util/RightClick). */
    private static int pendingHeldTicks;
    /** The longest crusher cycle ({@code Crushers.ALL}) and a little: past it the hop times out like any other. */
    private static final int CRUSHER_WAIT_TICKS = 330;
    private static long pendingQueuedTick;

    /**
     * A hop whose use util/RightClick judged the server would take as an unpaired block click's second half (its 1.8 ray
     * met a block this client could not click, and no look with agreeing rays landed): its look, block and spot, the tick
     * it went, and its landing's index in {@link #issued}. Nothing is queued behind it; with no landing inside
     * {@code RightClick.eatenRetryTicks} it is sent again - that use cleared the stored click, so the second one fires.
     * Before (fullclear-1016, his sim run 17:00:06): the next four hops chained off a landing that never came, all refused.
     */
    private static float[] eatenHop;
    private static BlockPos eatenBlock;
    private static Vec3 eatenFrom;
    private static long eatenAt;
    private static long eatenLag;
    private static int eatenIndex;
    private static int eatenResends;

    /** Hops sent again after an eaten use - read by the testkit. */
    public static int eatenResends() {
        return eatenResends;
    }

    /** Sends an eaten hop again once its round trip has passed with no landing; drops it once its landing is answered. */
    private static void tickEatenHop() {
        if (eatenHop == null) {
            return;
        }
        if (confirmed > eatenIndex || issued.size() <= eatenIndex) {
            eatenHop = null; // it landed after all (or the queue went): nothing to send again
            return;
        }
        if (clientTicks - eatenAt <= com.killer560.hub.util.RightClick.eatenRetryTicks() + ServerLag.ticksSince(eatenLag)) {
            waitReason = "a hop the server took as a block click's second half";
            return;
        }
        LOGGER.info("[Path] Warp: no landing {} tick(s) after a use the server took as the block click's second half - the "
                + "click is paired now, sending the hop again", clientTicks - eatenAt);
        pendingInteract = eatenHop;
        pendingBlock = eatenBlock;
        pendingFrom = eatenFrom;
        pendingHeldTicks = 0;
        eatenHop = null;
        eatenResends++;
        ticksSinceProgress = 0;
    }

    public static void cancel() {
        resetGoal();
        handBack = false;   // a slot to give back (backSlot) still goes back
        nextHandBack = false;
        handBefore = -1;
        gateHold = null;
        gateRetry = null;
        eatenHop = null;
        hopHold = null;
        goalFastArrival = false;
        trimGoal = null;
        awaiting = null;
        // A search still running is dropped when it answers: the next press must not be refused as "already searching".
        pathPending = false;
        stopImproving();
        noteStrayWarps();
        sendNow = false;
        hold = false;
        goalTo = null;
        goalTile = -1;
        goalComplete = null;
        replanPending = false;
        issued.clear();
        confirmed = 0;
        nodes = null;
        position = null;
        pendingInteract = null;   // a held hop left queued went ticks later, with the next owner's body on the move: GrimAC BadPacketsJ (hopclick-flags-1203)
        compDelay = 2;
        onComplete = null;
        pendingCompletion = null;
        // The arrival sync belongs to the path being canceled, so drop it too. Left running it kept
        // isBusy() true for up to 49 more ticks (the 40-tick position-packet wait plus the 9-tick settle)
        // with no completion callback left to run - long enough that the Interactive Map's retarget
        // (killer560, 2026-09-29: "If I click a different room mid path...") would look like it did nothing.
        syncDelay = 0;
        syncWaitTicks = 0;
        generation++;
    }

    /** Called from the position-packet mixin (network and client thread). */
    public static void onServerPositionPacket() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (moveFrom == null && player != null) {
            moveFrom = player.position();   // before vanilla applies it (the mixin sits ahead of that)
        }
        positionPacketSeen = true;
        positionPackets++;
    }

    /** The queue's hops whose use went out: {@link #issued} counts the one still held too, and no landing of that one can be late. */
    private static int sentHops() {
        return issued.size() - (pendingInteract != null ? 1 : 0);
    }

    /** The landing of {@link #issued}'s hop {@code index} came: timed from its own use, not from the tick a hop held for mana was planned. */
    private static void noteHopLanded(int index) {
        int hop = hopSends.size() - sentHops() + index;
        if (hop >= 0 && hop < hopSends.size()) {
            WarpPace.noteLandingTicks(clientTicks - hopSends.get(hop), hopLags.get(hop));
        }
    }

    /** The server has run every use sent and a hop of this queue got no teleport: refused, and nothing is still to come. */
    private static boolean hopRefused() {
        return confirmed < sentHops() && com.killer560.hub.util.ChestWindows.ran(com.killer560.hub.util.RightClick.lastUseSequence());
    }

    /** The newest confirmed hop closed a burst sent in one tick (2 or more hops): a clean burst for the width ceiling. */
    private static void noteBurstAnswered() {
        int at = hopSends.size() - sentHops() + confirmed;
        if (at < 2 || at > hopSends.size()) return;
        long last = hopSends.get(at - 1);
        if (at < hopSends.size() && hopSends.get(at) == last) return;
        int width = 1;
        while (at - 1 - width >= 0 && hopSends.get(at - 1 - width) == last) {
            width++;
        }
        if (width > 1) com.killer560.hub.zpew.ZeroPingEtherwarp.cleanBurst(width);
    }

    /** The tick's movement packet still has to report a hop's look: the body is not given back before it (BadPacketsJ). */
    private static boolean hopWentThisTick() {
        return lastHopTick() == clientTicks;
    }

    private static long lastHopTick() {
        return hopSends.isEmpty() ? -1 : hopSends.get(hopSends.size() - 1);
    }

    /** The unanswered warps of a queue being dropped: their landings are ours, not corrections, for a couple of s. */
    private static void noteStrayWarps() {
        if (hopRefused()) {
            strayWarps = 0;   // the server has run them all: no landing is still to come, and the new plan waits for none
            return;
        }
        int unanswered = sentHops() - confirmed;
        if (unanswered > 0) {
            strayWarps = (strayDue() ? strayWarps : 0) + unanswered;
            strayUntilMs = System.currentTimeMillis() + Math.max(2000L, PingTracker.roundTripTicks() * 100L);
            strayLag = ServerLag.mark();
        }
    }

    /** A landing of a dropped queue may still arrive (its unanswered warps, for a couple of s and any server stall). */
    private static boolean strayDue() {
        return strayWarps > 0 && System.currentTimeMillis() <= strayUntilMs + ServerLag.msSince(strayLag);
    }

    /** Uses this class sent itself (its hops, a node's click), counted from {@link com.killer560.hub.util.RightClick#usesSent}. */
    private static int ownUses;
    /** Uses another feature sent, as last counted, and how many of their landings may still be on the way. */
    private static int foreignSeen;
    private static int foreignCredit;
    private static long foreignUntilMs;
    private static long foreignLag;
    /** Position packets read as another feature's landing rather than a correction, ever - the testkit reads it. */
    private static int foreignLandings;

    public static int foreignLandings() {
        return foreignLandings;
    }

    /** Late landings of a dropped queue that arrived after the next queue started, and first hops aimed again from where
     *  the server had him, ever - the testkit reads them. */
    private static int strayLandings;
    private static int firstHopReaims;

    public static int strayLandings() {
        return strayLandings;
    }

    public static int firstHopReaims() {
        return firstHopReaims;
    }

    /** Counts the uses other features (Auto Ice Fill's hops, a puzzle's chest warp, Auto Routes) sent since the last look. */
    private static void collectForeignUses() {
        int foreign = com.killer560.hub.util.RightClick.usesSent() - ownUses;
        if (foreign > foreignSeen) {
            foreignCredit = Math.min(foreignCredit + foreign - foreignSeen, 8);
            foreignUntilMs = System.currentTimeMillis() + 2000L;
            foreignLag = ServerLag.mark();
        }
        foreignSeen = foreign;
    }

    /**
     * True (and one credit spent) when a use another feature of ours sent in the last ~2 s can account for this position
     * packet: its own warp landing, which that feature judges, not a server correction of the map's trip. His Mod Only Test
     * log (2026-10-15 15:54:08): a trip to Ice Fill had every landing answered and was in its arrival settle when Auto Ice
     * Fill began hopping; each 1-block hop read as "the server moved you off the last landing", then "while waiting to plan
     * again", 88 alarms in one crossing, and the replan of the old goal kept warping him back to the start while the chest
     * claim warped him to the chest. A server move with no use of ours behind it still reports.
     */
    private static boolean anotherFeaturesLanding() {
        collectForeignUses();
        if (foreignCredit > 0 && System.currentTimeMillis() <= foreignUntilMs + ServerLag.msSince(foreignLag)) {
            foreignCredit--;
            foreignLandings++;
            return true;
        }
        foreignCredit = 0;
        return false;
    }

    /**
     * Server position packets while a path is being SEARCHED or waits to be planned again, with no queue of ours
     * running: a correction (chat line + alarm, util/ServerCorrections) unless it is a late landing of the queue just
     * dropped. The search started from where he stood, so its plan is thrown away and the goal planned again from where
     * the server put him - never counted against {@link #MAX_REPLANS} (mod rule 2026-10-06: a correction never stops
     * anything). Until 2026-10-07 these packets were not looked at at all: the plan then started "not on the path's
     * first spot", which replanned as an ordinary failure with no alarm, and a second one in a click stopped the path
     * (testkit 131-sim-auto-clear, whose server teleport landed while Auto Clear's trip was being planned).
     */
    private static boolean movedWhilePlanning(int packets, Vec3 at, Vec3 before, boolean searching) {
        double moved = before == null ? ServerCorrections.lastMoveDistance() : at.distanceTo(before);
        if (moved < CORRECTION_MIN_MOVE || searching && planFrom != null && landedOn(at, planFrom, LAND_XZ, LAND_Y)) {
            return false;   // not moved, or he has arrived where the search started (a route's warp landing)
        }
        if (strayDue()) {
            int ours = Math.min(strayWarps, packets);
            strayWarps -= ours;
            LOGGER.info("[Path] {} landing(s) of the dropped path arrived while planning - not a correction", ours);
            if (ours >= packets) {
                return true;
            }
        }
        if (anotherFeaturesLanding()) {
            LOGGER.info("[Path] moved {} blocks {} by another feature's own warp - not a correction",
                    String.format(java.util.Locale.US, "%.1f", moved), searching ? "while planning" : "while waiting to plan again");
            return true;
        }
        serverCorrections++;
        String when = searching ? "while the path was being planned" : "while waiting to plan again";
        LOGGER.warn("[Path] the server moved you {} blocks {} - planning again from {}",
                String.format(java.util.Locale.US, "%.1f", moved), when, fmt(at));
        ServerCorrections.report("Interactive Map", "(" + when + ") - planning again from here", moved);
        return true;
    }

    /** Called from the keyboard-input mixin: the reference forces shift while an etherwarp node is current or next. */
    public static boolean shouldForceSneak() {
        sneakMixinApplied = true;
        boolean real = forceSneakNow();
        if (real && nextGoesPlain()) {
            // The sneak goes up for one use; the pause behind it is kept sneaking as if it had stayed down.
            realSneakTick = sneakForcedTick = clientTicks;
            return false;
        }
        if (real) {
            realSneakTick = clientTicks;
        }
        boolean on = (real || linger(Minecraft.getInstance())) && (holdSneak || !hold) && menuStoodTick < clientTicks - 1;
        if (on) {
            sneakForcedTick = clientTicks;
            if (!real) {
                lingered++;
            }
        }
        return on;
    }

    /** The client tick Inventory Walk last stood him up for his menu packet ({@link #menuStoodUp}). */
    private static long menuStoodTick = Long.MIN_VALUE;
    /** The last client tick the keyboard input was given the path's sneak. */
    private static long sneakForcedTick = Long.MIN_VALUE;

    /** Ticks the sneak is kept past the last thing that asked for it, between two of Auto Secret's actions. */
    private static final int LINGER_TICKS = 8;
    private static long realSneakTick = Long.MIN_VALUE / 2;

    /** Ticks the sneak was down only because it was kept, ever - for the testkit. */
    private static int lingered;

    public static int lingeredTicks() {
        return lingered;
    }

    /** A route's sneak went into this tick's input. */
    public static void noteSneak() {
        realSneakTick = sneakForcedTick = clientTicks;
        unsneaked = false;
    }

    /** A route's UNSNEAK node let go: that sneak is not kept for the action after the route. */
    public static void dropSneak() {
        realSneakTick = Long.MIN_VALUE / 2;
        unsneaked = true;
    }

    /**
     * The gap between two of Auto Secret's or Auto Clear's actions (a route's end, a room cleared, the next trip still
     * being decided): a sneak already down stays down, so the next warp does not wait for the server to hear it again. Never while anything
     * moves him, has a screen open, or needs him standing.
     */
    private static boolean linger(Minecraft client) {
        if (sneakForcedTick < clientTicks - 1 || clientTicks - realSneakTick > LINGER_TICKS || hold && !holdSneak
                || !(com.killer560.hub.autoclear.ClearHooks.secretRunning.getAsBoolean()
                || com.killer560.hub.autoclear.ClearHooks.clearBusy.getAsBoolean())
                || com.killer560.hub.autoclear.ClearHooks.standDue.getAsBoolean() || com.killer560.hub.pathfinding.ShortWalk.isDriving()
                || com.killer560.hub.util.ModScreens.blocksAutomation(client) || screenTick >= clientTicks - 1
                || com.killer560.hub.modules.Modules.installed("autoroutes")
                && com.killer560.hub.autoroutes.RouteExecutor.isRunning()) {
            return false;
        }
        var room = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        if (room != null && "PUZZLE".equalsIgnoreCase(room.type)) {
            return false;   // a puzzle auto clicks standing, as soon as it can
        }
        var o = client.options;
        return !(o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown() || o.keyJump.isDown()
                || o.keyUse.isDown() && !com.killer560.hub.autoclear.ClearHooks.castsCrouched.getAsBoolean())
                && !com.killer560.hub.cheatutils.SecretAuraFeature.clickDue(client);
    }

    /** Whether the sneak the server hears may be the path's (given this tick or the last). */
    public static boolean sneakIsOurs() {
        return sneakForcedTick >= clientTicks - 1;
    }

    /**
     * His container click, close or button went with the path's sneak heard, and Inventory Walk sent a stand-up before
     * it: the path yields its sneak through the next tick's input, so that input sends nothing (a second input in one
     * client tick is GrimAC BadPacketsZ) and the warp waits for the sneak to be heard again (62-argrim-1122-same-plan-openclick).
     */
    public static void menuStoodUp() {
        menuStoodTick = clientTicks;
    }

    /** The client tick {@link #primeNextWarp} last asked on: the sneak stays down through the tick after it. */
    private static long primedTick = Long.MIN_VALUE;
    /** The last client tick the sneak was asked for under an open screen. */
    private static long screenTick = Long.MIN_VALUE;

    /**
     * Auto Secret at a door Hypixel is opening (acrev-door-1122): the AOTV in hand and the sneak down while the door's
     * barriers stand, so the next trip's first warp goes the tick it is planned instead of spending a tick on each.
     * Asked again every tick it should last (an END handler: the swap goes with the next tick, as in {@link #runPlanned}).
     */
    public static void primeNextWarp() {
        if (!primeSneak()) {
            return;
        }
        primedTick = clientTicks;
        if (!holdingAny(AOTV) && !hasSwappedThisTick) {
            boolean now = com.killer560.hub.util.HotbarSelect.inTick();
            if (swapById(AOTV)) {
                swappedOnTick = now ? clientTicks : clientTicks + 1;
            }
        }
    }

    /**
     * {@link #primeNextWarp}'s sneak alone, the item left in hand: Auto Clear while an in-place Wither Impact's deaths come
     * back and a mob is left (acoptimal-next-1124), so a warp goes the tick the death is seen. Asked from a START handler,
     * it holds only this tick's input (not the next, as {@link #primeNextWarp}'s END-handler prime must): the tick the death
     * leads to a cast across, a hop or a walk instead, nothing asks again and that tick's input goes unsneaked
     * (acoptimal-next4-1125: primed while any mob is left, the cast across after it must not go with the crouched eye).
     * @return false under his open screen or the tick after it (nothing primed)
     */
    public static boolean primeSneak() {
        if (com.killer560.hub.util.ModScreens.blocksRoute(Minecraft.getInstance()) || screenTick >= clientTicks - 1) {
            return false;   // never under his open container, nor the tick after (primeFirstWarp's rule: a swap or sneak beside his click there)
        }
        castPrimedTick = clientTicks;
        return true;
    }

    /** The client tick {@link #primeSneak} last asked on: the sneak goes down in that tick's input only. */
    private static long castPrimedTick = Long.MIN_VALUE;

    /** {@link #primeSneak} was asked in this tick: a route that still drives him holds the sneak too. */
    public static boolean sneakPrimed() {
        return castPrimedTick == clientTicks;
    }

    private static boolean forceSneakNow() {
        // Not under a screen, nor in the tick it closed (his last click there may have gone this tick): a click while the
        // server hears the sneak is GrimAC MultiActionsC (testkit 1122-hx-doorprime-same-click).
        net.minecraft.client.gui.screens.Screen screen = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        if (screen != null && !com.killer560.hub.util.ModScreens.walkInventory.test(screen)) {
            screenTick = clientTicks;
            if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> && !com.killer560.hub.util.ModScreens.walkInventory.test(screen)) {
                // His menu is up: the warp waits unsneaked (ClearNode goes only once the sneak is heard), so none of his
                // clicks, closes or buttons there meets the sneak (MultiActionsC/D, 62-argrim-1122-same-plan-openclick).
                return false;
            }
        } else if ((primedTick >= clientTicks - 1 || castPrimedTick == clientTicks) && screenTick < clientTicks - 1) {
            return true;
        }
        if ((pathPending || replanPending) && searchSneak && (!hold || holdSneak)
                && (screen == null || com.killer560.hub.util.ModScreens.walkInventory.test(screen))) {
            // tl1127-trip-firstuse: an etherwarp trip is being searched; its first warp waits for the server to hear the
            // sneak, so the sneak goes down while the planner works rather than on the tick the plan comes in. Up while a
            // hold waits for a click (holdSneak): it goes down behind that click.
            return true;
        }
        if (!active) {
            return false;
        }
        List<ClearNode> current = nodes;
        return activeNode instanceof ClearNode.EtherNode
                || (current != null && !current.isEmpty() && current.get(0) instanceof ClearNode.EtherNode);
    }

    private static void onTickStart(Minecraft client) {
        // Every tick, so another feature's use is dated by when it went out, not by when a packet first asks about it.
        collectForeignUses();
        hasSwappedThisTick = swappedOnTick == clientTicks;
        if (client.level != lastLevel) {
            lastLevel = client.level;
            reset();
        }
        if (client.player == null) {
            return;
        }
        // A trip searched this tick (Auto Clear's START runs first) goes in this tick, as a cached or one-warp trip does.
        awaitSearch();
        lateSearchStart();
        hasSwappedThisTick = swappedOnTick == clientTicks;
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED
                && !(com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.AutoRoutesConfig.getInstance().isChargedChain())
                && (nodes != null && !nodes.isEmpty() || issued.size() > confirmed)) {
            // A path's warps are going out or in flight: nothing of it waits behind Blink Charge's answers.
            com.killer560.hub.blink.BlinkCharge.noteRoute("Interactive Map");
        }
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        // killer560: "the entire portion of interactive map is the teleport pathing" - there is no separate
        // pathing toggle any more, so Interactive Map itself being on is what keeps a queued path alive.
        if (!externalOwner && !cfg.isInteractiveMapEnabled() && (nodes != null || pathPending)) {
            // Said and counted as a failed trip: dropped in silence, it looked planned and he stood still.
            LOGGER.info("[Path] the trip to {} is dropped: {}", goalTo == null ? "?" : goalTo.toShortString(), MAP_OFF);
            cancel();
            lastPathFailed = true;
            failSeq++;
            lastFailReason = MAP_OFF;
        }
        EtherwarpPathfinder.hurryHelpers(planWaiting());
        // Keep the floor-wide etherwarp graph warm while he is in a dungeon, so a click only has to search it.
        // Auto Clear and a running Auto Secret plan the same trips with the map itself off (rlfe-searchtime-door-warm:
        // every warm-up then ran inside a trip's own search, 46-49 standing ticks a blood rush).
        if ((cfg.isInteractiveMapEnabled() || Activities.isRunning("autosecret")
                || com.killer560.hub.autoclear.AutoClearConfig.getInstance().isEnabled())
                && client.level != null && DungeonLayout.current().roomCount() > 0) {
            EtherwarpPathfinder.tickWarm(PLANNER, ClearExecutor::planWaiting, hopRange());
        }
        // Before this tick's hop: the body is given back once the path has no hop left to send.
        BODY.tick(client.player, aiming());
        tickHandBack(client, client.player);
        tickEatenHop();
        if (pendingInteract != null) {
            checkLandingsOnce(client);   // a landing off the plan drops the hop still held, before it goes from there
        }
        doInteract(client);
        updateDelays();
        applySneakFallback(client);
        tickPathSearch();
        checkLandingsOnce(client);
        // Behind the landings: a goal kept to be planned again is planned, and its first warp sent, in this tick.
        tickReplan(client);
        awaitSearch();
        hasSwappedThisTick = swappedOnTick == clientTicks;
        if (tickGate(client)) {
            return;
        }
        if (tickHold(client)) {
            return;
        }
        tickExit(client);
        if (!canNext()) {
            return;
        }
        if (issued.size() - confirmed >= maxLead()) {
            waitReason = "the server did not answer " + (issued.size() - confirmed) + " warp(s)";
            return;
        }
        if (sendNow && issued.isEmpty() && !reaimFirstHop(client) && planGoalAgain()) {
            return;
        }
        if (position == null) {
            Vec3 p = client.player.position();
            position = new double[]{p.x, p.y, p.z};
        }
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && !hasSwappedThisTick
                && com.killer560.hub.util.RightClick.itemUsesSent() == itemUsesAtTickStart) {
            if (chainInOneTick(client)) {
                waitReason = "the server hearing the sneak before the charged burst";
                return;
            }
            // A burst hop that found him on no spot of the path dropped the position: it is read again next tick.
            if (position == null || !canNext() || issued.size() - confirmed >= maxLead()) {
                return;
            }
        }
        if (warpCapReached()) {
            waitReason = "this tick already carries Multi Warps' cap";
            return;
        }
        handleQueue(position, nodes);
        // With a block click unpaired too (util/RightClick; held a tick until arwarp20-1202): doInteract asks for the turn
        // from the landing the server will have him on, this tick rather than next.
        if (sendNow && pendingInteract != null && (!hasSwappedThisTick || swappedInTickOn == clientTicks)) {
            // A queue planned ahead sends each hop on the tick it is worked out rather than the next: the same START slot,
            // ahead of this tick's movement packet, as the hop that would have gone next tick - one tick sooner, and the
            // pace between hops unchanged. A swap to the warp item sent earlier in this START (the trip's start, handleQueue)
            // went first, so the use follows it: vanilla's order, as Fast Leap and Auto Routes send it (acoptimal-next-1124:
            // waiting held every trip off the Hyperion a tick). A swap an END handler or task asked for goes with this tick
            // through util/HotbarSelect and still waits: its hop goes next tick.
            doInteract(client);
        }
    }

    /**
     * Charged Chain for a map path (mapchain-1110, killer560 2026-11-10: "it doesnt feel like it does all of the warps in
     * one tick"): the Etherwarp tab's Multi Warps for this trip's source (Auto Routes for Auto Secret / Auto Clear /
     * Pathfinding trips, else Interactive Map; zpewunify-1111). From the path's first hop, before this tick sends any use
     * (by its second hop the first confirm has backed the bank again, so it could never spend it). With Blink charging
     * and its bank covered, every hop left goes now, one banked tick each (each its own whole tick on the wire: the use,
     * his move at its look, the tick-end - GrimAC BadPacketsJ), until the path or the bank ends (never past it: GrimAC
     * Timer, mwtick-1111).
     */
    private static boolean chainInOneTick(Minecraft client) {
        if (nodes == null || nodes.isEmpty()
                || !com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().multiWarpsFor(hopSource())) {
            return false;
        }
        // The burst's uses all leave in one flush: a sneak sent in the same flush is not yet heard when the first use is
        // judged, so on Hypixel that use became an Instant Transmission and every landing after it slid one hop (acwaits3-1122,
        // his 11-21 log). Fire only once the sneak went out SNEAK_HEARD_TICKS ago: one tick was not enough, network jitter or a
        // late server tick still read both in one server tick (62-argrim-1122-mapchain-sneaklag, 12 of 12 judged unsneaked).
        // With a bank to spend the normal path waits too (true), so the whole chain still leaves in the one burst; the sneak
        // goes down now in a tick of its own (forceSneakNow reads active), since only a pending hop pressed it before and
        // holding the hop then held the sneak too (the 5570371237 deadlock).
        int max = com.killer560.hub.zpew.ZeroPingEtherwarp.chainMax();
        boolean sneakUnheard = sneakSentAt < 0 || clientTicks - sneakSentAt < SNEAK_HEARD_TICKS;
        // Waiting SNEAK_HEARD_TICKS for the sneak only pays when the burst saves more than that: with fewer than
        // BURST_MIN_HOPS warps ahead the hops go one a tick as without Multi Warp (acplan-mw-1203: every one- and two-warp
        // trip waited 3 ticks for the sneak, 6 ticks a trip against 3 with Multi Warp off, so Multi Warp ran the
        // same full-floor plan 2-4 s slower than off).
        if (sneakUnheard && etherHopsAhead(BURST_MIN_HOPS) < BURST_MIN_HOPS) {
            return false;
        }
        if (sneakUnheard && nodes.get(0) instanceof ClearNode.EtherNode
                && max > 1 && com.killer560.hub.blink.BlinkCharge.banked() > 0) {
            active = true;
            return true;
        }
        int spent = 0;
        int fired = 0;
        int idle = 0;
        int bank0 = com.killer560.hub.blink.BlinkCharge.banked();
        if ((bank0 < 1 || !Activities.isRunning("blinkcharge") || !com.killer560.hub.blink.BlinkCharge.shotCovered())
                && nodes.size() > 1 && nodes.get(0) instanceof ClearNode.EtherNode && nodes.get(1) instanceof ClearNode.EtherNode) {
            // Two warps in a row and no covered bank: they go one a tick, and it says why once.
            com.killer560.hub.zpew.ZeroPingEtherwarp.chainWentSingle(hopSource());
        }
        while (nodes != null && !nodes.isEmpty() && issued.size() - confirmed < BURST_LEAD && spent < max && max > 1
                && !warpCapReached() && !hopHeld()) {
            int uses = com.killer560.hub.util.RightClick.itemUsesSent();
            if (!com.killer560.hub.blink.BlinkCharge.splitTick(() -> spentHop(client))) {
                if (spent == 0) {
                    com.killer560.hub.zpew.ZeroPingEtherwarp.splitFellBack("the path's hops");
                }
                break;
            }
            spent++;
            if (com.killer560.hub.util.RightClick.itemUsesSent() == uses) {
                // A spent tick with no use (a hop that waits a tick); two in a row means the hop waits on something
                // else (a click, mana, the item): the rest of the bank stays.
                if (++idle > 1) {
                    break;
                }
                continue;
            }
            idle = 0;
            fired++;
        }
        if (fired > 0) {
            chargedChainWarps += fired;
            LOGGER.info("[Path] Charged Chain: {} warp(s) sent in one tick ({} -> {} banked), {} left",
                    fired, bank0, com.killer560.hub.blink.BlinkCharge.banked(), nodes == null ? 0 : nodes.size());
            if (fired > 1) com.killer560.hub.zpew.ZeroPingEtherwarp.chainSent(hopSource(), fired, bank0);
        }
        return false;
    }

    /** The uses already sent in this wire tick fill Multi Warps' cap. */
    private static boolean warpCapReached() {
        return com.killer560.hub.util.HotbarSelect.usesInWireTick()
                >= com.killer560.hub.zpew.ZeroPingEtherwarpConfig.MAX_WARPS_PER_TICK;
    }

    /** One banked tick's hop (inside {@code BlinkCharge.spendTick}): a whole tick for the server, so its own use. */
    private static void spentHop(Minecraft client) {
        itemUsesAtTickStart = com.killer560.hub.util.RightClick.itemUsesSent();
        globalDelay = 0; // Ticks Between Etherwarps: a banked tick is a tick for the server
        // position is null while a hop's teleport is in flight (handleQueue clears it): a banked tick then has no spot to hop from
        if (canNext() && nodes != null && position != null) {
            handleQueue(position, nodes);
        }
        if (pendingInteract != null) {
            doInteract(client); // also a hop held from the last spent tick (its look had to be turned and heard first)
        }
    }

    /** Warps Charged Chain sent from Blink's bank (testkit). */
    private static long chargedChainWarps;

    public static long chargedChainWarps() {
        return chargedChainWarps;
    }

    /** The server-tick handler, on client ticks: after the position packet, wait ~8 ticks, then complete. */
    private static void onTickEnd(Minecraft client) {
        // Every warp of ours answered (checkLandings), or with none issued the old position-packet signal. The
        // 40-tick fallback stays for a server that sends nothing at all; checkLandings gives up on an unanswered
        // warp after STALL_TICKS, well before it.
        if (goalFinishSelf && finishArrivalEarly(client)) {
            return;
        }
        if (syncDelay == 1 && pendingInteract != null) {
            return;   // the last hop is still held (mana, his click): the wait for its landing has not started
        }
        boolean answered = issued.isEmpty() ? positionPacketSeen : confirmed >= issued.size();
        if (syncDelay == 1 && syncWaitTicks == 0) {
            syncLag = ServerLag.mark();
        }
        if (syncDelay == 1 && (answered || ++syncWaitTicks > PingTracker.answerTicks(40) + ServerLag.ticksSince(syncLag))) {
            syncDelay = 2;
            syncWaitTicks = 0;
        }
        if (syncDelay < 2) {
            return;
        }
        if (syncDelay++ > 9) {
            completeArrival(client);
        }
    }

    /** The trip is over: its arrival counts and its completion runs - or, he is not on its last landing, it plans again. */
    private static void completeArrival(Minecraft client) {
        completeArrival(client, false);
    }

    /** @param confirmedThere every landing was answered on the plan: he arrived, wherever another feature has put him since */
    private static void completeArrival(Minecraft client, boolean confirmedThere) {
        syncDelay = 0;
        syncWaitTicks = 0;
        Runnable callback = pendingCompletion;
        pendingCompletion = null;
        Vec3 expected = issued.isEmpty() ? null : issued.get(issued.size() - 1);
        Vec3 at = client.player == null ? null : client.player.position();
        if (confirmedThere && expected != null) {
            at = expected;
        }
        if (expected != null && at != null && !landedOn(at, expected, 1.5, 3.0)) {
            // The last landing was answered, but he is not there now: the goal is not reached, so the
            // "arrived" behavior (face the door, an auto's next step) must not run.
            offPath(String.format(java.util.Locale.US, "ended %.1f blocks from the planned landing",
                    horizontal(at, expected)), callback);
            return;
        }
        issued.clear();
        confirmed = 0;
        goalTo = null;
        goalComplete = null;
        goalFastArrival = false;
        if (!queueWayIn && expected != null) {
            arrivalSeq++;
            arrivalMs = System.currentTimeMillis();
            arrivalPos = at;
        }
        if (callback != null) {
            callback.run();
        }
    }

    /** The tick {@link #checkLandings} last ran on, and what it said: it runs once a tick, whoever asks first. */
    private static long landingsCheckedAt = Long.MIN_VALUE;
    private static boolean landingsResult = true;

    private static boolean checkLandingsOnce(Minecraft client) {
        if (landingsCheckedAt != clientTicks) {
            landingsCheckedAt = clientTicks;
            landingsResult = checkLandings(client);
        }
        return landingsResult;
    }

    /**
     * A trip of {@link #etherPathArrive} whose every warp has gone out ends NOW if the server has confirmed its last
     * landing: the same landing check as every tick ({@link #checkLandings} - a packet that put him anywhere else is a
     * correction and plans again, as always), then he must stand on that landing, then the completion runs. Auto Routes
     * asks this at the start of its tick, so the start node he landed on arms on the very tick the landing is known -
     * from the position the server put him at, never a predicted one. Client thread.
     * @return true when the trip ended here
     */
    public static boolean finishArrivalEarly(Minecraft client) {
        if (!goalFastArrival || syncDelay == 0 || client.player == null || pendingInteract != null || hopWentThisTick()
                || (nodes != null && !nodes.isEmpty()) || issued.isEmpty()) {
            return false;
        }
        if (!checkLandingsOnce(client) || confirmed < issued.size()) {
            return false;
        }
        Vec3 expected = issued.get(issued.size() - 1);
        Vec3 at = client.player.position();
        if (!landedOn(at, expected, LAND_XZ, LAND_Y)) {
            return false;
        }
        LOGGER.info("[Path] arrived: the server confirmed the last landing {} - no arrival settle", fmt(at));
        lastFastArrivalTick = clientTicks;
        // The hops' body turn goes back to his view now, before the route that arms next turns the body for its own
        // first action this same tick. Left to this class's own tick (later in START) it undid the route's turn, and the
        // route's warp went out with a rotation no movement packet reported: GrimAC BadPacketsJ (62-argrim-imwarp-run,
        // 2026-10-15).
        BODY.tick(client.player, false);
        completeArrival(client);
        return true;
    }

    /**
     * True while every warp of a fast trip is out and only its landings are awaited, so the caller may get ready for
     * what it does on landing (achype4-1117). The hops' body goes back to his view now: the last hop's movement packet
     * has reported its look (no hop is left to send this tick), and this class's own tick later in START would otherwise
     * undo the caller's turn.
     */
    public static boolean landingOnly(LocalPlayer player) {
        if (!goalFastArrival || pendingInteract != null || (nodes != null && !nodes.isEmpty()) || issued.isEmpty()
                || confirmed >= issued.size() || hopWentThisTick()) {
            return false;
        }
        BODY.giveBack(player);
        return true;
    }

    /** The hops' body back to his view now, ahead of a turn another owner makes inside the last landing's answer. */
    public static void handBack(LocalPlayer player) {
        BODY.giveBack(player);
    }

    /** Whether he stands on a fast trip's last landing, its server packet applied and not answered yet. */
    public static boolean onLastLanding(LocalPlayer player) {
        return goalFastArrival && pendingInteract == null && (nodes == null || nodes.isEmpty()) && confirmed < issued.size()
                && issued.get(issued.size() - 1).distanceToSqr(player.position()) < 0.01;
    }

    /** Trips ended on a landing still in flight ({@link #finishArrivalAhead}), ever - for the testkit. */
    private static int arrivalsAhead = 0;

    public static int arrivalsAhead() {
        return arrivalsAhead;
    }

    /**
     * landcast-1201: ends a fast trip NOW on the landing its last warp is still in flight to ({@link #landingAhead}: as
     * certain as every hop the trip chained from), so what starts on it (a route's start node) need not wait the 2 to 3
     * ticks of the server's answer. Only a position is judged here, never moved to: the caller aims from the returned
     * landing and the server, which answers in order, has him there when its first packet arrives. A landing that turns
     * out wrong is a correction the caller's chain reports and carries on from, as always.
     * @return that landing, or null when the trip is not in that state (nothing ended)
     */
    public static Vec3 finishArrivalAhead(Minecraft client) {
        Vec3 land = landingAhead();
        if (land == null || client.player == null) {
            return null;
        }
        LOGGER.info("[Path] arrived on the landing in flight {} - {} tick(s) after the last warp, the server has not answered",
                fmt(land), clientTicks - lastIssueTick);
        arrivalsAhead++;
        lastGood = land;
        lastFastArrivalTick = clientTicks;
        BODY.tick(client.player, false);
        completeArrival(client, true);
        return land;
    }

    /** Every landing sent and not yet answered, oldest first (the warps in flight when {@link #finishArrivalAhead} ends a trip). */
    public static List<Vec3> landingsInFlight() {
        return List.copyOf(issued.subList(Math.min(confirmed, issued.size()), issued.size()));
    }

    /** Ticks since the last warp went out (for a landing in flight). */
    public static long ticksSinceLastWarp() {
        return clientTicks - lastIssueTick;
    }

    /** Uses sent from a trip's last landing before the server answered it ({@link #useAhead}), ever - for the testkit. */
    private static int usesAhead = 0;

    /** The landing the last use ahead was sent from: its answer can come in that landing's own tick. */
    private static Vec3 sentAheadFrom;

    public static int usesAhead() {
        return usesAhead;
    }

    /**
     * The landing a fast trip's last warp is still in flight to, while it is as certain as the landing every hop of the
     * trip was chained from (ac-cast-ahead-1128): every warp went out on an earlier tick, none waits to be sent again,
     * no use went out this tick, fewer than {@link #MAX_LEAD} are unanswered and a use from there is not taken as the
     * second half of an earlier block click (in the air, along the look the server last heard, it goes off with one
     * stored). Else null. Only an AIM may be worked out from it: he is never moved there.
     */
    public static Vec3 landingAhead() {
        if (!goalFastArrival || syncDelay != 1 || pendingInteract != null || eatenHop != null
                || (nodes != null && !nodes.isEmpty()) || issued.isEmpty() || confirmed >= issued.size()
                || issued.size() - confirmed >= maxLead() || lastIssueTick >= clientTicks
                || com.killer560.hub.util.RightClick.itemUsesSent() != itemUsesAtTickStart) {
            return null;
        }
        Vec3 land = issued.get(issued.size() - 1);
        return com.killer560.hub.util.RightClick.mayPairFrom(Minecraft.getInstance().player, land) ? null : land;
    }

    /**
     * One bare use of the item in hand along {@code yaw}/{@code pitch} while {@link #landingAhead} holds, for what the
     * caller does on that landing (Auto Clear's Wither Impact in place): the server, which answers in order, takes it
     * from the landing a round trip before this client stands there. Sent as a hop is (START, ahead of the movement
     * packet that reports the look the caller's body already turned to), never on a tick his own click goes out. A
     * landing that turns out wrong is judged by {@link #checkLandings} as always: reported, planned again from where
     * the server put him.
     * @return true when the use went out
     */
    public static boolean useAhead(Minecraft client, LocalPlayer player, float yaw, float pitch) {
        Vec3 land = landingAhead();
        if (land == null || client.level == null
                || !(client.gameMode instanceof MultiPlayerGameModeInvoker invoker)
                || com.killer560.hub.util.ActionGate.hisAttackOrSwapQueued(client)
                || com.killer560.hub.autoclear.ClearHooks.hisUseClicksQueued.applyAsInt(client) > 0) {
            return false;
        }
        int usesBefore = com.killer560.hub.util.RightClick.usesSent();
        try {
            invoker.killer560smod$invokeEnsureHasSentCarriedItem();
            com.killer560.hub.util.RightClick.sendFrom(land, () -> invoker.killer560smod$invokeStartPrediction(client.level,
                    sequence -> new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, sequence, yaw, Mth.clamp(pitch, -90f, 90f))));
        } finally {
            ownUses += com.killer560.hub.util.RightClick.usesSent() - usesBefore;
        }
        usesAhead++;
        sentAheadFrom = land;
        return true;
    }

    /**
     * A fast trip onto {@code to} from {@link #landingAhead}, without waiting for that landing's answer: one warp, or the
     * path {@link #searchAhead} found (asked for here when it was not). The queue in flight goes on with its hops, so its landings are judged as any path's are, and one that is wrong is
     * planned again toward {@code to}. The old trip's goal is reached; it runs no completion.
     * @return false (nothing changed) when no such warp exists or a completion is still owed
     */
    public static boolean goOnAhead(BlockPos to) {
        Vec3 land = landingAhead();
        if (land == null || pathPending || replanPending || pendingCompletion != null || testSearchEveryTrip) {
            return false;
        }
        TeleportUtils.Rotation rot = TeleportUtils.getEtherwarpDirection(land.add(0, TeleportUtils.eyeHeight(true), 0), to,
                hopRange() + 1.0);
        List<ClearNode> list = new ArrayList<>();
        if (rot != null && !directRefused(land, to)) {
            list.add(ClearNode.toEther(new EtherwarpPathfinder.Node(land.x, land.y, land.z,
                    BlockPos.containing(land).below(), rot.yaw(), rot.pitch())));
        } else {
            Preplan p = preplan;
            if (p == null || p.from() != land || !p.exact() || !p.to().equals(to)
                    || p.level() != Minecraft.getInstance().level) {
                searchAhead(land, to);
                return false;
            }
            for (EtherwarpPathfinder.Node n : p.path()) {
                list.add(ClearNode.toEther(n));
            }
            if (implausible(land, list, hopRange()) != null
                    || EtherwarpPathfinder.refusesFirst(TripCache.refusedLandings(land), p.path(), null)) {
                return false;
            }
            preplan = null;
        }
        stopImproving();
        armHandBack(false);
        resetGoal();
        goalExact = true;
        trimGoal = null;
        replans = 0;
        heldReplans = 0;
        goalTo = to;
        goalTile = -1;
        goalComplete = null;
        cachedRun = null;
        syncDelay = 0;
        syncWaitTicks = 0;
        nodes = list;
        queueWarps = list.size();
        queueSeq++;
        position = new double[]{land.x, land.y, land.z};
        LOGGER.info("[Path] going on to {} from the landing in flight {}, {} warp(s)", to.toShortString(), fmt(land),
                list.size());
        sendFromThisTick(list);
        return true;
    }

    /** {@link #clientTick} of the last trip {@link #finishArrivalEarly} ended, for the testkit. */
    private static long lastFastArrivalTick = -1;

    public static long lastFastArrivalTick() {
        return lastFastArrivalTick;
    }

    /**
     * Matches the server's position packets against the landings issued so far. A packet that leaves him on the
     * next expected landing (or a later one - several can arrive between two ticks) confirms it; one that leaves
     * him where he already was (a rotation-only correction) is ignored; anything else means the server put him
     * somewhere the plan does not know about: a correction - chat line + alarm (util/ServerCorrections), the queue is
     * dropped and the same goal planned again from where he really is, every time (mod rule 2026-10-06: a correction
     * never stops anything, so it does not count against MAX_REPLANS).
     * Also gives up on a queue that has made no progress for {@link #STALL_TICKS}.
     *
     * @return false when the path was given up on this tick
     */
    private static boolean checkLandings(Minecraft client) {
        // A queue in flight or awaiting its last landing: progress is judged, and a stall gives up.
        boolean running = (nodes != null && !nodes.isEmpty()) || (syncDelay == 1 && confirmed < issued.size());
        // Every landing answered, the arrival settle still to run: a packet now is not one of ours either (until
        // 2026-10-07 it was ignored here and became "ended N blocks from the planned landing" - an ordinary replan
        // with no alarm, which a second time in a click stopped the path).
        boolean settling = !running && syncDelay != 0;
        boolean planning = !running && !settling && (pathPending || replanPending);
        Vec3 before = moveFrom;
        moveFrom = null;
        if ((!running && !settling && !planning) || client.player == null) {
            positionPacketsSeen = positionPackets;
            return true;
        }
        Vec3 at = client.player.position();
        int packets = positionPackets;
        if (planning) {
            if (packets != positionPacketsSeen) {
                boolean olderUnseen = pathPending && positionPacketsSeen < planPackets;
                int arrived = packets - (pathPending ? Math.max(positionPacketsSeen, planPackets) : positionPacketsSeen);
                positionPacketsSeen = packets;
                if (olderUnseen) {
                    before = planFrom;   // moveFrom predates the search
                }
                if (arrived > 0 && movedWhilePlanning(arrived, at, before, pathPending) && pathPending) {
                    searchMovedGen = pendingGen;
                }
            }
            return true;
        }
        if (settling) {
            if (packets != positionPacketsSeen) {
                positionPacketsSeen = packets;
                if (lastGood != null && !landedOn(at, lastGood, LAND_XZ, LAND_Y)
                        && (before == null || at.distanceTo(before) >= CORRECTION_MIN_MOVE)) {
                    if (confirmed >= issued.size() && anotherFeaturesLanding()) {
                        // Every landing was answered: the trip got there. What moved him since is another feature's own
                        // warp (Auto Ice Fill's first hop, a chest claim) - the trip ends as arrived, and nothing plans
                        // its goal again over the top of that feature.
                        LOGGER.info("[Path] arrived: every landing answered, then another feature's warp moved him {} - "
                                + "not a correction", fmt(at));
                        completeArrival(client, true);
                        return false;
                    }
                    serverCorrections++;
                    offPath(String.format(java.util.Locale.US, "the server moved you %.1f blocks off the last landing",
                            horizontal(at, lastGood)), null, true);
                    return false;
                }
            }
            return true;
        }
        if (packets != positionPacketsSeen) {
            int arrived = packets - positionPacketsSeen;
            positionPacketsSeen = packets;
            int match = -1;
            for (int i = confirmed; i < issued.size(); i++) {
                if (landedOn(at, issued.get(i), LAND_XZ, LAND_Y)) {
                    match = i;
                }
            }
            // Our use sent ahead from a landing was answered in the same tick: the landing is judged by the answer before it.
            Vec3 between = match < 0 && arrived > 1 ? com.killer560.hub.util.RightClick.previousTeleportAnswer() : null;
            if (between != null && sentAheadFrom != null && landedOn(between, sentAheadFrom, LAND_XZ, LAND_Y)) {
                for (int i = confirmed; i < issued.size(); i++) {
                    if (issued.get(i) == sentAheadFrom) {
                        noteHopLanded(i);
                        confirmed = i + 1;
                        lastGood = sentAheadFrom;
                        ticksSinceProgress = 0;
                        strayWarps = 0;
                        sentAheadFrom = null;
                        if (confirmed >= issued.size() && (nodes == null || nodes.isEmpty()) && syncDelay == 1) {
                            completeArrival(client, true);
                            return false;
                        }
                        if (planGoalAgain()) {
                            return false;
                        }
                        break;
                    }
                }
            }
            if (match >= 0) {
                if (match == issued.size() - 1) {
                    noteHopLanded(match);
                }
                confirmed = match + 1;
                noteBurstAnswered();
                lastGood = issued.get(match);
                ticksSinceProgress = 0;
                strayWarps = 0;   // the server answers in order: nothing of the dropped queue is still to come
            } else if (lastGood == null || !landedOn(at, lastGood, LAND_XZ, LAND_Y)) {
                if (confirmed == 0 && strayDue()) {
                    return strayLanding(at);
                }
                // The server answers in order: a teleport use sent before the path (a Wither Impact, a route's own warp)
                // moves him first, and the path's first warp then casts from there. Not a correction, but the path is planned again from where he is.
                if (confirmed == 0 && com.killer560.hub.util.RightClick.earlierTeleportLandedAt(at, usesAtQueueStart) && planGoalAgain()) {
                    LOGGER.info("[Path] an earlier use's teleport arrived as this path started - not a correction; planning "
                            + "again from {}", fmt(at));
                    foreignLandings++;
                    return false;
                }
                serverCorrections++;
                Vec3 want = confirmed < issued.size() ? issued.get(confirmed) : null;
                plainMissed(want);
                int late = hopRefused() ? 0 : Math.max(0, sentHops() - confirmed - arrived);
                noteHopLanded(confirmed);   // how long the ones behind it are waited for
                offPath(want == null ? "the server moved you off the path"
                        : String.format(java.util.Locale.US, "warp %d put you %.1f blocks from where it was aimed",
                        confirmed + 1, horizontal(at, want)), null, true);
                replanPackets = packets + late;   // the strays count this landing too
                return false;
            }
        }
        if (ticksSinceProgress == 0) {
            progressLag = ServerLag.mark();
        }
        if (ticksSinceProgress == 0 || !catchUpTick) {
            ticksSinceProgress++;
        }
        // Not on the path's first spot, or (rlf1127-swallow) every warp sent has landed and he stands on no spot of the
        // path: no landing is on its way that could put him on one, so a wait of STALL_TICKS only stands there.
        boolean offStart = confirmed >= issued.size() && waitReason != null && waitReason.startsWith("not on");
        if (offStart && ticksSinceProgress > OFF_START_TICKS && client.player.onGround()) {
            offPath(waitReason, null);
            return false;
        }
        // A server stall since the last progress is not the warp failing: the deadline grows by the stall (0 when
        // the server keeps time, so the normal case is exactly STALL_TICKS). A refused warp is known at the server's ack
        // (hopRefused); one it never acks is judged lost by WarpPace's ring (WarpPace.lostWarpTicks: the slowest recent
        // landing + 3): the old 20 ticks idled a whole second per lost warp (his acslow-1121 log, door 81).
        // A hop still held (his clicks go first) has not been sent, so it is never judged lost nor banned.
        boolean inFlight = confirmed < sentHops();
        int deadline = inFlight ? WarpPace.lostWarpTicks() : STALL_TICKS;
        // No mana: the hop waits for it unsent (doInteract) and the server refuses one already sent, so neither is a warp
        // that "never landed": the clock stands still while a hop is held, and a refused one is not banned (pipesnoland-1202:
        // 12-01 23:00 Pipes, four plans from the same spot each timed out, banned its first hop and ended in "no etherwarp path").
        boolean stats = com.killer560.hub.modules.Modules.installed("playerstats");
        net.minecraft.world.item.ItemStack held = client.player == null ? net.minecraft.world.item.ItemStack.EMPTY : client.player.getMainHandItem();
        boolean noMana = stats
                && (manaHeld(client.player) || com.killer560.hub.playerstats.PlayerStatsFeature.manaTooLowForAotv(held));
        // With a sent warp still unanswered the server may have refused it, and every hop behind was planned from its
        // landing: none goes until it lands (manaHolds, doInteract) and the clock runs on it.
        manaDoubt = inFlight && (manaDoubt || noMana);
        // His open menu holds the next hop unsent as well: the path waits for him to close it instead of giving up.
        if (!inFlight && (noMana && pendingInteract != null || !offStart && hisMenuHolds())) {
            ticksSinceProgress = 0;
            return true;
        }
        boolean refused = hopRefused();
        if (refused || ticksSinceProgress > deadline + ServerLag.ticksSince(progressLag)) {
            // Refused for mana: planned again from where he stands, quietly and not counted; the plan's hop waits for mana.
            if (manaDoubt) {
                LOGGER.info("[Path] warp {} got no landing and mana ran short - planning again from here", confirmed + 1);
                cachedRun = null;
                if (planGoalAgain()) {
                    return false;
                }
            }
            if (inFlight && stats && com.killer560.hub.playerstats.PlayerStatsFeature.warpUnpaid(held)) {
                LOGGER.info("[Path] warp {} was not paid for (mana)", confirmed + 1);
                cachedRun = null;   // the trip holds
            } else if (inFlight && !noMana && lastGood != null && !plainMissed(issued.get(confirmed))) {
                TripCache.refuseHop(lastGood, issued.get(confirmed));   // the plan from here must not send it again
            }
            offPath(inFlight ? "warp " + (confirmed + 1) + " never landed" + (refused ? " (the server refused it)" : "")
                    : waitReason != null ? waitReason : "nothing moved for a second", null);
            return false;
        }
        return true;
    }

    /**
     * A late landing of the queue a correction just dropped, after this one started (his 26.3 log 11-25 15:39:11: the
     * dropped queue's warp 3 landed before the replan sent anything and was reported as a second correction). Not a
     * correction. A queue whose first warp has not gone yet, or went from that very spot, carries on from it: that warp is
     * aimed from where the server has him when it goes ({@link #doInteract}). Otherwise its goal is planned again quietly.
     *
     * @return false when the queue was dropped
     */
    private static boolean strayLanding(Vec3 at) {
        strayWarps--;
        strayLandings++;
        List<ClearNode> left = nodes;
        boolean fromHere = issued.isEmpty() ? left != null && !left.isEmpty() && left.get(0) instanceof ClearNode.EtherNode
                : issued.size() == 1 && pendingBlock != null
                        && (pendingInteract != null || pendingFrom != null && pendingFrom.distanceTo(at) < 0.01);
        LOGGER.info("[Path] a landing of the dropped path arrived after this one started - not a correction; {} {}",
                fromHere ? "its first warp goes from" : "planning again from", fmt(at));
        if (fromHere) {
            lastGood = at;
            if (issued.isEmpty() && position == null) {
                Vec3 p = left.get(0).pos;   // the first node runs as planned; its look is worked out again as it goes
                position = new double[]{p.x, p.y, p.z};
            }
            return true;
        }
        if (!planGoalAgain()) {
            dropQueue();
            lastPathFailed = true;
            externalOwner = false;
        }
        return false;
    }

    /**
     * The path went wrong: drop it and plan the same goal again from where he really is (at most
     * {@link #MAX_REPLANS} times a click, {@link #MAX_REFUSED_REPLANS} for a refused warp), or stop and say why.
     */
    private static void offPath(String why, Runnable completion) {
        offPath(why, completion, false);
    }

    /** @param correction the server's position packet put him off the plan: reported as a correction, and planned
     *                    again whatever {@link #replans} says (a correction never stops the map's runner). */
    private static void offPath(String why, Runnable completion, boolean correction) {
        // Every warp sent from a room that refuses them fails the same way: nothing is planned again from in it.
        if (AutoClearUtils.etherwarpRefusedHere()) {
            LOGGER.warn("[Path] off the plan: {} - {}", why, NO_WARP_HERE);
            cachedRun = null;
            dropQueue();
            if (correction) {
                com.killer560.hub.util.ServerCorrections.report("Interactive Map", "(" + why + ") - " + NO_WARP_HERE,
                        com.killer560.hub.util.ServerCorrections.lastMoveDistance());
            }
            lastFailReason = NO_WARP_HERE;
            refuseHere();
            return;
        }
        BlockPos to = goalTo;
        int tile = goalTile;
        Runnable complete = goalComplete != null ? goalComplete : completion;
        boolean canReplan = to != null && (correction || replans < (hopRefused() ? MAX_REFUSED_REPLANS : MAX_REPLANS));
        if (cachedRun != null && !correction) {
            TripCache.reject(cachedRun, "it went wrong in flight (" + why + ")");
        }
        cachedRun = null;
        LOGGER.warn("[Path] off the plan: {} ({} of {} warp(s) answered) - {}", why, confirmed, issued.size(),
                canReplan ? "planning again from here" : correction ? "no goal to plan again" : "stopping");
        dropQueue();
        if (correction) {
            com.killer560.hub.util.ServerCorrections.report("Interactive Map", "(" + why + ") - "
                    + (canReplan ? "planning again from here" : "nothing left to plan"),
                    com.killer560.hub.util.ServerCorrections.lastMoveDistance());
        }
        if (canReplan) {
            if (!correction) {
                replans++;
            }
            replanGoal(to, tile, complete, false);
            // A re-plan that is not a correction is logged above and never said (killer560, 2026-10-16).
            return;
        }
        if (correction) {
            // No goal behind the queue (nothing to plan again): the correction is reported; the flags below still go
            // so a caller waiting on this path is released instead of waiting for a queue that no longer exists.
            lastPathFailed = true;
            externalOwner = false;
            return;
        }
        lastPathFailed = true;
        externalOwner = false;
        ModChat.send(CHAT, ModChat.bad("Stopped: "), ModChat.text(why));
    }

    private static final String MAP_OFF = "Interactive Map is off";
    private static final String NO_WARP_HERE = "etherwarp does not work in this room";

    /** A trip that cannot leave from where he stands: one line for one he started, silent for automation (it walks out). */
    private static void refuseHere() {
        lastPathFailed = true;
        if (externalOwner) {
            LOGGER.info("[Path] no trip from here: {}", NO_WARP_HERE);
        } else {
            ModChat.send(CHAT, ModChat.bad("Stopped: "), ModChat.text(NO_WARP_HERE + " - walk out"));
        }
        externalOwner = false;
    }

    /** Plans a goal {@link #replanGoal} kept again, as soon as a path can start from where he is. */
    private static void tickReplan(Minecraft client) {
        if (!replanPending) {
            return;
        }
        if (client.player == null) {
            replanPending = false;
            return;
        }
        // (once the server has run every use sent, no landing of the dropped queue is still to come)
        if (positionPackets < replanPackets && clientTicks < replanBy + ServerLag.ticksSince(replanLag)
                && !com.killer560.hub.util.ChestWindows.ran(com.killer560.hub.util.RightClick.lastUseSequence())) {
            return;
        }
        if (replanWarm) {
            boolean warm = goalWarmWait > 0 ? EtherwarpPathfinder.fullWarm() : EtherwarpPathfinder.graphWarm();
            if (!warm && ++replanWaitTicks < (goalWarmWait > 0 ? goalWarmWait : REPLAN_WAIT_TICKS)) {
                return;
            }
            if (!warm && goalWarmWait > 0) {
                LOGGER.info("[Path] the floor is still being mapped after {} ticks - the trip ends without a plan", replanWaitTicks);
                replanPending = false;
                goalTo = null;
                goalComplete = null;
                failShut = null;
                lastFailReason = EtherwarpPathfinder.NO_CHAIN;
                lastPathFailed = true;
                failSeq++;
                return;
            }
            replanWarm = false;
            replanWaitTicks = 0;
        }
        DungeonLayout layout = DungeonLayout.capture();
        if (AutoClearUtils.etherwarpRefusedHere() || AutoClearUtils.inTrap(layout, client.player)) {
            replanPending = false;   // every warp is answered and no ability works here: the way on is on foot
            goalTo = null;
            goalComplete = null;
            refuseHere();
            return;
        }
        if (!pathPending && (!replanStanding || AutoClearUtils.standing(client.player))
                && AutoClearUtils.canPath(layout)) {
            replanPending = false;
            BlockPos to = goalTo;
            if (to != null) {
                plan(to, goalTile, goalComplete);
            }
            return;
        }
        if (++replanWaitTicks > REPLAN_WAIT_TICKS) {
            replanPending = false;
            goalTo = null;
            goalComplete = null;
            lastPathFailed = true;
            LOGGER.warn("[Path] could not plan again: a room a path cannot start from, or no plan and not on the ground");
            ModChat.send(CHAT, ModChat.bad("Stopped: "), ModChat.text("could not plan again from here"));
        }
    }

    /** Ticks a trip waits on the search already planning its path before it searches for itself. */
    private static final int AWAIT_AHEAD_TICKS = 4;

    /** A search that never hands back would hold every later click off for good: give up on it after 10 s. */
    private static void tickPathSearch() {
        if (!pathPending) {
            pathPendingTicks = 0;
            return;
        }
        if (awaiting != null && ++pathPendingTicks > AWAIT_AHEAD_TICKS) {
            inflight = null;   // or plan() waits on it again; queued behind this trip's search it gives way
            releaseAwaiting("the search planning ahead is slow");
            return;
        }
        if (awaiting == null && ++pathPendingTicks > PATH_SEARCH_LIMIT_TICKS) {
            LOGGER.warn("[Path] the path search did not answer in {} ticks - dropped", PATH_SEARCH_LIMIT_TICKS);
            generation++;
            pathPending = false;
            pathPendingTicks = 0;
            goalTo = null;
            goalComplete = null;
            lastPathFailed = true;
            ModChat.send(CHAT, ModChat.bad("Stopped: "), ModChat.text("the path search did not answer"));
        }
    }

    /** Everything about the running queue except the goal (callers keep or drop that themselves). */
    /** Mana ran short while a sent warp was unanswered. */
    private static boolean manaDoubt;

    private static void dropQueue() {
        noteStrayWarps();
        manaDoubt = false;
        eatenHop = null;
        sendNow = false;
        hold = false;
        nodes = null;
        position = null;
        pendingInteract = null;
        onComplete = null;
        pendingCompletion = null;
        compDelay = 2;
        syncDelay = 0;
        syncWaitTicks = 0;
        issued.clear();
        confirmed = 0;
        ticksSinceProgress = 0;
        waitReason = null;
        goalTo = null;
        goalComplete = null;
        pathPending = false;
        generation++;
    }

    private static boolean landedOn(Vec3 at, Vec3 landing, double xz, double y) {
        return horizontal(at, landing) <= xz && Math.abs(at.y - landing.y) <= y;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static String fmt(Vec3 v) {
        return String.format(java.util.Locale.US, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    private static void reset() {
        resetGoal();
        backSlot = -1;
        searchFuture = null;
        gateHold = null;
        gateRetry = null;
        eatenHop = null;
        awaiting = null;
        inflight = null;
        nodes = null;
        sendNow = false;
        hold = false;
        preplan = null;
        syncDelay = 0;
        compDelay = 0;
        globalDelay = 0;
        hypeDelay = 0;
        position = null;
        active = false;
        activeNode = null;
        onComplete = null;
        pendingCompletion = null;
        pendingInteract = null;
        issued.clear();
        confirmed = 0;
        goalTo = null;
        goalComplete = null;
        replanPending = false;
        pathPending = false;
        strayWarps = 0;
        // A world change drops the queue and its completion callback, so no external feature owns it any more.
        // (Already false whenever nothing external is running, so this changes nothing for the Interactive Map.)
        externalOwner = false;
        generation++;
    }

    /**
     * A queue's first warp is cast from where he stands when it goes, along the look it was planned with from a spot a few
     * hundredths off (a landing 0.05 up, he has settled since). That look can meet ANOTHER block from here: his 26.3 log
     * 11-27 23:20:22, the trip out of Slime planned from y 87.05 inside a chest's block went from 87.00, its ray clipped the
     * chest's own block, the warp put him on the chest, was counted as landed, and the queue sat "not on any spot of the
     * path" for {@link #STALL_TICKS}. Nothing is sent for such a hop: the goal is planned again from here, quietly, as a
     * held hop with no ray is ({@link #replanHeldHop}, the same cap).
     */
    private static boolean firstHopOffPlan(ClearNode.EtherNode first, double[] at) {
        double dx = at[0] - first.pos.x;
        double dy = at[1] - first.pos.y;
        double dz = at[2] - first.pos.z;
        if (dx * dx + dy * dy + dz * dz < 1.0E-6 || goalTo == null || heldReplans >= MAX_HELD_REPLANS) {
            return false;
        }
        double eye = TeleportUtils.eyeHeight(true);
        TeleportUtils.RaycastResult planned = TeleportUtils.getEtherPos(
                new Vec3(first.pos.x, first.pos.y + eye, first.pos.z), first.yaw, first.pitch, first.range());
        if (!planned.succeeded() || planned.pos() == null) {
            return false;
        }
        TeleportUtils.RaycastResult real = TeleportUtils.getEtherPos(new Vec3(at[0], at[1] + eye, at[2]), first.yaw,
                first.pitch, first.range());
        if (real.succeeded() && planned.pos().equals(real.pos())) {
            return false;
        }
        heldReplans++;
        firstHopReplans++;
        LOGGER.info("[Path] Warp: the first warp was planned onto {} from {}, and from where he stands ({}) its look {} - "
                        + "nothing sent, planning the goal again from here ({}/{})", planned.pos().toShortString(), fmt(first.pos),
                fmt(new Vec3(at[0], at[1], at[2])), real.succeeded() && real.pos() != null
                        ? "lands on " + real.pos().toShortString() : "lands on nothing", heldReplans, MAX_HELD_REPLANS);
        return planGoalAgain();
    }

    /**
     * The first warp's look meets a chest or lever that would keep its use ({@code RightClick.keptBy}): he stands in the
     * cell of a secret chest and the shortest way out starts on its lid. Nothing is sent: the goal is planned again without
     * that landing. While held, already before Secret Aura's click on it goes, so the wait covers the search and stays on.
     */
    private static boolean firstHopKept(LocalPlayer player, ClearNode.EtherNode first) {
        if (player == null || goalTo == null || heldReplans >= MAX_HELD_REPLANS) {
            return false;
        }
        BlockPos block = com.killer560.hub.util.RightClick.keptBy(player, first.yaw, first.pitch, hold);
        if (block == null || hold && com.killer560.hub.cheatutils.SecretAuraFeature.isDone(block)
                && com.killer560.hub.util.RightClick.keptBy(player, first.yaw, first.pitch, false) == null) {
            return false;
        }
        Vec3 at = player.position();
        TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(at.add(0, TeleportUtils.eyeHeight(true), 0), first.yaw,
                first.pitch, first.range());
        if (!hit.succeeded() || hit.pos() == null) {
            return false;
        }
        heldReplans++;
        LOGGER.info("[Path] the first warp from here would go to the block at {} as a right click - planned again without it",
                block.toShortString());
        TripCache.refuseHop(at, Vec3.upFromBottomCenterOf(hit.pos(), 1.05));
        boolean held = hold;
        int ticks = holdTicks;
        boolean sneak = holdSneak;
        planGoalAgain();
        hold = held;
        holdTicks = ticks;
        holdSneak = sneak;
        return true;
    }

    /** First warps held back because their look met another block from where he stood - read by the testkit. */
    private static int firstHopReplans;

    public static int firstHopReplans() {
        return firstHopReplans;
    }

    private static void handleQueue(double[] playerPos, List<ClearNode> clearNodes) {
        ClearNode node = null;
        for (ClearNode n : clearNodes) {
            if (n.inside(playerPos) && (node == null || n.priority() > node.priority())) {
                node = n;
            }
        }
        if (node == null) {
            if (issued.isEmpty() && !clearNodes.isEmpty()) {
                LocalPlayer player = Minecraft.getInstance().player;
                waitReason = player == null ? "no player"
                        : String.format(java.util.Locale.US, "not on the path's first spot (%.1f blocks off)",
                        player.position().distanceTo(clearNodes.get(0).pos));
            } else {
                waitReason = "not on any spot of the path";
            }
            position = null;
            return;
        }
        active = true;
        activeNode = node;
        if (node instanceof ClearNode.HypeNode && hypeDelay > 0) {
            return;
        }
        if (issued.isEmpty() && node instanceof ClearNode.EtherNode first && (firstHopOffPlan(first, playerPos)
                || firstHopKept(Minecraft.getInstance().player, first))) {
            return;
        }
        double bx = playerPos[0];
        double by = playerPos[1];
        double bz = playerPos[2];
        waitReason = "the sneak never reached the server";
        int usesBefore = com.killer560.hub.util.RightClick.usesSent();
        boolean executed;
        try {
            executed = node.execute(playerPos);
        } finally {
            ownUses += com.killer560.hub.util.RightClick.usesSent() - usesBefore;
        }
        if (!executed && nodes == clearNodes && issued.isEmpty() && node instanceof ClearNode.EtherNode) {
            Minecraft client = Minecraft.getInstance();
            LocalPlayer player = client.player;   // the first hop waits for its sneak or its swap
            turnEarly(client, player, null, player.getYRot() + Mth.wrapDegrees(node.yaw - player.getYRot()), node.pitch);
        }
        if (executed) {
            if (nodes == null) {
                return; // canceled inside execute
            }
            if (bx != playerPos[0] || by != playerPos[1] || bz != playerPos[2]) {
                issued.add(new Vec3(playerPos[0], playerPos[1], playerPos[2]));
                lastIssueTick = clientTicks;
            }
            ticksSinceProgress = 0;
            waitReason = null;
            clearNodes.remove(node);
            if (node instanceof ClearNode.HypeNode) {
                hypeDelay = 3;
            }
            if (node instanceof ClearNode.EtherNode) {
                // Ticks Between Etherwarps: the next hop goes that many ticks after this one (1 = the next tick).
                // updateDelays counts it down at the start of every tick before canNext reads it, so N here is N ticks.
                globalDelay = LiveMapConfig.getInstance().getEtherwarpTickGap();
            }
            if (clearNodes.isEmpty()) {
                hopHold = null;
                nodes = null;
                position = null;
                compDelay = 2;
                pendingCompletion = onComplete;
                onComplete = null;
                positionPacketSeen = false;
                syncWaitTicks = 0;
                syncDelay = 1;
            }
        }
    }

    /**
     * The hops' body turns, camera held - the helper Auto Routes uses ({@code util/BodyAim}). Every hop's use packet
     * used to carry a rotation the client never reported: the body stayed put and only the packet was rotated, which
     * GrimAC's BadPacketsJ flags on every warp (2026-10-05, 62-argrim-imwarp), the same flag Auto Routes and Auto
     * Puzzles drew and fixed this way. Now the body turns to each hop's look on the hop's own tick (START, ahead of the
     * movement packet that reports it) and is given back to his view the tick after the last hop went out.
     */
    private static final com.killer560.hub.util.BodyAim BODY = new com.killer560.hub.util.BodyAim(() -> { });

    /** True while a hop is queued or about to be: the body stays on the warps' looks until the last use went out. */
    private static boolean aiming() {
        List<ClearNode> current = nodes;
        return pendingInteract != null || (current != null && !current.isEmpty());
    }

    /** The last hop {@link #plainLook} judged: where from, its block, the warp behind it, when; then the look found (null:
     *  none) and that warp aimed again from the plain landing. */
    private static Vec3 plainFrom;
    private static BlockPos plainBlock;
    private static ClearNode plainNext;
    private static long plainAsked;
    private static float[] plainAim;
    private static ClearNode plainAfter;
    /** The client tick a hop last went without sneak, and until when none does (one missed its landing). */
    private static long plainTick = Long.MIN_VALUE;
    private static long plainPausedUntil = Long.MIN_VALUE;
    private static final int PLAIN_PAUSE_TICKS = 200;
    private static int plainHops;
    /** Hops held a tick for the sneak to go up, the mana being low - read by the testkit. */
    private static int plainForMana;

    public static int plainForMana() {
        return plainForMana;
    }

    /** Hops sent as a plain teleport - read by the testkit. */
    public static int plainHops() {
        return plainHops;
    }

    /**
     * The look that takes the hop from {@code feet} onto {@code block} without sneak, in the same tick for a quarter of the
     * mana ({@link PlainHop}), or null when it stays an etherwarp: no such look, a burst takes it in one tick with the rest,
     * the use may pair with a block click, or a warp behind it ({@code next}: its place in the queue) would wait on the sneak
     * pressed again.
     */
    private static float[] plainLook(Vec3 feet, BlockPos block, int next) {
        Minecraft client = Minecraft.getInstance();
        if (block == null || client.player == null || client.level == null || eatenHop != null || clientTicks < plainPausedUntil
                || burstAhead(next)) {
            return null;
        }
        List<ClearNode> left = nodes;
        ClearNode after = left == null || left.size() <= next ? null : left.get(next);
        if (plainFrom == null || clientTicks - plainAsked > 5 || after != plainNext || !block.equals(plainBlock)
                || Math.abs(feet.x - plainFrom.x) > 1.0e-3 || Math.abs(feet.z - plainFrom.z) > 1.0e-3
                || Math.abs(feet.y - plainFrom.y) > 0.06) {
            plainFrom = feet;
            plainBlock = block;
            plainNext = after;
            plainAsked = clientTicks;
            plainAim = PlainHop.look(client.level, feet, block);
            plainAfter = plainAim == null || after == null ? null
                    : aimedFrom(client, after, Vec3.atBottomCenterOf(block.above()));
            if (after != null && (plainAfter == null || left.size() > next + 1 && !goesFresh(client, left.get(next + 1)))) {
                plainAim = null;
            }
        }
        return plainAim == null || com.killer560.hub.util.RightClick.mayPairFrom(client.player, feet, plainAim[0], plainAim[1])
                ? null : plainAim;
    }

    /** Multi Warps sends the hops ahead in one tick, or waits for the sneak to age for it ({@link #chainInOneTick}). */
    private static boolean burstAhead(int next) {
        var zc = com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance();
        if (!zc.multiWarpsFor(hopSource()) || com.killer560.hub.zpew.ZeroPingEtherwarp.chainMax() < 2
                || com.killer560.hub.blink.BlinkCharge.banked() == 0) {
            return false;
        }
        int hops = (nodes == null ? 0 : etherHopsAhead(BURST_MIN_HOPS)) + 1 - next;
        return hops >= (sneakSentAt < 0 || clientTicks + 1 - sneakSentAt < SNEAK_HEARD_TICKS ? BURST_MIN_HOPS : 2);
    }

    /** The block an etherwarp hop is planned onto; null when its builder named none. */
    private static BlockPos blockOf(ClearNode hop) {
        return hop.points.size() > 1 ? BlockPos.containing(hop.points.get(1)) : null;
    }

    /** Warp {@code hop} from {@code feet} instead, along a look that lands from the standing and the crouched eye; or null. */
    private static ClearNode aimedFrom(Minecraft client, ClearNode hop, Vec3 feet) {
        if (hop.getClass() != ClearNode.EtherNode.class || blockOf(hop) == null) {
            return null;
        }
        Vec3 eye = new Vec3(feet.x, feet.y + TeleportUtils.eyeHeight(true), feet.z);
        TeleportUtils.Rotation rot = TeleportUtils.reaim(eye, blockOf(hop), hopRange() + 1.0, hop.yaw, hop.pitch);
        float[] both = rot == null ? null : com.killer560.hub.util.RightClick.aimForBothEyes(client, client.player, feet, feet,
                blockOf(hop), hopRange(), rot.yaw(), rot.pitch());
        return both == null ? null : new ClearNode.EtherNode(feet, both[0], both[1], hop.colour, List.of(eye, hop.points.get(1)));
    }

    /** Whether warp {@code hop} goes though the sneak is two ticks old ({@link #doInteract}'s far standing-eye wait). */
    private static boolean goesFresh(Minecraft client, ClearNode hop) {
        return hop.getClass() == ClearNode.EtherNode.class && blockOf(hop) != null
                && (standingMissBlocks(hop.pos, hop.yaw, hop.pitch, blockOf(hop)) <= 3.0
                || com.killer560.hub.util.RightClick.aimForBothEyes(client, client.player, hop.pos, hop.pos, blockOf(hop),
                        hopRange(), hop.yaw, hop.pitch) != null);
    }

    /** Whether {@code hop} is queued before the server hears the sneak: it goes without one, or the hop before it just did. */
    static boolean goesUnheard(ClearNode hop, double[] at) {
        return plainTick == clientTicks || hop.getClass() == ClearNode.EtherNode.class && nodes != null
                && plainLook(new Vec3(at[0], at[1], at[2]), blockOf(hop), nodes.indexOf(hop) + 1) != null;
    }

    /** Whether the next use of this path goes without sneak, so this tick's input lets it go. */
    private static boolean nextGoesPlain() {
        if (pendingInteract != null) {
            return pendingBlock != null && pendingFrom != null && activeNode != null
                    && activeNode.getClass() == ClearNode.EtherNode.class && plainLook(pendingFrom, pendingBlock, 0) != null;
        }
        List<ClearNode> left = nodes;
        return left != null && !left.isEmpty() && position != null && left.get(0).getClass() == ClearNode.EtherNode.class
                && left.get(0).inside(position)
                && plainLook(new Vec3(position[0], position[1], position[2]), blockOf(left.get(0)), 1) != null;
    }

    /** A hop left without sneak: its landing is the block's whole height, 0.05 under an etherwarp's, and the warp behind it goes from there. */
    private static void plainSent() {
        plainHops++;
        plainTick = clientTicks;
        int last = issued.size() - 1;
        if (last >= 0) {
            Vec3 land = issued.get(last);
            issued.set(last, new Vec3(land.x, Math.floor(land.y), land.z));
        }
        if (position != null) {
            position[1] = Math.floor(position[1]);
        }
        if (plainAfter != null && nodes != null && !nodes.isEmpty() && nodes.get(0) == plainNext) {
            nodes.set(0, plainAfter);
        }
    }

    /** Whether this landing is a plain teleport's (whole in y); then none goes for a while: it missed. */
    private static boolean plainMissed(Vec3 landing) {
        if (landing == null || landing.y != Math.floor(landing.y)) {
            return false;
        }
        plainPausedUntil = clientTicks + PLAIN_PAUSE_TICKS;
        return true;
    }

    private static long sneakHeldSince;
    private static boolean sneakHeldWarned;

    /**
     * A tick in which the hop cannot go yet: the server hears its look now if an unpaired block click asks for that
     * (util/RightClick), so no tick is spent on the turn later. Not under a click of his that goes out this tick.
     */
    private static void turnEarly(Minecraft client, LocalPlayer player, Vec3 serverFeet, float yaw, float pitch) {
        if (!com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack)
                && com.killer560.hub.autoclear.ClearHooks.hisUseClicksQueued.applyAsInt(client) == 0
                && com.killer560.hub.util.RightClick.mustTurnFirst(player, serverFeet, yaw, pitch, "[Path] Warp", true)) {
            BODY.turn(player, yaw, pitch);
        }
    }

    /** The hop waits for mana with a sword in hand in place of its warp item. */
    private static boolean manaHeld(LocalPlayer player) {
        return player != null && com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.ManaHand.holds(player);
    }

    private static void doInteract(Minecraft client) {
        float[] interact = pendingInteract;
        if (interact == null || client.player == null || client.level == null || client.gameMode == null) {
            pendingInteract = null;
            return;
        }
        // One use per tick: a use already went out this tick (a held hop sent first in onTickStart, then the next one
        // queued and sent from the same tick's sendNow slot), so this one waits for the next tick. Two uses before one
        // movement packet carry two looks the server hears only one of: GrimAC BadPacketsJ (grim-autopilot-flag-1016,
        // testkit 62-argrim-autopilot: a hop held behind an unpaired click went with its block half, the click paired, and
        // the next hop followed in the same tick - two teleports answered together).
        if (com.killer560.hub.util.RightClick.itemUsesSent() != itemUsesAtTickStart) {
            waitReason = "one use per tick (a use already went this tick)";
            return;
        }
        LocalPlayer player = client.player;
        // With the warp item the trip swapped to still in hand, his click would ride it (a stick's click went out as
        // an AOTV use, 1126-hx-greenwarp-same-use wire t195): his slot goes back first, in vanilla's order (slot, then
        // his use), and the hop's own swap goes with the hop next tick. Whatever else the hop waits for below: held for a
        // server teleport, it left his clicks on the warp item (1202-hx-hopclick-held-tp).
        int slot = handBefore;
        if (slot >= 0 && slot != player.getInventory().getSelectedSlot() && pendingItems != null
                && (holdingAny(pendingItems) || manaHeld(player))
                && com.killer560.hub.autoclear.ClearHooks.hisUseClicksQueued.applyAsInt(client) > 0 && !hasSwappedThisTick
                && com.killer560.hub.util.HotbarSelect.inTick() && !com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            com.killer560.hub.util.HotbarSelect.select(client, player, slot);
            hasSwappedThisTick = true;
        }
        // An etherwarp goes only while the server has him sneaking. A screen of his opened and shut inside the tick (his
        // inventory, a click) releases every key, and the player_input saying so leaves before a hop sent late in that
        // tick: the server took the use as an Instant Transmission and nothing landed (62-argrim-1122-same-plan-openclick,
        // openclick-nolanding-1125). The sneak is pressed again and the hop goes once the server has heard it.
        Vec3 plainFeet = pendingBlock == null || pendingFrom == null || player.getLastSentInput().shift() || activeNode == null
                || activeNode.getClass() != ClearNode.EtherNode.class ? null
                : confirmed == issued.size() - 1 && !flightAhead() ? com.killer560.hub.util.RightClick.heardFeet(player) : pendingFrom;
        float[] plain = plainFeet == null ? null : plainLook(plainFeet, pendingBlock, 0);
        if (pendingBlock != null && plain == null && !player.getLastSentInput().shift()) {
            // No stop and no skip, but a hold past 5 s says what holds it (blazechest-1202: an open chest window held one 828 s).
            long heldNow = System.currentTimeMillis();
            hopsHeld++;
            if (sneakHeldSince == 0) {
                sneakHeldSince = heldNow;
            } else if (heldNow - sneakHeldSince > 5_000L && !sneakHeldWarned) {
                sneakHeldWarned = true;
                LOGGER.warn("[Path] Warp: still held after 5 s for the server to hear the sneak (screen {})",
                        com.killer560.hub.compat.McCompat.screen(client));
            }
            String why = "the server hearing the sneak again (his own input released it)";
            if (!why.equals(waitReason)) { LOGGER.info("[Path] Warp: held until {}", why); }
            waitReason = why;
            return;
        }
        sneakHeldSince = 0;
        sneakHeldWarned = false;
        if (plain == null && pendingHeldTicks == 0 && player.getLastSentInput().shift()
                && com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaLow() && nextGoesPlain()) {
            // The bar runs dry soon: a tick to let the sneak go buys this hop for a quarter of the mana.
            waitReason = "the sneak going up for a plain teleport (mana is low)";
            pendingHeldTicks++;
            plainForMana++;
            return;
        }
        // With no landing of ours in flight (a queue's first hop, or a later burst's) the server casts from the spot the last
        // movement packet reported: he may have fallen, or settled the 0.05 under the landing the hop was planned from, and a
        // flat ray then clips a block early. Aimed again from there, no tick spent; with no look that lands, planned again.
        if (pendingBlock != null && pendingFrom != null && confirmed == issued.size() - 1 && !flightAhead()) {
            Vec3 heard = com.killer560.hub.util.RightClick.heardFeet(player);
            double off = heard.distanceTo(pendingFrom);
            if (off > 0.01 && plain == null) {
                Vec3 eye = new Vec3(heard.x, heard.y + TeleportUtils.eyeHeight(true), heard.z);
                TeleportUtils.Rotation rot = TeleportUtils.reaim(eye, pendingBlock, hopRange() + 1.0, interact[0], interact[1]);
                if (rot != null) {
                    LOGGER.info("[Path] Warp: aimed again from where the server has him {} ({} off the planned spot) at {}",
                            fmt(heard), String.format(java.util.Locale.ROOT, "%.2f", off), pendingBlock.toShortString());
                    interact = new float[]{rot.yaw(), rot.pitch()};
                    pendingInteract = interact;
                    pendingFrom = heard;
                    firstHopReaims++;
                } else if (!TeleportUtils.landsOn(eye, interact[0], interact[1], hopRange() + 1.0, pendingBlock)) {
                    TripCache.dropSettledMiss(BlockPos.containing(heard.x, heard.y - 0.2, heard.z), pendingBlock);
                    if (replanHeldHop(heard)) {
                        pendingInteract = null;
                        return;
                    }
                    LOGGER.info("[Path] Warp: no ray from {} lands on {} - sending the planned look",
                            fmt(heard), pendingBlock.toShortString());
                }
            }
        }
        // A crusher in the way leaves by itself, so the hop waits for it as long as one cycle lasts instead of timing out
        // and planning the same hop again. Before the aim below, whose ray would meet the crusher and rule the hop out.
        if (plain == null && pendingBlock != null && com.killer560.hub.crushers.CrusherField.warpBlocked(
                (pendingFrom != null && player.position().distanceTo(pendingFrom) >= 1.0 ? pendingFrom : player.position())
                        .add(0, TeleportUtils.eyeHeight(true), 0), Vec3.atBottomCenterOf(pendingBlock.above()))) {
            waitReason = "a crusher in the hop's line or at its landing";
            if (++pendingHeldTicks <= CRUSHER_WAIT_TICKS) {
                ticksSinceProgress = 0;
            }
            return;
        }
        // A hop that waited a tick is aimed again from where he stands when it goes: it is planned from a landing 1.05 up
        // and he rests 0.05 lower a few ticks later (Auto Routes' reaimIfMoved does the same).
        if (pendingHeldTicks > 0 && pendingBlock != null && pendingFrom != null && plain == null) {
            Vec3 at = player.position();
            // Only once he is ON the planned spot (resting a little off it). Further off he has not landed client-side
            // yet - a hop goes on from the prediction while the last one is in flight - and the server already has him
            // there, so the planned look is the right one (aimed from the old spot it sent 1015-sim-clickgap's hops off
            // the plan, 2026-10-15).
            // Past 0.01, not 0.05 (Auto Routes' REAIM_EPSILON): the settle is 0.05 itself, and at block tops such as 69, -8
            // or -40 the double reads 0.0499999, so those hops went with the look aimed 0.05 too high and landed a block
            // off the plan (1015-sim-clickgap, clickgap-262-1125).
            double off = at.distanceTo(pendingFrom);
            if (off > 0.01 && off < 1.0) {
                Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z);
                TeleportUtils.Rotation rot = TeleportUtils.reaim(eye, pendingBlock, hopRange() + 1.0, interact[0], interact[1]);
                if (rot != null) {
                    LOGGER.info("[Path] Warp: held {} tick(s), aimed again from {} ({} off the planned spot) at {}",
                            pendingHeldTicks, fmt(at), String.format(java.util.Locale.ROOT, "%.2f", off),
                            pendingBlock.toShortString());
                    interact = new float[]{rot.yaw(), rot.pitch()};
                    pendingInteract = interact;
                    pendingFrom = at;
                } else {
                    // Planned from the landing 0.05 up, it has no ray from where he settles: no plan may take it again,
                    // or the plan from here warps onto his own block for the 0.05 and holds it once more (clickgap-loop-1125).
                    TripCache.dropSettledMiss(BlockPos.containing(at.x, at.y - 0.2, at.z), pendingBlock);
                    if (replanHeldHop(at)) {
                        pendingInteract = null;
                        return;
                    }
                    LOGGER.info("[Path] Warp: held {} tick(s), no ray from {} lands on {} - sending the planned look",
                            pendingHeldTicks, fmt(at), pendingBlock.toShortString());
                    pendingFrom = at;
                }
            }
        }
        // The block an etherwarp must land on; none for a use without sneak, whose look holds from either eye already.
        BlockPos ether = plain == null ? pendingBlock : null;
        if (plain != null) {
            interact = plain;
        }
        // Same direction as the target, expressed relative to the running (unwrapped) yaw.
        float yaw0 = player.getYRot() + Mth.wrapDegrees(interact[0] - player.getYRot());
        float pitch0 = Mth.clamp(interact[1], -90f, 90f);
        // A right click on a block may be waiting on the server for its second half, and the server's look meets a block
        // (util/RightClick): the hop would be taken as that click's end and not warp. The body faces the hop now, so this
        // tick's movement packet tells the server, and it goes next tick; canNext queues nothing behind it meanwhile.
        // From where the server has him: the planned spot, which the client may not have seen him land on yet.
        Vec3 serverFeet = pendingFrom != null && player.position().distanceTo(pendingFrom) >= 1.0 ? pendingFrom : null;
        // The server's ray along this look (from the 1.8 eye) meets a block this client's look cannot reach, so no click
        // could pair the use and it would be dropped: aim at the same block along a look whose rays agree. The turn to it
        // below costs the one tick (killer560, 2026-10-15: "nothing that flags or breaks"); rays that agree cost nothing.
        Vec3 aimFeet = serverFeet != null ? serverFeet : player.position();
        float[] reaim = ether == null ? null : com.killer560.hub.util.RightClick.reaimIfUnpairable(client, player,
                serverFeet, new Vec3(aimFeet.x, aimFeet.y + TeleportUtils.eyeHeight(true), aimFeet.z), ether,
                hopRange() + 1.0, yaw0, pitch0, "[Path] Warp");
        if (reaim != null) {
            interact = new float[]{Mth.wrapDegrees(reaim[0]), reaim[1]};
            pendingInteract = interact;
        }
        float yaw1 = reaim != null ? reaim[0] : yaw0;
        float pitch1 = reaim != null ? reaim[1] : pitch0;
        // A warp sent while the sneak is still fresh may be cast from his standing eye (1.62, not 1.27): aim where both eyes
        // land on the planned block, no tick spent; with no such look the hop waits one tick for the sneak to age. Not a wait
        // by default: routes never wait, so the look moves rather than the tick (zpew-standeye-senders). The look also moves
        // two ticks after the sneak (the hop is a tick-start packet, and a server that stalled still cast such hops standing:
        // his 11-25 log, 15:32:40 warp 2 landed exactly one standing-eye block past its aim), but with no look for both eyes
        // that hop goes as planned: waiting there too made Auto Clear's trips after a kill a tick late (1124-sim-ac-presneak
        // 409 -> 437 room ticks) to save a miss about 1 in 100 such hops shows. An older sneak the server has not shown yet moves
        // the look too, and never waits.
        float[] both = ether == null || !com.killer560.hub.zpew.ZeroPingEtherwarp.sneakUnheard() ? null
                : com.killer560.hub.util.RightClick.aimForBothEyes(client, player, serverFeet, aimFeet, ether,
                        hopRange(), yaw1, pitch1);
        if (both == null && leavingTrapTick >= clientTicks - 3 && pendingHeldTicks == 0 && serverFeet == null
                && com.killer560.hub.zpew.ZeroPingEtherwarp.sneakFresh()) {
            both = nearerFirstLanding(client, player, aimFeet);
        }
        // At sneak age 2 a standing-eye cast that lands far from the plan (his 12-04 Pit warp: 5 blocks past, a 24 block
        // correction) is worth the one tick; a near one still goes as planned (the 409 -> 437 cost above).
        boolean farStanding = both == null && ether != null && standingMissBlocks(aimFeet, yaw1, pitch1, ether) > 3.0;
        // Fresh because his menu click stood him up: his next click would stand him up again before the sneak ages, so the
        // wait would starve the trip; the hop goes as planned.
        boolean menuRenewed = menuStoodTick >= clientTicks - 4;
        if (both == null && ether != null && !menuRenewed
                && (com.killer560.hub.zpew.ZeroPingEtherwarp.sneakFresh() || farStanding)
                && com.killer560.hub.zpew.ZeroPingEtherwarp.sneakFresh(2)) {
            waitReason = "the sneak reaching the server (no look lands on the block from both the standing and the crouched eye)";
            pendingHeldTicks++;
            return;
        }
        if (both != null) {
            if (both[0] != yaw1 || both[1] != pitch1) {
                LOGGER.info("[Path] Warp: sneak still fresh - re-aimed {} / {} -> {} / {} so the standing eye lands on {} too",
                        String.format(java.util.Locale.ROOT, "%.2f", Mth.wrapDegrees(yaw1)), String.format(java.util.Locale.ROOT, "%.2f", pitch1),
                        String.format(java.util.Locale.ROOT, "%.2f", Mth.wrapDegrees(both[0])), String.format(java.util.Locale.ROOT, "%.2f", both[1]),
                        pendingBlock.toShortString());
                pendingInteract = new float[]{Mth.wrapDegrees(both[0]), both[1]};
                standingReaims++;
            }
            yaw1 = both[0];
            pitch1 = both[1];
        }
        final float yaw = com.killer560.hub.util.PlaceRotationGuard.steer(com.killer560.hub.util.PlaceRotationGuard.shortWay(yaw1));
        final float pitch = pitch1;
        // A block click with the item this warp uses went too few ticks ago for Hypixel to take a warp after it: the hop waits, as Auto Routes' click-gap
        // hold does (mana first: that wait has its own reason).
        if (com.killer560.hub.modules.Modules.installed("playerstats") && com.killer560.hub.playerstats.ManaWaits.note("trip warp",
                com.killer560.hub.playerstats.ManaHand.waits(client, player, plain == null))
                || manaDoubt && confirmed < sentHops()) {
            waitReason = "mana (not enough for Aspect of the Void - the action bar says so)";
            pendingHeldTicks++;
            return;
        }
        if (com.killer560.hub.util.ClickGap.tooSoon(player)) {
            waitReason = "the click-gap (a block click went too few ticks ago)";
            pendingHeldTicks++;
            turnEarly(client, player, serverFeet, yaw, pitch);
            return;
        }
        if (com.killer560.hub.util.ActionGate.hisActGoesThisTick(client)) {
            // His attack or drop key goes out in this tick's handleKeybinds, after us: vanilla sends none after a use in one
            // tick (GrimAC PacketOrderI / G, 62-argrim-1122-same-plan-attack). His goes now, the hop next tick.
            waitReason = "letting his attack go first";
            pendingHeldTicks++;
            return;
        }
        if (com.killer560.hub.autoclear.ClearHooks.hisUseClicksQueued.applyAsInt(client) > 0) {
            // His right click goes out in this tick's handleKeybinds, after us, on his crosshair: a block click of his after
            // the hop's bare use_item in one tick is GrimAC PacketOrderN (experimental, 62-argrim-1122-same-plan-use).
            waitReason = "letting his right click go first";
            LOGGER.info("[Path] hop held a tick: his right click goes first");
            pendingHeldTicks++;
            return;
        }
        if (com.killer560.hub.util.RightClick.mustTurnFirst(player, serverFeet, yaw, pitch, "[Path] Warp")) {
            BODY.turn(player, yaw, pitch);
            waitReason = "the server hearing the hop's look first (a block click is unpaired)";
            pendingHeldTicks++;
            return;
        }
        // His scroll between ticks moved the hand off the warp item since the hop was queued: the item goes back first, in
        // vanilla's order (slot, then use). Sent with his slot, the use was made with the wrong item and the swap back
        // after it was GrimAC PacketOrderE (62-argrim-1117-same-chain-swap, experimental).
        if (pendingItems != null && !holdingAny(pendingItems)) {
            if (com.killer560.hub.util.HotbarSelect.swapWouldFlag() || !sendHisSlotFirst(client) || !swapById(pendingItems)
                    || !holdingAny(pendingItems)) {
                waitReason = "the warp item back in hand (he scrolled off it)";
                pendingHeldTicks++;
                return;
            }
            if (com.killer560.hub.util.ClickGap.tooSoon(player)) {
                waitReason = "the click-gap (he scrolled off the item the click went with)";
                pendingHeldTicks++;
                return;
            }
        }
        if (com.killer560.hub.util.HotbarSelect.refused()) {
            waitReason = "the warp item in hand (one slot change a tick)";
            pendingHeldTicks++;
            return;
        }
        pendingInteract = null;
        // A hop that left a tick or more after it was queued: Ticks Between Etherwarps counts from the tick it went.
        // One more than the gap, because this tick's updateDelays still runs after a held hop's send.
        int tickGap = LiveMapConfig.getInstance().getEtherwarpTickGap();
        if (tickGap > 1 && pendingBlock != null && clientTicks != pendingQueuedTick) {
            globalDelay = tickGap + 1;
        }
        if (pendingHeldTicks > 0) {
            ticksSinceProgress = 0; // a held hop leaves only now: its landing wait starts here, not at the first hold
            hopsHeld++;
        }
        pendingHeldTicks = 0;
        // Never a hop from inside a trap room (killer560, 2026-10-06: "it shouldn't be able to etherwarp in trap - just
        // to enter it"): a path may land him in one, but the next hop does not go out from there.
        DungeonLayout layout = DungeonLayout.current();
        int room = layout.roomAtWorld(player.getX(), player.getZ());
        if (AutoClearUtils.isTrap(layout, room) && DungeonLayout.inServerRoom(player.getX(), player.getZ())) {
            LOGGER.warn("[Path] not warping from inside {} - no etherwarp in a trap room", layout.name(room));
            cancel();
            lastPathFailed = true;
            ModChat.send(CHAT, ModChat.bad("Stopped: "), ModChat.text("in a trap room - no etherwarp from inside one"));
            return;
        }
        // The body faces the hop for this tick's movement packet; only the camera stays still (see BODY).
        BODY.turn(player, yaw, pitch);
        int usesBefore = com.killer560.hub.util.RightClick.usesSent();
        int eatenBefore = com.killer560.hub.util.RightClick.barePairedUses();
        try {
            com.killer560.hub.util.RightClick.sendFrom(serverFeet, () -> sendHop(client, player, yaw, pitch));
        } finally {
            ownUses += com.killer560.hub.util.RightClick.usesSent() - usesBefore;
        }
        if (plain != null) {
            LOGGER.info("[Path] Warp: plain teleport onto {}, no sneak (yaw {} pitch {})", pendingBlock.toShortString(), yaw, pitch);
            plainSent();
        }
        if (com.killer560.hub.util.RightClick.barePairedUses() > eatenBefore && !issued.isEmpty()) {
            eatenHop = new float[]{Mth.wrapDegrees(yaw), pitch};
            eatenBlock = pendingBlock;
            eatenFrom = pendingFrom;
            eatenAt = clientTicks;
            eatenLag = ServerLag.mark();
            eatenIndex = issued.size() - 1;
        }
    }

    /** The hop's right click itself: the block half when its look meets a block in reach, then the use. */
    private static void sendHop(Minecraft client, LocalPlayer player, float yaw, float pitch) {
        com.killer560.hub.util.RightClick.beforeUse(client, player, yaw, pitch, "[Path] Warp");
        // The same packet in the dungeon sim: its integrated server answers a use packet the way Hypixel's does
        // (roomsim.SimAbilities), resolving the hop from its own copy of him, so hops chain from the prediction
        // one a tick there too.
        // Where each hop leaves from, for the way back out of a block no planner chain leaves (acquizlate2-1123).
        com.killer560.hub.autoclear.ClearHooks.noteStand.accept(player.blockPosition());
        hopSends.add(clientTicks);
        hopLags.add(ServerLag.mark());
        if (hopSends.size() > 200) {
            hopSends.remove(0);
            hopLags.remove(0);
        }
        // Zero Ping Etherwarp's Works For: whose trip this hop is.
        com.killer560.hub.zpew.ZpewSource zpew = com.killer560.hub.zpew.ZeroPingEtherwarp.sending(hopSource());
        try {
            if (client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
                // His slot change still pending from between ticks goes first, as vanilla useItem sends it (else the use
                // is made with his old item and the swap after it is GrimAC PacketOrderE, 62-argrim-1105-same-chain-swap).
                invoker.killer560smod$invokeEnsureHasSentCarriedItem();
                invoker.killer560smod$invokeStartPrediction(client.level,
                        sequence -> new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, sequence, yaw, pitch));
            } else {
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
            }
        } finally {
            com.killer560.hub.zpew.ZeroPingEtherwarp.done(zpew);
        }
    }

    /**
     * Which feature this hop's trip belongs to, for Zero Ping Etherwarp's Works For list: the etherwarp hopper's own
     * nodes, then Auto Secret / Dungeon Autopilot while either runs, then Auto Clear while it runs, else the Interactive
     * Map (its presses, Go + Secret, Auto Blood Rush, Auto Routes' Go To and start-node trips, puzzle walk-ins).
     */
    static com.killer560.hub.zpew.ZpewSource hopSource() {
        if (com.killer560.hub.modules.Modules.installed("pathfinding")
                && com.killer560.hub.pathfinding.EtherwarpHopper.owns(activeNode)) {
            return com.killer560.hub.zpew.ZpewSource.PATHFINDING;
        }
        if (Activities.isRunning("autosecret")) {
            return com.killer560.hub.zpew.ZpewSource.AUTO_SECRET;
        }
        if (Activities.isRunning("autoclear")) {
            return com.killer560.hub.zpew.ZpewSource.AUTO_CLEAR;
        }
        return com.killer560.hub.zpew.ZpewSource.INTERACTIVE_MAP;
    }

    /** The client tick (this class's own count) of each hop's use packet, newest last. */
    private static final List<Long> hopSends = new java.util.ArrayList<>();
    /** The {@link ServerLag#mark} each of {@link #hopSends} went out with. */
    private static final List<Long> hopLags = new java.util.ArrayList<>();

    private static long clientTicks;
    /** {@link #clientTicks} at the start of which the sent input first carried the sneak, -1 while it does not. */
    private static long sneakSentAt = -1;
    private static final int SNEAK_HEARD_TICKS = 3;
    /** Warps a burst must carry to be worth waiting SNEAK_HEARD_TICKS for the sneak (each hop alone takes ~2 ticks). */
    static final int BURST_MIN_HOPS = 3;

    /** Etherwarp hops at the head of the path, counted up to {@code cap}. */
    private static int etherHopsAhead(int cap) {
        int n = 0;
        for (ClearNode node : nodes) {
            if (!(node instanceof ClearNode.EtherNode) || ++n >= cap) {
                break;
            }
        }
        return n;
    }
    /** {@link #clientTicks} when the newest path hop went out: its landing time feeds the refused-warp deadline. */
    private static long lastIssueTick;
    /** {@code RightClick.itemUsesSent()} when this tick began (before every START handler): one hop use per tick. */
    private static int itemUsesAtTickStart;
    /** Hops re-aimed so the standing eye lands on the block too (the sneak was fresh); read by the testkit. */
    private static int standingReaims;

    public static int standingReaims() { return standingReaims; }

    /** The ticks of {@link #hopSends}: the testkit measures the pace with them, beside the packets themselves. */
    public static List<Long> hopSendTicks() {
        return List.copyOf(hopSends);
    }

    private static void updateDelays() {
        // Not while the last hop is still waiting to be sent (util/RightClick): letting go of the forced sneak under it
        // sent the hop as an Instant Transmission, 24 blocks off the plan.
        if (compDelay > 0 && pendingInteract == null && --compDelay == 0) {
            active = false;
            activeNode = null;
        }
        if (globalDelay > 0) {
            globalDelay--;
        }
        if (hypeDelay > 0) {
            hypeDelay--;
        }
    }

    /** Given the next etherwarp's landing block, whether it waits; the warps before it go (Auto Clear: the goal's way-out
     *  check). Dropped with the path (cancel, its last hop sent) or by the next trip. */
    private static java.util.function.Predicate<BlockPos> hopHold;

    public static void holdHops(java.util.function.Predicate<BlockPos> hold) {
        hopHold = hold;
    }

    private static boolean hopHeld() {
        if (nodes != null && !nodes.isEmpty()) {
            if (nodes.size() == 1 && exitGen == improveGen) {
                waitReason = "the rest of the trip being searched";
                return true;
            }
            if (nodes.get(0) instanceof ClearNode.EtherNode d && d.dig != null) {
                waitReason = "the block in its line";
                return true;
            }
        }
        java.util.function.Predicate<BlockPos> h = hopHold;
        if (h == null || nodes == null || nodes.isEmpty() || !(nodes.get(0) instanceof ClearNode.EtherNode n)) {
            return false;
        }
        if (h.test(BlockPos.containing(n.points.size() > 1 ? n.points.get(1) : n.pos))) {
            waitReason = "the landing's way-out check";
            hopsHeld++;
            return true;
        }
        return false;
    }

    /** His open container keeps the sneak up ({@link #forceSneakNow}) and his own inventory the hop ({@link #canNext}). */
    private static boolean hisMenuHolds() {
        net.minecraft.client.gui.screens.Screen open = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        return open instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                && (!com.killer560.hub.util.ModScreens.walkInventory.test(open) || com.killer560.hub.pathfinding.MoveHooks.invWalkHeld.getAsInt() > 0);
    }

    private static boolean canNext() {
        if (com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance())
                instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen && hisMenuHolds()) {
            // His own inventory is open: a click in it on a tick that carries a hop (the mod's sneak, his click) is GrimAC
            // MultiActionsC (testkit 62-argrim-1110-mapchain-same-click); the path waits for him to close it.
            waitReason = "his inventory is open";
            hopsHeld++;
            return false;
        }
        if (syncDelay != 0 || globalDelay > 0 || nodes == null || nodes.isEmpty()) {
            return false;
        }
        if (pendingInteract != null || eatenHop != null) {
            return false;   // a hop is still waiting to be sent, or to be sent again (util/RightClick): nothing behind it
        }
        if (hopHeld()) {
            return false;
        }
        // Landings still to come and a warp behind them: the sneak stays down for it. Let go, the next burst of a trip of more
        // warps than one tick carries waited SNEAK_HEARD_TICKS for it again.
        if (compDelay == 0 && !(issued.size() > confirmed && nodes.get(0) instanceof ClearNode.EtherNode)) {
            active = false;
        }
        return true;
    }

    /** Without the keyboard-input mixin (mixin config not loaded) hold the sneak key mapping instead. */
    private static void applySneakFallback(Minecraft client) {
        if (sneakMixinApplied) {
            return;
        }
        boolean want = forceSneakNow() || (nodes != null && !nodes.isEmpty() && nodes.get(0) instanceof ClearNode.EtherNode);
        if (want) {
            HeldKeys.press(client.options.keyShift, true);
            forcedSneakKey = true;
        } else if (forcedSneakKey) {
            forcedSneakKey = false;
            HeldKeys.press(client.options.keyShift, false);
        }
    }

    static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(stack); // read-only, no deep copy (fps-auto-1015)
        return tag.getStringOr("id", null);
    }

    /** His slot the last swap to a trip item went from (kept past a trip), or -1. */
    private static int hisSlot = -1;

    /**
     * The hand holds one of {@code ids} as far as the SERVER knows: an item in his own slot (where a swap went from) with
     * another one elsewhere is a GrimAC resync's write after a refused click of his, so the real one is swapped to.
     */
    static boolean holdingAny(String[] ids) {
        if (!heldIsAny(ids)) {
            return false;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        int sel = player.getInventory().getSelectedSlot();
        if (sel != hisSlot) {
            return true;
        }
        for (int i = 0; i <= 8; i++) {
            String id = i == sel ? null : skyblockId(player.getInventory().getItem(i));
            for (String s : ids) {
                if (s.equalsIgnoreCase(id)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean heldIsAny(String[] ids) {
        LocalPlayer player = Minecraft.getInstance().player;
        String id = player == null ? null : skyblockId(player.getMainHandItem());
        if (id == null) {
            return false;
        }
        for (String s : ids) {
            if (s.equalsIgnoreCase(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Before automation takes the hand back from his scroll: his slot, still pending from between ticks, goes out first,
     * so the server hears his choice and the order is one vanilla itself sends (his slot from {@code gameMode.tick}, a
     * hotbar key's slot, then the use). Inside a tick only; outside one vanilla sends the final slot anyway.
     * @return always true (for use in a condition chain)
     */
    public static boolean sendHisSlotFirst(Minecraft client) {
        if (com.killer560.hub.util.HotbarSelect.inTick() && client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeEnsureHasSentCarriedItem();
        }
        return true;
    }

    /** The client tick {@link #swapById} last held its swap for a tick (his click first, one swap a tick, PacketOrderE). */
    private static long swapHeldOn = -1;
    /** His slot before this queue's first swap to a trip item, or -1 (he held it himself). */
    private static int handBefore = -1;

    /**
     * True when this tick's {@link #swapById} found the item but held the swap a tick: the hop waits. Until 11-26 a node
     * read that as no item and cancelled its trip, so a trip asked for in a tick his right click was queued ended with no
     * warp and no word (1126-hx-greenwarp-same-use: 11 of 12 legs "warp missed" with no use sent).
     */
    static boolean swapHeldThisTick() {
        return swapHeldOn == clientTicks;
    }

    /** The reference {@code SwapManager.swapById}: hotbar only, at most one swap per tick. */
    static boolean swapById(String[] ids) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null) {
            return false;
        }
        for (int i = 0; i <= 8; i++) {
            String id = i == hisSlot && player.getInventory().getSelectedSlot() == i ? null : skyblockId(player.getInventory().getItem(i));
            if (id == null) {
                continue;
            }
            for (String s : ids) {
                if (s.equalsIgnoreCase(id)) {
                    if (player.getInventory().getSelectedSlot() == i) {
                        return true;
                    }
                    // Never a slot change behind a use / click this server tick (GrimAC PacketOrderE): it goes next tick.
                    if (hasSwappedThisTick || com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
                        swapHeldOn = clientTicks;
                        return false;
                    }
                    // His right click queued for this tick's handleKeybinds goes with HIS item: swapped first, it rode the
                    // warp item (a stick's click became a 12-block Instant Transmission, 1126-hx-greenwarp-same-use).
                    if (com.killer560.hub.autoclear.ClearHooks.hisUseClicksQueued.applyAsInt(client) > 0) {
                        waitReason = "letting his right click go first (with his own item)";
                        swapHeldOn = clientTicks;
                        return false;
                    }
                    if (!heldIsAny(ids)) {
                        hisSlot = player.getInventory().getSelectedSlot();
                    }
                    if (handBefore < 0) {
                        handBefore = player.getInventory().getSelectedSlot();
                    }
                    if (handBack && backSlot < 0) {
                        backSlot = player.getInventory().getSelectedSlot();
                        backSwapTick = clientTicks;
                    }
                    // Through vanilla's own ensureHasSentCarriedItem, as Auto Routes' RouteExecutor.select does, so
                    // the game mode's carriedIndex agrees and its tick() does not send the same slot a second time
                    // (sent by hand, every swap went out twice). Asked for outside a tick - a trip started from an END
                    // handler or a task - it goes with the next tick instead: util/HotbarSelect (GrimAC Post).
                    if (com.killer560.hub.util.HotbarSelect.inTick()) {
                        swappedInTickOn = clientTicks;   // sent now, ahead of any use this tick
                    }
                    com.killer560.hub.util.HotbarSelect.select(client, player, i);
                    hasSwappedThisTick = true;
                    return true;
                }
            }
        }
        String missing = String.join(", ", ids);
        if (!missing.equals(missingSaid) || clientTicks - missingSaidTick >= 100) {   // primes ask every tick: once per 5 s
            missingSaid = missing;
            missingSaidTick = clientTicks;
            ModChat.send(CHAT, ModChat.bad("Could not find "), ModChat.value(missing));
        }
        return false;
    }

    private static String missingSaid;
    private static long missingSaidTick;

    /** The tick {@link #leavingTrap} was last called on. */
    private static long leavingTrapTick = Long.MIN_VALUE;
    /** How far around him, and how far past the box between him and the planned landing, another first landing is looked for, in blocks. */
    private static final int NEARER_REACH = 4;
    private static final int NEARER_PAST = 8;
    /** Blocks down per block across from which one look can meet the same floor block from both eyes (0.35 apart). */
    private static final double BOTH_EYES_SLOPE = 0.36;
    /** Landings tried with rays at most, on the one tick this is asked. */
    private static final int NEARER_TRIES = 24;

    /** He walks out of a trap room and the trip's first warp should go the tick the server takes one: see {@link #nearerFirstLanding}. */
    public static void leavingTrap() {
        leavingTrapTick = clientTicks;
    }

    /**
     * The queue's first warp has no look that meets its block from both the standing and the crouched eye: another block
     * of the same room, by him or on the way there, that has one and that the second warp still reaches its own landing from
     * takes its place, so the trip keeps its number of warps and none waits a tick for the sneak to age.
     * @return the look onto it, the queue already going on from there; null when there is none
     */
    private static float[] nearerFirstLanding(Minecraft client, LocalPlayer player, Vec3 feet) {
        List<ClearNode> rest = nodes;
        DungeonLayout layout = DungeonLayout.capture();
        if (pendingBlock == null || issued.size() != 1 || confirmed != 0 || rest == null || layout == null || rest.isEmpty()
                || !(rest.get(0) instanceof ClearNode.EtherNode next)) {
            return null;
        }
        int room = layout.roomAtWorld(pendingBlock.getX() + 0.5, pendingBlock.getZ() + 0.5);
        BlockPos at = BlockPos.containing(feet);
        List<BlockPos> near = new ArrayList<>();
        BlockPos to = pendingBlock;
        BlockPos low = new BlockPos(Math.min(at.getX(), to.getX()) - NEARER_PAST, Math.min(at.getY() - 3, to.getY() - 1),
                Math.min(at.getZ(), to.getZ()) - NEARER_PAST);
        BlockPos high = new BlockPos(Math.max(at.getX(), to.getX()) + NEARER_PAST, at.getY() + 2,
                Math.max(at.getZ(), to.getZ()) + NEARER_PAST);
        for (BlockPos p : BlockPos.betweenClosed(low, high)) {
            double x = p.getX() + 0.5;
            double z = p.getZ() + 0.5;
            boolean byHim = p.getY() >= at.getY() - 3 && Math.abs(p.getX() - at.getX()) <= NEARER_REACH
                    && Math.abs(p.getZ() - at.getZ()) <= NEARER_REACH;
            // Only a block's top takes a steep look; its side takes any: the edge of a raised floor shows right across the room.
            double dx = feet.x - x;
            double dz = feet.z - z;
            BlockPos side = Math.abs(dx) > Math.abs(dz) ? p.offset(dx > 0 ? 1 : -1, 0, 0) : p.offset(0, 0, dz > 0 ? 1 : -1);
            if ((byHim || feet.y + TeleportUtils.eyeHeight(true) - p.getY() - 1 >= BOTH_EYES_SLOPE * Math.hypot(dx, dz)
                    || (TeleportUtils.flagsOf(client.level.getBlockState(side)) & TeleportUtils.PASSABLE) != 0)
                    && TeleportUtils.landable(p) && layout.roomAtWorld(x, z) == room && DungeonLayout.inServerRoom(x, z)) {
                near.add(p.immutable());
            }
        }
        near.sort(java.util.Comparator.comparingDouble(p -> p.distSqr(pendingBlock)));
        Vec3 eye = feet.add(0, TeleportUtils.eyeHeight(true), 0);
        int tries = 0;
        for (BlockPos p : near) {
            TeleportUtils.Rotation rot = TeleportUtils.oneHop(eye, p, hopRange())
                    ? TeleportUtils.getEtherwarpDirection(eye, p, hopRange()) : null;
            if (rot == null) {
                continue;
            }
            if (++tries > NEARER_TRIES) {
                break;
            }
            float[] look = com.killer560.hub.util.RightClick.aimForBothEyes(client, player, null, feet, p, hopRange(),
                    player.getYRot() + Mth.wrapDegrees(rot.yaw() - player.getYRot()), rot.pitch());
            Vec3 landing = new Vec3(p.getX() + 0.5, p.getY() + 1.05, p.getZ() + 0.5);
            ClearNode.EtherNode second = look == null ? null : aimedFrom(landing, next);
            if (second == null) {
                continue;
            }
            LOGGER.info("[Path] Warp: no look lands on {} from both the standing and the crouched eye - by {} instead, the"
                    + " next warp still lands where it was planned ({} tried)", pendingBlock.toShortString(), p.toShortString(), tries);
            List<ClearNode> swapped = new ArrayList<>(rest);
            swapped.set(0, second);
            nodes = swapped;
            issued.set(0, landing);
            position = new double[]{landing.x, landing.y, landing.z};
            pendingBlock = p;
            pendingInteract = new float[]{Mth.wrapDegrees(look[0]), look[1]};
            return look;
        }
        LOGGER.info("[Path] Warp: no other first landing has a look from both eyes and the same next warp ({} blocks, {} in sight)", near.size(), tries);
        return null;
    }

    /** Horizontal blocks between the planned block and where the standing eye (1.62) would land this look; 0 if unknown. */
    private static double standingMissBlocks(Vec3 feet, float yaw, float pitch, BlockPos block) {
        TeleportUtils.RaycastResult up = TeleportUtils.getEtherPos(new Vec3(feet.x, feet.y + 1.62, feet.z), yaw, pitch, hopRange());
        if (up == null || !up.succeeded() || up.pos() == null) return 0;
        return Math.hypot(up.pos().getX() - block.getX(), up.pos().getZ() - block.getZ());
    }
}
