package com.killer560.hub.clicktranslate;

import com.killer560.hub.gui.tab.ClickTranslateTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ClickTranslateModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("clicktranslate", "social/translate");
        ctx.menuFile();
        ctx.card("Chat", ClickTranslateTab::new);
        ctx.config(ClickTranslateConfig::load);
    }
}
