package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.DescriptionConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Home's Descriptions: whether the feature cards show their one-line description and the HUD editor its hint lines. The first row is
 * the tab's own (and the card's) switch: off hides both kinds and keeps the two rows' values.
 */
public class DescriptionsTab extends BaseTab {

    public DescriptionsTab() {
        super("Descriptions");
    }

    @Override
    public String cardDescription() {
        return "Show or hide the card and editor descriptions.";
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        widgets.add(onOffButton("Descriptions", () -> cfg().isEnabled(), v -> cfg().setEnabled(v), () -> cfg().save(),
                null, contentX, y, contentWidth, 20));
        y += 24;
        widgets.add(onOffButton("Show Descriptions", () -> cfg().isShowMenu(), v -> cfg().setShowMenu(v), () -> cfg().save(),
                null, contentX, y, contentWidth, 20));
        y += 24;
        widgets.add(SettingsButtonWidget.builder(editorText(), btn -> {
                    DescriptionConfig cfg = DescriptionConfig.getInstance();
                    cfg.setShowEditor(!cfg.isShowEditor());
                    cfg.save();
                    btn.setMessage(editorText());
                }).bounds(contentX, y, contentWidth, 20).build());
        dependents(widgets, requestRebuild, "Descriptions", cfg().isEnabled(), "*");
        return widgets;
    }

    private static DescriptionConfig cfg() {
        return DescriptionConfig.getInstance();
    }

    private static Component editorText() {
        return Component.literal("Show Editor Descriptions: "
                + (DescriptionConfig.getInstance().isShowEditor() ? "§aON" : "§cOFF"));
    }
}
