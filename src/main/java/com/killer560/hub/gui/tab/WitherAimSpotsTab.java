package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.f7spots.AimSpot;
import com.killer560.hub.f7spots.F7SpotsFeature;
import com.killer560.hub.f7spots.WitherAimSpotsConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.util.BoxStyles;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Wither Aim Spots: where to stand and aim at Storm and Goldor, with the player's own spots (see {@link F7SpotsFeature});
 *  the cheat build adds Storm Bow, a feature of its own, at the bottom. */
public class WitherAimSpotsTab extends BaseTab {

    public WitherAimSpotsTab() {
        super("Wither Aim Spots");
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return BuildVariant.CHEAT_FEATURES_ENABLED ? switchRows(built, "Wither Aim Spots", "Storm Bow") : super.masterToggles(built);
    }

    /** The card this one came out of. */
    @Override
    public List<String> searchExtraTexts() {
        return List.of("F7 Spots", "Aim Spots");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int y, int w, Runnable rebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        WitherAimSpotsConfig cfg = WitherAimSpotsConfig.getInstance();
        boolean closed = masterClosed(widgets, "Wither Aim Spots", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, rebuild, x, y, w);
        y += 24;
        if (!closed) {
            y = spotRows(widgets, cfg, x, y, w, rebuild);
        }
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            stormBowRows(widgets, cfg, x, y + 6, w, rebuild);
        }
        return widgets;
    }

    private static int spotRows(List<AbstractWidget> widgets, WitherAimSpotsConfig cfg, int x, int y, int w, Runnable rebuild) {
        int half = (w - SpotRows.GAP) / 2, right = x + half + SpotRows.GAP, rightW = w - half - SpotRows.GAP;
        widgets.add(swatchRow(x, y, half, "Stand Box Color", cfg.getStandColor(), WitherAimSpotsConfig.DEFAULT_STAND_COLOR, argb -> {
            cfg.setStandColor(argb);
            cfg.save();
        }));
        widgets.add(swatchRow(right, y, rightW, "Aim Marker Color", cfg.getAimColor(), WitherAimSpotsConfig.DEFAULT_AIM_COLOR, argb -> {
            cfg.setAimColor(argb);
            cfg.save();
        }));
        y = BoxStyleRows.add(widgets, BoxStyles.WITHER_AIM_SPOTS, x, y + 22, w);
        widgets.add(onOffButton("Fit To Block Shape", cfg::isFitShape, cfg::setFitShape, cfg::save, null, x, y, half, 18));
        widgets.add(valueSlider(right, y, rightW, "Marker Size", "", AimSpot.MIN_SIZE, AimSpot.MAX_SIZE, 0.05, 2,
                cfg::getMarkerSize, v -> cfg.setMarkerSize((float) v), cfg::save));
        y = SpotRows.pair(widgets, cfg::save, x, y + 22, w, "Show Names", cfg::isShowNames, cfg::setShowNames,
                "Show Distance", cfg::isShowDistance, cfg::setShowDistance);
        y = SpotRows.pair(widgets, cfg::save, x, y, w, "Show All Classes", cfg::isAllClasses, cfg::setAllClasses,
                "Current Phase Only", cfg::isCurrentPhaseOnly, cfg::setCurrentPhaseOnly);
        widgets.add(onOffButton("Only Show On M7", cfg::isM7Only, cfg::setM7Only, cfg::save, rebuild, x, y, w, 18));
        y += 22;
        if (cfg.isM7Only() || isSearchScan()) {
            widgets.add(onOffButton("Show i4 Spot In F7", cfg::isI4InF7, cfg::setI4InF7, cfg::save, null, x, y, w, 18));
            y += 22;
        }
        return SpotRows.own(widgets, "Add Spot Where You Aim", F7SpotsFeature::addWitherSpot, cfg.spots(), cfg::save, rebuild, x, y + 6, w);
    }

    private static void stormBowRows(List<AbstractWidget> widgets, WitherAimSpotsConfig cfg, int x, int y, int w, Runnable rebuild) {
        widgets.add(SectionHeaders.row(x, y, w, "Storm Bow", true));
        y += 16;
        widgets.add(onOffButton("Storm Bow", cfg::getStormBowRaw, cfg::setStormBow, cfg::save, rebuild, x, y, w, 18));
        if (!cfg.getStormBowRaw() && !isSearchScan()) {
            return;
        }
        y += 22;
        widgets.add(valueSlider(x, y, w, "Release At Tick", "", WitherAimSpotsConfig.MIN_RELEASE_TICKS,
                WitherAimSpotsConfig.MAX_RELEASE_TICKS, 0.25, 2, cfg::getStormBowReleaseTicks,
                v -> cfg.setStormBowReleaseTicks((float) v), cfg::save));
        y += 22;
        widgets.add(onOffButton("Swap To Terminator", cfg::isStormBowTerminator, cfg::setStormBowTerminator, cfg::save, null, x, y, w, 18));
        y += 22;
        widgets.add(onOffButton("Walk After Release", cfg::isStormBowWalk, cfg::setStormBowWalk, cfg::save, rebuild, x, y, w, 18));
        if (cfg.isStormBowWalk() || isSearchScan()) {
            widgets.add(valueSlider(x, y + 22, w, "Walk Ticks", "", 1, WitherAimSpotsConfig.MAX_WALK_TICKS, 1, 0,
                    cfg::getStormBowWalkTicks, v -> cfg.setStormBowWalkTicks((int) Math.round(v)), cfg::save));
        }
    }
}
