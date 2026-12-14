package com.killer560.hub.gui.tab;

import com.killer560.hub.chatingui.ChatInGuiConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Chat In Menus settings: the switch and the key that opens the chat over a menu. See {@link com.killer560.hub.chatingui.ChatInGuiFeature}. */
public class ChatInGuiTab extends BaseTab implements KeyCaptureTab {

    private boolean capturing;

    public ChatInGuiTab() {
        super("Chat In Menus");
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
        ChatInGuiConfig cfg = ChatInGuiConfig.getInstance();
        cfg.setKeyCode(keyCode);
        cfg.save();
        capturing = false;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ChatInGuiConfig cfg = ChatInGuiConfig.getInstance();
        widgets.add(onOffButton("Chat In Menus", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth, 20));
        if (!cfg.isEnabled() && !isSearchScan()) {
            return widgets;
        }
        widgets.add(SettingsButtonWidget.builder(keyText(cfg), btn -> {
                    capturing = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, contentY + 24, contentWidth, 20).build());
        return widgets;
    }

    private Component keyText(ChatInGuiConfig cfg) {
        int code = cfg.getKeyCode();
        return Component.literal("Chat Key: " + (code == KeyUtil.NONE ? "Game's Chat Key" : KeyUtil.bindDisplayName(code)));
    }
}
