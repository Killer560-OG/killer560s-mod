package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.compat.McEntities;
import com.killer560.hub.roomsim.SimRoomPuzzles;
import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The Hypixel "Ice Path" puzzle, playable inside the room sim: a silverfish on a 17x17 sheet of ice, shoved one slide at
 * a time until it leaves through the gap in the far wall. The rules are {@code IcePathSolverFeature}'s: a cell is a WALL
 * when the block at room-relative {@code (23 - col, 67, 24 - row)} is not air, the fish sits on the ice a block lower, a
 * shove slides it until the next cell is a wall or the board ends ({@link #slide}), and it is solved when it rests on row
 * {@value #EXIT_ROW}, columns {@value #EXIT_COL_MIN} to {@value #EXIT_COL_MAX}.
 *
 * <p>A bound room is identified by its border ring ({@link #bindAt}) and nothing is written to it: the maze, ice and exit
 * are already in the capture, so arming only reads the board and spawns the fish. Only the standalone arena writes
 * blocks, and {@link #reset} takes exactly those away.
 *
 * <p>A punch is judged on the server ({@link #onPunched}), where {@link AttackEntityCallback} returns {@link InteractionResult#FAIL}, so the
 * fish is shoved and never hurt. An arrow against the resting fish is picked up by {@link #pollForArrow}. The direction is snapped to the
 * nearest of the four board directions against the world offsets of the board's neighbors, so it holds at every rotation.
 *
 * <p>There is no failure state, so no {@link SimPuzzles#reportFail}. Gated on {@link SimState#canAct}; world and fish
 * writes run on the server thread.
 */
public final class SimIcePathPuzzle {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** {@code IcePathSolverFeature.BOARD_SIZE}. */
    private static final int BOARD_SIZE = 17;

    /** The row the silverfish has to reach, and the columns of the gap in that row's wall. */
    private static final int EXIT_ROW = 0;
    private static final int EXIT_COL_MIN = 7;
    private static final int EXIT_COL_MAX = 9;

    /** The ice the silverfish slides on, and the layer the maze walls stand in. The solver's two y values. */
    private static final int ICE_Y = 66;
    private static final int WALL_Y = 67;

    /** Room-relative x/z of the board's center cell, which a standalone arena is anchored on. */
    private static final int CENTRE_X = 15;
    private static final int CENTRE_Z = 16;

    /** {@code IcePathSolverFeature.DIRECTIONS}, as {row, col} steps. */
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Blocks a slide crosses per tick, as on Hypixel. */
    private static final double SLIDE_SPEED = 0.4;

    /**
     * The 16 interior wall cells of the real Ice Path, as {row, col}, verified against a live room: the capture carries one
     * extra wall at {@code (15,16)} that leaves 26 cells unable to reach the exit. The player enters from row 16, as
     * {@code IcePathSolverFeature} indexes it, and {@link #bindAt} conforms a bound room to this list.
     */
    private static final int[][] WALLS = {
            {0, 5}, {1, 1}, {2, 4}, {2, 12}, {3, 0}, {3, 16}, {9, 15}, {10, 1},
            {10, 10}, {10, 15}, {11, 2}, {11, 11}, {15, 6}, {15, 10}, {16, 2}, {16, 13},
    };

    /**
     * Where the silverfish starts (ten shoves to the exit on the corrected board). Checked rather than trusted: a board
     * that has drifted falls back to {@link #furthestSolvable}.
     */
    private static final int[] SPAWN = {15, 15};

    /** The board as the solver reads it - true is a wall. Empty until built or bound. */
    private static volatile boolean[][] board = null;

    /** Non-null while bound to a real captured room. Mutually exclusive with {@link #standaloneCentre}. */
    private static volatile SimRoomPuzzles.Anchor boundAnchor = null;

    /** The world block that room-relative {@code (15, 66, 16)} sits at, for a standalone arena. */
    private static volatile BlockPos standaloneCentre = null;

    /** Blocks this class PLACED, for a standalone arena's {@link #reset} to take away again. */
    private static volatile List<BlockPos> placedBlocks = List.of();

    private static volatile UUID fishId = null;

    /**
     * The cell this arm started the silverfish on, so a lost one can be put back even before it has moved. A missing fish
     * is only acted on when the player is close enough that it would certainly be loaded ({@code level.getEntity} only
     * sees tracked sections).
     */
    private static volatile int[] startCell = null;

    /** Within this distance of the fish's cell, a fish that is not found really is missing. */
    private static final double RESPAWN_RANGE = 24.0;
    /** Ticks between respawn attempts when the level refuses one, so a refusal is not retried every tick. */
    private static volatile int respawnCooldown = 0;

    /** The cell the silverfish is resting on, as {row, col}. */
    private static volatile int[] cell = null;

    /** Where a shove is carrying it, as {row, col}; null while it is at rest. */
    private static volatile int[] targetCell = null;

    private static volatile boolean complete = false;

    /** Ticks the silverfish stands at the exit before it is taken away and the chest unlocks, and what is left of them. */
    private static final int EXIT_STAY = 3;
    private static volatile int exitIn = 0;

    private static boolean registered = false;

    private SimIcePathPuzzle() {
    }

    /** Registers the slide tick and the punch hook. */
    public static void register() {
        if (registered) return;
        registered = true;
        ClientTickEvents.START_CLIENT_TICK.register(
                FeatureGuard.start("SimIcePathPuzzle.tick", SimIcePathPuzzle::tick));
        // The client copy must PASS so the attack packet goes out; the server's shoves it and returns FAIL, so it is never hurt.
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!isOurFish(entity) || level.isClientSide()) return InteractionResult.PASS;
            if (player instanceof ServerPlayer sp) onPunched(sp);
            return InteractionResult.FAIL;
        });
        // The reward chest, opened on the SERVER from the use-on packet (Water Board's and Boulder's the same way).
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            BlockPos chest = rewardChest;
            if (level.isClientSide() || chest == null || !SimState.isActive()
                    || !chest.equals(hitResult.getBlockPos())) {
                return InteractionResult.PASS;
            }
            if (!complete) {
                // Hypixel keeps it locked until the silverfish is taken away.
                if (player instanceof ServerPlayer sp) {
                    sp.sendSystemMessage(Component.literal(com.killer560.hub.util.ChestWindows.LOCKED_LINE)
                            .withStyle(net.minecraft.ChatFormatting.RED));
                }
                return InteractionResult.FAIL;
            }
            if (!rewardOpened) {
                rewardOpened = true;
                LOGGER.info("Sim ice path: reward chest {} opened", chest);
            }
            return InteractionResult.PASS;
        });
    }

    /**
     * The reward chest, in the alcove past the exit gap (row -1, columns 7-9): on board row -4 of the center column (room-relative 15, 67, 28),
     * where Hypixel puts it, or the first other row with floor under it and air at the wall layer. Placed on the solve, removed by a reset,
     * dropped by {@link #forget}. Not a secret ({@code SimMimic.markPuzzleReward}).
     */
    private static volatile BlockPos rewardChest = null;
    private static volatile boolean rewardOpened = false;

    /** Where the sim put the reward chest, or null before the solve. */
    public static BlockPos rewardChestPos() { return rewardChest; }

    /** True once the reward chest was opened (a use-on it reached the server). */
    public static boolean isRewardChestOpened() { return rewardOpened; }

    private static void placeRewardChest(ServerLevel level) {
        if (rewardChest != null) return;
        for (int row : new int[]{-4, -2, -3, -5, -6}) {
            BlockPos floor = iceOf(row, 8);
            BlockPos spot = wallOf(row, 8);
            if (floor == null || spot == null) return;
            if (!level.getBlockState(floor).isAir() && level.getBlockState(spot).isAir()) {
                level.setBlockAndUpdate(spot, Blocks.CHEST.defaultBlockState());
                rewardChest = spot.immutable();
                rewardOpened = false;
                com.killer560.hub.roomsim.SimMimic.markPuzzleReward(rewardChest);
                LOGGER.info("Sim ice path: reward chest at {} (board row {}, column 8)", spot, row);
                return;
            }
        }
        LOGGER.warn("Sim ice path: no air with floor under it behind the exit gap - no reward chest placed");
    }

    private static boolean isOurFish(Entity entity) {
        UUID id = fishId;
        return id != null && entity != null && id.equals(entity.getUUID());
    }

    /** Clears any previous arena and builds a fresh Ice Path centered on {@code origin}, with the real room's maze and the same rules as a bound room. */
    public static void build(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client) || origin == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        clearPlaced(client);
        despawnFish(client);
        forget();
        standaloneCentre = origin.immutable();

        boolean[][] built = new boolean[BOARD_SIZE][BOARD_SIZE];
        for (int[] wall : WALLS) {
            built[wall[0]][wall[1]] = true;
        }
        board = built;

        List<BlockPos> ice = new ArrayList<>(BOARD_SIZE * BOARD_SIZE);
        // A SET, because the ring loop below reaches each corner from two sides.
        Set<BlockPos> stone = new LinkedHashSet<>();
        for (int row = 0; row < BOARD_SIZE; row++) {
            for (int col = 0; col < BOARD_SIZE; col++) {
                ice.add(iceOf(row, col));
                if (built[row][col]) {
                    stone.add(wallOf(row, col));
                }
            }
        }
        // The border ring, corners included so the arena reads as a closed box, minus the solver's three exit columns.
        for (int i = -1; i <= BOARD_SIZE; i++) {
            for (int[] rc : new int[][]{{-1, i}, {BOARD_SIZE, i}, {i, -1}, {i, BOARD_SIZE}}) {
                if (rc[0] == -1 && rc[1] >= EXIT_COL_MIN && rc[1] <= EXIT_COL_MAX) continue;
                stone.add(wallOf(rc[0], rc[1]));
            }
        }
        int[] start = chooseStart(built);
        if (start == null) {
            // Cannot happen with WALLS as it stands (246 solvable cells), but a silent arena with no silverfish reads like a puzzle that does nothing.
            LOGGER.warn("Sim ice path: the bundled maze has no cell the silverfish can escape from - not built");
            forget();
            return;
        }
        List<BlockPos> all = new ArrayList<>(ice.size() + stone.size());
        all.addAll(ice);
        all.addAll(stone);
        placedBlocks = List.copyOf(all);
        startCell = start;
        final int[] firstCell = start;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos pos : ice) {
                level.setBlockAndUpdate(pos, Blocks.PACKED_ICE.defaultBlockState());
            }
            for (BlockPos pos : stone) {
                level.setBlockAndUpdate(pos, Blocks.POLISHED_ANDESITE.defaultBlockState());
            }
            spawn(level, firstCell);
        });
        ModChat.send("Sim", ModChat.text("Ice Path built - punch the silverfish out through the gap ("),
                ModChat.value(shoveCount(built, start) + " shoves"), ModChat.text(")."));
    }

    /**
     * Arms this puzzle inside a real captured Ice Path room, identified by its border ring (65 {@code polished_andesite}
     * cells at {@value #WALL_Y} minus the exit gap, 65 of 65 at database rotation 180 and at most 33 at any other). The
     * maze is read the way {@code IcePathSolverFeature} reads it. No block is written. Server thread only; called from
     * {@code SimBuilder}'s post-build block.
     *
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(ServerLevel level, SimRoomPuzzles.Placement p) {
        List<int[]> ring = new ArrayList<>();
        for (int i = 0; i < BOARD_SIZE; i++) {
            for (int[] rc : new int[][]{{-1, i}, {BOARD_SIZE, i}, {i, -1}, {i, BOARD_SIZE}}) {
                if (rc[0] == -1 && rc[1] >= EXIT_COL_MIN && rc[1] <= EXIT_COL_MAX) continue;
                ring.add(new int[]{23 - rc[1], WALL_Y, 24 - rc[0]});
            }
        }
        SimRoomPuzzles.Anchor anchor = SimRoomPuzzles.bestAnchor(level, p, ring,
                SimRoomPuzzles.is(Blocks.POLISHED_ANDESITE), new int[]{0}, ring.size() * 3 / 4);
        if (anchor == null) return false;
        // forget(), never clearPlaced(): clearPlaced would queue air writes at the previous arena's positions, inside the floor just pasted.
        forget();
        boundAnchor = anchor;

        // Conformed to the verified layout (WALLS), not taken as the capture left it: only the maze layer inside the 17x17
        // is touched, and the count is logged so a drifted capture says how far.
        boolean[][] read = new boolean[BOARD_SIZE][BOARD_SIZE];
        for (int[] wall : WALLS) {
            read[wall[0]][wall[1]] = true;
        }
        int walls = WALLS.length;
        int corrected = 0;
        for (int row = 0; row < BOARD_SIZE; row++) {
            for (int col = 0; col < BOARD_SIZE; col++) {
                BlockPos at = wallOf(row, col);
                boolean isWall = !level.getBlockState(at).isAir();
                if (isWall == read[row][col]) continue;
                level.setBlockAndUpdate(at, read[row][col]
                        ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                        : Blocks.AIR.defaultBlockState());
                corrected++;
            }
        }
        int[] start = chooseStart(read);
        if (start == null) {
            LOGGER.warn("Sim ice path: no cell in {} the silverfish can be pushed out of - {} wall cell(s) on "
                    + "the board, so the maze is closed. Not armed.", p.room().name, walls);
            forget();
            return false;
        }
        board = read;
        startCell = start;
        cell = new int[]{start[0], start[1]};
        spawn(level, start);
        if (fishId == null) {
            // Armed anyway: the tick puts a fish back on this cell once the level can take it.
            LOGGER.warn("Sim ice path: the level refused the silverfish at arm time - it will be placed when the "
                    + "player comes within {} blocks", (int) RESPAWN_RANGE);
        }
        LOGGER.info("Sim ice path: armed in {} - {} wall cell(s), {} corrected from the capture, silverfish at "
                        + "cell ({},{}), {} shove(s) to the exit",
                p.room().name, walls, corrected, start[0], start[1], shoveCount(read, start));
        return true;
    }

    /** True once the silverfish has reached the exit. */
    public static boolean isComplete() { return complete; }

    /**
     * Drops this puzzle's bookkeeping WITHOUT touching the world, for a floor about to be rebuilt; the silverfish goes with
     * the level. {@link #placedBlocks} goes too; a caller that still wants those blocks taken away calls
     * {@link #clearPlaced} first.
     */
    public static void forget() {
        BlockPos chest = rewardChest;
        if (chest != null) {
            com.killer560.hub.roomsim.SimMimic.unmarkPuzzleReward(chest);
        }
        rewardChest = null;
        rewardOpened = false;
        placedBlocks = List.of();
        board = null;
        boundAnchor = null;
        standaloneCentre = null;
        fishId = null;
        cell = null;
        startCell = null;
        targetCell = null;
        complete = false;
        exitIn = 0;
        respawnCooldown = 0;
        strayCheck = false;
        lastPunch = Integer.MIN_VALUE / 2;
        ignorePunches = 0;
        lateStop = 0;
        stoppedAt = Integer.MIN_VALUE / 2;
    }

    /** Takes a standalone arena away again and clears progress. A bound room's blocks are the room's. */
    public static void reset() {
        Minecraft client = Minecraft.getInstance();
        despawnFish(client);
        clearPlaced(client);
        BlockPos chest = rewardChest;
        MinecraftServer server = client.getSingleplayerServer();
        if (chest != null && server != null && SimState.canAct(client)) {
            server.execute(() -> {
                ServerLevel level = server.overworld();
                if (level.getBlockState(chest).is(Blocks.CHEST)) {
                    level.setBlockAndUpdate(chest, Blocks.AIR.defaultBlockState());
                }
            });
        }
        forget();
    }

    private static void clearPlaced(Minecraft client) {
        List<BlockPos> old = placedBlocks;
        placedBlocks = List.of();
        if (old.isEmpty() || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos pos : old) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
        });
    }

    private static void despawnFish(Minecraft client) {
        UUID id = fishId;
        fishId = null;
        if (id == null) return;
        MinecraftServer server = client == null ? null : client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            Entity entity = server.overworld().getEntity(id);
            if (entity != null) {
                entity.discard();
            }
        });
    }


    /** The world block of a room-relative coordinate: through the anchor for a bound room, else the same offset from the standalone origin. */
    private static BlockPos rel(int rx, int ry, int rz) {
        SimRoomPuzzles.Anchor anchor = boundAnchor;
        if (anchor != null) return anchor.world(rx, ry, rz);
        BlockPos centre = standaloneCentre;
        if (centre == null) return null;
        return centre.offset(rx - CENTRE_X, ry - ICE_Y, rz - CENTRE_Z).immutable();
    }

    /** The ice a cell's silverfish stands on. {@code IcePathSolverFeature}'s own path coordinate. */
    private static BlockPos iceOf(int row, int col) { return rel(23 - col, ICE_Y, 24 - row); }

    /** The cell a maze wall would occupy. {@code IcePathSolverFeature}'s own board read. */
    private static BlockPos wallOf(int row, int col) { return rel(23 - col, WALL_Y, 24 - row); }

    private static boolean inBounds(int row, int col) { return row >= 0 && row < BOARD_SIZE && col >= 0 && col < BOARD_SIZE; }

    /**
     * Where a shove from {@code (row, col)} in direction {@code (dRow, dCol)} comes to rest: {@code IcePathSolverFeature.solve}'s
     * inner loop, returning the start cell when the shove is straight into a wall.
     */
    private static int[] slide(boolean[][] b, int row, int col, int dRow, int dCol) {
        while (inBounds(row + dRow, col + dCol) && !b[row + dRow][col + dCol]) {
            row += dRow;
            col += dCol;
        }
        return new int[]{row, col};
    }

    private static boolean isExit(int[] c) {
        return c != null && c[0] == EXIT_ROW && c[1] >= EXIT_COL_MIN && c[1] <= EXIT_COL_MAX;
    }

    /** How many shoves the shortest solution from {@code from} takes (the solver's breadth-first search), or -1 when there is none. */
    private static int shoveCount(boolean[][] b, int[] from) {
        if (isExit(from)) return 0;
        Set<Integer> seen = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{from[0], from[1], 0});
        seen.add(from[0] * BOARD_SIZE + from[1]);
        while (!queue.isEmpty()) {
            int[] at = queue.removeFirst();
            for (int[] d : DIRECTIONS) {
                int[] to = slide(b, at[0], at[1], d[0], d[1]);
                if (!seen.add(to[0] * BOARD_SIZE + to[1])) continue;
                if (isExit(to)) return at[2] + 1;
                queue.add(new int[]{to[0], to[1], at[2] + 1});
            }
        }
        return -1;
    }

    /**
     * The cell to start the silverfish on: {@link #SPAWN} when it works on this board, otherwise the rule. Checked because
     * a fixed cell can be one that cannot reach the exit, and a silverfish that can never escape does not look broken.
     *
     * @return {row, col}, or null when no cell on this board has a solution at all
     */
    private static int[] chooseStart(boolean[][] b) {
        if (!b[SPAWN[0]][SPAWN[1]] && shoveCount(b, SPAWN) > 0) return new int[]{SPAWN[0], SPAWN[1]};
        LOGGER.warn("Sim ice path: the recorded start cell ({},{}) is {} on this board - falling back to the "
                        + "furthest solvable cell", SPAWN[0], SPAWN[1],
                b[SPAWN[0]][SPAWN[1]] ? "a wall" : "unable to reach the exit");
        return furthestSolvable(b);
    }

    /** The open cell needing the most shoves to escape, of those that can escape at all: the fallback for a board {@link #SPAWN} does not fit. */
    private static int[] furthestSolvable(boolean[][] b) {
        int[] best = null;
        int bestShoves = 0;
        for (int row = 0; row < BOARD_SIZE; row++) {
            for (int col = 0; col < BOARD_SIZE; col++) {
                if (b[row][col]) continue;
                int shoves = shoveCount(b, new int[]{row, col});
                if (shoves > bestShoves) {
                    bestShoves = shoves;
                    best = new int[]{row, col};
                }
            }
        }
        return best;
    }

    /**
     * The board direction a shove of this yaw pushes in, snapped against the WORLD offsets of the board's neighbors (the
     * transform is rigid, so the center cell's offsets serve every cell).
     */
    private static int[] directionFor(float yaw) {
        double rad = Math.toRadians(yaw);
        double px = -Math.sin(rad);
        double pz = Math.cos(rad);
        BlockPos from = iceOf(8, 8);
        if (from == null) return null;
        int[] best = null;
        double bestDot = 0;
        for (int[] d : DIRECTIONS) {
            BlockPos to = iceOf(8 + d[0], 8 + d[1]);
            if (to == null) return null;
            double dot = (to.getX() - from.getX()) * px + (to.getZ() - from.getZ()) * pz;
            if (best == null || dot > bestDot) {
                bestDot = dot;
                best = d;
            }
        }
        return best;
    }

    /**
     * The world yaw a silverfish traveling in board direction {@code d} should face, from the same neighbor offsets
     * {@link #directionFor} snaps against. Minecraft yaw: the look vector is {@code (-sin yaw, cos yaw)}, so {@code atan2(-x, z)}.
     */
    private static Float facingYaw(int[] d) {
        BlockPos from = iceOf(8, 8);
        BlockPos to = iceOf(8 + d[0], 8 + d[1]);
        if (from == null || to == null) return null;
        return (float) Math.toDegrees(Math.atan2(-(to.getX() - from.getX()), to.getZ() - from.getZ()));
    }


    /** Spawns the silverfish on a cell. Server thread only. */
    private static void spawn(ServerLevel level, int[] at) {
        BlockPos ice = iceOf(at[0], at[1]);
        if (ice == null) return;
        SimSilverfish fish = new SimSilverfish(McEntities.SILVERFISH, level);
        fish.setPersistenceRequired();
        // Stationary until shoved and never hurt: invulnerable too, because an arrow reaches it on a path no callback can refuse.
        fish.setNoAi(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(fish, true);
        // The slide is driven by position, one step a tick, so vanilla physics must not also be moving it.
        fish.setNoGravity(true);
        fish.setPos(ice.getX() + 0.5, ice.getY() + 1, ice.getZ() + 0.5);
        if (!level.addFreshEntity(fish)) {
            LOGGER.warn("Sim ice path: the level refused the silverfish at {}", ice);
            return;
        }
        noPushTeam(level, fish);
        fishId = fish.getUUID();
        cell = new int[]{at[0], at[1]};
        targetCell = null;
        complete = false;
        exitIn = 0;
    }

    /** The scoreboard team the silverfish is put in so it cannot push him - see {@link #noPushTeam}. */
    private static final String NO_PUSH_TEAM = "k560_icepath_fish";

    /**
     * Puts the silverfish in a team whose collision rule is NEVER: the client builds a plain {@code Silverfish} whose
     * {@code pushEntities} shoves the local player, and unlike a subclass override a team is synced to the client.
     */
    private static void noPushTeam(ServerLevel level, Entity fish) {
        var board = level.getServer().getScoreboard();
        net.minecraft.world.scores.PlayerTeam team = board.getPlayerTeam(NO_PUSH_TEAM);
        if (team == null) {
            team = board.addPlayerTeam(NO_PUSH_TEAM);
        }
        team.setCollisionRule(net.minecraft.world.scores.Team.CollisionRule.NEVER);
        // The old fish's entries go, so the saved scoreboard does not collect one UUID per floor.
        for (String old : List.copyOf(team.getPlayers())) {
            board.removePlayerFromTeam(old, team);
        }
        board.addPlayerToTeam(fish.getScoreboardName(), team);
    }

    /** Server tick of the last punch that counted. */
    private static int lastPunch = Integer.MIN_VALUE / 2;
    /** testkit: this many punches do nothing. */
    private static volatile int ignorePunches = 0;
    /** testkit: a slide still counts as running this many ticks after its end, as on a server that lags. */
    private static volatile int lateStop = 0;
    private static int stoppedAt = Integer.MIN_VALUE / 2;

    /** A punch reached the server, which goes by the look of his last movement packet. A bow in hand never punches. */
    private static void onPunched(ServerPlayer player) {
        if (!SimState.isActive() || complete || player.getMainHandItem().getItem() instanceof ProjectileWeaponItem) return;
        ServerLevel level = (ServerLevel) player.level();
        int now = level.getServer().getTickCount();
        if (targetCell != null || now - stoppedAt < lateStop) {
            player.sendSystemMessage(Component.literal("\u00a7cYou cannot hit the silverfish while it's moving!"));
            return;
        }
        // Immune since the last punch: nothing moves and nothing is said, and the immunity does not start over.
        if (now - lastPunch < com.killer560.hub.roomsim.SimAttackSpeed.meleeInterval()) return;
        if (ignorePunches > 0) {
            ignorePunches--;
            return;
        }
        lastPunch = now;
        shove(level, player.getYRot());
    }

    /** Starts a slide. Server thread only; does nothing while one is already running. */
    private static void shove(ServerLevel level, float yaw) {
        boolean[][] b = board;
        int[] at = cell;
        if (b == null || at == null || targetCell != null || exitIn > 0 || complete) return;
        int[] d = directionFor(yaw);
        if (d == null) return;
        int[] to = slide(b, at[0], at[1], d[0], d[1]);
        if (to[0] == at[0] && to[1] == at[1]) {
            // Nothing moves and nothing is said in game - as on Hypixel - but the log says it.
            LOGGER.info("Sim ice path: shove from cell ({},{}) direction ({},{}) is straight into a wall",
                    at[0], at[1], d[0], d[1]);
            return;
        }
        LOGGER.info("Sim ice path: shove from cell ({},{}) direction ({},{}) - sliding to ({},{})",
                at[0], at[1], d[0], d[1], to[0], to[1]);
        Entity entity = level.getEntity(fishId);
        Float facing = facingYaw(d);
        if (entity != null && facing != null) {
            entity.setYRot(facing);
            entity.setYHeadRot(facing);
        }
        targetCell = to;
    }

    private static void tick(Minecraft client) {
        if (!SimState.canAct(client) || board == null || complete || client.player == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> step(server));
    }

    /** One tick of the slide, or a look for an arrow while at rest. Server thread only. */
    private static void step(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (board == null || complete) return;
        UUID id = fishId;
        Entity entity = id == null ? null : level.getEntity(id);
        if (!(entity instanceof Silverfish fish) || !fish.isAlive()) {
            // NOT cleared: a null here usually means "not loaded where he is", not "gone" - see startCell.
            respawnIfNear(level);
            return;
        }
        if (strayCheck) {
            clearStrays(level, fish);
        }
        if (exitIn > 0) {
            if (--exitIn == 0) {
                complete = true;
                fishId = null;
                fish.discard();
                Minecraft.getInstance().execute(() ->
                        ModChat.send("Sim", ModChat.good("Ice Path solved - the silverfish is out.")));
            }
            return;
        }
        int[] to = targetCell;
        if (to == null) {
            pollForArrow(level, fish);
            return;
        }
        BlockPos ice = iceOf(to[0], to[1]);
        if (ice == null) {
            targetCell = null;
            return;
        }
        double tx = ice.getX() + 0.5;
        double ty = ice.getY() + 1;
        double tz = ice.getZ() + 0.5;
        double dx = tx - fish.getX();
        double dz = tz - fish.getZ();
        double left = Math.sqrt(dx * dx + dz * dz);
        if (left <= SLIDE_SPEED) {
            fish.setPos(tx, ty, tz);
            cell = to;
            targetCell = null;
            stoppedAt = server.getTickCount();
            if (isExit(to)) {
                exitIn = EXIT_STAY;
                placeRewardChest(level);
            }
            return;
        }
        fish.setPos(fish.getX() + dx / left * SLIDE_SPEED, ty, fish.getZ() + dz / left * SLIDE_SPEED);
    }

    /**
     * Puts a missing silverfish back on its last resting cell, once the player is near enough that "not found" can only
     * mean missing. Strays on the board are cleared first so a fish found again later is never doubled.
     */
    private static void respawnIfNear(ServerLevel level) {
        int[] at = cell != null ? cell : startCell;
        if (at == null) return;
        BlockPos ice = iceOf(at[0], at[1]);
        if (ice == null) return;
        // Any real player counts (co-op: the nearest one, host or guest), read on the server.
        if (!com.killer560.hub.roomsim.SimCoop.playerNear(level, ice.getX() + 0.5, ice.getY() + 1, ice.getZ() + 0.5,
                RESPAWN_RANGE)) return;
        if (respawnCooldown > 0) {
            respawnCooldown--;
            return;
        }
        if (!level.isPositionEntityTicking(ice)) {
            // Not missing - the server is not showing that section yet, so it cannot see the fish that is there.
            return;
        }
        BlockPos centre = iceOf(BOARD_SIZE / 2, BOARD_SIZE / 2);
        if (centre != null) {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(centre)
                    .inflate(BOARD_SIZE, 4, BOARD_SIZE);
            for (SimSilverfish stray : level.getEntitiesOfClass(SimSilverfish.class, box, e -> !e.isRemoved())) {
                stray.discard();
            }
        }
        targetCell = null;
        spawn(level, at);
        if (fishId == null) {
            respawnCooldown = 40;
        } else {
            // A cooldown after a successful put-back too: a fish added to a section the server is not yet showing stays
            // invisible to getEntity, so without a wait one would be added every tick while chunks load.
            respawnCooldown = RESPAWN_SETTLE_TICKS;
            strayCheck = true;
            LOGGER.info("Sim ice path: the silverfish was missing with a player within {} blocks - put back on "
                    + "cell ({},{})", (int) RESPAWN_RANGE, at[0], at[1]);
        }
    }

    /** Server ticks to wait for a put-back silverfish to show up before putting back another. */
    private static final int RESPAWN_SETTLE_TICKS = 100;

    /** Set by a put-back: the next tick that finds the fish removes every other sim silverfish on the board. */
    private static volatile boolean strayCheck = false;

    /** Removes every sim silverfish on the board except {@code keep}. Server thread only. */
    private static void clearStrays(ServerLevel level, Silverfish keep) {
        strayCheck = false;
        BlockPos centre = iceOf(BOARD_SIZE / 2, BOARD_SIZE / 2);
        if (centre == null) return;
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(centre).inflate(BOARD_SIZE, 4, BOARD_SIZE);
        int removed = 0;
        for (SimSilverfish stray : level.getEntitiesOfClass(SimSilverfish.class, box, e -> !e.isRemoved())) {
            if (stray != keep) {
                stray.discard();
                removed++;
            }
        }
        if (removed > 0) {
            LOGGER.info("Sim ice path: removed {} stray silverfish left by earlier put-backs", removed);
        }
    }

    /**
     * An arrow against a resting silverfish is a shove in the direction the SHOT WAS AIMED, not {@code arrow.getYRot()}
     * (mirrored, meaningless for a vertical shot, and turned when the arrow bounces). A Terminator arrow carries its aim
     * ({@link com.killer560.hub.roomsim.SimTerminator#shotYaw}); any other uses its shooter's current yaw. Every arrow at
     * the fish is discarded, since a shot is three arrows.
     */
    private static void pollForArrow(ServerLevel level, Silverfish fish) {
        List<AbstractArrow> arrows = level.getEntitiesOfClass(AbstractArrow.class,
                fish.getBoundingBox().inflate(0.75), a -> !a.isRemoved());
        if (arrows.isEmpty()) return;
        Float yaw = null;
        String from = null;
        for (AbstractArrow arrow : arrows) {
            if (yaw == null) {
                Float aimed = com.killer560.hub.roomsim.SimTerminator.shotYaw(arrow);
                if (aimed != null) {
                    yaw = aimed;
                    from = "Terminator aim";
                } else if (arrow.getOwner() != null) {
                    yaw = arrow.getOwner().getYRot();
                    from = "shooter's yaw";
                }
            }
            arrow.discard();
        }
        if (yaw == null) {
            LOGGER.info("Sim ice path: an arrow with no shooter reached the silverfish - ignored");
            return;
        }
        LOGGER.info("Sim ice path: {} arrow(s) at the silverfish, shove yaw {} ({})", arrows.size(),
                String.format(java.util.Locale.US, "%.1f", yaw), from);
        shove(level, yaw);
    }

    /** Plain {@link Silverfish} minus the peaceful-discard half of {@code checkDespawn()}, as {@code SimMobs}' SimZombie does. */
    private static final class SimSilverfish extends Silverfish {
        SimSilverfish(EntityType<? extends Silverfish> type, Level level) {
            super(type, level);
        }

        @Override
        public void checkDespawn() {
        }

        /**
         * It shoves nobody and nobody shoves it: {@code pushEntities} (what it does to neighbors, from
         * {@code LivingEntity.aiStep}, so {@code setNoAi} does not stop it) and {@code isPushable} (what they do back).
         */
        @Override
        protected void pushEntities() {
        }

        @Override
        public boolean isPushable() { return false; }
    }
}
