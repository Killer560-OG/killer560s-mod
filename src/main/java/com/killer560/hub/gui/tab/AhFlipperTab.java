package com.killer560.hub.gui.tab;

import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.ahflip.AhFlipMacro;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** AH Flipper settings (cheat build): the buying macro, and Auto Relist, each with its own switch. */
public class AhFlipperTab extends BaseTab implements KeyCaptureTab {

    private boolean capturing;

    public AhFlipperTab() {
        super("AH Flipper");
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
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        cfg.setStartKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode);
        capturing = false;
        cfg.save();
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "AH Flipper", "Auto Relist");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        int y = contentY;
        w.add(onOffButton("AH Flipper", cfg::isFlipperEnabledRaw, cfg::setFlipperEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 26;
        if (cfg.isFlipperEnabledRaw() || isSearchScan()) {
            // The switch only arms the macro: it buys from Start until Stop.
            int half = (contentWidth - 8) / 2;
            w.add(SettingsButtonWidget.builder(Component.literal(AhFlipMacro.isRunning() ? "Stop" : "Start"), btn -> {
                AhFlipMacro.toggle();
                btn.setMessage(Component.literal(AhFlipMacro.isRunning() ? "Stop" : "Start"));
            }).bounds(contentX, y, half, 18).build());
            w.add(SettingsButtonWidget.builder(Component.literal(capturing ? "Press any key..."
                    : "Start Key: " + KeyUtil.bindDisplayName(cfg.getStartKeyCode())), btn -> {
                capturing = true;
                btn.setMessage(Component.literal("Press any key..."));
            }).bounds(contentX + half + 8, y, contentWidth - half - 8, 18).build());
            y += 22;
            SettingsButtonWidget note = SettingsButtonWidget.builder(Component.literal("§7Profit and price filters: AH Advisor"),
                    btn -> {
                    }).bounds(contentX, y, contentWidth, 16).build();
            note.active = false;
            w.add(note);
            y += 20;
            // One stop past MAX_BUYS is Infinite (saved as 0).
            int max = AhFlipConfig.MAX_BUYS;
            w.add(steppedSlider(contentX, y, contentWidth, 18, maxBuysText(cfg), 1, max + 1,
                    cfg.getMacroMaxBuys() == 0 ? max + 1 : cfg.getMacroMaxBuys(), 1,
                    v -> cfg.setMacroMaxBuys(v > max ? 0 : (int) v), () -> maxBuysText(cfg), cfg::save));
            y += 22;
        }
        w.add(onOffButton("Auto Relist", cfg::isAutoRelist, cfg::setAutoRelist, cfg::save, requestRebuild,
                contentX, y, contentWidth, 18));
        y += 22;
        if (cfg.isAutoRelist() || isSearchScan()) {
            w.add(onOffButton("Relist at My Last Price", cfg::isCopierOwnPrice, cfg::setCopierOwnPrice, cfg::save, null,
                    contentX, y, contentWidth, 18));
            y += 22;
            w.add(SettingsButtonWidget.cycling(durationText(cfg), (btn, dir) -> {
                int[] hours = AhFlipConfig.RELIST_HOURS;
                int at = java.util.Arrays.binarySearch(hours, cfg.getRelistHours());
                cfg.setRelistHours(hours[SettingsButtonWidget.step(Math.max(0, at), dir, hours.length)]);
                cfg.save();
                btn.setMessage(durationText(cfg));
            }).bounds(contentX, y, contentWidth, 18).build());
            y += 22;
            w.add(SettingsButtonWidget.builder(Component.literal("Relist Now"),
                    btn -> com.killer560.hub.ahflip.AhRelistMacro.requestNow()).bounds(contentX, y, contentWidth, 18).build());
        }
        return w;
    }

    private static Component durationText(AhFlipConfig cfg) {
        int h = cfg.getRelistHours();
        return Component.literal("Relist Duration: §6" + (h == 0 ? "Unchanged" : h < 48 ? h + (h == 1 ? " Hour" : " Hours")
                : h / 24 + " Days"));
    }

    private static Component maxBuysText(AhFlipConfig cfg) {
        int n = cfg.getMacroMaxBuys();
        return Component.literal("Max Buys Per Session: §6" + (n == 0 ? "Infinite" : n));
    }
}
