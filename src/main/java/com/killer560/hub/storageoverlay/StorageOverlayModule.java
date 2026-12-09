package com.killer560.hub.storageoverlay;

import com.killer560.hub.gui.tab.StorageOverlayTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Storage Overlay's registration point: the grid, its HUD element, its card and texts, and its answers to the inventory library. */
public final class StorageOverlayModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        StoragePages.register();
        StoragePages.overlay(new StoragePages.Overlay() {
            @Override
            public void highlightItem(String key, int contentIndex, long durationMs) {
                StorageOverlayFeature.highlightItem(key, contentIndex, durationMs);
            }

            @Override
            public void setFocus(String key) {
                StorageOverlayFeature.setFocus(key);
            }

            @Override
            public int[] dumpSlot(Object screen) {
                return StorageOverlayFeature.dumpSlot(screen);
            }

            @Override
            public int[] takeSlot(Object screen) {
                return StorageOverlayFeature.takeSlot(screen);
            }
        });
        StorageOverlayFeature.register();
        ctx.card("HUD", StorageOverlayTab::new);
    }
}
