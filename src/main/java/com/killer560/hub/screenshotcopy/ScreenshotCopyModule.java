package com.killer560.hub.screenshotcopy;

import com.killer560.hub.gui.tab.ScreenshotCopyTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ScreenshotCopyModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("screenshotcopy", "interface/screenshotcopy");
        ctx.menuFile();
        ctx.searchCommand("k560screenshot", "ScreenshotCopyTab");
        ctx.card("Chat", ScreenshotCopyTab::new);
        ctx.config(ScreenshotCopyConfig::load);
        ScreenshotCopyFeature.register();
    }
}
