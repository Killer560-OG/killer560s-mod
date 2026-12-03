package com.killer560.hub.gui.tab;

import com.killer560.hub.qol.CalculatorConfig;
import com.killer560.hub.qol.CalculatorFeature;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Calculator settings - see {@link CalculatorFeature}. */
public class CalculatorTab extends BaseTab {

    public CalculatorTab() {
        super("Calculator");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        CalculatorConfig cfg = CalculatorConfig.getInstance();
        if (masterClosed(w, "Calculator", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return w;
        }
        int y = contentY + 24;
        int half = (contentWidth - 4) / 2;
        w.add(onOffButton("Calc Command", cfg::isCommand, cfg::setCommand, cfg::save, null, contentX, y, half, 18));
        w.add(onOffButton("Sign Preview", cfg::isSignPreview, cfg::setSignPreview, cfg::save, null,
                contentX + half + 4, y, half, 18));
        return w;
    }
}
