package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.fliphub.FlipHub;
import com.killer560.hub.fliphub.FlipHubConfig;
import com.killer560.hub.gui.MasterSwitch;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** The Flipper card: every Bazaar and Auction House flipping setting under one switch. Shared limits, Bazaar and Auction
 *  House, then the cheat build's flippers under red headers; each section's rows are built by its own tab class. */
public class FlipperTab extends BaseTab implements KeyCaptureTab {

    private final BazaarAdvisorTab bazaarAdvisor = new BazaarAdvisorTab();
    private final AhAdvisorTab ahAdvisor = new AhAdvisorTab();
    private final BazaarFlipTab bazaarFlip = new BazaarFlipTab();
    private final AhFlipperTab ahFlipper = new AhFlipperTab();
    /** The Start Both Key row waits for a key. */
    private boolean capturing;

    public FlipperTab() {
        super("Flipper");
    }

    /** Every pair of rows here is short enough for half of the narrowest drawer. */
    @Override
    public boolean keepsRows() {
        return true;
    }

    @Override
    public List<BaseTab> sections() {
        return List.of(bazaarAdvisor, ahAdvisor, bazaarFlip, ahFlipper);
    }

    /** The section whose Start Key row waits for a key, or null. */
    private KeyCaptureTab listening() {
        return bazaarFlip.isListeningForKey() ? bazaarFlip : ahFlipper.isListeningForKey() ? ahFlipper : null;
    }

    @Override
    public boolean isListeningForKey() {
        return capturing || listening() != null;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = false;
        bazaarFlip.cancelKeyCapture();
        ahFlipper.cancelKeyCapture();
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        KeyCaptureTab section = listening();
        if (section != null) {
            section.onKeyCaptured(keyCode);
            return;
        }
        FlipHubConfig hub = FlipHubConfig.getInstance();
        hub.setStartKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode);
        hub.save();
        capturing = false;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        FlipHubConfig hub = FlipHubConfig.getInstance();
        if (masterClosed(widgets, "Flipper", FlipHubConfig::on, on -> {
            hub.setEnabled(on);
            if (!on) {
                BazaarFlipFeature.requestStop();
            }
        }, hub::save, requestRebuild, contentX, contentY, contentWidth)) {
            return widgets;
        }
        int y = shared(widgets, hub, contentX, contentY + 26, contentWidth, requestRebuild);
        y = section(widgets, "Bazaar", false, bazaarAdvisor, "BazaarAdvisorTab", contentX, y, contentWidth, requestRebuild);
        y = section(widgets, "Auction House", false, ahAdvisor, "AhAdvisorTab", contentX, y, contentWidth, requestRebuild);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            y = section(widgets, "Bazaar Flipper", true, bazaarFlip, "BazaarFlipTab", contentX, y, contentWidth, requestRebuild);
            y = section(widgets, "AH Flipper", true, ahFlipper, "AhFlipperTab", contentX, y, contentWidth, requestRebuild);
            both(widgets, hub, contentX, y, contentWidth);
        }
        return widgets;
    }

    /** What both sides go by, whichever of their switches is on. */
    private static int shared(List<AbstractWidget> out, FlipHubConfig hub, int x, int y, int w, Runnable rebuild) {
        BazaarFlipConfig flip = BazaarFlipConfig.getInstance();
        AhFlipConfig ah = AhFlipConfig.getInstance();
        out.add(SectionHeaders.row(x, y, w, "Shared", false));
        y += 14;
        out.add(new ThemedSliderButton(x, y, w, 18, reserveText(flip), flip.getAutopilotReservePercent() / 100.0) {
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
        out.add(onOffButton("Hold Time Scoring", hub::isHoldScoring, hub::setHoldScoring, hub::save, rebuild, x, y, w, 18));
        y += 22;
        int half = (w - 8) / 2;
        boolean scoring = hub.isHoldScoring() || isSearchScan();
        if (scoring) {
            long[] coins = AhFlipConfig.COIN_STEPS;
            out.add(stopSlider(x, y, half, () -> "Min Profit Per Day: " + (hub.getMinProfitPerDay() <= 0 ? "Off"
                            : DungeonChestValuer.formatCoins(hub.getMinProfitPerDay())), coins.length,
                    AhFlipConfig.stopIndex(coins, hub.getMinProfitPerDay()), i -> hub.setMinProfitPerDay(coins[i]), hub::save));
        }
        // With the scoring off, the Bazaar Flipper and Auto Relist still go by it: how long stock is held at its cost.
        if (scoring || BuildVariant.CHEAT_FEATURES_ENABLED && (flip.isEnabledRaw() || ah.isAutoRelist())) {
            int[] hours = FlipHubConfig.HOLD_HOURS;
            int at = 0;
            for (int i = 0; i < hours.length; i++) {
                at = hours[i] <= hub.getMaxHoldHours() ? i : at;
            }
            out.add(stopSlider(x + half + 8, y, half, () -> "Max Hold Time: " + holdText(hub.getMaxHoldHours()), hours.length, at,
                    i -> hub.setMaxHoldHours(hours[i]), hub::save));
            y += 22;
        }
        return y + 4;
    }

    /** The header, {@code tab}'s rows and the toggle key its old card had; returns the y under them. */
    private static int section(List<AbstractWidget> out, String title, boolean cheat, BaseTab tab, String id, int x, int y, int w,
            Runnable rebuild) {
        out.add(SectionHeaders.row(x, y, w, title, cheat));
        y += 14;
        List<AbstractWidget> rows = tab.buildWidgets(x, y, w, rebuild);
        for (AbstractWidget r : rows) {
            y = Math.max(y, r.getY() + r.getHeight() + 4);
        }
        rows.add(ModuleKeybinds.row(id, x, y, w));
        for (AbstractWidget r : rows) {
            SettingTooltips.scope(r, tab.name);
        }
        MasterSwitch.of(tab, rows); // the section's own switch counts as its card's
        out.addAll(rows);
        return y + 26;
    }

    /** What the two flippers share: each row shows while it does something. */
    private void both(List<AbstractWidget> out, FlipHubConfig hub, int x, int y, int w) {
        AhFlipConfig ah = AhFlipConfig.getInstance();
        boolean bazaarOn = BazaarFlipConfig.getInstance().isEnabledRaw();
        if (!bazaarOn && !ah.isFlipperEnabledRaw() && !isSearchScan()) {
            return;
        }
        out.add(SectionHeaders.row(x, y, w, "Both Flippers", true));
        y += 14;
        if (bazaarOn && (ah.isFlipperEnabledRaw() || ah.isAutoRelist()) || isSearchScan()) {
            int stops = (FlipHubConfig.MAX_SHARE - FlipHubConfig.MIN_SHARE) / 5 + 2;
            out.add(stopSlider(x, y, w, () -> splitText(hub), stops,
                    hub.getBazaarShare() == 0 ? 0 : (hub.getBazaarShare() - FlipHubConfig.MIN_SHARE) / 5 + 1,
                    i -> hub.setBazaarShare(i == 0 ? 0 : FlipHubConfig.MIN_SHARE + (i - 1) * 5), hub::save));
            y += 22;
            out.add(SettingsButtonWidget.cycling(priorityText(hub), (btn, dir) -> {
                hub.setAhFirst(!hub.isAhFirst());
                hub.save();
                btn.setMessage(priorityText(hub));
            }).bounds(x, y, w, 18).build());
            y += 22;
        }
        int half = (w - 8) / 2;
        out.add(SettingsButtonWidget.builder(bothText(), btn -> {
            FlipHub.toggleBoth();
            btn.setMessage(bothText());
        }).bounds(x, y, half, 18).build());
        out.add(SettingsButtonWidget.builder(Component.literal(capturing ? "Press any key..."
                : "Start Both Key: " + KeyUtil.bindDisplayName(hub.getStartKeyCode())), btn -> {
            capturing = true;
            btn.setMessage(Component.literal("Press any key..."));
        }).bounds(x + half + 8, y, w - half - 8, 18).build());
    }

    private static Component reserveText(BazaarFlipConfig cfg) {
        return Component.literal("Reserve: §6" + cfg.getAutopilotReservePercent() + "% of purse");
    }

    private static String splitText(FlipHubConfig hub) {
        int s = hub.getBazaarShare();
        return "Coin Split: " + (s == 0 ? "Off" : "Bazaar " + s + "% / AH " + (100 - s) + "%");
    }

    private static Component priorityText(FlipHubConfig hub) {
        return Component.literal("Priority: §6" + (hub.isAhFirst() ? "Auction House" : "Bazaar"));
    }

    private static String holdText(int h) {
        return h == 0 ? "Off" : h < 48 ? h + (h == 1 ? " Hour" : " Hours") : h / 24 + " Days";
    }

    private static Component bothText() {
        return Component.literal(FlipHub.anyRunning() ? "Stop Both" : "Start Both");
    }
}
