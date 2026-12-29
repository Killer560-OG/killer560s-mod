package com.killer560.hub.roomsim;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.TitleScreen;

/** What a co-op guest sees when the owner's sim drops it: "Session ended: the owner left", and Back to Sim Menu. */
public final class SimSessionEndedScreen extends WindowScreen {

    private static volatile String lastReason;
    private final String reason;

    SimSessionEndedScreen(String reason) {
        super("Dungeon Sim", null, 0, CONTENT_Y + 2 * PAD + 8 + CONTROL_H + PAD);
        this.reason = reason == null ? "the connection to the owner was lost" : reason;
        lastReason = this.reason;
    }

    /** The reason the last one showed, for tests. */
    static String lastReason() { return lastReason; }

    /** The line it shows. */
    public String line() { return "Session ended: " + reason; }

    @Override
    protected void fit() {
        maxW = Math.max(240, this.font.width(line()) + 2 * PAD);
    }

    @Override
    protected String backTip() {
        return "Goes to the title screen.";
    }

    @Override
    protected void build() {
        int w = Math.min(200, inner);
        primary("Back to Sim Menu", null, left + (inner - w) / 2, footer(CONTROL_H), w,
                () -> McCompat.setScreen(this.minecraft, SimMultiplayerScreen.simMenu()));
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        ScreenChrome.centered(g, MenuStyle.ellipsize(line(), inner), left + inner / 2, top + PAD / 2, MenuStyle.TXT);
    }

    @Override
    public String themeId() { return SimMenuScreen.THEME_ID; }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, new TitleScreen()); }
}
