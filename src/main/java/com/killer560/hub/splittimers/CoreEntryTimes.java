package com.killer560.hub.splittimers;

import com.killer560.hub.doorhelpers.DoorHelpersFeature;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.LeapMenuFeature;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.OutgoingChat;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Core entry times: how long each player takes to get into the core after the terminals are done, on F7/M7.
 * <p>
 * <b>Start of the clock:</b> the real {@code "The Core entrance is opening!"} line, fed in from
 * {@link SplitTimersFeature}'s chat handler (no second chat subscription).
 * <p>
 * <b>Entry detection:</b> Hypixel never announces who entered the core, so entry is a position crossing: the first tick
 * a player stands inside the core itself, the closed room in the middle of the Goldor arena whose entrance opens on that
 * line (box x 42..68, y 106..155, z 54..119, see {@link #inCore}).
 * <p>
 * <b>Positions:</b> {@link LeapMenuFeature#currentPartyMembers()} - the loaded-player list the Live Map already draws
 * its teammate dots from. A player outside the server's entity-tracking range has <b>no</b> live position at all, so:
 * <ul>
 * <li>A player never seen inside the band gets a dash ({@code -}), never a made-up number.
 * <li>A player who was unloaded while crossing is timed at the first tick they are loaded <i>and</i> already inside
 * the band, which is an upper bound on their real entry, not an exact time.
 * </ul>
 * <p>
 * One measurement per player per run; everything resets on world change / run start / leaving the dungeon
 * ({@link SplitTimersFeature} drives all three). The slowest-player announcements fire at most once per run.
 */
final class CoreEntryTimes {

    /** Inside the core: x 42..68, y 106..155, z 54..119. */
    static final double CORE_MIN_X = 42.0, CORE_MAX_X = 68.0;
    static final double CORE_MIN_Y = 106.0, CORE_MAX_Y = 155.0;
    static final double CORE_MIN_Z = 54.0, CORE_MAX_Z = 119.0;

    /** True for a position inside the core. */
    static boolean inCore(double x, double y, double z) {
        return x >= CORE_MIN_X && x <= CORE_MAX_X && y >= CORE_MIN_Y && y <= CORE_MAX_Y
                && z >= CORE_MIN_Z && z <= CORE_MAX_Z;
    }
    private static final String CHAT = "Split Timers";

    private static long openedMs = 0L;
    /** Player name -> ms from the core opening to first seen inside the core. */
    private static final Map<String, Long> ENTRIES = new LinkedHashMap<>();
    /** Everyone expected to enter, in party order, self first - snapshotted when the core opens. */
    private static final List<String> EXPECTED = new ArrayList<>();
    private static boolean announced = false;

    private CoreEntryTimes() {
    }

    /** "The Core entrance is opening!" - starts the clock and snapshots who is expected. */
    static void onCoreOpening() {
        reset();
        if (!DungeonState.isF7OrM7()) return;
        openedMs = System.currentTimeMillis();
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            EXPECTED.add(client.player.getGameProfile().name());
        }
        EXPECTED.addAll(PartyTracker.teammates());
        // Anyone already inside when the line arrives entered at 0; waiting for the next client tick would read 0.01-0.05 s.
        if (SplitTimersConfig.getInstance().isCoreEntryActive() && client.player != null && client.level != null) {
            recordAll(client, openedMs);
        }
    }

    /** Necron's entry line - the fight has started, nobody else is "entering the core". */
    static void onPhaseFourStarted() { announce(); }

    static void reset() {
        openedMs = 0L;
        ENTRIES.clear();
        EXPECTED.clear();
        announced = false;
    }

    static void tick() {
        if (openedMs == 0L || !SplitTimersConfig.getInstance().isCoreEntryActive()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return;
        // The party tab list may not be parsed when the core opens, and one early arrival would then satisfy
        // ENTRIES >= EXPECTED and announce a wrong "slowest". Re-sync EXPECTED every tick (union only).
        refreshExpected(client);
        recordAll(client, System.currentTimeMillis());
        if (!announced && ENTRIES.size() >= EXPECTED.size() && !EXPECTED.isEmpty()) {
            announce();
        }
    }

    /** Times everyone loaded who is inside the core and not yet timed, at {@code now}. */
    private static void recordAll(Minecraft client, long now) {
        record(client.player, now);
        for (Player player : com.killer560.hub.leapmenu.PartyTracker.playersHere()) {
            if (player.getUUID().version() != 4) {
                continue; // Hypixel NPCs / display entities are v2 UUIDs - same filter Class Colors uses.
            }
            record(player, now);
        }
    }

    private static void refreshExpected(Minecraft client) {
        if (client.player != null) {
            String self = client.player.getGameProfile().name();
            if (!containsIgnoreCase(EXPECTED, self)) {
                EXPECTED.add(self);
            }
        }
        for (String teammate : PartyTracker.teammates()) {
            if (!containsIgnoreCase(EXPECTED, teammate)) {
                EXPECTED.add(teammate);
            }
        }
    }

    private static boolean containsIgnoreCase(List<String> list, String name) {
        if (name == null) return false;
        for (String s : list) {
            if (s.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static void record(Player player, long now) {
        String name = player.getGameProfile().name();
        // Case-insensitive: the tab-list EXPECTED name and the entity's GameProfile name may differ in case, and a
        // mismatch would create a duplicate entry that never resolves.
        if (containsKeyIgnoreCase(ENTRIES, name)) {
            return;
        }
        // A dead player is a ghost that can fly through the core box: never timed. Our own death shows in the Haunt item.
        if (player == Minecraft.getInstance().player && com.killer560.hub.modules.Modules.installed("doorhelpers")
                ? DoorHelpersFeature.isDead(Minecraft.getInstance())
                : PartyTracker.isDead(name)) {
            return;
        }
        if (!inCore(player.getX(), player.getY(), player.getZ())) {
            return;
        }
        if (!containsIgnoreCase(EXPECTED, name)) {
            // The party list was incomplete when the core opened: they are in this run, so they join the expected list.
            EXPECTED.add(name);
        }
        ENTRIES.put(name, now - openedMs);
    }

    private static Long getIgnoreCase(Map<String, Long> map, String name) {
        for (Map.Entry<String, Long> e : map.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }

    private static boolean containsKeyIgnoreCase(Map<String, Long> map, String name) {
        if (name == null) return false;
        for (String key : map.keySet()) {
            if (key.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    /** For the testkit: player name -> ms from the core opening to entering it. */
    static Map<String, Long> entries() { return new LinkedHashMap<>(ENTRIES); }

    /** HUD/chat rows: everyone expected, in party order; a dash for anyone not in yet, "Did not enter" once timing ended. */
    static List<String> lines() {
        if (openedMs == 0L || EXPECTED.isEmpty() || !SplitTimersConfig.getInstance().isCoreEntryActive()) return List.of();
        if (SplitTimersConfig.getInstance().isCoreEntryOnlySlowest()) {
            String only = slowestHudLine();
            return only == null ? List.of() : List.of(only);
        }
        List<String> out = new ArrayList<>(EXPECTED.size());
        for (String name : EXPECTED) {
            Long ms = getIgnoreCase(ENTRIES, name);   // the tab list's name and the entity's may differ in case
            out.add(colorFor(name) + name + "§f: " + (ms != null ? format(ms) : announced ? "§cDid not enter" : "§7-"));
        }
        return out;
    }

    /** Sample rows for the HUD editor, so the block can be positioned outside a run. */
    static List<String> editorLines() { return List.of("§bYou§f: 2.35s", "§aTeammate§f: 4.10s", "§cTeammate§f: §7-"); }

    private static String colorFor(String name) {
        DungeonClass clazz = PartyTracker.classOf(name);
        if (clazz == null) return "§f";
        return switch (clazz) {
            case MAGE -> "§9";
            case TANK -> "§a";
            case HEALER -> "§d";
            case ARCHER -> "§c";
            case BERSERKER -> "§6";
        };
    }

    private static String format(long ms) { return String.format(Locale.US, "%.2fs", SplitTimersConfig.shown(ms) / 1000.0); }

    /** The slowest entry recorded so far, or null. Shared by the announce and the HUD line. */
    private static Map.Entry<String, Long> slowestEntry() {
        Map.Entry<String, Long> slowest = null;
        for (Map.Entry<String, Long> entry : ENTRIES.entrySet()) {
            if (slowest == null || entry.getValue() > slowest.getValue()) {
                slowest = entry;
            }
        }
        return slowest;
    }

    /** Slowest player into the core, once per run, to Mod Chat and/or party chat - both off by default. */
    private static void announce() {
        if (announced || openedMs == 0L) return;
        announced = true;
        SplitTimersConfig cfg = SplitTimersConfig.getInstance();
        if (!cfg.isCoreEntryActive() || (!cfg.isCoreEntrySlowestChat() && !cfg.isCoreEntrySlowestParty())) return;
        Map.Entry<String, Long> slowest = slowestEntry();
        if (slowest == null) return;
        int missing = EXPECTED.size() - ENTRIES.size();
        String suffix = missing > 0 ? " (" + missing + " did not enter)" : "";
        if (cfg.isCoreEntrySlowestChat()) {
            ModChat.send(CHAT, ModChat.text("Slowest into core: "), ModChat.value(slowest.getKey()),
                    ModChat.text(" ("), ModChat.value(format(slowest.getValue())), ModChat.text(")" + suffix));
        }
        if (cfg.isCoreEntrySlowestParty()) {
            Minecraft client = Minecraft.getInstance();
            if (client.player != null) {
                OutgoingChat.command("pc Slowest into core: " + slowest.getKey() + " (" + format(slowest.getValue()) + ")");
            }
        }
    }

    /** The Split Timers HUD's bottom "Slowest Into Core" line: independent of the chat/party toggles and of
     *  {@link #announced}, so it shows live while the run is going. Null before any entry. */
    static String slowestHudLine() {
        if (openedMs == 0L) return null;
        Map.Entry<String, Long> slowest = slowestEntry();
        if (slowest == null) return null;
        return colorFor(slowest.getKey()) + slowest.getKey() + "§f: " + format(slowest.getValue());
    }
}
