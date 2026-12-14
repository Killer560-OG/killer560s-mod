package com.killer560.hub.gui.tab;

import com.killer560.hub.doorhelpers.ClearWitherDoors;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.List;

/** Clear Wither Doors (cheat build only): the glass switch and the particle switch, each on its own, see {@link ClearWitherDoors}. */
public class ClearWitherDoorsTab extends IslandFeatureTab {

    public ClearWitherDoorsTab() {
        super("Clear Wither Doors", ClearWitherDoors.CFG, true, "Wither doors show as glass.");
    }

    @Override
    protected void rows(Rows r) {
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = super.buildWidgets(contentX, contentY, contentWidth, requestRebuild);
        if (!w.isEmpty()) {
            w.add(onOffButton("Hide Door Break Particles", () -> cfg.on(ClearWitherDoors.HIDE_PARTICLES),
                    v -> cfg.set(ClearWitherDoors.HIDE_PARTICLES, v), cfg::save, requestRebuild, contentX, contentY + 26,
                    contentWidth, 20));
        }
        return w;
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Clear Wither Doors", "Hide Door Break Particles");
    }
}
