package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.PanelTheme;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.storageoverlay.StorageOverlayConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Storage Overlay settings: the main on/off toggle, the Amber/Dark/Light theme, and a scale slider that resizes the
 *  grid and the relocated Inventory panel together without moving their anchors (grid pinned near the top, Inventory
 *  panel at the bottom, both horizontally centered). The grid's position is the shared HUD editor's. Renaming a storage
 *  is done inline in the grid (double-click its title), so this tab has no renaming UI. */
public class StorageOverlayTab extends BaseTab {

    public StorageOverlayTab() {
        super("Storage Overlay");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(enabledText(), btn -> {
                    StorageOverlayConfig cfg = StorageOverlayConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(enabledText());
                }).bounds(contentX, y, 220, 20).build());
        y += 24;

        // Amber -> Dark -> Light; Amber is the old Dark look.
        widgets.add(SettingsButtonWidget.cycling(themeText(), (btn, dir) -> {
                    StorageOverlayConfig cfg = StorageOverlayConfig.getInstance();
                    // Menu Theme -> Amber -> Dark -> Light -> Menu Theme
                    int i = SettingsButtonWidget.step(cfg.isFollowMenu() ? 0 : cfg.getTheme().ordinal() + 1, dir,
                            PanelTheme.values().length + 1);
                    cfg.setFollowMenu(i == 0);
                    if (i > 0) {
                        cfg.setTheme(PanelTheme.values()[i - 1]);
                    }
                    cfg.save();
                    btn.setMessage(themeText());
                }).bounds(contentX, y, 220, 20).build());
        y += 24;

        // Menu Theme: Default keeps the Overlay Theme above; anything else draws in the mod menu's colors.
        widgets.add(com.killer560.hub.gui.OverlayThemes.button(com.killer560.hub.gui.OverlayThemes.STORAGE_OVERLAY,
                contentX, y, 220, 20));
        y += 26;

        double scaleNormalized = (StorageOverlayConfig.getInstance().getScale() - StorageOverlayConfig.MIN_SCALE)
                / (StorageOverlayConfig.MAX_SCALE - StorageOverlayConfig.MIN_SCALE);
        widgets.add(new ThemedSliderButton(contentX, y, 220, 20, scaleText(), scaleNormalized) {
            @Override
            protected void updateMessage() {
                setMessage(scaleText());
            }

            @Override
            protected void applyValue() {
                StorageOverlayConfig c = StorageOverlayConfig.getInstance();
                float newScale = (float) (StorageOverlayConfig.MIN_SCALE
                        + this.value * (StorageOverlayConfig.MAX_SCALE - StorageOverlayConfig.MIN_SCALE));
                c.setScale(newScale);
                saveOnRelease(() -> c.save());
            }
        });
        y += 26;

        // Columns 1-5: snaps to whole columns (as ExperimentsTab's sliders); the grid stays centered for any count/scale (StorageOverlayFeature's defaultX()).
        int columnRange = StorageOverlayConfig.MAX_COLUMNS - StorageOverlayConfig.MIN_COLUMNS;
        double columnsNormalized = (StorageOverlayConfig.getInstance().getColumns() - StorageOverlayConfig.MIN_COLUMNS)
                / (double) columnRange;
        widgets.add(new ThemedSliderButton(contentX, y, 220, 20, columnsText(), columnsNormalized) {
            @Override
            protected void updateMessage() {
                setMessage(columnsText());
            }

            @Override
            protected void applyValue() {
                StorageOverlayConfig c = StorageOverlayConfig.getInstance();
                int snapped = StorageOverlayConfig.MIN_COLUMNS + (int) Math.round(this.value * columnRange);
                c.setColumns(snapped);
                saveOnRelease(() -> c.save());
                this.value = (snapped - StorageOverlayConfig.MIN_COLUMNS) / (double) columnRange;
            }
        });
        dependents(widgets, requestRebuild, "Storage Overlay Enabled", com.killer560.hub.storageoverlay.StorageOverlayConfig.getInstance().isEnabled(), "*");
        return widgets;
    }

    private static Component enabledText() {
        return Component.literal("Storage Overlay Enabled: "
                + (StorageOverlayConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component themeText() {
        if (StorageOverlayConfig.getInstance().isFollowMenu()) {
            return Component.literal("Overlay Theme: §6Menu Theme");
        }
        PanelTheme theme = StorageOverlayConfig.getInstance().getTheme();
        String colour = theme == PanelTheme.AMBER ? "§6" : theme == PanelTheme.DARK ? "§8" : "§f";
        return Component.literal("Overlay Theme: " + colour + theme.label);
    }

    private static Component scaleText() {
        return Component.literal(String.format("Scale: %.0f%%", StorageOverlayConfig.getInstance().getScale() * 100));
    }

    private static Component columnsText() {
        return Component.literal("Columns: " + StorageOverlayConfig.getInstance().getColumns());
    }
}
