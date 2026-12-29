package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.packdisabler.PackDisabler;
import com.killer560.hub.packdisabler.PackDisablerConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Pack Disabler: SkyBlock items drawn with their pre-resource-pack look. Default OFF, its own tab. */
public class PackDisablerTab extends BaseTab {

    public PackDisablerTab() {
        super("Pack Disabler");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        widgets.add(SettingsButtonWidget.builder(packDisablerText(), btn -> {
                    PackDisablerConfig cfg = PackDisablerConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(packDisablerText());
                }).bounds(contentX, contentY, 220, 20).build());
        if (com.killer560.hub.compat.McItems.MAPS_DRAWN_AS_MAPS) { // 26.2 still draws them as paper by itself
            widgets.add(SettingsButtonWidget.builder(paperMenuButtonsText(), btn -> {
                        PackDisablerConfig cfg = PackDisablerConfig.getInstance();
                        cfg.setPaperMenuButtons(!cfg.isPaperMenuButtons());
                        cfg.save();
                        btn.setMessage(paperMenuButtonsText());
                    }).bounds(contentX, contentY + 24, 220, 20).build());
        }
        dependents(widgets, requestRebuild, "Pack Disabler", com.killer560.hub.packdisabler.PackDisablerConfig.getInstance().isEnabled(), "*");
        return widgets;
    }

    private static Component paperMenuButtonsText() {
        return Component.literal("Paper Menu Buttons: "
                + (PackDisablerConfig.getInstance().isPaperMenuButtons() ? "§aON" : "§cOFF"));
    }

    private static Component packDisablerText() {
        boolean on = PackDisablerConfig.getInstance().isEnabled();
        String state = !on ? "§cOFF" : PackDisabler.noammInstalled() ? "§eON (idle: PackDisabler mod installed)" : "§aON";
        return Component.literal("Pack Disabler: " + state);
    }
}
