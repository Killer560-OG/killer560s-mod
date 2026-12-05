package com.killer560.hub.roomsim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deuces' chest doorway, block for block as Hypixel builds it: not a door piece, but its own doorway, the same at every
 * turn. {@link #SPEC} is in the capture's frame (capture W0: wall plane x 1, the seam x 0, the opening z 15..17). Unlike
 * every other doorway it is three high (y 69..71) under a slab lintel, so the carve must not touch it.
 *
 * <p>Pasted over the capture at every rotation, in place of {@link RoomDoorPieces}. The doorway carve skips these blocks
 * (its 4-high cut and its kept-trim rule). The solo room's diamond seal fills the opening's air as for any doorway.
 */
public final class DeucesChestDoorway {

    /** The capture's name (sic). */
    public static final String ROOM = "Dueces";
    /** The doorway's side and tile in the capture, as {@link RoomDoors} measures them. */
    public static final int SIDE = RoomDoors.WEST;
    public static final int INDEX = 0;

    /** One edit per line: {@code x y z block}, each coordinate a value or inclusive range {@code a..b}; later lines win. Testkit 1435 reads it too. */
    static final String[] SPEC = {
            // The layer one in from the wall plane, over the opening, cleared.
            "2 69..76 14..18 air",
            // Jambs: cobblestone wall posts beside the opening, joined back to the frame behind them.
            "2 69..71 14 cobblestone_wall[east=none,north=none,south=none,up=true,west=tall,waterlogged=false]",
            "2 69..71 18 cobblestone_wall[east=none,north=none,south=none,up=true,west=tall,waterlogged=false]",
            // Lintel at y 72 (three-high doorway), with the wall plane's opening closed behind it.
            "2 72 14..18 stone_brick_slab[type=bottom,waterlogged=false]",
            "1 72 15..17 stone_bricks",
            // The step: one row of stone bricks on the slab.
            "2 73 14..18 stone_bricks",
            // Cobblestone along y 76 at the box's top corners, back to the braziers, and beside them.
            "2..5 76 13..14 cobblestone",
            "2..5 76 18..19 cobblestone",
    };

    private static volatile Map<Long, BlockState> blocks;
    private static volatile int minY;
    private static volatile int maxY;

    /** World positions this doorway was pasted to since the last build began, for the carve's trim rule. */
    private static final Set<BlockPos> WORLD = ConcurrentHashMap.newKeySet();

    private DeucesChestDoorway() {
    }

    /** Whether {@code room} is Deuces. */
    public static boolean isRoom(RoomLibrary.Room room) { return room != null && ROOM.equals(room.name); }

    /** Whether {@code (side, index)} of {@code room} is this doorway, in the capture's frame. */
    public static boolean isDoorway(RoomLibrary.Room room, int side, int index) {
        return isRoom(room) && side == SIDE && index == INDEX;
    }

    /** The capture-frame blocks to paste instead of the capture's: empty unless {@code room} is Deuces. */
    public static Map<Long, BlockState> overrides(RoomLibrary.Room room) {
        if (!isRoom(room)) return Collections.emptyMap();
        return table();
    }

    /** The lowest and highest capture y {@link #overrides} touches. */
    static int minY() {
        table();
        return minY;
    }

    static int maxY() {
        table();
        return maxY;
    }

    /** Records where a paste put this doorway, so the carve's trim rule can leave it alone. */
    static void pastedAt(BlockPos world) { WORLD.add(world.immutable()); }

    /** Whether {@code pos} is one of this doorway's blocks in the world. */
    public static boolean covers(BlockPos pos) { return !WORLD.isEmpty() && WORLD.contains(pos); }

    /** Forgets every pasted copy; a new build is starting. */
    static void clearWorld() { WORLD.clear(); }

    /** {@link #SPEC} resolved, keyed by {@link RoomDoorPieces#key}. */
    private static Map<Long, BlockState> table() {
        Map<Long, BlockState> t = blocks;
        if (t != null) return t;
        Map<Long, BlockState> out = new LinkedHashMap<>();
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        for (String line : SPEC) {
            String[] f = line.trim().split("\\s+", 4);
            int[] xr = range(f[0]);
            int[] yr = range(f[1]);
            int[] zr = range(f[2]);
            BlockState state = RoomPlacer.resolve(f[3].contains(":") ? f[3] : "minecraft:" + f[3]);
            if (state == null) throw new IllegalStateException("DeucesChestDoorway: unknown block " + f[3]);
            for (int x = xr[0]; x <= xr[1]; x++) {
                for (int y = yr[0]; y <= yr[1]; y++) {
                    for (int z = zr[0]; z <= zr[1]; z++) {
                        out.put(RoomDoorPieces.key(x, y, z), state);
                        lo = Math.min(lo, y);
                        hi = Math.max(hi, y);
                    }
                }
            }
        }
        minY = lo;
        maxY = hi;
        blocks = Collections.unmodifiableMap(out);
        return blocks;
    }

    private static int[] range(String s) {
        int dots = s.indexOf("..");
        if (dots < 0) {
            int v = Integer.parseInt(s);
            return new int[]{v, v};
        }
        return new int[]{Integer.parseInt(s.substring(0, dots)), Integer.parseInt(s.substring(dots + 2))};
    }
}
