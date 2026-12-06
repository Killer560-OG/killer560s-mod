package com.killer560.hub.kickrejoin;

import com.killer560.hub.gui.tab.KickRejoinTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Kick Rejoin's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class KickRejoinModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        KickRejoinFeature.register();
        HudElementRegistry.register(KickRejoinFeature.HUD);
        ctx.config(KickRejoinConfig::load);
        ctx.card("Misc", KickRejoinTab::new);
        ctx.blurb("KickRejoinTab", "Rejoin wait after a kick.");
        ctx.tooltip("kick party message text", "The party line sent on a kick (at most 100 characters; color codes and line breaks are left out). Empty puts the default back.");
        ctx.tooltip("rejoin title", "Shows a 'Rejoin SkyBlock now!' title when the 60 second wait is over.");
        ctx.tooltip("kick party message", "Once per kick it sends /pl to see whether you are in a party (the reply is hidden from your chat), and only if you are, sends your text below to party chat. Off by default.");
        ctx.tooltip("rejoin sound", "Plays a ping when the 60 second wait is over.");
    }
}
