package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;

/** Folder tab holding every dungeon-secrets setting as accordion sections, the same pattern as {@link PuzzleSolversTab}
 *  (a {@link FolderTab} nested inside {@link DungeonTab}). The cheat sub-tabs are only constructed inside the
 *  {@code BuildVariant.CHEAT_FEATURES_ENABLED} block below, so the legit build's tab list never contains their classes.
 *  The old cheat-only hitbox tab is {@link FullBlockTab}, folded in as the last section. Every section reads and
 *  writes the same JSON keys as before. */
public class SecretsTab extends FolderTab {

    public SecretsTab() {
        super("Secrets", buildTabs());
    }

    private static List<BaseTab> buildTabs() {
        List<BaseTab> tabs = new ArrayList<>(List.of(
                // Secret Sound, Secret Clicked and the Secrets HUD share one tab
                new SecretTab(),
                new SecretWaypointsTab(),
                new SecretRoutesTab(),
                new EtherwarpTab()
        ));
        // The cheat sections (Secret Aura, Lever Aura, Secret Triggerbot, Full Block) are in CheatSecretsTab.
        return tabs;
    }
}
