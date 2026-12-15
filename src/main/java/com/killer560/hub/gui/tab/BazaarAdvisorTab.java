package com.killer560.hub.gui.tab;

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

/** Bazaar Advisor settings - legit, read-only: prints what to buy and how much each time a Bazaar menu opens. The four
 *  answers are set with {@code /bzflip}. The settings also steer the Bazaar Flipper (and are saved in its file), so they
 *  show whatever the switch says. */
public class BazaarAdvisorTab extends BaseTab {

    public BazaarAdvisorTab() {
        super("Bazaar Advisor");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        BazaarAdvisorConfig cfg = BazaarAdvisorConfig.getInstance();

        widgets.add(onOffButton("Bazaar Advisor", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 26;

        AbstractWidget setup = SettingsButtonWidget.builder(Component.literal("Setup: " + cfg.summary()), btn -> {
                }).bounds(contentX, y, contentWidth, 18).build();
        setup.active = false;
        widgets.add(setup);
        y += 22;
        AbstractWidget change = SettingsButtonWidget.builder(Component.literal("Change the answers with /bzflip"), btn -> {
                }).bounds(contentX, y, contentWidth, 18).build();
        change.active = false;
        widgets.add(change);
        y += 22;

        BazaarFlipConfig flip = BazaarFlipConfig.getInstance();
        // Reserve: the share of the purse kept back, 0 to 100% (default 10).
        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, reserveText(flip),
                flip.getAutopilotReservePercent() / 100.0) {
            @Override
            protected void updateMessage() {
                setMessage(reserveText(flip));
            }

            @Override
            protected void applyValue() {
                flip.setAutopilotReservePercent((int) Math.round(this.value * 100));
                saveOnRelease(flip::save);
            }
        });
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

        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            widgets.add(onOffButton("Stop At Max Orders", flip::isStopAtMaxOrders, flip::setStopAtMaxOrders,
                    flip::save, requestRebuild, contentX, y, contentWidth, 18));
            y += 22;
        }

        // What the NPCs have paid today against Hypixel's daily cap.
        widgets.add(BazaarFlipTab.inertLabel(contentX, y, contentWidth, String.format(Locale.US,
                "NPC Sales Today: §6%,.0f§7 of %,.0f, resets in %s", BazaarFlipNpcLimit.soldToday(),
                BazaarFlipNpcLimit.DAILY_LIMIT, BazaarFlipNpcLimit.resetsIn())));

        dependents(widgets, requestRebuild, "Bazaar Advisor", "*");
        return widgets;
    }

    private static Component reserveText(BazaarFlipConfig cfg) {
        return Component.literal("Reserve: §6" + cfg.getAutopilotReservePercent() + "% of purse");
    }

    private static Component minProfitText(BazaarFlipConfig cfg) {
        long v = cfg.getMinProfitPerCycle();
        return Component.literal(v <= 0 ? "Min Profit Per Cycle: §6Off"
                : String.format(Locale.US, "Min Profit Per Cycle: §6%,d coins", v));
    }
}
