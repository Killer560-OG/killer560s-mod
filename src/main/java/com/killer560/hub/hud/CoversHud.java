package com.killer560.hub.hud;

import com.killer560.hub.compat.McCompat;
import net.minecraft.client.Minecraft;

/** A full-screen editor that nothing else may draw on: no vanilla HUD, mod HUD element, toast or title while it is open. */
public interface CoversHud {

    static boolean active() {
        return McCompat.screen(Minecraft.getInstance()) instanceof CoversHud;
    }
}
