package com.killer560.hub.autoroutes;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The look an ender pearl node throws with. The server adds its own random spread to every throw (about 0.0075 of
 * the direction on each axis), so the same look from the same spot lands up to ~0.6 apart. New Trap's saved look
 * passes 2 to 3 spreads above the lip of the hole it flies up through: about one throw in ten struck the lip and
 * dropped him into the pit beside the next node, where the route idled for good (killer560's run, 2026-11-29
 * 01:33:09). {@link #pick} flies the saved look and the looks around it through the blocks the client has, with the
 * spread out to three deviations, and keeps the look that loses the least - the saved look unless another is strictly
 * better, the nearest look to it that loses nothing when there is one. Called once per throw, never per tick.
 *
 * <p>Both kinds of server are flown: Hypixel's (the pearl starts 0.16 beside the eye, moves and then slows) and a
 * current one (starts at the eye, slows and then moves). Both put him where the pearl was before the tick it struck.
 * Always from the STANDING eye: the use goes out only once the server has shift up, whatever his pose is when the
 * look is picked (a look picked from the crouched eye scored 21 of 34 where the standing one scored 29).
 */
final class PearlAim {
    /** One standard deviation of the server's spread on each axis of the unit direction. */
    private static final double SPREAD = 0.0075;
    private static final double STANDING_EYE = 1.62;
    /** The search around the saved look, nearest first: pitch 6 degrees either way, yaw 3. */
    private static final float PITCH_STEP = 0.75f;
    private static final int PITCH_STEPS = 8;
    private static final int YAW_STEPS = 3;
    /** The 26 directions of a shell (unit length), and what a miss costs at the center and at 1, 2 and 3 deviations. */
    private static final Vec3[] SHELL = shell();
    private static final int[] COST = {8, 4, 2, 1};
    /** The cost of every throw missing: {@link #pick} reports {@code FULL - cost} as the score. */
    static final int FULL = 2 * (COST[0] + SHELL.length * (COST[1] + COST[2] + COST[3]));
    private static final double REACH = 1.2;

    private PearlAim() {
    }

    private static Vec3[] shell() {
        Vec3[] out = new Vec3[26];
        int n = 0;
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (x != 0 || y != 0 || z != 0) {
                        out[n++] = new Vec3(x, y, z).normalize();
                    }
                }
            }
        }
        return out;
    }

    /** {yaw, pitch, score of that look out of {@link #FULL}, score of the saved look, looks flown}. */
    static float[] pick(Player player, float yaw, float pitch, Vec3 land) {
        int saved = cost(player, yaw, pitch, land, Integer.MAX_VALUE);
        float bestYaw = yaw;
        float bestPitch = pitch;
        int best = saved;
        int flown = 1;
        // Rings of looks around the saved one, nearest first, so the first look that loses nothing is the nearest.
        for (int ring = 1; best > 0 && ring <= Math.max(PITCH_STEPS, YAW_STEPS); ring++) {
            for (int ip = -Math.min(ring, PITCH_STEPS); best > 0 && ip <= Math.min(ring, PITCH_STEPS); ip++) {
                for (int iy = -Math.min(ring, YAW_STEPS); best > 0 && iy <= Math.min(ring, YAW_STEPS); iy++) {
                    if (Math.max(Math.abs(ip), Math.abs(iy)) != ring) {
                        continue;
                    }
                    float p = Mth.clamp(pitch + ip * PITCH_STEP, -90f, 90f);
                    int c = cost(player, yaw + iy, p, land, best);
                    flown++;
                    if (c < best) {
                        best = c;
                        bestYaw = yaw + iy;
                        bestPitch = p;
                    }
                }
            }
        }
        return new float[] {bestYaw, bestPitch, FULL - best, FULL - saved, flown};
    }

    /** What the look loses to the spread, given up as soon as it reaches {@code limit} (a look no better than the best). */
    private static int cost(Player player, float yaw, float pitch, Vec3 land, int limit) {
        Vec3 dir = Vec3.directionFromRotation(pitch, yaw);
        Vec3 eye = player.position().add(0, STANDING_EYE - 0.1, 0);
        float rad = yaw * Mth.DEG_TO_RAD;
        Vec3 side = eye.add(-Mth.cos(rad) * 0.16, 0, -Mth.sin(rad) * 0.16);
        int cost = (lands(player, side, dir, land, true) ? 0 : COST[0]) + (lands(player, eye, dir, land, false) ? 0 : COST[0]);
        for (int ring = 1; ring < COST.length && cost < limit; ring++) {
            for (int i = 0; i < SHELL.length && cost < limit; i++) {
                Vec3 d = dir.add(SHELL[i].scale(ring * SPREAD));
                cost += (lands(player, side, d, land, true) ? 0 : COST[ring]) + (lands(player, eye, d, land, false) ? 0 : COST[ring]);
            }
        }
        return cost;
    }

    /** One throw at 1.5 a tick along {@code dir} (drag 0.99, gravity 0.03) until it strikes a block: true when it lands him. */
    private static boolean lands(Player player, Vec3 pos, Vec3 dir, Vec3 land, boolean legacy) {
        Level level = player.level();
        Vec3 vel = dir.scale(1.5);
        for (int t = 0; t < 80; t++) {
            if (!legacy) {
                vel = vel.add(0, -0.03, 0).scale(0.99);
            }
            Vec3 next = pos.add(vel);
            BlockHitResult hit = level.clip(new ClipContext(pos, next, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                return standsOn(player, pos, land);
            }
            pos = next;
            if (legacy) {
                vel = vel.scale(0.99).add(0, -0.03, 0);
            }
        }
        return false;
    }

    /** He is put at {@code spot} and drops: true when the floor under it is the landing node's, within its reach. */
    private static boolean standsOn(Player player, Vec3 spot, Vec3 land) {
        double dx = spot.x - land.x;
        double dz = spot.z - land.z;
        if (dx * dx + dz * dz > REACH * REACH || spot.y < land.y - 0.6) {
            return false;
        }
        BlockHitResult floor = player.level().clip(new ClipContext(spot, spot.add(0, -16, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return floor.getType() != HitResult.Type.MISS && Math.abs(floor.getLocation().y - land.y) <= 0.6;
    }
}
