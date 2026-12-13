package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.missingenchants.MissingEnchantsConfig;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.Keys;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Missing Enchants (see {@code MissingEnchantsFeature}): hold the Show Key over an item to list the enchants it could still take. Ships OFF. */
public class MissingEnchantsTab extends BaseTab implements KeyCaptureTab {

    private boolean capturing;

    public MissingEnchantsTab() {
        super("Missing Enchants");
    }

    @Override
    public boolean isListeningForKey() {
        return capturing;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        MissingEnchantsConfig cfg = MissingEnchantsConfig.getInstance();
        cfg.setKeyCode(keyCode);
        cfg.save();
        capturing = false;
    }

    private Component keyText(MissingEnchantsConfig cfg) {
        if (capturing) {
            return Component.literal("Press any key...");
        }
        int code = cfg.getKeyCode();
        return Component.literal("Show Key: " + (code == Keys.LEFT_SHIFT ? "Shift" : KeyUtil.bindDisplayName(code)));
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        MissingEnchantsConfig cfg = MissingEnchantsConfig.getInstance();
        if (masterClosed(widgets, "Missing Enchants", cfg::getEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth)) {
            return widgets;
        }
        int y = contentY + 26;
        widgets.add(SettingsButtonWidget.builder(keyText(cfg), btn -> {
                    capturing = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 26;
        widgets.add(onOffButton("Show Enchants Below Max Level", cfg::isBelowMax, cfg::setBelowMax, cfg::save, null, contentX, y, contentWidth, 20));
        return widgets;
    }
}
