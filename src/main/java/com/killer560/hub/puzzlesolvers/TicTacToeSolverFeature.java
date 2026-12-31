package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.dungeon.PuzzleDone;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;

/**
 * Tic Tac Toe solver. The 3x3 board is the map item frames at room-relative x=8, y 70..72, z 15..17 (pixel 8256: color 114 = X computer,
 * 33 = O player). On the player's turn alpha-beta minimax picks the best empty cell, outlined green; optional "prediction" outlines (yellow)
 * the square HE clicks next while it is the computer's turn ({@link #safePrediction}). Never clicks; Prevent Misclicks fails his click elsewhere.
 */
public final class TicTacToeSolverFeature {

    private static final String ROOM = "Tic Tac Toe";
    private static final char EMPTY = '\0';
    private static final int[] MOVE_ORDER = {4, 0, 2, 6, 8, 1, 3, 5, 7};
    private static final int[] WIN_SETS = {
            0, 1, 2, 3, 4, 5, 6, 7, 8,
            0, 3, 6, 1, 4, 7, 2, 5, 8,
            0, 4, 8, 2, 4, 6
    };

    private static RoomEntry lastRoomEntry = null;
    private static int lastBoardHash = 0;
    /** Marks on the board {@link #bestMove} was worked out from. */
    private static int marks = 0;
    private static BlockPos bestMove = null;
    private static BlockPos predictedMove = null;
    /**
     * The game on this board has ended since he walked in. Cleared by a room change or a fresh board. Auto Tic Tac Toe's walk-out waits for THIS,
     * not for "no best move": the computer answers seconds after his click, and the board in between has no move for him either.
     */
    private static boolean gameOver = false;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzlesolvers");
    /** Logging only: last room state logged ("none" outside the room), so lines are written on CHANGE, never per tick. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[TicTacToeSolver]");

    /** Logging only: the board as 9 chars, row by row from the top ('X' computer, 'O' player, '.' empty). */
    private static String boardString(char[] board) {
        StringBuilder sb = new StringBuilder(11);
        for (int i = 0; i < 9; i++) {
            if (i > 0 && i % 3 == 0) {
                sb.append('/');
            }
            sb.append(board[i] == EMPTY ? '.' : board[i]);
        }
        return sb.toString();
    }

    private TicTacToeSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("TicTacToeSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("TicTacToe Solver tick", () -> TicTacToeSolverConfig.getInstance().isNeededRaw()), TicTacToeSolverFeature::tick));
        SolverEspRender.registerRender("TicTacToe Solver", () -> TicTacToeSolverConfig.getInstance().isEnabledRaw(), TicTacToeSolverFeature::onWorldRender);
    }

    /** The cell to place in right now (player's turn), or null. */
    public static BlockPos getBestMove() { return bestMove; }

    /** True once the game in this room has ended (win, loss or a full board), until he leaves the room or the board is reset. */
    public static boolean isGameOver() { return gameOver; }

    /** The move shown is his last: one square is left empty after it, which ends the game ({@link #isGameOver}). */
    public static boolean isLastMove() { return bestMove != null && marks >= 7; }
    /** The move shown ends the game: his last, or the one that makes three in a row. No reply follows it. */
    public static boolean endsTheGame() { return isLastMove() || winningMove; }
    private static boolean winningMove;
    /** His own squares still to come once the computer has answered the one he just took. */
    public static int squaresLeft() { return (8 - marks) / 2; }

    /** The world position of board square {@code i} (0..8, row by row from the top) for a room's clay/rotation. */
    public static BlockPos cellPos(int i, int[] clayAndRotation) { return indexToPos(i, clayAndRotation); }

    private static void tick(Minecraft client) { tickInner(client); }

    private static void tickInner(Minecraft client) {
        if (!TicTacToeSolverConfig.getInstance().isNeeded() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()
                || client.level == null) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + TicTacToeSolverConfig.getInstance().isNeeded()
                        + " inDungeon=" + DungeonState.isInDungeon() + " inBoss=" + DungeonModel.isInBoss()
                        + " level=" + (client.level != null) + " - board cleared");
            }
            lastRoomEntry = null;
            gameOver = false;
            reset();
            return;
        }
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            boardCr = null;
            gameOver = false;
            reset();
        }
        if (current == null || !ROOM.equals(current.name)) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "left Tic Tac Toe: now in " + (current == null ? "no known room" : current.name)
                        + " (gameOver was reset)");
            }
            return;
        }
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (cr == null) {
            LOG.room("wait", "in Tic Tac Toe but clay/rotation not known yet - board not read, waiting for the map");
            return;
        }
        String roomKey = "room " + cr[0] + "," + cr[1] + " rot " + cr[2];
        if (!roomKey.equals(LOG.roomKey)) {
            LOG.room(roomKey, "Tic Tac Toe detected: clay=" + cr[0] + "," + cr[1] + " rotation=" + cr[2]
                    + " top-left square " + indexToPos(0, cr).toShortString() + " bottom-right "
                    + indexToPos(8, cr).toShortString() + " preventMisclicks="
                    + TicTacToeSolverConfig.getInstance().isPreventMisclicks() + " prediction="
                    + TicTacToeSolverConfig.getInstance().isShowPrediction());
        }
        boardCr = cr;
        ClientLevel level = client.level;
        char[] board = new char[9];
        int[] read = readBoard(level, cr, board);
        int validFrames = read[0];
        int framesNear = read[1];
        boolean fromFrames = read[2] == 1; // logging only: which medium the board was read from
        // With one square left the game is decided, so Auto Tic Tac Toe can leave the room without waiting for the last press.
        if (getScore(board) != 0 || validFrames >= 8) {
            if (!gameOver) {
                int score = getScore(board);
                LOGGER.info("[TicTacToeSolver] game over: board {} ({} marks, read from {}) - {}", boardString(board),
                        validFrames, fromFrames ? "map frames" : "sim concrete",
                        score > 0 ? "player (O) has three in a row" : score < 0 ? "computer (X) has three in a row"
                                : validFrames == 9 ? "board full, draw" : "one button left, done");
            }
            if (!gameOver && (getScore(board) > 0 || validFrames == 9)) {
                com.killer560.hub.scorecalc.ScoreCalculatorFeature.onTicTacToeEnded(); // a win or a draw, never a loss
            }
            gameOver = true;
            reset();
            return;
        }
        // Every square of a board in play holds its button or its mark. One with neither is a mark still on its way, or there is no
        // board any more: a few seconds after the game the whole wall goes, and what is left must not read as a new game.
        for (int i = 0; i < 9; i++) {
            if (board[i] == EMPTY && level.getBlockState(indexToPos(i, cr)).isAir()) {
                if (gameOver || validFrames == 0) reset();
                return;
            }
        }
        gameOver = false;
        // Show Prediction is part of the key: switching it on during the computer's turn must compute the square now,
        // not at the next board change.
        int hash = Arrays.hashCode(board) * 2 + (TicTacToeSolverConfig.getInstance().isShowPrediction() ? 1 : 0);
        if (hash == lastBoardHash) return;
        lastBoardHash = hash;
        marks = validFrames;

        if (validFrames % 2 != 0) {
            predictedMove = null;
            Integer best = getBestMove(board, true);
            bestMove = best == null ? null : indexToPos(best, cr);
            winningMove = false;
            if (best != null) {
                board[best] = 'O';
                winningMove = getScore(board) > 0;
                board[best] = EMPTY;
            }
            LOGGER.info("[TicTacToeSolver] board changed: {} ({} marks, {} item frame(s) near, read from {}) - player's turn,"
                            + " best move {}", boardString(board), validFrames, framesNear,
                    fromFrames ? "map frames" : "sim concrete",
                    best == null ? "none (no empty square)" : "square " + best + " at " + bestMove.toShortString());
        } else if (TicTacToeSolverConfig.getInstance().isShowPrediction()) {
            bestMove = null;
            Integer safe = safePrediction(board);
            predictedMove = safe == null ? null : indexToPos(safe, cr);
            LOGGER.info("[TicTacToeSolver] board changed: {} ({} marks, {} item frame(s) near, read from {}) - computer's"
                            + " turn, prediction {}", boardString(board), validFrames, framesNear,
                    fromFrames ? "map frames" : "sim concrete",
                    safe == null ? "none (no square is safe after every best reply)"
                            : "square " + safe + " at " + predictedMove.toShortString());
        } else {
            bestMove = null;
            predictedMove = null;
            LOGGER.info("[TicTacToeSolver] board changed: {} ({} marks, {} item frame(s) near, read from {}) - computer's"
                            + " turn, nothing shown (prediction off)", boardString(board), validFrames, framesNear,
                    fromFrames ? "map frames" : "sim concrete");
        }
    }

    /** Reads the board's marks into {@code board}; returns {marks, item frames near, 1 if read from their maps}. */
    private static int[] readBoard(ClientLevel level, int[] cr, char[] board) {
        AABB searchBox = AABB.ofSize(Vec3.atCenterOf(PuzzleCoords.real(8, 71, 16, cr)), 12.0, 12.0, 12.0);
        List<ItemFrame> frames = level.getEntitiesOfClass(ItemFrame.class, searchBox,
                f -> f.getItem().getItem() instanceof MapItem && f.getItem().has(DataComponents.MAP_ID));
        int validFrames = 0;
        for (ItemFrame frame : frames) {
            BlockPos rel = PuzzleCoords.relative(frame.blockPosition(), cr);
            int row = 72 - rel.getY();
            int col = 17 - rel.getZ();
            if (row < 0 || row > 2 || col < 0 || col > 2) continue;
            ItemStack stack = frame.getItem();
            MapId mapId = stack.get(DataComponents.MAP_ID);
            if (mapId == null) continue;
            MapItemSavedData data = level.getMapData(mapId);
            if (data == null || data.colors == null || data.colors.length <= 8256) continue;
            int colour = data.colors[8256] & 0xFF;
            if (colour == 114 || colour == 33) {
                board[row * 3 + col] = colour == 114 ? 'X' : 'O';
                validFrames++;
            }
        }
        if (validFrames > 0) return new int[]{validFrames, frames.size(), 1};
        // The sim has no item-frame maps: its board writes the marks as concrete on the same nine cells (SimTicTacToePuzzle).
        return new int[]{readSimBoard(level, cr, board), frames.size(), 0};
    }

    /** His use on a block, about to be sent: a square that decides the game in his favour makes the room done now. */
    public static void onUseBlock(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null || !(level.getBlockState(pos).getBlock() instanceof ButtonBlock) || !DungeonState.isInDungeon()
                || DungeonModel.isInBoss()) {
            return;
        }
        RoomEntry current = DungeonModel.currentRoomEntry();
        int[] cr = current == null || !ROOM.equals(current.name) ? null : DungeonModel.currentRoomClayAndRotation();
        if (cr == null) return;
        char[] board = new char[9];
        int count = readBoard(level, cr, board)[0];
        if (count % 2 == 0) return; // the computer's turn: the server takes no click
        for (int i = 0; i < 9; i++) {
            if (board[i] != EMPTY || !pos.equals(indexToPos(i, cr))) continue;
            board[i] = 'O';
            // Three in a row, or one square left that wins the computer nothing.
            if (getScore(board) > 0 || count == 7 && !computerCanWin(board)) {
                PuzzleDone.ticTacToeClicked(pos);
            }
            return;
        }
    }

    private static boolean computerCanWin(char[] board) {
        for (int i = 0; i < 9; i++) {
            if (board[i] != EMPTY) continue;
            board[i] = 'X';
            boolean wins = getScore(board) < 0;
            board[i] = EMPTY;
            if (wins) return true;
        }
        return false;
    }

    /**
     * The square HE clicks next, worked out while it is the computer's turn: one the computer takes in none of its best replies, so it is still
     * empty when his click lands, and that is one of his best replies after EACH of them. If none, a square one of the replies would take still
     * qualifies when it is his best click after every OTHER best reply. Null when no square is safe whichever reply comes.
     */
    static Integer safePrediction(char[] board) {
        List<Integer> replies = new java.util.ArrayList<>();
        int[] values = new int[9];
        int bestForComputer = Integer.MAX_VALUE;
        for (int c : MOVE_ORDER) {
            if (board[c] != EMPTY) continue;
            board[c] = 'X';
            int v = alphaBeta(board, 0, -1000, 1000, true);
            board[c] = EMPTY;
            values[c] = v;
            bestForComputer = Math.min(bestForComputer, v);
        }
        // Every reply with the computer's best OUTCOME (win, draw or loss), not only the one the search ranks first:
        // nothing says which of two equally good squares Hypixel's bot takes, so the square shown must survive all.
        for (int c : MOVE_ORDER) {
            if (board[c] == EMPTY && Integer.signum(values[c]) == Integer.signum(bestForComputer)) {
                replies.add(c);
            }
        }
        if (replies.isEmpty()) return null;
        // First choice: a square the computer takes in none of its best replies, so it is still empty when his click lands.
        for (int s : MOVE_ORDER) {
            if (board[s] == EMPTY && !replies.contains(s) && bestAfterEvery(board, s, replies)) return s;
        }
        // A square the computer MIGHT take is still a safe prefire when it is his best click after every OTHER best reply (needs at least one other reply).
        for (int s : MOVE_ORDER) {
            if (board[s] == EMPTY && replies.contains(s) && replies.size() > 1 && bestAfterEvery(board, s, replies)) return s;
        }
        return null;
    }

    /** True when, after each reply in {@code replies} other than {@code s}, square {@code s} is one of his best moves. */
    private static boolean bestAfterEvery(char[] board, int s, List<Integer> replies) {
        for (int c : replies) {
            if (c == s) continue;
            board[c] = 'X';
            boolean safe;
            if (getScore(board) != 0) {
                safe = false; // the computer wins outright: nothing he clicks matters
            } else {
                int best = Integer.MIN_VALUE;
                int mine = Integer.MIN_VALUE;
                for (int r = 0; r < 9; r++) {
                    if (board[r] != EMPTY) continue;
                    board[r] = 'O';
                    int outcome = Integer.signum(alphaBeta(board, 0, -1000, 1000, false));
                    board[r] = EMPTY;
                    best = Math.max(best, outcome);
                    if (r == s) {
                        mine = outcome;
                    }
                }
                safe = mine == best;
            }
            board[c] = EMPTY;
            if (!safe) return false;
        }
        return true;
    }

    /** For the testkit: the prediction on a board given as 9 chars ('X', 'O', anything else empty), row by row. */
    public static Integer predictionFor(String cells) { return safePrediction(parse(cells)); }

    private static char[] parse(String cells) {
        char[] board = new char[9];
        for (int i = 0; i < 9; i++) {
            char ch = cells.charAt(i);
            board[i] = ch == 'X' || ch == 'O' ? ch : EMPTY;
        }
        return board;
    }


    /** The board's clay corner and rotation while he is in the room, for {@link #shouldBlockClick}. */
    private static int[] boardCr = null;
    private static int blockedClicks;

    /** The square a click should land on right now: his move on his turn, else the shown prediction; null for none. */
    public static BlockPos currentTarget() {
        if (bestMove != null) return bestMove;
        return TicTacToeSolverConfig.getInstance().isShowPrediction() ? predictedMove : null;
    }

    /**
     * Prevent Misclicks: true for a click on a board square other than {@link #currentTarget()} while one is shown. The mixin then fails the click
     * on the client. Sneaking lets it through (as Simon Says).
     */
    public static boolean shouldBlockClick(BlockPos pos, boolean sneaking) {
        TicTacToeSolverConfig cfg = TicTacToeSolverConfig.getInstance();
        int[] cr = boardCr;
        BlockPos target = currentTarget();
        // Sneak To Override: sneaking lets a click through only while that setting is on.
        sneaking = sneaking && cfg.isSneakOverride();
        if (!cfg.isEnabled() || !cfg.isPreventMisclicks() || sneaking || cr == null || target == null || pos == null
                || pos.equals(target)) {
            if (sneaking && cfg.isEnabled() && cfg.isPreventMisclicks() && cr != null && target != null && pos != null
                    && !pos.equals(target)) {
                for (int i = 0; i < 9; i++) {
                    if (pos.equals(indexToPos(i, cr))) {
                        LOGGER.info("[TicTacToeSolver] misclick let through: square {} at {} while the target is {} -"
                                + " sneaking overrides Prevent Misclicks", i, pos.toShortString(), target.toShortString());
                        break;
                    }
                }
            } else if (pos != null && target != null && pos.equals(target) && cfg.isEnabled()) {
                LOGGER.info("[TicTacToeSolver] click on the target square {} ({})", pos.toShortString(),
                        target.equals(bestMove) ? "best move" : "prediction");
            }
            return false;
        }
        for (int i = 0; i < 9; i++) {
            if (pos.equals(indexToPos(i, cr))) {
                blockedClicks++;
                LOGGER.info("[TicTacToeSolver] misclick blocked: clicked square {} at {}, expected {} ({}) - click failed"
                                + " on the client, nothing sent ({} blocked so far)", i, pos.toShortString(),
                        target.toShortString(), target.equals(bestMove) ? "best move" : "prediction", blockedClicks);
                return true;
            }
        }
        return false;
    }

    /** How many clicks Prevent Misclicks has stopped (the testkit reads it). */
    public static int blockedClicks() { return blockedClicks; }

    private static BlockPos indexToPos(int i, int[] cr) { return PuzzleCoords.real(8, 72 - (i / 3), 17 - (i % 3), cr); }

    /**
     * The dungeon sim's board, read off the nine cells themselves: red concrete is the computer's X, lime concrete the player's O; an unplayed cell is
     * the room's stone button and counts as empty.
     *
     * @return how many cells are marked
     */
    private static int readSimBoard(ClientLevel level, int[] cr, char[] board) {
        int marks = 0;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                // The cell, or the wall one block behind it (x=7): the sim paints a played cell's mark on the wall.
                char mark = simMark(level.getBlockState(PuzzleCoords.real(8, 72 - row, 17 - col, cr)));
                if (mark == EMPTY) {
                    mark = simMark(level.getBlockState(PuzzleCoords.real(7, 72 - row, 17 - col, cr)));
                }
                if (mark != EMPTY) {
                    board[row * 3 + col] = mark;
                    marks++;
                }
            }
        }
        return marks;
    }

    private static char simMark(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(com.killer560.hub.compat.McBlocks.RED_CONCRETE) ? 'X'
                : state.is(com.killer560.hub.compat.McBlocks.LIME_CONCRETE) ? 'O' : EMPTY;
    }

    private static Integer getBestMove(char[] board, boolean isPlayer) {
        int bestScore = isPlayer ? -1000 : 1000;
        Integer bestIndex = null;
        for (int i : MOVE_ORDER) {
            if (board[i] != EMPTY) continue;
            board[i] = isPlayer ? 'O' : 'X';
            int score = alphaBeta(board, 0, -1000, 1000, !isPlayer);
            board[i] = EMPTY;
            if (isPlayer && score > bestScore) {
                bestScore = score;
                bestIndex = i;
            } else if (!isPlayer && score < bestScore) {
                bestScore = score;
                bestIndex = i;
            }
        }
        return bestIndex;
    }

    private static int alphaBeta(char[] board, int depth, int alpha, int beta, boolean maximising) {
        int score = getScore(board);
        if (score != 0) return score + (score > 0 ? -depth : depth);
        boolean full = true;
        for (char c : board) {
            if (c == EMPTY) {
                full = false;
                break;
            }
        }
        if (full) return 0;
        int a = alpha;
        int b = beta;
        int best = maximising ? -1000 : 1000;
        for (int i : MOVE_ORDER) {
            if (board[i] != EMPTY) continue;
            board[i] = maximising ? 'O' : 'X';
            int s = alphaBeta(board, depth + 1, a, b, !maximising);
            board[i] = EMPTY;
            if (maximising) {
                best = Math.max(best, s);
                a = Math.max(a, best);
            } else {
                best = Math.min(best, s);
                b = Math.min(b, best);
            }
            if (b <= a) break;
        }
        return best;
    }

    /** Only the clickable thing, like Simon Says: a button there -> its real shape; else the item frame's own thin box; with neither, nothing. */
    private static void drawCell(LevelRenderContext context, int slot, BlockPos pos, float r, float g, float b, float thickness) {
        Minecraft client = Minecraft.getInstance();
        AABB box = null;
        if (client.level != null) {
            var shape = client.level.getBlockState(pos).getShape(client.level, pos);
            if (!shape.isEmpty()) {
                box = shape.bounds().move(pos);
            } else {
                for (ItemFrame frame : client.level.getEntitiesOfClass(ItemFrame.class, new AABB(pos))) {
                    if (frame.blockPosition().equals(pos)) {
                        box = frame.getBoundingBox();
                        break;
                    }
                }
            }
        }
        if (box == null) return;
        SolverEspRender.renderStyled(SolverEspConfig.Solver.TIC_TAC_TOE, slot, context, box, r, g, b, 0.5f, 0.9f, thickness);
    }

    private static int getScore(char[] board) {
        for (int i = 0; i < WIN_SETS.length; i += 3) {
            char c = board[WIN_SETS[i]];
            if (c != EMPTY && c == board[WIN_SETS[i + 1]] && c == board[WIN_SETS[i + 2]]) return c == 'X' ? -10 : 10;
        }
        return 0;
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!TicTacToeSolverConfig.getInstance().isEnabled()) return;
        BlockPos best = bestMove;
        if (best != null) {
            drawCell(context, 0, best, 0.33f, 1.0f, 0.33f, 3f);
        }
        BlockPos predicted = predictedMove;
        if (predicted != null && TicTacToeSolverConfig.getInstance().isShowPrediction()) {
            drawCell(context, 1, predicted, 1.0f, 1.0f, 0.33f, 2f);
        }
    }

    private static void reset() {
        lastBoardHash = 0;
        bestMove = null;
        predictedMove = null;
    }
}
