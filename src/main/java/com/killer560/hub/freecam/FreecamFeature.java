package com.killer560.hub.freecam;

import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.compat.McCompat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.AABB;

/**
 * Freecam: a camera detached from the player. While it is on, the movement keys and the mouse fly the camera
 * ({@code mixin/FreecamInputMixin}, {@code mixin/FreecamMouseMixin}, {@code mixin/FreecamCameraMixin}) and the player
 * gets an empty input and no mouse turn, so his body stands still, his look is untouched and nothing is sent that a
 * player who let go of every key would not send. Attack and use are dropped while it is on (a click would act on his
 * real look, which the camera does not show). The camera is render-only: never a position or look written to the player.
 */
public final class FreecamFeature {

    private static final double HALF = 0.3;
    /** Vanilla's per-tick horizontal flight drag, so starting and stopping glide as they do in spectator. */
    private static final double DRAG = 0.91;

    /** Test hook: stands in for the held movement keys. Null in play. */
    public static volatile Input inputForTest;

    /** Volatile: the section visibility worker reads it ({@code mixin/FreecamCullMixin}). */
    private static volatile boolean active;
    private static boolean placed;
    private static double x, y, z, px, py, pz;
    private static double vx, vy, vz;
    private static float yaw, pitch;
    /** Ticks until a wheel-changed speed is written, so a spin of the wheel is one save. */
    private static int saveIn;

    private FreecamFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("FreecamFeature.tick", FreecamFeature::tick));
    }

    static void tick(Minecraft mc) {
        if (saveIn > 0 && --saveIn == 0) {
            FreecamConfig.getInstance().save();
        }
        // Vanilla's loading screen waits for the chunk at the camera, so a camera kept at its place in the old world held
        // it for the full 30 s: the camera is his while a world loads, and starts at him in the new one.
        boolean loading = mc.player == null || McCompat.screen(mc) instanceof LevelLoadingScreen;
        boolean want = FreecamConfig.getInstance().isEnabled() && !loading && mc.level != null;
        if (want && !active) {
            start(mc);
        } else if (!want) {
            active = false;
            if (loading) {
                placed = false;
            }
        }
        if (active) {
            px = x;
            py = y;
            pz = z;
            if (mc.options != null) {
                HeldKeys.press(mc.options.keyAttack, false);
                HeldKeys.press(mc.options.keyUse, false);
                while (mc.options.keyAttack.consumeClick()) {
                    // dropped
                }
                while (mc.options.keyUse.consumeClick()) {
                    // dropped
                }
            }
        }
    }

    private static void start(Minecraft mc) {
        if (!placed || FreecamConfig.getInstance().isStartAtPlayer()) {
            var eye = mc.player.getEyePosition();
            x = eye.x;
            y = eye.y;
            z = eye.z;
            yaw = mc.player.getYRot();
            pitch = mc.player.getXRot();
            placed = true;
        }
        px = x;
        py = y;
        pz = z;
        vx = vy = vz = 0;
        active = true;
    }

    public static boolean isActive() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && active;
    }

    /**
     * The mouse wheel: with Scroll Changes Speed on, the camera flying and no screen open, one notch changes the speed by
     * 1. @return true when the wheel was used here, so the hotbar does not move.
     */
    public static boolean onScroll(double yOffset) {
        FreecamConfig cfg = FreecamConfig.getInstance();
        if (!isActive() || !cfg.isScrollSpeed() || yOffset == 0.0 || McCompat.screen(Minecraft.getInstance()) != null) {
            return false;
        }
        cfg.setSpeed(cfg.getSpeed() + (yOffset > 0 ? 1 : -1));
        saveIn = 20;
        return true;
    }

    /** The mouse, while active: turns the camera. Yaw is never wrapped; pitch stays in -90..90. */
    public static void turn(double dYaw, double dPitch) {
        yaw += (float) dYaw * 0.15f;
        pitch = Mth.clamp(pitch + (float) dPitch * 0.15f, -90f, 90f);
    }

    /**
     * One player tick of camera flight from the keys the player would have pressed, moving like spectator flight: keys
     * go level with the yaw, jump and sneak go straight up and down at the same speed, sprint doubles it. The camera is
     * drawn between ticks, so the speed does not depend on the frame rate.
     */
    public static void move(Minecraft mc, Input keys) {
        Input in = inputForTest != null ? inputForTest : keys;
        if (mc.level == null) {
            return;
        }
        double f = (in.forward() ? 1 : 0) - (in.backward() ? 1 : 0);
        double r = (in.right() ? 1 : 0) - (in.left() ? 1 : 0);
        double u = (in.jump() ? 1 : 0) - (in.shift() ? 1 : 0);
        FreecamConfig cfg = FreecamConfig.getInstance();
        boolean smooth = cfg.isSmooth();
        // Gliding adds a push each tick that drag balances at full speed; without it the keys set the velocity outright.
        double accel = cfg.blocksPerSecond() / 20.0 * (in.sprint() ? 2 : 1) * (smooth ? 1 - DRAG : 1);
        if (!smooth) {
            vx = vy = vz = 0;
        }
        double yr = Math.toRadians(yaw);
        double flat = f != 0 && r != 0 ? accel * Math.sqrt(0.5) : accel;
        vx += (f * -Math.sin(yr) + r * -Math.cos(yr)) * flat;
        vy += u * accel;
        vz += (f * Math.cos(yr) + r * -Math.sin(yr)) * flat;
        if (Math.abs(vx) + Math.abs(vy) + Math.abs(vz) < 0.001) {
            vx = vy = vz = 0;
            return;
        }
        boolean pass = cfg.isPassThroughBlocks();
        if (pass || free(mc, x + vx, y, z)) {
            x += vx;
        } else {
            vx = 0;
        }
        if (pass || free(mc, x, y + vy, z)) {
            y += vy;
        } else {
            vy = 0;
        }
        if (pass || free(mc, x, y, z + vz)) {
            z += vz;
        } else {
            vz = 0;
        }
        vx *= DRAG;
        vy *= DRAG;
        vz *= DRAG;
    }

    private static boolean free(Minecraft mc, double cx, double cy, double cz) {
        return mc.level.noCollision(new AABB(cx - HALF, cy - HALF, cz - HALF, cx + HALF, cy + HALF, cz + HALF));
    }

    /** The camera's position this frame, {@code idx} 0..2 = x, y, z. */
    public static double pos(int idx, float partial) {
        return idx == 0 ? Mth.lerp(partial, px, x) : idx == 1 ? Mth.lerp(partial, py, y) : Mth.lerp(partial, pz, z);
    }

    public static float yaw() {
        return yaw;
    }

    public static float pitch() {
        return pitch;
    }
}
