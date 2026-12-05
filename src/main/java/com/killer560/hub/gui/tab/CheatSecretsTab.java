package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;

/**
 * The red, cheat-build-only "Secrets" folder, right after the normal one, holding all the cheat-related secret features.
 * Every sub-tab is cheat-only, so {@link FolderTab#isCheatOnly()} draws the folder red; it is only constructed inside
 * {@link DungeonTab}'s {@code CHEAT_FEATURES_ENABLED} block. The normal {@link SecretsTab} keeps the legit sections only.
 */
public class CheatSecretsTab extends FolderTab {

    public CheatSecretsTab() {
        super("Secrets", buildTabs());
    }

    private static List<BaseTab> buildTabs() {
        List<BaseTab> tabs = new ArrayList<>();
        tabs.add(new SecretAuraTab());
        tabs.add(new FullBlockTab());
        tabs.add(new LeftClickSecretsTab());
        return tabs;
    }
}
