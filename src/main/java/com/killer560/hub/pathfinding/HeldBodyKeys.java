package com.killer560.hub.pathfinding;

import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ViewFreeze;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;

/**
 * His own movement keys while an automation holds his body turned away from the camera ({@link com.killer560.hub.util.BodyAim}):
 * the keys pressed are the ones that still move him the way he sees, to the nearest 45 degrees. He walks by the yaw the
 * server is told, so nothing differs on the wire from a player who faces that way.
 */
public final class HeldBodyKeys {

    private static long keptTick = Long.MIN_VALUE;

    private HeldBodyKeys() {
    }

    /** Asked by the owner at START_CLIENT_TICK, every tick it holds his body. */
    public static void keep() { keptTick = ActionGate.currentTick(); }

    /** From the input mixin: his keys as the held body has to press them; the same record when there is nothing to turn. */
    public static Input turned(LocalPlayer player, Input his) {
        if (keptTick != ActionGate.currentTick() || player == null || !ViewFreeze.isHeld()) {
            return his;
        }
        int fw = (his.forward() ? 1 : 0) - (his.backward() ? 1 : 0);
        int st = (his.left() ? 1 : 0) - (his.right() ? 1 : 0);
        if (fw == 0 && st == 0) {
            return his;
        }
        int[] k = turned(fw, st, player.getYRot() - ViewFreeze.viewYaw());
        return new Input(k[0] > 0, k[0] < 0, k[1] > 0, k[1] < 0, his.jump(), his.shift(), his.sprint());
    }

    /** The {forward, left} keys that push the same way with the body turned {@code turn} degrees clockwise of the view. */
    static int[] turned(int forward, int left, float turn) {
        int i = 1;
        while (WalkPhysics.KEYS[i][0] != forward || WalkPhysics.KEYS[i][1] != left) {
            i++;
        }
        return WalkPhysics.KEYS[1 + Math.floorMod(i - 1 + Math.round(turn / 45f), 8)];
    }
}
