package com.killer560.hub.chocolatefactory;

import com.killer560.hub.chocolatefactory.ChocolateFactoryConfig.Opt;
import com.killer560.hub.chocolatefactory.egg.HoppityCalendar;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SoundChoice;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Chat notices about the factory, and what chat lines say about it while the menu is closed. */
public final class CfAlerts {

    private static final Pattern CRUSHED = Pattern.compile("^BARN FULL! .+ got crushed! \\+([\\d,]+) Chocolate.*");
    private static final Pattern DUPLICATE = Pattern.compile("^DUPLICATE RABBIT! \\+([\\d,]+) Chocolate.*");
    private static final Pattern NEW_RABBIT = Pattern.compile("^NEW RABBIT! .*");
    private static final Pattern EGG = Pattern.compile("^HOPPITY'S HUNT You found a Chocolate .+ Egg.*|^.*Rabbit Hitman.*claimed.*");
    private static final Pattern CALL = Pattern.compile("^✆ Hoppity ✆.*|^\\[NPC] Hoppity: ✆ What's up, .*");
    private static final Pattern CANNOT_BUY = Pattern.compile(
            "^You don't have enough Chocolate!|^You don't have the required items!|^You must collect .* all-time Chocolate!");

    private static long nextCheck;
    private static long lastUpgradeWarning;
    private static long lastReminder;
    private static long lastTowerFull;
    private static int lastCharges = -1;
    private static boolean wasTowerActive;
    private static boolean barnWarned;
    private static boolean shopReminded;
    /** Testkit read-out: notices sent since launch. */
    private static int sent;

    private CfAlerts() {
    }

    public static int sent() {
        return sent;
    }

    static void register() {
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (overlay || !CfOverlay.cfg().active()) {
                return true;
            }
            try {
                return chat(message.getString());
            } catch (RuntimeException e) {
                ChocolateFactoryHelper.LOGGER.error("[ChocolateFactory] chat failed", e);
                return true;
            }
        });
    }

    /** False hides the line. */
    private static boolean chat(String text) {
        if (text.length() > 200) {
            return true;
        }
        if (CfOverlay.cfg().is(Opt.REMINDER) && CfOverlay.cfg().is(Opt.REMINDER_HIDE_CHAT) && CfOverlay.chocolateScreen()
                && CANNOT_BUY.matcher(text).matches()) {
            return false;
        }
        CfData d = CfData.get();
        Matcher m = DUPLICATE.matcher(text);
        if (m.matches()) {
            long amount = CfData.amount(m.group(1));
            earned(d, amount);
            double perSecond = d.perSecond(System.currentTimeMillis());
            if (CfOverlay.cfg().is(Opt.DUPE_TOWER_COLOR) && d.towerActive(System.currentTimeMillis())) {
                later(ModChat.line(CfOverlay.CHAT, ModChat.text("Time Tower duplicate: "),
                        ModChat.colored("+" + CfStats.number(amount) + " Chocolate", 0xFF55FF)));
            }
            if (CfOverlay.cfg().is(Opt.DUPE_TIME) && perSecond > 0) {
                later(ModChat.line(CfOverlay.CHAT, ModChat.good("+" + CfStats.time((long) (amount / perSecond), 2)
                        + " of production")));
            }
            return true;
        }
        m = CRUSHED.matcher(text);
        if (m.matches()) {
            earned(d, CfData.amount(m.group(1)));
        } else if (NEW_RABBIT.matcher(text).matches()) {
            if (d.barn >= 0) {
                d.barn++;
                CfData.changed();
                barnWarned = false;
            }
        } else if (EGG.matcher(text).matches()) {
            CfStrays.eggFound();
        } else if (CfOverlay.cfg().is(Opt.HOPPITY_CALL) && CALL.matcher(text).matches()) {
            Alerts.showTitle("Hoppity is calling", "", 0, 60, 10);
            Alerts.playSound(SoundChoice.PLING.sound(), 1.0f, 1.2f);
        }
        return true;
    }

    private static void earned(CfData d, long amount) {
        if (amount > 0 && d.savedAt > 0) {
            d.chocolate += amount;
            d.thisPrestige += d.thisPrestige < 0 ? 0 : amount;
            d.allTime += d.allTime < 0 ? 0 : amount;
            CfData.changed();
        }
    }

    /** After the line that caused it, not before. */
    private static void later(Component line) {
        Minecraft.getInstance().schedule(() -> ModChat.sendBare(line));
    }

    /** A notice that opens the factory when clicked. */
    private static void notice(String text, boolean sound) {
        sent++;
        later(ModChat.line(CfOverlay.CHAT, ModChat.text(text), ModChat.value(" [Open]"))
                .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand("/chocolatefactory"))));
        if (sound) {
            Alerts.playSound(SoundChoice.PLING.sound(), 1.0f, 1.4f);
        }
    }

    static void bestChanged(long now) {
        lastUpgradeWarning = now;
    }

    public static boolean barnFull(CfData d) {
        return d.barnMax >= 0 && !(d.totalRabbits > 0 && d.barnMax >= d.totalRabbits)
                && d.barnMax - d.barn <= CfOverlay.cfg().barnThreshold();
    }

    static void factoryRead(CfData d, long placeBefore) {
        if (CfOverlay.cfg().is(Opt.LEADERBOARD_CHANGE) && placeBefore > 0 && d.leaderboard > 0 && d.leaderboard != placeBefore) {
            long change = placeBefore - d.leaderboard;
            sent++;
            later(ModChat.line(CfOverlay.CHAT, ModChat.text("Leaderboard #" + CfStats.number(placeBefore) + " -> #"
                    + CfStats.number(d.leaderboard) + " "), change > 0 ? ModChat.good("+" + CfStats.number(change))
                    : ModChat.bad(CfStats.number(change))));
        }
        barnCheck(d, System.currentTimeMillis());
    }

    private static void barnCheck(CfData d, long now) {
        if (!CfOverlay.cfg().is(Opt.BARN_WARNING) || barnWarned || !barnFull(d)
                || CfOverlay.cfg().is(Opt.BARN_HOPPITY_ONLY) && !HoppityCalendar.huntActive(now)) {
            return;
        }
        barnWarned = true;
        notice("Your barn is " + (d.barn >= d.barnMax ? "full" : "almost full") + " (" + d.barn + "/" + d.barnMax
                + " Rabbits). Upgrade it so they don't get crushed!", true);
    }

    /** A new hunt-year visit to Hoppity's shop. */
    static void hoppityShopSeen(CfData d, long now) {
        long year = HoppityCalendar.dayIndex(now) / 372;
        if (d.shopYear != year) {
            d.shopYear = year;
            CfData.changed();
        }
    }

    static void tick(Minecraft client, long now, String title) {
        boolean factory = title.equals(ChocolateFactoryMenu.TITLE);
        CfStrays.tick(factory, now);
        if (now < nextCheck || client.player == null) {
            return;
        }
        nextCheck = now + 1000;
        CfData.save();
        CfData d = CfData.get();
        ChocolateFactoryConfig cfg = CfOverlay.cfg();
        if (cfg.is(Opt.SHOP_HIGHLIGHT) && !shopReminded && d.savedAt > 0 && HoppityCalendar.huntActive(now)
                && d.shopYear != HoppityCalendar.dayIndex(now) / 372) {
            shopReminded = true;
            sent++;
            later(ModChat.line(CfOverlay.CHAT, ModChat.text("Visit Hoppity's Shop: you have not been this year.")));
        }
        if (d.savedAt == 0) {
            return;
        }
        long interval = cfg.warnMinutes() * 60_000L;
        boolean goalSet = cfg.is(Opt.REMINDER) && d.goal > 0;
        if (cfg.is(Opt.UPGRADE_WARNING) && !goalSet && d.bestCost > 0 && d.secondsFor(d.bestCost - d.chocolate, now) == 0
                && now - lastUpgradeWarning >= interval) {
            lastUpgradeWarning = now;
            if (!factory) {
                notice("You have an upgrade available to purchase!", cfg.is(Opt.UPGRADE_SOUND));
            }
        }
        if (goalSet && !CfOverlay.chocolateScreen() && d.secondsFor(d.goal - d.chocolate, now) == 0
                && now - lastReminder >= interval) {
            lastReminder = now;
            notice("You can now purchase " + d.goalName + "!", cfg.is(Opt.UPGRADE_SOUND));
        }
        if (d.towerCharges >= 0) {
            boolean running = d.towerActive(now);
            int charges = d.charges(now);
            if (cfg.is(Opt.TOWER_EXPIRY) && wasTowerActive && !running && charges > 0) {
                notice("Your Time Tower just expired and has " + charges + (charges == 1 ? " charge" : " charges")
                        + " remaining.", true);
            }
            wasTowerActive = running;
            if (cfg.is(Opt.TOWER_FULL) && d.towerMax > 0) {
                if (charges >= d.towerMax && now - lastTowerFull >= (factory ? 30_000 : 300_000)) {
                    lastTowerFull = now;
                    notice("Your Time Tower is full (" + charges + "/" + d.towerMax + "). Use one to avoid wasting charges!", true);
                } else if (lastCharges >= 0 && charges > lastCharges && charges < d.towerMax && !running && !factory) {
                    notice("Your Time Tower has an available charge (" + charges + "/" + d.towerMax + ").", true);
                }
            }
            lastCharges = charges;
        }
        if (!factory) {
            barnCheck(d, now);
        }
    }
}
