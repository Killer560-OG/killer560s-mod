package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.EntityPos;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.SessionRecorderSink;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Ice Path (silverfish) solver. The 17x17 board is read every tick at room-relative y=67 (non-air = wall). When the silverfish comes to
 * rest on a new cell, or the board changes, a BFS over "slide until blocked" moves finds the shortest push sequence to the exit. With Auto
 * Ice Path on, a sequence of more pushes is taken where it takes less time ({@link #quickest}).
 * The silverfish is read where the server has it, not where it is drawn, and Hypixel sends its place only every third tick: on its way to the
 * next stop it is taken to rest there the tick its speed brings it there. Drawn as a green line with the next stop outlined red. Never hits
 * the silverfish.
 */
public final class IcePathSolverFeature {

    private static final String ROOM = "Ice Path";
    private static final int BOARD_SIZE = 17;
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final long NEVER = Long.MIN_VALUE / 2;
    /** Blocks a slide crosses per tick. */
    public static final double SLIDE_SPEED = 0.4;
    /** Ticks without a move after which a silverfish that never reached the stop it was taken to rest at rests where it was heard last. */
    private static final int LOST_TICKS = 6;

    private static final boolean[][] board = new boolean[BOARD_SIZE][BOARD_SIZE];
    private static int[] silverfishCell = null;
    private static List<Vec3> path = new ArrayList<>();
    /** Render cache: the line (path shifted to block tops) for the {@code path} list it was built from. */
    private static List<Vec3> linePath = null;
    private static List<Vec3> line = new ArrayList<>();
    private static Silverfish silverfish = null;
    private static Vec3 lastPos = Vec3.ZERO;
    /** Where it rests: the middle of the stop it was on its way to, else where it was heard last. */
    private static Vec3 rest = Vec3.ZERO;
    /** Client tick of its last move, the one it came to rest at, and the one of the last {@link #scanNow}. */
    private static long movedAt = NEVER;
    private static long restedAt = NEVER;
    private static long scannedAt = NEVER;
    private static boolean moving = false;
    private static RoomEntry lastRoomEntry = null;
    /**
     * The board has changed since the path was last solved. Kept across ticks: a tick that finds no silverfish returns before solving,
     * so a change seen then would otherwise be lost.
     */
    private static boolean boardDirty = false;

    private IcePathSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("IcePathSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("IcePath Solver tick", () -> IcePathSolverConfig.getInstance().isNeededRaw()), IcePathSolverFeature::tick));
        SolverEspRender.registerRender("IcePath Solver", () -> IcePathSolverConfig.getInstance().isEnabledRaw(), IcePathSolverFeature::onWorldRender);
    }

    /** Real block positions (corner vectors, y=66) of the solution, starting at the silverfish's cell. */
    public static List<Vec3> getPath() { return Collections.unmodifiableList(path); }

    public static Silverfish getSilverfish() { return silverfish; }

    public static boolean isSilverfishMoving() { return moving; }

    /** Client tick the silverfish came to rest, or will by its speed; far in the past for one never seen to move. */
    public static long restsAt() { return moving ? movedAt + restTicks() : restedAt; }

    /** Hide Silverfish: the tracked silverfish and what rides or stands on it (the TNT) are not drawn while its hitbox is, render only (the entity stays for every scan). */
    public static boolean shouldHideEntity(net.minecraft.world.entity.Entity entity) {
        Silverfish fish = silverfish;
        if (fish == null || entity == null || entity != fish && !isRider(entity, fish)) return false;
        IcePathSolverConfig cfg = IcePathSolverConfig.getInstance();
        return cfg.isEnabled() && cfg.isShowHitbox() && cfg.isHideSilverfish();
    }

    /** What the server puts on the silverfish's head (the TNT): a passenger, or a stand/display/block entity standing on it. */
    private static boolean isRider(net.minecraft.world.entity.Entity e, Silverfish fish) {
        if (e.getVehicle() == fish) return true;
        if (!(e instanceof net.minecraft.world.entity.decoration.ArmorStand || e instanceof net.minecraft.world.entity.Display
                || e instanceof net.minecraft.world.entity.item.FallingBlockEntity || e instanceof net.minecraft.world.entity.item.PrimedTnt)) return false;
        double dy = e.getY() - fish.getY();
        return dy > -1.0 && dy < 2.5 && Math.abs(e.getX() - fish.getX()) < 0.8 && Math.abs(e.getZ() - fish.getZ()) < 0.8;
    }

    private static void tick(Minecraft client) {
        if (scannedAt != SessionRecorderSink.tick()) tickInner(client);
    }

    /** Auto Ice Path, at the start of its tick: what arrived since the last one counts now, not at this tick's end. */
    public static void scanNow(Minecraft client) {
        scannedAt = SessionRecorderSink.tick();
        tickInner(client);
    }

    /** The middle of a stop of the path, on its ice. */
    private static Vec3 middle(int stop) { return path.get(stop).add(0.5, 1, 0.5); }

    private static double flat(Vec3 a, Vec3 b) { return Math.hypot(a.x - b.x, a.z - b.z); }

    /** Whether {@code p} is on the straight line from {@code a} to {@code b}. */
    private static boolean between(Vec3 a, Vec3 p, Vec3 b) { return flat(a, p) + flat(p, b) < flat(a, b) + 0.05; }

    /** On its way to the stop the path says comes next. */
    private static boolean onTheWay() { return path.size() > 1 && between(middle(0), lastPos, middle(1)); }

    /** Ticks from its last heard move to rest: what is left to the next stop, or four anywhere else, where a late packet looks the same. */
    private static int restTicks() {
        return onTheWay() ? (int) Math.ceil((flat(lastPos, middle(1)) - 0.05) / SLIDE_SPEED) : 4;
    }

    /** One line per reason, per room, so a solver that draws nothing says why. */
    private static String lastSaid = null;

    private static void sayOnce(String why) {
        if (why.equals(lastSaid)) return;
        lastSaid = why;
        com.killer560.hub.util.ModLog.get("killer560smod-puzzles").info("[IcePathSolver] {}", why);
    }

    /** Logging only: the room this solver last said it was solving ("none" outside), so entry/exit log once. */
    private static String roomLogKey = "none";

    private static int countWalls() {
        int walls = 0;
        for (boolean[] row : board) {
            for (boolean cellIsWall : row) {
                if (cellIsWall) {
                    walls++;
                }
            }
        }
        return walls;
    }

    private static void tickInner(Minecraft client) {
        if (!IcePathSolverConfig.getInstance().isNeeded() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()
                || client.level == null) {
            if (!"none".equals(roomLogKey)) {
                roomLogKey = "none";
                lastSaid = null;
                sayOnce("solver idle: enabled=" + IcePathSolverConfig.getInstance().isNeeded() + " inDungeon="
                        + DungeonState.isInDungeon() + " inBoss=" + DungeonModel.isInBoss() + " level="
                        + (client.level != null) + " - path cleared");
            }
            if (lastRoomEntry != null) {
                reset();
            }
            lastRoomEntry = null;
            return;
        }
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            reset();
        }
        if (current == null || !ROOM.equals(current.name)) {
            if (!"none".equals(roomLogKey)) {
                roomLogKey = "none";
                lastSaid = null;
                sayOnce("left Ice Path: now in " + (current == null ? "no known room" : current.name));
            }
            return;
        }
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (cr == null) {
            sayOnce("the room is Ice Path but its clay corner / rotation is not resolved, so there is nothing"
                    + " to measure the board against");
            return;
        }
        String roomKey = "room " + cr[0] + "," + cr[1] + " rot " + cr[2];
        if (!roomKey.equals(roomLogKey)) {
            roomLogKey = roomKey;
            lastSaid = null;
            sayOnce("Ice Path detected: clay=" + cr[0] + "," + cr[1] + " rotation=" + cr[2]);
        }
        Level level = client.level;
        if (updateBoard(level, cr)) {
            boardDirty = true;
            com.killer560.hub.util.ModLog.get("killer560smod-puzzles").info(
                    "[IcePathSolver] board changed: {} wall cell(s) of 289 at relative y 67 - will re-solve when the"
                            + " silverfish is at rest", countWalls());
        }

        // 20, not 16: the board's far corners sit exactly 8 from this center, on the edge of a 16-wide box.
        AABB searchBox = AABB.ofSize(Vec3.atCenterOf(PuzzleCoords.real(15, 66, 16, cr)), 20.0, 20.0, 20.0);
        List<Silverfish> found = level.getEntitiesOfClass(Silverfish.class, searchBox, e -> !e.isRemoved());
        if (found.isEmpty()) {
            silverfish = null;
            sayOnce("no silverfish in the 20-block box around " + PuzzleCoords.real(15, 66, 16, cr)
                    + " - the room is identified but the puzzle's own entity is not there");
            return;
        }
        Silverfish fish = found.get(0);
        long now = SessionRecorderSink.tick();
        Vec3 pos = EntityPos.server(fish);
        if (fish != silverfish) {
            lastPos = rest = pos; // at rest until it is seen to move
            movedAt = restedAt = NEVER;
            moving = false;
            com.killer560.hub.util.ModLog.get("killer560smod-puzzles").info(
                    "[IcePathSolver] silverfish found: id={} at {} ({} in the search box)", fish.getId(),
                    fish.blockPosition().toShortString(), found.size());
        }
        silverfish = fish;
        boolean wasMoving = moving;
        if (pos.distanceToSqr(lastPos) > 0.0001) {
            moving |= !between(lastPos, pos, rest); // what is still heard of the way to where it rests is no new slide
            lastPos = pos;
            movedAt = now;
        }
        if (moving && now >= restsAt()) {
            rest = onTheWay() ? middle(1) : pos;
            restedAt = now;
            moving = false; // until it moves again: from here on the path leads to another stop
        } else if (!moving && now - movedAt > LOST_TICKS) {
            rest = pos;
        }
        BlockPos at = BlockPos.containing(rest);
        if (moving != wasMoving) {
            com.killer560.hub.util.ModLog.get("killer560smod-puzzles").info("[IcePathSolver] silverfish {} at {}",
                    moving ? "started sliding" : "came to rest", at.toShortString());
        }

        if (!moving) {
            BlockPos rel = PuzzleCoords.relative(at, cr);
            int[] cell = {24 - rel.getZ(), 23 - rel.getX()};
            if (cell[0] < 0 || cell[0] >= BOARD_SIZE || cell[1] < 0 || cell[1] >= BOARD_SIZE) {
                sayOnce("the silverfish is at room-relative " + rel + ", which is row " + cell[0] + " col "
                        + cell[1] + " - off a 17x17 board, so there is nothing to solve from");
                return;
            }
            if (silverfishCell == null || silverfishCell[0] != cell[0] || silverfishCell[1] != cell[1] || boardDirty) {
                silverfishCell = cell;
                boardDirty = false;
                solve(cr);
            }
        }
    }

    private static boolean updateBoard(Level level, int[] cr) {
        boolean changed = false;
        for (int row = 0; row < BOARD_SIZE; row++) {
            for (int col = 0; col < BOARD_SIZE; col++) {
                boolean isBlock = !level.getBlockState(PuzzleCoords.real(23 - col, 67, 24 - row, cr)).isAir();
                if (board[row][col] != isBlock) {
                    board[row][col] = isBlock;
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static void solve(int[] cr) {
        int[] start = silverfishCell;
        if (start == null) return;
        Set<Integer> seen = new HashSet<>();
        ArrayDeque<List<int[]>> queue = new ArrayDeque<>();
        List<int[]> first = new ArrayList<>();
        first.add(start);
        queue.add(first);
        seen.add(start[0] * BOARD_SIZE + start[1]);
        while (!queue.isEmpty()) {
            List<int[]> current = queue.removeFirst();
            int[] pos = current.get(current.size() - 1);
            if (atExit(pos[0], pos[1])) {
                if (com.killer560.hub.autopuzzles.PuzzleHooks.autoPlays.test(ROOM)) {
                    current = quickest(current, com.killer560.hub.util.AttackCooldown.sameMobTicks(Minecraft.getInstance()));
                }
                List<Vec3> real = new ArrayList<>();
                for (int[] step : current) {
                    BlockPos b = PuzzleCoords.real(23 - step[1], 66, 24 - step[0], cr);
                    real.add(new Vec3(b.getX(), b.getY(), b.getZ()));
                }
                path = real;
                sayOnce("solved: " + current.size() + " stop(s) from row " + start[0] + " col " + start[1]
                        + " to the exit");
                return;
            }
            for (int[] d : DIRECTIONS) {
                int[] next = slide(pos, d);
                if (seen.add(next[0] * BOARD_SIZE + next[1])) {
                    List<int[]> newPath = new ArrayList<>(current);
                    newPath.add(next);
                    queue.add(newPath);
                }
            }
        }
        // The reference keeps the previous path when no solution exists.
        sayOnce("no route from row " + start[0] + " col " + start[1] + " to the exit - the board read "
                + countWalls() + " wall(s) at relative y 67. A board that reads 0 or 289 is not being read at all.");
    }

    private static boolean atExit(int row, int col) { return row == 0 && col >= 7 && col <= 9; }

    /** Where a push from {@code from} toward {@code d} comes to rest. */
    private static int[] slide(int[] from, int[] d) {
        int row = from[0];
        int col = from[1];
        while (row + d[0] >= 0 && row + d[0] < BOARD_SIZE && col + d[1] >= 0 && col + d[1] < BOARD_SIZE && !board[row + d[0]][col + d[1]]) {
            row += d[0];
            col += d[1];
        }
        return new int[]{row, col};
    }

    /**
     * Ticks a push takes: the slide, and no next hit inside the cooldown; the last one the slide and the few ticks until
     * Hypixel takes the silverfish away.
     */
    private static int pushTicks(int[] a, int[] b, int cooldown) {
        int slide = (int) Math.ceil((Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]) - 0.05) / SLIDE_SPEED);
        return atExit(b[0], b[1]) ? slide + 4 : Math.max(cooldown, slide) + 1;
    }

    /** The push sequence of the least time, or {@code fewest} when none is quicker than it. */
    private static List<int[]> quickest(List<int[]> fewest, int cooldown) {
        int bound = 0;
        for (int i = 1; i < fewest.size(); i++) bound += pushTicks(fewest.get(i - 1), fewest.get(i), cooldown);
        record Way(int ticks, List<int[]> stops) {}
        java.util.PriorityQueue<Way> open = new java.util.PriorityQueue<>(java.util.Comparator.comparingInt(Way::ticks));
        open.add(new Way(0, List.of(fewest.get(0))));
        boolean[] done = new boolean[BOARD_SIZE * BOARD_SIZE];
        while (!open.isEmpty() && open.peek().ticks < bound) {
            Way way = open.remove();
            int[] pos = way.stops.get(way.stops.size() - 1);
            if (atExit(pos[0], pos[1])) return way.stops;
            if (done[pos[0] * BOARD_SIZE + pos[1]]) continue;
            done[pos[0] * BOARD_SIZE + pos[1]] = true;
            for (int[] d : DIRECTIONS) {
                int[] next = slide(pos, d);
                if (next[0] == pos[0] && next[1] == pos[1]) continue;
                List<int[]> stops = new ArrayList<>(way.stops);
                stops.add(next);
                open.add(new Way(way.ticks + pushTicks(pos, next, cooldown), stops));
            }
        }
        return fewest;
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!IcePathSolverConfig.getInstance().isEnabled()) return;
        Silverfish fish = silverfish;
        if (fish != null && !fish.isRemoved() && IcePathSolverConfig.getInstance().isShowHitbox()) {
            float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
            int c = com.killer560.hub.gui.ThemeAccent.accent(0xFFFF8A1F);
            net.minecraft.world.phys.AABB box = fish.getBoundingBox().move(fish.getPosition(partial).subtract(fish.position()));
            float r = (c >> 16 & 0xFF) / 255f, g = (c >> 8 & 0xFF) / 255f, b = (c & 0xFF) / 255f;
            IcePathSolverConfig.HitboxStyle style = IcePathSolverConfig.getInstance().getHitboxStyle();
            if (style.fills()) {
                SolverEspRender.renderFilledBox(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_PATH, 2, context, box, r, g, b, 0.35f);
            }
            if (style.outlines()) {
                SolverEspRender.renderOutlineBox(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_PATH, 2, context, box, r, g, b, 1f, 2f);
            }
        }
        List<Vec3> points = path;
        if (points.isEmpty()) return;
        if (points != linePath) {
            List<Vec3> built = new ArrayList<>(points.size());
            for (Vec3 p : points) {
                built.add(p.add(0.5, 1.0, 0.5));
            }
            line = built;
            linePath = points;
        }
        List<Vec3> drawn = line;
        if (fish != null && !fish.isRemoved()) {
            float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
            Vec3 fp = fish.getPosition(partial);
            if (fp.x != clipX || fp.z != clipZ || line != clipSrc) {
                clipX = fp.x;
                clipZ = fp.z;
                clipSrc = line;
                clipped = clipAhead(line, fp.x, fp.z);
            }
            drawn = clipped;
        }
        SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_PATH, 0, context, drawn, 0.33f, 1.0f, 0.33f, 1f, 3f);
        if (IcePathSolverConfig.getInstance().isShowNextBox() && points.size() > 2) {
            Vec3 next = points.get(1);
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_PATH, 1, context, new AABB(next.x, next.y, next.z, next.x + 1, next.y + 1, next.z + 1),
                    1.0f, 0.33f, 0.33f, 2f);
        }
    }

    private static double clipX, clipZ;
    private static List<Vec3> clipSrc, clipped = List.of();

    /**
     * The line from the point nearest (x, z) on it to its end, so the part already passed is not drawn. Earlier segments win ties; a
     * fish more than {@code 0.75} blocks off the line (pushed, or the path is being replanned) leaves the whole line.
     */
    public static List<Vec3> clipAhead(List<Vec3> pts, double x, double z) {
        int best = -1;
        double bestD = 0.75 * 0.75, bestT = 0;
        for (int i = 0; i + 1 < pts.size(); i++) {
            Vec3 a = pts.get(i), b = pts.get(i + 1);
            double dx = b.x - a.x, dz = b.z - a.z, len = dx * dx + dz * dz;
            double t = len < 1e-9 ? 0 : Math.max(0, Math.min(1, ((x - a.x) * dx + (z - a.z) * dz) / len));
            double ex = a.x + dx * t - x, ez = a.z + dz * t - z, d = ex * ex + ez * ez;
            if (d < bestD) {
                bestD = d;
                best = i;
                bestT = t;
            }
        }
        if (best < 0) return pts;
        Vec3 a = pts.get(best), b = pts.get(best + 1);
        List<Vec3> out = new ArrayList<>(pts.size() - best);
        if (bestT < 1) out.add(new Vec3(a.x + (b.x - a.x) * bestT, a.y, a.z + (b.z - a.z) * bestT));
        for (int i = best + 1; i < pts.size(); i++) out.add(pts.get(i));
        return out;
    }

    private static void reset() {
        for (boolean[] row : board) {
            java.util.Arrays.fill(row, false);
        }
        silverfishCell = null;
        path = new ArrayList<>();
        silverfish = null;
        lastPos = rest = Vec3.ZERO;
        movedAt = restedAt = NEVER;
        moving = false;
        boardDirty = false;
    }
}
