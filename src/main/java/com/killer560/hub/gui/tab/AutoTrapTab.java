package com.killer560.hub.gui.tab;

import com.killer560.hub.autotrap.AutoTrap;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** "Auto Trap", cheat build only: the switch, then one switch per trap room. See {@link AutoTrap}. */
public class AutoTrapTab extends BaseTab {

    private static final int ROW = 24;

    public AutoTrapTab() {
        super("Auto Trap");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        int y = contentY + 6;
        w.add(SettingsButtonWidget.builder(Component.literal("Auto Trap: " + (AutoTrap.isEnabledRaw() ? "§aON" : "§cOFF")),
                btn -> {
                    AutoTrap.setEnabled(!AutoTrap.isEnabledRaw());
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += ROW;
        if (AutoTrap.isEnabledRaw() || isSearchScan()) {
            for (String trap : AutoTrap.TRAPS) {
                w.add(SettingsButtonWidget.builder(
                        Component.literal(trap + ": " + (AutoTrap.isRoomOn(trap) ? "§aON" : "§cOFF")), btn -> {
                            AutoTrap.setRoomOn(trap, !AutoTrap.isRoomOn(trap));
                            requestRebuild.run();
                        }).bounds(contentX, y, contentWidth, 20).build());
                y += ROW;
            }
        }
        w.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal(
                "§7Only completes the trap, collects no secrets. Paths are built in."), Minecraft.getInstance().font));
        return w;
    }
}
