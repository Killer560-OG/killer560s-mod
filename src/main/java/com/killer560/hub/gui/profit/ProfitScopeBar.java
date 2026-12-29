package com.killer560.hub.gui.profit;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The row of switches every profit screen shows under its header (see {@link ProfitScope}): "All Profit", then
 * Account, Profile and Mod Profile, each cycling All and every value that tracker has data for (left click forward,
 * right click back). And the two-click reset every profit screen uses, which turns red while it waits for the
 * confirming click and resets only what the switches select.
 */
public final class ProfitScopeBar {

    /** Height of the row, so a screen can lay out below it. */
    public static final int HEIGHT = WindowScreen.CONTROL_H;
    /** How long the reset waits for its confirming click. */
    public static final long CONFIRM_MS = 3000L;

    private ProfitScopeBar() {
    }

    /** Adds the four switches across {@code x .. x + w}; {@code onChange} runs after any of them changes the filter
     *  (save it and rebuild). The account switch is the shared Show Profit setting ({@link ProfitConfig}): This
     *  Account, All Accounts, then each other account with data. Under Per Mod Profile the Mod Profile switch shows the
     *  current mod profile and does not step. */
    public static void add(Consumer<AbstractWidget> adder, int x, int y, int w, ProfitScope.Filter filter,
                           Supplier<Collection<ProfitScope.Key>> keys, Runnable onChange) {
        int gap = WindowScreen.GAP;
        int allW = Minecraft.getInstance().font.width("All Profit") + 12;
        int rest = w - allW - gap * 3;
        // On a narrow window the three share the width as their longest usual texts need it.
        int[] each = rest < 270 ? new int[]{rest * 33 / 100, rest * 28 / 100, rest * 39 / 100}
                : new int[]{rest / 3, rest / 3, rest - rest / 3 * 2};
        ProfitConfig cfg = ProfitConfig.getInstance();
        boolean allProfit = filter.profile == null && (cfg.isPerProfile() || filter.modProfile == null)
                && cfg.getPickedAccount() == null && cfg.getShow() == ProfitConfig.Show.ALL_ACCOUNTS;
        adder.accept(SettingsButtonWidget.builder(Component.literal("All Profit"), btn -> {
                    filter.clear();
                    cfg.setShow(ProfitConfig.Show.ALL_ACCOUNTS);
                    cfg.save();
                    onChange.run();
                }).toggle(allProfit).bounds(x, y, allW, HEIGHT).build());
        int bx = x + allW + gap;
        for (ProfitScope.Field field : ProfitScope.Field.values()) {
            SettingsButtonWidget.Builder b;
            if (field == ProfitScope.Field.MOD_PROFILE && cfg.isPerProfile()) {
                // Per Mod Profile: this profile's profit only, so the switch names it and stays put.
                b = SettingsButtonWidget.builder(Component.literal("§7Mod Profile: " + ProfitScope.currentModProfile()), btn -> {
                });
            } else {
                b = SettingsButtonWidget.cycling(Component.literal(ProfitScope.label(field, filter)), (btn, dir) -> {
                    if (field == ProfitScope.Field.ACCOUNT) {
                        ProfitScope.cycleAccount(keys.get(), dir);
                    } else {
                        field.cycle(filter, keys.get(), dir);
                    }
                    onChange.run();
                });
            }
            adder.accept(b.bounds(bx, y, each[field.ordinal()], HEIGHT).build());
            bx += each[field.ordinal()] + gap;
        }
    }

    /**
     * The two shared settings as menu rows (the Croesus and Experiments tabs both show them; one setting, every
     * tracker): Show Profit (This Account / All Accounts) and Profit Data (Shared Across Profiles / Per Mod Profile),
     * each left click forward, right click back. Returns the y under them.
     */
    public static int settingsRows(java.util.List<AbstractWidget> widgets, int x, int y, int w) {
        ProfitConfig cfg = ProfitConfig.getInstance();
        widgets.add(SettingsButtonWidget.cycling(showText(), (btn, dir) -> {
                    // A screen may have picked one other account; from the menu the setting steps between the two.
                    cfg.setShow(cfg.getPickedAccount() != null ? ProfitConfig.Show.THIS_ACCOUNT
                            : SettingsButtonWidget.step(cfg.getShow(), dir));
                    cfg.save();
                    btn.setMessage(showText());
                }).bounds(x, y, w, 18).build());
        y += 20;
        widgets.add(SettingsButtonWidget.cycleEnum(() -> dataText(), cfg::getDataMode, cfg::setDataMode, cfg::save).bounds(x, y, w, 18).build());
        return y + 22;
    }

    private static Component showText() {
        ProfitConfig cfg = ProfitConfig.getInstance();
        String v = cfg.getPickedAccount() != null ? ProfitScope.accountName(cfg.getPickedAccount()) : cfg.getShow().label;
        return Component.literal("Show Profit: §6" + v);
    }

    private static Component dataText() {
        return Component.literal("Profit Data: §6" + ProfitConfig.getInstance().getDataMode().label);
    }

    /** A reset button: the first click arms it (red, "Reset <scope>?"), a second within {@link #CONFIRM_MS} runs
     *  {@code reset} (which resets what {@link ProfitScope#resolve} makes of {@code filter}). {@code armedAt[0]} holds the arming time across rebuilds; {@code rebuild} redraws the screen. */
    public static SettingsButtonWidget resetButton(int x, int y, int w, int h, long[] armedAt,
                                                   ProfitScope.Filter filter, Runnable reset, Runnable rebuild) {
        boolean armed = isArmed(armedAt);
        String label = armed ? "Reset " + ProfitScope.resolve(filter).describe() + "?" : "Reset Totals";
        return SettingsButtonWidget.builder(Component.literal(label), btn -> {
            if (isArmed(armedAt)) {
                armedAt[0] = 0L;
                reset.run();
            } else {
                armedAt[0] = System.currentTimeMillis();
            }
            rebuild.run();
        }).danger(armed).bounds(x, y, w, h).build();
    }

    public static boolean isArmed(long[] armedAt) {
        return armedAt[0] != 0L && System.currentTimeMillis() - armedAt[0] < CONFIRM_MS;
    }

    /** For a screen's tick: true once an armed reset has timed out (the screen rebuilds to turn it back). */
    public static boolean expired(long[] armedAt) {
        if (armedAt[0] != 0L && !isArmed(armedAt)) {
            armedAt[0] = 0L;
            return true;
        }
        return false;
    }
}
