package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.tooltipscroll.TooltipScrollConfig;
import com.killer560.hub.tooltipscroll.TooltipScrollFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Scrollable Tooltips settings, see {@link com.killer560.hub.tooltipscroll.TooltipScrollFeature}. Everything ships OFF.
 *  There is no modifier-key capture, so this tab does not need {@code KeyCaptureTab}. */
public class TooltipScrollTab extends BaseTab {

    public TooltipScrollTab() {
        super("Scrollable Tooltips");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        TooltipScrollConfig cfg = TooltipScrollConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        int y = contentY;

        if (masterClosed(widgets, "Scrollable Tooltips", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        // The mixin configs are required:false so a signature change cannot stop the game booting, which also means they
        // could silently do nothing. Two flags, not one: the render hook fires on ANY tooltip, so one flag could say
        // "alive" while the scroll half is dead.
        boolean renderSeen = TooltipScrollFeature.renderHookSeen();
        boolean scrollSeen = TooltipScrollFeature.scrollHookSeen();
        if (!renderSeen || !scrollSeen) {
            String warning;
            if (!renderSeen) {
                warning = "§7Not active yet. Hover any tooltip; if this stays, Scrollable Tooltips could not attach to the game.";
            } else {
                warning = "§7Tooltips are detected; scrolling has not been seen yet - scroll while hovering an item.";
            }
            widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal(warning), mc.font));
            y += 14;
        }

        widgets.add(onOffButton("Invert Scroll", cfg::isInvert, cfg::setInvert, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        int min = TooltipScrollConfig.MIN_LINES_PER_SCROLL;
        int max = TooltipScrollConfig.MAX_LINES_PER_SCROLL;
        double norm = (cfg.getLinesPerScroll() - min) / (double) (max - min);
        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                Component.literal("Lines Per Scroll: " + cfg.getLinesPerScroll()), norm) {
            @Override
            protected void updateMessage() {
                setMessage(Component.literal("Lines Per Scroll: " + cfg.getLinesPerScroll()));
            }

            @Override
            protected void applyValue() {
                cfg.setLinesPerScroll(min + (int) Math.round(this.value * (max - min)));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 26;

        return widgets;
    }
}
