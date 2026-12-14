package com.killer560.hub.inventorytheme;

import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.PanelTheme;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The Inventory Theme's Customize screen, opened from the Customize row the tab shows while its Theme is Custom. It
 * holds everything the Custom look is made of: the Base colors (Amber, Dark or Light), and the slot and accent
 * colors, each following the Base or a picked color. Every change is saved at once and drawn in the next inventory.
 */
public final class InventoryCustomizeScreen extends Screen implements MenuThemedScreen {

    private final Screen parent;
    private int[] themedBounds = new int[4];

    public InventoryCustomizeScreen(Screen parent) {
        super(Component.literal("Customize Inventory Theme"));
        this.parent = parent;
    }

    @Override
    public int[] themedPanelBounds() {
        return themedBounds.clone();
    }

    @Override
    protected void init() {
        InventoryThemeConfig cfg = InventoryThemeConfig.getInstance();
        int width = 220;
        int x = this.width / 2 - width / 2;
        int y = this.height / 2 - 70;

        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.cycling(baseText(cfg), (btn, dir) -> {
                    cfg.setTheme(SettingsButtonWidget.step(cfg.getTheme(), dir));
                    cfg.save();
                    this.rebuildWidgets();
                }).bounds(x, y, width, 20).build(), "The color theme your inventory and chest screens are drawn in. Left click forward, right click back."));
        y += 26;

        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.cycling(slotModeText(cfg), (btn, dir) -> {
                    cfg.setUseCustomSlotColor(!cfg.isUseCustomSlotColor());
                    cfg.save();
                    this.rebuildWidgets();
                }).bounds(x, y, width, 20).build(), "Base: item slots take the theme's color. Custom: they take the Slot Color you pick below."));
        y += 24;
        if (cfg.isUseCustomSlotColor()) {
            this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(ColorSwatch.label("Slot Color", cfg.getSlotColor()), btn ->
                            McCompat.setScreen(Minecraft.getInstance(), new ColorPickerScreen(this, "Slot Color",
                                    cfg.getSlotColor(), cfg.getTheme().invSlotBg, argb -> {
                                cfg.setCustomSlotColor(argb);
                                cfg.save();
                            }))).bounds(x, y, width, 20).build(), "Color of the item slots. Click to open the color picker."));
            y += 24;
        }

        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.cycling(accentModeText(cfg), (btn, dir) -> {
                    cfg.setUseCustomAccent(!cfg.isUseCustomAccent());
                    cfg.save();
                    this.rebuildWidgets();
                }).bounds(x, y, width, 20).build(), "Base: borders and highlights take the theme's accent. Custom: they take the Accent Color you pick below."));
        y += 24;
        if (cfg.isUseCustomAccent()) {
            this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(ColorSwatch.label("Accent Color", cfg.getAccentColor()), btn ->
                            McCompat.setScreen(Minecraft.getInstance(), new ColorPickerScreen(this, "Accent Color",
                                    cfg.getAccentColor(), cfg.getTheme().invAccent, argb -> {
                                cfg.setCustomAccentColor(argb);
                                cfg.save();
                            }))).bounds(x, y, width, 20).build(), "Color of the screen's borders and highlights. Click to open the color picker."));
            y += 24;
        }

        y += 8;
        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Done"), btn -> onClose())
                .bounds(x, y, width, 20).build(), "Closes this screen and goes back to the menu. Changes are already saved."));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        int px = this.width / 2 - 130;
        int py = this.height / 2 - 104;
        themedBounds = new int[]{px, py, 260, 214};
        ScreenChrome.frame(graphics, px, py, 260, 214);
        ScreenChrome.headerBar(graphics, px, py, 260);
        ScreenChrome.titleCentred(graphics, "Customize Inventory Theme", this.width / 2, py + 10, false);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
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
