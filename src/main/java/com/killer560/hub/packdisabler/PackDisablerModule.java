package com.killer560.hub.packdisabler;

import com.killer560.hub.gui.tab.PackDisablerTab;
import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.itembrowser.SkyblockItemStackFactory;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Pack Disabler's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class PackDisablerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        PackDisabler.register();
        SkyblockItemStackFactory.packsOff(() -> DetectedMods.isPackDisablerActive() || PackDisabler.isActive());
        ctx.config(PackDisablerConfig::load);
        ctx.card("Cosmetics", PackDisablerTab::new);
        ctx.blurb("PackDisablerTab", "Items without pack textures.");
        ctx.tooltip("pack disabler", "Draws SkyBlock items with their pre-resource-pack look. Off by default.");
    }
}
