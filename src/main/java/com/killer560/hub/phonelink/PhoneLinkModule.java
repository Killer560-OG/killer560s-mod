package com.killer560.hub.phonelink;

import com.killer560.hub.gui.tab.PhoneAppTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Phone App. */
public final class PhoneLinkModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("phonelink", "system/phonelink");
        ctx.card("Misc", PhoneAppTab::new);
        ctx.config(PhoneConfig::load);
        for (String typed : new String[]{"iphone", "mobile", "mobile app", "remote control", "pair a phone"}) {
            ctx.searchAlias(typed, "phone app");
        }
        PhoneApp.register();
    }
}
