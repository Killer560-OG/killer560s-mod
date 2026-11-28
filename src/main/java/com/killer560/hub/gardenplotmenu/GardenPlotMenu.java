package com.killer560.hub.gardenplotmenu;

import com.killer560.hub.util.RemoveFor20;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.experiments.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.scoreboard.ScoreboardData;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Optional;

/**
 * Garden Plot Menu (AGreenMan's request, approved 2026-11-26): with your inventory open in the Garden, a 5x5 grid of
 * the plots sits beside it with the Barn in the middle, and a click on a cell sends that plot's teleport command at
 * once. Plot numbers are Hypixel's fixed layout around the Barn. All of this feature lives in this package and is
 * registered from one call in the client entrypoint plus one line in ItemsTab (removal and restore steps for the 2.0
 * push: killer560s-mod-logs/garden-plot-menu-1126-state.md). Not in the testing cheat jar.
 */
public final class GardenPlotMenu {

    /** False in every testing jar, cheat and legit (killer560, 2026-11-26, "Remove for 2.0" list): neither the tab nor the
     *  feature is registered there. */
    public static final boolean AVAILABLE = RemoveFor20.ACTIVE;

    /** Plot number at each cell, rows north to south, columns west to east; 0 is the Barn. */
    static final int[][] GRID = {
            {21, 13, 9, 14, 22},
            {15, 5, 1, 6, 16},
            {10, 2, 0, 3, 11},
            {17, 7, 4, 8, 18},
            {23, 19, 12, 20, 24}};

    static final int CELL = 22;
    static final int GAP = 2;
    private static final int PANEL = 5 * CELL + 4 * GAP;
    private static final int MARGIN = 4;

    private static final String[] LABELS = new String[25];

    /** Test hook (docs/TESTING-HOOKS.md): non-null stands in for "the island is the Garden". */
    public static volatile Boolean gardenForTest;
    /** Test hook: cells the last render drew (the testkit zeroes it before it looks). */
    public static volatile int drawnForTest;

    private GardenPlotMenu() {
    }

    public static void register() {
        if (AVAILABLE) {
            ScreenEvents.AFTER_INIT.register(GardenPlotMenu::onScreenInit);
        }
    }

    /** The command a click on grid cell (row, col) sends, without the slash. */
    public static String command(int row, int col) {
        int n = GRID[row][col];
        return n == 0 ? "plottp barn" : "plottp " + n;
    }

    private static boolean active() {
        Boolean t = gardenForTest;
        return GardenPlotMenuConfig.getInstance().isEnabled() && (t != null ? t : ScoreboardData.inIsland("Garden"));
    }

    /** Left edge of the grid beside the inventory: right of it, or left when it would run off the screen. */
    private static int gridX(Screen screen) {
        int left = ((AbstractContainerScreenAccessor) screen).killer560smod$getLeftPos();
        int x = left + 176 + MARGIN;
        return x + PANEL > screen.width ? Math.max(0, left - PANEL - MARGIN) : x;
    }

    /** Screen x, y of grid cell (row, col)'s top left corner; public for the testkit. */
    public static int[] cellOrigin(Screen screen, int row, int col) {
        int top = ((AbstractContainerScreenAccessor) screen).killer560smod$getTopPos();
        return new int[]{gridX(screen) + col * (CELL + GAP), top + row * (CELL + GAP)};
    }

    /** The cell (row * 5 + col) under the point, or -1. */
    private static int cellAt(Screen screen, double mx, double my) {
        int top = ((AbstractContainerScreenAccessor) screen).killer560smod$getTopPos();
        double lx = mx - gridX(screen);
        double ly = my - top;
        if (lx < 0 || ly < 0 || lx >= PANEL || ly >= PANEL) {
            return -1;
        }
        int col = (int) (lx / (CELL + GAP));
        int row = (int) (ly / (CELL + GAP));
        return lx - col * (CELL + GAP) < CELL && ly - row * (CELL + GAP) < CELL ? row * 5 + col : -1;
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof InventoryScreen)) {
            return;
        }
        ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, partialTick) -> {
            if (active()) {
                render(client, screen, g, mouseX, mouseY);
            }
        });
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            if (!active() || McInput.button(event) != 0 || client.player == null) {
                return true;
            }
            int cell = cellAt(screen, event.x(), event.y());
            if (cell < 0) {
                return true;
            }
            client.player.connection.sendCommand(command(cell / 5, cell % 5));
            return false;
        });
    }

    private static String label(int row, int col) {
        int i = row * 5 + col;
        if (LABELS[i] == null) {
            LABELS[i] = GRID[row][col] == 0 ? "B" : String.valueOf(GRID[row][col]);
        }
        return LABELS[i];
    }

    private static void render(Minecraft client, Screen screen, GuiGraphicsExtractor g, int mouseX, int mouseY) {
        Font font = client.font;
        int border = ThemeAccent.accent(0xFFCC6600);
        int hoverColor = ThemeAccent.onDark(ThemeAccent.light(0xFFFFAA00));
        int hover = cellAt(screen, mouseX, mouseY);
        g.nextStratum();
        drawnForTest = 25;
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 5; col++) {
                int[] o = cellOrigin(screen, row, col);
                boolean h = hover == row * 5 + col;
                g.fill(o[0], o[1], o[0] + CELL, o[1] + CELL, h ? 0xFF3C3C3C : 0xC0101010);
                g.outline(o[0], o[1], CELL, CELL, h ? hoverColor : border);
                String t = label(row, col);
                g.text(font, t, o[0] + (CELL - font.width(t)) / 2, o[1] + (CELL - 8) / 2,
                        GRID[row][col] == 0 ? hoverColor : 0xFFFFFFFF, true);
            }
        }
        if (hover >= 0) {
            int n = GRID[hover / 5][hover % 5];
            g.setTooltipForNextFrame(font, List.of(Component.literal(n == 0 ? "Teleport to the Barn" : "Teleport to plot " + n)),
                    Optional.empty(), mouseX, mouseY);
        }
    }
}
