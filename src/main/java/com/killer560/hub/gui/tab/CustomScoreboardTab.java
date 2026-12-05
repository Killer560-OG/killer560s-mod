package com.killer560.hub.gui.tab;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.scoreboard.CustomScoreboardConfig;
import com.killer560.hub.scoreboard.ScoreboardEditorScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom Scoreboard settings - see {@link com.killer560.hub.scoreboard.CustomScoreboardFeature}: the on/off switch and the button into
 * {@link ScoreboardEditorScreen}, where the board is edited by dragging its own lines.
 */
public class CustomScoreboardTab extends BaseTab {

    public CustomScoreboardTab() {
        super("Custom Scoreboard");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        CustomScoreboardConfig cfg = CustomScoreboardConfig.getInstance();

        if (masterClosed(widgets, "Custom Scoreboard", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 24;

        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Visual Editor"), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ScoreboardEditorScreen(McCompat.screen(client)));
                }).primary().bounds(contentX, y, contentWidth, 20).build());
        // The themes (the board's and the editor's) live on the Visual Editor's Settings page.
        return widgets;
    }
}
