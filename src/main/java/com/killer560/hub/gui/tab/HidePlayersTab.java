package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Hide Players - stops other players rendering, optionally only past a distance, only in a dungeon, or
 *  only in a boss room. Its own section of the Hud Elements folder since 2026-09-30 ("Make the hide
 *  players its own section"); it was the last header inside Object Hider before that.
 *  <p>
 *  Presentation only - the toggles and the distance slider still read and write the SAME
 *  {@link ObjectHiderConfig} fields under the same JSON keys, so an existing config keeps whatever was set. */
public class HidePlayersTab extends BaseTab {

    private static final int MIN_DISTANCE = 0;
    private static final int MAX_DISTANCE = 128;

    public HidePlayersTab() {
        super("Hide Players");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        int[] y = {contentY};

        ObjectHiderTab.toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Players", cfg::getHidePlayersRaw, cfg::setHidePlayers);
        if (cfg.getHidePlayersRaw() && !cfg.isObjectHiderEnabled()) {
            // Hiding runs through Object Hider's master switch, so with it OFF this tab's settings did nothing.
            widgets.add(SettingsButtonWidget.builder(Component.literal("Object Hider is OFF: click to turn it on"), btn -> {
                        cfg.setObjectHiderEnabled(true);
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX + 12, y[0], contentWidth - 12, 20).build());
            y[0] += 24;
        }
        if (cfg.getHidePlayersRaw() || isSearchScan()) {
            widgets.add(new ThemedSliderButton(contentX + 12, y[0], contentWidth - 12, 18,
                    distanceText(cfg),
                    (cfg.getHidePlayersDistance() - MIN_DISTANCE) / (double) (MAX_DISTANCE - MIN_DISTANCE)) {
                @Override
                protected void updateMessage() {
                    setMessage(distanceText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setHidePlayersDistance(
                            (int) Math.round(MIN_DISTANCE + this.value * (MAX_DISTANCE - MIN_DISTANCE)));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y[0] += 22;
            ObjectHiderTab.toggle(widgets, contentX + 12, contentWidth - 12, y, cfg, requestRebuild,
                    "Dungeon Only", cfg::isHidePlayersDungeonOnly, cfg::setHidePlayersDungeonOnly);
            ObjectHiderTab.toggle(widgets, contentX + 12, contentWidth - 12, y, cfg, requestRebuild,
                    "Boss Only", cfg::isHidePlayersBossOnly, cfg::setHidePlayersBossOnly);
            ObjectHiderTab.toggle(widgets, contentX + 12, contentWidth - 12, y, cfg, requestRebuild,
                    "Only In Chosen Phases", cfg::isHidePlayersPhases, cfg::setHidePlayersPhases);
            if (cfg.isHidePlayersPhases() || isSearchScan()) {
                for (int phase = 1; phase <= 5; phase++) {
                    int p = phase;
                    ObjectHiderTab.toggle(widgets, contentX + 24, contentWidth - 24, y, cfg, requestRebuild,
                            PHASE_LABELS[p - 1], () -> cfg.isHidePlayersPhase(p), v -> cfg.setHidePlayersPhase(p, v));
                    if (p == 3 && (cfg.isHidePlayersPhase(3) || isSearchScan())) {
                        for (int section = 1; section <= 4; section++) {
                            int s = section;
                            ObjectHiderTab.toggle(widgets, contentX + 36, contentWidth - 36, y, cfg, requestRebuild,
                                    "S" + s, () -> cfg.isHidePlayersSection(s), v -> cfg.setHidePlayersSection(s, v));
                        }
                    }
                }
            }
        }

        return widgets;
    }

    private static final String[] PHASE_LABELS = {"P1 (Maxor)", "P2 (Storm)", "P3 (Goldor)", "P4 (Necron)", "P5 (Wither King)"};

    private static Component distanceText(ObjectHiderConfig cfg) {
        int distance = cfg.getHidePlayersDistance();
        return Component.literal("Distance: " + (distance <= 0 ? "No Limit" : distance + " blocks"));
    }
}
