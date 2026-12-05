package com.killer560.hub.gui.tab;

import com.killer560.hub.doorhelpers.ClearWitherDoors;

/** Clear Wither Doors (cheat build only): just its switch, see {@link ClearWitherDoors}. */
public class ClearWitherDoorsTab extends IslandFeatureTab {

    public ClearWitherDoorsTab() {
        super("Clear Wither Doors", ClearWitherDoors.CFG, true, "Wither doors show as glass.");
    }

    @Override
    protected void rows(Rows r) {
    }
}
