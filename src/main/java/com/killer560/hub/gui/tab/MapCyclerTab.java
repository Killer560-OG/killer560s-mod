package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.mapcycler.MapCyclerConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Map Cycler (roomcycle-1118): re-rolls the dungeon until Blood is at most N rooms from the Entrance. Cheat build only. */
public class MapCyclerTab extends BaseTab {

    public static final String NAME = "Map Cycler";

    public MapCyclerTab() {
        super(NAME);
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public String cardDescription() {
        return "Re-rolls long maps.";
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, NAME, "Rooms HUD", "Auto Enable On Entering A Run");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        MapCyclerConfig cfg = MapCyclerConfig.getInstance();
        boolean closed = masterClosed(w, NAME, cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth);
        // The HUD and Auto Enable work with the cycler off, so their rows are always there.
        int y = contentY + 26;
        if (!closed || cfg.isShowHud() || cfg.isAutoEnable()) {
            w.add(valueSlider(contentX, y, contentWidth, "Max Rooms Before Blood", " rooms", MapCyclerConfig.MIN_ROOMS,
                    MapCyclerConfig.MAX_ROOMS, 1, 0, cfg::getMaxRooms, v -> cfg.setMaxRooms((int) Math.round(v)), cfg::save));
            y += 22;
            w.add(valueSlider(contentX, y, contentWidth, "Keep Chance (F7)", "%", MapCyclerConfig.MIN_KEEP_CHANCE,
                    MapCyclerConfig.MAX_KEEP_CHANCE, 1, 0, cfg::getKeepChance, v -> cfg.setKeepChance((int) Math.round(v)), cfg::save));
            y += 22;
            w.add(limitSlider(contentX, y, contentWidth, "Max Re-rolls", MapCyclerConfig.MAX_REROLLS_CAP,
                    cfg::getMaxRerolls, cfg::setMaxRerolls, cfg::save));
            y += 22;
        }
        w.add(onOffButton("Auto Enable On Entering A Run", cfg::isAutoEnable, cfg::setAutoEnable, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 22;
        w.add(onOffButton("Rooms HUD", cfg::isShowHud, cfg::setShowHud, cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 22;
        if (cfg.isShowHud() || isSearchScan()) {
            w.add(onOffButton("Only In Green Room", cfg::isHudGreenOnly, cfg::setHudGreenOnly, cfg::save, requestRebuild,
                    contentX, y, contentWidth, 20));
            y += 22;
        }
        return w;
    }
}
