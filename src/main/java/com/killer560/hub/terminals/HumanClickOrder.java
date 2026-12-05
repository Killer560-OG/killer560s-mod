package com.killer560.hub.terminals;

import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stream Safe's choice of WHICH slot to go for next. It only chooses among slots the Terminal Solver highlights now with no
 * click waiting on the server, so every order is a valid solve: Panes, Select and Starts With take any order, Rubix panes
 * cycle independently, Numbers has one fixed order (the cursor heads for the next number while the primary is unanswered).
 * A slot that still needs clicks (a Rubix pane needing 2) stays the target.
 * <p>
 * The habit, rolled once per terminal and drifting: nearest next slot (sometimes the second nearest), a reading-order sweep
 * flipping direction per row, a column sweep, or SPOTTED (the order things are noticed: near ones likelier, often a jump).
 */
final class HumanClickOrder {

    private static final int GRID_COLUMNS = 9;
    private static final int NEAREST = 0;
    private static final int ROWS = 1;
    private static final int COLUMNS = 2;
    private static final int SPOTTED = 3;

    private static int committed = -1;
    private static int lastSlot = -1;
    private static int style = NEAREST;
    private static float skipChance = 0.12f;
    private static boolean reverse;
    private static boolean firstLeftToRight = true;

    /** Picks so far whose slot was not the first in plain reading order (testkit 280-285 read it). */
    static int picks;
    static int picksNotReadingOrder;

    private HumanClickOrder() {
    }

    /** A new terminal: a fresh habit. */
    static void begin() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float roll = r.nextFloat();
        style = roll < 0.35f ? NEAREST : roll < 0.55f ? ROWS : roll < 0.7f ? COLUMNS : SPOTTED;
        skipChance = 0.06f + 0.14f * r.nextFloat();
        reverse = r.nextFloat() < 0.35f;
        firstLeftToRight = r.nextFloat() < 0.6f;
        committed = -1;
        lastSlot = -1;
    }

    /** A quick reopen of the same terminal: clicks start over, the habit stays. */
    static void resetClicks() { committed = -1; }

    /** The slot just clicked; {@code needsMore} keeps it as the target (the cursor stays on it). */
    static void clicked(int slot, boolean needsMore) {
        lastSlot = slot;
        committed = needsMore ? slot : -1;
    }

    /**
     * @param waiting slots with a click the server has not answered yet (and not overdue)
     * @return the slot the cursor should head for, or -1 for none.
     */
    static int next(TerminalType type, Map<Integer, TerminalSolverFeature.SlotHighlight> highlights,
                    java.util.function.IntPredicate waiting) {
        if (highlights.isEmpty()) {
            committed = -1;
            return -1;
        }
        if (type == TerminalType.NUMBERS) {
            int primary = -1;
            int following = -1;
            for (Map.Entry<Integer, TerminalSolverFeature.SlotHighlight> e : highlights.entrySet()) {
                if (e.getValue().primary()) {
                    primary = e.getKey();
                } else if (following < 0) {
                    following = e.getKey();
                }
            }
            return primary >= 0 && waiting.test(primary) && following >= 0 ? following : primary;
        }
        // Stay on a slot that still needs clicks; unanswered, it can read empty (Rubix's PICKUP is predicted), so that keeps it too.
        if (committed >= 0 && (highlights.containsKey(committed) || waiting.test(committed))) return committed;
        committed = -1;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (r.nextFloat() < 0.08f) {
            // Habits drift mid-board.
            style = r.nextInt(4);
        }
        int fromCol;
        int fromRow;
        if (lastSlot >= 0) {
            fromCol = lastSlot % GRID_COLUMNS;
            fromRow = lastSlot / GRID_COLUMNS;
        } else {
            // First pick: from the middle of the board, where the pointer starts.
            int sc = 0;
            int sr = 0;
            int n = 0;
            for (int slot : highlights.keySet()) {
                sc += slot % GRID_COLUMNS;
                sr += slot / GRID_COLUMNS;
                n++;
            }
            fromCol = Math.round(sc / (float) n);
            fromRow = Math.round(sr / (float) n);
        }
        int best = -1;
        float bestKey = Float.MAX_VALUE;
        int second = -1;
        float secondKey = Float.MAX_VALUE;
        int readingFirst = -1;
        for (int slot : highlights.keySet()) {
            if (waiting.test(slot)) continue;
            if (readingFirst < 0 || slot < readingFirst) {
                readingFirst = slot;
            }
            float key = key(slot, fromCol, fromRow);
            if (key < bestKey) {
                second = best;
                secondKey = bestKey;
                best = slot;
                bestKey = key;
            } else if (key < secondKey) {
                second = slot;
                secondKey = key;
            }
        }
        if (best < 0) return -1;
        int pick = best;
        if (second >= 0 && r.nextFloat() < skipChance) {
            pick = second;
        }
        picks++;
        if (pick != readingFirst) {
            picksNotReadingOrder++;
        }
        committed = pick;
        return pick;
    }

    /** Smaller is sooner, for the current habit. */
    private static float key(int slot, int fromCol, int fromRow) {
        int col = slot % GRID_COLUMNS;
        int row = slot / GRID_COLUMNS;
        switch (style) {
            case ROWS -> {
                int r = reverse ? -row : row;
                boolean ltr = (Math.floorMod(row, 2) == 0) == firstLeftToRight;
                return r * 100f + (ltr ? col : -col);
            }
            case COLUMNS -> {
                int c = reverse ? -col : col;
                boolean down = (Math.floorMod(col, 2) == 0) == firstLeftToRight;
                return c * 100f + (down ? row : -row);
            }
            case SPOTTED -> {
                float dc = col - fromCol;
                float dr = row - fromRow;
                return (dc * dc + 1.15f * dr * dr + 0.5f) * (0.25f + 1.5f * ThreadLocalRandom.current().nextFloat());
            }
            default -> {
                float dc = col - fromCol;
                float dr = row - fromRow;
                // Rows weigh a little more; the tiny bias breaks ties.
                return dc * dc + 1.15f * dr * dr + (reverse ? -0.01f * col : 0.01f * col);
            }
        }
    }
}
