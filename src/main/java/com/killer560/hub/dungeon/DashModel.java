package com.killer560.hub.dungeon;

import com.killer560.hub.util.RightClick;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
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
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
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
     * Where an Aspect of the Void used without sneak or a Hyperion lands the feet, cast from an eye {@code eyeHeight} over {@code feet};
     * null when he stays where he is. Measured on Hypixel (960 of 968 recorded landings): whole blocks along the look. At
     * each one the feet go in the block under it when that is free and the eye sees its center, else in the block itself
     * when there is head room over it; the first block that is not free, or whose center is out of sight, ends it, and so do
     * leaves over a block that cannot take the feet under it.
     */
    public static Vec3 plainLanding(BlockGetter level, Vec3 feet, double eyeHeight, Vec3 look, double range) {
        return new Landings(level, feet, eyeHeight, range).along(look);
    }

    /**
     * {@link #plainLanding} for many looks from one spot: whether a cell is free and in sight does not depend on the look, so
     * each is worked out once. For one thread and one search: a block changed since is not seen.
     */
    public static final class Landings {
        private final BlockGetter level;
        private final Vec3 feet;
        private final Vec3 eye;
        private final double range;
        private final Long2BooleanOpenHashMap open = new Long2BooleanOpenHashMap();

        public Landings(BlockGetter level, Vec3 feet, double eyeHeight, double range) {
            this.level = level;
            this.feet = feet;
            this.eye = feet.add(0.0, eyeHeight, 0.0);
            this.range = range;
        }

        public Vec3 along(Vec3 look) {
            BlockPos best = null;
            for (int n = 1; n <= range; n++) {
                BlockPos at = BlockPos.containing(eye.add(look.scale(n)));
                if (!open(at)) break;
                if (open(at.below())) {
                    best = at.below();
                } else if (!stopsPlain(level, at.above())) {
                    best = at;
                } else if (level.getBlockState(at.above()).getBlock() instanceof LeavesBlock) {
                    break; // the server walks on past other blocks over it, not past leaves
                }
            }
            // In his own column, from his feet to his eye, it moves nobody.
            if (best == null || best.getX() == Mth.floor(feet.x) && best.getZ() == Mth.floor(feet.z)
                    && best.getY() >= Mth.floor(feet.y) && best.getY() <= Mth.floor(eye.y)) {
                return null;
            }
            return Vec3.atBottomCenterOf(best);
        }

        private boolean open(BlockPos at) {
            long key = at.asLong();
            boolean is = open.get(key);
            if (!is && !open.containsKey(key)) {
                open.put(key, is = openTo(level, eye, at));
            }
            return is;
        }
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
     * Where a Wither Impact's dash of {@code range} along {@code player}'s look lands his feet, or null when it moves him nowhere:
     * the Aspect of the Void's landing with the Hyperion's range (measured on Hypixel: 5,205 of 5,254 recorded dashes).
     */
    public static Vec3 dashTarget(Level level, Player player, double range) {
        if (player == null || level == null) return null;
        // The body's aim, not the camera's (getViewVector would read ViewFreeze's held view), along Hypixel's exact look.
        return dashTarget(level, player, player.position(), RightClick.look(player.getYRot(), player.getXRot()), range);
    }

    /** {@link #dashTarget(Level, Player, double)} for a hypothetical start and look. Side-effect free. */
    public static Vec3 dashTarget(Level level, Player player, Vec3 from, Vec3 look, double range) {
        if (player == null || level == null || from == null || look == null) return null;
        return plainLanding(level, from, player.getEyePosition().y - player.getY(), look, range);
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
