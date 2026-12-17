package com.killer560.hub.mapcycler;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.OverlayPalette;
import com.killer560.hub.gui.OverlayThemes;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudSeen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Map Cycler's Rooms HUD: rooms to Blood, the chance within Max Rooms, and whether it is cycling. Theme colors. */
final class MapCyclerHud extends BasicHud {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE = com.killer560.hub.util.StreamSafeOverlay.key(
            "Map Cycler HUD", com.killer560.hub.util.StreamSafeOverlay.Category.HUD);
    private static int[] shown;
    private static int shownMax;
    private static boolean shownRunning;
    private static String rooms = "";
    private static String odds = "";
    private static String state = "";
    private static int textWidth;
    private static String drawnText = "";
    /** Testkit: the lines last drawn in the world, and how many frames drew them. */
    static volatile String lastDrawn = "";
    static volatile long frames;

    MapCyclerHud() {
        super("mapcycler", "Map Cycler Rooms", 10, 200);
    }

    private static boolean editor() {
        return McCompat.screen(Minecraft.getInstance()) instanceof HudEditorScreen;
    }

    @Override
    public int width() {
        text(editor());
        return textWidth;
    }

    @Override
    public int height() {
        return 29;
    }

    @Override
    public boolean isEnabledInSettings() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && MapCyclerConfig.getInstance().isShowHud();
    }

    /** Rebuilt only when what it says changes. */
    private static void text(boolean editor) {
        int[] s = editor ? new int[]{4, 6, 72} : MapCyclerFeature.hudState();
        int max = MapCyclerConfig.getInstance().getMaxRooms();
        boolean running = !editor && MapCyclerFeature.isRunning();
        if (shown != null && s[0] == shown[0] && s[1] == shown[1] && s[2] == shown[2] && max == shownMax && running == shownRunning) {
            return;
        }
        shown = s;
        shownMax = max;
        shownRunning = running;
        rooms = "Rooms to Blood: " + (s[1] == RushBounds.NO_MAX ? s[0] > 0 ? s[0] + "+" : "?"
                : s[0] == s[1] ? String.valueOf(s[1]) : s[0] + "-" + s[1]);
        odds = "At most " + max + ": " + (s[2] < 0 ? "-" : s[2] + "%");
        state = "Cycler: " + (running ? "Running" : "Off");
        Font font = Minecraft.getInstance().font;
        textWidth = Math.max(font.width(rooms), Math.max(font.width(odds), font.width(state)));
        drawnText = rooms + " | " + odds + " | " + state;
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        boolean editor = editor();
        if (!editor && !MapCyclerFeature.hudVisible) {
            return;
        }
        text(editor);
        OverlayPalette p = OverlayThemes.menu();
        Font font = Minecraft.getInstance().font;
        com.killer560.hub.util.StreamSafeOverlay.text(graphics, SAFE, font, rooms, x, y, p.accentHover(), true);
        com.killer560.hub.util.StreamSafeOverlay.text(graphics, SAFE, font, odds, x, y + 10, p.text(), true);
        com.killer560.hub.util.StreamSafeOverlay.text(graphics, SAFE, font, state, x, y + 20, shownRunning ? p.accent() : p.text(), true);
        if (!editor) {
            HudSeen.markDrawn(id());
            lastDrawn = drawnText;
            frames++;
        }
    }
}
