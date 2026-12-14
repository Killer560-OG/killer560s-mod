package com.killer560.hub.autoreclaim;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoReclaimTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.storageoverlay.StoragePages;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/** Auto Reclaim, with its marks in Storage Overlay's grid. Cheat build only. */
public final class AutoReclaimModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ctx.menuFile();
        ctx.card("Items", AutoReclaimTab::new);
        ctx.config(AutoReclaimConfig::load);
        AutoReclaimFeature.register();
        StoragePages.gridMarks = new StoragePages.GridMarks() {
            @Override
            public boolean highlight(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y) {
                return AutoReclaimFeature.drawGridHighlight(graphics, stack, x, y);
            }

            @Override
            public boolean matches(ItemStack stack) {
                return AutoReclaimFeature.gridMatch(stack);
            }

            @Override
            public int panelColor() {
                return AutoReclaimFeature.panelColor();
            }
        };
    }
}
