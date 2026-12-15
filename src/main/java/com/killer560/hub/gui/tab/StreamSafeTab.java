package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.streamer.StreamerMode;
import com.killer560.hub.util.StreamSafeOverlay;
import com.killer560.hub.util.StreamSafeOverlay.Category;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Stream Safe (cheat build, Windows): All Features, or Only Certain Features with group switches and one per feature.
 */
public class StreamSafeTab extends BaseTab {

    private static final String[] GROUPS = {"HUD Elements", "Blocks and Waypoints", "Mobs"};

    public StreamSafeTab() {
        super("Stream Safe");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** The groups and features only pick what Only Certain Features covers. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "All Features", "Only Certain Features");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        widgets.add(row("All Features", StreamerMode::streamSafeAll, StreamerMode::setStreamSafeAll, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 26;
        widgets.add(row("Only Certain Features", StreamerMode::streamSafeOnly, StreamerMode::setStreamSafeOnly,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 26;
        if (!StreamerMode.streamSafeOnly() && !isSearchScan()) {
            return widgets;
        }
        for (Category c : Category.values()) {
            widgets.add(row(GROUPS[c.ordinal()], () -> group(c).allMatch(f -> f.get().getAsBoolean()),
                    v -> group(c).forEach(f -> f.setAndSave().accept(v)), requestRebuild, contentX, y, contentWidth, 18));
            y += 22;
        }
        y += 6;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Only These", false));
        y += 16;
        for (StreamSafeOverlay.Feature f : StreamSafeOverlay.features()) {
            widgets.add(row(f.name(), f.get(), f.setAndSave(), requestRebuild, contentX, y, contentWidth, 18));
            y += 22;
        }
        return widgets;
    }

    private static Stream<StreamSafeOverlay.Feature> group(Category c) {
        return StreamSafeOverlay.features().stream().filter(f -> f.category() == c);
    }

    /** Every setter here saves itself. */
    private static SettingsButtonWidget row(String label, BooleanSupplier get, Consumer<Boolean> set, Runnable rebuild,
            int x, int y, int w, int h) {
        return onOffButton(label, get, set, () -> { }, rebuild, x, y, w, h);
    }
}
