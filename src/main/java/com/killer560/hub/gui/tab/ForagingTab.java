package com.killer560.hub.gui.tab;

import java.util.List;
import java.util.function.Supplier;

/** The Foraging category's cards (the Foraging module registers each as a card of "Foraging"). */
public final class ForagingTab {

    private ForagingTab() {
    }

    public static List<Supplier<BaseTab>> cards() {
        return List.<Supplier<BaseTab>>of(AgathaContestOverlayTab::new, BeaconReadyAlertTab::new, BeaconTunerTab::new, BeeheemothHighlightTab::new,
                InvisibugHighlightTab::new, TreeGiftMessagesTab::new, SweepOptimalTab::new, SweepOverlayTab::new, TreeRegenTab::new);
    }
}
