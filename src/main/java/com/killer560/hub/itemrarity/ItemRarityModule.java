package com.killer560.hub.itemrarity;

import com.killer560.hub.gui.tab.ItemRarityTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Item Rarity Backgrounds: the card and the slot mixin; the rarity reader stays shared. */
public final class ItemRarityModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ItemRarityTab::new);
        ItemRarityFeature.register();
    }
}
