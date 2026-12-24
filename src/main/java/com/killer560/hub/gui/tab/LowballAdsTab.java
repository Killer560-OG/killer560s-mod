package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.lowball.LowballConfig;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Lowball Ads settings - see {@link com.killer560.hub.lowball.LowballAds}: the switch, the Send Key, the saved lines and (cheat build)
 *  Send Ads. */
public class LowballAdsTab extends BaseTab implements KeyCaptureTab {

    private static final int GAP = 6, DELETE_W = 50;

    private boolean capturing;

    public LowballAdsTab() {
        super("Lowball Ads");
    }

    @Override
    public boolean isListeningForKey() {
        return capturing;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        LowballConfig cfg = LowballConfig.getInstance();
        cfg.setAdKey(KeyUtil.captured(keyCode));
        cfg.save();
        capturing = false;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LowballConfig cfg = LowballConfig.getInstance();
        int y = contentY;
        if (masterClosed(widgets, "Lowball Ads", cfg::isAds, cfg::setAds, cfg::save, requestRebuild, contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(SettingsButtonWidget.builder(Component.literal(capturing ? "Press any key..."
                        : "Send Key: " + KeyUtil.bindDisplayName(cfg.getAdKey())), btn -> {
                    capturing = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 24;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Ad Lines", false));
        y += 16;
        widgets.add(SettingsButtonWidget.builder(Component.literal("+ Add Line"), btn -> {
                    cfg.addAdLine();
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, (contentWidth - GAP) / 2, 18).build());
        y += 24;
        var font = Minecraft.getInstance().font;
        int textW = contentWidth - DELETE_W - GAP;
        for (int i = 0; i < cfg.adLines().size(); i++) {
            int index = i;
            CommitEditBox box = new CommitEditBox(font, contentX, y, textW, 18, Component.literal("Ad Line"));
            box.setMaxLength(LowballConfig.MAX_AD_LENGTH);
            box.setValue(cfg.adLines().get(i));
            box.setHint(Component.literal("§8lowballing, purse {purse}, visit me"));
            box.applies(() -> {
                cfg.setAdLine(index, box.getValue());
                cfg.save();
            });
            widgets.add(box);
            widgets.add(SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                        cfg.removeAdLine(index);
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX + textW + GAP, y, DELETE_W, 18).build());
            y += 22;
        }
        if (cfg.adLines().isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal("§7No ad lines yet - hit \"+ Add Line\"."), font));
            y += 16;
        }
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            y += 6;
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Cheat", true));
            y += 16;
            widgets.add(SettingsButtonWidget.cycling(Component.literal("Send Ads: " + (cfg.isAutoSend() ? "Auto In New Hub" : "On Keybind")),
                    (btn, dir) -> {
                        cfg.setAutoSend(!cfg.isAutoSend());
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 22;
            if (cfg.isAutoSend() && cfg.adLines().size() < 2) {
                widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal("§7Two or more ad lines work better."), font));
            }
        }
        return widgets;
    }
}
