package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;

/** Folder tab grouping active gameplay-assist features. */
public class HelpersTab extends FolderTab {

    public HelpersTab() {
        super("Helpers", buildTabs());
    }

    private static List<BaseTab> buildTabs() {
        List<BaseTab> tabs = new ArrayList<>(List.of(
                new ExperimentsTab(),
                new ProfitTrackerTab(),
                new PathfindingTab(),
                new FingerprintScrambleTab()
        ));
        // The autonomous Experimentation Table macro: cheat build only, so FolderTab draws its accordion header red
        // (AutoExperimentsTab#isCheatOnly). The legit build has no such section.
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            tabs.add(new AutoExperimentsTab());
                // The Fairy Souls walker sits beside Fairy Souls.
            tabs.add(new AutoFairySoulsTab());
            tabs.add(new InventoryWalkTab());
        }
        return tabs;
    }
}
