package com.killer560.hub.sounddisabler;

import com.killer560.hub.gui.tab.SoundDisablerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Sound Disabler. Its per-sound hover texts come from the enum. */
public final class SoundDisablerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", SoundDisablerTab::new);
        ctx.config(SoundDisablerConfig::load);
        SoundDisabler.register();
        for (MutedSound s : MutedSound.values()) {
            ctx.tooltip("sound disabler/" + s.label.toLowerCase(java.util.Locale.ROOT) + " volume", "The volume of this row's sounds, 0% to 200% in steps of 5 (0% plays nothing, 100% is untouched). Shown only while Volume Sliders is on; the value is kept while it is off. Above 100% the sound plays as two copies, so 200% is about twice the amplitude, not more.");
        }
    }
}
