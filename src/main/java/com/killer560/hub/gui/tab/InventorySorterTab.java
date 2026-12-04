package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.invsort.InventoryLayoutStore;
import com.killer560.hub.invsort.InventorySorterConfig;
import com.killer560.hub.invsort.InventorySorterScreen;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Auto Inventory Sorter settings (rebuilt 2026-10-08 to killer560's list: "There should be the toggle, a button to open
 * a menu that has the inventories you saved shown ... You should be able to set keybinds to swap to different
 * inventories ... it should have a slider for ticks between sorting ... Have a random slider"). Layouts are made,
 * renamed and deleted in {@link InventorySorterScreen} ({@code /invsort}); this tab is the switch, the menu button,
 * the two pacing sliders and one key per saved layout.
 */
public class InventorySorterTab extends BaseTab implements KeyCaptureTab {

    /** The layout whose key is being captured, {@link #OPEN_MENU} for the menu key, or null. */
    private String capturingFor;
    /** Not a legal layout name (validateName refuses it), so it can never collide with one. */
    private static final String OPEN_MENU = "/open-menu";
    private static final String DUMP_KEY = "/dump-key";

    public InventorySorterTab() {
        super("Inventory Sorter");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public boolean isListeningForKey() {
        return capturingFor != null;
    }

    @Override
    public void cancelKeyCapture() {
        capturingFor = null;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        if (capturingFor == null) {
            return;
        }
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();
        int code = keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode;
        if (DUMP_KEY.equals(capturingFor)) {
            cfg.setDumpKey(code);
        } else if (OPEN_MENU.equals(capturingFor)) {
            cfg.setOpenMenuKey(code);
        } else {
            cfg.setLayoutKey(capturingFor, code);
        }
        cfg.save();
        capturingFor = null;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();

        if (masterClosed(widgets, "Auto Inventory Sorter", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(com.killer560.hub.gui.ScreenThemes.button("invsort", contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Layouts"), btn -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null) {
                        mc.setScreenAndShow(new InventorySorterScreen(com.killer560.hub.compat.McCompat.screen(mc)));
                    }
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 22;

        // A key that opens the layouts menu (killer560, 2026-11-01).
        boolean openListening = OPEN_MENU.equals(capturingFor);
        widgets.add(SettingsButtonWidget.builder(Component.literal(openListening ? "Press any key..."
                        : "Open Menu Key: " + CommandKeybindsTab.bindName(cfg.getOpenMenuKey())), btn -> {
                    capturingFor = OPEN_MENU;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        widgets.add(onOffButton("Fetch Missing From Sacks", cfg::isFetchSacks, cfg::setFetchSacks, cfg::save, requestRebuild,
                contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(onOffButton("Sell/Drop Listed Items Before Sorting", cfg::isSellDropFirst, cfg::setSellDropFirst, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        // Dump Into Chest (killer560, 2026-11-04).
        widgets.add(onOffButton("Dump Button On Chests", cfg::isDumpButton, cfg::setDumpButton, cfg::save, requestRebuild,
                contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Dump Hotbar", cfg::isDumpHotbar, cfg::setDumpHotbar, cfg::save, requestRebuild,
                contentX, y, contentWidth, 18));
        y += 22;
        boolean dumpListening = DUMP_KEY.equals(capturingFor);
        widgets.add(SettingsButtonWidget.builder(Component.literal(dumpListening ? "Press any key..."
                        : "Dump Key: " + CommandKeybindsTab.bindName(cfg.getDumpKey())), btn -> {
                    capturingFor = DUMP_KEY;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        y += 4;

        widgets.add(tickSlider(contentX, y, contentWidth, "Ticks Between Moves", cfg.getTicksBetweenMoves(),
                InventorySorterConfig.MIN_TICKS, InventorySorterConfig.MAX_TICKS, v -> {
                    cfg.setTicksBetweenMoves(v);
                    ThemedSliderButton.saveOnRelease(() -> cfg.save());
                }));
        y += 22;
        widgets.add(tickSlider(contentX, y, contentWidth, "Random Extra Ticks", cfg.getRandomExtraTicks(),
                0, InventorySorterConfig.MAX_RANDOM_TICKS, v -> {
                    cfg.setRandomExtraTicks(v);
                    ThemedSliderButton.saveOnRelease(() -> cfg.save());
                }));
        y += 26;

        // One key per saved layout.
        for (String name : InventoryLayoutStore.getInstance().listNames()) {
            boolean listening = name.equals(capturingFor);
            String label = listening ? "Press any key..."
                    : "Layout Key: " + name + " - " + CommandKeybindsTab.bindName(cfg.getLayoutKey(name));
            widgets.add(SettingsButtonWidget.builder(Component.literal(label), btn -> {
                        capturingFor = name;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 20;
        }

        // Cheat block (coordinator, 2026-11-01): Instant sends clicks with no inventory open and no close - the shape
        // that got him limboed for "Bad client inventory move" (killer560s-mod-logs/invwalk-legit-model.md). Compiled out
        // of the legit build.
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            y += 6;
            widgets.add(com.killer560.hub.gui.SectionHeaders.row(contentX, y, contentWidth, "Instant", true));
            y += 16;
            widgets.add(onOffButton("Instant (0-tick)", cfg::isInstantRaw, cfg::setInstant, cfg::save, requestRebuild,
                    contentX, y, contentWidth, 18));
            y += 22;
        }
        return widgets;
    }

    private static ThemedSliderButton tickSlider(int x, int y, int width, String label, int current, int min, int max,
                                                 IntConsumer setter) {
        double norm = max == min ? 0.0 : (current - min) / (double) (max - min);
        return new ThemedSliderButton(x, y, width, 18, tickLabel(label, current), Math.max(0.0, Math.min(1.0, norm))) {
            private int value() {
                return min + (int) Math.round(this.value * (max - min));
            }

            @Override
            protected void updateMessage() {
                setMessage(tickLabel(label, value()));
            }

            @Override
            protected void applyValue() {
                setter.accept(value());
            }
        };
    }

    private static Component tickLabel(String label, int ticks) {
        return Component.literal(label + ": " + ticks + (ticks == 1 ? " tick" : " ticks"));
    }
}
