package com.killer560.hub.gui.tab;

import com.killer560.hub.cheatutils.CheatUtilsConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.leveraura.LeverAuraConfig;
import com.killer560.hub.secrets.SecretTypes;
import com.killer560.hub.secrettrigger.SecretTriggerbotConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

/** Secret Aura settings plus the Lever Aura's. Two features share the tab, each with its own switch ({@link #masterToggles}): Secret Aura,
 *  and In Boss (the F7/M7 P3 levers). The S2 Lights device is its own tab ({@link LightsDeviceTab}). Backed by {@link CheatUtilsConfig}.
 *  Cheat build only: added to the Secrets folder behind {@code BuildVariant.CHEAT_FEATURES_ENABLED}, see {@link SecretsTab}. */
public class SecretAuraTab extends BaseTab {

    private static final int BTN_W = 220;

    public SecretAuraTab() {
        super("Secret Aura");
    }

    /** Only added to {@link SecretsTab} behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} - red title. */
    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** The card is ON while Secret Aura, In Boss or Secret Triggerbot is, OFF only when all are (separate features). */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Secret Aura", "In Boss", "Secret Triggerbot");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        int half = (contentWidth - 8) / 2;
        int[] y = {contentY};

        header(w, contentX, y, contentWidth, "Secret Aura (dungeons)");
        toggle(w, contentX, y, "Secret Aura", cfg::isSecretAuraEnabled, cfg::setSecretAuraEnabled, requestRebuild);
        if (cfg.isSecretAuraEnabled() || isSearchScan()) {
            toggle(w, contentX, y, "Chests", cfg::isAuraChests, cfg::setAuraChests, null);
            toggle(w, contentX, y, "Wither Essence", cfg::isAuraEssence, cfg::setAuraEssence, null);
            toggle(w, contentX, y, "Redstone Key", cfg::isAuraRedstoneKey, cfg::setAuraRedstoneKey, null);
            toggle(w, contentX, y, "Place Redstone Key", cfg::isAuraPlaceRedstoneKey, cfg::setAuraPlaceRedstoneKey, null);
            toggle(w, contentX, y, "Swing Hand", cfg::isAuraSwing, cfg::setAuraSwing, null);
            toggle(w, contentX, y, "Pause While Sneaking", cfg::isAuraPauseWhileSneaking, cfg::setAuraPauseWhileSneaking, null);
            slider(w, contentX, y[0], half, () -> String.format(Locale.US, "Range: %.1f", cfg.getAuraRange()),
                    (cfg.getAuraRange() - CheatUtilsConfig.MIN_AURA_RANGE) / (CheatUtilsConfig.MAX_AURA_RANGE - CheatUtilsConfig.MIN_AURA_RANGE),
                    v -> cfg.setAuraRange(CheatUtilsConfig.MIN_AURA_RANGE + v * (CheatUtilsConfig.MAX_AURA_RANGE - CheatUtilsConfig.MIN_AURA_RANGE)));
            slider(w, contentX + half + 8, y[0], half, () -> String.format(Locale.US, "Skull Range: %.1f", cfg.getAuraSkullRange()),
                    (cfg.getAuraSkullRange() - CheatUtilsConfig.MIN_AURA_RANGE) / (CheatUtilsConfig.MAX_AURA_SKULL_RANGE - CheatUtilsConfig.MIN_AURA_RANGE),
                    v -> cfg.setAuraSkullRange(CheatUtilsConfig.MIN_AURA_RANGE + v * (CheatUtilsConfig.MAX_AURA_SKULL_RANGE - CheatUtilsConfig.MIN_AURA_RANGE)));
            y[0] += 24;
            slider(w, contentX, y[0], BTN_W, () -> "Click Cooldown: " + cfg.getAuraCooldownMs() + " ms",
                    norm(cfg.getAuraCooldownMs(), CheatUtilsConfig.MIN_AURA_COOLDOWN_MS, CheatUtilsConfig.MAX_AURA_COOLDOWN_MS),
                    v -> cfg.setAuraCooldownMs(denorm(v, CheatUtilsConfig.MIN_AURA_COOLDOWN_MS, CheatUtilsConfig.MAX_AURA_COOLDOWN_MS)));
            y[0] += 24;
        }

        // Secret Aura and Lever Aura turn the body before a click (zero flags); No Rotate sends no look at all (flags Grim).
        header(w, contentX, y, contentWidth, "Aura Look");
        toggle(w, contentX, y, "No Rotate (flags Grim)", cfg::isAuraNoRotate, cfg::setAuraNoRotate, requestRebuild);
        if (cfg.isAuraNoRotate() || isSearchScan()) {
            toggle(w, contentX, y, "Only In Boss", cfg::isAuraNoRotateBossOnly, cfg::setAuraNoRotateBossOnly, null);
        }

        // Secret Triggerbot: same config; its toggle key keeps the old card id (ModuleKeybinds.SECRET_TRIGGERBOT_ID).
        triggerbot(w, contentX, y, contentWidth, half, requestRebuild);

        // Levers. In Rooms is Secret Aura's own (shown only while it is on). In Boss works with Secret Aura off; with it on the aura also
        // clicks the other F7 P3 levers.
        header(w, contentX, y, contentWidth, "Levers");
        if (cfg.isSecretAuraEnabled() || isSearchScan()) {
            toggle(w, contentX, y, "In Rooms", cfg::isAuraLevers, cfg::setAuraLevers, null);
        }
        toggle(w, contentX, y, "In Boss", cfg::isAuraBossLevers, cfg::setAuraBossLevers, requestRebuild);
        if (!cfg.isAuraBossLevers() && !isSearchScan()) {
            return w;
        }

        LeverAuraConfig lever = LeverAuraConfig.getInstance();
        Runnable saveLever = lever::save;
        header(w, contentX, y, contentWidth, "Section Levers");
        toggle(w, contentX, y, "P3 Levers", lever::isSectionLeversRaw, lever::setSectionLevers, requestRebuild, saveLever);
        if (lever.isSectionLeversRaw() || isSearchScan()) {
            toggle(w, contentX, y, "S2 Levers Early", lever::isSectionLeversEarlyRaw, lever::setSectionLeversEarly, null, saveLever);
        }

        toggle(w, contentX, y, "No-Look Lever Click (flags Grim)", lever::isNoLookClick, lever::setNoLookClick, null, saveLever);

        header(w, contentX, y, contentWidth, "Timing & Range");
        slider(w, contentX, y[0], BTN_W, () -> String.format(Locale.US, "Boss Lever Range: %.1f", lever.getRange()),
                (lever.getRange() - LeverAuraConfig.MIN_RANGE) / (LeverAuraConfig.MAX_RANGE - LeverAuraConfig.MIN_RANGE),
                v -> lever.setRange(LeverAuraConfig.MIN_RANGE + v * (LeverAuraConfig.MAX_RANGE - LeverAuraConfig.MIN_RANGE)),
                saveLever);
        y[0] += 24;
        slider(w, contentX, y[0], BTN_W, () -> "Boss Lever Cooldown: " + lever.getCooldownMs() + " ms",
                norm(lever.getCooldownMs(), LeverAuraConfig.MIN_COOLDOWN_MS, LeverAuraConfig.MAX_COOLDOWN_MS),
                v -> lever.setCooldownMs(denorm(v, LeverAuraConfig.MIN_COOLDOWN_MS, LeverAuraConfig.MAX_COOLDOWN_MS)), saveLever);
        y[0] += 24;
        toggle(w, contentX, y, "Boss Lever Swing Hand", lever::isSwingHand, lever::setSwingHand, null, saveLever);
        toggle(w, contentX, y, "Boss Lever Chat Feedback", lever::isChatFeedback, lever::setChatFeedback, null, saveLever);

        return w;
    }

    private static void triggerbot(List<AbstractWidget> w, int x, int[] y, int width, int half, Runnable rebuild) {
        SecretTriggerbotConfig t = SecretTriggerbotConfig.getInstance();
        header(w, x, y, width, "Secret Triggerbot (dungeons)");
        toggle(w, x, y, "Secret Triggerbot", t::isEnabled, t::setEnabled, rebuild, t::save);
        if (!t.isEnabled() && !isSearchScan()) {
            return;
        }
        typeRows(w, x, y, "Trigger ", t.types, t::save);
        slider(w, x, y[0], half, () -> "Delay: " + t.getDelayMs() + " ms",
                norm(t.getDelayMs(), 0, SecretTriggerbotConfig.MAX_DELAY_MS),
                v -> t.setDelayMs(denorm50(v, SecretTriggerbotConfig.MAX_DELAY_MS)), t::save);
        slider(w, x + half + 8, y[0], half, () -> "Cooldown: " + t.getCooldownMs() + " ms",
                norm(t.getCooldownMs(), 0, SecretTriggerbotConfig.MAX_COOLDOWN_MS),
                v -> t.setCooldownMs(denorm50(v, SecretTriggerbotConfig.MAX_COOLDOWN_MS)), t::save);
        y[0] += 24;
        toggle(w, x, y, "Swap To Slot", t::isSwapEnabled, t::setSwapEnabled, rebuild, t::save);
        if (t.isSwapEnabled() || isSearchScan()) {
            slider(w, x, y[0], half, () -> "Swap Slot: " + t.getSwapSlot(), (t.getSwapSlot() - 1) / 8.0,
                    v -> t.setSwapSlot(1 + (int) Math.round(v * 8)), t::save);
            w.add(onOffButton("Swap Back", t::isSwapBack, t::setSwapBack, t::save, null, x + half + 8, y[0], half, 20));
            y[0] += 24;
        }
        w.add(com.killer560.hub.gui.ModuleKeybinds.row(com.killer560.hub.gui.ModuleKeybinds.SECRET_TRIGGERBOT_ID, x, y[0], width));
        y[0] += 24;
    }

    /** One switch per secret type, levers split into rooms and boss. */
    static void typeRows(List<AbstractWidget> w, int x, int[] y, String prefix, SecretTypes t, Runnable save) {
        toggle(w, x, y, prefix + "Chests", () -> t.chests, v -> t.chests = v, null, save);
        toggle(w, x, y, prefix + "Wither Essence", () -> t.essence, v -> t.essence = v, null, save);
        toggle(w, x, y, prefix + "Redstone Key", () -> t.redstoneKey, v -> t.redstoneKey = v, null, save);
        toggle(w, x, y, prefix + "Levers In Rooms", () -> t.leversInRooms, v -> t.leversInRooms = v, null, save);
        toggle(w, x, y, prefix + "Levers In Boss", () -> t.leversInBoss, v -> t.leversInBoss = v, null, save);
    }

    private static double norm(int value, int min, int max) {
        return (value - min) / (double) (max - min);
    }

    /** 0..max in whole 50 ms ticks: the triggerbot acts on client ticks, so a finer step does nothing. */
    private static int denorm50(double v, int max) {
        return (int) Math.round(v * max / 50.0) * 50;
    }

    private static int denorm(double v, int min, int max) {
        return (int) Math.round(min + v * (max - min));
    }

    private static void header(List<AbstractWidget> w, int x, int[] y, int width, String text) {
        y[0] += 6;
        w.add(SectionHeaders.row(x, y[0], width, text, true));
        y[0] += 16;
    }

    /** ON/OFF toggle button; a non-null {@code rebuild} rebuilds the tab (used by master toggles). */
    private static void toggle(List<AbstractWidget> w, int x, int[] y, String name, Supplier<Boolean> getter,
                               Consumer<Boolean> setter, Runnable rebuild) {
        toggle(w, x, y, name, getter, setter, rebuild, () -> CheatUtilsConfig.getInstance().save());
    }

    private static void toggle(List<AbstractWidget> w, int x, int[] y, String name, Supplier<Boolean> getter,
                               Consumer<Boolean> setter, Runnable rebuild, Runnable save) {
        w.add(onOffButton(name, getter::get, setter, save, rebuild, x, y[0], BTN_W, 20));
        y[0] += 24;
    }

    private static void slider(List<AbstractWidget> w, int x, int y, int width, Supplier<String> text, double normalized,
                               DoubleConsumer apply) {
        slider(w, x, y, width, text, normalized, apply, () -> CheatUtilsConfig.getInstance().save());
    }

    private static void slider(List<AbstractWidget> w, int x, int y, int width, Supplier<String> text, double normalized,
                               DoubleConsumer apply, Runnable save) {
        w.add(normSlider(x, y, width, 20, text, normalized, apply, save));
    }
}
