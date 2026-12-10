package com.killer560.hub.imagepreview;

import com.killer560.hub.gui.tab.ImagePreviewTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ImagePreviewModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("imagepreview", "social/imagepreview");
        ctx.menuFile();
        ctx.card("Chat", ImagePreviewTab::new);
        ctx.config(ImagePreviewConfig::load);
        ImagePreviewFeature.register();
    }
}
