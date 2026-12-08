package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Ice Fill solver. Each of 3 floors has several ice layouts, identified by two fixed relative positions; the matching layout's bundled
 * path ({@code ice-fill-floors.json}, easy or hard per {@link IceFillSolverConfig#isOptimizedPath()}) is drawn as one line. Only draws.
 */
public final class IceFillSolverFeature {

    private record Pos(int x, int y, int z) {
    }

    private record IceFillData(List<List<List<Pos>>> identifier, List<List<List<Pos>>> easy,
                                List<List<List<Pos>>> hard) {
    }

    private static final IceFillData DATA = loadData();
    private static final List<Vec3> currentPath = new ArrayList<>();
    private static RoomEntry lastRoomEntry = null;
    /** The Alternate Path setting the drawn path was built with: flipping it in the room redraws instead of keeping the old line. */
    private static boolean pathOptimized = false;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzles");
    /** Logging only: last room state and last scan failure logged, so lines are written on CHANGE, never per tick. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[IceFillSolver]");
    private static String noPathLogKey = null;

    private IceFillSolverFeature() {
    }

    /** Copy of the drawn path (block center x/z, floor y + 0.1) - for AutoPuzzles. Empty until all 3 floors scan. */
    public static List<Vec3> getCurrentPath() { return new ArrayList<>(currentPath); }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("IceFillSolverFeature", com.killer560.hub.util.FeatureBits.register("IceFill Solver tick", () -> IceFillSolverConfig.getInstance().isEnabledRaw()), client -> tick(client)));
        SolverEspRender.registerRender("IceFill Solver", () -> IceFillSolverConfig.getInstance().isEnabledRaw(), IceFillSolverFeature::onWorldRender);
    }

    private static IceFillData loadData() {
        return SolverData.load("ice-fill-floors.json", IceFillData.class, new IceFillData(List.of(), List.of(), List.of()),
                "killer560smod-puzzles", "[IceFillSolver]", "floors resource missing - no floor will ever be identified",
                "floors data");
    }

    private static void tick(Minecraft client) { tickInner(client); }

    private static void tickInner(Minecraft client) {
        if (!IceFillSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + IceFillSolverConfig.getInstance().isEnabled()
                        + " inDungeon=" + DungeonState.isInDungeon() + " inBoss=" + DungeonModel.isInBoss()
                        + " - path cleared");
            }
            reset();
            return;
        }
        RoomEntry current = DungeonModel.currentRoomEntry();
        inIceFill = current != null && "Ice Fill".equals(current.name);
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            currentPath.clear();
        }
        if ((current == null || !"Ice Fill".equals(current.name)) && !"none".equals(LOG.roomKey)) {
            LOG.room("none", "left Ice Fill: now in " + (current == null ? "no known room" : current.name));
        }
        if (!currentPath.isEmpty() && pathOptimized != IceFillSolverConfig.getInstance().isOptimizedPath()) {
            currentPath.clear();
        }
        if (current == null || !"Ice Fill".equals(current.name) || !currentPath.isEmpty()) return;
        int[] clayAndRotation = DungeonModel.currentRoomClayAndRotation();
        Level level = client.level;
        if (clayAndRotation == null || level == null) {
            LOG.room("wait", "in Ice Fill but not scanning: clay/rotation known=" + (clayAndRotation != null)
                    + " level=" + (level != null) + " - waiting for the map to resolve the room");
            return;
        }
        String roomKey = "room " + clayAndRotation[0] + "," + clayAndRotation[1] + " rot " + clayAndRotation[2];
        if (!roomKey.equals(LOG.roomKey)) {
            LOG.room(roomKey, "Ice Fill detected: clay=" + clayAndRotation[0] + "," + clayAndRotation[1]
                    + " rotation=" + clayAndRotation[2] + " floors=" + DATA.identifier().size()
                    + " optimizedPath=" + IceFillSolverConfig.getInstance().isOptimizedPath());
        }
        scanFloors(level, clayAndRotation);
    }

    private static void scanFloors(Level level, int[] clayAndRotation) {
        List<List<List<Pos>>> paths = IceFillSolverConfig.getInstance().isOptimizedPath() ? DATA.hard() : DATA.easy();
        pathOptimized = IceFillSolverConfig.getInstance().isOptimizedPath();
        StringBuilder patterns = new StringBuilder(); // logging only: which layout each floor matched
        for (int floorIndex = 0; floorIndex < DATA.identifier().size(); floorIndex++) {
            List<List<Pos>> floorIdentifiers = DATA.identifier().get(floorIndex);
            boolean found = false;
            for (int patternIndex = 0; patternIndex < floorIdentifiers.size(); patternIndex++) {
                List<Pos> pair = floorIdentifiers.get(patternIndex);
                BlockPos mustBeAir = realPos(pair.get(0), clayAndRotation);
                BlockPos mustBeSolid = realPos(pair.get(1), clayAndRotation);
                if (level.getBlockState(mustBeAir).isAir() && !level.getBlockState(mustBeSolid).isAir()) {
                    if (floorIndex < paths.size() && patternIndex < paths.get(floorIndex).size()) {
                        for (Pos step : paths.get(floorIndex).get(patternIndex)) {
                            BlockPos real = realPos(step, clayAndRotation);
                            currentPath.add(new Vec3(real.getX() + 0.5, real.getY() + 0.1, real.getZ() + 0.5));
                        }
                    } else {
                        String noPathKey = floorIndex + ":" + patternIndex;
                        if (!noPathKey.equals(noPathLogKey)) {
                            noPathLogKey = noPathKey;
                            LOGGER.warn("[IceFillSolver] floor {} matched layout {} but the bundled path list has no"
                                    + " entry for it - that floor draws no line", floorIndex + 1, patternIndex);
                        }
                    }
                    patterns.append(' ').append(floorIndex + 1).append('=').append(patternIndex);
                    found = true;
                    break;
                }
            }
            if (!found) {
                // Retry the whole scan next tick rather than draw a path missing a floor.
                LOG.scan("miss " + floorIndex, "scan failed: floor " + (floorIndex + 1) + " matched none of its "
                        + floorIdentifiers.size() + " layouts (floors matched so far:" + patterns
                        + ") - ice not spawned/loaded yet or wrong clay/rotation; retrying every tick");
                currentPath.clear();
                return;
            }
        }
        // Keyed: an all-empty path leaves currentPath empty and the scan runs again next tick.
        LOG.scan("solved" + patterns, "solution computed: layouts" + patterns + " -> path of " + currentPath.size()
                + " points, " + (IceFillSolverConfig.getInstance().isOptimizedPath() ? "optimized" : "easy")
                + " path, starts at " + (currentPath.isEmpty() ? "none" : String.format(java.util.Locale.ROOT,
                "%.1f,%.1f,%.1f", currentPath.get(0).x, currentPath.get(0).y, currentPath.get(0).z)));
    }

    /** Delegating to {@link PuzzleCoords#real} - see the note there about the sim's floor shift. */
    private static BlockPos realPos(Pos pos, int[] clayAndRotation) {
        return PuzzleCoords.real(pos.x(), pos.y(), pos.z(), clayAndRotation);
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!IceFillSolverConfig.getInstance().isEnabled() || currentPath.isEmpty()) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || !"Ice Fill".equals(current.name)) return;
        int argb = IceFillSolverConfig.getInstance().getLineColorArgb();
        float a = ((argb >>> 24) & 0xFF) / 255f;
        SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_FILL, context, currentPath,
                ((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f, (argb & 0xFF) / 255f, a <= 0f ? 1f : a, 3f);
    }

    private static void reset() {
        lastRoomEntry = null;
        pendFeet = null;
        currentPath.clear();
        inIceFill = false;
    }


    /** He is in the Ice Fill room (the map says so), set every tick by the solver's tick. */
    private static boolean inIceFill = false;
    private static int blockedWarps = 0;
    private static Vec3 pendFeet = null;
    private static Vec3 pendFrom = null;
    private static long pendTime = 0L;
    private static long lastBlockChatMs = 0L;
    private static String lastVerdict = "none";

    /**
     * Etherwarp Protection: the tile under his feet decides. Plain ICE (not registered yet) blocks every warp; packed or blue ice allows a warp
     * onto the next tile of the drawn path (or the next tile still to fill), or onto ANY touching unused ice tile from which the exit can still be
     * reached (his own route); a used tile is never allowed. Anything not ice allows everything. With no path, nothing is refused.
     *
     * @param feet   where he stands
     * @param target the block the etherwarp would land ON, or null when it would fail
     * @return "allow: ..." or "block: ..."
     */
    public static String etherwarpVerdict(Level level, Vec3 feet, BlockPos target, List<Vec3> path) {
        var ice = net.minecraft.world.level.block.Blocks.ICE;
        BlockPos here = BlockPos.containing(feet.x, feet.y + 0.01, feet.z);
        var under = level.getBlockState(here.below());
        if (under.isAir() && !level.getBlockState(here.below(2)).isAir()) {
            here = here.below();
            under = level.getBlockState(here.below());
        }
        if (under.is(ice)) {
            return "block: the tile under you has not turned to packed ice yet";
        }
        if (!under.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                && !under.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)) {
            return "allow: not standing on the ice";
        }
        if (path == null || path.isEmpty()) return "allow: no path known";
        if (target == null) return "allow: the etherwarp has nowhere to land";
        List<BlockPos> tiles = pathTiles(path);
        BlockPos landing = target.above();
        var landUnder = level.getBlockState(landing.below());
        if (landUnder.is(net.minecraft.world.level.block.Blocks.PACKED_ICE) || landUnder.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)) {
            return "block: " + landing.toShortString() + " is ice you already used";
        }
        int at = -1;
        for (int i = 0; i < tiles.size(); i++) {
            BlockPos t = tiles.get(i);
            if (t.getX() == here.getX() && t.getZ() == here.getZ() && Math.abs(t.getY() - here.getY()) <= 1) {
                at = i;
            }
        }
        if (at >= 0) {
            if (at + 1 < tiles.size() && sameTile(tiles.get(at + 1), landing)) return "allow: the next spot on the path";
            for (int j = at + 1; j < tiles.size(); j++) {
                if (level.getBlockState(tiles.get(j).below()).is(ice)) {
                    if (sameTile(tiles.get(j), landing)) return "allow: the next tile still to fill";
                    break;
                }
            }
        }
        if (landing.getY() == here.getY() && Math.abs(landing.getX() - here.getX()) + Math.abs(landing.getZ() - here.getZ()) == 1
                && landUnder.is(ice)) {
            BlockPos exit = null;
            for (int i = tiles.size() - 1; i >= 0 && exit == null; i--) {
                if (tiles.get(i).getY() == here.getY()) exit = tiles.get(i);
            }
            if (exit == null || reachesExit(level, landing, exit)) return "allow: a touching unused tile, the exit is still reachable";
            return "block: " + landing.toShortString() + " cuts you off from the exit";
        }
        return at < 0 ? "block: you are on packed ice off the path"
                : "block: " + landing.toShortString() + " is not the next spot on the path";
    }

    /** True when unused ice tiles (one level, four directions, at most 400 looked at) lead from {@code start} to {@code exit} or a tile touching it. */
    private static boolean reachesExit(Level level, BlockPos start, BlockPos exit) {
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        java.util.HashSet<BlockPos> seen = new java.util.HashSet<>();
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && seen.size() <= 400) {
            BlockPos p = queue.poll();
            if (Math.abs(p.getX() - exit.getX()) + Math.abs(p.getZ() - exit.getZ()) <= 1) return true;
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos n = p.relative(d);
                if (level.getBlockState(n.below()).is(net.minecraft.world.level.block.Blocks.ICE) && seen.add(n)) queue.add(n);
            }
        }
        return seen.size() > 400;
    }

    private static boolean sameTile(BlockPos tile, BlockPos landing) {
        return tile.getX() == landing.getX() && tile.getZ() == landing.getZ() && Math.abs(tile.getY() - landing.getY()) <= 1;
    }

    /** The path as the blocks his feet pass through, in order: each straight run filled in, repeats dropped. */
    static List<BlockPos> pathTiles(List<Vec3> path) {
        List<BlockPos> out = new ArrayList<>();
        for (int i = 0; i < path.size(); i++) {
            Vec3 p1 = path.get(i);
            if (i + 1 < path.size()) {
                Vec3 p2 = path.get(i + 1);
                double dx = p2.x - p1.x;
                double dy = p2.y - p1.y;
                double dz = p2.z - p1.z;
                int steps = (int) Math.max(1, Math.round(Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)))));
                for (int s = 0; s < steps; s++) {
                    double r = (double) s / steps;
                    addTile(out, BlockPos.containing(p1.x + dx * r, p1.y + dy * r, p1.z + dz * r));
                }
            } else {
                addTile(out, BlockPos.containing(p1));
            }
        }
        return out;
    }

    private static void addTile(List<BlockPos> out, BlockPos p) {
        if (out.isEmpty() || !out.get(out.size() - 1).equals(p)) {
            out.add(p);
        }
    }

    /**
     * From {@code IceFillEtherwarpMixin} at the start of vanilla's right click: true to drop it (nothing is sent). Only his own right click
     * (and Left Click Etherwarp); Auto Ice Fill's warps and Auto Routes / Auto Clear are let through.
     */
    public static boolean shouldBlockRightClick(Minecraft client) {
        IceFillSolverConfig cfg = IceFillSolverConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isEtherwarpProtection() || !inIceFill || client.player == null
                || client.level == null || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            return false;
        }
        if (Activities.isRunning("autoroutes") || Activities.isRunning("autoclear")) {
            return false;
        }
        double distance = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.etherwarpDistance(client.player);
        if (distance <= 0) return false;
        Vec3 feet = client.player.position();
        long gameTime = client.level.getGameTime();
        // A warp let through earlier is not landed yet: the clicks after it (the same tick too) are judged from where it will put him.
        if (pendFeet != null && (!feet.equals(pendFrom) || gameTime - pendTime > 5)) pendFeet = null;
        Vec3 judgeFeet = pendFeet != null ? pendFeet : feet;
        // Judged on the warp the SERVER will do (the look and sneak it last heard), not the crosshair's. A refused click is retried next tick by vanilla.
        BlockPos aimed = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.resolveTarget(client.level, judgeFeet,
                client.player, distance);
        float[] heard = com.killer560.hub.util.RightClick.heardLook();
        boolean heardSneak = client.player.getLastSentInput().shift();
        BlockPos target = heard == null ? aimed
                : com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.resolveTargetAlong(client.level,
                pendFeet != null ? pendFeet : com.killer560.hub.util.RightClick.heardFeet(client.player), client.player, distance, heard[0], heard[1],
                heardSneak);
        String verdict = etherwarpVerdict(client.level, judgeFeet, target, currentPath);
        if (verdict.startsWith("block") && !java.util.Objects.equals(target, aimed)) {
            verdict = verdict + " (the server still has last tick's look: it lands on "
                    + (target == null ? "nothing" : target.above().toShortString()) + ", not "
                    + (aimed == null ? "nothing" : aimed.above().toShortString()) + ")";
        }
        lastVerdict = verdict;
        if (!verdict.startsWith("block")) {
            if (target != null && !verdict.startsWith("allow: not") && !verdict.startsWith("allow: no")) {
                pendFeet = Vec3.atBottomCenterOf(target.above());
                pendFrom = feet;
                pendTime = gameTime;
            }
            return false;
        }
        blockedWarps++;
        long now = System.currentTimeMillis();
        if (now - lastBlockChatMs > 2000L) {
            lastBlockChatMs = now;
            com.killer560.hub.util.ModChat.log("Ice Fill Solver", com.killer560.hub.util.ModChat.text("Etherwarp blocked: "),
                    com.killer560.hub.util.ModChat.dim(verdict.substring(7) + " (" + blockedWarps + " blocked so far)."));
        }
        return true;
    }

    /** For the testkit: warps Etherwarp Protection has dropped, and its last verdict. */
    public static int blockedWarps() { return blockedWarps; }

    public static String lastVerdict() { return lastVerdict; }
}
