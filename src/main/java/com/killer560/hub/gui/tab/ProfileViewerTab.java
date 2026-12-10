package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.profileviewer.ProfileViewerConfig;
import com.killer560.hub.profileviewer.ProfileViewerFeature;
import com.killer560.hub.profileviewer.screen.ProfileViewerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Profile Viewer settings - see {@link ProfileViewerFeature}: the on/off switch, the keybind and the theme. The style,
 *  networth view and pricing are changed inside the viewer itself and saved from there. */
public class ProfileViewerTab extends BaseTab implements KeyCaptureTab {

    private boolean capturingKey = false;

    public ProfileViewerTab() {
        super("Profile Viewer");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ProfileViewerConfig cfg = ProfileViewerConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        int y = contentY;
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int colBX = contentX + colW + gap;

        // OFF: /pv, the keybind and the buttons all step aside for another mod's viewer or the server's
        if (masterClosed(widgets, "Profile Viewer", cfg::isEnabled, v -> {
                    cfg.setEnabled(v);
                    ProfileViewerFeature.syncCommand();
                }, cfg::save, requestRebuild, contentX, y, contentWidth)) {
            return widgets;
        }
        y += 28;

        widgets.add(SettingsButtonWidget.builder(Component.literal("Open My Profile"), btn -> {
                    McCompat.setScreen(mc, new ProfileViewerScreen(McCompat.screen(mc), ProfileViewerFeature.self()));
                }).bounds(contentX, y, colW, 18).build());

        Component keyLabel = capturingKey ? Component.literal("Press any key...") : keyText(cfg);
        widgets.add(SettingsButtonWidget.builder(keyLabel, btn -> {
                    capturingKey = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(colBX, y, colW, 18).build());
        y += 22;

        widgets.add(onOffButton("Remember Last Page", cfg::isRememberLastPage, cfg::setRememberLastPage, cfg::save,
                null, contentX, y, colW, 18));
        widgets.add(com.killer560.hub.gui.ScreenThemes.button(com.killer560.hub.profileviewer.screen.ProfileViewerScreen.THEME_ID, colBX, y, colW, 18));
        return widgets;
    }

    private static Component keyText(ProfileViewerConfig cfg) {
        String name = com.killer560.hub.util.KeyUtil.bindDisplayName(cfg.getOpenKeyCode());
        return Component.literal("Open Key: §b" + name);
    }

    @Override
    public boolean isListeningForKey() {
        return capturingKey;
    }

    @Override
    public void cancelKeyCapture() {
        capturingKey = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        ProfileViewerConfig cfg = ProfileViewerConfig.getInstance();
        cfg.setOpenKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
        capturingKey = false;
        cfg.save();
    }
}
