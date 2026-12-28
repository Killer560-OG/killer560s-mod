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
import com.killer560.hub.util.TabText;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Higher / Lower Blaze and Creeper Beams count as done the tick the last blaze or pair is, from the world itself: Hypixel's
 * tab list and map say so up to 15 seconds later. No solver needed. A done room reads cleared on the map (Creeper Beams
 * green) until the run ends; a failed puzzle never does. The sim marks its own rooms.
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

        Puzzle(String tabName) {
            this.tabName = tabName;
        }

        void clear() {
            room = null;
            tile = -1;
            clayAndRotation = null;
            done = false;
            failed = false;
        }
    }

    private static final Puzzle BLAZE = new Puzzle("Higher Or Lower");
    private static final Puzzle BEAM = new Puzzle(BEAMS);
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static final Map<Integer, Blaze> LIVE = new HashMap<>();
    private static int deaths;
    private static int newestTick;
    private static int joinedBefore = -1;
    private static int generation;
    private static int ticks;
    private static List<int[]> pairs;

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
        return BLAZE.done && BLAZE.tile == tile || BEAM.done && BEAM.tile == tile;
    }

    /** Whether this map cell is a done puzzle room with no secret to get (Creeper Beams): the map goes straight to green. */
    public static boolean noSecret(int tile) {
        return BEAM.done && BEAM.tile == tile;
    }

    /** The room names found done this run. */
    public static List<String> doneRooms() {
        if (!BLAZE.done && !BEAM.done) return List.of();
        List<String> out = new ArrayList<>(2);
        if (BLAZE.done) out.add(BLAZE.room);
        if (BEAM.done) out.add(BEAM.room);
        return out;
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
        if (client.level == null || client.player == null || !DungeonState.isInDungeon() || DungeonState.simActive()
                || DungeonModel.isInBoss()) {
            return;
        }
        if (ticks % 10 == 0) {
            findRooms();
            if (ticks % 20 == 0) {
                for (Puzzle p : new Puzzle[]{BLAZE, BEAM}) {
                    if (p.done && tabFailed(client, p)) fail(p);
                }
            }
        }
        if (BLAZE.tile >= 0 && !BLAZE.done && !BLAZE.failed) {
            watchBlazes(client);
        }
        if (BEAM.tile >= 0 && !BEAM.failed) {
            watchBeams(client);
        }
    }

    private static void reset() {
        BLAZE.clear();
        BEAM.clear();
        resetBlazes();
        joinedBefore = -1;
    }

    private static void resetBlazes() {
        LIVE.clear();
        deaths = 0;
    }

    private static void findRooms() {
        for (Puzzle p : new Puzzle[]{BLAZE, BEAM}) {
            RoomEntry now = p.tile < 0 ? null : DungeonModel.roomEntryAt(p.tile);
            if (p.tile >= 0 && (now == null || !p.room.equals(now.name))) p.clear();
        }
        for (int[] r : DungeonModel.identifiedRoomsWithRotation()) {
            RoomEntry entry = DungeonModel.roomEntryAt(r[0]);
            String name = entry == null ? null : entry.name;
            Puzzle p = "Lower Blaze".equals(name) || "Higher Blaze".equals(name) ? BLAZE : BEAMS.equals(name) ? BEAM : null;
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
                tell(BEAM.room, false);
            }
        } else if (before > 0 && before < BEAMS_TO_SOLVE && joined >= BEAMS_TO_SOLVE) {
            done(client, BEAM);
        }
    }

    private static void done(Minecraft client, Puzzle p) {
        if (tabFailed(client, p)) return;
        p.done = true;
        ModLog.get("killer560smod-puzzles").info("[PuzzleDone] {} done", p.room);
        tell(p.room, true);
    }

    private static void fail(Puzzle p) {
        p.failed = true;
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
        if (plain.startsWith("PUZZLE FAIL! ")) {
            if (plain.contains("Blaze") || plain.contains(BLAZE.tabName)) fail(BLAZE);
            else if (plain.contains("Beams")) fail(BEAM);
        } else if (plain.startsWith("You used the Architect's First Draft to reset ")) {
            if (plain.contains(BLAZE.tabName)) {
                fail(BLAZE);
                BLAZE.failed = false;
                resetBlazes();
            } else if (plain.contains(BEAMS)) {
                fail(BEAM);
                BEAM.failed = false;
                joinedBefore = -1;
            }
        }
    }
}
