package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipNpcLimit;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The Flipper card's Bazaar section: the Bazaar Advisor's switch (legit, read-only: prints what to buy each time a Bazaar menu
 *  opens) and how to trade. The Bazaar Flipper trades by the same rows, so they show while either of the two is on. */
public class BazaarAdvisorTab extends BaseTab {

    public BazaarAdvisorTab() {
        super("Bazaar Advisor");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        BazaarAdvisorConfig cfg = BazaarAdvisorConfig.getInstance();
        BazaarFlipConfig flip = BazaarFlipConfig.getInstance();

        widgets.add(onOffButton("Bazaar Advisor", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 26;
        if (!cfg.isEnabledRaw() && !(BuildVariant.CHEAT_FEATURES_ENABLED && flip.isEnabledRaw()) && !isSearchScan()) {
            return widgets;
        }

        int half = (contentWidth - 8) / 2;
        int right = contentX + half + 8;
        // An answer picked here counts like one given in the setup screen: the Flipper does not ask again this game start.
        Runnable save = () -> {
            cfg.save();
            BazaarAdvisorConfig.markAnsweredThisBoot();
        };
        widgets.add(SettingsButtonWidget.cycleEnum(() -> answer("Buy With", cfg.getBuyMethod().label),
                cfg::getBuyMethod, cfg::setBuyMethod, save).bounds(contentX, y, half, 18).build());
        widgets.add(SettingsButtonWidget.cycleEnum(() -> answer("Sell To", cfg.getMode().label),
                cfg::getMode, cfg::setMode, () -> {
                    save.run();
                    requestRebuild.run();
                }).bounds(right, y, half, 18).build());
        y += 22;
        boolean npc = cfg.getMode() == BazaarAdvisorConfig.Mode.NPC;
        if (!npc || isSearchScan()) {
            widgets.add(SettingsButtonWidget.cycleEnum(() -> answer("Sell With", cfg.getSellMethod().label),
                    cfg::getSellMethod, cfg::setSellMethod, save).bounds(contentX, y, half, 18).build());
        }
        widgets.add(SettingsButtonWidget.cycleEnum(() -> answer("Rank By",
                        cfg.getGoal() == BazaarAdvisorConfig.Goal.TOTAL_PROFIT ? "Total Profit" : "Profit %"),
                cfg::getGoal, cfg::setGoal, save).bounds(right, y, half, 18).build());
        y += 22;

        // Min Profit Per Cycle: Off (0) takes any flip that pays after fees.
        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, minProfitText(flip), flip.minProfitSliderValue()) {
            @Override
            protected void updateMessage() {
                setMessage(minProfitText(flip));
            }

            @Override
            protected void applyValue() {
                flip.setMinProfitFromSlider(this.value);
                saveOnRelease(flip::save);
            }
        });
        y += 22;

        if (npc || isSearchScan()) {
            // What the NPCs have paid today against Hypixel's daily cap.
            widgets.add(BazaarFlipTab.inertLabel(contentX, y, contentWidth, String.format(Locale.US,
                    "NPC Sales Today: %,.0f of %,.0f, resets in %s", BazaarFlipNpcLimit.soldToday(),
                    BazaarFlipNpcLimit.DAILY_LIMIT, BazaarFlipNpcLimit.resetsIn())));
        }
        return widgets;
    }

    private static Component answer(String label, String value) {
        return Component.literal(label + ": §6" + value);
    }

    private static Component minProfitText(BazaarFlipConfig cfg) {
        long v = cfg.getMinProfitPerCycle();
        return Component.literal(v <= 0 ? "Min Profit Per Cycle: §6Off"
                : String.format(Locale.US, "Min Profit Per Cycle: §6%,d coins", v));
    }
}
