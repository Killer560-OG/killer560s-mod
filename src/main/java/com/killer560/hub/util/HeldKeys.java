package com.killer560.hub.util;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;

/** Sets the seven movement key mappings at once (the fallback when the input mixin is not applied), or holds one key. */
public final class HeldKeys {

    private HeldKeys() {
    }

    public static void set(Minecraft client, boolean forward, boolean back, boolean left, boolean right,
                           boolean jump, boolean sneak, boolean sprint) {
        client.options.keyUp.setDown(forward);
        client.options.keyDown.setDown(back);
        client.options.keyLeft.setDown(left);
        client.options.keyRight.setDown(right);
        client.options.keyJump.setDown(jump);
        press(client.options.keyShift, sneak);
        press(client.options.keySprint, sprint);
    }

    /** {@code key} down or up, whatever the game's Toggle option for it says: there setDown(true) flips the key and
     *  setDown(false) does nothing. */
    public static void press(KeyMapping key, boolean down) {
        key.setDown(down);
        if (key.isDown() != down) {
            key.setDown(true);
        }
    }

    public static void releaseAll(Minecraft client) {
        set(client, false, false, false, false, false, false, false);
    }

    /** Whether his finger is on {@code key} right now, whatever a feature set the mapping to. */
    public static boolean physical(Minecraft client, KeyMapping key) {
        InputConstants.Key bound = InputConstants.getKey(key.saveString());
        if (bound == null || bound == InputConstants.UNKNOWN || client.getWindow() == null) {
            return false;
        }
        return bound.getType() == InputConstants.Type.MOUSE
                ? McInput.isNativeButtonDown(client.getWindow(), bound.getValue())
                : McInput.isNativeKeyDown(client.getWindow(), bound.getValue());
    }

    private static boolean drawHeld;
    private static boolean letGo;

    /**
     * A use of ours with the main hand. A bow starts drawing on it, and vanilla would let go in this same tick (GrimAC
     * PacketOrderI), so the use key stays down until the next tick, as a real click holds it.
     */
    public static void useItem(Minecraft client, LocalPlayer player) {
        client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        if (player.isUsingItem()) {
            press(client.options.keyUse, true);
            drawHeld = true;
        }
    }

    /** Start of every tick, ahead of the features: the key goes back to his finger and vanilla lets the bow go later in this tick. */
    static void tickStart(Minecraft client) {
        letGo = drawHeld;
        if (drawHeld) {
            drawHeld = false;
            press(client.options.keyUse, McCompat.screen(client) == null && physical(client, client.options.keyUse));
        }
    }

    /** A bow drawn by {@link #useItem} is let go this tick, so no shot goes in it. */
    public static boolean letGoThisTick() {
        return letGo;
    }
}
