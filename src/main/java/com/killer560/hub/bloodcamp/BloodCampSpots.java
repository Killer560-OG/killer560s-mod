package com.killer560.hub.bloodcamp;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

/**
 * Where Move Around's two extra switches walk to, read from the Blood room's real blocks (bloodcamp-move-1129-b, killer560
 * 2026-11-29: "it should hide in teh wall corner and run out if it is in there" and "get close to the portal like 2-3 blocks
 * away once it finishes and if it is 300 it goes it/stands inside"): a 31 x 31 map of the room's floor cells (which can be
 * stood on, which are wall), the wall corner to wait in, the boss portal's blocks, and the way round walls to a spot.
 * <p>
 * Nothing here runs every tick: the map is read when the room, his floor level or the goal changes (and at most every
 * {@link #MAP_TICKS} ticks while something is being walked to), into fixed arrays. {@link BloodCampWalk} presses the keys.
 */
final class BloodCampSpots {

    private static final int N = 31;
    private static final int HALF = 15;
    private static final byte BLOCKED = 9;
    private static final int MAP_TICKS = 100;
    /** A corner this close to where the mobs land is in their way. */
    private static final double CORNER_MIN = 6.0;

    private static final byte[] H = new byte[N * N];
    private static final boolean[] WALL = new boolean[N * N];
    private static final short[] DIST = new short[N * N];
    private static final int[] QUEUE = new int[N * N];
    private static final int[] BAD = new int[4];
    private static final BlockPos.MutableBlockPos M = new BlockPos.MutableBlockPos();
    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    private static boolean mapped;
    private static int ox;
    private static int oz;
    private static int baseY;
    private static long mappedAt;
    private static int goal = -1;

    private static boolean cornerKnown;
    private static long cornerTriedAt = Long.MIN_VALUE / 2;
    private static double cornerX;
    private static double cornerZ;

    /** The portal's blocks: min x, min z, max x, max z (block edges). */
    private static final double[] PORTAL = new double[4];
    private static boolean portalKnown;
    private static long portalTriedAt = Long.MIN_VALUE / 2;

    private BloodCampSpots() {
    }

    static void reset() {
        mapped = false;
        goal = -1;
        cornerKnown = false;
        cornerTriedAt = Long.MIN_VALUE / 2;
        portalKnown = false;
        portalTriedAt = Long.MIN_VALUE / 2;
    }

    static double cornerX() {
        return cornerX;
    }

    static double cornerZ() {
        return cornerZ;
    }

    static double[] portal() {
        return portalKnown ? PORTAL : null;
    }

    private static boolean hazard(BlockState s) {
        return s.is(BlockTags.FIRE) || s.is(Blocks.CACTUS) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.WITHER_ROSE) || s.is(Blocks.COBWEB);
    }

    /** 0 = free to stand in, 1 = a block to stand on or walk into, 2 = neither (fluid, fire and the like). */
    private static int kind(Level level, int x, int y, int z) {
        BlockState s = level.getBlockState(M.set(x, y, z));
        if (!s.getFluidState().isEmpty() || hazard(s)) {
            return 2;
        }
        return s.getCollisionShape(level, M).isEmpty() ? 0 : 1;
    }

    /** Reads the room's cells again when the room, his floor level or the map's age asks for it. */
    private static void map(Level level, double[] room, LocalPlayer p, long tick) {
        int x0 = (int) Math.round(room[0]) - HALF;
        int z0 = (int) Math.round(room[1]) - HALF;
        int y = p.onGround() || !mapped ? (int) Math.floor(p.getY() + 0.01) : baseY;
        if (mapped && x0 == ox && z0 == oz && y == baseY && tick - mappedAt < MAP_TICKS) {
            return;
        }
        if (!mapped || x0 != ox || z0 != oz) {
            cornerKnown = false;
            portalKnown = false;
        }
        ox = x0;
        oz = z0;
        baseY = y;
        mappedAt = tick;
        mapped = true;
        goal = -1;
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                int c = i * N + j;
                int feet = kind(level, x0 + i, y, z0 + j);
                int head = kind(level, x0 + i, y + 1, z0 + j);
                WALL[c] = feet == 1 && head == 1;
                byte h = BLOCKED;
                if (i > 0 && j > 0 && i < N - 1 && j < N - 1) { // the outer ring is the room's walls and doorways: never walked
                    if (feet == 0 && head == 0) {
                        int below = kind(level, x0 + i, y - 1, z0 + j);
                        if (below == 1) {
                            h = 0;
                        } else if (below == 0 && kind(level, x0 + i, y - 2, z0 + j) == 1) {
                            h = -1;
                        }
                    } else if (feet == 1 && head == 0 && kind(level, x0 + i, y + 2, z0 + j) == 0) {
                        h = 1;
                    }
                }
                H[c] = h;
            }
        }
    }

    private static int cell(double x, double z) {
        int i = (int) Math.floor(x) - ox;
        int j = (int) Math.floor(z) - oz;
        return i < 0 || j < 0 || i >= N || j >= N ? -1 : i * N + j;
    }

    /** Whether a step from cell {@code a} by direction {@code d} is one a walk can take; a diagonal never cuts a corner. */
    private static boolean open(int a, int d) {
        int i = a / N + DX[d];
        int j = a % N + DZ[d];
        if (i < 0 || j < 0 || i >= N || j >= N) {
            return false;
        }
        int b = i * N + j;
        if (H[b] == BLOCKED || Math.abs(H[b] - H[a]) > 1) {
            return false;
        }
        return d < 4 || H[b] == H[a] && H[a + DX[d] * N] == H[a] && H[a + DZ[d]] == H[a];
    }

    /** Steps from every cell to {@code to}, breadth first; -1 where there is no way. */
    private static void flow(int to) {
        if (to == goal) {
            return;
        }
        goal = to;
        java.util.Arrays.fill(DIST, (short) -1);
        if (to < 0 || H[to] == BLOCKED) {
            return;
        }
        int head = 0;
        int tail = 0;
        QUEUE[tail++] = to;
        DIST[to] = 0;
        while (head < tail) {
            int a = QUEUE[head++];
            for (int d = 0; d < 8; d++) {
                if (!open(a, d)) {
                    continue;
                }
                int b = a + DX[d] * N + DZ[d];
                if (DIST[b] < 0) {
                    DIST[b] = (short) (DIST[a] + 1);
                    QUEUE[tail++] = b;
                }
            }
        }
    }

    /**
     * The way to walk from where he stands toward ({@code gx}, {@code gz}) past the room's walls: {@code out} gets the
     * direction and the distance to its next point. False = no way is known (the caller walks straight). {@code align}:
     * he is caught on a wall's edge, so a step along one axis first puts him in line with the cell ahead (his box is 0.6
     * wide: more than 0.19 off the line it clips the next cell's neighbor).
     */
    static boolean steer(Level level, double[] room, LocalPlayer p, double gx, double gz, long tick, boolean align, double[] out) {
        map(level, room, p, tick);
        flow(cell(gx, gz));
        int at = cell(p.getX(), p.getZ());
        if (at < 0 || DIST[at] < 0) {
            return false;
        }
        double tx = gx;
        double tz = gz;
        if (DIST[at] > 0) {
            int best = -1;
            for (int d = 0; d < 8; d++) {
                if (open(at, d)) {
                    int b = at + DX[d] * N + DZ[d];
                    if (DIST[b] >= 0 && DIST[b] < DIST[at] && (best < 0 || DIST[b] < DIST[best])) {
                        best = b;
                    }
                }
            }
            if (best < 0) {
                return false;
            }
            tx = ox + best / N + 0.5;
            tz = oz + best % N + 0.5;
            if (align) {
                if (best / N == at / N && Math.abs(tx - p.getX()) > 0.19) {
                    tz = p.getZ();
                } else if (best % N == at % N && Math.abs(tz - p.getZ()) > 0.19) {
                    tx = p.getX();
                }
            }
        }
        out[0] = tx - p.getX();
        out[1] = tz - p.getZ();
        out[2] = Math.hypot(out[0], out[1]);
        return true;
    }

    /**
     * The wall corner to wait in: a floor cell with a wall on one side along x and one along z, at least
     * {@link #CORNER_MIN} blocks from {@code mid} (where the mobs land; the room's middle until one has), that he can walk
     * to, the nearest such to the mobs and to him. Looked for once per room (again every 5 s while none is found).
     */
    static boolean corner(Level level, double[] room, LocalPlayer p, Vec3 mid, long tick) {
        if (cornerKnown && mapped && (int) Math.round(room[0]) - HALF == ox && (int) Math.round(room[1]) - HALF == oz) {
            return true;
        }
        if (tick - cornerTriedAt < 100) {
            return false;
        }
        cornerTriedAt = tick;
        cornerKnown = false;
        map(level, room, p, tick);
        double mx = mid == null ? room[0] + 0.5 : mid.x;
        double mz = mid == null ? room[1] + 0.5 : mid.z;
        int at = cell(p.getX(), p.getZ());
        int bad = 0;
        while (at >= 0 && bad < BAD.length) {
            int best = -1;
            double bestCost = Double.MAX_VALUE;
            for (int c = N + 1; c < N * N - N - 1; c++) {
                if (H[c] != 0 || !(WALL[c - N] || WALL[c + N]) || !(WALL[c - 1] || WALL[c + 1])) {
                    continue;
                }
                boolean skip = false;
                for (int b = 0; b < bad; b++) {
                    skip |= BAD[b] == c;
                }
                double x = ox + c / N + 0.5;
                double z = oz + c % N + 0.5;
                double far = Math.hypot(x - mx, z - mz);
                if (skip || far < CORNER_MIN) {
                    continue;
                }
                double cost = far + 0.5 * Math.hypot(x - p.getX(), z - p.getZ());
                if (cost < bestCost) {
                    bestCost = cost;
                    best = c;
                }
            }
            if (best < 0) {
                return false;
            }
            flow(best);
            if (DIST[at] >= 0) {
                cornerX = ox + best / N + 0.5;
                cornerZ = oz + best % N + 0.5;
                cornerKnown = true;
                return true;
            }
            BAD[bad++] = best;
        }
        return false;
    }

    /**
     * The boss portal in this room: the nether portal blocks inside its walls (the dungeon sim's own portal spot when the
     * sim runs). Looked for every 2 s until found; a section whose palette holds no portal block is never read.
     */
    static boolean portal(Level level, double[] room, LocalPlayer p, long tick) {
        if (portalKnown) {
            return true;
        }
        if (tick - portalTriedAt < 40) {
            return false;
        }
        portalTriedAt = tick;
        if (com.killer560.hub.dungeon.SimHooks.isActive()) {
            int[] sim = com.killer560.hub.dungeon.SimHooks.bossPortal();
            if (sim == null) {
                return false;
            }
            PORTAL[0] = sim[0] - 1;
            PORTAL[1] = sim[2] - 1;
            PORTAL[2] = sim[0] + 2;
            PORTAL[3] = sim[2] + 2;
            return portalKnown = true;
        }
        int x0 = (int) Math.round(room[0]) - HALF;
        int z0 = (int) Math.round(room[1]) - HALF;
        int y0 = (int) Math.floor(p.getY()) - 8;
        int y1 = y0 + 20;
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int cx = x0 >> 4; cx <= (x0 + N - 1) >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= (z0 + N - 1) >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    continue;
                }
                LevelChunk chunk = level.getChunk(cx, cz);
                LevelChunkSection[] sections = chunk.getSections();
                for (int s = 0; s < sections.length; s++) {
                    int sy = chunk.getSectionYFromSectionIndex(s) << 4;
                    LevelChunkSection section = sections[s];
                    if (sy + 15 < y0 || sy > y1 || section == null || section.hasOnlyAir()
                            || !section.maybeHas(b -> b.is(Blocks.NETHER_PORTAL))) {
                        continue;
                    }
                    for (int x = Math.max(x0, cx << 4); x <= Math.min(x0 + N - 1, (cx << 4) + 15); x++) {
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z0 + N - 1, (cz << 4) + 15); z++) {
                            for (int y = Math.max(y0, sy); y <= Math.min(y1, sy + 15); y++) {
                                if (section.getBlockState(x & 15, y & 15, z & 15).is(Blocks.NETHER_PORTAL)) {
                                    minX = Math.min(minX, x);
                                    minZ = Math.min(minZ, z);
                                    maxX = Math.max(maxX, x);
                                    maxZ = Math.max(maxZ, z);
                                }
                            }
                        }
                    }
                }
            }
        }
        if (maxX == Integer.MIN_VALUE) {
            return false;
        }
        PORTAL[0] = minX;
        PORTAL[1] = minZ;
        PORTAL[2] = maxX + 1;
        PORTAL[3] = maxZ + 1;
        return portalKnown = true;
    }
}
