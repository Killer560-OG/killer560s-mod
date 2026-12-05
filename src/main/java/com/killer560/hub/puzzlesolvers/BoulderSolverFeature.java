package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.google.gson.reflect.TypeToken;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Boulder solver. The floor is a 6x7 grid of tiles at y=66 that is solid or air in one of 8 known patterns; each pattern maps to a
 * bundled solution list ({@code boulder-solutions.json}). Only draws a box around the next (or every remaining) button to click.
 * Room-relative coordinates go to the world through {@link com.killer560.hub.roomdatabase.RoomDatabase#toRealCoord}.
 */
public final class BoulderSolverFeature {

    private record BoxPosition(BlockPos click) {
    }

    private static final Map<String, List<List<Integer>>> SOLUTIONS = loadSolutions();
    private static List<BoxPosition> currentPositions = new ArrayList<>();
    private static RoomEntry lastRoomEntry = null;
    private static boolean scannedThisRoom = false;
    /** The key and click count of the last match: a floor that changes before any click was read stale (the sim's chunk arrives before its board). */
    private static String matchedKey = null;
    private static int matchedClicks = 0;
    private static long lastScanAttemptMs = 0;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzles");
    /** Logging only: last room state and last unmatched floor pattern logged, so lines are written on CHANGE. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[BoulderSolver]");
    private static String missLogKey = null;

    private BoulderSolverFeature() {
    }

    /** The next position to click (first remaining solution step), or null - for AutoPuzzles. */
    public static BlockPos getNextClick() {
        List<BoxPosition> positions = currentPositions;
        return positions.isEmpty() ? null : positions.get(0).click();
    }

    public static int getRemainingClicks() { return currentPositions.size(); }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BoulderSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("Boulder Solver tick", () -> BoulderSolverConfig.getInstance().isEnabledRaw()), BoulderSolverFeature::tick));
        SolverEspRender.registerRender("Boulder Solver", () -> BoulderSolverConfig.getInstance().isEnabledRaw(), BoulderSolverFeature::onWorldRender);
    }

    private static Map<String, List<List<Integer>>> loadSolutions() {
        return SolverData.load("boulder-solutions.json", new TypeToken<Map<String, List<List<Integer>>>>() {
        }.getType(), Map.of(), "killer560smod-puzzles", "[BoulderSolver]",
                "solutions resource missing - no floor pattern will ever match", "solutions");
    }

    private static void tick(Minecraft client) { tickInner(client); }

    private static void tickInner(Minecraft client) {
        if (!BoulderSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || LiveMapFeature.isInBoss()) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + BoulderSolverConfig.getInstance().isEnabled()
                        + " inDungeon=" + DungeonState.isInDungeon() + " inBoss=" + LiveMapFeature.isInBoss()
                        + " - solution cleared");
            }
            reset();
            return;
        }
        RoomEntry current = LiveMapFeature.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            scannedThisRoom = false;
            matchedKey = null;
            lastScanAttemptMs = 0;
            currentPositions = new ArrayList<>();
        }
        if (current == null || !"Boulder".equals(current.name)) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "left Boulder: now in " + (current == null ? "no known room" : current.name));
            }
        }
        if (current == null || !"Boulder".equals(current.name)) return;
        if (scannedThisRoom && currentPositions.size() != matchedClicks) return;
        int[] clayAndRotation = LiveMapFeature.currentRoomClayAndRotation();
        if (clayAndRotation == null) {
            LOG.room("wait", "in Boulder but not scanning: clay/rotation not known yet - waiting for the map");
            return;
        }
        String roomKey = "room " + clayAndRotation[0] + "," + clayAndRotation[1] + " rot " + clayAndRotation[2];
        if (!roomKey.equals(LOG.roomKey)) {
            LOG.room(roomKey, "Boulder detected: clay=" + clayAndRotation[0] + "," + clayAndRotation[1]
                    + " rotation=" + clayAndRotation[2] + " knownPatterns=" + SOLUTIONS.size());
        }
        // Only a real match marks the room scanned; misses (e.g. chunk not loaded yet) retry once per second.
        long now = System.currentTimeMillis();
        if (now - lastScanAttemptMs < 1000) return;
        lastScanAttemptMs = now;
        scannedThisRoom |= scanFloor(client, clayAndRotation[0], clayAndRotation[1], clayAndRotation[2]);
    }

    /** @return true only if the floor matched a known solution. */
    private static boolean scanFloor(Minecraft client, int clayX, int clayZ, int rotationDegrees) {
        Level level = client.level;
        if (level == null) return false;
        // Through PuzzleCoords, not RoomDatabase: toRealCoord keeps y, so the dungeon sim's floor shift would be missed.
        int[] cr = {clayX, clayZ, rotationDegrees};
        StringBuilder key = new StringBuilder(42);
        for (int z = 24; z >= 9; z -= 3) {
            for (int x = 24; x >= 6; x -= 3) {
                key.append(level.getBlockState(PuzzleCoords.real(x, 66, z, cr)).isAir() ? '0' : '1');
            }
        }
        List<List<Integer>> solution = SOLUTIONS.get(key.toString());
        if (solution != null && key.toString().equals(matchedKey) && currentPositions.size() == matchedClicks) {
            return true;
        }
        if (solution == null) {
            if (scannedThisRoom) {
                return true;
            }
            String pattern = key.toString();
            if (!pattern.equals(missLogKey)) {
                missLogKey = pattern;
                int solid = 0;
                for (int i = 0; i < pattern.length(); i++) {
                    if (pattern.charAt(i) == '1') {
                        solid++;
                    }
                }
                LOGGER.info("[BoulderSolver] scan failed: floor grid (6 rows x 7, z24..9 / x24..6) {} has {} solid of {}"
                                + " and matches none of {} known patterns (chunk not loaded, or wrong clay/rotation)"
                                + " - retrying every second; first tile at {}",
                        pattern, solid, pattern.length(), SOLUTIONS.size(), PuzzleCoords.real(24, 66, 24, cr).toShortString());
            }
            currentPositions = new ArrayList<>();
            return false;
        }
        List<BoxPosition> positions = new ArrayList<>();
        for (List<Integer> sol : solution) {
            BlockPos click = PuzzleCoords.real(sol.get(2), 65, sol.get(3), cr);
            positions.add(new BoxPosition(click));
        }
        currentPositions = positions;
        matchedKey = key.toString();
        matchedClicks = positions.size();
        StringBuilder clicks = new StringBuilder();
        for (BoxPosition p : positions) {
            clicks.append(' ').append(p.click().toShortString());
        }
        LOGGER.info("[BoulderSolver] solution computed: floor pattern {} -> {} button click(s):{}",
                key, positions.size(), clicks.length() == 0 ? " none" : clicks);
        return true;
    }

    public static void onPlayerInteract(BlockPos clicked) {
        if (!BoulderSolverConfig.getInstance().isEnabled() || currentPositions.isEmpty()) return;
        int before = currentPositions.size();
        currentPositions.removeIf(pos -> pos.click().equals(clicked));
        int after = currentPositions.size();
        if (after != before) {
            LOGGER.info("[BoulderSolver] step advanced: clicked {} - {} click(s) left, next {}",
                    clicked == null ? "null" : clicked.toShortString(), after,
                    after == 0 ? "none (solved)" : currentPositions.get(0).click().toShortString());
        } else if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("[BoulderSolver] click at {} is not a remaining solution button ({} left, next {})",
                    clicked == null ? "null" : clicked.toShortString(), after, currentPositions.get(0).click().toShortString());
        }
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!BoulderSolverConfig.getInstance().isEnabled() || currentPositions.isEmpty()) return;
        Level level = Minecraft.getInstance().level;
        if (level == null) return;
        boolean showAll = BoulderSolverConfig.getInstance().isShowAllClicks();
        if (showAll) {
            for (BoxPosition pos : currentPositions) {
                renderButton(context, level, pos);
            }
        } else {
            renderButton(context, level, currentPositions.get(0));
        }
    }

    /**
     * The button to box: each solution quadruple's second pair is the block you right-click, drawn as its own voxel shape
     * (full cube if the block is not loaded or has no shape).
     */
    private static void renderButton(LevelRenderContext context, Level level, BoxPosition pos) {
        BlockPos click = pos.click();
        VoxelShape shape = level.getBlockState(click).getShape(level, click);
        AABB box = shape.isEmpty() ? new AABB(click) : shape.bounds().move(click);
        SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.BOULDER, 0, context, box, 0.4f, 0.9f, 1.0f, 2f);
    }

    private static void reset() {
        lastRoomEntry = null;
        scannedThisRoom = false;
        lastScanAttemptMs = 0;
        matchedKey = null;
        currentPositions = new ArrayList<>();
    }
}
