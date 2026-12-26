package com.killer560.hub.secrets;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dungeon-floor and boss-phase detection.
 *  <ul>
 *  <li>Floor: the Hypixel sidebar line containing "The Catacombs (" (excluding a "Queue" line, to avoid the party-finder screen); the text between the parens is the floor string
 *  (e.g. "F7", "M7"), the "M" prefix meaning Master Mode. Mirrors {@link com.killer560.hub.rngmeter.LocationTracker}.
 *  <li>Boss phase: the F7/M7 fight's opening line {@code [BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!}, matched on plain text with formatting stripped.
 *  Ends when the floor is no longer F7/M7. */
public final class DungeonState {

    private static final Pattern CATACOMBS_FLOOR_PATTERN = Pattern.compile("The Catacombs \\(([^)]+)\\)");
    /**
     * Anchored: matched with find() against every chat line, and a player's message has their name and a colon in front of the bracket.
     */
    private static final Pattern BOSS_START_PATTERN =
            Pattern.compile("^\\[BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!");

    private static final Logger LOGGER = ModLog.get("killer560smod-secrets");

    // volatile: the sim's boss fight sets it from the integrated server thread (simBossBegins).
    private static volatile boolean bossPhaseActive = false;
    // The sim's F7-boss override, kept as the testkit's F7-boss switch. Purely manual: cleared only by toggling it off or when the world unloads
    // (auto-clearing on "any real floor detected" cancelled it too early).
    private static boolean simOverrideActive = false;
    // The floor is recomputed ONCE per tick (not on every isInDungeon()/isF7OrM7() call, which a block's getShape() makes very often) and every change is logged.
    private static String cachedFloor;
    /** The world the floor was last read in from the sidebar, and whether the held floor was logged this run. */
    private static Object floorLevel;
    private static boolean floorHeldLogged;
    private static String areaText;
    private static boolean areaElsewhere;

    /** The sidebar has an area line ("⏣ Village") that is not the Catacombs one; judged once per sidebar text. */
    private static boolean showsOtherArea(String text) {
        if (text != areaText) {
            areaText = text;
            int i = text.indexOf('⏣');
            areaElsewhere = i >= 0 && text.indexOf("Catac", i) < 0;
        }
        return areaElsewhere;
    }

    private static String runLinesText;
    private static boolean runLinesShown;

    /** The sidebar still shows the run's own lines (Time Elapsed and Cleared) and names no other area. */
    static boolean showsRunLines(String text) {
        if (text != runLinesText) {
            runLinesText = text;
            String plain = com.killer560.hub.util.ChatObserver.stripCodes(text);
            runLinesShown = plain != null && plain.contains("Time Elapsed:") && plain.contains("Cleared:") && !showsOtherArea(text);
        }
        return runLinesShown;
    }

    private DungeonState() {
    }

    public static void register() {
        // ChatObserver covers both Fabric channels and lines another mod canceled via ALLOW_GAME and re-added straight to ChatComponent. The boss-phase trigger is
        // Maxor's full, exact opening sentence, so this mod's own client-side messages can't start it. Overlay (action bar) lines are not delivered.
        ChatObserver.subscribe(DungeonState::onChatMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DungeonState", client -> {
            if (client.level == null && simOverrideActive) {
                LOGGER.info("[Secrets] World unloaded - clearing the F7 sim override.");
                simOverrideActive = false;
            }
            String floor = computeCurrentFloor();
            if (floor != null) {
                floorLevel = client.level;
                floorHeldLogged = false;
            } else if (bossPhaseActive && client.level != null && client.level == floorLevel
                    && ("F7".equals(cachedFloor) || "M7".equals(cachedFloor)) && client.player != null
                    && client.player.getX() >= 0 && client.player.getZ() >= 0 && !showsOtherArea(readSidebarText())) {
                // Hypixel's M7 P5 sidebar has no "The Catacombs (M7)" line, which would end the boss phase.
                // The floor holds in that boss until the world changes, he leaves the boss arena (x/z >= 0, the rooms are at negative x/z) or the sidebar names another area.
                if (!floorHeldLogged) {
                    floorHeldLogged = true;
                    String text = readSidebarText();
                    LOGGER.info("[Secrets] Sidebar lost the floor in the {} boss, holding it until the world changes (sidebar: '{}')",
                            cachedFloor, text.length() > 300 ? text.substring(0, 300) : text);
                }
                floor = cachedFloor;
            } else if (cachedFloor != null && client.level != null && client.level == floorLevel
                    && showsRunLines(readSidebarText())) {
                // F3/M3 Guardians: Hypixel swaps the date and area lines for four Guardian health lines, the run's lines stay.
                if (!floorHeldLogged) {
                    floorHeldLogged = true;
                    LOGGER.info("[Secrets] Sidebar lost the floor line mid-run, holding {} (run lines still shown)", cachedFloor);
                }
                floor = cachedFloor;
            } else if (client.level != floorLevel) {
                floorLevel = null; // never keep an old world alive
            }
            if (!Objects.equals(floor, cachedFloor)) {
                LOGGER.info("[Secrets] Dungeon floor changed: '{}' -> '{}'", cachedFloor, floor);
                cachedFloor = floor;
            }
            boolean f7OrM7Now = "F7".equals(floor) || "M7".equals(floor);
            if (bossPhaseActive && !f7OrM7Now) {
                LOGGER.info("[Secrets] Boss phase ended (left F7/M7, floor now '{}')", floor);
                bossPhaseActive = false;
            } else if (!bossPhaseActive && f7OrM7Now && DungeonRun.resumed() && client.player != null
                    && client.player.getX() >= 0 && client.player.getZ() >= 0) {
                // A rejoin lands past Maxor's opening line, the only other start: the F7 arena is the only part of
                // the dungeon at x, z >= 0 (the rooms are at negative x/z).
                LOGGER.info("[Secrets] Boss phase started (rejoined the run inside the {} boss arena)", floor);
                bossPhaseActive = true;
            }
        }));
        DungeonRun.register();
    }

    private static void onChatMessage(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain != null && BOSS_START_PATTERN.matcher(plain).find() && isF7OrM7()) {
            LOGGER.info("[Secrets] Boss phase started (real Maxor chat line matched)");
            bossPhaseActive = true;
        } else if (plain != null && BOSS_START_PATTERN.matcher(plain).find()) {
            LOGGER.warn("[DungeonState] Maxor start line matched but isF7OrM7()=false (floor='{}') - boss phase NOT started",
                    cachedFloor);
        }
    }

    /**
     * The dungeon sim is running a CLEAR. Separate from {@link #simOverrideActive}, which forces floor, F7 and BOSS PHASE on together and so shuts the gate on every
     * feature that needs not being in the boss; this one says "in a dungeon, on F7, not in the boss", which is what a clear is. Features gating on {@link #isInDungeon()} work in the sim through it.
     */
    private static boolean roomSimActive;

    /** Turned on while a sim clear is loaded; off the moment it ends. */
    public static void setRoomSim(boolean active) { roomSimActive = active; }

    public static boolean isRoomSim() { return roomSimActive; }

    /** How far the sim built its floor from the captured heights (the sim's SimAltitude); 0 on Hypixel. */
    private static int simYOffset;

    public static int simYOffset() { return simYOffset; }

    public static void setSimYOffset(int offset) { simYOffset = offset; }

    /** roomsim's SimState.isActive, set by legacy. */
    private static java.util.function.BooleanSupplier simActive = () -> false;

    public static boolean simActive() { return simActive.getAsBoolean(); }

    public static void simActive(java.util.function.BooleanSupplier active) { simActive = active; }

    /** The sim's boss fight is running (set by {@link #simBossBegins}). */
    public static boolean isSimBoss() { return simBoss; }

    /** The sim's F7 boss fight is on (bosssim.BossFight): set however it started, P1 or straight into a later phase. */
    private static volatile boolean simBoss;
    /** That fight is Master Mode: {@link #getFloor} reports "M7", else "F7", as Hypixel's sidebar would for the run. */
    private static volatile boolean simBossMaster;

    /**
     * The sim's boss fight began. Started at P1 Maxor's own line already sets the boss phase; started straight into a
     * later phase there is no such line (the sim says only what Hypixel says), so it is set here.
     */
    public static void simBossBegins(boolean master) {
        if (roomSimActive) {
            simBossMaster = master;
            simBoss = true;
            bossPhaseActive = true;
            LOGGER.info("[Secrets] Boss phase started (sim boss fight)");
        }
    }

    /** The sim's boss fight is over or left: the clear features come back. Does nothing unless a sim fight set it. */
    public static void simBossEnds() {
        if (simBoss) {
            simBoss = false;
            bossPhaseActive = false;
            LOGGER.info("[Secrets] Boss phase ended (sim boss fight over)");
        }
    }

    public static boolean isInDungeon() { return simOverrideActive || roomSimActive || cachedFloor != null; }

    /** @return the raw floor string (e.g. "F7", "M3"), or null outside a dungeon run; Split Timers picks its split list per floor from it.
     *  Forced to "F7" while {@link #isSimOverrideActive()}. */
    public static String getFloor() {
        if (simOverrideActive) return "F7";
        // M7 for the sim: the clear features he practices with are the M7 ones, and Auto Debuff is M7-only. The sim's
        // boss reports the mode it was started in, so F7 boss features (no P5, no relics) behave as on an F7 run.
        if (simBoss) return simBossMaster ? "M7" : "F7";
        return roomSimActive ? "M7" : cachedFloor;
    }

    /** Master Mode as the server shows it: the sidebar's floor (Hypixel's, or the sim's "The Catacombs (M7)"), or a sim boss started in Master Mode.
     *  Not {@link #getFloor()}, which reads every sim clear as M7. */
    public static boolean isMasterMode() {
        if (simBoss) return simBossMaster;
        String f = cachedFloor;
        return f != null && f.startsWith("M");
    }

    public static boolean isF7OrM7() {
        return simOverrideActive || roomSimActive || "F7".equals(cachedFloor) || "M7".equals(cachedFloor);
    }

    public static boolean isBossPhaseActive() {
        // NOT roomSimActive: a sim clear is explicitly not the boss, and saying otherwise would close the gate
        // on every feature the sim is for.
        return simOverrideActive || (bossPhaseActive && isF7OrM7());
    }

    public static boolean isSimOverrideActive() { return simOverrideActive; }

    /** The F7-boss override; only the testkit flips it now, to put a client in the F7 boss without a real run. @return the new state. */
    public static boolean toggleSimOverride() {
        simOverrideActive = !simOverrideActive;
        LOGGER.info("[Secrets] F7 sim override toggled {}", simOverrideActive ? "ON" : "OFF");
        return simOverrideActive;
    }

    /** @return the floor string (e.g. "F7", "M7", "E") from the sidebar scoreboard, or null if not in a Catacombs run. Only called once per tick (see {@link #register});
     *  {@link #isInDungeon()}/{@link #isF7OrM7()} read the cached result. */
    private static String computeCurrentFloor() {
        String sidebar = readSidebarText();
        if (sidebar.isEmpty()) return null;
        if (sidebar == floorFromSidebar) {
            return floorFromSidebarResult; // the very text the last answer was read from (see readSidebarText)
        }
        // Hypixel embeds literal color codes MID-WORD (e.g. "The Catac§combs §7(F7)"), so strip first, as BOSS_START_PATTERN does.
        String plain = com.killer560.hub.util.ChatObserver.stripCodes(sidebar);
        noteServer(plain);
        String floor = floorFrom(plain);
        floorFromSidebar = sidebar;
        floorFromSidebarResult = floor;
        return floor;
    }

    private static String floorFromSidebar;
    private static String floorFromSidebarResult;

    private static String floorFrom(String plain) {
        if (plain == null || plain.contains("Queue")) return null;
        Matcher matcher = CATACOMBS_FLOOR_PATTERN.matcher(plain);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** The connection the last SkyBlock sidebar came over, and whether it was alpha's. */
    private static java.lang.ref.WeakReference<Object> serverSeen = new java.lang.ref.WeakReference<>(null);
    private static boolean alphaSeen;

    /** Every SkyBlock sidebar ends in the server's own name, www.hypixel.net or alpha.hypixel.net. */
    private static void noteServer(String sidebar) {
        if (sidebar == null) return;
        boolean alpha = sidebar.contains("alpha.hypixel");
        if (!alpha && !sidebar.contains("www.hypixel")) return;
        alphaSeen = alpha;
        if (serverSeen.get() != connection()) serverSeen = new java.lang.ref.WeakReference<>(connection());
    }

    private static Object connection() {
        var listener = Minecraft.getInstance().getConnection();
        return listener == null ? null : listener.getConnection();
    }

    /** Whether this connection's sidebar names Hypixel's alpha server, whatever address or proxy led there; null before one came. */
    public static Boolean alphaBySidebar() {
        Object now = connection();
        return now != null && now == serverSeen.get() ? alphaSeen : null;
    }

    /** The room name off the sidebar's {@code Room: X} line, or null (single-room practice worlds have no {@code The Catacombs} line, so this names the room). */
    public static String sidebarRoomName() {
        String raw = readSidebarText();
        if (raw == null || raw.isBlank()) return null;
        for (String line : raw.split("\n")) {
            // Stripped first: a color code can sit in front of "Room:".
            String plain = com.killer560.hub.util.ChatObserver.stripCodes(line);
            String t = plain == null ? "" : plain.trim();
            if (t.startsWith("Room:")) {
                String name = t.substring("Room:".length()).trim();
                return name.isEmpty() ? null : name;
            }
        }
        return null;
    }

    /**
     * Hypixel's "Keys: ■ ✗ ■ 1x" sidebar line: the first ■ is the blood key with ✓ (the team has it) or ✗, the second ■
     * the team's wither key count.
     */
    private static final java.util.regex.Pattern KEYS_LINE =
            java.util.regex.Pattern.compile("^Keys: \\S ([✗✓]) \\S (\\d{1,2})x$");

    /** The team's wither keys as the sidebar shows them, or -1 when there is no Keys line. */
    public static int sidebarWitherKeys() {
        java.util.regex.Matcher m = keysLine();
        if (m == null) return -1;
        try {
            return Integer.parseInt(m.group(2));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static volatile int sidebarBloodTest = -2;

    /** Test hook (the sim has no Keys line): the sidebar's blood key, -2 = off. */
    public static void testSidebarBloodKey(int v) {
        sidebarBloodTest = v;
    }

    /** The team's blood key as the sidebar shows it: 1 has it, 0 does not, -1 when there is no Keys line. */
    public static int sidebarBloodKey() {
        if (sidebarBloodTest != -2) {
            return sidebarBloodTest;
        }
        java.util.regex.Matcher m = keysLine();
        return m == null ? -1 : "✓".equals(m.group(1)) ? 1 : 0;
    }

    private static java.util.regex.Matcher keysLine() {
        String raw = readSidebarText();
        if (raw == null || raw.isBlank()) return null;
        for (String line : raw.split("\n")) {
            String plain = com.killer560.hub.util.ChatObserver.stripCodes(line);
            java.util.regex.Matcher m = KEYS_LINE.matcher(plain == null ? "" : plain.trim());
            if (m.matches()) return m;
        }
        return null;
    }

    /** The sidebar as this tick's own read left it, color codes and all; the same String until a line changes. */
    public static String sidebarNow() {
        return sidebarText;
    }

    static String readSidebarText() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level == null) return "";
        Scoreboard scoreboard = client.level.getScoreboard();
        Objective sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null) {
            for (DisplaySlot slot : DisplaySlot.values()) {
                if (slot == DisplaySlot.SIDEBAR || slot == DisplaySlot.LIST || slot == DisplaySlot.BELOW_NAME) continue;
                Objective candidate = scoreboard.getDisplayObjective(slot);
                if (candidate != null) {
                    sidebar = candidate;
                    break;
                }
            }
        }
        if (sidebar == null) return "";
        java.util.Collection<PlayerScoreEntry> entries = scoreboard.listPlayerScores(sidebar);
        // Read every tick in every world, so the text is rebuilt only when something it is made of changed: each input is compared by identity
        // (a team's prefix/suffix and an entry's display are replaced, never edited), plus the owner names and their order.
        boolean onClientThread = client.isSameThread();
        Object[] key = null;
        // Compared in place against the last key first: the usual tick (nothing changed) allocates no key array.
        if (onClientThread && sameAsLastKey(scoreboard, sidebar, entries)) return sidebarText;
        if (onClientThread) {
            key = new Object[3 + entries.size() * 5];
            int k = 0;
            key[k++] = sidebar;
            key[k++] = sidebar.getDisplayName();
            key[k++] = net.minecraft.locale.Language.getInstance();
            for (PlayerScoreEntry entry : entries) {
                PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
                key[k++] = entry.owner();
                key[k++] = entry.display();
                key[k++] = team;
                key[k++] = team == null ? null : team.getPlayerPrefix();
                key[k++] = team == null ? null : team.getPlayerSuffix();
            }
            if (sameSidebarKey(key, sidebarKey)) return sidebarText;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(sidebar.getDisplayName().getString()).append('\n');
        for (PlayerScoreEntry entry : entries) {
            sb.append(realLineText(scoreboard, entry)).append('\n');
        }
        String text = sb.toString();
        if (onClientThread) {
            sidebarKey = key;
            sidebarText = text;
        }
        return text;
    }

    /** What {@link #readSidebarText} last built, and from what (client thread only). */
    private static Object[] sidebarKey;
    private static String sidebarText = "";

    /** {@link #sameSidebarKey} of the key {@link #readSidebarText} would build now against the last one, without building it. */
    private static boolean sameAsLastKey(Scoreboard scoreboard, Objective sidebar,
                                         java.util.Collection<PlayerScoreEntry> entries) {
        Object[] b = sidebarKey;
        if (b == null || b.length != 3 + entries.size() * 5) return false;
        if (b[0] != sidebar || b[1] != sidebar.getDisplayName() || b[2] != net.minecraft.locale.Language.getInstance()) {
            return false;
        }
        int k = 3;
        for (PlayerScoreEntry entry : entries) {
            String owner = entry.owner();
            Object last = b[k];
            if (owner != last && !(owner != null && owner.equals(last))) return false;
            if (b[k + 1] != entry.display()) return false;
            PlayerTeam team = scoreboard.getPlayersTeam(owner);
            if (b[k + 2] != team || b[k + 3] != (team == null ? null : team.getPlayerPrefix())
                    || b[k + 4] != (team == null ? null : team.getPlayerSuffix())) {
                return false;
            }
            k += 5;
        }
        return true;
    }

    /** Element by element: identity for components, teams and objectives; equals for the owner name strings. */
    private static boolean sameSidebarKey(Object[] a, Object[] b) {
        if (b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            Object x = a[i];
            Object y = b[i];
            if (x != y && !(x instanceof String && x.equals(y))) return false;
        }
        return true;
    }

    /** The visible text of one sidebar line: {@link PlayerScoreEntry#owner()} is an invisible color-code key, so it is the owner's team prefix + suffix; without a team, the display or owner. */
    private static String realLineText(Scoreboard scoreboard, PlayerScoreEntry entry) {
        PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
        if (team == null) return entry.display() != null ? entry.display().getString() : entry.owner();
        StringBuilder line = new StringBuilder();
        Component prefix = team.getPlayerPrefix();
        if (prefix != null) {
            line.append(prefix.getString());
        }
        Component suffix = team.getPlayerSuffix();
        if (suffix != null) {
            line.append(suffix.getString());
        }
        return line.toString();
    }
}
