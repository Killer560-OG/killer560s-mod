package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.RowLayout;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.runedisabler.Rune;
import com.killer560.hub.runedisabler.RuneDisabler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The Rune Disabler card ({@link RuneDisabler}): whose runes, then a search box over one switch per rune, by name. A rune
 * that is OFF is hidden. Typing hides rows without a rebuild, so the box keeps the cursor.
 */
public class RuneDisablerTab extends BaseTab {

    private static final int STEP = RowLayout.ROW_H + RowLayout.ROW_GAP;

    /** Search text: transient, kept across rebuilds of this tab. */
    private String search = "";

    public RuneDisablerTab() {
        super("Rune Disabler");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int top, int width, Runnable rebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        IslandConfig cfg = RuneDisabler.CFG;
        if (masterClosed(widgets, "Rune Disabler", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, rebuild, x, top, width)) {
            return widgets;
        }
        int y = top + STEP;
        widgets.add(onOffButton("Your Runes", () -> cfg.on("own"), v -> cfg.set("own", v), cfg::save, null, x, y, width, RowLayout.ROW_H));
        y += STEP;
        widgets.add(onOffButton("Other Players' Runes", () -> cfg.on("others"), v -> cfg.set("others", v), cfg::save, null, x, y, width,
                RowLayout.ROW_H));
        y += STEP + 2;
        widgets.add(SectionHeaders.row(x, y, width, "Runes", false));
        y += RowLayout.HEADER_H + RowLayout.HEADER_GAP_BELOW;
        CommitEditBox box = new CommitEditBox(Minecraft.getInstance().font, x, y, width, RowLayout.ROW_H, Component.literal("Search Runes"));
        box.setMaxLength(40);
        box.setHint(Component.literal("§8Search Runes"));
        box.setValue(search);
        widgets.add(box);
        y += STEP;
        int half = (width - 4) / 2;
        widgets.add(allButton("Disable All", true, rebuild, x, y, half));
        widgets.add(allButton("Enable All", false, rebuild, x + half + 4, y, half));

        Rune[] runes = Rune.values();
        Arrays.sort(runes, Comparator.comparing(r -> r.label));
        List<AbstractWidget> rows = new ArrayList<>();
        for (Rune r : runes) {
            rows.add(runeRow(r, x, width));
        }
        widgets.addAll(rows);
        Runnable place = () -> {
            String q = search.trim().toLowerCase(Locale.ROOT);
            int at = box.getY() + 2 * STEP;
            for (int i = 0; i < runes.length; i++) {
                AbstractWidget row = rows.get(i);
                row.visible = (runes[i].label + " rune").toLowerCase(Locale.ROOT).contains(q);
                if (row.visible) {
                    row.setY(at);
                    at += STEP;
                }
            }
        };
        box.setResponder(text -> {
            search = text;
            place.run();
        });
        place.run();
        return widgets;
    }

    private static SettingsButtonWidget allButton(String label, boolean hide, Runnable rebuild, int x, int y, int width) {
        return SettingsButtonWidget.builder(Component.literal(label), btn -> {
            for (Rune r : Rune.values()) {
                RuneDisabler.CFG.set(r.key, hide && r.offered());
            }
            RuneDisabler.CFG.save();
            rebuild.run();
        }).bounds(x, y, width, RowLayout.ROW_H).build();
    }

    private static SettingsButtonWidget runeRow(Rune r, int x, int width) {
        SettingsButtonWidget row = SettingsButtonWidget.builder(rowText(r), btn -> {
            RuneDisabler.CFG.set(r.key, !RuneDisabler.CFG.on(r.key));
            RuneDisabler.CFG.save();
            btn.setMessage(rowText(r));
        }).bounds(x, 0, width, RowLayout.ROW_H).build();
        row.active = r.offered();
        return row;
    }

    private static Component rowText(Rune r) {
        if (!r.offered()) {
            return Component.literal(r.label + " Rune: Not Recorded Yet");
        }
        return onOff(r.label + " Rune", !RuneDisabler.CFG.on(r.key)).copy().append(r.named ? "" : " §8yours only, needs a sample");
    }
}
