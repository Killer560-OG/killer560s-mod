package com.killer560.hub.roomtimes;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudText;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/** The Room Times HUD: the room you are in, its clear and its secrets so far, each beside your best on this floor. */
public final class RoomTimesHud extends BasicHud {

    private static final List<String> SAMPLE = List.of("Mossy", "§aClear: 9.8s §7(best 10.9s)", "§fSecrets: 14.0s §7(best 21.3s)");

    public RoomTimesHud() {
        super("room_times", "Room Times", 10, 330);
    }

    private List<String> rows() {
        if (!isEnabledInSettings()) return List.of();
        if (HudVisibility.editorOpen()) return SAMPLE;
        return HudVisibility.hidesHud() ? List.of() : RoomTimesFeature.lines();
    }

    @Override
    public int width() {
        List<String> r = rows();
        return HudText.width(r.isEmpty() ? SAMPLE : r);
    }

    @Override
    public int height() {
        return HudText.ROW * Math.max(1, rows().size());
    }

    @Override
    public boolean isEnabledInSettings() {
        RoomTimesConfig cfg = RoomTimesConfig.getInstance();
        return cfg.isEnabled() && cfg.isHud();
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        List<String> rows = rows();
        if (rows.isEmpty()) return;
        HudSeen.markDrawn(id());
        int accent = ThemeAccent.onDark(ThemeAccent.accent(0xFF000000 | ModChat.ORANGE));
        for (int i = 0; i < rows.size(); i++) {
            graphics.text(Minecraft.getInstance().font, rows.get(i), x, y + i * HudText.ROW, accent, true);
        }
    }
}
