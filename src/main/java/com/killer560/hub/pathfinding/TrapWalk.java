package com.killer560.hub.pathfinding;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * The path walker and aligner Auto Routes uses (AP3's planner drives it): this is its face in the movement library, answered
 * by the AP3 module through {@link #impl}. Without that module a walk is refused at once.
 */
public final class TrapWalk {

    private TrapWalk() {
    }

    /** Smallest and largest side of an align box, in blocks (Auto Routes' and AP3's nodes share them). */
    public static final double MIN_ALIGN_SIZE = 0.5;
    public static final double MAX_ALIGN_SIZE = 64.0;

    /** The feet height to a thousandth, not floored to the block: a node on carpet, a slab or snow keeps the top surface. */
    public static double snapY(double y) {
        return Math.round(y * 1000.0) / 1000.0;
    }

    public enum Phase { IDLE, PLANNING, WALKING, ALIGNING, ARRIVED, REFUSED }

    /** One tick of keys: forward/back/left/right/jump/sneak/sprint, and the yaw to face (an absolute MC yaw). */
    public record Drive(boolean forward, boolean backward, boolean left, boolean right, boolean jump, boolean sneak,
                        boolean sprint, float yaw) {
    }

    /** One tick of a saved walk: {@code fw}/{@code st} in -1..1, an absolute yaw. */
    public record SavedStep(int fw, int st, boolean sneak, float yaw, boolean jump, boolean sprint) {
    }

    /**
     * A planned walk and the state it was planned from (real coordinates, feet and velocity). {@code speed} is the
     * movement speed attribute it was planned at, 0 when not known.
     */
    public record SavedWalk(double x, double y, double z, double vx, double vy, double vz, boolean onGround,
                            double speed, List<SavedStep> steps) {
    }

    public interface Impl {
        /**
         * A walk from where he stands to {@code to}, arriving inside a gate of half sizes {@code halfX}/{@code halfZ};
         * {@code saved} is a kept walk, {@code planned} receives a fresh one, {@code bySpeed} gives the pair's bundled walk for
         * a movement speed (thousandths; null = none). {@code passThrough} crosses the gate at speed; {@code viaReal} is
         * crossings walked first, {x, y, z, half x, half z} each, or null.
         */
        void begin(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what, SavedWalk saved,
                   Consumer<SavedWalk> planned, IntFunction<SavedWalk> bySpeed, boolean passThrough, double[][] viaReal);

        /** An align onto {@code to} with no walk before it; {@code rewalk} ends a route's own walk onto a node. */
        void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what, boolean rewalk);

        void cancel(String why);

        void onCorrection(Minecraft client, LocalPlayer player);

        /** One tick of keys and body yaw; null = at rest, or nothing known to walk along yet. */
        Drive tick(Minecraft client, LocalPlayer player);

        Phase phase();

        String refusal();

        void runOut();

        int ticksToOut();

        boolean sneakOut();

        boolean endsShort(LocalPlayer player, SavedWalk w, Vec3 to);

        boolean prePlanning();

        boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Vec3 to, double half, String what, Consumer<SavedWalk> done);
    }

    /** Set by the AP3 module. */
    public static Impl impl = new Impl() {
        @Override
        public void begin(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what, SavedWalk saved,
                          Consumer<SavedWalk> planned, IntFunction<SavedWalk> bySpeed, boolean passThrough, double[][] viaReal) {
        }

        @Override
        public void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what, boolean rewalk) {
        }

        @Override
        public void cancel(String why) {
        }

        @Override
        public void onCorrection(Minecraft client, LocalPlayer player) {
        }

        @Override
        public Drive tick(Minecraft client, LocalPlayer player) {
            return null;
        }

        @Override
        public Phase phase() {
            return Phase.REFUSED;
        }

        @Override
        public String refusal() {
            return "the AP3 module is not installed";
        }

        @Override
        public void runOut() {
        }

        @Override
        public int ticksToOut() {
            return -1;
        }

        @Override
        public boolean sneakOut() {
            return false;
        }

        @Override
        public boolean endsShort(LocalPlayer player, SavedWalk w, Vec3 to) {
            return false;
        }

        @Override
        public boolean prePlanning() {
            return false;
        }

        @Override
        public boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Vec3 to, double half, String what,
                               Consumer<SavedWalk> done) {
            return false;
        }
    };

    /** The longest climb, in blocks on foot: the steps beside the point, never a way round through the room. */
    private static final double CLIMB_LENGTH = 8.0;

    /** How far a climb ({@link #beginClimb}) is; null: the walk is the planner's. */
    private static Phase climb;
    private static BlockPos climbTo;
    private static String climbWhat;

    /**
     * Up to the feet block {@code to} over his head, by the few steps and jumps {@link ShortWalk} finds at once: the align
     * knows no blocks and slides under it, and the planner's search runs out of time on them. It is over once he stands on
     * that block; the keys go out through {@link #tick}.
     *
     * @return false when no short way on foot leads up there
     */
    public static boolean beginClimb(Minecraft client, LocalPlayer player, BlockPos to, String what) {
        cancel("a climb begins");
        ShortWalk.Plan plan = ShortWalk.isActive() ? null : ShortWalk.plan(client.level, player, to, null);
        if (plan == null || plan.length() > CLIMB_LENGTH) {
            return false;
        }
        climb = Phase.WALKING;
        climbTo = to;
        climbWhat = what;
        ShortWalk.startCallerKeys(plan, what);
        return true;
    }

    public static boolean climbing() {
        return climb == Phase.WALKING;
    }

    private static void climbOver(Phase end, String why) {
        if (climb == Phase.WALKING) {
            ShortWalk.stop(why);
        }
        climb = end;
    }

    public static void begin(Minecraft client, LocalPlayer player, Vec3 to, double half, String what, SavedWalk saved,
                             Consumer<SavedWalk> planned) {
        begin(client, player, to, half, half, what, saved, planned, null, false, null);
    }

    public static void begin(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what,
                             SavedWalk saved, Consumer<SavedWalk> planned, IntFunction<SavedWalk> bySpeed,
                             boolean passThrough, double[][] viaReal) {
        climbOver(null, "another walk begins");
        impl.begin(client, player, to, halfX, halfZ, what, saved, planned, bySpeed, passThrough, viaReal);
    }

    public static void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what) {
        beginAlign(client, player, to, halfX, halfZ, what, false);
    }

    public static void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what,
                                  boolean rewalk) {
        climbOver(null, "an align begins");
        impl.beginAlign(client, player, to, halfX, halfZ, what, rewalk);
    }

    public static void cancel(String why) {
        climbOver(null, why);
        impl.cancel(why);
    }

    public static void onCorrection(Minecraft client, LocalPlayer player) {
        if (climb == null) {
            impl.onCorrection(client, player);
        } else if (climb == Phase.WALKING && !beginClimb(client, player, climbTo, climbWhat)) {
            climb = Phase.REFUSED; // nothing to climb from where the server put him
        }
    }

    public static Drive tick(Minecraft client, LocalPlayer player) {
        return tick(client, player, true);
    }

    /** {@code turns} false: the body keeps its yaw this tick, so a climb picks its keys for that one. */
    public static Drive tick(Minecraft client, LocalPlayer player, boolean turns) {
        if (climb == null) {
            return impl.tick(client, player);
        }
        if (climb != Phase.WALKING) {
            return null;
        }
        boolean up = player.onGround()
                && climbTo.equals(BlockPos.containing(player.getX(), player.getY() + 0.01, player.getZ()));
        ShortWalk.Status s = up ? ShortWalk.Status.ARRIVED
                : ShortWalk.drive(client.level, player, yaw -> turns ? yaw : player.getYRot());
        if (s == ShortWalk.Status.WALKING) {
            return new Drive(ShortWalk.wantForward(), ShortWalk.wantBack(), ShortWalk.wantLeft(), ShortWalk.wantRight(),
                    ShortWalk.wantJump(), ShortWalk.wantSneak(), false, ShortWalk.wantYaw());
        }
        climbOver(s == ShortWalk.Status.ARRIVED ? Phase.ARRIVED : Phase.REFUSED, s.name().toLowerCase(Locale.ROOT));
        return null;
    }

    public static Phase phase() {
        return climb != null ? climb : impl.phase();
    }

    public static String refusal() {
        return climb != null ? "the climb got no further" : impl.refusal();
    }

    public static void runOut() {
        impl.runOut();
    }

    /** Ticks after this one until a walk out of the room is out (0 = this tick's keys take him out), -1 when none is under way. */
    public static int ticksToOut() {
        return impl.ticksToOut();
    }

    /** The next warp's sneak goes down with this tick's keys: he leaves the room with them, or with the next ones sneaking too. */
    public static boolean sneakOut() {
        return impl.sneakOut();
    }

    public static boolean endsShort(LocalPlayer player, SavedWalk w, Vec3 to) {
        return impl.endsShort(player, w, to);
    }

    public static boolean prePlanning() {
        return impl.prePlanning();
    }

    public static boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Vec3 to, double half, String what,
                                  Consumer<SavedWalk> done) {
        return impl.prePlan(client, player, from, to, half, what, done);
    }
}
