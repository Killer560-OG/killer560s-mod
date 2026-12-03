package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.qol.WikiLookupConfig;
import com.killer560.hub.qol.WikiLookupFeature;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Wiki Lookup settings - see {@link WikiLookupFeature}. */
public class WikiLookupTab extends BaseTab implements KeyCaptureTab {

    /** True while the key row waits for a press. */
    private boolean capturing = false;

    public WikiLookupTab() {
        super("Wiki Lookup");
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
        WikiLookupConfig cfg = WikiLookupConfig.getInstance();
        cfg.setKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode);
        cfg.save();
        capturing = false;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        WikiLookupConfig cfg = WikiLookupConfig.getInstance();
        if (masterClosed(w, "Wiki Lookup", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return w;
        }
        int y = contentY + 24;
        int half = (contentWidth - 4) / 2;
        int colB = contentX + half + 4;
        w.add(SettingsButtonWidget.builder(capturing ? Component.literal("Press any key...")
                        : Component.literal("Wiki Key: " + KeyUtil.bindDisplayName(cfg.getKeyCode())),
                btn -> {
                    capturing = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, half, 18).build());
        w.add(SettingsButtonWidget.cycling(Component.literal("Wiki: " + cfg.getWiki().label), (btn, dir) -> {
            cfg.setWiki(SettingsButtonWidget.step(cfg.getWiki(), dir));
            cfg.save();
            btn.setMessage(Component.literal("Wiki: " + cfg.getWiki().label));
        }).bounds(colB, y, half, 18).build());
        y += 22;
        w.add(onOffButton("Chat Line", cfg::isChatLine, cfg::setChatLine, cfg::save, null, contentX, y, half, 18));
        return w;
    }
}
