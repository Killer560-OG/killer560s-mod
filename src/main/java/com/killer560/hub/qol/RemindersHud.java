package com.killer560.hub.qol;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;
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
 * The Reminders HUD: one row per reminder marked HUD, "note  12m 30s". The rows
 * are rebuilt once a second or when the list changes; drawing allocates nothing.
 */
final class RemindersHud extends BasicHud {

    private static final String[] SAMPLE = {"Reminders", "Check the forge  12m 30s", "Cookie  1h 5m"};
    private static final String[] NONE = new String[0];
    /** Rows drawn at most; the rest are one "+N more" row. */
    private static final int MAX_ROWS = 15;

    private String[] lines = NONE;
    private int width = 1;
    private long key = Long.MIN_VALUE;
    private String[] published;
    private static volatile List<String> lastLines = List.of();

    RemindersHud() {
        super("reminders", "Reminders", 10, 120);
    }

    private String[] lines() {
        RemindersConfig cfg = RemindersConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isHud()) {
            return NONE;
        }
        Minecraft client = Minecraft.getInstance();
        if (McCompat.screen(client) instanceof HudEditorScreen) {
            return SAMPLE;
        }
        if (client.player == null || HudVisibility.hidesHud()) {
            return NONE;
        }
        long now = System.currentTimeMillis();
        long k = (now / 1000) << 20 ^ RemindersConfig.rev();
        if (k != key) {
            key = k;
            List<String> out = new ArrayList<>();
            int more = 0;
            for (RemindersConfig.Reminder r : cfg.reminders()) {
                if (!r.hud()) {
                    continue;
                }
                if (out.size() < MAX_ROWS) {
                    out.add(r.text() + "  " + RemindersFeature.duration(r.dueMs() - now));
                } else {
                    more++;
                }
            }
            if (more > 0) {
                out.add("+" + more + " more");
            }
            if (!out.isEmpty()) {
                out.add(0, "Reminders");
            }
            lines = out.toArray(NONE);
            width = Math.max(1, HudText.width(out));
        }
        return lines;
    }

    @Override
    public int width() {
        String[] l = lines();
        return l.length == 0 || l == SAMPLE ? HudText.width(SAMPLE) : width;
    }

    @Override
    public int height() {
        int n = lines().length;
        return HudText.ROW * (n == 0 ? SAMPLE.length : n);
    }

    @Override
    public boolean isEnabledInSettings() {
        RemindersConfig cfg = RemindersConfig.getInstance();
        return cfg.isEnabled() && cfg.isHud();
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        String[] l = lines();
        if (l.length == 0) {
            if (published != NONE) {
                published = NONE;
                lastLines = List.of();
            }
            return;
        }
        HudSeen.markDrawn(id());
        int accent = ThemeAccent.onDark(ThemeAccent.accent(0xFF000000 | ModChat.ORANGE));
        var font = Minecraft.getInstance().font;
        for (int i = 0; i < l.length; i++) {
            graphics.text(font, l[i], x, y + i * HudText.ROW, i == 0 ? accent : 0xFFFFFFFF, true);
        }
        if (l != published) {
            published = l;
            lastLines = List.of(l);
        }
    }

    /** For the testkit: the rows drawn last. */
    static List<String> lastLinesForTest() {
        return lastLines;
    }
}
