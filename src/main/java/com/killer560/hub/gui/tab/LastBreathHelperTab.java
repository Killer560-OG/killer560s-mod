package com.killer560.hub.gui.tab;

import com.killer560.hub.f7spots.AimSpot;
import com.killer560.hub.f7spots.F7SpotsFeature;
import com.killer560.hub.f7spots.LastBreathHelperConfig;
import com.killer560.hub.util.BoxStyles;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Last Breath Helper: where to aim at the five M7 dragons, with the player's own spots (see {@link F7SpotsFeature}). */
public class LastBreathHelperTab extends BaseTab {

    public LastBreathHelperTab() {
        super("Last Breath Helper");
    }

    /** The card this one came out of. */
    @Override
    public List<String> searchExtraTexts() {
        return List.of("F7 Spots", "Aim Spots");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int y, int w, Runnable rebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LastBreathHelperConfig cfg = LastBreathHelperConfig.getInstance();
        if (masterClosed(widgets, "Last Breath Helper", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, rebuild, x, y, w)) {
            return widgets;
        }
        int half = (w - SpotRows.GAP) / 2, right = x + half + SpotRows.GAP;
        y = BoxStyleRows.add(widgets, BoxStyles.LAST_BREATH_HELPER, x, y + 24, w);
        y = SpotRows.pair(widgets, cfg::save, x, y, w, "Show Names", cfg::isShowNames, cfg::setShowNames,
                "Show Distance", cfg::isShowDistance, cfg::setShowDistance);
        y = SpotRows.pair(widgets, cfg::save, x, y, w, "Show All Classes", cfg::isAllClasses, cfg::setAllClasses,
                "Show Every Dragon", cfg::isEveryDragon, cfg::setEveryDragon);
        widgets.add(onOffButton("Arrow Stack Spots", cfg::isArrowStack, cfg::setArrowStack, cfg::save, null, x, y, half, 18));
        widgets.add(valueSlider(right, y, w - half - SpotRows.GAP, "Marker Size", "", AimSpot.MIN_SIZE, AimSpot.MAX_SIZE, 0.05, 2,
                cfg::getMarkerSize, v -> cfg.setMarkerSize((float) v), cfg::save));
        y = SpotRows.own(widgets, "Add Spot Where You Aim", F7SpotsFeature::addDragonSpot, cfg.spots(), cfg::save, rebuild, x, y + 28, w);
        if (!cfg.spots().all().isEmpty() || isSearchScan()) {
            widgets.add(swatchRow(x, y, w, "Your Spot Color", cfg.getSpotColor(), LastBreathHelperConfig.DEFAULT_SPOT_COLOR, argb -> {
                cfg.setSpotColor(argb);
                cfg.save();
            }));
        }
        return widgets;
    }
}
