package com.killer560.hub.roomsim;

import net.minecraft.client.Minecraft;

/**
 * Whether the player is currently inside the dungeon sim, and which map they are on.
 *
 * <p>Everything the sim adds has to be gated on this and nothing else. The sim reimplements Hypixel abilities -
 * etherwarp, Wither Impact, superboom - by doing things to the player directly, and every one of those is
 * something this mod must never do on Hypixel. One flag, checked by all of them, is what keeps that line
 * somewhere it can be seen rather than spread across a dozen features.
 *
 * <p>It is deliberately not "am I in a singleplayer world": a normal singleplayer world is not the sim, and an
 * ability that fired in one would be a surprise at best.
 */
public final class SimState {

    private static boolean active;
    private static String mapCode = "";

    private SimState() {
    }

    /** True only inside a sim world the mod itself opened. */
    public static boolean isActive() { return active; }

    private static int extraPositions;

    /**
     * Server thread, 26.3 only ({@code mixin/SimMovePerTickMixin}): a second position-carrying move packet before the
     * client's tick end. Hypixel takes it (older-protocol zero-ping etherwarps answer a landing with their own PosRot beside
     * the tick's move); 26.3's vanilla server kicks it with "Invalid move player packet received", so in the sim it passes.
     * NaN and non-finite looks are still kicked by vanilla's own check before this one.
     */
    public static boolean allowExtraPosition() {
        if (!active) return false;
        extraPositions++;
        return true;
    }

    /** Positions {@link #allowExtraPosition} let through (testkit). */
    public static int extraPositions() { return extraPositions; }

    /**
     * Whether sim behavior may act right now.
     *
     * <p>Also requires a local world. If a sim session were somehow still flagged while connected to a real
     * server, every ability below would start writing positions on Hypixel, which is the one outcome that must
     * be impossible rather than unlikely.
     */
    public static boolean canAct(Minecraft client) {
        return active
                && client != null
                && client.player != null
                && client.level != null
                && client.getSingleplayerServer() != null
                && client.getCurrentServer() == null;
    }

    /**
     * May a sim world be opened right now?
     *
     * <p>Deliberately NOT {@link #canAct}, which requires a singleplayer server to already exist - useless to
     * anything whose job is to create one, and to anything running from the main menu. The only question here
     * is whether he is attached to somebody else's server, and if he is the answer is no.
     */
    public static boolean canOpen(Minecraft client) { return client != null && client.getCurrentServer() == null; }

    /**
     * A guest in ANOTHER player's sim, joined over LAN (roomsim/SimGuest, docs/SIM-COOP.md). READ-ONLY: it opens gates
     * that only read or predict (DungeonState, the dungeon-server gate, the client halves of the sim's items). Never
     * gate a position, block or entity write on it: the host's server does every write, and {@link #canAct} stays
     * false on a guest.
     */
    public static boolean isGuest(Minecraft client) { return SimGuest.isGuest(client); }

    public static void enter(String code) {
        active = true;
        SimMasks.reset();
        mapCode = code == null ? "" : code;
        // The dungeon gate is set HERE rather than on the world-load path, so it can never disagree with this
        // flag. Secret routes, auto routes, the map and every other clear feature gate on DungeonState, and a
        // sim where they all sit out is a sim he cannot practice in.
        com.killer560.hub.secrets.DungeonState.setRoomSim(true);
    }

    /**
     * Swaps the map code for a rebuild that happens without reopening the world.
     *
     * <p>{@link #enter} only runs on a world load, and {@code SimWorld.open}'s "already in the sim" shortcut
     * skips that. Until 2026-10-05 that shortcut left the PREVIOUS floor's code here, so {@link #roomNameAt} -
     * the trap-room ability rule, the sidebar's "Room:" line, the tab list - answered from the old floor: he
     * stood in Atlas and was told "No abilities in a trap room", stood in Museum and the sidebar said Atlas.
     */
    public static void replaceMapCode(String code) { mapCode = code == null ? "" : code; }

    public static void leave() {
        generatedFloor = false;
        // The floor's y shift belongs to the sim world: RoomDatabase.getCore adds it to every scan, so one left over
        // read every room of a real server (or a plain test world) as unidentified (argrimcombo-1202).
        SimAltitude.reset();
        SimWitherDoors.clear();
        com.killer560.hub.livemap.autoclear.LevelEtherGrid.dropMirror();
        active = false;
        mapCode = "";
        com.killer560.hub.secrets.DungeonState.setRoomSim(false);
    }

    /** The map code this session was built from, for showing and for sharing. */
    /** The floor the current map was generated as, for the sidebar. Defaults to F7, the one he practices. */
    private static String floorLabel = "F7";

    /**
     * Whether what is loaded is a whole generated floor rather than a single room.
     *
     * <p>The two are different things to practice in and the Dungeon Breaker treats them differently -
     * killer560 (2026-09-30): "before the countdown make it so breaker doesnt work on the generated map. If i
     * only choose one room thought then the breaker should work." A single room is a sandbox; a floor is a
     * clear, and letting him cut through its walls before the timer starts would defeat the point of it.
     */
    private static boolean generatedFloor;

    public static boolean isGeneratedFloor() { return generatedFloor; }

    public static void setGeneratedFloor(boolean value) { generatedFloor = value; }

    public static String floorLabel() { return floorLabel; }

    public static void setFloorLabel(String label) { floorLabel = label == null || label.isBlank() ? "F7" : label; }

    /**
     * The room the player is standing in, worked out from the sim's OWN map code.
     *
     * <p>Not from the Live Map, deliberately. The Live Map only scans while {@code DungeonState} believes it is
     * in a dungeon, and DungeonState decides that by reading the sidebar this feeds - so asking the Live Map
     * here would be a circle that never starts. The sim already knows exactly what it built.
     *
     * @return the room name, or null when outside every room or before a map exists
     */
    public static String currentRoomName() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null) return null;
        return roomNameAt(client.player.getBlockX(), client.player.getBlockZ());
    }

    /**
     * The room at this block column, worked out the same way as {@link #currentRoomName}.
     *
     * <p>For the sim's SERVER side ({@code SimAbilities}, {@code SimItems}): a rule like "no abilities while
     * standing in a trap room" is checked against where the server has him when the packet arrives, as Hypixel
     * checks it - not against the client's copy of him.
     */
    public static String roomNameAt(int blockX, int blockZ) {
        String code = mapCode();
        if (code == null || code.isBlank()) return null;
        MapCode.Decoded decoded = decodedMap(code);
        if (decoded == null) return null;
        // The grid's own origin and spacing, read from DungeonLayout rather than from LiveMapFeature's
        // package-private constants - one public accessor beats widening two fields.
        var origin = com.killer560.hub.livemap.DungeonLayout.cellCenter(0);
        int step = com.killer560.hub.livemap.DungeonLayout.cellCenter(1).getX() - origin.getX();
        if (step == 0) return null;
        // By TILE, not by nearest cell. Rooms sit on even cells two steps apart and a tile reaches a whole step
        // either side of its center; rounding to the nearest cell put the outer half of every 1x1 room's tile in
        // the odd connector cell beside it, which no 1x1 room covers - so anywhere within about eight blocks of a
        // wall the room was "nothing" and the sidebar fell back to "Room: Entrance". It went unseen while a single
        // room dropped him in its middle; the doorway landing (2026-10-06) puts him right there.
        int gx = 2 * Math.floorDiv(blockX - origin.getX() + step, 2 * step);
        int gz = 2 * Math.floorDiv(blockZ - origin.getZ() + step, 2 * step);
        int grid = com.killer560.hub.livemap.DungeonLayout.GRID;
        if (gx < 0 || gz < 0 || gx >= grid || gz >= grid) return null;
        int id = decoded.cellRoom()[gz * grid + gx];
        if (id < 0 || id >= decoded.nameTable().length) return null;
        return decoded.nameTable()[id];
    }

    public static String mapCode() { return mapCode; }

    /** One map code and what it decodes to (null for a code that does not decode). Immutable, swapped whole. */
    private record DecodedCode(String code, MapCode.Decoded decoded) {
    }

    private static volatile DecodedCode lastDecoded;

    /**
     * {@link MapCode#decode} of this code, decoded once per distinct code (fps-sim-1015).
     *
     * <p>{@link #roomNameAt} runs every client tick for the tab list and the sidebar, and on the server for every
     * ability packet; decoding the whole floor's base64 code each time was ~3 KB of arrays per call. The decoded
     * arrays are only read here, never handed out, so sharing them between calls is safe. Any thread: the cache is
     * one immutable record in a volatile field.
     */
    private static MapCode.Decoded decodedMap(String code) {
        DecodedCode c = lastDecoded;
        if (c != null && (c.code() == code || c.code().equals(code))) return c.decoded();
        MapCode.Decoded d = MapCode.decode(code);
        lastDecoded = new DecodedCode(code, d);
        return d;
    }
}
