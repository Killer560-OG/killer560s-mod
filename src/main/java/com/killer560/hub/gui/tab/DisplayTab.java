package com.killer560.hub.gui.tab;

import java.util.List;

/** Display category: the client-side visual options plus Window Layout, each its own collapsible section. */
public class DisplayTab extends FolderTab {

    public DisplayTab() {
        super("Display", List.of(
                new DisplayOptionsTab(),
                new PackDisablerTab(),
                new FreelookTab(),
                new ZoomTab(),
                new WindowLayoutTab(),
                new ModsScreenTab(),
                new ItemRarityTab(),
                new MotionBlurTab(),
                new DarkModeTab(),
                new RealTimeTab(),
                new ShortsTab()
        ));
    }
}
