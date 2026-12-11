package com.killer560.hub.teamledger;

import com.killer560.hub.gui.tab.TeammateLedgerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Teammate Ledger. */
public final class TeamLedgerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", TeammateLedgerTab::new);
        com.killer560.hub.teamledger.TeammateLedger.register();
    }
}
