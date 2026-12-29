package com.killer560.hub.cursorstay;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.islands.IslandConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Keep Cursor Position: the game puts the mouse in the middle of the window for every menu that opens, also when the server
 * closed one only to open the next. A menu that opens within the set time after another one closed gets the mouse where it was.
 */
public final class CursorStay {

    public static final IslandConfig CFG = IslandConfig.of("cursorstay", "settings").num("gap", 10, 2, 30);

    private static final long GAP_UNIT_NANOS = 100_000_000L;
    private static double x, y;
    private static long closedNanos;
    /** A menu closed and nothing has opened since. */
    private static boolean left;
    private static boolean keep;

    private CursorStay() {
    }

    /** The open menu is about to close, by the server or by you. */
    public static void closing(LocalPlayer player) {
        Minecraft mc = Minecraft.getInstance();
        left = CFG.isEnabled() && player.containerMenu.containerId != 0 && McCompat.screen(mc) != null;
        if (left) {
            x = mc.mouseHandler.xpos();
            y = mc.mouseHandler.ypos();
            closedNanos = System.nanoTime();
        }
    }

    /** From the game putting the mouse at half of {@code width}: twice the spot to keep, or {@code width} as it is. */
    public static int width(int width) {
        LocalPlayer player = Minecraft.getInstance().player;
        keep = left && System.nanoTime() - closedNanos <= CFG.num("gap") * GAP_UNIT_NANOS
                && player != null && player.containerMenu.containerId != 0;
        left = false;
        return keep ? 2 * Math.clamp((int) x, 0, width) : width;
    }

    /** The same for the height, right after {@link #width}. */
    public static int height(int height) {
        return keep ? 2 * Math.clamp((int) y, 0, height) : height;
    }
}
