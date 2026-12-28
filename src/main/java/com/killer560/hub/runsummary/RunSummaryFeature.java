package com.killer560.hub.runsummary;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.runstats.PlayerRunStats;
import com.killer560.hub.runstats.RunStatsTracker;
import com.killer560.hub.scorecalc.ScoreCalculator;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.sharesite.ShareToWebsite;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.splittimers.SplitTimersConfig;
import com.killer560.hub.splittimers.SplitTimersFeature;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dungeon Run Summary: one record per finished run, kept in {@link RunHistoryStore} and viewable from
 * {@code gui/tab/RunSummaryTab}. Informational only: it reads chat, the tab list and other features' public state.
 * <ul>
 * <li><b>Per-phase splits</b> come from {@link SplitTimersFeature#getCurrentSegmentLabel()} /
 * {@link SplitTimersFeature#getCurrentSegmentStartedAtMs()}, polled every tick, so splits are only recorded while Split
 * Timers is enabled.</li>
 * <li><b>The score estimate</b> is {@code ScoreCalculatorFeature.currentResult()}, sampled every tick and kept as it stood
 * when the run ended (it returns null once out of the dungeon).</li>
 * <li><b>Class and party size</b> are {@code leapmenu/PartyTracker.selfClass()} / {@code teammates()}.</li>
 * <li><b>End-of-run detection</b> is Split Timers' "Defeated ... in ..." Total line and {@code DungeonQueueFeature}'s
 * "&gt; EXTRA STATS &lt;" line; Hypixel's "Team Score: N (S+)" is read as {@code ScoreCalculatorFeature} reads it.</li>
 * </ul>
 * The raw counters no feature exposes (secrets found, crypts, deaths, failed puzzles) are read off the dungeon tab list with
 * the same anchored patterns {@code ScoreCalculatorFeature} uses.
 */
public final class RunSummaryFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-runsummary");
    public static final String FEATURE = "Run Summary";

    /** Split Timers' own run-arm line, matched by exact equality exactly as it does. */
    private static final String RUN_START_LINE = "Starting in 1 second.";
    /** Split Timers' TOTAL split line. */
    private static final Pattern DEFEATED =
            Pattern.compile("^\\s*☠ Defeated (.+) in 0?([\\dhms ]+?)\\s*(\\(NEW RECORD!\\))?$");
    /** Auto Requeue's own end-of-run trigger. */
    private static final Pattern EXTRA_STATS = Pattern.compile("(?m)^\\s*> EXTRA STATS <\\s*$");
    /** Same line ScoreCalculatorFeature matches (it only logs it). */
    private static final Pattern TEAM_SCORE = Pattern.compile("^\\s*Team Score: ([\\d,]{1,15}) \\(([A-DS+]+)\\)");
    /** Same completion line TerminalTimersFeature times, with its optional already-annotated suffix. */
    private static final Pattern DEVICE_COMPLETE =
            Pattern.compile("^(\\w{1,16}) (activated|completed) a (terminal|lever|device)! \\((\\d{1,9})/(\\d{1,9})\\)(?:\\s.*)?$");

    // Tab list - the same anchored lines ScoreCalculatorFeature reads.
    private static final Pattern TAB_SECRETS_COUNT = Pattern.compile("^\\s*Secrets Found: (\\d+)\\s*$");
    private static final Pattern TAB_CRYPTS = Pattern.compile("^\\s*Crypts: (\\d+)\\s*$");
    private static final Pattern TAB_DEATHS = Pattern.compile("^\\s*(?:Team )?Deaths: \\(?(\\d+)\\)?\\s*$");
    private static final Pattern TAB_PUZZLE_COUNT = Pattern.compile("^\\s*Puzzles: \\((\\d+)\\)\\s*$");
    private static final Pattern TAB_PUZZLE = Pattern.compile("^\\s*(\\w+(?: \\w+)*|\\?\\?\\?): \\[([✖✔✦])] ?(?:\\((\\w+)\\))?\\s*$");
    /** Same dungeon party row {@code leapmenu/PartyTracker} reads: "[lvl] Name (Class Lvl)". */
    private static final Pattern TAB_PARTY =
            Pattern.compile("^\\[\\d+] (?:\\[[^]]+] )*([A-Za-z0-9_]{1,16}) .*\\((\\w+)(?: (\\w+))?\\)$");

    /** Ticks after the end-of-run line before the record is assembled, long enough for Hypixel's score block (printed after "> EXTRA STATS <") to arrive. */
    private static final int FINISH_DELAY_TICKS = 100;
    private static final int FINISH_DELAY_AFTER_SCORE_TICKS = 20;
    private static final long DEVICE_DEDUPE_MS = 500L;

    private static boolean active = false;
    private static long runStartMs = 0L;
    private static long runEndMs = 0L;
    private static String floor = null;
    private static String hypixelTime = null;
    private static boolean hypixelNewRecord = false;
    private static int hypixelScore = RunRecord.UNKNOWN_INT;
    private static String hypixelRank = null;
    private static final List<RunRecord.Split> SPLITS = new ArrayList<>();
    private static final List<RunRecord.Device> DEVICES = new ArrayList<>();
    private static String currentSplitLabel = null;
    private static long currentSplitStartMs = 0L;
    /** Split Timers' lag total at the running split's start and at the end-of-run line (-1 unknown): tick time = real - lag. */
    private static long currentSplitStartLag = -1L;
    private static long runEndLag = -1L;
    /** First and latest party size read this run, and whether a read ever differed from the one before. */
    private static int partyFirst = RunRecord.UNKNOWN_INT;
    private static int partyLast = RunRecord.UNKNOWN_INT;
    private static boolean partyChanged = false;
    private static ScoreCalculator.Result lastEstimate = null;
    private static int secretsFound = RunRecord.UNKNOWN_INT;
    /** The Stats block's "Secrets Found: N", the player's OWN count (secretsFound is the tab list's team total). */
    private static int ownSecrets = RunRecord.UNKNOWN_INT;
    private static int crypts = RunRecord.UNKNOWN_INT;
    private static int deaths = RunRecord.UNKNOWN_INT;
    private static int puzzleCount = RunRecord.UNKNOWN_INT;
    private static int puzzlesFailed = RunRecord.UNKNOWN_INT;
    private static String dungeonClass = null;
    private static int partySize = RunRecord.UNKNOWN_INT;
    /** Last map worth keeping, re-taken once a second while the dungeon is being scanned (see pollMap). */
    private static RunRecord.MapSnapshot mapSnapshot = null;
    /** Class level per lower-case IGN, straight off the dungeon tab list. */
    private static final java.util.Map<String, Integer> CLASS_LEVELS = new java.util.LinkedHashMap<>();
    private static final java.util.Map<String, String> TAB_NAMES = new java.util.LinkedHashMap<>();

    /** A world change this soon after the start line is the dungeon loading, not a leave. */
    private static final long START_WORLD_SWAP_MS = 10_000L;
    private static int finishDelayTicks = -1;
    private static int pollCounter = 0;
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static String lastDevicePlain = null;
    private static long lastDeviceAtMs = 0L;

    private RunSummaryFeature() {
    }

    public static void register() {
        LiveMapFeature.addScanConsumer("RunSummary", RunSummaryFeature::tracked);
        ChatObserver.subscribe(RunSummaryFeature::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("RunSummaryFeature.tick", RunSummaryFeature::tick));
    }


    /** Run Summary or the Carry Tracker wants the whole record, not only what sharing needs. */
    private static boolean tracked() {
        return RunSummaryConfig.getInstance().isEnabled() || com.killer560.hub.carrytracker.CarryTracker.tracking();
    }

    private static void tick(Minecraft client) {
        if (finishDelayTicks >= 0 && --finishDelayTicks < 0) {
            finishRun();
            return;
        }
        // Share To Website needs only the run's floor, time and end lines, not the polls below.
        boolean full = tracked();
        if (!full && !ShareToWebsite.active()) return;
        if (RUN.newRun(client.level)) {
            if (active) {
                if (runEndMs > 0L) {
                    // The end-of-run line was already seen (Auto Requeue or a warp beat the assembly delay): keep the completed run.
                    LOGGER.info("[RunSummary] World changed after the run ended - saving it now (floor={})", floor);
                    finishRun();
                } else if (System.currentTimeMillis() - runStartMs < START_WORLD_SWAP_MS) {
                    // "Starting in 1 second." arrives as the dungeon world loads, so the swap lands right after the start
                    // line: keep that run (12-04: M7 16:32:05 was discarded here and never stored).
                    LOGGER.info("[RunSummary] World swap {} ms after the run started - keeping it (floor={})", System.currentTimeMillis() - runStartMs, floor);
                } else {
                    LOGGER.info("[RunSummary] World changed before the run ended - discarding the partial record (floor={})", floor);
                    resetRun();
                }
            }
        }
        if (!active) return;
        String liveFloor = DungeonState.getFloor();
        if (liveFloor != null && !liveFloor.isBlank()) {
            floor = liveFloor;
        }
        if (!full) {
            // Sharing alone: the Terminals split (P3), tick times and the party size (solo) the website's boards need.
            pollSplits();
            if (++pollCounter >= 20) {
                pollCounter = 0;
                readParty();
            }
            return;
        }
        pollSplits();
        ScoreCalculator.Result estimate = ScoreCalculatorFeature.currentResult();
        if (estimate != null) {
            lastEstimate = estimate;
        }
        if (++pollCounter >= 20) {
            pollCounter = 0;
            readTabList(client);
            readParty();
            pollMap();
        }
    }

    /**
     * Taken once a second from {@code livemap/DungeonLayout} (a cached per-tick snapshot, so a read, not a re-scan) and kept
     * as the last non-empty one, because the boss room replaces the map by the time the record is assembled.
     */
    private static void pollMap() {
        if (!DungeonState.isInDungeon()) return;
        try {
            RunRecord.MapSnapshot snapshot = snapshotMap(com.killer560.hub.livemap.DungeonLayout.current());
            if (snapshot == null) return;
            // Keep the richest map seen: a late warp can reset the grid to a handful of rooms. A rotation the live
            // map read earlier is kept when a later read of the same room has none (its marker went unread).
            if (mapSnapshot == null || snapshot.rooms().size() >= mapSnapshot.rooms().size()) {
                mapSnapshot = keepRotations(snapshot, mapSnapshot);
            }
        } catch (Exception e) {
            LOGGER.debug("[RunSummary] Map snapshot failed", e);
        }
    }

    /**
     * The map as {@code layout} has it, with each room's DATABASE rotation as the live map read it, or null when nothing is
     * scanned. Public for the testkit, which takes one off a sim floor and replays it.
     */
    public static RunRecord.MapSnapshot snapshotMap(com.killer560.hub.livemap.DungeonLayout layout) {
        int roomCount = layout.roomCount();
        if (roomCount <= 0) return null;
        int cells = RunRecord.MapSnapshot.GRID * RunRecord.MapSnapshot.GRID;
        int[] rooms = new int[cells];
        int[] doors = new int[cells];
        for (int i = 0; i < cells; i++) {
            rooms[i] = layout.roomOfCell(i);
            int type = layout.doorType(i);
            doors[i] = type == 0 ? 0 : type | (layout.isLocked(i) ? RunRecord.MapSnapshot.LOCKED_BIT : 0);
        }
        List<RunRecord.MapRoom> roomList = new ArrayList<>(roomCount);
        for (int id = 0; id < roomCount; id++) {
            com.killer560.hub.roomdatabase.RoomEntry entry = layout.entry(id);
            int[] clay = layout.clayRotation(id);
            int rotation = clay != null && clay.length >= 3 ? Math.floorMod(clay[2], 360)
                    : RunRecord.MapRoom.UNKNOWN_ROTATION;
            if (rotation % 90 != 0) {
                rotation = RunRecord.MapRoom.UNKNOWN_ROTATION;
            }
            roomList.add(new RunRecord.MapRoom(layout.name(id), entry == null ? null : entry.type, rotation));
        }
        return new RunRecord.MapSnapshot(rooms, doors, roomList);
    }

    /** {@code fresh}, with any room it has no rotation for taking the one {@code older} read for the same name. */
    private static RunRecord.MapSnapshot keepRotations(RunRecord.MapSnapshot fresh, RunRecord.MapSnapshot older) {
        if (older == null) return fresh;
        java.util.Map<String, Integer> known = new java.util.HashMap<>();
        for (RunRecord.MapRoom r : older.rooms()) {
            if (r.name() != null && r.rotation() >= 0) {
                known.putIfAbsent(r.name(), r.rotation());
            }
        }
        List<RunRecord.MapRoom> rooms = new ArrayList<>(fresh.rooms().size());
        for (RunRecord.MapRoom r : fresh.rooms()) {
            Integer rot = r.rotation() < 0 && r.name() != null ? known.get(r.name()) : null;
            rooms.add(rot == null ? r : new RunRecord.MapRoom(r.name(), r.type(), rot));
        }
        return new RunRecord.MapSnapshot(fresh.roomOfCell(), fresh.doorOfCell(), rooms);
    }

    private static final boolean SPLIT_TIMERS = com.killer560.hub.modules.Modules.installed("splittimers");

    private static long lagNowMs() {
        return SPLIT_TIMERS ? SplitTimersFeature.lagNowMs() : -1L;
    }

    /** Closes a split segment whenever Split Timers moves on, from that feature's own public getters. */
    private static void pollSplits() {
        // After the end line Split Timers may still report the segment just closed, which would add it twice.
        if (!SPLIT_TIMERS || runEndMs > 0L) return;
        String label = SplitTimersFeature.getCurrentSegmentLabel();
        long start = SplitTimersFeature.getCurrentSegmentStartedAtMs();
        if (label == null || start <= 0L) return;
        if (label.equals(currentSplitLabel) && start == currentSplitStartMs) return;
        long startLag = SplitTimersFeature.getCurrentSegmentStartLagMs();
        closeCurrentSplit(start, startLag);
        currentSplitLabel = label;
        currentSplitStartMs = start;
        currentSplitStartLag = startLag;
    }

    /** Tick time of a span: real time minus the lag inside it, or -1 when either lag mark is unknown. */
    private static long tickMs(long ms, long startLag, long endLag) {
        return startLag < 0L || endLag < startLag ? RunRecord.UNKNOWN_LONG : Math.max(0L, ms - (endLag - startLag));
    }

    private static void closeCurrentSplit(long endMs, long endLag) {
        if (currentSplitLabel != null && currentSplitStartMs > 0L && endMs > currentSplitStartMs) {
            long ms = endMs - currentSplitStartMs;
            SPLITS.add(new RunRecord.Split(currentSplitLabel, ms, tickMs(ms, currentSplitStartLag, endLag)));
        }
        currentSplitLabel = null;
        currentSplitStartMs = 0L;
        currentSplitStartLag = -1L;
    }

    private static void readTabList(Minecraft client) {
        if (client.getConnection() == null) return;
        int failed = 0;
        boolean sawPuzzleHeader = false;
        boolean sawPuzzleRow = false;
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String plain = com.killer560.hub.util.TabText.plain(info);
            if (plain == null || plain.isBlank()) continue;
            Matcher m;
            if ((m = TAB_SECRETS_COUNT.matcher(plain)).matches()) {
                secretsFound = parseInt(m.group(1), secretsFound);
            } else if ((m = TAB_CRYPTS.matcher(plain)).matches()) {
                crypts = parseInt(m.group(1), crypts);
            } else if ((m = TAB_DEATHS.matcher(plain)).matches()) {
                deaths = parseInt(m.group(1), deaths);
            } else if ((m = TAB_PUZZLE_COUNT.matcher(plain)).matches()) {
                puzzleCount = parseInt(m.group(1), puzzleCount);
                sawPuzzleHeader = true;
            } else if ((m = TAB_PUZZLE.matcher(plain)).matches()) {
                sawPuzzleRow = true;
                if ("✖".equals(m.group(2))) {
                    failed++;
                }
            } else if ((m = TAB_PARTY.matcher(plain.trim())).matches()) {
                // "DEAD"/"EMPTY" rows carry no class level - keep whatever was read before, like PartyTracker.
                String key = m.group(1).toLowerCase(Locale.US);
                TAB_NAMES.putIfAbsent(key, m.group(1));
                Integer level = romanOrNumber(m.group(3));
                if (level != null) {
                    CLASS_LEVELS.put(key, level);
                }
            }
        }
        if (sawPuzzleHeader || sawPuzzleRow) {
            puzzlesFailed = failed;
        }
    }

    /**
     * The party as the run log stores it: one row per member keyed on UUID (not the IGN), with the per-player numbers from
     * {@code runstats/RunStatsTracker} merged in by name. The UUID comes from the tab-list entry for that IGN; a member
     * whose entry cannot be found is stored with a null UUID and their recorded name.
     */
    private static List<RunRecord.PartyMember> buildPartyRows(Minecraft client) {
        java.util.Map<String, PlayerRunStats> stats = new java.util.LinkedHashMap<>();
        try {
            for (PlayerRunStats row : RunStatsTracker.buildRows(client)) {
                stats.put(row.name().toLowerCase(Locale.US), row);
            }
        } catch (Exception e) {
            LOGGER.debug("[RunSummary] Run Stats rows unavailable", e);
        }
        // Case-insensitive dedupe: the tab list, Run Stats and PartyTracker can each spell the same IGN differently.
        java.util.Map<String, String> names = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, String> e : TAB_NAMES.entrySet()) {
            names.putIfAbsent(e.getKey(), e.getValue());
        }
        for (PlayerRunStats row : stats.values()) {
            names.putIfAbsent(row.name().toLowerCase(Locale.US), row.name());
        }
        if (client.player != null) {
            String self = client.player.getGameProfile().name();
            names.putIfAbsent(self.toLowerCase(Locale.US), self);
        }
        for (String teammate : PartyTracker.teammates()) {
            names.putIfAbsent(teammate.toLowerCase(Locale.US), teammate);
        }
        List<RunRecord.PartyMember> out = new ArrayList<>();
        for (String name : names.values()) {
            String key = name.toLowerCase(Locale.US);
            PlayerRunStats row = stats.get(key);
            DungeonClass cls = PartyTracker.classOf(name);
            Integer level = CLASS_LEVELS.get(key);
            // The room names behind the counts, for the sim's run detail page and the run log.
            List<List<String>> roomNames = List.of(List.of(), List.of());
            try {
                if (row != null && row.hasRooms()) {
                    roomNames = RunStatsTracker.roomBreakdown(name);
                }
            } catch (Exception e) {
                LOGGER.debug("[RunSummary] Room names unavailable for {}", name, e);
            }
            out.add(new RunRecord.PartyMember(
                    uuidOf(client, name),
                    name,
                    cls != null ? cls.displayName() : (row != null && row.dungeonClass() != null
                            ? row.dungeonClass().displayName() : null),
                    level == null ? RunRecord.UNKNOWN_INT : level,
                    row != null ? row.soloRooms() : RunRecord.UNKNOWN_INT,
                    row != null ? row.stackedRooms() : RunRecord.UNKNOWN_INT,
                    row != null ? row.secrets() : RunRecord.UNKNOWN_INT,
                    row != null ? row.deaths().size() : RunRecord.UNKNOWN_INT,
                    roomNames.get(0),
                    roomNames.get(1),
                    row != null ? row.deaths() : List.of()));
        }
        return out;
    }

    /** The real account UUID behind an IGN, from the tab list; Hypixel's filler/NPC entries use non-v4 UUIDs and are rejected as {@code profileviewer/ProfileViewerFeature} does. */
    private static String uuidOf(Minecraft client, String name) {
        if (client.getConnection() == null) return null;
        for (PlayerInfo info : client.getConnection().getOnlinePlayers()) {
            java.util.UUID id = info.getProfile().id();
            if (id != null && id.version() == 4 && name.equalsIgnoreCase(info.getProfile().name())) return id.toString(); // v4 only: stored to find the account after a rename
        }
        return null;
    }

    /** The CURRENT IGN for a stored party member, looked up by UUID so a rename still resolves, else the logged name. */
    public static String currentIgn(RunRecord.PartyMember member) {
        if (member == null) return "?";
        if (member.uuid() != null) {
            try {
                Minecraft client = Minecraft.getInstance();
                if (client.getConnection() != null) {
                    java.util.UUID id = java.util.UUID.fromString(member.uuid());
                    PlayerInfo info = client.getConnection().getPlayerInfo(id);
                    if (info != null && info.getProfile().name() != null && !info.getProfile().name().isBlank()) {
                        return info.getProfile().name();
                    }
                }
            } catch (Exception ignored) {
                // Fall through to the recorded name.
            }
        }
        return member.name();
    }

    private static Integer romanOrNumber(String text) {
        if (text == null || text.isBlank()) return null;
        return com.killer560.hub.croesus.DungeonChestValuer.roman(text.trim());
    }

    private static void readParty() {
        DungeonClass self = PartyTracker.selfClass();
        if (self != null) {
            dungeonClass = self.displayName();
        }
        int size = PartyTracker.teammates().size() + 1;
        if (partyFirst < 0) partyFirst = size;
        else if (size != partyLast) partyChanged = true;
        partyLast = size;
        if (size > partySize) {
            // Someone dying/disconnecting shouldn't retroactively shrink the party the run was done with.
            partySize = size;
        }
    }


    private static void onChat(Component message) {
        if (!tracked() && !ShareToWebsite.active()) return;
        String raw = ChatObserver.strip(message);
        String trimmed = raw.trim();

        if (RUN_START_LINE.equals(raw)) {
            startRun();
            return;
        }
        if (!active) return;

        Matcher defeated = DEFEATED.matcher(raw);
        if (defeated.matches()) {
            long now = System.currentTimeMillis();
            runEndLag = lagNowMs();
            closeCurrentSplit(now, runEndLag);
            runEndMs = now;
            hypixelTime = defeated.group(2) == null ? null : defeated.group(2).trim();
            hypixelNewRecord = defeated.group(3) != null;
            if (finishDelayTicks < 0) {
                finishDelayTicks = FINISH_DELAY_TICKS;
            }
            LOGGER.info("[RunSummary] Run ended (\"{}\") - assembling the record in {} ticks", trimmed, finishDelayTicks);
            return;
        }
        if (EXTRA_STATS.matcher(raw).find()) {
            if (runEndMs <= 0L) {
                long now = System.currentTimeMillis();
                runEndLag = lagNowMs();
                closeCurrentSplit(now, runEndLag);
                runEndMs = now;
            }
            if (finishDelayTicks < 0) {
                finishDelayTicks = FINISH_DELAY_TICKS;
            }
            return;
        }
        Matcher score = TEAM_SCORE.matcher(trimmed);
        if (score.find()) {
            hypixelScore = parseInt(score.group(1).replace(",", ""), RunRecord.UNKNOWN_INT);
            hypixelRank = score.group(2);
            if (finishDelayTicks > FINISH_DELAY_AFTER_SCORE_TICKS) {
                finishDelayTicks = FINISH_DELAY_AFTER_SCORE_TICKS;
            }
            return;
        }
        Matcher own = runEndMs > 0L ? com.killer560.hub.runstats.RunStatsTracker.OWN_SECRETS.matcher(trimmed) : null;
        if (own != null && own.matches()) {
            ownSecrets = parseInt(own.group(1), RunRecord.UNKNOWN_INT);
            return;
        }
        if (RunSummaryConfig.getInstance().isRecordDeviceTimes()) {
            recordDevice(trimmed);
        }
    }

    private static void recordDevice(String plain) {
        Matcher m = DEVICE_COMPLETE.matcher(plain);
        if (!m.matches()) return;
        long now = System.currentTimeMillis();
        // The same line can reach chat twice (another mod re-adding an annotated copy, a prefix-extension): compare both ways inside a short window.
        if (lastDevicePlain != null && now - lastDeviceAtMs <= DEVICE_DEDUPE_MS
                && (plain.startsWith(lastDevicePlain) || lastDevicePlain.startsWith(plain))) {
            return;
        }
        lastDevicePlain = plain;
        lastDeviceAtMs = now;
        long segmentStart = SPLIT_TIMERS ? SplitTimersFeature.getCurrentSegmentStartedAtMs() : 0L;
        String phase = SPLIT_TIMERS ? SplitTimersFeature.getCurrentSegmentLabel() : null;
        DEVICES.add(new RunRecord.Device(m.group(1), m.group(3), parseInt(m.group(4), 0), parseInt(m.group(5), 0),
                phase, segmentStart > 0L ? now - segmentStart : -1L));
    }


    private static void startRun() {
        resetRun();
        active = true;
        // The game's clock starts at Mort's line, 1 s after this one; Split Timers' own run start replaces it at the end.
        runStartMs = System.currentTimeMillis() + 1000L;
        floor = DungeonState.getFloor();
        LOGGER.info("[RunSummary] Run started (floor={})", floor);
    }

    private static void resetRun() {
        active = false;
        runStartMs = 0L;
        runEndMs = 0L;
        runEndLag = -1L;
        partyFirst = partyLast = RunRecord.UNKNOWN_INT;
        partyChanged = false;
        floor = null;
        hypixelTime = null;
        hypixelNewRecord = false;
        hypixelScore = RunRecord.UNKNOWN_INT;
        hypixelRank = null;
        SPLITS.clear();
        DEVICES.clear();
        currentSplitLabel = null;
        currentSplitStartMs = 0L;
        currentSplitStartLag = -1L;
        lastEstimate = null;
        secretsFound = RunRecord.UNKNOWN_INT;
        ownSecrets = RunRecord.UNKNOWN_INT;
        crypts = RunRecord.UNKNOWN_INT;
        deaths = RunRecord.UNKNOWN_INT;
        puzzleCount = RunRecord.UNKNOWN_INT;
        puzzlesFailed = RunRecord.UNKNOWN_INT;
        dungeonClass = null;
        partySize = RunRecord.UNKNOWN_INT;
        mapSnapshot = null;
        CLASS_LEVELS.clear();
        TAB_NAMES.clear();
        finishDelayTicks = -1;
        pollCounter = 0;
        lastDevicePlain = null;
    }

    private static void finishRun() {
        if (!active) {
            resetRun();
            return;
        }
        long end = runEndMs > 0L ? runEndMs : System.currentTimeMillis();
        long endLag = runEndMs > 0L ? runEndLag : lagNowMs();
        closeCurrentSplit(end, endLag);
        long splitStart = SPLIT_TIMERS ? SplitTimersFeature.getRunStartedAtMs() : 0L;
        if (splitStart > 0L && splitStart < end) runStartMs = splitStart; // one run start with Split Timers
        String resolvedFloor = floor;
        if ((resolvedFloor == null || resolvedFloor.isBlank()) && lastEstimate != null) {
            resolvedFloor = DungeonState.getFloor();
        }
        ScoreCalculator.Result estimate = lastEstimate;
        RunRecord record = new RunRecord(
                runStartMs,
                end,
                resolvedFloor,
                resolvedFloor != null && resolvedFloor.startsWith("M"),
                runStartMs > 0L ? end - runStartMs : 0L,
                hypixelTime,
                hypixelNewRecord,
                List.copyOf(SPLITS),
                RunSummaryConfig.getInstance().isRecordDeviceTimes() ? List.copyOf(DEVICES) : List.of(),
                secretsFound,
                estimate != null ? estimate.totalSecrets() : RunRecord.UNKNOWN_INT,
                crypts,
                deaths,
                puzzlesFailed,
                puzzleCount,
                estimate != null ? estimate.total() : RunRecord.UNKNOWN_INT,
                estimate != null ? estimate.rank() : null,
                hypixelScore,
                hypixelRank,
                dungeonClass,
                partySize,
                // Croesus chest profit is claimed at the Croesus NPC after the run, so it is not known here.
                RunRecord.UNKNOWN_PROFIT,
                0,
                false,
                false,
                buildPartyRows(Minecraft.getInstance()),
                mapSnapshot,
                new RunRecord.Share(runStartMs > 0L ? tickMs(end - runStartMs, SPLIT_TIMERS ? SplitTimersFeature.getRunStartLagMs() : -1L, endLag) : RunRecord.UNKNOWN_LONG,
                        partyFirst, partyLast, partyChanged));
        // Run History and the chat summary are Run Summary's own; sharing alone only uploads.
        if (RunSummaryConfig.getInstance().isEnabled()) {
            RunHistoryStore.BestFlags flags = RunHistoryStore.add(record);
            announce(RunHistoryStore.latest(), flags);
        }
        com.killer560.hub.carrytracker.CarryTracker.onRun(record);
        ShareToWebsite.onRun(record, ownSecrets);
        resetRun();
    }


    private static void announce(RunRecord stored, RunHistoryStore.BestFlags flags) {
        if (stored == null) return;
        RunSummaryConfig cfg = RunSummaryConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;
        if (cfg.isAnnouncePersonalBests() && flags.any()) {
            ModChat.send(FEATURE, ModChat.good("Personal best! "),
                    ModChat.text(flags.time() && flags.score() ? "Fastest time AND best score on "
                            : flags.time() ? "Fastest time on " : "Best score on "),
                    ModChat.value(stored.floorLabel()), ModChat.text("."));
        }
        if (!cfg.isChatSummary()) return;
        // Split Timers already prints its per-phase block: when it does, our compact summary drops its phase lines.
        boolean splitTimersPrints = SPLIT_TIMERS && cfg.isAvoidDuplicateChat()
                && SplitTimersConfig.getInstance().isEnabled()
                && SplitTimersConfig.getInstance().isAnnounceInChat();
        for (String line : chatLines(stored, !splitTimersPrints)) {
            client.player.sendSystemMessage(ModChat.prefix(FEATURE).append(Component.literal(line)));
        }
    }

    /** The compact chat summary body; {@code includePhases} is false while Split Timers prints its own phase block. */
    private static List<String> chatLines(RunRecord r, boolean includePhases) {
        List<String> out = new ArrayList<>();
        out.add("§6" + r.floorLabel() + "§f in §6" + RunRecord.formatTime(r.totalMs())
                + (r.hypixelTime() != null ? " §7(Hypixel: " + r.hypixelTime() + ")" : ""));
        out.add(scoreLine(r));
        out.add(statsLine(r));
        if (includePhases) {
            for (RunRecord.Split split : r.splits()) {
                out.add("§7" + split.name() + "§f: §6" + RunRecord.formatTime(split.ms()));
            }
        }
        return out;
    }


    /** The full "Open Last Run" body, as § formatted lines, shared by the settings tab's detail view and the chat summary. */
    public static List<String> summaryLines(RunRecord r) {
        List<String> out = new ArrayList<>();
        if (r == null) {
            out.add("§7No runs recorded yet.");
            return out;
        }
        out.add("§6" + r.floorLabel() + "§7  -  §f" + r.dateText());
        out.add("§7Time: §6" + RunRecord.formatTime(r.totalMs())
                + (r.hypixelTime() != null ? " §7(Hypixel: §f" + r.hypixelTime() + "§7)" : "")
                + (r.hypixelNewRecord() ? " §a(NEW RECORD!)" : "")
                + (r.bestTime() ? " §a*PB*" : ""));
        out.add(scoreLine(r) + (r.bestScore() ? " §a*PB*" : ""));
        out.add(statsLine(r));
        out.add("§7Class: §f" + orDash(r.dungeonClass()) + "   §7Party: §f"
                + (r.partySize() > 0 ? String.valueOf(r.partySize()) : "-"));
        if (r.chestProfit() != RunRecord.UNKNOWN_PROFIT) {
            out.add("§7Chest profit: §6" + formatCoins(r.chestProfit()) + " §7(" + r.chestCount() + " chest(s))");
        }
        if (!r.splits().isEmpty()) {
            out.add("");
            out.add("§6§lPhases");
            for (RunRecord.Split split : r.splits()) {
                out.add("§7" + split.name() + "§f: §6" + RunRecord.formatTime(split.ms()));
            }
        }
        if (!r.devices().isEmpty()) {
            out.add("");
            out.add("§6§lDevices / Terminals");
            for (RunRecord.Device d : r.devices()) {
                out.add("§7" + d.player() + " §f" + d.kind() + " §7(" + d.index() + "/" + d.total() + ")§f: §6"
                        + (d.msIntoPhase() >= 0 ? RunRecord.formatTime(d.msIntoPhase()) : "-")
                        + (d.phase() != null ? " §7into " + d.phase() : ""));
            }
        }
        return out;
    }

    private static String scoreLine(RunRecord r) {
        String hypixel = r.hypixelScore() >= 0
                ? "§6" + r.hypixelScore() + " §7(" + orDash(r.hypixelRank()) + ")"
                : "§7-";
        String estimate = r.estimatedScore() >= 0
                ? "§f" + r.estimatedScore() + " §7(" + orDash(r.estimatedRank()) + ")"
                : "§7-";
        return "§7Score: " + hypixel + "  §8| §7estimate: " + estimate;
    }

    private static String statsLine(RunRecord r) {
        String secrets = r.secretsFound() >= 0
                ? r.secretsFound() + (r.totalSecrets() > 0 ? "/" + r.totalSecrets() : "")
                : "-";
        return "§7Secrets §f" + secrets + "   §7Crypts §f" + orDashInt(r.crypts())
                + "   §7Deaths §f" + orDashInt(r.deaths())
                + "   §7Failed puzzles §f" + orDashInt(r.puzzlesFailed());
    }

    /** One line per run for the history list: floor, time, score, date. */
    public static String listLine(RunRecord r) {
        String score = r.effectiveScore() >= 0 ? String.valueOf(r.effectiveScore()) : "-";
        String rank = r.effectiveRank() == null ? "" : " (" + r.effectiveRank() + ")";
        return "§6" + r.floorLabel() + " §8| §f" + RunRecord.formatTime(r.totalMs())
                + " §8| §f" + score + rank + (r.bestTime() || r.bestScore() ? " §a*" : "")
                + " §8| §7" + r.dateText();
    }

    private static String formatCoins(long coins) {
        if (Math.abs(coins) >= 1_000_000L) return String.format(Locale.US, "%.2fM", coins / 1_000_000.0);
        return Math.abs(coins) >= 1_000L ? String.format(Locale.US, "%.1fk", coins / 1_000.0) : String.valueOf(coins);
    }

    private static String orDash(String s) { return s == null || s.isBlank() ? "-" : s; }

    private static String orDashInt(int value) { return value < 0 ? "-" : String.valueOf(value); }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** True while a run is being tracked - the tab shows "recording..." instead of a stale last run. */
    public static boolean isTrackingRun() { return active; }
}
