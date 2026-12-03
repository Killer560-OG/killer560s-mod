package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Whether a dig sent now is aimed as GrimAC judges it (gridexp-1102).
 *
 * <p>GrimAC 2.3.74's experimental RotationBreak traces a START_DESTROY_BLOCK along the look it has for him: the NEXT
 * movement packet's look only when that packet arrives within 15 ms of the dig ({@code handleQueuedBreaks}), otherwise
 * the look of the movement packet BEFORE it; and once it has flagged one dig (its buffer is 1, decaying 0.1 per good
 * dig) every later dig is also judged on arrival by the look before ("pre-flying"). A dig sent in the same tick as the
 * body turn that aims it passes only while the server is fast: 62-argrim's breaker, breakerfall and boomsneak drew
 * RotationBreak pre-flying on every dig after the first slow one. So a dig goes out only once the look the server
 * already HEARD strikes the block's box from where the server has him - the turn goes a tick ahead, as a hand's does -
 * and then any look the next movement packet carries still passes, because Grim also tries the previous look.
 *
 * <p>Grim's ray: from the position it has for him, at his eye height, along the heard look, the block's full cube,
 * {@code block_interaction_range} (4.5) long, and no occlusion; standing inside the block (eye box grown by 0.03) always
 * passes.
 */
public final class DigAim {

    /** The reach GrimAC's ray uses (the survival block interaction range). */
    public static final double REACH = 4.5;

    private DigAim() {
    }

    /** True when a dig on {@code pos} sent now passes GrimAC RotationBreak on the look the server last heard. */
    public static boolean heardLookStrikes(LocalPlayer player, BlockPos pos) {
        float[] look = RightClick.heardLook();
        if (look == null || player == null) return false;
        return strikes(RightClick.heardFeet(player), player.getEyeHeight(), look[0], look[1], pos);
    }

    /** GrimAC RotationBreak's ray from {@code feet} at {@code eyeHeight} along {@code yaw}/{@code pitch}. */
    public static boolean strikes(Vec3 feet, double eyeHeight, float yaw, float pitch, BlockPos pos) {
        AABB box = new AABB(pos);
        Vec3 eye = feet.add(0, eyeHeight, 0);
        if (new AABB(eye, eye).inflate(0.03).intersects(box)) {
            return true;
        }
        Vec3 end = eye.add(Vec3.directionFromRotation(pitch, yaw).scale(REACH));
        return box.clip(eye, end).isPresent();
    }

    /** The eye heights GrimAC's RotationBreak tries on every dig, whatever the pose (GrimPlayer.possibleEyeHeights). */
    private static final double[] GRIM_EYES = {1.62, 1.27, 0.4};
    /** A ray must pass this far inside the cube and its reach: the server's sine table and float looks differ by ~1e-4 rad. */
    private static final double MARGIN = 0.003;
    /** Where in each block {@link #lookForMost} aims, per axis. */
    private static final double[] SPOTS = {0.5, 0.27, 0.73, 0.03, 0.97};

    /** {@link #heardLookStrikes}, or the heard look strikes {@code pos} from another eye height GrimAC tries: for a burst,
     *  whose one look has to strike as many blocks as it can (breakerburst-1202). */
    public static boolean heardLookStrikesAnyEye(LocalPlayer player, BlockPos pos) {
        float[] look = RightClick.heardLook();
        if (look == null || player == null) return false;
        if (heardLookStrikes(player, pos)) return true;
        Vec3 feet = RightClick.heardFeet(player);
        Vec3 d = Vec3.directionFromRotation(look[1], look[0]);
        return anyEye(feet, d.x, d.y, d.z, pos);
    }

    /**
     * The look {yaw, pitch} from {@code feet} whose rays (one per eye height) strike the most of {@code blocks}, the first
     * found on a tie; null when none strikes one. Called only on a tick that turns for a burst: at most 64 blocks, and it
     * stops at the first look that strikes them all.
     */
    public static float[] lookForMost(Vec3 feet, List<BlockPos> blocks) {
        int n = Math.min(64, blocks.size());
        int best = 0;
        float[] look = null;
        for (int b = 0; b < n; b++) {
            BlockPos at = blocks.get(b);
            for (double eye : GRIM_EYES) {
                for (double sx : SPOTS) for (double sy : SPOTS) for (double sz : SPOTS) {
                    double x = at.getX() + sx - feet.x, y = at.getY() + sy - feet.y - eye, z = at.getZ() + sz - feet.z;
                    double len = Math.sqrt(x * x + y * y + z * z);
                    if (len < 1e-3) continue;
                    x /= len;
                    y /= len;
                    z /= len;
                    int hits = 0;
                    for (int i = 0; i < n && hits + n - i > best; i++) {
                        if (anyEye(feet, x, y, z, blocks.get(i))) hits++;
                    }
                    if (hits > best) {
                        best = hits;
                        look = new float[]{(float) (Math.toDegrees(Math.atan2(z, x)) - 90.0), (float) -Math.toDegrees(Math.asin(y))};
                        if (best == n) return look;
                    }
                }
            }
        }
        return look;
    }

    private static boolean anyEye(Vec3 feet, double dx, double dy, double dz, BlockPos pos) {
        double x = pos.getX() - feet.x, z = pos.getZ() - feet.z, y = pos.getY() - feet.y;
        if (x < 0 && x + 1 > 0 && z < 0 && z + 1 > 0 && y < GRIM_EYES[0] && y + 1 > GRIM_EYES[2]) return true; // eyes in it
        for (double eye : GRIM_EYES) {
            double near = Math.max(slab(x, dx, false), Math.max(slab(y - eye, dy, false), slab(z, dz, false)));
            double far = Math.min(slab(x, dx, true), Math.min(slab(y - eye, dy, true), slab(z, dz, true)));
            if (Math.max(0, near) <= Math.min(REACH - MARGIN, far)) return true;
        }
        return false;
    }

    /** Where a ray from 0 along {@code d} enters (or leaves) the slab {@code lo}..{@code lo}+1, shrunk by {@link #MARGIN}. */
    private static double slab(double lo, double d, boolean exit) {
        double a = lo + MARGIN, b = lo + 1 - MARGIN;
        if (Math.abs(d) < 1e-9) return (a <= 0 && b >= 0) == exit ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        return exit == d > 0 ? b / d : a / d;
    }

    /**
     * Where the body turns for a dig on {@code pos}: the block's center, unless the ray to it enters the cube past
     * {@link #REACH} while the cube's nearest point is within it (a block 4.3 away by its box whose center ray enters at
     * 4.6: the heard look never struck it and the node left it standing, ar-breaker-linger-stall-1129). Then the nearest
     * point of the cube, pulled 0.02 inside it so the ray does not graze an edge.
     */
    public static Vec3 aimPoint(Vec3 eye, BlockPos pos) {
        Vec3 centre = Vec3.atCenterOf(pos);
        AABB box = new AABB(pos);
        Vec3 dir = centre.subtract(eye);
        if (dir.lengthSqr() < 1e-6 || box.clip(eye, eye.add(dir.normalize().scale(REACH))).isPresent()) {
            return centre;
        }
        return new Vec3(Math.max(box.minX + 0.02, Math.min(box.maxX - 0.02, eye.x)),
                Math.max(box.minY + 0.02, Math.min(box.maxY - 0.02, eye.y)),
                Math.max(box.minZ + 0.02, Math.min(box.maxZ - 0.02, eye.z)));
    }
}
