package com.killer560.hub.pathfinding;

import com.killer560.hub.ap3.Ap3RouteCollide;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The next ticks of a run, tried before he takes them: the walk's own keys through the game's travel, jump and collision, so a step is
 * jumped at the right tick and a key that ends in lava is not pressed.
 */
public final class RunAhead {

    /** How far it looks: a jump up a block lands in tick 9. */
    private static final int TICKS = 14;
    /** Something in the way further off than this many ticks can wait. */
    private static final int SOON = 8;
    /** How much further a jump is followed: a short one walks into the step only after it has landed. */
    private static final int LANDED = 6;
    /** What a way that ends in lava, or down in a hole beside the route, scores in ticks. */
    static final double LAVA = 1000;
    private static final double STEP = 0.6;
    /** Up a step he has not made by the end of the look: one more jump. */
    private static final double MISSED = 9;

    private final Level level;
    private final LocalPlayer player;
    private final Vec3 to;
    private final double after;
    /** A landing lower than this is beside the route. */
    private final double low;
    private final boolean sprintOk;
    private final float look;
    private final Ap3RouteCollide.Shapes blocks;

    private WalkPhysics.Model m;
    private double x, y, z;
    private boolean lava;
    /** The first tick of the last try in which something stopped him sideways (-1: none), and how far the point was at the try's end. */
    private int hitAt;
    private double left;
    /** On foot he would be stopped before the point soon ({@link #atSpeed}). */
    boolean blocked;

    /** To the point {@code to} with {@code after} more blocks behind it, nowhere lower than {@code low}; {@code look}: the yaw his body keeps,
     *  NaN when it turns to the way. */
    RunAhead(Level level, LocalPlayer player, Vec3 to, double after, double low, boolean sprintOk, float look) {
        this.level = level;
        this.player = player;
        this.to = to;
        this.after = after;
        this.low = low - STEP;
        this.sprintOk = sprintOk;
        this.look = look;
        blocks = blocks(level);
    }

    /** The world's collision boxes, read as they are asked for. */
    public static Ap3RouteCollide.Shapes blocks(Level level) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        return (x0, y0, z0, x1, y1, z1, out) -> {
            for (int bx = (int) Math.floor(x0); bx <= (int) Math.floor(x1); bx++) {
                for (int bz = (int) Math.floor(z0); bz <= (int) Math.floor(z1); bz++) {
                    for (int by = (int) Math.floor(y0) - 1; by <= (int) Math.floor(y1); by++) { // a fence reaches up out of the block below
                        for (AABB b : level.getBlockState(at.set(bx, by, bz)).getCollisionShape(level, at).toAabbs()) {
                            out.add(new Ap3RouteCollide.Box(bx + b.minX, by + b.minY, bz + b.minZ, bx + b.maxX, by + b.maxY, bz + b.maxZ));
                        }
                    }
                }
            }
        };
    }

    private void reset() {
        m = WalkPhysics.read(player);
        x = player.getX();
        y = player.getY();
        z = player.getZ();
        lava = false;
        hitAt = -1;
    }

    enum Go { ON, JUMP, NOT_THIS_WAY }

    /** At speed: on, or the jump that takes him over what is in the way without touching it, a tick before the last chance. */
    Go atSpeed() {
        if (ticks(-1) < LAVA && (hitAt < 0 || hitAt > SOON || !player.onGround())) {
            return Go.ON;
        }
        blocked = player.onGround();
        double stopped = left;
        boolean now = clean(0, stopped);
        boolean later = clean(1, stopped) && clean(2, stopped);
        if (now && !later) {
            return Go.JUMP;
        }
        for (int k = 1; k <= SOON && !later; k++) {
            later = clean(k, stopped);
        }
        return later ? Go.ON : Go.NOT_THIS_WAY;
    }

    /** Whether he runs all the way to the point on foot and touches nothing. */
    boolean free() { return ticks(-1) < TICKS && hitAt < 0; }

    /** From near by: whatever gets him there soonest, even if he brushes the step on his way up. */
    Go carefully() {
        double best = ticks(-1);
        if (best < LAVA && (hitAt < 0 || hitAt > SOON || !player.onGround())) {
            return Go.ON;
        }
        int at = -1;
        for (int k = 0; k <= SOON; k++) {
            double t = ticks(k);
            if (t < best - (at < 0 ? 0.5 : 0)) {
                best = t;
                at = k;
            }
        }
        return at == 0 ? Go.JUMP : best < LAVA ? Go.ON : Go.NOT_THIS_WAY;
    }

    /** That jump touches nothing and takes him past where he would be stopped, {@code stopped} blocks from the point. */
    private boolean clean(int jumpAt, double stopped) {
        return player.onGround() && ticks(jumpAt, jumpAt + TICKS + LANDED) < LAVA && hitAt < 0 && left < stopped - 0.5;
    }

    /** Where he comes to rest without a key from now on. */
    Vec3 rest() {
        reset();
        for (int t = 0; t < 40 && (!m.onGround || m.speed() > 0.01); t++) {
            tick(0, 0, false, t);
        }
        return new Vec3(x, y, z);
    }

    /** Ticks to the point, jumping {@code jumpAt} ticks from now (-1: not at all); {@link #LAVA} when he could not stop there clear of it. */
    private double ticks(int jumpAt) {
        return ticks(jumpAt, TICKS);
    }

    private double ticks(int jumpAt, int length) {
        reset();
        int there = -1;
        for (int t = 0; t < (there < 0 ? length : 2 * TICKS); t++) {
            double dx = to.x - x;
            double dz = to.z - z;
            double far = Math.hypot(dx, dz);
            left = hitAt < 0 ? far : left;
            if (there < 0 && far < 0.6 && y > to.y - STEP) {
                there = t;
            }
            if (there >= 0 && m.onGround && m.speed() < 0.1) {
                break;
            }
            float yaw = Float.isNaN(look) ? (float) -Math.toDegrees(Math.atan2(dx, dz)) : look;
            double go = (WalkPhysics.speedToStopWithin(far + (there < 0 ? after : 0), m.friction) + 0.04) / Math.max(1.0e-6, far);
            tick(yaw, WalkPhysics.chooseCombo(m, yaw, dx * go, dz * go, sprintOk, 0), t == jumpAt, t);
            if (lava) {
                return LAVA;
            }
            if (hitAt == t && after > 0 && (there >= 0 || Math.hypot(to.x - x, to.z - z) < 0.6 && y > to.y - STEP)) {
                hitAt = -1; // he does not stop at this point: what he would touch at its far side is for the points to come
                there = there < 0 ? t : there;
            }
        }
        return there >= 0 ? y < low ? LAVA : there : TICKS + Math.hypot(to.x - x, to.z - z) / ShortWalk.topSpeed(player) + (y > to.y - STEP ? 0 : MISSED);
    }

    /** One tick of vanilla travel with these keys ({@link WalkPhysics#chooseCombo}'s number). */
    private void tick(float yaw, int combo, boolean jump, int t) {
        int[] key = WalkPhysics.KEYS[combo >> 1];
        m.sprinting = key[0] > 0 && (m.sprinting || (combo & 1) != 0);
        double[] dir = WalkPhysics.keyDirection(key[0], key[1], yaw);
        double push = m.push(m.sprinting);
        double drag = (m.onGround ? m.friction : 1) * WalkPhysics.FRICTION_SCALE;
        if (jump && m.onGround) {
            m.vy = m.jumpVelocity;
            if (m.sprinting) {
                m.vx -= Math.sin(Math.toRadians(yaw)) * 0.2;
                m.vz += Math.cos(Math.toRadians(yaw)) * 0.2;
            }
        }
        m.vx += dir[0] * push;
        m.vz += dir[1] * push;
        Ap3RouteCollide.Result r = Ap3RouteCollide.collide(x, y, z, player.getBbHeight(), m.vx, m.vy, m.vz, m.onGround,
                Ap3RouteCollide.stepOf(player.maxUpStep()), blocks, Ap3RouteCollide.scratch());
        x += r.dx;
        y += r.dy;
        z += r.dz;
        boolean hitX = Math.abs(r.dx - m.vx) > 1.0e-5;
        boolean hitZ = Math.abs(r.dz - m.vz) > 1.0e-5;
        if (hitX || hitZ) {
            m.sprinting = false;
            if (hitAt < 0) {
                hitAt = t;
            }
        }
        m.vx = hitX ? 0 : m.vx * drag;
        m.vz = hitZ ? 0 : m.vz * drag;
        m.vy = ((r.hitY ? 0 : m.vy) - WalkPhysics.GRAVITY) * WalkPhysics.DRAG_Y;
        m.onGround = r.onGround;
        for (int c = 0; c < 4; c++) {
            lava |= LocalPlanner.lava(level, BlockPos.containing(x + (c % 2 - 0.5) * 0.59, y, z + (c / 2 - 0.5) * 0.59));
        }
    }

    /** The move nearest to the point after which he can still stop, or land, without touching lava; null when none can. */
    double[] safeMove(float yaw) {
        double[] best = null;
        double least = Double.MAX_VALUE;
        for (int combo = 0; combo < 2 * WalkPhysics.KEYS.length; combo++) {
            int[] key = WalkPhysics.KEYS[combo >> 1];
            if ((combo & 1) != 0 && (!sprintOk || key[0] <= 0)) {
                continue;
            }
            reset();
            double[] dir = WalkPhysics.keyDirection(key[0], key[1], yaw);
            double push = m.push((combo & 1) != 0);
            double[] move = {m.vx + dir[0] * push, m.vz + dir[1] * push};
            tick(yaw, combo, false, 0);
            for (int t = 1; t < TICKS && !lava && (!m.onGround || m.speed() > 0.05); t++) {
                tick(yaw, m.onGround ? WalkPhysics.chooseCombo(m, yaw, 0, 0, false, 0) : combo, false, t);
            }
            double far = lava ? Double.MAX_VALUE : Math.hypot(to.x - x, to.z - z);
            if (far < least) {
                least = far;
                best = move;
            }
        }
        return best;
    }
}
