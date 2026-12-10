package com.killer560.hub.gui.tab;

import java.util.List;

/** The General folder: what is left of it. */
public class GeneralTab extends FolderTab {

    public GeneralTab() {
        super("General", List.of(
                // Replaces game sounds no one feature owns, so it is a Misc card of its own.
                new SoundEffectsTab()
        ));
    }
}
