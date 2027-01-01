package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.ModChat;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * One place to build and reset the sim's puzzles, and the {@code /simpuzzle <name>} command that builds one in front of
 * the player. Each puzzle owns its own rules and arena; this only knows their names.
 */
public final class SimPuzzles {

    /** Name to builder. Order is the order they are listed to him. */
    private static final Map<String, BiConsumer<Minecraft, BlockPos>> BUILDERS = new LinkedHashMap<>();
    private static final Map<String, Runnable> RESETS = new LinkedHashMap<>();
    /** Name to "drop the bookkeeping, touch nothing in the world" - see each puzzle's {@code forget()}. */
    private static final Map<String, Runnable> FORGETS = new LinkedHashMap<>();
    /** Name to "is it solved", for the tab list's puzzle rows. */
    private static final Map<String, java.util.function.BooleanSupplier> COMPLETE = new LinkedHashMap<>();

    static {
        BUILDERS.put("blaze", SimBlazePuzzle::build);
        BUILDERS.put("creeper", SimCreeperPuzzle::build);
        BUILDERS.put("quiz", SimQuizPuzzle::build);
        BUILDERS.put("tictactoe", SimTicTacToePuzzle::build);
        BUILDERS.put("water", SimWaterPuzzle::build);
        BUILDERS.put("boulder", SimBoulderPuzzle::build);
        BUILDERS.put("teleportmaze", SimTeleportMazePuzzle::build);
        BUILDERS.put("icefill", SimIceFillPuzzle::build);
        BUILDERS.put("icepath", SimIcePathPuzzle::build);
        RESETS.put("blaze", SimBlazePuzzle::reset);
        RESETS.put("creeper", SimCreeperPuzzle::reset);
        RESETS.put("quiz", SimQuizPuzzle::reset);
        RESETS.put("weirdos", SimWeirdosPuzzle::reset);
        RESETS.put("tictactoe", SimTicTacToePuzzle::reset);
        RESETS.put("water", SimWaterPuzzle::reset);
        RESETS.put("boulder", SimBoulderPuzzle::reset);
        RESETS.put("teleportmaze", SimTeleportMazePuzzle::reset);
        RESETS.put("icefill", SimIceFillPuzzle::reset);
        RESETS.put("icepath", SimIcePathPuzzle::reset);
        FORGETS.put("blaze", SimBlazePuzzle::forget);
        FORGETS.put("creeper", SimCreeperPuzzle::forget);
        FORGETS.put("quiz", SimQuizPuzzle::forget);
        FORGETS.put("weirdos", SimWeirdosPuzzle::forget);
        FORGETS.put("tictactoe", SimTicTacToePuzzle::forget);
        FORGETS.put("water", SimWaterPuzzle::forget);
        FORGETS.put("boulder", SimBoulderPuzzle::forget);
        FORGETS.put("teleportmaze", SimTeleportMazePuzzle::forget);
        FORGETS.put("icefill", SimIceFillPuzzle::forget);
        FORGETS.put("icepath", SimIcePathPuzzle::forget);
        COMPLETE.put("blaze", SimBlazePuzzle::isComplete);
        COMPLETE.put("creeper", SimCreeperPuzzle::isComplete);
        COMPLETE.put("quiz", SimQuizPuzzle::isComplete);
        COMPLETE.put("weirdos", SimWeirdosPuzzle::isComplete);
        COMPLETE.put("tictactoe", SimTicTacToePuzzle::isComplete);
        COMPLETE.put("water", SimWaterPuzzle::isComplete);
        COMPLETE.put("boulder", SimBoulderPuzzle::isComplete);
        COMPLETE.put("teleportmaze", SimTeleportMazePuzzle::isComplete);
        COMPLETE.put("icefill", SimIceFillPuzzle::isComplete);
        COMPLETE.put("icepath", SimIcePathPuzzle::isComplete);
    }

    /**
     * The "puzzle solved" signal, one per puzzle: takes a {@link #names()} key ({@code "icepath"}) or the room's name as
     * the live map gives it ({@code "Ice Path"}). The two blaze rooms share one class, so a blaze room name is only
     * complete when the armed arena is THAT room. False for an unknown name, never throws.
     */
    public static boolean isComplete(String rawName) {
        if (rawName == null) return false;
        String name = rawName.toLowerCase(Locale.ROOT);
        String key = COMPLETE.containsKey(name) ? name : com.killer560.hub.roomsim.SimRoomPuzzles.puzzleKey(rawName);
        java.util.function.BooleanSupplier s = key == null ? null : COMPLETE.get(key);
        try {
            if (s == null || !s.getAsBoolean()) return false;
            if (name.equals("higher blaze") || name.equals("lower blaze")) {
                return rawName.equalsIgnoreCase(SimBlazePuzzle.boundRoom());
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Whether the puzzle in the room of this NAME is solved, the per-room signal tests read by reflection. Boulder: chest
     * opened or a way open ({@code isComplete}); Water Board: its chest opened; Tic Tac Toe: finished without the AI winning; Teleport Maze:
     * the end pad reached; the rest: their own {@code isComplete}.
     *
     * @return false for an unknown room name, or a room whose puzzle is not solved
     */
    public static boolean isRoomComplete(String roomName) {
        if (roomName == null) return false;
        if (SOLVED.contains(roomName.toLowerCase(Locale.ROOT))) return true;
        try {
            return switch (roomName.toLowerCase(Locale.ROOT)) {
                case "three weirdos" -> SimWeirdosPuzzle.isComplete();
                case "quiz" -> SimQuizPuzzle.isComplete();
                case "boulder" -> SimBoulderPuzzle.isComplete();
                case "water board" -> SimWaterPuzzle.isRoomDone();
                case "tic tac toe" -> SimTicTacToePuzzle.isComplete();
                case "teleport maze" -> SimTeleportMazePuzzle.isComplete();
                case "creeper beams" -> SimCreeperPuzzle.isComplete();
                case "higher blaze", "lower blaze" -> SimBlazePuzzle.isComplete()
                        && roomName.equalsIgnoreCase(SimBlazePuzzle.boundRoom());
                case "ice fill" -> SimIceFillPuzzle.isComplete();
                case "ice path" -> SimIcePathPuzzle.isComplete();
                default -> false;
            };
        } catch (Throwable t) {
            return false;
        }
    }

    /** Rooms (lower case) solved before their puzzle class moved to a twin room on the same floor; see SimRoomPuzzles. */
    private static final java.util.Set<String> SOLVED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Remembers a solved room before its puzzle class is bound to another room. */
    public static void markSolved(String roomName) {
        if (roomName != null) SOLVED.add(roomName.toLowerCase(Locale.ROOT));
    }

    /** A new floor: no room solved yet. */
    public static void clearSolved() { SOLVED.clear(); }

    private SimPuzzles() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommands.literal("simpuzzle")
                        .then(ClientCommands.literal("reset").executes(ctx -> {
                            int n = resetForPlayer();
                            ModChat.send("Sim", n > 0 ? ModChat.text("Puzzles reset: " + n)
                                    : ModChat.dim("Nothing to reset - only failed puzzles (and Boulder) can be reset"));
                            return 1;
                        }))
                        .then(ClientCommands.argument("name",
                                        com.killer560.hub.util.ExceptWords.of(StringArgumentType.word(), "reset"))
                                .executes(ctx -> {
                                    build(Minecraft.getInstance(),
                                            StringArgumentType.getString(ctx, "name"));
                                    return 1;
                                }))
                        .executes(ctx -> {
                            ModChat.send("Sim", ModChat.dim("/simpuzzle " + String.join("|", BUILDERS.keySet())
                                    + "  |  /simpuzzle reset"));
                            return 1;
                        })));
    }

    /** Drops every puzzle's bookkeeping, see {@link #forget(String)}. */
    public static void forgetAll() { FORGETS.keySet().forEach(SimPuzzles::forget); }

    /** Every puzzle that can be built on its own, in the order they are offered. */
    public static java.util.List<String> names() { return java.util.List.copyOf(BUILDERS.keySet()); }

    /**
     * Builds one puzzle at a chosen origin, for tests ({@link #build} puts it four blocks in front of the player).
     *
     * @return false when there is no puzzle by that name
     */
    public static boolean buildAt(Minecraft client, String rawName, BlockPos origin) {
        BiConsumer<Minecraft, BlockPos> builder = BUILDERS.get(rawName.toLowerCase(Locale.ROOT));
        if (builder == null) return false;
        builder.accept(client, origin);
        return true;
    }

    private static void build(Minecraft client, String rawName) {
        if (!SimState.canAct(client)) {
            ModChat.send("Sim", ModChat.text("Puzzles only build inside the sim."));
            return;
        }
        String name = rawName.toLowerCase(Locale.ROOT);
        BiConsumer<Minecraft, BlockPos> builder = BUILDERS.get(name);
        if (builder == null) {
            ModChat.send("Sim", ModChat.text("No puzzle called " + rawName + " - "),
                    ModChat.dim(String.join(", ", BUILDERS.keySet())));
            return;
        }
        // Built a few blocks ahead so it appears in front rather than on top of the player.
        BlockPos origin = client.player.blockPosition()
                .relative(client.player.getDirection(), 4);
        builder.accept(client, origin);
        ModChat.send("Sim", ModChat.text("Built the "), ModChat.value(name), ModChat.text(" puzzle"));
    }

    /**
     * A puzzle just failed: tells Architect's First Draft directly, since the server's "PUZZLE FAIL!" broadcast it
     * normally triggers off is not sent by a local world. The settings are the same.
     */
    public static void reportFail(String puzzleName) { reportFail(puzzleName, null); }

    /**
     * The same, for a puzzle that knows which ROOM it is bound to, so the room turns red on the dungeon map. Room name,
     * not puzzle name: the two blaze rooms share one puzzle.
     */
    public static void reportFail(String puzzleName, String roomName) {
        if (roomName != null) {
            com.killer560.hub.roomsim.SimRoomState.markFailed(roomName);
            // Hypixel's fail line names the player; the sim has one player and no line.
            com.killer560.hub.dungeon.SimHost.puzzleFailed.accept(roomName);
        }
        com.killer560.hub.roomsim.SimArchitect.onPuzzleFail(puzzleName);
    }

    /**
     * Drops one puzzle's bookkeeping by name WITHOUT touching the world: {@link com.killer560.hub.roomsim.SimRoomPuzzles}
     * drops the last floor's state for puzzles the new floor lacks, which {@link #resetAll} would do to the armed ones too.
     *
     * @return false when there is no puzzle by that name
     */
    public static boolean forget(String rawName) {
        Runnable r = FORGETS.get(rawName.toLowerCase(Locale.ROOT));
        if (r == null) return false;
        try {
            r.run();
        } catch (Throwable ignored) {
            // same reason as resetAll
        }
        return true;
    }

    /**
     * Resets one puzzle by name - blocks put back, progress cleared. The client-side counterpart of
     * {@link #forget(String)}, for a puzzle whose arena is still standing.
     *
     * @return false when there is no puzzle by that name
     */
    public static boolean reset(String rawName) {
        Runnable r = RESETS.get(rawName.toLowerCase(Locale.ROOT));
        if (r == null) return false;
        try {
            r.run();
        } catch (Throwable ignored) {
            // same reason as resetAll: a puzzle failing to reset must not take the caller down with it
        }
        return true;
    }

    /**
     * The player's reset ({@code /simpuzzle reset}, or a draft with no floor built): only failed puzzles reset, Water
     * Board never, Boulder whether or not it failed. Failed rooms come from {@link com.killer560.hub.roomsim.SimRoomState}.
     *
     * @return how many puzzles were reset (0 = nothing to reset, so a draft is not used up)
     */
    public static int resetForPlayer() { return resetFailed(null); }

    /**
     * An Architect's First Draft used inside {@code room}: as on Hypixel, only that room's puzzle resets (a failed one,
     * or Boulder); anywhere else it does nothing.
     *
     * @return how many puzzles were reset (0 or 1)
     */
    public static int resetInRoom(String room) { return room == null ? 0 : resetFailed(room); }

    private static int resetFailed(String only) {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (String room : com.killer560.hub.roomsim.SimRoomState.failedRooms()) {
            if (only != null && !only.equalsIgnoreCase(room)) continue;
            String key = com.killer560.hub.roomsim.SimRoomPuzzles.puzzleKey(room);
            if (key != null && !key.equals("water")) {
                keys.add(key);
                com.killer560.hub.roomsim.SimRoomState.clearRoom(room);
            }
        }
        if (only == null || "boulder".equals(com.killer560.hub.roomsim.SimRoomPuzzles.puzzleKey(only))) {
            keys.add("boulder");
        }
        int n = 0;
        for (String key : keys) {
            if (key.equals("boulder") && !BUILT_BOULDER.getAsBoolean()) continue;
            if (key.equals("blaze") && SimBlazePuzzle.restartFailed()
                    || key.equals("tictactoe") && SimTicTacToePuzzle.restartFailed()
                    || key.equals("weirdos") && SimWeirdosPuzzle.restartFailed()
                    || key.equals("quiz") && SimQuizPuzzle.restartFailed()) {
                n++;
                continue;
            }
            if (reset(key)) {
                n++;
            }
        }
        return n;
    }

    /** Whether a Boulder arena is up to reset. */
    private static final java.util.function.BooleanSupplier BUILT_BOULDER = SimBoulderPuzzle::isBuilt;

    /** Clears every puzzle's state, for leaving the sim or restarting a run. */
    public static void resetAll() {
        // An Architect's First Draft comes through here and the room stops being failed, so the red square goes too.
        com.killer560.hub.roomsim.SimRoomState.clear();
        SOLVED.clear();
        for (Runnable r : RESETS.values()) {
            try {
                r.run();
            } catch (Throwable ignored) {
                // one puzzle failing to reset must not stop the others
            }
        }
    }
}
