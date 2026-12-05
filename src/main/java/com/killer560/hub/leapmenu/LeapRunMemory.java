package com.killer560.hub.leapmenu;

import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * How long class picks and Leap Order pins last. At each dungeon run START the party is compared with the previous run's
 * ({@link LeapMenuConfig#getLastRunParty}, persisted):
 * <ol>
 *   <li>a class override or pin on anyone NOT in this run is cleared (back to their tab-list class and the Default Order).</li>
 *   <li>teammates who joined take the leap spots the departed held in the previous run's layout (for the class you
 *       play): the vacated spots in spot order go to the newcomers in leap-menu order and are pinned there; extra
 *       newcomers follow the Default Order.</li>
 *   <li>more than two left: every class override and pin is cleared.</li>
 * </ol>
 * <b>One-for-one swap</b>: when there was a previous run, exactly one teammate left and one is new, the leaver's class is
 * known (their pick, else the class recorded last run in {@link LeapMenuConfig#getLastRunClasses}), and no other class
 * changed ({@link PartyTracker#classOf} against the recorded class; unknown on either side, or a pick set by hand outside
 * a run since the last start, counts as unchanged), rules 1 and 2 run and the newcomer also gets the leaver's class as a
 * pick (a pick you already gave stays). Any other differing party runs rules 1-3 and shows the <b>reset notice</b> (a
 * title and a chat line); the same party and a first run show nothing. The notice never holds the run start up.
 * <p>
 * A pick or pin set by hand OUTSIDE a run since the last run start (Hub, or the dungeon before Mort's line) was set for
 * the coming run: rule 3 keeps it, rule 2 places no newcomer who is already pinned and into no spot someone was pinned
 * into; rule 1 still clears it for anyone who did not come.
 * <p>
 * <b>Run start</b> is Mort's opening line, the same anchored pattern the Split Timers use, so chat cannot fake it; the
 * party is read from the dungeon tab list a second later, once it has been read at least twice. Never in the room sim or
 * the {@code /killer560 sim} override.
 * <p>
 * Class changes are judged on the tab list's own class ({@link LeapMenuConfig#getLastRunTabClasses}), since a pick masks
 * it: a stayer the tab list shows on another class loses their pick and pins (not those set before the run), with the
 * notice. The departed's spot is found by laying the OLD party out with the classes each had last run and the class you
 * played then ({@link LeapMenuConfig#getLastRunPlaying}); a newcomer is placed only while that old layout still holds
 * (no stayer changed class, you play the same class), otherwise the Default Order places them.
 */
public final class LeapRunMemory {

    private static final Logger LOGGER = ModLog.get("killer560smod-leapmenu");

    /** The reference SplitsManager.MORT_REGEX - the run's first line (Split Timers' RUN_START). */
    private static final Pattern RUN_START = Pattern.compile(
            "^\\[NPC\\] Mort: (?:Here, I found this map when I first entered the dungeon\\.|Right-click the Orb for spells, and Left-click \\(or Drop\\) to use your Ultimate!)$");
    /** Ticks between Mort's line and reading the party: the tab list is re-read every 10 ticks. */
    private static final int SETTLE_TICKS = 20;

    private static int pendingTicks = -1;
    /** The party read at the last settle, and how many reads this run start has taken. A snapshot that is still changing
     *  (the tab list fills in after Mort's line) must not count anyone as having left: the rules below only act once two
     *  reads agree. */
    private static List<String> lastRead;
    private static int reads;
    /** Reads taken at most before a run's party is taken as it is (about 10 s of tab-list refreshes). */
    private static final int MAX_READS = 20;
    /** Ticks between the tab-list re-reads while the party is still changing. */
    private static final int REREAD_TICKS = 10;
    private static volatile String lastOutcome = "";
    private static volatile int runsProcessed = 0;
    /** From a processed run start until the dungeon is left: a pick or pin set meanwhile belongs to this run, one set
     *  outside it (the Hub, or the dungeon before Mort's line) to the next ({@link LeapMenuConfig#wasSetBeforeRun}). */
    private static boolean inRun = false;

    private LeapRunMemory() {
    }

    public static void register() {
        ChatObserver.subscribe(LeapRunMemory::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("LeapRunMemory", client -> tick()));
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain != null && plain.contains("[NPC] Mort: ") && RUN_START.matcher(plain.trim()).matches()) {
            pendingTicks = 0;
            lastRead = null;
            reads = 0;
            midRunSeen = null;
        }
    }

    /** True from a processed run start until the dungeon is left. */
    public static boolean inRun() {
        return inRun;
    }

    private static void tick() {
        // A run ends with its dungeon: leaving it, or a new world (a requeue straight into the next dungeon), so the next
        // dungeon's party is never read as a mid-run change of this one.
        // A rejoin of the same run (DungeonRun) keeps it: away, nothing is read; back, the new world is the run's.
        if (inRun && DungeonRun.holding()) {
            midRunSeen = null;
            return;
        }
        if (inRun && DungeonRun.resumed() && DungeonState.isInDungeon()) {
            runLevel = Minecraft.getInstance().level;
        }
        if (inRun && (!DungeonState.isInDungeon() || Minecraft.getInstance().level != runLevel)) {
            inRun = false;
            midRunSeen = null;
        }
        if (pendingTicks < 0) {
            if (inRun && ++midRunTicks >= REREAD_TICKS) {
                midRunTicks = 0;
                watchMidRun();
            }
            return;
        }
        if (++pendingTicks < SETTLE_TICKS) {
            return;
        }
        pendingTicks = -1;
        if (!DungeonState.isInDungeon() || DungeonState.isRoomSim() || DungeonState.isSimOverrideActive()) {
            lastOutcome = "skipped: not a real dungeon run";
            lastRead = null;
            reads = 0;
            return;
        }
        List<String> party = PartyTracker.teammatesInLeapOrder();
        if (party.isEmpty()) {
            lastOutcome = "skipped: no teammates known";
            return;
        }
        reads++;
        boolean stable = party.equals(lastRead);
        lastRead = party;
        if (!stable && reads < MAX_READS) {
            // Still changing: read again shortly, and decide only on a snapshot two reads agree on.
            pendingTicks = SETTLE_TICKS - REREAD_TICKS;
            return;
        }
        if (!stable) {
            lastOutcome = "party never settled after " + reads + " reads - no picks changed this run";
            lastRead = null;
            reads = 0;
            return;
        }
        lastRead = null;
        reads = 0;
        onRunStart(party, LeapMenuFeature.playingClass());
    }

    /** The party the mid-run watch last read, and ticks since it last read. */
    private static List<String> midRunSeen;
    /** The world the current run started in (identity only). */
    private static Object runLevel;
    private static int midRunTicks = 0;
    private static volatile String lastMidRunOutcome = "";

    /** What the last mid-run party change did (testkit and the log). */
    public static String lastMidRunOutcome() {
        return lastMidRunOutcome;
    }

    /** During a run, a teammate who leaves and one who joins (the tab list changes, no Mort line): once two reads agree, the
     *  newcomer takes the leaver's spot in the layout the run had, and the run's party becomes this one, so the next run
     *  start compares with who actually finished it. */
    private static void watchMidRun() {
        if (DungeonState.isRoomSim() || DungeonState.isSimOverrideActive()) {
            return;
        }
        List<String> party = PartyTracker.teammatesInLeapOrder();
        LeapMenuConfig cfg = LeapMenuConfig.getInstance();
        List<String> runParty = cfg.getLastRunParty();
        if (party.isEmpty() || runParty.isEmpty() || sameMembers(party, runParty)) {
            midRunSeen = null;
            return;
        }
        boolean stable = midRunSeen != null && sameMembers(party, midRunSeen);
        midRunSeen = party;
        if (!stable) {
            return;
        }
        midRunSeen = null;
        onMidRunChange(party, LeapMenuFeature.playingClass());
    }

    /** Applies a mid-run party change (see {@link #watchMidRun}). Public for the testkit. */
    public static void onMidRunChange(List<String> party, DungeonClass playing) {
        LeapMenuConfig cfg = LeapMenuConfig.getInstance();
        List<String> runParty = cfg.getLastRunParty();
        List<String> departed = minus(runParty, party);
        List<String> joined = minus(party, runParty);
        Map<String, DungeonClass> lastClasses = cfg.getLastRunClasses();
        Map<String, DungeonClass> lastTab = cfg.getLastRunTabClasses();
        boolean changed = false;
        for (String n : party) {
            if (!containsIgnoreCase(runParty, n) || ClassOverrides.has(n) && !cfg.isSwapPick(n)) {
                continue;
            }
            DungeonClass was = lastTab.get(n.toLowerCase(Locale.ROOT));
            DungeonClass now = PartyTracker.detectedClassOf(n);
            if (was != null && now != null && was != now) {
                changed = true;
            }
        }
        List<String> placed = new ArrayList<>();
        String took = "";
        if (!joined.isEmpty() && !departed.isEmpty() && !changed && playing != null) {
            String[] before = LeapMenuFeature.layout(runParty, cfg.getClassOrder(playing), cfg.getDefaultOrder(),
                    lastClassOf(lastClasses));
            List<String> pinsNow = cfg.getClassOrder(playing);
            List<Integer> free = new ArrayList<>();
            for (int spot = 0; spot < 4; spot++) {
                if (before[spot] != null && containsIgnoreCase(departed, before[spot]) && pinsNow.get(spot).isEmpty()) {
                    free.add(spot);
                }
            }
            List<String> placeable = joined.stream().filter(n -> !cfg.isPinned(playing, n)).toList();
            for (int i = 0; i < placeable.size() && i < free.size(); i++) {
                cfg.pinAt(playing, placeable.get(i), free.get(i));
                placed.add(placeable.get(i) + "->" + free.get(i));
            }
            if (departed.size() == 1 && joined.size() == 1 && cfg.pickOf(joined.get(0)) == null) {
                DungeonClass pick = cfg.pickOf(departed.get(0));
                DungeonClass leaverClass = pick != null ? pick : lastClasses.get(departed.get(0).toLowerCase(Locale.ROOT));
                if (leaverClass != null) {
                    cfg.setSwapPick(joined.get(0), leaverClass);
                    took = ", " + joined.get(0) + " takes " + departed.get(0) + "'s " + leaverClass;
                }
            }
        }
        // The run's party is now this one: classes recorded for everyone in it, newcomers included.
        Map<String, DungeonClass> classesNow = new java.util.LinkedHashMap<>();
        Map<String, DungeonClass> tabNow = new java.util.LinkedHashMap<>();
        for (String n : party) {
            String key = n.toLowerCase(Locale.ROOT);
            DungeonClass eff = PartyTracker.classOf(n);
            DungeonClass tab = PartyTracker.detectedClassOf(n);
            classesNow.put(n, containsIgnoreCase(runParty, n) && lastClasses.containsKey(key) && !changed
                    ? lastClasses.get(key) : eff);
            tabNow.put(n, containsIgnoreCase(runParty, n) && lastTab.containsKey(key) ? lastTab.get(key) : tab);
        }
        cfg.setLastRunClasses(classesNow);
        cfg.setLastRunTabClasses(tabNow);
        cfg.setLastRunParty(party);
        cfg.save();
        lastMidRunOutcome = "mid-run: left " + departed + ", joined " + joined + ", placed " + placed + took
                + (changed ? ", a class changed: Default Order" : "") + ", playing " + playing;
        LOGGER.info("[LeapRunMemory] {}", lastMidRunOutcome);
    }

    private static boolean sameMembers(List<String> a, List<String> b) {
        return a.size() == b.size() && minus(a, b).isEmpty();
    }

    /** What the last run start did (testkit and the log). */
    public static String lastOutcome() {
        return lastOutcome;
    }

    public static int runsProcessed() {
        return runsProcessed;
    }

    /** Applies the three rules for a run starting with {@code party} (teammates, leap-menu order) while playing
     *  {@code playing}, then remembers {@code party} for the next run. */
    public static void onRunStart(List<String> party, DungeonClass playing) {
        LeapMenuConfig cfg = LeapMenuConfig.getInstance();
        List<String> previous = cfg.getLastRunParty();
        List<String> departed = minus(previous, party);
        List<String> joined = minus(party, previous);
        String self = selfName();
        // Picks and pins set by hand outside a run since the last run start were set FOR this run: compared with an
        // older party they read as departures and joins.
        List<String> setBefore = party.stream().filter(cfg::wasSetBeforeRun).toList();
        // The one-for-one swap (see the class javadoc), decided before rule 1 clears the leaver's pick.
        Map<String, DungeonClass> lastClasses = cfg.getLastRunClasses();
        Map<String, DungeonClass> lastTab = cfg.getLastRunTabClasses();
        DungeonClass lastPlaying = cfg.getLastRunPlaying();
        List<String> classChanges = new ArrayList<>();
        // Stayers the TAB LIST shows on another class than last run, compared on the tab list itself because a pick
        // masks it.
        List<String> tabChanged = new ArrayList<>();
        for (String n : party) {
            // An override he set stays until he changes it: a tab-list class change is no change for that player.
            if (!containsIgnoreCase(previous, n) || containsIgnoreCase(setBefore, n) || ClassOverrides.has(n) && !cfg.isSwapPick(n)) {
                continue;
            }
            String key = n.toLowerCase(Locale.ROOT);
            DungeonClass wasTab = lastTab.get(key);
            DungeonClass nowTab = PartyTracker.detectedClassOf(n);
            if (wasTab != null && nowTab != null && wasTab != nowTab) {
                tabChanged.add(n);
                classChanges.add(n + " " + wasTab + "->" + nowTab);
                continue;
            }
            DungeonClass was = lastClasses.get(key);
            DungeonClass now = PartyTracker.classOf(n);
            if (was != null && now != null && was != now) {
                classChanges.add(n + " " + was + "->" + now);
            }
        }
        boolean playingChanged = lastPlaying != null && playing != null && lastPlaying != playing;
        DungeonClass leaverClass = null;
        if (departed.size() == 1) {
            DungeonClass pick = cfg.pickOf(departed.get(0));
            leaverClass = pick != null ? pick : lastClasses.get(departed.get(0).toLowerCase(Locale.ROOT));
        }
        boolean partyChanged = !previous.isEmpty() && (!departed.isEmpty() || !joined.isEmpty());
        boolean swap = partyChanged && departed.size() == 1 && joined.size() == 1 && leaverClass != null
                && classChanges.isEmpty();
        String outcome;
        List<String> stale = new ArrayList<>();
        if (departed.size() > 2) {
            // Rule 3: a new party - nothing of the old layout means anything any more, except what was set for this one.
            List<String> cleared = new ArrayList<>();
            for (String name : ClassOverrides.all().keySet()) {
                if (!containsIgnoreCase(setBefore, name) && !name.equalsIgnoreCase(self)) {
                    ClassOverrides.clear(name);
                    cleared.add(name);
                }
            }
            unpinOthers(cfg, setBefore, cleared);
            outcome = departed.size() + " left " + departed + ": every class pick and pin reset " + cleared
                    + ", kept (set before the run) " + setBefore;
        } else {
            // Where the departed stood last run, before anything of theirs is cleared: the layout of the class you played
            // then, with everyone on the class they had then (today's classes would leave the departed with none).
            DungeonClass beforeClass = lastPlaying != null ? lastPlaying : playing;
            String[] before = LeapMenuFeature.layout(previous, cfg.getClassOrder(beforeClass), cfg.getDefaultOrder(),
                    lastClassOf(lastClasses));
            List<Integer> vacated = new ArrayList<>();
            for (int spot = 0; spot < 4; spot++) {
                if (before[spot] != null && containsIgnoreCase(departed, before[spot])) {
                    vacated.add(spot);
                }
            }
            // Rule 1: anyone not in this run loses their pick and pins (only them).
            List<String> cleared = new ArrayList<>();
            for (Map.Entry<String, DungeonClass> e : ClassOverrides.all().entrySet()) {
                String name = e.getKey();
                if (!containsIgnoreCase(party, name) && (self == null || !self.equalsIgnoreCase(name))) {
                    ClassOverrides.clear(name);
                    cleared.add(name);
                }
            }
            unpinOthers(cfg, party, cleared);
            // A stayer now on another class keeps nothing they had for the old one (pick and pins were for a role they no
            // longer play), except what was set before this run.
            for (String n : tabChanged) {
                // Your own pick stays: it is what you told the Leap Order you play.
                boolean had = (self == null || !self.equalsIgnoreCase(n)) && ClassOverrides.clear(n);
                if (cfg.unpinEverywhere(n) || had) {
                    stale.add(n);
                }
            }
            // Rule 2: newcomers take the vacated spots, spot order against leap-menu order - except a newcomer already
            // pinned by hand, and a vacated spot someone was pinned into by hand since (both set before this run). Only
            // while the old layout still means something (nobody who stayed changed class, you play the same class);
            // otherwise the vacated spots are another class's and the Default Order places them, as the notice says.
            List<String> placed = new ArrayList<>();
            boolean layoutHolds = classChanges.isEmpty() && !playingChanged;
            List<String> pinsNow = cfg.getClassOrder(playing);
            List<String> placeable = joined.stream().filter(n -> !cfg.isPinned(playing, n)).toList();
            List<Integer> free = new ArrayList<>();
            for (int spot : vacated) {
                if (pinsNow.get(spot).isEmpty()) {
                    free.add(spot);
                }
            }
            for (int i = 0; layoutHolds && i < placeable.size() && i < free.size(); i++) {
                cfg.pinAt(playing, placeable.get(i), free.get(i));
                placed.add(placeable.get(i) + "->" + free.get(i));
            }
            if (!layoutHolds && !placeable.isEmpty() && !free.isEmpty()) {
                placed.add("none, Default Order (" + (playingChanged ? "you played " + lastPlaying : "a class changed") + ")");
            }
            if (!stale.isEmpty()) {
                cleared.add("class changed " + stale);
            }
            // The swap: the newcomer takes the leaver's class too, unless you already picked one for them.
            String took = "";
            if (swap) {
                String newcomer = joined.get(0);
                if (cfg.pickOf(newcomer) == null) {
                    cfg.setSwapPick(newcomer, leaverClass);
                    took = ", swap: " + newcomer + " takes " + departed.get(0) + "'s " + leaverClass;
                } else {
                    took = ", swap: " + newcomer + " keeps their pick " + cfg.pickOf(newcomer);
                }
            }
            String kept = setBefore.isEmpty() ? "" : ", set before the run " + setBefore;
            outcome = (previous.isEmpty() ? "first run " + party + ", cleared " + cleared
                    : departed.isEmpty() && joined.isEmpty() ? "same party " + party + ", picks kept, cleared " + cleared
                    : "left " + departed + ", joined " + joined + ", cleared " + cleared + ", placed " + placed) + took + kept;
        }
        // The notice also when the party is the same but a stayer's switch cleared a pick or pin of theirs: their spot
        // changed without anyone leaving, and he set it by hand.
        if (partyChanged && !swap || !stale.isEmpty()) {
            String why = !classChanges.isEmpty() ? "class changed: " + classChanges
                    : departed.size() == 1 && joined.size() == 1 ? departed.get(0) + "'s class is not known"
                    : departed.size() + " left, " + joined.size() + " joined";
            outcome += ", reset notice (" + why + ")";
            showResetNotice();
        }
        outcome += ", playing " + playing;
        Map<String, DungeonClass> classesNow = new java.util.LinkedHashMap<>();
        Map<String, DungeonClass> tabNow = new java.util.LinkedHashMap<>();
        for (String n : party) {
            classesNow.put(n, PartyTracker.classOf(n));
            tabNow.put(n, PartyTracker.detectedClassOf(n));
        }
        cfg.setLastRunClasses(classesNow);
        cfg.setLastRunTabClasses(tabNow);
        cfg.setLastRunPlaying(playing);
        cfg.clearSetBeforeRun();
        cfg.setLastRunParty(party);
        cfg.save();
        inRun = true;
        runLevel = Minecraft.getInstance().level;
        midRunSeen = null;
        lastOutcome = outcome;
        runsProcessed++;
        LOGGER.info("[LeapRunMemory] run start: previous {}, party {}: {}", previous, party, outcome);
    }

    /** The chat line of the reset notice (testkit finds it in the chat window). */
    public static final String RESET_NOTICE = "The Leap Order was reset because the party changed. Update it with /leaporder.";
    private static volatile int noticesShown = 0;

    /** How many reset notices have been shown this session (testkit). */
    public static int noticesShown() {
        return noticesShown;
    }

    /** The reset notice: a title on screen and a chat line, at once (nothing waits on it). */
    private static void showResetNotice() {
        if (!LeapMenuConfig.getInstance().isShowResetNotice()) {
            return;
        }
        noticesShown++;
        Minecraft client = Minecraft.getInstance();
        Runnable show = () -> {
            McCompat.setTimes(client, 5, 60, 15);
            McCompat.setTitle(client, ModChat.colored("Leap Order reset", ThemeAccent.onDark(ThemeAccent.accent(ModChat.ORANGE))));
            McCompat.setSubtitle(client, ModChat.text("Update it with /leaporder"));
            ModChat.send("Leap Order", ModChat.text(RESET_NOTICE));
        };
        if (client.isSameThread()) {
            show.run();
        } else {
            client.execute(show);
        }
    }

    /** Clears the pins of everyone not in {@code keep}, adding each to {@code cleared} once. */
    private static void unpinOthers(LeapMenuConfig cfg, List<String> keep, List<String> cleared) {
        for (String name : cfg.allPinnedNames()) {
            if (!containsIgnoreCase(keep, name)) {
                cfg.unpinEverywhere(name);
                if (!containsIgnoreCase(cleared, name)) {
                    cleared.add(name);
                }
            }
        }
    }

    /** A teammate's class as recorded last run, else as the mod reads it now. */
    private static java.util.function.Function<String, DungeonClass> lastClassOf(Map<String, DungeonClass> lastClasses) {
        return n -> {
            DungeonClass c = lastClasses.get(n.toLowerCase(Locale.ROOT));
            return c != null ? c : PartyTracker.classOf(n);
        };
    }

    private static String selfName() {
        Minecraft client = Minecraft.getInstance();
        return client.player == null ? null : client.player.getGameProfile().name();
    }

    private static List<String> minus(List<String> a, List<String> b) {
        return a.stream().filter(n -> !containsIgnoreCase(b, n)).toList();
    }

    private static boolean containsIgnoreCase(List<String> names, String name) {
        return names.stream().anyMatch(name::equalsIgnoreCase);
    }
}
