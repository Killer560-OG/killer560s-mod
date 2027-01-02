package com.killer560.hub.pathfinding;

import com.killer560.hub.crushers.CrusherField;
import com.killer560.hub.util.ServerLag;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * A short walk over loaded blocks for an automation that otherwise etherwarps. CHEAT BUILD ONLY. Reuses LocalPlanner,
 * WalkTerrain, WalkPhysics and AutoWalker's jump rule; keys go through PathWalkInputMixin, never a position write.
 * One walk at a time; a walk with no progress for {@link #STUCK_TICKS} ends STUCK so the caller can etherwarp.
 */
public final class ShortWalk {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-pathfinding");

    /** Ticks with no progress of {@link #PROGRESS} blocks before the walk is called stuck. A failsafe, not a wait. */
    static final int STUCK_TICKS = 16;
    /** A run without progress for this many ticks is caught on something. */
    static final int CAUGHT = 4;
    static final double PROGRESS = 0.25;
    /** A route point counts as passed within this, horizontally. */
    static final double PASSED = 0.55;
    /** Arrived: this close to the last point horizontally, within a block and a half of its height. */
    static final double ARRIVED = 0.45;
    /** A run that passes the last point stays where it stops this near to it, rather than turn round. */
    static final double NEAR_END = 1.0;
    /** Further than this off the planned line (horizontally) and the walk is off its route. */
    static final double OFF_ROUTE = 2.5;
    /** How far beside its point a run may aim to pass something without a jump. */
    private static final double[] ASIDE = {0.5, -0.5, 1, -1, 2, -2};
    /** Points ahead looked at for the farthest straight-line carrot. */
    static final int CARROT_LOOKAHEAD = 6;
    /** Ticks the ground push takes to reach most of its top speed from a standstill (estimate only). */
    static final int START_TICKS = 2;
    /** Extra ticks a jump up a step, or a drop of more than a step, costs over flat ground (estimate only). */
    static final int JUMP_TICKS = 3;
    static final int DROP_TICKS = 3;

    /** A planned walk. {@code doneAt} is the caller's "far enough" test (null: the whole way); {@code doneAtEnd}: the last point passes it, so ARRIVED waits for his feet to pass it too. */
    public record Plan(List<Vec3> points, BlockPos goal, double length, double lengthToDone, int jumps,
                       double topSpeed, int ticks, Predicate<Vec3> doneAt, boolean doneAtEnd) {
        public String describe() {
            return String.format(Locale.US, "%.1f blocks on foot (%.1f until in reach), %d jump(s), top %.2f b/t",
                    length, lengthToDone, jumps, topSpeed);
        }
    }

    public enum Status { WALKING, ARRIVED, STUCK, OFF_ROUTE }

    private static Plan active;
    private static String owner = "";
    private static int next;
    /** The point last tick's keys went for. */
    private static int carrotAt;
    private static boolean flat;
    private static int lastCombo;
    /** Whether this walk may strafe ({@link #keepStraight}). */
    private static boolean strafes;
    /** The way's own yaw while the body strafes off it; NaN when it does not. */
    private static float strafedWay = Float.NaN;
    private static double best;
    private static int sinceProgress;
    private static double climbY;
    /** The lowest a ladder or vine has let him down on this walk. */
    private static double sunkY;
    private static long lagMark;
    private static boolean mixinApplied;

    private static boolean wantForward;
    private static boolean wantBack;
    private static boolean wantLeft;
    private static boolean wantRight;
    private static boolean wantJump;
    private static boolean wantSprint;
    private static boolean wantSneak;
    private static boolean sprintAllowed = true;
    /** This walk's ticks with keys pressed, and of those the ticks he was sprinting. */
    private static int walkedTicks;
    private static int sprintTicks;
    /** For the testkit: the same over every walk, ever (only go up). */
    private static long walkedTotal;
    private static long sprintTotal;
    /** What the next input tick presses instead of the walk's keys: {@link #YIELD_NONE}, KEYLESS or REPEAT. */
    private static int yieldOnce;
    public static final int YIELD_NONE = 0;
    public static final int YIELD_KEYLESS = 1;
    public static final int YIELD_REPEAT = 2;

    /** His tick count when the client last answered a server teleport, and whether this walk has pressed a key yet. */
    private static int teleportTick = Integer.MIN_VALUE;
    private static boolean pressed;
    private static boolean reminderWait;
    private static boolean runs;
    /** Whether his body took the way's yaw on the run's last tick (it keeps its own while he aims). */
    private static boolean turned;
    /** The caller presses the want-keys and turns to {@link #wantYaw} itself ({@link TrapWalk#beginClimb}), the input mixin does not. */
    private static boolean callerKeys;
    private static float wantYaw;
    /** Testkit counters. */
    private static int walksStarted;
    private static int teleportHolds;
    private static int jumpsPressed;

    private ShortWalk() {
    }


    /** Whether a way on foot leads from the feet block {@code fromFeet} to {@code goalFeet}. */
    public static boolean walkExists(Level level, LocalPlayer player, BlockPos fromFeet, BlockPos goalFeet) {
        return !LocalPlanner.plan(level, fromFeet, List.of(goalFeet), WalkTerrain.jumpHeight(player)).isEmpty();
    }

    public static Plan plan(Level level, LocalPlayer player, BlockPos goalFeet, Predicate<Vec3> doneAt) {
        return plan(level, player, goalFeet, doneAt, false);
    }

    /** {@code far}: a wider search box (64 blocks, 32 up or down) for one long walk, tried only after the normal one found none. */
    public static Plan plan(Level level, LocalPlayer player, BlockPos goalFeet, Predicate<Vec3> doneAt, boolean far) {
        double jumpH = WalkTerrain.jumpHeight(player);
        BlockPos start = BlockPos.containing(player.getX(), player.getY() + 0.01, player.getZ());
        List<BlockPos> cells = far
                ? LocalPlanner.plan(level, start, List.of(goalFeet), jumpH, false, 64, 32, 40_000)
                : LocalPlanner.plan(level, start, List.of(goalFeet), jumpH);
        if (cells.isEmpty()) return null;
        List<BlockPos> withGoal = new ArrayList<>(cells);
        if (!withGoal.get(withGoal.size() - 1).equals(goalFeet) && LocalPlanner.cell(level, goalFeet)) {
            withGoal.add(goalFeet);   // the goal test takes a neighbor; finish on the block itself
        }
        List<Vec3> points = LocalPlanner.toPoints(withGoal);
        points.remove(0);   // his own block
        return points.isEmpty() ? null : planOf(player, points, goalFeet, doneAt);
    }

    /** One straight run to the ground at {@code (x, z)}, without a search; null when a wall, a deep drop or lava is in its way. */
    public static Plan straight(Level level, LocalPlayer player, double x, double z) {
        List<Vec3> points = new ArrayList<>();
        Vec3 from = player.position();
        boolean free = WalkTerrain.walkable(level, from, new Vec3(x, from.y, z), WalkTerrain.jumpHeight(player), points);
        return !free || points.isEmpty() ? null
                : planOf(player, points, BlockPos.containing(points.get(points.size() - 1).add(0, 0.01, 0)), null);
    }

    /** Blocks a tick he sprints at his Speed on the ground he is on. */
    public static double topSpeed(LocalPlayer player) {
        WalkPhysics.Model model = WalkPhysics.read(player);
        double push = model.walkAttr * WalkPhysics.SPRINT_MULTIPLIER
                * (WalkPhysics.GROUND_CONSTANT / (model.friction * model.friction * model.friction));
        return push / (1.0 - model.friction * WalkPhysics.FRICTION_SCALE);
    }

    /** Whether a way goes into a crusher's sweep from outside one; such a way is no plan. From inside one any way is taken. */
    private static boolean entersSweep(Vec3 from, List<Vec3> points) {
        if (!CrusherField.any() || CrusherField.inSweep(from.x, from.y, from.z)) {
            return false;
        }
        for (Vec3 p : points) {
            Vec3 step = p.subtract(from);
            int samples = (int) Math.ceil(step.horizontalDistance() / 0.5);
            for (int i = 1; i <= samples; i++) {
                Vec3 at = from.add(step.scale((double) i / samples));
                if (CrusherField.inSweep(at.x, at.y, at.z)) {
                    return true;
                }
            }
            from = p;
        }
        return false;
    }

    private static Plan planOf(LocalPlayer player, List<Vec3> points, BlockPos goalFeet, Predicate<Vec3> doneAt) {
        if (entersSweep(player.position(), points)) {
            return null;
        }
        double top = topSpeed(player);
        double length = 0;
        double toDone = -1;
        int jumps = 0;
        int drops = 0;
        double step = player.maxUpStep() + 0.01;
        Vec3 at = player.position();
        if (doneAt != null && doneAt.test(at)) {
            toDone = 0;
        }
        for (Vec3 p : points) {
            length += Math.hypot(p.x - at.x, p.z - at.z);
            if (toDone < 0 && p.y - at.y > step) {
                jumps++;
            } else if (toDone < 0 && at.y - p.y > step) {
                drops++;
            }
            at = p;
            if (toDone < 0 && doneAt != null && doneAt.test(p)) {
                toDone = length;
            }
        }
        if (toDone < 0) {
            toDone = length;
        }
        int ticks = START_TICKS + (int) Math.ceil(toDone / Math.max(0.05, top)) + JUMP_TICKS * jumps + DROP_TICKS * drops;
        boolean doneAtEnd = doneAt != null && doneAt.test(points.get(points.size() - 1));
        return new Plan(List.copyOf(points), goalFeet, length, toDone, jumps, top, ticks, doneAt, doneAtEnd);
    }


    public static void start(Plan plan, String who) {
        start(plan, who, true);
    }

    /** {@code sprint} false: the walk never sprints (a sprint key released in a tick he attacks draws GrimAC Simulation). */
    public static void start(Plan plan, String who, boolean sprint) {
        start(plan, who, sprint, false);
    }

    /** {@code waitReminder}: the first key waits out the tick that resends his standing position (GrimAC Simulation .196 on a sprint step that lands on it, about 1 walk start in 20). */
    public static void start(Plan plan, String who, boolean sprint, boolean waitReminder) {
        callerKeys = false;
        reminderWait = waitReminder;
        runs = false;
        sprintAllowed = sprint;
        active = plan;
        owner = who;
        next = 0;
        carrotAt = 0;
        flat = false;
        lastCombo = 0;
        strafedWay = Float.NaN;
        strafes = true;
        best = Double.MAX_VALUE;
        sinceProgress = 0;
        climbY = Double.NEGATIVE_INFINITY;
        sunkY = Double.POSITIVE_INFINITY;
        lagMark = ServerLag.mark();
        clearKeys();
        pressed = false;
        walksStarted++;
        walkedTicks = 0;
        sprintTicks = 0;
        LOGGER.info("[ShortWalk] {}: walking to {} - {}, sprinting {} (sprint pressed from the first tick)", who,
                plan.goal().toShortString(), plan.describe(), sprinting() ? "already" : "not yet");
    }

    /** The walk just started is a run at a high Speed: each tick tries the next ones first ({@link RunAhead}). */
    public static void jumpEarly() { runs = turned = true; }

    /** The walk just started faces its way: its body is also his camera, or nothing priced it strafing. */
    public static void keepStraight() { strafes = false; }

    /** The run goes on to {@code (x, z)} without a stop when the straight line there is free. @return whether it does */
    public static boolean goOnTo(Level level, LocalPlayer player, double x, double z) {
        Plan plan = active == null ? null : straight(level, player, x, z);
        if (plan == null) return false;
        active = plan;
        next = 0;
        carrotAt = 0;
        best = Double.MAX_VALUE;
        sinceProgress = 0;
        return true;
    }

    /** As {@link #start}, never sprinting, for a caller with an input of its own ({@link #callerKeys}). */
    static void startCallerKeys(Plan plan, String who) {
        start(plan, who, false, true);
        callerKeys = true;
    }

    /** The yaw this tick's keys were picked for. */
    static float wantYaw() { return wantYaw; }

    /** Ends the walk (any reason); the keys go up on the next input tick. */
    public static void stop(String why) {
        if (active != null) {
            LOGGER.info("[ShortWalk] {}: walk to {} ended - {} (sprinted {} of {} tick(s))", owner,
                    active.goal().toShortString(), why, sprintTicks, walkedTicks);
        }
        active = null;
        yieldOnce = YIELD_NONE;
        clearKeys();
    }

    public static boolean isActive() { return active != null; }

    /** Whether the walk under way is {@code who}'s. */
    public static boolean isActive(String who) { return active != null && owner.equals(who); }

    /** For the testkit and the logs: this walk's ticks so far and the ticks he was sprinting in them. */
    public static int walkedTicks() { return walkedTicks; }
    public static int sprintTicks() { return sprintTicks; }
    public static long walkedTotal() { return walkedTotal; }
    public static long sprintTotal() { return sprintTotal; }

    private static boolean sprinting() {
        LocalPlayer p = net.minecraft.client.Minecraft.getInstance().player;
        return p != null && p.isSprinting();
    }

    /** The walk just started cuts no corner over a gap: a drop it could take would be one it cannot get back up from. */
    public static void keepFlat() { flat = true; }

    /** Whether something is under him all along the straight line at {@code from}'s height. */
    public static boolean floored(Level level, Vec3 from, Vec3 to) {
        int steps = 1 + (int) (from.distanceTo(to) * 4.0);
        for (int i = 1; i <= steps; i++) {
            Vec3 at = from.lerp(to, (double) i / steps);
            BlockPos under = BlockPos.containing(at.x, from.y - 0.1, at.z);
            if (level.getBlockState(under).getCollisionShape(level, under).isEmpty()) return false;
        }
        return true;
    }

    /** The mixin asks: is a walk driving the keys right now. */
    public static boolean isDriving() { return active != null && !callerKeys; }

    public static void onMixinApplied() { mixinApplied = true; }

    /** A server teleport is being answered (handleMovePlayer, before the tick that moves from it). */
    public static void onServerPositionPacket(LocalPlayer player) {
        if (player != null) {
            teleportTick = player.tickCount;
        }
    }

    /** Whether the input mixin has ever run (without it a walk would press nothing, so callers do not choose one). */
    public static boolean mixinApplied() { return mixinApplied; }

    /** One START_CLIENT_TICK of the walk: picks the carrot, turns the body to it, sets the keys. */
    public static Status tick(Level level, LocalPlayer player, java.util.function.Consumer<Float> turnBody) {
        return drive(level, player, yaw -> {
            turnBody.accept(yaw);
            return player.getYRot();
        });
    }

    /** {@link #tick}; {@code turn} is given the yaw toward the way and answers with the yaw the body gets this tick. */
    static Status drive(Level level, LocalPlayer player, java.util.function.UnaryOperator<Float> turn) {
        Plan plan = active;
        if (plan == null) return Status.ARRIVED;
        clearKeys();
        wantYaw = player.getYRot();
        if (!pressed && player.tickCount == teleportTick) {
            // The first keys and turn wait out the tick that answers a teleport (sprinting off the new spot draws Simulation).
            teleportHolds++;
            return Status.WALKING;
        }
        if (!pressed && reminderWait && ((com.killer560.hub.util.mixin.BlinkReminderAccessor) player).killer560$positionReminder() >= 19
                && !com.killer560.hub.blink.BlinkCharge.positionOwed()) { // owed by Charge: it stays 19 while banking
            return Status.WALKING;
        }
        pressed = true;
        walkedTicks++;
        walkedTotal++;
        if (player.isSprinting()) {
            sprintTicks++;
            sprintTotal++;
        }
        Vec3 pos = player.position();
        List<Vec3> pts = plan.points();
        // Straight at a carrot some points ahead he goes past the ones between, maybe wide of them: he is on the nearest
        // stretch up to that carrot. Measured from one he left behind, a walk going well ended OFF_ROUTE or STUCK.
        double off = next > 0 ? offLine(pos, pts.get(next - 1), pts.get(next))
                : Math.hypot(pts.get(0).x - pos.x, pts.get(0).z - pos.z);
        for (int i = next + 1; i <= carrotAt; i++) {
            double d = offLine(pos, pts.get(i - 1), pts.get(i));
            if (d < off - 1.0e-6) {
                off = d;
                next = i;
            }
        }
        // Down a ladder or vine the points are under one another: pressing on for one past the bottom climbs him back up.
        boolean sinking = player.onClimbable() || !player.onGround() && WalkTerrain.climbable(level, player.blockPosition().below());
        while (next < pts.size() - 1 && Math.hypot(pts.get(next).x - pos.x, pts.get(next).z - pos.z) < PASSED
                && !((sinking || LocalPlanner.water(level, BlockPos.containing(pts.get(next).add(0, 0.01, 0))))
                        && pts.get(next).y < pos.y - 0.6)) {
            next++;
        }
        // A water column under a lip: its points are under one another, so he steers onto it until he is over it and sinks.
        boolean diving = pts.get(next).y < pos.y - 0.6
                && LocalPlanner.water(level, BlockPos.containing(pts.get(next).add(0, 0.01, 0)));
        Vec3 last = pts.get(pts.size() - 1);
        double remaining = Math.hypot(pts.get(next).x - pos.x, pts.get(next).z - pos.z);
        for (int i = next; i < pts.size() - 1; i++) {
            remaining += Math.hypot(pts.get(i + 1).x - pts.get(i).x, pts.get(i + 1).z - pts.get(i).z);
        }
        WalkPhysics.Model model = WalkPhysics.read(player);
        boolean atEnd = next == pts.size() - 1 && Math.hypot(last.x - pos.x, last.z - pos.z) < ARRIVED
                && Math.abs(last.y - pos.y) < 1.5 && player.onGround();
        if (atEnd && model.speed() < 0.12 && (!plan.doneAtEnd() || plan.doneAt().test(pos))) {
            return Status.ARRIVED;
        }
        // Height is progress too, up a ladder or on a higher floor landed on: jumps against a step gain nothing horizontal.
        boolean climbing = pts.get(next).y > pos.y + 0.5
                && (player.onClimbable() || WalkTerrain.climbable(level, player.blockPosition().above()));
        if ((climbing || player.onGround()) && pos.y > climbY + 0.05) {
            climbY = pos.y;
            sinceProgress = 0;
        }
        if ((sinking || diving) && pos.y < sunkY - 0.05) {
            sunkY = pos.y;
            sinceProgress = 0;
        }
        if (remaining < best - PROGRESS) {
            best = remaining;
            sinceProgress = 0;
            lagMark = ServerLag.mark();
        } else if (++sinceProgress > STUCK_TICKS + ServerLag.ticksSince(lagMark)) {
            return Status.STUCK;
        }
        if (next > 0 && player.onGround()) {
            Vec3 a = pts.get(next - 1);
            Vec3 b = pts.get(next);
            if (offLine(pos, a, b) > OFF_ROUTE) return Status.OFF_ROUTE;
        }
        if (runs) {
            return run(level, player, model, pts, turn);
        }
        int ci = next;
        double jumpH = WalkTerrain.jumpHeight(player);
        for (int i = diving ? next : Math.min(pts.size() - 1, next + CARROT_LOOKAHEAD); i > next; i--) {
            if (WalkTerrain.walkable(level, pos, pts.get(i), jumpH) && (!flat || floored(level, pos, pts.get(i)))) {
                ci = i;
                break;
            }
        }
        carrotAt = ci;
        Vec3 carrot = pts.get(ci);
        double dx = carrot.x - pos.x;
        double dz = carrot.z - pos.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        // Speed is capped by the way he really goes, straight to the carrot: a skipped point still counted made him overshoot the end.
        double toGo = horizontal;
        for (int i = ci; !diving && i < pts.size() - 1; i++) {
            toGo += Math.hypot(pts.get(i + 1).x - pts.get(i).x, pts.get(i + 1).z - pts.get(i).z);
        }
        double allowed = Math.max(0.05, WalkPhysics.speedToStopWithin(toGo, model.friction) + 0.04);
        double ux = horizontal < 1.0e-6 ? 0 : dx / horizontal;
        double uz = horizontal < 1.0e-6 ? 0 : dz / horizontal;
        wantX = ux * allowed;
        wantZ = uz * allowed;
        sprintOk = sprintAllowed && !player.isInWater() && toGo > 1.5;
        boolean climbs = climbing || player.isInWater() && carrot.y > pos.y + 0.3;
        float way = wantYaw;
        float body = wantYaw;
        if (horizontal > 0.3) {
            way = wantYaw + Mth.wrapDegrees((float) -Math.toDegrees(Math.atan2(dx, dz)) - wantYaw);
            body = way;
            if (strafes && !callerKeys && toGo > 1.5 && player.onGround() && !player.isInWater() && !climbs
                    && !jumpAhead(level, player, pos, way, jumpH)) {
                double run = openRun(level, pos, pts, ci, jumpH);
                if (run > 0) {
                    body = wantYaw + Mth.wrapDegrees(
                            Strafe45.walk(model, wantYaw, way, wantX, wantZ, run, sprintOk) - wantYaw);
                }
            }
            wantYaw = turn.apply(body);
        } else if (!Float.isNaN(strafedWay)) {
            wantYaw = turn.apply(wantYaw + Mth.wrapDegrees(strafedWay - wantYaw)); // at rest on the way's own yaw, as ever
        }
        chooseKeys(model, wantYaw, wantX, wantZ, sprintOk);
        boolean strafing = body != way && Math.abs(Mth.wrapDegrees(wantYaw - body)) < 1;
        strafedWay = strafing ? way : Float.NaN;
        if (strafing) {
            lastCombo = 1; // the key the straight walk would hold: the next straight tick starts from it
        }
        // At a high Speed one key press from a stand overshoots a short stretch, so no key scores best and he never moves: crouch it.
        wantSneak = false;
        if (!(wantForward || wantBack || wantLeft || wantRight) && player.onGround() && model.speed() < 0.05
                && toGo > ARRIVED) {
            model.inputScale = model.sneakScale;
            chooseKeys(model, wantYaw, wantX, wantZ, false);
            wantSneak = wantForward || wantBack || wantLeft || wantRight;
        }
        if (diving && player.isInWater() && !player.onGround()) {
            wantSneak = true;   // sinks faster than water alone lets him
        }
        // At rest (his slide over), no key brings him nearer and the caller's test fails here: waiting changes nothing.
        if (atEnd && model.speed() < 0.005 && !(wantForward || wantBack || wantLeft || wantRight)) {
            return Status.STUCK;
        }
        // Strafing, nothing to jump is ahead (checked along the way; his body faces 45 degrees off it).
        if (player.onGround() && wantForward && (climbs || !strafing && jumpAhead(level, player, pos, wantYaw, jumpH))) {
            wantJump = true;
            jumpsPressed++;
        }
        return Status.WALKING;
    }

    /**
     * The blocks left to the end when it is an open level run from here, the only way {@link Strafe45} can price a
     * tick; -1 with a corner, a step or a drop still to come.
     */
    private static double openRun(Level level, Vec3 pos, List<Vec3> pts, int ci, double jumpH) {
        Vec3 end = pts.get(pts.size() - 1);
        boolean open = Math.abs(end.y - pos.y) < 0.4 && (ci == pts.size() - 1 || WalkTerrain.walkable(level, pos, end, jumpH));
        return open ? Math.hypot(end.x - pos.x, end.z - pos.z) : -1;
    }

    private static boolean jumpAhead(Level level, LocalPlayer player, Vec3 pos, float yaw, double jumpH) {
        double heading = Math.toRadians(yaw);
        double hx = -Math.sin(heading);
        double hz = Math.cos(heading);
        return WalkTerrain.jumpable(level, player, pos, hx, hz, WalkTerrain.riseAhead(level, pos, hx, hz), jumpH);
    }

    /** A tick of a run ({@link #jumpEarly}): the ticks to come are tried first, so he jumps a step in his stride and comes to rest in one go. */
    private static Status run(Level level, LocalPlayer player, WalkPhysics.Model model, List<Vec3> pts,
                              java.util.function.UnaryOperator<Float> turn) {
        Vec3 pos = player.position();
        boolean sprint = sprintAllowed && !player.isInWater();
        float look = turned ? Float.NaN : player.getYRot();
        double jumpH = WalkTerrain.jumpHeight(player);
        int end = pts.size() - 1;
        // The farthest point ahead he gets to in one go; else carefully to the next one.
        RunAhead ahead = null;
        RunAhead.Go go = RunAhead.Go.NOT_THIS_WAY;
        double after = 0;
        double low = 0;
        for (carrotAt = Math.min(end, next + CARROT_LOOKAHEAD); carrotAt >= next && go == RunAhead.Go.NOT_THIS_WAY; carrotAt--) {
            if (carrotAt == next || WalkTerrain.walkable(level, pos, pts.get(carrotAt), jumpH)) {
                after = 0;
                low = pts.get(carrotAt).y;
                for (int i = carrotAt; i < end; i++) {
                    after += Math.hypot(pts.get(i + 1).x - pts.get(i).x, pts.get(i + 1).z - pts.get(i).z);
                    low = i < carrotAt + 3 ? Math.min(low, pts.get(i + 1).y) : low;
                }
                ahead = new RunAhead(level, player, pts.get(carrotAt), after, low, sprint, look);
                go = ahead.atSpeed();
            }
        }
        carrotAt++;
        if (go == RunAhead.Go.NOT_THIS_WAY) {
            after = 0;
            ahead = new RunAhead(level, player, pts.get(next), 0, low, sprint, look);
            go = ahead.carefully();
        }
        Vec3 to = pts.get(carrotAt);
        double dx = to.x - pos.x;
        double dz = to.z - pos.z;
        double far = Math.max(1.0e-6, Math.hypot(dx, dz));
        // In the air he goes half as fast: what he only brushes on his way is passed a little to the side of it.
        for (int i = 0; i < ASIDE.length && ahead.blocked && after > 0; i++) {
            Vec3 aside = to.add(-dz / far * ASIDE[i], 0, dx / far * ASIDE[i]);
            if (new RunAhead(level, player, aside, after, low, sprint, look).free()) {
                go = RunAhead.Go.ON;
                ahead.blocked = false;
                dx = aside.x - pos.x;
                dz = aside.z - pos.z;
                far = Math.hypot(dx, dz);
            }
        }
        boolean brake = false;
        if (carrotAt == end) {
            Vec3 rest = ahead.rest();
            double off = Math.hypot(to.x - rest.x, to.z - rest.z);
            boolean past = (rest.x - to.x) * dx + (rest.z - to.z) * dz > 0;
            boolean leaving = model.vx * dx + model.vz * dz < -0.05 * far;
            double press = model.push(false) / (1 - model.friction * WalkPhysics.FRICTION_SCALE); // what one tick of a key carries him
            if (off < Math.max(0.8 * ARRIVED, 0.6 * press) || player.onGround() && off < NEAR_END && (past || leaving || model.speed() < 0.02)) {
                return model.speed() < 0.12 && player.onGround() ? Status.ARRIVED : Status.WALKING;
            }
            // In the air nothing slows him, so there his landing counts, not the distance; and past it he brakes, he does not turn round.
            brake = past && !player.onGround() || leaving && far < 2 * NEAR_END;
        }
        float way = far < 0.3 || brake ? player.getYRot() : (float) -Math.toDegrees(Math.atan2(dx, dz));
        turn.apply(player.getYRot() + Mth.wrapDegrees(way - player.getYRot()));
        turned = Math.abs(Mth.wrapDegrees(player.getYRot() - way)) < 5;
        double allowed = brake ? 0 : WalkPhysics.speedToStopWithin(far + after, model.friction) + 0.04;
        wantX = dx / far * allowed;
        wantZ = dz / far * allowed;
        sprintOk = sprint && far + after > 1.5;
        // Caught on a corner the wanted move goes into the wall for good: the key that brings him nearer leads round it.
        double[] safe = go == RunAhead.Go.NOT_THIS_WAY || sinceProgress > CAUGHT ? ahead.safeMove(player.getYRot()) : null;
        if (safe != null) {
            wantX = safe[0];
            wantZ = safe[1];
        }
        chooseKeys(model, player.getYRot(), wantX, wantZ, sprintOk);
        wantJump = go == RunAhead.Go.JUMP;
        if (wantJump) jumpsPressed++;
        return Status.WALKING;
    }

    /** {@code AutoWalker.chooseKeys}'s rule: the key combination whose next move comes closest to the wanted one. */
    private static void chooseKeys(WalkPhysics.Model model, float bodyYaw, double wantX, double wantZ, boolean sprintOk) {
        int chosen = WalkPhysics.chooseCombo(model, bodyYaw, wantX, wantZ, sprintOk, lastCombo);
        int bestCombo = chosen >> 1;
        boolean bestSprint = (chosen & 1) != 0;
        lastCombo = bestCombo;
        int fw = WalkPhysics.KEYS[bestCombo][0];
        int st = WalkPhysics.KEYS[bestCombo][1];
        wantForward = fw > 0;
        wantBack = fw < 0;
        wantLeft = st > 0;
        wantRight = st < 0;
        wantSprint = bestSprint;
    }

    private static double wantX, wantZ;
    private static boolean sprintOk;

    /** His own click turned the body after this tick's keys were picked: the same move from the new yaw; a jump waits a tick. */
    public static void rekey(LocalPlayer player) {
        if (!isDriving() || !pressed) return;
        wantJump = false;
        WalkPhysics.Model model = WalkPhysics.read(player);
        if (wantSneak) model.inputScale = model.sneakScale;
        chooseKeys(model, player.getYRot(), wantX, wantZ, sprintOk && !wantSneak);
    }

    private static double offLine(Vec3 p, Vec3 a, Vec3 b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double len2 = dx * dx + dz * dz;
        if (len2 < 1e-6) return Math.hypot(p.x - a.x, p.z - a.z);
        double t = Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.z - a.z) * dz) / len2));
        return Math.hypot(p.x - (a.x + dx * t), p.z - (a.z + dz * t));
    }

    private static void clearKeys() {
        wantForward = false;
        wantBack = false;
        wantLeft = false;
        wantRight = false;
        wantJump = false;
        wantSprint = false;
        wantSneak = false;
    }

    public static boolean wantForward() { return wantForward; }
    public static boolean wantBack() { return wantBack; }
    public static boolean wantLeft() { return wantLeft; }
    public static boolean wantRight() { return wantRight; }
    public static boolean wantJump() { return wantJump; }
    public static boolean wantSprint() { return wantSprint; }
    public static boolean wantSneak() { return wantSneak; }

    /** The next input tick, if a walk drives it: KEYLESS or REPEAT (a repeat sends nothing, or Grim sees two inputs in one tick). */
    public static void yieldInput(int mode) { yieldOnce = Math.max(yieldOnce, mode); }

    /** The input mixin, every input tick: this tick's yield (consumed whether a walk drives it or not). */
    public static int takeYield() {
        int y = yieldOnce;
        yieldOnce = YIELD_NONE;
        return y;
    }

    /** For the testkit. */
    public static int walksStarted() { return walksStarted; }
    public static int jumpsPressed() { return jumpsPressed; }
    public static int teleportHolds() { return teleportHolds; }
}
