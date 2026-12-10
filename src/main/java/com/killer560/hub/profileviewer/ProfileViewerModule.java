package com.killer560.hub.profileviewer;

import com.killer560.hub.gui.tab.ProfileViewerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Profile Viewer (/pv). Its settings class is in lib-social. */
public final class ProfileViewerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Social", ProfileViewerTab::new);
        ProfileViewerFeature.register();
    }
}
