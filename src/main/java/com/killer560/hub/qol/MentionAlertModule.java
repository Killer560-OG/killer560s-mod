package com.killer560.hub.qol;

import com.killer560.hub.gui.tab.MentionAlertTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class MentionAlertModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Chat", MentionAlertTab::new);
        ctx.config(MentionAlertConfig::load);
        MentionAlertFeature.register();
    }
}
