package com.killer560.hub.carrytracker;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudText;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/**
 * The Carry Tracker HUD: one row per carry, "name floor  done/total runs", with the coins due. Shown anywhere on SkyBlock while Show on HUD
 * is on; rows are rebuilt only when the list, a switch or a count changed.
 */
public final class CarryHud extends BasicHud {

    public static final String ID = "carry_tracker";
    private static final int THEME = 0;
    private static final int DONE_GREEN = 0xFF55FF55;
    private static final int DUE_RED = 0xFFFF5555;
    private static final List<Row> SAMPLE = List.of(new Row("Steve F7  3/5 runs", THEME), new Row("Alex M5  5/5 done  pay 5.00M", DUE_RED));

    /** {@code color} {@link #THEME}: the menu theme's. */
    private record Row(String text, int color) {
    }

    private List<Row> rows = List.of();
    private long key = -1;
    private static volatile List<Row> lastLines = List.of();

    public CarryHud() {
        super(ID, "Carry Tracker", 10, 200);
    }

    /** The rows to draw now (empty for nothing). */
    private List<Row> rows() {
        Minecraft client = Minecraft.getInstance();
        CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
        if (!isEnabledInSettings()) {
            return List.of();
        }
        if (McCompat.screen(client) instanceof HudEditorScreen) {
            return SAMPLE;
        }
        if (!cfg.isEnabled() || client.player == null || HudVisibility.hidesHud()) {
            return List.of();
        }
        long k = ((long) cfg.rev() << 32) | (CarryTracker.rev() & 0xFFFFFFFFL);
        if (k != key) {
            key = k;
            CarryTracker.warm(null);
            List<Row> out = new ArrayList<>();
            for (CarryTracker.Carry c : CarryTracker.carries()) {
                long owed = c.owed();
                out.add(new Row(c.name() + " " + CarryTracker.floorName(c.floor()) + "  " + c.progress() + (c.complete() ? " done" : " runs")
                        + (owed > 0 ? "  pay " + ProfitPanels.coins(owed) : ""),
                        owed > 0 ? DUE_RED : c.complete() ? DONE_GREEN : THEME));
            }
            rows = out;
        }
        return rows;
    }

    @Override
    public int width() {
        List<Row> r = rows();
        var font = Minecraft.getInstance().font;
        int w = 1;
        for (Row row : r.isEmpty() ? SAMPLE : r) {
            w = Math.max(w, font.width(row.text()));
        }
        return w;
    }

    @Override
    public int height() {
        return HudText.ROW * Math.max(1, rows().size());
    }

    @Override
    public boolean isEnabledInSettings() {
        CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
        return cfg.getEnabledRaw() && cfg.isHud();
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        List<Row> r = rows();
        if (r.isEmpty()) {
            return;
        }
        HudSeen.markDrawn(id());
        int accent = ThemeAccent.onDark(ThemeAccent.accent(0xFF000000 | ModChat.ORANGE));
        var font = Minecraft.getInstance().font;
        for (Row row : r) {
            graphics.text(font, row.text(), x, y, row.color() == THEME ? accent : row.color(), true);
            y += HudText.ROW;
        }
        lastLines = r;
    }

    /** For the testkit: the rows drawn last. */
    public static List<String> lastLinesForTest() {
        List<String> out = new ArrayList<>();
        for (Row row : lastLines) {
            out.add(row.text());
        }
        return out;
    }
}
