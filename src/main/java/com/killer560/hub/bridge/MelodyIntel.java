package com.killer560.hub.bridge;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Melody terminal progress by player name, from Odin users, our relay, the local terminal reading and party-chat
 * progress lines. Client thread only. A finished Melody reads 100%; an entry with no update for {@link #STALE_MS}
 * is dropped, and {@link #clear} drops all on a P3 section change.
 */
public final class MelodyIntel {

    /** No update for this long and an entry is gone. */
    public static final long STALE_MS = 15_000L;
    /** An Odin user closed the terminal: kept this long for the completion line that says it was finished. */
    public static final long CLOSED_GRACE_MS = 2_500L;

    /** @param clayRow     1-4, or -1 unknown (Odin type 1)
     *  @param target      0-4 target column, or -1 (type 2, purple)
     *  @param current     0-4 moving column, or -1 (type 5, lime pane)
     *  @param atMs        the last update
     *  @param done        finished: reads 100%
     *  @param chatPercent percent from a party-chat progress line, or -1
     *  @param closedAtMs  when an Odin "forget" arrived without a completion, or 0 */
    public record Progress(String player, int clayRow, int target, int current, long atMs, boolean done, int chatPercent,
                           long closedAtMs) {
        /** 100 when done; else from the button row; else the chat percent. */
        public int percent() {
            if (done) {
                return 100;
            }
            int fromRow = BridgeTables.melodyPercentForClayRow(clayRow);
            return fromRow >= 0 ? fromRow : chatPercent;
        }

        /** True when the source carries the board itself, not just a chat percent. */
        public boolean hasBoard() {
            return target >= 0 || current >= 0;
        }
    }

    private static final int MAX_PLAYERS = 8;
    private static final Map<String, Progress> BY_PLAYER = new LinkedHashMap<>();

    private MelodyIntel() {
    }

    /** Public so the relay (partydata) and local reading (melody) feed the same store as the Odin path. */
    public static void offer(String player, int type, int slot) {
        String key = player.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        Progress held = BY_PLAYER.get(key);
        if (type == BridgeTables.MELODY_TYPE_REMOVE) {
            // Odin sends this when the terminal closes, finished or not: wait a moment for the completion line.
            if (held != null && !held.done()) {
                BY_PLAYER.put(key, new Progress(held.player(), held.clayRow(), held.target(), held.current(), held.atMs(),
                        false, held.chatPercent(), now));
            }
            return;
        }
        if (type == BridgeTables.MELODY_TYPE_DONE) {
            markDone(player);
            return;
        }
        int clay = held == null ? -1 : held.clayRow();
        int target = held == null ? -1 : held.target();
        int current = held == null ? -1 : held.current();
        switch (type) {
            case BridgeTables.MELODY_TYPE_CLAY -> clay = slot;
            case BridgeTables.MELODY_TYPE_PURPLE -> target = slot;
            case BridgeTables.MELODY_TYPE_PANE -> current = slot;
            default -> {
                return;
            }
        }
        put(key, new Progress(player, clay, target, current, now, false, held == null ? -1 : held.chatPercent(), 0L));
    }

    /** A party-chat progress line from {@code player} (a percent 0-99). A board source, when there is one, still wins. */
    public static void offerChat(String player, int percent) {
        if (percent < 0 || percent > 100) {
            return;
        }
        String key = player.toLowerCase(Locale.ROOT);
        Progress held = BY_PLAYER.get(key);
        long now = System.currentTimeMillis();
        if (held != null && held.done()) {
            return;
        }
        put(key, held == null
                ? new Progress(player, -1, -1, -1, now, false, percent, 0L)
                : new Progress(held.player(), held.clayRow(), held.target(), held.current(), now, false, percent, 0L));
    }

    /** {@code player} finished their Melody: 100% until the section ends or {@link #STALE_MS} passes. */
    public static void markDone(String player) {
        markDone(player, true);
    }

    private static void markDone(String player, boolean note) {
        String key = player.toLowerCase(Locale.ROOT);
        Progress held = BY_PLAYER.get(key);
        long now = System.currentTimeMillis();
        put(key, held == null
                ? new Progress(player, -1, -1, -1, now, true, 100, 0L)
                : new Progress(held.player(), held.clayRow(), held.target(), held.current(), now, true, 100, 0L), note);
    }

    /** "{@code player} activated a terminal!": if they have a live Melody entry, that terminal was the Melody. */
    public static void onTerminalCompleted(String player) {
        Progress held = get(player);
        if (held != null && !held.done() && System.currentTimeMillis() - held.atMs() <= STALE_MS) {
            markDone(held.player(), false); // the terminal line already used this Melody up
        }
    }

    /** Melody evidence for Time Lost To Melody, kept for the whole section; a stronger source is never replaced. */
    public record Had(int stage, int rank, String source) { }

    private static final Map<String, Had> HAD = new LinkedHashMap<>();
    public static final String SRC_OWN = "own menu";
    public static final String SRC_SHARE = "team share";
    public static final String SRC_CHAT = "party chat";

    private static int rankOf(String source) {
        return source.equals(SRC_OWN) ? 3 : source.equals(SRC_SHARE) ? 2 : 1;
    }

    /** {@code player} had a Melody open in the current P3 stage (evidence dated now). */
    public static void noteHad(String player, String source) {
        int stage = com.killer560.hub.fastleap.Floor7Tracker.getStage().number;
        String key = player.toLowerCase(Locale.ROOT);
        Had old = HAD.get(key);
        if (old == null || old.stage() != stage || old.rank() < rankOf(source)) {
            if (HAD.size() >= MAX_PLAYERS * 2) {
                HAD.clear();
            }
            HAD.put(key, new Had(stage, rankOf(source), source));
        }
    }

    /** How we know {@code player} had Melody in {@code stage}, or null when no evidence is dated inside it. */
    public static String hadSource(String player, int stage) {
        Had h = player == null ? null : HAD.get(player.toLowerCase(Locale.ROOT));
        return h != null && h.stage() == stage ? h.source() : null;
    }

    /** A completion line ends that player's Melody: its evidence cannot decide a later completion. */
    public static void forgetHad(String player) {
        if (player != null) {
            HAD.remove(player.toLowerCase(Locale.ROOT));
        }
    }

    private static boolean isSelf(String player) {
        var p = net.minecraft.client.Minecraft.getInstance().player;
        return p != null && p.getGameProfile().name().equalsIgnoreCase(player);
    }

    private static void put(String key, Progress p) {
        put(key, p, true);
    }

    private static void put(String key, Progress p, boolean note) {
        if (note && !isSelf(p.player())) {
            noteHad(p.player(), p.hasBoard() || p.done() || p.chatPercent() < 0 ? SRC_SHARE : SRC_CHAT);
        }
        BY_PLAYER.put(key, p);
        while (BY_PLAYER.size() > MAX_PLAYERS) {
            BY_PLAYER.remove(BY_PLAYER.keySet().iterator().next());
        }
    }

    /** Drops entries with no update for {@link #STALE_MS}, and Odin closes that no completion line followed. */
    public static void expire(long now) {
        Iterator<Progress> it = BY_PLAYER.values().iterator();
        while (it.hasNext()) {
            Progress p = it.next();
            if (now - p.atMs() > STALE_MS || (p.closedAtMs() > 0 && now - p.closedAtMs() > CLOSED_GRACE_MS)) {
                it.remove();
            }
        }
    }

    /** Every entry gone: a new P3 section, the Core opening, a new run. */
    public static void clear() {
        BY_PLAYER.clear();
        HAD.clear();
    }

    public static List<Progress> snapshot() {
        return new ArrayList<>(BY_PLAYER.values());
    }

    /** The known progress for this player name (case-insensitive), or null. */
    public static Progress get(String player) {
        return player == null ? null : BY_PLAYER.get(player.toLowerCase(Locale.ROOT));
    }
}
