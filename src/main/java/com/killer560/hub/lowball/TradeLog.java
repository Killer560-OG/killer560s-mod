package com.killer560.hub.lowball;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.killer560.hub.chestvalue.TradeTotal;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trade Log: each finished player trade ("Trade completed with X!" and the " + item" / " - item" lines after it) is kept
 * with what moved and what each side was worth in the trade window when it closed, in the shared record store.
 * {@code /tradelog} lists the newest and the profit. The file is read and written on the shared writer thread only.
 */
public final class TradeLog {

    public static final String FEATURE = "Trade Log";
    private static final Logger LOGGER = ModLog.get("killer560smod-tradelog");
    private static final Pattern DONE = Pattern.compile("^Trade completed with (?:\\[[^\\]]+\\] )?(\\w{1,16})!$");
    private static final Pattern MOVED = Pattern.compile("^ ([+-]) (.+)$");
    private static final Pattern COINS = Pattern.compile("^([\\d.,]+[kKmMbB]?) coins$");
    /** A trade window that closed further from the chat line than this belongs to another trade. */
    private static final long WINDOW_MS = 5000;
    private static final int SHOWN = 8;
    private static final long DAY_MS = 86_400_000L;

    private static final class Pending {
        final long at = System.currentTimeMillis();
        final String with;
        final List<String> gave = new ArrayList<>(), got = new ArrayList<>();

        Pending(String with) {
            this.with = with;
        }
    }

    private static Pending pending;
    private static JsonObject root; // writer thread only

    private TradeLog() {
    }

    public static void register() {
        TradeTotal.keepClosed(() -> LowballConfig.getInstance().isTradeLog());
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (pending != null || !overlay) {
                safeOnMessage(overlay ? null : message.getString());
            }
        });
        SharedRecords.onAccountChange(() -> SharedWriter.submit(() -> root = null));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("tradelog")
                        .executes(c -> {
                            show();
                            return 1;
                        })
                        .then(ClientCommands.literal("clear").executes(c -> {
                            update(r -> r.add("trades", new JsonArray()), () -> ModChat.send(FEATURE, ModChat.text("Cleared.")));
                            return 1;
                        }))));
    }

    /** A throw on the packet path disconnects, so none may escape. */
    private static void safeOnMessage(String raw) {
        try {
            onMessage(raw);
        } catch (RuntimeException e) {
            LOGGER.error("[TradeLog] message failed", e);
        }
    }

    /** {@code raw} is a chat line, or null for anything that only ends the open trade's lines (the action bar). */
    static void onMessage(String raw) {
        if (pending == null && !LowballConfig.getInstance().isTradeLog()) {
            return;
        }
        String text = raw == null ? null : ChatFormatting.stripFormatting(raw);
        if (pending != null && text != null) {
            Matcher m = MOVED.matcher(text);
            if (m.matches()) {
                (m.group(1).equals("+") ? pending.got : pending.gave).add(m.group(2).trim());
                return;
            }
        }
        flush();
        if (text == null || !LowballConfig.getInstance().isTradeLog()) {
            return;
        }
        Matcher done = DONE.matcher(text.trim());
        if (done.matches()) {
            pending = new Pending(done.group(1));
        }
    }

    private static long chatCoins(List<String> moved) {
        long sum = 0;
        for (String s : moved) {
            Matcher m = COINS.matcher(s);
            if (m.matches()) {
                sum += TradeTotal.parseCoins(s);
            }
        }
        return sum;
    }

    private static void flush() {
        Pending p = pending;
        if (p == null) {
            return;
        }
        pending = null;
        TradeTotal.Closed window = TradeTotal.lastClosed();
        boolean priced = window != null && Math.abs(p.at - window.atMs()) <= WINDOW_MS;
        long gave = priced ? Math.round(window.result().mine().total()) : chatCoins(p.gave);
        long got = priced ? Math.round(window.result().theirs().total()) : chatCoins(p.got);
        JsonObject e = new JsonObject();
        e.addProperty("t", p.at);
        e.addProperty("with", p.with);
        e.add("gave", array(p.gave));
        e.add("got", array(p.got));
        e.addProperty("gaveValue", gave);
        e.addProperty("gotValue", got);
        e.addProperty("priced", priced);
        update(r -> trades(r).add(e), null);
        if (LowballConfig.getInstance().isTradeSummary()) {
            ModChat.send(FEATURE, ModChat.text(p.with + ": gave "), ModChat.value(LowballCalc.coins(gave)), ModChat.text(", got "),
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
        if (!r.has("trades") || !r.get("trades").isJsonArray()) {
            r.add("trades", new JsonArray());
        }
        return r.getAsJsonArray("trades");
    }

    /** Runs {@code change} over the loaded file on the writer thread, then saves (merging with the disk). */
    private static void update(Consumer<JsonObject> change, Runnable done) {
        SharedWriter.submit(() -> {
            var file = SharedRecords.file(RecordCatalog.TRADE_LOG);
            if (root == null) {
                root = SharedRecords.load(file);
            }
            if (change != null) {
                change.accept(root);
                // Read back so another game's adopted entries are in the merge base: its /tradelog clear then sticks.
                root = SharedRecords.saveAndReload(file, root.deepCopy());
            }
            if (done != null) {
                done.run();
            }
        });
    }

    private static void show() {
        flush();
        update(null, () -> {
            JsonArray all = trades(root);
            long now = System.currentTimeMillis(), day = 0, total = 0;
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
            }
            ModChat.send(FEATURE, ModChat.text(all.size() + " trades, profit last 24 h "), LowballCalc.signed(day),
                    ModChat.text(", all "), LowballCalc.signed(total));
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
        onMessage(raw);
    }

    /** What the action bar does: ends the open trade's lines. */
    public static void endLinesForTest() {
        onMessage(null);
    }

    /** The saved trades, read back through the writer thread. */
    public static JsonArray tradesForTest() throws Exception {
        java.util.concurrent.CompletableFuture<JsonArray> f = new java.util.concurrent.CompletableFuture<>();
        update(null, () -> f.complete(trades(root).deepCopy()));
        return f.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }
}
