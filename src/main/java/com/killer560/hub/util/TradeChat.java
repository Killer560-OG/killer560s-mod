package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finished player trades as Hypixel's chat tells them, read once for every feature that wants them: "Trade completed with X!",
 * then at once a " + item" or " - item" line for everything that moved. Any other line, or a second without one, ends them.
 */
public final class TradeChat {

    /** {@code gave} and {@code got} hold the lines as Hypixel words them: "5M coins", "1x Wither Helmet". */
    public record Trade(long atMs, String with, List<String> gave, List<String> got) {
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-tradechat");
    private static final Pattern DONE = Pattern.compile("^Trade completed with (?:\\[[^\\]]+\\] )?(\\w{1,16})!$");
    private static final Pattern MOVED = Pattern.compile("^ ([+-]) (.+)$");
    private static final Pattern COINS = Pattern.compile("^([\\d.,]{1,20})([kKmMbB]?) coins$");

    /** The next chat line can be a minute away, so a trade also ends after this many ticks without one. */
    private static final int END_TICKS = 20;

    private static final List<Supplier<Consumer<Trade>>> LISTENERS = new ArrayList<>();
    /** The trade whose lines are still arriving, and who takes it once they end. */
    private static Trade open;
    private static List<Consumer<Trade>> takers = List.of();
    private static int quietTicks;

    private TradeChat() {
    }

    /**
     * {@code listener} is asked as a trade completes, while the account that made it is still signed in; what it answers takes the
     * trade once its lines have ended. Null: not wanted now.
     */
    public static void listen(Supplier<Consumer<Trade>> listener) {
        if (LISTENERS.isEmpty()) {
            ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
                if (!overlay) {
                    line(ChatObserver.strip(message));
                }
            });
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("Trade chat", client -> {
                if (open != null && ++quietTicks >= END_TICKS) {
                    flush();
                }
            }));
        }
        LISTENERS.add(listener);
    }

    /** {@code plain} is a chat line without its color codes. */
    private static void line(String plain) {
        try {
            quietTicks = 0;
            Matcher moved = open == null ? null : MOVED.matcher(plain);
            if (moved != null && moved.matches()) {
                (moved.group(1).equals("+") ? open.got() : open.gave()).add(moved.group(2).trim());
                return;
            }
            flush();
            Matcher done = plain.contains("Trade completed with ") ? DONE.matcher(plain.trim()) : null;
            if (done != null && done.matches()) {
                List<Consumer<Trade>> wanted = new ArrayList<>();
                for (Supplier<Consumer<Trade>> l : LISTENERS) {
                    Consumer<Trade> taker = l.get();
                    if (taker != null) {
                        wanted.add(taker);
                    }
                }
                if (!wanted.isEmpty()) {
                    takers = wanted;
                    open = new Trade(System.currentTimeMillis(), done.group(1), new ArrayList<>(), new ArrayList<>());
                }
            }
        } catch (RuntimeException e) {
            // A throw on the packet path disconnects.
            LOGGER.error("[TradeChat] line failed", e);
        }
    }

    /** Hands on the trade whose lines are still arriving, if any, as if they had ended. */
    public static void flush() {
        Trade t = open;
        if (t != null) {
            open = null;
            takers.forEach(taker -> taker.accept(t));
        }
    }

    /** The coins of one moved line ("5M coins"), 0 for an item. */
    public static long coins(String line) {
        Matcher m = COINS.matcher(line);
        Long v = m.matches() ? CoinText.parse(m.group(1) + m.group(2), Long.MAX_VALUE) : null;
        return v == null ? 0L : v;
    }

    /** How far {@link #coins(List)} can be off: Hypixel shortens big sums ("1.3M coins"). */
    public static long rounding(List<String> lines) {
        long sum = 0;
        for (String line : lines) {
            Matcher m = COINS.matcher(line);
            if (m.matches() && !m.group(2).isEmpty()) {
                int dot = m.group(1).indexOf('.');
                int decimals = dot < 0 ? 1 : Math.max(1, m.group(1).length() - dot - 1);
                sum += (long) (CoinText.parse("1" + m.group(2), Long.MAX_VALUE) / Math.pow(10, decimals));
            }
        }
        return sum;
    }

    public static long coins(List<String> lines) {
        return lines.stream().mapToLong(TradeChat::coins).sum();
    }

    public static void lineForTest(String raw) {
        line(ChatObserver.stripCodes(raw));
    }
}
