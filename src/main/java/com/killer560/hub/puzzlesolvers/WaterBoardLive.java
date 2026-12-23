package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.puzzlesolvers.WaterBoards.LeverBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

/**
 * The Water Board's water plane as the client sees it (relative z 26, x 4..28, y 58..83), read every server tick while a
 * board runs: each cell's water and the tick it last changed, and a {@link WaterFlowModel} built from it. The planner runs on one daemon thread.
 */
final class WaterBoardLive {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzles");
    private static final int X0 = 4;
    private static final int Y0 = 58;
    private static final int W = 25;
    private static final int H = 26;
    private static final int PLANE_Z = 26;
    /** Ticks from a gate moving to the water beside it ticking (the piston moves after that tick's fluid ticks). */
    static final int GATE_DELAY = 4;
    private static final int FLUID_DELAY = 5;
    /** Every this many ticks without a click the board is checked against what the model said it would be. */
    private static final int CHECK_TICKS = 20;

    private final int[] cr;
    private final int dirMinusX;
    private final int dirPlusX;
    private final int[][] gates = new int[LeverBlock.values().length][];
    final int[] outlets = new int[WaterBoards.WoolColor.values().length];
    private final byte[] kind = new byte[W * H];
    private final byte[] amount = new byte[W * H];
    private final boolean[] falling = new boolean[W * H];
    private final boolean[] source = new boolean[W * H];
    private final long[] changed = new long[W * H];
    /** Whether a cell last changed by its gate moving, not by the water. */
    private final boolean[] byGate = new boolean[W * H];
    private long readTick = -1;
    /** The last read more than two ticks after the one before it: what it saw change may have changed that much earlier. */
    private long hitch;
    /** The tick a gate was last seen moving. */
    long gateMovedAt = -1;

    /** The model at the check tick minus one, the check tick and plus one. */
    private WaterFlowModel[] predicted;
    private long predictedAt = -1;
    /** The read and pending ticks the last prediction started from, kept only while mismatches are still logged. */
    private String predictedFrom;
    int checks;
    int mismatchedChecks;
    int worstMismatch;
    /** Cells off in the last check. */
    int lastMismatch;

    private WaterBoardLive(int[] cr, int dirMinusX, int dirPlusX) {
        this.cr = cr;
        this.dirMinusX = dirMinusX;
        this.dirPlusX = dirPlusX;
    }

    private BlockPos pos(int x, int y, int z) {
        return PuzzleCoords.real(x, y, z, cr);
    }

    /** Reads the board's gates (ore in front of each piston at relative z 28) and outlets; null if the room has none. */
    static WaterBoardLive read(Level level, int[] cr) {
        BlockPos a = PuzzleCoords.real(X0, Y0, PLANE_Z, cr);
        BlockPos b = PuzzleCoords.real(X0 + 1, Y0, PLANE_Z, cr);
        Direction plus = Direction.getNearest(b.getX() - a.getX(), 0, b.getZ() - a.getZ(), Direction.EAST);
        WaterBoardLive live = new WaterBoardLive(cr, plus.getOpposite().ordinal(), plus.ordinal());
        List<List<Integer>> cells = new ArrayList<>();
        for (int i = 0; i < live.gates.length; i++) cells.add(new ArrayList<>());
        int found = 0;
        for (int x = X0; x < X0 + W; x++) {
            for (int y = Y0; y < Y0 + H; y++) {
                if (!level.getBlockState(live.pos(x, y, 28)).is(Blocks.STICKY_PISTON)) continue;
                BlockState face = level.getBlockState(live.pos(x, y, 27));
                BlockState ore = face.is(Blocks.PISTON_HEAD) ? level.getBlockState(live.pos(x, y, PLANE_Z)) : face;
                LeverBlock lever = ore.is(Blocks.LAPIS_BLOCK) ? LeverBlock.WATER : WaterBoards.leverForOre(ore);
                if (lever == null) continue;
                cells.get(lever.ordinal()).add((y - Y0) * W + (x - X0));
                found++;
            }
        }
        if (found == 0) return null;
        for (int i = 0; i < live.gates.length; i++) {
            live.gates[i] = cells.get(i).stream().mapToInt(Integer::intValue).toArray();
        }
        for (WaterBoards.WoolColor c : WaterBoards.WoolColor.values()) live.outlets[c.ordinal()] = c.outletX - X0;
        java.util.Arrays.fill(live.changed, Long.MIN_VALUE / 2);
        return live;
    }

    /** One read of the plane at server tick {@code tick}: notes what changed, and checks the last prediction when due. */
    void observe(Level level, long tick, boolean clicked) {
        if (tick == readTick) return;
        boolean first = readTick < 0;
        if (tick - readTick > 2) hitch = tick;
        readTick = tick;
        boolean gateMoved = false;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int i = y * W + x;
                BlockState state = level.getBlockState(pos(X0 + x, Y0 + y, PLANE_Z));
                FluidState fluid = state.getFluidState();
                byte k;
                int amt = 0;
                boolean fall = false;
                boolean src = false;
                if (fluid.is(FluidTags.WATER)) {
                    k = WaterFlowModel.WATER;
                    amt = fluid.getAmount();
                    src = fluid.isSource();
                    fall = !src && fluid.getValue(FlowingFluid.FALLING);
                } else {
                    k = state.isAir() ? WaterFlowModel.AIR : WaterFlowModel.SOLID;
                }
                if (k != kind[i] || amt != amount[i] || fall != falling[i] || src != source[i]) {
                    if (!first) changed[i] = tick;
                    byGate[i] = (k == WaterFlowModel.SOLID) != (kind[i] == WaterFlowModel.SOLID);
                    gateMoved |= byGate[i];
                    kind[i] = k;
                    amount[i] = (byte) amt;
                    falling[i] = fall;
                    source[i] = src;
                }
            }
        }
        if (gateMoved) gateMovedAt = tick;
        if (clicked || gateMoved) { // on a slow connection the gate moves long after its click
            predicted = null;
        } else if (predicted != null && tick >= predictedAt) {
            // A change shows on the client 0 or 1 tick after the server made it, so the check takes the best of three ticks.
            int off = Integer.MAX_VALUE;
            for (WaterFlowModel p : predicted) {
                for (long s = predictedAt; s < tick; s++) p.step();
                int n = 0;
                for (int i = 0; i < kind.length; i++) {
                    if ((p.kind[i] == WaterFlowModel.WATER) != (kind[i] == WaterFlowModel.WATER)) n++;
                }
                off = Math.min(off, n);
            }
            checks++;
            lastMismatch = off;
            if (off > 0 && ++mismatchedChecks <= 2) {
                LOGGER.info("[WaterSolver] water model off by {} cells after {} ticks; from:\n{}\npredicted:\n{}\nreal:\n{}", off, tick - predictedAt + CHECK_TICKS,
                        predictedFrom, rows(predicted[1].kind, predicted[1].amount, predicted[1].falling, predicted[1].source),
                        rows(kind, amount, falling, source));
            }
            worstMismatch = Math.max(worstMismatch, off);
            predicted = null;
        }
        if (predicted == null && !clicked && tick - hitch >= FLUID_DELAY) {
            WaterFlowModel m = model();
            if (m.busy()) {
                for (int s = 1; s < CHECK_TICKS; s++) m.step();
                predicted = new WaterFlowModel[3];
                for (int k = 0; k < 3; k++) {
                    if (k > 0) m.step();
                    predicted[k] = m.copy();
                }
                predictedAt = tick + CHECK_TICKS;
                if (mismatchedChecks < 2) predictedFrom = rows(kind, amount, falling, source) + "\npending " + pendingAt(tick);
            }
        }
    }

    /** Whether the last read can be judged: none was missed just before it, and no outlet got wet so lately that its door may still have to move. */
    boolean steady() {
        for (int o : outlets) if (kind[o] == WaterFlowModel.WATER && readTick - changed[o] <= WaterReplanner.DOOR_TICKS) return false;
        return readTick - hitch >= FLUID_DELAY;
    }

    /** The model of the board as last read, its clock 0 at that read; the fluid ticks still due are put back from when each cell changed. */
    WaterFlowModel model() {
        WaterFlowModel m = new WaterFlowModel(W, H, dirMinusX, dirPlusX, gates);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int i = y * W + x;
                if (kind[i] == WaterFlowModel.WATER) m.setWater(x, y, amount[i], falling[i], source[i]);
                else if (kind[i] == WaterFlowModel.AIR) m.setAir(x, y);
                if (y == H - 1) m.freeze(x, y);
            }
        }
        List<Integer> recent = new ArrayList<>();
        for (int i = 0; i < kind.length; i++) if (changed[i] > readTick - FLUID_DELAY) recent.add(i);
        recent.sort(java.util.Comparator.comparingLong(i -> changed[i]));
        for (int i : recent) {
            int due = (int) (changed[i] + (byGate[i] ? GATE_DELAY : FLUID_DELAY) - readTick);
            if (due < 0) continue;
            due = Math.max(1, due); // due this tick: the read may not show it yet
            if (kind[i] == WaterFlowModel.WATER) m.schedule(i, due);
            for (int n : new int[]{i % W > 0 ? i - 1 : -1, i % W < W - 1 ? i + 1 : -1, i >= W ? i - W : -1, i + W < kind.length ? i + W : -1}) {
                if (n >= 0 && kind[n] == WaterFlowModel.WATER) m.schedule(n, due);
            }
        }
        return m;
    }

    long readTick() { return readTick; }

    /** Whether no cell changed in the last {@code quiet} ticks. */
    boolean settled(long tick, int quiet) {
        for (long c : changed) if (c > tick - quiet) return false;
        return true;
    }

    /** The levers whose gate stands the other way than filled (the water lever: open), by ordinal bit, at the last read. */
    int gateMask() {
        int mask = 0;
        for (int i = 0; i < gates.length; i++) {
            if (gates[i] != null && gates[i].length > 0 && kind[gates[i][0]] != WaterFlowModel.SOLID) mask |= 1 << i;
        }
        return mask;
    }

    /** The last read and its recent changes, for the log. */
    String dump(long tick) {
        return rows(kind, amount, falling, source) + System.lineSeparator() + "pending " + pendingAt(tick);
    }

    /** The plane top row first: # solid, . air, S source, F falling, 1-7 flowing amount. */
    private static String rows(byte[] kind, byte[] amount, boolean[] falling, boolean[] source) {
        StringBuilder s = new StringBuilder();
        for (int y = H - 1; y >= 0; y--) {
            for (int x = 0; x < W; x++) {
                int i = y * W + x;
                s.append(kind[i] == WaterFlowModel.SOLID ? '#' : kind[i] == WaterFlowModel.AIR ? '.'
                        : source[i] ? 'S' : falling[i] ? 'F' : (char) ('0' + amount[i]));
            }
            if (y > 0) s.append('\n');
        }
        return s.toString();
    }

    /** Cells changed in the last fluid delay, as x,y:ticks-ago. */
    private String pendingAt(long tick) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < changed.length; i++) {
            if (changed[i] > tick - FLUID_DELAY) s.append(i % W).append(',').append(i / W).append(':').append(tick - changed[i]).append(byGate[i] ? "g " : " ");
        }
        return s.toString();
    }

    private static ExecutorService worker;

    /** Runs {@code job} on the planner thread (one daemon thread, made on first use). */
    static synchronized void submit(Runnable job) {
        if (worker == null) worker = Executors.newSingleThreadExecutor(WaterBoardLive::thread);
        worker.submit(job);
    }

    /** Runs {@code job} at the same time as the planner thread's own, on a daemon thread that ends with it. */
    static <T> FutureTask<T> beside(Callable<T> job) {
        FutureTask<T> task = new FutureTask<>(job);
        thread(task).start();
        return task;
    }

    private static Thread thread(Runnable job) {
        Thread t = new Thread(job, "killer560smod-water-planner");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    }
}
