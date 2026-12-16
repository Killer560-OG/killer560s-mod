package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The player's own dig while the camera is held off the body: an AP3 walk freezes the view at one yaw and walks the
 * body at another, so the crosshair picks a block the look on the wire never strikes, and experimental GrimAC
 * RotationBreak flags the dig. At the head of {@code Minecraft.startAttack} / a sending {@code continueAttack} the body
 * is turned to a look that strikes the block (a walk-keyed yaw, the walk's path unchanged; no walk: the view) and the
 * dig's flush is held to this tick's movement packet, which carries that look: GrimAC lends a dig the next movement
 * packet's look when both arrive within 15 ms, judged from the position it last heard. The next tick gives the body
 * back if nothing else wrote it. Cheat build only (only automation holds the camera off the body).
 * <p>
 * Under a held walk with no walk-keyed yaw on the block the dig waits for a tick that has one: the least-bending yaw
 * bent the walk up to 11 degrees, and steering back left the player 0.17 blocks behind.
 * <p>
 * A right click on a block ({@link #beforeUse}) is turned the same way (RotationPlace flagged clicks made while a hop, a
 * walk or a route held the body), but never waits for it. So is his right click or attack on an entity: the entity packet
 * is judged by the looks the movement packets report (GrimAC Hitboxes).
 */
public final class HandDigAim {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-turnfirst");
    private static boolean turned, digTick;
    private static float prevYaw, prevPitch, setYaw, setPitch;
    private static int turns, waits, useTurns, entityTurns, usesAtStart;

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
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.level == null || mc.missTime > 0) return true;
        if (mc.hitResult instanceof EntityHitResult) { // his attack: never waits
            if (offBody(p) && !p.isHandsBusy()) turnForClick(mc, p, "attack");
            return true;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return true;
        digTick = true;
        if (!offBody(p)) return true; // the camera is the body: the pick is the wire's look
        var pos = hit.getBlockPos();
        var ray = rayOn(mc, pos);
        double reach = p.blockInteractionRange();
        Vec3 eye = p.getEyePosition();
        if (ray.test(eye, eye.add(TurnFirst.look(p).scale(reach)))) return true;
        // The body may not turn for it: a use_item this tick carries the look (BadPacketsJ), an AP3 align owns the body.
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
     * HEAD of his right click on a block or an entity: as {@link #beforeDig}, but the click always goes. When the body may
     * not turn (a use_item already left this tick and carries its look, BadPacketsJ; an owner that does not yield; a held
     * walk with no walk-keyed yaw on the target) it goes with the body's look, as it always did.
     */
    public static void beforeUse(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.level == null || !offBody(p) || p.isHandsBusy()
                || mc.gameMode == null || mc.gameMode.isDestroying()) return;
        turnForClick(mc, p, "right click");
    }

    /** The body onto the block or entity his held camera picked, when its own look misses it and it may turn. */
    private static void turnForClick(Minecraft mc, LocalPlayer p, String what) {
        java.util.function.BiPredicate<Vec3, Vec3> ray;
        double reach;
        String on;
        boolean entity = mc.hitResult instanceof EntityHitResult;
        if (mc.hitResult instanceof EntityHitResult eh) {
            AABB box = eh.getEntity().getBoundingBox();
            ray = (a, b) -> box.contains(a) || box.clip(a, b).isPresent();
            reach = p.entityInteractionRange();
            on = eh.getEntity().getType().toShortString();
        } else if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            ray = rayOn(mc, hit.getBlockPos());
            reach = p.blockInteractionRange();
            on = hit.getBlockPos().toShortString();
        } else {
            return;
        }
        Vec3 eye = p.getEyePosition();
        if (ray.test(eye, eye.add(TurnFirst.look(p).scale(reach)))) return;
        if (RightClick.itemUsesSent() != usesAtStart || TurnFirst.bodyOwnedAgainstHand()) return;
        float[] allowed = TurnFirst.yawConstraint();
        float[] found = allowed == null ? null : TurnFirst.walkKeyedLook(allowed, eye, p.getViewXRot(1f), ray, reach, 720);
        if (allowed != null && found == null) return;
        digTick = true;
        turnBody(p, found);
        AutoHooks.bodyTurned.accept(p); // a short walk keeps its line under the turned body
        int n = entity ? ++entityTurns : ++useTurns;
        if (n <= 20 || n % 100 == 0) {
            LOGGER.info("[HandDigAim] his {} on {}: body turned to yaw {} pitch {} - #{}", what, on,
                    String.format(java.util.Locale.US, "%.1f", setYaw), String.format(java.util.Locale.US, "%.1f", setPitch), n);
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
        float heard = p instanceof com.killer560.hub.util.mixin.BlinkReminderAccessor a ? a.killer560$yRotLast() : p.getYRot();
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

    /** His clicks and attacks on an entity turned for (only goes up) - read by the testkit. */
    public static int entityTurns() { return entityTurns; }

    /** His digs held back for want of a walk-keyed look (only goes up) - read by the testkit. */
    public static int waits() { return waits; }
}
