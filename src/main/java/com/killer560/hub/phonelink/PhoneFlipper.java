package com.killer560.hub.phonelink;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.ahflip.AhFlipMacro;
import com.killer560.hub.ahflip.AhRelistMacro;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.bazaarflip.BazaarFlipProfitLog;
import com.killer560.hub.fliphub.FlipHubConfig;
import com.killer560.hub.util.ModChat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** The phone's side of the Flipper card. Cheat build only: every caller asks {@link PhoneActions#FLIPPER} first. */
final class PhoneFlipper {

    /** One setting as a number: a switch is 0 or 1, a pick the value of its option. */
    record Setting(String key, String group, String name, String type, long min, long max, String[][] options, LongSupplier get,
                   LongConsumer set, Runnable save) {

        String show(long v) {
            if (type.equals("bool")) return v != 0 ? "ON" : "OFF";
            for (String[] o : options) {
                if (o[0].equals(String.valueOf(v))) return o[1];
            }
            if (key.equals("ah.undercut")) return v / 10 + "." + v % 10 + "%";
            return String.format(Locale.US, "%,d", v);
        }

        /** The value the phone asked for, or null when this setting cannot have it. */
        Long read(JsonElement e) {
            if (e == null || !e.isJsonPrimitive()) return null;
            var p = e.getAsJsonPrimitive();
            if (type.equals("bool")) return p.isBoolean() ? p.getAsBoolean() ? 1L : 0L : null;
            if (!p.isNumber()) return null;
            double d = p.getAsDouble();
            if (d != Math.rint(d) || !(d >= min && d <= max)) return null;
            long v = (long) d;
            if (options.length == 0) return v;
            for (String[] o : options) {
                if (o[0].equals(String.valueOf(v))) return v;
            }
            return null;
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("k", key);
            o.addProperty("group", group);
            o.addProperty("name", name);
            o.addProperty("type", type);
            long v = get.getAsLong();
            if (type.equals("bool")) {
                o.addProperty("v", v != 0);
                return o;
            }
            o.addProperty("v", v);
            if (options.length == 0) {
                o.addProperty("min", min);
                o.addProperty("max", max);
                return o;
            }
            JsonArray list = new JsonArray();
            for (String[] each : options) {
                JsonObject x = new JsonObject();
                x.addProperty("v", Long.parseLong(each[0]));
                x.addProperty("name", each[1]);
                list.add(x);
            }
            o.add("options", list);
            return o;
        }
    }

    private static final String BZ = "Bazaar Flipper", AH = "AH Flipper", BOTH = "Shared";
    private static final long COINS = 1_000_000_000L;
    private static final String[][] NO_OPTIONS = {};

    private PhoneFlipper() {
    }

    /** Built per ask: a profile apply replaces the config objects. */
    static List<Setting> settings() {
        BazaarFlipConfig bz = BazaarFlipConfig.getInstance();
        AhFlipConfig ah = AhFlipConfig.getInstance();
        FlipHubConfig hub = FlipHubConfig.getInstance();
        List<Setting> s = new ArrayList<>();
        s.add(bool("hub.on", BOTH, "Flipper", FlipHubConfig::on, on -> {
            hub.setEnabled(on);
            if (!on) BazaarFlipFeature.requestStop();
        }, hub::save));
        s.add(num("bz.reserve", BOTH, "Reserve % of Purse", "int", 0, 100, bz::getAutopilotReservePercent, v -> bz.setAutopilotReservePercent((int) v), bz::save));
        s.add(bool("hub.holdScoring", BOTH, "Hold Time Scoring", hub::isHoldScoring, hub::setHoldScoring, hub::save));
        s.add(num("hub.minPerDay", BOTH, "Min Profit Per Day", "coins", 0, COINS, hub::getMinProfitPerDay, hub::setMinProfitPerDay, hub::save));
        s.add(pick("hub.maxHold", BOTH, "Max Hold Time", hours(FlipHubConfig.HOLD_HOURS, "Off"), hub::getMaxHoldHours, v -> hub.setMaxHoldHours((int) v), hub::save));
        String[][] shares = new String[(FlipHubConfig.MAX_SHARE - FlipHubConfig.MIN_SHARE) / 5 + 2][];
        shares[0] = new String[]{"0", "Off"};
        for (int i = 1; i < shares.length; i++) {
            int p = FlipHubConfig.MIN_SHARE + (i - 1) * 5;
            shares[i] = new String[]{String.valueOf(p), p + "% Bazaar, " + (100 - p) + "% Auction House"};
        }
        s.add(pick("hub.share", BOTH, "Coin Split", shares, hub::getBazaarShare, v -> hub.setBazaarShare((int) v), hub::save));
        s.add(bool("hub.ahFirst", BOTH, "Auction House First", hub::isAhFirst, hub::setAhFirst, hub::save));

        s.add(bool("bz.on", BZ, "Bazaar Flipper", bz::isEnabledRaw, on -> {
            bz.setEnabled(on);
            if (!on) BazaarFlipFeature.requestStop();
        }, bz::save));
        s.add(num("bz.minProfit", BZ, "Min Profit Per Cycle", "coins", 0, BazaarFlipConfig.MIN_PROFIT_STEPS[BazaarFlipConfig.MIN_PROFIT_STEPS.length - 1],
                bz::getMinProfitPerCycle, bz::setMinProfitPerCycle, bz::save));
        s.add(num("bz.target", BZ, "Target Purse", "coins", 0, BazaarFlipConfig.MAX_TARGET_PURSE, bz::getTargetPurse, bz::setTargetPurse, bz::save));
        String[][] caps = new String[BazaarFlipConfig.MAX_ORDER_CAP + 1][];
        caps[0] = new String[]{"0", "Infinite"};
        for (int i = 1; i < caps.length; i++) {
            caps[i] = new String[]{String.valueOf(i), String.valueOf(i)};
        }
        s.add(pick("bz.maxOrders", BZ, "Max New Orders", caps, () -> bz.isAutopilotMaxOrdersOn() ? bz.getAutopilotMaxOrders() : 0, v -> {
            bz.setAutopilotMaxOrdersOn(v > 0);
            if (v > 0) bz.setAutopilotMaxOrders((int) v);
        }, bz::save));
        s.add(bool("bz.stopAtMax", BZ, "Stop At Max Orders", bz::isStopAtMaxOrders, bz::setStopAtMaxOrders, bz::save));
        s.add(num("bz.speed", BZ, "Menu Speed", "int", BazaarFlipConfig.MIN_SPEED, BazaarFlipConfig.MAX_SPEED, bz::getSpeed, v -> bz.setSpeed((int) v), bz::save));

        s.add(bool("ah.on", AH, "AH Flipper", ah::isFlipperEnabledRaw, ah::setFlipperEnabled, ah::save));
        s.add(num("ah.minPercent", AH, "Min Profit %", "int", 1, AhFlipConfig.MAX_PROFIT_PERCENT, ah::getMinProfitPercent, v -> ah.setMinProfitPercent((int) v), ah::save));
        s.add(num("ah.minProfit", AH, "Min Profit", "coins", 0, COINS, ah::getMinProfit, ah::setMinProfit, ah::save));
        s.add(num("ah.minSell", AH, "Min Sell Price", "coins", 0, COINS, ah::getMinSellPrice, ah::setMinSellPrice, ah::save));
        s.add(num("ah.maxBuy", AH, "Max Buy Price (0 is your purse)", "coins", 0, COINS, ah::getMaxBuyPrice, ah::setMaxBuyPrice, ah::save));
        s.add(num("ah.undercut", AH, "Undercut (10 is 1%)", "int", 0, AhFlipConfig.MAX_UNDERCUT_TENTHS, ah::getUndercutTenths, v -> ah.setUndercutTenths((int) v), ah::save));
        s.add(num("ah.minListings", AH, "Min Listings", "int", 1, AhFlipConfig.MAX_MIN_LISTINGS, ah::getMinListings, v -> ah.setMinListings((int) v), ah::save));
        s.add(num("ah.maxBuys", AH, "Max Buys Per Session (0 is infinite)", "int", 0, AhFlipConfig.MAX_BUYS, ah::getMacroMaxBuys, v -> ah.setMacroMaxBuys((int) v), ah::save));
        s.add(bool("ah.relist", AH, "Auto Relist", ah::isAutoRelist, ah::setAutoRelist, ah::save));
        s.add(pick("ah.relistHours", AH, "Relist Duration", hours(AhFlipConfig.RELIST_HOURS, "Unchanged"), ah::getRelistHours, v -> ah.setRelistHours((int) v), ah::save));
        return s;
    }

    private static Setting bool(String k, String group, String name, BooleanSupplier get, Consumer<Boolean> set, Runnable save) {
        return new Setting(k, group, name, "bool", 0, 1, NO_OPTIONS, () -> get.getAsBoolean() ? 1 : 0, v -> set.accept(v != 0), save);
    }

    private static Setting num(String k, String group, String name, String type, long min, long max, LongSupplier get, LongConsumer set, Runnable save) {
        return new Setting(k, group, name, type, min, max, NO_OPTIONS, get, set, save);
    }

    private static Setting pick(String k, String group, String name, String[][] options, LongSupplier get, LongConsumer set, Runnable save) {
        return new Setting(k, group, name, "pick", 0, Long.parseLong(options[options.length - 1][0]), options, get, set, save);
    }

    private static String[][] hours(int[] steps, String zero) {
        String[][] out = new String[steps.length][];
        for (int i = 0; i < steps.length; i++) {
            int h = steps[i];
            out[i] = new String[]{String.valueOf(h), h == 0 ? zero : h < 48 ? h + (h == 1 ? " Hour" : " Hours") : h / 24 + " Days"};
        }
        return out;
    }

    static Setting setting(String key) {
        for (Setting s : settings()) {
            if (s.key().equals(key)) return s;
        }
        return null;
    }

    static JsonArray settingsJson() {
        JsonArray a = new JsonArray();
        settings().forEach(s -> a.add(s.json()));
        return a;
    }

    static boolean on(boolean bazaar) {
        return bazaar ? BazaarFlipConfig.getInstance().isEnabled() : AhFlipConfig.getInstance().isFlipperEnabled();
    }

    static boolean running(boolean bazaar) { return bazaar ? BazaarFlipFeature.isRunning() : AhFlipMacro.isRunning(); }

    /** The feature's own start with all its checks. @return why not, or null */
    static String start(boolean bazaar) {
        if (running(bazaar)) return "It is already running.";
        if (bazaar) {
            String no = BazaarFlipFeature.start();
            if (no == null) return null;
            ModChat.send("Bazaar Flip", ModChat.bad("Can't start: "), ModChat.text(no));
            return Character.toUpperCase(no.charAt(0)) + no.substring(1);
        }
        AhFlipMacro.toggle();
        return AhFlipMacro.isRunning() ? null : "The AH Flipper did not start.";
    }

    static void stop(boolean bazaar) {
        if (!running(bazaar)) return;
        if (bazaar) BazaarFlipFeature.requestStop();
        else AhFlipMacro.toggle();
    }

    static boolean relistOn() { return AhFlipConfig.getInstance().isRelistActive(); }

    static void relist() { AhRelistMacro.requestNow(); }

    /** Client thread; {@link #profit} adds the session's numbers on the link's thread. */
    static JsonObject state() {
        JsonObject bz = new JsonObject();
        bz.addProperty("on", on(true));
        bz.addProperty("running", running(true));
        bz.addProperty("startedAt", BazaarFlipFeature.startedAt() > 0 ? BazaarFlipFeature.startedAt() : null);
        bz.addProperty("stopped", BazaarFlipFeature.lastStopReason());
        JsonObject ah = new JsonObject();
        ah.addProperty("on", on(false));
        ah.addProperty("running", running(false));
        ah.addProperty("relisting", AhRelistMacro.isRunning());
        JsonObject o = new JsonObject();
        o.add("bazaar", bz);
        o.add("ah", ah);
        return o;
    }

    /** The first read of the profit log is a file. */
    static void profit(JsonObject flip) {
        JsonObject bz = flip.getAsJsonObject("bazaar");
        if (bz.get("startedAt").isJsonNull()) return;
        long since = bz.get("startedAt").getAsLong();
        int n = 0;
        double net = 0;
        for (BazaarFlipProfitLog.Cycle c : BazaarFlipProfitLog.cycles(null)) {
            if (c.atMs() >= since) {
                n++;
                net += c.net();
            }
        }
        bz.addProperty("cycles", n);
        bz.addProperty("profit", Math.round(net));
    }
}
