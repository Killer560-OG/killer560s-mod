package com.killer560.hub.inventorytheme;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.PanelTheme;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.killer560.hub.gui.tab.BaseTab;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.List;

import java.util.function.IntConsumer;

/**
 * The Inventory Theme's Customize screen, opened from the Customize row the tab shows while its Theme is Custom. It
 * holds everything the Custom look is made of: the Base colors (Amber, Dark or Light), and the slot and accent
 * colors, each following the Base or a picked color. Every change is saved at once and drawn in the next inventory.
 */
public final class InventoryCustomizeScreen extends WindowScreen {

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
        rows((button, tip, y) -> add(button, tip, left, y, inner), top, CONTROL_H + GAP, this::rebuildWidgets);
    }

    /** The Custom look's rows on the Inventory Theme card; returns the y under them. */
    public static int rows(List<AbstractWidget> out, int x, int y, int width, Runnable rebuild) {
        return rows((button, tip, rowY) -> out.add(button.bounds(x, rowY, width, 20).build()), y, 24, rebuild);
    }

    private interface Row {
        void add(SettingsButtonWidget.Builder button, String tip, int y);
    }

    private static int rows(Row out, int y, int step, Runnable rebuild) {
        InventoryThemeConfig cfg = InventoryThemeConfig.getInstance();
        boolean search = BaseTab.isSearchScan();
        out.add(cycle(cfg, baseText(cfg), dir -> cfg.setTheme(SettingsButtonWidget.step(cfg.getTheme(), dir)), rebuild),
                "The color theme your inventory and chest screens are drawn in. Left click forward, right click back.", y);
        y += step;
        out.add(cycle(cfg, slotModeText(cfg), dir -> cfg.setUseCustomSlotColor(!cfg.isUseCustomSlotColor()), rebuild),
                "Base: item slots take the theme's color. Custom: they take the Slot Color you pick below.", y);
        y += step;
        if (cfg.isUseCustomSlotColor() || search) {
            out.add(color(cfg, "Slot Color", cfg.getSlotColor(), cfg.getTheme().invSlotBg, cfg::setCustomSlotColor),
                    "Color of the item slots. Click to open the color picker.", y);
            y += step;
        }
        out.add(cycle(cfg, accentModeText(cfg), dir -> cfg.setUseCustomAccent(!cfg.isUseCustomAccent()), rebuild),
                "Base: borders and highlights take the theme's accent. Custom: they take the Accent Color you pick below.", y);
        y += step;
        if (cfg.isUseCustomAccent() || search) {
            out.add(color(cfg, "Accent Color", cfg.getAccentColor(), cfg.getTheme().invAccent, cfg::setCustomAccentColor),
                    "Color of the screen's borders and highlights. Click to open the color picker.", y);
            y += step;
        }
        return y;
    }

    private static SettingsButtonWidget.Builder cycle(InventoryThemeConfig cfg, Component text, IntConsumer change, Runnable rebuild) {
        return SettingsButtonWidget.cycling(text, (btn, dir) -> {
            change.accept(dir);
            cfg.save();
            rebuild.run();
        });
    }

    private static SettingsButtonWidget.Builder color(InventoryThemeConfig cfg, String name, int now, int base, IntConsumer pick) {
        return SettingsButtonWidget.builder(ColorSwatch.label(name, now), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), name, now, base, argb -> {
                pick.accept(argb);
                cfg.save();
            }));
        });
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
