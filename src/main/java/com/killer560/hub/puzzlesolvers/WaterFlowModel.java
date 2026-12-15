package com.killer560.hub.puzzlesolvers;

import java.util.Arrays;

/**
 * The Water Board's water plane (room-relative z 26) as a grid, run by vanilla's own fluid rules (FlowingFluid / WaterFluid
 * of 26.x, ported): tick delay 5, drop-off 1, slope distance 4, falling water 8, source conversion, and the scheduled-tick
 * queue with its per-cell dedupe and first-scheduled-first-run order. The glass in front and the board behind hold no water,
 * so only the plane's own four neighbors matter. No Minecraft types: the planner copies it thousands of times off-thread.
 */
public final class WaterFlowModel {

    public static final byte AIR = 0;
    public static final byte SOLID = 1;
    public static final byte WATER = 2;

    private static final int DELAY = 5;
    private static final int SLOPE_FIND = 4;
    /** Direction ordinals as Minecraft numbers them (DOWN 0, UP 1, NORTH 2, SOUTH 3, WEST 4, EAST 5). */
    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int[] NOTIFY_ORDER = {4, 5, 0, 1, 2, 3};

    final int w;
    final int h;
    final byte[] kind;
    /** Water amount 1..8 (a source is 8). */
    final byte[] amount;
    final boolean[] falling;
    final boolean[] source;
    /** Cells above the gate that feed it: they spread but never change. */
    final boolean[] frozen;
    /** World direction ordinal of the plane's -x and +x neighbor. */
    final int dirMinusX;
    final int dirPlusX;
    /** Cells each lever moves, by lever index. */
    final int[][] gates;
    long now;

    private long[] heap = new long[64];
    private int heapSize;
    private long seq;
    private final boolean[] pending;

    public WaterFlowModel(int w, int h, int dirMinusX, int dirPlusX, int[][] gates) {
        this.w = w;
        this.h = h;
        int n = w * h;
        kind = new byte[n];
        amount = new byte[n];
        falling = new boolean[n];
        source = new boolean[n];
        frozen = new boolean[n];
        pending = new boolean[n];
        this.dirMinusX = dirMinusX;
        this.dirPlusX = dirPlusX;
        this.gates = gates;
        Arrays.fill(kind, SOLID);
    }

    private WaterFlowModel(WaterFlowModel o) {
        w = o.w;
        h = o.h;
        kind = o.kind.clone();
        amount = o.amount.clone();
        falling = o.falling.clone();
        source = o.source.clone();
        frozen = o.frozen;
        pending = o.pending.clone();
        dirMinusX = o.dirMinusX;
        dirPlusX = o.dirPlusX;
        gates = o.gates;
        now = o.now;
        heap = Arrays.copyOf(o.heap, Math.max(16, o.heapSize));
        heapSize = o.heapSize;
        seq = o.seq;
    }

    public WaterFlowModel copy() { return new WaterFlowModel(this); }

    public int idx(int x, int y) { return y * w + x; }

    public void setAir(int x, int y) { kind[idx(x, y)] = AIR; }

    public void setSolid(int x, int y) { kind[idx(x, y)] = SOLID; }

    /** A water cell as the world shows it: amount 1..8, falling, source. */
    public void setWater(int x, int y, int amt, boolean isFalling, boolean isSource) {
        int i = idx(x, y);
        kind[i] = WATER;
        amount[i] = (byte) (isSource ? 8 : amt);
        falling[i] = isFalling;
        source[i] = isSource;
    }

    public void freeze(int x, int y) { frozen[idx(x, y)] = true; }

    public boolean water(int x, int y) { return x >= 0 && y >= 0 && x < w && y < h && kind[idx(x, y)] == WATER; }

    public boolean solid(int x, int y) { return x < 0 || y < 0 || x >= w || y >= h || kind[idx(x, y)] == SOLID; }

    public int level(int x, int y) { return water(x, y) ? amount[idx(x, y)] : 0; }

    public long now() { return now; }

    /** Schedules a tick {@code delay} ticks from now for a cell, as a block update would (ignored while one is pending). */
    public void schedule(int i, int delay) {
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

    /** Whether any fluid tick is still due: false once the water has settled. */
    public boolean busy() { return heapSize > 0; }

    /** A hash of every cell, for telling two boards at rest apart. */
    public long stateHash() {
        long hash = java.util.Arrays.hashCode(kind);
        hash = hash * 1_000_003 + java.util.Arrays.hashCode(amount);
        hash = hash * 1_000_003 + java.util.Arrays.hashCode(falling);
        return hash * 1_000_003 + java.util.Arrays.hashCode(source);
    }

    /** Runs the fluid ticks due this tick, then moves the clock on by one. */
    public void step() {
        int count = 0;
        int[] run = scratch;
        while (heapSize > 0 && (heap[0] >>> 40) <= now) {
            int i = (int) (pop() & 0xFFF);
            pending[i] = false;
            if (count == run.length) run = scratch = Arrays.copyOf(run, count * 2);
            run[count++] = i;
        }
        for (int k = 0; k < count; k++) fluidTick(run[k]);
        now++;
    }

    private int[] scratch = new int[64];

    /**
     * A lever moves its gate cells: an open cell (or its water) is filled by the ore, a filled one opened. Each is a block
     * update, so the water beside it ticks {@code delay} ticks later.
     */
    public void toggle(int lever, int delay) {
        int[] cells = gates[lever];
        if (cells == null) return;
        for (int i : cells) {
            if (kind[i] == SOLID) {
                kind[i] = AIR;
            } else {
                kind[i] = SOLID;
            }
            source[i] = false;
            falling[i] = false;
            amount[i] = 0;
            notifyNeighbors(i, delay);
        }
    }

    private int neighbor(int i, int dir) {
        int x = i % w;
        int y = i / w;
        if (dir == DOWN) return y > 0 ? i - w : -1;
        if (dir == UP) return y < h - 1 ? i + w : -1;
        if (dir == dirMinusX) return x > 0 ? i - 1 : -1;
        if (dir == dirPlusX) return x < w - 1 ? i + 1 : -1;
        return -1;
    }

    private void notifyNeighbors(int i, int delay) {
        for (int dir : NOTIFY_ORDER) {
            int n = neighbor(i, dir);
            if (n >= 0 && kind[n] == WATER) schedule(n, delay);
        }
    }

    /** setBlockAndUpdate: onPlace schedules the new water, then the six neighbors hear of it. */
    private void set(int i, byte k, int amt, boolean fall, boolean src) {
        if (kind[i] == k && (k != WATER || amount[i] == amt && falling[i] == fall && source[i] == src)) return;
        kind[i] = k;
        amount[i] = (byte) amt;
        falling[i] = fall;
        source[i] = src;
        if (k == WATER) schedule(i, DELAY);
        notifyNeighbors(i, DELAY);
    }

    // getNewLiquid's answer for a cell, packed: 0 = empty, else amount | falling << 4 | source << 5.
    private static final int F_FALL = 16;
    private static final int F_SRC = 32;

    private int newLiquid(int i) {
        int highest = 0;
        int sources = 0;
        for (int dir = 2; dir <= 5; dir++) {
            int n = neighbor(i, dir);
            if (n >= 0 && kind[n] == WATER) {
                if (source[n]) sources++;
                highest = Math.max(highest, amount[n]);
            }
        }
        if (sources >= 2) {
            int below = neighbor(i, DOWN);
            if (below < 0 || kind[below] == SOLID || kind[below] == WATER && source[below]) return 8 | F_SRC;
        }
        int above = neighbor(i, UP);
        if (above >= 0 && kind[above] == WATER) return 8 | F_FALL;
        int amt = highest - 1;
        return amt <= 0 ? 0 : amt;
    }

    private boolean sameAs(int i, int liquid) {
        if (kind[i] != WATER) return liquid == 0;
        return liquid != 0 && amount[i] == (liquid & 15) && falling[i] == ((liquid & F_FALL) != 0)
                && source[i] == ((liquid & F_SRC) != 0);
    }

    private void setLiquid(int i, int liquid) {
        if (liquid == 0) set(i, AIR, 0, false, false);
        else set(i, WATER, liquid & 15, (liquid & F_FALL) != 0, (liquid & F_SRC) != 0);
    }

    private void fluidTick(int i) {
        if (kind[i] != WATER) return;
        if (!source[i] && !frozen[i]) {
            int liquid = newLiquid(i);
            if (liquid == 0) {
                set(i, AIR, 0, false, false);
                return;
            }
            if (!sameAs(i, liquid)) {
                setLiquid(i, liquid);
                schedule(i, DELAY);
            }
        }
        spread(i);
    }

    /** canMaybePassThrough: not a source, and air or water (the only cells in the plane that hold fluid). */
    private boolean passable(int n) {
        return n >= 0 && kind[n] != SOLID && !(kind[n] == WATER && source[n]);
    }

    /** isWaterHole: what is under this cell takes water. */
    private boolean hole(int i) {
        int below = neighbor(i, DOWN);
        return below >= 0 && kind[below] != SOLID;
    }

    private void spread(int i) {
        if (kind[i] != WATER) return;
        int below = neighbor(i, DOWN);
        if (passable(below) && kind[below] == AIR) {
            setLiquid(below, newLiquid(below));
            if (sourceNeighbors(i) >= 3) spreadToSides(i);
            return;
        }
        if (source[i] || !hole(i)) spreadToSides(i);
    }

    private int sourceNeighbors(int i) {
        int count = 0;
        for (int dir = 2; dir <= 5; dir++) {
            int n = neighbor(i, dir);
            if (n >= 0 && kind[n] == WATER && source[n]) count++;
        }
        return count;
    }

    private void spreadToSides(int i) {
        int left = falling[i] ? 7 : amount[i] - 1;
        if (left <= 0) return;
        int lowest = 1000;
        int[] targets = new int[2];
        int[] liquids = new int[2];
        int[] dirs = new int[2];
        int found = 0;
        for (int dir = 2; dir <= 5; dir++) {
            int n = neighbor(i, dir);
            if (!passable(n)) continue;
            int liquid = newLiquid(n);
            int distance = hole(n) ? 0 : slopeDistance(n, 1, dir == dirMinusX ? dirPlusX : dirMinusX);
            if (distance < lowest) found = 0;
            if (distance <= lowest) {
                if (kind[n] == AIR) {
                    targets[found] = n;
                    liquids[found] = liquid;
                    dirs[found] = dir;
                    found++;
                }
                lowest = distance;
            }
        }
        // EnumMap order: NORTH, SOUTH, WEST, EAST - the ordinals themselves.
        if (found == 2 && dirs[0] > dirs[1]) {
            int t = targets[0];
            targets[0] = targets[1];
            targets[1] = t;
            t = liquids[0];
            liquids[0] = liquids[1];
            liquids[1] = t;
        }
        for (int k = 0; k < found; k++) {
            if (kind[targets[k]] == AIR) setLiquid(targets[k], liquids[k]);
        }
    }

    private int slopeDistance(int i, int pass, int from) {
        int lowest = 1000;
        for (int dir = 2; dir <= 5; dir++) {
            if (dir == from) continue;
            int n = neighbor(i, dir);
            if (!passable(n)) continue;
            if (hole(n)) return pass;
            if (pass < SLOPE_FIND) {
                int v = slopeDistance(n, pass + 1, dir == dirMinusX ? dirPlusX : dirMinusX);
                if (v < lowest) lowest = v;
            }
        }
        return lowest;
    }
}
