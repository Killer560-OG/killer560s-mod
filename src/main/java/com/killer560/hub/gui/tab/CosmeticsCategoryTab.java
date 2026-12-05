package com.killer560.hub.gui.tab;

import java.util.List;

/** The Cosmetics category: purely visual, client-side features (Player Cosmetics, Nickhider, Custom Items, Trail). The Ribbon
 *  Trail is a section of Player Cosmetics, not a card. */
public class CosmeticsCategoryTab extends FolderTab {

    public CosmeticsCategoryTab() {
        super("Cosmetics", List.of(
                new CosmeticsTab(),
                new HeldItemTab(),
                new ModTagTab(),
                new CustomItemsTab(),
                new HeldOutlineTab(),
                new HideArmorTab(),
                new NickhiderTab(),
                new TrailTab()
        ));
    }
}
