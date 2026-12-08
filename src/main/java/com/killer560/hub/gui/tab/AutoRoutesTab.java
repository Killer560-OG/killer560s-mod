package com.killer560.hub.gui.tab;

import com.killer560.hub.util.ExternalOpen;
import com.killer560.hub.autoroutes.AutoRoutesCommands;
import com.killer560.hub.autoroutes.AutoRoutesCommands.Action;
import com.killer560.hub.autoroutes.AutoRoutesConfig;
import com.killer560.hub.autoroutes.AutoRoutesFeature;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteRecorder;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import com.killer560.hub.compat.McCompat;

/**
 * Auto Routes settings, cheat build only; collapses to the master toggle while OFF. Every button that changes a route
 * or the recorder runs {@link AutoRoutesCommands.Action#run()}, the same path as the chat command.
 */
public class AutoRoutesTab extends BaseTab implements KeyCaptureTab {

    private static final int GAP = 6;

    private static final double MIN_THICKNESS = 1.0;
    private static final double MAX_THICKNESS = 8.0;
    private static final double MIN_HEIGHT = 0.1;
    private static final double MAX_HEIGHT = 1.0;

    /** Which keybind row is waiting for a key, or null. */
    private Action capturing;
    /** True while search builds: collapsible sections are laid out open. */
    private boolean scanningForSearch;
    /** Rows bound elsewhere (under the Recording buttons, the breaker edit row), so the Keybinds dropdown skips them. */
    private static final java.util.Set<Action> NOT_IN_KEYBIND_LIST =
            java.util.EnumSet.of(Action.START_RECORD, Action.STOP_RECORD, Action.EDIT_BREAKER);

    public AutoRoutesTab() {
        super("Auto Routes");
    }

    /** Cheat build only. */
    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public boolean isListeningForKey() {
        return capturing != null;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = null;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        if (capturing == null) {
            return;
        }
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        // Esc clears, like every other keybind row in the mod; anything GLFW can't poll is stored as Not Set
        // rather than as a code that would spam GLFW_INVALID_ENUM every tick (see KeyUtil).
        int key = keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : KeyUtil.sanitize(keyCode);
        cfg.setKeybind(capturing.id, key);
        cfg.save();
        capturing = null;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        int[] y = {contentY};
        int half = (contentWidth - GAP) / 2;

        int right = Math.max(1, contentWidth - half - GAP);

        header(w, contentX, y, contentWidth, "Auto Routes");
        toggle(w, contentX, y, contentWidth, "Auto Routes", cfg::isEnabledRaw, cfg::setEnabled, requestRebuild);
        if (!cfg.isEnabledRaw()) {
            return w;
        }

        // Legit also forces start-node-only on, so flipping it rebuilds. The row exists only in a -PtestingBuild jar;
        // elsewhere Start From Start Node Only takes the full width.
        boolean modeRow = AutoRoutesConfig.legitModeSelectable();
        if (modeRow) {
            w.add(SettingsButtonWidget.cycling(modeText(cfg), (btn, dir) -> {
                        cfg.setLegitMode(!cfg.isLegitMode());
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX, y[0], half, 20).build());
        }
        SettingsButtonWidget startOnly = SettingsButtonWidget.builder(
                onOff("Start From Start Node Only", cfg.isLegitMode() || cfg.isStartFromStartNodeOnly()),
                btn -> {
                    cfg.setStartFromStartNodeOnly(!cfg.isStartFromStartNodeOnly());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(modeRow ? contentX + half + GAP : contentX, y[0], modeRow ? right : contentWidth, 20).build();
        // Forced on in legit mode: grayed, not hidden, so the user sees why.
        startOnly.active = !cfg.isLegitMode();
        w.add(startOnly);
        y[0] += 24;
        // After a trapped chest click: kill the mimic with Off / Hyperion / Spirit Sceptre.
        w.add(SettingsButtonWidget.cycleEnum(() -> killMimicText(cfg), cfg::getKillMimic, cfg::setKillMimic, cfg::save).bounds(contentX + half + GAP, y[0], right, 20).build());
        y[0] += 24;
        // Zero Ping Chain, Blink The Chain and Charged Chain come from the Etherwarp tab's Works For / Multi Warps For Auto Routes.
        // Paths are planned with Transmission Tuners; off by default, on for a player without them.
        toggleCell(w, contentX, y[0], half, "Replan For My Range", cfg::isReplanForRange,
                cfg::setReplanForRange, null);
        // How long the Spirit Sceptre keeps at the mimic.
        slider(w, contentX + half + GAP, y[0], right,
                () -> String.format(Locale.US, "Mimic Timeout: %.1f s", cfg.getMimicTimeoutTicks() / 20.0),
                (cfg.getMimicTimeoutTicks() - AutoRoutesConfig.MIN_MIMIC_TIMEOUT_TICKS)
                        / (double) (AutoRoutesConfig.MAX_MIMIC_TIMEOUT_TICKS - AutoRoutesConfig.MIN_MIMIC_TIMEOUT_TICKS),
                v -> cfg.setMimicTimeoutTicks((int) Math.round(AutoRoutesConfig.MIN_MIMIC_TIMEOUT_TICKS
                        + v * (AutoRoutesConfig.MAX_MIMIC_TIMEOUT_TICKS - AutoRoutesConfig.MIN_MIMIC_TIMEOUT_TICKS))));
        y[0] += 24;
        // A start-node trip's last warp, still in flight, already starts the route (2 to 3 ticks a trip).
        toggleCell(w, contentX, y[0], half, "Start On Predicted Landing", cfg::isStartOnLanding,
                cfg::setStartOnLanding, null);
        y[0] += 24;
        // What a crypt node attacks with.
        w.add(SettingsButtonWidget.cycleEnum(() -> cryptWeaponText(cfg), cfg::getCryptWeapon, cfg::setCryptWeapon, cfg::save).bounds(contentX, y[0], half, 20).build());
        // How long a crypt node attacks before moving on.
        slider(w, contentX + half + GAP, y[0], right,
                () -> String.format(Locale.US, "Crypt Attack Time: %.1f s", cfg.getCryptAttackTicks() / 20.0),
                (cfg.getCryptAttackTicks() - AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS)
                        / (double) (AutoRoutesConfig.MAX_CRYPT_ATTACK_TICKS - AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS),
                v -> cfg.setCryptAttackTicks((int) Math.round(AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS
                        + v * (AutoRoutesConfig.MAX_CRYPT_ATTACK_TICKS - AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS))));
        y[0] += 24;
        // A bat node's weapon and attack time.
        w.add(SettingsButtonWidget.cycleEnum(() -> batWeaponText(cfg), cfg::getBatWeapon, cfg::setBatWeapon, cfg::save).bounds(contentX, y[0], half, 20).build());
        slider(w, contentX + half + GAP, y[0], right,
                () -> String.format(Locale.US, "Bat Attack Time: %.1f s", cfg.getBatAttackTicks() / 20.0),
                (cfg.getBatAttackTicks() - AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS)
                        / (double) (AutoRoutesConfig.MAX_CRYPT_ATTACK_TICKS - AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS),
                v -> cfg.setBatAttackTicks((int) Math.round(AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS
                        + v * (AutoRoutesConfig.MAX_CRYPT_ATTACK_TICKS - AutoRoutesConfig.MIN_CRYPT_ATTACK_TICKS))));
        y[0] += 24;
        // In a Master Mode floor a crypt / Mimic / Prince kill step makes one use and moves on; Skip Kills skips it.
        toggleCell(w, contentX, y[0], half, "Master Mode: One Try", cfg::isMasterOneTry, cfg::setMasterOneTry, requestRebuild);
        if (cfg.isMasterOneTry() || scanningForSearch) {
            toggleCell(w, contentX + half + GAP, y[0], right, "Master Mode: Skip Kills", cfg::isMasterSkipKills, cfg::setMasterSkipKills, null);
        }
        y[0] += 24;
        // Pace for chained etherwarps, 1-20 a second: a spacing, not a budget.
        int warpSpan = AutoRoutesConfig.MAX_WARPS_PER_SECOND - AutoRoutesConfig.MIN_WARPS_PER_SECOND;
        slider(w, contentX, y[0], contentWidth,
                () -> "Etherwarps Per Second: " + cfg.getEtherwarpsPerSecond(),
                (cfg.getEtherwarpsPerSecond() - AutoRoutesConfig.MIN_WARPS_PER_SECOND) / (double) warpSpan,
                v -> cfg.setEtherwarpsPerSecond((int) Math.round(AutoRoutesConfig.MIN_WARPS_PER_SECOND + v * warpSpan)));
        y[0] += 24;
        w.add(SettingsButtonWidget.cycleEnum(() -> Component.literal("Breaker Style: §e" + cfg.getBreakStyle().label),
                cfg::getBreakStyle, cfg::setBreakStyle, cfg::save).bounds(contentX, y[0], contentWidth, 20).build());
        y[0] += 24;
        toggleCell(w, contentX, y[0], contentWidth, "One Tick Breaker (flags Grim)", cfg::isBreakOneTick, cfg::setBreakOneTick, null);
        y[0] += 24;
        // HUD of the room's route progress and the rooms Auto Clear, Auto Secret and Autopilot plan next.
        toggleCell(w, contentX, y[0], half, "Progress HUD", cfg::isProgressHud, cfg::setProgressHud, requestRebuild);
        if (cfg.isProgressHud()) {
            int roomSpan = AutoRoutesConfig.MAX_PROGRESS_ROOMS - AutoRoutesConfig.MIN_PROGRESS_ROOMS;
            slider(w, contentX + half + GAP, y[0], right,
                    () -> "Progress Rooms: " + cfg.getProgressHudRooms(),
                    (cfg.getProgressHudRooms() - AutoRoutesConfig.MIN_PROGRESS_ROOMS) / (double) roomSpan,
                    v -> cfg.setProgressHudRooms((int) Math.round(AutoRoutesConfig.MIN_PROGRESS_ROOMS + v * roomSpan)));
        }
        y[0] += 24;

        // Filename and share/reload instructions are in the two buttons' tooltips.
        w.add(SettingsButtonWidget.builder(Component.literal("Open Routes Folder"), btn -> openRoutesFolder())
                .bounds(contentX, y[0], half, 20).build());
        w.add(SettingsButtonWidget.builder(Component.literal("Reload Routes"), btn -> {
                    Action.RELOAD.run();
                    requestRebuild.run();
                }).bounds(contentX + half + GAP, y[0], right, 20).build());
        y[0] += 24;

        buildRenderSection(w, cfg, contentX, y, contentWidth, half);
        buildRecordingSection(w, cfg, contentX, y, contentWidth, half, requestRebuild);
        // The two dropdowns close the tab.
        buildColourSection(w, cfg, contentX, y, contentWidth, half, requestRebuild);
        buildKeybindSection(w, cfg, contentX, y, contentWidth, requestRebuild);
        // The node editor's Theme (/ar edit).
        com.killer560.hub.gui.ScreenThemes.append(w, com.killer560.hub.autoroutes.AutoRoutesEditScreen.THEME_ID,
                contentX, contentWidth, contentY);
        return w;
    }

    private void buildRecordingSection(List<AbstractWidget> w, AutoRoutesConfig cfg, int x, int[] y, int width, int half,
                                       Runnable rebuild) {
        header(w, x, y, width, "Recording");

        boolean recording = safe(RouteRecorder::isRecording);
        SettingsButtonWidget start = SettingsButtonWidget.builder(Component.literal("Start Recording"), btn -> {
                    Action.START_RECORD.run();
                    rebuild.run();
                }).bounds(x, y[0], half, 20).build();
        start.active = !recording;
        w.add(start);
        int right = Math.max(1, width - half - GAP);
        SettingsButtonWidget stop = SettingsButtonWidget.builder(Component.literal("Stop Recording"), btn -> {
                    Action.STOP_RECORD.run();
                    rebuild.run();
                }).bounds(x + half + GAP, y[0], right, 20).build();
        stop.active = recording;
        w.add(stop);
        y[0] += 24;
        // Start / Stop keys sit right under the buttons.
        keybindRow(w, cfg, Action.START_RECORD, x, y[0], half);
        keybindRow(w, cfg, Action.STOP_RECORD, x + half + GAP, y[0], right);
        y[0] += 24;

        // No Stop Route button: RouteExecutor stops on any screen opening, so a route never runs while this tab draws.
    }

    private void buildColourSection(List<AbstractWidget> w, AutoRoutesConfig cfg, int x, int[] y, int width, int half,
                                    Runnable rebuild) {
        boolean open = scanningForSearch || cfg.isColorsSectionOpen();
        y[0] = CollapsibleSection.header(w, x, y[0], width, "Colors", true, open, () -> {
            cfg.setColorsSectionOpen(!cfg.isColorsSectionOpen());
            cfg.save();
            rebuild.run();
        });
        if (!open) {
            return;
        }
        int right = Math.max(1, width - half - GAP);
        // The switch and the always-there Active Node Color share the first row.
        toggleCell(w, x, y[0], half, "Uniform Color", cfg::isUniformColor, cfg::setUniformColor, rebuild);
        colorButton(w, x + half + GAP, y[0], right, "Active Node Color", cfg.getActiveColorArgb(), 0xFFFFFFFF, cfg::setActiveColorArgb);
        y[0] += 24;
        if (cfg.isUniformColor()) {
            colorButton(w, x, y[0], width, "Color", cfg.getUniformColorArgb(), 0xFF00FFFF, cfg::setUniformColorArgb);
            y[0] += 24 + GAP;
            return;
        }
        RouteNode.Type[] types = RouteNode.Type.values();
        for (int i = 0; i < types.length; i += 2) {
            RouteNode.Type a = types[i];
            colorButton(w, x, y[0], half, AutoRoutesCommands.typeName(a) + " Color", cfg.getNodeColorArgb(a), defaultColor(a),
                    argb -> cfg.setNodeColorArgb(a, argb));
            if (i + 1 < types.length) {
                RouteNode.Type b = types[i + 1];
                colorButton(w, x + half + GAP, y[0], right, AutoRoutesCommands.typeName(b) + " Color", cfg.getNodeColorArgb(b), defaultColor(b),
                        argb -> cfg.setNodeColorArgb(b, argb));
            }
            y[0] += 24;
        }
        y[0] += GAP;
    }

    private void buildRenderSection(List<AbstractWidget> w, AutoRoutesConfig cfg, int x, int[] y, int width, int half) {
        header(w, x, y, width, "Render Style");
        int right = Math.max(1, width - half - GAP);
        // Cycles Box / Filled Box / Cylinder (the three) - whatever the config enum declares, in its order.
        w.add(SettingsButtonWidget.cycleEnum(() -> styleText(cfg), cfg::getRenderStyle, cfg::setRenderStyle, cfg::save).bounds(x, y[0], half, 20).build());
        // AP3's "Show Node Numbers": the number over each node is the one /ar delete and /ar remove take.
        toggleCell(w, x + half + GAP, y[0], right, "Show Node Numbers", cfg::isShowNodeNumbers, cfg::setShowNodeNumbers, null);
        y[0] += 24;
        slider(w, x, y[0], half, () -> String.format(Locale.US, "Thickness: %.1f", cfg.getThickness()),
                (cfg.getThickness() - MIN_THICKNESS) / (MAX_THICKNESS - MIN_THICKNESS),
                v -> cfg.setThickness((float) (Math.round((MIN_THICKNESS + v * (MAX_THICKNESS - MIN_THICKNESS)) * 2.0) / 2.0)));
        slider(w, x + half + GAP, y[0], right, () -> String.format(Locale.US, "Height: %.1f", cfg.getHeight()),
                (cfg.getHeight() - MIN_HEIGHT) / (MAX_HEIGHT - MIN_HEIGHT),
                v -> cfg.setHeight((float) (Math.round((MIN_HEIGHT + v * (MAX_HEIGHT - MIN_HEIGHT)) * 10.0) / 10.0)));
        y[0] += 24;
        // How a breaker node's picked blocks are drawn in edit mode (Breaker Aura's Display and Box Style).
        w.add(SettingsButtonWidget.cycleEnum(() -> breakerDisplayText(cfg), cfg::getBreakerDisplay, cfg::setBreakerDisplay, cfg::save).bounds(x, y[0], half, 20).build());
        w.add(SettingsButtonWidget.cycleEnum(() -> breakerStyleText(cfg), cfg::getBreakerStyle, cfg::setBreakerStyle, cfg::save).bounds(x + half + GAP, y[0], right, 20).build());
        y[0] += 24;
    }

    private void buildKeybindSection(List<AbstractWidget> w, AutoRoutesConfig cfg, int x, int[] y, int width,
                                     Runnable rebuild) {
        boolean open = scanningForSearch || cfg.isKeybindsSectionOpen();
        y[0] = CollapsibleSection.header(w, x, y[0], width, "Keybinds", true, open, () -> {
            cfg.setKeybindsSectionOpen(!cfg.isKeybindsSectionOpen());
            cfg.save();
            rebuild.run();
        });
        if (!open) {
            return;
        }
        for (Action action : Action.values()) {
            if (NOT_IN_KEYBIND_LIST.contains(action)) {
                continue;
            }
            keybindRow(w, cfg, action, x, y[0], width);
            y[0] += 24;
        }
        y[0] += GAP;
    }

    private void keybindRow(List<AbstractWidget> w, AutoRoutesConfig cfg, Action action, int x, int y, int width) {
        w.add(SettingsButtonWidget.builder(keyText(action, cfg.getKeybind(action.id)), btn -> {
                    capturing = action;
                    btn.setMessage(Component.literal(action.label + " Key: §ePress any key..."));
                }).bounds(x, y, Math.max(1, width), 20).build());
    }

    /** Scans with both sections laid out open so search sees their settings (Ap3Tab's approach). Only from the search responder. */
    @Override
    public List<AbstractWidget> searchScanWidgets() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return new ArrayList<>();
        }
        scanningForSearch = true;
        try {
            return super.searchScanWidgets();
        } finally {
            scanningForSearch = false;
        }
    }

    @Override
    public List<String> searchHits(String query) {
        // The setting hits are listed from the same scan as matchesSearch, so a row in a closed section is listed too.
        scanningForSearch = true;
        try {
            return super.searchHits(query);
        } finally {
            scanningForSearch = false;
        }
    }

    @Override
    public boolean matchesSearch(String query) {
        if (query.isBlank() || nameMatches(query)) {
            return true;
        }
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return false;
        }
        List<AbstractWidget> scan;
        scanningForSearch = true;
        try {
            scan = buildWidgets(0, 0, 200, () -> {});
        } finally {
            scanningForSearch = false;
        }
        String q = query.toLowerCase(Locale.US);
        for (AbstractWidget widget : scan) {
            String text = net.minecraft.ChatFormatting.stripFormatting(widget.getMessage().getString());
            if (text != null && text.toLowerCase(Locale.US).contains(q)) {
                return true;
            }
        }
        return false;
    }

    private static Component modeText(AutoRoutesConfig cfg) {
        return Component.literal("Mode: " + (cfg.isLegitMode() ? "§aLegit" : "§cObvious"));
    }

    private static Component killMimicText(AutoRoutesConfig cfg) {
        AutoRoutesConfig.KillMimic k = cfg.getKillMimic();
        return Component.literal("Kill Mimic: " + (k == AutoRoutesConfig.KillMimic.OFF ? "§c" : "§a") + k.label());
    }

    private static Component cryptWeaponText(AutoRoutesConfig cfg) {
        return Component.literal("Crypt Weapon: §e" + cfg.getCryptWeapon().label());
    }

    private static Component batWeaponText(AutoRoutesConfig cfg) {
        return Component.literal("Bat Weapon: §e" + cfg.getBatWeapon().label());
    }

    private static Component breakerDisplayText(AutoRoutesConfig cfg) {
        return Component.literal("Breaker Block Display: §e" + cfg.getBreakerDisplay().label);
    }

    private static Component breakerStyleText(AutoRoutesConfig cfg) {
        return Component.literal("Breaker Block Style: §e" + cfg.getBreakerStyle().label);
    }

    private static Component styleText(AutoRoutesConfig cfg) {
        return Component.literal("Style: §e" + prettyEnum(cfg.getRenderStyle().name()));
    }

    private Component keyText(Action action, int key) {
        if (capturing == action) {
            return Component.literal(action.label + " Key: §ePress any key...");
        }
        String name = key == KeyUtil.NONE ? "§7Not Set" : "§e" + com.killer560.hub.util.KeyUtil.keyName(key);
        return Component.literal(action.label + " Key: " + name + " §8" + action.command);
    }

    private static String prettyEnum(String constant) {
        String[] words = constant.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return sb.toString();
    }

    /** Delegates to the core config's defaults. */
    private static int defaultColor(RouteNode.Type type) {
        return AutoRoutesConfig.defaultNodeColor(type);
    }

    private static void openRoutesFolder() {
        try {
            // A fresh install has no folder yet - openPath on a missing directory does nothing at all, silently.
            Path dir = RouteStore.routesDirectory();
            Files.createDirectories(dir);
            ExternalOpen.path(dir);
        } catch (Exception ignored) {
        }
    }

    private static boolean safe(Supplier<Boolean> query) {
        try {
            return Boolean.TRUE.equals(query.get());
        } catch (Exception e) {
            return false;
        }
    }


    private static void header(List<AbstractWidget> w, int x, int[] y, int width, String text) {
        y[0] += 6;
        w.add(SectionHeaders.row(x, y[0], width, text, true));
        y[0] += 16;
    }

    /** A full-row ON/OFF toggle; a non-null {@code rebuild} rebuilds the tab. */
    private static void toggle(List<AbstractWidget> w, int x, int[] y, int width, String name, Supplier<Boolean> getter,
                               Consumer<Boolean> setter, Runnable rebuild) {
        toggleCell(w, x, y[0], width, name, getter, setter, rebuild);
        y[0] += 24;
    }

    /** An ON/OFF toggle in one cell of a row (AP3's {@code toggleCell}); the caller advances the row. */
    private static void toggleCell(List<AbstractWidget> w, int x, int y, int width, String name, Supplier<Boolean> getter,
                                   Consumer<Boolean> setter, Runnable rebuild) {
        w.add(onOffButton(name,
                getter::get, setter, () -> AutoRoutesConfig.getInstance().save(), rebuild, x, y, Math.max(1, width), 20));
    }

    private static void colorButton(List<AbstractWidget> w, int x, int y, int width, String label, int argb, int defaultArgb,
                                    IntConsumer apply) {
        w.add(SettingsButtonWidget.builder(ColorSwatch.label(label, argb), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), label, argb, defaultArgb, picked -> {
                        apply.accept(picked);
                        AutoRoutesConfig.getInstance().save();
                    }));
                }).bounds(x, y, Math.max(1, width), 20).build());
    }

    private static void slider(List<AbstractWidget> w, int x, int y, int width, Supplier<String> text, double normalized,
                               DoubleConsumer apply) {
        w.add(normSlider(x, y, Math.max(1, width), 20, text, normalized, apply, () -> AutoRoutesConfig.getInstance().save()));
    }
}
