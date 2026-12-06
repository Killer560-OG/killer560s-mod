package com.killer560.hub.dungeonextras;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.DigAim;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.TurnFirst;
import com.killer560.hub.util.ViewFreeze;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Breaker Aura's aim: every dig goes on a look GrimAC already heard ({@link DigAim#heardLookStrikes}), and the look
 * changes only in ways that cannot change his walk (pitch always; yaw while still, or in 45-degree steps with keys turned back).
 */
public final class BreakerAim {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeonextras");

    /** True while this class has turned his body (and holds the camera). */
    private static boolean aiming;
    /** True when the body's yaw is ours (a yaw turn), not his view's. */
    private static boolean yawOurs;
    /** Set by every {@link #turn} and {@link #keep}; an aim not renewed for a whole tick is released. */
    private static boolean renewed;
    private static boolean turnedTick;
    /** Steps of 45 degrees the body's yaw is on from his view's this tick, with his keys turned to match (0 = none). */
    private static int keySteps;
    /** The last walkYaws answer was his own keys (turned by the input mixin), not an AP3 held walk's yaws. */
    private static boolean ownKeys;
    private static long pitchAims;
    private static long yawAims;
    private static long yawWaits;
    private static long offWalkAims;
    /** The last walkYaws answer allows a look off his walk for a pick in his way. */
    private static boolean freeLookOk;
    private static String lastWait = "";

    private BreakerAim() {
    }

    /** Whether a movement input that steers by yaw is (or may be) active this tick. */
    static boolean walking(Minecraft client, LocalPlayer player) {
        var o = client.options;
        return o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown()
                || player.isSprinting();
    }

    /** Whether the sent pitch is free to change (it moves nothing on foot or in the air). */
    static boolean pitchFree(LocalPlayer player) {
        return !player.isInWater() && !player.isInLava() && !player.isFallFlying() && !player.isSwimming()
                && !player.isPassenger();
    }

    private static boolean handsBusy(Minecraft client) {
        // A press queued for this tick counts too: a click shorter than a tick is never isDown.
        var o = client.options;
        return o.keyUse.isDown() || o.keyAttack.isDown() || ActionGate.hisClickQueued(o.keyAttack)
                || ActionGate.hisClickQueued(o.keyUse);
    }

    private static boolean someoneElseHolds() {
        return !aiming && ViewFreeze.isHeld();
    }

    private static boolean routeRunning() {
        try {
            return Activities.isRunning("autoroutes");
        } catch (Throwable t) {
            return false;
        }
    }

    /** Every tick at the head of Breaker Aura's tick, active or not: keeps his walk his own. */
    static void startTick(Minecraft client, boolean active) {
        LocalPlayer player = client.player;
        boolean wasRenewed = renewed;
        renewed = false;
        turnedTick = false;
        keySteps = 0;
        if (!aiming) {
            return;
        }
        if (player == null || !active || !wasRenewed || handsBusy(client) || routeRunning() || !pitchFree(player)) {
            release(player, !active ? "aura inactive" : !wasRenewed ? "no pick wanted it" : "hands, route or water");
            return;
        }
        float viewYaw = ViewFreeze.viewYaw();
        if (Float.isNaN(viewYaw)) {
            // The lease lapsed (no hold for 400 ms): ViewFreeze already shows his body; nothing of ours is left.
            aiming = false;
            yawOurs = false;
            return;
        }
        if ((!yawOurs || walking(client, player)) && TurnFirst.yawConstraint() == null) {
            // Not under an AP3 held walk: its yaw is the walk's, and his view's would bend it.
            float yaw = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
            yawOurs = false;
        }
        ViewFreeze.hold(player.getYRot(), player.getXRot());
    }

    /** Gives the body back to his view and the camera back to him. */
    static void release(LocalPlayer player, String why) {
        if (!aiming) {
            return;
        }
        aiming = false;
        yawOurs = false;
        keySteps = 0;
        if (player != null) {
            float viewYaw = ViewFreeze.viewYaw();
            float viewPitch = ViewFreeze.viewPitch();
            if (!Float.isNaN(viewYaw)) {
                float yaw = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
                player.setYRot(yaw);
                player.setYHeadRot(yaw);
                player.setXRot(Mth.clamp(viewPitch, -90f, 90f));
            }
        }
        ViewFreeze.release();
        LOGGER.debug("[BreakerAura] aim released: {}", why);
    }

    /** True when a dig on {@code pos} sent now is judged by GrimAC on a look that strikes it. */
    static boolean digReady(LocalPlayer player, BlockPos pos) {
        return DigAim.heardLookStrikes(player, pos);
    }

    /**
     * Turns the body (camera held) so this tick's movement packet carries the look that strikes the most of {@code targets}.
     * While he walks only a walkYaws yaw is used; an {@code urgent} pick no such look strikes gets a look straight at it.
     */
    private static String aim(Minecraft client, LocalPlayer player, List<BlockPos> targets, boolean urgent) {
        if (targets.isEmpty() || handsBusy(client) || routeRunning() || someoneElseHolds() || !pitchFree(player)
                || TurnFirst.bodyOwned()) {
            lastWait = targets.isEmpty() ? "" : handsBusy(client) ? "his hands are busy" : routeRunning() ? "a route runs"
                    : someoneElseHolds() ? "another feature holds the camera" : !pitchFree(player) ? "in water or riding"
                    : "AP3 owns the body";
            return null;
        }
        Vec3 feet = player.position().add(player.getDeltaMovement());
        Vec3 now = player.position();
        double eyeH = player.getEyeHeight();
        float yaw = player.getYRot();
        if (aiming && !yawOurs && TurnFirst.yawConstraint() == null) {
            float viewYaw = ViewFreeze.viewYaw();
            if (!Float.isNaN(viewYaw)) {
                yaw = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
            }
        }
        float[] yaws = walkYaws(client, player, yaw);
        // Each yaw his walk allows, his own first: the middle of the widest run of pitches at the best count there.
        int best = 0;
        float bestYaw = yaw;
        float bestPitch = 0f;
        for (float y : yaws == null ? new float[]{yaw} : yaws) {
            int top = 0;
            float lo = 0f;
            float hi = 0f;
            for (float p = -90f; p <= 90f; p += 0.5f) {
                int n = struck(feet, now, eyeH, y, p, targets);
                if (n > top) {
                    top = n;
                    lo = p;
                    hi = p;
                } else if (n == top && n > 0 && hi == p - 0.5f) {
                    hi = p;
                }
            }
            if (top > best) {
                best = top;
                bestYaw = y;
                bestPitch = (lo + hi) / 2f;
            }
        }
        if (best > 0) {
            boolean ownYaw = bestYaw != yaw;
            turn(player, bestYaw, bestPitch, ownYaw);
            keySteps = ownYaw && ownKeys ? Math.round((bestYaw - yaw) / 45f) : 0;
            if (ownYaw) {
                yawAims++;
            } else {
                pitchAims++;
            }
            return String.format(java.util.Locale.ROOT, ownYaw ? "yaw %.1f/%.1f, walk kept (%d of %d)" : "pitch %2$.1f (%3$d of %4$d)",
                    bestYaw, bestPitch, best, targets.size());
        }
        if (yaws != null && !(urgent && freeLookOk)) {
            yawWaits++;
            lastWait = String.format(java.util.Locale.ROOT, "first %s, feet %.2f %.2f %.2f, view yaw %.1f, yaws tried %s, %s",
                    targets.get(0).toShortString(), now.x, now.y, now.z, yaw, java.util.Arrays.toString(yaws),
                    !urgent ? "not in his way yet" : "free look barred (sprint-jump take-off or AP3 drives)");
            return null;
        }
        // Standing, or an urgent pick no walk-keeping look strikes: a look near each target's center, the one striking
        // most; while he walks, the yaw nearest a whole 45-degree step off his own.
        Vec3 eye = feet.add(0, eyeH, 0);
        float bestErr = 99f;
        for (BlockPos t : targets) {
            Vec3 to = Vec3.atCenterOf(t).subtract(eye);
            float wantPitch = (float) Mth.clamp(Math.toDegrees(-Math.atan2(to.y, Math.hypot(to.x, to.z))), -90, 90);
            float runYaw = player.getYRot() + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-to.x, to.z)) - player.getYRot());
            for (int d = 0; d <= (yaws == null ? 0 : 60); d++) {
                float y = runYaw + (d % 2 == 0 ? d / 2 : -(d + 1) / 2);
                float off = Mth.wrapDegrees(y - yaw);
                float err = yaws == null ? 0f : Math.abs(off - 45f * Math.round(off / 45f));
                if (err >= bestErr && best == targets.size()) {
                    continue;
                }
                int n = struck(feet, feet, eyeH, y, wantPitch, targets);
                if (n > best || (n == best && n > 0 && err < bestErr)) {
                    best = n;
                    bestErr = err;
                    bestYaw = y;
                    bestPitch = wantPitch;
                }
            }
        }
        if (best == 0) {
            lastWait = String.format(java.util.Locale.ROOT, "first %s, feet %.2f %.2f %.2f: no look at a center strikes it",
                    targets.get(0).toShortString(), now.x, now.y, now.z);
            return null;
        }
        turn(player, bestYaw, bestPitch, true);
        yawAims++;
        if (yaws != null) {
            // Off his walk for one tick: his own keys turned the nearest whole steps back (off by at most 22.5 degrees);
            // an AP3 held walk re-picks its keys for this yaw itself (Ap3Executor.beforeInputInstall).
            keySteps = ownKeys ? Math.round((bestYaw - yaw) / 45f) : 0;
            offWalkAims++;
            return String.format(java.util.Locale.ROOT, "yaw %.1f/%.1f off his walk, in his way (%d of %d)", bestYaw, bestPitch,
                    best, targets.size());
        }
        return String.format(java.util.Locale.ROOT, "yaw %.1f/%.1f (%d of %d)", bestYaw, bestPitch, best, targets.size());
    }

    /** How many of {@code targets} the look strikes from both {@code feet} and {@code alsoFeet}; far-off targets skip the ray. */
    private static int struck(Vec3 feet, Vec3 alsoFeet, double eyeH, float yaw, float pitch, List<BlockPos> targets) {
        int n = 0;
        for (BlockPos t : targets) {
            double dx = t.getX() + 0.5 - feet.x;
            double dz = t.getZ() + 0.5 - feet.z;
            if (dx * dx + dz * dz > 2.25
                    && Math.abs(Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-dx, dz)) - yaw)) > 75f) {
                continue;
            }
            if (DigAim.strikes(feet, eyeH, yaw, pitch, t)
                    && (alsoFeet == feet || DigAim.strikes(alsoFeet, eyeH, yaw, pitch, t))) {
                n++;
            }
        }
        return n;
    }

    /**
     * The yaws the body may take this tick without changing his walk, his own first; null when he is not walking. The same
     * keys turned k x 45 degrees at a yaw k x 45 degrees the other way give the same push; none on a sprint jump's take-off
     * tick. An AP3 held walk gives its own yaws (TurnFirst.yawConstraint).
     */
    private static float[] walkYaws(Minecraft client, LocalPlayer player, float yaw) {
        ownKeys = false;
        freeLookOk = true;
        float[] held = TurnFirst.yawConstraint();
        if (held != null) {
            // Never a look off an AP3 held walk, urgent or not: the walk would bend. The pick waits.
            freeLookOk = false;
            float[] out = new float[held.length + 1];
            out[0] = yaw;
            for (int i = 0; i < held.length; i++) {
                out[i + 1] = yaw + Mth.wrapDegrees(held[i] - yaw);
            }
            return out;
        }
        if (!walking(client, player)) {
            return null;
        }
        var o = client.options;
        int f = (o.keyUp.isDown() ? 1 : 0) - (o.keyDown.isDown() ? 1 : 0);
        int s = (o.keyLeft.isDown() ? 1 : 0) - (o.keyRight.isDown() ? 1 : 0);
        if ((f == 0 && s == 0) || (player.isSprinting() && o.keyJump.isDown() && player.onGround()) || ap3Drives()) {
            freeLookOk = f == 0 && s == 0 && !ap3Drives() && !(o.keyJump.isDown() && player.onGround());
            return new float[]{yaw};
        }
        ownKeys = true;
        float[] out = new float[8];
        int n = 0;
        for (int k : new int[]{0, 1, -1, 2, -2, 3, -3, 4}) {
            int[] r = rotate(f, s, k);
            if ((r[0] > 0) == (f > 0)) {
                out[n++] = yaw + 45f * k;
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static boolean ap3Drives() {
        return com.killer560.hub.ap3.Ap3Executor.isSessionActive()
                && (Activities.isDriving("ap3") || com.killer560.hub.ap3.Ap3Executor.isInputOverridden());
    }

    /** Keys (forward -1..1, left -1..1) that push along the same world direction at a yaw {@code k} x 45 degrees on. */
    static int[] rotate(int f, int s, int k) {
        double rel = Math.toDegrees(Math.atan2(-s, f)) - 45.0 * k;
        return new int[]{(int) Math.round(Math.cos(Math.toRadians(rel))), (int) -Math.round(Math.sin(Math.toRadians(rel)))};
    }

    /**
     * From {@code mixin/BreakerAuraInputMixin} at the end of {@code KeyboardInput.tick}: his keys turned by the aim's steps.
     * When the keys are not his physical ones, the body goes back to his view's yaw instead; that pick waits a tick.
     */
    public static net.minecraft.world.entity.player.Input rotateInput(Minecraft client, net.minecraft.world.entity.player.Input keys) {
        if (keySteps == 0) {
            return null;
        }
        int k = keySteps;
        keySteps = 0;
        var o = client.options;
        LocalPlayer player = client.player;
        if (player == null || keys.forward() != o.keyUp.isDown() || keys.backward() != o.keyDown.isDown()
                || keys.left() != o.keyLeft.isDown() || keys.right() != o.keyRight.isDown()) {
            float viewYaw = ViewFreeze.viewYaw();
            if (player != null && !Float.isNaN(viewYaw)) {
                float y = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
                player.setYRot(y);
                player.setYHeadRot(y);
                yawOurs = false;
            }
            return null;
        }
        int[] r = rotate((keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0), (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0), k);
        return new net.minecraft.world.entity.player.Input(r[0] > 0, r[0] < 0, r[1] > 0, r[1] < 0, keys.jump(), keys.shift(),
                keys.sprint());
    }

    /** Turns the body (camera held) so this tick's movement packet strikes {@code pos} (see {@link #aim}); null when it cannot. */
    static String aimFor(Minecraft client, LocalPlayer player, BlockPos pos, boolean urgent) {
        return aim(client, player, List.of(pos), urgent);
    }

    /** Why the last aim found nothing: the first pick, where he stood, his view yaw and the yaws tried (for the wait log). */
    static String lastWait() {
        return lastWait;
    }

    /** Keeps the current aim for another tick (its pick is dug next tick on the look already sent). */
    static void keep() {
        if (aiming) {
            renewed = true;
        }
    }

    private static void turn(LocalPlayer player, float yaw, float pitch, boolean ownYaw) {
        // The view he SEES, not the body: under AP3's camera freeze the two differ.
        ViewFreeze.hold(player.getViewYRot(1f), player.getViewXRot(1f));
        keySteps = 0;
        aiming = true;
        renewed = true;
        turnedTick = true;
        yawOurs = ownYaw;
        com.killer560.hub.blink.BlinkCharge.lookMustGo(); // the next tick's dig rides this look: never banked
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(Mth.clamp(pitch, -90f, 90f));
    }

    static boolean aiming() {
        return aiming;
    }

    /** This tick's body look is an aimed dig's: an AP3 held walk must not snap its yaw back to the walk's. */
    public static boolean turnedThisTick() {
        return turnedTick;
    }

    /** Pitch-only aims, yaw turns, and picks that waited because a yaw turn would have steered his walk (only go up). */
    static long pitchAims() {
        return pitchAims;
    }

    static long yawAims() {
        return yawAims;
    }

    static long yawWaits() {
        return yawWaits;
    }

    /** Looks turned off his walk for one tick because a pick in his way had no walk-keeping look. */
    static long offWalkAims() {
        return offWalkAims;
    }
}
