package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import com.killer560.hub.compat.McBlocks;

/**
 * A playable Tic Tac Toe board for the dungeon sim, built fresh at a given origin or armed on a captured room's board.
 * {@link #getScore}, {@link #alphaBeta} and {@link #getBestMove} are ported line-for-line from
 * {@code TicTacToeSolverFeature}, including its move order and who moves on an odd/even mark count. The computer (X)
 * completing three in a row is the failure; a draw or an O win solves it.
 *
 * <p>The real board is 9 map item frames (entities, so not in a capture) at room-relative x=8, y 70-72, z 15-17. A
 * standalone board substitutes 9 clickable concrete blocks (white = empty, lime = O, red = X) on one X plane, rows in Y
 * and columns in Z. Gated on {@link SimState#canAct}; block writes run on the server thread.
 */
public final class SimTicTacToePuzzle {

    private static final char EMPTY = '\0';
    private static final char PLAYER = 'O';
    private static final char COMPUTER = 'X';

    /** Ported verbatim from TicTacToeSolverFeature: center, then corners, then edges, so alpha-beta prunes better. */
    private static final int[] MOVE_ORDER = {4, 0, 2, 6, 8, 1, 3, 5, 7};
    private static final int[] WIN_SETS = {
            0, 1, 2, 3, 4, 5, 6, 7, 8,
            0, 3, 6, 1, 4, 7, 2, 5, 8,
            0, 4, 8, 2, 4, 6
    };

    /** Cell index (row*3+col) -> the block that is CLICKED. Empty until {@link #build}. */
    private static volatile BlockPos[] cellPos = null;

    /**
     * Bound room only: the wall block behind each cell (database x=7). A played cell loses its button and its mark is
     * painted here, where {@code TicTacToeSolverFeature.readSimBoard} also reads. Null for a standalone arena.
     */
    private static volatile BlockPos[] paintPos = null;
    /** Reverse lookup for the click hook, same shape as SimDoors' BLOCK_INDEX. */
    private static final Map<BlockPos, Integer> CELL_INDEX = new ConcurrentHashMap<>();

    private static final char[] board = new char[9];
    private static volatile boolean built = false;
    private static volatile boolean complete = false;
    /** A bound board the computer won: it stays as played until an Architect's First Draft ({@link #restartFailed}). */
    private static volatile boolean failed = false;

    private SimTicTacToePuzzle() {
    }

    /** Hooks the click that places the player's O. Call once from {@code ModBoot#onInitializeClient}, alongside the other {@code roomsim} {@code register()} calls. */
    /**
     * Client ticks between the player's mark and the computer's, as on Hypixel (measured 64-67 ticks from his click to the
     * next, so the reply comes about 62 ticks after his mark). Painting both at once left the solver never seeing a board
     * with his mark down and no reply.
     */
    public static final int REPLY_TICKS = 62;
    private static volatile Integer pendingReply = null;
    private static int replyTicksLeft = 0;
    private static Object replyLevel;

    /**
     * Whether {@code pos} is one of the board's nine squares. The square's button is taken away by a server task queued
     * before the click's own packet arrives, so the server saw air and fired an AOTV's Instant Transmission into the wall;
     * on Hypixel a board click stays a click, so SimAbilities lets a square win.
     */
    public static boolean isCell(BlockPos pos) { return pos != null && CELL_INDEX.containsKey(pos); }

    public static void register() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("SimTicTacToePuzzle.reply", client -> {
            if (pendingReply == null || --replyTicksLeft > 0) return;
            Integer reply = pendingReply;
            pendingReply = null;
            if (client.level != replyLevel) return; // he left that board: its reply would solve the next world's puzzle
            if (!built || complete || failed || board[reply] != EMPTY || !SimState.canAct(client)) return;
            board[reply] = COMPUTER;
            MinecraftServer server = client.getSingleplayerServer();
            if (server != null) {
                paintCell(server, reply, COMPUTER);
            }
            finishIfOver();
        }));
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            Minecraft client = Minecraft.getInstance();
            // level.isClientSide(): this event also fires server-side, so without it a click would play twice.
            boolean guest = com.killer560.hub.roomsim.SimCoop.isGuestUse(player, level);
            if (!guest && (!level.isClientSide() || !SimState.canAct(client) || player != client.player)) {
                return InteractionResult.PASS;
            }
            Integer index = CELL_INDEX.get(hitResult.getBlockPos());
            if (index == null || !built || complete || failed || board[index] != EMPTY || pendingReply != null) {
                return InteractionResult.PASS; // not his turn while the computer's reply is pending
            }
            if (guest) {
                // A co-op guest's move, played on his client thread like his own; checked again there.
                client.execute(() -> {
                    if (built && !complete && !failed && board[index] == EMPTY && pendingReply == null) onPlayerClick(client, index);
                });
            } else {
                onPlayerClick(client, index);
            }
            // PASS for the room's own button so vanilla still presses it (SUCCESS threw the depress and click away); a
            // standalone cell is concrete with no interaction of its own, so consuming it stops a stray right-click.
            return level.getBlockState(hitResult.getBlockPos())
                    .getBlock() instanceof net.minecraft.world.level.block.ButtonBlock
                    ? InteractionResult.PASS : InteractionResult.SUCCESS;
        });
    }

    /**
     * Builds a fresh board with cell (row, col) at {@code origin.offset(0, -row, col)}, row 0 on top at {@code origin}'s
     * height. The computer (X) makes the opening move immediately, per the solver's "even mark count = computer's turn".
     */
    public static void build(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client) || origin == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        reset();
        BlockPos[] positions = new BlockPos[9];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                positions[row * 3 + col] = origin.offset(0, -row, col).immutable();
            }
        }
        cellPos = positions;
        boundAnchor = null;   // standalone board
        for (int i = 0; i < 9; i++) {
            CELL_INDEX.put(positions[i], i);
        }
        Arrays.fill(board, EMPTY);
        built = true;
        complete = false;

        // Computer opens on an empty board: getBestMove on a fresh board always returns MOVE_ORDER's first entry (the center).
        Integer opening = getBestMove(board, false);
        if (opening != null) {
            board[opening] = COMPUTER;
        }
        paintAll(server);
        ModChat.send("Sim", ModChat.text("Tic Tac Toe built. You are "), ModChat.good("O"),
                ModChat.text(" - click a square."));
    }

    /**
     * Arms this puzzle on a real captured Tic Tac Toe room, on the room's own board. The nine cells are
     * {@code TicTacToeSolverFeature}'s own: room-relative {@code x=8}, {@code y 70..72}, {@code z 15..17}, with
     * {@code row = 72 - y} and {@code col = 17 - z}. The board is found by 8 of those 9 positions holding a
     * {@code stone_button} at database rotation 180 (0 of 9 at any other); the ninth cell had been played when the room
     * was walked. The only write is the board's own state: the marks replace the buttons. Server thread only; called from
     * {@code SimBuilder}'s post-build block.
     *
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(net.minecraft.server.level.ServerLevel level,
                                 com.killer560.hub.roomsim.SimRoomPuzzles.Placement p) {
        java.util.List<int[]> rels = new java.util.ArrayList<>(9);
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                rels.add(new int[]{8, 72 - row, 17 - col});
            }
        }
        com.killer560.hub.roomsim.SimRoomPuzzles.Anchor anchor = findBoard(level, p, rels);
        // A floor's board was once button-less after the paste (cause not found): unarmed, Auto Tic Tac Toe waits on it.
        if (anchor == null && com.killer560.hub.roomsim.SimRoomPuzzles.restoreCaptured(level, p, Blocks.STONE_BUTTON) > 0) {
            anchor = findBoard(level, p, rels);
        }
        if (anchor == null) return false;
        // forget(), not reset(): reset() queues an AIR write at the previous board's nine positions, which on a rebuild of the same room would blank the board just built.
        forget();
        BlockPos[] positions = new BlockPos[9];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                positions[row * 3 + col] = anchor.world(8, 72 - row, 17 - col).immutable();
            }
        }
        cellPos = positions;
        // The mark goes on the wall behind (database x=7) and the button goes; readSimBoard reads the wall as well as the cell.
        BlockPos[] walls = new BlockPos[9];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                walls[row * 3 + col] = anchor.world(7, 72 - row, 17 - col).immutable();
            }
        }
        paintPos = walls;
        wallState = level.getBlockState(walls[4]);
        boundAnchor = anchor;
        for (int i = 0; i < 9; i++) {
            CELL_INDEX.put(positions[i], i);
        }
        // The ninth button is missing from the capture (that cell had been played). The replacement is copied from one of
        // the eight present, since a button's facing depends on how the room was turned.
        BlockState existing = null;
        for (BlockPos pos : positions) {
            if (level.getBlockState(pos).is(Blocks.STONE_BUTTON)) {
                existing = level.getBlockState(pos);
                break;
            }
        }
        // Remembered, not re-read later: by the end of a game no cell holds a button, so a restart looking for one would find none.
        buttonState = existing;
        if (existing != null) {
            int replaced = 0;
            for (BlockPos pos : positions) {
                if (!level.getBlockState(pos).is(Blocks.STONE_BUTTON)) {
                    level.setBlockAndUpdate(pos, existing);
                    replaced++;
                }
            }
            if (replaced > 0) {
                com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                        "Sim tic tac toe: {} button(s) the capture is missing put back", replaced);
            }
        }
        Arrays.fill(board, EMPTY);
        built = true;
        complete = false;
        Integer opening = getBestMove(board, false);
        if (opening != null) {
            board[opening] = COMPUTER;
        }
        // Straight onto the level, not through paintAll's server.execute: this already runs on the server thread.
        for (int i = 0; i < 9; i++) {
            for (Object[] w : writesFor(i, board[i])) {
                level.setBlockAndUpdate((BlockPos) w[0], (BlockState) w[1]);
            }
        }
        return true;
    }

    private static com.killer560.hub.roomsim.SimRoomPuzzles.Anchor findBoard(net.minecraft.server.level.ServerLevel level,
            com.killer560.hub.roomsim.SimRoomPuzzles.Placement p, java.util.List<int[]> rels) {
        return com.killer560.hub.roomsim.SimRoomPuzzles.bestAnchor(level, p, rels,
                com.killer560.hub.roomsim.SimRoomPuzzles.is(Blocks.STONE_BUTTON), new int[]{0}, 6);
    }

    /** Whether the last game finished without the computer winning (a draw or an O win); false again after a loss resets the board. */
    public static boolean isComplete() { return complete; }

    /** Test hook: the block of an empty cell, or null. */
    public static BlockPos emptyCellForTest() {
        for (Map.Entry<BlockPos, Integer> e : CELL_INDEX.entrySet()) {
            if (board[e.getValue()] == EMPTY) return e.getKey();
        }
        return null;
    }

    /** Test hook: cells the player has marked. */
    public static int playerMarksForTest() {
        int n = 0;
        for (char c : board) n += c == PLAYER ? 1 : 0;
        return n;
    }

    /** Clears the board (blocks and bookkeeping) if a session is still open, and always the in-memory state; safe with no board built. */
    /** Drops this puzzle's bookkeeping WITHOUT touching the world, for a floor about to be rebuilt (held positions are absolute). */
    /** Non-null while this board is bound to a real captured room rather than a standalone arena. */
    private static volatile com.killer560.hub.roomsim.SimRoomPuzzles.Anchor boundAnchor = null;

    /**
     * A fresh game on the board already standing in a captured room. The buttons come back, because a played cell's
     * button is removed; the computer's opening move keeps its cell buttonless.
     */
    private static void restartBound() {
        Arrays.fill(board, EMPTY);
        complete = false;
        failed = false;
        built = true;
        Integer opening = getBestMove(board, false);
        if (opening != null) {
            board[opening] = COMPUTER;
        }
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) {
            // One write per cell: an empty cell gets its button back, the computer's opening gets its mark.
            paintAll(server);
        }
    }

    /**
     * An Architect's First Draft on a failed board in a captured room: a fresh game on the same board ({@link #reset}
     * would unbind it).
     *
     * @return false for a standalone arena (the caller resets it the old way)
     */
    static boolean restartFailed() {
        if (boundAnchor == null) {
            return false;
        }
        pendingReply = null;
        restartBound();
        return true;
    }

    /** The room's own button, as it was at bind time, so a restart can put nine of them back. */
    private static volatile BlockState buttonState = null;

    /** The wall behind the buttons as it was at bind time, so an unplayed cell's wall can be put back. */
    private static volatile BlockState wallState = null;

    /**
     * Every block write that shows {@code mark} on cell {@code index}, as {position, state} pairs. Bound room: the cell is
     * the button while unplayed and AIR once played, and the wall behind it is the room's own while unplayed and the
     * mark's color once played. Standalone arena: the one cell block.
     */
    private static java.util.List<Object[]> writesFor(int index, char mark) {
        java.util.List<Object[]> out = new java.util.ArrayList<>(2);
        BlockPos[] cells = cellPos;
        BlockPos cell = cells == null || index < 0 || index >= cells.length ? null : cells[index];
        if (boundAnchor != null) {
            BlockPos[] walls = paintPos;
            BlockPos wall = walls == null ? null : walls[index];
            BlockState cellState = mark == EMPTY ? buttonState : Blocks.AIR.defaultBlockState();
            BlockState wallBlock = mark == EMPTY ? wallState : colourFor(mark);
            if (cell != null && cellState != null) {
                out.add(new Object[]{cell, cellState});
            }
            if (wall != null && wallBlock != null) {
                out.add(new Object[]{wall, wallBlock});
            }
            return out;
        }
        BlockState state = stateFor(mark);
        if (cell != null && state != null) {
            out.add(new Object[]{cell, state});
        }
        return out;
    }

    /**
     * The block a cell should hold for this mark, or null when there is nothing to write: white concrete (standalone) or
     * the room's stone button (bound) when empty. Null only when a bound room recorded no button to copy.
     */
    private static BlockState stateFor(char mark) {
        if (mark != EMPTY) return colourFor(mark);
        if (boundAnchor == null) return McBlocks.WHITE_CONCRETE.defaultBlockState();
        return buttonState;
    }

    public static void forget() {
        pendingReply = null;
        boundAnchor = null;
        cellPos = null;
        paintPos = null;
        buttonState = null;
        wallState = null;
        CELL_INDEX.clear();
        Arrays.fill(board, EMPTY);
        built = false;
        complete = false;
        failed = false;
    }

    public static void reset() {
        // Only a standalone arena's blocks: in a bound room cellPos and paintPos hold the room's own buttons and wall.
        BlockPos[] positions = boundAnchor == null ? cellPos : null;
        Minecraft client = Minecraft.getInstance();
        if (positions != null && SimState.canAct(client)) {
            MinecraftServer server = client.getSingleplayerServer();
            if (server != null) {
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    for (BlockPos pos : positions) {
                        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                    }
                });
            }
        }
        pendingReply = null;
        cellPos = null;
        paintPos = null;
        boundAnchor = null;
        CELL_INDEX.clear();
        Arrays.fill(board, EMPTY);
        built = false;
        complete = false;
        failed = false;
    }

    /** Player clicked an empty cell: place O, then (unless that ended the game) let the computer reply once. */
    private static void onPlayerClick(Minecraft client, int index) {
        board[index] = PLAYER;
        int score = getScore(board);
        boolean full = isFull(board);
        MinecraftServer server = client.getSingleplayerServer();
        if (server != null) {
            // Painting the mark is taking the button away: the same write.
            paintCell(server, index, PLAYER);
        }
        if (score == 0 && !full) {
            Integer replyIndex = getBestMove(board, false);
            if (replyIndex != null) {
                pendingReply = replyIndex;
                replyLevel = client.level;
                replyTicksLeft = REPLY_TICKS;
                return;
            }
        }
        finishIfOver();
    }

    private static void finishIfOver() {
        int score = getScore(board);
        boolean full = isFull(board);
        if (score == 0 && !full) return;
        if (score < 0) {
            // The computer got three in a row: a fail, reset rather than a silent pass. Tells Architect's First Draft,
            // with the room name as well as the puzzle name (see SimRoomState).
            SimPuzzles.reportFail("Tic Tac Toe", "Tic Tac Toe");
            if (boundAnchor != null) {
                // Bound to a real room: failed as on Hypixel, the board stays until a draft (reset() would punch nine holes in the room's wall).
                failed = true;
                ModChat.send("Sim", ModChat.bad("Computer got three in a row - an Architect's First Draft restarts it."));
            } else {
                ModChat.send("Sim",
                        ModChat.bad("Computer got three in a row - resetting. Build again to retry."));
                reset();
            }
        } else {
            complete = true;
            ModChat.send("Sim", ModChat.good(score > 0 ? "You won!" : "Draw - the computer never got three in a row."));
        }
    }

    private static void paintAll(MinecraftServer server) {
        char[] snapshot = board.clone();
        java.util.List<Object[]> writes = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) {
            writes.addAll(writesFor(i, snapshot[i]));
        }
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (Object[] w : writes) {
                level.setBlockAndUpdate((BlockPos) w[0], (BlockState) w[1]);
            }
        });
    }

    private static void paintCell(MinecraftServer server, int index, char mark) {
        java.util.List<Object[]> writes = writesFor(index, mark);
        if (writes.isEmpty()) return;
        server.execute(() -> {
            for (Object[] w : writes) {
                server.overworld().setBlockAndUpdate((BlockPos) w[0], (BlockState) w[1]);
            }
        });
    }

    private static BlockState colourFor(char mark) {
        return switch (mark) {
            case PLAYER -> McBlocks.LIME_CONCRETE.defaultBlockState();
            case COMPUTER -> McBlocks.RED_CONCRETE.defaultBlockState();
            default -> McBlocks.WHITE_CONCRETE.defaultBlockState();
        };
    }

    private static boolean isFull(char[] b) {
        for (char c : b) {
            if (c == EMPTY) return false;
        }
        return true;
    }

    // Ported verbatim from com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature: the real win rule and move selection.

    private static Integer getBestMove(char[] b, boolean isPlayerTurn) {
        int bestScore = isPlayerTurn ? -1000 : 1000;
        Integer bestIndex = null;
        for (int i : MOVE_ORDER) {
            if (b[i] != EMPTY) continue;
            b[i] = isPlayerTurn ? PLAYER : COMPUTER;
            int score = alphaBeta(b, 0, -1000, 1000, !isPlayerTurn);
            b[i] = EMPTY;
            if (isPlayerTurn && score > bestScore) {
                bestScore = score;
                bestIndex = i;
            } else if (!isPlayerTurn && score < bestScore) {
                bestScore = score;
                bestIndex = i;
            }
        }
        return bestIndex;
    }

    private static int alphaBeta(char[] b, int depth, int alpha, int beta, boolean maximising) {
        int score = getScore(b);
        if (score != 0) return score + (score > 0 ? -depth : depth);
        if (isFull(b)) return 0;
        int a = alpha;
        int bBound = beta;
        int best = maximising ? -1000 : 1000;
        for (int i : MOVE_ORDER) {
            if (b[i] != EMPTY) continue;
            b[i] = maximising ? PLAYER : COMPUTER;
            int s = alphaBeta(b, depth + 1, a, bBound, !maximising);
            b[i] = EMPTY;
            if (maximising) {
                best = Math.max(best, s);
                a = Math.max(a, best);
            } else {
                best = Math.min(best, s);
                bBound = Math.min(bBound, best);
            }
            if (bBound <= a) break;
        }
        return best;
    }

    private static int getScore(char[] b) {
        for (int i = 0; i < WIN_SETS.length; i += 3) {
            char c = b[WIN_SETS[i]];
            if (c != EMPTY && c == b[WIN_SETS[i + 1]] && c == b[WIN_SETS[i + 2]]) return c == COMPUTER ? -10 : 10;
        }
        return 0;
    }
}
