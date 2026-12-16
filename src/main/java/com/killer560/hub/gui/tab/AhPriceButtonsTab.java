package com.killer560.hub.gui.tab;

import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.ahflip.AhPriceButtons;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** AH Price Buttons settings: the switch and the Undercut Copy LBIN takes off. */
public class AhPriceButtonsTab extends BaseTab {

    public AhPriceButtonsTab() {
        super("AH Price Buttons");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        int y = contentY;
        w.add(onOffButton("AH Price Buttons", cfg::isPriceButtonsEnabledRaw, cfg::setPriceButtonsEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 26;
        if (!cfg.isPriceButtonsEnabledRaw() && !isSearchScan()) {
            return w;
        }
        long[] stops = AhFlipConfig.COPIER_UNDERCUT_STEPS;
        w.add(stopSlider(contentX, y, contentWidth, () -> undercutText(cfg), stops.length,
                AhFlipConfig.stopIndex(stops, cfg.getCopierUndercut()), i -> cfg.setCopierUndercut(stops[i]), cfg::save));
        y += 24;
        // Auto copy: LBIN, Average and Estimated Value are exclusive (the config turns the others off); My Last Price stacks.
        for (AhPriceButtons.Kind k : AhPriceButtons.Kind.values()) {
            w.add(onOffButton("Auto " + k.label, () -> cfg.isAutoCopy(k), on -> cfg.setAutoCopy(k, on), cfg::save,
                    requestRebuild, contentX, y, contentWidth, 20));
            y += 26;
        }
        return w;
    }

    private static String undercutText(AhFlipConfig cfg) {
        long v = cfg.getCopierUndercut();
        return v <= 0 ? "Undercut: None (exact price)" : String.format(Locale.US, "Undercut: %,d coin%s", v, v == 1 ? "" : "s");
    }
}
