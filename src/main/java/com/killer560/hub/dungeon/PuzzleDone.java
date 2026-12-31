package com.killer560.hub.dungeon;

import com.google.gson.reflect.TypeToken;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.puzzlesolvers.SolverData;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerLag;
import com.killer560.hub.util.TabText;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Puzzle rooms whose end is known before Hypixel's map says so, which is up to 15 seconds later: Higher / Lower Blaze and
 * Creeper Beams from the world (no solver needed), Tic Tac Toe from his deciding click, else it, Three Weirdos and Quiz from
 * Hypixel's chat line. A done room reads cleared on the map, green once it has no secret left to get; a failed puzzle never
 * does. Only rooms seen done before a chat line are told to listeners and counted by {@link #doneRooms}. The sim marks its
 * own rooms, but Tic Tac Toe's click is known there too.
 */
public final class PuzzleDone {

    /** Told when a puzzle room is found done, or taken back (failed, drafted again). */
    public interface Listener {
        void changed(String roomName, boolean done);
    }

    private static final String BEAMS = "Creeper Beams";
    /** Blazes of a full room: this many seen dying is the whole room, wherever he stands. */
    private static final int ALL_BLAZES = 10;
    /** He is in the room: no new blaze for this long means every one is listed. */
    private static final int SETTLE_TICKS = 10;
    private static final int BEAMS_TO_SOLVE = 4;

    private static final class Puzzle {
        final String tabName;
        String room;
        int tile = -1;
        int[] clayAndRotation;
        boolean done;
        boolean failed;
        /** Done with every secret of the room known taken. */
        boolean green;

        Puzzle(String tabName) {
            this.tabName = tabName;
        }

        void clear() {
            room = null;
            tile = -1;
            clayAndRotation = null;
            done = false;
            failed = false;
            green = false;
        }
    }

    private static final Puzzle BLAZE = new Puzzle("Higher Or Lower");
    private static final Puzzle BEAM = new Puzzle(BEAMS);
    private static final Puzzle TTT = new Puzzle("Tic Tac Toe");
    private static final Puzzle WEIRDOS = new Puzzle("Three Weirdos");
    private static final Puzzle QUIZ = new Puzzle("Quiz");
    private static final Puzzle[] ALL = {BLAZE, BEAM, TTT, WEIRDOS, QUIZ};
    /** Whether a click of his in this room still waits for the server to show it took (the cheat build's clicks). */
    public static volatile Predicate<String> unanswered = room -> false;
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static final Map<Integer, Blaze> LIVE = new HashMap<>();
    private static int deaths;
    private static int newestTick;
    private static int joinedBefore = -1;
    private static int generation;
    private static int ticks;
    private static List<int[]> pairs;
    /** Ticks Tic Tac Toe's deciding click has to take its button away (1 to 4 on Hypixel), plus any server stall. */
    private static final int CLICK_WINDOW_TICKS = 30;
    /** The square of his deciding click while its button still stands, else null. */
    private static BlockPos sentClick;
    private static int sentAt;
    private static long sentLag;
    /** Tic Tac Toe is done by his click, ahead of Hypixel's line. */
    private static boolean tttByClick;

    /** The most secrets a teammate has reported for this room, 0 when none (set where party data is read). */
    public static volatile ToIntFunction<String> partyFound = room -> 0;

    private PuzzleDone() {
    }

    public static void register() {
        ChatObserver.subscribe(m -> onChat(ChatObserver.strip(m).trim()));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PuzzleDone", PuzzleDone::tick));
    }

    public static void listen(Listener listener) {
        LISTENERS.add(listener);
    }

    /** Whether this map cell is a puzzle room found done. */
    public static boolean marked(int tile) {
        for (Puzzle p : ALL) {
            if (p.done && p.tile == tile) return true;
        }
        return false;
    }

    /** Whether this map cell is a done puzzle room with no secret left to get: the map goes straight to green. */
    public static boolean green(int tile) {
        for (Puzzle p : ALL) {
            if (p.done && p.green && p.tile == tile) return true;
        }
        return false;
    }

    private static boolean allTaken(Puzzle p) {
        RoomEntry entry = p.tile < 0 ? null : DungeonModel.roomEntryAt(p.tile);
        if (entry == null) return false;
        if (entry.secrets <= 0 || Math.max(LiveMapFeature.barSecrets(p.room), partyFound.applyAsInt(p.room)) >= entry.secrets) {
            return true;
        }
        return LiveMapFeature.foundSecretsForRoom(p.room) >= entry.secrets && !unanswered.test(p.room);
    }

    /** The room names found done this run. */
    public static List<String> doneRooms() {
        boolean ttt = TTT.done && tttByClick;
        if (!BLAZE.done && !BEAM.done && !ttt) return List.of();
        List<String> out = new ArrayList<>(3);
        if (BLAZE.done) out.add(BLAZE.room);
        if (BEAM.done) out.add(BEAM.room);
        if (ttt) out.add(TTT.room);
        return out;
    }

    /** His click on {@code square} leaves the computer no way to win: Tic Tac Toe is done now. */
    public static void ticTacToeClicked(BlockPos square) {
        Minecraft client = Minecraft.getInstance();
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (TTT.done || TTT.failed || cr == null) return;
        TTT.room = TTT.tabName;
        TTT.tile = DungeonModel.currentRoomIndex();
        TTT.clayAndRotation = cr;
        tttByClick = true; // before done(): its listeners ask doneRooms
        done(client, TTT);
        if (TTT.done) {
            sentClick = square;
            sentAt = ticks;
            sentLag = ServerLag.mark();
        }
    }

    /** His deciding click is sent and the server has not taken its button yet. */
    public static boolean ticTacToeClickPending() {
        return sentClick != null;
    }

    /** The server has taken his deciding click. */
    public static boolean ticTacToeClickTaken() {
        return TTT.done && tttByClick && sentClick == null;
    }

    private static void watchClick(Minecraft client) {
        if (!(client.level.getBlockState(sentClick).getBlock() instanceof ButtonBlock)) {
            sentClick = null;
        } else if (ticks - sentAt > CLICK_WINDOW_TICKS + ServerLag.ticksSince(sentLag)) {
            sentClick = null;
            tttByClick = false;
            TTT.done = false;
            TTT.green = false;
            ModLog.get("killer560smod-puzzles").info("[PuzzleDone] Tic Tac Toe: the click never took - not done");
            tell(TTT.room, false);
        }
    }

    /** Creeper Beams' candidate lantern pairs, room-relative {@code {x1, y1, z1, x2, y2, z2}}, each pair once. */
    public static List<int[]> beamPairs() {
        if (pairs == null) {
            List<int[]> raw = SolverData.load("creeper-beams-solutions.json", new TypeToken<List<int[]>>() {
            }.getType(), null, "killer560smod-puzzles", "[BeamsSolver]",
                    "candidate list resource missing - the solver will never highlight anything", "candidates");
            List<int[]> out = new ArrayList<>();
            List<List<Integer>> seen = new ArrayList<>();
            for (int[] e : raw == null ? List.<int[]>of() : raw) {
                if (e.length != 6 || seen.contains(List.of(e[0], e[1], e[2], e[3], e[4], e[5]))
                        || seen.contains(List.of(e[3], e[4], e[5], e[0], e[1], e[2]))) {
                    continue;
                }
                seen.add(List.of(e[0], e[1], e[2], e[3], e[4], e[5]));
                out.add(e);
            }
            pairs = List.copyOf(out);
        }
        return pairs;
    }

    /** A lantern a joined beam has used up. */
    public static boolean usedUp(BlockState state) {
        return state.is(Blocks.PRISMARINE) || state.is(Blocks.PRISMARINE_BRICKS) || state.is(Blocks.DARK_PRISMARINE);
    }

    private static void tick(Minecraft client) {
        ticks++;
        if (RUN.newRun(client.level) | generation != DungeonModel.resetGeneration()) {
            generation = DungeonModel.resetGeneration();
            reset();
        }
        if (client.level == null || client.player == null || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            return;
        }
        if (sentClick != null) watchClick(client);
        boolean sim = DungeonState.simActive();
        if (ticks % 10 == 0) {
            findRooms();
            if (ticks % 20 == 0) {
                for (Puzzle p : new Puzzle[]{BLAZE, BEAM, TTT}) {
                    if (p.done && tabFailed(client, p)) fail(p);
                }
            }
        }
        if (!sim && BLAZE.tile >= 0 && !BLAZE.done && !BLAZE.failed) {
            watchBlazes(client);
        }
        if (!sim && BEAM.tile >= 0 && !BEAM.failed) {
            watchBeams(client);
        }
        for (Puzzle p : ALL) {
            if (p.done && !p.green && allTaken(p)) {
                p.green = true;
                LiveMapFeature.puzzleMarked();
                ModLog.get("killer560smod-puzzles").info("[PuzzleDone] {} green", p.room);
            }
        }
    }

    private static void reset() {
        for (Puzzle p : ALL) p.clear();
        resetBlazes();
        joinedBefore = -1;
        sentClick = null;
        tttByClick = false;
    }

    private static void resetBlazes() {
        LIVE.clear();
        deaths = 0;
    }

    private static void findRooms() {
        for (Puzzle p : ALL) {
            RoomEntry now = p.tile < 0 ? null : DungeonModel.roomEntryAt(p.tile);
            if (p.tile >= 0 && (now == null || !p.room.equals(now.name))) p.clear();
        }
        for (int[] r : DungeonModel.identifiedRoomsWithRotation()) {
            RoomEntry entry = DungeonModel.roomEntryAt(r[0]);
            String name = entry == null ? null : entry.name;
            Puzzle p = null;
            if ("Lower Blaze".equals(name) || "Higher Blaze".equals(name)) {
                p = BLAZE;
            } else {
                for (Puzzle other : ALL) {
                    if (other.tabName.equals(name)) p = other;
                }
            }
            if (p != null) {
                p.room = name;
                p.tile = r[0];
                p.clayAndRotation = new int[]{r[1], r[2], r[3]};
            }
        }
    }

    /** A blaze counts once it was seen alive and then dying: one that only unloads never does. */
    private static void watchBlazes(Minecraft client) {
        int[] b = DungeonModel.roomWorldBounds(BLAZE.tile);
        for (Blaze blaze : client.level.getEntitiesOfClass(Blaze.class, new AABB(b[0], client.level.getMinY(), b[1],
                b[2], client.level.getMaxY(), b[3]))) {
            if (!blaze.isDeadOrDying() && LIVE.put(blaze.getId(), blaze) == null) {
                newestTick = ticks;
            }
        }
        boolean died = false;
        for (var it = LIVE.values().iterator(); it.hasNext(); ) {
            Blaze blaze = it.next();
            if (blaze.isDeadOrDying()) {
                deaths++;
                died = true;
                it.remove();
            } else if (blaze.isRemoved()) {
                it.remove();
            }
        }
        if (died && LIVE.isEmpty() && (deaths >= ALL_BLAZES
                || DungeonModel.currentRoomIndex() == BLAZE.tile && ticks - newestTick >= SETTLE_TICKS)) {
            done(client, BLAZE);
        }
    }

    /** The fourth joined pair, seen going from fewer: a room first met solved is left to the tab list. */
    private static void watchBeams(Minecraft client) {
        Level level = client.level;
        int joined = 0;
        int lit = 0;
        for (int[] c : beamPairs()) {
            BlockPos a = PuzzleCoords.real(c[0], c[1], c[2], BEAM.clayAndRotation);
            BlockPos b = PuzzleCoords.real(c[3], c[4], c[5], BEAM.clayAndRotation);
            if (!level.hasChunkAt(a) || !level.hasChunkAt(b)) return;
            BlockState atA = level.getBlockState(a);
            BlockState atB = level.getBlockState(b);
            if (usedUp(atA) && usedUp(atB)) joined++;
            else if (atA.is(Blocks.SEA_LANTERN) && atB.is(Blocks.SEA_LANTERN)) lit++;
        }
        int before = joinedBefore;
        joinedBefore = joined;
        if (BEAM.done) {
            // No joined pair left and lit ones again: the room was armed anew.
            if (joined == 0 && lit >= BEAMS_TO_SOLVE) {
                BEAM.done = false;
                BEAM.green = false;
                tell(BEAM.room, false);
            }
        } else if (before > 0 && before < BEAMS_TO_SOLVE && joined >= BEAMS_TO_SOLVE) {
            done(client, BEAM);
        }
    }

    private static void done(Minecraft client, Puzzle p) {
        if (tabFailed(client, p)) return;
        p.done = true;
        p.green = allTaken(p);
        ModLog.get("killer560smod-puzzles").info("[PuzzleDone] {} done{}", p.room, p.green ? ", green" : "");
        tell(p.room, true);
    }

    /** A puzzle Hypixel's own line ended: the map only, the score and Puzzle HUD read the line themselves. */
    private static void solvedByLine(Puzzle p) {
        if (p == TTT) sentClick = null;
        if (DungeonState.simActive() || !DungeonState.isInDungeon() || p.done) return;
        findRooms();
        p.done = true;
        p.green = allTaken(p);
        LiveMapFeature.puzzleMarked();
        ModLog.get("killer560smod-puzzles").info("[PuzzleDone] {} done by its chat line{}", p.tabName,
                p.green ? ", green" : "");
    }

    private static void fail(Puzzle p) {
        p.failed = true;
        p.green = false;
        if (p == TTT) {
            sentClick = null;
            tttByClick = false;
        }
        if (p.done) {
            p.done = false;
            tell(p.room, false);
        }
    }

    private static void tell(String room, boolean done) {
        LiveMapFeature.puzzleMarked();
        for (Listener listener : LISTENERS) {
            listener.changed(room, done);
        }
    }

    private static boolean tabFailed(Minecraft client, Puzzle p) {
        if (client.getConnection() == null) return false;
        String row = p.tabName + ": [✖]";
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String plain = TabText.plain(info);
            if (plain != null && plain.contains(row)) return true;
        }
        return false;
    }

    private static void onChat(String plain) {
        if (plain.startsWith("PUZZLE SOLVED! ") && plain.endsWith("! Good job!")) {
            if (plain.contains(" tied Tic Tac Toe")) solvedByLine(TTT);
            else if (plain.contains(" wasn't fooled by ")) solvedByLine(WEIRDOS);
        } else if (plain.startsWith("[STATUE] Oruo the Omniscient: ")
                && plain.endsWith(" answered the final question correctly!")) {
            solvedByLine(QUIZ);
        } else if (plain.startsWith("PUZZLE FAIL! ")) {
            if (plain.contains("Blaze") || plain.contains(BLAZE.tabName)) fail(BLAZE);
            else if (plain.contains("Beams")) fail(BEAM);
            else if (plain.contains(TTT.tabName)) fail(TTT);
        } else if (plain.startsWith("You used the Architect's First Draft to reset ")) {
            if (plain.contains(BLAZE.tabName)) {
                fail(BLAZE);
                BLAZE.failed = false;
                resetBlazes();
            } else if (plain.contains(TTT.tabName)) {
                fail(TTT);
                TTT.failed = false;
            } else if (plain.contains(BEAMS)) {
                fail(BEAM);
                BEAM.failed = false;
                joinedBefore = -1;
            }
        }
    }
}
