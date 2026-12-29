package com.killer560.hub.gui.profit;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/**
 * {@code /profit}: one card per profit tracker with a live one-line summary; clicking a card opens that tracker's screen
 * with this hub as its parent (so Back / Escape lands here again). Laid out like the Croesus screen (same panel, header and
 * {@link ProfitPanels} colors); Auto Scale is the screen mixin's job.
 */
public class ProfitHubScreen extends WindowScreen {

    private static final int CARD_H = 54;
    private static final int CARD_GAP = 6;

    private List<ProfitTracker> trackers = List.of();

    public ProfitHubScreen(Screen parent) {
        super("Profit Trackers", parent, 0, 0);
    }

    @Override
    protected void fit() {
        trackers = ProfitTracker.available();
        maxW = Math.max(460, Math.min((int) (this.width * 0.7), 560));
        maxH = CONTENT_Y + LABEL_H + 2 + (trackers.size() + 1) / 2 * (CARD_H + CARD_GAP) - CARD_GAP + PAD;
    }

    @Override
    protected void build() {
        label("PICK A TRACKER", left, top);
        int cardW = (inner - CARD_GAP) / 2;
        for (int i = 0; i < trackers.size(); i++) {
            ProfitTracker t = trackers.get(i);
            addRenderableWidget(new ProfitCardWidget(left + (i % 2) * (cardW + CARD_GAP),
                    top + LABEL_H + 2 + (i / 2) * (CARD_H + CARD_GAP), cardW, CARD_H, t,
                    () -> McCompat.setScreen(this.minecraft, t.open(this))));
        }
    }

    @Override
    protected String headerNote() {
        return "/profit <name> opens one directly";
    }

    @Override
    public String themeId() {
        return "profit";
    }
}
