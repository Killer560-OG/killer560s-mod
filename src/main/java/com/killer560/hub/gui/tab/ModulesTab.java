package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.modules.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Home's Modules card, only in a jar built from a pick of modules: which ones the jar holds. */
public class ModulesTab extends BaseTab {

    public ModulesTab() {
        super("Modules");
    }

    @Override
    public SettingsButtonWidget masterToggle(List<AbstractWidget> built) {
        return null;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Modules", false));
        y += 16;
        List<String> lines = new ArrayList<>(List.of("\u00a7eThis jar was built with these modules:"));
        for (String id : Modules.installedIds()) {
            lines.add("\u00a77\u2022 " + id);
        }
        for (String line : lines) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 10, Component.literal(line), Minecraft.getInstance().font));
            y += 11;
        }
        return widgets;
    }
}
