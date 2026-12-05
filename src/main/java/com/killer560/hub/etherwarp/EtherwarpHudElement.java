package com.killer560.hub.etherwarp;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudElement;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Etherwarp bookmark list for the room you're in (name + room-order number); never visible in game (the HUD list option was
 *  removed) and registered only so old saved layouts load. */
public final class EtherwarpHudElement extends BasicHud {
    public EtherwarpHudElement() {
        super("etherwarp_waypoints", "Etherwarp Waypoints", 10, 220);
    }


    private static final int COLOR = 0xFFCC6600;

    @Override
    public int width() {
        return 160;
    }

    @Override
    public int height() {
        return 12 * Math.max(1, EtherwarpFeature.waypointsHere().size());
    }

    @Override
    public boolean isEnabledInSettings() {
        // Deliberately false, not isEnabled(): isVisible() always returns false, so "on" would show in the HUD editor as on but never seen.
        return false;
    }

    /** In-game gate used by {@code GuiOverlays}: any real menu hides the list, chat does not; the HUD editor draws this element itself. */
    public boolean isVisible() {
        // The box on the block is the feature; kept registered so saved HUD layouts don't break; it never draws.
        return false;
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        if (!EtherwarpWaypointsConfig.getInstance().isEnabled()) {
            return;
        }
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        int lineY = y;
        // Waypoints are room-relative, so one only has a real position inside its room: this preview shows the room-order
        // number instead of a live distance.
        for (EtherwarpWaypoint waypoint : EtherwarpFeature.waypointsHere()) {
            graphics.fill(x, lineY + 1, x + 8, lineY + 9, ThemeAccent.accent(COLOR));
            graphics.text(client.font, "#" + waypoint.order + " " + waypoint.name, x + 12, lineY, 0xFFFFFFFF, false);
            lineY += 12;
        }
    }
}
