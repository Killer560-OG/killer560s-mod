package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.fliphub.FlipHub;
import com.killer560.hub.fliphub.FlipHubConfig;
import com.killer560.hub.gui.FlipperScreen;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** The Flipper card: one switch over the Bazaar and Auction House advisors and flippers, and the button that opens
 *  {@link FlipperScreen}, where all of their settings are. */
public class FlipperTab extends BaseTab {

    public FlipperTab() {
        super("Flipper");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        FlipHubConfig hub = FlipHubConfig.getInstance();
        widgets.add(onOffButton("Flipper", FlipHubConfig::on, on -> {
            hub.setEnabled(on);
            if (!on) {
                BazaarFlipFeature.requestStop();
            }
        }, hub::save, requestRebuild, contentX, contentY, contentWidth, 20));
        if (!FlipHubConfig.on() && !isSearchScan()) {
            return widgets;
        }
        int y = contentY + 26;
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Flipper Menu"), btn -> {
            Minecraft mc = Minecraft.getInstance();
            com.killer560.hub.compat.McCompat.setScreen(mc, new FlipperScreen(com.killer560.hub.compat.McCompat.screen(mc)));
        }).bounds(contentX, y, contentWidth, 18).build());
        if (isSearchScan()) {
            // The menu's rows, so a search for any of them lands on this card.
            Sections sections = new Sections();
            for (AbstractWidget row : sections.build(contentX, y + 22, contentWidth, () -> {
            })) {
                // Hovers are filed under the side that built the row, as in FlipperScreen.
                com.killer560.hub.gui.SettingTooltips.scope(row, sections.owner(row));
                widgets.add(row);
            }
        }
        return widgets;
    }

    /** Every row of the Flipper menu in one column: Shared, Bazaar and Auction House, then the cheat build's rows under
     *  red headers. Each side's rows are built by its own tab class. */
    public static final class Sections implements KeyCaptureTab {

        private final BazaarAdvisorTab bazaarAdvisor = new BazaarAdvisorTab();
        private final AhAdvisorTab ahAdvisor = new AhAdvisorTab();
        private final BazaarFlipTab bazaarFlip = new BazaarFlipTab();
        private final AhFlipperTab ahFlipper = new AhFlipperTab();
        private final Map<AbstractWidget, String> owner = new IdentityHashMap<>();
        private boolean capturing;

        /** The card name a row's tooltip is filed under. */
        public String owner(AbstractWidget row) {
            return owner.getOrDefault(row, "Flipper");
        }

        /** The row waiting for a key, or null. */
        public KeyCaptureTab listening() {
            return capturing ? this : bazaarFlip.isListeningForKey() ? bazaarFlip : ahFlipper.isListeningForKey() ? ahFlipper : null;
        }

        @Override
        public boolean isListeningForKey() {
            return capturing;
        }

        @Override
        public void cancelKeyCapture() {
            capturing = false;
            bazaarFlip.cancelKeyCapture();
            ahFlipper.cancelKeyCapture();
        }

        @Override
        public void onKeyCaptured(int keyCode) {
            FlipHubConfig hub = FlipHubConfig.getInstance();
            hub.setStartKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode);
            hub.save();
            capturing = false;
        }

        public List<AbstractWidget> build(int x, int y, int w, Runnable rebuild) {
            owner.clear();
            List<AbstractWidget> out = new ArrayList<>();
            FlipHubConfig hub = FlipHubConfig.getInstance();
            BazaarFlipConfig flip = BazaarFlipConfig.getInstance();
            y = header(out, x, y, w, "Shared", false);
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
            if (hub.isHoldScoring() || isSearchScan()) {
                long[] coins = com.killer560.hub.ahflip.AhFlipConfig.COIN_STEPS;
                out.add(stopSlider(x, y, w, () -> "Min Profit Per Day: " + (hub.getMinProfitPerDay() <= 0 ? "Off"
                                : com.killer560.hub.croesus.DungeonChestValuer.formatCoins(hub.getMinProfitPerDay())), coins.length,
                        com.killer560.hub.ahflip.AhFlipConfig.stopIndex(coins, hub.getMinProfitPerDay()),
                        i -> hub.setMinProfitPerDay(coins[i]), hub::save));
                y += 22;
                int[] hours = FlipHubConfig.HOLD_HOURS;
                int at = 0;
                for (int i = 0; i < hours.length; i++) {
                    at = hours[i] <= hub.getMaxHoldHours() ? i : at;
                }
                out.add(stopSlider(x, y, w, () -> "Max Hold Time: " + holdText(hub.getMaxHoldHours()), hours.length, at,
                        i -> hub.setMaxHoldHours(hours[i]), hub::save));
                y += 22;
            }
            y += 4;
            y = header(out, x, y, w, "Bazaar", false);
            y = part(out, bazaarAdvisor, "BazaarAdvisorTab", x, y, w, rebuild);
            y = header(out, x, y, w, "Auction House", false);
            y = part(out, ahAdvisor, "AhAdvisorTab", x, y, w, rebuild);
            if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
                return out;
            }
            y = header(out, x, y, w, "Shared", true);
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
            y += 26;
            y = header(out, x, y, w, "Bazaar Flipper", true);
            y = part(out, bazaarFlip, "BazaarFlipTab", x, y, w, rebuild);
            y = header(out, x, y, w, "AH Flipper", true);
            part(out, ahFlipper, "AhFlipperTab", x, y, w, rebuild);
            return out;
        }

        private static int header(List<AbstractWidget> out, int x, int y, int w, String title, boolean cheat) {
            out.add(SectionHeaders.row(x, y, w, title, cheat));
            return y + 14;
        }

        /** {@code tab}'s rows from {@code y} down, then the toggle key its old card had; returns the y under them. */
        private int part(List<AbstractWidget> out, BaseTab tab, String id, int x, int y, int w, Runnable rebuild) {
            List<AbstractWidget> rows = tab.buildWidgets(x, y, w, rebuild);
            int bottom = y;
            for (AbstractWidget r : rows) {
                bottom = Math.max(bottom, r.getY() + r.getHeight());
            }
            rows.add(ModuleKeybinds.row(id, x, bottom + 4, w));
            for (AbstractWidget r : rows) {
                owner.put(r, tab.name);
            }
            out.addAll(rows);
            return bottom + 4 + 18 + 8;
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
}
