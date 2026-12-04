package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * His own dig while the camera is held off the body (ap3digrot-1109): an AP3 walk freezes his view at one yaw and walks the
 * body at another, so his crosshair picks a block the look on the wire never strikes, and experimental GrimAC RotationBreak
 * flagged his digs ("post-flying", then "pre-flying" on every later one; 17 a run in 1109-boss-ee3route-same-dig). At the
 * head of {@code Minecraft.startAttack} / a sending {@code continueAttack} the body is turned to a look that strikes his
 * block - a walk-keyed yaw (the walk's path unchanged; no walk: his view) - and the dig's
 * flush is held to this tick's movement packet, which carries that look: GrimAC lends a dig the next movement packet's look
 * when both arrive within 15 ms, judged from the position it last heard (the eye now, before this tick's move). The next
 * tick gives the body back if nothing else wrote it. Cheat build only (only automation holds the camera off the body).
 * <p>
 * Under a held walk with no walk-keyed yaw on his block the dig waits for a tick that has one (ap3holddig-1110): the
 * least-bending yaw it used to take bent the walk up to 11 degrees, 0.15 blocks in one tick, and steering that back out
 * left him 0.17 blocks behind, which put the fall after AP3's boom #26 past the corner the route slides on, into the lava.
 * <p>
 * His right click on a block ({@link #beforeUse}, heldclick-1202) is turned the same way: it drew RotationPlace for every click
 * made while a hop, a walk or a route held the body. His click never waits for it.
 */
public final class HandDigAim {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-turnfirst");
    private static boolean turned, digTick;
    private static float prevYaw, prevPitch, setYaw, setPitch;
    private static int turns, waits, useTurns, usesAtStart;

    private HandDigAim() {
    }

    /** Next tick's START (from {@link BeforeMove#register}): the body back where it was, unless something wrote it since. */
    static void tick(Minecraft mc) {
        digTick = false;
        usesAtStart = RightClick.itemUsesSent();
        if (!turned) return;
        turned = false;
        LocalPlayer p = mc.player;
        if (p == null || p.getYRot() != setYaw || p.getXRot() != setPitch) return;
        float yaw = p.getYRot() + Mth.wrapDegrees(prevYaw - p.getYRot());
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(prevPitch);
    }

    /** HEAD of a held {@code continueAttack}: as {@link #beforeDig} when a dig packet goes this tick. */
    public static boolean beforeHeldDig(Minecraft mc) {
        return !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || mc.player == null || !DigWindow.handDigsThisTick(mc)
                || beforeDig(mc);
    }

    private static boolean offBody(LocalPlayer p) { return p.getViewYRot(1f) != p.getYRot() || p.getViewXRot(1f) != p.getXRot(); }

    /** HEAD of his dig: turns the body onto his block when its look misses it, and holds the dig's flush to the move.
     *  False: the dig waits this tick (a held walk has no walk-keyed yaw on his block). */
    public static boolean beforeDig(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.level == null || mc.missTime > 0
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return true;
        digTick = true;
        if (!offBody(p)) return true; // the camera is the body: the pick is the wire's look
        var pos = hit.getBlockPos();
        var ray = rayOn(mc, pos);
        double reach = p.blockInteractionRange();
        Vec3 eye = p.getEyePosition();
        if (ray.test(eye, eye.add(TurnFirst.look(p).scale(reach)))) return true;
        // The body may not turn for it: a use_item this tick carries the look (BadPacketsJ), an AP3 align owns the body. The
        // dig went with that look until ap3holddig-1110 and drew experimental RotationBreak on every one during align #32.
        boolean pinned = ActionGate.hisUseGoesThisTick(mc) || TurnFirst.bodyOwnedAgainstHand();
        float[] allowed = pinned ? null : TurnFirst.yawConstraint();
        float[] found = allowed == null ? null : TurnFirst.walkKeyedLook(allowed, eye, p.getViewXRot(1f), ray, reach, 720);
        if (pinned || found == null && allowed != null) {
            digTick = false;
            if (++waits <= 20 || waits % 100 == 0) {
                LOGGER.info("[HandDigAim] his dig on {} waits: {} - #{}", pos.toShortString(), pinned ? "the body is pinned this tick" : "no walk-keyed look strikes it", waits);
            }
            return false;
        }
        turnBody(p, found);
        if (++turns <= 20 || turns % 100 == 0) {
            LOGGER.info("[HandDigAim] his dig on {}: body turned to yaw {} pitch {} ({}) - #{}", pos.toShortString(),
                    String.format(java.util.Locale.US, "%.1f", setYaw), String.format(java.util.Locale.US, "%.1f", setPitch),
                    found == null ? "his view" : "walk-keyed", turns);
        }
        return true;
    }

    /**
     * HEAD of his right click on a block: as {@link #beforeDig}, but the click always goes. When the body may not turn (a
     * use_item already left this tick and carries its look, BadPacketsJ; an owner that does not yield; a held walk with no
     * walk-keyed yaw on the block) it goes with the body's look, as it always did.
     */
    public static void beforeUse(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.level == null || !offBody(p) || p.isHandsBusy()
                || mc.gameMode == null || mc.gameMode.isDestroying() || !(mc.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) return;
        var pos = hit.getBlockPos();
        var ray = rayOn(mc, pos);
        double reach = p.blockInteractionRange();
        Vec3 eye = p.getEyePosition();
        if (ray.test(eye, eye.add(TurnFirst.look(p).scale(reach)))) return;
        if (RightClick.itemUsesSent() != usesAtStart || TurnFirst.bodyOwnedAgainstHand()) return;
        float[] allowed = TurnFirst.yawConstraint();
        float[] found = allowed == null ? null : TurnFirst.walkKeyedLook(allowed, eye, p.getViewXRot(1f), ray, reach, 720);
        if (allowed != null && found == null) return;
        digTick = true;
        turnBody(p, found);
        com.killer560.hub.pathfinding.ShortWalk.rekey(p); // a short walk keeps its line under the turned body
        if (++useTurns <= 20 || useTurns % 100 == 0) {
            LOGGER.info("[HandDigAim] his right click on {}: body turned to yaw {} pitch {} - #{}", pos.toShortString(),
                    String.format(java.util.Locale.US, "%.1f", setYaw), String.format(java.util.Locale.US, "%.1f", setPitch), useTurns);
        }
    }

    private static java.util.function.BiPredicate<Vec3, Vec3> rayOn(Minecraft mc, net.minecraft.core.BlockPos pos) {
        VoxelShape shape = mc.level.getBlockState(pos).getShape(mc.level, pos);
        return (a, b) -> shape.isEmpty() ? new AABB(pos).clip(a, b).isPresent() : shape.clip(a, b, pos) != null;
    }

    /** The body to {@code found} (null: his view) for this tick's movement packet, which the click's flush waits for. */
    private static void turnBody(LocalPlayer p, float[] found) {
        float yaw = found == null ? p.getViewYRot(1f) : found[0];
        float pitch = found == null ? p.getViewXRot(1f) : found[1];
        if (!turned) {
            prevYaw = p.getYRot();
            prevPitch = p.getXRot();
        }
        // From the yaw the server last heard, as TurnFirst turns (a whole-turn step on the wire is GrimAC AimModulo360).
        float heard = p instanceof com.killer560.hub.blink.mixin.BlinkReminderAccessor a ? a.killer560$yRotLast() : p.getYRot();
        setYaw = heard + Mth.wrapDegrees(yaw - heard);
        setPitch = Mth.clamp(pitch, -90f, 90f);
        p.setYRot(setYaw);
        p.setYHeadRot(setYaw);
        p.setXRot(setPitch);
        turned = true;
        BeforeMove.holdUntilMove(true);
    }

    /** RETURN of his dig: the dig's packets are written; the movement packet flushes them (BeforeMove.afterSendPosition). */
    public static void afterDig() { BeforeMove.holdUntilMove(false); }

    /** This tick's body yaw is a dig turn (AP3's held walk counts the bend it puts in the walk and steers it back out). */
    public static boolean turnedThisTick() { return turned; }

    /** His dig goes this tick: the movement packet's look is the dig's, so nothing else may turn the body now. */
    public static boolean digThisTick() { return digTick; }

    /** Digs turned for (only goes up) - read by the testkit. */
    public static int turns() { return turns; }

    /** Right clicks turned for (only goes up) - read by the testkit. */
    public static int useTurns() { return useTurns; }

    /** His digs held back for want of a walk-keyed look (only goes up) - read by the testkit. */
    public static int waits() { return waits; }
}
