package com.killer560.hub.autosecret;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * The walk out of a spot no warp leaves (ap-blood-melon-1129, his Melon run 11-29: he stood by a spruce fence post, its
 * block holding his feet and eye; the warp grid reads a fence as a wall, so "start 0 landing(s)" and every trip and the
 * recovery warp failed from there until he pressed A, walked 1.3 blocks and a 4-warp chain went at once). With his feet
 * or eye block in a post, wall or pane it walks to the nearest open block and the run decides again the tick he stands in
 * one, so the trip's sneak goes in that tick's input. The same walk takes him out of Boulder ({@link #leave}). Discrete
 * keys only ({@link ShortWalk}).
 */
public final class WalkOut {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");
    private static final String WHO = "Auto Secret walk out";
    private static final BodyAim BODY = new BodyAim(() -> { });
    /** How far the open block may be, in blocks either way. */
    private static final int OPEN_REACH = 2;

    /** Ticks a stop in the open block may take before the run decides anyway. */
    private static final int REST_TICKS = 8;

    private static boolean active;
    private static int started;
    /** Ticks since he first stood open with the keys let go; -1 while still walking. */
    private static int resting = -1;
    /** Whether he is where the walk was going: it ends there. */
    private static java.util.function.Predicate<LocalPlayer> out;

    private WalkOut() {}

    static boolean active() { return active; }

    /** Walks started (testkit). */
    static int started() { return started; }

    /** Whether no collision box sits in his feet or eye block (a fence beside him there blinds the warp grid). */
    static boolean standsOpen(Level level, LocalPlayer p) {
        BlockPos feet = p.blockPosition();
        BlockPos eye = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
        return open(level, feet) && open(level, eye);
    }

    private static boolean open(Level level, BlockPos b) {
        return level.getBlockState(b).getCollisionShape(level, b).isEmpty();
    }

    /** Starts the walk into the nearest open block when he stands in a post's block. False when he does not, or no walk. */
    static boolean begin(Minecraft mc) {
        ShortWalk.Plan plan = openPlan(mc);
        return plan != null && start(mc.player, plan, q -> standsOpen(q.level(), q), "a post's block holds his feet or eye");
    }

    /** The shortest walk to the nearest open block, when his feet or eye are in a post's block; null when they are not. */
    public static ShortWalk.Plan openPlan(Minecraft mc) {
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (!canStart(mc) || standsOpen(level, p)) {
            return null;
        }
        ShortWalk.Plan plan = null;
        BlockPos at = p.blockPosition();
        double best = Double.MAX_VALUE;
        for (int dx = -OPEN_REACH; dx <= OPEN_REACH; dx++) {
            for (int dz = -OPEN_REACH; dz <= OPEN_REACH; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos c = at.offset(dx, dy, dz);
                    double d = Math.hypot(c.getX() + 0.5 - p.getX(), c.getZ() + 0.5 - p.getZ()) + Math.abs(dy);
                    if (d >= best || !open(level, c) || !open(level, c.above()) || open(level, c.below())) {
                        continue;
                    }
                    ShortWalk.Plan cp = ShortWalk.plan(level, p, c, null);
                    if (cp != null) {
                        plan = cp;
                        best = d;
                    }
                }
            }
        }
        return plan;
    }

    /** Out of a room etherwarp is refused in (Boulder), onto its doorway spot; ends the tick he is out of the room. */
    static boolean leave(Minecraft mc, DungeonLayout layout, int room) {
        BlockPos door = canStart(mc) ? AutoClearUtils.overrideGoal(layout, room, layout.tiles(room)[0], true) : null;
        if (door == null) {
            return false;
        }
        ShortWalk.Plan plan = ShortWalk.plan(mc.level, mc.player, door.above(),
                feet -> layout.roomAtWorld(feet.x, feet.z) != room);
        return plan != null && start(mc.player, plan, q -> !AutoClearUtils.etherwarpRefusedHere(),
                "etherwarp is refused in this room");
    }

    /** A planned walk to a missed secret; it ends once {@code there} holds or the walk is over. */
    static boolean to(Minecraft mc, ShortWalk.Plan plan, java.util.function.Predicate<LocalPlayer> there) {
        if (!canStart(mc)) {
            return false;
        }
        active = true;
        resting = -1;
        out = there;
        started++;
        LOGGER.info("[AutoSecret] walking to {} ({})", plan.goal().toShortString(), plan.describe());
        ShortWalk.start(plan, WHO, false);
        return true;
    }

    private static boolean canStart(Minecraft mc) {
        return mc.player != null && mc.level != null && !active && !Activities.isRunning("shortwalk")
                && ShortWalk.mixinApplied() && mc.player.onGround();
    }

    private static boolean start(LocalPlayer p, ShortWalk.Plan plan, java.util.function.Predicate<LocalPlayer> until,
                                 String why) {
        active = true;
        resting = -1;
        out = until;
        started++;
        LOGGER.info("[AutoSecret] no warp leaves {}: {} - walking out to {} ({})",
                p.blockPosition().toShortString(), why, plan.goal().toShortString(), plan.describe());
        ShortWalk.start(plan, WHO, false);
        return true;
    }

    /**
     * One START_CLIENT_TICK of the walk. {@code DONE_DECIDE}: he is out, the run decides this tick;
     * {@code DONE_FAILED}: the walk ended short of it.
     */
    static int tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!active || p == null || mc.level == null) {
            end(p, "no player");
            return DONE_FAILED;
        }
        if (com.killer560.hub.util.ModScreens.blocksRoute(mc)) {
            end(p, "a screen opened");
            return DONE_FAILED;
        }
        if (resting >= 0 || out.test(p)) {
            // keys go at once, the warp waits for the stop: a warp aimed while he still slides lands off his spot
            if (resting < 0) {
                Activities.stop("shortwalk", "open");
            }
            Vec3 v = p.getDeltaMovement();
            if (v.x * v.x + v.z * v.z < 1.0E-4 || ++resting > REST_TICKS) {
                end(p, "open at " + p.blockPosition().toShortString());
                return DONE_DECIDE;
            }
            resting = Math.max(resting, 0);
            return DONE_NOT;
        }
        BODY.tick(p, true);
        float pitch = Mth.clamp(p.getXRot(), -90f, 90f);
        ShortWalk.Status s = ShortWalk.tick(mc.level, p, yaw -> BODY.turn(p, yaw, pitch));
        if (s == ShortWalk.Status.WALKING) {
            return DONE_NOT;
        }
        boolean there = s == ShortWalk.Status.ARRIVED;
        end(p, s.name().toLowerCase(java.util.Locale.ROOT));
        return there ? DONE_DECIDE : DONE_FAILED;
    }

    static final int DONE_NOT = 0;
    static final int DONE_DECIDE = 1;
    static final int DONE_FAILED = 2;

    /** Ends the walk (Auto Secret stopped, or the walk is over). */
    static void end(LocalPlayer p, String why) {
        if (!active) {
            return;
        }
        active = false;
        Activities.stop("shortwalk", why);
        if (p != null) {
            BODY.giveBack(p);
        }
        LOGGER.info("[AutoSecret] walk out ended - {}", why);
    }
}
