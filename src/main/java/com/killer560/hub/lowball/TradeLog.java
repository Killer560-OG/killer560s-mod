package com.killer560.hub.lowball;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.ahflip.AhFlipPricing;
import com.killer560.hub.chestvalue.TradeTotal;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.TradeChat;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trade Log: each finished player trade ("Trade completed with X!" and the " + item" / " - item" lines after it) is kept
 * with what moved and what each side was worth in the trade window when it closed, in the shared record store.
 * {@code /tradelog} lists the newest and the profit. The file is read and written on the shared writer thread only.
 *
 * <p>A bought item's later Auction House sale ("You collected N coins from selling ITEM ...") is written onto its trade, so
 * the list shows the real profit of the flip. A sale is taken only when exactly one logged trade still holds that item
 * unsold as a single item; any other sale is kept as unmatched, never assigned by a guess.
 */
public final class TradeLog {

    public static final String FEATURE = "Trade Log";
    /** "You collected 2,762,100 coins from selling Wither Helmet to [VIP] Name in an auction!": a sold auction paid out its
     *  price less the collection tax. An item's own name may hold " to ". Anchored, bounded. */
    private static final Pattern COLLECTED = Pattern.compile(
            "^You collected ([\\d,]{1,15}) coins from selling (.{1,80}) to (?:\\[[^\\]]{1,12}] )?\\w{1,16} in an auction!$");
    /** A trade window that closed further from the chat line than this belongs to another trade. */
    private static final long WINDOW_MS = 5000;
    private static final int SHOWN = 8;
    private static final long DAY_MS = 86_400_000L;

    private static JsonObject root; // writer thread only
    private static SharedFile file; // the account's file root was read from; writer thread only

    private TradeLog() {
    }

    public static void register() {
        TradeTotal.keepClosed(() -> LowballConfig.getInstance().isTradeLog());
        TradeChat.listen(() -> {
            if (!LowballConfig.getInstance().isTradeLog()) {
                return null;
            }
            SharedFile log = log(); // of the account that made the trade
            return t -> finished(log, t);
        });
        ChatObserver.subscribe(message -> onSale(ChatObserver.strip(message)));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("tradelog")
                        .executes(c -> {
                            show();
                            return 1;
                        })
                        .then(ClientCommands.literal("clear").executes(c -> {
                            update(log(), r -> {
                                r.add("trades", new JsonArray());
                                r.remove("unmatched");
                            }, () -> ModChat.send(FEATURE, ModChat.text("Cleared.")));
                            return 1;
                        }))));
    }

    /** An auction that paid out, looked up among the logged trades. */
    private static void onSale(String line) {
        if (!line.contains("You collected ") || !LowballConfig.getInstance().isTradeLog()) {
            return;
        }
        Matcher sale = COLLECTED.matcher(line.trim());
        if (sale.matches()) {
            TradeChat.flush(); // a trade whose lines are still arriving is logged before its item's sale
            sold(sale.group(2), Long.parseLong(sale.group(1).replace(",", "")));
        }
    }

    private static long chatCoins(JsonArray moved) {
        long sum = 0;
        for (JsonElement e : moved) {
            sum += TradeChat.coins(e.getAsString());
        }
        return sum;
    }

    /**
     * An auction paid out {@code coins} for {@code item}: stamps the one logged trade that still holds that item unsold.
     * With no such trade, or with two, nothing is picked and the sale is kept as unmatched.
     */
    private static void sold(String item, long coins) {
        long at = System.currentTimeMillis();
        String want = "1x " + item;
        boolean say = LowballConfig.getInstance().isTradeSummary();
        update(log(), r -> {
            JsonObject owner = null;
            int slot = -1, holders = 0;
            for (JsonElement e : trades(r)) {
                JsonObject t = e.getAsJsonObject();
                JsonArray got = t.getAsJsonArray("got");
                for (int i = 0; got != null && i < got.size(); i++) {
                    if (got.get(i).getAsString().equals(want) && soldFor(t, i) == 0) {
                        holders++;
                        owner = t;
                        slot = i;
                        break;
                    }
                }
            }
            if (holders != 1) {
                JsonObject u = new JsonObject();
                u.addProperty("t", at);
                u.addProperty("item", item);
                u.addProperty("for", coins);
                u.addProperty("holders", holders);
                list(r, "unmatched").add(u);
                return;
            }
            map(owner, "soldFor").addProperty(Integer.toString(slot), coins);
            map(owner, "soldAt").addProperty(Integer.toString(slot), at);
            if (say) {
                long[] s = sales(owner);
                ModChat.send(FEATURE, ModChat.text(item + " (" + owner.get("with").getAsString() + "): "), flipText(s, realProfit(owner, s)));
            }
        }, null);
    }

    /** What the auction of got item {@code i} of trade {@code t} paid out, 0 while it is unsold. */
    private static long soldFor(JsonObject t, int i) {
        JsonElement by = t.get("soldFor");
        JsonElement v = by != null && by.isJsonObject() ? by.getAsJsonObject().get(Integer.toString(i)) : null;
        return v == null ? 0 : v.getAsLong();
    }

    /** {items got, items sold, their sale prices, what those put in the purse after the AH fees} of trade {@code t}; coins are not items. */
    private static long[] sales(JsonObject t) {
        long[] s = new long[4];
        JsonArray got = t.getAsJsonArray("got");
        for (int i = 0; got != null && i < got.size(); i++) {
            if (TradeChat.coins(got.get(i).getAsString()) > 0) {
                continue;
            }
            s[0]++;
            long paid = soldFor(t, i);
            if (paid > 0) {
                long price = AhFlipPricing.priceOfCollected(paid);
                s[1]++;
                s[2] += price;
                s[3] += AhFlipPricing.netOfSale(price);
            }
        }
        return s;
    }

    /** The real profit of a finished flip: every item sold and the cost known from the trade window; else null. */
    private static Long realProfit(JsonObject t, long[] s) {
        if (s[1] == 0 || s[1] < s[0] || !t.get("priced").getAsBoolean()) {
            return null;
        }
        long coins = t.has("gotCoins") ? t.get("gotCoins").getAsLong() : chatCoins(t.getAsJsonArray("got"));
        return s[3] + coins - t.get("gaveValue").getAsLong();
    }

    private static Component flipText(long[] s, Long real) {
        if (s[1] < s[0]) {
            return ModChat.dim(s[1] + " of " + s[0] + " items sold so far for ").append(ModChat.value(LowballCalc.coins(s[2])));
        }
        return ModChat.dim("sold for ").append(ModChat.value(LowballCalc.coins(s[2]))).append(ModChat.dim(", fees "))
                .append(ModChat.value(LowballCalc.coins(s[2] - s[3]))).append(ModChat.dim(", real profit "))
                .append(real != null ? LowballCalc.signed(real) : ModChat.dim("not known (the trade window was not seen)"));
    }

    private static void finished(SharedFile log, TradeChat.Trade p) {
        TradeTotal.Closed window = TradeTotal.lastClosed();
        boolean priced = window != null && Math.abs(p.atMs() - window.atMs()) <= WINDOW_MS;
        JsonArray gaveLines = array(p.gave()), gotLines = array(p.got());
        long gave = priced ? Math.round(window.result().mine().total()) : chatCoins(gaveLines);
        long got = priced ? Math.round(window.result().theirs().total()) : chatCoins(gotLines);
        JsonObject e = new JsonObject();
        e.addProperty("t", p.atMs());
        e.addProperty("with", p.with());
        e.add("gave", gaveLines);
        e.add("got", gotLines);
        e.addProperty("gaveValue", gave);
        e.addProperty("gotValue", got);
        e.addProperty("gotCoins", priced ? window.result().theirs().coins() : chatCoins(gotLines));
        e.addProperty("priced", priced);
        update(log, r -> trades(r).add(e), null);
        if (LowballConfig.getInstance().isTradeSummary()) {
            ModChat.send(FEATURE, ModChat.text(p.with() + ": gave "), ModChat.value(LowballCalc.coins(gave)), ModChat.text(", got "),
                    ModChat.value(LowballCalc.coins(got)), ModChat.text(", profit "), LowballCalc.signed(got - gave),
                    ModChat.dim(priced ? "" : " (coins only: the trade window was not seen)"));
        }
    }

    private static JsonArray array(List<String> list) {
        JsonArray a = new JsonArray();
        list.forEach(a::add);
        return a;
    }

    private static JsonArray trades(JsonObject r) {
        return list(r, "trades");
    }

    private static JsonArray list(JsonObject r, String key) {
        if (!r.has(key) || !r.get(key).isJsonArray()) {
            r.add(key, new JsonArray());
        }
        return r.getAsJsonArray(key);
    }

    private static JsonObject map(JsonObject t, String key) {
        if (!t.has(key) || !t.get(key).isJsonObject()) {
            t.add(key, new JsonObject());
        }
        return t.getAsJsonObject(key);
    }

    /** The signed-in account's log. */
    private static SharedFile log() {
        return SharedRecords.file(RecordCatalog.TRADE_LOG);
    }

    /** Runs {@code change} over {@code target} on the writer thread, then saves (merging with the disk). */
    private static void update(SharedFile target, Consumer<JsonObject> change, Runnable done) {
        SharedWriter.submit(() -> {
            if (root == null || file != target) {
                root = SharedRecords.load(target);
                file = target;
            }
            if (change != null) {
                change.accept(root);
                // Read back so another game's adopted entries are in the merge base: its /tradelog clear then sticks.
                root = SharedRecords.saveAndReload(target, root.deepCopy());
            }
            if (done != null) {
                done.run();
            }
        });
    }

    private static void show() {
        TradeChat.flush();
        update(log(), null, () -> {
            JsonArray all = trades(root);
            long now = System.currentTimeMillis(), day = 0, total = 0, flips = 0, real = 0;
            for (int i = 0; i < all.size(); i++) {
                JsonObject t = all.get(i).getAsJsonObject();
                long profit = t.get("gotValue").getAsLong() - t.get("gaveValue").getAsLong();
                total += profit;
                if (now - t.get("t").getAsLong() < DAY_MS) {
                    day += profit;
                }
                if (i >= all.size() - SHOWN) {
                    ModChat.send(FEATURE, ModChat.text(t.get("with").getAsString() + ": "), ModChat.dim(join(t, "gave") + " -> "
                            + join(t, "got") + "  "), LowballCalc.signed(profit));
                }
                long[] s = sales(t);
                Long won = realProfit(t, s);
                if (won != null) {
                    flips++;
                    real += won;
                }
                if (s[1] > 0 && i >= all.size() - SHOWN) {
                    ModChat.send(FEATURE, ModChat.dim("  flip: "), flipText(s, won));
                }
            }
            ModChat.send(FEATURE, ModChat.text(all.size() + " trades, profit last 24 h "), LowballCalc.signed(day),
                    ModChat.text(", all "), LowballCalc.signed(total));
            if (flips > 0) {
                ModChat.send(FEATURE, ModChat.text(flips + " flips sold on the Auction House, real profit "), LowballCalc.signed(real));
            }
            JsonArray lost = root.has("unmatched") ? list(root, "unmatched") : null;
            if (lost != null && !lost.isEmpty()) {
                JsonObject u = lost.get(lost.size() - 1).getAsJsonObject();
                int holders = u.get("holders").getAsInt();
                ModChat.send(FEATURE, ModChat.text(lost.size() + " auction sales unmatched, newest "), ModChat.value(u.get("item").getAsString()),
                        ModChat.text(" for "), ModChat.value(LowballCalc.coins(u.get("for").getAsLong())),
                        ModChat.dim(holders == 0 ? " (no logged trade holds one)" : " (" + holders + " logged trades hold one)"));
            }
        });
    }

    private static String join(JsonObject t, String key) {
        JsonArray a = t.getAsJsonArray(key);
        if (a == null || a.isEmpty()) {
            return "nothing";
        }
        StringBuilder sb = new StringBuilder(a.get(0).getAsString());
        for (int i = 1; i < a.size(); i++) {
            sb.append(", ").append(a.get(i).getAsString());
        }
        return sb.toString();
    }

    // Testkit hooks.
    public static void messageForTest(String raw) {
        TradeChat.lineForTest(raw);
        onSale(ChatObserver.stripCodes(raw));
    }

    /** What a second without a line does: ends the open trade's lines. */
    public static void endLinesForTest() {
        TradeChat.flush();
    }

    /** The saved trades, read back through the writer thread. */
    public static JsonArray tradesForTest() throws Exception {
        return savedForTest("trades");
    }

    public static JsonArray unmatchedForTest() throws Exception {
        return savedForTest("unmatched");
    }

    private static JsonArray savedForTest(String key) throws Exception {
        java.util.concurrent.CompletableFuture<JsonArray> f = new java.util.concurrent.CompletableFuture<>();
        update(log(), null, () -> f.complete(list(root, key).deepCopy()));
        return f.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }
}
