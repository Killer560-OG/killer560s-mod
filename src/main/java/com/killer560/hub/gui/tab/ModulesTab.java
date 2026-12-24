package com.killer560.hub.gui.tab;

import com.killer560.hub.autoupdate.ChangeFeaturesScreen;
import com.killer560.hub.autoupdate.FeatureList;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Home's Modules card, only in a jar built from a pick of modules: a way to add more, and which features the jar holds. */
public class ModulesTab extends BaseTab {

    public ModulesTab() {
        super("Modules");
    }

    @Override
    public SettingsButtonWidget masterToggle(List<AbstractWidget> built) {
        return null;
    }

    /** The button that opens the feature page (also in the Auto Update card). */
    static SettingsButtonWidget addButton(int x, int y, int w) {
        return SettingsButtonWidget.builder(Component.literal("Add More Modules"), btn -> {
            Minecraft mc = Minecraft.getInstance();
            McCompat.setScreen(mc, ChangeFeaturesScreen.open(McCompat.screen(mc)));
        }).bounds(x, y, w, 20).build();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        widgets.add(addButton(contentX, contentY, contentWidth));
        if (isSearchScan()) {
            return widgets; // every installed feature has its own card to find
        }
        int y = contentY + 28;
        CompletableFuture<FeatureList> load = FeatureList.load();
        if (!load.isDone()) {
            load.thenRun(() -> Minecraft.getInstance().execute(requestRebuild));
            widgets.add(line(contentX, y, contentWidth, "§7Reading the feature list..."));
            return widgets;
        }
        var font = Minecraft.getInstance().font;
        String category = "";
        for (FeatureList.Feature f : load.join().listed()) {
            if (!f.installed()) {
                continue;
            }
            if (!f.category().equals(category)) {
                y += category.isEmpty() ? 0 : 6;
                category = f.category();
                widgets.add(SectionHeaders.row(contentX, y, contentWidth, category, false));
                y += 13;
            }
            for (var part : font.getSplitter().splitLines(f.name(), contentWidth - 10, net.minecraft.network.chat.Style.EMPTY)) {
                widgets.add(line(contentX + 6, y, contentWidth - 6, "§7" + part.getString()));
                y += 11;
            }
        }
        return widgets;
    }

    private static StringWidget line(int x, int y, int w, String text) {
        return new StringWidget(x, y, w, 10, Component.literal(text), Minecraft.getInstance().font);
    }
}
