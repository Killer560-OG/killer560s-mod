package com.killer560.hub.gui.tab;

import com.killer560.hub.bloodcamp.BloodCampConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Auto Blood Camp: Blood Camp's cheat-build automation (Trigger Bot, Aura, and the Trigger Bot's timing). Both act on
 *  Blood Camp's own predictions, so they need Blood Camp itself ON; the note below says so when it is OFF. */
public class AutoBloodCampTab extends BaseTab {

    public AutoBloodCampTab() {
        super("Auto Blood Camp");
    }

    /** Only added to its category behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} - red title. */
    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** The card is ON while any of its features is, OFF only when all are: Trigger Bot and Aura are separate automations. */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Trigger Bot", "Aura");
    }

    /** True while the menu search builds the page: every row is built, so the search finds Trigger Offset (and the rest of
     *  the Attack Speed group) whatever Never Miss and the switches say. */
    private boolean scanningForSearch;

    @Override
    public List<String> searchHits(String query) {
        scanningForSearch = true;
        try {
            return super.searchHits(query);
        } finally {
            scanningForSearch = false;
        }
    }

    @Override
    protected boolean widgetsMatchSearch(String query) {
        scanningForSearch = true;
        try {
            return super.widgetsMatchSearch(query);
        } finally {
            scanningForSearch = false;
        }
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        int y = contentY;
        BloodCampConfig cfg = BloodCampConfig.getInstance();
        if (!cfg.isEnabledRaw()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                    Component.literal("§7Needs Blood Camp ON (its own tab) - it predicts the mobs these act on."),
                    net.minecraft.client.Minecraft.getInstance().font));
            y += 16;
        }

        // One block per mode (header, switch, its settings), then the rows both use.
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Trigger Bot", true));
        y += 16;
        widgets.add(onOffButton("Trigger Bot", cfg::getTriggerBotRaw, cfg::setTriggerBotEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 26;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Aura", true));
        y += 16;
        widgets.add(SettingsButtonWidget.builder(onOff("Aura", cfg.getAuraRaw()), btn -> {
                    cfg.setAuraEnabled(!cfg.getAuraRaw());
                    cfg.save();
                    requestRebuild.run(); // shows or hides Freecam Mode
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        if (cfg.getAuraRaw() || scanningForSearch) {
            // Rotate = the humanized turn; No Rotate = Auto Simon Says' mechanism (body turned for one tick, camera held).
            widgets.add(SettingsButtonWidget.cycling(rotationText(cfg), (btn, dir) -> {
                        cfg.setAuraRotate(!cfg.isAuraRotate());
                        cfg.save();
                        btn.setMessage(rotationText(cfg));
                        requestRebuild.run(); // Freecam Mode shows only in Rotate
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 20;
            widgets.add(onOffButton("Kill Silverfish", cfg::isAuraSilverfish, cfg::setAuraSilverfish, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 20;
            widgets.add(onOffButton("Move Around", cfg::isMoveAround, cfg::setMoveAround, () -> {
                cfg.save();
                requestRebuild.run(); // its two rows show only while it is on
            }, null, contentX, y, contentWidth, 18));
            y += 20;
            if (cfg.isMoveAround() || scanningForSearch) {
                widgets.add(onOffButton("Wall Corner", cfg::isWallCorner, cfg::setWallCorner, cfg::save, null, contentX, y, contentWidth, 18));
                y += 20;
                widgets.add(onOffButton("Go To Portal When Done", cfg::isGoToPortal, cfg::setGoToPortal, cfg::save, null, contentX, y, contentWidth, 18));
                y += 20;
            }
        }
        if (cfg.getAuraRaw() && cfg.isAuraRotate() || scanningForSearch) {
            int speedSpan = BloodCampConfig.MAX_LOOK_SPEED - BloodCampConfig.MIN_LOOK_SPEED;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal("Look Speed: " + cfg.getAuraLookSpeed()),
                    (cfg.getAuraLookSpeed() - BloodCampConfig.MIN_LOOK_SPEED) / (double) speedSpan) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal("Look Speed: " + cfg.getAuraLookSpeed()));
                }

                @Override
                protected void applyValue() {
                    cfg.setAuraLookSpeed(BloodCampConfig.MIN_LOOK_SPEED + (int) Math.round(this.value * speedSpan));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 20;
            widgets.add(onOffButton("Freecam Mode", cfg::isAuraFreecam, cfg::setAuraFreecam, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 20;
            // aimbank-player-1127: the turn follows pre-made human turn paths (util/aimbank) instead of the formula.
            widgets.add(onOffButton("Human Turn Paths", cfg::isHumanTurnPaths, cfg::setHumanTurnPaths, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 20;
        }

        y += 6;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Shared Settings", true));
        y += 16;
        widgets.add(onOffButton("Mage Only", cfg::isMageOnly, cfg::setMageOnly, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Work Just Outside Blood Room", cfg::isWorkOutside, cfg::setWorkOutside, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Best Weapon", cfg::isBestWeapon, cfg::setBestWeapon, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;
        // Everything about WHEN a click goes (Auto Detect Lag, Trigger Offset, Never Miss) under one small red header.
        if (cfg.getTriggerBotRaw() || cfg.getAuraRaw() || scanningForSearch) {
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal("Miss Percent: " + cfg.getMissPercent() + "%"), cfg.getMissPercent() / 100.0) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal("Miss Percent: " + cfg.getMissPercent() + "%"));
                }

                @Override
                protected void applyValue() {
                    cfg.setMissPercent((int) Math.round(this.value * 100));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 20;
        }
        boolean timing = cfg.getTriggerBotRaw() || cfg.getAuraRaw() || scanningForSearch;
        if (timing) {
            y += 2;
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, ATTACK_SPEED_HEADER, true));
            y += 14;
        }

        // Auto Detect Lag and Trigger Offset act for the Aura too: its first click on a mob already goes at
        // triggerTargetTicks, and every click waits for the kill timer moved by the offset (BloodCampFeature#tick).
        if (timing) {
            widgets.add(onOffButton("Auto Detect Lag", cfg::isAutoDetectLag, cfg::setAutoDetectLag, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 20;
        }

        // With Never Miss on, Trigger Offset does not apply (BloodCampFeature#effectiveTriggerOffsetTicks): the row is
        // hidden and the value kept. The search scan still builds it.
        if (timing && (!cfg.isNeverMiss() || scanningForSearch)) {

            // Ticks from the kill timer: negative (left) early, positive (right) late, default +1.
            int span = BloodCampConfig.MAX_TRIGGER_OFFSET_TICKS - BloodCampConfig.MIN_TRIGGER_OFFSET_TICKS;
            double offsetNorm = (cfg.getTriggerOffsetTicks() - BloodCampConfig.MIN_TRIGGER_OFFSET_TICKS) / (double) span;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal(offsetLabel(cfg.getTriggerOffsetTicks())), offsetNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal(offsetLabel(cfg.getTriggerOffsetTicks())));
                }

                @Override
                protected void applyValue() {
                    cfg.setTriggerOffsetTicks(BloodCampConfig.MIN_TRIGGER_OFFSET_TICKS
                            + (int) Math.round(this.value * span));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 20;
        }

        if (timing) {
            // Never Miss attacks the tick the mob is detected, not when it is expected to spawn; rebuilds to hide or show Trigger Offset.
            widgets.add(onOffButton("Never Miss", cfg::isNeverMiss, cfg::setNeverMiss, cfg::save,
                    requestRebuild, contentX, y, contentWidth, 18));
            y += 20;
        }

        return widgets;
    }

    /** The small section header over the attack timing settings. */
    static final String ATTACK_SPEED_HEADER = "Attack Speed";

    /** "Trigger Offset: +1t (late)" - which way the click moves from the kill timer. */
    static String offsetLabel(int ticks) {
        String dir = ticks > 0 ? " (late)" : ticks < 0 ? " (early)" : "";
        return "Trigger Offset: " + (ticks > 0 ? "+" : "") + ticks + " ticks" + dir;
    }

    private static Component rotationText(BloodCampConfig cfg) {
        return Component.literal(cfg.isAuraRotate() ? "Rotation: §bRotate" : "Rotation: §bNo Rotate");
    }
}
