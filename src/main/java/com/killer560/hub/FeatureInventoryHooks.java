package com.killer560.hub;

import com.killer560.hub.storageoverlay.StoragePages;

/** Sets the inventory library's hooks from the features that answer them (docs/MODULES.md, "Inventory library"). */
final class FeatureInventoryHooks {

    private FeatureInventoryHooks() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("pricetooltip")) StoragePages.itemTooltip = (graphics, font, stack, x, y) ->
                com.killer560.hub.pricetooltip.PriceTooltipFeature.drawItemTooltip(graphics, font, stack, x, y);
        if (com.killer560.hub.modules.Modules.installed("inventorysearch")) StoragePages.searchBarRect = screen -> com.killer560.hub.inventorysearch.InventorySearchFeature.reservedRect(screen);
    }
}
