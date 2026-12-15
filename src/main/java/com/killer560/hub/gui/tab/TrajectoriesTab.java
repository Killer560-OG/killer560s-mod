package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.trajectories.TrajectoriesConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Trajectories settings, see {@link com.killer560.hub.trajectories.TrajectoriesFeature}'s class doc for the projectile simulation. */
public class TrajectoriesTab extends BaseTab {

    public TrajectoriesTab() {
        super("Trajectories");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        TrajectoriesConfig cfg = TrajectoriesConfig.getInstance();

        if (masterClosed(widgets, "Trajectories", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Bows", cfg::isShowBows, cfg::setShowBows, cfg::save, null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Shortbows", cfg::isShowShortbows, cfg::setShowShortbows, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Thrown Items", cfg::isShowThrown, cfg::setShowThrown, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Ender Pearls", cfg::isShowPearls, cfg::setShowPearls, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        double rangeNormalized = (cfg.getRange() - 5) / 115.0;
        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                Component.literal("Simulated Ticks: " + cfg.getRange()), rangeNormalized) {
            @Override
            protected void updateMessage() {
                setMessage(Component.literal("Simulated Ticks: " + cfg.getRange()));
            }

            @Override
            protected void applyValue() {
                cfg.setRange((int) Math.round(5 + this.value * 115));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 22;
        y = BoxStyleRows.add(widgets, com.killer560.hub.util.BoxStyles.TRAJECTORIES, contentX, y, contentWidth);

        widgets.add(swatchRow(contentX, y, contentWidth, "Arc Color", cfg.effectiveColor(),
                TrajectoriesConfig.themeColor(), c -> {
                    cfg.setColor(c == TrajectoriesConfig.themeColor() ? 0 : c);
                    cfg.save();
                }));

        return widgets;
    }
}
