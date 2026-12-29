package com.killer560.hub.bazaarflip;

import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;

import com.google.gson.JsonObject;
import com.killer560.hub.gui.profit.ProfitScope;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Hypixel's daily cap on coins earned by selling to NPCs (resets 00:00 UTC). Hypixel does not show how much is used, so
 * every "You sold &lt;item&gt; x&lt;n&gt; for &lt;coins&gt; Coins!" line adds to today's total for the account (all
 * profiles together), saved across restarts. Sales from another client are not seen, so the count can be low; then
 * {@link #LIMIT_LINE} is what stops it.
 */
public final class BazaarFlipNpcLimit {

    private static final Logger LOGGER = ModLog.get("killer560smod-bazaarflip");

    /** Coins a player can earn from NPC sales per UTC day. */
    public static final double DAILY_LIMIT = 500_000_000.0;

    /** "You sold Hard Stone x64 for 128 Coins!" with bounded name, count and coins. */
    public static final Pattern SOLD_LINE =
            Pattern.compile("^You sold (.{1,64}) x([\\d,]{1,7}) for ([\\d,]{1,15}(?:\\.\\d{1,2})?) Coins?!$");

    /** Hypixel's answer to a sale that would pass the cap: that stack stays with the player and the shop closes. */
    public static final Pattern LIMIT_LINE =
            Pattern.compile("^You(?:'ve| have) reached the daily limit of coins you may earn from NPC shops[.!]?$");

    private static String day = "";
    private static String account = "";
    private static double soldToday = 0;
    /** Other instances' sales today. Kept apart: adding them to soldToday would count them again on the next merge. */
    private static double others = 0;
    private static boolean loaded = false;

    static {
        // The in-game account switcher: the next read takes up the new account's own count.
        SharedRecords.onAccountChange(() -> {
            synchronized (BazaarFlipNpcLimit.class) {
                loaded = false;
            }
            prefetch();
        });
    }

    private BazaarFlipNpcLimit() {
    }

    private static String today() {
        return LocalDate.now(ZoneOffset.UTC).toString();
    }

    private static synchronized void roll() {
        if (!loaded) {
            adopt(SharedRecords.load(SharedRecords.file(RecordCatalog.NPC_SOLD)));
        }
        String now = today();
        String acc = ProfitScope.currentAccountKey();
        if (!now.equals(day) || !acc.equals(account)) {
            // Yesterday's count, or an old file folded in that held another account's.
            day = now;
            account = acc;
            soldToday = 0;
            others = 0;
            save();
        }
    }

    /** Coins counted from NPC sales today (UTC), this account. */
    public static synchronized double soldToday() {
        roll();
        return soldToday + others;
    }

    /** Coins the NPCs will still pay today, by this count. */
    public static synchronized double remaining() {
        return Math.max(0, DAILY_LIMIT - soldToday());
    }

    /** A "You sold" line: its coins count toward today. */
    public static synchronized void onSold(double coins) {
        roll();
        soldToday += Math.max(0, coins);
        save();
    }

    /** Today's count ({@link #soldToday()}, others included) is at least {@code coins}: what a finished sale proves by the
     *  units that left the inventory. Only the excess is this game's own; the others are already on disk. */
    public static synchronized void atLeast(double coins) {
        roll();
        double total = soldToday + others;
        if (coins > total) {
            soldToday += coins - total;
            save();
        }
    }

    /** Hypixel said the limit is reached: nothing more today, whatever the count says. */
    public static synchronized void markReached() {
        roll();
        soldToday = Math.max(soldToday, DAILY_LIMIT);
        save();
    }

    /** "5h 12m" until 00:00 UTC, when the cap resets. */
    public static String resetsIn() {
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        ZonedDateTime next = now.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC);
        Duration d = Duration.between(now, next);
        return String.format(Locale.US, "%dh %dm", d.toHours(), d.toMinutesPart());
    }

    /** Testkit: pretend {@code coins} were sold today on this account. */
    public static synchronized void setSoldTodayForTest(double coins) {
        if (!BazaarFlipScanner.testHooksAllowed()) {
            LOGGER.warn("[BazaarFlip] Ignored a test NPC-sale count outside a test harness");
            return;
        }
        roll();
        soldToday = Math.max(0, coins);
        others = 0;
        save();
    }

    /** Reads today's count off the client thread at world join. */
    public static void prefetch() {
        if (!loaded) {
            SharedRecords.prefetch(RecordCatalog.NPC_SOLD, o -> {
                synchronized (BazaarFlipNpcLimit.class) {
                    if (!loaded) {
                        adopt(o);
                    }
                }
            });
        }
    }

    private static void adopt(JsonObject o) {
        loaded = true;
        try {
            day = o.has("day") ? o.get("day").getAsString() : "";
            account = o.has("account") ? o.get("account").getAsString() : "";
            others = 0;
            soldToday = o.has("soldCoins") ? Math.max(0, o.get("soldCoins").getAsDouble()) : 0;
        } catch (Exception e) {
            LOGGER.warn("[BazaarFlip] Couldn't read the NPC sale count - counting today's NPC sales from 0", e);
        }
    }

    /** The merge with the shared file (an OS lock, up to 10 s) runs on the shared writer, never on the chat/tick thread. */
    private static void save() {
        String d = day;
        String acc = account;
        double sold = soldToday;
        com.killer560.hub.shared.SharedFile target = SharedRecords.file(RecordCatalog.NPC_SOLD);
        com.killer560.hub.shared.SharedWriter.submit(() -> {
            try {
                JsonObject o = new JsonObject();
                o.addProperty("day", d);
                o.addProperty("account", acc);
                o.addProperty("soldCoins", sold);
                JsonObject merged = SharedRecords.save(target, o);
                // Another instance's sales today count here too.
                synchronized (BazaarFlipNpcLimit.class) {
                    if (d.equals(day) && acc.equals(account) && d.equals(str(merged, "day")) && acc.equals(str(merged, "account")) && merged.has("soldCoins")) {
                        others = Math.max(0, merged.get("soldCoins").getAsDouble() - sold);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[BazaarFlip] Couldn't save the NPC sale count", e);
            }
        });
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
