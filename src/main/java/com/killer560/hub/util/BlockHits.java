package com.killer560.hub.util;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Builds the {@link BlockHitResult} an automated click should send: a point on the block's real SURFACE, with the face
 * that point lies on. A block-center point with a hardcoded face (what the auras once sent) cannot come from a real
 * raycast and drew a {@code PositionPlace} flag even inside the 4.5 limit.
 *
 * <p>The clip is generous at the far end ({@code + 1.5}) so a shape behind a partial outline (a wall lever, a skull,
 * a chest lid) is still struck.
 */
public final class BlockHits {

    private BlockHits() {
    }

    /**
     * A surface hit on {@code pos} as seen from {@code eye}.
     *
     * @return the clipped hit, or null when the block has no outline to strike: callers do not click it
     */
    public static BlockHitResult surface(BlockGetter level, BlockPos pos, Vec3 eye) {
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) return null;
        Vec3 centre = shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ());
        Vec3 dir = centre.subtract(eye);
        if (dir.lengthSqr() < 1.0E-9) {
            return null; // standing inside it; there is no direction to come from
        }
        Vec3 end = eye.add(dir.normalize().scale(eye.distanceTo(centre) + 1.5));
        return shape.clip(eye, end, pos);
    }

    /**
     * The real outline hit whose ray enters the block's FULL cube soonest from {@code eye}, the nearer hit breaking a tie;
     * null when the block has no outline. GrimAC's RotationPlace judges a click by the look meeting the whole cube within
     * 4.5 (docs/AP3.md, "Lever reach"), not by the shape hit, so a floor lever is clickable from about 0.17 further than
     * an aim at its middle. Searched over a grid on the eye-facing outline faces, then refined twice around the best
     * (about 450 clips; callers ask only while a click is due).
     */
    public static BlockHitResult best(BlockGetter level, BlockPos pos, Vec3 eye) {
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) return null;
        AABB o = shape.bounds().move(pos);
        if (o.contains(eye)) return surface(level, pos, eye);
        AABB cube = new AABB(pos);
        Pick pick = new Pick();
        for (Direction d : Direction.values()) {
            double plane = face(o, d);
            double eyeAxis = d.getAxis().choose(eye.x, eye.y, eye.z);
            if (d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? eyeAxis <= plane : eyeAxis >= plane) continue;
            double step = 1.0 / 12;
            for (int i = 0; i <= 12; i++) {
                for (int j = 0; j <= 12; j++) {
                    pick.consider(shape, pos, cube, eye, onFace(o, d, i * step, j * step), d);
                }
            }
        }
        for (double step = 1.0 / 48; step > 1.0 / 2000 && pick.hit != null; step /= 6) {
            Direction d = pick.face;
            double u0 = pick.u, v0 = pick.v;
            for (int i = -4; i <= 4; i++) {
                for (int j = -4; j <= 4; j++) {
                    pick.consider(shape, pos, cube, eye, onFace(o, d, u0 + i * step, v0 + j * step), d);
                }
            }
        }
        return pick.hit;
    }

    /** Distance from {@code eye} to where the ray {@code dir} (unit) enters {@code box}: 0 inside, +inf when it misses. */
    public static double entry(AABB box, Vec3 eye, Vec3 dir) {
        if (box.contains(eye)) return 0.0;
        return box.clip(eye, eye.add(dir.scale(64.0))).map(eye::distanceTo).orElse(Double.POSITIVE_INFINITY);
    }

    /** Distance from {@code eye} to where the look at {@code hit} enters {@code pos}'s full cube (what RotationPlace judges). */
    public static double entry(BlockPos pos, Vec3 eye, BlockHitResult hit) {
        return entry(new AABB(pos), eye, hit.getLocation().subtract(eye).normalize());
    }

    private static double face(AABB o, Direction d) {
        return switch (d) {
            case UP -> o.maxY; case DOWN -> o.minY; case EAST -> o.maxX;
            case WEST -> o.minX; case SOUTH -> o.maxZ; case NORTH -> o.minZ;
        };
    }

    /** The point at fractions (u, v) of face {@code d} of {@code o}, kept 0.01 of the face inside its edges. */
    private static Vec3 onFace(AABB o, Direction d, double u, double v) {
        u = Math.max(0.0, Math.min(1.0, u));
        v = Math.max(0.0, Math.min(1.0, v));
        double f = face(o, d);
        return switch (d.getAxis()) {
            case X -> new Vec3(f, lerpIn(o.minY, o.maxY, u), lerpIn(o.minZ, o.maxZ, v));
            case Y -> new Vec3(lerpIn(o.minX, o.maxX, u), f, lerpIn(o.minZ, o.maxZ, v));
            case Z -> new Vec3(lerpIn(o.minX, o.maxX, u), lerpIn(o.minY, o.maxY, v), f);
        };
    }

    private static double lerpIn(double lo, double hi, double t) {
        double in = Math.min(0.01, (hi - lo) / 4);
        return lo + in + (hi - lo - 2 * in) * t;
    }

    /** The best ray so far for {@link #best}. */
    private static final class Pick {
        BlockHitResult hit;
        Direction face;
        double u, v, entry = Double.POSITIVE_INFINITY, dist = Double.POSITIVE_INFINITY;

        void consider(VoxelShape shape, BlockPos pos, AABB cube, Vec3 eye, Vec3 at, Direction d) {
            Vec3 dir = at.subtract(eye);
            double len = dir.length();
            if (len < 1.0E-6) return;
            dir = dir.scale(1.0 / len);
            BlockHitResult h = shape.clip(eye, eye.add(dir.scale(len + 0.05)), pos);
            if (h == null) return;
            double e = entry(cube, eye, dir);
            double hd = h.getLocation().distanceTo(eye);
            if (e < entry - 1.0E-6 || (e < entry + 1.0E-6 && hd < dist)) {
                hit = h;
                entry = e;
                dist = hd;
                face = d;
                AABB o = shape.bounds().move(pos);
                u = frac(d.getAxis() == Direction.Axis.X ? at.y : at.x, d.getAxis() == Direction.Axis.X ? o.minY : o.minX,
                        d.getAxis() == Direction.Axis.X ? o.maxY : o.maxX);
                v = frac(d.getAxis() == Direction.Axis.Z ? at.y : at.z, d.getAxis() == Direction.Axis.Z ? o.minY : o.minZ,
                        d.getAxis() == Direction.Axis.Z ? o.maxY : o.maxZ);
            }
        }

        private static double frac(double x, double lo, double hi) {
            double in = Math.min(0.01, (hi - lo) / 4);
            return hi - lo - 2 * in <= 0 ? 0.5 : (x - lo - in) / (hi - lo - 2 * in);
        }
    }

    /**
     * A surface hit on a face of the block that is EXPOSED - its neighbor on that side is air - and faces the eye, or
     * null when there is none (Redstone Key placement needs a side hitting air). The eye-to-center ray's own face first
     * (what {@link #surface} returns); if that face is against another block, the nearest other exposed face the eye is
     * in front of. A face against a block is never returned.
     */
    public static BlockHitResult exposedSurface(BlockGetter level, BlockPos pos, Vec3 eye) {
        BlockHitResult first = surface(level, pos, eye);
        if (first != null && level.getBlockState(pos.relative(first.getDirection())).isAir()) return first;
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) return null;
        net.minecraft.world.phys.AABB box = shape.bounds().move(pos);
        BlockHitResult best = null;
        double bestSq = Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            if (!level.getBlockState(pos.relative(d)).isAir()) continue;
            // The eye must be in front of that face's plane, or no ray from it can strike the face.
            double plane = switch (d) {
                case UP -> box.maxY; case DOWN -> box.minY; case EAST -> box.maxX;
                case WEST -> box.minX; case SOUTH -> box.maxZ; case NORTH -> box.minZ;
            };
            double eyeAxis = d.getAxis().choose(eye.x, eye.y, eye.z);
            if (d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? eyeAxis <= plane : eyeAxis >= plane) continue;
            // Aim a little inside the face's center, so the ray enters through that face and no other.
            Vec3 faceCentre = box.getCenter().add(d.getStepX() * (box.getXsize() / 2.0 - 0.01),
                    d.getStepY() * (box.getYsize() / 2.0 - 0.01), d.getStepZ() * (box.getZsize() / 2.0 - 0.01));
            Vec3 dir = faceCentre.subtract(eye);
            Vec3 end = eye.add(dir.normalize().scale(dir.length() + 1.5));
            BlockHitResult hit = shape.clip(eye, end, pos);
            if (hit == null || hit.getDirection() != d) continue;
            double sq = hit.getLocation().distanceToSqr(eye);
            if (sq < bestSq) {
                bestSq = sq;
                best = hit;
            }
        }
        return best;
    }

    /**
     * Squared distance from {@code eye} to the NEAREST POINT of a block's cell, the measure a server uses for interaction
     * range. Not the center (up to 0.87 further at a corner), which put the effective reach near 4.0 at a 4.5 cap and
     * dropped clicks the server accepts. The cell rather than the collision shape: a lever's shape is a few pixels, and
     * the server does not decide by it either.
     */
    public static double boxDistanceSq(Vec3 eye, BlockPos pos) {
        double dx = Math.max(0, Math.max(pos.getX() - eye.x, eye.x - (pos.getX() + 1)));
        double dy = Math.max(0, Math.max(pos.getY() - eye.y, eye.y - (pos.getY() + 1)));
        double dz = Math.max(0, Math.max(pos.getZ() - eye.z, eye.z - (pos.getZ() + 1)));
        return dx * dx + dy * dy + dz * dz;
    }

    /** Squared distance from {@code eye} to the nearest point of an arbitrary box - the entity equivalent of
     *  {@link #boxDistanceSq(Vec3, BlockPos)}, and the measure a server applies to an entity interaction. */
    public static double boxDistanceSq(Vec3 eye, net.minecraft.world.phys.AABB box) {
        double dx = Math.max(0, Math.max(box.minX - eye.x, eye.x - box.maxX));
        double dy = Math.max(0, Math.max(box.minY - eye.y, eye.y - box.maxY));
        double dz = Math.max(0, Math.max(box.minZ - eye.z, eye.z - box.maxZ));
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * Same, but falling back to the center with the nearest-facing side when the ray misses the outline. The weaker
     * option (the fallback shape is the one that got flagged): prefer {@link #surface} and skip the tick on null.
     */
    public static BlockHitResult surfaceOrCentre(BlockGetter level, BlockPos pos, Vec3 eye) {
        BlockHitResult hit = surface(level, pos, eye);
        if (hit != null) return hit;
        Vec3 centre = Vec3.atCenterOf(pos);
        return new BlockHitResult(centre, Direction.getApproximateNearest(eye.subtract(centre)), pos, false);
    }

    /** Blocks of {@code before} whose state changed (a boom's snapshot): stops at the first unless {@code all}. */
    public static int changed(BlockGetter level, java.util.Map<BlockPos, net.minecraft.world.level.block.state.BlockState> before,
                              boolean all) {
        int n = 0;
        for (java.util.Map.Entry<BlockPos, net.minecraft.world.level.block.state.BlockState> e : before.entrySet()) {
            if (level.getBlockState(e.getKey()) != e.getValue()) {
                if (!all) return 1;
                n++;
            }
        }
        return n;
    }
}
