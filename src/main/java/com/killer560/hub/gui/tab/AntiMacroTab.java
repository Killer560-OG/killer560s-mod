package com.killer560.hub.gui.tab;

import com.killer560.hub.antimacro.AntiMacroConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Anti Macro Check ({@link com.killer560.hub.antimacro.AntiMacroCheck}): the switch and one toggle per trigger. */
public class AntiMacroTab extends BaseTab {

    private static final int ROW = 18;

    public AntiMacroTab() {
        super("Anti Macro Check");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        AntiMacroConfig cfg = AntiMacroConfig.getInstance();
        int y = contentY;
        widgets.add(onOffButton("Anti Macro Check", cfg::isEnabled, cfg::setEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (!cfg.isEnabled() && !isSearchScan()) {
            return widgets;
        }
        widgets.add(onOffButton("Server Teleport", cfg::isTeleport, cfg::setTeleport, cfg::save, null, contentX, y, contentWidth, ROW));
        y += 20;
        widgets.add(onOffButton("Server Camera Turn", cfg::isCamera, cfg::setCamera, cfg::save, null, contentX, y, contentWidth, ROW));
        y += 20;
        widgets.add(onOffButton("Server Hotbar Switch", cfg::isHotbar, cfg::setHotbar, cfg::save, null, contentX, y, contentWidth, ROW));
        y += 20;
        widgets.add(onOffButton("Private Message", cfg::isMessage, cfg::setMessage, cfg::save, null, contentX, y, contentWidth, ROW));
        return widgets;
    }
}
