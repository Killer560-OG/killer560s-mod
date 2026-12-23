package com.killer560.hub.gui.tab;

import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import com.killer560.hub.gui.CommitEditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Base of every Rift and Fishing tab (staged for after 2.0): the feature's switch first (labeled with the tab's name, key "enabled"), then the rows
 * {@link #rows} adds while it is on. Row helpers save on every change. A cheat-only tab builds nothing in a legit jar.
 */
public abstract class IslandFeatureTab extends BaseTab implements KeyCaptureTab {

    protected final IslandConfig cfg;
    private final boolean cheat;
    private final String blurb;
    private String capturing;

    protected IslandFeatureTab(String name, IslandConfig cfg, boolean cheat, String blurb) {
        super(name);
        this.cfg = cfg;
        this.cheat = cheat;
        this.blurb = blurb;
    }

    @Override
    public boolean isCheatOnly() {
        return cheat;
    }

    @Override
    public String cardDescription() {
        return blurb;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        if (cheat && !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        int[] y = {contentY};
        w.add(SettingsButtonWidget.builder(onOff(name, cfg.isEnabledRaw()), b -> {
            cfg.setEnabled(!cfg.isEnabledRaw());
            cfg.save();
            requestRebuild.run();
        }).bounds(contentX, y[0], contentWidth, 20).build());
        y[0] += 26;
        if (cfg.isEnabledRaw() || isSearchScan()) {
            rows(new Rows(w, contentX, y, contentWidth, requestRebuild));
        }
        return w;
    }

    /** The feature's own rows, shown while its switch is on. */
    protected abstract void rows(Rows r);

    @Override
    public boolean isListeningForKey() {
        return capturing != null;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        if (capturing != null) {
            cfg.set(capturing, keyCode);
            cfg.save();
        }
        capturing = null;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = null;
    }

    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    @Override
    public void onMouseCaptured(int button) {
        if (capturing != null) {
            cfg.set(capturing, KeyUtil.codeForMouseButton(button));
            cfg.save();
        }
        capturing = null;
    }

    /** Lays rows out top to bottom. */
    protected final class Rows {
        private final List<AbstractWidget> w;
        private final int x;
        private final int[] y;
        private final int width;
        private final Runnable rebuild;

        Rows(List<AbstractWidget> w, int x, int[] y, int width, Runnable rebuild) {
            this.w = w;
            this.x = x;
            this.y = y;
            this.width = width;
            this.rebuild = rebuild;
        }

        /** Hides the named rows while {@code parent}'s setting is off (see {@link BaseTab#dependents}). */
        public void when(boolean on, String parent, String... names) {
            dependents(w, rebuild, parent, on, names);
        }

        /** As {@link #when(boolean, String, String...)}, reading the state off the parent rows. */
        public void when(String parent, String... names) {
            dependents(w, rebuild, parent, names);
        }

        public void toggle(String label, String key) {
            toggle(label, key, false);
        }

        /** An ON/OFF row; {@code rebuild} redraws the tab after a press (for rows that show or hide others). */
        public void toggle(String label, String key, boolean rebuildAfter) {
            w.add(SettingsButtonWidget.builder(onOff(label, cfg.on(key)), b -> {
                cfg.set(key, !cfg.on(key));
                cfg.save();
                b.setMessage(onOff(label, cfg.on(key)));
                if (rebuildAfter) {
                    rebuild.run();
                }
            }).bounds(x, y[0], width, 18).build());
            y[0] += 22;
        }

        /** A whole-number slider over the key's declared range, shown as {@code label: <value><unit>}. */
        public void slider(String label, String key, String unit) {
            slider(label, key, v -> v + unit);
        }

        /** A whole-number slider whose value is shown through {@code shown} (e.g. tenths as "0.5 blocks"). */
        public void slider(String label, String key, IntFunction<String> shown) {
            int min = cfg.min(key);
            int max = cfg.max(key);
            double range = Math.max(1, max - min);
            w.add(new ThemedSliderButton(x, y[0], width, 18, sliderText(label, key, shown), (cfg.num(key) - min) / range) {
                @Override
                protected void updateMessage() {
                    setMessage(sliderText(label, key, shown));
                }

                @Override
                protected void applyValue() {
                    cfg.set(key, (int) Math.round(min + this.value * range));
                    saveOnRelease(cfg::save);
                }
            });
            y[0] += 22;
        }

        private Component sliderText(String label, String key, IntFunction<String> shown) {
            return Component.literal(label + ": §b" + shown.apply(cfg.num(key)));
        }

        /** An ARGB color row (the key holds the color as an int) opening the color picker; {@code def} is its Reset. */
        public void color(String label, String key, int def) {
            MiningQolRows.color(w, x, y[0], width, label, () -> cfg.num(key), v -> cfg.set(key, v), def, cfg::save);
            y[0] += 22;
        }

        /** A color row showing the color drawn ({@code resolved}); 0 stored = the normal one. Left click opens the picker, right click resets. */
        public void autoColor(String label, String key, java.util.function.IntSupplier resolved) {
            java.util.function.Supplier<Component> text = () -> com.killer560.hub.gui.ColorSwatch.label(label, resolved.getAsInt());
            w.add(SettingsButtonWidget.builder(text.get(), b -> {
                Minecraft mc = Minecraft.getInstance();
                com.killer560.hub.compat.McCompat.setScreen(mc, new com.killer560.hub.gui.ColorPickerScreen(
                        com.killer560.hub.compat.McCompat.screen(mc), label, resolved.getAsInt(), 0, v -> {
                            cfg.set(key, v);
                            cfg.save();
                        }));
            }).secondaryPress(b -> {
                cfg.set(key, 0);
                cfg.save();
                b.setMessage(text.get());
            }).bounds(x, y[0], width, 18).build());
            y[0] += 22;
        }

        /** A button putting color rows back to their normal colors. */
        public void resetColors(String label, String... keys) {
            w.add(SettingsButtonWidget.builder(Component.literal(label), b -> {
                for (String key : keys) cfg.set(key, 0);
                cfg.save();
                rebuild.run();
            }).bounds(x, y[0], width, 18).build());
            y[0] += 22;
        }

        /** A row stepping through {@code count} named values stored as an index. */
        public void cycle(String label, String key, int count, IntFunction<String> names) {
            cycle(label, key, count, names, false);
        }

        /** As {@link #cycle(String, String, int, IntFunction)}; {@code rebuildAfter} redraws the tab (rows that depend on the value). */
        public void cycle(String label, String key, int count, IntFunction<String> names, boolean rebuildAfter) {
            w.add(SettingsButtonWidget.cycling(Component.literal(label + ": §b" + names.apply(cfg.num(key))), (b, dir) -> {
                cfg.set(key, SettingsButtonWidget.step(cfg.num(key), dir, count));
                cfg.save();
                b.setMessage(Component.literal(label + ": §b" + names.apply(cfg.num(key))));
                if (rebuildAfter) rebuild.run();
            }).bounds(x, y[0], width, 18).build());
            y[0] += 22;
        }

        /** Click, then press a key (or mouse button); Escape clears it. */
        public void key(String label, String key) {
            int code = cfg.num(key);
            Component msg = key.equals(capturing) ? Component.literal("Press any key...")
                    : Component.literal(label + ": " + (code == KeyUtil.NONE ? "§7Not Set" : KeyUtil.bindDisplayName(code)));
            w.add(SettingsButtonWidget.builder(msg, b -> {
                capturing = key;
                b.setMessage(Component.literal("Press any key..."));
            }).bounds(x, y[0], width, 18).build());
            y[0] += 22;
        }

        public void text(String label, String key, int maxLength) {
            CommitEditBox box = box(label, maxLength, cfg.text(key));
            box.setResponder(v -> cfg.set(key, v));
            box.applies(cfg::save);
        }

        /** A box for a typed whole number (commas allowed), held to the key's range; anything else typed puts the last one back. */
        public void number(String label, String key) {
            CommitEditBox box = box(label, 12, String.valueOf(cfg.num(key)));
            box.appliesOnFinish(() -> {
                try {
                    cfg.set(key, Integer.parseInt(box.getValue().replace(",", "").trim()));
                    cfg.save();
                } catch (NumberFormatException e) {
                    box.rejected();
                }
                box.setValue(String.valueOf(cfg.num(key)));
            });
        }

        private CommitEditBox box(String label, int maxLength, String value) {
            Minecraft mc = Minecraft.getInstance();
            w.add(new StringWidget(x, y[0] + 2, width, 12, Component.literal("§7" + label), mc.font));
            y[0] += 14;
            CommitEditBox box = new CommitEditBox(mc.font, x, y[0], width, 18, Component.literal(label));
            box.setMaxLength(maxLength);
            box.setValue(value);
            w.add(box);
            y[0] += 22;
            return box;
        }

        /** A section header; red for a cheat-only section. */
        public void header(String text, boolean red) {
            w.add(new StringWidget(x, y[0], width, 12, SectionHeaders.header(text, red), Minecraft.getInstance().font));
            y[0] += 14;
        }

        public void note(String text) {
            w.add(new StringWidget(x, y[0], width, 12, Component.literal("§7" + text), Minecraft.getInstance().font));
            y[0] += 14;
        }

        public void button(String label, Runnable action) {
            w.add(SettingsButtonWidget.builder(Component.literal(label), b -> {
                action.run();
                rebuild.run();
            }).bounds(x, y[0], width, 18).build());
            y[0] += 22;
        }
    }
}
