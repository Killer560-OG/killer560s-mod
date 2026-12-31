package com.killer560.hub.util;

import com.killer560.hub.compat.McCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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
 * is judged by the looks the movement packets report (GrimAC Hitboxes), and an attack the body may not turn for is not
 * sent (an AP3 align owns the body). A right click that casts ({@link #casts}) takes
 * the body onto his exact view: Hypixel casts it along the use's look, and a Hyperion went where a walk looked. His left
 * click in the air ({@link #beforeAttack}) waits a tick for that: a swing carries no look at all.
 */
public final class HandDigAim {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-turnfirst");
    private static boolean turned, digTick;
    private static float prevYaw, prevPitch, setYaw, setPitch;
    private static int turns, waits, useTurns, entityTurns, swingTurns, usesAtStart;
    /** His swing held back, in ticks since the click (0: none), and whether it went out this tick. */
    private static int swingOwed;
    private static boolean swung;
    /** The tick the mod last turned the body for a click of its own ({@link #modAims}). */
    private static long modAimTick = -10;
    /** The pick {@code HeldUsePickMixin} put along the body's look for a use the mod holds itself (null: his own crosshair's). */
    public static HitResult bodyPick;
    private static final java.util.Set<String> TELEPORTS = java.util.Set.of("HYPERION", "ASTRAEA", "SCYLLA", "VALKYRIE",
            "ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID");

    private HandDigAim() {
    }

    /** Next tick's START (from {@link BeforeMove#register}). */
    static void tick(Minecraft mc) {
        digTick = false;
        swung = false;
        usesAtStart = RightClick.itemUsesSent();
        restore(mc.player);
        if (mc.player == null) swingOwed = 0;
        // A screen (a menu the server opened) keeps handleKeybinds from running: his click goes from here, not lost.
        if (swingOwed > 0 && ++swingOwed > 1 && McCompat.screen(mc) != null) owedSwing(mc);
    }

    /** The body back where it was, unless something wrote it since. */
    private static void restore(LocalPlayer p) {
        if (!turned) return;
        turned = false;
        if (p == null || p.getYRot() != setYaw || p.getXRot() != setPitch) return;
        float yaw = p.getYRot() + Mth.wrapDegrees(prevYaw - p.getYRot());
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(prevPitch);
    }

    /** The body was given back under its view: that wins over {@link #restore}, even onto the very look set here. */
    static void bodyGivenBack() { turned = false; }

    /** HEAD of a held {@code continueAttack}: as {@link #beforeDig} when a dig packet goes this tick. */
    public static boolean beforeHeldDig(Minecraft mc) {
        return !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || mc.player == null || !DigWindow.handDigsThisTick(mc)
                || beforeDig(mc);
    }

    static boolean offBody(LocalPlayer p) { return p.getViewYRot(1f) != p.getYRot() || p.getViewXRot(1f) != p.getXRot(); }

    /** A swing whose look the server never confirms (a teleport's answer told the walk's again, tick after tick) goes anyway. */
    private static final int SWING_WAIT_TICKS = 4;

    /**
     * HEAD of his left click: {@link #beforeDig}, except in the air with an item that may shoot or cast. The swing carries no
     * look, so the server takes the one it last heard, the walk's: the body turns onto his view now, and the swing goes next
     * tick ({@link #owedSwing}) when this tick's movement packet has told it, or at once behind a use of his in the same
     * tick ({@link #swingBehindUse}). False: held back.
     */
    public static boolean beforeAttack(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.gameMode == null || mc.missTime > 0
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.MISS || mc.hitResult == bodyPick
                || p.isHandsBusy() || p.getMainHandItem().isEmpty()
                || "DUNGEONBREAKER".equals(ItemNbt.skyblockId(p.getMainHandItem()))) return beforeDig(mc);
        boolean heard = RightClick.heard(p, p.getViewYRot(1f), p.getViewXRot(1f));
        if (!turnForSwing(p) || heard && !swung) return true;
        afterDig(); // nothing is written: the held flush goes
        swingOwed = 1;
        if (mc.gameMode.hasMissTime()) mc.missTime = 10; // what vanilla does for a miss
        p.resetAttackStrengthTicker();
        if (++swingTurns <= 20 || swingTurns % 100 == 0) {
            LOGGER.info("[HandDigAim] his left click in the air: body turned to yaw {} pitch {}, the swing goes next tick - #{}",
                    String.format(java.util.Locale.US, "%.1f", setYaw), String.format(java.util.Locale.US, "%.1f", setPitch), swingTurns);
        }
        return false;
    }

    /** HEAD of handleKeybinds, ahead of his hotbar keys: the swing held back, once the server has heard the look it waits for. */
    public static void owedSwing(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (swingOwed == 0 || p == null) return;
        boolean heard = RightClick.heard(p, setYaw, setPitch);
        turnForSwing(p);
        if (heard || swingOwed >= SWING_WAIT_TICKS) swingNow(p);
        afterDig();
    }

    /** TAIL of handleKeybinds: his use that went behind the held swing told the server his view, so the swing goes now. */
    public static void swingBehindUse(Minecraft mc) {
        if (swingOwed == 1 && mc.player != null && RightClick.itemUsesSent() != usesAtStart) swingNow(mc.player);
    }

    private static void swingNow(LocalPlayer p) {
        swingOwed = 0;
        swung = true;
        McCompat.swingAttack(p);
    }

    /** A mod click is turning the body: his clicks in the air must not take it back, or spaced two ticks apart they never let it click. */
    public static void modAims() { modAimTick = ActionGate.currentTick(); }

    /** The body onto his view for a swing in the air; false when it already looks there or something else needs this tick's look. */
    private static boolean turnForSwing(LocalPlayer p) {
        if (!offBody(p) || ActionGate.currentTick() - modAimTick <= 2 || TurnFirst.yawConstraint() != null || TurnFirst.anyTurnOut() || BeforeMove.queued()
                || RightClick.itemUsesSent() != usesAtStart || TurnFirst.bodyOwnedAgainstHand()) return false;
        digTick = true;
        turnBody(p, null);
        AutoHooks.bodyTurned.accept(p);
        return true;
    }

    /** HEAD of his dig: turns the body onto his block when its look misses it, and holds the dig's flush to the move.
     *  False: the dig waits this tick (a held walk has no walk-keyed yaw on his block). */
    public static boolean beforeDig(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.level == null || mc.missTime > 0) return true;
        if (mc.hitResult instanceof EntityHitResult) {
            if (!offBody(p) || p.isHandsBusy() || turnForClick(mc, p, false)) return true;
            if (++waits <= 20 || waits % 100 == 0) {
                LOGGER.info("[HandDigAim] his attack not sent: no look on the wire may strike it this tick - #{}", waits);
            }
            return false;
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
        if (found == null) AutoHooks.bodyTurned.accept(p);
        if (++turns <= 20 || turns % 100 == 0) {
            LOGGER.info("[HandDigAim] his dig on {}: body turned to yaw {} pitch {} ({}) - #{}", pos.toShortString(),
                    String.format(java.util.Locale.US, "%.1f", setYaw), String.format(java.util.Locale.US, "%.1f", setPitch),
                    found == null ? "his view" : "walk-keyed", turns);
        }
        return true;
    }

    /**
     * HEAD of his right click: as {@link #beforeDig}, but the click always goes. When the body may not turn (a use_item
     * already left this tick and carries its look, BadPacketsJ; an owner that does not yield; a held walk with no walk-keyed
     * yaw on the target; for a cast also a send or an aura that needs this tick's look) it goes with the body's look.
     */
    public static void beforeUse(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || mc.level == null || !offBody(p) || p.isHandsBusy()
                || mc.gameMode == null || mc.gameMode.isDestroying()) return;
        turnForClick(mc, p, true);
    }

    /**
     * Whether his right click casts the item in his hand along a look: in the air or on an entity, and with a teleport item
     * on a plain block too. A block Hypixel or vanilla answers itself keeps the click.
     */
    private static boolean casts(Minecraft mc, LocalPlayer p) {
        var held = p.getMainHandItem();
        if (held.isEmpty() || mc.hitResult == bodyPick) return false;
        String id = ItemNbt.skyblockId(held);
        if ("DUNGEONBREAKER".equals(id)) return false; // casts nothing, and the digs beside his click need the look
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return true;
        BlockState s = mc.level.getBlockState(hit.getBlockPos());
        return id != null && TELEPORTS.contains(id) && !RightClick.unpaired() && !RightClick.takesClick(mc.level, hit.getBlockPos())
                && !s.is(Blocks.COAL_BLOCK) && !s.is(com.killer560.hub.compat.McBlocks.RED_TERRACOTTA) && !s.is(Blocks.REDSTONE_BLOCK);
    }

    /** The body onto the block or entity his held camera picked, when its own look misses it and it may turn; onto his view for a
     *  cast. False: its look misses and it may not turn. */
    private static boolean turnForClick(Minecraft mc, LocalPlayer p, boolean use) {
        java.util.function.BiPredicate<Vec3, Vec3> ray = null;
        double reach = 0;
        String on;
        float[] allowed = TurnFirst.yawConstraint();
        boolean cast = use && allowed == null && !TurnFirst.anyTurnOut() && !BeforeMove.queued() && casts(mc, p);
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
        } else if (cast) {
            on = "the air";
        } else {
            return true;
        }
        Vec3 eye = p.getEyePosition();
        if (!cast && ray.test(eye, eye.add(TurnFirst.look(p).scale(reach)))) return true;
        if (RightClick.itemUsesSent() != usesAtStart || TurnFirst.bodyOwnedAgainstHand()) return false;
        float[] found = allowed == null ? null : TurnFirst.walkKeyedLook(allowed, eye, p.getViewXRot(1f), ray, reach, 720);
        if (allowed != null && found == null) return false;
        digTick = true;
        turnBody(p, found);
        AutoHooks.bodyTurned.accept(p); // a short walk keeps its line under the turned body
        if (cast && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            // Hypixel casts a block half along the look it heard before, the walk's: the use goes alone, as one in the air.
            mc.hitResult = BlockHitResult.miss(hit.getLocation(), hit.getDirection(), hit.getBlockPos());
        }
        int n = entity ? ++entityTurns : ++useTurns;
        if (n <= 20 || n % 100 == 0) {
            LOGGER.info("[HandDigAim] his {} on {}: body turned to yaw {} pitch {} - #{}", cast ? "cast" : use ? "right click" : "attack", on,
                    String.format(java.util.Locale.US, "%.1f", setYaw), String.format(java.util.Locale.US, "%.1f", setPitch), n);
        }
        return true;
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
        setYaw = PlaceRotationGuard.shortWay(yaw);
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

    /** His left clicks in the air held a tick for his view (only goes up) - read by the testkit. */
    public static int swingTurns() { return swingTurns; }

    /** His digs held back for want of a walk-keyed look (only goes up) - read by the testkit. */
    public static int waits() { return waits; }
}
