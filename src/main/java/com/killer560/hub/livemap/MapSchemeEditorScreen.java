package com.killer560.hub.livemap;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.gui.SettingTooltips;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The Custom map scheme editor.
 * <p>
 * Left: a sample floor in the scheme's colors, drawn with the Dungeon Map's own geometry (16-unit rooms, 4-unit doors) -
 * every room type, an unexplored room, a locked wither door and the blood door, with checkmarks. Right: the scheme's name,
 * its colors (each opens the color picker); in the footer Reset to Real Map and Delete (a second click confirms). Every
 * change is saved at once to {@code killer560smod-livemap.json}.
 */
public class MapSchemeEditorScreen extends WindowScreen implements com.killer560.hub.hud.CoversHud {

    private static final long ARM_MS = 4000;
    private static final int COLOR_STEP = CONTROL_H + 2;

    private final int scheme;
    /** The sample map's width and height. */
    private int side;
    private static long deleteArmedAt = 0L;

    public MapSchemeEditorScreen(Screen parent, int scheme) {
        super("Map Scheme", parent, 560, 250);
        this.scheme = scheme;
    }

    /** The scheme being edited, or null when it no longer exists. */
    private MapThemes.Scheme current() {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        return scheme >= 0 && scheme < cfg.getSchemes().size() ? cfg.getSchemes().get(scheme) : null;
    }

    private static void change(java.util.function.Consumer<LiveMapConfig> edit) {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        edit.accept(cfg);
        cfg.save();
    }

    /** Test hook: the scheme index this editor edits. */
    public int schemeIndex() {
        return scheme;
    }

    @Override
    protected String heading() {
        MapThemes.Scheme s = current();
        return s == null ? "Map Scheme" : "Map Scheme: " + s.name;
    }

    @Override
    protected String headerNote() {
        return "Custom Map Theme";
    }

    @Override
    protected void build() {
        MapThemes.Scheme s = current();
        if (s == null) {
            label("This scheme was deleted.", left, top);
            return;
        }
        int foot = footer(CONTROL_H);
        say("Saved as you change it.", MenuStyle.DIM);
        add(deleteButton(scheme, this::rebuildWidgets, this::onClose),
                "Deletes this color scheme. Click once, then Confirm Delete within a few seconds.", right - 96, foot, 96);
        danger("Reset to Real Map", "Sets every color of this scheme back to Hypixel's own map colors.", right - 96 - GAP - 110, foot,
                110, () -> {
                    change(cfg -> cfg.resetScheme(scheme));
                    rebuildWidgets();
                });

        side = Math.max(60, Math.min(bottom - top, inner / 3));
        int x = left + side + PAD;
        int w = right - x;
        typed.put("Scheme name", s.name);
        ThemedEditBox name = ScreenTip.tip(box("Scheme name", "", MapThemes.MAX_SCHEME_NAME, x, top, w),
                "The name this color scheme shows under in Live Map's scheme list.");
        name.setResponder(text -> change(cfg -> cfg.renameScheme(scheme, text)));
        name.enterRunsResponder();
        int y = Math.min(top + LABEL_H + CONTROL_H + PAD, bottom + 2 - (MapThemes.COUNT + 2) / 3 * COLOR_STEP);
        int third = (w - 2 * GAP) / 3;
        for (int i = 0; i < MapThemes.COUNT; i++) {
            add(colorButton(scheme, s.colors, i),
                    "Color " + MapThemes.SLOT_NAMES[i] + " rooms (or doors) are drawn in on the map with this scheme. Click to pick it.",
                    x + i % 3 * (third + GAP), y + i / 3 * COLOR_STEP, third);
        }
    }

    private static SettingsButtonWidget.Builder colorButton(int scheme, int[] colors, int slot) {
        int argb = MapThemes.effective(colors, slot);
        return SettingsButtonWidget.builder(ColorSwatch.label(MapThemes.SLOT_NAMES[slot], argb), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), MapThemes.SLOT_NAMES[slot], argb,
                    MapThemes.effective(MapThemes.REAL, slot),
                    picked -> change(cfg -> cfg.setSchemeColor(scheme, slot, picked))));
        });
    }

    /** A second click within a few seconds deletes. */
    private static SettingsButtonWidget.Builder deleteButton(int scheme, Runnable rebuild, Runnable deleted) {
        boolean armed = System.currentTimeMillis() - deleteArmedAt <= ARM_MS;
        return SettingsButtonWidget.builder(Component.literal(armed ? "Confirm Delete" : "Delete Scheme"), btn -> {
            if (System.currentTimeMillis() - deleteArmedAt > ARM_MS) {
                deleteArmedAt = System.currentTimeMillis();
                rebuild.run();
                return;
            }
            deleteArmedAt = 0L;
            change(cfg -> cfg.deleteScheme(scheme));
            deleted.run();
        }).danger(armed);
    }

    /** A scheme's name, colors, reset and delete on the Dungeon Map card (its search passes -1 for none);
     *  returns the y under them. */
    public static int rows(List<AbstractWidget> out, int scheme, int x, int y, int w, int cols, Runnable rebuild,
            Runnable renamed, Runnable deleted) {
        List<MapThemes.Scheme> schemes = LiveMapConfig.getInstance().getSchemes();
        MapThemes.Scheme s = scheme >= 0 && scheme < schemes.size() ? schemes.get(scheme) : null;
        ThemedEditBox name = new ThemedEditBox(Minecraft.getInstance().font, x, y, w, 18, Component.literal("Scheme name"));
        name.setMaxLength(MapThemes.MAX_SCHEME_NAME);
        name.setValue(s == null ? "" : s.name);
        name.setResponder(text -> {
            change(cfg -> cfg.renameScheme(scheme, text));
            renamed.run();
        });
        name.enterRunsResponder();
        out.add(name);
        y += 24;
        int colW = (w - (cols - 1) * 4) / cols;
        for (int i = 0; i < MapThemes.COUNT; i++) {
            out.add(colorButton(scheme, s == null ? MapThemes.REAL : s.colors, i)
                    .bounds(x + i % cols * (colW + 4), y + i / cols * 17, colW, 16).build());
        }
        y += (MapThemes.COUNT + cols - 1) / cols * 17 + 3;
        int half = (w - 6) / 2;
        out.add(SettingsButtonWidget.builder(Component.literal("Reset to Real Map"), btn -> {
            change(cfg -> cfg.resetScheme(scheme));
            rebuild.run();
        }).bounds(x, y, half, 18).build());
        out.add(deleteButton(scheme, rebuild, deleted).bounds(x + half + 6, y, half, 18).build());
        return y + 22;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        MapThemes.Scheme s = current();
        if (s != null) {
            drawSample(g, s.colors);
        }
    }

    /** {col, row, slot} per sample room tile; a slot below 0 is an unexplored room. Two rooms span two tiles. */
    private static final int[][] TILES = {
            {0, 0, MapThemes.ENTRANCE}, {1, 0, MapThemes.NORMAL}, {2, 0, MapThemes.NORMAL}, {3, 0, MapThemes.PUZZLE},
            {0, 1, MapThemes.TRAP}, {1, 1, MapThemes.NORMAL}, {2, 1, MapThemes.MINIBOSS}, {3, 1, MapThemes.FAIRY},
            {0, 2, MapThemes.RARE}, {1, 2, MapThemes.NORMAL}, {2, 2, MapThemes.UNOPENED}, {3, 2, MapThemes.BLOOD},
            {0, 3, MapThemes.NORMAL}, {1, 3, MapThemes.NORMAL}, {2, 3, MapThemes.NORMAL}, {3, 3, MapThemes.UNOPENED},
    };
    /** Connectors that join two tiles of one room: {col, row} of the first tile and 0 east / 1 south. */
    private static final int[][] JOINS = {{1, 0, 0}, {1, 2, 1}};
    /** Doors: {col, row, 0 east / 1 south, kind}: kind 0 plain, 1 wither (locked), 2 blood (locked), 3 fairy, 4 unopened. */
    private static final int[][] DOORS = {
            {0, 0, 0, 0}, {2, 0, 0, 0}, {0, 0, 1, 0}, {1, 0, 1, 0}, {3, 0, 1, 3},
            {0, 1, 0, 0}, {1, 1, 0, 0}, {2, 1, 1, 1}, {3, 1, 1, 2}, {0, 1, 1, 0},
            {0, 2, 1, 0}, {1, 3, 0, 0}, {2, 3, 0, 1}, {1, 2, 0, 4},
    };
    /** Checkmarks on the sample: {col, row, DungeonMapScanner state}. */
    private static final int[][] MARKS = {
            {1, 1, DungeonMapScanner.STATE_CLEARED}, {3, 0, DungeonMapScanner.STATE_FAILED},
            {0, 1, DungeonMapScanner.STATE_GREEN}, {2, 2, DungeonMapScanner.STATE_UNOPENED},
            {3, 3, DungeonMapScanner.STATE_UNOPENED}, {2, 1, DungeonMapScanner.STATE_CLEARED},
    };

    private static final int[] DOOR_SLOTS = {MapThemes.NORMAL_DOOR, MapThemes.WITHER_DOOR, MapThemes.BLOOD_DOOR,
            MapThemes.FAIRY_DOOR, MapThemes.UNOPENED_DOOR};

    private void drawSample(GuiGraphicsExtractor graphics, int[] colors) {
        int x = left;
        int y = top;
        ScreenChrome.well(graphics, x, y, side, side);
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        float units = 4 * MapPainter.ROOM_UNITS + 3 * MapPainter.GAP_UNITS;
        float ppu = (side - 12) / units;
        float ox = x + 6;
        float oy = y + 6;
        GuiRects r = GuiRects.begin(graphics);
        r.fill(x + 3, y + 3, x + side - 3, y + side - 3, cfg.getMapBackground());
        for (int[] d : DOORS) {
            int gx = d[0] * 2 + (d[2] == 0 ? 1 : 0);
            int gz = d[1] * 2 + (d[2] == 1 ? 1 : 0);
            float[] box = MapPainter.doorUnits(gx, gz);
            int color = MapThemes.effective(colors, DOOR_SLOTS[d[3]]);
            int x0 = Math.round(ox + box[0] * ppu);
            int y0 = Math.round(oy + box[1] * ppu);
            int x1 = Math.round(ox + (box[0] + box[2]) * ppu);
            int y1 = Math.round(oy + (box[1] + box[3]) * ppu);
            r.fill(x0, y0, x1, y1, color);
            if (d[3] == 1 && cfg.isWitherDoorOutline()) {
                MapPainter.witherDoorOutline(r::outline, x0, y0, x1, y1, cfg);
            }
        }
        for (int[] t : TILES) {
            int color = colors[t[2]];
            if (t[2] == MapThemes.UNOPENED) {
                color = MapPainter.multiply(color, 1f - cfg.getDarkenUnopened());
            }
            int x0 = Math.round(ox + MapPainter.cellPos(t[0] * 2) * ppu);
            int y0 = Math.round(oy + MapPainter.cellPos(t[1] * 2) * ppu);
            int x1 = Math.round(ox + (MapPainter.cellPos(t[0] * 2) + MapPainter.ROOM_UNITS) * ppu);
            int y1 = Math.round(oy + (MapPainter.cellPos(t[1] * 2) + MapPainter.ROOM_UNITS) * ppu);
            r.fill(x0, y0, x1, y1, color);
        }
        for (int[] j : JOINS) {
            int gx = j[0] * 2 + (j[2] == 0 ? 1 : 0);
            int gz = j[1] * 2 + (j[2] == 1 ? 1 : 0);
            int x0 = Math.round(ox + MapPainter.cellPos(gx) * ppu);
            int y0 = Math.round(oy + MapPainter.cellPos(gz) * ppu);
            int x1 = Math.round(ox + (MapPainter.cellPos(gx) + MapPainter.cellSize(gx)) * ppu);
            int y1 = Math.round(oy + (MapPainter.cellPos(gz) + MapPainter.cellSize(gz)) * ppu);
            r.fill(x0, y0, x1, y1, colors[MapThemes.NORMAL]);
        }
        r.outline(x + 3, y + 3, side - 6, side - 6, cfg.drawnBorderColor());
        r.submit();
        for (int[] m : MARKS) {
            float cx = ox + (MapPainter.cellPos(m[0] * 2) + MapPainter.ROOM_UNITS / 2f) * ppu;
            float cy = oy + (MapPainter.cellPos(m[1] * 2) + MapPainter.ROOM_UNITS / 2f) * ppu;
            MapPainter.drawSampleMark(graphics, m[2], cfg, cx, cy, ppu);
        }
    }
}
