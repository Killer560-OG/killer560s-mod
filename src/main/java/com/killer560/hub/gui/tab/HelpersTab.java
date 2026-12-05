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
                // How Lucky Are You: drops against the odds, beside the other trackers' settings.
                new LuckTab(),
                new WaypointRoutesTab(),
                new PathfindingTab(),
                new TrajectoriesTab(),
                new AbilityKeybindsTab(),
                new LegitGfsTab(),
                // The legit helper; Auto Chocolate Factory stays in the cheat block.
                new ChocolateFactoryTab(),
                // Ender Nodes (The End): in Misc, not Mining.
                new EnderNodesTab(),
                // The Kick Duration: the wait to rejoin SkyBlock after a kick.
                new KickRejoinTab(),
                new CalculatorTab(),
                new RemindersTab()
        ));
        // The autonomous Experimentation Table macro: cheat build only, so FolderTab draws its accordion header red
        // (AutoExperimentsTab#isCheatOnly). The legit build has no such section.
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            tabs.add(new AutoExperimentsTab());
                // The Fairy Souls walker sits beside Fairy Souls, and the Chocolate Factory clicker beside it.
            tabs.add(new AutoFairySoulsTab());
            tabs.add(new AutoChocolateFactoryTab());
            tabs.add(new InventoryWalkTab());
        }
        return tabs;
    }
}
