package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import com.killer560.hub.notify.ModOverlayMessage;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.puzzlesolvers.WaterBoards.IdentifierMarker;
import com.killer560.hub.puzzlesolvers.WaterBoards.LeverBlock;
import com.killer560.hub.puzzlesolvers.WaterBoards.WoolColor;
import com.killer560.hub.util.ChatColors;

/**
 * Water Board solver. 3 of 5 wool colors are pushed out and one of 4 marker blocks identifies the board layout; together they key into a bundled
 * lever-timing database ({@code water-solutions.json}): click times in seconds for 6 levers and the bucket, from the first water lever flick.
 * Highlights the soonest next click with a tracer and floats a countdown above every remaining click. Never clicks; tracks clicks via a
 * non-canceling {@code useItemOn} TAIL injection to know which times are consumed. Lever positions are fixed relative coordinates.
 */
public final class WaterSolverFeature {

    private static final Map<LeverBlock, List<Double>> solutions = new EnumMap<>(LeverBlock.class);
    private static int patternIdentifier = -1;
    /** The board's wool key and whether its times come from the set the setting does not name (a failed board retries with it). */
    private static String boardSlots;
    private static boolean altSet;
    private static long openedWaterTick = -1;
    private static long tickCounter = 0;
    private static RoomEntry lastRoomEntry = null;
    /** The board is kept through the next room change away from it and the one back ({@link #keepBoardWhileAway}). */
    private static boolean boardKept = false;

    /** Dungeons Autopilot leaves the board for a room during a lever wait (Leave Puzzle Waits): keep it until he is back. */
    public static void keepBoardWhileAway() {
        boardKept = true;
    }
    /** {@link #remainingClicks} cache; null whenever {@code solutions} or a lever's {@code clicked} changed. */
    private static List<Map.Entry<LeverBlock, Double>> remainingCache = null;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzles");
    /** Logging only: last room state and last scan refusal logged, so lines are written on CHANGE, never per tick. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[WaterSolver]");

    private WaterSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        com.killer560.hub.util.PerTickServerClock.register();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("WaterSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("Water Solver tick", () -> WaterSolverConfig.getInstance().isEnabledRaw()), WaterSolverFeature::tick));
        SolverEspRender.registerRender("Water Solver", () -> WaterSolverConfig.getInstance().isEnabledRaw(), WaterSolverFeature::onWorldRender);
    }

    private static void tick(Minecraft client) {
        int step = SERVER_STEP.take();
        serverTicks += step;
        tickInner(client);
        WaterBoardLive board = live;
        if (board != null && step > 0 && client.level != null && patternIdentifier != -1
                && (openedWaterTick != -1 || phase != Phase.SOLVING) && inBoardRoom()) {
            board.observe(client.level, serverTicks, serverTicks - lastAnyClickTick < CLICK_SETTLE_TICKS);
        }
        recoveryTick(client);
        statusTick();
    }

    private static boolean inBoardRoom() {
        RoomEntry room = DungeonModel.currentRoomEntry();
        return room != null && "Water Board".equals(room.name);
    }

    private static void tickInner(Minecraft client) {
        if (!WaterSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + WaterSolverConfig.getInstance().isEnabled()
                        + " inDungeon=" + DungeonState.isInDungeon() + " inBoss=" + DungeonModel.isInBoss()
                        + " - timings and click counts cleared (" + getCountedClicks() + " clicks counted)");
            }
            reset();
            lastRoomEntry = null;
            boardKept = false;
            return;
        }
        tickCounter++;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current != lastRoomEntry) {
            boolean back = current != null && "Water Board".equals(current.name);
            if (boardKept && patternIdentifier != -1) {
                // Left on a Leave Puzzle Waits gap: the levers stay as clicked and the water keeps flowing, so the board,
                // its counts and the water's tick (the clock runs on) are kept until he is back.
                LOGGER.info("[WaterSolver] room changed ({}): keeping board {} ({} clicks counted, water opened at tick {})",
                        back ? "back on the board" : "left on a puzzle wait", patternIdentifier, getCountedClicks(),
                        openedWaterTick);
                boardKept = !back;
            } else {
                if (patternIdentifier != -1) {
                    LOGGER.info("[WaterSolver] room changed: dropping board {} ({} clicks counted, water opened at tick {})",
                            patternIdentifier, getCountedClicks(), openedWaterTick);
                }
                reset();
                boardKept = false;
            }
            lastRoomEntry = current;
        }
        if ((current == null || !"Water Board".equals(current.name)) && !"none".equals(LOG.roomKey)) {
            LOG.room("none", "left Water Board: now in " + (current == null ? "no known room" : current.name));
        }
        if (rebuiltHold > 0) {
            // Sim only: a read taken before the new board's blocks arrive pairs its marker with the old board's wool.
            rebuiltHold--;
            reset();
            return;
        }
        if (current == null || !"Water Board".equals(current.name) || patternIdentifier != -1) return;
        scan(client);
    }

    private static void scan(Minecraft client) {
        Level level = client.level;
        int[] clayAndRotation = DungeonModel.currentRoomClayAndRotation();
        if (level == null || clayAndRotation == null) {
            LOG.room("wait", "in Water Board but not scanning: clay/rotation known=" + (clayAndRotation != null)
                    + " level=" + (level != null) + " - waiting for the map to resolve the room");
            return;
        }
        String roomKey = "room " + clayAndRotation[0] + "," + clayAndRotation[1] + " rot " + clayAndRotation[2];
        if (!roomKey.equals(LOG.roomKey)) {
            LOG.room(roomKey, "Water Board detected: clay=" + clayAndRotation[0] + "," + clayAndRotation[1]
                    + " rotation=" + clayAndRotation[2] + " optimizedPath="
                    + WaterSolverConfig.getInstance().isOptimizedPath());
        }

        Board kept = lastBoard;
        if (kept != null && kept.level() == level && kept.key().equals(roomKey) && !woolClear(level, clayAndRotation)) {
            // Back on a board this world that was left unfinished: its wool no longer reads as the start, so the board
            // it was is loaded and put back first.
            patternIdentifier = kept.identifier();
            boardTimes = kept.times();
            startPowered.putAll(kept.powered());
            waterBaseline = kept.baseline();
            live = WaterBoardLive.read(level, clayAndRotation);
            phase = Phase.SOLVING;
            recoveries++;
            startReset(level, "it was left unfinished");
            return;
        }
        StringBuilder extendedSlots = new StringBuilder();
        WoolColor[] colors = WoolColor.values();
        for (int i = 0; i < colors.length; i++) {
            BlockPos real = realPos(15, 56, colors[i].z, clayAndRotation);
            net.minecraft.world.level.block.state.BlockState cell = level.getBlockState(real);
            if (cell.is(Blocks.MOVING_PISTON)) {
                LOG.scan("moving", "scan waiting: a wool column is still moving");
                return; // read once the pistons settle: a moving cell is neither out nor in
            }
            boolean extended = !cell.isAir();
            if (extended) {
                extendedSlots.append(i);
            }
        }
        if (extendedSlots.length() != 3) {
            LOG.scan("slots " + extendedSlots, "scan waiting: " + extendedSlots.length() + " wool column(s) pushed out"
                    + " (slots \"" + extendedSlots + "\" of purple/orange/blue/green/red), need exactly 3 - retrying every tick");
            return;
        }

        int identifier = -1;
        for (IdentifierMarker marker : WaterBoards.IDENTIFIER_MARKERS) {
            if (level.getBlockState(realPos(marker.x(), marker.y(), marker.z(), clayAndRotation))
                    .is(marker.block())) {
                identifier = marker.identifier();
                break;
            }
        }
        if (identifier == -1) {
            LOG.scan("noid " + extendedSlots, "scan waiting: wool slots " + extendedSlots + " found but none of the "
                    + WaterBoards.IDENTIFIER_MARKERS.size() + " layout marker blocks is present (first marker at "
                    + realPos(WaterBoards.IDENTIFIER_MARKERS.get(0).x(), WaterBoards.IDENTIFIER_MARKERS.get(0).y(), WaterBoards.IDENTIFIER_MARKERS.get(0).z(),
                    clayAndRotation).toShortString() + ") - retrying every tick");
            return;
        }

        altSet = false;
        boardSlots = extendedSlots.toString();
        Map<String, List<Double>> leverTimes = WaterBoards.bundledSolution(optimized(), identifier, boardSlots);
        if (leverTimes == null) {
            LOG.scan("nosol " + identifier + " " + extendedSlots, "solution failed: board " + identifier + " slots "
                    + extendedSlots + " optimizedPath=" + optimized()
                    + " is not in the bundled solutions - nothing will be highlighted");
            return;
        }

        loadTimes(leverTimes);
        boardTimes = leverTimes;
        for (LeverBlock lever : LeverBlock.values()) {
            startPowered.put(lever, leverPowered(level, lever));
        }
        waterBaseline = waterCount(level, clayAndRotation);
        live = WaterBoardLive.read(level, clayAndRotation);
        lastBoard = new Board(level, roomKey, identifier, leverTimes, new EnumMap<>(startPowered), waterBaseline);
        phase = Phase.SOLVING;
        lastClickTick = -1;
        patternIdentifier = identifier;
        LOGGER.info("[WaterSolver] solution computed: board {} wool slots {} optimizedPath={} -> lever times {}",
                identifier, extendedSlots, optimized(), solutions);
    }

    private static void loadTimes(Map<String, List<Double>> leverTimes) {
        solutions.clear();
        for (LeverBlock lever : LeverBlock.values()) {
            lever.clicked = 0;
        }
        worstLate = 0;
        carriedClicks = 0;
        replansThisTry = 0;
        replanned = false;
        for (Map.Entry<String, List<Double>> entry : leverTimes.entrySet()) {
            LeverBlock lever = WaterBoards.fromKey(entry.getKey());
            if (lever != null) {
                solutions.put(lever, entry.getValue());
            } else {
                LOGGER.warn("[WaterSolver] solution key \"{}\" names no known lever - its times are ignored", entry.getKey());
            }
        }
        remainingCache = null;
    }

    /** Delegates to {@link PuzzleCoords#real}, which carries the sim's floor shift. */
    private static BlockPos realPos(int x, int y, int z, int[] clayAndRotation) {
        return PuzzleCoords.real(x, y, z, clayAndRotation);
    }

    private static BlockPos leverRealPos(LeverBlock lever) {
        int[] clayAndRotation = DungeonModel.currentRoomClayAndRotation();
        if (clayAndRotation == null) return BlockPos.ZERO;
        return realPos(lever.x, lever.y, lever.z, clayAndRotation);
    }

    /** The soonest remaining click (same ordering as the tracer/the reference {@code solutionList}), for AutoPuzzles. */
    public record NextClick(boolean water, BlockPos pos, int relativeZ, double time) {
    }

    public static NextClick nextClick() {
        if (patternIdentifier == -1 || solutions.isEmpty()) return null;
        LeverBlock bestLever = null;
        double bestTime = 0.0;
        for (Map.Entry<LeverBlock, List<Double>> entry : solutions.entrySet()) {
            LeverBlock lever = entry.getKey();
            List<Double> times = entry.getValue();
            for (int i = lever.clicked; i < times.size(); i++) {
                double t = times.get(i);
                if (bestLever == null || compareClick(lever, t, bestLever, bestTime) < 0) {
                    bestLever = lever;
                    bestTime = t;
                }
            }
        }
        if (bestLever == null || DungeonModel.currentRoomClayAndRotation() == null) return null;
        return new NextClick(bestLever == LeverBlock.WATER, leverRealPos(bestLever), bestLever.z, bestTime);
    }

    /** Every remaining click, soonest first, in {@link #nextClick}'s order; Auto Water reads the ones after the next to pick a standing spot. */
    public static List<NextClick> upcomingClicks() {
        List<NextClick> out = new ArrayList<>();
        if (patternIdentifier == -1 || solutions.isEmpty() || DungeonModel.currentRoomClayAndRotation() == null) return out;
        List<Map.Entry<LeverBlock, Double>> flat = new ArrayList<>();
        for (Map.Entry<LeverBlock, List<Double>> entry : solutions.entrySet()) {
            List<Double> times = entry.getValue();
            for (int i = entry.getKey().clicked; i < times.size(); i++) {
                flat.add(Map.entry(entry.getKey(), times.get(i)));
            }
        }
        flat.sort((x, y) -> compareClick(x.getKey(), x.getValue(), y.getKey(), y.getValue()));
        for (Map.Entry<LeverBlock, Double> e : flat) {
            LeverBlock lever = e.getKey();
            out.add(new NextClick(lever == LeverBlock.WATER, leverRealPos(lever), lever.z, e.getValue()));
        }
        return out;
    }

    private static int compareClick(LeverBlock a, double ta, LeverBlock b, double tb) {
        boolean aZero = ta == 0.0;
        boolean bZero = tb == 0.0;
        if (aZero != bZero) return aZero ? -1 : 1;
        if (!aZero) return Double.compare(ta, tb);
        if (phase == Phase.RESET && (a == LeverBlock.WATER) != (b == LeverBlock.WATER)) return a == LeverBlock.WATER ? -1 : 1;
        return Integer.compare(a.ordinal(), b.ordinal());
    }

    public static long getOpenedWaterTick() { return openedWaterTick; }

    /** The solver's clock: SERVER ticks ({@link com.killer560.hub.util.PerTickServerClock}), which the water flows by. */
    public static long getTickCounter() { return serverTicks; }

    /** Total lever clicks counted so far this room (lets the auto confirm its click registered). */
    public static int getCountedClicks() {
        int total = carriedClicks;
        for (LeverBlock lever : solutions.keySet()) {
            total += lever.clicked;
        }
        return total;
    }

    /** Called from {@code WaterSolverMixin} on every real successful block interact. */
    public static void onLeverClick(BlockPos clicked) {
        if (patternIdentifier == -1) return;
        for (LeverBlock lever : LeverBlock.values()) {
            if (!leverRealPos(lever).equals(clicked)) continue;
            lastAnyClickTick = serverTicks;
            if (phase != Phase.SOLVING) {
                notePending(lever);
            } else if (!solutions.containsKey(lever)) {
                unplanned(lever);
                return;
            } else if (stray(lever)) {
                return;
            }
            if (!solutions.containsKey(lever)) return;
            notice = null;
            if (lever == LeverBlock.WATER && openedWaterTick == -1 && phase == Phase.SOLVING) {
                openedWaterTick = serverTicks;
                LOGGER.info("[WaterSolver] water lever opened at solver tick {} - timed clicks count from here",
                        serverTicks);
            }
            noteLate(lever);
            String off = offPlan(lever);
            lastClickTick = serverTicks;
            lever.clicked++;
            if (off != null) askReplan(off, false);
            remainingCache = null;
            List<Double> times = solutions.get(lever);
            NextClick next = nextClick();
            LOGGER.info("[WaterSolver] step advanced: {} lever clicked at {} (click {} of {}, tick {}, {} since water)"
                            + " - next {}", lever, clicked == null ? "null" : clicked.toShortString(), lever.clicked,
                    times == null ? 0 : times.size(), serverTicks,
                    openedWaterTick == -1 ? "water not opened" : (serverTicks - openedWaterTick) + " ticks",
                    next == null ? "none (all clicks done)" : next.pos().toShortString() + " at "
                            + String.format(Locale.ROOT, "%.2fs", next.time()) + (next.water() ? " (water)" : ""));
            return;
        }
    }

    /** Server ticks a click of his own counts as the lever's state before its block shows it. */
    private static final int PENDING_TICKS = 10;
    private static final boolean[] pendingExpect = new boolean[LeverBlock.values().length];
    private static final long[] pendingUntil = new long[LeverBlock.values().length];
    /** The latest a timed click went this attempt, for the failure line. */
    private static long worstLate;
    private static LeverBlock worstLever;

    /** A click while the board is put back: the lever flips, and the block says so a few ticks later. */
    private static void notePending(LeverBlock lever) {
        Level level = Minecraft.getInstance().level;
        if (level == null) return;
        pendingExpect[lever.ordinal()] = !effectivePowered(level, lever);
        pendingUntil[lever.ordinal()] = serverTicks + PENDING_TICKS;
    }

    private static boolean effectivePowered(Level level, LeverBlock lever) {
        return pendingUntil[lever.ordinal()] > serverTicks ? pendingExpect[lever.ordinal()] : leverPowered(level, lever);
    }

    private static void noteLate(LeverBlock lever) {
        List<Double> times = solutions.get(lever);
        if (openedWaterTick == -1 || phase != Phase.SOLVING || times == null || lever.clicked >= times.size()
                || times.get(lever.clicked) == 0.0) return;
        long late = serverTicks - openedWaterTick - Math.round(times.get(lever.clicked) * 20);
        if (late > worstLate) {
            worstLate = late;
            worstLever = lever;
        }
    }

    /** On a replanned board, a click more than {@link #REPLAN_OFF_TICKS} from its time: what went wrong, else null. */
    private static String offPlan(LeverBlock lever) {
        List<Double> times = solutions.get(lever);
        if (!replanned || openedWaterTick == -1 || times == null || lever.clicked >= times.size()) return null;
        long off = serverTicks - openedWaterTick - Math.round(times.get(lever.clicked) * 20);
        return Math.abs(off) <= REPLAN_OFF_TICKS ? null : "the " + lever.name().toLowerCase(Locale.ROOT) + " lever was "
                + String.format(Locale.ROOT, "%.1fs", Math.abs(off) / 20f) + (off > 0 ? " late" : " early");
    }

    /** A lever this board never clicks was clicked: one click back is planned at once. */
    private static void unplanned(LeverBlock lever) {
        askReplan("the " + lever.name().toLowerCase(Locale.ROOT) + " lever is not part of this board", false);
        solutions.put(lever, List.of(0.0));
        remainingCache = null;
        String name = lever.name().toLowerCase(Locale.ROOT);
        notice = "§cClick the " + name + " lever back";
        noticeLever = lever;
        LOGGER.info("[WaterSolver] off the plan: the {} lever is not used on this board - one click back planned", name);
        com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.bad("Off the plan"),
                com.killer560.hub.util.ModChat.text(" - the " + name + " lever is not part of this board. Click it again to put it back, then carry on."));
    }

    /** Clicks more than this early are off the plan. */
    private static final int EARLY_OK_TICKS = 10;
    /** A timed click this many server ticks overdue means the board is lost: reset at once, not after the last click. */
    private static final int LATE_LOST_TICKS = 30;
    /** One short line saying what went wrong, drawn at the lever to click next; null when the plan is on track. */
    private static String notice;
    private static LeverBlock noticeLever;

    /**
     * A click off the plan: the lever has no planned click left, or its next one is more than {@link #EARLY_OK_TICKS}
     * away. It is not counted; one click back is planned first (the lever is out of its state) and the plan goes on.
     */
    private static boolean stray(LeverBlock lever) {
        List<Double> times = solutions.get(lever);
        int i = lever.clicked;
        long due = i < times.size() ? Math.round(times.get(i) * 20) : -1;
        long now = openedWaterTick == -1 ? 0 : serverTicks - openedWaterTick;
        if (due >= 0 && (due == 0 || due - now <= EARLY_OK_TICKS || lever == LeverBlock.WATER && openedWaterTick == -1)) {
            return false;
        }
        List<Double> fixed = new ArrayList<>(times);
        fixed.add(i, 0.0);
        solutions.put(lever, fixed);
        remainingCache = null;
        String name = lever.name().toLowerCase(Locale.ROOT);
        String why = due < 0 ? "an extra click on the " + name + " lever"
                : "the " + name + " lever clicked " + String.format(Locale.ROOT, "%.1fs", (due - now) / 20f) + " early";
        notice = "§cClick the " + name + " lever back";
        noticeLever = lever;
        askReplan(why, false);
        LOGGER.info("[WaterSolver] off the plan: {} - one click back planned before its next click", why);
        com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.bad("Off the plan"),
                com.killer560.hub.util.ModChat.text(" - " + why + ". Click it again to put it back, then carry on."));
        return true;
    }

    /** A timed click overdue by {@link #LATE_LOST_TICKS}: the soonest timed one, or null. */
    private static String lateClick() {
        for (Map.Entry<LeverBlock, Double> e : remainingClicks()) {
            if (e.getValue() == 0.0) continue;
            long late = serverTicks - (openedWaterTick + Math.round(e.getValue() * 20));
            return late > LATE_LOST_TICKS ? "the " + e.getKey().name().toLowerCase(Locale.ROOT) + " lever was "
                    + String.format(Locale.ROOT, "%.1fs", late / 20f) + " late" : null;
        }
        return null;
    }

    /** Logging only, from {@code WaterSolverMixin}: a click on one of the board's levers whose result was not SUCCESS. */
    public static void onLeverClickNotCounted(BlockPos clicked, String result) {
        if (solutions.isEmpty() || clicked == null) return;
        for (LeverBlock lever : solutions.keySet()) {
            if (leverRealPos(lever).equals(clicked)) {
                LOGGER.info("[WaterSolver] click on {} lever at {} not counted: result {} (not SUCCESS)", lever,
                        clicked.toShortString(), result);
                return;
            }
        }
    }

    /** Putting the board back: the water lever first, so the supply stops while the rest are clicked. */
    private static final Comparator<Map.Entry<LeverBlock, Double>> RESET_ORDER = Comparator
            .comparing((Map.Entry<LeverBlock, Double> e) -> e.getKey() != LeverBlock.WATER).thenComparing(WaterBoards.CLICK_ORDER);

    /** Every remaining click in {@link #CLICK_ORDER}, rebuilt only when a click, scan or reset changes it. The returned list is shared: do not modify. */
    private static List<Map.Entry<LeverBlock, Double>> remainingClicks() {
        List<Map.Entry<LeverBlock, Double>> cached = remainingCache;
        if (cached != null) return cached;
        List<Map.Entry<LeverBlock, Double>> flat = new ArrayList<>();
        for (Map.Entry<LeverBlock, List<Double>> entry : solutions.entrySet()) {
            LeverBlock lever = entry.getKey();
            List<Double> times = entry.getValue();
            for (int i = lever.clicked; i < times.size(); i++) {
                flat.add(Map.entry(lever, times.get(i)));
            }
        }
        flat.sort(phase == Phase.RESET ? RESET_ORDER : WaterBoards.CLICK_ORDER);
        remainingCache = flat;
        return flat;
    }

    private static void onWorldRender(LevelRenderContext context) {
        WaterSolverConfig cfg = WaterSolverConfig.getInstance();
        if (!cfg.isEnabled() || solutions.isEmpty()) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || !"Water Board".equals(current.name)) return;

        List<Map.Entry<LeverBlock, Double>> flat = remainingClicks();

        if (cfg.isShowTracer() && !flat.isEmpty()) {
            LeverBlock first = flat.get(0).getKey();
            BlockPos firstPos = leverRealPos(first);
            // Just the lever's own hitbox; the full block only if the lever isn't loaded.
            AABB leverBox = new AABB(firstPos);
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                var shape = mc.level.getBlockState(firstPos).getShape(mc.level, firstPos);
                if (!shape.isEmpty()) {
                    leverBox = shape.bounds().move(firstPos);
                }
            }
            // Yellow until it is time to click, then green: the same §e/§a as the countdown label.
            int timeInTicks = Math.round(flat.get(0).getValue().floatValue() * 20f);
            float[] boxColor = isReadyNow(timeInTicks) ? textColor(ChatFormatting.GREEN) : textColor(ChatFormatting.YELLOW);
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WATER, isReadyNow(timeInTicks) ? 0 : 1, context, leverBox, boxColor[0], boxColor[1], boxColor[2], 3f);
            if (flat.size() > 1) {
                LeverBlock second = flat.get(1).getKey();
                BlockPos secondPos = leverRealPos(second);
                if (!secondPos.equals(firstPos)) {
                    List<Vec3> line = List.of(
                            new Vec3(firstPos.getX() + 0.5, firstPos.getY() + 0.5, firstPos.getZ() + 0.5),
                            new Vec3(secondPos.getX() + 0.5, secondPos.getY() + 0.5, secondPos.getZ() + 0.5));
                    SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WATER, 2, context, line, 1.0f, 0.8f, 0.2f, 1f, 2f);
                }
            }
        }

        if (notice != null) {
            BlockPos at = leverRealPos(noticeLever);
            renderWorldText(context, at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 0.5, notice);
        }

        for (Map.Entry<LeverBlock, List<Double>> entry : solutions.entrySet()) {
            LeverBlock lever = entry.getKey();
            List<Double> times = entry.getValue();
            BlockPos pos = leverRealPos(lever);
            for (int i = lever.clicked; i < times.size(); i++) {
                int timeInTicks = Math.round(times.get(i).floatValue() * 20f);
                String label = phase == Phase.RESET ? resetLabel(lever) : labelFor(timeInTicks);
                double yOffset = i * 0.5 + 1.5;
                renderWorldText(context, pos.getX() + 0.5, pos.getY() + yOffset, pos.getZ() + 0.5, label);
            }
        }
    }

    private static final String[] RESET_LABELS = new String[8 * 7];

    /** "1. COAL": the lever's place in the click order while the board is put back. */
    private static String resetLabel(LeverBlock lever) {
        List<Map.Entry<LeverBlock, Double>> flat = remainingClicks();
        for (int n = 0; n < flat.size() && n < 8; n++) {
            if (flat.get(n).getKey() != lever) continue;
            int slot = n * 7 + lever.ordinal();
            String label = RESET_LABELS[slot];
            if (label == null) RESET_LABELS[slot] = label = "§a§l" + (n + 1) + ". " + lever.name();
            return label;
        }
        return "§a§lCLICK ME!";
    }

    private static String labelFor(int timeInTicks) {
        if (isReadyNow(timeInTicks)) return "§a§lCLICK ME!";
        if (openedWaterTick == -1) return secondsLabel(timeInTicks);
        long remaining = openedWaterTick + timeInTicks - serverTicks;
        return secondsLabel(remaining);
    }

    // "§eN.Ns" per tick value, memoized: the value changes once a tick. Small direct-mapped table.
    private static final int LABEL_SLOTS = 32;
    private static final long[] LABEL_TICKS = new long[LABEL_SLOTS];
    private static final String[] LABEL_TEXT = new String[LABEL_SLOTS];

    private static String secondsLabel(long ticks) {
        int slot = (int) (ticks & (LABEL_SLOTS - 1));
        String known = LABEL_TEXT[slot];
        if (known != null && LABEL_TICKS[slot] == ticks) return known;
        String text = String.format(Locale.US, "§e%.1fs", ticks / 20f);
        LABEL_TEXT[slot] = text;
        LABEL_TICKS[slot] = ticks;
        return text;
    }

    /** The "time to click" check the countdown label uses, shared with the tracer box's color. */
    private static boolean isReadyNow(int timeInTicks) {
        if (openedWaterTick == -1) return timeInTicks == 0;
        long remaining = openedWaterTick + timeInTicks - serverTicks;
        return remaining <= 0;
    }

    /** The RGB a §-color code renders text in, as 0..1 floats, so a world-space highlight matches a label color. */
    private static float[] textColor(ChatFormatting formatting) {
        Integer packed = ChatColors.color(formatting);
        int rgb = packed != null ? packed : 0xFFFFFF;
        return new float[] {
                ((rgb >> 16) & 0xFF) / 255f,
                ((rgb >> 8) & 0xFF) / 255f,
                (rgb & 0xFF) / 255f
        };
    }

    private static void renderWorldText(LevelRenderContext context, double worldX, double worldY, double worldZ,
                                         String text) {
        Minecraft client = Minecraft.getInstance();
        Font font = client.font;
        Vec3 cam = McRender.cameraPos(context);
        float scale = 0.02f;

        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.translate(worldX - cam.x, worldY - cam.y, worldZ - cam.z);
        com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
        // Vanilla's NameTagFeatureRenderer scale (+s, -s, +s): the older (-s, -s, s) mirrors X and every countdown was back-face culled.
        poseStack.scale(scale, -scale, scale);

        float width = McRender.textWidth(font, text);
        int background = (int) (0.4f * 255f) << 24;
        McRender.drawText(context, font, text, -width / 2f, -font.lineHeight / 2f, 0xFFFFFFFF, false, poseStack, Font.DisplayMode.SEE_THROUGH, background, 0xF000F0);

        poseStack.popPose();
    }

    private static void reset() {
        solutions.clear();
        for (LeverBlock lever : LeverBlock.values()) {
            lever.clicked = 0;
        }
        remainingCache = null;
        notice = null;
        patternIdentifier = -1;
        openedWaterTick = -1;
        tickCounter = 0;
        worstLate = 0;
        java.util.Arrays.fill(pendingUntil, 0L);
        status = null;
        phase = Phase.SOLVING;
        boardTimes = null;
        live = null;
        carriedClicks = 0;
        replanWhy = null;
        replanned = false;
    }

    // Recovery: a board whose clicks all went out but whose water did not finish is put back (levers clicked back, water drains), then its solution runs again.

    private static final com.killer560.hub.util.PerTickServerClock.Step SERVER_STEP =
            new com.killer560.hub.util.PerTickServerClock.Step();
    /** Server ticks seen (all the time, also outside a dungeon): the clock every lever time is measured on. */
    private static long serverTicks = 0;

    private enum Phase { SOLVING, RESET, DRAIN }

    private static Phase phase = Phase.SOLVING;
    private static Map<String, List<Double>> boardTimes;
    private static final EnumMap<LeverBlock, Boolean> startPowered = new EnumMap<>(LeverBlock.class);
    private static long lastClickTick = -1;
    private static long phaseTick;
    private static int waterBaseline;
    private static int lastWater;
    private static long waterSameSince;
    private static int recoveries;

    /** The last board solved, this world: a visit back to it while unfinished loads it again instead of reading the wool. */
    private record Board(Level level, String key, int identifier, Map<String, List<Double>> times,
                         EnumMap<LeverBlock, Boolean> powered, int baseline) {
    }

    private static volatile Board lastBoard;

    /** The bundled set in use: the Optimized Solutions setting, flipped once a board has failed with its own set's times. */
    public static boolean optimized() {
        return WaterSolverConfig.getInstance().isOptimizedPath() ^ altSet;
    }

    /** A board that failed runs the other bundled set next, once (live 12-05: board 2 / 234 failed three runs on the same clicks). */
    private static void trySecondSet() {
        Map<String, List<Double>> other = altSet || boardSlots == null ? null : WaterBoards.bundledSolution(!optimized(), patternIdentifier, boardSlots);
        if (other == null || other.equals(boardTimes)) return;
        altSet = true;
        boardTimes = other;
        Board b = lastBoard;
        if (b != null) lastBoard = new Board(b.level(), b.key(), b.identifier(), other, b.powered(), b.baseline());
        LOGGER.info("[WaterSolver] recovery {}: board {} / {} failed with its times - trying the {} set: {}", recoveries,
                patternIdentifier, boardSlots, optimized() ? "optimized" : "standard", other);
    }

    /** The sim built a fresh board in the same world: the board left before it is not this one. */
    public static void forgetBoard() {
        lastBoard = null;
        altSet = false;
        rebuiltHold = REBUILT_HOLD_TICKS;
    }

    /** Client ticks the scan waits after the sim builds a board in this world: its blocks reach the client a few ticks later. */
    private static final int REBUILT_HOLD_TICKS = 20;
    private static volatile int rebuiltHold;

    /** Server ticks after the last click before a board whose wool is still out counts as failed (water reaches the walkway 25-55 ticks after the last lever). */
    static final int FAIL_AFTER_TICKS = 120;
    private static final int DRAIN_MAX_TICKS = 400;

    /** Bumped each time a failed board is detected and its reset begins: Auto Water Board counts its tries by it. */
    public static int recoverySerial() { return recoveries; }

    /** Whether the solver is putting a failed board back (its highlights are the reset clicks, or the water drains). */
    public static boolean recovering() { return phase != Phase.SOLVING && patternIdentifier != -1; }

    private static void recoveryTick(Minecraft client) {
        if (lastBoard != null && lastBoard.level() != client.level) lastBoard = null; // no old world held
        if (patternIdentifier == -1 || boardTimes == null || client.level == null) return;
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        RoomEntry room = DungeonModel.currentRoomEntry();
        if (cr == null || room == null || !"Water Board".equals(room.name)) return;
        if (phase == Phase.SOLVING && replanTick(client.level)) return;
        switch (phase) {
            case SOLVING -> {
                String late = openedWaterTick == -1 ? null : lateClick();
                if (late != null) {
                    if (askReplan(late, true)) return;
                    recoveries++;
                    startReset(client.level, late + ", so the water cannot finish");
                    return;
                }
                if (openedWaterTick == -1 || lastClickTick < 0 || serverTicks - lastClickTick < FAIL_AFTER_TICKS
                        || !remainingClicks().isEmpty()) return;
                if (woolClear(client.level, cr) || replanned && waterReachedAll()) {
                    lastBoard = null; // solved: nothing to come back to
                    return;
                }
                String why = "the water did not finish " + (serverTicks - lastClickTick) + " ticks after the last click"
                        + lateNote();
                if (askReplan(why, true)) return;
                recoveries++;
                trySecondSet();
                startReset(client.level, why);
            }
            case RESET -> {
                if (syncLevers(client.level)) {
                    LOGGER.info("[WaterSolver] recovery: a lever was moved - still to click back {}", solutions.keySet());
                    if (!solutions.isEmpty()) {
                        com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.text("A lever is out of place - click "
                                + clickNames() + " back."));
                    }
                }
                if (!remainingClicks().isEmpty()) return;
                phase = Phase.DRAIN;
                phaseTick = serverTicks;
                lastWater = -1;
                solutions.clear();
                remainingCache = null;
                LOGGER.info("[WaterSolver] recovery: levers back, waiting for the water to drain");
                com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.text("Levers are back - wait for the water to drain, then it solves again."));
            }
            case DRAIN -> {
                if (syncLevers(client.level) && !solutions.isEmpty()) {
                    phase = Phase.RESET;
                    LOGGER.info("[WaterSolver] recovery: a lever was moved during the drain - still to click back {}", solutions.keySet());
                    com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.text("A lever is out of place - click "
                            + clickNames() + " back."));
                    return;
                }
                long waited = serverTicks - phaseTick;
                if (waited % 5 != 0) return;
                int water = waterCount(client.level, cr);
                if (water != lastWater) {
                    lastWater = water;
                    waterSameSince = serverTicks;
                }
                if (waited < 20 || water > waterBaseline && serverTicks - waterSameSince < 40 && waited < DRAIN_MAX_TICKS) {
                    return;
                }
                if (startReset(client.level, "a lever was not back after the reset")) return;
                loadTimes(boardTimes);
                phase = Phase.SOLVING;
                openedWaterTick = -1;
                lastClickTick = -1;
                LOGGER.info("[WaterSolver] recovery: water drained ({} blocks after {} ticks) - solving board {} again",
                        water, waited, patternIdentifier);
                com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.text("Board reset - "),
                        com.killer560.hub.util.ModChat.good("solving it again"), com.killer560.hub.util.ModChat.text(altSet
                        ? " with the " + (optimized() ? "optimized" : "standard") + " times this time." : "."));
            }
        }
    }

    /** Loads a zero-time click for every lever off its start. From the drain, false (nothing loaded) when all are back. */
    private static boolean startReset(Level level, String why) {
        solutions.clear();
        for (LeverBlock lever : LeverBlock.values()) {
            lever.clicked = 0;
            Boolean start = startPowered.get(lever);
            if (start != null && start != leverPowered(level, lever)) solutions.put(lever, List.of(0.0));
        }
        remainingCache = null;
        notice = null;
        openedWaterTick = -1;
        carriedClicks = 0;
        replanWhy = null;
        replanned = false;
        if (solutions.isEmpty() && phase == Phase.DRAIN) return false;
        boolean fromSolving = phase == Phase.SOLVING;
        phase = solutions.isEmpty() ? Phase.DRAIN : Phase.RESET;
        worstLate = 0;
        LOGGER.info("[WaterSolver] recovery {}: {} - clicking back {}", recoveries, why, solutions.keySet());
        if (fromSolving) {
            String how = solutions.isEmpty() ? "Every lever is already back - wait for the water to drain."
                    : "Click " + clickNames() + " back (numbered at each lever).";
            com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.bad("Board failed"),
                    com.killer560.hub.util.ModChat.text(" - " + why + ". " + how));
        }
        phaseTick = serverTicks;
        lastWater = -1;
        return true;
    }

    /** "WATER, COAL, GOLD": the levers still to click, in click order. */
    private static String clickNames() { return clickNames(false); }

    private static String clickNames(boolean numbered) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<LeverBlock, Double> e : remainingClicks()) {
            if (b.length() > 0) b.append(", ");
            if (numbered) b.append(countChar(b, ',') + 1).append(' ');
            b.append(e.getKey().name());
        }
        return b.toString();
    }

    private static int countChar(CharSequence text, char c) {
        int n = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == c) n++;
        return n;
    }

    private static String lateNote() {
        return worstLate >= 3 && worstLever != null ? "; your clicks ran late (worst: the " + worstLever.name().toLowerCase(Locale.ROOT)
                + " lever, " + String.format(Locale.ROOT, "%.1fs", worstLate / 20f) + ")" : "";
    }

    /**
     * Putting the board back: the levers off their start, from the real blocks (a click of his own counts at once, see
     * {@link #notePending}). Rebuilds the plan when that differs from the one shown; true then.
     */
    private static boolean syncLevers(Level level) {
        int needed = 0;
        for (LeverBlock lever : LeverBlock.values()) {
            Boolean start = startPowered.get(lever);
            if (start != null && start != effectivePowered(level, lever)) needed |= 1 << lever.ordinal();
        }
        int shown = 0;
        for (Map.Entry<LeverBlock, Double> e : remainingClicks()) shown |= 1 << e.getKey().ordinal();
        if (needed == shown) return false;
        solutions.clear();
        for (LeverBlock lever : LeverBlock.values()) {
            lever.clicked = 0;
            if ((needed & 1 << lever.ordinal()) != 0) solutions.put(lever, List.of(0.0));
        }
        remainingCache = null;
        return true;
    }

    // Live replan: off the plan, the fastest clicks on from where the water stands now, when they beat a reset.

    private static WaterBoardLive live;
    private static long lastAnyClickTick = Long.MIN_VALUE / 2;
    /** No board read is taken to plan from (or checked against the model) this soon after a click: the gate is still moving. */
    private static final int CLICK_SETTLE_TICKS = 4;
    /** A click on a replanned board this far from its time is planned around. */
    private static final int REPLAN_OFF_TICKS = 6;
    /** Ticks from the board read to the first click of a new plan: the search, and him getting there. */
    private static final int REPLAN_LEAD_TICKS = 30;
    private static final int REPLAN_BUDGET_MS = 600;
    /** Model cells off in a 20-tick check that mean the water went another way than planned. */
    private static final int REPLAN_MISMATCH = 4;
    /** New plans an attempt gets before a failure is put back by a reset instead. */
    private static final int MAX_REPLANS = 3;
    private static String replanWhy;
    private static boolean replanFallbackReset;
    private static boolean replanSecondSet;
    private static boolean replanStarted;
    private static long replanAsked;
    private static int replanJob;
    private static int replansThisTry;
    private static int seenChecks;
    /** The clicks shown come from a replan (their times are from {@link #openedWaterTick}, the board read they came from). */
    private static boolean replanned;
    private static int carriedClicks;
    private static int planSerial;
    private static String lastPlan;
    private static volatile Replan replanResult;
    private static int[][] gaps;

    private record Replan(int job, long base, WaterReplanner.Plan plan, long resetTicks) {
    }

    private static boolean noReplan;

    /** Testkit: off-plan boards go straight to the reset, as before the replan (the reset cases). */
    public static void noReplanForTest(boolean on) {
        noReplan = on;
    }

    /** Bumped each time a new plan replaces the clicks: Auto Water Board leaves the chest for it. */
    public static int planSerial() { return planSerial; }

    /** The last new plan in short ("3 clicks, done in 185 ticks, reset 420"), or null, for the tests. */
    public static String lastPlanForTest() { return lastPlan; }

    /** The model checked against the real water this board: checks, checks with any cell off, most cells off. */
    public static int[] modelCheckForTest() {
        WaterBoardLive b = live;
        return b == null ? null : new int[]{b.checks, b.mismatchedChecks, b.worstMismatch};
    }

    /** Asks for a new plan; false when none can be made (no live board, water not open, or this try has had its replans). */
    private static boolean askReplan(String why, boolean fallbackReset) {
        if (noReplan || live == null || openedWaterTick == -1 || phase != Phase.SOLVING || boardSlots == null) return false;
        if (replanWhy != null) {
            replanFallbackReset |= fallbackReset;
            replanStarted = false;
            return true;
        }
        if (replansThisTry >= MAX_REPLANS) return false;
        replanWhy = why;
        replanFallbackReset = fallbackReset;
        replanSecondSet = fallbackReset && why.startsWith("the water did not finish");
        replanStarted = false;
        replanAsked = serverTicks;
        return true;
    }

    /** Starts, waits for or applies the asked-for plan; true while it holds the failure checks back. */
    private static boolean replanTick(Level level) {
        WaterBoardLive board = live;
        if (replanWhy == null && board != null && replanned && board.checks != seenChecks) {
            seenChecks = board.checks;
            if (board.lastMismatch >= REPLAN_MISMATCH && !remainingClicks().isEmpty()) {
                askReplan("the water went another way than planned (" + board.lastMismatch + " blocks)", false);
            }
        }
        if (replanWhy == null) return false;
        if (!replanStarted) {
            if (serverTicks - lastAnyClickTick < CLICK_SETTLE_TICKS || board == null || board.readTick() < 0) return true;
            replanStarted = startReplan(level, board);
            if (!replanStarted) replanFailed(level, "nothing left a lever can fix");
            return true;
        }
        Replan r = replanResult;
        if (r == null || r.job() != replanJob) {
            if (serverTicks - replanAsked > 100) replanFailed(level, "the search ran out of time");
            return replanFallbackReset;
        }
        replanResult = null;
        if (lastAnyClickTick >= r.base()) {
            replanStarted = false; // a click came after the read it planned from
            return true;
        }
        WaterReplanner.Plan plan = r.plan();
        boolean inTime = plan.clicks().isEmpty() || r.base() + plan.clicks().get(0).tick() >= serverTicks;
        if (plan.ok() && inTime && plan.done() < r.resetTicks()) {
            installPlan(r);
        } else {
            replanFailed(level, !plan.ok() ? "no clicks finish it from here" : !inTime ? "the search took too long"
                    : "a reset is faster (" + ticksText(plan.done()) + " against " + ticksText(r.resetTicks()) + ")");
        }
        return true;
    }

    private static int boardMask() {
        int mask = 0;
        for (int i = 0; i < boardSlots.length(); i++) mask |= 1 << (boardSlots.charAt(i) - '0');
        return mask;
    }

    /** Water has reached every color of this board and no other: a new plan's own goal, met. */
    private static boolean waterReachedAll() {
        WaterBoardLive board = live;
        return board != null && boardSlots != null && board.reached == boardMask();
    }

    private static String ticksText(long ticks) {
        return String.format(Locale.ROOT, "%.1fs", ticks / 20f);
    }

    private static boolean startReplan(Level level, WaterBoardLive board) {
        int boardMask = boardMask();
        int reached = board.reached;
        int targets = boardMask & ~reached;
        int forbidden = 0x1F & ~boardMask & ~reached;
        if (targets == 0 || boardTimes == null) return false;
        WaterFlowModel model = board.model();
        long base = board.readTick();
        int restore = 0;
        for (LeverBlock lever : LeverBlock.values()) {
            Boolean start = startPowered.get(lever);
            if (start != null && start != effectivePowered(level, lever)) restore |= 1 << lever.ordinal();
        }
        double lastTime = 0;
        for (List<Double> times : boardTimes.values()) for (double t : times) lastTime = Math.max(lastTime, t);
        long bundled = Math.round(lastTime * 20) + SIM_FINISH_TICKS;
        int[][] gap = leverGaps();
        int restoreMask = restore;
        List<List<WaterReplanner.Click>> seeds = bundledSeeds(base, gap);
        int job = ++replanJob;
        replanResult = null;
        replansThisTry++;
        String why = replanWhy;
        LOGGER.info("[WaterSolver] replan {}: {} - planning from tick {}: targets {} forbidden {} reached {}, {} levers off start, board:{}{}",
                job, why, base, targets, forbidden, reached, Integer.bitCount(restore), System.lineSeparator(), board.dump(base));
        WaterBoardLive.submit(() -> {
            WaterReplanner.Plan plan;
            long resetTicks;
            try {
                long deadline = System.nanoTime() + REPLAN_BUDGET_MS * 1_000_000L;
                plan = new WaterReplanner(board.outlets, targets, forbidden, WaterBoardLive.GATE_DELAY, gap, deadline)
                        .plan(model, REPLAN_LEAD_TICKS, reached, seeds);
                resetTicks = REPLAN_LEAD_TICKS + WaterReplanner.drainTicks(model, restoreMask, REPLAN_LEAD_TICKS, gap,
                        WaterBoardLive.GATE_DELAY) + bundled;
            } catch (RuntimeException e) {
                LOGGER.warn("[WaterSolver] replan {} failed", job, e);
                plan = new WaterReplanner.Plan(List.of(), -1);
                resetTicks = 0;
            }
            LOGGER.info("[WaterSolver] replan {}: search {} clicks, done in {} ticks, reset {} ticks", job, plan.clicks().size(),
                    plan.done(), resetTicks);
            replanResult = new Replan(job, base, plan, resetTicks);
        });
        return true;
    }

    /** Ticks from the last bundled click to the water reaching the walkway, for the reset estimate. */
    private static final int SIM_FINISH_TICKS = 40;

    /** The clicks still to go on the current plan, each moved later by 0 to 10 s: the plan as it was, carried on late. */
    private static List<List<WaterReplanner.Click>> bundledSeeds(long base, int[][] gap) {
        List<Map.Entry<LeverBlock, Double>> rest = new ArrayList<>(remainingClicks());
        rest.sort((x, y) -> compareClick(x.getKey(), x.getValue(), y.getKey(), y.getValue()));
        List<List<WaterReplanner.Click>> seeds = new ArrayList<>();
        if (rest.isEmpty()) return seeds;
        for (int shift = 0; shift <= 200; shift += 5) {
            List<WaterReplanner.Click> seed = new ArrayList<>();
            long prevTick = Long.MIN_VALUE;
            int prevLever = -1;
            for (Map.Entry<LeverBlock, Double> e : rest) {
                int lever = e.getKey().ordinal();
                long t = e.getValue() == 0.0 ? REPLAN_LEAD_TICKS
                        : Math.max(REPLAN_LEAD_TICKS, openedWaterTick + Math.round(e.getValue() * 20) - base + shift);
                if (prevLever >= 0) t = Math.max(t, prevTick + gap[prevLever][lever]);
                seed.add(new WaterReplanner.Click(lever, t));
                prevTick = t;
                prevLever = lever;
            }
            seeds.add(seed);
        }
        return seeds;
    }

    /** Least ticks between clicks of two levers: half a second, plus the walk past reach between them. */
    private static int[][] leverGaps() {
        if (gaps == null) {
            LeverBlock[] levers = LeverBlock.values();
            int[][] g = new int[levers.length][levers.length];
            for (LeverBlock a : levers) {
                for (LeverBlock b : levers) {
                    double dist = Math.hypot(a.x - b.x, a.z - b.z);
                    g[a.ordinal()][b.ordinal()] = 10 + 3 * (int) Math.ceil(Math.max(0, dist - 4));
                }
            }
            gaps = g;
        }
        return gaps;
    }

    private static void installPlan(Replan r) {
        int counted = getCountedClicks();
        solutions.clear();
        for (LeverBlock lever : LeverBlock.values()) lever.clicked = 0;
        carriedClicks = counted;
        openedWaterTick = r.base();
        for (WaterReplanner.Click c : r.plan().clicks()) {
            solutions.computeIfAbsent(LeverBlock.values()[c.lever()], k -> new ArrayList<>()).add(c.tick() / 20.0);
        }
        remainingCache = null;
        notice = null;
        worstLate = 0;
        lastClickTick = serverTicks;
        replanned = true;
        planSerial++;
        String why = replanWhy;
        replanWhy = null;
        long left = r.base() + r.plan().done() - serverTicks;
        lastPlan = r.plan().clicks().size() + " clicks, done in " + r.plan().done() + " ticks, reset " + r.resetTicks();
        LOGGER.info("[WaterSolver] replan {}: {} - new plan {} (done at +{} ticks, a reset would take {})", replanJob,
                why, r.plan().clicks(), r.plan().done(), r.resetTicks());
        String how = r.plan().clicks().isEmpty() ? "no clicks needed - just wait for the water"
                : "click " + clickNames() + " at the times shown";
        com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.bad("Off the plan"),
                com.killer560.hub.util.ModChat.text(" - " + why + ". New plan from where the water is: " + how
                        + ", done in " + ticksText(left) + " (a reset takes " + ticksText(r.resetTicks()) + ")."));
    }

    /** No better plan: a failed board is reset as before, a stray click keeps its click-back. */
    private static void replanFailed(Level level, String reason) {
        String why = replanWhy;
        boolean reset = replanFallbackReset;
        boolean second = replanSecondSet;
        replanWhy = null;
        LOGGER.info("[WaterSolver] replan {}: {} - {}{}", replanJob, why, reason, reset ? ", resetting the board" : "");
        if (!reset) return;
        recoveries++;
        if (second) trySecondSet();
        startReset(level, why);
    }

    // What the player is told to do right now, one line above the hotbar (and for the tests).
    private static String status;
    private static String shownStatus;
    private static long shownStatusTick;

    /** The current instruction in plain words, or null when there is none. */
    public static String statusForTest() { return status; }

    public static String resetLabelForTest(LeverBlock lever) { return resetLabel(lever); }

    public static boolean resetting() { return phase == Phase.RESET; }

    /** The seven lever blocks in {@link LeverBlock} order, for the tests. */
    public static List<BlockPos> leverPositionsForTest() {
        List<BlockPos> out = new ArrayList<>();
        for (LeverBlock lever : LeverBlock.values()) out.add(leverRealPos(lever));
        return out;
    }

    private static void statusTick() {
        status = null;
        if (patternIdentifier == -1 || boardTimes == null) return;
        RoomEntry room = DungeonModel.currentRoomEntry();
        if (room == null || !"Water Board".equals(room.name)) return;
        status = buildStatus();
        if (status != null && (!status.equals(shownStatus) || serverTicks - shownStatusTick >= 20)) {
            shownStatus = status;
            shownStatusTick = serverTicks;
            ModOverlayMessage.show("§e[Water] §f" + status, 1500);
        }
    }

    private static String buildStatus() {
        switch (phase) {
            case DRAIN -> {
                int left = lastWater < 0 ? 0 : Math.max(0, lastWater - waterBaseline);
                return "Levers are back - wait for the water to drain" + (left > 0 ? " (" + left + " blocks)" : "");
            }
            case RESET -> {
                List<Map.Entry<LeverBlock, Double>> flat = remainingClicks();
                return flat.isEmpty() ? null : "Reset: click " + clickNames(true);
            }
            default -> {
                if (replanWhy != null && replanFallbackReset) return "Working out a new plan from where the water is";
                if (notice != null && noticeLever != null) return "Click the " + noticeLever.name().toLowerCase(Locale.ROOT) + " lever back";
                List<Map.Entry<LeverBlock, Double>> flat = remainingClicks();
                if (flat.isEmpty()) return openedWaterTick == -1 ? null : "All clicks done - wait for the water";
                Map.Entry<LeverBlock, Double> first = flat.get(0);
                String name = first.getKey().name().toLowerCase(Locale.ROOT);
                int ticks = Math.round(first.getValue().floatValue() * 20f);
                if (isReadyNow(ticks)) return "Click the " + name + " lever now";
                long left = openedWaterTick + ticks - serverTicks;
                return "Next: the " + name + " lever in " + (left + 19) / 20 + "s";
            }
        }
    }

    private static boolean leverPowered(Level level, LeverBlock lever) {
        net.minecraft.world.level.block.state.BlockState state = level.getBlockState(leverRealPos(lever));
        return state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED)
                && state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED);
    }

    private static boolean woolClear(Level level, int[] cr) {
        for (WoolColor color : WoolColor.values()) {
            if (!level.getBlockState(realPos(15, 56, color.z, cr)).isAir()) return false;
        }
        return true;
    }

    /** Water blocks in the board's plane (relative z 26, x 4..28, y 58..82): 625 reads, every 5 ticks while draining. */
    private static int waterCount(Level level, int[] cr) {
        int n = 0;
        for (int x = 4; x <= 28; x++) {
            for (int y = 58; y <= 82; y++) {
                if (level.getFluidState(realPos(x, y, 26, cr)).is(net.minecraft.tags.FluidTags.WATER)) n++;
            }
        }
        return n;
    }
}
