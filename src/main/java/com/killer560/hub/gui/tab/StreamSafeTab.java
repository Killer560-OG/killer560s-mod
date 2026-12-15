package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.streamer.StreamerMode;
import com.killer560.hub.util.StreamSafeOverlay;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/**
 * Stream Safe (cheat build, Windows): All Features, one switch per category, then one per feature. A feature draws Stream
 * Safe when any of All, its category or its own switch is on.
 */
public class StreamSafeTab extends BaseTab {

    private static final String[] SWITCHES = {"All Features", "HUD Elements", "Blocks and Waypoints", "Mobs"};

    public StreamSafeTab() {
        super("Stream Safe");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** Every row is its own switch: the card is ON while any is. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        List<String> names = new ArrayList<>(List.of(SWITCHES));
        StreamSafeOverlay.features().forEach(f -> names.add(f.name()));
        return switchRows(built, names.toArray(String[]::new));
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        for (int i = 0; i < SWITCHES.length; i++) {
            int k = i;
            widgets.add(onOffButton(SWITCHES[i], () -> StreamerMode.streamSafeSwitch(k),
                    v -> StreamerMode.setStreamSafeSwitch(k, v), () -> { }, requestRebuild, contentX, y, contentWidth,
                    i == 0 ? 20 : 18));
            y += i == 0 ? 26 : 22;
        }
        y += 6;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Only These", false));
        y += 16;
        for (StreamSafeOverlay.Feature f : StreamSafeOverlay.features()) {
            widgets.add(onOffButton(f.name(), f.get(), f.setAndSave()::accept, () -> { }, requestRebuild,
                    contentX, y, contentWidth, 18));
            y += 22;
        }
        return widgets;
    }
}
