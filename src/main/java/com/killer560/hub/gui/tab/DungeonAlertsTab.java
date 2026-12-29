package com.killer560.hub.gui.tab;

import com.killer560.hub.dungeonalerts.DungeonAlertsConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Dungeon Alerts pack settings (see {@code com.killer560.hub.dungeonalerts}); every change is saved immediately. Secret Sound,
 *  Terracotta Timer, Spring Boots Overlay and Class Colors have their own tabs on the same {@link DungeonAlertsConfig}. */
public class DungeonAlertsTab extends BaseTab {

    private static final int ORANGE = 0xFFCC6600;

    public DungeonAlertsTab() {
        super("Dungeon Alerts");
    }

    /** The card is ON while either alert is, OFF only when both are. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Shadow Assassin Alert", "Room Alerts", "Key Spawn Alert", "Rare Room Alerts", "Rare Drop Alerts",
                "Stacking Alert", "Wither King Statue Box", "Dimensional Slash Alert");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        int gap = 8;
        int half = (contentWidth - gap) / 2;
        int colB = contentX + half + gap;
        int[] y = {contentY};

        header(w, contentX, y, contentWidth, "Shadow Assassin Alert");
        master(w, contentX, y, contentWidth, "Shadow Assassin Alert", () -> cfg.shadowAssassinEnabled,
                v -> cfg.shadowAssassinEnabled = v, requestRebuild);
        if (cfg.shadowAssassinEnabled || isSearchScan()) {
            colorButton(w, contentX, y[0], contentWidth, "Alert Color", () -> cfg.shadowAssassinColor,
                    v -> cfg.shadowAssassinColor = v, DungeonAlertsConfig.DEFAULT_SHADOW_ASSASSIN_COLOR);
            y[0] += 24;
        }

        // --- Room Alerts --- only Room Cleared + Secrets Done now - see RoomAlerts.
        header(w, contentX, y, contentWidth, "Room Alerts");
        master(w, contentX, y, contentWidth, "Room Alerts", () -> cfg.roomAlertsEnabled, v -> cfg.roomAlertsEnabled = v, requestRebuild);
        sound(w, contentX, y, contentWidth, "Room Alert Sound", () -> cfg.roomAlertsSound, v -> cfg.roomAlertsSound = v);
        if (cfg.roomAlertsEnabled || isSearchScan()) {
            toggle(w, contentX, y[0], half, "Room Cleared", () -> cfg.roomAlertsRoomCleared, v -> cfg.roomAlertsRoomCleared = v);
            toggle(w, colB, y[0], half, "Secrets Done", () -> cfg.roomAlertsSecretsDone, v -> cfg.roomAlertsSecretsDone = v);
            y[0] += 22;
            colorButton(w, contentX, y[0], half, "Cleared Color", () -> cfg.roomAlertsClearedColor,
                    v -> cfg.roomAlertsClearedColor = v, DungeonAlertsConfig.DEFAULT_ROOM_ALERT_COLOR);
            colorButton(w, colB, y[0], half, "Secrets Color", () -> cfg.roomAlertsSecretsColor,
                    v -> cfg.roomAlertsSecretsColor = v, DungeonAlertsConfig.DEFAULT_ROOM_ALERT_COLOR);
            y[0] += 22;
            w.add(new ThemedSliderButton(contentX, y[0], contentWidth, 18, displayLabel(cfg), (cfg.roomAlertsDisplaySeconds - 0.5) / 2.5) {
                @Override
                protected void updateMessage() {
                    setMessage(displayLabel(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.roomAlertsDisplaySeconds = Math.round((0.5 + this.value * 2.5) * 10) / 10f;
                    saveOnRelease(() -> cfg.save());
                }
            });
            y[0] += 24;
        }

        // --- Key Spawn Alert --- a title when a Wither or Blood Key appears; see KeySpawnAlert.
        header(w, contentX, y, contentWidth, "Key Spawn Alert");
        master(w, contentX, y, contentWidth, "Key Spawn Alert", cfg::isKeySpawnAlert, cfg::setKeySpawnAlert, requestRebuild);
        sound(w, contentX, y, contentWidth, "Key Spawn Sound", () -> cfg.keySpawnSound, v -> cfg.keySpawnSound = v);

        // --- Rare Room, Rare Drop and the two Wither King alerts.
        header(w, contentX, y, contentWidth, "Rare Room Alerts");
        master(w, contentX, y, contentWidth, "Rare Room Alerts", () -> cfg.rareRoomAlert, v -> cfg.rareRoomAlert = v, requestRebuild);
        sound(w, contentX, y, contentWidth, "Rare Room Sound", () -> cfg.rareRoomSound, v -> cfg.rareRoomSound = v);
        header(w, contentX, y, contentWidth, "Rare Drop Alerts");
        master(w, contentX, y, contentWidth, "Rare Drop Alerts", () -> cfg.rareDropAlert, v -> cfg.rareDropAlert = v, requestRebuild);
        sound(w, contentX, y, contentWidth, "Rare Drop Sound", () -> cfg.rareDropSound, v -> cfg.rareDropSound = v);

        // --- Stacking Alert --- you and a teammate clearing the same room; see StackAlert.
        header(w, contentX, y, contentWidth, "Stacking Alert");
        master(w, contentX, y, contentWidth, "Stacking Alert", () -> cfg.stackAlert, v -> cfg.stackAlert = v, requestRebuild);
        sound(w, contentX, y, contentWidth, "Stacking Sound", () -> cfg.stackSound, v -> cfg.stackSound = v);
        if (cfg.stackAlert || isSearchScan()) {
            toggle(w, contentX, y[0], half, "Teammates Too", () -> cfg.stackOthers, v -> cfg.stackOthers = v);
            int range = DungeonAlertsConfig.MAX_STACK_SECONDS - DungeonAlertsConfig.MIN_STACK_SECONDS;
            w.add(new ThemedSliderButton(colB, y[0], half, 18, stackDelayLabel(cfg),
                    (cfg.stackSeconds - DungeonAlertsConfig.MIN_STACK_SECONDS) / (double) range) {
                @Override
                protected void updateMessage() {
                    setMessage(stackDelayLabel(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.stackSeconds = DungeonAlertsConfig.MIN_STACK_SECONDS + (int) Math.round(this.value * range);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y[0] += 24;
        }

        header(w, contentX, y, contentWidth, "Wither King (M7)");
        master(w, contentX, y, contentWidth, "Wither King Statue Box", () -> cfg.witherKingStatueBox, v -> cfg.witherKingStatueBox = v, requestRebuild);
        y[0] = BoxStyleRows.add(w, com.killer560.hub.util.BoxStyles.WITHER_KING, contentX, y[0], contentWidth);
        master(w, contentX, y, contentWidth, "Dimensional Slash Alert", () -> cfg.dimensionalSlashAlert, v -> cfg.dimensionalSlashAlert = v, requestRebuild);
        sound(w, contentX, y, contentWidth, "Dimensional Slash Sound", () -> cfg.dimensionalSlashSound, v -> cfg.dimensionalSlashSound = v);

        dependents(w, requestRebuild, "Wither King Statue Box", "Box Style", "Fill Opacity");
        return w;
    }

    private static void header(List<AbstractWidget> w, int x, int[] y, int width, String title) {
        y[0] += 4;
        w.add(new StringWidget(x, y[0], width, 12, Component.literal(title).withStyle(
                net.minecraft.network.chat.Style.EMPTY.withColor(net.minecraft.network.chat.TextColor.fromRgb(ThemeAccent.accent(ORANGE) & 0xFFFFFF))),
                Minecraft.getInstance().font));
        y[0] += 14;
    }

    private static void master(List<AbstractWidget> w, int x, int[] y, int width, String label, Supplier<Boolean> get,
                               Consumer<Boolean> set, Runnable requestRebuild) {
        w.add(onOffButton(label,
                get::get, set, () -> DungeonAlertsConfig.getInstance().save(), requestRebuild, x, y[0], width, 20));
        y[0] += 24;
    }

    private static void sound(List<AbstractWidget> w, int x, int[] y, int width, String label, Supplier<Boolean> get,
                              Consumer<Boolean> set) {
        toggle(w, x, y[0], width, label, get, set);
        y[0] += 22;
    }

    private static void toggle(List<AbstractWidget> w, int x, int y, int width, String label, Supplier<Boolean> get,
                               Consumer<Boolean> set) {
        w.add(SettingsButtonWidget.builder(onOff(label, get.get()), btn -> {
                    boolean now = !get.get();
                    set.accept(now);
                    DungeonAlertsConfig.getInstance().save();
                    btn.setMessage(onOff(label, now));
                }).bounds(x, y, width, 18).build());
    }

    private static void colorButton(List<AbstractWidget> w, int x, int y, int width, String label,
                                    java.util.function.IntSupplier get, java.util.function.IntConsumer set, int defaultRgb) {
        w.add(SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label(label, get.getAsInt()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    com.killer560.hub.compat.McCompat.setScreen(client, new com.killer560.hub.gui.ColorPickerScreen(
                            com.killer560.hub.compat.McCompat.screen(client), label, 0xFF000000 | get.getAsInt(),
                            0xFF000000 | defaultRgb, argb -> {
                        set.accept(argb & 0xFFFFFF);
                        DungeonAlertsConfig.getInstance().save();
                    }));
                }).bounds(x, y, width, 18).build());
    }

    private static Component stackDelayLabel(DungeonAlertsConfig cfg) {
        return Component.literal("Stacking Delay: " + cfg.stackSeconds + " s");
    }

    private static Component displayLabel(DungeonAlertsConfig cfg) {
        return Component.literal(String.format(Locale.US, "Display Time: %.1f s", cfg.roomAlertsDisplaySeconds));
    }
}
