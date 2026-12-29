package com.killer560.hub.autokick;

import com.google.gson.JsonObject;
import com.killer560.hub.autokick.AutoKickConfig.Floor;
import com.killer560.hub.autokick.AutoKickConfig.Need;
import com.killer560.hub.autokick.AutoKickConfig.TimeMode;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.partyfinder.PartyFinderStatsApi;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.social.FriendsListConfig;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.util.ServerCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Auto Kick, Party Finder only: on "Party Finder > Name joined the dungeon group!" outside a dungeon, looks up the
 * joiner's time on the queued floor ({@link PartyFinderStatsApi}) and sends {@code /p kick <name>} when it is slower than
 * the floor's setting or missing, or when they fall short of another requirement that is set ({@link Need}, the needed
 * item). A failed lookup never kicks. Never yourself, never in a dungeon, one kick at a time
 * through {@link ActionGate} plus {@link #KICK_MIN_GAP_MS}; the name comes from an anchored pattern on a line starting
 * "Party Finder > ", which no player's chat can forge.
 */
public final class AutoKickFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autokick");

    /** The same line {@code leapmenu.PartyTracker} reads. */
    static final Pattern PF_JOINED = Pattern.compile(
            "^Party Finder > ([A-Za-z0-9_]{1,16}) joined the dungeon group! \\((\\w+) Level (\\d{1,4})\\)$");

    /** A Party Finder PB as the stats lookup formats it ("4:12"). */
    private static final Pattern MM_SS = Pattern.compile("^(\\d{1,3}):(\\d{2})$");

    private static final long KICK_MIN_GAP_MS = 3_000L;
    /** From the party line that says why to the kick itself: Hypixel refuses a second party command sent right after one. */
    private static final long TELL_GAP_MS = 1_000L;
    /** How long a joiner's lookup may take before Auto Kick gives up on him (and kicks nobody). */
    private static final long LOOKUP_TIMEOUT_MS = 15_000L;

    /** "You have joined Name's party!" - I joined another player's party, never my own queue. */
    static final java.util.regex.Pattern YOU_JOINED = java.util.regex.Pattern.compile(
            "^You have joined (?:\\[[A-Za-z+]{1,12}] )?[A-Za-z0-9_]{1,16}'s? party!$");

    /** A joiner still to be judged: {@code stats} when their Party Finder numbers were asked for, {@code profile} (or null) their whole profile. */
    private record Pending(String name, String role, int classLevel, Floor floor, long requestedAtMs, boolean stats,
                           CompletableFuture<AutoKickApi.Joiner> profile) {
    }

    /** One thing asked of a joiner: what they have, what was asked for, and whether that is enough. {@code ofFloor}: it is about the floor. */
    private record Check(String has, String asked, boolean met, boolean ofFloor) {
    }

    /** A kick on its way out; dropped once {@code wanted} says no. */
    private record Kick(String name, BooleanSupplier wanted) {
    }

    private static final Map<String, Pending> waiting = new LinkedHashMap<>();
    private static final List<Kick> pendingKicks = new ArrayList<>();
    private static long lastKickAtMs = 0L;
    private static long lastTellAtMs;
    private static Floor lastRunFloor = null;
    /** Every decision, newest last ("name F7 S+ 4:12 limit 5:00 -> kick"), for logs and the testkit. */
    private static final List<String> decisions = new ArrayList<>();
    private static final List<String> kicksSent = new ArrayList<>();
    /** Joiners another feature kicks ({@link #queueKick}) whatever their times: not judged, so Auto Kick says nothing. */
    public static java.util.function.Predicate<String> kickedElsewhere = name -> false;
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
        if (cfg.isFriendsPass() && FriendsListConfig.getInstance().byName(name) != null) {
            decide(name + " " + floor.name() + " friend -> none");
            return;
        }
        int classLevel = Integer.parseInt(m.group(3));
        boolean lookUp = classLevel >= cfg.getNeed(Need.CLASS); // too low: the line itself says enough
        boolean stats = lookUp && cfg.needsStats();
        if (stats) {
            PartyFinderStatsApi.requestHot(List.of(name));
        }
        waiting.put(name.toLowerCase(Locale.ROOT), new Pending(name, m.group(2), classLevel, floor, System.currentTimeMillis(), stats,
                lookUp && cfg.needsProfile() ? AutoKickApi.joiner(name, floor, cfg.getNeededItem()) : null));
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
        }
        if (waiting.isEmpty() && pendingKicks.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Iterator<Pending> it = waiting.values().iterator(); it.hasNext(); ) {
            Pending p = it.next();
            String name = p.name();
            CompletableFuture<AutoKickApi.Joiner> profile = p.profile();
            PartyFinderStatsApi.PlayerStats stats = p.stats() ? PartyFinderStatsApi.get(name) : null;
            boolean over = now - p.requestedAtMs() > LOOKUP_TIMEOUT_MS;
            boolean fresh = !p.stats() || stats != null && PartyFinderStatsApi.hasFreshAnswer(name);
            // An old answer (disk cache, the relay's stale copy) is judged only once the refresh has had its time.
            boolean settled = fresh || over || PartyFinderStatsApi.hasFailed(name);
            boolean noProfile = profile != null && (profile.isCompletedExceptionally() || over && !profile.isDone());
            if (noProfile || settled && !fresh && stats == null) {
                it.remove();
                ModChat.send("Auto Kick", ModChat.text("Couldn't look up "), ModChat.value(name),
                        ModChat.text(noProfile ? "'s profile" : "'s times"), ModChat.dim(" - not kicked."));
                decide(name + " " + p.floor().name() + " lookup failed -> none");
            } else if (settled && (profile == null || profile.isDone())) {
                it.remove();
                judge(cfg, p, stats, !fresh);
            }
        }
        if (!pendingKicks.isEmpty()) {
            drainPendingKicks();
        }
    }

    /** Holds what was looked up against what is asked for now; {@code stats} null when nothing asked for them. */
    private static void judge(AutoKickConfig cfg, Pending p, PartyFinderStatsApi.PlayerStats stats, boolean cached) {
        String name = p.name();
        Floor floor = p.floor();
        if (kickedElsewhere.test(name)) {
            decide(name + " " + floor.name() + " kicked elsewhere -> none");
            return;
        }
        if (!cfg.isFloorEnabled(floor)) {
            // Switched off while the lookup was out.
            decide(name + " " + floor.name() + " floor off -> none");
            return;
        }
        List<Check> checks = new ArrayList<>();
        if (stats != null && cfg.isJudgeTime()) {
            checks.add(time(cfg, floor, stats));
        }
        atLeast(checks, p.role() + " " + p.classLevel(), p.classLevel(), cfg.getNeed(Need.CLASS), false);
        if (stats != null) {
            int cata = (int) stats.level();
            atLeast(checks, "Cata " + cata, cata, cfg.getNeed(Need.CATACOMBS), false);
            double secrets = Math.round(stats.averageSecrets() * 10) / 10.0; // as shown, so 7.96 is not "8.0, needs 8"
            atLeast(checks, secrets + " secrets/run", secrets, cfg.getNeed(Need.SECRETS), false);
        }
        AutoKickApi.Joiner joiner = p.profile() == null ? null : p.profile().join();
        boolean hidden = false;
        if (joiner != null) {
            atLeast(checks, "runs " + joiner.runs(), joiner.runs(), cfg.getNeed(Need.RUNS), true);
            if (!joiner.item().isEmpty() && !cfg.getNeededItem().isEmpty()) {
                hidden = joiner.hasItem() == null;
                checks.add(new Check(hidden ? joiner.item() + " hidden" : (joiner.hasItem() ? "has " : "no ") + joiner.item(), "needs one",
                        hidden || joiner.hasItem(), false));
            }
        }
        List<Check> missed = checks.stream().filter(c -> !c.met()).toList();
        String all = checks.isEmpty() ? "nothing asked" : checks.stream().map(c -> c.has() + " " + c.asked()).collect(Collectors.joining(", "));
        String old = cached ? " (cached)" : "";
        boolean cannot = !missed.isEmpty() && notLeader();
        decide(name + " " + floor.name() + " " + all + (missed.isEmpty() ? " -> ok" : cannot ? " -> not leader, none" : " -> kick") + old);
        if (missed.isEmpty()) {
            if (hidden) {
                ModChat.send("Auto Kick", ModChat.value(name), ModChat.text("'s profile hides its items"),
                        ModChat.dim(" - " + joiner.item() + " not checked, not kicked."));
            }
            return;
        }
        MutableComponent why = Component.empty();
        for (Check c : missed) {
            if (c != missed.get(0)) {
                why.append(ModChat.text("; "));
            }
            why.append(ModChat.text(c.ofFloor() ? floor.label() + " " : "")).append(ModChat.value(c.has()))
                    .append(ModChat.text(", " + c.asked()));
        }
        ModChat.send("Auto Kick", ModChat.value(name), ModChat.text(" - "), why,
                ModChat.dim(old + (cannot ? " - not kicked, you are not the party leader." : ". Kicking.")));
        if (cannot) {
            return;
        }
        if (cfg.isTellWhy() && OutgoingChat.command("pc " + OutgoingChat.chatSafe("Kicking " + name + ": " + why.getString(), "pc "))) {
            lastTellAtMs = System.currentTimeMillis();
        }
        enqueue(name, () -> AutoKickConfig.getInstance().isEnabled());
    }

    private static void atLeast(List<Check> checks, String has, double value, int need, boolean ofFloor) {
        if (need > 0) {
            checks.add(new Check(has, "needs " + need, value >= need, ofFloor));
        }
    }

    private static Check time(AutoKickConfig cfg, Floor floor, PartyFinderStatsApi.PlayerStats stats) {
        int limit = cfg.getTargetSeconds(floor);
        int sPlus = pbSeconds(stats, floor, "s_plus");
        int s = pbSeconds(stats, floor, "s");
        TimeMode mode = cfg.getTimeMode();
        // Which time is judged, and its label: S+ else S falls to S only when there is no S+ at all.
        boolean useS = mode == TimeMode.S || (mode == TimeMode.S_PLUS_ELSE_S && sPlus <= 0);
        int pb = useS ? s : sPlus;
        return new Check((useS ? "S " : "S+ ") + (pb > 0 ? mmSs(pb) : "none"), "limit " + mmSs(limit), pb > 0 && pb <= limit, true);
    }

    /**
     * Kicks {@code name} the way Auto Kick does (never in a run or while someone else leads, seconds apart, one action a
     * tick), whether Auto Kick is on or not; dropped once {@code wanted} says no. @return false when it cannot kick now.
     */
    public static boolean queueKick(String name, BooleanSupplier wanted) {
        if (DungeonState.isInDungeon() || notLeader()) {
            return false;
        }
        waiting.remove(name.toLowerCase(Locale.ROOT)); // his times no longer matter: no second kick for them
        enqueue(name, wanted);
        return true;
    }

    private static void enqueue(String name, BooleanSupplier wanted) {
        if (pendingKicks.stream().noneMatch(k -> k.name().equalsIgnoreCase(name))) {
            pendingKicks.add(new Kick(name, wanted));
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
        pendingKicks.removeIf(k -> !k.wanted().getAsBoolean());
        if (pendingKicks.isEmpty()) {
            return;
        }
        if (notLeader()) {
            dropQueued("not the party leader");
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastKickAtMs < KICK_MIN_GAP_MS || now - lastTellAtMs < TELL_GAP_MS || !ActionGate.tryAct(ActionGate.Actor.AUTO_KICK)) {
            return;
        }
        String name = pendingKicks.remove(0).name();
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
