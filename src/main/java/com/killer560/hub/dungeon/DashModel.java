package com.killer560.hub.dungeon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Where Hypixel's dashes and Superbooms land, as measured there: the sim answers with it and Auto Clear, Auto Beams and
 * Auto Superboom predict with it, so prediction and answer share one model with or without the sim.
 */
public final class DashModel {

    public static final double INSTANT_TRANSMISSION_BASE = 8.0;
    public static final int MAX_TUNERS = 4;
    /** How far from where a Superboom lands a crypt still counts as hit: a one-block gap is two blocks away. */
    public static final int SUPERBOOM_CRYPT_REACH = 3;
    /** How finely {@link #dashTarget} walks the look vector. */
    private static final double STEP = 0.25;

    private DashModel() {
    }

    /** How far an Instant Transmission goes with this item, in blocks. */
    public static double instantTransmissionRange(ItemStack held) {
        return INSTANT_TRANSMISSION_BASE + tuners(held);
    }

    /** Tuners on this item, read off its own tag - capped, because Hypixel caps it at four. */
    public static int tuners(ItemStack held) {
        var data = held.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data == null ? 0 : Math.min(MAX_TUNERS, Math.max(0, data.copyTag().getIntOr("tuned_transmission", 0)));
    }

    /**
     * Where an Aspect of the Void used without sneak lands the feet, cast from an eye {@code eyeHeight} over {@code feet};
     * null when he stays where he is. Measured on Hypixel (960 of 968 recorded landings): whole blocks along the look. At
     * each one the feet go in the block under it when that is free and the eye sees its center, else in the block itself
     * when there is head room over it; the first block that is not free, or whose center is out of sight, ends it.
     */
    public static Vec3 plainLanding(BlockGetter level, Vec3 feet, double eyeHeight, Vec3 look, double range) {
        Vec3 eye = feet.add(0.0, eyeHeight, 0.0);
        BlockPos best = null;
        for (int n = 1; n <= range; n++) {
            BlockPos at = BlockPos.containing(eye.add(look.scale(n)));
            if (!openTo(level, eye, at)) break;
            if (openTo(level, eye, at.below())) {
                best = at.below();
            } else if (!stopsPlain(level, at.above())) {
                best = at;
            }
        }
        // In his own column, from his feet to his eye, it moves nobody.
        if (best == null || best.getX() == Mth.floor(feet.x) && best.getZ() == Mth.floor(feet.z)
                && best.getY() >= Mth.floor(feet.y) && best.getY() <= Mth.floor(eye.y)) {
            return null;
        }
        return Vec3.atBottomCenterOf(best);
    }

    private static boolean openTo(BlockGetter level, Vec3 eye, BlockPos at) {
        // The cell over a wall or fence is half full: the server counts it as taken.
        return !stopsPlain(level, at) && !reachesUp(level, at.below()) && level.clip(new PlainSight(eye, Vec3.atCenterOf(at))).getType() == HitResult.Type.MISS;
    }

    /** A block the plain teleport does not enter: one with a collision box, carpets and ladders aside, or a torch. */
    private static boolean stopsPlain(BlockGetter level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof BaseTorchBlock || !letsThrough(s) && !s.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean reachesUp(BlockGetter level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).max(Direction.Axis.Y) > 1.0;
    }

    private static boolean letsThrough(BlockState s) {
        return s.getBlock() instanceof CarpetBlock || s.getBlock() instanceof LadderBlock;
    }

    /** The plain teleport's line of sight: Minecraft's block clip, seeing past carpets and ladders; a hopper is a whole block there, as in 1.8. */
    private static final class PlainSight extends ClipContext {
        PlainSight(Vec3 from, Vec3 to) {
            super(from, to, Block.COLLIDER, Fluid.NONE, CollisionContext.empty());
        }

        @Override
        public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
            return letsThrough(state) ? Shapes.empty() : state.is(Blocks.HOPPER) ? Shapes.block() : super.getBlockShape(state, level, pos);
        }
    }

    /**
     * Where a Wither Impact's dash of {@code range} along {@code player}'s look would land, or null when the player cannot move.
     *
     * <p>Measured on Hypixel: it lands you on a block (block center in x and z, whole y, as the planner predicts for
     * an AOTV hop, block + 1.0), travels along the look vector, and never lifts you (looking down moves you with no
     * change in height).
     */
    public static Vec3 dashTarget(Level level, Player player, double range) {
        if (player == null || level == null) return null;
        // The body's aim, not the camera's: getLookAngle is the rotation the use packet carried (client getViewVector would read ViewFreeze's held view).
        return dashTarget(level, player, player.position(), player.getLookAngle(), range);
    }

    /** {@link #dashTarget(Level, Player, double)} for a hypothetical start and look. Side-effect free. */
    public static Vec3 dashTarget(Level level, Player player, Vec3 from, Vec3 look, double range) {
        if (player == null || level == null || from == null || look == null) return null;
        return dashTarget(level, player, from, look, range, player.getEyePosition().y - player.getY());
    }

    /** The same with his eye {@code eyeHeight} over {@code from} instead of the pose's. */
    public static Vec3 dashTarget(Level level, Player player, Vec3 from, Vec3 look, double range, double eyeHeight) {
        if (player == null || level == null || from == null || look == null) return null;
        AABB box = player.getBoundingBox().move(from.subtract(player.position()));
        Vec3 best = null;
        // Once the look has driven the travel into something, the height it settled at for the rest of the walk; else null.
        Double lockedY = null;
        // A settled walk runs only to where the EYE's look meets a block (Auto Ice Fill aims at the next tile's feet).
        Vec3 eye = from.add(0, eyeHeight, 0);
        BlockHitResult eyeHit = level.clip(new ClipContext(eye, eye.add(look.scale(range)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double settledLimit = eyeHit != null && eyeHit.getType() == HitResult.Type.BLOCK
                ? eyeHit.getLocation().distanceTo(eye) : range;
        for (double d = STEP; d <= range + 1.0e-6; d += STEP) {
            if (lockedY != null && d > settledLimit + 1.0e-6) break;
            Vec3 full = from.add(look.scale(d));
            Vec3 candidate = snap(lockedY == null ? full : new Vec3(full.x, lockedY, full.z));
            if (candidate.equals(best)) {
                continue;   // the same block as the last step - nothing new to test
            }
            if (fits(level, player, box, from, candidate)) {
                best = candidate;
                continue;
            }
            if (lockedY != null) {
                // One block up, only onto something the eye's look passes over (Auto Ice Fill, slab to slab); bounded by the look so it cannot stack into a climb.
                Vec3 up = new Vec3(candidate.x, lockedY + 1.0, candidate.z);
                if (up.y <= full.y + eyeHeight && fits(level, player, box, from, up)) {
                    lockedY = up.y;
                    best = up;
                    continue;
                }
            }
            if (lockedY == null) {
                // A blocked vertical settles at the nearest height that fits between the look's and the start's: aiming
                // down settles on his floor, aiming up on the last block below the roof.
                double fromY = Math.floor(from.y);
                double dir = candidate.y > fromY ? -1.0 : 1.0;
                Vec3 settled = null;
                for (double y = candidate.y + dir;
                        dir < 0 ? y >= fromY : y <= fromY;
                        y += dir) {
                    Vec3 lower = new Vec3(candidate.x, y, candidate.z);
                    if (fits(level, player, box, from, lower)) {
                        settled = lower;
                        break;
                    }
                }
                // Never a step backward (a low ceiling would settle on his own block).
                if (settled != null
                        && (best == null || from.distanceToSqr(settled) > from.distanceToSqr(best))) {
                    lockedY = settled.y;
                    best = settled;
                    continue;
                }
            }
            break;
        }
        // His own block is not a teleport: aimed straight down the only spot that fits is the block he stands in, and
        // snap() would shift an off-center player up to 0.7 blocks sideways where Hypixel goes nowhere.
        if (best != null && Math.floor(best.x) == Math.floor(from.x) && Math.floor(best.z) == Math.floor(from.z)
                && best.y == Math.floor(from.y)) {
            return null;
        }
        return best;
    }

    /** Puts a position on the block Hypixel would have landed you on: centered in x and z, whole in y ({@code floor}, since the landing is the block you stand ON). */
    private static Vec3 snap(Vec3 at) { return new Vec3(Math.floor(at.x) + 0.5, Math.floor(at.y), Math.floor(at.z) + 0.5); }

    /** Whether the player's own box fits at {@code to}. */
    private static boolean fits(Level level, Player player, AABB box, Vec3 from, Vec3 to) {
        return level.noCollision(player, box.move(to.subtract(from)));
    }

    /** Where the charge goes off: the center of the face it hit (the TNT lands ON the block, not inside it). */
    public static Vec3 boomPoint(BlockPos hit, Direction face) {
        BlockPos out = hit.relative(face);
        return Vec3.atCenterOf(hit).add((out.getX() - hit.getX()) * 0.5, (out.getY() - hit.getY()) * 0.5,
                (out.getZ() - hit.getZ()) * 0.5);
    }

    /** Whether {@code p}'s block BOX is within {@link #SUPERBOOM_CRYPT_REACH} of the blast point (reach is measured to the box). */
    public static boolean boomInReach(Vec3 boom, BlockPos p) {
        double dx = Math.max(0.0, Math.max(p.getX() - boom.x, boom.x - (p.getX() + 1)));
        double dy = Math.max(0.0, Math.max(p.getY() - boom.y, boom.y - (p.getY() + 1)));
        double dz = Math.max(0.0, Math.max(p.getZ() - boom.z, boom.z - (p.getZ() + 1)));
        return dx * dx + dy * dy + dz * dz <= SUPERBOOM_CRYPT_REACH * SUPERBOOM_CRYPT_REACH + 1e-9;
    }
}
