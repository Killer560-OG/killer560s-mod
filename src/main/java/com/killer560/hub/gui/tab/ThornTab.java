package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.thorn.ThornConfig;
import com.killer560.hub.thorn.ThornFeature;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import com.killer560.hub.compat.McCompat;

/** Thorn (F4/M4 boss) settings - see {@link ThornFeature}. Spirit Bear counter, Thorn ESP and stun-spot waypoints; the
 *  cheat build adds the through-walls switches and Thorn Triggerbot in its red section at the bottom. */
public class ThornTab extends BaseTab {

    public ThornTab() {
        super("Thorn (F4)");
    }

    /** The card is ON while any part is on, OFF only when all are; turning it on turns on the Spirit Bear HUD. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Spirit Bear HUD", "Overkill Chat",
                "Thorn Highlight", "Spirit Bear Highlight", "Spirit Mob Highlight", "Spirit Bow Highlight",
                "Stun Spot Waypoints", "All Mobs Through Walls", "Bats Through Walls", "Thorn Triggerbot");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ThornConfig cfg = ThornConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        boolean cheat = com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED;
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int col2X = contentX + colW + gap;
        int y = contentY;

        // No switch over the whole tab: the counter, each highlight and the stun spots are independent; the card is ON while any is.

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Spirit Bear Counter", false));
        y += 16;
        widgets.add(toggle(contentX, y, colW, "Spirit Bear HUD", cfg::getBearHudRaw, cfg::setBearHud));
        widgets.add(toggle(col2X, y, colW, "Show Overkill", cfg::getShowOverkillRaw, cfg::setShowOverkill));
        y += 22;
        widgets.add(toggle(contentX, y, colW, "Overkill Chat", cfg::getOverkillChatRaw, cfg::setOverkillChat));
        widgets.add(toggle(col2X, y, colW, "Overkill To Party", cfg::getOverkillToPartyRaw, cfg::setOverkillToParty));
        y += 28;

        // ---- Thorn Highlights (depth-tested unless the cheat-only Through Walls is on) ----
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Thorn Highlights", false));
        y += 16;
        targetRow(widgets, contentX, col2X, y, colW, "Thorn Highlight", cfg::getThornEspRaw, cfg::setThornEsp,
                "Thorn", cfg::getThornColor, cfg::setThornColor, ThornConfig.DEFAULT_THORN_COLOR);
        y += 22;
        targetRow(widgets, contentX, col2X, y, colW, "Spirit Bear Highlight", cfg::getBearEspRaw, cfg::setBearEsp,
                "Spirit Bear", cfg::getBearColor, cfg::setBearColor, ThornConfig.DEFAULT_BEAR_COLOR);
        y += 22;
        targetRow(widgets, contentX, col2X, y, colW, "Spirit Mob Highlight", cfg::getMobEspRaw, cfg::setMobEsp,
                "Spirit Mob", cfg::getMobColor, cfg::setMobColor, ThornConfig.DEFAULT_MOB_COLOR);
        y += 22;
        targetRow(widgets, contentX, col2X, y, colW, "Spirit Bow Highlight", cfg::getBowEspRaw, cfg::setBowEsp,
                "Spirit Bow", cfg::getBowColor, cfg::setBowColor, ThornConfig.DEFAULT_BOW_COLOR);
        y += 22;
        widgets.add(SettingsButtonWidget.cycling(Component.literal("Thorn ESP Style: §b" + cfg.getStyle().label), (btn, dir) -> {
                    cfg.cycleStyle(dir);
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, colW, 18).build());
        if (cfg.getStyle() != ThornConfig.Style.GLOW) {
            float min = ThornConfig.MIN_LINE_WIDTH;
            float max = ThornConfig.MAX_LINE_WIDTH;
            widgets.add(new ThemedSliderButton(col2X, y, colW, 18, lineWidthText(cfg), (cfg.getLineWidth() - min) / (max - min)) {
                @Override
                protected void updateMessage() {
                    setMessage(lineWidthText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setLineWidth((float) (min + this.value * (max - min)));
                    saveOnRelease(() -> cfg.save());
                }
            });
        }
        y += 28;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Stun Spots", false));
        y += 16;
        widgets.add(toggle(contentX, y, colW, "Stun Spot Waypoints", cfg::getStunSpotsRaw, cfg::setStunSpots));
        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Stun Spot Color", cfg.getStunSpotColor()), btn ->
                McCompat.setScreen(mc, new ColorPickerScreen(McCompat.screen(mc), "Stun Spot Color", cfg.getStunSpotColor(),
                        ThornConfig.DEFAULT_STUN_SPOT_COLOR, argb -> {
                    cfg.setStunSpotColor(argb);
                    cfg.save();
                }))).bounds(col2X, y, colW, 18).build());
        y += 22;
        widgets.add(toggle(contentX, y, colW, "Stun Spot Labels", cfg::isStunSpotLabels, cfg::setStunSpotLabels));
        widgets.add(toggle(col2X, y, colW, "Class Adaptive Spots", cfg::isStunSpotsAdaptive, cfg::setStunSpotsAdaptive));
        y += 22;
        y = BoxStyleRows.add(widgets, com.killer560.hub.util.BoxStyles.STUN_SPOTS, contentX, y, contentWidth);
        widgets.add(SettingsButtonWidget.builder(Component.literal("Add Stun Spot Here"), btn -> {
                    if (mc.player == null) {
                        return;
                    }
                    var pos = mc.player.blockPosition();
                    String floor = ThornFeature.thornFloor();
                    int n = cfg.getStunSpots().size() + 1;
                    cfg.addStunSpot(new ThornConfig.StunSpot(pos.getX(), pos.getY(), pos.getZ(), "Stun " + n,
                            floor == null ? "ANY" : floor));
                    cfg.save();
                    ModChat.send("Thorn", ModChat.text("Added stun spot " + n + " at "),
                            ModChat.value(pos.getX() + ", " + pos.getY() + ", " + pos.getZ()),
                            ModChat.dim(" (" + (floor == null ? "ANY" : floor) + ")"));
                    requestRebuild.run();
                }).bounds(contentX, y, colW, 18).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Remove Last Stun Spot: " + cfg.getStunSpots().size() + " saved"), btn -> {
                    if (cfg.removeLastStunSpot()) {
                        cfg.save();
                    }
                    requestRebuild.run();
                }).bounds(col2X, y, colW, 18).build());
        y += 28;

        // Cheat build: at the bottom of the tab, below every legit section.
        if (cheat) {
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Cheat Build - Thorn", true));
            y += 16;
            widgets.add(toggle(contentX, y, colW, "Thorn ESP Through Walls", cfg::getThroughWallsRaw, cfg::setThroughWalls));
            y += 22;
            widgets.add(toggle(contentX, y, colW, "All Mobs Through Walls", cfg::getAllMobsThroughWallsRaw, cfg::setAllMobsThroughWalls));
            widgets.add(toggle(col2X, y, colW, "Bats Through Walls", cfg::getBatsThroughWallsRaw, cfg::setBatsThroughWalls));
            y += 22;
            // Thorn Triggerbot: same config keys as its old own card; its toggle key keeps that card's id (ModuleKeybinds.THORN_TRIGGERBOT_ID), so a bind carries over.
            widgets.add(onOffButton("Thorn Triggerbot", cfg::isTriggerbotRaw, cfg::setTriggerbot, cfg::save, requestRebuild,
                    contentX, y, colW, 18));
            if (cfg.isTriggerbotRaw() || isSearchScan()) {
                widgets.add(toggle(col2X, y, colW, "Only When Aimed At Thorn", cfg::isTriggerbotAimed, cfg::setTriggerbotAimed));
            }
            y += 22;
            widgets.add(com.killer560.hub.gui.ModuleKeybinds.row(com.killer560.hub.gui.ModuleKeybinds.THORN_TRIGGERBOT_ID,
                    contentX, y, contentWidth));
        }
        dependents(widgets, requestRebuild, "Stun Spot Waypoints", cfg.getStunSpotsRaw(), "Stun Spot Color", "Stun Spot Labels", "Class Adaptive Spots", "Add Stun Spot Here", "Remove Last Stun Spot*");
        dependents(widgets, requestRebuild, "Thorn Highlight", cfg.getThornEspRaw(), "Thorn ESP Through Walls");
        dependents(widgets, requestRebuild, "Thorn Highlight|Spirit Bear Highlight|Spirit Mob Highlight|Spirit Bow Highlight", cfg.getThornEspRaw() || cfg.getBearEspRaw() || cfg.getMobEspRaw() || cfg.getBowEspRaw(), "Thorn ESP Style", "Thorn ESP Line Width");
        dependents(widgets, requestRebuild, "Thorn Highlight", "Thorn Color");
        dependents(widgets, requestRebuild, "Spirit Bear Highlight", "Spirit Bear Color");
        dependents(widgets, requestRebuild, "Spirit Mob Highlight", "Spirit Mob Color");
        dependents(widgets, requestRebuild, "Spirit Bow Highlight", "Spirit Bow Color");
        dependents(widgets, requestRebuild,
                "Thorn Highlight|Spirit Bear Highlight|Spirit Mob Highlight|Spirit Bow Highlight", "Thorn ESP Style",
                "Thorn ESP Line Width");
        dependents(widgets, requestRebuild, "Thorn Triggerbot", "Only When Aimed At Thorn");
        dependents(widgets, requestRebuild, "Stun Spot Waypoints", "Box Style", "Fill Opacity");
        return widgets;
    }

    private static AbstractWidget toggle(int x, int y, int width, String label, BooleanSupplier getter, Consumer<Boolean> setter) {
        return onOffButton(label, getter, setter, () -> ThornConfig.getInstance().save(), null, x, y, width, 18);
    }

    private static void targetRow(List<AbstractWidget> widgets, int x, int col2X, int y, int width, String name,
                                  BooleanSupplier getter, Consumer<Boolean> setter, String colorName,
                                  IntSupplier colorGetter, IntConsumer colorSetter, int defaultColor) {
        widgets.add(toggle(x, y, width, name, getter, setter));
        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label(colorName + " Color", colorGetter.getAsInt()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), colorName + " Color",
                            colorGetter.getAsInt(), defaultColor, argb -> {
                        colorSetter.accept(argb);
                        ThornConfig.getInstance().save();
                    }));
                }).bounds(col2X, y, width, 18).build());
    }

    private static Component lineWidthText(ThornConfig cfg) {
        return Component.literal(String.format(Locale.US, "Thorn ESP Line Width: %.1f", cfg.getLineWidth()));
    }
}
