package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.chocolatefactory.CfStats;
import com.killer560.hub.chocolatefactory.CfStrays;
import com.killer560.hub.chocolatefactory.ChocolateFactoryConfig;
import com.killer560.hub.chocolatefactory.ChocolateFactoryConfig.Opt;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Chocolate Factory, the legit helper ({@link com.killer560.hub.chocolatefactory.ChocolateFactoryHelper}); the cheat Auto
 *  Chocolate Factory keeps its own red tab at the bottom. */
public class ChocolateFactoryTab extends BaseTab {

    private static final int BTN_W = 220;
    /** The stats line list is long, so it stays folded until opened. */
    private boolean linesOpen;

    public ChocolateFactoryTab() {
        super("Chocolate Factory");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        ChocolateFactoryConfig cfg = ChocolateFactoryConfig.getInstance();
        int[] y = {contentY};
        toggle(w, contentX, y, "Chocolate Factory Helper", cfg::isEnabled, cfg::setEnabled, requestRebuild);
        if (!cfg.isEnabled() && !isSearchScan()) {
            return w;
        }
        section(w, contentX, y, "Stats Panel");
        toggle(w, contentX, y, "Stats Panel", cfg::isInfoLine, cfg::setInfoLine, requestRebuild);
        if (cfg.isInfoLine() || isSearchScan()) {
            button(w, contentX, y, Component.literal("Panel Lines " + (linesOpen ? "▼" : "▶")), () -> {
                linesOpen = !linesOpen;
                requestRebuild.run();
            });
            if (linesOpen || isSearchScan()) {
                for (CfStats.Line line : cfg.statsOrder()) {
                    statLine(w, contentX, y, line, requestRebuild);
                }
            }
        }

        section(w, contentX, y, "Upgrades");
        toggle(w, contentX, y, "Highlight Best Upgrade", cfg::isHighlightBestUpgrade, cfg::setHighlightBestUpgrade, null);
        y[0] = SlotStyleRows.add(w, com.killer560.hub.util.SlotHighlights.Layer.CHOCOLATE_BEST, contentX, y[0], BTN_W) + 2;
        opt(w, contentX, y, "Include Time Tower", Opt.INCLUDE_TOWER, null);
        opt(w, contentX, y, "Level Numbers", Opt.STACK_SIZES, null);
        opt(w, contentX, y, "Extra Tooltip Info", Opt.EXTRA_TOOLTIP, null);
        opt(w, contentX, y, "Compact Chocolate Tooltip", Opt.COMPACT_TOOLTIP, requestRebuild);
        if (cfg.is(Opt.COMPACT_TOOLTIP) || isSearchScan()) {
            opt(w, contentX, y, "Always Compact", Opt.COMPACT_ALWAYS, null);
        }
        opt(w, contentX, y, "Move Tooltips", Opt.TOOLTIP_MOVE, null);
        opt(w, contentX, y, "Upgrade Warning", Opt.UPGRADE_WARNING, requestRebuild);
        if (cfg.is(Opt.UPGRADE_WARNING) || isSearchScan()) {
            opt(w, contentX, y, "Warning Sound", Opt.UPGRADE_SOUND, null);
            choice(w, contentX, y, "Warn Every", cfg.warnMinutes(), "min", new int[]{1, 2, 3, 5, 10, 15, 30},
                    cfg::setWarnMinutes, requestRebuild);
        }
        opt(w, contentX, y, "Custom Reminder", Opt.REMINDER, requestRebuild);
        if (cfg.is(Opt.REMINDER) || isSearchScan()) {
            opt(w, contentX, y, "Show Reminder Everywhere", Opt.REMINDER_ALWAYS, null);
            opt(w, contentX, y, "Hide Cannot Buy Messages", Opt.REMINDER_HIDE_CHAT, null);
        }
        opt(w, contentX, y, "Middle Click Upgrades", Opt.MIDDLE_CLICK, null);
        opt(w, contentX, y, "Number Key Upgrades", Opt.KEYBINDS, null);

        section(w, contentX, y, "Time Tower and Barn");
        toggle(w, contentX, y, "Time Tower Reminder", cfg::isTimeTowerReminder, cfg::setTimeTowerReminder, null);
        opt(w, contentX, y, "Tower Charge Warnings", Opt.TOWER_FULL, null);
        opt(w, contentX, y, "Tower Expired Notice", Opt.TOWER_EXPIRY, null);
        opt(w, contentX, y, "Barn Full Warning", Opt.BARN_WARNING, requestRebuild);
        if (cfg.is(Opt.BARN_WARNING) || isSearchScan()) {
            choice(w, contentX, y, "Barn Spaces Left", cfg.barnThreshold(), "", new int[]{0, 2, 4, 6, 8, 10, 15, 20},
                    cfg::setBarnThreshold, requestRebuild);
            opt(w, contentX, y, "Barn Warning Only In Hunt", Opt.BARN_HOPPITY_ONLY, null);
        }

        section(w, contentX, y, "Stray Rabbits");
        toggle(w, contentX, y, "Highlight Strays", cfg::isHighlightStrays, cfg::setHighlightStrays, null);
        toggle(w, contentX, y, "Stray Alert", cfg::isStrayAlert, cfg::setStrayAlert, requestRebuild);
        if (cfg.isStrayAlert() || isSearchScan()) {
            opt(w, contentX, y, "Golden Strays Only", Opt.STRAY_GOLDEN_ONLY, null);
            opt(w, contentX, y, "Repeat Golden Sound", Opt.STRAY_REPEAT, null);
        }
        opt(w, contentX, y, "Stray Screen Flash", Opt.STRAY_FLASH, requestRebuild);
        if (cfg.is(Opt.STRAY_FLASH) || isSearchScan()) {
            opt(w, contentX, y, "Flash For Every Stray", Opt.STRAY_FLASH_ALL, null);
        }
        opt(w, contentX, y, "Keep Menu Open For Strays", Opt.STRAY_BLOCK_CLOSE, null);
        opt(w, contentX, y, "Stray Timer", Opt.STRAY_TIMER, requestRebuild);
        if (cfg.is(Opt.STRAY_TIMER) || isSearchScan()) {
            choice(w, contentX, y, "Stray Timer Ding", cfg.strayDing(), "s", new int[]{0, 3, 5, 10, 15},
                    cfg::setStrayDing, requestRebuild);
            opt(w, contentX, y, "Keep Menu Open For Timer", Opt.STRAY_TIMER_BLOCK, null);
        }
        opt(w, contentX, y, "Stray Tracker", Opt.STRAY_TRACKER, requestRebuild);
        if (cfg.is(Opt.STRAY_TRACKER) || isSearchScan()) {
            button(w, contentX, y, Component.literal("Reset Stray Tracker"), CfStrays::reset);
        }
        opt(w, contentX, y, "Stray Production Time", Opt.STRAY_TIME, null);

        section(w, contentX, y, "Shop and Extras");
        opt(w, contentX, y, "Shop Coins Per Chocolate", Opt.SHOP_PRICES, null);
        opt(w, contentX, y, "Hitman Slot Costs", Opt.HITMAN_COSTS, null);
        opt(w, contentX, y, "Factory Button In SkyBlock Menu", Opt.MENU_SHORTCUT, null);
        opt(w, contentX, y, "Leaderboard Change Notice", Opt.LEADERBOARD_CHANGE, null);
        opt(w, contentX, y, "Duplicate Production Time", Opt.DUPE_TIME, null);
        opt(w, contentX, y, "Time Tower Duplicate Notice", Opt.DUPE_TOWER_COLOR, null);

        // Hoppity's Hunt: the timers HUD, its Extra Info (which took in Duplicate Rabbit Values), the Egglocator's line and the tracker.
        section(w, contentX, y, "Hoppity's Hunt (outside the menu)");
        toggle(w, contentX, y, "Hoppity Egg Timers", cfg::isEggHud, cfg::setEggHud, requestRebuild);
        if (cfg.isEggHud() || isSearchScan()) {
            toggle(w, contentX, y, "Egg Extra Info", cfg::isEggExtraInfo, cfg::setEggExtraInfo, null);
            toggle(w, contentX, y, "Hide Outside Hoppity's Hunt", cfg::isHideOutsideHunt, cfg::setHideOutsideHunt, null);
            toggle(w, contentX, y, "Hide While Busy", cfg::isHideWhileBusy, cfg::setHideWhileBusy, null);
        }
        toggle(w, contentX, y, "Egglocator Tracer Line", cfg::isEggLocatorLine, cfg::setEggLocatorLine, null);
        y[0] = BoxStyleRows.add(w, com.killer560.hub.util.BoxStyles.EGG_GUESS, contentX, y[0], BTN_W);
        toggle(w, contentX, y, "Hoppity Tracker", cfg::isEggTracker, cfg::setEggTracker, null);
        opt(w, contentX, y, "Hoppity Call Warning", Opt.HOPPITY_CALL, null);
        opt(w, contentX, y, "Hoppity Shop Highlight", Opt.SHOP_HIGHLIGHT, null);
        opt(w, contentX, y, "Rabbit the Fish Guard", Opt.RABBIT_FISH, null);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Cheat-only settings go at the bottom of the tab under a red header (CLAUDE.md menu placement).
            y[0] += 6;
            w.add(SectionHeaders.row(contentX, y[0], BTN_W, "Cheat", true));
            y[0] += 16;
            toggle(w, contentX, y, "Egg ESP", cfg::isEggEsp, cfg::setEggEsp, null);
            toggle(w, contentX, y, "Hide Found Eggs", cfg::isEggEspHideFound, cfg::setEggEspHideFound, null);
            y[0] = BoxStyleRows.add(w, com.killer560.hub.util.BoxStyles.EGG_ESP, contentX, y[0], BTN_W);
        }
        dependents(w, requestRebuild, "Egg ESP", cfg.isEggEsp(), "Hide Found Eggs");
        dependents(w, requestRebuild, "Highlight Best Upgrade|Highlight Strays", "Slot Highlight Style");
        dependents(w, requestRebuild, "Upgrade Warning", "Warning Sound", "Warn Every");
        dependents(w, requestRebuild, "Barn Full Warning", "Barn Spaces Left", "Barn Warning Only In Hunt");
        dependents(w, requestRebuild, "Stray Timer", "Stray Timer Ding", "Keep Menu Open For Timer");
        return w;
    }

    /** One stats line: left click shows or hides it, right click moves it up. */
    private void statLine(List<AbstractWidget> w, int x, int[] y, CfStats.Line line, Runnable rebuild) {
        ChocolateFactoryConfig cfg = ChocolateFactoryConfig.getInstance();
        w.add(SettingsButtonWidget.builder(onOff(line.label, cfg.isStatShown(line)), btn -> {
            cfg.setStatShown(line, !cfg.isStatShown(line));
            cfg.save();
            rebuild.run();
        }).secondaryPress(btn -> {
            cfg.moveStatUp(line);
            cfg.save();
            rebuild.run();
        }).bounds(x, y[0], BTN_W, 20).build());
        y[0] += 24;
    }

    /** A number picked from {@code values}: left click forward, right click back. */
    private static void choice(List<AbstractWidget> w, int x, int[] y, String name, int current, String unit, int[] values,
                               java.util.function.IntConsumer setter, Runnable rebuild) {
        String text = name + ": " + current + (unit.isEmpty() ? "" : " " + unit);
        w.add(SettingsButtonWidget.cycling(Component.literal(text), (btn, dir) -> {
            int i = 0;
            while (i < values.length - 1 && values[i] < current) {
                i++;
            }
            setter.accept(values[SettingsButtonWidget.step(i, dir, values.length)]);
            ChocolateFactoryConfig.getInstance().save();
            rebuild.run();
        }).bounds(x, y[0], BTN_W, 20).build());
        y[0] += 24;
    }

    private static void button(List<AbstractWidget> w, int x, int[] y, Component text, Runnable press) {
        w.add(SettingsButtonWidget.builder(text, btn -> press.run()).bounds(x, y[0], BTN_W, 20).build());
        y[0] += 24;
    }

    private static void opt(List<AbstractWidget> w, int x, int[] y, String name, Opt o, Runnable rebuild) {
        ChocolateFactoryConfig cfg = ChocolateFactoryConfig.getInstance();
        toggle(w, x, y, name, () -> cfg.is(o), v -> cfg.set(o, v), rebuild);
    }

    /** A plain section label above a group of switches; takes one row of height. */
    private static void section(List<AbstractWidget> w, int x, int[] y, String title) {
        w.add(SectionHeaders.row(x, y[0], BTN_W, title, false));
        y[0] += 16;
    }

    private static void toggle(List<AbstractWidget> w, int x, int[] y, String name, Supplier<Boolean> getter,
                               Consumer<Boolean> setter, Runnable rebuild) {
        w.add(onOffButton(name,
                getter::get, setter, () -> ChocolateFactoryConfig.getInstance().save(), rebuild, x, y[0], BTN_W, 20));
        y[0] += 24;
    }
}
