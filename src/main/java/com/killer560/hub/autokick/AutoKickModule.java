package com.killer560.hub.autokick;

import com.killer560.hub.gui.tab.AutoKickTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Kick and /autokick. Its per-floor hover texts come from the enum. */
public final class AutoKickModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", AutoKickTab::new);
        ctx.config(AutoKickConfig::load);
        for (AutoKickConfig.Floor f : AutoKickConfig.Floor.values()) {
            ctx.tooltip("auto kick/" + f.label().toLowerCase(java.util.Locale.ROOT), "The slowest time (S+ or S, per Judge By) on "
                    + f.label() + " a Party Finder joiner may have; slower, or none at all, is kicked.");
            ctx.tooltip("auto kick/" + f.name().toLowerCase(java.util.Locale.ROOT), "Whether Auto Kick judges joiners on "
                    + f.label() + " at all. OFF: nobody is ever kicked for that floor. ON: the slider's time is used.");
        }
        AutoKickFeature.register();
        AutoKickCommands.register();
    }
}
