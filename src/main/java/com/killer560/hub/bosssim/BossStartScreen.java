package com.killer560.hub.bosssim;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * The sim menu's "F7 Boss" entry: start the boss fight at any phase, straight into it. Master Mode adds P5.
 */
public final class BossStartScreen extends WindowScreen {

    /** Saved so the choice survives a restart: {@code master} or {@code floor7}. */
    private static final java.nio.file.Path MODE_FILE = com.killer560.hub.util.ModPaths.config("killer560smod-sim-boss.txt");
    private static boolean master = true;

    /** Spawn Withers switch (default ON), saved beside the mode: {@code off} or absent. */
    private static final java.nio.file.Path WITHERS_FILE = com.killer560.hub.util.ModPaths.config("killer560smod-sim-boss-withers.txt");
    private static Boolean withers;

    public static boolean spawnWithers() {
        if (withers == null) {
            try {
                withers = !java.nio.file.Files.isRegularFile(WITHERS_FILE)
                        || !java.nio.file.Files.readString(WITHERS_FILE).trim().equalsIgnoreCase("off");
            } catch (java.io.IOException | RuntimeException e) {
                withers = true;
            }
        }
        return withers;
    }

    public static void setSpawnWithers(boolean on) {
        withers = on;
        com.killer560.hub.util.ConfigJson.write(WITHERS_FILE, on ? "on" : "off");
    }

    /** A profile load replaced the files: Spawn Withers and the mode go back to their defaults, then read the files again. */
    public static void reload() {
        withers = null;
        master = true;
        loadMode();
    }

    private static void loadMode() {
        try {
            if (java.nio.file.Files.isRegularFile(MODE_FILE)) {
                master = !java.nio.file.Files.readString(MODE_FILE).trim().equalsIgnoreCase("floor7");
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            // an unreadable file keeps Master Mode
        }
    }

    private static void saveMode() {
        com.killer560.hub.util.ConfigJson.write(MODE_FILE, master ? "master" : "floor7");
    }

    private static final int SECTION_H = 40;
    private static final String DEATH_I4 = "Death (i4)";
    private static final BossFight.Start[] P2 = {BossFight.Start.P2, BossFight.Start.I4};
    private static final BossFight.Start[] P3 = {BossFight.Start.S1, BossFight.Start.S2, BossFight.Start.S3, BossFight.Start.S4,
            BossFight.Start.CORE};

    /** A phase's box, drawn behind its buttons. */
    private record Section(String title, int x, int y, int w) {
    }

    private final List<Section> sections = new ArrayList<>();

    public BossStartScreen(Screen parent) {
        super("F7 Boss", parent, 340, CONTENT_Y + 4 * (SECTION_H + PAD) + CONTROL_H + PAD);
    }

    /** One phase's box: its title on top and its buttons side by side under it. */
    private void section(String title, int x, int y, int w, IntConsumer press, String... labels) {
        sections.add(new Section(title, x, y, w));
        int each = (w - GAP * (labels.length + 1)) / labels.length;
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            String tip = DEATH_I4.equals(labels[i]) ? tip(DEATH_I4) : null;
            button(labels[i], tip, x + GAP + i * (each + GAP), y + 18, each, () -> press.accept(index));
        }
    }

    private static String tip(String label) {
        return SettingTooltips.describe("F7 Boss", label);
    }

    private void start(BossFight.Start start) {
        McCompat.setScreen(this.minecraft, null);
        BossSim.start(this.minecraft, start, master || start == BossFight.Start.P5);
    }

    @Override
    protected void build() {
        loadMode();
        sections.clear();
        int half = (inner - PAD) / 2;
        int x2 = right - half;
        int foot = footer(CONTROL_H);
        // A short window closes the sections up.
        int step = SECTION_H + Math.max(2, Math.min(PAD, (foot - top) / 4 - SECTION_H));
        int y = top;
        section("P1 Maxor", left, y, half, i -> start(BossFight.Start.P1), "Start");
        section("P2 Storm", x2, y, half, i -> start(P2[i]), "Start", DEATH_I4);
        y += step;
        section("P3 Goldor", left, y, inner, i -> start(P3[i]), "Section 1", "Section 2", "Section 3", "Section 4", "Core");
        y += step;
        section("P4 Necron", left, y, half, i -> start(BossFight.Start.P4), "Start");
        section("P5 Dragons", x2, y, half, i -> start(BossFight.Start.P5), "Start");
        y += step;
        // One device alone with a Restart button beside you.
        section("Device Practice", left, y, inner, i -> {
            McCompat.setScreen(this.minecraft, null);
            BossSim.startPractice(this.minecraft, i == 0 ? BossPractice.SS : BossPractice.I4);
        }, "Simon Says", "Fourth Device (i4)");
        add(SettingsButtonWidget.cycling(Component.literal(modeLabel()), (b, dir) -> {
            master = !master;
            saveMode();
            b.setMessage(Component.literal(modeLabel()));
        }), null, left, foot, half);
        add(SettingsButtonWidget.builder(withersLabel(), b -> {
            setSpawnWithers(!spawnWithers());
            b.setMessage(withersLabel());
        }), tip("Spawn Withers"), x2, foot, half);
    }

    private static Component withersLabel() {
        return Component.literal("Spawn Withers: " + (spawnWithers() ? "§aON" : "§cOFF"));
    }

    /** A start's name as this screen shows it (the co-op screen reuses it). */
    public static String label(BossFight.Start s) {
        return switch (s) {
            case P1 -> "P1 Maxor";
            case P2 -> "P2 Storm";
            case I4 -> "P2 Death (i4)";
            case S1 -> "P3 Section 1";
            case S2 -> "P3 Section 2";
            case S3 -> "P3 Section 3";
            case S4 -> "P3 Section 4";
            case CORE -> "P3 Core";
            case P4 -> "P4 Necron";
            case P5 -> "P5 Dragons";
        };
    }

    private static String modeLabel() {
        return "Mode: " + (master ? "Master Mode" : "Floor 7");
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            ScreenChrome.well(g, s.x, s.y, s.w, SECTION_H);
            ScreenChrome.text(g, s.title, s.x + 6, s.y + 6, MenuStyle.OR);
        }
    }

    /** The sim menu's Theme setting: this opens from its column. */
    @Override
    public String themeId() {
        return com.killer560.hub.roomsim.SimMenuScreen.THEME_ID;
    }
}
