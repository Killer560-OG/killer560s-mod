package com.killer560.hub.splittimers;

import com.killer560.hub.gui.tab.SplitTimersTab;
import com.killer560.hub.gui.tab.TerminalTimersTab;
import com.killer560.hub.gui.tab.WatcherHelperTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Split Timers (with Blood Rush splits and Melody Lost), Terminal Timers and Watcher Helper. */
public final class SplitTimersModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", SplitTimersTab::new);
        ctx.card("Dungeons", TerminalTimersTab::new);
        ctx.card("Dungeons", WatcherHelperTab::new);
        ctx.config(BloodRushSplitsConfig::load);
        ctx.config(SplitTimersConfig::load);
        ctx.config(TerminalTimersConfig::load);
        ctx.config(WatcherHelperConfig::load);
        SplitTimersFeature.register();
        HudElementRegistry.register(new SplitTimersFeature.SplitTimersHudElement());
        BloodRushSplits.register();
        HudElementRegistry.register(new BloodRushSplits.Hud());
        TerminalTimersFeature.register();
        MelodyLost.register();
        HudElementRegistry.register(MelodyLost.HUD);
        WatcherHelper.register();
    }
}
