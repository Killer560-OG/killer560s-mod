package com.killer560.hub.gui.tab;

import com.killer560.hub.miningqol.MiningQolConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Drill Fuel Bar (Mining): see {@link com.killer560.hub.miningqol.DrillFuel}. */
public class MiningDrillFuelTab extends BaseTab {

    public MiningDrillFuelTab() {
        super("Drill Fuel Bar");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        MiningQolConfig cfg = MiningQolConfig.getInstance();
        int y = contentY;
        w.add(onOffButton("Drill Fuel Bar", cfg::isDrillFuel, cfg::setDrillFuel, cfg::save, requestRebuild, contentX, y,
                contentWidth, 20));
        y += MiningQolRows.STEP;
        if (cfg.isDrillFuel() || isSearchScan()) {
            MiningQolRows.color(w, contentX, y, contentWidth, "Drill Fuel Color", cfg::getDrillFuelColor,
                    cfg::setDrillFuelColor, MiningQolConfig.DEFAULT_DRILL_FUEL_COLOR, cfg::save);
            y += MiningQolRows.STEP;
        }
        // Independent of the bar: its own switch, so the card is ON while either is.
        w.add(onOffButton("Drill Fuel Text", cfg::isDrillFuelHideText, cfg::setDrillFuelHideText, cfg::save, null,
                contentX, y, contentWidth, 20));
        return w;
    }

    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Drill Fuel Bar", "Drill Fuel Text");
    }
}
