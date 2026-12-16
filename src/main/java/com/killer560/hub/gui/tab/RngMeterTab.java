package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.rngmeter.RngMeterConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * RNG Meter settings only - the actual rankings show as an overlay on Hypixel's own in-game RNG
 * Meter menu (see RngMeterOverlay), not as a browsable menu here.
 */
public class RngMeterTab extends BaseTab {

    private static final String INTERVAL_LABEL = "Price Refresh Interval (minutes)";
    private com.killer560.hub.gui.CommitEditBox intervalField;

    public RngMeterTab() {
        super("RNG Meter Overlay");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(enabledText(), btn -> {
                    RngMeterConfig.getInstance().setEnabled(!RngMeterConfig.getInstance().isEnabled());
                    RngMeterConfig.getInstance().save();
                    btn.setMessage(enabledText());
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        y += 26;

        if (RngMeterConfig.getInstance().isEnabled() || isSearchScan()) {
            RngMeterConfig cfg = RngMeterConfig.getInstance();
            widgets.add(onOffButton("Highlight Best", cfg::isHighlightBest, cfg::setHighlightBest, cfg::save, null,
                    contentX, y, 220, 20));
            y += 26;
            widgets.add(swatchRow(contentX, y, 220, "Highlight Color", com.killer560.hub.rngmeter.RngMeterOverlay.highlightColor(),
                    RngMeterConfig.DEFAULT_HIGHLIGHT_COLOR, c -> {
                        cfg.setHighlightColor(c);
                        cfg.save();
                    }));
            y += 22;
            y = SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.RNG_BEST, contentX, y, 220);
        }

        widgets.add(SettingsButtonWidget.cycling(pricingModeText(), (btn, dir) -> {
                    RngMeterConfig.getInstance().setUseInstantBuyPrice(!RngMeterConfig.getInstance().isUseInstantBuyPrice());
                    RngMeterConfig.getInstance().save();
                    btn.setMessage(pricingModeText());
                }).bounds(contentX, y, 260, 20).build());
        y += 26;

        int boxX = boxLabel(widgets, INTERVAL_LABEL, contentX, y, 20);
        intervalField = new CommitEditBox(Minecraft.getInstance().font, boxX, y, 136, 20, Component.literal(INTERVAL_LABEL));
        intervalField.setMaxLength(3);
        intervalField.setValue(String.valueOf(RngMeterConfig.getInstance().getRefreshIntervalMinutes()));
        widgets.add(intervalField);

        CommitEditBox typed = intervalField;
        typed.appliesOnFinish(() -> {
            try {
                RngMeterConfig.getInstance().setRefreshIntervalMinutes(Integer.parseInt(typed.getValue()));
                RngMeterConfig.getInstance().save();
            } catch (NumberFormatException ignored) {
                typed.rejected();
            }
            typed.setValue(String.valueOf(RngMeterConfig.getInstance().getRefreshIntervalMinutes()));
        });
        y += 30;

        var prices = com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED;
        widgets.add(SettingsButtonWidget.builder(prices.isRefreshing() ? Component.literal("Refreshing...") : Component.literal("Refresh Now"), btn -> {
                    com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.refreshAsync();
                    requestRebuild.run();
                }).bounds(contentX, y, 140, 20).build());
        y += 26;

        String lastRefreshed = prices.getLastRefreshedAtMs() == 0 ? "never"
                : (System.currentTimeMillis() - prices.getLastRefreshedAtMs()) / 1000 + "s ago";
        String status = prices.isRefreshing()
                ? String.format("§7Scanning... Bazaar: %d prices, AH: %d prices so far (AH scans the whole "
                        + "auction house page by page, this can take a bit).", prices.getBazaarPriceCount(), prices.getAhPriceCount())
                : prices.getLastError() != null
                ? "§cLast refresh error: " + prices.getLastError()
                : String.format("§aLast refreshed %s. Bazaar: %d prices, AH: %d prices.",
                        lastRefreshed, prices.getBazaarPriceCount(), prices.getAhPriceCount());
        widgets.add(new StringWidget(contentX, y, contentWidth, 20, Component.literal(status),
                Minecraft.getInstance().font));

        dependents(widgets, requestRebuild, "RNG Meter Overlay Enabled", "*");
        return widgets;
    }

    private static Component enabledText() {
        return Component.literal("RNG Meter Overlay Enabled: " + (RngMeterConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component pricingModeText() {
        boolean buy = RngMeterConfig.getInstance().isUseInstantBuyPrice();
        return Component.literal("Bazaar Pricing: §b" + (buy ? "Instant Buy" : "Instant Sell"));
    }
}
