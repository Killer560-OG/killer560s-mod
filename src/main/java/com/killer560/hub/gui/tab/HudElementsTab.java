package com.killer560.hub.gui.tab;

import java.util.List;

/** Folder tab grouping the mod's on-screen decorative HUD elements (GIF Player, DVD), Object Hider, and the Health and Mana Bars /
 *  Hide Players sections, which drive {@code ObjectHiderConfig} under its existing keys. */
public class HudElementsTab extends FolderTab {

    public HudElementsTab() {
        super("Hud Elements", List.of(
                new GifPlayerTab(),
                new DvdTab(),
                new ObjectHiderTab(),
                // Sits right after Object Hider.
                new HealthAndManaBarsTab(),
                new HidePlayersTab(),
                new StorageOverlayTab(),
                // The README's HUD features.
                new AbilityCooldownTab(),
                new QuiverDisplayTab(),
                new SpringBootsTab(),
                new CustomScoreboardTab(),
                new LagDisplayTab(),
                new PositionTab(),
                new PickupLogTab()
        ));
    }
}
