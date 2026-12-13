package com.killer560.hub.freecam;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.compat.McCompat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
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

    /** Test hook: stands in for the held movement keys. Null in play. */
    public static volatile Input inputForTest;

    private static boolean active;
    private static boolean placed;
    private static double x, y, z, px, py, pz;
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
        boolean want = FreecamConfig.getInstance().isEnabled() && mc.player != null && mc.level != null;
        if (want && !active) {
            start(mc);
        } else if (!want) {
            active = false;
            if (mc.player == null) {
                placed = false;
            }
        }
        if (active) {
            px = x;
            py = y;
            pz = z;
            if (mc.options != null) {
                mc.options.keyAttack.setDown(false);
                mc.options.keyUse.setDown(false);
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
        active = true;
    }

    public static boolean isActive() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && active;
    }

    /**
     * The mouse wheel: with Scroll Changes Speed on, the camera flying and no screen open, one notch changes the speed by
     * about a fifth. @return true when the wheel was used here, so the hotbar does not move.
     */
    public static boolean onScroll(double yOffset) {
        FreecamConfig cfg = FreecamConfig.getInstance();
        if (!isActive() || !cfg.isScrollSpeed() || yOffset == 0.0 || McCompat.screen(Minecraft.getInstance()) != null) {
            return false;
        }
        int now = Math.round(cfg.getSpeed());
        cfg.setSpeed(yOffset > 0 ? Math.max(now + 1, Math.round(now * 1.2f)) : Math.min(now - 1, Math.round(now / 1.2f)));
        ModOverlayMessage.show("Freecam speed: " + (int) cfg.getSpeed() + " blocks/s", 1500);
        saveIn = 20;
        return true;
    }

    /** The mouse, while active: turns the camera. Yaw is never wrapped; pitch stays in -90..90. */
    public static void turn(double dYaw, double dPitch) {
        yaw += (float) dYaw * 0.15f;
        pitch = Mth.clamp(pitch + (float) dPitch * 0.15f, -90f, 90f);
    }

    /** One player tick of camera flight from the keys the player would have pressed. */
    public static void move(Minecraft mc, Input keys) {
        Input in = inputForTest != null ? inputForTest : keys;
        double f = (in.forward() ? 1 : 0) - (in.backward() ? 1 : 0);
        double r = (in.right() ? 1 : 0) - (in.left() ? 1 : 0);
        double u = (in.jump() ? 1 : 0) - (in.shift() ? 1 : 0);
        if (f == 0 && r == 0 && u == 0 || mc.level == null) {
            return;
        }
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        double cp = Math.cos(pr);
        double dx = f * -Math.sin(yr) * cp + r * -Math.cos(yr);
        double dy = f * -Math.sin(pr) + u;
        double dz = f * Math.cos(yr) * cp + r * -Math.sin(yr);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6) {
            return;
        }
        double step = FreecamConfig.getInstance().getSpeed() / 20.0 / len;
        dx *= step;
        dy *= step;
        dz *= step;
        if (FreecamConfig.getInstance().isPassThroughBlocks()) {
            x += dx;
            y += dy;
            z += dz;
            return;
        }
        if (free(mc, x + dx, y, z)) {
            x += dx;
        }
        if (free(mc, x, y + dy, z)) {
            y += dy;
        }
        if (free(mc, x, y, z + dz)) {
            z += dz;
        }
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
