package com.killer560.hub.roomsim;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.MenuThemedScreen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.killer560.hub.compat.McCompat;

/** The sim's own loading screen: up as the world opens, down when the build reports finished. Escape cannot close it. */
public final class SimLoadingScreen extends Screen implements MenuThemedScreen {

    public static final String THEME_ID = "sim";

    @Override
    public String themeId() { return THEME_ID; }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() { return themedBounds.clone(); }

    /** The bar's value as last drawn, for the testkit. */
    private static volatile float lastDrawn;

    public static float lastDrawn() { return lastDrawn; }

    private String what;
    private String detail = "";
    private int ticks;

    public SimLoadingScreen(String what) {
        super(Component.literal("Dungeon Sim"));
        this.what = what == null ? "" : what;
        lastDrawn = SimWorld.progress();   // not the last load's 100%
    }

    /** Updates the line under the title - the room being placed, or the block count as it lands. */
    public void progress(String line) { this.detail = line == null ? "" : line; }

    @Override
    public boolean shouldCloseOnEsc() { return false; }

    @Override
    public boolean isPauseScreen() {
        // Pausing would stop the integrated server, which is the thread doing the building.
        return false;
    }

    @Override
    public void tick() { ticks++; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // Opaque themed backdrop: it hides the half-built world.
        MenuStyle.use();
        g.fill(0, 0, this.width, this.height, MenuStyle.WELL);

        int panelW = Math.min(this.width - 40, 420);
        int panelH = 110;
        int panelX = (this.width - panelW) / 2;
        int panelY = (this.height - panelH) / 2;
        themedBounds = new int[]{panelX, panelY, panelW, panelH};
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(g, panelX, panelY, panelW);
        ScreenChrome.titleCentred(g, "DUNGEON SIM", panelX + panelW / 2, panelY + 11, false);
        if (!what.isEmpty()) {
            ScreenChrome.centered(g, what, panelX + panelW / 2, panelY + 38, MenuStyle.TXT);
        }
        String live = SimWorld.detail();
        String line = live != null ? live : detail;
        if (!line.isEmpty()) {
            ScreenChrome.centered(g, line, panelX + panelW / 2, panelY + 52, MenuStyle.DIM);
        }

        // Progress counts positions visited, not blocks written: skipped air would make a write-based bar stall.
        int barX = panelX + 20;
        int barW = panelW - 40;
        int barY = panelY + panelH - 32;
        float progress = SimWorld.progress();
        lastDrawn = progress;
        ScreenChrome.progress(g, barX, barY, barW, 8, progress, MenuStyle.OR);
        String pct = Math.round(progress * 100) + "%";
        ScreenChrome.centered(g, pct, panelX + panelW / 2, barY + 12, MenuStyle.DIM);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    /** Puts this screen up, replacing whatever is there. */
    public static SimLoadingScreen show(Minecraft client, String what) {
        SimLoadingScreen screen = new SimLoadingScreen(what);
        McCompat.setScreen(client, screen);
        return screen;
    }

    /** Takes it down, but only if it is still the screen showing - never closes something else. */
    public static void dismiss(Minecraft client) {
        if (McCompat.screen(client) instanceof SimLoadingScreen) {
            McCompat.setScreen(client, null);
        }
    }
}
