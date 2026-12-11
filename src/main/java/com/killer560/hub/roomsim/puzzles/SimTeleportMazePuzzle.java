package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Practice arena for the "Teleport Maze" puzzle, playable inside the room sim: seven cells of four pads, only one correct
 * per cell ({@link com.killer560.hub.puzzlesolvers.TeleportMazeSolverFeature}'s own facts, {@link #CELL_COUNT} and
 * {@link #PADS_PER_CELL}). The standalone layout is a short line of walkable platforms and which pad is correct is drawn
 * fresh every {@link #build}; a wrong pad rebuilds the whole arena, harsher than the real room, as practice.
 * Gated on {@link SimState#canAct}; world and player writes run on the server thread, and the teleport moves the SERVER's
 * player as {@code SimAbilities#teleport} does.
 */
public final class SimTeleportMazePuzzle {

    private static final int CELL_COUNT = 7; // real fact
    private static final int PADS_PER_CELL = 4; // real fact
    /** Invented spacing between cells, far enough that no platform touches its neighbor's. */
    private static final int CELL_SPACING = 6;

    /** Pad offsets within a cell, relative to that cell's own entry tile - this file's own invented layout. */
    private static final int[][] PAD_OFFSETS = {{-1, 0, 3}, {1, 0, 3}, {-1, 0, 4}, {1, 0, 4}};

    /** Every (dx, 0, dz) tile that makes up one cell's walkable floor - the entry plus the run up to the pads. */
    private static final int[][] FLOOR_OFFSETS = buildFloorOffsets();

    private static int[][] buildFloorOffsets() {
        List<int[]> out = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = 0; dz <= 4; dz++) {
                out.add(new int[]{dx, 0, dz});
            }
        }
        return out.toArray(new int[0][]);
    }

    /**
     * The real room's own pads, copied verbatim from {@code TeleportMazeSolverFeature.PADS}: 28 cell pads in cell order,
     * four to a cell, then the END pad and the START pad. Room-relative, y=69. Only {@link #bindAt} uses these; the
     * standalone arena keeps its own layout.
     */
    private static final int[][] REAL_PADS = {
            {4, 69, 14}, {10, 69, 14}, {10, 69, 20}, {4, 69, 20},
            {4, 69, 12}, {4, 69, 6}, {10, 69, 6}, {10, 69, 12},
            {12, 69, 28}, {12, 69, 22}, {18, 69, 22}, {18, 69, 28},
            {26, 69, 14}, {20, 69, 20}, {20, 69, 14}, {26, 69, 20},
            {26, 69, 28}, {26, 69, 22}, {20, 69, 28}, {20, 69, 22},
            {10, 69, 22}, {10, 69, 28}, {4, 69, 28}, {4, 69, 22},
            {20, 69, 6}, {20, 69, 12}, {26, 69, 12}, {26, 69, 6},
            {15, 69, 14}, // end
            {15, 69, 12}, // start
    };

    /** Which pad (0-3) is correct for each cell, chosen fresh every {@link #build}. */
    private static volatile int[] correctPad = new int[0];

    /** The cell number {@link #PAD_INDEX} files the START pad under - not a cell, the door into cell one. */
    private static final int ENTRY_CELL = -1;

    /**
     * How far over the block below a maze teleport lands the player. 1.5: {@code TeleportMazeSolverFeature} only treats
     * a position packet as a maze teleport when it lands on {@code y 69.5} (as every real one does) and reads the exit
     * pad from its yaw.
     */
    private static final double LANDING_HEIGHT = 1.5;

    /**
     * Feet-level position -> {cell, padIndex}, rebuilt every {@link #build} and {@link #bindAt}. A pad is indexed at TWO
     * positions: an eyeless end portal frame has a 13/16 collision shape, so a player on it has a {@code blockPosition()}
     * at the frame's own y, while the standalone arena's full-height blocks need {@code above()}.
     */
    private static final Map<BlockPos, int[]> PAD_INDEX = new java.util.concurrent.ConcurrentHashMap<>();

    /**
    /**
     * Every block this session has placed, with what was there before it, for {@link #reset} to put back (the floor
     * replaces the room's own, so setting it to air left a hole). Filled on the server thread by the build's own task.
     */
    private static volatile Map<BlockPos, net.minecraft.world.level.block.state.BlockState> builtBlocks = Map.of();

    /** Anchor for cell {@code c}'s floor/pads: the block one below where the player stands entering that cell. */
    private static volatile BlockPos[] cellAnchor = new BlockPos[0];

    private static volatile int currentCell = 0;
    private static volatile boolean complete = false;
    private static volatile boolean built = false;
    private static volatile BlockPos storedOrigin = null;

    private static boolean registered = false;

    private SimTeleportMazePuzzle() {
    }

    /** Registers the progress-polling tick hook. */
    public static void register() {
        if (registered) return;
        registered = true;
        ClientTickEvents.START_CLIENT_TICK.register(
                FeatureGuard.start("SimTeleportMazePuzzle.tick", SimTeleportMazePuzzle::tick));
    }

    /** Clears any previous arena and builds a fresh one, with fresh random correct pads, at {@code origin}. */
    public static void build(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client) || origin == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        clearBlocks(client);
        storedOrigin = origin;
        boundAnchor = null;   // standalone arena
        BlockPos anchor = origin.below();

        BlockPos[] anchors = new BlockPos[CELL_COUNT + 1]; // +1: the final landing spot past the last cell
        for (int c = 0; c <= CELL_COUNT; c++) {
            anchors[c] = anchor.offset(0, 0, c * CELL_SPACING);
        }
        cellAnchor = anchors;

        int[] chosen = new int[CELL_COUNT];
        for (int c = 0; c < CELL_COUNT; c++) {
            chosen[c] = ThreadLocalRandom.current().nextInt(PADS_PER_CELL);
        }
        correctPad = chosen;

        PAD_INDEX.clear();
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> painted = new HashMap<>();
        for (int c = 0; c <= CELL_COUNT; c++) {
            BlockPos cellAnchorPos = anchors[c];
            for (int[] off : FLOOR_OFFSETS) {
                BlockPos pos = cellAnchorPos.offset(off[0], off[1], off[2]).immutable();
                painted.put(pos, Blocks.SMOOTH_STONE.defaultBlockState());
            }
            if (c == CELL_COUNT) {
                // The landing platform past the last cell has no pads to choose - just a marker to stand on.
                BlockPos endMarker = cellAnchorPos.offset(0, 0, 1).immutable();
                painted.put(endMarker, Blocks.EMERALD_BLOCK.defaultBlockState());
                continue;
            }
            for (int p = 0; p < PADS_PER_CELL; p++) {
                int[] off = PAD_OFFSETS[p];
                BlockPos padPos = cellAnchorPos.offset(off[0], off[1], off[2]).immutable();
                painted.put(padPos, Blocks.GOLD_BLOCK.defaultBlockState());
                PAD_INDEX.put(padPos.above(), new int[]{c, p});
            }
        }
        currentCell = 0;
        complete = false;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            Map<BlockPos, net.minecraft.world.level.block.state.BlockState> prior = new HashMap<>();
            for (Map.Entry<BlockPos, net.minecraft.world.level.block.state.BlockState> e : painted.entrySet()) {
                prior.put(e.getKey(), level.getBlockState(e.getKey()));
                level.setBlockAndUpdate(e.getKey(), e.getValue());
            }
            builtBlocks = prior;
        });
        built = true;
        ModChat.send("Sim", ModChat.text("Teleport Maze built - find the right pad, "),
                ModChat.value(CELL_COUNT + " cells"), ModChat.text(" to cross."));
    }

    /**
     * Arms this puzzle on a real captured Teleport Maze room, using its own end-portal-frame pads (all 30 of
     * {@link #REAL_PADS} match at database rotation 0). Nothing is placed; which pad of a cell is correct is drawn fresh
     * as in {@link #build}. A correct pad teleports to the CENTER of the next chamber (the midpoint of its four corner
     * pads), since landing on a pad would be read as a choice. Server thread only; called from {@code SimBuilder}'s
     * post-build block.
     *
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(net.minecraft.server.level.ServerLevel level,
                                 com.killer560.hub.roomsim.SimRoomPuzzles.Placement p) {
        List<int[]> rels = List.of(REAL_PADS);
        com.killer560.hub.roomsim.SimRoomPuzzles.Anchor anchor =
                com.killer560.hub.roomsim.SimRoomPuzzles.bestAnchor(level, p, rels,
                        com.killer560.hub.roomsim.SimRoomPuzzles.is(Blocks.END_PORTAL_FRAME),
                        new int[]{0}, 24);
        if (anchor == null) return false;
        // In-memory only, NOT clearBlocks(): that queues air writes at the previous arena's positions, inside the room just pasted.
        builtBlocks = Map.of();
        // The chamber centers, one per cell, plus the end pad as the final landing spot, worked out from the pads themselves.
        BlockPos[] anchors = new BlockPos[CELL_COUNT + 1];
        PAD_INDEX.clear();
        for (int c = 0; c < CELL_COUNT; c++) {
            int sx = 0;
            int sz = 0;
            int y = 0;
            for (int i = 0; i < PADS_PER_CELL; i++) {
                int[] rel = REAL_PADS[c * PADS_PER_CELL + i];
                BlockPos pad = anchor.world(rel);
                sx += pad.getX();
                sz += pad.getZ();
                y = pad.getY();
                indexPad(pad, c, i);
            }
            // The pads sit in the chamber floor, so cellAnchor (which every landing adds one to) is the block below the
            // walking level, as in build(). floorDiv, not /: the grid is anchored at -185, so plain division would drift a block.
            anchors[c] = new BlockPos(Math.floorDiv(sx, PADS_PER_CELL), y - 1,
                    Math.floorDiv(sz, PADS_PER_CELL));
        }
        anchors[CELL_COUNT] = anchor.world(REAL_PADS[28]).below();   // the end pad
        cellAnchor = anchors;
        // The start pad is the way in: the seven chambers are sealed (iron bars and a stone brick wall at relative
        // (12,69,13)), so the start pad at (15,69,12) must be indexed too, not only the 28 choice pads.
        indexPad(anchor.world(REAL_PADS[29]), ENTRY_CELL, 0);
        BlockPos[] pads = new BlockPos[REAL_PADS.length];
        BOUND_INDEX.clear();
        for (int i = 0; i < REAL_PADS.length; i++) {
            pads[i] = anchor.world(REAL_PADS[i]).immutable();
            BOUND_INDEX.put(pads[i], i);
            BOUND_INDEX.put(pads[i].above().immutable(), i);
        }
        boundPads = pads;
        bindCentre(level, anchor);
        drawLinks();
        LOCKS.clear();
        int[] chosen = new int[CELL_COUNT];
        for (int c = 0; c < CELL_COUNT; c++) {
            chosen[c] = ThreadLocalRandom.current().nextInt(PADS_PER_CELL);
        }
        correctPad = chosen;
        storedOrigin = anchor.world(REAL_PADS[29]);   // the start pad
        boundAnchor = anchor;
        currentCell = 0;
        complete = false;
        built = true;
        return true;
    }

    /** Non-null while this puzzle is bound to a real room rather than to a standalone arena. */
    private static volatile com.killer560.hub.roomsim.SimRoomPuzzles.Anchor boundAnchor = null;

    //
    // Every pad is one end of a two-way link to a pad in a DIFFERENT chamber, the start pad links to one of them and exactly
    // one pad leads to the end; nothing fails. On every maze teleport Hypixel turns the player to face the exit pad, which
    // TeleportMazeSolverFeature reads by crossing those look rays, so the sim does the same.

    private static final int START = 29;
    private static final int END = 28;

    /** World position of each of the 30 pads, indexed like {@link #REAL_PADS}. */
    private static volatile BlockPos[] boundPads = new BlockPos[0];
    /** Pad id -> the pad it sends you to. The exit pad maps to {@link #END}. */
    private static volatile int[] link = new int[0];
    /** The one pad that leads to the end. */
    private static volatile int exitPad = -1;
    /** Feet position -> pad id, at both heights a player can stand at on one (see {@link #PAD_INDEX}). */
    private static final Map<BlockPos, Integer> BOUND_INDEX = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * Per player in the bound maze (co-op): {pad he was just put on, inert until he has stepped off it;
     * ticks before a pad can fire again - the server moves him a tick or two after the client asks}. Cleared with
     * the maze, so it holds at most one entry per party member.
     */
    private static final Map<UUID, int[]> LOCKS = new java.util.concurrent.ConcurrentHashMap<>();

    private static int chamberOf(int pad) { return pad < END ? pad / PADS_PER_CELL : -1; }

    /**
     * Draws a fresh pairing: the start linked to one chamber pad, one exit pad to the center, every other pad linked two-way
     * to a pad in another chamber, laid as ONE chain through all fourteen diagonals. See {@link TeleportMazeLinks}.
     */
    private static void drawLinks() {
        TeleportMazeLinks.Maze maze = TeleportMazeLinks.draw(ThreadLocalRandom.current(), REAL_PADS);
        int[] l = maze.link();
        link = l;
        exitPad = maze.exitPad();
        List<Integer> route = routeToCentre(l);
        List<Integer> diagonal = TeleportMazeLinks.diagonalWalk(l, REAL_PADS);
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim teleport maze: {} closed loop(s); following diagonals reaches the center in {} pad(s)",
                TeleportMazeLinks.loops(l, REAL_PADS), diagonal == null ? "never" : String.valueOf(diagonal.size()));
        if (route != null) {
            logRoute(route);
        }
    }

    /**
     * The pads stepped on, in order, from the start pad to the CENTER (the end pad), or null if there is no way. Walks what
     * the player does: walk to any pad of the chamber (a chamber's four pads share one floor), step on one, land where its
     * link says.
     */
    private static List<Integer> routeToCentre(int[] l) {
        // Search over the pad he is standing next to; the "chamber" of START is the entrance (-1 here).
        int[] cameFrom = new int[30];
        java.util.Arrays.fill(cameFrom, -2);
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        // Standing in the entrance: the only pad there is START itself.
        cameFrom[START] = -1;
        q.add(START);
        while (!q.isEmpty()) {
            int stepped = q.poll();
            int landed = l[stepped];
            if (landed < 0) continue;
            if (landed == END) {
                List<Integer> out = new ArrayList<>();
                for (int p = stepped; p >= 0; p = cameFrom[p]) {
                    out.add(0, p);
                }
                return out;
            }
            // From the landing he can walk to any OTHER pad of that chamber; the landing pad is inert until he steps off it.
            int c = landed == START ? -1 : chamberOf(landed);
            List<Integer> next = new ArrayList<>();
            if (c < 0) {
                next.add(START);
            } else {
                for (int i = 0; i < PADS_PER_CELL; i++) {
                    next.add(c * PADS_PER_CELL + i);
                }
            }
            for (int n : next) {
                if (cameFrom[n] == -2) {
                    cameFrom[n] = stepped;
                    q.add(n);
                }
            }
        }
        return null;
    }

    private static void logRoute(List<Integer> route) {
        StringBuilder sb = new StringBuilder();
        for (int pad : route) {
            int[] rel = REAL_PADS[pad];
            sb.append(sb.isEmpty() ? "" : " -> ")
                    .append(pad == START ? "start" : "chamber " + chamberOf(pad))
                    .append(" (").append(rel[0]).append(',').append(rel[2]).append(')');
        }
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim teleport maze: exit pad is relative ({},{}) in chamber {}; shortest way to the center is {} "
                        + "pad(s): {} -> center", REAL_PADS[exitPad][0], REAL_PADS[exitPad][2],
                chamberOf(exitPad), route.size(), sb);
    }

    // ---------------------------------------------------------------- the center: its chest and its way out

    /** Database-relative interior of the center chamber (walls at x 11/19 and z 13/21), from its floor at 68 to four blocks of air. */
    private static final int[] CENTRE_REL_MIN = {12, 68, 14};
    private static final int[] CENTRE_REL_MAX = {18, 73, 20};
    /** The reward chest, on the center chamber's floor three blocks in from the end pad; the capture holds none, so the sim places one. */
    private static final int[] REWARD_CHEST_REL = {15, 69, 17};

    /** Feet block the center's pad sends him back to; null until bound. */
    private static volatile BlockPos returnSpot = null;
    private static volatile BlockPos rewardChest = null;
    /** The chest marked as not a secret; it outlives a reset (the chest stays standing), so only forget unmarks it. */
    private static volatile BlockPos markedChest = null;
    private static volatile BlockPos centreMin = null;
    private static volatile BlockPos centreMax = null;
    private static volatile long lastRefusalMs = 0L;

    /** Where the center's pad sends him, for Auto Teleport Maze's finish; null when no maze is bound. */
    public static BlockPos returnSpot() { return returnSpot; }

    /**
     * The block the player is put on when the Interactive Map takes him into this room: {@code AutoClearUtils}' "Teleport
     * Maze" spot, relative {@code (15, 68, -2)}, one above. If it cannot be stood on (a single loaded room has nothing past
     * its doorway) the doorway floor a step further in is used, and the start pad last.
     */
    private static BlockPos findReturnSpot(ServerLevel level, com.killer560.hub.roomsim.SimRoomPuzzles.Anchor anchor) {
        int[] entry = com.killer560.hub.dungeon.SimHost.get().roomOverride("Teleport Maze");
        int ex = entry == null ? 15 : entry[0];
        int ey = entry == null ? 68 : entry[1];
        int ez = entry == null ? -2 : entry[2];
        int[] feetOffsets = {1, 0, 2, -1, 3};
        for (int dz = 0; dz <= 3; dz++) {
            for (int dy : feetOffsets) {
                BlockPos feet = anchor.world(ex, ey + dy, ez + dz);
                if (!level.getBlockState(feet.below()).isAir()
                        && level.getBlockState(feet).isAir()
                        && level.getBlockState(feet.above()).isAir()) {
                    return feet.immutable();
                }
            }
        }
        return anchor.world(REAL_PADS[START]).above().immutable();
    }

    /** Server thread, from {@link #bindAt}: the way out, the chamber's bounds and the reward chest. */
    private static void bindCentre(ServerLevel level, com.killer560.hub.roomsim.SimRoomPuzzles.Anchor anchor) {
        returnSpot = findReturnSpot(level, anchor);
        BlockPos a = anchor.world(CENTRE_REL_MIN);
        BlockPos b = anchor.world(CENTRE_REL_MAX);
        centreMin = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()),
                Math.min(a.getZ(), b.getZ()));
        centreMax = new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()),
                Math.max(a.getZ(), b.getZ()));
        BlockPos chest = anchor.world(REWARD_CHEST_REL).immutable();
        if (level.getBlockState(chest).isAir() || level.getBlockState(chest).is(Blocks.CHEST)) {
            level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            rewardChest = chest;
            com.killer560.hub.roomsim.SimMimic.markPuzzleReward(chest);
            markedChest = chest;
        } else {
            rewardChest = null;
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").warn(
                    "Sim teleport maze: no air for the reward chest at {} - holds {}", chest,
                    level.getBlockState(chest));
        }
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim teleport maze: reward chest at {}, the center's pad returns to {}", rewardChest, returnSpot);
    }

    private static boolean insideCentre(BlockPos feet) {
        BlockPos lo = centreMin;
        BlockPos hi = centreMax;
        return lo != null && hi != null
                && feet.getX() >= lo.getX() && feet.getX() <= hi.getX()
                && feet.getY() >= lo.getY() && feet.getY() <= hi.getY()
                && feet.getZ() >= lo.getZ() && feet.getZ() <= hi.getZ();
    }

    /**
     * Refuses the reward chest to anyone not standing in the center chamber: its walls are iron bars and a click reaches
     * through them. FAIL sends no packet, so the chest neither opens nor counts; both sides check. Registered ahead of
     * {@code SimMimic}, which counts any chest click as a secret.
     */
    public static void registerChestGuard() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            BlockPos chest = rewardChest;
            if (chest == null || !SimState.isActive() || !chest.equals(hit.getBlockPos())) {
                return net.minecraft.world.InteractionResult.PASS;
            }
            if (chestRefuse > 0 && level.isClientSide()) { // testkit (mazeleft-1202): the server answers late
                chestRefuse--;
                return net.minecraft.world.InteractionResult.FAIL;
            }
            if (insideCentre(player.blockPosition())) return net.minecraft.world.InteractionResult.PASS;
            if (level.isClientSide()) {
                long now = System.currentTimeMillis();
                if (now - lastRefusalMs > 1000L) {
                    lastRefusalMs = now;
                    ModChat.send("Sim", ModChat.bad("The maze's chest opens only from inside the middle room."));
                }
            }
            return net.minecraft.world.InteractionResult.FAIL;
        });
    }

    /** Pad ticking for the bound room. */
    /** Test hook: the next this-many steps onto the way-out pad do nothing, as on Hypixel when it needs a step off and back on. */
    public static volatile int endPadIgnore = 0;
    /** testkit (mazeleft-1202): the next this-many client clicks on the reward chest are refused, as on a slow server. */
    public static volatile int chestRefuse = 0;

    private static void tickBound(Minecraft client) {
        tickBound(client, client.player.getUUID(), client.player.blockPosition(), client.player.getYRot());
        // Every co-op guest walks the same maze with his own landing lock; the host's server moves him.
        for (com.killer560.hub.roomsim.SimCoop.Spot g : com.killer560.hub.roomsim.SimCoop.guestSpots()) {
            tickBound(client, g.uuid(), BlockPos.containing(g.x(), g.y(), g.z()), Float.NaN);
        }
    }

    private static void tickBound(Minecraft client, UUID who, BlockPos feet, float curYaw) {
        int[] lock = LOCKS.computeIfAbsent(who, k -> new int[]{-1, 0});
        if (lock[1] > 0) {
            lock[1]--;
            return;
        }
        Integer pad = BOUND_INDEX.get(feet);
        if (pad == null) {
            lock[0] = -1;   // stepped off: the pad he landed on works again
            return;
        }
        if (pad == lock[0] || link.length == 0) return;
        if (pad == END) {
            // The center's pad is the way out: landing on it from the exit pad locks it like any other landing, so it fires once he has stepped off and back on.
            BlockPos back = returnSpot;
            if (endPadIgnore > 0) {
                endPadIgnore--;
                lock[0] = END;
                return;
            }
            if (back != null) {
                lock[0] = END;
                lock[1] = 5;
                teleport(client, who, back.getX() + 0.5, back.getY(), back.getZ() + 0.5, curYaw);
            }
            return;
        }
        int dest = link[pad];
        if (dest < 0) return;
        BlockPos to = boundPads[dest];
        lock[0] = dest;
        lock[1] = 5;
        if (dest == END && !complete) {
            complete = true;
            ModChat.send("Sim", ModChat.good("Teleport Maze crossed!"));
        }
        // Face the exit pad, the way Hypixel turns you on every maze teleport.
        BlockPos exit = exitPad >= 0 ? boundPads[exitPad] : to;
        double dx = exit.getX() + 0.5 - (to.getX() + 0.5);
        double dz = exit.getZ() + 0.5 - (to.getZ() + 0.5);
        float yaw = (dx == 0 && dz == 0) ? curYaw
                : (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90f;
        // x.5 / pad y + 0.5 / z.5: the shape TeleportMazeSolverFeature accepts as a maze teleport.
        teleport(client, who, to.getX() + 0.5, to.getY() + 0.5, to.getZ() + 0.5, yaw);
    }

    /** True once the last cell's correct pad has sent the player to the final landing spot. */
    public static boolean isComplete() { return complete; }

    /** Clears the arena and its bookkeeping. Safe with nothing built. */
    /** Drops this puzzle's bookkeeping WITHOUT touching the world, for a floor about to be rebuilt (held positions are absolute). */
    public static void forget() {
        builtBlocks = Map.of();
        cellAnchor = new BlockPos[0];
        correctPad = new int[0];
        PAD_INDEX.clear();
        currentCell = 0;
        complete = false;
        built = false;
        storedOrigin = null;
        boundAnchor = null;
        BlockPos marked = markedChest;
        if (marked != null) {
            com.killer560.hub.roomsim.SimMimic.unmarkPuzzleReward(marked);
            markedChest = null;
        }
        clearBound();
    }

    private static void clearBound() {
        returnSpot = null;
        rewardChest = null;
        centreMin = null;
        centreMax = null;
        boundPads = new BlockPos[0];
        link = new int[0];
        exitPad = -1;
        BOUND_INDEX.clear();
        LOCKS.clear();
    }

    public static void reset() {
        Minecraft client = Minecraft.getInstance();
        clearBlocks(client);
        cellAnchor = new BlockPos[0];
        correctPad = new int[0];
        PAD_INDEX.clear();
        currentCell = 0;
        complete = false;
        built = false;
        boundAnchor = null;
        clearBound();
    }

    private static void clearBlocks(Minecraft client) {
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> old = builtBlocks;
        builtBlocks = Map.of();
        if (old.isEmpty() || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (Map.Entry<BlockPos, net.minecraft.world.level.block.state.BlockState> e : old.entrySet()) {
                level.setBlockAndUpdate(e.getKey(), e.getValue());
            }
        });
    }

    private static void tick(Minecraft client) {
        if (!SimState.canAct(client) || !built) return;
        if (boundAnchor != null) {
            // Not stopped by completion: the center's pad is the way back out.
            tickBound(client);
            return;
        }
        if (complete) return;
        BlockPos feet = client.player.blockPosition();
        int[] hit = PAD_INDEX.get(feet);
        if (hit == null) return;
        int cell = hit[0];
        int padIndex = hit[1];
        if (cell == ENTRY_CELL) {
            // The start pad is the door, not a choice: it puts him in chamber one and stays indexed for coming back out.
            if (currentCell == 0 && cellAnchor.length > 0 && cellAnchor[0] != null) {
                BlockPos landing = cellAnchor[0];
                teleport(client, landing.getX() + 0.5, landing.getY() + LANDING_HEIGHT, landing.getZ() + 0.5);
                ModChat.send("Sim", ModChat.text("Into the maze - "),
                        ModChat.dim("cell 1 of " + CELL_COUNT + ", one of the four pads is the way on."));
            }
            return;
        }
        if (cell != currentCell) {
            // Only reachable by standing on a pad from a cell the player has no business being on yet/again.
            failAndRebuild(client);
            return;
        }
        // Remove immediately so standing still on the pad cannot re-fire; both of its keys go (see PAD_INDEX).
        forgetPad(feet, cell, padIndex);
        if (padIndex == correctPad[cell]) {
            advanceToNextCell(client);
        } else {
            failAndRebuild(client);
        }
    }

    /** Indexes one pad at both feet positions a player standing on it can have - see {@link #PAD_INDEX}. */
    private static void indexPad(BlockPos pad, int cell, int padIndex) {
        PAD_INDEX.put(pad.immutable(), new int[]{cell, padIndex});
        PAD_INDEX.put(pad.above().immutable(), new int[]{cell, padIndex});
    }

    /** Drops every key that pointed at the pad the player has just stood on. */
    private static void forgetPad(BlockPos feet, int cell, int padIndex) {
        for (BlockPos candidate : new BlockPos[]{feet, feet.above(), feet.below()}) {
            int[] hit = PAD_INDEX.get(candidate);
            if (hit != null && hit[0] == cell && hit[1] == padIndex) {
                PAD_INDEX.remove(candidate);
            }
        }
    }

    private static void advanceToNextCell(Minecraft client) {
        int next = currentCell + 1;
        currentCell = next;
        BlockPos landing = cellAnchor[next];
        teleport(client, landing.getX() + 0.5, landing.getY() + LANDING_HEIGHT, landing.getZ() + 0.5);
        if (next >= CELL_COUNT) {
            complete = true;
            ModChat.send("Sim", ModChat.good("Teleport Maze crossed!"));
        } else {
            ModChat.send("Sim", ModChat.text("Correct pad - cell " + (next + 1) + "."));
        }
    }

    private static void failAndRebuild(Minecraft client) {
        // Tells Architect's First Draft a puzzle failed, with the room name as well as the puzzle name (see SimRoomState).
        SimPuzzles.reportFail("Teleport Maze", "Teleport Maze");
        ModChat.send("Sim", ModChat.bad("Wrong pad - resetting the maze."));
        com.killer560.hub.roomsim.SimRoomPuzzles.Anchor bound = boundAnchor;
        if (bound != null) {
            // Bound to a real room: the pads are re-drawn in place and the player put back on the start pad (build() would paste the standalone arena inside the room).
            rearmBound(client, bound);
            return;
        }
        BlockPos origin = storedOrigin;
        if (origin != null) {
            client.execute(() -> build(client, origin));
        }
    }

    /** Fresh correct pads and back to the start, for a maze bound to a real captured room. */
    private static void rearmBound(Minecraft client, com.killer560.hub.roomsim.SimRoomPuzzles.Anchor bound) {
        PAD_INDEX.clear();
        for (int c = 0; c < CELL_COUNT; c++) {
            for (int i = 0; i < PADS_PER_CELL; i++) {
                indexPad(bound.world(REAL_PADS[c * PADS_PER_CELL + i]), c, i);
            }
        }
        // The door back in, same as bindAt - without it a reset leaves him on a start pad that does nothing.
        indexPad(bound.world(REAL_PADS[29]), ENTRY_CELL, 0);
        int[] chosen = new int[CELL_COUNT];
        for (int c = 0; c < CELL_COUNT; c++) {
            chosen[c] = ThreadLocalRandom.current().nextInt(PADS_PER_CELL);
        }
        correctPad = chosen;
        currentCell = 0;
        complete = false;
        BlockPos start = bound.world(REAL_PADS[29]);
        teleport(client, start.getX() + 0.5, start.getY() + LANDING_HEIGHT, start.getZ() + 0.5);
    }

    /** Server-authoritative teleport, same shape as {@code SimAbilities#teleport}: moves the SERVER's player, relative set empty so yaw/pitch are kept. */
    private static void teleport(Minecraft client, double x, double y, double z) {
        teleport(client, x, y, z, client.player.getYRot());
    }

    private static void teleport(Minecraft client, double x, double y, double z, float yaw) {
        teleport(client, client.player.getUUID(), x, y, z, yaw);
    }

    /** Moves player {@code uuid} (his or a co-op guest's) on the server; a NaN yaw keeps that player's own. */
    private static void teleport(Minecraft client, UUID uuid, double x, double y, double z, float yaw) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            if (sp == null) return;
            // level() rather than serverLevel(): ServerPlayer has no serverLevel() accessor in 26.1.2.
            sp.teleportTo((ServerLevel) sp.level(), x, y, z, Set.<Relative>of(),
                    Float.isNaN(yaw) ? sp.getYRot() : yaw, sp.getXRot(), false);
        });
    }
}
