package com.killer560.hub.roomsim;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/** What a co-op guest sees when the owner's sim drops it: "Session ended: the owner left", and Back to Sim Menu. */
public final class SimSessionEndedScreen extends Screen implements MenuThemedScreen {

    private static final int PANEL_H = 84;

    private static volatile String lastReason;
    private final String reason;
    private int panelX, panelY, panelW;
    /** {@link #line()} cut to the panel. */
    private String shown = "";

    SimSessionEndedScreen(String reason) {
        super(Component.literal("Session ended"));
        this.reason = reason == null ? "the connection to the owner was lost" : reason;
        lastReason = this.reason;
    }

    /** The reason the last one showed, for tests. */
    static String lastReason() { return lastReason; }

    /** The line it shows. */
    public String line() { return "Session ended: " + reason; }

    @Override
    public int[] themedPanelBounds() { return new int[]{panelX, panelY, panelW, PANEL_H}; }

    @Override
    public String themeId() { return SimMenuScreen.THEME_ID; }

    @Override
    protected void init() {
        panelW = Math.min(this.width - 16, Math.max(240, MenuStyle.font().width(line()) + 32));
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - PANEL_H) / 2;
        shown = MenuStyle.ellipsize(line(), panelW - 16);
        int w = Math.min(200, panelW - 16);
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Back to Sim Menu"),
                        b -> McCompat.setScreen(this.minecraft, SimMultiplayerScreen.simMenu()))
                .bounds((this.width - w) / 2, panelY + PANEL_H - 28, w, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(g, this.width, this.height);
        ScreenChrome.frame(g, panelX, panelY, panelW, PANEL_H);
        ScreenChrome.headerBar(g, panelX, panelY, panelW);
        ScreenChrome.title(g, "DUNGEON SIM", panelX + 10, panelY + 11, false);
        ScreenChrome.centered(g, shown, this.width / 2, panelY + 37, MenuStyle.TXT);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, new TitleScreen()); }
}
