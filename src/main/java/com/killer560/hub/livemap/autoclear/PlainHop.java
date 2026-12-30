package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.dungeon.DashModel;
import com.killer560.hub.util.RightClick;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** A short etherwarp hop as the Aspect of the Void's plain teleport: the same landing for a quarter of the mana. */
public final class PlainHop {

    private static final double STANDING_EYE = 1.62;

    private PlainHop() {
    }

    /**
     * The look (yaw, pitch) from {@code feet} that puts him on top of {@code block} without sneak, or null. It holds whether
     * the server casts it from the standing or the crouched eye (the sneak it has just heard go), from a landing 0.05 up or
     * settled, and lands on that block as an etherwarp too, for a server that still has him sneaking.
     */
    public static float[] look(Level level, Vec3 feet, BlockPos block) {
        double range = TeleportUtils.etherRange() - 49.0; // both ranges carry the item's tuners: 8 and 57 without any
        double reach = range + 1.7; // his feet to the landing, against the eye to a point in or over it
        if (range <= 0.0 || feet.distanceToSqr(Vec3.atBottomCenterOf(block.above())) > reach * reach
                || TeleportUtils.standYOn(level, block) != block.getY() + 1.0) {
            return null;
        }
        double low = Math.floor(feet.y + 1.0e-3);
        double[] heights = feet.y - low < 0.06 ? new double[]{low, low + 0.05} : new double[]{feet.y};
        Vec3 eye = new Vec3(feet.x, heights[0] + TeleportUtils.eyeHeight(true), feet.z);
        for (double[] o : RightClick.REAIM_POINTS) {
            TeleportUtils.Rotation r = TeleportUtils.getDirection(eye,
                    new Vec3(block.getX() + o[0], block.getY() + o[1], block.getZ() + o[2]));
            if (holds(level, feet, heights, r.yaw(), r.pitch(), block, range)) {
                return new float[]{r.yaw(), r.pitch()};
            }
        }
        return null;
    }

    private static boolean holds(Level level, Vec3 feet, double[] heights, float yaw, float pitch, BlockPos block, double range) {
        Vec3 land = Vec3.atBottomCenterOf(block.above());
        Vec3 look = TeleportUtils.getLook(yaw, pitch);
        double crouched = TeleportUtils.eyeHeight(true);
        for (double y : heights) {
            Vec3 at = new Vec3(feet.x, y, feet.z);
            if (barrierOn(level, at.add(0.0, STANDING_EYE, 0.0), look, range)
                    || !TeleportUtils.landsOn(at.add(0.0, crouched, 0.0), yaw, pitch, range + 49.0, block)
                    || !land.equals(DashModel.plainLanding(level, at, STANDING_EYE, look, range))
                    || !land.equals(DashModel.plainLanding(level, at, crouched, look, range))) {
                return false;
            }
        }
        return true;
    }

    /** An opening wither door stands as barrier here after the server has dropped it, and the teleport then goes further. */
    private static boolean barrierOn(Level level, Vec3 eye, Vec3 look, double range) {
        for (int n = 1; n <= range; n++) {
            if (level.getBlockState(BlockPos.containing(eye.add(look.scale(n)))).is(Blocks.BARRIER)) {
                return true;
            }
        }
        return false;
    }
}
