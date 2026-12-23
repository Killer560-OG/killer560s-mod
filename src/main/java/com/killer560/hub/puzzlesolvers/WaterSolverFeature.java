package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.autopuzzles.PuzzleHooks;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.FutureTask;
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
    /** The board's wool key (the colors pushed out when it was read). */
    private static String boardSlots;
    private static String scannedSlots;
    private static int stableScans;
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
        if (board != null && step > 0 && client.level != null && patternIdentifier != -1 && inBoardRoom()) {
            board.observe(client.level, serverTicks, serverTicks - lastAnyClickTick < CLICK_SETTLE_TICKS);
            if (gateAwaited && board.gateMovedAt == serverTicks) {
                gateAwaited = false;
                int lag = (int) Math.min(MAX_GATE_LAG, serverTicks - lastAnyClickTick);
                gateLag = Math.min(lag, lastGateLag);
                lastGateLag = lag;
            }
        }
        planTick(client);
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
        String slots = extendedSlots.toString();
        stableScans = slots.equals(scannedSlots) ? stableScans + 1 : 0;
        scannedSlots = slots;
        if (slots.isEmpty() || stableScans < 1) {
            LOG.scan("slots " + slots, "scan waiting: wool columns pushed out \"" + slots
                    + "\" (of purple/orange/blue/green/red) - " + (slots.isEmpty() ? "every door is open" : "read again next tick"));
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
            LOG.scan("noid " + slots, "scan waiting: wool slots " + slots + " found but none of the "
                    + WaterBoards.IDENTIFIER_MARKERS.size() + " layout marker blocks is present (first marker at "
                    + realPos(WaterBoards.IDENTIFIER_MARKERS.get(0).x(), WaterBoards.IDENTIFIER_MARKERS.get(0).y(), WaterBoards.IDENTIFIER_MARKERS.get(0).z(),
                    clayAndRotation).toShortString() + ") - retrying every tick");
            return;
        }

        WaterBoardLive board = WaterBoardLive.read(level, clayAndRotation);
        int tolerance = tolerance();
        Map<String, List<Double>> leverTimes = null;
        int margin = DEFAULT_MARGIN;
        planShut = -1;
        if (board == null) {
            leverTimes = WaterBoards.solution(optimized(), tolerance, identifier, slots);
            if (leverTimes == null) {
                LOG.scan("nosol " + identifier + " " + slots, "solution failed: board " + identifier + " slots "
                        + slots + " optimizedPath=" + optimized()
                        + " is not in the bundled solutions - nothing will be highlighted");
                return;
            }
        } else {
            board.observe(level, serverTicks, false);
            // Bundled clicks are shown only when this board, as it stands, finishes with them and leaves each click room.
            if ((board.gateMask() & 1 << LeverBlock.WATER.ordinal()) == 0) {
                WaterFlowModel model = board.model();
                int shut = planShut = shutDoors(level, clayAndRotation);
                boolean widest = tolerance == WaterReplanner.WIDEST;
                int[][] gap = leverGaps(tolerance);
                WaterReplanner planner = new WaterReplanner(board.outlets, WaterBoardLive.GATE_DELAY, gap, Long.MAX_VALUE, () -> false, false, tolerance);
                for (int k = 0; k < (widest ? 2 : 1) && leverTimes == null; k++) {
                    Map<String, List<Double>> times = widest ? WaterBoards.bundledSolution(optimized() == (k == 0), identifier, slots)
                            : WaterBoards.fastSolution(tolerance, identifier, slots);
                    int m = times == null ? -1 : planner.margin(model, shut, stillSeed(WaterBoards.byLever(times), gap));
                    if (m >= (widest ? KEEP_MARGIN : tolerance)) {
                        leverTimes = times;
                        margin = m;
                    }
                }
            }
        }

        boardSlots = slots;
        loadTimes(leverTimes == null ? Map.of() : leverTimes);
        planMargin = margin;
        live = board;
        patternIdentifier = identifier;
        LOGGER.info("[WaterSolver] board {} wool slots {} optimizedPath={} tolerance={} -> {}", identifier, slots, optimized(), tolerance,
                solutions.isEmpty() ? "solving it as it stands" : "bundled lever times " + solutions + ", each may be " + margin + " ticks off");
        if (solutions.isEmpty()) askReplan(FIRST);
    }

    private static void loadTimes(Map<String, List<Double>> leverTimes) {
        solutions.clear();
        for (LeverBlock lever : LeverBlock.values()) {
            lever.clicked = 0;
        }
        carriedClicks = 0;
        anchor = LeverBlock.WATER;
        planMargin = DEFAULT_MARGIN;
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
        if (patternIdentifier == -1 || solutions.isEmpty() || hidden()) return null;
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
        if (patternIdentifier == -1 || solutions.isEmpty() || hidden() || DungeonModel.currentRoomClayAndRotation() == null) return out;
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
            gateAwaited = !gateAwaited;
            String name = lever.name().toLowerCase(Locale.ROOT);
            List<Double> times = solutions.get(lever);
            boolean planned = times != null && lever.clicked < times.size();
            boolean dry = openedWaterTick == -1;
            boolean ready = planned && times.get(lever.clicked) == 0.0;
            if (dry && !ready && lever != LeverBlock.WATER && (live == null || (live.gateMask() & 1 << LeverBlock.WATER.ordinal()) == 0)) {
                // With the water shut a lever is only in or out of place: one click back is shown.
                List<Double> fixed = times == null ? new ArrayList<>() : new ArrayList<>(times);
                fixed.add(lever.clicked, 0.0);
                solutions.put(lever, fixed);
                remainingCache = null;
                LOGGER.info("[WaterSolver] off the plan: the {} lever is not to be clicked yet - one click back shown", name);
                return;
            }
            String off = null;
            if (!dry) {
                long late = planned ? serverTicks - openedWaterTick - Math.round(times.get(lever.clicked) * 20) : 0;
                off = planning() ? "a lever was clicked while the clicks were worked out"
                        : times == null ? "the " + name + " lever is not one of the clicks"
                        : !planned ? "an extra click on the " + name + " lever"
                        : Math.abs(late) <= planMargin ? null : "the " + name + " lever was "
                        + String.format(Locale.ROOT, "%.1fs", Math.abs(late) / 20f) + (late > 0 ? " late" : " early");
            } else if (!ready) {
                off = "the " + name + " lever is not the next click";
            } else if (lever == anchor) {
                if (held()) off = "the " + name + " lever was clicked before every lever was set";
                openedWaterTick = serverTicks;
                LOGGER.info("[WaterSolver] water lever opened at solver tick {} - timed clicks count from here", serverTicks);
            }
            if (planned) lever.clicked++;
            else carriedClicks++;
            remainingCache = null;
            if (off != null) askReplan(off);
            else lateReplans = 0;
            NextClick next = nextClick();
            LOGGER.info("[WaterSolver] step advanced: {} lever clicked at {} (click {} of {}, tick {}, {} since water){}"
                            + " - next {}", lever, clicked == null ? "null" : clicked.toShortString(), lever.clicked,
                    times == null ? 0 : times.size(), serverTicks,
                    openedWaterTick == -1 ? "water not opened" : (serverTicks - openedWaterTick) + " ticks",
                    off == null ? "" : " off the plan: " + off,
                    next == null ? "none (all clicks done)" : next.pos().toShortString() + " at "
                            + String.format(Locale.ROOT, "%.2fs", next.time()) + (next.water() ? " (water)" : ""));
            return;
        }
    }

    /** The next timed click, once it is later than the plan can take: what went wrong, else null. */
    private static String lateClick() {
        if (openedWaterTick == -1) return null;
        for (Map.Entry<LeverBlock, Double> e : remainingClicks()) {
            long late = serverTicks - (openedWaterTick + Math.round(e.getValue() * 20));
            return late > planMargin + OVERDUE_GRACE ? "the " + e.getKey().name().toLowerCase(Locale.ROOT) + OVERDUE : null;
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
        flat.sort(WaterBoards.CLICK_ORDER);
        remainingCache = flat;
        return flat;
    }

    private static void onWorldRender(LevelRenderContext context) {
        WaterSolverConfig cfg = WaterSolverConfig.getInstance();
        // The clicks shown stay up while new ones are worked out: they are the best known until then.
        if (!cfg.isEnabled() || solutions.isEmpty()) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || !"Water Board".equals(current.name)) return;

        List<Map.Entry<LeverBlock, Double>> flat = remainingClicks();
        tracersDrawn = 0;

        if (cfg.isCrosshairTracer() && !flat.isEmpty()) {
            BlockPos next = leverRealPos(flat.get(0).getKey());
            SolverEspRender.renderLineStrip(SolverEspConfig.Solver.WATER, 2, context,
                    List.of(com.killer560.hub.util.WorldRenderUtils.tracerOrigin(context), Vec3.atCenterOf(next)),
                    1.0f, 0.8f, 0.2f, 1f, 2f);
            tracersDrawn++;
        }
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
            boolean ready = isReadyNow(timeInTicks) && !hidden();
            float[] boxColor = textColor(ready ? ChatFormatting.GREEN : ChatFormatting.YELLOW);
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WATER, ready ? 0 : 1, context, leverBox, boxColor[0], boxColor[1], boxColor[2], 3f);
            if (flat.size() > 1) {
                LeverBlock second = flat.get(1).getKey();
                BlockPos secondPos = leverRealPos(second);
                if (!secondPos.equals(firstPos) && !cfg.isCrosshairTracer()) {
                    List<Vec3> line = List.of(
                            new Vec3(firstPos.getX() + 0.5, firstPos.getY() + 0.5, firstPos.getZ() + 0.5),
                            new Vec3(secondPos.getX() + 0.5, secondPos.getY() + 0.5, secondPos.getZ() + 0.5));
                    SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WATER, 2, context, line, 1.0f, 0.8f, 0.2f, 1f, 2f);
                    tracersDrawn++;
                }
            }
        }

        for (Map.Entry<LeverBlock, List<Double>> entry : solutions.entrySet()) {
            LeverBlock lever = entry.getKey();
            List<Double> times = entry.getValue();
            BlockPos pos = leverRealPos(lever);
            for (int i = lever.clicked; i < times.size(); i++) {
                int timeInTicks = Math.round(times.get(i).floatValue() * 20f);
                String label = labelFor(lever, timeInTicks);
                if (label == null) continue;
                double yOffset = i * 0.5 + 1.5;
                renderWorldText(context, pos.getX() + 0.5, pos.getY() + yOffset, pos.getZ() + 0.5, label);
            }
        }
    }

    private static final String READY = "§a§lCLICK ME!";

    /** What stands over {@code lever} for a click at {@code timeInTicks}: ready, a countdown, or null while it must wait. */
    private static String labelFor(LeverBlock lever, int timeInTicks) {
        if (lever == anchor && held()) return null;
        if (isReadyNow(timeInTicks)) return hidden() ? null : READY;
        return secondsLabel(openedWaterTick == -1 ? timeInTicks : openedWaterTick + timeInTicks - serverTicks);
    }

    /** The timed clicks have not started and another lever still has a click due no later than the anchor's: never show it as ready. */
    private static boolean held() {
        List<Double> first = solutions.get(anchor);
        if (openedWaterTick != -1 || first == null || anchor.clicked >= first.size()) {
            return false;
        }
        double at = first.get(anchor.clicked);
        for (Map.Entry<LeverBlock, List<Double>> e : solutions.entrySet()) {
            LeverBlock lever = e.getKey();
            if (lever != anchor && lever.clicked < e.getValue().size() && e.getValue().get(lever.clicked) <= at) {
                return true;
            }
        }
        return false;
    }

    /** Tracer lines drawn in the last frame. */
    private static int tracersDrawn;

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
        patternIdentifier = -1;
        openedWaterTick = -1;
        tickCounter = 0;
        live = null;
        carriedClicks = 0;
        replanWhy = null;
        fresh = false;
        anchor = LeverBlock.WATER;
        planMargin = DEFAULT_MARGIN;
        lateReplans = 0;
        slowSearches = 0;
        lostLooks = 0;
        lostShut = -1;
        emptyPlans = 0;
        retryAt = 0;
    }

    // Planning: the first clicks and every re-solve come from one search, run from the board as it stands. Nothing is ever put back.

    private static final com.killer560.hub.util.PerTickServerClock.Step SERVER_STEP =
            new com.killer560.hub.util.PerTickServerClock.Step();
    /** Server ticks seen (all the time, also outside a dungeon): the clock every lever time is measured on. */
    private static long serverTicks = 0;

    public static boolean optimized() {
        return WaterSolverConfig.getInstance().isOptimizedPath();
    }

    /** Ticks a timed click may be off in the solutions wanted: his Timing Precision while Optimized Solutions is on. */
    public static int tolerance() {
        return optimized() ? WaterSolverConfig.getInstance().getPrecisionTicks() : WaterReplanner.WIDEST;
    }

    /** The sim built a fresh board in the same world: a read taken before its blocks arrive is not this board. */
    public static void forgetBoard() {
        rebuiltHold = REBUILT_HOLD_TICKS;
    }

    /** Client ticks the scan waits after the sim builds a board in this world: its blocks reach the client a few ticks later. */
    private static final int REBUILT_HOLD_TICKS = 20;
    private static volatile int rebuiltHold;

    private static WaterBoardLive live;
    private static long lastAnyClickTick = Long.MIN_VALUE / 2;
    /** No board read is taken to plan from this soon after a click: the gate is still moving. */
    private static final int CLICK_SETTLE_TICKS = 4;
    /**
     * Ticks from a click to its gate moving here, the way to the server and back: the lower of the last two seen, so one
     * late read does not count. The clicks of a plan for running water are shown this much before the gate has to move.
     */
    private static int gateLag = 1;
    private static final int MAX_GATE_LAG = 20;
    private static int lastGateLag = MAX_GATE_LAG;
    /** A click was made and its gate has not moved yet; off when a second click came before it did. */
    private static boolean gateAwaited;
    /** Ticks from new clicks for running water showing to the first of them for Auto Water Board, and what each overdue plan in a row adds for everyone. */
    private static final int REACTION_TICKS = 15;
    /** How long a search for new clicks may take, and the one made when the board is first read. */
    private static final int BUDGET_MS = 400;
    private static final int FIRST_BUDGET_MS = 2500;
    /** Model cells off in a 20-tick check that mean the water went another way than planned. */
    private static final int REPLAN_MISMATCH = 4;
    /** Ticks with no water moving and no click before a board with a door shut and no clicks left is solved again. */
    private static final int SETTLED_TICKS = 15;
    /** Under the widest tolerance, ticks between two looks whether the clicks left still finish the board, and how many in a row have to say no. */
    private static final int LOOK_TICKS = 5;
    private static final int LOST_LOOKS = 5;
    private static long nextLook;
    private static int lostLooks;
    /** The doors shut when the looks last had the board solved again, -1 once one has moved since. */
    private static int lostShut = -1;
    /** Ticks a click may be off its time until the plan's own margin is known. */
    private static final int DEFAULT_MARGIN = 6;
    /** Bundled clicks are shown when every timed one may be this many ticks early or late; under it chat names the tight click. */
    private static final int KEEP_MARGIN = 6;
    /** The quiet plan made when a board is first read. */
    private static final String FIRST = "first plan";
    /** The doors shut (a bit per color) at the read the clicks shown were made from. */
    private static int planShut;
    /** The last clicks moved no door at all: the next plan shuts the water and lets it in anew. */
    private static boolean fresh;
    /** Ticks past its margin a click may stay unclicked before the board is solved again without it. */
    private static final int OVERDUE_GRACE = 20;
    private static final String OVERDUE = " lever was not clicked in time";

    /** Ticks each timed click of the clicks shown may be early or late. */
    private static int planMargin = DEFAULT_MARGIN;
    /** The click the timed ones count from: the water lever, or the first click of a plan for water that has settled. */
    private static LeverBlock anchor = LeverBlock.WATER;
    /** Overdue plans in a row: each gives him longer to reach the first lever. */
    private static int lateReplans;
    /** Searches in a row that ended too late for {@link #reaction}: each starts the next one's clicks {@link #SLOW_TICKS} later. */
    private static int slowSearches;
    private static final int SLOW_TICKS = 5;
    private static String replanWhy;
    private static boolean replanStarted;
    /** The search whose result is waited for; one for an older read of the board stops when this moves on. */
    private static volatile int replanJob;
    private static int seenChecks;
    private static int carriedClicks;
    private static int planSerial;
    private static String lastPlan;
    private static long retryAt;
    private static int emptyPlans;
    private static volatile Replan replanResult;
    /** {@link #leverGaps} by tolerance. */
    private static final int[][][] GAPS = new int[WaterReplanner.WIDEST + 1][][];

    /** A search result: the board read it came from, the doors shut and gates open then, and whether the board was still. */
    private record Replan(int job, long base, WaterReplanner.Plan plan, int shut, int gates, boolean still, WaterReplanner planner, WaterFlowModel model) {
    }

    /** Bumped each time new clicks replace the ones shown: Auto Water Board leaves the chest for them. */
    public static int planSerial() { return planSerial; }

    /** Whether new clicks are being worked out after a mistake (Auto Water Board gets none meanwhile on a running board). */
    public static boolean planning() { return replanWhy != null && replanWhy != FIRST; }

    /** The last plan in short ("3 clicks, done in 185 ticks, margin 8"), or null, for the tests. */
    public static String lastPlanForTest() { return lastPlan; }

    /** The model checked against the real water this board: checks, checks with any cell off, most cells off. */
    public static int[] modelCheckForTest() {
        WaterBoardLive b = live;
        return b == null ? null : new int[]{b.checks, b.mismatchedChecks, b.worstMismatch};
    }

    private static boolean hidden() { return planning() && openedWaterTick != -1; }

    /** Least ticks from new clicks for running water showing to the first of them: him seeing it and getting there. */
    private static int reaction() {
        int ticks = PuzzleHooks.autoWater.getAsBoolean() ? REACTION_TICKS : WaterSolverConfig.getInstance().getReplanReactionTicks();
        return ticks + REACTION_TICKS * Math.clamp(lateReplans - 1, 0, 2);
    }

    /** Asks for the board to be solved again from where it stands. */
    private static void askReplan(String why) {
        if (live == null) return;
        if (replanWhy == null || replanWhy == FIRST) replanWhy = why;
        replanStarted = false;
        replanJob++; // a search still running is for a board that has moved on
    }

    /** The colors whose door is shut (wool out), by ordinal bit; -1 while a door is moving. */
    private static int shutDoors(Level level, int[] cr) {
        int mask = 0;
        for (WoolColor color : WoolColor.values()) {
            net.minecraft.world.level.block.state.BlockState cell = level.getBlockState(realPos(15, 56, color.z, cr));
            if (cell.is(Blocks.MOVING_PISTON)) return -1;
            if (!cell.isAir()) mask |= 1 << color.ordinal();
        }
        return mask;
    }

    /**
     * Whether the clicks left no longer finish the board. With a tolerance of a few ticks a click made on time here can still
     * reach the server too late, and else that shows only once the water has settled. One read can be off, so several looks in a
     * row have to say so. With the same doors shut as the last time the water has to settle first: doors that do not follow it
     * would have the board solved again without end.
     */
    private static boolean lost(WaterBoardLive board, Level level, int[] cr) {
        int tolerance = tolerance();
        if (tolerance == WaterReplanner.WIDEST || openedWaterTick == -1 || serverTicks < nextLook) return false;
        nextLook = serverTicks + LOOK_TICKS;
        long clicked = serverTicks - lastAnyClickTick;
        int shut = shutDoors(level, cr);
        if (shut < 0 || shut == lostShut || !board.steady() || clicked <= (gateAwaited ? MAX_GATE_LAG : Math.max(CLICK_SETTLE_TICKS, gateLag))) return false;
        lostShut = -1;
        int[][] gap = leverGaps(tolerance);
        List<List<WaterReplanner.Click>> left = carriedSeeds(board.readTick(), 1, gap, 0);
        List<WaterReplanner.Click> clicks = left.isEmpty() ? List.of() : left.get(0);
        if (!clicks.isEmpty() && clicks.get(0).tick() <= gateLag) return false; // due: how late it comes decides
        boolean lost = new WaterReplanner(board.outlets, WaterBoardLive.GATE_DELAY, gap, Long.MAX_VALUE).lost(board.model(), shut, clicks);
        lostLooks = lost ? lostLooks + 1 : 0;
        if (lostLooks < LOST_LOOKS) return false;
        lostLooks = 0;
        lostShut = shut;
        return true;
    }

    /** Notices a board that needs solving again, and starts, waits for and shows its search. */
    private static void planTick(Minecraft client) {
        WaterBoardLive board = live;
        Level level = client.level;
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (patternIdentifier == -1 || board == null || level == null || cr == null || !inBoardRoom()) return;
        if (replanWhy == null) {
            String why = null;
            if (openedWaterTick != -1 && board.checks != seenChecks) {
                seenChecks = board.checks;
                if (board.lastMismatch >= REPLAN_MISMATCH && !remainingClicks().isEmpty()) why = "the water went another way than planned";
            }
            if (why == null) why = lateClick();
            if (why == null && remainingClicks().isEmpty() && serverTicks >= retryAt && serverTicks - lastAnyClickTick >= SETTLED_TICKS
                    && board.settled(serverTicks, SETTLED_TICKS)) {
                int shut = shutDoors(level, cr);
                if (shut > 0) {
                    why = "the water settled with a door still shut";
                    fresh = shut == planShut;
                }
            }
            if (why == null && lost(board, level, cr)) why = "the clicks left no longer finish the board";
            if (why == null) return;
            if (why.endsWith(OVERDUE)) lateReplans++;
            askReplan(why);
        }
        if (!replanStarted) {
            if (serverTicks - lastAnyClickTick >= Math.max(CLICK_SETTLE_TICKS, gateLag + 1) && board.readTick() >= 0) startReplan(level, cr, board);
            return;
        }
        Replan r = replanResult;
        if (r == null || r.job() != replanJob) return;
        int shut = shutDoors(level, cr);
        if (shut < 0) return;
        replanResult = null;
        WaterReplanner.Plan plan = r.plan();
        if (replanWhy == FIRST && openedWaterTick != -1) {
            replanWhy = null; // he is already on the clicks shown
            return;
        }
        boolean clicked = lastAnyClickTick >= r.base();
        boolean slow = plan.timedFrom() == 0 && !plan.clicks().isEmpty() && r.base() + plan.clicks().get(0).tick() - gateLag - serverTicks < reaction();
        // The doors may have moved since the read, as long as it is the way the search saw the water move them. A gate that moved with
        // no click since is one whose click reached the server late.
        if (!r.planner().doorsAt(r.model(), r.shut(), serverTicks - r.base(), shut) || r.still() && (board.gateMask() & 1 << LeverBlock.WATER.ordinal()) != 0
                || clicked && !(r.still() && openedWaterTick == -1 && plan.timedFrom() > 0)
                || !clicked && !r.still() && board.gateMask() != r.gates()
                || slow) {
            if (slow) slowSearches++;
            replanStarted = false; // the board moved on from the read it was planned from
            return;
        }
        String why = replanWhy;
        if (plan.clicks().isEmpty()) {
            // The clicks shown are no use: the water finishes the board by itself, or no way on was found and it is read and searched again, for longer.
            carriedClicks = getCountedClicks();
            solutions.clear();
            for (LeverBlock lever : LeverBlock.values()) lever.clicked = 0;
            remainingCache = null;
            com.killer560.hub.util.ModChat.log("Water Solver", com.killer560.hub.util.ModChat.text("plan " + r.job() + ": " + why
                    + (plan.ok() ? " - the water finishes the board by itself" : " - no clicks found that finish the board, searching on")));
            if (plan.ok()) {
                replanWhy = null;
                retryAt = serverTicks + plan.done() + SETTLED_TICKS;
            } else {
                emptyPlans++;
                replanStarted = false;
            }
            return;
        }
        replanWhy = null;
        emptyPlans = 0;
        install(r, board, why);
    }

    private static void startReplan(Level level, int[] cr, WaterBoardLive board) {
        int shut = shutDoors(level, cr);
        if (shut < 0) return; // a door is moving: it is read once it stands
        WaterFlowModel model = board.model();
        long base = board.readTick();
        int gates = board.gateMask();
        boolean still = !model.busy() && (gates & 1 << LeverBlock.WATER.ordinal()) == 0;
        boolean first = replanWhy == FIRST;
        boolean moving = model.busy();
        int tolerance = tolerance();
        int[][] gap = leverGaps(tolerance);
        long budget = (long) (first ? FIRST_BUDGET_MS : BUDGET_MS) * (1 + Math.min(3, emptyPlans));
        // Running water: the clicks show when the search ends, and the first of them is due his reaction time after that.
        long lead = moving ? budget / 50 + 1 + reaction() + (long) slowSearches * SLOW_TICKS + gateLag : 10;
        List<List<WaterReplanner.Click>> seeds = new ArrayList<>();
        if (!still) {
            seeds = carriedSeeds(base, lead, gap, 200);
        } else if (first) {
            seeds = bundledSeeds(gap);
        }
        List<List<WaterReplanner.Click>> tried = seeds;
        // Both searches have a time limit: a tighter one may miss what the widest finds, and must not give a slower board than it.
        int[][] wideGap = leverGaps(WaterReplanner.WIDEST);
        List<List<WaterReplanner.Click>> wideTried = first && still && tolerance < WaterReplanner.WIDEST ? bundledSeeds(wideGap) : null;
        int job = ++replanJob;
        replanResult = null;
        replanStarted = true;
        boolean anew = fresh;
        LOGGER.info("[WaterSolver] plan {}: {} - solving from tick {}: doors shut {}, gates {}, {}{}{}", job, replanWhy, base, shut, gates,
                still ? "still" : "water running", anew ? ", the water let in anew" : "", first ? "" : ", board:" + System.lineSeparator() + board.dump(base));
        WaterBoardLive.submit(() -> {
            if (replanJob != job) return;
            long deadline = System.nanoTime() + budget * 1_000_000L;
            WaterReplanner planner = new WaterReplanner(board.outlets, WaterBoardLive.GATE_DELAY, gap, deadline, () -> replanJob != job, anew, tolerance);
            WaterReplanner.Plan plan = WaterReplanner.NONE;
            String widest = "";
            try {
                FutureTask<WaterReplanner.Plan> wide = wideTried == null ? null : WaterBoardLive.beside(() -> new WaterReplanner(board.outlets,
                        WaterBoardLive.GATE_DELAY, wideGap, deadline, () -> replanJob != job, anew, WaterReplanner.WIDEST).plan(model, shut, lead, wideTried));
                plan = planner.plan(model, shut, lead, tried);
                if (wide != null) {
                    widest = " (tolerance " + tolerance + ": " + plan.done() + ", the widest: " + wide.get().done() + ")";
                    plan = planner.orBetter(plan, wide.get().clicks());
                }
            } catch (Exception e) {
                LOGGER.warn("[WaterSolver] plan {} failed", job, e);
            }
            LOGGER.info("[WaterSolver] plan {}: search {} clicks, done in {} ticks, margin {}{}", job, plan.clicks().size(), plan.done(),
                    plan.margin(), widest);
            replanResult = new Replan(job, base, plan, shut, gates, still, planner, model);
        });
    }

    /** The board's two bundled sets, faster or not, as plans on a still board. */
    private static List<List<WaterReplanner.Click>> bundledSeeds(int[][] gap) {
        List<List<WaterReplanner.Click>> seeds = new ArrayList<>();
        if (boardSlots == null) return seeds;
        for (boolean set : new boolean[]{true, false}) {
            Map<LeverBlock, List<Double>> bundled = WaterBoards.byLever(WaterBoards.bundledSolution(set, patternIdentifier, boardSlots));
            if (bundled != null) seeds.add(stillSeed(bundled, gap));
        }
        return seeds;
    }

    /** Clicks in the solver's own form (0.0: set before the water, then seconds from the water lever) as a plan on a still board. */
    private static List<WaterReplanner.Click> stillSeed(Map<LeverBlock, List<Double>> times, int[][] gap) {
        List<WaterReplanner.Click> seed = new ArrayList<>();
        List<WaterReplanner.Click> timed = new ArrayList<>();
        long t = 10;
        int prev = -1;
        for (LeverBlock lever : LeverBlock.values()) { // the water lever is last
            List<Double> list = times.get(lever);
            if (list == null) continue;
            for (double at : list) {
                if (at != 0.0) {
                    timed.add(new WaterReplanner.Click(lever.ordinal(), Math.round(at * 20)));
                    continue;
                }
                if (prev >= 0) t += gap[prev][lever.ordinal()];
                seed.add(new WaterReplanner.Click(lever.ordinal(), t));
                prev = lever.ordinal();
            }
        }
        timed.sort(Comparator.comparingLong(WaterReplanner.Click::tick));
        for (WaterReplanner.Click c : timed) seed.add(new WaterReplanner.Click(c.lever(), t + c.tick()));
        return seed;
    }

    /** The clicks still to go on the plan shown, each moved later by 0 to {@code latest} ticks: the plan as it was, carried on late. */
    private static List<List<WaterReplanner.Click>> carriedSeeds(long base, long lead, int[][] gap, int latest) {
        List<Map.Entry<LeverBlock, Double>> rest = new ArrayList<>(remainingClicks());
        rest.sort((x, y) -> compareClick(x.getKey(), x.getValue(), y.getKey(), y.getValue()));
        List<List<WaterReplanner.Click>> seeds = new ArrayList<>();
        if (rest.isEmpty() || openedWaterTick == -1) return seeds;
        for (int shift = 0; shift <= latest; shift += 5) {
            List<WaterReplanner.Click> seed = new ArrayList<>();
            long prevTick = Long.MIN_VALUE;
            int prevLever = -1;
            for (Map.Entry<LeverBlock, Double> e : rest) {
                int lever = e.getKey().ordinal();
                long t = e.getValue() == 0.0 ? lead : Math.max(lead, openedWaterTick + Math.round(e.getValue() * 20) + gateLag - base + shift);
                if (prevLever >= 0) t = Math.max(t, prevTick + gap[prevLever][lever]);
                seed.add(new WaterReplanner.Click(lever, t));
                prevTick = t;
                prevLever = lever;
            }
            seeds.add(seed);
        }
        return seeds;
    }

    /**
     * Least ticks between clicks of two levers: half a second, plus the walk past reach between them. The lower the
     * tolerance, the quicker the walk, down to half a tick a block. The bundled fast sets were made with the same numbers.
     */
    private static int[][] leverGaps(int tolerance) {
        if (GAPS[tolerance] == null) {
            LeverBlock[] levers = LeverBlock.values();
            int[][] g = new int[levers.length][levers.length];
            for (LeverBlock a : levers) {
                for (LeverBlock b : levers) {
                    double dist = Math.hypot(a.x - b.x, a.z - b.z);
                    double usual = 3 * Math.ceil(Math.max(0, dist - 4));
                    double quick = Math.ceil(dist / 2);
                    g[a.ordinal()][b.ordinal()] = 10 + (int) Math.ceil(quick + (usual - quick) * tolerance / WaterReplanner.WIDEST);
                }
            }
            GAPS[tolerance] = g;
        }
        return GAPS[tolerance];
    }

    /**
     * Shows a plan. One for water that is moving keeps its times from the board read. Any other starts at a click of his
     * own: the levers to set first are shown ready (only those not yet in place), and the rest count from the anchor click.
     */
    private static void install(Replan r, WaterBoardLive board, String why) {
        WaterReplanner.Plan plan = r.plan();
        List<WaterReplanner.Click> clicks = plan.clicks();
        LeverBlock[] levers = LeverBlock.values();
        int counted = getCountedClicks();
        solutions.clear();
        for (LeverBlock lever : levers) lever.clicked = 0;
        carriedClicks = counted;
        int from = plan.timedFrom();
        long zero = 0;
        if (from > 0) {
            int want = r.gates();
            for (int k = 0; k < from - 1; k++) want ^= 1 << clicks.get(k).lever();
            anchor = levers[clicks.get(from - 1).lever()];
            int need = (want ^ board.gateMask()) & ~(1 << anchor.ordinal());
            for (LeverBlock lever : levers) {
                if ((need & 1 << lever.ordinal()) != 0) solutions.put(lever, new ArrayList<>(List.of(0.0)));
            }
            solutions.computeIfAbsent(anchor, k -> new ArrayList<>()).add(0.0);
            zero = clicks.get(from - 1).tick();
            openedWaterTick = -1;
        } else {
            anchor = LeverBlock.WATER;
            openedWaterTick = r.base();
            zero = gateLag;
        }
        for (int k = from; k < clicks.size(); k++) {
            solutions.computeIfAbsent(levers[clicks.get(k).lever()], x -> new ArrayList<>()).add(Math.max(1, clicks.get(k).tick() - zero) / 20.0);
        }
        remainingCache = null;
        planMargin = Math.max(Math.min(2, r.planner().tolerance), plan.margin());
        planShut = r.shut();
        fresh = false;
        slowSearches = 0;
        lostLooks = 0;
        planSerial++;
        lastPlan = clicks.size() + " clicks, done in " + plan.done() + " ticks, margin " + plan.margin();
        String tight = plan.margin() < Math.min(KEEP_MARGIN, r.planner().tolerance) && plan.tight() >= 0
                ? levers[clicks.get(plan.tight()).lever()].name().toLowerCase(Locale.ROOT) : null;
        LOGGER.info("[WaterSolver] plan {}: {} - new clicks {} (done at +{} ticks, each may be {} ticks off{}{}) -> {}", r.job(), why, clicks,
                plan.done(), plan.margin(), tight == null ? "" : ", tight: " + tight,
                from > 0 ? "" : ", first click in " + (r.base() + clicks.get(0).tick() - gateLag - serverTicks) + " ticks, a gate moves " + gateLag + " after its click", solutions);
        if (tight != null) {
            com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.text("The " + tight + " click is tight: within "
                    + String.format(Locale.ROOT, "%.1fs", planMargin / 20f) + " of its time."));
        }
    }

    /** The seven lever blocks in {@link LeverBlock} order, for the tests. */
    public static List<BlockPos> leverPositionsForTest() {
        List<BlockPos> out = new ArrayList<>();
        for (LeverBlock lever : LeverBlock.values()) out.add(leverRealPos(lever));
        return out;
    }
}
