package com.killer560.hub.gui.tab;

import java.util.List;

/** The General category: a folder whose first section, {@link GeneralMainTab}, sits inline at the top, with Etherwarp Overlay below it as a dropdown. */
public class GeneralTab extends FolderTab {

    public GeneralTab() {
        super("General", List.of(
                new GeneralMainTab(),
                new EtherwarpOverlayTab(),
                // Visual-only camera glide on teleports, beside the other teleport visual.
                new SmoothTeleportTab(),
                new AutoSprintTab(),
                new CrosshairTab(),
                // Writes what the dungeon features log to a per-session file. Recorder only.
                new SessionRecorderTab(),
                // Replaces game sounds (arrow and attack hits, block hits, mob deaths, block breaks), none of which one feature owns,
                // so it is a Misc card of its own.
                new SoundEffectsTab(),
                // Mutes game sounds (Bonzo's Staff and others), a Misc card beside Sound Effects.
                new SoundDisablerTab(),
                // Picked Skyblock collections on the HUD.
                new CollectionTrackerTab()
        ));
        pinFirstSection();
    }
}
