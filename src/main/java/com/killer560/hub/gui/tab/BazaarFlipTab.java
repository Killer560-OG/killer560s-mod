package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The Flipper card's Bazaar Flipper section, cheat build only ({@link BazaarFlipFeature}). How it trades and what a cycle must
 *  make are the card's Bazaar section ({@link BazaarAdvisorTab}). */
public class BazaarFlipTab extends BaseTab implements KeyCaptureTab {

    /** Non-zero while the start key is being captured - same pattern as {@link BreakerAuraTab}. */
    private int capturing = 0;

    public BazaarFlipTab() {
        super("Bazaar Flipper");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public boolean isListeningForKey() {
        return capturing != 0;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = 0;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        applyCapture(keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode);
    }

    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    @Override
    public void onMouseCaptured(int button) {
        applyCapture(KeyUtil.codeForMouseButton(button));
    }

    private void applyCapture(int code) {
        BazaarFlipConfig cfg = BazaarFlipConfig.getInstance();
        if (capturing == 1) {
            cfg.setStartKeyCode(code);
        }
        capturing = 0;
        cfg.save();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        BazaarFlipConfig cfg = BazaarFlipConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2bX = contentX + col2W + gap;
        int y = contentY;

        widgets.add(onOffButton("Bazaar Flipper", cfg::isEnabledRaw, on -> {
            cfg.setEnabled(on);
            if (!on) {
                BazaarFlipFeature.requestStop();
            }
        }, cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 26;
        if (!cfg.isEnabledRaw() && !isSearchScan()) {
            return widgets;
        }

        // The start key is offered whatever the state; its tooltip says how it stops.
        widgets.add(SettingsButtonWidget.builder(
                capturing == 1 ? Component.literal("Press any key...")
                        : Component.literal("Start Key: " + KeyUtil.bindDisplayName(cfg.getStartKeyCode())),
                btn -> {
                    capturing = 1;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        // Max New Orders (a session): 1 to 10, Infinite at the far right.
        widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, orderCapText(cfg), cfg.orderCapSliderValue()) {
            @Override
            protected void updateMessage() {
                setMessage(orderCapText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setOrderCapFromSlider(this.value);
                saveOnRelease(() -> cfg.save());
            }
        });
        widgets.add(onOffButton("Stop At Max Orders", cfg::isStopAtMaxOrders, cfg::setStopAtMaxOrders, cfg::save, null,
                col2bX, y, col2W, 18));
        y += 22;

        // Target Purse is typed: digits with or without commas, or 750k / 5m / 2.5m / 1b (BazaarFlipConfig.parseCoins).
        // It applies as typed; text that is not a number is ignored and the label says so. Empty or 0 is no target.
        SettingsButtonWidget purseLabel = SettingsButtonWidget.builder(targetPurseText(cfg.getTargetPurse()), btn -> {
        }).bounds(contentX, y, col2W, 18).build();
        purseLabel.active = false;
        widgets.add(purseLabel);
        CommitEditBox purseBox = new CommitEditBox(Minecraft.getInstance().font, col2bX, y, col2W, 18,
                Component.literal("Target Purse"));
        purseBox.setMaxLength(24);
        purseBox.setHint(Component.literal("§8500m, 1.5b, empty for off"));
        purseBox.setValue(cfg.getTargetPurse() > 0 ? String.format(Locale.US, "%,d", cfg.getTargetPurse()) : "");
        purseBox.setResponder(text -> {
            Long coins = BazaarFlipConfig.parseCoins(text);
            if (coins == null) {
                purseLabel.setMessage(Component.literal("Target Purse: §cnot a number"));
                return;
            }
            if (cfg.getTargetPurse() != coins) {
                cfg.setTargetPurse(coins);
                cfg.save();
            }
            purseLabel.setMessage(targetPurseText(cfg.getTargetPurse()));
        });
        widgets.add(purseBox);
        purseBox.enterRunsResponder();
        y += 22;

        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, speedText(cfg),
                (cfg.getSpeed() - BazaarFlipConfig.MIN_SPEED)
                        / (double) (BazaarFlipConfig.MAX_SPEED - BazaarFlipConfig.MIN_SPEED)) {
            @Override
            protected void updateMessage() {
                setMessage(speedText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setSpeed((int) Math.round(BazaarFlipConfig.MIN_SPEED
                        + this.value * (BazaarFlipConfig.MAX_SPEED - BazaarFlipConfig.MIN_SPEED)));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 22;
        widgets.add(onOffButton("Claim My Sell Offers", cfg::isClaimMyOffers, cfg::setClaimMyOffers, cfg::save, null,
                contentX, y, contentWidth, 18));
        return widgets;
    }

    private static Component targetPurseText(long coins) {
        return Component.literal(coins <= 0
                ? "Target Purse: Off"
                : String.format(Locale.US, "Target Purse: %,d", coins));
    }

    private static Component orderCapText(BazaarFlipConfig cfg) {
        return Component.literal("Max New Orders: §6"
                + (cfg.isAutopilotMaxOrdersOn() ? String.valueOf(cfg.getAutopilotMaxOrders()) : "Infinite"));
    }

    private static Component speedText(BazaarFlipConfig cfg) {
        return Component.literal(String.format(Locale.US, "Menu Speed: §6%d §7(%d-%d ms between actions)",
                cfg.getSpeed(), cfg.getActionDelayMinMs(), cfg.getActionDelayMaxMs()));
    }

    static AbstractWidget inertLabel(int x, int y, int width, String text) {
        SettingsButtonWidget w = SettingsButtonWidget.builder(Component.literal("§7" + text), btn -> {
        }).bounds(x, y, width, 16).build();
        w.active = false;
        return w;
    }
}
