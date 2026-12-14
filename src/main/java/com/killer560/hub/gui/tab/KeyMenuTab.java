package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.loadoutkeybinds.KeyMenuConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** The settings tab Loadout Keybinds and Wardrobe Keybinds share. {@code capturingIndex}:
 *  -1 none, 0-11 slot keys, 12 next page, 13 previous page, 14 the Open key. */
abstract class KeyMenuTab extends BaseTab implements KeyCaptureTab {

    private int capturingIndex = -1;

    KeyMenuTab(String name) {
        super(name);
    }

    abstract KeyMenuConfig config();

    /** The Open button's label. */
    abstract String openLabel();

    abstract void open();

    /** Rows only one of the menus has; returns the next free y. */
    int extraRows(List<AbstractWidget> widgets, int x, int y, int width) {
        return y;
    }

    @Override
    public boolean isListeningForKey() {
        return capturingIndex != -1;
    }

    @Override
    public void cancelKeyCapture() {
        capturingIndex = -1;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        applyCapture(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
    }

    /** Stored like every other mouse-capable bind ({@code KeyUtil.codeForMouseButton}), so side mouse buttons work. */
    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    @Override
    public void onMouseCaptured(int button) {
        applyCapture(com.killer560.hub.util.KeyUtil.codeForMouseButton(button));
    }

    private void applyCapture(int key) {
        KeyMenuConfig cfg = config();
        if (capturingIndex == 14) {
            cfg.setOpenKey(key);
        } else if (capturingIndex == 12) {
            cfg.setNextPageKey(key);
        } else if (capturingIndex == 13) {
            cfg.setPreviousPageKey(key);
        } else if (capturingIndex >= 0) {
            cfg.setSlotKey(capturingIndex, key);
        }
        capturingIndex = -1;
        cfg.save();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        KeyMenuConfig cfg = config();

        widgets.add(onOffButton(name, cfg::isEnabled, cfg::setEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 26;

        // Hypixel's command, sent below the client dispatcher (util/ServerCommands) so nothing client-side can catch it.
        // Shown whether or not the keybinds are on.
        widgets.add(SettingsButtonWidget.builder(Component.literal(openLabel()), btn -> open())
                .bounds(contentX, y, contentWidth, 20).build());
        y += 26;

        if (!cfg.isEnabled() && !isSearchScan()) {
            return widgets;
        }

        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        widgets.add(SettingsButtonWidget.builder(keyText(openLabel() + " Key", cfg.getOpenKey(), 14), btn -> {
                    capturingIndex = 14;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 24;

        widgets.add(SettingsButtonWidget.builder(keyText("Next Page", cfg.getNextPageKey(), 12), btn -> {
                    capturingIndex = 12;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(col2aX, y, col2W, 18).build());
        widgets.add(SettingsButtonWidget.builder(keyText("Previous Page", cfg.getPreviousPageKey(), 13), btn -> {
                    capturingIndex = 13;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(col2bX, y, col2W, 18).build());
        y += 24;

        widgets.add(SettingsButtonWidget.builder(onOff("Auto Close On Change", cfg.isAutoClose()), btn -> {
                    boolean now = !cfg.isAutoClose();
                    cfg.setAutoClose(now);
                    cfg.save();
                    btn.setMessage(onOff("Auto Close On Change", now));
                }).bounds(contentX, y, contentWidth, 18).build());
        y = extraRows(widgets, contentX, y + 24, contentWidth);

        // One row per slot: its key, then its mode (open the menu, swap, then close, or only swap while in the menu).
        for (int i = 0; i < cfg.slotCount(); i++) {
            int index = i;
            widgets.add(SettingsButtonWidget.builder(keyText("Slot " + (index + 1), cfg.getSlotKey(index), index), btn -> {
                        capturingIndex = index;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(col2aX, y, col2W, 18).build());
            widgets.add(SettingsButtonWidget.cycling(modeText(cfg, index), (btn, dir) -> {
                        cfg.setSlotMode(index, SettingsButtonWidget.step(cfg.getSlotMode(index), dir));
                        cfg.save();
                        btn.setMessage(modeText(cfg, index));
                    }).bounds(col2bX, y, col2W, 18).build());
            y += 20;
        }
        y += 6;

        widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal("§7Only In Menu keys need the menu open. Esc clears a bind."),
                Minecraft.getInstance().font));

        return widgets;
    }

    /** A slot's mode button's label; the testkit finds it by "Slot N Mode". */
    public static Component modeText(KeyMenuConfig cfg, int index) {
        return Component.literal("Slot " + (index + 1) + " Mode: " + cfg.getSlotMode(index).label());
    }

    private Component keyText(String label, int key, int index) {
        if (capturingIndex == index) {
            return Component.literal("Press any key...");
        }
        String name = key == -1 ? "Not Set" : com.killer560.hub.util.KeyUtil.bindDisplayName(key);
        return Component.literal(label + ": " + name);
    }
}
