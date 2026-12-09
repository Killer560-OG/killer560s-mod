package com.killer560.hub;

import com.killer560.hub.storageoverlay.StoragePages;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/** Sets the inventory library's hooks from the features that answer them (docs/MODULES.md, "Inventory library"). */
final class LegacyInventoryHooks {

    private LegacyInventoryHooks() {
    }

    static void install() {
        StoragePages.itemTooltip = (graphics, font, stack, x, y) ->
                com.killer560.hub.pricetooltip.PriceTooltipFeature.drawItemTooltip(graphics, font, stack, x, y);
        StoragePages.searchBarRect = screen -> com.killer560.hub.inventorysearch.InventorySearchFeature.reservedRect(screen);
        StoragePages.gridMarks = new StoragePages.GridMarks() {
            @Override
            public boolean highlight(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y) {
                return com.killer560.hub.autoreclaim.AutoReclaimFeature.drawGridHighlight(graphics, stack, x, y);
            }

            @Override
            public int panelColor() {
                return com.killer560.hub.autoreclaim.AutoReclaimFeature.panelColor();
            }
        };
    }
}
