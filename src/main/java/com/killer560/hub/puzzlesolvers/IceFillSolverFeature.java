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
    /** The easy path of the same floors: the one Auto Ice Fill walks, whichever the solver draws. */
    private static final List<Vec3> easyPath = new ArrayList<>();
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

    public static List<Vec3> getAutoPath() { return new ArrayList<>(easyPath); }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("IceFillSolverFeature", com.killer560.hub.util.FeatureBits.register("IceFill Solver tick", () -> IceFillSolverConfig.getInstance().isNeededRaw()), client -> tick(client)));
        SolverEspRender.registerRender("IceFill Solver", () -> IceFillSolverConfig.getInstance().isEnabledRaw(), IceFillSolverFeature::onWorldRender);
    }

    private static IceFillData loadData() {
        return SolverData.load("ice-fill-floors.json", IceFillData.class, new IceFillData(List.of(), List.of(), List.of()),
                "killer560smod-puzzles", "[IceFillSolver]", "floors resource missing - no floor will ever be identified",
                "floors data");
    }

    private static void tick(Minecraft client) { tickInner(client); }

    private static void tickInner(Minecraft client) {
        if (!IceFillSolverConfig.getInstance().isNeeded() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + IceFillSolverConfig.getInstance().isNeeded()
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
            easyPath.clear();
        }
        if (!currentPath.isEmpty() && client.player != null && client.level != null) {
            BlockPos t = feetTile(client.level, client.player.position());
            if (!t.equals(standTile)) {
                standTile = t;
                standSince = client.level.getGameTime();
                standLag = com.killer560.hub.util.ServerLag.mark();
            }
        }
        if ((current == null || !"Ice Fill".equals(current.name)) && !"none".equals(LOG.roomKey)) {
            LOG.room("none", "left Ice Fill: now in " + (current == null ? "no known room" : current.name));
        }
        if (!currentPath.isEmpty() && pathOptimized != IceFillSolverConfig.getInstance().isOptimizedPath()) {
            currentPath.clear();
            easyPath.clear();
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
        easyPath.clear();
        StringBuilder patterns = new StringBuilder(); // logging only: which layout each floor matched
        for (int floorIndex = 0; floorIndex < DATA.identifier().size(); floorIndex++) {
            List<List<Pos>> floorIdentifiers = DATA.identifier().get(floorIndex);
            boolean found = false;
            for (int patternIndex = 0; patternIndex < floorIdentifiers.size(); patternIndex++) {
                List<Pos> pair = floorIdentifiers.get(patternIndex);
                BlockPos mustBeAir = realPos(pair.get(0), clayAndRotation);
                BlockPos mustBeSolid = realPos(pair.get(1), clayAndRotation);
                if (level.getBlockState(mustBeAir).isAir() && !level.getBlockState(mustBeSolid).isAir()) {
                    addPath(DATA.easy(), floorIndex, patternIndex, clayAndRotation, easyPath);
                    if (floorIndex < paths.size() && patternIndex < paths.get(floorIndex).size()) {
                        addPath(paths, floorIndex, patternIndex, clayAndRotation, currentPath);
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
                easyPath.clear();
                return;
            }
        }
        // Keyed: an all-empty path leaves currentPath empty and the scan runs again next tick.
        LOG.scan("solved" + patterns, "solution computed: layouts" + patterns + " -> path of " + currentPath.size()
                + " points, " + (IceFillSolverConfig.getInstance().isOptimizedPath() ? "optimized" : "easy")
                + " path, starts at " + (currentPath.isEmpty() ? "none" : String.format(java.util.Locale.ROOT,
                "%.1f,%.1f,%.1f", currentPath.get(0).x, currentPath.get(0).y, currentPath.get(0).z)));
    }

    private static void addPath(List<List<List<Pos>>> paths, int floor, int pattern, int[] clayAndRotation, List<Vec3> out) {
        if (floor >= paths.size() || pattern >= paths.get(floor).size()) return;
        for (Pos step : paths.get(floor).get(pattern)) {
            BlockPos real = realPos(step, clayAndRotation);
            out.add(new Vec3(real.getX() + 0.5, real.getY() + 0.1, real.getZ() + 0.5));
        }
    }

    /** Delegating to {@link PuzzleCoords#real} - see the note there about the sim's floor shift. */
    private static BlockPos realPos(Pos pos, int[] clayAndRotation) {
        return PuzzleCoords.real(pos.x(), pos.y(), pos.z(), clayAndRotation);
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!IceFillSolverConfig.getInstance().isEnabled() || currentPath.isEmpty()) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || !"Ice Fill".equals(current.name) || PuzzleOver.in("Ice Fill")) return;
        int argb = IceFillSolverConfig.getInstance().getLineColorArgb();
        float a = ((argb >>> 24) & 0xFF) / 255f;
        SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_FILL, context, currentPath,
                ((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f, (argb & 0xFF) / 255f, a <= 0f ? 1f : a, 3f);
    }

    private static void reset() {
        lastRoomEntry = null;
        pendFrom = null;
        standTile = null;
        currentPath.clear();
        easyPath.clear();
        inIceFill = false;
    }


    /** He is in the Ice Fill room (the map says so), set every tick by the solver's tick. */
    private static boolean inIceFill = false;
    private static int blockedWarps = 0;
    /** The tile he stood on when the last let-through warp went; null once it landed (he left that tile) or timed out. */
    private static BlockPos pendFrom = null;
    private static long pendTime = 0L;
    private static long pendLag = 0L;
    /** The tile under his feet and the game tick (and ServerLag mark) he got onto it, kept by the solver's tick. */
    private static BlockPos standTile = null;
    private static long standSince = 0L;
    private static long standLag = 0L;
    private static long lastBlockChatMs = 0L;
    private static String lastVerdict = "none";
    /** A warp with no landing in this long (plus any server stall since) was dropped by the server: clicks go again. */
    private static final int LAND_TICKS = 10;
    /** Hypixel marks the tile a tick after the landing it sends; past this (plus stalls) an unmarked tile no longer holds him. */
    private static final int SETTLE_TICKS = 3;

    /**
     * Etherwarp Protection. A warp onto the ice must land on the next spot of the drawn path; off the line the next spot is the first
     * one still to fill. Hypixel never marks the first tile of floors 2 and 3, so those never count as left to fill. Warps to anything
     * that is not ice go through from off the ice, or once his floor is filled. Right after landing on a tile Hypixel has not marked
     * yet ({@code fresh}) every warp waits, or the server can move him off it before it judges it.
     *
     * @param feet   where he stands
     * @param target the block the etherwarp would land ON, or null when it would fail
     * @return "allow: ..." or "block: ..."
     */
    public static String etherwarpVerdict(Level level, Vec3 feet, BlockPos target, List<Vec3> path, boolean fresh) {
        if (path == null || path.isEmpty()) return "allow: no path known";
        BlockPos here = feetTile(level, feet);
        List<BlockPos> tiles = pathTiles(path);
        int at = indexOf(tiles, here);
        if (fresh && at >= 0 && !isEntry(tiles, at) && isPlainIce(level, here.below())) {
            return "block: the tile under you has not turned to packed ice yet";
        }
        if (target == null) return "allow: the etherwarp has nowhere to land";
        if (leftOnFloor(level, tiles, Integer.MIN_VALUE, here) == 0) return "allow: nothing left to fill";
        BlockPos landing = target.above();
        int onPath = indexOf(tiles, landing);
        if (onPath >= 0 && isUsedIce(level, target) && leftOnFloor(level, tiles, landing.getY(), here) > 0) {
            return "block: " + landing.toShortString() + " is ice you already used";
        }
        if (at >= 0 && at + 1 < tiles.size() && onPath == at + 1) return "allow: the next spot on the path";
        for (int j = at + 1; j < tiles.size(); j++) {
            boolean fill = toFill(level, tiles, j, here);
            if (onPath == j && (fill || isEntry(tiles, j))) return "allow: the next spot on the path";
            if (fill) break;
            if (at >= 0 && isUsedIce(level, tiles.get(j).below())) break;
        }
        if (!isPlainIce(level, target)) {
            boolean onIce = at >= 0 && (isPlainIce(level, here.below()) || isUsedIce(level, here.below()));
            if (!onIce) return "allow: not standing on the ice";
            if (leftOnFloor(level, tiles, here.getY(), here) == 0) return "allow: nothing left to fill on this floor";
        }
        return "block: " + landing.toShortString() + " is not the next spot on the path";
    }

    private static BlockPos feetTile(Level level, Vec3 feet) {
        BlockPos here = BlockPos.containing(feet.x, feet.y + 0.01, feet.z);
        return level.getBlockState(here.below()).isAir() && !level.getBlockState(here.below(2)).isAir() ? here.below() : here;
    }

    private static int indexOf(List<BlockPos> tiles, BlockPos p) {
        int found = -1;
        for (int i = 0; i < tiles.size(); i++) {
            if (sameTile(tiles.get(i), p)) found = i;
        }
        return found;
    }

    /** The first tile of a floor above the first: the first tile at a new, higher height. */
    private static boolean isEntry(List<BlockPos> tiles, int j) {
        for (int i = 0; i < j; i++) {
            if (tiles.get(i).getY() >= tiles.get(j).getY()) return false;
        }
        return j > 0;
    }

    private static boolean toFill(Level level, List<BlockPos> tiles, int j, BlockPos here) {
        BlockPos t = tiles.get(j);
        return !t.equals(here) && !isEntry(tiles, j) && isPlainIce(level, t.below());
    }

    /** Tiles still to fill at height {@code y} (every height for {@link Integer#MIN_VALUE}). */
    private static int leftOnFloor(Level level, List<BlockPos> tiles, int y, BlockPos here) {
        int n = 0;
        for (int j = 0; j < tiles.size(); j++) {
            if ((y == Integer.MIN_VALUE || tiles.get(j).getY() == y) && toFill(level, tiles, j, here)) n++;
        }
        return n;
    }

    private static boolean isPlainIce(Level level, BlockPos pos) {
        return level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.ICE);
    }

    private static boolean isUsedIce(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.is(net.minecraft.world.level.block.Blocks.PACKED_ICE) || state.is(net.minecraft.world.level.block.Blocks.BLUE_ICE);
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
     * (and Left Click Etherwarp); Auto Ice Fill's warps and Auto Routes / Auto Clear are let through. One warp at a time: two reaching
     * Hypixel in one of its ticks are one two-tile move ("Don't move diagonally! Bad!"), so a click waits for the last warp's landing.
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
        BlockPos standing = feetTile(client.level, feet);
        if (pendFrom != null && (!standing.equals(pendFrom)
                || gameTime - pendTime > LAND_TICKS + com.killer560.hub.util.ServerLag.ticksSince(pendLag))) {
            pendFrom = null;
        }
        // Judged on the warp the SERVER will do (its look for this click, the sneak it last heard), not the crosshair's.
        BlockPos aimed = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.resolveTarget(client.level, feet,
                client.player, distance);
        boolean onBlock = client.hitResult != null && client.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK;
        float[] look = com.killer560.hub.util.RightClick.castLook(onBlock, client.player.getYRot(), client.player.getXRot());
        BlockPos target = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.resolveTargetAlong(client.level,
                com.killer560.hub.util.RightClick.heardFeet(client.player), client.player, distance, look[0], look[1],
                client.player.getLastSentInput().shift());
        boolean fresh = standing.equals(standTile)
                && gameTime - standSince < SETTLE_TICKS + com.killer560.hub.util.ServerLag.ticksSince(standLag);
        String verdict = pendFrom != null ? "block: your last warp has not landed yet"
                : etherwarpVerdict(client.level, feet, target, currentPath, fresh);
        if (verdict.startsWith("block") && pendFrom == null && !java.util.Objects.equals(target, aimed)) {
            com.killer560.hub.util.RightClick.askForLook();
            verdict = verdict + " (the server still has last tick's look: it lands on "
                    + (target == null ? "nothing" : target.above().toShortString()) + ", not "
                    + (aimed == null ? "nothing" : aimed.above().toShortString()) + ")";
        }
        lastVerdict = verdict;
        if (!verdict.startsWith("block")) {
            BlockPos lands = target != null ? target : aimed;
            if (lands != null && !verdict.startsWith("allow: no path") && !sameTile(standing, lands.above())) {
                pendFrom = standing;
                pendTime = gameTime;
                pendLag = com.killer560.hub.util.ServerLag.mark();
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
