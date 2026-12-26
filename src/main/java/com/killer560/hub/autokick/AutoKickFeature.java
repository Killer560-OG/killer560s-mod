package com.killer560.hub.autokick;

import com.google.gson.JsonObject;
import com.killer560.hub.autokick.AutoKickConfig.Floor;
import com.killer560.hub.autokick.AutoKickConfig.TimeMode;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.partyfinder.PartyFinderStatsApi;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Auto Kick, Party Finder only: on "Party Finder > Name joined the dungeon group!" outside a dungeon, looks up the
 * joiner's time on the queued floor ({@link PartyFinderStatsApi}) and sends {@code /p kick <name>} when it is slower than
 * the floor's setting or missing. A failed lookup never kicks. Never yourself, never in a dungeon, one kick at a time
 * through {@link ActionGate} plus {@link #KICK_MIN_GAP_MS}; the name comes from an anchored pattern on a line starting
 * "Party Finder > ", which no player's chat can forge.
 */
public final class AutoKickFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autokick");

    /** The same line {@code leapmenu.PartyTracker} reads. */
    static final Pattern PF_JOINED = Pattern.compile(
            "^Party Finder > ([A-Za-z0-9_]{1,16}) joined the dungeon group! \\((\\w+) Level \\d+\\)$");

    /** A Party Finder PB as the stats lookup formats it ("4:12"). */
    private static final Pattern MM_SS = Pattern.compile("^(\\d{1,3}):(\\d{2})$");

    private static final long KICK_MIN_GAP_MS = 3_000L;
    /** How long a joiner's lookup may take before Auto Kick gives up on him (and kicks nobody). */
    private static final long LOOKUP_TIMEOUT_MS = 15_000L;

    /** "You have joined Name's party!" - I joined another player's party, never my own queue. */
    static final java.util.regex.Pattern YOU_JOINED = java.util.regex.Pattern.compile(
            "^You have joined (?:\\[[A-Za-z+]{1,12}] )?[A-Za-z0-9_]{1,16}'s? party!$");

    private record Pending(String name, Floor floor, long requestedAtMs) {
    }

    private static final Map<String, Pending> waiting = new LinkedHashMap<>();
    private static final List<String> pendingKicks = new ArrayList<>();
    private static long lastKickAtMs = 0L;
    private static Floor lastRunFloor = null;
    /** Every decision, newest last ("name F7 S+ 4:12 limit 5:00 -> kick"), for logs and the testkit. */
    private static final List<String> decisions = new ArrayList<>();
    private static final List<String> kicksSent = new ArrayList<>();
    /** Hypixel answered "You are not this party's leader.": PartyTracker then forgets the leader, so this holds until he leads or leaves. */
    private static boolean refusedNotLeader = false;

    private AutoKickFeature() {
    }

    public static void register() {
        ChatObserver.subscribe(AutoKickFeature::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoKickFeature", client -> {
            QueuedFloorDetector.tick(client);
            tick();
        }));
    }

    /** The floor being queued, per the Floor Source, or null (nothing known yet, or the Entrance was queued). */
    public static Floor queueFloor() {
        AutoKickConfig cfg = AutoKickConfig.getInstance();
        return switch (cfg.getFloorSource()) {
            case FIXED -> cfg.getQueueFloor();
            case LAST_RUN -> lastRunFloor;
            case DETECT -> QueuedFloorDetector.hasDetection() ? QueuedFloorDetector.detectedFloor() : lastRunFloor;
        };
    }

    public static List<String> decisions() {
        return List.copyOf(decisions);
    }

    public static List<String> kicksSent() {
        return List.copyOf(kicksSent);
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain != null) {
            QueuedFloorDetector.onLine(plain.trim());
            onLine(plain.trim());
        }
    }

    /** One chat line (color codes already stripped). */
    public static void onLine(String plain) {
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        if (PartyTracker.NOT_LEADER.matcher(plain).matches()) {
            refusedNotLeader = true;
            dropQueued("not the party leader");
            return;
        }
        if (PartyTracker.CLEARED.matcher(plain).matches()) {
            refusedNotLeader = false;
            dropQueued("the party ended");
            return;
        }
        Matcher m = PF_JOINED.matcher(plain);
        boolean found = m.matches();
        if (YOU_JOINED.matcher(plain).matches() || (found && self != null && self.equalsIgnoreCase(m.group(1)))) {
            // Someone else's party: its floor is the Party Finder listing I clicked, else unknown. My own queue's floor (F7) or
            // last run is never this party's.
            boolean known = QueuedFloorDetector.joinedParty();
            lastRunFloor = null;
            refusedNotLeader = false;
            dropQueued("joined another party");
            if (AutoKickConfig.getInstance().isEnabled() && !known) {
                ModChat.log("Auto Kick", ModChat.text("Joined another party, floor unknown - nobody is judged until you queue."));
            }
            return;
        }
        AutoKickConfig cfg = AutoKickConfig.getInstance();
        if (!cfg.isEnabled() || DungeonState.isInDungeon() || !found) {
            return;
        }
        String name = m.group(1);
        Floor floor = queueFloor();
        if (floor == null) {
            ModChat.send("Auto Kick", ModChat.value(name), ModChat.text(" joined, but no floor is known (nothing queued"
                    + " yet, or the Entrance) - not judged. Floor Source is on the Auto Kick tab."));
            decide(name + " no floor -> none");
            return;
        }
        if (!cfg.isFloorEnabled(floor)) {
            // That floor's own switch is off: nobody is judged or kicked for it.
            decide(name + " " + floor.name() + " floor off -> none");
            return;
        }
        waiting.put(name.toLowerCase(Locale.ROOT), new Pending(name, floor, System.currentTimeMillis()));
        PartyFinderStatsApi.requestHot(List.of(name));
    }

    private static void tick() {
        if (DungeonState.isInDungeon()) {
            Floor f = Floor.fromRaw(DungeonState.getFloor());
            if (f != null) {
                lastRunFloor = f;
            }
            // Party Finder only: a run has started, so nothing still waiting is acted on.
            waiting.clear();
            pendingKicks.clear();
            return;
        }
        AutoKickConfig cfg = AutoKickConfig.getInstance();
        if (!cfg.isEnabled()) {
            waiting.clear();
            pendingKicks.clear();
            return;
        }
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<String, Pending>> it = waiting.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Pending> e = it.next();
            Pending p = e.getValue();
            String name = p.name();
            PartyFinderStatsApi.PlayerStats stats = PartyFinderStatsApi.get(name);
            boolean fresh = stats != null && PartyFinderStatsApi.hasFreshAnswer(name);
            boolean late = PartyFinderStatsApi.hasFailed(name) || now - p.requestedAtMs() > LOOKUP_TIMEOUT_MS;
            if (fresh || (stats != null && late)) {
                // An old answer (disk cache, the relay's stale copy) is judged only once the refresh has had its time.
                it.remove();
                judge(cfg, name, p.floor(), stats, !fresh);
            } else if (late) {
                it.remove();
                ModChat.send("Auto Kick", ModChat.text("Couldn't look up "), ModChat.value(name),
                        ModChat.text("'s times"), ModChat.dim(" - not kicked."));
                decide(name + " " + p.floor().name() + " lookup failed -> none");
            }
        }
        if (!pendingKicks.isEmpty()) {
            drainPendingKicks();
        }
    }

    private static void judge(AutoKickConfig cfg, String name, Floor floor, PartyFinderStatsApi.PlayerStats stats,
                              boolean cached) {
        if (!cfg.isFloorEnabled(floor)) {
            // Switched off while the lookup was out.
            decide(name + " " + floor.name() + " floor off -> none");
            return;
        }
        int limit = cfg.getTargetSeconds(floor);
        int sPlus = pbSeconds(stats, floor, "s_plus");
        int s = pbSeconds(stats, floor, "s");
        TimeMode mode = cfg.getTimeMode();
        // Which time is judged, and its label: S+ else S falls to S only when there is no S+ at all.
        boolean useS = mode == TimeMode.S || (mode == TimeMode.S_PLUS_ELSE_S && sPlus <= 0);
        int pb = useS ? s : sPlus;
        String kind = useS ? "S" : "S+";
        String limitStr = mmSs(limit);
        String old = cached ? " (cached)" : "";
        if (pb > 0 && pb <= limit) {
            decide(name + " " + floor.name() + " " + kind + " " + mmSs(pb) + " limit " + limitStr + " -> ok" + old);
            return;
        }
        String pbStr = pb > 0 ? mmSs(pb) : "none";
        if (notLeader()) {
            decide(name + " " + floor.name() + " " + kind + " " + pbStr + " limit " + limitStr + " -> not leader, none" + old);
            ModChat.send("Auto Kick", ModChat.value(name), ModChat.text(" - " + floor.label() + " " + kind + " "),
                    ModChat.value(pbStr + old), ModChat.dim(" - not kicked, you are not the party leader."));
            return;
        }
        decide(name + " " + floor.name() + " " + kind + " " + pbStr + " limit " + limitStr + " -> kick" + old);
        ModChat.send("Auto Kick", ModChat.value(name), ModChat.text(" - " + floor.label() + " " + kind + " "),
                ModChat.value(pbStr + old), ModChat.text(", limit "), ModChat.value(limitStr),
                ModChat.dim(". Kicking."));
        if (!pendingKicks.contains(name)) {
            pendingKicks.add(name);
        }
    }

    /** The joiner's personal best of one kind ("s_plus" or "s") on {@code floor} in seconds, or 0 when he has none. */
    static int pbSeconds(PartyFinderStatsApi.PlayerStats stats, Floor floor, String kind) {
        JsonObject map = floor.master() ? stats.pbMaster() : stats.pbNormal();
        String t = ConfigJson.getString(ConfigJson.getObject(map, kind), "floor_" + floor.number(), null);
        if (t == null) {
            return 0;
        }
        Matcher m = MM_SS.matcher(t.trim());
        return m.matches() ? Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)) : 0;
    }

    /** Known not to lead: PartyTracker names another leader, or Hypixel refused a kick and he has not led since. */
    private static boolean notLeader() {
        if (refusedNotLeader) {
            String self = Minecraft.getInstance().player == null ? null : Minecraft.getInstance().player.getGameProfile().name();
            refusedNotLeader = self == null || !self.equalsIgnoreCase(PartyTracker.leader());
        }
        return refusedNotLeader || PartyTracker.knownNotLeader();
    }

    private static void dropQueued(String why) {
        if (!waiting.isEmpty() || !pendingKicks.isEmpty()) {
            LOGGER.info("[AutoKick] {} - dropping {} lookup(s) and {} queued kick(s).", why, waiting.size(), pendingKicks.size());
            waiting.clear();
            pendingKicks.clear();
        }
    }

    private static void drainPendingKicks() {
        if (notLeader()) {
            dropQueued("not the party leader");
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastKickAtMs < KICK_MIN_GAP_MS || !ActionGate.tryAct(ActionGate.Actor.AUTO_KICK)) {
            return;
        }
        String name = pendingKicks.remove(0);
        if (!ServerCommands.toServer("p kick " + name)) {
            LOGGER.warn("[AutoKick] Couldn't send \"p kick {}\" - no connection. Dropping {} queued kick(s).",
                    name, pendingKicks.size());
            pendingKicks.clear();
            return;
        }
        lastKickAtMs = now;
        if (kicksSent.size() >= 64) kicksSent.remove(0);
        kicksSent.add(name);
    }

    private static void decide(String line) {
        decisions.add(line);
        if (decisions.size() > 50) {
            decisions.remove(0);
        }
        LOGGER.info("[AutoKick] {}", line);
    }

    private static String mmSs(int seconds) {
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }
}
