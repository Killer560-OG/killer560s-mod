package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.google.gson.reflect.TypeToken;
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

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.util.ChatColors;

/**
 * Water Board solver. 3 of 5 wool colors are pushed out and one of 4 marker blocks identifies the board layout; together they key into a bundled
 * lever-timing database ({@code water-solutions.json}): click times in seconds for 6 levers and the bucket, from the first water lever flick.
 * Highlights the soonest next click with a tracer and floats a countdown above every remaining click. Never clicks; tracks clicks via a
 * non-canceling {@code useItemOn} TAIL injection to know which times are consumed. Lever positions are fixed relative coordinates.
 */
public final class WaterSolverFeature {

    /** The five wool colors, in the order their indices are written into the solution key. {@link #z} is the room-relative z of the color's column. */
    public enum WoolColor {
        PURPLE(19), ORANGE(18), BLUE(17), GREEN(16), RED(15);

        final int z;

        WoolColor(int z) {
            this.z = z;
        }

        /** Room-relative z of this color's column, for the sim's practice copy of the board. */
        public int relZ() { return z; }
    }

    public enum LeverBlock {
        COAL(20, 61, 10, "coal_block"),
        GOLD(20, 61, 15, "gold_block"),
        QUARTZ(20, 61, 20, "quartz_block"),
        DIAMOND(10, 61, 20, "diamond_block"),
        EMERALD(10, 61, 15, "emerald_block"),
        CLAY(10, 61, 10, "hardened_clay"),
        WATER(15, 60, 5, "water");

        final int x;
        final int y;
        final int z;
        /** The key this lever is stored under in {@code water-solutions.json} - the file's own spelling. */
        final String solutionKey;
        int clicked = 0;

        LeverBlock(int x, int y, int z, String solutionKey) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.solutionKey = solutionKey;
        }

        /** Room-relative position, for the sim's practice copy of the board. */
        public int relX() { return x; }

        public int relY() { return y; }

        public int relZ() { return z; }

        public String solutionKey() { return solutionKey; }
    }

    /** One of the four blocks that say which board layout is active; tested in {@link #scan}'s order. Published so the sim's practice copy reads the same markers. */
    public record IdentifierMarker(int x, int y, int z, net.minecraft.world.level.block.Block block,
                                   int identifier) {
    }

    public static final List<IdentifierMarker> IDENTIFIER_MARKERS = List.of(
            new IdentifierMarker(14, 77, 27, Blocks.TERRACOTTA, 0),
            new IdentifierMarker(16, 78, 27, Blocks.EMERALD_BLOCK, 1),
            new IdentifierMarker(14, 78, 27, Blocks.DIAMOND_BLOCK, 2),
            new IdentifierMarker(14, 78, 27, Blocks.QUARTZ_BLOCK, 3));

    private static final Type SOLUTIONS_TYPE =
            new TypeToken<Map<String, Map<String, Map<String, Map<String, List<Double>>>>>>() {
            }.getType();
    private static final Map<String, Map<String, Map<String, Map<String, List<Double>>>>> SOLUTIONS = loadSolutions();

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
    /** Zero-time clicks first in lever order, then the timed ones by time; the same order as {@link #compareClick}. */
    private static final Comparator<Map.Entry<LeverBlock, Double>> CLICK_ORDER = Comparator
            .comparing((Map.Entry<LeverBlock, Double> e) -> e.getValue() != 0.0)
            .thenComparingInt(e -> e.getValue() == 0.0 ? e.getKey().ordinal() : Integer.MAX_VALUE)
            .thenComparingDouble(e -> e.getValue() != 0.0 ? e.getValue() : 0.0);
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

    private static Map<String, Map<String, Map<String, Map<String, List<Double>>>>> loadSolutions() {
        return SolverData.load("water-solutions.json", SOLUTIONS_TYPE, Map.of(), "killer560smod-puzzles", "[WaterSolver]",
                "solutions resource missing - no board will ever get timings", "solutions");
    }

    private static void tick(Minecraft client) {
        serverTicks += SERVER_STEP.take();
        tickInner(client);
        recoveryTick(client);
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
        for (IdentifierMarker marker : IDENTIFIER_MARKERS) {
            if (level.getBlockState(realPos(marker.x(), marker.y(), marker.z(), clayAndRotation))
                    .is(marker.block())) {
                identifier = marker.identifier();
                break;
            }
        }
        if (identifier == -1) {
            LOG.scan("noid " + extendedSlots, "scan waiting: wool slots " + extendedSlots + " found but none of the "
                    + IDENTIFIER_MARKERS.size() + " layout marker blocks is present (first marker at "
                    + realPos(IDENTIFIER_MARKERS.get(0).x(), IDENTIFIER_MARKERS.get(0).y(), IDENTIFIER_MARKERS.get(0).z(),
                    clayAndRotation).toShortString() + ") - retrying every tick");
            return;
        }

        altSet = false;
        boardSlots = extendedSlots.toString();
        Map<String, List<Double>> leverTimes = bundledSolution(optimized(), identifier, boardSlots);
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
        for (Map.Entry<String, List<Double>> entry : leverTimes.entrySet()) {
            LeverBlock lever = fromKey(entry.getKey());
            if (lever != null) {
                solutions.put(lever, entry.getValue());
            } else {
                LOGGER.warn("[WaterSolver] solution key \"{}\" names no known lever - its times are ignored", entry.getKey());
            }
        }
        remainingCache = null;
    }

    private static LeverBlock fromKey(String key) {
        for (LeverBlock lever : LeverBlock.values()) {
            if (lever.solutionKey.equals(key)) return lever;
        }
        return null;
    }

    /**
     * One board's bundled lever timings, published so the sim's practice copy runs on the same numbers (including {@code optimizedPath}).
     *
     * @param extendedSlots indices into {@link WoolColor#values()} of the colors pushed out, as the file's own key, e.g. {@code "012"}
     * @return the times per {@link LeverBlock#solutionKey()}, or null when that board is not in the file
     */
    public static Map<String, List<Double>> bundledSolution(boolean optimizedPath, int identifier,
                                                            String extendedSlots) {
        return SOLUTIONS
                .getOrDefault(String.valueOf(optimizedPath), Map.of())
                .getOrDefault(String.valueOf(identifier), Map.of())
                .get(extendedSlots);
    }

    /** {@link #bundledSolution} keyed by the lever enum rather than the file's strings. */
    public static Map<LeverBlock, List<Double>> bundledSolutionByLever(boolean optimizedPath, int identifier,
                                                                      String extendedSlots) {
        Map<String, List<Double>> raw = bundledSolution(optimizedPath, identifier, extendedSlots);
        if (raw == null) return null;
        Map<LeverBlock, List<Double>> out = new EnumMap<>(LeverBlock.class);
        for (Map.Entry<String, List<Double>> entry : raw.entrySet()) {
            LeverBlock lever = fromKey(entry.getKey());
            if (lever != null) {
                out.put(lever, entry.getValue());
            }
        }
        return out;
    }

    /** The solver's own click ORDER for one board: every remaining click, soonest first (same comparator as {@link #onWorldRender}'s sort). */
    public static List<Map.Entry<LeverBlock, Double>> bundledClickOrder(boolean optimizedPath, int identifier,
                                                                       String extendedSlots) {
        Map<LeverBlock, List<Double>> byLever = bundledSolutionByLever(optimizedPath, identifier, extendedSlots);
        if (byLever == null) return null;
        List<Map.Entry<LeverBlock, Double>> flat = new ArrayList<>();
        for (Map.Entry<LeverBlock, List<Double>> entry : byLever.entrySet()) {
            for (double time : entry.getValue()) {
                flat.add(Map.entry(entry.getKey(), time));
            }
        }
        flat.sort(CLICK_ORDER);
        return flat;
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
        return aZero ? Integer.compare(a.ordinal(), b.ordinal()) : Double.compare(ta, tb);
    }

    public static long getOpenedWaterTick() { return openedWaterTick; }

    /** The solver's clock: SERVER ticks ({@link com.killer560.hub.util.PerTickServerClock}), which the water flows by. */
    public static long getTickCounter() { return serverTicks; }

    /** Total lever clicks counted so far this room (lets the auto confirm its click registered). */
    public static int getCountedClicks() {
        int total = 0;
        for (LeverBlock lever : solutions.keySet()) {
            total += lever.clicked;
        }
        return total;
    }

    /** Called from {@code WaterSolverMixin} on every real successful block interact. */
    public static void onLeverClick(BlockPos clicked) {
        if (solutions.isEmpty()) return;
        for (LeverBlock lever : solutions.keySet()) {
            if (leverRealPos(lever).equals(clicked)) {
                if (phase == Phase.SOLVING && stray(lever)) return;
                notice = null;
                if (lever == LeverBlock.WATER && openedWaterTick == -1 && phase == Phase.SOLVING) {
                    openedWaterTick = serverTicks;
                    LOGGER.info("[WaterSolver] water lever opened at solver tick {} - timed clicks count from here",
                            serverTicks);
                }
                lastClickTick = serverTicks;
                lever.clicked++;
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
        flat.sort(CLICK_ORDER);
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
                String label = labelFor(timeInTicks);
                double yOffset = i * 0.5 + 1.5;
                renderWorldText(context, pos.getX() + 0.5, pos.getY() + yOffset, pos.getZ() + 0.5, label);
            }
        }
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
        phase = Phase.SOLVING;
        boardTimes = null;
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
        Map<String, List<Double>> other = altSet || boardSlots == null ? null : bundledSolution(!optimized(), patternIdentifier, boardSlots);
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
        switch (phase) {
            case SOLVING -> {
                String late = openedWaterTick == -1 ? null : lateClick();
                if (late != null) {
                    recoveries++;
                    startReset(client.level, late + ", so the water cannot finish");
                    return;
                }
                if (openedWaterTick == -1 || lastClickTick < 0 || serverTicks - lastClickTick < FAIL_AFTER_TICKS
                        || !remainingClicks().isEmpty()) return;
                if (woolClear(client.level, cr)) {
                    lastBoard = null; // solved: nothing to come back to
                    return;
                }
                recoveries++;
                trySecondSet();
                startReset(client.level, "the water did not finish " + (serverTicks - lastClickTick)
                        + " ticks after the last click");
            }
            case RESET -> {
                if (!remainingClicks().isEmpty()) return;
                phase = Phase.DRAIN;
                phaseTick = serverTicks;
                lastWater = -1;
                solutions.clear();
                remainingCache = null;
                LOGGER.info("[WaterSolver] recovery: levers back, waiting for the water to drain");
            }
            case DRAIN -> {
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
                        com.killer560.hub.util.ModChat.good("solving it again"), com.killer560.hub.util.ModChat.text("."));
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
        if (solutions.isEmpty() && phase == Phase.DRAIN) return false;
        LOGGER.info("[WaterSolver] recovery {}: {} - clicking back {}", recoveries, why, solutions.keySet());
        if (phase == Phase.SOLVING) {
            com.killer560.hub.util.ModChat.send("Water Solver", com.killer560.hub.util.ModChat.bad("Board failed"),
                    com.killer560.hub.util.ModChat.text(" - " + why + ". Click the highlighted levers to reset it."));
        }
        phase = solutions.isEmpty() ? Phase.DRAIN : Phase.RESET;
        phaseTick = serverTicks;
        lastWater = -1;
        return true;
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
