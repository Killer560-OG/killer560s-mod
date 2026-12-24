package com.killer560.hub.puzzlesolvers;

import java.util.Arrays;

/**
 * The Water Board's water plane (room-relative z 26) as a grid, run by the water rules Hypixel's servers follow: those of Minecraft 1.8
 * (BlockDynamicLiquid and BlockStaticLiquid, ported), not today's. A cell that takes a new level lets the cells around it know and ticks again
 * {@link #DELAY} ticks later; falling water carries the level it fell from, so a cut-off column fades cell by cell. The glass in front and the
 * board behind hold no water, so only the plane's own four neighbors matter. Only luck is left out: flowing water also takes a random tick
 * there now and then, which moves it on a few ticks early. No Minecraft types: the planner copies it thousands of times off-thread.
 */
public final class WaterFlowModel {

    public static final byte AIR = 0;
    public static final byte SOLID = 1;
    public static final byte WATER = 2;

    /** Ticks from a change to the water beside it moving. */
    static final int DELAY = 5;
    /** The lever that opens the water: it acts as the click comes in, every other one through pistons at the end of that tick. */
    static final int WATER_LEVER = 6;
    /** Ticks an ore block takes to come to rest: only then does the water beside a cell that was dry hear of it. */
    static final int ORE_MOVES = 2;
    private static final int SLOPE_FIND = 4;
    /** The slope distance of a side water cannot enter: more than that of one it can with no way down near (1000). */
    private static final int NO_WAY = 1001;
    private static final int FALLING = 8;

    final int w;
    final int h;
    final byte[] kind;
    /** Of a water cell: 0 a source, 1-7 its distance from one, 8-15 falling, 8 more than the level it fell from. */
    final byte[] level;
    /** Water that ticks once more; the rest stands still until something beside it changes. */
    private final boolean[] flowing;
    private final boolean[] pending;
    /** Cells above the gate that feed it: they spread but never change. */
    final boolean[] frozen;
    /** Cells each lever moves, by lever index. */
    final int[][] gates;
    /** Each cell's four neighbors (-1: none) in the order a 1.8 server tells them of a change: west, east, down, up, north, south. */
    final short[] around;
    /** Each cell's two sides, the one 1.8 flows into first ahead (north, south, west, east). */
    final short[] sides;
    long now;
    /** The levers clicked since the last tick, a bit each: their gates move at the end of the next one. */
    private int clicked;

    private long[] heap = new long[64];
    private int heapSize;
    private long seq;

    /** @param dirMinusX world direction (Minecraft's number) of the plane's -x neighbor, {@code dirPlusX} of its +x one */
    public WaterFlowModel(int w, int h, int dirMinusX, int dirPlusX, int[][] gates) {
        this.w = w;
        this.h = h;
        int n = w * h;
        kind = new byte[n];
        level = new byte[n];
        flowing = new boolean[n];
        frozen = new boolean[n];
        pending = new boolean[2 * n];
        this.gates = gates;
        Arrays.fill(kind, SOLID);
        around = new short[4 * n];
        sides = new short[2 * n];
        boolean minusFirst = dirMinusX < dirPlusX;
        for (int i = 0; i < n; i++) {
            short minus = (short) (i % w > 0 ? i - 1 : -1);
            short plus = (short) (i % w < w - 1 ? i + 1 : -1);
            sides[2 * i] = minusFirst ? minus : plus;
            sides[2 * i + 1] = minusFirst ? plus : minus;
            int side = dirMinusX > 3 ? 0 : 2; // west and east hear of it before the cells below and above, north and south after
            around[4 * i + side] = sides[2 * i];
            around[4 * i + side + 1] = sides[2 * i + 1];
            around[4 * i + 2 - side] = (short) (i >= w ? i - w : -1);
            around[4 * i + 3 - side] = (short) (i + w < n ? i + w : -1);
        }
    }

    private WaterFlowModel(WaterFlowModel o) {
        w = o.w;
        h = o.h;
        kind = o.kind.clone();
        level = o.level.clone();
        flowing = o.flowing.clone();
        frozen = o.frozen;
        pending = o.pending.clone();
        gates = o.gates;
        around = o.around;
        sides = o.sides;
        now = o.now;
        clicked = o.clicked;
        heap = Arrays.copyOf(o.heap, Math.max(16, o.heapSize));
        heapSize = o.heapSize;
        seq = o.seq;
    }

    public WaterFlowModel copy() { return new WaterFlowModel(this); }

    /** Makes this a copy of {@code o}, a model of the same board, without a new object: a search runs thousands on one. */
    WaterFlowModel set(WaterFlowModel o) {
        int n = kind.length;
        System.arraycopy(o.kind, 0, kind, 0, n);
        System.arraycopy(o.level, 0, level, 0, n);
        System.arraycopy(o.flowing, 0, flowing, 0, n);
        System.arraycopy(o.pending, 0, pending, 0, 2 * n);
        if (heap.length < o.heapSize) heap = new long[o.heap.length];
        System.arraycopy(o.heap, 0, heap, 0, o.heapSize);
        heapSize = o.heapSize;
        now = o.now;
        clicked = o.clicked;
        seq = o.seq;
        return this;
    }

    public boolean solid(int i) { return kind[i] == SOLID; }

    /** The level (0-15) of the water in a cell, -1 for none. */
    public int level(int i) { return kind[i] == WATER ? level[i] : -1; }

    public long now() { return now; }

    /** Water told of a change beside it {@code delay} ticks before it ticks; nothing for water that is flowing already. */
    void wake(int i, int delay) {
        if (kind[i] != WATER || flowing[i]) return;
        flowing[i] = true;
        schedule(i, delay);
    }

    void schedule(int i, int delay) {
        if (pending[i]) return;
        pending[i] = true;
        if (heapSize == heap.length) heap = Arrays.copyOf(heap, heapSize * 2);
        long key = ((now + delay) << 40) | ((seq++ & 0xFFFFFFFL) << 12) | i;
        int k = heapSize++;
        while (k > 0) {
            int p = (k - 1) >> 1;
            if (heap[p] <= key) break;
            heap[k] = heap[p];
            k = p;
        }
        heap[k] = key;
    }

    private long pop() {
        long top = heap[0];
        long last = heap[--heapSize];
        int k = 0;
        while (true) {
            int c = 2 * k + 1;
            if (c >= heapSize) break;
            if (c + 1 < heapSize && heap[c + 1] < heap[c]) c++;
            if (heap[c] >= last) break;
            heap[k] = heap[c];
            k = c;
        }
        if (heapSize > 0) heap[k] = last;
        return top;
    }

    /** Whether any water still moves: false once the board has settled. */
    public boolean busy() { return heapSize > 0 || clicked != 0; }

    /** A hash of every cell, for telling two boards at rest apart. */
    public long stateHash() { return Arrays.hashCode(kind) * 1_000_003L + Arrays.hashCode(level); }

    /** Runs the water due this tick, then the gates of the levers clicked before it, and moves the clock on by one. */
    public void step() {
        int count = 0;
        int[] run = scratch;
        while (heapSize > 0 && (heap[0] >>> 40) <= now) {
            int i = (int) (pop() & 0xFFF);
            pending[i] = false;
            if (count == run.length) run = scratch = Arrays.copyOf(run, count * 2);
            run[count++] = i;
        }
        int n = kind.length;
        for (int k = 0; k < count; k++) if (run[k] < n) tick(run[k]);
        for (; clicked != 0; clicked &= clicked - 1) move(Integer.numberOfTrailingZeros(clicked));
        for (int k = 0; k < count; k++) if (run[k] >= n) wakeAround(run[k] - n, DELAY); // an ore came to rest
        now++;
    }

    private int[] scratch = new int[64];

    /** A lever is clicked, just before the tick that runs next: the water lever lets the water in or shuts it at once, the gates of the others move after that tick. */
    public void toggle(int lever) {
        if (lever != WATER_LEVER) {
            clicked ^= 1 << lever;
            return;
        }
        for (int i : gates[lever]) {
            boolean shut = kind[i] == SOLID;
            kind[i] = shut ? WATER : SOLID;
            level[i] = 0;
            flowing[i] = false;
            if (shut) wake(i, DELAY - 1);
            else wakeAround(i, DELAY - 1);
        }
    }

    /** The pistons of a lever: an open cell (or its water) is filled by the ore, a filled one opened. */
    private void move(int lever) {
        for (int i : gates[lever]) {
            boolean dry = kind[i] == AIR;
            kind[i] = kind[i] == SOLID ? AIR : SOLID;
            level[i] = 0;
            flowing[i] = false;
            if (dry) schedule(kind.length + i, ORE_MOVES);
            else wakeAround(i, DELAY);
        }
    }

    private void wakeAround(int i, int delay) {
        for (int k = 4 * i, end = k + 4; k < end; k++) if (around[k] >= 0) wake(around[k], delay);
    }

    /** A cell gets water of a level: it ticks {@link #DELAY} later, and the water around it hears of it. */
    private void fill(int i, int lv) {
        kind[i] = WATER;
        level[i] = (byte) lv;
        flowing[i] = true;
        schedule(i, DELAY);
        wakeAround(i, DELAY);
    }

    /** The level the water of a cell should have by the cells around it: -1 for none. */
    private int nextLevel(int i) {
        int above = i + w < kind.length ? i + w : -1;
        int a = sides[2 * i];
        int b = sides[2 * i + 1];
        int la = a >= 0 && kind[a] == WATER ? level[a] : -1;
        int lb = b >= 0 && kind[b] == WATER ? level[b] : -1;
        if (la == 0 && lb == 0 && (i < w || kind[i - w] == SOLID || kind[i - w] == WATER && level[i - w] == 0)) return 0;
        if (above >= 0 && kind[above] == WATER) return level[above] >= FALLING ? level[above] : level[above] + FALLING;
        if (la >= FALLING) la = 0;
        if (lb >= FALLING) lb = 0;
        int least = la < 0 ? lb : lb < 0 ? la : Math.min(la, lb);
        return least < 0 || least >= 7 ? -1 : least + 1;
    }

    private void tick(int i) {
        if (kind[i] != WATER || !flowing[i]) return;
        int lv = level[i];
        int next = lv == 0 || frozen[i] ? lv : nextLevel(i);
        if (next == lv) {
            flowing[i] = false;
        } else if (next < 0) {
            kind[i] = AIR;
            level[i] = 0;
            flowing[i] = false;
            wakeAround(i, DELAY);
        } else {
            fill(i, next);
        }
        int below = i - w;
        if (below >= 0 && kind[below] == AIR) {
            fill(below, next >= FALLING ? next : next + FALLING); // 1.8 lets water that just dried fall once more, as level 7
        } else if (next == 0 || next > 0 && !hole(i)) {
            spread(i, next >= FALLING ? 1 : next + 1);
        }
    }

    /** Whether what is under a cell takes water. */
    private boolean hole(int i) { return i >= w && kind[i - w] != SOLID; }

    /** Not a wall and not a source: water looks for a way down through it. */
    private boolean passable(int i) { return i >= 0 && kind[i] != SOLID && !(kind[i] == WATER && level[i] == 0); }

    /** Water of level {@code lv} goes to the side with the shorter way down, or to both. */
    private void spread(int i, int lv) {
        if (lv >= FALLING) return;
        int a = sides[2 * i];
        int b = sides[2 * i + 1];
        int slopeA = !passable(a) ? NO_WAY : hole(a) ? 0 : slope(a, a - i);
        int slopeB = !passable(b) ? NO_WAY : hole(b) ? 0 : slope(b, b - i);
        boolean toA = slopeA < NO_WAY && slopeA <= slopeB && kind[a] == AIR;
        boolean toB = slopeB < NO_WAY && slopeB <= slopeA && kind[b] == AIR;
        if (toA) fill(a, lv);
        if (toB) fill(b, lv);
    }

    /** Cells from {@code i} on, a side step {@code by} each, to the first with a way down; 1000 when there is none near. The plane's outer columns are wall. */
    private int slope(int i, int by) {
        for (int pass = 1; pass <= SLOPE_FIND; pass++) {
            i += by;
            if (!passable(i)) return 1000;
            if (hole(i)) return pass;
        }
        return 1000;
    }
}
