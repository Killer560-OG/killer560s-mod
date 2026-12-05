package com.killer560.hub.gui.tab;

import com.killer560.hub.autocorrect.AutoCorrectConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Chat Auto Correct settings: on/off only - the typo table itself isn't user-editable (yet). */
public class AutoCorrectTab extends BaseTab {

    public AutoCorrectTab() {
        super("Auto Correct");
    }

    /** Correct Commands works with Auto Correct off (AutoCorrectConfig). Independent features side by side, so the card is ON while any is on. */
    @Override
    public java.util.List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        return switchRows(built, "Auto Correct Enabled", "Correct Commands");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(enabledText(), btn -> {
                    AutoCorrectConfig cfg = AutoCorrectConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(enabledText());
                }).bounds(contentX, y, 220, 20).build());
        y += 24;

        widgets.add(SettingsButtonWidget.builder(correctCommandsText(), btn -> {
                    AutoCorrectConfig cfg = AutoCorrectConfig.getInstance();
                    cfg.setCorrectCommands(!cfg.isCorrectCommands());
                    cfg.save();
                    btn.setMessage(correctCommandsText());
                }).bounds(contentX, y, 220, 20).build());

        return widgets;
    }

    private static Component correctCommandsText() {
        return Component.literal("Correct Commands: " + (AutoCorrectConfig.getInstance().isCorrectCommands() ? "§aON" : "§cOFF"));
    }

    private static Component enabledText() {
        return Component.literal("Auto Correct Enabled: " + (AutoCorrectConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }
}
