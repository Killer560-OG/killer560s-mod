package com.killer560.hub.gui.tab;

import com.killer560.hub.screenshotcopy.ScreenshotCopyConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** The "Screenshots" card (smalllist-1202): Screenshot Editor and Auto Copy Screenshots, two independent features side by
 *  side, each with its own switch. The class keeps its old name because a card's saved toggle key is the class name. See
 *  {@link com.killer560.hub.screenshotcopy.ScreenshotCopyConfig}. */
public class ScreenshotCopyTab extends BaseTab {

    public ScreenshotCopyTab() {
        super("Screenshots");
    }

    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Screenshot Editor", "Auto Copy Screenshots");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ScreenshotCopyConfig cfg = ScreenshotCopyConfig.getInstance();
        widgets.add(onOffButton("Screenshot Editor", cfg::isEditorEnabled, cfg::setEditorEnabled, cfg::save,
                null, contentX, contentY, 220, 20));
        widgets.add(onOffButton("Auto Copy Screenshots", cfg::isEnabled, cfg::setEnabled, cfg::save,
                null, contentX, contentY + 26, 220, 20));
        return widgets;
    }
}
