package com.killer560.hub.gui.tab;

import com.killer560.hub.blessings.Blessing;
import com.killer560.hub.blessings.BlessingsConfig;
import com.killer560.hub.blessings.BlessingsFeature;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import com.killer560.hub.compat.McCompat;

/** Blessings settings: the dungeon blessing tracker's HUD and which blessings it shows (see {@link BlessingsFeature}).
 *  Everything defaults OFF. */
public class BlessingsTab extends BaseTab {

    public BlessingsTab() {
        super("Blessings");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        BlessingsConfig cfg = BlessingsConfig.getInstance();
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int col2X = contentX + colW + gap;
        int y = contentY;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Blessings HUD", false));
        y += 16;
        widgets.add(toggle(contentX, y, colW, "Blessings HUD", cfg::getHudRaw, cfg::setHud));
        widgets.add(toggle(col2X, y, colW, "Roman Numerals", cfg::isRomanNumerals, cfg::setRomanNumerals));
        y += 22;
        widgets.add(toggle(contentX, y, colW, "Boss Only", cfg::isBossOnly, cfg::setBossOnly));
        y += 28;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Shown Blessings", false));
        y += 16;
        boolean left = true;
        for (Blessing blessing : Blessing.values()) {
            int x = left ? contentX : col2X;
            widgets.add(toggle(x, y, colW, blessing.displayName(), () -> cfg.isShownRaw(blessing),
                    v -> cfg.setShown(blessing, v)));
            if (!left) {
                y += 22;
            }
            left = !left;
        }
        if (!left) {
            y += 22;
        }
        y += 6;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Colors", false));
        y += 16;
        left = true;
        for (Blessing blessing : Blessing.values()) {
            int x = left ? contentX : col2X;
            widgets.add(colorButton(x, y, colW, blessing.displayName() + " Color", cfg.getColor(blessing),
                    blessing.defaultColor(), argb -> cfg.setColor(blessing, argb)));
            if (!left) {
                y += 22;
            }
            left = !left;
        }
        if (!left) {
            y += 22;
        }
        y += 6;

        dependents(widgets, requestRebuild, "Blessings HUD", cfg.getHudRaw(), "*");
        dependents(widgets, requestRebuild, "Power", "Power Color");
        dependents(widgets, requestRebuild, "Time", "Time Color");
        dependents(widgets, requestRebuild, "Wisdom", "Wisdom Color");
        dependents(widgets, requestRebuild, "Stone", "Stone Color");
        dependents(widgets, requestRebuild, "Life", "Life Color");
        return widgets;
    }

    private static AbstractWidget colorButton(int x, int y, int width, String name, int current, int defaultColor,
                                              java.util.function.IntConsumer setter) {
        return SettingsButtonWidget.builder(ColorSwatch.label(name, current), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), name, current, defaultColor, argb -> {
                setter.accept(argb);
                BlessingsConfig.getInstance().save();
            }));
        }).bounds(x, y, width, 18).build();
    }

    private static AbstractWidget toggle(int x, int y, int width, String label, BooleanSupplier getter, Consumer<Boolean> setter) {
        return onOffButton(label, getter, setter, () -> BlessingsConfig.getInstance().save(), null, x, y, width, 18);
    }
}
