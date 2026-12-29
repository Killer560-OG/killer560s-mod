package com.killer560.hub.inventorytheme;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.PanelTheme;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;

/**
 * The Inventory Theme's Customize screen, opened from the Customize row the tab shows while its Theme is Custom. It
 * holds everything the Custom look is made of: the Base colors (Amber, Dark or Light), and the slot and accent
 * colors, each following the Base or a picked color. Every change is saved at once and drawn in the next inventory.
 */
public final class InventoryCustomizeScreen extends WindowScreen {

    /** Top of the next row while the window is built. */
    private int y;

    public InventoryCustomizeScreen(Screen parent) {
        super("Customize Inventory Theme", parent, 280, 0);
    }

    @Override
    protected void fit() {
        InventoryThemeConfig cfg = InventoryThemeConfig.getInstance();
        int rows = 3 + (cfg.isUseCustomSlotColor() ? 1 : 0) + (cfg.isUseCustomAccent() ? 1 : 0);
        maxH = CONTENT_Y + rows * (CONTROL_H + GAP) - GAP + PAD;
    }

    @Override
    protected void build() {
        InventoryThemeConfig cfg = InventoryThemeConfig.getInstance();
        y = top;
        step(cfg, baseText(cfg), "The color theme your inventory and chest screens are drawn in. Left click forward, right click back.",
                dir -> cfg.setTheme(SettingsButtonWidget.step(cfg.getTheme(), dir)));
        step(cfg, slotModeText(cfg), "Base: item slots take the theme's color. Custom: they take the Slot Color you pick below.",
                dir -> cfg.setUseCustomSlotColor(!cfg.isUseCustomSlotColor()));
        if (cfg.isUseCustomSlotColor()) {
            color(cfg, "Slot Color", cfg.getSlotColor(), cfg.getTheme().invSlotBg, "Color of the item slots. Click to open the color picker.",
                    cfg::setCustomSlotColor);
        }
        step(cfg, accentModeText(cfg), "Base: borders and highlights take the theme's accent. Custom: they take the Accent Color you pick below.",
                dir -> cfg.setUseCustomAccent(!cfg.isUseCustomAccent()));
        if (cfg.isUseCustomAccent()) {
            color(cfg, "Accent Color", cfg.getAccentColor(), cfg.getTheme().invAccent,
                    "Color of the screen's borders and highlights. Click to open the color picker.", cfg::setCustomAccentColor);
        }
    }

    private void step(InventoryThemeConfig cfg, Component text, String tip, IntConsumer change) {
        add(SettingsButtonWidget.cycling(text, (btn, dir) -> {
            change.accept(dir);
            cfg.save();
            rebuildWidgets();
        }), tip, left, y, inner);
        y += CONTROL_H + GAP;
    }

    private void color(InventoryThemeConfig cfg, String name, int now, int base, String tip, IntConsumer pick) {
        add(SettingsButtonWidget.builder(ColorSwatch.label(name, now), btn ->
                McCompat.setScreen(this.minecraft, new ColorPickerScreen(this, name, now, base, argb -> {
                    pick.accept(argb);
                    cfg.save();
                }))), tip, left, y, inner);
        y += CONTROL_H + GAP;
    }

    private static Component baseText(InventoryThemeConfig cfg) {
        PanelTheme theme = cfg.getTheme();
        String colour = theme == PanelTheme.AMBER ? "§6" : theme == PanelTheme.DARK ? "§8" : "§f";
        return Component.literal("Base: " + colour + theme.label);
    }

    private static Component slotModeText(InventoryThemeConfig cfg) {
        // Not "Slot Color:" - that is the picker's key below (the tooltip key is the label cut at the first ':').
        return Component.literal("Slot Color Source: " + (cfg.isUseCustomSlotColor() ? "Custom" : "Base"));
    }

    private static Component accentModeText(InventoryThemeConfig cfg) {
        // Deliberately NOT prefixed "Accent Color:" - the swatch button uses that exact key.
        return Component.literal("Accent Source: " + (cfg.isUseCustomAccent() ? "Custom" : "Base"));
    }
}
