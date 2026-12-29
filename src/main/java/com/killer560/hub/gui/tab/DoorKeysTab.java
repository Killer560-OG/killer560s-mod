package com.killer560.hub.gui.tab;

import com.killer560.hub.doorkeys.DoorKeysConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Door Keys settings - see {@link com.killer560.hub.doorkeys.DoorKeysFeature}'s class doc. */
public class DoorKeysTab extends BaseTab {

    public DoorKeysTab() {
        super("Door Keys");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        DoorKeysConfig cfg = DoorKeysConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        if (masterClosed(widgets, "Door Keys", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Wither Key", cfg::isHighlightWither, cfg::setHighlightWither, cfg::save,
                null, col2aX, y, col2W, 18));
        widgets.add(onOffButton("Blood Key", cfg::isHighlightBlood, cfg::setHighlightBlood, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 22;

        widgets.add(onOffButton("Show Tracer", cfg::isShowTracer, cfg::setShowTracer, cfg::save,
                requestRebuild, col2aX, y, col2W, 18));
        if (cfg.isShowTracer() || isSearchScan()) {
            float span = DoorKeysConfig.MAX_TRACER_THICKNESS - DoorKeysConfig.MIN_TRACER_THICKNESS;
            widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, thicknessText(cfg),
                    (cfg.getTracerThickness() - DoorKeysConfig.MIN_TRACER_THICKNESS) / span) {
                @Override
                protected void updateMessage() {
                    setMessage(thicknessText(cfg));
                }

                @Override
                protected void applyValue() {
                    float raw = DoorKeysConfig.MIN_TRACER_THICKNESS + (float) this.value * span;
                    cfg.setTracerThickness(Math.round(raw * 2f) / 2f);
                    saveOnRelease(() -> cfg.save());
                }
            });
        }
        y += 22;

        // Toggle between sphere and radius: how the pickup range is drawn.
        widgets.add(SettingsButtonWidget.cycling(rangeText(cfg), (btn, dir) -> {
                    cfg.setRangeStyle(SettingsButtonWidget.step(cfg.getRangeStyle(), dir,
                            DoorKeysConfig.RANGE_STYLE_NAMES.length));
                    cfg.save();
                    btn.setMessage(rangeText(cfg));
                    // Circle Height and Sphere Fill are built only for their own style, so the rows must be rebuilt.
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 26;

        // The circle's line thickness and height, and the circle / sphere color (the tracer uses it too).
        // Each key shows its own colors (black Wither Key, red Blood Key by default); right-click a color resets it.
        boolean sphere = cfg.getRangeStyle() == DoorKeysConfig.RANGE_SPHERE;
        // The radius applies to the sphere and the circle. Far left follows the key pickup range (the Key Base Range + 5); otherwise 1-10 blocks.
        float rSpan = DoorKeysConfig.MAX_RADIUS - DoorKeysConfig.MIN_RADIUS;
        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, radiusText(cfg),
                cfg.getRadius() == DoorKeysConfig.RADIUS_PICKUP ? 0.0
                        : (cfg.getRadius() - DoorKeysConfig.MIN_RADIUS) / rSpan) {
            @Override
            protected void updateMessage() {
                setMessage(radiusText(cfg));
            }

            @Override
            protected void applyValue() {
                float raw = this.value <= 0.0 ? DoorKeysConfig.RADIUS_PICKUP
                        : Math.max(DoorKeysConfig.MIN_RADIUS,
                                Math.round((DoorKeysConfig.MIN_RADIUS + (float) this.value * rSpan) * 2f) / 2f);
                cfg.setRadius(raw);
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 22;
        if (!sphere || isSearchScan()) {   // the sphere has no line, and keeps its center on the key's stand
            float tSpan = DoorKeysConfig.MAX_CIRCLE_THICKNESS - DoorKeysConfig.MIN_CIRCLE_THICKNESS;
            widgets.add(new ThemedSliderButton(col2aX, y, col2W, 18, circleThicknessText(cfg),
                    (cfg.getCircleThickness() - DoorKeysConfig.MIN_CIRCLE_THICKNESS) / tSpan) {
                @Override
                protected void updateMessage() {
                    setMessage(circleThicknessText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setCircleThickness(Math.round((DoorKeysConfig.MIN_CIRCLE_THICKNESS + (float) this.value * tSpan) * 2f) / 2f);
                    saveOnRelease(() -> cfg.save());
                }
            });
            float lSpan = DoorKeysConfig.MAX_CIRCLE_LIFT - DoorKeysConfig.MIN_CIRCLE_LIFT;
            widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, circleLiftText(cfg),
                    (cfg.getCircleLift() - DoorKeysConfig.MIN_CIRCLE_LIFT) / lSpan) {
                @Override
                protected void updateMessage() {
                    setMessage(circleLiftText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setCircleLift(Math.round((DoorKeysConfig.MIN_CIRCLE_LIFT + (float) this.value * lSpan) * 10f) / 10f);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
        }
        String shape = sphere ? "Sphere" : "Circle";
        for (boolean blood : new boolean[]{false, true}) {
            String key = blood ? "Blood " : "Wither ";
            int dflt = blood ? DoorKeysConfig.BLOOD_DEFAULT : DoorKeysConfig.WITHER_DEFAULT;
            widgets.add(colorButton(key + shape + " Color", () -> cfg.getCircleColor(blood), v -> cfg.setCircleColor(blood, v),
                    dflt, cfg, contentX, y, contentWidth));
            y += 22;
        }
        widgets.add(SettingsButtonWidget.builder(Component.literal("Reset Key Colors to Default"), btn -> {
            cfg.resetColors();
            cfg.save();
            requestRebuild.run();
        }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;
        y += 4;

        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Cheat Build - ESP", true));
            y += 16;

            widgets.add(onOffButton("ESP Through Walls", cfg::isThroughWallsRaw, cfg::setThroughWalls, cfg::save,
                    null, contentX, y, contentWidth, 18));
        }

        dependents(widgets, requestRebuild, "Show Tracer", "Tracer Thickness");
        dependents(widgets, requestRebuild, "Blood Key", "Blood " + shape + " Color");
        dependents(widgets, requestRebuild, "Wither Key", "Wither " + shape + " Color");
        return widgets;
    }

    /** A color row showing its actual color; left click opens the picker, right click puts it back to {@code dflt}. */
    private static SettingsButtonWidget colorButton(String label, java.util.function.IntSupplier get,
                                                    java.util.function.IntConsumer set, int dflt,
                                                    DoorKeysConfig cfg, int x, int y, int w) {
        java.util.function.Supplier<Component> text = () -> com.killer560.hub.gui.ColorSwatch.label(label, get.getAsInt());
        return SettingsButtonWidget.builder(text.get(), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    com.killer560.hub.compat.McCompat.setScreen(client, new com.killer560.hub.gui.ColorPickerScreen(
                            com.killer560.hub.compat.McCompat.screen(client), label, get.getAsInt(), dflt, argb -> {
                        set.accept(argb);
                        cfg.save();
                    }));
                }).secondaryPress(btn -> {
                    set.accept(dflt);
                    cfg.save();
                    btn.setMessage(text.get());
                }).bounds(x, y, w, 18).build();
    }

    private static Component circleThicknessText(DoorKeysConfig cfg) {
        return Component.literal(String.format(Locale.US, "Circle Thickness: %.1f", cfg.getCircleThickness()));
    }

    private static Component radiusText(DoorKeysConfig cfg) {
        return cfg.getRadius() == DoorKeysConfig.RADIUS_PICKUP ? Component.literal(String.format(Locale.US, "Radius: Pickup Range (%.1f)", cfg.drawnRadius())) : Component.literal(String.format(Locale.US, "Radius: %.1f", cfg.getRadius()));
    }

    private static Component circleLiftText(DoorKeysConfig cfg) {
        return Component.literal(String.format(Locale.US, "Circle Height: %+.1f", cfg.getCircleLift()));
    }

    private static Component rangeText(DoorKeysConfig cfg) {
        return Component.literal("Pickup Shape: " + DoorKeysConfig.RANGE_STYLE_NAMES[cfg.getRangeStyle()]);
    }

    private static Component thicknessText(DoorKeysConfig cfg) {
        return Component.literal(String.format(Locale.US, "Tracer Thickness: %.1f", cfg.getTracerThickness()));
    }
}
