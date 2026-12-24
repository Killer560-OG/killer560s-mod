package com.killer560.hub.gui.tab;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.objecthider.ObjectHiderConfig;
import com.killer560.hub.playerstats.PlayerStatsConfig;
import com.killer560.hub.playerstats.StatElements;
import com.killer560.hub.playerstats.StatElements.Readout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/** Health and Mana Bars - the home for the mod's own player-status bars and texts ({@link StatElements}) and the vanilla bar hides, which
 *  read and write the {@link ObjectHiderConfig} fields. Bar Width and Bar Height set the bars' SHAPE; scale is the HUD editor's
 *  ({@code hud.setScale}, resolved by {@code HudElementRegistry.resolveScale}), so there are no per-readout Scale sliders. */
public class HealthAndManaBarsTab extends BaseTab {

    private static final int GAP = 6;
    private static final int ROW_H = 18;
    private static final int ROW = 22;
    /** Width of the "Color: ■" button beside a readout's toggle. */
    private static final int SWATCH_W = 52;
    /** Bar Size moves in halves. */
    private static final double BAR_SIZE_STEP = 0.5;

    /** The Bars grid, two to a row, in reading order. */
    static final Readout[] BARS = {
            Readout.HEALTH_BAR, Readout.MANA_BAR,
            Readout.DEFENCE_BAR, Readout.VITALITY_BAR,
            Readout.XP_BAR,
    };

    /** The Text grid, two to a row: the same stats in the same places as the bars, then the text-only ones. */
    static final Readout[] TEXTS = {
            Readout.HEALTH_TEXT, Readout.MANA_TEXT,
            Readout.DEFENCE_TEXT, Readout.VITALITY_TEXT,
            Readout.XP_TEXT, Readout.OVERFLOW_TEXT,
            Readout.INTELLIGENCE_TEXT, Readout.EFFECTIVE_HEALTH_TEXT,
    };

    public HealthAndManaBarsTab() {
        super("Health and Mana Bars");
    }

    /** True while {@link #editorWidgets} builds the page for Edit Bars' settings panel: every row but Edit Bars itself. */
    private boolean inEditor;

    /** This page's rows for Edit Bars' settings panel: the same widgets and setters as the menu's. */
    public List<AbstractWidget> editorWidgets(int x, int y, int width, Runnable requestRebuild) {
        inEditor = true;
        try {
            return buildWidgets(x, y, width, requestRebuild);
        } finally {
            inEditor = false;
        }
    }

    /** True while {@link #widgetsMatchSearch} builds the page to read its labels: Advanced is built open, and the bar
     *  rows as if Stat Bars were on, so the menu search finds every setting here (Auto Routes' and AP3's pattern). */
    private boolean scanningForSearch;

    @Override
    public List<AbstractWidget> searchScanWidgets() {
        scanningForSearch = true;
        try {
            return super.searchScanWidgets();
        } finally {
            scanningForSearch = false;
        }
    }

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

    /**
     * The page shows what most people touch - Stat Bars, Edit Bars, which bars are on, Style and Text Size - and one
     * {@link CollapsibleSection} "Advanced", closed by default and remembered ({@code PlayerStatsConfig.menuAdvancedOpen}), holding
     * Layout, the bar look, the colors, the text readouts and the vanilla hides.
     */
    /** The XP bar and stat text hides never depended on Stat Bars. Independent features side by side, so the card is ON while any is on. */
    @Override
    public java.util.List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        String[] labels = {"Stat Bars", "XP Bar And Level", "Hypixel Stat Text", "Skill XP Text"};
        java.util.List<com.killer560.hub.gui.SettingsButtonWidget> rows = switchRows(built, labels);
        if (rows.size() == labels.length || scanningForSearch) {
            return rows;
        }
        // The hides sit in Advanced, which is closed by default and then not built, so the card read only Stat Bars.
        // Build the page with Advanced open, as the search does, for the missing rows.
        java.util.List<net.minecraft.client.gui.components.AbstractWidget> full;
        scanningForSearch = true;
        try {
            full = buildWidgets(0, 0, 400, () -> { });
        } finally {
            scanningForSearch = false;
        }
        java.util.List<com.killer560.hub.gui.SettingsButtonWidget> out = new java.util.ArrayList<>();
        for (String l : labels) {
            com.killer560.hub.gui.SettingsButtonWidget b = switchRow(built, l);
            if (b == null) {
                b = switchRow(full, l);
            }
            if (b != null) {
                out.add(b);
            }
        }
        return out;
    }

    /** An "Always:" hide works with every switch of the card off, so the drawer must not say that nothing here does. */
    @Override
    public boolean liveWhileOff() {
        ObjectHiderConfig oh = ObjectHiderConfig.getInstance();
        return oh.getHideHealthBarRaw() || oh.getHideAbsorptionHeartsRaw() || oh.getHideMountHealthBarRaw()
                || oh.getHideRegenBounceRaw() || oh.getHideArmorBarRaw() || oh.getHideHungerBarRaw();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        PlayerStatsConfig ps = PlayerStatsConfig.getInstance();
        ObjectHiderConfig oh = ObjectHiderConfig.getInstance();
        int half = (contentWidth - GAP) / 2;
        int col2 = contentX + half + GAP;
        int[] y = {contentY};
        boolean master = ps.isEnabledRaw();
        boolean showAll = master || scanningForSearch;

        widgets.add(SettingsButtonWidget.builder(onOff("Stat Bars", master), btn -> {
                    ps.setEnabled(!ps.isEnabledRaw());
                    ps.save();
                    requestRebuild.run();
                }).bounds(contentX, y[0], contentWidth, 20).build());
        y[0] += 24;

        if (showAll && !inEditor) {
            // The bars' own editor: this and Home's "Edit Bars" open it.
            widgets.add(SettingsButtonWidget.builder(Component.literal("Edit Bars"), btn -> {
                        Minecraft client = Minecraft.getInstance();
                        if (com.killer560.hub.gui.ModScreen.refuseWithoutWorld("Edit Bars")) {
                            return;
                        }
                        McCompat.setScreen(client, com.killer560.hub.hud.HudEditorScreen.forBars(McCompat.screen(client)));
                    }).bounds(contentX, y[0], contentWidth, ROW_H).build());
            y[0] += ROW;
        }
        if (showAll) {
            // Which bars are shown: on/off only (their colors are in Advanced).
            for (int i = 0; i < BARS.length; i++) {
                Readout r = BARS[i];
                toggle(widgets, i % 2 == 0 ? contentX : col2, y[0], half, r.label, () -> ps.isReadoutOn(r),
                        v -> ps.setReadoutOn(r, v), ps::save, requestRebuild);
                if (i % 2 == 1 || i == BARS.length - 1) {
                    y[0] += ROW;
                }
            }
            widgets.add(SettingsButtonWidget.cycleEnum(() -> barStyleText(ps), ps::getBarStyle, ps::setBarStyle, ps::save).bounds(contentX, y[0], half, ROW_H).build());
            widgets.add(SettingsButtonWidget.cycleEnum(() -> textSizeText(ps), ps::getBarTextSize, ps::setBarTextSize, ps::save).bounds(col2, y[0], half, ROW_H).build());
            y[0] += ROW;
        }

        boolean open = scanningForSearch || ps.isMenuAdvancedOpen();
        y[0] = CollapsibleSection.header(widgets, contentX, y[0], contentWidth, "Advanced", false, open, () -> {
            ps.setMenuAdvancedOpen(!ps.isMenuAdvancedOpen());
            ps.save();
            requestRebuild.run();
        });
        if (!open) {
            return widgets;
        }

        if (showAll) {
            note(widgets, contentX, contentWidth, y, "Look");
            // Layout: Predefined puts the readouts in areas round the hotbar (StatLayout), Custom leaves each where Edit Bars put it.
            widgets.add(SettingsButtonWidget.cycling(Component.literal("Layout: "
                            + (ps.isPredefinedLayout() ? "§6Predefined" : "§6Custom")), (btn, dir) -> {
                        ps.setPredefinedLayout(!ps.isPredefinedLayout());
                        ps.save();
                        requestRebuild.run();
                    }).bounds(contentX, y[0], contentWidth, ROW_H).build());
            y[0] += ROW;
            widgets.add(SettingsButtonWidget.cycling(cornersText(ps), (btn, dir) -> {
                        ps.setBarRounded(!ps.isBarRounded());
                        ps.save();
                        btn.setMessage(cornersText(ps));
                    }).bounds(contentX, y[0], half, ROW_H).build());
            toggle(widgets, col2, y[0], half, "Icons", ps::isBarIcons, ps::setBarIcons, ps::save, null);
            y[0] += ROW;
            toggle(widgets, contentX, y[0], half, "Show Value", ps::isBarShowValue, ps::setBarShowValue, ps::save,
                    requestRebuild);
            if (ps.isBarShowValue() || scanningForSearch) {
                widgets.add(SettingsButtonWidget.cycleEnum(() -> valuePositionText(ps), ps::getBarValuePosition, ps::setBarValuePosition, ps::save).bounds(col2, y[0], half, ROW_H).build());
            }
            y[0] += ROW;
            toggle(widgets, contentX, y[0], half, "Smooth Fill", ps::isBarSmooth, ps::setBarSmooth, ps::save, null);
            toggle(widgets, col2, y[0], half, "Damage Ghost", ps::isBarDamageGhost, ps::setBarDamageGhost, ps::save,
                    null);
            y[0] += ROW;
            // Every bar at once; one bar on its own is sized by dragging its edges in Edit Bars. Predefined's shared size has its own
            // Bar Size row below; per-readout scale sliders are not offered.
            slider(widgets, contentX, y[0], half, () -> "Bar Width: " + ps.getBarWidth(),
                    (ps.getBarWidth() - PlayerStatsConfig.MIN_BAR_WIDTH)
                            / (double) (PlayerStatsConfig.MAX_BAR_WIDTH - PlayerStatsConfig.MIN_BAR_WIDTH),
                    v -> {
                        ps.setBarWidth((int) Math.round(PlayerStatsConfig.MIN_BAR_WIDTH
                                + v * (PlayerStatsConfig.MAX_BAR_WIDTH - PlayerStatsConfig.MIN_BAR_WIDTH)));
                        ThemedSliderButton.saveOnRelease(() -> ps.save());
                    });
            slider(widgets, col2, y[0], half, () -> "Bar Height: " + ps.getBarHeight(),
                    (ps.getBarHeight() - PlayerStatsConfig.MIN_BAR_HEIGHT)
                            / (double) (PlayerStatsConfig.MAX_BAR_HEIGHT - PlayerStatsConfig.MIN_BAR_HEIGHT),
                    v -> {
                        ps.setBarHeight((int) Math.round(PlayerStatsConfig.MIN_BAR_HEIGHT
                                + v * (PlayerStatsConfig.MAX_BAR_HEIGHT - PlayerStatsConfig.MIN_BAR_HEIGHT)));
                        ThemedSliderButton.saveOnRelease(() -> ps.save());
                    });
            y[0] += ROW;
            // Bar Size: the size every readout shares in the Predefined layout, the same value scrolling a bar in Edit Bars changes (that
            // scroll keeps its 0.1 step). 0.5x to 3.0x, six stops. Custom sizes each readout in Edit Bars, so no row there.
            // Show Symbols (default on) sits beside it: Hypixel's stat glyph before each number.
            toggle(widgets, col2, y[0], half, "Show Symbols", ps::isBarSymbols, ps::setBarSymbols, ps::save, null);
            if (ps.isPredefinedLayout() || scanningForSearch) {
                double span = PlayerStatsConfig.MAX_PREDEFINED_SCALE - PlayerStatsConfig.MIN_PREDEFINED_SCALE;
                int stops = (int) Math.round(span / BAR_SIZE_STEP);
                slider(widgets, contentX, y[0], half,
                        () -> String.format(java.util.Locale.ROOT, "Bar Size: %.1fx", ps.getPredefinedScale()),
                        (ps.getPredefinedScale() - PlayerStatsConfig.MIN_PREDEFINED_SCALE) / span,
                        v -> {
                            ps.setPredefinedScale((float) (PlayerStatsConfig.MIN_PREDEFINED_SCALE
                                    + Math.round(v * stops) * BAR_SIZE_STEP));
                            ThemedSliderButton.saveOnRelease(() -> ps.save());
                        }, stops);
            }
            y[0] += ROW;

            // Colors, one compact grid: each bar that is on, the overflow layers of the bars that have one, and the
            // empty track.
            note(widgets, contentX, contentWidth, y, "Colors");
            int cols = contentWidth >= 420 ? 3 : 2;
            int cellW = (contentWidth - GAP * (cols - 1)) / cols;
            int[] cell = {0};
            for (Readout r : BARS) {
                if (ps.isReadoutOn(r) || scanningForSearch) {
                    gridColour(widgets, contentX, y, cols, cellW, cell, colourLabel(r), ps.getReadoutColor(r),
                            r.defaultColor, c -> ps.setReadoutColor(r, c));
                }
            }
            if (ps.isReadoutOn(Readout.HEALTH_BAR) || scanningForSearch) {
                gridColour(widgets, contentX, y, cols, cellW, cell, "Absorption Color", ps.getAbsorptionColor(),
                        PlayerStatsConfig.DEFAULT_ABSORPTION_COLOR, ps::setAbsorptionColor);
            }
            if (ps.isReadoutOn(Readout.MANA_BAR) || scanningForSearch) {
                gridColour(widgets, contentX, y, cols, cellW, cell, "Overflow Mana Color", ps.getOverflowManaColor(),
                        PlayerStatsConfig.DEFAULT_OVERFLOW_MANA_COLOR, ps::setOverflowManaColor);
            }
            gridColour(widgets, contentX, y, cols, cellW, cell, "Background", ps.getBarBackground(),
                    PlayerStatsConfig.DEFAULT_BAR_BACKGROUND, ps::setBarBackground);
            if (cell[0] % cols != 0) {
                y[0] += ROW;
            }

            // Text readouts: the same stats as text, plus the text-only ones, each with its color once it is on.
            note(widgets, contentX, contentWidth, y, "Text readouts");
            grid(widgets, contentX, col2, half, y, TEXTS, requestRebuild);
            // The grid's odd last cell leaves the right column free: Text Shadow sits there.
            y[0] -= ROW;
            toggle(widgets, col2, y[0], half, "Text Shadow", ps::isTextShadow, ps::setTextShadow, ps::save, null);
            y[0] += ROW;
        }

        header(widgets, contentX, contentWidth, y, "Hide");
        if (showAll) {
            note(widgets, contentX, contentWidth, y, "While Stat Bars is on:");
            toggle(widgets, contentX, y[0], half, "Hearts", ps::isHideVanillaHearts, ps::setHideVanillaHearts,
                    ps::save, requestRebuild);
            toggle(widgets, col2, y[0], half, "Hunger Bar", ps::isHideVanillaHunger, ps::setHideVanillaHunger,
                    ps::save, null);
            y[0] += ROW;
            toggle(widgets, contentX, y[0], half, "Armor Bar", ps::isHideVanillaArmour, ps::setHideVanillaArmour,
                    ps::save, null);
            toggle(widgets, col2, y[0], half, "Air Bar", ps::isHideVanillaAir, ps::setHideVanillaAir, ps::save, null);
            y[0] += ROW;
            if (ps.isHideVanillaHearts() || scanningForSearch) {
                toggle(widgets, contentX, y[0], half, "Unhide Hearts In Rift", ps::isShowHeartsInRift,
                        ps::setShowHeartsInRift, ps::save, null);
                y[0] += ROW;
            }
        }
        // These never depended on Stat Bars, so they show whether it is on or not.
        note(widgets, contentX, contentWidth, y, "Always:");
        toggle(widgets, contentX, y[0], half, "Health", oh::getHideHealthBarRaw, oh::setHideHealthBar, oh::save,
                requestRebuild);
        toggle(widgets, col2, y[0], half, "Absorption", oh::getHideAbsorptionHeartsRaw, oh::setHideAbsorptionHearts,
                oh::save, requestRebuild);
        y[0] += ROW;
        toggle(widgets, contentX, y[0], half, "Mount Health", oh::getHideMountHealthBarRaw, oh::setHideMountHealthBar,
                oh::save, requestRebuild);
        toggle(widgets, col2, y[0], half, "Regeneration Bounce", oh::getHideRegenBounceRaw, oh::setHideRegenBounce,
                oh::save, requestRebuild);
        y[0] += ROW;
        toggle(widgets, contentX, y[0], half, "Armor", oh::getHideArmorBarRaw, oh::setHideArmorBar, oh::save,
                requestRebuild);
        toggle(widgets, col2, y[0], half, "Hunger", oh::getHideHungerBarRaw, oh::setHideHungerBar, oh::save,
                requestRebuild);
        y[0] += ROW;
        toggle(widgets, contentX, y[0], half, "XP Bar And Level", ps::isHideXpBar, ps::setHideXpBar, ps::save,
                requestRebuild);
        // Hypixel's own numbers on the action bar: independent of Stat Bars, like the hides above.
        toggle(widgets, col2, y[0], half, "Hypixel Stat Text", ps::isHideHypixelStatText, ps::setHideHypixelStatText,
                ps::save, null);
        y[0] += ROW;
        // Hypixel's "+0.6 Mining (15.05%)" skill XP segment alone.
        toggle(widgets, contentX, y[0], half, "Skill XP Text", ps::isHideSkillXpText, ps::setHideSkillXpText,
                ps::save, null);
        y[0] += ROW;
            // Vanilla's held-item name over the hotbar: Shown / Hidden Over Bars (the default) / Hidden.
        widgets.add(SettingsButtonWidget.cycleEnum(() -> heldItemNameText(ps), ps::getHeldItemName, ps::setHeldItemName, ps::save).bounds(contentX, y[0], contentWidth, ROW_H).build());
        y[0] += ROW;
        return widgets;
    }

    /** "Health Color" for the Health Bar: the bar's label without "Bar", for the color grid. */
    private static String colourLabel(Readout r) {
        return r.label.replace(" Bar", "") + " Color";
    }

    /** One color cell of a {@code cols}-wide grid; {@code cell[0]} counts cells and moves {@code y} on a row end. */
    private static void gridColour(List<AbstractWidget> widgets, int x0, int[] y, int cols, int cellW, int[] cell,
                                   String label, int argb, int defaultArgb, IntConsumer apply) {
        int col = cell[0] % cols;
        colour(widgets, x0 + col * (cellW + GAP), y[0], cellW, label, argb, defaultArgb, apply);
        cell[0]++;
        if (col == cols - 1) {
            y[0] += ROW;
        }
    }

    private static Component barStyleText(PlayerStatsConfig ps) {
        return Component.literal("Style: §6" + ps.getBarStyle().label);
    }

    private static Component textSizeText(PlayerStatsConfig ps) {
        return Component.literal("Text Size: §6" + ps.getBarTextSize().label);
    }

    private static Component cornersText(PlayerStatsConfig ps) {
        return Component.literal("Corners: §6" + (ps.isBarRounded() ? "Rounded" : "Square"));
    }

    private static Component valuePositionText(PlayerStatsConfig ps) {
        return Component.literal("Value Position: §6" + ps.getBarValuePosition().label);
    }

    private static Component heldItemNameText(PlayerStatsConfig ps) {
        return Component.literal("Held Item Name: §6" + ps.getHeldItemName().label);
    }

    /** Readouts two to a row, left column then right; leaves {@code y} under the last row. */
    private static void grid(List<AbstractWidget> widgets, int left, int right, int half, int[] y, Readout[] cells,
                             Runnable requestRebuild) {
        for (int i = 0; i < cells.length; i++) {
            readout(widgets, i % 2 == 0 ? left : right, half, y[0], cells[i], requestRebuild);
            if (i % 2 == 1 || i == cells.length - 1) {
                y[0] += ROW;
            }
        }
    }

    /** One readout in a half-width cell: "<Name>: ON/OFF", and its color beside it while it is on. */
    private static void readout(List<AbstractWidget> widgets, int x, int width, int y, Readout r,
                                Runnable requestRebuild) {
        PlayerStatsConfig ps = PlayerStatsConfig.getInstance();
        boolean on = ps.isReadoutOn(r);
        int toggleW = on ? width - SWATCH_W - 4 : width;
        widgets.add(SettingsButtonWidget.builder(onOff(r.label, on), btn -> {
                    ps.setReadoutOn(r, !ps.isReadoutOn(r));
                    ps.save();
                    requestRebuild.run();
                }).bounds(x, y, Math.max(1, toggleW), ROW_H).build());
        if (on) {
            colour(widgets, x + width - SWATCH_W, y, SWATCH_W, "Color", ps.getReadoutColor(r), r.defaultColor,
                    c -> ps.setReadoutColor(r, c));
        }
    }

    private static void header(List<AbstractWidget> widgets, int x, int width, int[] y, String title) {
        y[0] += 4;
        widgets.add(SectionHeaders.row(x, y[0], width, title, false));
        y[0] += 16;
    }

    private static void note(List<AbstractWidget> widgets, int x, int width, int[] y, String text) {
        y[0] += 2;
        widgets.add(new StringWidget(x, y[0], width, 10, Component.literal("§7" + text),
                Minecraft.getInstance().font));
        y[0] += 13;
    }

    private static void toggle(List<AbstractWidget> widgets, int x, int y, int width, String label,
                               BooleanSupplier get, Consumer<Boolean> set, Runnable save, Runnable rebuildOrNull) {
        widgets.add(onOffButton(label, get, set, save, rebuildOrNull, x, y, Math.max(1, width), ROW_H));
    }

    private static void colour(List<AbstractWidget> widgets, int x, int y, int width, String label, int argb,
                               int defaultArgb, IntConsumer apply) {
        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label(label, argb), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), label, argb, defaultArgb,
                            picked -> {
                                apply.accept(picked);
                                PlayerStatsConfig.getInstance().save();
                            }));
                }).bounds(x, y, Math.max(1, width), ROW_H).build());
    }

    private static void slider(List<AbstractWidget> widgets, int x, int y, int width, Supplier<String> text,
                               double normalized, DoubleConsumer apply) {
        slider(widgets, x, y, width, text, normalized, apply, 0);
    }

    /** {@code steps} > 0 snaps the knob to that many equal steps ({@link ThemedSliderButton#steps}). */
    private static void slider(List<AbstractWidget> widgets, int x, int y, int width, Supplier<String> text,
                               double normalized, DoubleConsumer apply, int steps) {
        ThemedSliderButton s = new ThemedSliderButton(x, y, Math.max(1, width), ROW_H, Component.literal(text.get()),
                Math.max(0.0, Math.min(1.0, normalized))) {
            @Override
            protected void updateMessage() {
                setMessage(Component.literal(text.get()));
            }

            @Override
            protected void applyValue() {
                apply.accept(this.value);
            }
        };
        if (steps > 0) {
            s.steps(steps);
        }
        widgets.add(s);
    }
}
