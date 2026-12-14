package com.killer560.hub.gui.tab;

import com.killer560.hub.etherwarp.EtherwarpFeature;
import com.killer560.hub.etherwarp.EtherwarpWaypoint;
import com.killer560.hub.etherwarp.EtherwarpWaypointsConfig;
import com.killer560.hub.etherwarp.OdinWaypoints;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Etherwarp/secret-spot waypoint settings - see {@link EtherwarpFeature}. The list shows only the room you're standing in; add a spot
 *  with "/ew waypoint add [name]" while looking at it. */
public class EtherwarpTab extends BaseTab {

    /** The last import's result line, shown under the button. */
    private String imported = "";

    public EtherwarpTab() {
        super("Etherwarp Waypoints");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        EtherwarpWaypointsConfig cfg = EtherwarpWaypointsConfig.getInstance();

        widgets.add(SettingsButtonWidget.builder(masterText(), btn -> {
                    cfg.setHighlightBlocks(!cfg.isHighlightBlocks());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        y += 26;
        if (!cfg.isHighlightBlocks() && !isSearchScan()) {
            return widgets;
        }

        widgets.add(SettingsButtonWidget.cycling(setText(cfg), (btn, dir) -> {
                    cfg.setSet(cfg.getSet() == EtherwarpWaypointsConfig.WaypointSet.DEFAULT
                            ? EtherwarpWaypointsConfig.WaypointSet.CUSTOM : EtherwarpWaypointsConfig.WaypointSet.DEFAULT);
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        widgets.add(SettingsButtonWidget.builder(Component.literal("Import Odin From Clipboard"), btn -> {
                    imported = EtherwarpFeature.importOdin(Minecraft.getInstance().keyboardHandler.getClipboard());
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;
        if (!imported.isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal(imported), Minecraft.getInstance().font));
            y += 16;
        }

        widgets.add(SettingsButtonWidget.cycling(styleText(cfg), (btn, dir) -> {
                    cfg.setStyle(dir > 0 ? cfg.getStyle().next() : cfg.getStyle().previous());
                    cfg.save();
                    btn.setMessage(styleText(cfg));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        widgets.add(onOffButton("Precise Outline", cfg::isPreciseOutline, cfg::setPreciseOutline, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(onOffButton("Through Walls", cfg::isThroughWalls, cfg::setThroughWalls, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(colorButton(contentX, y, contentWidth, "Color", cfg.getColor(),
                EtherwarpWaypointsConfig.DEFAULT_COLOR, cfg::setColor));
        y += 22;

        widgets.add(valueSlider(contentX, y, contentWidth, "Waypoint Show Distance", " blocks", 8, 128, 1, 0,
                cfg::getHighlightDistance, cfg::setHighlightDistance, cfg::save));
        y += 22;

        widgets.add(valueSlider(contentX, y, contentWidth, "Waypoint Box Line Width", "", 1, 6, 0.5, 1, cfg::getLineWidth,
                v -> cfg.setLineWidth((float) v), cfg::save));
        y += 26;

        widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal("§7/ew waypoint add [name] | /ew delete [n] | clear | undo | redo | import [file]"), Minecraft.getInstance().font));
        y += 16;

        if (cfg.getSet() == EtherwarpWaypointsConfig.WaypointSet.DEFAULT) {
            EtherwarpFeature.RoomContext ctx = isSearchScan() ? null : EtherwarpFeature.currentRoomContext();
            String here = ctx == null ? "§7Built-in waypoints. Switch to Custom to add your own."
                    : "§7Built-in: " + OdinWaypoints.defaults(ctx.room().name).size() + " waypoints in this room.";
            widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal(here), Minecraft.getInstance().font));
            return widgets;
        }

        // This list and the clear button below it are scoped to the room you're standing in, never the whole saved set
        // (see EtherwarpFeature.waypointsHere()/clearCurrentRoom()).
        List<EtherwarpWaypoint> waypoints = EtherwarpFeature.waypointsHere();
        if (waypoints.isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                    Component.literal("§7No waypoints saved for the room you're standing in."),
                    Minecraft.getInstance().font));
            y += 16;
        } else {
            widgets.add(SettingsButtonWidget.builder(Component.literal("§cClear This Room"), btn -> {
                        EtherwarpFeature.clearCurrentRoom();
                        requestRebuild.run();
                    }).bounds(contentX, y, 220, 20).build());
            y += 26;

            for (EtherwarpWaypoint w : new ArrayList<>(waypoints)) {
                widgets.add(new StringWidget(contentX, y, 200, 12,
                        Component.literal("§b#" + w.order + " §f" + w.name),
                        Minecraft.getInstance().font));
                widgets.add(SettingsButtonWidget.builder(Component.literal("§cX"), btn -> {
                            EtherwarpFeature.remove(w.id);
                            requestRebuild.run();
                        }).bounds(contentX + 208, y - 2, 20, 16).build());
                y += 16;
            }
        }

        return widgets;
    }

    private static AbstractWidget colorButton(int x, int y, int width, String name, int current, int defaultColor,
                                              java.util.function.IntConsumer setter) {
        return SettingsButtonWidget.builder(ColorSwatch.label(name, current), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), name, current, defaultColor, argb -> {
                setter.accept(argb);
                EtherwarpWaypointsConfig.getInstance().save();
            }));
        }).bounds(x, y, width, 18).build();
    }

    private static Component setText(EtherwarpWaypointsConfig cfg) {
        return Component.literal("Set: §b" + cfg.getSet().label);
    }

    private static Component styleText(EtherwarpWaypointsConfig cfg) {
        return Component.literal("Style: §b" + cfg.getStyle().label);
    }

    private static Component masterText() {
        return Component.literal("Etherwarp Waypoints: " + (EtherwarpWaypointsConfig.getInstance().isHighlightBlocks() ? "§aON" : "§cOFF"));
    }
}
