package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.puzzlesolvers.WaterBoards.LeverBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Reads a Water Board's water plane (relative z 26, x 4..28, y 58..83) off the world into a {@link WaterPlane}. The planner runs on one daemon thread. */
public final class WaterBoardLive {

    private static final int X0 = 4;
    private static final int Y0 = 58;
    private static final int PLANE_Z = 26;

    /** Room-relative coordinates as a position in the world. */
    public interface Room {
        BlockPos at(int x, int y, int z);
    }

    /** The plane's cells in the world, in {@link WaterPlane}'s order. */
    private final BlockPos[] cells = new BlockPos[WaterPlane.W * WaterPlane.H];
    final WaterPlane plane;

    /** A gate piston mid-move: its ore cannot be read, and a board read now would be a gate short. */
    static boolean gateMoving(Level level, Room room) {
        for (int i = 0; i < WaterPlane.W * WaterPlane.H; i++) {
            int x = X0 + i % WaterPlane.W, y = Y0 + i / WaterPlane.W;
            if (level.getBlockState(room.at(x, y, 28)).is(Blocks.MOVING_PISTON)
                    || level.getBlockState(room.at(x, y, 27)).is(Blocks.MOVING_PISTON)) return true;
        }
        return false;
    }

    /** Finds the board's gates (an ore in front of each piston at relative z 28) and reads the plane once; null if the room has none. */
    public static WaterBoardLive read(Level level, Room room, long tick) {
        List<List<Integer>> gates = new ArrayList<>();
        for (int i = 0; i < LeverBlock.values().length; i++) gates.add(new ArrayList<>());
        for (int i = 0; i < WaterPlane.W * WaterPlane.H; i++) {
            int x = X0 + i % WaterPlane.W;
            int y = Y0 + i / WaterPlane.W;
            if (!level.getBlockState(room.at(x, y, 28)).is(Blocks.STICKY_PISTON)) continue;
            BlockState face = level.getBlockState(room.at(x, y, 27));
            BlockState ore = face.is(Blocks.PISTON_HEAD) ? level.getBlockState(room.at(x, y, PLANE_Z)) : face;
            LeverBlock lever = ore.is(Blocks.LAPIS_BLOCK) ? LeverBlock.WATER : WaterBoards.leverForOre(ore);
            if (lever != null) gates.get(lever.ordinal()).add(i);
        }
        return gates.get(LeverBlock.WATER.ordinal()).isEmpty() ? null : new WaterBoardLive(level, room, tick, gates);
    }

    private WaterBoardLive(Level level, Room room, long tick, List<List<Integer>> found) {
        for (int i = 0; i < cells.length; i++) cells[i] = room.at(X0 + i % WaterPlane.W, Y0 + i / WaterPlane.W, PLANE_Z);
        // The server moves the pistons of one lever in this order whichever way the room is turned, and the water beside them runs in it.
        Comparator<Integer> order = Comparator.<Integer>comparingInt(i -> cells[i].getX()).thenComparingInt(i -> cells[i].getY()).thenComparingInt(i -> cells[i].getZ());
        int[][] gates = found.stream().map(g -> g.stream().sorted(order).mapToInt(Integer::intValue).toArray()).toArray(int[][]::new);
        Direction plus = Direction.getNearest(cells[1].getX() - cells[0].getX(), 0, cells[1].getZ() - cells[0].getZ(), Direction.EAST);
        int[] outlets = new int[WaterBoards.WoolColor.values().length];
        for (WaterBoards.WoolColor c : WaterBoards.WoolColor.values()) outlets[c.ordinal()] = c.outletX - X0;
        plane = new WaterPlane(plus.getOpposite().ordinal(), plus.ordinal(), gates, outlets);
        observe(level, tick, true);
    }

    /** One read of the plane at server tick {@code tick}: notes what changed. */
    void observe(Level level, long tick) {
        if (tick != plane.readTick()) observe(level, tick, false);
    }

    private void observe(Level level, long tick, boolean first) {
        plane.read(tick);
        for (int i = 0; i < cells.length; i++) {
            BlockState state = level.getBlockState(cells[i]);
            boolean water = state.is(Blocks.WATER);
            plane.see(i, water ? WaterFlowModel.WATER : state.isAir() ? WaterFlowModel.AIR : WaterFlowModel.SOLID,
                    water ? state.getValue(LiquidBlock.LEVEL).byteValue() : 0, first);
        }
    }

    /** The board's water as it stands, for running it on. */
    public WaterFlowModel model() { return plane.model(); }

    /** A cell of the plane in the world. */
    public BlockPos cell(int i) { return cells[i]; }

    private static ExecutorService worker;

    /** Runs {@code job} on the planner thread (one daemon thread, made on first use). */
    static synchronized void submit(Runnable job) {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "killer560smod-water-planner");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY); // he stands waiting for the new clicks, and the search has a time limit
                return t;
            });
        }
        worker.submit(job);
    }
}
