package com.killer560.hub.joinerstats;

import com.killer560.hub.autokick.AutoKickConfig;
import com.killer560.hub.autokick.AutoKickFeature;
import com.killer560.hub.blacklist.PlayerBlacklist;
import com.killer560.hub.dungeonqueue.PvJoinLink;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.partyfinder.DungeonClass;
import com.killer560.hub.partyfinder.PartyFinderStatsApi;
import com.killer560.hub.partyfinder.PartyFinderStatsApi.PlayerStats;
import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.runsummary.RunHistoryStore;
import com.killer560.hub.teamledger.TeammateLedger;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Joiner Stats: one chat line for each player who joins the dungeon party, with their class and Catacombs level, secrets
 * per run, best time on the queued floor and your saved runs with them. The numbers are {@link PartyFinderStatsApi}'s,
 * cached and looked up off the client thread; a lookup that brings none reads "no stats".
 */
public final class JoinerStats {

    private static final Logger LOGGER = ModLog.get("killer560smod-joinerstats");

    public static final IslandConfig CFG = IslandConfig.of("dungeon", "joinerstats").flag("kickButton", false);

    /** The longest a line waits: for any numbers, and for a refresh when older numbers are there. */
    private static final long WAIT_MS = 10_000;
    private static final long REFRESH_WAIT_MS = 3_000;
    /** The lookup is asked for again this often, because a world change drops the open ones. */
    private static final long ASK_MS = 1_000;

    /** {@code runs}: {"3 runs with you", the details}, or null when no saved run has them. */
    private record Waiting(PvJoinLink.Joiner who, long since, CompletableFuture<String[]> runs) {
    }

    /** Joiners whose line is not out yet, by name in lower case. */
    private static final Map<String, Waiting> waiting = new LinkedHashMap<>();
    private static long askedMs;

    private JoinerStats() {
    }

    static void register() {
        ChatObserver.subscribe(JoinerStats::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("JoinerStats", client -> tick()));
    }

    private static void onChat(Component message) {
        try {
            if (!CFG.isEnabled()) return;
            String plain = ChatObserver.strip(message);
            PvJoinLink.Joiner who = plain == null ? null : PvJoinLink.joiner(plain.trim());
            if (who == null) return;
            UUID id = PlayerNames.uuidFor(who.name());
            waiting.put(who.name().toLowerCase(Locale.ROOT), new Waiting(who, System.currentTimeMillis(),
                    CompletableFuture.supplyAsync(() -> runsWith(who.name(), id))));
            askedMs = 0;
        } catch (RuntimeException e) {
            LOGGER.warn("[JoinerStats] line failed", e);
        }
    }

    private static String[] runsWith(String name, UUID id) {
        if (!Modules.installed("teamledger")) return null;
        TeammateLedger.Summary s = TeammateLedger.summarize(RunHistoryStore.runs(), name, id == null ? null : id.toString());
        return s.runs() == 0 ? null
                : new String[]{s.runs() + (s.runs() == 1 ? " run" : " runs") + " with you", TeammateLedger.describe(s)};
    }

    private static void tick() {
        if (waiting.isEmpty()) return;
        if (!CFG.isEnabled()) {
            waiting.clear();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - askedMs >= ASK_MS) {
            askedMs = now;
            waiting.values().forEach(w -> PartyFinderStatsApi.requestHot(List.of(w.who().name())));
        }
        waiting.values().removeIf(w -> printed(w, now));
    }

    /** Prints a joiner's line once its numbers are in or are not coming; false while it should wait. */
    private static boolean printed(Waiting w, long now) {
        String name = w.who().name();
        PlayerStats stats = PartyFinderStatsApi.get(name);
        boolean settled = PartyFinderStatsApi.hasFreshAnswer(name) || PartyFinderStatsApi.hasFailed(name);
        if (!(settled && w.runs().isDone()) && now - w.since() < (stats == null ? WAIT_MS : REFRESH_WAIT_MS)) return false;
        MutableComponent line = line(w.who(), stats, w.runs().isCompletedExceptionally() ? null : w.runs().getNow(null));
        LOGGER.info("[JoinerStats] {}", line.getString());
        ModChat.sendBare(line);
        return true;
    }

    private static MutableComponent line(PvJoinLink.Joiner who, PlayerStats stats, String[] runs) {
        MutableComponent line = Component.empty().append(ModChat.value(">> " + who.name()));
        if (who.role() != null) {
            line.append(ModChat.text(" " + who.role() + " "
                    + PartyFinderStatsApi.classLevel(who.level(), DungeonClass.from(who.role()), stats)));
        }
        if (stats == null) {
            part(line, ModChat.dim("no stats"));
        } else {
            part(line, ModChat.text("Cata ").append(ModChat.value(String.valueOf((int) stats.level()))));
            part(line, ModChat.value(String.format(Locale.US, "%.1f", stats.averageSecrets())).append(ModChat.text(" secrets/run")));
            if (Modules.installed("autokick")) {
                AutoKickConfig.Floor floor = AutoKickFeature.queueFloor();
                if (floor != null) {
                    String[] best = PartyFinderStatsApi.bestClear(stats, floor.master(), floor.number());
                    part(line, best[0] == null ? ModChat.bad("no " + floor.name() + " PB")
                            : ModChat.text(floor.name() + " ").append(ModChat.value(best[0]))
                                    .append(ModChat.text(PartyFinderStatsApi.ANY.equals(best[1]) ? " (no S)" : " " + best[1])));
                }
            }
        }
        if (runs != null) {
            part(line, ModChat.text(runs[0]).withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(Component.literal(runs[1])))));
        }
        // Off, /pv is not our command, and clicking it would only ask whether to send it to the server.
        if (Modules.installed("profileviewer") && com.killer560.hub.profileviewer.ProfileViewerConfig.getInstance().isEnabled()) button(line, "[PV]", "/pv " + who.name());
        if (CFG.on("kickButton") && !PartyTracker.knownNotLeader()) button(line, "[Kick]", "/p kick " + who.name());
        if (Modules.installed("blacklist") && PlayerBlacklist.CFG.isEnabled() && PlayerBlacklist.find(who.name()) == null) {
            button(line, "[Blacklist]", "/blacklist add " + who.name());
        }
        return line;
    }

    private static void part(MutableComponent line, Component part) {
        line.append(ModChat.dim(" | ")).append(part);
    }

    private static void button(MutableComponent line, String label, String command) {
        line.append(" ").append(ModChat.runs(ModChat.value(label), command));
    }
}
