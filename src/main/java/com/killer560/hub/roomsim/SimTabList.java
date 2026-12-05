package com.killer560.hub.roomsim;

import com.killer560.hub.roomsim.mixin.SimPlayerInfoPacketAccessor;
import com.killer560.hub.util.FeatureGuard;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The Catacombs tab list inside the sim, sent by the integrated server the way Hypixel sends it: eighty fake profiles
 * sorted into four columns of twenty, each carrying a display name ("Secrets Found: 45.2%", "Crypts: 3", "[312] Name
 * (Mage L)"). The sim sends the same packets (player-info ADD/UPDATE_DISPLAY_NAME plus a header/footer) so every reader
 * (Dungeon Info, Score Calc, party tracking, {@code SkyblockArea}...) reads them as on Hypixel, with no sim branches.
 * Every line is written to match the reader that consumes it. The header and footer say what this world is
 * (kept from {@link SimSidebar}) and are sent as a {@link ClientboundTabListPacket}.
 */
public final class SimTabList {

    private static final int COLUMNS = 4;
    private static final int ROWS = 20;
    private static final int SLOTS = COLUMNS * ROWS;

    /** Client ticks between unconditional re-publishes (a new connection gets the full list on the next one). */
    private static final int REPUBLISH_EVERY = 20;
    /** Client ticks between header/footer packets. */
    private static final int HEADER_EVERY = 40;

    /** A placeholder Skyblock level: the sim has no profile, and nothing reads the number. */
    private static final int SKYBLOCK_LEVEL = 100;

    private static final UUID[] IDS = new UUID[SLOTS];
    private static final GameProfile[] PROFILES = new GameProfile[SLOTS];

    static {
        for (int i = 0; i < SLOTS; i++) {
            // "!A-a" .. "!D-t": vanilla sorts the tab by profile name, so this is column-major order, and '!' sorts ahead of every real name.
            String name = "!" + (char) ('A' + i / ROWS) + "-" + (char) ('a' + i % ROWS);
            IDS[i] = UUID.nameUUIDFromBytes(("killer560smod-simtab-" + i).getBytes(StandardCharsets.UTF_8));
            PROFILES[i] = new GameProfile(IDS[i], name);
        }
    }

    private static List<String> lastComposed = List.of();
    private static int republishTicks;
    private static int headerTicks;
    private static final Set<String> VISITED = new HashSet<>();

    /** Connections that have been sent the ADD_PLAYER for every slot. Weak, so a closed one just drops out. */
    private static final Set<Object> ADDED = Collections.newSetFromMap(new WeakHashMap<>());
    private static String[] sent = new String[SLOTS];

    private SimTabList() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimTabList.tick", SimTabList::tick));
    }

    /** A new map: forget which rooms he has been in, and publish on the next tick. */
    public static void reset() {
        VISITED.clear();
        lastComposed = List.of();
        inPuzzleCount = -1;
        republishTicks = 0;
        headerTicks = 0;
    }

    private static void tick(Minecraft client) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        String room = SimState.currentRoomName();
        if (room != null && !room.isBlank()) {
            VISITED.add(room);
        }
        for (SimCoop.Spot g : SimCoop.guestSpots()) {
            // A room a co-op guest has been in counts as visited for the party.
            String at = SimState.roomNameAt((int) Math.floor(g.x()), (int) Math.floor(g.z()));
            if (at != null && !at.isBlank()) VISITED.add(at);
        }
        List<String> lines = composeIfChanged(client);
        boolean header = headerTicks-- <= 0;
        if (header) {
            headerTicks = HEADER_EVERY;
        }
        boolean due = republishTicks-- <= 0;
        if (due) {
            republishTicks = REPUBLISH_EVERY;
        }
        if (!header && !due && lines.equals(lastComposed)) return;
        lastComposed = lines;
        server.execute(() -> publish(server, lines, header));
    }

    // ---- what the last compose read: compose only when one of these changed ----
    private static String inSelf;
    private static int inCleared = -1;
    private static double inPercent = -1;
    private static long inSecond = -1;
    private static int inDeaths = -1;
    private static int inCrypts = -1;
    private static int inFound = -1;
    private static String[] inPuzzleNames = new String[8];
    private static byte[] inPuzzleStates = new byte[8];
    private static int inPuzzleCount = -1;
    private static String[] curPuzzleNames = new String[8];
    private static byte[] curPuzzleStates = new byte[8];
    /** Room name -> {@link SimRoomPuzzles#puzzleKey} ("" for none): the key is a pure function of the name. */
    private static final java.util.Map<String, String> PUZZLE_KEYS = new java.util.HashMap<>();

    /** {@link #compose}'s eighty lines, rebuilt only when something it reads has changed (puzzle rows compared by the exact state compose would print), else the same list again: composing every tick was ~10 KB of strings. */
    private static List<String> composeIfChanged(Minecraft client) {
        String self = SimCoop.partyKey(client);
        int cleared = SimScore.roomsCleared();
        double percent = SimScore.secretsPercent();
        long second = Math.max(0, SimRun.elapsedMs() / 1000);
        int deaths = SimScore.deaths();
        int crypts = SimScore.cryptsBlown();
        int found = SimScore.secretsFound();
        int puzzles = puzzleStates();
        int classes = SimClasses.version();
        boolean same = !lastComposed.isEmpty() && classes == inClasses
                && self.equals(inSelf) && cleared == inCleared && Double.compare(percent, inPercent) == 0
                && second == inSecond && deaths == inDeaths && crypts == inCrypts && found == inFound
                && puzzles == inPuzzleCount && samePuzzles(puzzles);
        if (same) return lastComposed;
        inClasses = classes;
        inSelf = self;
        inCleared = cleared;
        inPercent = percent;
        inSecond = second;
        inDeaths = deaths;
        inCrypts = crypts;
        inFound = found;
        inPuzzleCount = puzzles;
        String[] n = inPuzzleNames;
        byte[] st = inPuzzleStates;
        inPuzzleNames = curPuzzleNames;
        inPuzzleStates = curPuzzleStates;
        curPuzzleNames = n;
        curPuzzleStates = st;
        return compose(client);
    }

    private static int inClasses;

    private static boolean samePuzzles(int count) {
        for (int i = 0; i < count; i++) {
            if (curPuzzleStates[i] != inPuzzleStates[i] || !curPuzzleNames[i].equals(inPuzzleNames[i])) return false;
        }
        return true;
    }

    /**
     * Each puzzle room's row state as {@link #puzzleRows} decides it (0 unvisited, 1 failed, 2 solved, 3 open), into
     * {@link #curPuzzleNames}/{@link #curPuzzleStates}, in placement order. Returns how many.
     */
    private static int puzzleStates() {
        int n = 0;
        for (SimRoomIndex.Placed placed : SimRoomIndex.placedView()) {
            String name = placed.name();
            String key = PUZZLE_KEYS.computeIfAbsent(name, k -> {
                String pk = SimRoomPuzzles.puzzleKey(k);
                return pk == null ? "" : pk;
            });
            if (key.isEmpty()) continue;
            byte state;
            if (!VISITED.contains(name)) {
                state = 0;
            } else if (SimRoomState.isFailed(name)) {
                state = 1;
            } else if (com.killer560.hub.roomsim.puzzles.SimPuzzles.isRoomComplete(name)) {
                // By the ROOM, not the class key: Quiz and Three Weirdos share "quiz", and solving one is not both.
                state = 2;
            } else {
                state = 3;
            }
            if (n == curPuzzleNames.length) {
                curPuzzleNames = Arrays.copyOf(curPuzzleNames, n * 2);
                curPuzzleStates = Arrays.copyOf(curPuzzleStates, n * 2);
                inPuzzleNames = Arrays.copyOf(inPuzzleNames, n * 2);
                inPuzzleStates = Arrays.copyOf(inPuzzleStates, n * 2);
            }
            curPuzzleNames[n] = name;
            curPuzzleStates[n] = state;
            n++;
        }
        return n;
    }

    /** All eighty slots, column-major; an empty string is a blank slot. */
    static List<String> compose(Minecraft client) {
        String[] slot = new String[SLOTS];
        Arrays.fill(slot, "");
        // Column A: the party - the real players on the sim's server, host first (just him in single player).
        List<String> party = SimCoop.partyNames(client);
        String self = party.get(0);
        int a = 0;
        slot[a++] = "Party (" + party.size() + ")";
        for (String name : party) {
            if (a >= ROWS) break;
            slot[a++] = "[" + SKYBLOCK_LEVEL + "] " + name + " (" + SimClasses.of(name).tabText() + ")";
        }

        // Column B: the dungeon and its puzzles.
        int b = ROWS;
        slot[b++] = "Dungeon Stats";
        slot[b++] = " Dungeon: Catacombs";
        slot[b++] = " Completed Rooms: " + SimScore.roomsCleared();
        slot[b++] = " Secrets Found: " + percent(SimScore.secretsPercent()) + "%";
        slot[b++] = " Time: " + time(SimRun.elapsedMs());
        b++;
        List<String> puzzles = puzzleRows(self);
        slot[b++] = " Puzzles: (" + puzzles.size() + ")";
        for (String row : puzzles) {
            if (b >= 2 * ROWS) break;
            slot[b++] = row;
        }

        // Column C: the team's numbers.
        int c = 2 * ROWS;
        slot[c++] = "Team Stats";
        slot[c++] = " Team Deaths: " + SimScore.deaths();
        slot[c++] = " Crypts: " + SimScore.cryptsBlown();
        slot[c] = " Secrets Found: " + SimScore.secretsFound();

        // Column D: what this world is.
        int d = 3 * ROWS;
        slot[d++] = "Info";
        slot[d++] = " " + SimSidebar.INFO_NOT_HYPIXEL;
        slot[d] = " " + SimSidebar.DISCORD;
        return List.of(slot);
    }

    /**
     * One row per puzzle room on this floor, in placement order: {@code ???: [✦]} until he has stood in it, then
     * its name with ✔ solved, ✖ failed (and who failed it), or ✦ still open.
     */
    private static List<String> puzzleRows(String self) {
        List<String> rows = new ArrayList<>();
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            String key = SimRoomPuzzles.puzzleKey(placed.name());
            if (key == null) continue;
            if (!VISITED.contains(placed.name())) {
                rows.add(" ???: [✦]");
                continue;
            }
            String shown = com.killer560.hub.scorecalc.ScoreCalculatorFeature.tabPuzzleName(placed.name());
            if (SimRoomState.isFailed(placed.name())) {
                rows.add(" " + shown + ": [✖] (" + self + ")");
            } else if (com.killer560.hub.roomsim.puzzles.SimPuzzles.isRoomComplete(placed.name())) {
                rows.add(" " + shown + ": [✔]");
            } else {
                rows.add(" " + shown + ": [✦]");
            }
        }
        return rows;
    }

    /** Up to two decimals, trailing zeros dropped: 45.2, 100, 33.33. */
    private static String percent(double value) {
        String s = String.format(Locale.ROOT, "%.2f", value);
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) {
                s = s.substring(0, s.length() - 1);
            }
        }
        return s;
    }

    private static String time(long ms) {
        long total = Math.max(0, ms / 1000);
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        return h > 0
                ? String.format(Locale.ROOT, "%dh %02dm %02ds", h, m, s)
                : String.format(Locale.ROOT, "%02dm %02ds", m, s);
    }


    private static void publish(MinecraftServer server, List<String> lines, boolean header) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        List<ClientboundPlayerInfoUpdatePacket.Entry> changed = new ArrayList<>();
        for (int i = 0; i < SLOTS; i++) {
            String line = lines.get(i);
            if (!line.equals(sent[i])) {
                changed.add(entry(i, line));
            }
        }
        ClientboundPlayerInfoUpdatePacket update = changed.isEmpty() ? null
                : packet(EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), changed);
        ClientboundPlayerInfoUpdatePacket full = null;
        ClientboundTabListPacket headerPacket = null;
        for (ServerPlayer real : players) {
            if (real.connection == null) continue;
            if (!ADDED.contains(real.connection)) {
                if (full == null) {
                    List<ClientboundPlayerInfoUpdatePacket.Entry> all = new ArrayList<>(SLOTS);
                    for (int i = 0; i < SLOTS; i++) {
                        all.add(entry(i, lines.get(i)));
                    }
                    full = packet(EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
                            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
                            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY,
                            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), all);
                }
                real.connection.send(full);
                ADDED.add(real.connection);
                header = true;
            } else if (update != null) {
                real.connection.send(update);
            }
            if (header) {
                if (headerPacket == null) {
                    headerPacket = headerFooter();
                }
                real.connection.send(headerPacket);
            }
        }
        sent = lines.toArray(new String[0]);
    }

    private static ClientboundTabListPacket headerFooter() {
        Component head = Component.literal(SimSidebar.INFO_TITLE).withStyle(ChatFormatting.GOLD);
        Component foot = Component.literal(SimSidebar.INFO_NOT_HYPIXEL).withStyle(ChatFormatting.GRAY)
                .append(Component.literal("\nDiscord: ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(SimSidebar.DISCORD).withStyle(ChatFormatting.AQUA));
        return new ClientboundTabListPacket(head, foot);
    }

    private static ClientboundPlayerInfoUpdatePacket.Entry entry(int slot, String text) {
        return new ClientboundPlayerInfoUpdatePacket.Entry(IDS[slot], PROFILES[slot], true, 0, GameType.SURVIVAL,
                Component.literal(text), false, 0, null);
    }

    /** Built with no players, then given the hand-made entries - see {@link SimPlayerInfoPacketAccessor}. */
    private static ClientboundPlayerInfoUpdatePacket packet(EnumSet<ClientboundPlayerInfoUpdatePacket.Action> actions,
                                                            List<ClientboundPlayerInfoUpdatePacket.Entry> entries) {
        ClientboundPlayerInfoUpdatePacket p = new ClientboundPlayerInfoUpdatePacket(actions, List.<ServerPlayer>of());
        ((SimPlayerInfoPacketAccessor) (Object) p).killer560smod$setEntries(List.copyOf(entries));
        return p;
    }
}
