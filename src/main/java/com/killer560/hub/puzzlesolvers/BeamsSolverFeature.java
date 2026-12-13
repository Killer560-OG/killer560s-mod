package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.google.gson.reflect.TypeToken;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Creeper Beams solver. A bundled list of candidate Sea Lantern pairs ({@code creeper-beams-solutions.json}); a pair is active
 * only when both its positions hold a Sea Lantern. Active pairs get matching-colored boxes and an optional tracer line.
 * The small candidate list is re-scanned every tick in the room.
 */
public final class BeamsSolverFeature {

    private record CandidatePair(int x1, int y1, int z1, int x2, int y2, int z2) {
    }

    private record ActivePair(BlockPos a, BlockPos b, int colorIndex, boolean misaligned, int candidate) {
    }

    /**
     * One color per pair, far apart from each other: each pair in the room takes the first palette color no other pair holds
     * ({@link #colorFor}). Red is not in it: red only means a misaligned pair.
     */
    static final float[][] COLORS = {
            {1.0f, 1.0f, 0.0f}, // yellow
            {0.1f, 1.0f, 0.1f}, // green
            {0.0f, 0.9f, 1.0f}, // cyan
            {1.0f, 0.2f, 1.0f}, // magenta
            {1.0f, 0.5f, 0.0f}, // orange
            {0.25f, 0.35f, 1.0f}, // blue
            {1.0f, 1.0f, 1.0f}, // white
            {0.55f, 0.25f, 0.0f}, // brown
    };

    /** Candidate index -> palette index, for this visit to the room: a pair keeps its color until it is done. */
    private static final java.util.Map<Integer, Integer> assigned = new java.util.HashMap<>();
    /** The pairs One At A Time / Next shows, in the order they were picked (candidate indices). */
    private static final List<Integer> shownOrder = new ArrayList<>();
    /** The creeper's feet while One At A Time / Next has not picked its first pair yet; null when not seen. */
    private static Vec3 creeperFeet;
    /** Whether this visit already opened with the creeper's pair: only the FIRST set gets it. */
    private static boolean openingUsed;
    /** Scans that found no creeper yet; after {@link #CREEPER_WAIT_SCANS} the nearest pair opens for good. */
    private static int creeperMisses;
    private static final int CREEPER_WAIT_SCANS = 40;
    /** Beams through the creeper that solve the room (any four of the lit pairs). */
    private static final int BEAMS_TO_SOLVE = 4;
    /** Most blocks sideways each lantern of the opening pair may sit from the creeper (feet and about straight above). */
    private static final double OPENING_REACH = 3.5;

    private static final List<CandidatePair> CANDIDATES = loadCandidates();
    private static List<ActivePair> activePairs = new ArrayList<>();
    private static RoomEntry lastRoomEntry = null;
    private static boolean solved;
    /** Rooms solved in {@link #doneLevel} -> pairs still lit then: the solve removes blocks, so the joins cannot be counted again. */
    private static final java.util.Map<String, Integer> doneRooms = new java.util.HashMap<>();
    /** Each candidate lantern's intended partner, both ways, for the last Creeper Beams room seen. */
    private static volatile java.util.Map<BlockPos, BlockPos> partners = java.util.Map.of();
    private static volatile String partnersRoom;
    private static Level doneLevel;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzles");
    /** Logging only: last room state and last scan result logged, so a line is written on CHANGE, never per tick. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[BeamsSolver]");

    private BeamsSolverFeature() {
    }

    /** Currently lit lantern pairs as {@code {first, second}} (candidate-list order) - a copy, for AutoPuzzles. */
    public static List<BlockPos[]> getActivePairs() {
        List<BlockPos[]> out = new ArrayList<>();
        for (ActivePair pair : activePairs) {
            if (!pair.misaligned()) {
                out.add(new BlockPos[]{pair.a(), pair.b()});
            }
        }
        return out;
    }

    /** This visit's room reads solved: four pairs joined (by anyone, at any time) or the tab list says so. */
    public static boolean roomSolved() {
        return solved;
    }

    /** Whether the game's beam between these two lanterns is hidden: the switch is on and they are a pair as this solver pairs them. */
    public static boolean hidesBeam(BlockPos a, BlockPos b) {
        BeamsSolverConfig cfg = BeamsSolverConfig.getInstance();
        return b.equals(partners.get(a)) && cfg.isEnabled() && cfg.isHideCompletedBeams();
    }

    /** Hypixel draws a joined beam as a guardian standing at one lantern aiming at an armor stand half a block under the other. */
    public static boolean hidesBeam(net.minecraft.world.entity.Entity guardian, net.minecraft.world.phys.Vec3 targetFeet) {
        if (partners.isEmpty()) return false;
        BlockPos a = guardian.blockPosition();
        BlockPos b = partners.get(a);
        return b != null && targetFeet.distanceToSqr(b.getX() + 0.5, b.getY() - 0.5, b.getZ() + 0.5) < 1.0 && hidesBeam(a, b);
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BeamsSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("Beams Solver tick", () -> BeamsSolverConfig.getInstance().isEnabledRaw()), BeamsSolverFeature::tick));
        SolverEspRender.registerRender("Beams Solver", () -> BeamsSolverConfig.getInstance().isEnabledRaw(), BeamsSolverFeature::onWorldRender);
    }

    private static List<CandidatePair> loadCandidates() {
        List<int[]> raw = SolverData.load("creeper-beams-solutions.json", new TypeToken<List<int[]>>() {
        }.getType(), null, "killer560smod-puzzles", "[BeamsSolver]",
                "candidate list resource missing - the solver will never highlight anything", "candidates");
        if (raw == null) return List.of();
        List<CandidatePair> pairs = new ArrayList<>();
        for (int[] entry : raw) {
            if (entry.length == 6) {
                CandidatePair pair = new CandidatePair(entry[0], entry[1], entry[2], entry[3], entry[4], entry[5]);
                CandidatePair flipped = new CandidatePair(entry[3], entry[4], entry[5], entry[0], entry[1], entry[2]);
                // A repeated pair would fill both Next slots with the same line.
                if (!pairs.contains(pair) && !pairs.contains(flipped)) pairs.add(pair);
            }
        }
        com.killer560.hub.util.ModLog.get("killer560smod-puzzles").info(
                "[BeamsSolver] loaded {} candidate pairs ({} raw entries)", pairs.size(), raw.size());
        return pairs;
    }

    private static void tick(Minecraft client) { tickInner(client); }

    private static void tickInner(Minecraft client) {
        if (client.level != doneLevel) {
            doneLevel = client.level;
            doneRooms.clear();
            partners = java.util.Map.of();
            partnersRoom = null;
        }
        if (!BeamsSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + BeamsSolverConfig.getInstance().isEnabled()
                        + " inDungeon=" + DungeonState.isInDungeon() + " inBoss=" + DungeonModel.isInBoss()
                        + " - highlights cleared");
            }
            if (!activePairs.isEmpty()) {
                activePairs = new ArrayList<>();
            }
            solved = false;
            com.killer560.hub.util.HighlightSuppression.solving(false);
            lastRoomEntry = null;
            return;
        }
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            activePairs = new ArrayList<>();
            solved = false;
            assigned.clear();
            shownOrder.clear();
            creeperFeet = null;
            openingUsed = false;
            creeperMisses = 0;
        }
        if (current == null || !"Creeper Beams".equals(current.name)) {
            com.killer560.hub.util.HighlightSuppression.solving(false);
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "left Creeper Beams: now in " + (current == null ? "no known room" : current.name));
            }
            return;
        }
        int[] clayAndRotation = DungeonModel.currentRoomClayAndRotation();
        Level level = client.level;
        if (clayAndRotation == null || level == null) {
            com.killer560.hub.util.HighlightSuppression.solving(false);
            LOG.room("wait", "in Creeper Beams but not solving: clay/rotation known=" + (clayAndRotation != null)
                    + " level=" + (level != null) + " - waiting for the map to resolve the room");
            return;
        }
        String roomKey = "room " + clayAndRotation[0] + "," + clayAndRotation[1] + " rot " + clayAndRotation[2];
        if (!roomKey.equals(LOG.roomKey)) {
            LOG.room(roomKey, "Creeper Beams detected: clay=" + clayAndRotation[0] + "," + clayAndRotation[1]
                    + " rotation=" + clayAndRotation[2] + " candidatePairs=" + CANDIDATES.size());
        }
        rescan(level, clayAndRotation);
    }

    private static void rescan(Level level, int[] clayAndRotation) {
        String roomKey = "room " + clayAndRotation[0] + "," + clayAndRotation[1] + " rot " + clayAndRotation[2];
        if (!roomKey.equals(partnersRoom)) {
            partnersRoom = roomKey;
            java.util.Map<BlockPos, BlockPos> map = new java.util.HashMap<>();
            for (CandidatePair c : CANDIDATES) {
                BlockPos a = realPos(c.x1(), c.y1(), c.z1(), clayAndRotation);
                BlockPos b = realPos(c.x2(), c.y2(), c.z2(), clayAndRotation);
                map.put(a, b);
                map.put(b, a);
            }
            partners = java.util.Map.copyOf(map);
        }
        List<ActivePair> found = new ArrayList<>();
        int joined = 0;
        for (int i = 0; i < CANDIDATES.size(); i++) {
            CandidatePair candidate = CANDIDATES.get(i);
            BlockPos a = realPos(candidate.x1(), candidate.y1(), candidate.z1(), clayAndRotation);
            BlockPos b = realPos(candidate.x2(), candidate.y2(), candidate.z2(), clayAndRotation);
            boolean litA = level.getBlockState(a).is(Blocks.SEA_LANTERN);
            boolean litB = level.getBlockState(b).is(Blocks.SEA_LANTERN);
            if (!litA && !litB && usedUp(level, a) && usedUp(level, b)) {
                joined++;
            } else if (litA && litB) {
                found.add(new ActivePair(a, b, -1, false, i));
            } else if (litA != litB && (usedUp(level, a) || usedUp(level, b))) {
                // Misaligned: one lantern of this pair was used up with the wrong partner while its right partner is still lit. Red box and line.
                found.add(new ActivePair(a, b, -1, true, i));
            }
        }
        int lit = (int) found.stream().filter(p -> !p.misaligned()).count();
        Integer litAtSolve = doneRooms.get(roomKey);
        // All four joined pairs are lanterns again: the puzzle was armed anew (the sim), not Hypixel tearing the room down.
        if (litAtSolve != null && lit >= litAtSolve + BEAMS_TO_SOLVE) {
            doneRooms.remove(roomKey);
        }
        // The fourth joined pair solves the room: the tab list says so only a moment later, and the other lit pairs stay lit.
        if (joined >= BEAMS_TO_SOLVE && doneRooms.putIfAbsent(roomKey, lit) == null) {
            LOGGER.info("[BeamsSolver] solved: {} stays done", roomKey);
        }
        // Not latched on the tab list or map: right after a world change they can still show the last run's answer.
        if (doneRooms.containsKey(roomKey) || com.killer560.hub.cheatutils.SecretAuraFeature.puzzleDone("Creeper Beams")) {
            finish();
            return;
        }
        solved = false;
        com.killer560.hub.util.HighlightSuppression.solving(BeamsSolverConfig.getInstance().isHideOtherHighlights());
        // A pair that is no longer lit is done (or was never lit): free its color for a pair seen later.
        java.util.Set<Integer> live = new java.util.HashSet<>();
        for (ActivePair p : found) {
            live.add(p.candidate());
        }
        assigned.keySet().retainAll(live);
        shownOrder.retainAll(live);
        List<ActivePair> colored = new ArrayList<>(found.size());
        for (ActivePair p : found) {
            colored.add(new ActivePair(p.a(), p.b(), colorFor(p.candidate()), p.misaligned(), p.candidate()));
        }
        activePairs = colored;
        // Look the creeper up only while the first pick is still to make (an entity query, not every tick forever).
        if (!openingUsed && BeamsSolverConfig.getInstance().getShowMode() != BeamsSolverConfig.ShowMode.ALL
                && !colored.isEmpty()) {
            BlockPos c = colored.get(0).a();
            var creepers = level.getEntitiesOfClass(net.minecraft.world.entity.monster.Creeper.class,
                    new AABB(c).inflate(24));
            creeperFeet = creepers.isEmpty() ? null : creepers.get(0).position();
            if (creeperFeet == null && ++creeperMisses >= CREEPER_WAIT_SCANS) openingUsed = true;
        }
        logScan(found);
    }

    /** The room is solved: nothing drawn, and the other highlights come back. */
    private static void finish() {
        solved = true;
        activePairs = new ArrayList<>();
        com.killer560.hub.util.HighlightSuppression.solving(false);
    }

    /** The palette color for a candidate pair: the one it already holds, else the first no other live pair holds. */
    private static int colorFor(int candidate) {
        Integer have = assigned.get(candidate);
        if (have != null) return have;
        java.util.Set<Integer> taken = new java.util.HashSet<>(assigned.values());
        int pick = 0;
        for (int c = 0; c < COLORS.length; c++) {
            if (!taken.contains(c)) {
                pick = c;
                break;
            }
        }
        assigned.put(candidate, pick);
        return pick;
    }

    /**
     * The lit pairs to draw under the Show setting. A pair once shown stays shown until done; a new one is the lit pair nearest
     * {@code eye}. Misaligned (red) pairs are always drawn.
     */
    static List<ActivePair> pairsToDraw(List<ActivePair> pairs, BeamsSolverConfig.ShowMode mode, Vec3 eye) {
        if (mode == BeamsSolverConfig.ShowMode.ALL) return pairs;
        int limit = mode == BeamsSolverConfig.ShowMode.ONE ? 1 : 2;
        List<ActivePair> lit = new ArrayList<>();
        for (ActivePair p : pairs) {
            if (!p.misaligned()) {
                lit.add(p);
            }
        }
        if (!openingUsed && creeperFeet == null) {
            // Waiting for the creeper to load (at most CREEPER_WAIT_SCANS scans): the nearest pair shown now would be replaced by the creeper's pair.
            lit.clear();
        }
        if (!openingUsed) {
            // Until the creeper is found (or given up on) nothing is locked in.
            shownOrder.clear();
        }
        if (!openingUsed && !lit.isEmpty()) {
            ActivePair opening = openingPair(lit, creeperFeet);
            if (opening != null) {
                shownOrder.add(opening.candidate());
            }
            openingUsed = creeperFeet != null;
        }
        while (shownOrder.size() < limit) {
            ActivePair nearest = null;
            double best = Double.MAX_VALUE;
            for (ActivePair p : lit) {
                if (shownOrder.contains(p.candidate())) continue;
                double d = eye == null ? 0 : Math.min(eye.distanceToSqr(Vec3.atCenterOf(p.a())),
                        eye.distanceToSqr(Vec3.atCenterOf(p.b())));
                if (d < best) {
                    best = d;
                    nearest = p;
                }
            }
            if (nearest == null) break;
            shownOrder.add(nearest.candidate());
        }
        List<ActivePair> out = new ArrayList<>();
        for (int i = 0; i < shownOrder.size() && i < limit; i++) {
            for (ActivePair p : lit) {
                if (p.candidate() == shownOrder.get(i)) {
                    out.add(p);
                }
            }
        }
        for (ActivePair p : pairs) {
            if (p.misaligned()) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * The pair One At A Time / Next opens with: the lit pair whose lower lantern is at the creeper's feet and upper lantern about
     * straight above, within {@link #OPENING_REACH} sideways, least distance wins. Null with no creeper or no such pair.
     */
    static ActivePair openingPair(List<ActivePair> lit, Vec3 feet) {
        if (feet == null) return null;
        ActivePair best = null;
        double bestScore = Double.MAX_VALUE;
        for (ActivePair p : lit) {
            double da = sideways(p.a(), feet);
            double db = sideways(p.b(), feet);
            if (da > OPENING_REACH || db > OPENING_REACH) continue;
            if (da + db < bestScore) {
                bestScore = da + db;
                best = p;
            }
        }
        return best;
    }

    private static double sideways(BlockPos pos, Vec3 feet) {
        double dx = pos.getX() + 0.5 - feet.x;
        double dz = pos.getZ() + 0.5 - feet.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** For the testkit: the pairs drawn now, as {a, b, colorIndex} with misaligned ones colorIndex -1. */
    public static List<Object[]> drawnPairsForTest(Vec3 eye) {
        List<Object[]> out = new ArrayList<>();
        for (ActivePair p : pairsToDraw(activePairs, BeamsSolverConfig.getInstance().getShowMode(), eye)) {
            out.add(new Object[]{p.a(), p.b(), p.misaligned() ? -1 : p.colorIndex()});
        }
        return out;
    }

    /** For the testkit: the color (r, g, b) of palette index {@code i}. */
    public static float[] paletteColor(int i) { return COLORS[i].clone(); }

    /** Logging only: one line when the set of lit / misaligned pairs changes. */
    private static void logScan(List<ActivePair> found) {
        StringBuilder key = new StringBuilder();
        int lit = 0;
        int misaligned = 0;
        for (ActivePair pair : found) {
            if (pair.misaligned()) {
                misaligned++;
            } else {
                lit++;
            }
            key.append(pair.misaligned() ? " RED " : " ").append(pair.a().toShortString()).append("<->")
                    .append(pair.b().toShortString()).append(';');
        }
        String k = key.toString();
        if (k.equals(LOG.scanKey)) return;
        boolean first = LOG.scanKey == null;
        LOG.scanKey = k;
        LOGGER.info("[BeamsSolver] {}: litPairs={} misalignedPairs={} of {} candidates:{}",
                first ? "scan" : "solution changed", lit, misaligned, CANDIDATES.size(), k.isEmpty() ? " none" : k);
    }

    /** A lantern that has been connected already turns into prismarine. */
    private static boolean usedUp(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.is(Blocks.PRISMARINE) || state.is(Blocks.PRISMARINE_BRICKS) || state.is(Blocks.DARK_PRISMARINE);
    }

    /** Delegates to {@link PuzzleCoords#real}, which carries the sim's floor shift. */
    private static BlockPos realPos(int x, int y, int z, int[] clayAndRotation) {
        return PuzzleCoords.real(x, y, z, clayAndRotation);
    }

    private static void onWorldRender(LevelRenderContext context) {
        BeamsSolverConfig cfg = BeamsSolverConfig.getInstance();
        if (!cfg.isEnabled() || activePairs.isEmpty()) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || !"Creeper Beams".equals(current.name)) return;
        Minecraft client = Minecraft.getInstance();
        Vec3 eye = client.player == null ? null : client.player.getEyePosition();
        for (ActivePair pair : pairsToDraw(activePairs, cfg.getShowMode(), eye)) {
            float[] color = pair.misaligned() ? new float[]{1.0f, 0.15f, 0.15f} : COLORS[pair.colorIndex()];
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.BEAMS, pair.misaligned() ? 0 : -1, context, new AABB(pair.a()), color[0], color[1], color[2], 2f);
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.BEAMS, pair.misaligned() ? 0 : -1, context, new AABB(pair.b()), color[0], color[1], color[2], 2f);
            if (cfg.isShowTracer() || pair.misaligned()) {
                List<Vec3> line = List.of(
                        new Vec3(pair.a().getX() + 0.5, pair.a().getY() + 0.5, pair.a().getZ() + 0.5),
                        new Vec3(pair.b().getX() + 0.5, pair.b().getY() + 0.5, pair.b().getZ() + 0.5));
                SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.BEAMS, pair.misaligned() ? 0 : -1, context, line, color[0], color[1], color[2], 1f, 2f);
            }
        }
    }
}
