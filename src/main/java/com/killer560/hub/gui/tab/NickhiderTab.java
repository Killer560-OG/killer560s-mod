package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.namechanger.NameChangerConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Nickhider: Randomize Others gives every other player a stable fake name for the session; it runs without the Name Changer toggle
 *  (see {@link NameChangerConfig#isActive}). Randomized Name uses a typed base name plus a per-player number. Purely visual. */
public class NickhiderTab extends BaseTab {

    public NickhiderTab() {
        super("Nickhider");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        NameChangerConfig cfg = NameChangerConfig.getInstance();
        int y = contentY;

        if (masterClosed(widgets, "Nickhider", cfg::isRandomizeOthers, cfg::setRandomizeOthers, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        // A style of Randomize Others, so it shows only while that is on.
        widgets.add(onOffButton("Randomized Name", cfg::isRandomizedName, cfg::setRandomizedName, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;

        if (cfg.isRandomizedName() || isSearchScan()) {
            y = boxLabelAbove(widgets, "Base Name", contentX, y, contentWidth);
            CommitEditBox baseField = new CommitEditBox(Minecraft.getInstance().font, contentX, y, contentWidth, 18,
                    Component.literal("Base Name"));
            baseField.setMaxLength(32);
            baseField.setValue(cfg.getRandomBaseName());
            baseField.setHint(Component.literal("§8Base name"));
            baseField.setResponder(text -> {
                cfg.setRandomBaseName(text);
                cfg.save();
            });
            widgets.add(baseField);
            baseField.enterRunsResponder();
        }
        return widgets;
    }
}
