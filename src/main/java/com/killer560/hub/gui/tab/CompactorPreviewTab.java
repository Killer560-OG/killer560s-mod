package com.killer560.hub.gui.tab;

import com.killer560.hub.compactorpreview.CompactorPreviewConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Compactor Preview settings - see {@link com.killer560.hub.compactorpreview.CompactorPreviewFeature}: the master
 *  switch, show on hover or only while a key is held, and that key. */
public class CompactorPreviewTab extends BaseTab implements KeyCaptureTab {

    private boolean capturing = false;

    public CompactorPreviewTab() {
        super("Compactor Preview");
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
        applyCapture(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
    }

    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    @Override
    public void onMouseCaptured(int button) {
        applyCapture(com.killer560.hub.util.KeyUtil.codeForMouseButton(button));
    }

    private void applyCapture(int code) {
        CompactorPreviewConfig cfg = CompactorPreviewConfig.getInstance();
        cfg.setKeyCode(code);
        capturing = false;
        cfg.save();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        CompactorPreviewConfig cfg = CompactorPreviewConfig.getInstance();

        if (masterClosed(widgets, "Compactor Preview", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(SettingsButtonWidget.cycling(Component.literal("Show: " + cfg.getMode().label), (btn, dir) -> {
                    cfg.setMode(SettingsButtonWidget.step(cfg.getMode(), dir));
                    cfg.save();
                    requestRebuild.run(); // the key button only shows in the key mode
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        if (cfg.getMode() == CompactorPreviewConfig.Mode.WHILE_HOLDING_KEY || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(keyText(cfg), btn -> {
                        capturing = true;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 22;
        }

        widgets.add(onOffButton("Highlight Enabled / Disabled", cfg::isHighlight, cfg::setHighlight, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        y = SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.COMPACTOR, contentX, y, contentWidth);

        widgets.add(onOffButton("Skyblock Only", cfg::isSkyblockOnly, cfg::setSkyblockOnly, cfg::save,
                null, contentX, y, contentWidth, 18));
        return widgets;
    }

    private Component keyText(CompactorPreviewConfig cfg) {
        return capturing ? Component.literal("Press any key...") : Component.literal("Key: " + com.killer560.hub.util.KeyUtil.bindDisplayName(cfg.getKeyCode()));
    }
}
