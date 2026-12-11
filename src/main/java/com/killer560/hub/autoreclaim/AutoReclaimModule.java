package com.killer560.hub.autoreclaim;

import com.killer560.hub.gui.tab.AutoReclaimTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.storageoverlay.StoragePages;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/** Auto Reclaim, with its marks in Storage Overlay's grid. */
public final class AutoReclaimModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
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
            public int panelColor() {
                return AutoReclaimFeature.panelColor();
            }
        };
    }
}
