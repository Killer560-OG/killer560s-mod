package com.killer560.hub.denicker;

import com.killer560.hub.gui.tab.DenickerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Denicker's registration point: its feature, config reload, menu card, command and texts. */
public final class DenickerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("denicker", "interface/denicker");
        DenickerFeature.register();
        ctx.config(DenickerConfig::load);
        ctx.card("Misc", DenickerTab::new);
        ctx.searchCommand("denick", "DenickerTab");
        ctx.blurb("DenickerTab", "Spots nicked players, guesses who.");
        ctx.searchAlias("nick", "denicker");
        ctx.searchAlias("denick", "denicker");
        ctx.searchAlias("nicked", "denicker");
        ctx.searchAlias("real name", "denicker");
        ctx.searchAlias("nick detector", "denicker");
        ctx.tooltip("denicker", "Tells you in chat when a player around you is nicked, and when your party list or their skin points to who they really are. It only reads what the server already sends and public Mojang profiles; a name is shown only when the signals agree, and unknown is a valid answer. /denick lists the findings, /denick <nick> looks again.");
        ctx.tooltip("tag nicked players", "On: a nicked player's name tag reads [Nicked], or the guessed real name in brackets (with a question mark when it is only a likely guess).");
    }
}
