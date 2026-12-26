package com.killer560.hub.splittimers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * Per-floor dungeon split timers. Layout:
 *
 * <pre>
 *   Blood Open    run start (Mort's line)              -> blood door opened (Watcher's greeting)
 *   Watcher       blood door opened                    -> last blood mob killed ("You have proven yourself.")
 *   Portal Entry  last blood mob killed                -> the boss's first line
 *   Boss Entry    the sum of those three
 *   ----------
 *   Maxor / Storm / Terminals / Goldor / Necron / Dragons (M7 only)
 *   Boss          the boss's first line                -> the run's "☠ Defeated" line
 *   ----------
 *   Total         the whole run
 *   Lag           how much of the run was server lag, in seconds
 * </pre>
 *
 * Every time reads "real (lagless)", e.g. "22.39s (19.59s)" - see {@link SplitLagClock} for "lagless". Floors other
 * than F7/M7 have one boss segment, so their boss section is a single row named after the boss.
 *
 * <p>Each split's NAME is the segment that STARTS at its trigger line (the model), so when split N's line fires
 * the chat message is "&lt;split N-1's name&gt; took X". The run is armed on "Starting in 1 second."; Mort's line
 * starts the clock, and if Mort's line never arrives (a changed line, a late join) the clock starts one second after
 * the arming line, the moment Mort normally speaks. A missed boundary line leaves its row out and the segment before
 * it runs on to the next line that did fire.
 *
 * <p>M7 Phase 5 extras ({@link P5Splits}), Core Entry Times ({@link CoreEntryTimes}) and Watcher Move
 * ({@link WatcherMoveTracker}) are optional blocks around this layout, each off by default.
 */
public final class SplitTimersFeature {

    static final Logger LOGGER = ModLog.get("killer560smod-splittimers");

    record SplitDef(Pattern pattern, String label) {
    }

    // The run's first line (Mort). Starts "Blood Open".
    private static final SplitDef RUN_START = def(
            "^\\[NPC\\] Mort: (?:Here, I found this map when I first entered the dungeon\\.|Right-click the Orb for spells, and Left-click \\(or Drop\\) to use your Ultimate!)$",
            "§2Blood Open");
    /** The blood door opening: the Watcher's greeting (one per floor) or Hypixel's own door line. Starts "Watcher". */
    static final SplitDef BLOOD_OPENED = def(
            "^\\[BOSS\\] The Watcher: (Congratulations, you made it through the Entrance\\.|Ah, you've finally arrived\\.|Ah, we meet again\\.\\.\\.|Ah, we meet again\\. As I foresaw\\.\\.\\.|So you made it this far\\.\\.\\. interesting\\.|You've managed to scratch and claw your way here, eh\\?|I'm starting to get tired of seeing you around here\\.\\.\\.|Oh\\.\\. hello\\?|Things feel a little more roomy now, eh\\?)$|^The BLOOD DOOR has been opened!$",
            "§cWatcher");
    /** The last blood mob dies and the Watcher lets the party through. Starts "Portal Entry". */
    static final SplitDef WATCHER_DONE = def(
            "^\\[BOSS\\] The Watcher: You have proven yourself\\. You may pass\\.$", "§dPortal Entry");
    /** The run's end line. Ends the last boss segment, the Boss row and the Total. */
    private static final SplitDef TOTAL = def(
            "^\\s*☠ Defeated (.+) in 0?([\\dhms ]+?)\\s*(\\(NEW RECORD!\\))?$", "§eTotal");
    /** The line the blood mobs start on ("Let's see how you handle this!" on F2, ~19 s before the usual one): readers take the first. */
    public static final Pattern WATCHER_FIGHT = Pattern.compile(
            "^\\[BOSS\\] The Watcher: Let's see how you (?:can )?handle this[.!]$");

    /** How many clear boundaries every floor's list starts with (Blood Open, Watcher, Portal Entry). */
    static final int CLEAR_COUNT = 3;

    // ---- F7 / M7 boss boundaries -------------------------------------------------------------------------------------
    private static final List<SplitDef> FLOOR7 = List.of(
            def("^\\[BOSS\\] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!$", "§5Maxor"),
            def("^\\[BOSS\\] Storm: Pathetic Maxor, just like expected\\.$", "§3Storm"),
            def("^\\[BOSS\\] Goldor: Who dares trespass into my domain\\?$", "§6Terminals"),
            def("^The Core entrance is opening!$", "§7Goldor"),
            // Necron's first line is either of these (Floor7Tracker takes both); the first to arrive starts the segment.
            def("^\\[BOSS\\] Necron: (?:Finally, I heard so much about you\\. The Eye likes you very much\\.|You went further than any human before, congratulations\\.)$",
                    "§cNecron"));
    /** M7 only: Phase 5, the dragons - Necron's death line or the Wither King's first line, whichever comes first
     *  ({@link com.killer560.hub.fastleap.Floor7Tracker#P5_START}). On F7 the Necron row runs on to the end. */
    private static final SplitDef DRAGONS = new SplitDef(com.killer560.hub.fastleap.Floor7Tracker.P5_START, "§4Dragons");

    // ---- other floors: the boss's first line, one row named after the boss -------------------------------------------
    private static final SplitDef FLOOR1 = def("^\\[BOSS\\] Bonzo: Gratz for making it this far, but I'm basically unbeatable\\.$", "§cBonzo");
    private static final SplitDef FLOOR2 = def("^\\[BOSS\\] Scarf: This is where the journey ends for you, Adventurers\\.$", "§cScarf");
    private static final SplitDef FLOOR3 = def("^\\[BOSS\\] The Professor: I was burdened with terrible news recently\\.\\.\\.$", "§cThe Professor");
    private static final SplitDef FLOOR4 = def("^\\[BOSS\\] Thorn: Welcome Adventurers! I am Thorn, the Spirit! And host of the Vegan Trials!$", "§cThorn");
    private static final SplitDef FLOOR5 = def("^\\[BOSS\\] Livid: Welcome, you've arrived right on time\\. I am Livid, the Master of Shadows\\.$", "§cLivid");
    private static final SplitDef FLOOR6 = def("^\\[BOSS\\] Sadan: So you made it all the way here\\.\\.\\. Now you wish to defy me\\? Sadan\\?!$", "§cSadan");

    private static SplitDef def(String regex, String label) { return new SplitDef(Pattern.compile(regex), label); }

    /** The boundary list for a floor ("F7", "M3", "E"): the three clear boundaries, the floor's boss boundaries, then
     *  Total. Empty when the floor is unknown or is the Entrance (no blood room, no boss split worth a layout). */
    static List<SplitDef> splitsForFloor(String floor) {
        if (floor == null || floor.length() < 2) return List.of();
        int number;
        try {
            number = Integer.parseInt(floor.substring(1));
        } catch (NumberFormatException e) {
            return List.of();
        }
        boolean master = floor.charAt(0) == 'M';
        List<SplitDef> boss = new ArrayList<>();
        switch (number) {
            case 1 -> boss.add(FLOOR1);
            case 2 -> boss.add(FLOOR2);
            case 3 -> boss.add(FLOOR3);
            case 4 -> boss.add(FLOOR4);
            case 5 -> boss.add(FLOOR5);
            case 6 -> boss.add(FLOOR6);
            case 7 -> {
                boss.addAll(FLOOR7);
                if (master) {
                    boss.add(DRAGONS);
                }
            }
            default -> {
                return List.of();
            }
        }
        List<SplitDef> all = new ArrayList<>(List.of(RUN_START, BLOOD_OPENED, WATCHER_DONE));
        all.addAll(boss);
        all.add(TOTAL);
        return List.copyOf(all);
    }

    private static final class RunState {
        List<SplitDef> splits = List.of();
        /** Wall-clock time each split's trigger line fired (0 = not yet). Parallel to {@link #splits}. */
        long[] timeMs = new long[0];
        /** {@link SplitLagClock#accumulatedLagMs()} snapshotted at the same instant as {@link #timeMs}[i]. */
        long[] lagMs = new long[0];
        /** When "Starting in 1 second." armed this run, and the lag clock then - the fallback run start. */
        long armedAtMs = 0L;
        long armedLagMs = 0L;
        /** When the score estimate first read 300 (0 = not yet), and the lag clock then: the chat line and HUD row. */
        long score300Ms = 0L;
        long score300LagMs = 0L;
    }

    /** One line of the layout. {@code lagLessMs} is -1 where it does not apply. */
    enum Kind { SEGMENT, DIVIDER, LAG }

    record SplitRow(String name, long timeMs, long lagLessMs, Kind kind) {
        static SplitRow segment(String name, long timeMs, long lagLessMs) {
            return new SplitRow(name, timeMs, lagLessMs, Kind.SEGMENT);
        }
    }

    private static RunState run = new RunState();
    /** Client ticks left before the end-of-run summary prints ({@code schedule(10)}); -1 = none. */
    private static int finishDelayTicks = -1;
    private static List<Component> pendingFinishMessages = List.of();

    private SplitTimersFeature() {
    }

    public static void register() {
        // ChatObserver, not Fabric CHAT/GAME: a mod can cancel a server line there and re-add its own copy, which
        // Fabric listeners never see. Every trigger is a full-line match, so a player's chat line can't match.
        ChatObserver.subscribe(SplitTimersFeature::onChatMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SplitTimersFeature", client -> tick()));
        SplitLagClock.register();
    }

    private static boolean wasInDungeon = false;
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();

    private static void resetAll() {
        run = new RunState();
        P5Splits.reset();
        WatcherMoveTracker.reset();
        CoreEntryTimes.reset();
    }

    private static void tick() {
        Minecraft client = Minecraft.getInstance();
        // Splits reset on any real level change, except a rejoin of the same run (DungeonRun).
        if (RUN.newRun(client.level)) {
            resetAll();
        }
        boolean inDungeon = DungeonState.isInDungeon();
        if (!inDungeon && wasInDungeon && !DungeonRun.holding()) {
            resetAll();
        }
        wasInDungeon = inDungeon;

        if (SplitTimersConfig.getInstance().isEnabled() || WatcherHelperConfig.getInstance().isEnabled()) {
            WatcherMoveTracker.tick();
        }
        if (SplitTimersConfig.getInstance().isCoreEntryActive()) {
            CoreEntryTimes.tick();
        }

        if (finishDelayTicks >= 0 && --finishDelayTicks < 0) {
            if (SplitTimersConfig.getInstance().isAnnounceInChat() && client.player != null) {
                for (Component line : pendingFinishMessages) {
                    client.player.sendSystemMessage(line);
                }
            }
            pendingFinishMessages = List.of();
        }
    }

    /** The Score Calculator's estimate wants to run for the 300 Score line or HUD row. */
    public static boolean score300Wanted() {
        SplitTimersConfig cfg = SplitTimersConfig.getInstance();
        return cfg.isEnabled() && (cfg.isScore300Split() || cfg.isScore300Hud());
    }

    /** Called with each new score estimate; the first 300 is kept (reset with the run). */
    public static void onScore(int total) {
        if (total >= 300 && run.score300Ms == 0L && SplitTimersConfig.getInstance().isEnabled()) {
            score300(System.currentTimeMillis(), SplitLagClock.accumulatedLagMs());
        }
    }

    /** 300 score reached at {@code now} with lag clock {@code lagNow}: run start to now, with and without lag. */
    static void score300(long now, long lagNow) {
        int first = firstRecorded();
        Minecraft client = Minecraft.getInstance();
        if (first < 0 || client.player == null) return;
        // A 300 first read after the run's end line counts as the end, so the finished HUD row never moves.
        int last = run.timeMs.length - 1;
        if (run.timeMs[last] != 0L) {
            now = run.timeMs[last];
            lagNow = run.lagMs[last];
        }
        run.score300Ms = now;
        run.score300LagMs = lagNow;
        if (!SplitTimersConfig.getInstance().isScore300Split()) return;
        long total = now - run.timeMs[first];
        Component line = Component.empty().append(segmentName("§a300 Score")).append(ModChat.text(" reached in "))
                .append(ModChat.value(formatTime(total))).append(ModChat.text(" with lag"));
        if (SplitLagClock.isTrustworthy()) {
            long lagless = Math.max(0L, total - Math.max(0L, lagNow - run.lagMs[first]));
            line = line.copy().append(ModChat.text(", ")).append(ModChat.value(formatTime(lagless))).append(ModChat.text(" without lag"));
        }
        client.player.sendSystemMessage(line.copy().append(ModChat.text(".")));
    }

    private static void onChatMessage(Component message) {
        if (!SplitTimersConfig.getInstance().isEnabled()) {
            // Split Timers off: only Core Entry's own three lines, when it is kept on its own.
            if (SplitTimersConfig.getInstance().isCoreEntryAlone()) {
                onCoreLine(ChatObserver.strip(message));
            }
            return;
        }
        // Stripped: real Hypixel lines can embed §-codes mid-word.
        onLine(ChatObserver.strip(message), System.currentTimeMillis());
    }

    /** The lines Core Entry reads, for when it runs without the splits: run start, the core opening, Necron's entry. */
    static void onCoreLine(String raw) {
        if ("Starting in 1 second.".equals(raw)) {
            CoreEntryTimes.reset();
        } else if ("The Core entrance is opening!".equals(raw)) {
            CoreEntryTimes.onCoreOpening();
        } else if ("[BOSS] Necron: You went further than any human before, congratulations.".equals(raw)) {
            CoreEntryTimes.onPhaseFourStarted();
        }
    }

    /** One chat line at {@code now}. Package-private so the testkit can drive a run with exact times. */
    static void onLine(String raw, long now) {
        if ("Starting in 1 second.".equals(raw)) {
            RunState fresh = new RunState();
            fresh.splits = splitsForFloor(DungeonState.getFloor());
            fresh.timeMs = new long[fresh.splits.size()];
            fresh.lagMs = new long[fresh.splits.size()];
            fresh.armedAtMs = now;
            fresh.armedLagMs = SplitLagClock.accumulatedLagMs();
            run = fresh;
            P5Splits.reset();
            WatcherMoveTracker.reset();
            CoreEntryTimes.reset();
            finishDelayTicks = -1;
            if (fresh.splits.isEmpty()) {
                LOGGER.warn("[SplitTimers] Run START line seen but NO splits resolved for floor={} (inDungeon={}) - nothing will be timed this run",
                        DungeonState.getFloor(), DungeonState.isInDungeon());
            }
            return;
        }

        // Side hooks, not splits: they must work whatever the split list holds.
        if (BLOOD_OPENED.pattern().matcher(raw).matches()) {
            WatcherMoveTracker.onBloodDoorOpened();
        } else if (WATCHER_FIGHT.matcher(raw).matches()) {
            WatcherMoveTracker.onDialogueEnd();
        } else if ("The Core entrance is opening!".equals(raw)) {
            CoreEntryTimes.onCoreOpening();
        } else if ("[BOSS] Necron: You went further than any human before, congratulations.".equals(raw)) {
            CoreEntryTimes.onPhaseFourStarted();
        }

        if (run.splits.isEmpty()) return;
        int index = -1;
        for (int i = 0; i < run.splits.size(); i++) {
            if (run.splits.get(i).pattern().matcher(raw).matches()) {
                index = i;
                break;
            }
        }
        if (index < 0 || run.timeMs[index] != 0L) return;
        // Mort's line never came: the run started when he normally speaks, 1 s after "Starting in 1 second.".
        if (index > 0 && run.timeMs[0] == 0L && run.armedAtMs > 0L) {
            run.timeMs[0] = run.armedAtMs + 1000L;
            run.lagMs[0] = run.armedLagMs;
            LOGGER.warn("[SplitTimers] Mort's line was not seen; run clock started 1 s after \"Starting in 1 second.\"");
        }
        run.timeMs[index] = now;
        run.lagMs[index] = SplitLagClock.accumulatedLagMs();
        SplitDef split = run.splits.get(index);

        for (int i = 0; i < index; i++) {
            if (run.timeMs[i] == 0L) {
                LOGGER.warn("[SplitTimers] OUT-OF-ORDER split line: \"{}\" (index {}) fired while \"{}\" (index {}) never did. Line: \"{}\"",
                        plainLabel(split), index, plainLabel(run.splits.get(i)), i, raw);
                break;
            }
        }

        if (index == 0) return;
        int prev = previousRecorded(index);
        if (prev < 0) {
            LOGGER.warn("[SplitTimers] SPLIT \"{}\" hit with no earlier split recorded - nothing to time. Line: \"{}\"",
                    plainLabel(split), raw);
            return;
        }
        long segment = now - run.timeMs[prev];
        long segmentLagless = Math.max(0L, segment - Math.max(0L, run.lagMs[index] - run.lagMs[prev]));
        boolean last = index == run.splits.size() - 1;

        Minecraft client = Minecraft.getInstance();
        if (!SplitTimersConfig.getInstance().isAnnounceInChat() || client.player == null) return;
        boolean lagless = SplitTimersConfig.getInstance().isLaglessTimes();
        Component tookLine = tookLine(run.splits.get(prev).label(),
                String.format(Locale.US, "%.2fs", segment / 1000.0) + laglessSuffix(lagless, segmentLagless, true), "!");
        if (!last) {
            client.player.sendSystemMessage(tookLine);
            return;
        }
        // The summary is snapshotted now and printed 10 ticks later, after Hypixel's own: the HUD layout without
        // dividers, then the optional extra blocks.
        List<Component> lines = new ArrayList<>();
        lines.add(tookLine);
        for (SplitRow row : layoutRows(now)) {
            switch (row.kind()) {
                case SEGMENT -> lines.add(tookLine(row.name(), formatTime(row.timeMs())
                        + laglessSuffix(lagless, row.lagLessMs(), false), "."));
                case LAG -> lines.add(Component.empty().append(segmentName(row.name())).append(ModChat.text(": "))
                        .append(ModChat.value(lagSeconds(row.timeMs()))).append(ModChat.text(".")));
                default -> {
                }
            }
        }
        SplitTimersConfig cfg = SplitTimersConfig.getInstance();
        for (String core : CoreEntryTimes.lines()) {
            lines.add(Component.empty().append(ModChat.text("Core ")).append(Component.literal(core)));
        }
        for (String p5 : P5Splits.lines(cfg.isP5DragonLines(), cfg.isP5RelicLines(), true)) {
            lines.add(Component.empty().append(ModChat.text("P5 ")).append(Component.literal(p5)));
        }
        pendingFinishMessages = lines;
        finishDelayTicks = 10;
    }

    /**
     * " (lagless)" after a time, or "": the lagless time in parentheses after the real one, only while Lagless Times
     * is on, the value exists ({@code >= 0}) and {@link SplitLagClock} has seen real server ticks.
     */
    static String laglessSuffix(boolean on, long laglessMs, boolean seconds) {
        if (!on || laglessMs < 0L || !SplitLagClock.isTrustworthy()) return "";
        return " (" + (seconds ? String.format(Locale.US, "%.2fs", SplitTimersConfig.shown(laglessMs) / 1000.0) : formatTime(laglessMs)) + ")";
    }

    /** "Watcher took 47.50s." - {@code label} is the HUD row's own label ("§cWatcher"), so the name is drawn in the
     *  segment's HUD color. */
    private static Component tookLine(String label, String time, String end) {
        return Component.empty().append(segmentName(label)).append(ModChat.text(" took "))
                .append(ModChat.value(time)).append(ModChat.text(end));
    }

    /** A segment label ("§5Maxor") as chat: the plain name in the color its leading section code gives it on the HUD.
     *  A label with no color code is light orange. */
    static MutableComponent segmentName(String label) {
        ChatFormatting color = null;
        for (int i = 0; i + 1 < label.length() && label.charAt(i) == '§'; i += 2) {
            ChatFormatting f = ChatFormatting.getByCode(label.charAt(i + 1));
            if (f != null && f.ordinal() < 16) {   // the 16 colors come first (BossChat.legacy)
                color = f;
            }
        }
        String name = plain(label);
        return color == null ? ModChat.value(name) : Component.literal(name).withStyle(color);
    }

    private static int previousRecorded(int index) {
        for (int i = index - 1; i >= 0; i--) {
            if (run.timeMs[i] != 0L) return i;
        }
        return -1;
    }

    private static int firstRecorded() {
        for (int i = 0; i < run.timeMs.length; i++) {
            if (run.timeMs[i] != 0L) return i;
        }
        return -1;
    }

    /** Index of the split whose segment is running right now (the latest recorded one), or -1 if the clock
     *  hasn't started or the final (Total) split already fired. */
    private static int currentIndex() {
        int latest = -1;
        for (int i = 0; i < run.timeMs.length; i++) {
            if (run.timeMs[i] != 0L) {
                latest = i;
            }
        }
        return latest == run.timeMs.length - 1 ? -1 : latest;
    }

    /** Time and lag at the end of segment {@code i}: the next recorded boundary, else the run's end, else now. */
    private static long[] segmentEnd(int i, long now, long nowLag) {
        for (int j = i + 1; j < run.timeMs.length; j++) {
            if (run.timeMs[j] != 0L) return new long[]{run.timeMs[j], run.lagMs[j]};
        }
        return new long[]{now, nowLag};
    }

    /** A span from boundary {@code from}'s time to {@code end}, as a row. */
    private static SplitRow span(String name, int from, long[] end) {
        long t = Math.max(0L, end[0] - run.timeMs[from]);
        long lagless = Math.max(0L, t - Math.max(0L, end[1] - run.lagMs[from]));
        return SplitRow.segment(name, t, lagless);
    }

    /**
     * The layout as rows: the clear segments that have started, Boss Entry (live until the boss
     * starts), a divider; once the boss has started its segments and, on F7/M7, the overall Boss row, another divider;
     * then Total and Lag. Empty before the run clock starts. The HUD draws exactly these; the end-of-run chat summary
     * prints them without the dividers.
     */
    static List<SplitRow> layoutRows(long now) {
        int n = run.splits.size();
        int first = firstRecorded();
        if (n == 0 || first < 0) return List.of();
        long nowLag = SplitLagClock.accumulatedLagMs();
        int last = n - 1;
        boolean ended = run.timeMs[last] != 0L;
        long[] runEnd = ended ? new long[]{run.timeMs[last], run.lagMs[last]} : new long[]{now, nowLag};
        SplitTimersConfig cfg = SplitTimersConfig.getInstance();
        List<SplitRow> out = new ArrayList<>();

        int bossStart = CLEAR_COUNT;
        for (int i = 0; i < Math.min(CLEAR_COUNT, last); i++) {
            if (run.timeMs[i] != 0L) {
                out.add(span(run.splits.get(i).label(), i, segmentEnd(i, now, nowLag)));
            }
            if (i == 1 && cfg.isWatcherMoveSplit()) {
                long watcherMoveMs = WatcherMoveTracker.getMoveMs();
                if (watcherMoveMs != 0L) {
                    // Not a split boundary, so it has no lag snapshot and no lagless time.
                    out.add(new SplitRow("§cWatcher Move", watcherMoveMs, -1L, Kind.SEGMENT));
                }
            }
        }
        boolean bossStarted = bossStart < last && run.timeMs[bossStart] != 0L;
        // Boss Entry: run start -> the boss's first line (live while the clear is still running).
        long[] bossEntryEnd = bossStarted ? new long[]{run.timeMs[bossStart], run.lagMs[bossStart]} : runEnd;
        out.add(span("§9Boss Entry", first, bossEntryEnd));

        if (bossStarted) {
            out.add(new SplitRow(DIVIDER_TEXT, 0L, -1L, Kind.DIVIDER));
            int bossRows = 0;
            for (int i = bossStart; i < last; i++) {
                if (run.timeMs[i] != 0L) {
                    out.add(span(run.splits.get(i).label(), i, segmentEnd(i, now, nowLag)));
                    bossRows++;
                }
            }
            // One boss segment (F1-F6) IS the boss time; F7/M7 get the overall row under their phases.
            if (last - bossStart > 1 || bossRows > 1) {
                out.add(span("§4Boss", bossStart, runEnd));
            }
        }
        out.add(new SplitRow(DIVIDER_TEXT, 0L, -1L, Kind.DIVIDER));
        out.add(span("§eTotal", first, runEnd));
        if (SplitLagClock.isTrustworthy()) {
            out.add(new SplitRow("§cLag", SplitLagClock.shownLag(runEnd[1] - run.lagMs[first]), -1L, Kind.LAG));
        }
        return out;
    }

    private static final String SCORE_ROW = "§a300 Score";

    /**
     * {@link #layoutRows} plus the HUD-only 300 Score row, counting until 300 and then fixed. It ends the clear block
     * when 300 came in the clear (or the clear is still running), else it sits under the boss rows.
     */
    static List<SplitRow> hudRows(long now) {
        List<SplitRow> rows = layoutRows(now);
        if (rows.isEmpty() || !SplitTimersConfig.getInstance().isScore300Hud()) return rows;
        int last = run.splits.size() - 1;
        long[] end = run.score300Ms != 0L ? new long[]{run.score300Ms, run.score300LagMs}
                : run.timeMs[last] != 0L ? new long[]{run.timeMs[last], run.lagMs[last]}
                : new long[]{now, SplitLagClock.accumulatedLagMs()};
        long bossAt = CLEAR_COUNT < last ? run.timeMs[CLEAR_COUNT] : 0L;
        boolean inClear = bossAt == 0L || run.score300Ms != 0L && run.score300Ms < bossAt;
        // The first divider closes the clear block; the last one opens Total.
        int at = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).kind() != Kind.DIVIDER) continue;
            at = i;
            if (inClear) break;
        }
        rows.add(at, span(SCORE_ROW, firstRecorded(), end));
        return rows;
    }

    /** "3.35s": lag is always shown in seconds. */
    static String lagSeconds(long ms) { return String.format(Locale.US, "%.2fs", SplitTimersConfig.shown(ms) / 1000.0); }

    /** "1h 2m 3.45s" (to the nearest 0.05 s with Tick Counting). */
    static String formatTime(long timeMs) {
        if (timeMs == 0L) return "0s";
        long remaining = SplitTimersConfig.shown(timeMs);
        long hours = remaining / 3600000L;
        remaining -= hours * 3600000L;
        long minutes = remaining / 60000L;
        remaining -= minutes * 60000L;
        return (hours > 0 ? hours + "h " : "") + (minutes > 0 ? minutes + "m " : "")
                + String.format(Locale.US, "%.2fs", remaining / 1000f);
    }

    private static String plain(String label) {
        String stripped = ChatFormatting.stripFormatting(label);
        return stripped != null ? stripped : label;
    }

    private static String plainLabel(SplitDef def) { return plain(def.label()); }

    /** For {@code RunSummaryFeature}/{@code TerminalTimersFeature}: the wall-clock moment the CURRENTLY running split
     *  segment began. 0 if no segment is running. */
    public static long getCurrentSegmentStartedAtMs() {
        int current = currentIndex();
        return current < 0 ? 0L : run.timeMs[current];
    }

    /** For Run Summary's tick time (the lagless clock): the lag total at the running segment's start, the run's start, and
     *  now; each -1 when there is none or no per-tick server clock was trusted. Tick time = real time minus lag. */
    public static long getCurrentSegmentStartLagMs() {
        int current = currentIndex();
        return current < 0 || !SplitLagClock.isTrustworthy() ? -1L : run.lagMs[current];
    }

    public static long getRunStartLagMs() {
        int first = firstRecorded();
        return first < 0 || !SplitLagClock.isTrustworthy() ? -1L : run.lagMs[first];
    }

    public static long lagNowMs() {
        return SplitLagClock.isTrustworthy() ? SplitLagClock.accumulatedLagMs() : -1L;
    }

    /** For {@code autokick.AutoKickFeature}: the wall-clock moment this run's clock started, or 0. */
    public static long getRunStartedAtMs() {
        int first = firstRecorded();
        return first < 0 ? 0L : run.timeMs[first];
    }

    /** The plain name of the segment currently in progress - e.g. "Terminals" from Goldor's "Who dares trespass"
     *  line until "The Core entrance is opening!". Null if no segment is running. */
    public static String getCurrentSegmentLabel() {
        int current = currentIndex();
        return current < 0 ? null : plainLabel(run.splits.get(current));
    }

    /** A strikethrough run of spaces - a plain horizontal divider without knowing the font's pixel widths. */
    static final String DIVIDER_TEXT = "§8§m" + " ".repeat(34);

    public static final class SplitTimersHudElement extends BasicHud {
        public SplitTimersHudElement() {
            super("split_timers", "Split Timers", 10, 240);
        }

        /** In game, never on top of the Dungeon Map (and its Extra Info lines): see {@link com.killer560.hub.hud.HudAvoid}.
         *  In the HUD editor its own saved position, which this never changes. */
        @Override
        public int[] layoutPosition() {
            if (HudVisibility.editorOpen()) return null;
            return com.killer560.hub.hud.HudAvoid.clear(this, "live_map");
        }

        private static final int SPLIT_COLUMN_WIDTH = 160;

        /** One drawn line: its text and where it goes, relative to the element's top-left. */
        private record Line(String text, int dx, int dy, String time, int timeDx, int timeW) {
            Line(String text, int dx, int dy) {
                this(text, dx, dy, null, 0, 0);
            }
        }

        /** A "name§f: time" row split once and measured once, for the name and time columns.
         *  Keyed by the row text, so a finished row costs one lookup a frame; bounded. */
        private record Parts(String name, String time, int nameW, int timeW) {
        }

        private static final Map<String, Parts> PARTS = new HashMap<>();
        private static final String NAME_TIME_SEP = "§f: ";
        private static final int TIME_GAP = 6;

        private static Parts parts(String text) {
            Parts p = PARTS.get(text);
            if (p == null) {
                int i = text.indexOf(NAME_TIME_SEP);
                net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
                String name = i < 0 ? text : text.substring(0, i);
                String time = i < 0 ? null : text.substring(i + NAME_TIME_SEP.length());
                p = new Parts(name, time, font.width(name), time == null ? 0 : font.width(time));
                if (PARTS.size() > 96) PARTS.clear();
                PARTS.put(text, p);
            }
            return p;
        }

        /** Adds {@code texts} down from {@code y} at {@code dx}: names left-aligned in one column, times right-aligned in
         *  one column (widest name + a gap + widest time). Rows with no "name: time" shape draw as they are. Returns the
         *  next y. */
        private static int addAligned(List<Line> out, List<String> texts, int dx, int y) {
            int nameW = 0;
            int timeW = 0;
            for (String t : texts) {
                Parts p = parts(t);
                if (p.time() != null) {
                    nameW = Math.max(nameW, p.nameW());
                    timeW = Math.max(timeW, p.timeW());
                }
            }
            for (String t : texts) {
                Parts p = parts(t);
                out.add(p.time() == null ? new Line(t, dx, y)
                        : new Line(p.name(), dx, y, p.time(), dx + nameW + TIME_GAP + timeW - p.timeW(), p.timeW()));
                y += ROW_HEIGHT;
            }
            return y;
        }

        private static boolean inEditor() {
            return McCompat.screen(Minecraft.getInstance()) instanceof com.killer560.hub.hud.HudEditorScreen;
        }

        /**
         * Every line this element draws right now, placed. render() draws exactly this list and width()/height()
         * measure exactly this list, so the HUD editor's box is the drawn text and nothing else. In the editor the
         * split block is a sample M7 run, so the whole layout can be positioned before a run.
         */
        private static List<Line> layout() {
            // width(), height() and render() each ask for the layout every frame; build it once per ~8 ms (times show
            // to 0.01 s) on the render thread instead of three times.
            long nanos = System.nanoTime();
            boolean editor = inEditor();
            if (editor == cachedEditor && nanos - cachedAtNanos < LAYOUT_CACHE_NANOS && Minecraft.getInstance().isSameThread()) {
                return cachedLayout;
            }
            List<Line> built = buildLayout(editor);
            if (Minecraft.getInstance().isSameThread()) {
                cachedLayout = built;
                cachedEditor = editor;
                cachedAtNanos = nanos;
            }
            return built;
        }

        private static final long LAYOUT_CACHE_NANOS = 8_000_000L;
        private static List<Line> cachedLayout = List.of();
        private static boolean cachedEditor;
        private static long cachedAtNanos = Long.MIN_VALUE / 2;

        private static List<Line> buildLayout(boolean editor) {
            List<Line> out = new ArrayList<>();
            int lineY = 0;
            if (!SplitTimersConfig.getInstance().isEnabled()) {
                // Core Entry on its own (Show With Splits Off): its rows alone, where the splits would start.
                addAligned(out, coreAndSlowest(), 0, lineY);
                return out;
            }
            List<String> rows = editor ? editorRows() : rowTexts(hudRows(System.currentTimeMillis()));
            lineY = addAligned(out, rows, 0, lineY);
            lineY = addAligned(out, MelodyLost.splitLines(), 0, lineY);
            boolean right = SplitTimersConfig.getInstance().isP5LinesRight();
            int p5X = right ? SPLIT_COLUMN_WIDTH : 0;
            int p5Y = addAligned(out, p5Lines(), p5X, right ? 0 : lineY);
            int extraY = right ? lineY : p5Y;
            List<String> cores = coreLines();
            if ((!cores.isEmpty() || !slowestCoreLine().isEmpty()) && !rows.isEmpty()) {
                // A divider above the core entry times, like the ones between the split sections.
                out.add(new Line(DIVIDER_TEXT, 0, extraY));
                extraY += ROW_HEIGHT;
            }
            addAligned(out, coreAndSlowest(), 0, extraY);
            return out;
        }

        private static List<String> coreAndSlowest() {
            List<String> slow = slowestCoreLine();
            if (slow.isEmpty()) return coreLines();
            List<String> all = new ArrayList<>(coreLines());
            all.addAll(slow);
            return all;
        }

        @Override
        public int width() {
            net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
            int w = 0;
            for (Line line : layout()) {
                w = Math.max(w, line.time() != null ? line.timeDx() + line.timeW() : line.dx() + font.width(line.text()));
            }
            return Math.max(20, w);
        }

        @Override
        public int height() {
            int h = 0;
            for (Line line : layout()) {
                h = Math.max(h, line.dy() + ROW_HEIGHT);
            }
            return Math.max(ROW_HEIGHT, h);
        }

        /** Tighter than vanilla's 9px line height would allow overlap; this is the least padding that still
         *  reads cleanly at scale 1. */
        private static final int ROW_HEIGHT = 9;

        /** The layout rows as HUD text. */
        static List<String> rowTexts(List<SplitRow> rows) {
            boolean lagless = SplitTimersConfig.getInstance().isLaglessTimes() && SplitLagClock.isTrustworthy();
            // A finished split's row reads the same every frame, so its text is reused while the row and the lagless
            // switch are unchanged (saves a String.format per row per frame). Render thread only.
            boolean ticks = SplitTimersConfig.getInstance().isTickCounting();
            boolean reuse = lagless == lastRowsLagless && ticks == lastRowsTicks && Minecraft.getInstance().isSameThread();
            List<String> out = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                SplitRow row = rows.get(i);
                if (reuse && i < lastRows.size() && row.equals(lastRows.get(i))) {
                    out.add(lastRowTexts.get(i));
                    continue;
                }
                out.add(switch (row.kind()) {
                    case DIVIDER -> row.name();
                    case LAG -> row.name() + "§f: " + lagSeconds(row.timeMs());
                    case SEGMENT -> row.name() + "§f: " + formatTime(row.timeMs())
                            + (lagless && row.lagLessMs() >= 0L ? " §7(" + formatTime(row.lagLessMs()) + ")" : "");
                });
            }
            if (Minecraft.getInstance().isSameThread()) {
                lastRows = rows;
                lastRowTexts = out;
                lastRowsLagless = lagless;
                lastRowsTicks = ticks;
            }
            return out;
        }

        private static List<SplitRow> lastRows = List.of();
        private static List<String> lastRowTexts = List.of();
        private static boolean lastRowsLagless;
        private static boolean lastRowsTicks;

        /** A finished M7 run, for positioning the element in the HUD editor. */
        private static List<String> editorRows() {
            boolean lagless = SplitTimersConfig.getInstance().isLaglessTimes();
            String[][] sample = {
                    {"§2Blood Open", "22.39s", "19.59s"}, {"§cWatcher", "34.10s", "33.20s"},
                    {"§dPortal Entry", "6.05s", "5.90s"}, {"§9Boss Entry", "1m 2.54s", "58.69s"}, null,
                    {"§5Maxor", "28.40s", "27.95s"}, {"§3Storm", "40.12s", "39.70s"}, {"§6Terminals", "38.55s", "37.10s"},
                    {"§7Goldor", "12.30s", "12.05s"}, {"§cNecron", "31.80s", "31.25s"}, {"§4Dragons", "1m 5.20s", "1m 4.40s"},
                    {"§4Boss", "3m 36.37s", "3m 32.45s"}, null, {"§eTotal", "4m 38.91s", "4m 31.14s"}};
            List<String> out = new ArrayList<>();
            for (String[] s : sample) {
                out.add(s == null ? DIVIDER_TEXT : s[0] + "§f: " + s[1] + (lagless ? " §7(" + s[2] + ")" : ""));
            }
            out.add("§cLag§f: 7.77s");
            if (SplitTimersConfig.getInstance().isScore300Hud()) {
                // Under Boss, above the divider and Total.
                out.add(out.size() - 3, SCORE_ROW + "§f: 4m 20.15s" + (lagless ? " §7(4m 12.60s)" : ""));
            }
            return out;
        }

        /** F7/M7 "time to enter the core after terms" rows ({@link CoreEntryTimes}). In the HUD editor a
         *  sample is shown while the toggle is on, so the block can be positioned. */
        private static List<String> coreLines() {
            if (!SplitTimersConfig.getInstance().isCoreEntryTimes()) return List.of();
            return inEditor() ? CoreEntryTimes.editorLines() : CoreEntryTimes.lines();
        }

        /** M7 Phase 5 dragon/relic lines ({@link P5Splits}). In the HUD editor a sample is shown while
         *  either toggle is on, so the column can be positioned before a run. */
        private static List<String> p5Lines() {
            SplitTimersConfig cfg = SplitTimersConfig.getInstance();
            if (!cfg.isP5DragonLines() && !cfg.isP5RelicLines()) return List.of();
            if (inEditor()) {
                List<String> out = new ArrayList<>();
                if (cfg.isP5DragonLines()) {
                    out.add("§5Purple §8#1§f: 11.35s");
                    out.add("§cRed §8#1§f: §79.80s");
                }
                if (cfg.isP5RelicLines()) {
                    out.add("§3Relic Spawn§f: 1.90s");
                    out.add("§6Orange Relic§f: 8.45s");
                }
                return out;
            }
            return P5Splits.lines(cfg.isP5DragonLines(), cfg.isP5RelicLines(), false);
        }

        /** The slowest person into the core and their time, at the bottom of the timers. Independent of Core Entry's
         *  chat/party announce toggles. */
        private static List<String> slowestCoreLine() {
            if (!SplitTimersConfig.getInstance().isCoreEntrySlowestHud()) return List.of();
            if (inEditor()) return List.of("§6Slowest§f: §cTeammate§f: 6.20s");
            String line = CoreEntryTimes.slowestHudLine();
            return line == null ? List.of() : List.of("§6Slowest§f: " + line);
        }

        @Override
        public boolean isEnabledInSettings() {
            return SplitTimersConfig.getInstance().isEnabled() || SplitTimersConfig.getInstance().isCoreEntryAlone();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            if (!isEnabledInSettings() || HudVisibility.hidesHud() || DungeonRun.holding() && !inEditor()) return;
            List<Line> lines = layout();
            boolean shadow = com.killer560.hub.hud.HudTextStyle.shadow(id(), false);
            for (Line line : lines) {
                graphics.text(Minecraft.getInstance().font, line.text(), x + line.dx(), y + line.dy(), 0xFFFFFFFF, shadow);
                if (line.time() != null) {
                    graphics.text(Minecraft.getInstance().font, line.time(), x + line.timeDx(), y + line.dy(), 0xFFFFFFFF, shadow);
                }
            }
            if (!lines.isEmpty()) {
                HudSeen.markDrawn(id());
            }
        }
    }
}
