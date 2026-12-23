package com.killer560.hub.islands;

import java.util.Arrays;

/**
 * The notes of one Melody's Harp song, read one slot packet at a time: rows 0-3 hold falling notes (colored wool, slots
 * 1-7, 10-16, 19-25, 28-34), row 4 is the click row (quartz, slots 37-43), row 5 marks the missed notes (wool, slots 46-52).
 * A row is a mask, bit 0 its left column.
 *
 * <p>Hypixel moves every row in one server tick and sends the changed slots in slot order, but the first of them often comes
 * alone, the rest 20 to 165 ms later. That first packet already says that the server moved the whole board, so from then on
 * {@link #row} is the last whole board a step further down, never the half-updated menu: that still shows the note just
 * played, and a second click on it is a wrong click.
 */
final class HarpBoard {

    private static final int CLICK_ROW = 4;
    /** Two changes closer than this are one step unless the slots say otherwise. */
    static final long MIN_STEP_MS = 150;
    /** A mark shows for one step of 250 ms or more; where a late click still counted it is gone within 100. */
    private static final long MARK_STAYS_MS = 170;

    /** What the packets so far show, and what they showed when the current step began. */
    private final int[] shown = new int[CLICK_ROW + 1];
    private final int[] old = new int[CLICK_ROW + 1];
    /** Notes clicked: those of {@link #old}, and those of the rows that came in above it. */
    private final int[] oldDone = new int[CLICK_ROW + 1];
    private final int[] newDone = new int[CLICK_ROW + 1];
    /** Rows the board moved down since {@link #old}; past the click row nothing of it is left and the packets are the board. */
    private int moved;
    private int lastSlot;
    private long stepAt;
    private int steps;
    /** The marked columns, when the last mark came (ms), and whether one stayed until the next step. */
    private int marks;
    private long markAt;
    private boolean missed;

    /** A song just opened: its first board comes slot by slot too, and is no step. */
    void start(long now) {
        Arrays.fill(shown, 0);
        Arrays.fill(newDone, 0);
        moved = CLICK_ROW + 1;
        lastSlot = -1;
        stepAt = now;
        steps = 0;
        marks = 0;
        missed = false;
    }

    /** A slot of columns 1-7 of rows 0-5 shows a note or a mark, or none, by a packet that arrived at {@code at}. */
    void slot(int slot, boolean note, long at) {
        int row = slot / 9;
        int bit = 1 << slot % 9 - 1;
        if (row > CLICK_ROW) {
            marks = note ? marks | bit : marks & ~bit;
            markAt = note ? at : markAt;
            return;
        }
        if ((shown[row] & bit) != 0 == note) {
            return;
        }
        // A step's slots come in order, so one at or before the last is the next step's. So is any change to a board that
        // came whole already; what enters the top row nothing foretells, so there only the time tells.
        if (slot <= lastSlot || whole() && (row > 0 && moved <= CLICK_ROW || at - stepAt >= MIN_STEP_MS)) {
            for (int r = CLICK_ROW; r >= 0; r--) {
                oldDone[r] = done(r);
                old[r] = shown[r];
                newDone[r] = 0;
            }
            moved = 1;
            stepAt = at;
            steps++;
            missed |= marks != 0;
        }
        shown[row] ^= bit;
        lastSlot = slot;
        while (moved <= CLICK_ROW && !fits(row, bit)) { // several steps in one update
            moved++;
            steps++;
        }
    }

    /** Whether the packets show the whole step (its top row aside). */
    private boolean whole() {
        for (int r = 1; r <= CLICK_ROW; r++) {
            if (row(r) != shown[r]) {
                return false;
            }
        }
        return true;
    }

    /** Whether the packets, the last of them this slot's, show what the old board {@link #moved} rows down has there. */
    private boolean fits(int row, int bit) {
        for (int r = moved; r <= row; r++) {
            if (((row(r) ^ shown[r]) & (r < row ? -1 : 2 * bit - 1)) != 0) {
                return false;
            }
        }
        return true;
    }

    /** The notes the server has in a row. */
    private int row(int r) {
        return r < moved ? shown[r] : old[r - moved];
    }

    private int done(int r) {
        return r < moved ? newDone[r] : oldDone[r - moved];
    }

    /** The notes {@code up} rows above the click row that got no click yet. */
    int waiting(int up) {
        return row(CLICK_ROW - up) & ~done(CLICK_ROW - up);
    }

    /** A click went out for the note {@code up} rows above the click row in column {@code col} (0-6). */
    void clicked(int up, int col) {
        int r = CLICK_ROW - up;
        if (r < moved) {
            newDone[r] |= 1 << col;
        } else {
            oldDone[r - moved] |= 1 << col;
        }
    }

    /** Whether a note of the song was missed for good. */
    boolean missed(long now) {
        return missed || marks != 0 && now - markAt >= MARK_STAYS_MS;
    }

    /** When the current step's first packet arrived (ms). */
    long stepAt() {
        return stepAt;
    }

    /** Steps since the song opened. */
    int steps() {
        return steps;
    }
}
