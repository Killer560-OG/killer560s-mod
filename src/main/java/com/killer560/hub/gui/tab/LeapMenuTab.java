package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.fastleap.FastLeapSection;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.leapmenu.LeapOrderScreen;
import com.killer560.hub.leapmessage.LeapMessageConfig;
import com.killer560.hub.spiritleap.SpiritLeapOverlayConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/**
 * Spirit Leap settings: the custom leap menu, the Leap Order editor ({@link LeapOrderScreen}) and Leap Message.
 * All legit; the cheat-only Fast Leap lives in {@link FastLeapTab}. The Leaping To box gets a full-width line of its own.
 */
public class LeapMenuTab extends BaseTab {

    private static final int ROW = FastLeapSection.ROW;
    private static final int GAP = FastLeapSection.GAP;
    private static final int HEADER_H = 14;
    private static final int SECTION_GAP = 10;
    private static final int SET_W = 56;

    public LeapMenuTab() {
        super("Leap Menu");
    }

    /** The card is ON while any of its features is, OFF only when all are. */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Custom Leap Menu", "Show Who Is In Core", "Leap Message Enabled", "Queue Leap");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        y = buildCustomMenuSection(widgets, contentX, y, contentWidth, requestRebuild);
        y = buildCoreSection(widgets, contentX, y, contentWidth, requestRebuild);
        y = buildLeapMessageSection(widgets, contentX, y, contentWidth, requestRebuild);
        com.killer560.hub.gui.ScreenThemes.append(widgets, LeapOrderScreen.THEME_ID, contentX, contentWidth, y);
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            // cheat-only rows at the very bottom, under the red Cheat header
            int cy = y;
            for (AbstractWidget w : widgets) {
                cy = Math.max(cy, w.getY() + w.getHeight() + SECTION_GAP);
            }
            widgets.add(sectionHeader(contentX, cy, contentWidth, "Cheat", true));
            SpiritLeapOverlayConfig cfg = SpiritLeapOverlayConfig.getInstance();
            widgets.add(onOffButton("Queue Leap", cfg::isQueueLeapSetting, cfg::setQueueLeap, cfg::save,
                    null, contentX, cy + HEADER_H, Math.max(1, contentWidth), ROW));
        }

        return widgets;
    }

    private int buildCustomMenuSection(List<AbstractWidget> widgets, int x, int y, int width, Runnable requestRebuild) {
        widgets.add(sectionHeader(x, y, width, "Custom Leap Menu", false));
        y += HEADER_H;

        int half = (width - GAP) / 2;
        int rightX = x + half + GAP;
        int rightW = Math.max(1, width - half - GAP);

        SpiritLeapOverlayConfig cfg = SpiritLeapOverlayConfig.getInstance();
        widgets.add(onOffButton("Custom Leap Menu", cfg::isEnabled, cfg::setEnabled, cfg::save,
                requestRebuild, x, y, half, ROW));
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Custom Leap Order Editor"), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    client.setScreenAndShow(new LeapOrderScreen(McCompat.screen(client)));
                }).bounds(rightX, y, rightW, ROW).build());
        y += ROW + GAP;

        widgets.add(SettingsButtonWidget.cycling(LeapOrderScreen.defaultOrderText(), (btn, dir) -> {
                    com.killer560.hub.leapmenu.LeapMenuConfig order = com.killer560.hub.leapmenu.LeapMenuConfig.getInstance();
                    order.setDefaultOrder(SettingsButtonWidget.step(order.getDefaultOrder(), dir));
                    order.save();
                    btn.setMessage(LeapOrderScreen.defaultOrderText());
                }).bounds(x, y, Math.max(1, width), ROW).build());
        y += ROW + GAP;

        com.killer560.hub.leapmenu.LeapMenuConfig order = com.killer560.hub.leapmenu.LeapMenuConfig.getInstance();
        widgets.add(onOffButton("Show Leap Order Reset", order::isShowResetNotice, order::setShowResetNotice, order::save,
                null, x, y, Math.max(1, width), ROW));
        y += ROW + GAP;

        // The Leap Menu overlay follows the one Theme at the bottom of the tab (ScreenThemes.section).

        if (cfg.isEnabled()) {
            widgets.add(onOffButton("Use Class Colors", cfg::isUseClassColors, cfg::setUseClassColors, cfg::save,
                    null, x, y, half, ROW));

            float span = SpiritLeapOverlayConfig.MAX_SCALE - SpiritLeapOverlayConfig.MIN_SCALE;
            double scaleNormalized = (cfg.getScale() - SpiritLeapOverlayConfig.MIN_SCALE) / span;
            widgets.add(new ThemedSliderButton(rightX, y, rightW, ROW, scaleText(cfg), scaleNormalized) {
                @Override
                protected void updateMessage() {
                    setMessage(scaleText(cfg));
                }

                @Override
                protected void applyValue() {
                    // 50%..400% in 5% steps
                    float raw = SpiritLeapOverlayConfig.MIN_SCALE + (float) this.value * span;
                    cfg.setScale(Math.round(raw * 20.0f) / 20.0f);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += ROW + GAP;

            widgets.add(onOffButton("Show Player Heads", cfg::isShowHeads, cfg::setShowHeads, cfg::save,
                    null, x, y, half, ROW));
            // Leap Style is a switch: on = Map in Clear style, off = boxes (same saved "style" key).
            widgets.add(onOffButton("Show Map During Clear",
                    () -> cfg.getStyle() == SpiritLeapOverlayConfig.LeapStyle.MAP_IN_CLEAR,
                    v -> cfg.setStyle(v ? SpiritLeapOverlayConfig.LeapStyle.MAP_IN_CLEAR : SpiritLeapOverlayConfig.LeapStyle.BOXES),
                    cfg::save, null, rightX, y, rightW, ROW));
            y += ROW + GAP;
        }

        return y + SECTION_GAP;
    }

    /** Show Who Is In Core: its options show while the switch is on (or in a menu search). */
    private int buildCoreSection(List<AbstractWidget> widgets, int x, int y, int width, Runnable requestRebuild) {
        widgets.add(sectionHeader(x, y, width, "Who Is In Core", false));
        y += HEADER_H;
        SpiritLeapOverlayConfig cfg = SpiritLeapOverlayConfig.getInstance();
        widgets.add(onOffButton("Show Who Is In Core", cfg::isShowCore, cfg::setShowCore, cfg::save,
                requestRebuild, x, y, Math.max(1, width), ROW));
        y += ROW + GAP;
        if (cfg.isShowCore() || isSearchScan()) {
            int half = (width - GAP) / 2;
            widgets.add(onOffButton("Only Show Players In Core", cfg::isCoreOnly, cfg::setCoreOnly, cfg::save,
                    null, x, y, half, ROW));
            widgets.add(onOffButton("Highlight Core Quadrant", cfg::isCoreHighlight, cfg::setCoreHighlight, cfg::save,
                    requestRebuild, x + half + GAP, y, Math.max(1, width - half - GAP), ROW));
            y += ROW + GAP;
            if (cfg.isCoreHighlight() || isSearchScan()) {
                y = buildCoreColors(widgets, x, y, width, requestRebuild);
            }
        }
        return y + SECTION_GAP;
    }

    private static final String[] CORE_SPOTS = {"Top Left", "Top Right", "Bottom Left", "Bottom Right"};

    private int buildCoreColors(List<AbstractWidget> widgets, int x, int y, int width, Runnable requestRebuild) {
        SpiritLeapOverlayConfig cfg = SpiritLeapOverlayConfig.getInstance();
        int half = (width - GAP) / 2;
        int rightX = x + half + GAP;
        int rightW = Math.max(1, width - half - GAP);
        widgets.add(SettingsButtonWidget.cycling(Component.literal("Core Color: " + cfg.getCoreColorMode().label()),
                (btn, dir) -> {
                    cfg.setCoreColorMode(SettingsButtonWidget.step(cfg.getCoreColorMode(), dir));
                    cfg.save();
                    requestRebuild.run();
                }).bounds(x, y, half, ROW).build());
        widgets.add(steppedSlider(rightX, y, rightW, ROW, fillText(cfg), 0, 100, cfg.getCoreFillTransparency(), 5,
                v -> cfg.setCoreFillTransparency((int) v), () -> fillText(cfg), cfg::save));
        y += ROW + GAP;
        boolean scan = isSearchScan();
        if (scan || cfg.getCoreColorMode() == SpiritLeapOverlayConfig.CoreColorMode.CUSTOM) {
            y = coreColorRow(widgets, "Core", 0, x, y, half, rightX, rightW, requestRebuild);
        }
        if (scan || cfg.getCoreColorMode() == SpiritLeapOverlayConfig.CoreColorMode.PER_SPOT) {
            for (int spot = 0; spot < 4; spot++) {
                y = coreColorRow(widgets, CORE_SPOTS[spot], spot + 1, x, y, half, rightX, rightW, requestRebuild);
            }
        }
        return y;
    }

    private int coreColorRow(List<AbstractWidget> widgets, String name, int slot, int x, int y, int half, int rightX,
                             int rightW, Runnable requestRebuild) {
        widgets.add(coreColor(name + " Fill Color", true, slot, x, y, half, requestRebuild));
        widgets.add(coreColor(name + " Outline Color", false, slot, rightX, y, rightW, requestRebuild));
        return y + ROW + GAP;
    }

    /** A color not picked yet shows (and resets to) the menu theme's. */
    private AbstractWidget coreColor(String label, boolean fill, int slot, int x, int y, int w, Runnable requestRebuild) {
        SpiritLeapOverlayConfig cfg = SpiritLeapOverlayConfig.getInstance();
        com.killer560.hub.gui.OverlayPalette menu =
                com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.LEAP_MENU);
        int theme = menu == null ? com.killer560.hub.gui.ThemeAccent.accent(0xFFCC6600) : menu.accent();
        int now = cfg.getCoreColor(fill, slot);
        return com.killer560.hub.gui.ColorSwatch.button(label, now == 0 ? theme : now, theme, argb -> {
            cfg.setCoreColor(fill, slot, argb);
            cfg.save();
            requestRebuild.run();
        }, x, y, w);
    }

    private static Component fillText(SpiritLeapOverlayConfig cfg) {
        return Component.literal("Core Fill Transparency: " + cfg.getCoreFillTransparency() + "%");
    }

    private int buildLeapMessageSection(List<AbstractWidget> widgets, int x, int y, int width, Runnable requestRebuild) {
        widgets.add(sectionHeader(x, y, width, "Leap Message", false));
        y += HEADER_H;

        int half = (width - GAP) / 2;
        int rightX = x + half + GAP;
        int rightW = Math.max(1, width - half - GAP);
        widgets.add(SettingsButtonWidget.builder(leapMessageEnabledText(), btn -> {
                    LeapMessageConfig cfg = LeapMessageConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(leapMessageEnabledText());
                }).bounds(x, y, half, ROW).build());
        widgets.add(SettingsButtonWidget.builder(cringeText(), btn -> {
                    LeapMessageConfig cfg = LeapMessageConfig.getInstance();
                    cfg.setCringeEnabled(!cfg.isCringeEnabled());
                    cfg.save();
                    btn.setMessage(cringeText());
                }).bounds(rightX, y, rightW, ROW).build());
        y += ROW + GAP;

        widgets.add(SettingsButtonWidget.builder(leapingToText(), btn -> {
                    LeapMessageConfig cfg = LeapMessageConfig.getInstance();
                    cfg.setLeapingToEnabled(!cfg.isLeapingToEnabled());
                    cfg.save();
                    btn.setMessage(leapingToText());
                }).bounds(x, y, Math.max(1, width), ROW).build());
        y += ROW + GAP;

        // Set sits right of the field; the {name} reminder keeps its own line below. The "Leaping To message" label is also the SettingTooltips key.
        int msgW = Math.max(1, width - SET_W - GAP);
        y = boxLabelAbove(widgets, "Leaping To Message", x, y, width);
        CommitEditBox messageField = new CommitEditBox(Minecraft.getInstance().font, x, y, msgW, ROW,
                Component.literal("Leaping To Message"));
        messageField.setMaxLength(200);
        messageField.setValue(LeapMessageConfig.getInstance().getCustomMessage());
        messageField.setHint(Component.literal("§8{name} = player's IGN"));
        messageField.setResponder(text -> {
            LeapMessageConfig cfg = LeapMessageConfig.getInstance();
            cfg.setCustomMessage(text);
            cfg.save();
        });
        widgets.add(messageField);
        SettingsButtonWidget messageFieldSet = SettingsButtonWidget.builder(Component.literal("Set"), btn -> {
                    LeapMessageConfig cfg = LeapMessageConfig.getInstance();
                    cfg.setCustomMessage(messageField.getValue());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(x + msgW + GAP, y, SET_W, ROW).build();
        widgets.add(messageFieldSet);
        messageField.pressOnEnter(messageFieldSet);
        y += ROW + GAP;

        widgets.add(FastLeapSection.label(x, y, Math.max(1, width),
                "§7{name} becomes the IGN you leapt to"));
        return y + ROW + SECTION_GAP;
    }

    private static StringWidget sectionHeader(int x, int y, int width, String title, boolean cheatOnly) {
        return SectionHeaders.row(x, y, width, title, cheatOnly);
    }

    private static Component scaleText(SpiritLeapOverlayConfig cfg) {
        return Component.literal(String.format(Locale.US, "Scale: %.0f%%", cfg.getScale() * 100));
    }

    private static Component leapMessageEnabledText() {
        return onOff("Leap Message Enabled", LeapMessageConfig.getInstance().isEnabled());
    }

    private static Component cringeText() {
        return onOff("Cringe Message", LeapMessageConfig.getInstance().isCringeEnabled());
    }

    private static Component leapingToText() {
        return onOff("\"Leaping To\" Message", LeapMessageConfig.getInstance().isLeapingToEnabled());
    }
}
