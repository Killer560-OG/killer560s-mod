package com.killer560.hub.puzzlesolvers;

import java.util.Arrays;

/**
 * The Water Board's water plane as last read, and when each cell changed: from those comes the {@link WaterFlowModel} of the board as it
 * stands. Cells are numbered row by row from the bottom left. No Minecraft types.
 */
final class WaterPlane {

    static final int W = 25;
    static final int H = 26;
    private static final long NEVER = Long.MIN_VALUE / 2;

    /** Cells each lever moves, by lever index in the order the server moves them, and the outlet of each color. */
    final int[][] gates;
    final int[] outlets;
    /** Each lever's lowest cell, -1 without one: some levers open one cell and fill another, this one tells which way a lever stands. */
    private final int[] lowest;
    private final byte[] kind = new byte[W * H];
    private final byte[] level = new byte[W * H];
    /** The board with nothing in it: every model starts as a copy of it. */
    private final WaterFlowModel blank;
    /**
     * The tick a cell's water runs next for all that was seen changing ({@link #NEVER}: it stands), or an ore on its way into a dry cell is
     * there; and its turn among those of that tick.
     */
    private final long[] due = new long[W * H];
    private final int[] turn = new int[W * H];
    private int turns;
    /** Cells the last read saw change that {@link #take()} has still to look at, and the ones of them that were dry: only those are filled by other water. */
    private final boolean[] changed = new boolean[W * H];
    private final boolean[] wasDry = new boolean[W * H];
    private boolean anyChanged;
    private final long[] queue = new long[W * H];
    private long readTick = -1;
    private long changedAt;
    /** The last read more than two ticks after the one before it: what it saw change may have changed that much earlier. */
    private long hitch;
    /** The tick a gate was last seen moving, and the tick water was last seen coming to an outlet, which moves its door. */
    long gateMovedAt = -1;
    long outletWetAt = NEVER;

    WaterPlane(int dirMinusX, int dirPlusX, int[][] gates, int[] outlets) {
        this.gates = gates;
        this.outlets = outlets;
        lowest = Arrays.stream(gates).mapToInt(g -> Arrays.stream(g).min().orElse(-1)).toArray();
        Arrays.fill(due, NEVER);
        blank = new WaterFlowModel(W, H, dirMinusX, dirPlusX, gates);
        Arrays.fill(blank.frozen, W * (H - 1), W * H, true); // the water above the gate never changes
        blank.now = 1;
    }

    /** A read of the plane at server tick {@code tick} begins; {@link #see} follows for every cell. */
    void read(long tick) {
        take();
        if (tick - readTick > 2) hitch = tick;
        readTick = tick;
    }

    /** What stands in a cell at this read: a kind of {@link WaterFlowModel}, and for water the level (0-15) of its block. */
    void see(int cell, byte k, byte lv, boolean first) {
        byte was = kind[cell];
        if (k == was && lv == level[cell]) return;
        kind[cell] = k;
        level[cell] = lv;
        if (first) return;
        changedAt = readTick;
        changed[cell] = anyChanged = true;
        wasDry[cell] = was == WaterFlowModel.AIR;
        if ((k == WaterFlowModel.SOLID) != (was == WaterFlowModel.SOLID)) gateMovedAt = readTick;
        if (cell < W && k == WaterFlowModel.WATER && was != k) outletWetAt = readTick;
    }

    /**
     * Works out when each cell's water runs next, from what the last read saw change. The cells that ran are gone through in the server's own
     * order: which water still hears of a change, and which of two flows comes first, goes by it.
     */
    private void take() {
        if (anyChanged) {
            anyChanged = false;
            take(gates[WaterFlowModel.WATER_LEVER][0], readTick - 1);
            int n = queue(readTick - WaterFlowModel.DELAY + 1, readTick);
            for (int k = 0; k < n; k++) {
                int i = (int) (queue[k] & 0xFFF);
                if (kind[i] == WaterFlowModel.SOLID) continue;
                long at = due[i]; // it changed itself, then filled the dry cell below it or those beside it
                due[i] = NEVER;
                if (!wasDry[i]) take(i, at);
                fill(i - W, at);
                fill(blank.sides[2 * i], at);
                fill(blank.sides[2 * i + 1], at);
            }
            for (int[] g : gates) for (int i : g) take(i, readTick);
            for (int i = 0; i < changed.length; i++) take(i, readTick);
        }
        for (int[] g : gates) {
            for (int i : g) {
                if (kind[i] != WaterFlowModel.SOLID || due[i] == NEVER || due[i] > readTick) continue;
                wakeAround(i, due[i] + WaterFlowModel.DELAY); // the ore is there
                due[i] = NEVER;
            }
        }
        for (int i = 0; i < due.length; i++) if (due[i] < readTick) due[i] = NEVER; // it ran and changed nothing; one due at the read itself may not show yet
    }

    private void fill(int i, long ran) {
        if (i >= 0 && wasDry[i]) take(i, ran);
    }

    /** A cell that changed at tick {@code ran}. */
    private void take(int i, long ran) {
        if (!changed[i]) return;
        changed[i] = false;
        long at = ran + WaterFlowModel.DELAY;
        if (kind[i] == WaterFlowModel.WATER) {
            due[i] = at;
            turn[i] = turns++;
            if (i == gates[WaterFlowModel.WATER_LEVER][0]) return;
        } else {
            due[i] = NEVER;
            if (kind[i] == WaterFlowModel.SOLID && wasDry[i]) {
                due[i] = ran + WaterFlowModel.ORE_MOVES;
                return;
            }
        }
        wakeAround(i, at);
    }

    /** The standing water around a cell runs at tick {@code at}. */
    private void wakeAround(int i, long at) {
        for (int k = 4 * i; k < 4 * i + 4; k++) {
            int c = blank.around[k];
            if (c < 0 || kind[c] != WaterFlowModel.WATER || due[c] != NEVER) continue;
            due[c] = at;
            turn[c] = turns++;
        }
    }

    /** Puts the cells due from one tick to another in {@link #queue}, first come first (the cell in the low 12 bits); their number. */
    private int queue(long from, long to) {
        int n = 0;
        for (int i = 0; i < due.length; i++) if (due[i] >= from && due[i] <= to) queue[n++] = due[i] - from << 48 | (long) turn[i] << 12 | i;
        Arrays.sort(queue, 0, n);
        return n;
    }

    long readTick() { return readTick; }

    /** Whether the last read can be judged: none was missed just before it, and no outlet got wet so lately that its door may still have to move. */
    boolean steady() { return readTick - outletWetAt > WaterReplanner.DOOR_TICKS && readTick - hitch >= WaterFlowModel.DELAY; }

    /** Whether no cell changed in the last {@code quiet} ticks. */
    boolean settled(int quiet) { return readTick - changedAt >= quiet; }

    /** The levers whose gate stands open (for the water lever: the water runs), a bit each. */
    int gateMask() {
        int mask = 0;
        for (int i = 0; i < lowest.length; i++) if (lowest[i] >= 0 && kind[lowest[i]] != WaterFlowModel.SOLID) mask |= 1 << i;
        return mask;
    }

    /** The model of the board as last read: its tick t runs t ticks after that read. The water still to run for the last changes is put back. */
    WaterFlowModel model() {
        take();
        WaterFlowModel m = blank.copy();
        System.arraycopy(kind, 0, m.kind, 0, kind.length);
        System.arraycopy(level, 0, m.level, 0, level.length);
        int n = queue(readTick, readTick + WaterFlowModel.DELAY + WaterFlowModel.ORE_MOVES); // from the read itself: what runs then may not show here yet
        for (int k = 0; k < n; k++) {
            int i = (int) (queue[k] & 0xFFF);
            int delay = (int) Math.max(0, due[i] - readTick - 1);
            if (kind[i] == WaterFlowModel.SOLID) m.schedule(kind.length + i, delay);
            else m.wake(i, delay);
        }
        return m;
    }

    /**
     * The last read for the log, top row first: # solid, . air, S source, F falling, 1-7 that much water, a-g falling with 7-1 of it; then the
     * cells whose last change has still to reach the water, as x,y:ticks until it does.
     */
    @Override
    public String toString() {
        StringBuilder s = new StringBuilder();
        for (int y = H - 1; y >= 0; y--) {
            for (int i = y * W; i < (y + 1) * W; i++) {
                s.append(kind[i] == WaterFlowModel.SOLID ? '#' : kind[i] == WaterFlowModel.AIR ? '.' : "S7654321Fabcdefg".charAt(level[i]));
            }
            s.append('\n');
        }
        s.append("pending ");
        for (int i = 0; i < due.length; i++) {
            if (due[i] > readTick) s.append(i % W).append(',').append(i / W).append(':').append(due[i] - readTick).append(' ');
        }
        return s.toString();
    }
}
