package com.killer560.hub.gui.tab;

import com.killer560.hub.croesus.CroesusConfig;
import com.killer560.hub.croesus.CroesusProfitLog;
import com.killer560.hub.croesus.CroesusTrackerScreen;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Croesus (legit): the Chest Profit overlay, Price Mode and the Croesus Profit Logger - see
 *  {@link com.killer560.hub.croesus.ChestProfitFeature}, {@link CroesusProfitLog}. Auto Croesus has its own cheat-only tab
 *  ({@link AutoCroesusTab}) on the same {@link CroesusConfig}. Totals live in {@code /croesus} ({@link CroesusTrackerScreen}). */
public class CroesusTab extends BaseTab {

    private static final int GAP = 8;

    public CroesusTab() {
        super("Croesus");
    }

    /** ON while any of Chest Profit, the Profit Logger and Hide Opened Runs is on, OFF only when all are (separate features). */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Chest Profit", "Croesus Profit Logger", "Hide Opened Runs", "Reroll Protection",
                "Kismet Count", "Reroll Advice", "Croesus Chests HUD");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        CroesusConfig cfg = CroesusConfig.getInstance();
        int y = contentY;
        int half = (contentWidth - GAP) / 2;

        widgets.add(onOffButton("Chest Profit", cfg::isChestProfitEnabled, cfg::setChestProfitEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 22;
        if (cfg.isChestProfitEnabled() || isSearchScan()) {
            widgets.add(onOffButton("Include Essence", cfg::isIncludeEssence, cfg::setIncludeEssence, cfg::save,
                    null, contentX, y, half, 18));
            widgets.add(onOffButton("Highlight Free Chest", cfg::isHighlightFreeChest, cfg::setHighlightFreeChest,
                    cfg::save, requestRebuild, contentX + half + GAP, y, half, 18));
            y += 20;
            widgets.add(onOffButton("Highlight Runs", cfg::isHighlightRuns, cfg::setHighlightRuns, cfg::save,
                    requestRebuild, contentX, y, half, 18));
            widgets.add(onOffButton("Highlight Key Chest", cfg::isHighlightKeyChest, cfg::setHighlightKeyChest,
                    cfg::save, requestRebuild, contentX + half + GAP, y, half, 18));
            y += 20;
            y = SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.CROESUS_CHEST, contentX, y, contentWidth);
            if (cfg.isHighlightFreeChest() || cfg.isHighlightKeyChest() || isSearchScan()) {
                widgets.add(colorButton("Free Chest Color", cfg.getChestFreeColor(),
                        CroesusConfig.DEFAULT_CHEST_FREE_COLOR, rgb -> cfg.setChestFreeColor(rgb), contentX, y, half));
                widgets.add(colorButton("Key Chest Color", cfg.getChestKeyColor(),
                        CroesusConfig.DEFAULT_CHEST_KEY_COLOR, rgb -> cfg.setChestKeyColor(rgb),
                        contentX + half + GAP, y, half));
                y += 20;
            }
            if (cfg.isHighlightRuns() || isSearchScan()) {
                widgets.add(colorButton("Unclaimed Run Color", cfg.getRunUnclaimedColor(),
                        CroesusConfig.DEFAULT_RUN_UNCLAIMED_COLOR, rgb -> cfg.setRunUnclaimedColor(rgb), contentX, y, half));
                widgets.add(colorButton("Needs Key Color", cfg.getRunKeyColor(),
                        CroesusConfig.DEFAULT_RUN_KEY_COLOR, rgb -> cfg.setRunKeyColor(rgb),
                        contentX + half + GAP, y, half));
                y += 20;
                widgets.add(colorButton("Opened Run Color", cfg.getRunOpenedColor(),
                        CroesusConfig.DEFAULT_RUN_OPENED_COLOR, rgb -> cfg.setRunOpenedColor(rgb), contentX, y, half));
                widgets.add(colorButton("Key Used Color", cfg.getRunClaimedColor(),
                        CroesusConfig.DEFAULT_RUN_CLAIMED_COLOR, rgb -> cfg.setRunClaimedColor(rgb),
                        contentX + half + GAP, y, half));
                y += 20;
                widgets.add(colorButton("Not Looked At Color", cfg.getRunUnknownColor(),
                        CroesusConfig.DEFAULT_RUN_UNKNOWN_COLOR, rgb -> cfg.setRunUnknownColor(rgb), contentX, y, half));
                widgets.add(onOffButton("Color Legend", cfg::isShowRunLegend, cfg::setShowRunLegend, cfg::save,
                        null, contentX + half + GAP, y, half, 18));
                y += 20;
            }
            y += 6;
        }

        // Hide Opened Runs: its own row, outside Chest Profit; it hides claimed runs whether or not the values are shown.
        widgets.add(onOffButton("Hide Opened Runs", cfg::isHideOpenedRuns, cfg::setHideOpenedRuns, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 24;

        // ---- Reroll Protection, Kismet Count, Croesus Chests HUD: each only drops his own click or shows a number, so legit ----
        widgets.add(onOffButton("Reroll Protection", cfg::isRerollProtectionRaw, cfg::setRerollProtection, cfg::save, requestRebuild, contentX, y, contentWidth, 18));
        y += 20;
        if (cfg.isRerollProtectionRaw() || isSearchScan()) {
            widgets.add(new com.killer560.hub.gui.ThemedSliderButton(contentX, y, contentWidth, 18, protectAboveText(),
                    cfg.getRerollProtectAboveK() / (double) CroesusConfig.MAX_MIN_PROFIT_K) {
                @Override
                protected void updateMessage() {
                    setMessage(protectAboveText());
                }

                @Override
                protected void applyValue() {
                    int k = (int) Math.round(this.value * CroesusConfig.MAX_MIN_PROFIT_K / 250.0) * 250;
                    CroesusConfig c = CroesusConfig.getInstance();
                    c.setRerollProtectAboveK(k);
                    saveOnRelease(() -> c.save());
                }
            });
            y += 20;
        }
        widgets.add(onOffButton("Kismet Count", cfg::isKismetCountRaw, cfg::setKismetCount, cfg::save, null, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Reroll Advice", cfg::isRerollAdviceRaw, cfg::setRerollAdvice, cfg::save, null, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Croesus Chests HUD", cfg::isChestCountHudRaw, cfg::setChestCountHud, cfg::save, requestRebuild, contentX, y, contentWidth, 18));
        y += 20;
        if (cfg.isChestCountHudRaw() || isSearchScan()) {
            widgets.add(new com.killer560.hub.gui.ThemedSliderButton(contentX, y, contentWidth, 18, warnAtText(),
                    (cfg.getChestWarnAt() - 1) / (double) (CroesusConfig.MAX_CHEST_WARN_AT - 1)) {
                @Override
                protected void updateMessage() {
                    setMessage(warnAtText());
                }

                @Override
                protected void applyValue() {
                    CroesusConfig c = CroesusConfig.getInstance();
                    c.setChestWarnAt(1 + (int) Math.round(this.value * (CroesusConfig.MAX_CHEST_WARN_AT - 1)));
                    saveOnRelease(() -> c.save());
                }
            });
            y = hudTextRows(widgets, com.killer560.hub.croesus.CroesusExtras.ChestCountHudElement.ID, "", true, contentX, contentWidth);
        }
        y += 4;

        // Price Mode: how every Croesus value is priced (overlay, logger, Auto Croesus). Left click steps forward, right click back.
        widgets.add(SettingsButtonWidget.cycleEnum(() -> priceModeText(cfg), cfg::getPriceMode, cfg::setPriceMode, cfg::save).bounds(contentX, y, contentWidth, 18).build());
        y += 24;

        // ---- Theme: ONE for all of Croesus - the chest profit panel, the Start button and the /croesus tracker (ScreenThemes.section) ----
        widgets.add(com.killer560.hub.gui.ScreenThemes.button("croesus", contentX, y, contentWidth, 18));
        y += 24;

        widgets.add(onOffButton("Croesus Profit Logger", cfg::isLoggerEnabled, cfg::setLoggerEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 22;
        if (cfg.isLoggerEnabled() || isSearchScan()) {
            widgets.add(onOffButton("Chat Summary", cfg::isLoggerChatSummary, cfg::setLoggerChatSummary, cfg::save,
                    null, contentX, y, half, 18));
            widgets.add(SettingsButtonWidget.builder(Component.literal("Open Profit Tracker"), btn -> {
                        Minecraft client = Minecraft.getInstance();
                        client.setScreenAndShow(new CroesusTrackerScreen(McCompat.screen(client)));
                    }).bounds(contentX + half + GAP, y, half, 18).build());
            y += 20;
            // Shared by every profit tracker: whose profit, and whether mod profiles share it.
            y = com.killer560.hub.gui.profit.ProfitScopeBar.settingsRows(widgets, contentX, y, contentWidth);
        }

        return widgets;
    }

    private static AbstractWidget colorButton(String label, int rgb, int defaultRgb,
                                               java.util.function.IntConsumer set, int x, int y, int w) {
        return SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label(label, 0xFF000000 | rgb), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new com.killer560.hub.gui.ColorPickerScreen(McCompat.screen(client), label,
                            0xFF000000 | rgb, 0xFF000000 | defaultRgb, argb -> {
                        set.accept(argb & 0xFFFFFF);
                        CroesusConfig.getInstance().save();
                    }));
                }).bounds(x, y, w, 18).build();
    }

    private static Component protectAboveText() {
        return Component.literal("Protect Above: §6"
                + DungeonChestValuer.formatCoins(CroesusConfig.getInstance().getRerollProtectAboveK() * 1000L));
    }

    private static Component warnAtText() {
        return Component.literal("Chest Warning At: §6" + CroesusConfig.getInstance().getChestWarnAt() + "/60");
    }

    private static Component priceModeText(CroesusConfig cfg) {
        return Component.literal("Price Mode: §6" + cfg.getPriceMode().label);
    }
}
