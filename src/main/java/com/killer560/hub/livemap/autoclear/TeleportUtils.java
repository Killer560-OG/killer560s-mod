package com.killer560.hub.livemap.autoclear;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Set;

/**
 * Etherwarp voxel traversal and transmission prediction, with the parts of {@code VecUtils} it uses and
 * {@code WorldUtils.etherwarpable}. Pure world reads, safe from the pathfinder worker threads.
 */
public final class TeleportUtils {

    public static final int PASSABLE = 1;
    public static final int BLOCKS_FEET = 2;
    /** Hypixel's etherwarp ray stops on it, but the body may still stand in it: PASSABLE stays set for the clearance above a landing. */
    public static final int RAY_STOP = 64;

    private static volatile int[] blockFlags;

    private TeleportUtils() {
    }

    /** The reference {@code Direction}: yaw/pitch in wrapped degrees plus distance. */
    public record Rotation(float yaw, float pitch, double distance) {
    }

    /** The reference {@code RaycastResult}. */
    public record RaycastResult(boolean succeeded, BlockPos pos, BlockState state) {
        public static final RaycastResult NONE = new RaycastResult(false, null, null);
    }

    /** The modern sneaking eye height (1.14+ crouching pose), which Hypixel's etherwarp casts from. */
    public static final double SNEAK_EYE = 1.27;
    /** Minecraft 1.8.9's sneaking eye height (1.62 - 0.08). p3sim.net casts its etherwarp from it, so there every prediction casts from 1.54. */
    public static final double SNEAK_EYE_1_8 = 1.54;

    public static double eyeHeight(boolean sneak) {
        return sneak ? sneakEye() : 1.62;
    }

    /** {@link #SNEAK_EYE_1_8} while connected to p3sim.net, else {@link #SNEAK_EYE}. */
    public static double sneakEye() {
        return com.killer560.hub.fastleap.Floor7Tracker.isOnP3Sim() ? SNEAK_EYE_1_8 : SNEAK_EYE;
    }

    public static Vec3 getLook(float yaw, float pitch) {
        return com.killer560.hub.util.RightClick.look(yaw, pitch);
    }

    public static Rotation getDirection(Vec3 from, Vec3 to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double distXZ = Math.sqrt(dx * dx + dz * dz);
        double dist = Math.sqrt(distXZ * distXZ + dy * dy);
        float yaw = (float) -Math.toDegrees(Math.atan2(dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, distXZ));
        return new Rotation(Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch), dist);
    }

    private static int[] flags() {
        int[] f = blockFlags;
        if (f == null) {
            synchronized (TeleportUtils.class) {
                if (blockFlags == null) {
                    blockFlags = buildFlags();
                }
                f = blockFlags;
            }
        }
        return f;
    }

    private static int[] buildFlags() {
        int[] out = new int[Block.BLOCK_STATE_REGISTRY.size()];
        for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
            Block block = state.getBlock();
            boolean passable = block instanceof AirBlock
                    || block instanceof FlowerBlock || block instanceof TallGrassBlock || block instanceof BushBlock
                    || block instanceof TallFlowerBlock || block instanceof ShortDryGrassBlock
                    || block instanceof TorchBlock || block instanceof RedstoneTorchBlock
                    || block instanceof TripWireBlock || block instanceof TripWireHookBlock
                    || block instanceof RailBlock || block instanceof FireBlock || block instanceof VineBlock
                    || block instanceof LiquidBlock || block instanceof SaplingBlock
                    || block instanceof CropBlock || block instanceof StemBlock
                    || block instanceof SeagrassBlock || block instanceof TallSeagrassBlock
                    || block instanceof SugarCaneBlock || block instanceof MushroomBlock || block instanceof NetherWartBlock
                    || block instanceof RedstoneWireBlock || block instanceof ComparatorBlock || block instanceof RepeaterBlock
                    || block instanceof SmallDripleafBlock || block instanceof BigDripleafStemBlock
                    || block instanceof DoublePlantBlock || block instanceof LeverBlock || block instanceof SnowLayerBlock
                    || block instanceof BubbleColumnBlock || block instanceof GrowingPlantBlock
                    || block instanceof PistonHeadBlock || block instanceof DryVegetationBlock
                    || block instanceof ButtonBlock || block instanceof LanternBlock
                    || block instanceof SkullBlock || block instanceof WallSkullBlock
                    || block instanceof LadderBlock || block instanceof FlowerPotBlock || block instanceof WebBlock
                    || block instanceof NetherPortalBlock || block instanceof CandleBlock;
            boolean blocksFeet = block instanceof SkullBlock || block instanceof WallSkullBlock
                    || block instanceof FlowerPotBlock || block instanceof LadderBlock;
            int id = Block.getId(state);
            if (id >= 0 && id < out.length) {
                out[id] = (passable ? PASSABLE : 0) | (blocksFeet ? BLOCKS_FEET : 0)
                        | (block instanceof TripWireHookBlock ? RAY_STOP : 0);
            }
        }
        return out;
    }

    public static int flagsOf(BlockState state) {
        int[] f = flags();
        int id = Block.getId(state);
        return id >= 0 && id < f.length ? f[id] : 0;
    }

    /** Whether the etherwarp ray stops on this block. */
    public static boolean stopsRay(BlockState state) {
        return (flagsOf(state) & (PASSABLE | RAY_STOP)) != PASSABLE;
    }

    private static final Set<Block> PASSABLE_BLOCKS = Set.of(
            Blocks.AIR, Blocks.CAVE_AIR, Blocks.VOID_AIR,
            Blocks.WATER, Blocks.LAVA, Blocks.TALL_GRASS, Blocks.SHORT_GRASS,
            Blocks.FERN, Blocks.LARGE_FERN, Blocks.DANDELION, Blocks.POPPY,
            Blocks.BLUE_ORCHID, Blocks.ALLIUM, Blocks.AZURE_BLUET, Blocks.RED_TULIP,
            Blocks.ORANGE_TULIP, Blocks.WHITE_TULIP, Blocks.PINK_TULIP, Blocks.OXEYE_DAISY,
            Blocks.CORNFLOWER, Blocks.LILY_OF_THE_VALLEY, Blocks.WITHER_ROSE, Blocks.SUNFLOWER,
            Blocks.TORCH, Blocks.WALL_TORCH, Blocks.REDSTONE_WIRE, Blocks.REDSTONE_TORCH, Blocks.REDSTONE_WALL_TORCH,
            Blocks.SNOW, Blocks.VINE, Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM,
            Blocks.SUGAR_CANE, Blocks.KELP, Blocks.CARROTS, Blocks.POTATOES, Blocks.WHEAT,
            Blocks.BEETROOTS, Blocks.SWEET_BERRY_BUSH, Blocks.DEAD_BUSH, Blocks.CANDLE);

    private static Level level() {
        return Minecraft.getInstance().level;
    }

    /** The reference {@code WorldUtils.etherwarpable}. */
    public static boolean etherwarpable(BlockPos pos) {
        Level level = level();
        if (level == null) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (!stopsRay(state)) {
            return false;
        }
        double collisionTop = state.getCollisionShape(level, pos).max(Direction.Axis.Y);
        int feetY = pos.getY() + (int) Math.max(1.0, Math.ceil(collisionTop));
        int feet = flagsOf(level.getBlockState(new BlockPos(pos.getX(), feetY, pos.getZ())));
        if ((feet & PASSABLE) == 0 || (feet & BLOCKS_FEET) != 0) {
            return false;
        }
        int head = flagsOf(level.getBlockState(new BlockPos(pos.getX(), feetY + 1, pos.getZ())));
        return !((head & PASSABLE) == 0 || (head & BLOCKS_FEET) != 0);
    }

    /** {@link #etherwarpable} and inside the dungeon ({@link #underCover}): a block an automation may stand on. Only a block he chose or recorded himself may be less. */
    public static boolean standable(BlockPos pos) {
        return etherwarpable(pos) && underCover(pos);
    }

    /** {@link #standable} and also a block he may land on on the way: not a block he would drop half a block or more from, nor on the landing blacklist ({@link LevelEtherGrid#fullLanding}). */
    public static boolean landable(BlockPos pos) {
        Level level = level();
        return level != null && standable(pos) && LevelEtherGrid.fullLanding(level, pos);
    }

    public static RaycastResult getEtherPos(Vec3 from, float yaw, float pitch) {
        return getEtherPos(from, yaw, pitch, 61.0);
    }

    public static RaycastResult getEtherPos(Vec3 from, float yaw, float pitch, double distance) {
        Vec3 to = getLook(Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch)).scale(distance).add(from);
        return traverseVoxels(from.x, from.y, from.z, to.x, to.y, to.z, true);
    }

    public static RaycastResult getTeleportPos(Vec3 from, float yaw, float pitch, double distance) {
        Vec3 look = getLook(Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch));
        return predictTransmission(from.x, from.y, from.z, look.x, look.y, look.z, distance);
    }

    /**
     * The reference {@code getEtherwarpDirection} (Aton), made to aim where it will actually land: it aims at the middle
     * of a face first ({@link #AIM_POINTS}), since a ray grazing an edge is a coin toss, and every answer is checked by
     * casting the REAL hop (the float yaw and pitch it is sent with, along {@link #getLook}, for exactly {@code dist}
     * blocks) and refused unless that ray lands on {@code to}. The edge points remain as a last resort, under the same check.
     */
    public static Rotation getEtherwarpDirection(Vec3 from, BlockPos to, double dist) {
        if (pastHop(from, to, dist)) {
            return null;
        }
        // FIRM FIRST: an aim that lands for its exact float yaw and pitch can still be a coin toss, since a line to a point
        // on the half-block lattice often runs exactly through a block edge and the server, reading the yaw a few float
        // bits off, breaks the tie the other way. So an aim that lands for every look within EtherSearch.AIM_MARGIN
        // (holds()) is taken first; only when there is none does the first exact landing go.
        Rotation fragile = null;
        for (double[][] set : new double[][][]{AIM_POINTS, FIRM_POINTS, VISIBLE_OFFSETS}) {
            for (double[] o : set) {
                Rotation r = aimAt(from, to, o, dist);
                if (r == null) {
                    continue;
                }
                if (holdsOn(from, r.yaw(), r.pitch(), dist, to)) {
                    return r;
                }
                if (fragile == null) {
                    fragile = r;
                }
            }
        }
        if (fragile != null) {
            // Every point of every visible face, down to a sixteenth of a block (EtherSearch.aimExact), only for a block already seen to be reachable.
            Rotation exact = exactEtherwarpDirection(from, to, dist);
            if (exact != null) {
                return exact;
            }
            fragileAims++;
        }
        return fragile;
    }

    /**
     * The look to warp onto {@code to} once he is off the spot {@code yaw}/{@code pitch} were chosen for, or null. When the
     * sample points give only a coin-toss aim (or none), the looks within a degree of the old one are tried: the clear
     * window there can be narrower than the sixteenths {@link #exactEtherwarpDirection} samples.
     */
    public static Rotation reaim(Vec3 from, BlockPos to, double dist, float yaw, float pitch) {
        Rotation rot = getEtherwarpDirection(from, to, dist);
        if (rot == null) {
            rot = exactEtherwarpDirection(from, to, dist);
        }
        if (rot != null && holdsOn(from, rot.yaw(), rot.pitch(), dist, to)) {
            return rot;
        }
        for (int ring = 1; ring <= 20; ring++) {
            for (int i = -ring; i <= ring; i++) {
                // The ring's edge only: every row of its two end columns, the two end rows of the others.
                for (int j = -ring; j <= ring; j += Math.abs(i) == ring ? 1 : 2 * ring) {
                    float y = yaw + i * 0.05f;
                    float p = Mth.clamp(pitch + j * 0.05f, -90f, 90f);
                    if (holdsOn(from, y, p, dist, to)) {
                        return new Rotation(Mth.wrapDegrees(y), p, Vec3.atCenterOf(to).distanceTo(from));
                    }
                }
            }
        }
        return rot;
    }

    /**
     * Whether one etherwarp from {@code from} lands on {@code to} at one of its face-center {@link #AIM_POINTS}: the yes or
     * no for many blocks, most of them out of sight, without working out which aim holds.
     */
    public static boolean oneHop(Vec3 from, BlockPos to, double dist) {
        if (!pastHop(from, to, dist)) {
            for (double[] o : AIM_POINTS) {
                if (aimAt(from, to, o, dist) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean pastHop(Vec3 from, BlockPos to, double dist) {
        return Vec3.atCenterOf(to).distanceToSqr(from) > (dist + 1) * (dist + 1);
    }

    /** The look from {@code from} at the point {@code o} of {@code to}, when that hop lands on it; else null. */
    private static Rotation aimAt(Vec3 from, BlockPos to, double[] o, double dist) {
        Vec3 at = new Vec3(to.getX() + o[0], to.getY() + o[1], to.getZ() + o[2]);
        if (!to.equals(traverseVoxels(from.x, from.y, from.z, at.x, at.y, at.z, true).pos())) {
            return null;
        }
        Rotation r = getDirection(from, at);
        return landsOn(from, r.yaw(), r.pitch(), dist, to) ? r : null;
    }

    /** The planner's exhaustive firm aim ({@link EtherSearch#aimExact}) from {@code from} onto {@code to}, or null. Costly; for a run-time aim that found nothing on the sample points. */
    public static Rotation exactEtherwarpDirection(Vec3 from, BlockPos to, double dist) {
        Level level = level();
        if (level == null) {
            return null;
        }
        EtherSearch es = new EtherSearch(new LevelEtherGrid(level));
        if (!es.aimExact(from.x, from.y, from.z, to.getX(), to.getY(), to.getZ(), dist)
                || !holdsOn(from, es.aimYaw, es.aimPitch, dist, to)) {
            return null;
        }
        return new Rotation(es.aimYaw, es.aimPitch, Vec3.atCenterOf(to).distanceTo(from));
    }

    /** Whether the etherwarp cast from {@code from} along {@code yaw}/{@code pitch} for {@code dist} lands on {@code to}. */
    public static boolean landsOn(Vec3 from, float yaw, float pitch, double dist, BlockPos to) {
        Vec3 end = getLook(yaw, pitch).scale(dist).add(from);
        RaycastResult real = traverseVoxels(from.x, from.y, from.z, end.x, end.y, end.z, true);
        return real.succeeded() && to.equals(real.pos());
    }

    /** {@link #landsOn} for the look itself and nudged {@link EtherSearch#AIM_MARGIN} either way in yaw and pitch (the server's float reading of the look may be that far off). */
    public static boolean holdsOn(Vec3 from, float yaw, float pitch, double dist, BlockPos to) {
        float m = EtherSearch.AIM_MARGIN;
        return landsOn(from, yaw, pitch, dist, to) && landsOn(from, yaw + m, pitch, dist, to)
                && landsOn(from, yaw - m, pitch, dist, to) && landsOn(from, yaw, pitch + m, dist, to)
                && landsOn(from, yaw, pitch - m, dist, to);
    }

    private static int fragileAims;

    /** Aims {@link #getEtherwarpDirection} handed back with no firm one to be had - read by the testkit. */
    public static int fragileAims() {
        return fragileAims;
    }

    /** Top-face points off the half-block lattice ({@code EtherSearch.FIRM_POINTS}): lines to them do not run exactly through block edges. */
    private static final double[][] FIRM_POINTS = {
            {0.37, 0.97, 0.61}, {0.63, 0.97, 0.39}, {0.41, 0.97, 0.43}, {0.59, 0.97, 0.57},
            {0.23, 0.97, 0.62}, {0.77, 0.97, 0.38}, {0.62, 0.97, 0.23}, {0.38, 0.97, 0.77},
            {0.03, 0.43, 0.41}, {0.97, 0.57, 0.59}, {0.41, 0.43, 0.03}, {0.59, 0.57, 0.97}
    };

    /** Aim points a few hundredths INSIDE a block's faces, best first: top, the four sides at mid height, then the bottom. */
    private static final double[][] AIM_POINTS = {
            {0.5, 0.97, 0.5},
            {0.3, 0.97, 0.3}, {0.7, 0.97, 0.3}, {0.3, 0.97, 0.7}, {0.7, 0.97, 0.7},
            {0.5, 0.97, 0.15}, {0.5, 0.97, 0.85}, {0.15, 0.97, 0.5}, {0.85, 0.97, 0.5},
            {0.03, 0.5, 0.5}, {0.97, 0.5, 0.5}, {0.5, 0.5, 0.03}, {0.5, 0.5, 0.97},
            {0.03, 0.85, 0.5}, {0.97, 0.85, 0.5}, {0.5, 0.85, 0.03}, {0.5, 0.85, 0.97},
            {0.5, 0.03, 0.5}
    };

    private static final double[][] VISIBLE_OFFSETS = {
            {0.5, 1.0, 0.5}, {0.0, 0.5, 0.5}, {1.0, 0.5, 0.5}, {0.5, 0.5, 0.0}, {0.5, 0.5, 1.0}, {0.5, 0.0, 0.5},
            {0.0, 0.001, 0.001}, {0.0, 0.001, 0.999}, {0.0, 0.999, 0.001}, {0.0, 0.999, 0.999},
            {1.0, 0.001, 0.001}, {1.0, 0.001, 0.999}, {1.0, 0.999, 0.001}, {1.0, 0.999, 0.999},
            {0.001, 0.001, 0.0}, {0.001, 0.999, 0.0}, {0.999, 0.001, 0.0}, {0.999, 0.999, 0.0},
            {0.001, 0.001, 1.0}, {0.001, 0.999, 1.0}, {0.999, 0.001, 1.0}, {0.999, 0.999, 1.0},
            {0.001, 0.0, 0.001}, {0.001, 0.0, 0.999}, {0.999, 0.0, 0.001}, {0.999, 0.0, 0.999},
            {0.001, 1.0, 0.001}, {0.001, 1.0, 0.999}, {0.999, 1.0, 0.001}, {0.999, 1.0, 0.999}
    };

    /** The reference {@code getVisiblePoint}: first of 30 sample points on the block the etherwarp ray actually lands on. */
    public static Vec3 getVisiblePoint(Vec3 from, BlockPos to) {
        for (double[] o : VISIBLE_OFFSETS) {
            double tx = to.getX() + o[0];
            double ty = to.getY() + o[1];
            double tz = to.getZ() + o[2];
            RaycastResult hit = traverseVoxels(from.x, from.y, from.z, tx, ty, tz, true);
            if (to.equals(hit.pos())) {
                return new Vec3(tx, ty, tz);
            }
        }
        return null;
    }

    /** The reference {@code traverseVoxels} (unclambomb6): first solid block along the ray with etherwarp head/feet clearance. */
    public static RaycastResult traverseVoxels(double x0, double y0, double z0, double x1, double y1, double z1, boolean etherwarp) {
        return traverseVoxels(level(), x0, y0, z0, x1, y1, z1, etherwarp, false);
    }

    /** The same walk over a given level; the dungeon sim's server-side etherwarp uses it so the sim and the planner share one model of where a hop lands. */
    public static RaycastResult traverseVoxels(Level level, double x0, double y0, double z0, double x1, double y1, double z1,
                                               boolean etherwarp) {
        return traverseVoxels(level, x0, y0, z0, x1, y1, z1, etherwarp, true);
    }

    /** @param eyeStops a {@link #RAY_STOP} block at the eye ends the ray, as on Hypixel; planners let it through, as {@link EtherSearch#cast} does */
    private static RaycastResult traverseVoxels(Level level, double x0, double y0, double z0, double x1, double y1, double z1,
                                                boolean etherwarp, boolean eyeStops) {
        if (level == null) {
            return RaycastResult.NONE;
        }
        double x = Math.floor(x0);
        double y = Math.floor(y0);
        double z = Math.floor(z0);
        double endX = Math.floor(x1);
        double endY = Math.floor(y1);
        double endZ = Math.floor(z1);
        double dirX = x1 - x0;
        double dirY = y1 - y0;
        double dirZ = z1 - z0;
        int stepX = (int) Math.signum(dirX);
        int stepY = (int) Math.signum(dirY);
        int stepZ = (int) Math.signum(dirZ);
        double invDirX = dirX != 0.0 ? 1.0 / dirX : Double.MAX_VALUE;
        double invDirY = dirY != 0.0 ? 1.0 / dirY : Double.MAX_VALUE;
        double invDirZ = dirZ != 0.0 ? 1.0 / dirZ : Double.MAX_VALUE;
        double tDeltaX = Math.abs(invDirX * stepX);
        double tDeltaY = Math.abs(invDirY * stepY);
        double tDeltaZ = Math.abs(invDirZ * stepZ);
        double tMaxX = Math.abs((x + Math.max(stepX, 0) - x0) * invDirX);
        double tMaxY = Math.abs((y + Math.max(stepY, 0) - y0) * invDirY);
        double tMaxZ = Math.abs((z + Math.max(stepZ, 0) - z0) * invDirZ);

        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        int lastChunkX = Integer.MIN_VALUE;
        int lastChunkZ = Integer.MIN_VALUE;
        LevelChunk chunk = null;

        for (int iter = 0; iter < 1000; iter++) {
            mut.set(x, y, z);
            int cx = ((int) x) >> 4;
            int cz = ((int) z) >> 4;
            if (cx != lastChunkX || cz != lastChunkZ) {
                // On the client getChunk never returns null: a missing chunk comes back empty (all air) and the ray
                // would go through a real wall. Unknown is no landing.
                chunk = !level.isClientSide() || com.killer560.hub.util.ClientChunks.isLoaded(level, cx, cz)
                        ? level.getChunk(cx, cz) : null;
                lastChunkX = cx;
                lastChunkZ = cz;
            }
            if (chunk == null) {
                return RaycastResult.NONE;
            }
            BlockState state = chunk.getBlockState(mut);
            int id = Block.getId(state);
            boolean passable = (flagsOf(state) & PASSABLE) != 0;
            boolean stops = iter == 0 && !eyeStops ? !passable : stopsRay(state);
            if ((etherwarp && stops) || (!etherwarp && id != 0)) {
                BlockPos hitPos = mut.immutable();
                if (!etherwarp && passable) {
                    return new RaycastResult(false, hitPos, state);
                }
                double collisionTop = state.getCollisionShape(level, hitPos).max(Direction.Axis.Y);
                double clearanceBaseY = hitPos.getY() + Math.max(1.0, Math.ceil(collisionTop));
                for (int up = 0; up < 2; up++) {
                    mut.set(x, clearanceBaseY + up, z);
                    int flags = flagsOf(chunk.getBlockState(mut));
                    if ((flags & PASSABLE) == 0 || (flags & BLOCKS_FEET) != 0) {
                        return new RaycastResult(false, hitPos, state);
                    }
                }
                return new RaycastResult(true, hitPos, state);
            }
            if (x == endX && y == endY && z == endZ) {
                return RaycastResult.NONE;
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                tMaxX += tDeltaX;
                x += stepX;
            } else if (tMaxY <= tMaxZ) {
                tMaxY += tDeltaY;
                y += stepY;
            } else {
                tMaxZ += tDeltaZ;
                z += stepZ;
            }
        }
        return RaycastResult.NONE;
    }

    /** The reference {@code predictTransmission}. */
    public static RaycastResult predictTransmission(double x0, double y0, double z0, double dx, double dy, double dz, double distance) {
        Level level = level();
        if (level == null) {
            return RaycastResult.NONE;
        }
        double x = Math.floor(x0);
        double y = Math.floor(y0);
        double z = Math.floor(z0);
        double rayX = dx * distance;
        double rayY = dy * distance;
        double rayZ = dz * distance;
        double x1 = x0 + rayX;
        double y1 = y0 + rayY;
        double z1 = z0 + rayZ;
        double endX = Math.floor(x1);
        double endY = Math.floor(y1);
        double endZ = Math.floor(z1);
        double dirX = x1 - x0;
        double dirY = y1 - y0;
        double dirZ = z1 - z0;
        int stepX = (int) Math.signum(dirX);
        int stepY = (int) Math.signum(dirY);
        int stepZ = (int) Math.signum(dirZ);
        double invDirX = dirX != 0.0 ? 1.0 / dirX : Double.MAX_VALUE;
        double invDirY = dirY != 0.0 ? 1.0 / dirY : Double.MAX_VALUE;
        double invDirZ = dirZ != 0.0 ? 1.0 / dirZ : Double.MAX_VALUE;
        double invRayX = rayX != 0.0 ? 1.0 / rayX : Double.MAX_VALUE;
        double invRayY = rayY != 0.0 ? 1.0 / rayY : Double.MAX_VALUE;
        double invRayZ = rayZ != 0.0 ? 1.0 / rayZ : Double.MAX_VALUE;
        double tDeltaX = Math.abs(invDirX * stepX);
        double tDeltaY = Math.abs(invDirY * stepY);
        double tDeltaZ = Math.abs(invDirZ * stepZ);
        double tMaxX = Math.abs((x + Math.max(stepX, 0) - x0) * invDirX);
        double tMaxY = Math.abs((y + Math.max(stepY, 0) - y0) * invDirY);
        double tMaxZ = Math.abs((z + Math.max(stepZ, 0) - z0) * invDirZ);

        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        int lastChunkX = Integer.MIN_VALUE;
        int lastChunkZ = Integer.MIN_VALUE;
        LevelChunk chunk = null;
        double lastX = x;
        double lastY = y;
        double lastZ = z;
        BlockState lastState = null;
        int stepCount = 0;

        for (int iter = 0; iter < 1000; iter++) {
            mut.set(x, y, z);
            int cx = ((int) x) >> 4;
            int cz = ((int) z) >> 4;
            if (cx != lastChunkX || cz != lastChunkZ) {
                // On the client getChunk never returns null: a missing chunk comes back empty (all air) and the ray
                // would go through a real wall. Unknown is no landing.
                chunk = !level.isClientSide() || com.killer560.hub.util.ClientChunks.isLoaded(level, cx, cz)
                        ? level.getChunk(cx, cz) : null;
                lastChunkX = cx;
                lastChunkZ = cz;
            }
            if (chunk == null) {
                return RaycastResult.NONE;
            }
            BlockState stateFeet = chunk.getBlockState(mut);
            boolean hitFeet = checkBlockCollision(level, mut, stateFeet, x0, y0, z0, invRayX, invRayY, invRayZ);
            mut.set(x, y + 1.0, z);
            BlockState stateHead = chunk.getBlockState(mut);
            boolean hitHead = checkBlockCollision(level, mut, stateHead, x0, y0, z0, invRayX, invRayY, invRayZ);
            if (hitFeet || hitHead) {
                return stepCount == 0
                        ? new RaycastResult(false, mut.immutable(), hitFeet ? stateFeet : stateHead)
                        : new RaycastResult(true, BlockPos.containing(lastX, lastY, lastZ), lastState);
            }
            if (x == endX && y == endY && z == endZ) {
                return new RaycastResult(true, BlockPos.containing(x, y, z), stateFeet);
            }
            lastX = x;
            lastY = y;
            lastZ = z;
            lastState = stateFeet;
            stepCount++;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                tMaxX += tDeltaX;
                x += stepX;
            } else if (tMaxY <= tMaxZ) {
                tMaxY += tDeltaY;
                y += stepY;
            } else {
                tMaxZ += tDeltaZ;
                z += stepZ;
            }
        }
        return RaycastResult.NONE;
    }

    private static boolean checkBlockCollision(Level level, BlockPos.MutableBlockPos mut, BlockState state,
                                               double x0, double y0, double z0, double invRayX, double invRayY, double invRayZ) {
        if (PASSABLE_BLOCKS.contains(state.getBlock())) {
            return false;
        }
        VoxelShape shape = state.getCollisionShape(level, mut);
        if (shape.isEmpty()) {
            return false;
        }
        AABB bounds = shape.bounds();
        if (bounds.maxX - bounds.minX >= 1.0 && bounds.maxY - bounds.minY >= 1.0 && bounds.maxZ - bounds.minZ >= 1.0) {
            return true;
        }
        double minX = mut.getX() + bounds.minX;
        double minY = mut.getY() + bounds.minY;
        double minZ = mut.getZ() + bounds.minZ;
        double maxX = mut.getX() + bounds.maxX;
        double maxY = mut.getY() + bounds.maxY;
        double maxZ = mut.getZ() + bounds.maxZ;
        double t1X = (minX - x0) * invRayX;
        double t2X = (maxX - x0) * invRayX;
        double tMin = Math.min(t1X, t2X);
        double tMax = Math.max(t1X, t2X);
        double t1Y = (minY - y0) * invRayY;
        double t2Y = (maxY - y0) * invRayY;
        tMin = Math.max(tMin, Math.min(t1Y, t2Y));
        tMax = Math.min(tMax, Math.max(t1Y, t2Y));
        double t1Z = (minZ - z0) * invRayZ;
        double t2Z = (maxZ - z0) * invRayZ;
        tMin = Math.max(tMin, Math.min(t1Z, t2Z));
        tMax = Math.min(tMax, Math.max(t1Z, t2Z));
        return tMax >= Math.max(0.0, tMin) && tMin <= 1.0;
    }

    private static final int SPHERE_RADIUS = 25;
    private static volatile long[] sphere;

    /** The reference {@code BlockPos.nearbyBlocks(25f) { it.etherwarpable }.firstOrNull}: closest etherwarpable block. */
    public static BlockPos nearestEtherwarpable(BlockPos center) {
        return nearestEtherwarpable(center, (BlockPos) null);
    }

    /** {@link #nearestEtherwarpable(BlockPos)} on {@code center}'s own side of a door ({@code door} its lock block, null = anywhere). */
    public static BlockPos nearestEtherwarpable(BlockPos center, BlockPos door) {
        long[] table = sphere;
        if (table == null) {
            table = buildSphere();
            sphere = table;
        }
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        for (long packed : table) {
            mut.set(center.getX() + BlockPos.getX(packed), center.getY() + BlockPos.getY(packed), center.getZ() + BlockPos.getZ(packed));
            if (sameSide(center, door, mut.getX(), mut.getZ()) && landable(mut)) {
                return mut.immutable();
            }
        }
        return null;
    }

    /** The nearest landing to {@code center} (not it), within {@code radius} on its side of {@code door}, that an etherwarp can leave again ({@link #hasWayOut}); at most {@code tries} are tested, null with none. */
    public static BlockPos nearestWithWayOut(BlockPos center, BlockPos door, int radius, int tries) {
        long[] table = sphere;
        if (table == null) {
            table = buildSphere();
            sphere = table;
        }
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        for (long packed : table) {
            int dx = BlockPos.getX(packed);
            int dy = BlockPos.getY(packed);
            int dz = BlockPos.getZ(packed);
            if (dx * dx + dy * dy + dz * dz > radius * radius) {
                return null;   // the table runs nearest first
            }
            mut.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
            if ((dx | dy | dz) != 0 && sameSide(center, door, mut.getX(), mut.getZ()) && landable(mut)) {
                BlockPos at = mut.immutable();
                if (hasWayOut(at)) {
                    return at;
                }
                if (--tries <= 0) {
                    return null;
                }
            }
        }
        return null;
    }

    /** Whether a warp can land on {@code pos} in the planner's view of the level, which keeps chunks the client no longer has. */
    public static boolean etherwarpablePlanned(BlockPos pos) {
        Level level = level();
        return level != null && new EtherSearch(new LevelEtherGrid(level)).etherwarpable(pos.getX(), pos.getY(), pos.getZ());
    }

    /** {@link #nearestEtherwarpable(BlockPos)} read through the planner's view of the level (see the overload below). */
    public static BlockPos nearestEtherwarpablePlanned(BlockPos center) {
        return nearestEtherwarpablePlanned(center, null);
    }

    /** {@link #nearestEtherwarpablePlanned(BlockPos)} on {@code center}'s side of {@code door} (null = anywhere). */
    public static BlockPos nearestEtherwarpablePlanned(BlockPos center, BlockPos door) {
        Level level = level();
        return level == null ? null : nearestEtherwarpable(center, new EtherSearch(new LevelEtherGrid(level)), door);
    }

    /** Whether column x, z lies on {@code center}'s side of {@code door} along its axis (always with no door or a center in the doorway). */
    private static boolean sameSide(BlockPos center, BlockPos door, int x, int z) {
        if (door == null) {
            return true;
        }
        int ax = center.getX() - door.getX();
        int az = center.getZ() - door.getZ();
        return Math.abs(ax) >= Math.abs(az) ? ax == 0 || ax * (x - door.getX()) > 0 : az * (z - door.getZ()) > 0;
    }

    /** {@link #nearestEtherwarpable(BlockPos)} read through the planner's own view of the world instead of the client's chunks, for a spot in a chunk the client does not have (it reads as air). */
    public static BlockPos nearestEtherwarpable(BlockPos center, EtherSearch search, BlockPos door) {
        EtherSearch.CellTest inside = insideTest(search.grid(), level());
        long[] table = sphere;
        if (table == null) {
            table = buildSphere();
            sphere = table;
        }
        for (long packed : table) {
            int x = center.getX() + BlockPos.getX(packed);
            int y = center.getY() + BlockPos.getY(packed);
            int z = center.getZ() + BlockPos.getZ(packed);
            if (sameSide(center, door, x, z) && search.etherwarpable(x, y, z) && inside.test(x, y, z)) {
                return new BlockPos(x, y, z);
            }
        }
        return null;
    }

    /** How far above a landing to look for the dungeon's own rock. See {@link #covered}. */
    private static final int COVER_SCAN = 64;

    /** Nothing to check at or near the dungeon's floor, which is where almost every landing is. */
    private static final int COVER_FLOOR_SLACK = 6;

    /**
     * Whether a landing is INSIDE the dungeon rather than on top of it or between its rooms, in the sim and on Hypixel: the
     * one rule every landing chooser goes by, read through any grid.
     *
     * <p>A landing inside has the dungeon's own rock above it; one on a roof has nothing. Skipped within
     * {@link #COVER_FLOOR_SLACK} of floor height ({@code floor}), so the column read only runs for a suspicious candidate.
     * On the line between two rooms ({@code tiles}: this is a dungeon floor) only the doorway's own floor is skipped: the
     * top of a door frame is that low too, and the slit it stands in leads into no room.
     */
    static boolean covered(EtherSearch.Grid grid, int x, int y, int z, int floor, int topY, boolean tiles) {
        if (y <= floor || y <= floor + COVER_FLOOR_SLACK
                && !(tiles && com.killer560.hub.livemap.DungeonLayout.betweenTiles(x, z))) {
            return true;
        }
        // From +3, not +1: the two blocks of standing room over the landing are air by definition.
        for (int yy = y + 3, top = Math.min(topY, y + COVER_SCAN); yy <= top; yy++) {
            if ((grid.flags(x, yy, z) & EtherSearch.AIR) == 0) {
                return true;
            }
        }
        return false;
    }

    /** {@link #covered} for {@code level} as it is now, for a burst of candidates read through {@code grid}. */
    static EtherSearch.CellTest insideTest(EtherSearch.Grid grid, Level level) {
        int floor = 69 + com.killer560.hub.livemap.DungeonLayout.simYOffset();
        int topY = level.getMaxY();
        boolean tiles = com.killer560.hub.secrets.DungeonState.isInDungeon() && !com.killer560.hub.dungeon.DungeonModel.isInBoss();
        return (x, y, z) -> covered(grid, x, y, z, floor, topY, tiles);
    }

    /** {@link #covered} for one landing, in the client's own chunks; any thread. */
    public static boolean underCover(BlockPos landing) {
        Level level = level();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        return level == null || insideTest((x, y, z) -> level.getBlockState(at.set(x, y, z)).isAir() ? EtherSearch.AIR : 0, level)
                .test(landing.getX(), landing.getY(), landing.getZ());
    }

    /** The block he stands on with his feet at {@code feet}, as an etherwarp lands on it: the one they are in where that is a landing itself (a carpet, a slab), else the one below. */
    public static BlockPos standBlock(Vec3 feet) {
        BlockPos in = BlockPos.containing(feet);
        return etherwarpable(in) ? in : in.below();
    }

    /** Whether feet at {@code feet} are outside the rooms of a dungeon floor: between two of them, or on a roof. */
    public static boolean outside(Vec3 feet) {
        return com.killer560.hub.secrets.DungeonState.isInDungeon() && !com.killer560.hub.dungeon.DungeonModel.isInBoss()
                && !underCover(standBlock(feet));
    }

    /** The tile is 31 blocks across; 14 keeps a search inside its walls. */
    private static final int TILE_HALF = 14;

    /**
     * An etherwarp-able block inside ONE map tile, nearest to {@code from}: anywhere in the clicked room, whatever is
     * fastest. Unlike {@link #nearestEtherwarpable} (a 25-block sphere around the tile center, which can leave the tile
     * or land on a wall), this stays inside the tile's footprint at its floor height and picks the candidate closest to him.
     *
     * @param tileCentre {@code DungeonLayout.cellCenter} of the clicked tile - its y is one ABOVE the floor
     * @param from where the player is now, so "fastest" means something
     */
    public static BlockPos etherwarpableInTile(BlockPos tileCentre, Vec3 from) {
        // Two passes: the floor course first, then a wider band for a room whose clicked quadrant is a pit or a raised
        // platform. A landing nothing warps back out of is passed over for the next nearest (hasWayOut).
        Set<BlockPos> sealed = new java.util.HashSet<>();
        for (int band : new int[]{2, 8}) {
            for (int tries = 0; tries < 4; tries++) {
                BlockPos best = null;
                double bestDistSq = Double.MAX_VALUE;
                BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
                for (int dy = band; dy >= -band; dy--) {
                    for (int dx = -TILE_HALF; dx <= TILE_HALF; dx++) {
                        for (int dz = -TILE_HALF; dz <= TILE_HALF; dz++) {
                            mut.set(tileCentre.getX() + dx, tileCentre.getY() + dy, tileCentre.getZ() + dz);
                            if (!landable(mut) || sealed.contains(mut)) {
                                continue;
                            }
                            double d = from.distanceToSqr(mut.getX() + 0.5, mut.getY() + 1.0, mut.getZ() + 0.5);
                            if (d < bestDistSq) {
                                bestDistSq = d;
                                best = mut.immutable();
                            }
                        }
                    }
                }
                if (best == null || hasWayOut(best)) {
                    if (best != null) {
                        return best;
                    }
                    break;
                }
                sealed.add(best);
            }
        }
        return null;
    }

    /** Yaw every 10 degrees at these pitches first (flat and downward: most landings see floor near them at once). */
    private static final int[] WAY_OUT_PITCHES = {20, 40, 5, 60, -10, 80, -35, -60};

    /**
     * Whether an etherwarp from {@code land} can land anywhere but on {@code land} itself (a block inside a cage is a
     * pocket nothing warps out of). The voxel walk from the sneaking eye over the block, out to the hop range; a coarse
     * fan first, then one every 3 degrees before saying no.
     */
    public static boolean hasWayOut(BlockPos land) {
        Level level = level();
        if (level == null) {
            return true;
        }
        // Chunks around it not loaded yet: unloaded reads as air, so no ray lands - not a pocket.
        if (!com.killer560.hub.util.ClientChunks.allLoaded(level, land.getX() - 16, land.getZ() - 16, land.getX() + 16, land.getZ() + 16)) {
            return true;
        }
        double range = hopRange();
        double x = land.getX() + 0.5;
        double y = standYOn(level, land) + sneakEye();
        double z = land.getZ() + 0.5;
        for (int pitch : WAY_OUT_PITCHES) {
            for (int yaw = -180; yaw < 180; yaw += 10) {
                if (leavesTo(level, land, x, y, z, yaw, pitch, range)) {
                    return true;
                }
            }
        }
        for (float pitch = -88.5f; pitch <= 88.5f; pitch += 3f) {
            for (float yaw = -180f; yaw < 180f; yaw += 3f) {
                if (leavesTo(level, land, x, y, z, yaw, pitch, range)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, Boolean> WAY_OUT =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong WAY_OUT_CHANGES = new java.util.concurrent.atomic.AtomicLong();
    private static volatile long wayOutEpoch = -1;
    private static volatile Level wayOutLevel = null;

    /** LevelEtherGrid saw etherwarp flags change: every remembered {@link #hasWayOutCached} answer goes. */
    static void wayOutsChanged() {
        WAY_OUT_CHANGES.incrementAndGet();
    }

    /** {@link #hasWayOut}, remembered per block until a block change ({@link #wayOutsChanged}); any thread. */
    public static boolean hasWayOutCached(BlockPos land) {
        Level level = level();
        long ep = WAY_OUT_CHANGES.get();
        if (ep != wayOutEpoch || level != wayOutLevel || WAY_OUT.size() > 8192) {
            WAY_OUT.clear();
            wayOutEpoch = ep;
            wayOutLevel = level;
        }
        Boolean known = WAY_OUT.get(land.asLong());
        if (known != null) {
            return known;
        }
        boolean out = hasWayOut(land);
        if (level != null && WAY_OUT_CHANGES.get() == ep && com.killer560.hub.util.ClientChunks.allLoaded(level,
                land.getX() - 16, land.getZ() - 16, land.getX() + 16, land.getZ() + 16)) {
            WAY_OUT.put(land.asLong(), out);
        }
        return out;
    }

    /** The etherwarp view of {@code level}, for one caller's burst of {@link #landingWithout}. */
    public static EtherSearch.Grid grid(Level level) {
        return new LevelEtherGrid(level);
    }

    /** The block an etherwarp from {@code eye} along {@code look} lands on with {@code gone} broken, or null. */
    public static BlockPos landingWithout(EtherSearch.Grid grid, java.util.List<BlockPos> gone, Vec3 eye, Vec3 look,
                                          double range) {
        java.util.Set<Long> air = new java.util.HashSet<>();
        gone.forEach(b -> air.add(EtherSearch.pack(b.getX(), b.getY(), b.getZ())));
        EtherSearch search = new EtherSearch(AirOverride.wrap(grid, air));
        return search.cast(eye.x, eye.y, eye.z, eye.x + look.x * range, eye.y + look.y * range, eye.z + look.z * range)
                == EtherSearch.LANDS ? new BlockPos(search.hitX, search.hitY, search.hitZ) : null;
    }

    private static boolean leavesTo(Level level, BlockPos land, double x, double y, double z, float yaw, float pitch,
                                    double range) {
        Vec3 l = getLook(yaw, pitch);
        RaycastResult r = traverseVoxels(level, x, y, z, x + l.x * range, y + l.y * range, z + l.z * range, true);
        return r.succeeded() && r.pos() != null && !land.equals(r.pos());
    }

    private static long[] buildSphere() {
        int r = SPHERE_RADIUS;
        java.util.List<long[]> list = new java.util.ArrayList<>();
        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    int d = x * x + y * y + z * z;
                    if (d <= r * r) {
                        list.add(new long[]{d, BlockPos.asLong(x, y, z)});
                    }
                }
            }
        }
        list.sort(java.util.Comparator.comparingLong(a -> a[0]));
        long[] out = new long[list.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = list.get(i)[1];
        }
        return out;
    }

    /** Stay this far inside the pickup range: the landing is a block, the range a measurement of feet. */
    public static final double STAND_MARGIN = 0.75;

    /**
     * The landing block (etherwarpable, inside the dungeon) whose feet position is within {@code reach} of the key and
     * nearest to {@code from} - the shortest warp that still puts the key in range. Null when none is. Client thread.
     */
    public static net.minecraft.core.BlockPos standWithin(net.minecraft.world.phys.Vec3 key, double reach,
                                                          net.minecraft.world.phys.Vec3 from) {
        return standWithin(key, reach, from, java.util.Set.of());
    }

    /** {@link #standWithin}, never one of {@code exclude} (stands a trip could not reach). */
    public static net.minecraft.core.BlockPos standWithin(net.minecraft.world.phys.Vec3 key, double reach,
                                                          net.minecraft.world.phys.Vec3 from,
                                                          java.util.Set<net.minecraft.core.BlockPos> exclude) {
        int r = (int) Math.ceil(reach);
        net.minecraft.core.BlockPos centre = net.minecraft.core.BlockPos.containing(key);
        net.minecraft.core.BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -4; dy <= 3; dy++) {
                    net.minecraft.core.BlockPos p = centre.offset(dx, dy, dz);
                    net.minecraft.world.phys.Vec3 feet = new net.minecraft.world.phys.Vec3(p.getX() + 0.5, p.getY() + 1.0,
                            p.getZ() + 0.5);
                    if (feet.distanceTo(key) > reach) {
                        continue;
                    }
                    double toHim = feet.distanceToSqr(from);
                    if (toHim >= bestD || exclude.contains(p) || !standable(p)) {
                        continue;
                    }
                    bestD = toHim;
                    best = p.immutable();
                }
            }
        }
        return best;
    }

    /** Past his ping: a key in range is taken within this many ticks, or it does not come from there. */
    private static final int KEY_SOON_TICKS = 4;

    /** Whether a dungeon key at {@code key} touches the body of one standing at {@code feet}: with no free slot Hypixel can leave it there. */
    private static boolean keyTouches(net.minecraft.world.phys.Vec3 feet, net.minecraft.world.phys.Vec3 key) {
        return Math.abs(feet.x - key.x) < 1.6 && Math.abs(feet.z - key.z) < 1.6 && key.y - feet.y > -1.0 && key.y - feet.y < 2.6;
    }

    /** {@link #standWithin} for a dungeon key: with no free slot a stand that does not touch the key goes first. */
    public static net.minecraft.core.BlockPos standForKey(net.minecraft.world.entity.player.Player him,
                                                          net.minecraft.world.phys.Vec3 key, double reach,
                                                          java.util.Set<net.minecraft.core.BlockPos> exclude) {
        if (com.killer560.hub.util.PickupRoom.free(him) <= 0) {
            java.util.Set<net.minecraft.core.BlockPos> touching = new java.util.HashSet<>(exclude);
            net.minecraft.core.BlockPos at = net.minecraft.core.BlockPos.containing(key);
            for (net.minecraft.core.BlockPos p : net.minecraft.core.BlockPos.betweenClosed(at.offset(-2, -4, -2), at.offset(2, 1, 2))) {
                if (keyTouches(net.minecraft.world.phys.Vec3.atBottomCenterOf(p).add(0, 1, 0), key)) {
                    touching.add(p.immutable());
                }
            }
            net.minecraft.core.BlockPos clear = standWithin(key, reach, him.position(), touching);
            if (clear != null) {
                return clear;
            }
        }
        return standWithin(key, reach, him.position(), exclude);
    }

    /**
     * Where to step to from a key that touches him and was not taken for {@code waited} ticks with no free slot: still in its
     * pickup range, where every such key was taken. Null when that is not so, or there is no such stand.
     */
    public static net.minecraft.core.BlockPos stepOffKey(net.minecraft.world.entity.player.Player him,
                                                         net.minecraft.world.phys.Vec3 key, double reach, int waited,
                                                         java.util.Set<net.minecraft.core.BlockPos> exclude) {
        if (waited <= KEY_SOON_TICKS + com.killer560.hub.util.PingTracker.automationMs() / 50
                || !keyTouches(him.position(), key)
                || com.killer560.hub.util.PickupRoom.free(him) > 0) {
            return null;
        }
        net.minecraft.core.BlockPos to = standForKey(him, key, reach, exclude);
        return to == null || keyTouches(net.minecraft.world.phys.Vec3.atBottomCenterOf(to).add(0, 1, 0), key) ? null : to;
    }

    /** The planner's hop range: the hotbar etherwarp item's reach ({@link #etherRange}) less one block, at most 60; the sim's server uses the same rule. */
    public static double hopRange() {
        double item = etherRange();
        return item > 0 ? Math.min(60.0, item - 1.0) : 56.0;
    }

    /** Skyblock id of an etherwarp-capable hotbar item, or null. */
    public static String etherItem() {
        net.minecraft.nbt.CompoundTag tag = hotbarTag();
        return tag == null ? null : tag.getStringOr("id", null);
    }

    /** Etherwarp range of the hotbar item (57 + tuned transmission), or 0 when there is none. */
    public static double etherRange() {
        net.minecraft.nbt.CompoundTag tag = hotbarTag();
        return tag == null ? 0 : 57.0 + tag.getIntOr("tuned_transmission", 0);
    }

    /** The custom data of the first etherwarp-capable hotbar item, or null. */
    private static net.minecraft.nbt.CompoundTag hotbarTag() {
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return null;
        for (int slot = 0; slot <= 8; slot++) {
            net.minecraft.nbt.CompoundTag tag = tag(player.getInventory().getItem(slot));
            if (tag != null && (tag.getIntOr("ethermerge", 0) == 1
                    || "ETHERWARP_CONDUIT".equals(tag.getStringOr("id", null)))) {
                return tag;
            }
        }
        return null;
    }

    private static net.minecraft.nbt.CompoundTag tag(net.minecraft.world.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        // Read-only view: all nine hotbar slots are read every tick.
        return com.killer560.hub.util.ItemNbt.view(stack);
    }

    /** Where the feet end up when standing on {@code target} - the top of its real collision box. */
    public static double standYOn(Level level, BlockPos target) {
        var shape = level.getBlockState(target).getCollisionShape(level, target);
        double top = shape.isEmpty() ? 1.0 : shape.max(Direction.Axis.Y);
        return target.getY() + Math.max(1.0, Math.ceil(top));
    }
}
