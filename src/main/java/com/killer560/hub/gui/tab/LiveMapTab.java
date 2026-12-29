package com.killer560.hub.gui.tab;

import com.killer560.hub.bloodrush.BloodRushConfig;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.livemap.LiveMapConfig;
import com.killer560.hub.livemap.MapMarks;
import com.killer560.hub.livemap.MapSchemeEditorScreen;
import com.killer560.hub.livemap.MapThemes;
import com.killer560.hub.livemap.predict.PredictiveRoomsConfig;
import com.killer560.hub.mapping.MappingConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import com.killer560.hub.compat.McCompat;

/**
 * Dungeon Map: the HUD map, how both maps look, and its themes. Room colors exist only under the Custom theme
 * ({@link MapSchemeEditorScreen}). Funny Map rows are cheat build only, at the bottom.
 */
public class LiveMapTab extends BaseTab {

    public LiveMapTab() {
        super("Dungeon Map");
    }

    /** The Scheme row, relabeled while its name is typed. */
    private SettingsButtonWidget schemeRow;

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        schemeRow = null;
        MappingConfig mapping = MappingConfig.getInstance();
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int colB = contentX + colW + gap;
        int full = contentWidth;
        int y = contentY;

        widgets.add(onOffButton("Dungeon Map", cfg::isEnabledRaw, cfg::setEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isEnabledRaw() || isSearchScan()) {
            // Predictive Rooms sits under the map's switch. Hidden while Funny Map is on, which already covers it; saved values are kept.
            PredictiveRoomsConfig pcfg = PredictiveRoomsConfig.getInstance();
            if (!cfg.isFunnyMap() || isSearchScan()) {
                widgets.add(onOffButton("Predictive Rooms", pcfg::isEnabledRaw, pcfg::setEnabled, pcfg::save,
                        null, contentX, y, contentWidth, 18));
                y += 20;
                widgets.add(onOffButton("Special Room Guess", pcfg::isSpecialGuessRaw, pcfg::setSpecialGuess, pcfg::save,
                        null, contentX, y, contentWidth, 18));
                y += 20;
            }
            // Stays with Funny Map on: there it fills in what the scan has not reached.
            widgets.add(onOffButton("Predict Unseen Rooms", pcfg::isLayoutGuessRaw, pcfg::setLayoutGuess, pcfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 24;
            widgets.add(onOffButton("Room Labels", cfg::isRoomLabelsOn, cfg::setRoomLabelsOn, cfg::save, requestRebuild,
                    contentX, y, full, 18));
            y += 20;
            if (cfg.isRoomLabelsOn() || isSearchScan()) {
                widgets.add(cycle("Label Style", LiveMapConfig.ROOM_LABEL_STYLES, cfg::getRoomLabelStyle, cfg::setRoomLabelStyle,
                        cfg, contentX, y, full));
                y += 20;
            }
            widgets.add(onOffButton("Show Teammates", cfg::isShowTeammates, cfg::setShowTeammates, cfg::save,
                    requestRebuild, contentX, y, full, 18));
            y += 20;
            if (cfg.isShowTeammates() || isSearchScan()) {
                // Player Heads shows only under Show Teammates.
                widgets.add(onOffButton("Player Heads", cfg::isPlayerHeads, cfg::setPlayerHeads, cfg::save,
                        requestRebuild, contentX, y, full, 18));
                y += 20;
                if (cfg.isPlayerHeads() || isSearchScan()) {
                    widgets.add(toggle("Only My Head", cfg::isOnlyMyHead, cfg::setOnlyMyHead, cfg, contentX, y, full));
                    y += 20;
                }
            }
            widgets.add(toggle("Recolor by Class", cfg::isClassRecolorTeammates, cfg::setClassRecolorTeammates, cfg,
                    contentX, y, colW));
            widgets.add(toggle("Names Holding Leap", cfg::isLeapNames, cfg::setLeapNames, cfg, colB, y, colW));
            y += 20;
            widgets.add(slider("Player Marker Size", cfg::getIconScale, v -> cfg.setIconScale((float) v), 0.5, 3, "x",
                    cfg, contentX, y, colW));
            widgets.add(toggle("Mark Reported Rooms", cfg::isMarkReportedRooms, cfg::setMarkReportedRooms, cfg, colB, y,
                    colW));
            y += 24;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Map Appearance", false));
        y += 16;
        widgets.add(toggle("Color Rooms by Type", cfg::isColourByType, cfg::setColourByType, cfg, contentX, y, colW));
        widgets.add(slider("Darken Unexplored", cfg::getDarkenUnopened, v -> cfg.setDarkenUnopened((float) v), 0, 0.9, "",
                cfg, colB, y, colW));
        y += 20;
        widgets.add(slider("Font Scale", cfg::getFontScale, v -> cfg.setFontScale((float) v), 0.5, 3, "x", cfg, contentX, y, colW));
        widgets.add(toggle("Text Shadow", cfg::isTextShadow, cfg::setTextShadow, cfg, colB, y, colW));
        y += 20;
        widgets.add(onOffButton("Wither Door Outline", cfg::isWitherDoorOutline, cfg::setWitherDoorOutline, cfg::save,
                requestRebuild, contentX, y, full, 18));
        y += 20;
        if (cfg.isWitherDoorOutline() || isSearchScan()) {
            widgets.add(colour("Wither Door Outline Color", cfg::getWitherDoorOutlineColor, cfg::setWitherDoorOutlineColor,
                    LiveMapConfig.DEFAULT_WITHER_DOOR_OUTLINE_COLOR, cfg, contentX, y, colW));
            widgets.add(slider("Wither Door Outline Thickness", cfg::getWitherDoorOutlineThickness,
                    v -> cfg.setWitherDoorOutlineThickness((int) Math.round(v)),
                    LiveMapConfig.MIN_WITHER_DOOR_OUTLINE_THICKNESS, LiveMapConfig.MAX_WITHER_DOOR_OUTLINE_THICKNESS, " px",
                    cfg, colB, y, colW));
            y += 20;
        }
        widgets.add(onOffButton("Custom Checkmark Sprite", cfg::isCustomCheckmarks, cfg::setCustomCheckmarks, cfg::save,
                requestRebuild, contentX, y, full, 18));
        y += 20;
        if (cfg.isCustomCheckmarks() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.cycling(sourceText(cfg), (btn, dir) -> {
                        cfg.setCheckmarkSource(SettingsButtonWidget.step(cfg.getCheckmarkSource(), dir,
                                LiveMapConfig.CHECKMARK_SOURCE_NAMES.length));
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX, y, full, 18).build());
            y += 20;
            if (cfg.getCheckmarkSource() == 1 || isSearchScan()) {
                widgets.add(SettingsButtonWidget.builder(Component.literal("Open Sprite Folder"), btn -> {
                            MapMarks.reloadUserSprites();
                            MapMarks.openSpriteFolder();
                        }).bounds(contentX, y, full, 18).build());
                y += 20;
            }
        }
        y += 4;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Map Theme", false));
        y += 16;
        widgets.add(SettingsButtonWidget.cycling(themeText(cfg), (btn, dir) -> {
                    cfg.setMapTheme(SettingsButtonWidget.step(cfg.getMapTheme(), dir));
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, full, 18).build());
        y += 20;
        if (cfg.getMapTheme() == MapThemes.Theme.CUSTOM && cfg.getActiveScheme() >= 0 || isSearchScan()) {
            // Room colors can only be adjusted under Custom.
            schemeRow = SettingsButtonWidget.cycling(schemeText(cfg), (btn, dir) -> {
                        cfg.useScheme(SettingsButtonWidget.step(cfg.getActiveScheme(), dir, cfg.getSchemes().size()));
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX, y, full, 18).build();
            widgets.add(schemeRow);
            y += 20;
            widgets.add(SettingsButtonWidget.builder(Component.literal("Edit Scheme"), btn -> openEditor(cfg.getActiveScheme()))
                    .bounds(contentX, y, colW, 18).build());
            widgets.add(SettingsButtonWidget.builder(Component.literal("New Custom Scheme"), btn -> {
                        LiveMapConfig c = LiveMapConfig.getInstance();
                        int made = c.newScheme();
                        c.save();
                        openEditor(made);
                    }).bounds(colB, y, colW, 18).build());
        } else {
            widgets.add(SettingsButtonWidget.builder(Component.literal("New Custom Scheme"), btn -> {
                        LiveMapConfig c = LiveMapConfig.getInstance();
                        int made = c.newScheme();
                        c.save();
                        openEditor(made);
                    }).bounds(contentX, y, full, 18).build());
        }
        y += 20;
        boolean custom = cfg.getMapTheme() == MapThemes.Theme.CUSTOM && cfg.getActiveScheme() >= 0;
        if (custom || isSearchScan()) {
            // The scheme's name and colors; the sample floor stays in the editor.
            widgets.add(new net.minecraft.client.gui.components.StringWidget(contentX, y, full, 12,
                    Component.literal("Scheme name"), Minecraft.getInstance().font));
            y = MapSchemeEditorScreen.rows(widgets, custom ? cfg.getActiveScheme() : -1, contentX, y + 12, full, 2,
                    requestRebuild,
                    () -> {
                        if (schemeRow != null) {
                            schemeRow.setMessage(schemeText(cfg));
                        }
                    }, requestRebuild);
        }
        widgets.add(colour("Map Background", cfg::getMapBackground, cfg::setMapBackground,
                LiveMapConfig.DEFAULT_MAP_BACKGROUND, cfg, contentX, y, colW));
        widgets.add(colour("Border Color", cfg::getMapBorderColor, cfg::setMapBorderColor, LiveMapConfig.DEFAULT_MAP_BORDER,
                cfg, colB, y, colW));
        y += 24;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Map Extras", false));
        y += 16;
        widgets.add(mappingToggle("Extra Info Overlay", mapping::isExtraInfoEnabled, mapping::setExtraInfoEnabled, mapping,
                contentX, y, colW));
        widgets.add(slider("Extra Info Scale", mapping::getExtraInfoScale, v -> mapping.setExtraInfoScale((float) v),
                MappingConfig.MIN_EXTRA_INFO_SCALE, MappingConfig.MAX_EXTRA_INFO_SCALE, "x", mapping::save, colB, y, colW));
        y += 24;
        // Lives in BloodRushConfig (where it was first saved); works with the helper off.
        if (com.killer560.hub.modules.Modules.installed("bloodrush")) {
            BloodRushConfig mini = BloodRushConfig.getInstance();
            widgets.add(onOffButton("Dungeon Map Mini Boss", mini::isMiniMapRaw, mini::setMiniMap, mini::save, null,
                    contentX, y, colW, 18));
            int themed = com.killer560.hub.gui.ThemeAccent.light(0xFFFFAA00);
            widgets.add(colour("Mini Boss Map Color",
                    () -> mini.getMiniMapColor() != 0 ? mini.getMiniMapColor() : themed, v -> {
                        mini.setMiniMapColor(v == themed ? 0 : v);
                        mini.save();
                    }, themed, cfg, colB, y, colW));
            y += 24;
        }

        // ---- cheat build: Funny Map, at the bottom
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Cheat Build - Funny Map", true));
            y += 16;
            widgets.add(onOffButton("Funny Map", cfg::isFunnyMapRaw, cfg::setFunnyMap, cfg::save,
                    requestRebuild, contentX, y, full, 18));
            y += 20;
            if (cfg.isFunnyMapRaw() || isSearchScan()) {
                widgets.add(toggle("Show Mimic Room", cfg::isShowMimicRoomRaw, cfg::setShowMimicRoom, cfg, contentX, y, colW));
                widgets.add(colour("Mimic Room Color", cfg::getMimicColorRaw, cfg::setMimicColor, 0x33FF0000, cfg, colB, y,
                        colW));
                y += 20;
            }
        }
        dependents(widgets, requestRebuild, "Dungeon Map", cfg.isEnabledRaw(), "*");
        dependents(widgets, requestRebuild, "Dungeon Map Mini Boss", "Mini Boss Map Color");
        dependents(widgets, requestRebuild, "Show Mimic Room", "Mimic Room Color");
        dependents(widgets, requestRebuild, "Extra Info Overlay", "Extra Info Scale");
        return widgets;
    }

    private static Component themeText(LiveMapConfig cfg) {
        return Component.literal("Map Theme: " + cfg.getMapTheme().label);
    }

    private static Component schemeText(LiveMapConfig cfg) {
        MapThemes.Scheme s = cfg.activeSchemeOrNull();
        return Component.literal("Scheme: " + (s == null ? "-" : s.name));
    }

    private static Component sourceText(LiveMapConfig cfg) {
        return Component.literal("Sprite: " + LiveMapConfig.CHECKMARK_SOURCE_NAMES[cfg.getCheckmarkSource()]);
    }

    private static void openEditor(int scheme) {
        Minecraft client = Minecraft.getInstance();
        McCompat.setScreen(client, new MapSchemeEditorScreen(McCompat.screen(client), scheme));
    }

    interface BoolGetter {
        boolean get();
    }

    interface BoolSetter {
        void set(boolean v);
    }

    static AbstractWidget toggle(String label, BoolGetter get, BoolSetter set, LiveMapConfig cfg, int x, int y, int w) {
        return onOffButton(label, get::get, set::set, cfg::save, null, x, y, w, 18);
    }

    /** Same shape as {@link #toggle}, for {@link MappingConfig}, which persists itself. */
    static AbstractWidget mappingToggle(String label, BoolGetter get, BoolSetter set, MappingConfig cfg, int x, int y, int w) {
        return onOffButton(label, get::get, set::set, cfg::save, null, x, y, w, 18);
    }

    /** A setting that steps through {@code names}: left click forward, right click back, wrapping. */
    static AbstractWidget cycle(String label, String[] names, java.util.function.IntSupplier get, IntConsumer set,
                                LiveMapConfig cfg, int x, int y, int w) {
        Supplier<Component> text = () -> Component.literal(label + ": " + names[get.getAsInt()]);
        return SettingsButtonWidget.cycling(text.get(), (btn, dir) -> {
                    set.accept(SettingsButtonWidget.step(get.getAsInt(), dir, names.length));
                    cfg.save();
                    btn.setMessage(text.get());
                }).bounds(x, y, w, 18).build();
    }

    static AbstractWidget slider(String label, DoubleSupplier get, DoubleConsumer set, double min, double max, String unit,
                                 LiveMapConfig cfg, int x, int y, int w) {
        return slider(label, get, set, min, max, unit, cfg::save, x, y, w);
    }

    /** {@link #slider} for a setting another config class saves. */
    static AbstractWidget slider(String label, DoubleSupplier get, DoubleConsumer set, double min, double max, String unit,
                                 Runnable save, int x, int y, int w) {
        Supplier<Component> text = () -> {
            double v = get.getAsDouble();
            String num = v == Math.rint(v) ? String.valueOf((long) v)
                    : String.format(Locale.US, Math.abs(v * 10 - Math.rint(v * 10)) < 1e-6 ? "%.1f" : "%.2f", v);
            return Component.literal(label + ": " + num + unit);
        };
        return new ThemedSliderButton(x, y, w, 18, text.get(), (get.getAsDouble() - min) / (max - min)) {
            @Override
            protected void updateMessage() {
                setMessage(text.get());
            }

            @Override
            protected void applyValue() {
                set.accept(min + this.value * (max - min));
                saveOnRelease(save);
            }
        };
    }

    static AbstractWidget colour(String label, java.util.function.IntSupplier get, IntConsumer set, int def,
                                 LiveMapConfig cfg, int x, int y, int w) {
        return SettingsButtonWidget.builder(ColorSwatch.label(label, get.getAsInt()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), label, get.getAsInt(), def, argb -> {
                        set.accept(argb);
                        cfg.save();
                    }));
                }).bounds(x, y, w, 18).build();
    }
}
