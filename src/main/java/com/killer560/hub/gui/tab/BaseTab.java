package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.RangeSliderWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.util.NoLimit;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

public abstract class BaseTab {
    public final String name;
    /** The module this tab is from, "" for core (set when the menu is built). */
    public String module = "";

    /** Edit HUD boxes this card's Reset puts back at their default spot (positions live outside the card's config). */
    public java.util.List<String> hudElementIds() {
        return java.util.List.of();
    }

    protected BaseTab(String name) {
        this.name = name;
    }

    /** A switch row's label: {@code "<label>: §aON"} or {@code "<label>: §cOFF"}. */
    public static Component onOff(String label, boolean on) {
        return Component.literal(label + ": " + (on ? "§aON" : "§cOFF"));
    }

    /** An ON/OFF switch row: a click flips the setting and saves, then rebuilds if {@code rebuild} is given, else relabels
     *  from the getter (so a setter that refuses or clamps shows what it kept). */
    /** The shared HUD Text pair (a header plus Text Shadow / Background switches) for HUD {@code id}, under the lowest widget
     *  built so far; {@code defShadow} is what the HUD drew before the setting existed. Returns the pixel below the rows. */
    protected static int hudTextRows(List<AbstractWidget> widgets, String id, String prefix, boolean defShadow, int x, int width) {
        int y = 0;
        for (AbstractWidget a : widgets) {
            y = Math.max(y, a.getY() + a.getHeight());
        }
        y += 6;
        widgets.add(com.killer560.hub.gui.SectionHeaders.row(x, y, width, prefix + "HUD Text", false));
        y += 16;
        int half = (width - 8) / 2;
        widgets.add(onOffButton("Text Shadow", () -> com.killer560.hub.hud.HudTextStyle.shadow(id, defShadow),
                v -> com.killer560.hub.hud.HudTextStyle.setShadow(id, v), () -> { }, null, x, y, half, 18));
        widgets.add(onOffButton("Background", () -> com.killer560.hub.hud.HudTextStyle.background(id),
                v -> com.killer560.hub.hud.HudTextStyle.setBackground(id, v), () -> { }, null, x + half + 8, y, half, 18));
        return y + 22;
    }

    /** The visible label of a settings text box, left of it on its row; returns the x the box starts at. Give the box the same
     *  text as its message, so one tooltip key covers both. */
    protected static int boxLabel(List<AbstractWidget> widgets, String text, int x, int y, int h) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int w = font.width(text);
        widgets.add(new net.minecraft.client.gui.components.StringWidget(x, y, w, h, Component.literal(text), font));
        return x + w + 6;
    }

    /** Width a number box's "Exact" label takes from the slider beside it. */
    protected static int exactW() {
        return net.minecraft.client.Minecraft.getInstance().font.width("Exact") + 4;
    }

    /** "Exact" left of the number box at boxX that sits beside a slider (which gave up exactW()): the box types the slider's value. */
    protected static void exactLabel(List<AbstractWidget> widgets, int boxX, int y, int h) {
        widgets.add(new net.minecraft.client.gui.components.StringWidget(boxX - exactW(), y, exactW() - 4, h,
                Component.literal("Exact"), net.minecraft.client.Minecraft.getInstance().font));
    }

    /** The same label on its own line above a box that spans the row; returns the y the box starts at. */
    protected static int boxLabelAbove(List<AbstractWidget> widgets, String text, int x, int y, int w) {
        widgets.add(new net.minecraft.client.gui.components.StringWidget(x, y, w, 12, Component.literal(text),
                net.minecraft.client.Minecraft.getInstance().font));
        return y + 12;
    }

    /** One line of help text wrapped to {@code w}: a leading color code colors all of it, a wrapped "• " bullet stays indented
     *  (and the indent fits). Returns the y under it. */
    protected static int textLine(List<AbstractWidget> widgets, String line, int x, int y, int w) {
        String color = line.startsWith("§") ? line.substring(0, 2) : "";
        String body = line.substring(color.length());
        boolean bullet = body.startsWith("• ");
        List<String> parts = com.killer560.hub.gui.MenuStyle.wrap(body, Math.max(40, w - (bullet ? 10 : 2)), 4);
        for (int i = 0; i < parts.size(); i++) {
            widgets.add(new net.minecraft.client.gui.components.StringWidget(x, y, w, 10,
                    Component.literal(color + (i > 0 && bullet ? "  " : "") + parts.get(i)),
                    net.minecraft.client.Minecraft.getInstance().font));
            y += 11;
        }
        return y;
    }

    protected static SettingsButtonWidget onOffButton(String label, BooleanSupplier get, Consumer<Boolean> set,
            Runnable save, Runnable rebuild, int x, int y, int w, int h) {
        return SettingsButtonWidget.builder(onOff(label, get.getAsBoolean()), btn -> {
            set.accept(!get.getAsBoolean());
            save.run();
            if (rebuild != null) {
                rebuild.run();
            } else {
                btn.setMessage(onOff(label, get.getAsBoolean()));
            }
        }).bounds(x, y, w, h).build();
    }

    /** A row showing {@code name} with its color swatch; a click opens the color picker, which hands the pick to {@code setter}. */
    protected static SettingsButtonWidget swatchRow(int x, int y, int width, String name, int current, int defaultColor,
            java.util.function.IntConsumer setter) {
        return SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label(name, current), btn -> {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            com.killer560.hub.compat.McCompat.setScreen(client, new com.killer560.hub.gui.ColorPickerScreen(
                    com.killer560.hub.compat.McCompat.screen(client), name, current, defaultColor, setter));
        }).bounds(x, y, width, 18).build();
    }

    /**
     * Rows that only mean something while {@code parent} is on: a click on a parent ({@code "A|B"} for several, "" for
     * none) rebuilds the tab, and while {@code on} is false the {@code names} rows after it are left out and the rows
     * below move up. A menu search keeps them all. A name is a row's label; a final * matches any label starting so, "*" everything after.
     * Never pass a label that rows of two switches share (Color, Leave Last Arrow): the switch that is off takes the other's row.
     */
    protected static void dependents(List<AbstractWidget> widgets, Runnable rebuild, String parent, boolean on,
            String... names) {
        int from = Integer.MAX_VALUE;
        for (String p : parent.split("\\|")) {
            for (int i = 0; i < widgets.size(); i++) {
                if (widgets.get(i) instanceof SettingsButtonWidget b && named(b, p)) {
                    b.after(rebuild);
                    from = Math.min(from, i + 1);
                    break;
                }
            }
        }
        if (on || isSearchScan()) {
            return;
        }
        from = from == Integer.MAX_VALUE ? 0 : from;
        List<AbstractWidget> gone = new ArrayList<>();
        for (String name : names) {
            int hit = -1;
            // Below the parent first; a row built above it (the shared solver color rows) only when none is below.
            for (int start = from; hit < 0 && start >= 0; start = start > 0 && !name.endsWith("*") ? 0 : -1) {
                for (int i = start; i < (start == from ? widgets.size() : from - 1); i++) {
                    AbstractWidget w = widgets.get(i);
                    if (named(w, name)) {
                        gone.add(w);
                        hit = i;
                    } else if (hit >= 0) {
                        break;
                    }
                }
            }
        }
        removeRows(widgets, gone);
    }

    /** {@link #dependents(List, Runnable, String, boolean, String...)} reading the state off the parent rows: on while any reads ON (or none is in the tab). */
    protected static void dependents(List<AbstractWidget> widgets, Runnable rebuild, String parent, String... names) {
        boolean on = false;
        boolean found = false;
        for (String p : parent.split("\\|")) {
            for (AbstractWidget w : widgets) {
                if (w instanceof SettingsButtonWidget b && b.isSwitch() && named(b, p)) {
                    found = true;
                    on |= b.isOn();
                    break;
                }
            }
        }
        dependents(widgets, rebuild, parent, on || !found, names);
    }

    private static boolean named(AbstractWidget w, String name) {
        String text = w.getMessage().getString().replaceAll("\u00a7.", "").trim();
        if (name.endsWith("*")) {
            return text.startsWith(name.substring(0, name.length() - 1));
        }
        return !name.isEmpty() && (text.equals(name) || text.startsWith(name + ":"));
    }

    /** Takes {@code gone} out and closes up every row they leave empty. */
    private static void removeRows(List<AbstractWidget> widgets, List<AbstractWidget> gone) {
        TreeSet<Integer> rows = new TreeSet<>();
        TreeSet<Integer> all = new TreeSet<>();
        widgets.forEach(w -> all.add(w.getY()));
        gone.forEach(w -> rows.add(w.getY()));
        widgets.removeAll(gone);
        for (int y : rows.descendingSet()) {
            Integer next = all.higher(y);
            if (next == null || widgets.stream().anyMatch(w -> w.getY() == y)) {
                continue;
            }
            for (AbstractWidget w : widgets) {
                if (w.getY() > y) {
                    w.setY(w.getY() - (next - y));
                }
            }
            all.remove(y);
            // Rows below have moved up by the same step.
            TreeSet<Integer> moved = new TreeSet<>();
            all.forEach(v -> moved.add(v > y ? v - (next - y) : v));
            all.clear();
            all.addAll(moved);
        }
    }

    /** The first row of a tab: its ON/OFF switch (20 high, rebuilds the tab). True when the rest of the tab is hidden: the switch is OFF and this is not a menu search scan. */
    protected static boolean masterClosed(List<AbstractWidget> widgets, String label, BooleanSupplier get, Consumer<Boolean> set,
            Runnable save, Runnable rebuild, int x, int y, int w) {
        widgets.add(onOffButton(label, get, set, save, rebuild, x, y, w, 20));
        return !get.getAsBoolean() && !isSearchScan();
    }

    /** A slider whose knob position (0..1) goes straight to {@code apply}; saved once when the drag is released. */
    protected static ThemedSliderButton normSlider(int x, int y, int w, int h, Supplier<String> text, double normalized,
            DoubleConsumer apply, Runnable save) {
        return new ThemedSliderButton(x, y, w, h, Component.literal(text.get()), Math.max(0.0, Math.min(1.0, normalized))) {
            @Override
            protected void updateMessage() {
                setMessage(Component.literal(text.get()));
            }

            @Override
            protected void applyValue() {
                apply.accept(this.value);
                saveOnRelease(save);
            }
        };
    }

    /** A slider over {@code stops} uneven stops (a table of values): the knob starts on stop {@code at} and {@code set}
     *  gets the stop index; saved once when the drag is released. */
    protected static ThemedSliderButton stopSlider(int x, int y, int w, Supplier<String> text, int stops, int at,
            java.util.function.IntConsumer set, Runnable save) {
        int n = Math.max(1, stops - 1);
        return normSlider(x, y, w, 18, text, at / (double) n, v -> set.accept((int) Math.round(v * n)), save).steps(n);
    }

    /** A slider from {@code min} to {@code max} snapping to {@code step}; saved once when the drag is released. */
    protected static ThemedSliderButton steppedSlider(int x, int y, int w, int h, Component label, double min,
            double max, double current, double step, DoubleConsumer apply, Supplier<Component> text, Runnable save) {
        double span = max - min;
        double normalized = span <= 0 ? 0 : (current - min) / span;
        return new ThemedSliderButton(x, y, w, h, label, Math.max(0.0, Math.min(1.0, normalized))) {
            @Override
            protected void updateMessage() {
                setMessage(text.get());
            }

            @Override
            protected void applyValue() {
                double raw = min + this.value * span;
                double snapped = Math.round(raw / step) * step;
                apply.accept(Math.max(min, Math.min(max, snapped)));
                saveOnRelease(save);
            }
        };
    }

    /** True only while the menu builds the open tab to show it; false for off-screen builds (search scan, card switch
     *  state, a slider's twin). A tab that does network work in {@link #buildWidgets} checks it. */
    private static boolean onScreenBuild;

    public static boolean isOnScreenBuild() {
        return onScreenBuild;
    }

    /** Set by ModScreen around the open tab's real build; returns the previous value to restore. */
    public static boolean setOnScreenBuild(boolean value) {
        boolean was = onScreenBuild;
        onScreenBuild = value;
        return was;
    }

    /** Builds the widget list when the tab becomes active or needs rebuilding; {@code requestRebuild} lets a callback ask for that. */
    public abstract List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth,
                                                        Runnable requestRebuild);

    /** True for the Menu Theme page: Home shows it as its own row instead of a card, and that row's Customize opens it. */
    public boolean isMenuThemePage() {
        return false;
    }

    /** Whether the tab exists only in the cheat jar; its title is drawn red. Override to return true. */
    public boolean isCheatOnly() {
        return false;
    }

    /** True for a tab whose side-by-side rows must stay on one line in a narrow drawer (its own widths fit), so
     *  {@code ModScreen.stackRows} leaves them. */
    public boolean keepsRows() {
        return false;
    }

    /** True for a card whose rows are set while its switch is off (the switch is a live state that something else turns
     *  on): the drawer then shows no OFF banner and does not dim them. */
    public boolean liveWhileOff() {
        return false;
    }

    /** The card's master on/off among the widgets just built, or null for none. The default takes the first control when it
     *  is an ON/OFF button, else one labeled with the tab's name or "Enabled". Override where that picks wrong. */
    public com.killer560.hub.gui.SettingsButtonWidget masterToggle(List<AbstractWidget> built) {
        AbstractWidget first = null;
        for (AbstractWidget w : built) {
            if (w instanceof net.minecraft.client.gui.components.StringWidget || !w.visible) {
                continue;
            }
            if (first == null || w.getY() < first.getY() || (w.getY() == first.getY() && w.getX() < first.getX())) {
                first = w;
            }
        }
        if (first instanceof com.killer560.hub.gui.SettingsButtonWidget b && b.isSwitch()) {
            return b;
        }
        for (AbstractWidget w : built) {
            if (w instanceof com.killer560.hub.gui.SettingsButtonWidget b && b.isSwitch()) {
                String l = b.parts().label();
                if (l.equalsIgnoreCase(name) || l.equalsIgnoreCase("Enabled") || l.equalsIgnoreCase(name + " Enabled")) {
                    return b;
                }
            }
        }
        return null;
    }

    /** The independent ON/OFF rows the card's switch stands for: usually {@link #masterToggle}; a tab of several side-by-side
     *  features lists each row, and the switch is ON while any is on ({@link com.killer560.hub.gui.MasterSwitch}). */
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        com.killer560.hub.gui.SettingsButtonWidget m = masterToggle(built);
        return m == null ? List.of() : List.of(m);
    }

    /** The tabs whose rows this card shows as sections of its own: a card reset covers their settings too. */
    public List<BaseTab> sections() {
        return List.of();
    }

    /** The ON/OFF rows of {@code built} labeled {@code labels} (those that exist, in the order given). */
    protected static List<com.killer560.hub.gui.SettingsButtonWidget> switchRows(List<AbstractWidget> built, String... labels) {
        List<com.killer560.hub.gui.SettingsButtonWidget> out = new java.util.ArrayList<>();
        for (String l : labels) {
            com.killer560.hub.gui.SettingsButtonWidget b = switchRow(built, l);
            if (b != null) {
                out.add(b);
            }
        }
        return out;
    }

    /** The row in {@code built} whose label (formatting stripped, cut at its ':') is {@code label}, if it is an ON/OFF
     *  switch. For {@link #masterToggles} overrides. */
    protected static com.killer560.hub.gui.SettingsButtonWidget switchRow(List<AbstractWidget> built, String label) {
        for (AbstractWidget w : built) {
            if (w instanceof com.killer560.hub.gui.SettingsButtonWidget b && b.isSwitch()
                    && b.parts().label().equalsIgnoreCase(label)) {
                return b;
            }
        }
        return null;
    }

    /** The labels (formatting stripped, cut at ':') of this tab's rows containing {@code query}, for the search's
     *  setting hits. Built off-screen like {@link #widgetsMatchSearch}. */
    public List<String> searchHits(String query) {
        if (query.trim().isEmpty()) {
            return new java.util.ArrayList<>();
        }
        return searchHitsIn(buildWidgets(0, 0, 200, () -> {}), query);
    }

    /** A search hit naming {@code label} is being opened: a tab with sub-pages shows the page that holds it so scroll-to-row
     *  finds it. */
    public void revealSetting(String label) {
    }

    /** {@link #searchHits}' label matching over a widget list the caller built, for a tab whose search scan is not a
     *  plain {@link #buildWidgets} call (Fast/Auto Leap builds its hidden rows through {@code FastLeapSection}). */
    protected static List<String> searchHitsIn(List<AbstractWidget> widgets, String query) {
        String q = query.toLowerCase(Locale.US).trim();
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (q.isEmpty()) {
            return new java.util.ArrayList<>();
        }
        for (AbstractWidget widget : widgets) {
            String text = net.minecraft.ChatFormatting.stripFormatting(widget.getMessage().getString());
            if (text == null) {
                continue;
            }
            text = text.trim();
            if (!text.isEmpty() && (text.charAt(0) == '▶' || text.charAt(0) == '▼')) {
                text = text.substring(1).trim();
            }
            int colon = text.indexOf(':');
            String label = colon > 0 ? text.substring(0, colon).trim() : text;
            if (!label.isEmpty() && text.toLowerCase(Locale.US).contains(q)) {
                out.add(label);
            }
        }
        return new java.util.ArrayList<>(out);
    }

    /** True while {@link com.killer560.hub.gui.MenuSearch} reads every tab's rows: a tab that hides rows while its switch is
     *  off builds them anyway. Never true while a tab is drawn. */
    private static boolean searchScan;

    public static boolean isSearchScan() {
        return searchScan;
    }

    /** Every widget the menu search reads for this tab, built off-screen with {@link #isSearchScan()} true; a tab with its own
     *  scan mode overrides this like {@link #searchHits}. */
    public List<AbstractWidget> searchScanWidgets() {
        boolean was = searchScan;
        searchScan = true;
        try {
            return buildWidgets(0, 0, 200, () -> {});
        } finally {
            searchScan = was;
        }
    }

    /** Words the search should find this tab by that no row shows (CosmeticsTab's sections). */
    public List<String> searchExtraTexts() {
        return List.of();
    }

    /** The menu card's one-line description, or null to take it from the master toggle's tooltip (the default). */
    public String cardDescription() {
        return null;
    }

    /** Whether this tab matches the search text: its own name or any widget label ({@link #widgetsMatchSearch}). FolderTab
     *  overrides it to compose its own name with its sub-tabs' matches. */
    public boolean matchesSearch(String query) {
        return query.isBlank() || nameMatches(query) || widgetsMatchSearch(query);
    }

    /** Just this tab's own name, for {@link FolderTab#ownNameMatches}. */
    protected boolean nameMatches(String query) {
        return com.killer560.hub.gui.SearchAliases.nameMatches(name, query);
    }

    /** @return whether any widget label contains the query: builds the widgets speculatively (dummy bounds, no-op rebuild),
     *  only from the search field's responder, never per frame. */
    protected boolean widgetsMatchSearch(String query) {
        String q = query.toLowerCase(Locale.US);
        for (AbstractWidget widget : buildWidgets(0, 0, 200, () -> {})) {
            // Strip § codes so a styled header never breaks a match spanning the formatting.
            String text = net.minecraft.ChatFormatting.stripFormatting(widget.getMessage().getString());
            if (text != null && text.toLowerCase(Locale.US).contains(q)) {
                return true;
            }
        }
        return false;
    }
    /** A two-handled delay range in ms ("Name: 59 - 67 ms") over {@link com.killer560.hub.util.RateMs#MIN}..MAX. */
    protected static RangeSliderWidget msRange(int x, int y, int w, String label, int lo, int hi,
                                               java.util.function.BiConsumer<Integer, Integer> set, Runnable save) {
        return msRange(x, y, w, label, com.killer560.hub.util.RateMs.MIN, com.killer560.hub.util.RateMs.MAX, lo, hi, set, save);
    }

    /** {@link #msRange} over a narrower {@code floor}..{@code ceil} (a feature whose old top rate was below 20 CPS). */
    protected static RangeSliderWidget msRange(int x, int y, int w, String label, int floor, int ceil, int lo, int hi,
                                               java.util.function.BiConsumer<Integer, Integer> set, Runnable save) {
        return new RangeSliderWidget(x, y, w, 18, floor, ceil, lo, hi) {
            @Override
            protected Component label(int low, int high) {
                return Component.literal(label + ": " + low + " - " + high + " ms");
            }

            @Override
            protected void onRangeChanged(int low, int high) {
                set.accept(low, high);
                ThemedSliderButton.saveOnRelease(save);
            }
        };
    }

    /** A cooldown slider in ms over {@link com.killer560.hub.util.RateMs#MIN}..MAX, one ms a step. */
    protected static ThemedSliderButton msSlider(int x, int y, int w, String label, java.util.function.IntSupplier get,
                                                 java.util.function.IntConsumer set, Runnable save) {
        return valueSlider(x, y, w, label, " ms", com.killer560.hub.util.RateMs.MIN, com.killer560.hub.util.RateMs.MAX, 1, 0,
                get::getAsInt, v -> set.accept((int) v), save);
    }

    /** A slider over {@code min}..{@code max} snapping to {@code step}, labeled "label: value unit"; {@code decimals} 0 shows
     *  whole numbers. Saves on release. */
    protected static ThemedSliderButton valueSlider(int x, int y, int w, String label, String unit, double min, double max,
                                                    double step, int decimals, java.util.function.DoubleSupplier get,
                                                    DoubleConsumer set, Runnable save) {
        return valueSlider(x, y, w, label, min, max, step,
                v -> String.format(Locale.US, "%." + decimals + "f", v) + unit, get, set, save);
    }

    /** A whole-number limit slider 1..{@code cap} whose right end is the infinity sign and stores {@link NoLimit#NONE}. */
    protected static ThemedSliderButton limitSlider(int x, int y, int w, String label, int cap,
                                                    java.util.function.IntSupplier get, java.util.function.IntConsumer set, Runnable save) {
        return valueSlider(x, y, w, label, 1, cap + 1, 1, v -> v > cap ? NoLimit.SYMBOL : String.valueOf((int) Math.round(v)),
                () -> get.getAsInt() == NoLimit.NONE ? cap + 1 : get.getAsInt(),
                v -> set.accept(v > cap ? NoLimit.NONE : (int) Math.round(v)), save);
    }

    private static ThemedSliderButton valueSlider(int x, int y, int w, String label, double min, double max, double step,
                                                  Function<Double, String> shown, java.util.function.DoubleSupplier get,
                                                  DoubleConsumer set, Runnable save) {
        int n = Math.max(1, (int) Math.round((max - min) / step));
        Function<Double, String> text = v -> label + ": " + shown.apply(v);
        return new ThemedSliderButton(x, y, w, 18, Component.literal(text.apply(get.getAsDouble())),
                Math.max(0.0, Math.min(1.0, (get.getAsDouble() - min) / (max - min)))) {
            private double at() {
                return Math.min(max, min + Math.round(this.value * n) * (max - min) / n);
            }

            @Override
            protected void updateMessage() {
                setMessage(Component.literal(text.apply(at())));
            }

            @Override
            protected void applyValue() {
                set.accept(at());
                saveOnRelease(save);
            }
        }.steps(n);
    }
}
