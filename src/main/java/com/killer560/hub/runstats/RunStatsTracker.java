package com.killer560.hub.runstats;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.interop.InteropConfig;
import com.killer560.hub.interop.PartyInteropState;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.RunStatsBridge;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.SbProfile;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects the per-player numbers for one dungeon run. The end-of-run chat block has no per-player stats; the client only
 * sees the tab list, the death messages and the dungeon map item.
 *
 * <ul>
 * <li><b>Rooms cleared</b> - derived: a room that turns green on the map is credited to whoever stands in it
 *     ({@link RunStatsBridge}). One player inside is a certain ("solo") clear, several a "stacked" one counted as
 *     possible for each, printed as a range like {@code 4-7}. Rooms cleared off the map's discovered set or after the
 *     clearer walked out are missed.
 * <li><b>Secrets</b> - the Stats block's "Secrets Found: N" is the viewer's own count (exact); everyone else is the delta
 *     of the lifetime secret count between run start and end, shown only once it adds up to the tab list's team total
 *     (see {@link SecretRun}). Off by default because it hits the network. A teammate whose own copy of the mod shared
 *     their count over Party Interop's relay feed is exact without it.
 * <li><b>Deaths</b> - straight from the run's "{@code ☠}" chat lines.
 * </ul>
 */
public final class RunStatsTracker {

    private static final Logger LOGGER = ModLog.get("killer560smod-runstats");

    /** The reference {@code DungeonListener.deathRegex}. */
    private static final Pattern DEATH = Pattern.compile(
            "^\\s*☠ (?:You were|(\\w{1,16})) (.+?)(?: and became a ghost)?\\.$");

    /** Certain clears (alone in the room) and possible clears (stacked), by lower-case name. */
    private static final Map<String, Set<String>> SOLO_ROOMS = new LinkedHashMap<>();
    private static final Map<String, Set<String>> STACKED_ROOMS = new LinkedHashMap<>();
    private static final Map<String, List<String>> DEATHS = new LinkedHashMap<>();
    private static final Map<String, String> DISPLAY_NAMES = new LinkedHashMap<>();
    /** Newest lifetime secret total seen per player this session (bounded); a stale start read is lifted to it. */
    private static final Map<String, Long> KNOWN_TOTALS = new ConcurrentHashMap<>();
    public static final Pattern OWN_SECRETS = com.killer560.hub.interop.SelfDerivation.OWN_SECRETS; // also read by Run Summary

    private static volatile List<PlayerRunStats> lastRun = List.of();
    /** This run's secret counts; a lookup that finishes after a reset feeds the run it was asked for, never the new one. */
    private static volatile SecretRun secretRun = new SecretRun(KNOWN_TOTALS);

    private RunStatsTracker() {
    }


    /** Clears everything for a fresh run (world change / dungeon entry). */
    public static synchronized void resetRun() {
        SOLO_ROOMS.clear();
        STACKED_ROOMS.clear();
        DEATHS.clear();
        DISPLAY_NAMES.clear();
        if (KNOWN_TOTALS.size() > 200) KNOWN_TOTALS.clear();
        secretRun = new SecretRun(KNOWN_TOTALS);
        RunStatsBridge.reset();
    }

    /** This run's secret counts (see {@link SecretRun}). */
    public static SecretRun secretRun() { return secretRun; }

    /** Asks for the start-of-run total of everyone without one (the party may fill in after entry), at most once per 30 s each. */
    public static void snapshotSecrets(Minecraft client) {
        if (!RunStatsConfig.getInstance().isFetchSecrets()) return;
        SecretRun run = secretRun;
        if (client.player != null) run.setSelf(client.player.getGameProfile().name());
        long now = System.currentTimeMillis();
        for (String name : partyNames(client)) {
            if (run.wantStart(name, now)) fetchSecrets(run, name, true);
        }
    }

    /** The run ended (the Stats block): freezes the start reads, takes the tab list's team total and reads the end totals. */
    public static void endRun(Minecraft client, int teamTotal) {
        secretRun.markEnded(teamTotal);
        captureSecrets(secretRun);
    }

    /** Reads the end total of everyone whose number has not moved yet (cache bypassed). */
    private static void captureSecrets(SecretRun run) {
        if (!RunStatsConfig.getInstance().isFetchSecrets()) return;
        for (String name : run.endTargets()) fetchSecrets(run, name, false);
    }

    /** Feeds the map-derived room clears in. Call every few ticks while in a dungeon. */
    public static synchronized void pollRooms(Minecraft client) {
        if (!RunStatsConfig.getInstance().isTrackRooms()) return;
        for (RunStatsBridge.Clear clear : RunStatsBridge.pollClears(client)) {
            List<String> inside = clear.players();
            if (inside.isEmpty()) continue;
            if (inside.size() == 1) {
                rooms(SOLO_ROOMS, inside.get(0)).add(clear.roomName());
            } else {
                for (String name : inside) {
                    rooms(STACKED_ROOMS, name).add(clear.roomName());
                }
            }
        }
    }

    /** Feeds one stripped chat line in; picks up the run's death messages. */
    public static synchronized void onChatLine(Minecraft client, String plain) {
        Matcher own = OWN_SECRETS.matcher(plain);
        if (own.matches()) {
            // The Stats block's "Secrets Found" is the VIEWER's own count, exact (the tab list holds the team's).
            if (client.player != null) secretRun.setSelf(client.player.getGameProfile().name());
            secretRun.setOwn(Integer.parseInt(own.group(1)));
            return;
        }
        Matcher m = DEATH.matcher(plain);
        if (!m.matches()) return;
        String name = m.group(1);
        if (name == null) {
            name = client.player == null ? null : client.player.getGameProfile().name();
        }
        if (name == null) return;
        remember(name);
        DEATHS.computeIfAbsent(key(name), k -> new ArrayList<>()).add(m.group(2));
    }


    /** The rows of the most recent finished run, in party order. Consume this from {@code runsummary}. */
    public static List<PlayerRunStats> lastRun() { return lastRun; }

    /** Builds (and remembers) the rows for the run that just ended. */
    public static synchronized List<PlayerRunStats> buildRows(Minecraft client) {
        boolean rooms = RunStatsConfig.getInstance().isTrackRooms();
        List<PlayerRunStats> out = new ArrayList<>();
        List<String> party = partyNames(client);
        SecretRun run = secretRun;
        String self = client.player == null ? null : client.player.getGameProfile().name();
        if (self != null) run.setSelf(self);
        for (String name : party) {
            if (name.equalsIgnoreCase(self)) continue;
            run.addPlayer(name);
            PartyInteropState.Fact<Integer> shared = PartyInteropState.playerSecrets(name);
            if (shared != null) run.setShared(name, shared.value());
        }
        for (String name : party) {
            String key = key(name);
            Set<String> solo = SOLO_ROOMS.get(key);
            Set<String> stacked = STACKED_ROOMS.get(key);
            List<String> deaths = DEATHS.getOrDefault(key, List.of());
            DungeonClass cls = PartyTracker.classOf(name);
            int secrets = run.secrets(name);
            out.add(new PlayerRunStats(displayName(name), cls,
                    rooms ? (solo == null ? 0 : solo.size()) : -1,
                    rooms ? (stacked == null ? 0 : stacked.size()) : -1,
                    secrets, deaths));
        }
        lastRun = List.copyOf(out);
        return lastRun;
    }

    /** A teammate is in our relay party room but their count has not come in yet (each sends it on its own Stats block). */
    static boolean awaitingShares(Minecraft client) {
        InteropConfig cfg = InteropConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isRelayData() || !RelayClient.isConnected() || !RelayClient.room().startsWith("party:")) {
            return false;
        }
        String self = client.player == null ? "" : client.player.getGameProfile().name();
        for (String name : RelayClient.online()) {
            if (!name.equalsIgnoreCase(self) && PartyTracker.teammates().stream().anyMatch(name::equalsIgnoreCase)
                    && PartyInteropState.playerSecrets(name) == null) {
                return true;
            }
        }
        return false;
    }

    /** Room names behind a player's counts, for the hover tooltip: {@code [soloRooms, stackedRooms]}. */
    public static synchronized List<List<String>> roomBreakdown(String name) {
        String key = key(name);
        return List.of(new ArrayList<>(SOLO_ROOMS.getOrDefault(key, Set.of())),
                new ArrayList<>(STACKED_ROOMS.getOrDefault(key, Set.of())));
    }


    private static Set<String> rooms(Map<String, Set<String>> map, String name) {
        remember(name);
        return map.computeIfAbsent(key(name), k -> new LinkedHashSet<>());
    }

    private static void remember(String name) { DISPLAY_NAMES.putIfAbsent(key(name), name); }

    private static String displayName(String name) { return DISPLAY_NAMES.getOrDefault(key(name), name); }

    private static String key(String name) { return name.toLowerCase(Locale.US); }

    /** You first, then the party in Hypixel's listing order. */
    private static List<String> partyNames(Minecraft client) {
        List<String> names = new ArrayList<>();
        if (client.player != null) {
            names.add(client.player.getGameProfile().name());
        }
        for (String n : PartyTracker.teammates()) {
            if (!names.contains(n)) {
                names.add(n);
            }
        }
        if (names.size() <= 1) {
            // Solo run, or the tab list never showed the party: fall back to whoever we credited a room to.
            for (String key : DISPLAY_NAMES.keySet()) {
                String display = DISPLAY_NAMES.get(key);
                if (names.stream().noneMatch(n -> n.equalsIgnoreCase(display))) {
                    names.add(display);
                }
            }
        }
        return names;
    }

    private static void fetchSecrets(SecretRun run, String name, boolean start) {
        ProfileViewerApi.resolve(name)
                .thenCompose(player -> ProfileViewerApi.fetchProfiles(player.uuid(), true))
                .thenAccept(res -> {
                    SbProfile p = SbProfile.dungeonProfile(res.profiles());
                    if (p == null) return;
                    if (start) run.gotStart(name, p.dungeons.secrets());
                    else run.gotEnd(name, p.dungeons.secrets());
                })
                .exceptionally(t -> {
                    LOGGER.info("[RunStats] No secret count for {}: {}", name, ProfileViewerApi.messageFor(t));
                    return null;
                });
    }
}
