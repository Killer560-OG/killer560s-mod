package com.killer560.hub.clicksound;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Click Sounds and Sound Effects, registered at its old place in the boot (ModBoot). */
public final class ClickSoundModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.homeCard(10, com.killer560.hub.gui.tab.ClickSoundsTab::new);
        // Replaces game sounds no one feature owns, so it is a Misc card of its own.
        ctx.card("Misc", com.killer560.hub.gui.tab.SoundEffectsTab::new);
        com.killer560.hub.clicksound.ClickSounds.register();
    }
}
