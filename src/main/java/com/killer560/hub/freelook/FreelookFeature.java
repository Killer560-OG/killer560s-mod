package com.killer560.hub.freelook;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * Freelook: a rear view ({@link CameraType#THIRD_PERSON_FRONT}) on the Freelook key, held or toggled, taken at START_CLIENT_TICK before vanilla's {@code Minecraft.handleKeybinds} reads the keys, and a pan key that orbits the camera with the mouse ({@code mixin/FreelookMouseMixin} sends the turn here, {@code mixin/FreelookCameraMixin} hands {@code Camera.alignWithEntity} this yaw and pitch, so vanilla's own third-person placement orbits around the player). Camera only: the player's yaw, pitch and movement input are never touched and nothing is sent; camera pitch is clamped to -90..90 and its yaw never wrapped.
 */
public final class FreelookFeature {

    /** Test hook: stands in for the pan key (a harness key press never reaches the GLFW poll). Null in play. */
    public static volatile Boolean panHeldForTest;

    private static boolean rearActive;
    /** The view to go back to when the rear view ends. */
    private static CameraType beforeRear = CameraType.FIRST_PERSON;
    private static boolean panning;
    /** The view a pan switched away from (first person), or null when the pan did not change the view. */
    private static CameraType beforePan;
    private static float camYaw;
    private static float camPitch;

    private FreelookFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("FreelookFeature.tick", FreelookFeature::tick));
    }

    static void tick(Minecraft client) {
        FreelookConfig cfg = FreelookConfig.getInstance();
        if (!cfg.isEnabled() || client.player == null || client.options == null) {
            endAll(client);
            return;
        }
        // Something else changed the view under the rear view (a death screen, a respawn, another mod): it is over.
        if (rearActive && client.options.getCameraType() != CameraType.THIRD_PERSON_BACK) {
            rearActive = false;
        }

        // The rear view is driven by the Freelook key, not F5: F5 keeps vanilla cycling. Toggle flips
        // the view on each press of that key; Hold keeps it while the key is down.
        boolean panDown = panHeld(client, cfg);
        if (cfg.getMode() == FreelookConfig.Mode.TOGGLE) {
            if (panDown && !panKeyWasDown) {
                setRear(client, !rearActive);
            }
        } else if (panDown != rearActive) {
            setRear(client, panDown);
        }
        panKeyWasDown = panDown;

        if (panDown && !panning) {
            startPan(client);
        } else if (!panDown && panning) {
            stopPan(client);
        }
    }

    /** The Freelook key's state last tick, for the Toggle press edge. */
    private static boolean panKeyWasDown = false;

    private static boolean panHeld(Minecraft client, FreelookConfig cfg) {
        Boolean forced = panHeldForTest;
        if (forced != null) {
            return forced;
        }
        int code = cfg.getPanKeyCode();
        if (code == KeyUtil.NONE || McCompat.screen(client) != null || client.getWindow() == null) {
            return false;
        }
        return KeyUtil.isBindDown(client.getWindow(), code);
    }

    private static void setRear(Minecraft client, boolean on) {
        if (on == rearActive) {
            return;
        }
        if (on) {
            CameraType now = client.options.getCameraType();
            if (beforePan != null) {
                // The pan put him in third person from first: the rear view ends back in first person.
                now = beforePan;
                beforePan = null;
            }
            beforeRear = now == CameraType.THIRD_PERSON_BACK ? CameraType.FIRST_PERSON : now;
            rearActive = true;
            setView(client, CameraType.THIRD_PERSON_BACK);
        } else {
            rearActive = false;
            setView(client, beforeRear);
        }
    }

    private static void startPan(Minecraft client) {
        camYaw = client.player.getViewYRot(1f);
        camPitch = Mth.clamp(client.player.getViewXRot(1f), -90f, 90f);
        panning = true;
        if (client.options.getCameraType().isFirstPerson()) {
            beforePan = CameraType.FIRST_PERSON;
            setView(client, CameraType.THIRD_PERSON_BACK);
        }
    }

    private static void stopPan(Minecraft client) {
        panning = false;
        if (beforePan != null) {
            CameraType back = beforePan;
            beforePan = null;
            if (!rearActive && client.options != null) {
                setView(client, back);
            }
        }
    }

    private static void endAll(Minecraft client) {
        if (panning) {
            stopPan(client);
        }
        if (rearActive && client.options != null) {
            rearActive = false;
            if (client.options.getCameraType() == CameraType.THIRD_PERSON_BACK) {
                setView(client, beforeRear);
            }
        }
        rearActive = false;
    }

    /** Vanilla's own perspective change ({@code Minecraft.handleKeybinds}, javap 26.1.2 and 26.2): set the option, and
     *  re-check the spectated entity's post effect when the change crosses first person. */
    private static void setView(Minecraft client, CameraType type) {
        CameraType old = client.options.getCameraType();
        if (old == type) {
            return;
        }
        client.options.setCameraType(type);
        if (old.isFirstPerson() != type.isFirstPerson() && client.gameRenderer != null) {
            client.gameRenderer.checkEntityPostEffect(type.isFirstPerson() ? client.getCameraEntity() : null);
        }
    }

    /** The mouse, while panning: turns the camera, never the player. Yaw is not wrapped; pitch stays in -90..90. */
    public static void turn(float dYaw, float dPitch) {
        camYaw += dYaw;
        camPitch = Mth.clamp(camPitch + dPitch, -90f, 90f);
    }

    public static boolean isPanning() {
        return panning;
    }

    public static boolean isRearActive() {
        return rearActive;
    }

    /** The pan camera's yaw (meaningful only while {@link #isPanning()}). */
    public static float cameraYaw() {
        return camYaw;
    }

    /** The pan camera's pitch (meaningful only while {@link #isPanning()}). */
    public static float cameraPitch() {
        return camPitch;
    }
}
