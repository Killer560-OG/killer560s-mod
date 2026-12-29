package com.killer560.hub.bazaaradvisor;

import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.util.ModChat;

import java.util.function.Consumer;

/**
 * The four trading answers as questions, one a step: {@code /bzflip} opens it, and the Bazaar Flipper asks them before its first
 * start of a game session. The same answers are plain rows on the Flipper card. An answer is stored at once; the last step prints
 * the summary in chat.
 */
public final class BazaarAdvisorSetupScreen extends WindowScreen {

    private static final String[] QUESTIONS = {"Where do you sell?", "What should it optimize?", "How do you buy?",
            "How do you sell on the Bazaar?"};

    private int step;

    public BazaarAdvisorSetupScreen() {
        super("Bazaar Advisor Setup", null, 320, CONTENT_Y + LABEL_H + 2 + CONTROL_H + PAD + CONTROL_H + PAD);
    }

    @Override
    protected String heading() {
        return "Bazaar Advisor - question " + (step + 1) + " of 4";
    }

    @Override
    protected void build() {
        label(QUESTIONS[step], left, top);
        switch (step) {
            case 0 -> {
                answer(0, "NPC", c -> c.setMode(BazaarAdvisorConfig.Mode.NPC));
                answer(1, "Bazaar", c -> c.setMode(BazaarAdvisorConfig.Mode.BAZAAR));
            }
            case 1 -> {
                answer(0, "Total profit", c -> c.setGoal(BazaarAdvisorConfig.Goal.TOTAL_PROFIT));
                answer(1, "Best profit %", c -> c.setGoal(BazaarAdvisorConfig.Goal.PROFIT_PERCENT));
            }
            case 2 -> {
                answer(0, "Insta Buy", c -> c.setBuyMethod(BazaarAdvisorConfig.BuyMethod.INSTA_BUY));
                answer(1, "Buy Order", c -> c.setBuyMethod(BazaarAdvisorConfig.BuyMethod.BUY_ORDER));
            }
            default -> {
                answer(0, "Insta Sell", c -> c.setSellMethod(BazaarAdvisorConfig.SellMethod.INSTA_SELL));
                answer(1, "Sell Offer", c -> c.setSellMethod(BazaarAdvisorConfig.SellMethod.SELL_OFFER));
            }
        }
        button("Use last", null, right - 84, footer(CONTROL_H), 84, this::useLast);
    }

    private void answer(int column, String label, Consumer<BazaarAdvisorConfig> change) {
        int w = (inner - GAP) / 2;
        button(label, null, left + column * (w + GAP), top + LABEL_H + 2, w, () -> answer(change));
    }

    /** Keeps the saved answers. */
    private void useLast() {
        BazaarAdvisorConfig cfg = BazaarAdvisorConfig.getInstance();
        ModChat.send("Bazaar Advisor", ModChat.text("Using last answers: "), ModChat.value(cfg.summary()));
        BazaarAdvisorConfig.markAnsweredThisBoot();
        onClose();
    }

    /** Stores one answer and moves on. The step after the last one finishes the setup. */
    private void answer(Consumer<BazaarAdvisorConfig> change) {
        BazaarAdvisorConfig cfg = BazaarAdvisorConfig.getInstance();
        change.accept(cfg);
        cfg.save();
        if (step < 3) {
            step++;
            rebuildWidgets();
            return;
        }
        ModChat.send("Bazaar Advisor", ModChat.text("Setup saved: "), ModChat.value(cfg.summary()));
        BazaarAdvisorConfig.markAnsweredThisBoot();
        if (!cfg.isEnabled()) {
            ModChat.send("Bazaar Advisor", ModChat.dim("The advisor is off - turn it on in Items > Flipper."));
        }
        onClose();
    }
}
