package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.posmsg.PosmsgConfig;
import com.killer560.hub.posmsg.PosmsgEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/** Posmsg (position message) waypoints: a ring on the ground that types its own line into party chat when you walk into it, only
 *  during the F7/M7 boss fight. Preloaded room presets plus custom ones added here or via
 *  {@code /posmsg add <message> <x> <y> <z> <radius>}. Every waypoint starts OFF; Enabled sits under the title and collapses the
 *  rest of the waypoint when off. */
public class PosmsgTab extends BaseTab {

    private static final int ROW = 18;
    private static final int GAP = 6;
    private static final int SET_W = 40;

    public PosmsgTab() {
        super("Posmsg");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(masterText(), btn -> {
                    PosmsgConfig cfg = PosmsgConfig.getInstance();
                    // Raw, not the Skyblock-gated isEnabled(): off-Skyblock that reads OFF regardless of
                    // the stored value, so toggling would always write ON.
                    cfg.setEnabled(!cfg.isEnabledRaw());
                    cfg.save();
                    btn.setMessage(masterText());
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;

        widgets.add(SettingsButtonWidget.builder(Component.literal("+ Add Custom Waypoint"), btn -> {
                    PosmsgConfig.getInstance().addNew();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 26;

        for (PosmsgEntry e : new ArrayList<>(PosmsgConfig.getInstance().entries())) {
            y = buildEntryRows(widgets, e, contentX, y, contentWidth, requestRebuild);
            y += 12;
        }

        return widgets;
    }

    private int buildEntryRows(List<AbstractWidget> widgets, PosmsgEntry e, int contentX, int y,
                                int contentWidth, Runnable requestRebuild) {
        String status = e.configured
                ? String.format(Locale.US, "§7%.0f, %.0f, %.0f", e.x, e.y, e.z)
                : "§c(no position set)";
        widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal((e.builtin ? "§6" : "§b") + e.name + " §8- " + status),
                Minecraft.getInstance().font));
        y += 14;

        // Enabled sits directly under the title and collapses the rest of the waypoint when off.
        widgets.add(onOffButton("Enabled", () -> e.enabled, v -> e.enabled = v, () -> PosmsgConfig.getInstance().save(), requestRebuild, contentX, y, contentWidth, ROW));
        y += ROW + GAP;

        if (!e.enabled) {
            // Delete still has to be reachable on a disabled custom waypoint, or it could never be removed.
            if (!e.builtin) {
                widgets.add(SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                            PosmsgConfig.getInstance().remove(e.id);
                            requestRebuild.run();
                        }).bounds(contentX, y, (contentWidth - GAP * 2) / 3, ROW).build());
                y += ROW + GAP;
            }
            return y;
        }

        // The message line first - it's the whole point of the waypoint, so it gets the widest row.
        int msgW = Math.max(1, contentWidth - SET_W - GAP);
        y = boxLabelAbove(widgets, "Message", contentX, y, contentWidth);
        CommitEditBox messageField = new CommitEditBox(Minecraft.getInstance().font, contentX, y, msgW, ROW,
                Component.literal("Message"));
        messageField.setMaxLength(100);
        messageField.setValue(e.message == null ? "" : e.message);
        messageField.setHint(Component.literal("§8Sent in party chat, e.g. at hee2"));
        // Responder set AFTER setValue: setValue fires the responder, and BaseTab#widgetsMatchSearch
        // builds this whole tab speculatively just to read widget labels - a responder wired first would
        // then rewrite the config on every search keystroke.
        messageField.setResponder(text -> {
            e.message = text;
            PosmsgConfig.getInstance().save();
        });
        widgets.add(messageField);
        SettingsButtonWidget messageFieldSet = SettingsButtonWidget.builder(Component.literal("Set"), btn -> {
                    e.message = messageField.getValue();
                    PosmsgConfig.getInstance().save();
                    requestRebuild.run();
                }).bounds(contentX + msgW + GAP, y, SET_W, ROW).build();
        widgets.add(messageFieldSet);
        messageField.pressOnEnter(messageFieldSet);
        y += ROW + GAP;

        int colW = (contentWidth - GAP * 2) / 3;
        int col1 = contentX;
        int col2 = contentX + colW + GAP;
        int col3 = contentX + (colW + GAP) * 2;
        int col3W = Math.max(1, contentWidth - (colW + GAP) * 2);

        widgets.add(SettingsButtonWidget.builder(Component.literal("Set To My Position"), btn -> {
                    var player = Minecraft.getInstance().player;
                    if (player != null) {
                        e.x = player.getX();
                        e.y = player.getY();
                        e.z = player.getZ();
                        e.configured = true;
                        PosmsgConfig.getInstance().save();
                        requestRebuild.run();
                    }
                }).bounds(col1, y, colW, ROW).build());

        widgets.add(onOffButton("Show Radius", () -> e.showRadius, v -> e.showRadius = v, () -> PosmsgConfig.getInstance().save(), null, col2, y, colW, ROW));

        // A slider, 1.0-10.0 in half-block steps; a wider radius from "/posmsg add" still loads and fires, the handle just pins to the end.
        widgets.add(slider(col3, y, col3W, radiusText(e),
                PosmsgEntry.MIN_RADIUS, PosmsgEntry.MAX_RADIUS, e.radius, 0.5, v -> e.radius = v, () -> radiusText(e)));
        y += ROW + GAP;

        widgets.add(SettingsButtonWidget.cycling(thicknessText(e), (btn, dir) -> {
                    e.thickness = SettingsButtonWidget.step(e.thickness, 0.5, 1.0, 6.0, dir);
                    PosmsgConfig.getInstance().save();
                    btn.setMessage(thicknessText(e));
                }).bounds(col1, y, colW, ROW).build());

        // Plain on/off; default off fires every time you walk in.
        widgets.add(onOffButton("Only Send Once Per Run", () -> e.onceOnlyPerRun, v -> e.onceOnlyPerRun = v, () -> PosmsgConfig.getInstance().save(), null, col2, y, colW, ROW));

        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Color", e.color()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Waypoint Color", e.color(),
                            0xFFCC6600, argb -> {
                                e.colorHex = String.format("%06X", argb & 0xFFFFFF);
                                PosmsgConfig.getInstance().save();
                            }));
                }).bounds(col3, y, col3W, ROW).build());
        y += ROW + GAP;

        // Label controls: size of the floating text and how far above the waypoint it floats (0 = sitting on it).
        widgets.add(slider(col1, y, colW, textScaleText(e),
                PosmsgEntry.MIN_TEXT_SCALE, PosmsgEntry.MAX_TEXT_SCALE, e.textScale, 0.05,
                v -> e.textScale = v, () -> textScaleText(e)));
        widgets.add(slider(col2, y, colW, textHeightText(e),
                PosmsgEntry.MIN_TEXT_HEIGHT, PosmsgEntry.MAX_TEXT_HEIGHT, e.textHeightOffset, 0.25,
                v -> e.textHeightOffset = v, () -> textHeightText(e)));
        if (!e.builtin) {
            widgets.add(SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                        PosmsgConfig.getInstance().remove(e.id);
                        requestRebuild.run();
                    }).bounds(col3, y, col3W, ROW).build());
        }
        y += ROW + GAP;

        return y;
    }

    /** One themed slider over {@code [min, max]} snapped to {@code step}, saving on every change. */
    private static ThemedSliderButton slider(int x, int y, int w, Component label, double min, double max,
                                             double current, double step, java.util.function.DoubleConsumer apply,
                                             java.util.function.Supplier<Component> text) {
        return steppedSlider(x, y, w, ROW, label, min, max, current, step, apply, text, () -> PosmsgConfig.getInstance().save());
    }

    private static Component thicknessText(PosmsgEntry e) {
        return Component.literal(String.format(Locale.US, "Border Thickness: %.1f", e.thickness));
    }

    private static Component radiusText(PosmsgEntry e) {
        return Component.literal(String.format(Locale.US, "Radius: %.1f", e.radius));
    }

    private static Component textScaleText(PosmsgEntry e) {
        return Component.literal(String.format(Locale.US, "Text Scale: %.0f%%", e.textScale * 100));
    }

    private static Component textHeightText(PosmsgEntry e) {
        return Component.literal(String.format(Locale.US, "Text Height: %.2f", e.textHeightOffset));
    }

    private static Component masterText() {
        return Component.literal("Posmsg: " + (PosmsgConfig.getInstance().isEnabledRaw() ? "§aON" : "§cOFF"));
    }
}
