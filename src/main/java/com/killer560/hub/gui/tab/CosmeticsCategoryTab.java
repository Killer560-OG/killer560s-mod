package com.killer560.hub.gui.tab;

import java.util.List;

/** The Cosmetics category: purely visual, client-side features (Mod User Tag; the rest are modules). */
public class CosmeticsCategoryTab extends FolderTab {

    public CosmeticsCategoryTab() {
        super("Cosmetics", List.of(
                new ModTagTab()
        ));
    }
}
