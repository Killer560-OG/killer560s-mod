package com.killer560.hub.gui.tab;

import com.killer560.hub.dungeoninfo.DungeonInfoConfig;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Secrets HUD settings - shows secrets found in the room you're standing in over that room's total. Secret-collected
 *  SOUND settings live in {@link SecretSoundTab}; the score messages in {@link ScoreCalculatorTab}. */
public class DungeonInfoTab extends BaseTab {

    public DungeonInfoTab() {
        super("Secrets HUD");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        DungeonInfoConfig cfg = DungeonInfoConfig.getInstance();

        widgets.add(SettingsButtonWidget.builder(secretsText(), btn -> {
                    cfg.setSecretsHudEnabled(!cfg.isSecretsHudEnabled());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        y += 24;

        // Text color of the secret HUD.
        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Secrets Text Color", cfg.getTextColor()), btn -> {
                    Minecraft mc = Minecraft.getInstance();
                    com.killer560.hub.compat.McCompat.setScreen(mc, new ColorPickerScreen(
                            com.killer560.hub.compat.McCompat.screen(mc), "Secrets Text Color", cfg.getTextColor(),
                            DungeonInfoConfig.DEFAULT_TEXT_COLOR, argb -> {
                        cfg.setTextColor(argb);
                        cfg.save();
                    }));
                }).bounds(contentX, y, 220, 20).build());

        hudTextRows(widgets, "dungeon_info", "", false, contentX, contentWidth);
        dependents(widgets, requestRebuild, "Secrets HUD", cfg.isSecretsHudEnabled(), "*");
        return widgets;
    }

    private static Component secretsText() {
        return Component.literal("Secrets HUD: " + (DungeonInfoConfig.getInstance().isSecretsHudEnabled() ? "§aON" : "§cOFF"));
    }
}
