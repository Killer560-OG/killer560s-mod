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
                // Armor HUD.
                new ArmorHudTab(),
                new InventoryHudTab(),
                new InventorySearchTab(),
                new AutoReclaimTab(),
                new InventoryThemeTab(),
                // Hide Potion Effects: its own card, beside Inventory Theme.
                new HidePotionEffectsTab(),
                new StorageSearchTab(),
                new SlotBindsTab(),
                new SlotTextTab(),
                new CompactorPreviewTab(),
                new AccessoryAdvisorTab(),
                new ItemAlertsTab(),
                new ChestValueTab(),
                new CraftCostTab(),
                // Gyrokinetic Wand Overlay: the gyro ring.
                new GyroOverlayTab(),
                new LoadoutKeybindsTab(),
                new PetWheelTab(),
                new ItemProtectTab(),
                new HarpHelperTab(),
                // Armor Recolor is Custom Items in the Cosmetics category.
                new EnchantColorsTab(),
                new MissingEnchantsTab(),
                new PriceTooltipTab(),
                new TooltipScrollTab(),
                new RevertMasterStarsTab(),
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
        if (com.killer560.hub.gardenplotmenu.GardenPlotMenu.AVAILABLE) {
            tabs.add(new GardenPlotMenuTab()); // Remove for 2.0, restore after (state file garden-plot-menu-1126)
        }
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Container-click and coin-spending automation: cheat build only.
            tabs.add(new InventorySorterTab());
            tabs.add(new AutoSellTab());
            tabs.add(new AutoAnvilTab());
            tabs.add(new AutoHarpTab());
            tabs.add(new AutoGfsTab());
            tabs.add(new BazaarFlipTab());
        }
        return tabs;
    }
}
