package com.killer560.hub.gui.tab;

import com.killer560.hub.f7spots.F7SpotsFeature;
import com.killer560.hub.f7spots.StandingSpotsConfig;
import com.killer560.hub.util.BoxStyles;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Standing Spots: boxes on the blocks to stand on in F7/M7, with the player's own spots (see {@link F7SpotsFeature}). */
public class StandingSpotsTab extends BaseTab {

    public StandingSpotsTab() {
        super("Standing Spots");
    }

    /** The card this one came out of. */
    @Override
    public List<String> searchExtraTexts() {
        return List.of("F7 Spots", "Walk Waypoints");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int y, int w, Runnable rebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        StandingSpotsConfig cfg = StandingSpotsConfig.getInstance();
        if (masterClosed(widgets, "Standing Spots", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, rebuild, x, y, w)) {
            return widgets;
        }
        y += 24;
        widgets.add(swatchRow(x, y, w, "Spot Color", cfg.getColor(), StandingSpotsConfig.DEFAULT_COLOR, argb -> {
            cfg.setColor(argb);
            cfg.save();
        }));
        y = BoxStyleRows.add(widgets, BoxStyles.STANDING_SPOTS, x, y + 22, w);
        y = SpotRows.pair(widgets, cfg::save, x, y, w, "Show Names", cfg::isShowNames, cfg::setShowNames,
                "Show Distance", cfg::isShowDistance, cfg::setShowDistance);
        y = SpotRows.pair(widgets, cfg::save, x, y, w, "Current Phase Only", cfg::isCurrentPhaseOnly, cfg::setCurrentPhaseOnly,
                "Fit To Block Shape", cfg::isFitShape, cfg::setFitShape);
        SpotRows.own(widgets, "Add Spot Here", F7SpotsFeature::addStandingSpot, cfg.spots(), cfg::save, rebuild, x, y + 6, w);
        return widgets;
    }
}
