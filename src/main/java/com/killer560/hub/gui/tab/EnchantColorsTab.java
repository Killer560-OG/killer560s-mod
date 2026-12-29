package com.killer560.hub.gui.tab;

import com.killer560.hub.enchantcolors.EnchantColorsConfig;
import com.killer560.hub.enchantcolors.EnchantColorsDefaults;
import com.killer560.hub.enchantcolors.EnchantColorsFeature;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Enchant Colors settings (ships OFF) - see {@link EnchantColorsFeature} for what gets recolored. One tier picker; the static
 *  "Perfect" picker shows only while Perfect Chroma is off, since the real Perfect default is an animated rainbow. */
public class EnchantColorsTab extends BaseTab {

    public EnchantColorsTab() {
        super("Enchants");
    }

    /** Two features side by side (Hide Enchant Descriptions, Enchant Colors), each with its own switch. */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Hide Enchant Descriptions", "Enchant Colors");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        EnchantColorsConfig cfg = EnchantColorsConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        int y = contentY;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Hide Enchant Descriptions", false));
        y += 16;
        widgets.add(onOffButton("Hide Enchant Descriptions", cfg::isHideDescriptionsRaw, cfg::setHideDescriptions,
                cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isHideDescriptionsRaw() || isSearchScan()) {
            widgets.add(onOffButton("Also On Enchanted Books", cfg::isHideOnBooks, cfg::setHideOnBooks, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 26;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Enchant Colors", false));
        y += 16;
        widgets.add(onOffButton("Enchant Colors", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        if (!cfg.isEnabledRaw() && !isSearchScan()) {
            return widgets;
        }
        y += 26;

        // The mixin config is required:false so a signature change can never stop the game booting, but then it could quietly
        // do nothing: say so rather than let the player wonder why lore never changed.
        if (!EnchantColorsFeature.renderHookSeen()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal(
                    "§8Render hook hasn't fired yet - hover an item. If this stays, the mixin didn't apply."), mc.font));
            y += 14;
        }

        int half = (contentWidth - 8) / 2;
        int col2 = contentX + half + 8;

        widgets.add(SettingsButtonWidget.builder(
                onOff("Only Known Enchantments", cfg.isOnlyKnownEnchants()), btn -> {
                    cfg.setOnlyKnownEnchants(!cfg.isOnlyKnownEnchants());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, cfg.isOnlyKnownEnchants() ? contentWidth : half, 18).build());
        if (!cfg.isOnlyKnownEnchants() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Unknown Enchants", cfg.getUnknownColor()), btn -> {
                        Minecraft client = Minecraft.getInstance();
                        McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Unknown Enchant Color",
                                cfg.getUnknownColor(), EnchantColorsDefaults.UNKNOWN, argb -> {
                            cfg.setUnknownColor(argb);
                            cfg.save();
                        }));
                    }).bounds(col2, y, half, 18).build());
        }
        y += 26;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Tier Colors", false));
        y += 16;

        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Poor", cfg.getPoorColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Poor Enchant Color",
                            cfg.getPoorColor(), EnchantColorsDefaults.POOR, argb -> {
                        cfg.setPoorColor(argb);
                        cfg.save();
                    }));
                }).bounds(contentX, y, half, 18).build());
        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Good", cfg.getGoodColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Good Enchant Color",
                            cfg.getGoodColor(), EnchantColorsDefaults.GOOD, argb -> {
                        cfg.setGoodColor(argb);
                        cfg.save();
                    }));
                }).bounds(col2, y, half, 18).build());
        y += 22;

        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Great", cfg.getGreatColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Great Enchant Color",
                            cfg.getGreatColor(), EnchantColorsDefaults.GREAT, argb -> {
                        cfg.setGreatColor(argb);
                        cfg.save();
                    }));
                }).bounds(contentX, y, half, 18).build());
        if (!cfg.isPerfectChroma() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Perfect", cfg.getPerfectColor()), btn -> {
                        Minecraft client = Minecraft.getInstance();
                        McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Perfect Enchant Color",
                                cfg.getPerfectColor(), EnchantColorsDefaults.PERFECT, argb -> {
                            cfg.setPerfectColor(argb);
                            cfg.save();
                        }));
                    }).bounds(col2, y, half, 18).build());
        }
        y += 22;

        // The real Perfect default is an animated rainbow (see EnchantColorsDefaults' class doc), so it is the default here too;
        // the static "Perfect" swatch reappears once this is off, like "Only Known Enchantments" / "Unknown Enchants" above.
        widgets.add(onOffButton("Perfect Chroma", cfg::isPerfectChroma, cfg::setPerfectChroma, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        // The chroma waterfalls diagonally across the whole tooltip (util/ChromaWave); these set how fast the bands sweep
        // and how wide they are. Only while Perfect Chroma is on.
        if (cfg.isPerfectChroma() || isSearchScan()) {
            widgets.add(slider(contentX, y, half, "Chroma Speed", EnchantColorsConfig.MIN_CHROMA_SPEED,
                    EnchantColorsConfig.MAX_CHROMA_SPEED, 0.1f, cfg.getChromaSpeed(), v -> {
                        cfg.setChromaSpeed(v);
                        ThemedSliderButton.saveOnRelease(() -> cfg.save());
                    }));
            widgets.add(slider(col2, y, half, "Chroma Size", EnchantColorsConfig.MIN_CHROMA_SIZE,
                    EnchantColorsConfig.MAX_CHROMA_SIZE, 0.05f, cfg.getChromaSize(), v -> {
                        cfg.setChromaSize(v);
                        ThemedSliderButton.saveOnRelease(() -> cfg.save());
                    }));
            y += 22;
        }

        widgets.add(onOffButton("Bold Perfect", cfg::isPerfectBold, cfg::setPerfectBold, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        // A Giant Killer VII (real max, see EnchantColorsDefaults) is Perfect only because this is on; off never calls
        // anything above Good "Perfect" (it clamps to the table's top color).
        widgets.add(onOffButton("True Max Detection", cfg::isTrueMaxDetection, cfg::setTrueMaxDetection, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 26;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Ultimate Enchants", false));
        y += 16;

        widgets.add(onOffButton("Ultimate Override", cfg::isUltimateEnabled, cfg::setUltimateEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.isUltimateEnabled() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Ultimate Color", cfg.getUltimateColor()), btn -> {
                        Minecraft client = Minecraft.getInstance();
                        McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Ultimate Enchant Color",
                                cfg.getUltimateColor(), EnchantColorsDefaults.ULTIMATE, argb -> {
                            cfg.setUltimateColor(argb);
                            cfg.save();
                        }));
                    }).bounds(contentX, y, half, 18).build());
            widgets.add(onOffButton("Bold", cfg::isUltimateBold, cfg::setUltimateBold, cfg::save,
                    null, col2, y, half, 18));
            y += 22;
        }

        return widgets;
    }

    /** A themed slider over [min, max] snapped to {@code step}, labeled "Label: 1.0x". */
    private static AbstractWidget slider(int x, int y, int width, String label, float min, float max, float step,
                                         float current, java.util.function.Consumer<Float> set) {
        double start = (Math.max(min, Math.min(max, current)) - min) / (double) (max - min);
        return new ThemedSliderButton(x, y, width, 18, sliderLabel(label, current), start) {
            private float shown = current;

            @Override
            protected void updateMessage() {
                setMessage(sliderLabel(label, shown));
            }

            @Override
            protected void applyValue() {
                float raw = (float) (min + this.value * (max - min));
                shown = Math.max(min, Math.min(max, Math.round(raw / step) * step));
                set.accept(shown);
            }
        };
    }

    private static Component sliderLabel(String label, float v) {
        return Component.literal(label + ": " + String.format(java.util.Locale.ROOT, "%.2f", v) + "x");
    }
}
