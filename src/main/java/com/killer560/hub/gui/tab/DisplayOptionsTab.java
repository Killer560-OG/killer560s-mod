package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.UiHooks;
import com.killer560.hub.fullbright.FullbrightConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.window.ConfineMouseConfig;
import com.killer560.hub.window.WindowModeConfig;
import com.killer560.hub.window.WindowModeFeature;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Window/rendering settings. */
public class DisplayOptionsTab extends BaseTab {


    public DisplayOptionsTab() {
        super("Display Options");
    }

    /** Several independent switches and no master one: the menu card shows no switch. */
    @Override
    public com.killer560.hub.gui.SettingsButtonWidget masterToggle(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        return null;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        if (com.killer560.hub.modules.Modules.installed("windowlayout")) {
            widgets.add(SettingsButtonWidget.builder(borderlessText(), btn -> {
                        WindowModeFeature.toggle();
                        btn.setMessage(borderlessText());
                    }).bounds(contentX, y, 220, 20).build());
            y += 22;

            // Confine Mouse In Menus: only acts in borderless fullscreen; its default follows that switch.
            widgets.add(SettingsButtonWidget.builder(confineMouseText(), btn -> {
                        ConfineMouseConfig cfg = ConfineMouseConfig.getInstance();
                        cfg.setEnabled(!cfg.isEnabled());
                        cfg.save();
                        btn.setMessage(confineMouseText());
                    }).bounds(contentX, y, 220, 20).build());
            y += 22;
            // Only In Dungeons: confine only during a Catacombs run.
            widgets.add(onOffButton("Only In Dungeons", () -> ConfineMouseConfig.getInstance().isOnlyInDungeons(),
                    v -> ConfineMouseConfig.getInstance().setOnlyInDungeons(v), () -> ConfineMouseConfig.getInstance().save(),
                    null, contentX + 12, y, 208, 20));
            y += 22;
            if (!com.killer560.hub.util.Platform.isWindows()) {
                widgets.add(new net.minecraft.client.gui.components.StringWidget(contentX, y, contentWidth, 12,
                        net.minecraft.network.chat.Component.literal("§7Confine Mouse In Menus only works on Windows."),
                        net.minecraft.client.Minecraft.getInstance().font));
                y += 16;
            }
        }

        widgets.add(SettingsButtonWidget.builder(fullbrightText(), btn -> {
                    FullbrightConfig cfg = FullbrightConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(fullbrightText());
                }).bounds(contentX, y, 220, 20).build());
        y += 22;

        // Hide Pause Menu Icons: default ON; takes effect the next time the pause menu opens.
        if (UiHooks.mainMenu.installed()) {
            widgets.add(SettingsButtonWidget.builder(hidePauseIconsText(), btn -> {
                        UiHooks.mainMenu.setHidePauseIcons(!UiHooks.mainMenu.hidePauseIcons());
                        btn.setMessage(hidePauseIconsText());
                    }).bounds(contentX, y, 220, 20).build());
            y += 22;
        }

        // The title screen's Swap Accounts screens (and their proxy / session login pages) have their own Theme (Default follows the menu).
        widgets.add(com.killer560.hub.gui.ScreenThemes.button(com.killer560.hub.accounts.gui.AccountSwitcherScreen.THEME_ID, "Swap Accounts Theme",
                contentX, y, 220, 20));
        y += 22;

        dependents(widgets, requestRebuild, "Confine Mouse In Menus", com.killer560.hub.window.ConfineMouseConfig.getInstance().isEnabled(), "Only In Dungeons");
        return widgets;
    }

    private static Component borderlessText() {
        return Component.literal("Borderless Fullscreen: "
                + (WindowModeConfig.getInstance().isBorderlessFullscreenEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component confineMouseText() {
        return Component.literal("Confine Mouse In Menus: "
                + (ConfineMouseConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component hidePauseIconsText() {
        return Component.literal("Hide Pause Menu Icons: "
                + (UiHooks.mainMenu.hidePauseIcons() ? "§aON" : "§cOFF"));
    }

    private static Component fullbrightText() {
        return Component.literal("Fullbright: "
                + (FullbrightConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

}
