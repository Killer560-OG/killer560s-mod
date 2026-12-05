package com.killer560.hub.fastleap;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.input.KeyEvent;
import com.killer560.hub.compat.McCompat;

/**
 * Input decisions for the Fast Leap mixins: a left press with no screen open goes to {@link FastLeapFeature#onLeftClick()}; {@link LeapManager#blocksInput} cancels every press, key, scroll and camera turn (also in the leap menu); {@link I4LeapFeature#blocksInput()} cancels mouse presses, movement keys, scroll and camera turn in the world only. Releases and Escape are never canceled and key states are re-synced with {@code KeyMapping.setAll()} when a block ends; the turn is canceled at {@code MouseHandler.turnPlayer} so the view does not jump.
 */
public final class FastLeapInput {

    private FastLeapInput() {
    }

    private static boolean leapMenuOrWorld(Minecraft client) {
        return McCompat.screen(client) == null || LeapManager.leapMenuScreen(McCompat.screen(client)) != null;
    }

    /** @param action GLFW action (1 = press, 0 = release) */
    public static boolean shouldCancelMouseButton(int button, int action) {
        if (action != 1) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        if (LeapManager.blocksInput() && leapMenuOrWorld(client)) {
            return true;
        }
        if (McCompat.screen(client) != null) {
            return false;
        }
        return I4LeapFeature.blocksInput() || button == 0 && FastLeapFeature.onLeftClick();
    }

    /** @param action GLFW action (1 = press, 2 = repeat, 0 = release) */
    public static boolean shouldCancelKey(KeyEvent event, int action) {
        // Releases always go through, and Escape is never blocked: the player must always be able to close the leap
        // menu (which cleanly fails the leap - "Container changed before click") or open the pause menu.
        if (action == 0 || event.key() == InputConstants.KEY_ESCAPE) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        if (LeapManager.blocksInput() && leapMenuOrWorld(client)) {
            return true;
        }
        if (McCompat.screen(client) != null || !I4LeapFeature.blocksInput()) {
            return false;
        }
        Options o = client.options;
        return o.keyUp.matches(event) || o.keyDown.matches(event) || o.keyLeft.matches(event) || o.keyRight.matches(event)
                || o.keyJump.matches(event) || o.keySprint.matches(event) || o.keyShift.matches(event);
    }

    public static boolean shouldCancelScroll() {
        Minecraft client = Minecraft.getInstance();
        return McCompat.screen(client) == null && (LeapManager.blocksInput() || I4LeapFeature.blocksInput());
    }

    public static boolean shouldCancelTurn() {
        Minecraft client = Minecraft.getInstance();
        return McCompat.screen(client) == null && (LeapManager.blocksInput() || I4LeapFeature.blocksInput());
    }
}
