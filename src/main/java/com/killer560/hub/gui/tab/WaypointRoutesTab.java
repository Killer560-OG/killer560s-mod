package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.routes.Route;
import com.killer560.hub.routes.RouteStore;
import com.killer560.hub.routes.SkyblockArea;
import com.killer560.hub.routes.WaypointRoutesConfig;
import com.killer560.hub.routes.WaypointRoutesFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/** Waypoint Routes - see {@link WaypointRoutesFeature}. Route list (select/delete), selected-route settings,
 *  clipboard import/export, display options and keybinds. */
public class WaypointRoutesTab extends BaseTab implements KeyCaptureTab {

    private int capturingKey = -1;
    private String pendingDeleteId = null;
    private boolean pendingClear = false;

    public WaypointRoutesTab() {
        super("Waypoint Routes");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        WaypointRoutesConfig cfg = WaypointRoutesConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        int y = contentY;
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2bX = contentX + col2W + gap;
        int col3W = (contentWidth - gap * 2) / 3;
        int col3bX = contentX + col3W + gap;
        int col3cX = contentX + (col3W + gap) * 2;

        if (masterClosed(widgets, "Waypoint Routes", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 28;

        String areaKey = SkyblockArea.key();
        Route active = WaypointRoutesFeature.activeRoute();
        widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal("Area: §6"
                + SkyblockArea.label(areaKey) + "§r   Active: §6" + (active == null ? "None" : active.name)),
                client.font));
        y += 16;

        widgets.add(SettingsButtonWidget.builder(Component.literal("New Route"), btn -> {
                    Route route = RouteStore.create("Route");
                    RouteStore.save();
                    cfg.setSelectedRouteId(route.id);
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, col3W, 18).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Import Clipboard"), btn -> {
                    WaypointRoutesFeature.importFromClipboard();
                    requestRebuild.run();
                }).bounds(col3bX, y, col3W, 18).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Export Selected"), btn ->
                        WaypointRoutesFeature.exportToClipboard(RouteStore.byId(cfg.getSelectedRouteId())))
                .bounds(col3cX, y, col3W, 18).build());
        y += 24;

        int deleteW = 50;
        for (Route route : RouteStore.all()) {
            boolean selected = route.id.equals(cfg.getSelectedRouteId());
            boolean activeHere = active != null && active.id.equals(route.id);
            String text = (selected ? "§6> " : "") + route.name + " §7(" + route.points.size() + ")"
                    + (activeHere ? " §aActive" : "");
            widgets.add(SettingsButtonWidget.builder(Component.literal(text), btn -> {
                        cfg.setSelectedRouteId(route.id);
                        cfg.save();
                        pendingDeleteId = null;
                        pendingClear = false;
                        requestRebuild.run();
                    }).bounds(contentX, y, contentWidth - deleteW - 4, 18).build());
            boolean confirming = route.id.equals(pendingDeleteId);
            widgets.add(SettingsButtonWidget.builder(Component.literal(confirming ? "§cSure?" : "§cDelete"), btn -> {
                        if (!route.id.equals(pendingDeleteId)) {
                            pendingDeleteId = route.id;
                        } else {
                            RouteStore.delete(route.id);
                            RouteStore.save();
                            cfg.forgetRoute(route.id);
                            cfg.save();
                            WaypointRoutesFeature.forget(route.id);
                            pendingDeleteId = null;
                        }
                        requestRebuild.run();
                    }).bounds(contentX + contentWidth - deleteW, y, deleteW, 18).build());
            y += 20;
        }
        y += 6;

        Route sel = RouteStore.byId(cfg.getSelectedRouteId());
        if (sel != null) {
            CommitEditBox nameField = new CommitEditBox(client.font, contentX, y, contentWidth, 18, Component.literal("Route name"));
            nameField.setMaxLength(48);
            nameField.setValue(sel.name);
            nameField.setResponder(text -> {
                if (!text.isBlank()) {
                    sel.name = text.trim();
                    RouteStore.save();
                }
            });
            widgets.add(nameField);
            nameField.enterRunsResponder();
            y += 22;

            widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Color", sel.color), btn ->
                            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Route Color", sel.color, Route.DEFAULT_COLOR,
                                    argb -> {
                                        sel.color = argb;
                                        RouteStore.save();
                                    })))
                    .bounds(contentX, y, col2W, 18).build());
            widgets.add(onOffButton("Loop", () -> sel.loop, v -> sel.loop = v, RouteStore::save, null, col2bX, y, col2W, 18));
            y += 20;

            double radiusNorm = (sel.getRadius() - Route.MIN_RADIUS) / (Route.MAX_RADIUS - Route.MIN_RADIUS);
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, radiusText(sel), radiusNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(radiusText(sel));
                }

                @Override
                protected void applyValue() {
                    double raw = Route.MIN_RADIUS + this.value * (Route.MAX_RADIUS - Route.MIN_RADIUS);
                    sel.setRadius(Math.round(raw * 2.0) / 2.0);
                    saveOnRelease(() -> RouteStore.save());
                }
            });
            y += 20;

            boolean activeHere = active != null && active.id.equals(sel.id)
                    && sel.id.equals(cfg.getActiveRouteId(areaKey));
            widgets.add(SettingsButtonWidget.builder(Component.literal(activeHere ? "Deactivate Here" : "Activate Here"), btn -> {
                        cfg.setActiveRouteId(areaKey, activeHere ? null : sel.id);
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX, y, col3W, 18).build());
            widgets.add(SettingsButtonWidget.builder(Component.literal("Restart"), btn ->
                            WaypointRoutesFeature.restart(sel))
                    .bounds(col3bX, y, col3W, 18).build());
            widgets.add(SettingsButtonWidget.builder(Component.literal("Nearest Point"), btn ->
                            WaypointRoutesFeature.startAtNearest(sel))
                    .bounds(col3cX, y, col3W, 18).build());
            y += 20;

            widgets.add(SettingsButtonWidget.builder(Component.literal("Remove Last Point"), btn -> {
                        if (!sel.points.isEmpty()) {
                            sel.points.remove(sel.points.size() - 1);
                            RouteStore.save();
                            WaypointRoutesFeature.setProgress(sel, WaypointRoutesFeature.getProgress(sel));
                        }
                        requestRebuild.run();
                    }).bounds(contentX, y, col2W, 18).build());
            widgets.add(SettingsButtonWidget.builder(Component.literal(pendingClear ? "§cSure? Clear" : "§cClear Points"), btn -> {
                        if (!pendingClear) {
                            pendingClear = true;
                        } else {
                            sel.points.clear();
                            RouteStore.save();
                            WaypointRoutesFeature.restart(sel);
                            pendingClear = false;
                        }
                        requestRebuild.run();
                    }).bounds(col2bX, y, col2W, 18).build());
            y += 28;
        }

        widgets.add(onOffButton("Precise Outline", cfg::isPreciseOutline, cfg::setPreciseOutline, cfg::save,
                null, contentX, y, col2W, 18));
        y += 20;
        y = BoxStyleRows.add(widgets, com.killer560.hub.util.BoxStyles.WAYPOINT_ROUTES, contentX, y, contentWidth) - 2;
        widgets.add(onOffButton("Line To Next", cfg::isLineToNext, cfg::setLineToNext, cfg::save,
                null, contentX, y, col2W, 18));
        widgets.add(onOffButton("Route Lines", cfg::isRouteLines, cfg::setRouteLines, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 20;
        widgets.add(onOffButton("Numbers", cfg::isShowNumbers, cfg::setShowNumbers, cfg::save,
                null, contentX, y, col2W, 18));
        widgets.add(onOffButton("Distance", cfg::isShowDistance, cfg::setShowDistance, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 20;
        widgets.add(onOffButton("Start At Nearest", cfg::isStartAtNearest, cfg::setStartAtNearest, cfg::save,
                null, contentX, y, col2W, 18));
        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Next Point", cfg.getTargetColor()), btn ->
                        McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Next Point Color", cfg.getTargetColor(),
                                WaypointRoutesConfig.DEFAULT_TARGET_COLOR, argb -> {
                                    cfg.setTargetColor(argb);
                                    cfg.save();
                                })))
                .bounds(col2bX, y, col2W, 18).build());
        y += 20;

        double scaleNorm = (cfg.getTextScale() - 0.5) / 2.5;
        widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, scaleText(cfg), scaleNorm) {
            @Override
            protected void updateMessage() {
                setMessage(scaleText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setTextScale((float) (0.5 + this.value * 2.5));
                saveOnRelease(() -> cfg.save());
            }
        });
        double thickNorm = (cfg.getLineThickness() - 1.0) / 5.0;
        widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, thicknessText(cfg), thickNorm) {
            @Override
            protected void updateMessage() {
                setMessage(thicknessText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setLineThickness((float) (1.0 + Math.round(this.value * 10) / 2.0));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 28;

        for (int i = 0; i < WaypointRoutesConfig.KEY_NAMES.length; i++) {
            final int which = i;
            int x = i % 2 == 0 ? contentX : col2bX;
            Component label = capturingKey == which ? Component.literal("Press any key...") : keyText(cfg, which);
            widgets.add(SettingsButtonWidget.builder(label, btn -> {
                        capturingKey = which;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(x, y, col2W, 18).build());
            if (i % 2 == 1 || i == WaypointRoutesConfig.KEY_NAMES.length - 1) {
                y += 20;
            }
        }
        dependents(widgets, requestRebuild, "Line To Next|Route Lines", cfg.isLineToNext() || cfg.isRouteLines(), "Line Width");
        dependents(widgets, requestRebuild, "Numbers|Distance", cfg.isShowNumbers() || cfg.isShowDistance(), "Text Scale");
        return widgets;
    }

    private static Component radiusText(Route route) {
        return Component.literal(String.format(Locale.US, "Radius: §6%.1f", route.getRadius()));
    }

    private static Component scaleText(WaypointRoutesConfig cfg) {
        return Component.literal(String.format(Locale.US, "Text Scale: §6%.2fx", cfg.getTextScale()));
    }

    private static Component thicknessText(WaypointRoutesConfig cfg) {
        return Component.literal(String.format(Locale.US, "Line Width: §6%.1f", cfg.getLineThickness()));
    }

    private static Component keyText(WaypointRoutesConfig cfg, int which) {
        int code = cfg.getKeyCode(which);
        String name = com.killer560.hub.util.KeyUtil.bindDisplayName(code);
        return Component.literal(WaypointRoutesConfig.KEY_NAMES[which] + ": §6" + name);
    }

    @Override
    public boolean isListeningForKey() {
        return capturingKey >= 0;
    }

    @Override
    public void cancelKeyCapture() {
        capturingKey = -1;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        if (capturingKey < 0) {
            return;
        }
        WaypointRoutesConfig cfg = WaypointRoutesConfig.getInstance();
        cfg.setKeyCode(capturingKey, keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
        cfg.save();
        capturingKey = -1;
    }
}
