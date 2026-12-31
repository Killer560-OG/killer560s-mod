package com.killer560.hub.roomsim;

import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.roomsim.puzzles.SimBlazePuzzle;
import com.killer560.hub.roomsim.puzzles.SimBoulderPuzzle;
import com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle;
import com.killer560.hub.roomsim.puzzles.SimIceFillPuzzle;
import com.killer560.hub.roomsim.puzzles.SimIcePathPuzzle;
import com.killer560.hub.roomsim.puzzles.SimQuizPuzzle;
import com.killer560.hub.roomsim.puzzles.SimTeleportMazePuzzle;
import com.killer560.hub.roomsim.puzzles.SimTicTacToePuzzle;
import com.killer560.hub.roomsim.puzzles.SimWaterPuzzle;
import com.killer560.hub.util.ModLog;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Arms the puzzle rooms of a floor the sim just built: each puzzle class binds to the furniture already in the
 * captured room (Teleport Maze pads, Water Board levers, Creeper lanterns, Tic Tac Toe and Boulder buttons, the Ice Fill
 * and Ice Path blocks); Quiz, Three Weirdos and Blaze have none, so their spots are placed at the solver's own
 * coordinates or found by scanning the room.
 *
 * <p>Every coordinate goes through {@link RoomDatabase#toRealCoord} with the clay corner from
 * {@link SimSecrets#clayCorner}, the transform {@link SimSecrets} and {@link SimRoomIndex} use. The database rotation
 * is the paste rotation plus the capture's own turn ({@link RoomCaptureRotation}), which is recovered rather than
 * recorded, so every bind also checks itself with {@link #bestAnchor}.
 *
 * <p>{@link #armFloor} runs on the integrated server thread from {@code SimBuilder}'s {@code whenDone}, after the rooms
 * are pasted and the doorways carved (where {@link SimSecrets#place} runs): anything written earlier is pasted over.
 */
public final class SimRoomPuzzles {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    private SimRoomPuzzles() {
    }

    /**
     * One placed puzzle room, in the shape a bind needs.
     *
     * @param pasteRotation the rotation the room was physically pasted at - decides the FOOTPRINT
     * @param dbRotation the paste rotation plus the capture's own turn - decides which corner the database's
     *                   relative coordinates are measured from, and which way they run
     */
    public record Placement(RoomLibrary.Room room, int gridX, int gridZ, int pasteRotation, int dbRotation) {

        /** The anchor this placement was recorded with. */
        public Anchor anchor() { return anchorAt(dbRotation, 0); }

        /** The anchor for a different database rotation and vertical nudge, for {@link #bestAnchor}. */
        public Anchor anchorAt(int rotation, int dy) {
            int[] clay = SimSecrets.clayCorner(room, gridX, gridZ, pasteRotation, rotation);
            return new Anchor(room.name, clay[0], clay[1], rotation, dy);
        }
    }

    /** Where a room's relative coordinates land in the world; {@code dy} is a vertical correction for a capture measured off the reference (0 elsewhere). */
    public record Anchor(String room, int clayX, int clayZ, int rotation, int dy) {

        /** A room-relative block in the world the floor was built into. */
        public BlockPos world(int rx, int ry, int rz) {
            RoomEntry.Pos rel = new RoomEntry.Pos();
            rel.x = rx;
            rel.y = ry + dy;
            rel.z = rz;
            BlockPos real = RoomDatabase.toRealCoord(rel, clayX, clayZ, rotation);
            // toRealCoord leaves y untouched: add the floor's shift (SimAltitude.toWorld).
            return new BlockPos(real.getX(), SimAltitude.toWorld(real.getY()), real.getZ());
        }

        public BlockPos world(int[] rel) { return world(rel[0], rel[1], rel[2]); }
    }

    /**
     * The vertical nudge a bound room needed, by room name, so the solver ({@code PuzzleCoords.real}) measures from
     * the same place. No shipped room needs one now. Empty on a real run.
     */
    private static final java.util.Map<String, Integer> ROOM_DY = new java.util.concurrent.ConcurrentHashMap<>();

    /** The nudge for a room, 0 when it needed none. Keyed by the room's own name, case-insensitively. */
    public static int dyFor(String roomName) {
        return roomName == null || ROOM_DY.isEmpty() ? 0 : ROOM_DY.getOrDefault(roomName.toLowerCase(Locale.ROOT), 0);
    }

    /** A predicate for "is one of these blocks", for the self-checks below. */
    public static Predicate<BlockState> is(Block... blocks) {
        return state -> {
            for (Block b : blocks) {
                if (state.is(b)) return true;
            }
            return false;
        };
    }

    /** How many of {@code rels} hold a matching block at this anchor. */
    public static int hits(ServerLevel level, Anchor anchor, List<int[]> rels, Predicate<BlockState> ok) {
        return hits(level, anchor, rels, (lv, pos) -> ok.test(lv.getBlockState(pos)));
    }

    /** The same count for a test that looks at more than one block (Quiz: "solid AND standing room above" tells its rotations apart). */
    public static int hits(ServerLevel level, Anchor anchor, List<int[]> rels,
                           java.util.function.BiPredicate<ServerLevel, BlockPos> ok) {
        int found = 0;
        for (int[] rel : rels) {
            if (ok.test(level, anchor.world(rel))) {
                found++;
            }
        }
        return found;
    }

    /**
     * The anchor that puts this puzzle's furniture where the puzzle expects it: scores every rotation (and offered
     * vertical nudge) against the room as it stands and takes the winner, preferring the recorded rotation on a tie.
     * Returns null when nothing scores above {@code need}.
     *
     * @param dyCandidates vertical nudges to try; {@code {0}} unless a capture is measured off
     * @param need the minimum number of {@code rels} that must land
     */
    public static Anchor bestAnchor(ServerLevel level, Placement p, List<int[]> rels,
                                    Predicate<BlockState> ok, int[] dyCandidates, int need) {
        return bestAnchor(level, p, rels, (lv, pos) -> ok.test(lv.getBlockState(pos)), dyCandidates, need);
    }

    /** {@link #bestAnchor} for a test that has to look at more than the one block - see {@link #hits}. */
    public static Anchor bestAnchor(ServerLevel level, Placement p, List<int[]> rels,
                                    java.util.function.BiPredicate<ServerLevel, BlockPos> ok,
                                    int[] dyCandidates, int need) {
        Anchor recorded = p.anchor();
        int recordedScore = hits(level, recorded, rels, ok);
        Anchor best = recorded;
        int bestScore = recordedScore;
        for (int rotation : new int[]{0, 90, 180, 270}) {
            for (int dy : dyCandidates) {
                if (rotation == recorded.rotation() && dy == 0) continue;
                Anchor candidate = p.anchorAt(rotation, dy);
                int score = hits(level, candidate, rels, ok);
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
        }
        if (bestScore < need) {
            LOGGER.warn("Sim puzzle {}: none of the four rotations puts its furniture in the room - best {} of"
                            + " {} expected block(s). Not armed; this capture does not hold the puzzle.",
                    p.room().name, bestScore, rels.size());
            return null;
        }
        if (best.rotation() != recorded.rotation() || best.dy() != 0) {
            // Said out loud: the recovered capture turn disagreed with the furniture (expected on a handful of rooms).
            LOGGER.warn("Sim puzzle {}: bound at database rotation {} dy {} ({} of {} land), not the recorded"
                            + " rotation {} ({} land)",
                    p.room().name, best.rotation(), best.dy(), bestScore, rels.size(),
                    recorded.rotation(), recordedScore);
            // The map follows the furniture: SimRoomIndex.correct takes the rotation and corner (armFloor runs before the
            // floor is published). The dy nudge travels by room name (ROOM_DY); the map publishes no height.
            if (best.dy() != 0) {
                ROOM_DY.put(p.room().name.toLowerCase(Locale.ROOT), best.dy());
            }
            if (best.rotation() != recorded.rotation()
                    && SimRoomIndex.correct(p.gridX(), p.gridZ(), best.clayX(), best.clayZ(), best.rotation())) {
                LOGGER.info("Sim puzzle {}: the live map now reports database rotation {} for this room too, so"
                        + " its solver measures from the same corner the puzzle was bound at",
                        p.room().name, best.rotation());
            }
        } else {
            LOGGER.info("Sim puzzle {}: bound at database rotation {} - {} of {} expected block(s) present",
                    p.room().name, best.rotation(), bestScore, rels.size());
        }
        return best;
    }

    /** The puzzle CLASS a room belongs to, by the name {@code SimPuzzles} registers it under, or null. Also read by {@link SimTabList}. */
    public static String puzzleKey(String roomName) {
        if (roomName == null) return null;
        return switch (roomName.toLowerCase(Locale.ROOT)) {
            case "water board" -> "water";
            case "teleport maze" -> "teleportmaze";
            case "tic tac toe" -> "tictactoe";
            case "creeper beams" -> "creeper";
            case "boulder" -> "boulder";
            case "ice fill" -> "icefill";
            // Oruo's trivia and the three weirdos share a shape (SimQuizPuzzle stands in for both).
            case "quiz", "three weirdos" -> "quiz";
            case "higher blaze", "lower blaze" -> "blaze";
            case "ice path" -> "icepath";
            default -> null;
        };
    }

    /**
     * Drops the last floor's puzzles, before a build as well as before arming: SimBlessingChests lets a solved Tic Tac Toe's
     * wall fall wherever the room index has that room, and that is the new floor from the moment its build starts.
     */
    static void forgetFloor() {
        // forget(), not reset(): reset() would put the old blocks back over this floor and reads the client.
        for (String name : com.killer560.hub.roomsim.puzzles.SimPuzzles.names()) {
            com.killer560.hub.roomsim.puzzles.SimPuzzles.forget(name);
        }
        // Last floor's red squares with it. Nothing on THIS floor has been failed yet.
        SimRoomState.clear();
        com.killer560.hub.roomsim.puzzles.SimPuzzles.clearSolved();
        WAITING.clear();
        BOUND.clear();
        TOLD.clear();
        // And the last floor's measured nudges (a stale entry would move a solver in a room that needs none).
        ROOM_DY.clear();
    }

    /** Arms every puzzle room on the just-built floor; server thread only. Returns how many were armed. */
    public static int armFloor(ServerLevel level) {
        if (level == null) return 0;
        forgetFloor();
        int armed = 0;
        int seen = 0;
        // One of each puzzle CLASS: each is a singleton holding one arena's static state, and a second bind would silently replace the first.
        Set<String> tried = new HashSet<>();
        StringBuilder names = new StringBuilder();
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            RoomLibrary.Room room = RoomLibrary.get(placed.name());
            if (room == null) continue;
            String key = placed.name().toLowerCase(Locale.ROOT);
            Placement p = new Placement(room, placed.gridX(), placed.gridZ(),
                    placed.pasteRotation(), placed.rotation());
            String puzzle = puzzleKey(key);
            if (puzzle == null) continue;
            seen++;
            if (!tried.add(puzzle)) {
                // The class holds one arena: this twin is armed once the first is solved and a player walks in.
                LOGGER.info("Sim puzzles: {} is the second {} room on this floor - armed once the first is solved",
                        placed.name(), puzzle);
                WAITING.add(new Object[]{puzzle, p, key, placed.name()});
                continue;
            }
            // Wrapped: a throw here would skip the rest of the build callback (secret audit, mimic, map publish, loading screen).
            boolean ok;
            try {
                ok = bind(level, puzzle, p, key);
            } catch (Throwable t) {
                LOGGER.error("Sim puzzles: binding {} in {} threw - the room is left as scenery and the rest "
                        + "of the floor is unaffected", puzzle, placed.name(), t);
                ok = false;
            }
            if (ok) {
                BOUND.put(puzzle, placed.name());
                armed++;
                names.append(names.isEmpty() ? "" : ", ").append(placed.name());
                // What the solver will be told, next to what the puzzle bound at; they agree by construction (the map publish reads this table).
                for (SimRoomIndex.Placed after : SimRoomIndex.placed()) {
                    if (after.gridX() == placed.gridX() && after.gridZ() == placed.gridZ()) {
                        LOGGER.info("Sim puzzles: {} will be published to the live map at clay {},{} rotation {}"
                                        + " (pasted at {}, nudge {}) - this is what its solver measures from",
                                placed.name(), after.clayX(), after.clayZ(), after.rotation(),
                                after.pasteRotation(), dyFor(placed.name()));
                        break;
                    }
                }
            } else {
                LOGGER.warn("Sim puzzles: {} was NOT armed", placed.name());
            }
        }
        // Loud either way: a floor whose puzzle rooms went unarmed must say which and why.
        if (seen == 0) {
            LOGGER.info("Sim puzzles: no puzzle room on this floor");
        } else {
            LOGGER.info("Sim puzzles: {} of {} puzzle room(s) armed{}", armed, seen,
                    armed == 0 ? "" : " - " + names);
            final int a = armed;
            final int s = seen;
            final String list = names.toString();
            net.minecraft.client.Minecraft.getInstance().execute(() ->
                    com.killer560.hub.util.ModChat.send("Sim",
                            com.killer560.hub.util.ModChat.text("Puzzles armed: "),
                            com.killer560.hub.util.ModChat.value(a + " of " + s),
                            com.killer560.hub.util.ModChat.dim(list.isEmpty() ? "" : " (" + list + ")")));
        }
        return armed;
    }

    /**
     * Every world position in a placed room whose CAPTURE holds one of these blocks. Reads room data, not the world
     * (secret chests are already in); uses the PASTE transform ({@code RoomPlacer.rotateLocal}), not the database one.
     */
    public static List<BlockPos> capturedBlocks(Placement p, Block... blocks) {
        RoomLibrary.Room room = p.room();
        List<BlockPos> out = new ArrayList<>();
        Set<Integer> wanted = new HashSet<>();
        for (int i = 0; i < room.palette.size(); i++) {
            String id = room.palette.get(i);
            int bracket = id.indexOf('[');
            String bare = bracket < 0 ? id : id.substring(0, bracket);
            for (Block b : blocks) {
                if (bare.equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).toString())) {
                    wanted.add(i);
                }
            }
        }
        if (wanted.isEmpty()) return out;
        BlockPos origin = com.killer560.hub.livemap.DungeonLayout.cellCenter(
                p.gridZ() * com.killer560.hub.livemap.DungeonLayout.GRID + p.gridX());
        int worldX0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
        int worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
        for (int y = room.minY; y <= room.maxY; y++) {
            for (int x = 0; x < room.sizeX; x++) {
                for (int z = 0; z < room.sizeZ; z++) {
                    if (!wanted.contains((int) room.at(x, y, z))) continue;
                    int[] local = RoomPlacer.rotateLocal(x, z, room.sizeX, room.sizeZ, p.pasteRotation());
                    out.add(new BlockPos(worldX0 + local[0], SimAltitude.toWorld(y), worldZ0 + local[1]));
                }
            }
        }
        return out;
    }

    /**
     * Writes the capture's own {@code block}s back where the paste put them, for a puzzle whose furniture is gone by the time
     * it is armed. Server thread.
     *
     * @return how many were not standing
     */
    public static int restoreCaptured(ServerLevel level, Placement p, Block block) {
        RoomLibrary.Room room = p.room();
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).toString();
        BlockPos origin = com.killer560.hub.livemap.DungeonLayout.cellCenter(
                p.gridZ() * com.killer560.hub.livemap.DungeonLayout.GRID + p.gridX());
        int worldX0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
        int worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
        int restored = 0;
        for (int y = room.minY; y <= room.maxY; y++) {
            for (int x = 0; x < room.sizeX; x++) {
                for (int z = 0; z < room.sizeZ; z++) {
                    int index = room.at(x, y, z);
                    if (index < 0 || !room.palette.get(index).startsWith(id)) continue;
                    BlockState state = RoomPlacer.resolve(room.palette.get(index));
                    int[] local = RoomPlacer.rotateLocal(x, z, room.sizeX, room.sizeZ, p.pasteRotation());
                    BlockPos at = new BlockPos(worldX0 + local[0], SimAltitude.toWorld(y), worldZ0 + local[1]);
                    if (state == null || level.getBlockState(at).is(block)) continue;
                    LOGGER.warn("Sim puzzle {}: {} stood where the capture has {} at {} - put back", room.name,
                            level.getBlockState(at).getBlock(), id, at.toShortString());
                    level.setBlockAndUpdate(at, state.rotate(RoomPlacer.toVanillaRotation(p.pasteRotation())));
                    restored++;
                }
            }
        }
        return restored;
    }

    /**
     * Where ONE capture-local coordinate ended up in the world, same paste transform as {@link #capturedBlocks}; for
     * writing at a spot found by decoding the capture. Capture-local, NOT database-relative.
     */
    public static BlockPos capturedPos(Placement p, int cx, int cy, int cz) {
        RoomLibrary.Room room = p.room();
        BlockPos origin = com.killer560.hub.livemap.DungeonLayout.cellCenter(
                p.gridZ() * com.killer560.hub.livemap.DungeonLayout.GRID + p.gridX());
        int worldX0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
        int worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
        int[] local = RoomPlacer.rotateLocal(cx, cz, room.sizeX, room.sizeZ, p.pasteRotation());
        return new BlockPos(worldX0 + local[0], SimAltitude.toWorld(cy), worldZ0 + local[1]);
    }

    /** Second rooms of a puzzle class on this floor, not armed yet: {class, Placement, key, room name}. */
    private static final List<Object[]> WAITING = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Puzzle class to the room it is armed in now. */
    private static final java.util.Map<String, String> BOUND = new java.util.concurrent.ConcurrentHashMap<>();
    /** Waiting rooms already told to solve their twin first, so the line goes once a visit. */
    private static final Set<String> TOLD = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Arms a waiting twin room when a player walks in and its class's armed room is solved. */
    public static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (WAITING.isEmpty() || server.getTickCount() % 10 != 0) return;
            for (net.minecraft.server.level.ServerPlayer sp : server.getPlayerList().getPlayers()) {
                String room = SimWhere.roomNameAt(sp.blockPosition());
                if (room == null) continue;
                for (Object[] w : WAITING) {
                    if (room.equals(w[3])) armWaiting(server.overworld(), w);
                }
            }
        });
    }

    private static void armWaiting(ServerLevel level, Object[] w) {
        String puzzle = (String) w[0];
        String room = (String) w[3];
        String first = BOUND.get(puzzle);
        if (first != null && !com.killer560.hub.roomsim.puzzles.SimPuzzles.isRoomComplete(first)) {
            if (TOLD.add(room)) {
                net.minecraft.client.Minecraft.getInstance().execute(() -> com.killer560.hub.util.ModChat.send("Sim",
                        com.killer560.hub.util.ModChat.dim("Solve " + first + " first - the sim arms " + room
                                + " once it is solved")));
            }
            return;
        }
        WAITING.remove(w);
        if (first != null) com.killer560.hub.roomsim.puzzles.SimPuzzles.markSolved(first);
        boolean ok;
        try {
            ok = bind(level, puzzle, (Placement) w[1], (String) w[2]);
        } catch (Throwable t) {
            LOGGER.error("Sim puzzles: binding {} in {} threw", puzzle, room, t);
            ok = false;
        }
        if (ok) BOUND.put(puzzle, room);
        LOGGER.info("Sim puzzles: {} {} now that {} is solved", room, ok ? "armed" : "was NOT armed", first);
    }

    /** One bind, picked by puzzle name; split out so every puzzle goes through the guard in {@link #armFloor}. */
    private static boolean bind(ServerLevel level, String puzzle, Placement p, String key) {
        return switch (puzzle) {
            case "water" -> SimWaterPuzzle.bindAt(level, p);
            case "teleportmaze" -> SimTeleportMazePuzzle.bindAt(level, p);
            case "tictactoe" -> SimTicTacToePuzzle.bindAt(level, p);
            case "creeper" -> SimCreeperPuzzle.bindAt(level, p);
            case "boulder" -> SimBoulderPuzzle.bindAt(level, p);
            case "icefill" -> SimIceFillPuzzle.bindAt(level, p);
            case "icepath" -> SimIcePathPuzzle.bindAt(level, p);
            case "quiz" -> SimQuizPuzzle.bindAt(level, p);
            case "blaze" -> SimBlazePuzzle.bindAt(level, p, key.startsWith("higher"));
            default -> false;
        };
    }

}
