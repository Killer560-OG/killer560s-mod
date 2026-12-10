package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;

/** The Items category: the README's "Items, Inventory & Trading" features, plus a cheat block. */
public class ItemsTab extends FolderTab {

    public ItemsTab() {
        super("Items", buildTabs());
    }

    private static List<BaseTab> buildTabs() {
        List<BaseTab> tabs = new ArrayList<>(List.of(
                new InventorySearchTab(),
                new AutoReclaimTab(),
                new InventoryThemeTab(),
                new StorageSearchTab(),
                new SlotBindsTab(),
                new AccessoryAdvisorTab(),
                new LoadoutKeybindsTab(),
                new PetWheelTab(),
                new ItemProtectTab(),
                new HarpHelperTab(),
                // Armor Recolor is Custom Items in the Cosmetics category.
                new EnchantColorsTab(),
                new PriceTooltipTab(),
                new ReforgeHelperTab(),
                new ItemBrowserTab(),
                new AuctionHouseTab(),
                new BazaarTab(),
                // Bazaar Order Helper: the order colors in Manage Orders.
                new BazaarOrderHelperTab(),
                new BazaarAdvisorTab(),
                new AhFlipperTab(),
                new AhPriceButtonsTab(),
                new WikiLookupTab()
        ));
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Container-click and coin-spending automation: cheat build only.
            tabs.add(new InventorySorterTab());
            tabs.add(new AutoSellTab());
            tabs.add(new AutoHarpTab());
            tabs.add(new BazaarFlipTab());
        }
        return tabs;
    }
}
