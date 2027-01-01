package com.killer560.hub.autoroutes;

import com.killer560.hub.util.PerTickServerClock;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The look an ender pearl node throws with. The server adds its own random spread to every throw (one deviation is
 * 0.0075 of the direction on each axis, 0.43 degrees), so a look that passes a block by less than a few deviations
 * strikes it now and then: New Trap's throw passed the slab ring of its shaft by only 1.9.
 * {@link #pick} flies every look around the saved one through the blocks the client has and takes the look farthest,
 * in deviations, from any look that misses; the saved look stays when nothing near it misses. Called once per throw,
 * never per tick.
 *
 * <p>Only the server he is on is flown. Hypixel: the pearl starts 0.16 beside the eye, moves and then slows, takes
 * nothing from his own movement, and he is put at the last spot on its way where he fits. A current server: it starts
 * at the eye, slows and then moves, carries the movement the server last saw, and he is put where it was before the
 * tick it struck. Always from the STANDING eye: the use goes out only once the server has shift up, whatever his pose
 * is when the look is picked.
 */
final class PearlAim {
    /** One deviation of the server's spread on each axis of the unit direction, and the same as an angle in degrees. */
    private static final double SPREAD = 0.0075;
    private static final double DEVIATION = Math.toDegrees(SPREAD);
    private static final double STANDING_EYE = 1.62;
    /** The looks flown: a grid this fine in degrees of real angle, 5.1 of pitch and 3 to the side either way. */
    private static final float STEP = 0.15f;
    private static final int ROWS = 34;
    private static final int COLS = 20;
    /** Clearance past this many deviations counts the same: of such looks the nearest to the saved one is taken. */
    private static final double SAFE = 6.0;
    private static final double REACH = 1.2;
    private static final int FLIGHT_TICKS = 80;
    /** Where one throw has been, tick by tick (client thread only). */
    private static final Vec3[] WAY = new Vec3[FLIGHT_TICKS];
    /** Test hook: null = the server he is on; TRUE / FALSE flies Hypixel's throw / a current server's. */
    private static Boolean legacyForTest;

    private PearlAim() {
    }

    /** Where he goes on to from the landing ({@link #onTheRun}): he has to come down in line with it. */
    private static Vec3 gate;
    private static final double GATE_SIDE = 0.7;
    /**
     * The clearance a throw on the run needs: near what the best spot has on Hypixel, whose spread has no bound; on a
     * current server the spread ends at 2.3 on an axis. And how near under the landing a throw is tried at all.
     */
    private static final double RUN_CLEAR_HYPIXEL = 2.6;
    private static final double RUN_CLEAR = 2.2;
    private static final double RUN_FLAT = 5.9;
    private static final double RUN_UNDER = 15.6;

    /**
     * The {@link #pick} for the spot he runs through now, or null while no look from here lands him in line with
     * {@code through} surely enough. A coarse fan toward the landing finds where to look closer.
     */
    static float[] onTheRun(Player player, Vec3 land, Vec3 through) {
        Vec3 feet = player.position();
        if (land.y - feet.y > RUN_UNDER || Math.hypot(land.x - feet.x, land.z - feet.z) > RUN_FLAT) {
            return null;
        }
        boolean legacy = legacyForTest != null ? legacyForTest : PerTickServerClock.onHypixel();
        gate = through;
        try {
            float[] look = fan(player, land, -84, -66, legacy);
            return look == null || look[2] < (legacy ? RUN_CLEAR_HYPIXEL : RUN_CLEAR) ? null : look;
        } finally {
            gate = null;
        }
    }

    /** A look that lands him on {@code land} from where he stands ({@link #pick}'s array), or null: any pitch that gets there. */
    static float[] toward(Player player, Vec3 land) {
        boolean legacy = legacyForTest != null ? legacyForTest : PerTickServerClock.onHypixel();
        float[] look = fan(player, land, -84, 12, legacy);
        return look == null || look[2] < 1 ? null : look;
    }

    /** A coarse fan toward the landing finds where {@link #pick} looks closer: the middle of the longest run that lands. */
    private static float[] fan(Player player, Vec3 land, float from, float to, boolean legacy) {
        Vec3 feet = player.position();
        Vec3 known = known(player, legacy);
        float toward = (float) Math.toDegrees(Math.atan2(feet.x - land.x, land.z - feet.z));
        float yaw = 0;
        float pitch = 0;
        int most = 0;
        for (int side = -30; side <= 30; side += 3) {
            int run = 0;
            for (float p = from; p <= to; p += 1.2f) {
                run = lands(player, feet, toward + side, p, 1, legacy, known, land) ? run + 1 : 0;
                if (run > most) {
                    most = run;
                    yaw = toward + side;
                    pitch = p - (run - 1) * 0.6f;
                }
            }
        }
        return most == 0 ? null : pick(player, yaw, pitch, land);
    }

    /** What the throw carries of his own movement: nothing on Hypixel, the last step the server saw on a current server. */
    private static Vec3 known(Player player, boolean legacy) {
        Vec3 feet = player.position();
        return legacy ? Vec3.ZERO
                : new Vec3(feet.x - player.xo, player.onGround() ? 0 : feet.y - player.yo, feet.z - player.zo);
    }

    static void legacyForTest(Boolean legacy) {
        legacyForTest = legacy;
    }

    /** {yaw, pitch, clearance of that look in deviations, clearance of the saved look, throws flown}. */
    static float[] pick(Player player, float yaw, float pitch, Vec3 land) {
        boolean legacy = legacyForTest != null ? legacyForTest : PerTickServerClock.onHypixel();
        Vec3 feet = player.position();
        Vec3 known = known(player, legacy);
        // near straight up or down a degree of yaw turns the throw very little: the columns stay STEP of real angle apart
        float yawStep = STEP / Math.max(Mth.cos(pitch * Mth.DEG_TO_RAD), 0.1f);
        int w = 2 * COLS + 1;
        int h = 2 * ROWS + 1;
        // per column of yaw, how many rows of pitch each look is from one that misses (0: it misses itself)
        int[][] gap = new int[w][h];
        for (int i = 0; i < w; i++) {
            for (int j = 0, run = 0; j < h; j++) {
                float p = pitch + (j - ROWS) * STEP;
                run = Math.abs(p) <= 90 && lands(player, feet, yaw + (i - COLS) * yawStep, p, 1, legacy, known, land) ? run + 1 : 0;
                gap[i][j] = run;
            }
            for (int j = h - 1, run = 0; j >= 0; j--) {
                run = gap[i][j] > 0 ? run + 1 : 0;
                gap[i][j] = Math.min(gap[i][j], run);
            }
        }
        int bi = COLS;
        int bj = ROWS;
        double best = 0;
        double bestFar = 0;
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < h; j++) {
                double m = Math.min(SAFE, clearance(gap, i, j, yawStep, pitch));
                double far = Mth.square((i - COLS) * (double) STEP) + Mth.square((j - ROWS) * (double) STEP);
                if (m > best + 1e-9 || m > 0 && m > best - 1e-9 && far < bestFar) {
                    best = m;
                    bestFar = far;
                    bi = i;
                    bj = j;
                }
            }
        }
        float bestYaw = yaw + (bi - COLS) * yawStep;
        float bestPitch = pitch + (bj - ROWS) * STEP;
        int flown = w * h;
        // the spread along the direction only makes the throw slower or faster: the taken look must land that way too
        for (double k = 0.5; k < best; k += 0.5, flown += 2) {
            if (!lands(player, feet, bestYaw, bestPitch, 1 - k * SPREAD, legacy, known, land)
                    || !lands(player, feet, bestYaw, bestPitch, 1 + k * SPREAD, legacy, known, land)) {
                best = k - 0.25;
            }
        }
        return new float[] {bestYaw, bestPitch, (float) best, (float) clearance(gap, COLS, ROWS, yawStep, pitch), flown};
    }

    /** How far the look at column i, row j is from the nearest look that misses, in deviations (the grid's edge misses). */
    private static double clearance(int[][] gap, int i, int j, float yawStep, float pitch) {
        if (gap[i][j] == 0) {
            return 0;
        }
        double side = yawStep * Mth.cos((pitch + (j - ROWS) * STEP) * Mth.DEG_TO_RAD);
        double near = Double.MAX_VALUE;
        for (int c = -1; c <= gap.length; c++) {
            double rows = c < 0 || c == gap.length ? 0 : gap[c][j];
            near = Math.min(near, Mth.square((i - c) * side) + Mth.square(rows * STEP));
        }
        // the nearest miss is a flown look: the edge of the landing looks is within a step short of it
        return Math.max(0, Math.sqrt(near) - STEP / 2) / DEVIATION;
    }

    /**
     * One throw from {@code feet} at {@code speed} times a pearl's 1.5 a tick (drag 0.99, gravity 0.03) until it strikes
     * a block: true when the server then puts him on the landing node's floor.
     */
    private static boolean lands(Player player, Vec3 feet, float yaw, float pitch, double speed, boolean legacy, Vec3 known,
                                 Vec3 land) {
        Level level = player.level();
        Vec3 pos = feet.add(0, STANDING_EYE - 0.1, 0);
        Vec3 vel = Vec3.directionFromRotation(pitch, yaw).scale(1.5 * speed);
        if (legacy) {
            float rad = yaw * Mth.DEG_TO_RAD;
            pos = pos.add(-Mth.cos(rad) * 0.16, 0, -Mth.sin(rad) * 0.16);
        } else {
            vel = vel.add(known);
        }
        for (int t = 0; t < FLIGHT_TICKS; t++) {
            if (!legacy) {
                vel = vel.add(0, -0.03, 0).scale(0.99);
            }
            Vec3 next = pos.add(vel);
            BlockHitResult hit = level.clip(new ClipContext(pos, next, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                for (int k = t; legacy && pos != null && !fits(player, pos); ) {
                    pos = --k < 0 ? null : WAY[k];
                }
                return pos != null && standsOn(player, pos, land);
            }
            WAY[t] = pos;
            pos = next;
            if (legacy) {
                vel = vel.scale(0.99).add(0, -0.03, 0);
            }
        }
        return false;
    }

    /** His standing box with its feet at {@code spot} touches no block. */
    private static boolean fits(Player player, Vec3 spot) {
        return player.level().noCollision(player,
                new AABB(spot.x - 0.3, spot.y, spot.z - 0.3, spot.x + 0.3, spot.y + 1.8, spot.z + 0.3));
    }

    /** He is put at {@code spot} and drops: true when the floor under it is the landing node's, within its reach. */
    private static boolean standsOn(Player player, Vec3 spot, Vec3 land) {
        double dx = spot.x - land.x;
        double dz = spot.z - land.z;
        if (dx * dx + dz * dz > REACH * REACH || spot.y < land.y - 0.6) {
            return false;
        }
        if (gate != null && (Math.abs(gate.z - land.z) > Math.abs(gate.x - land.x) ? Math.abs(spot.x - gate.x)
                : Math.abs(spot.z - gate.z)) > GATE_SIDE) {
            return false;
        }
        BlockHitResult floor = player.level().clip(new ClipContext(spot, spot.add(0, -16, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return floor.getType() != HitResult.Type.MISS && Math.abs(floor.getLocation().y - land.y) <= 0.6;
    }
}
