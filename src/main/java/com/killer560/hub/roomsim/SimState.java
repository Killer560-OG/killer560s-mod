package com.killer560.hub.roomsim;

import net.minecraft.client.Minecraft;

/**
 * Whether the player is inside the dungeon sim, and which map they are on. Everything the sim adds is gated on this one
 * flag, because it does things to the player directly that this mod must never do on Hypixel; it is not "a
 * singleplayer world".
 */
public final class SimState {

    private static boolean active;
    /** The map code this session was built from, for showing and for sharing. */
    private static String mapCode = "";

    private SimState() {
    }

    /** True only inside a sim world the mod itself opened. */
    public static boolean isActive() { return active; }

    private static int extraPositions;

    /**
     * Server thread, 26.3 only ({@code mixin/SimMovePerTickMixin}): a second position-carrying move packet before the
     * client's tick end. Hypixel takes it (zero-ping etherwarps answer a landing with their own PosRot); 26.3's vanilla
     * server kicks it, so the sim lets it pass. NaN and non-finite looks are still kicked by vanilla's own check.
     */
    public static boolean allowExtraPosition() {
        if (!active) return false;
        extraPositions++;
        return true;
    }

    /** Positions {@link #allowExtraPosition} let through (testkit). */
    public static int extraPositions() { return extraPositions; }

    /** Whether sim behavior may act right now; also requires a local world, so a flag left on while connected to a real server can never write positions. */
    public static boolean canAct(Minecraft client) {
        return active
                && client != null
                && client.player != null
                && client.level != null
                && client.getSingleplayerServer() != null
                && client.getCurrentServer() == null;
    }

    /** May a sim world be opened right now? Not {@link #canAct}, which needs a singleplayer server to exist already; only false while attached to somebody else's server. */
    public static boolean canOpen(Minecraft client) { return client != null && client.getCurrentServer() == null; }

    /**
     * A guest in ANOTHER player's sim, joined over LAN (docs/SIM-COOP.md). READ-ONLY: it opens gates that only read or
     * predict; never gate a position, block or entity write on it ({@link #canAct} stays false on a guest).
     */
    public static boolean isGuest(Minecraft client) { return SimGuest.isGuest(client); }

    public static void enter(String code) {
        active = true;
        SimMasks.reset();
        mapCode = code == null ? "" : code;
        // The dungeon gate is set HERE so it can never disagree with this flag (secret routes, auto routes and the map gate on DungeonState).
        com.killer560.hub.secrets.DungeonState.setRoomSim(true);
    }

    /** Swaps the map code for a rebuild that happens without reopening the world ({@link #enter} only runs on a world load), so {@link #roomNameAt} answers from the current floor. */
    public static void replaceMapCode(String code) { mapCode = code == null ? "" : code; }

    public static void leave() {
        generatedFloor = false;
        // The floor's y shift belongs to the sim world: RoomDatabase.getCore adds it to every scan, so a leftover one misread every room of a real server.
        SimAltitude.reset();
        SimWitherDoors.clear();
        com.killer560.hub.dungeon.SimHost.ether.dropMirror();
        active = false;
        mapCode = "";
        com.killer560.hub.secrets.DungeonState.setRoomSim(false);
    }

    /** The floor the current map was generated as, for the sidebar. Defaults to F7, the one he practices. */
    private static String floorLabel = "F7";

    /** Whether what is loaded is a whole generated floor rather than a single room (a sandbox: the Dungeon Breaker works before the countdown there, not on a floor). */
    private static boolean generatedFloor;

    public static boolean isGeneratedFloor() { return generatedFloor; }

    public static void setGeneratedFloor(boolean value) { generatedFloor = value; }

    public static String floorLabel() { return floorLabel; }

    public static void setFloorLabel(String label) { floorLabel = label == null || label.isBlank() ? "F7" : label; }

    /**
     * The room the player is standing in, worked out from the sim's OWN map code (the Live Map only scans once
     * DungeonState believes it is in a dungeon, which this feeds).
     *
     * @return the room name, or null when outside every room or before a map exists
     */
    public static String currentRoomName() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null) return null;
        return roomNameAt(client.player.getBlockX(), client.player.getBlockZ());
    }

    /** The room at this block column, worked out like {@link #currentRoomName}; for the sim's SERVER side, which checks rules against where the server has him. */
    public static String roomNameAt(int blockX, int blockZ) {
        String code = mapCode();
        if (code == null || code.isBlank()) return null;
        MapCode.Decoded decoded = decodedMap(code);
        if (decoded == null) return null;
        // The grid's origin and spacing from DungeonLayout, not LiveMapFeature's package-private constants.
        var origin = com.killer560.hub.livemap.DungeonLayout.cellCenter(0);
        int step = com.killer560.hub.livemap.DungeonLayout.cellCenter(1).getX() - origin.getX();
        if (step == 0) return null;
        // By TILE, not nearest cell: rooms sit on even cells and a tile reaches a whole step either side of its center;
        // rounding put the outer half of a 1x1 room in the odd connector cell, which no 1x1 room covers.
        int gx = 2 * Math.floorDiv(blockX - origin.getX() + step, 2 * step);
        int gz = 2 * Math.floorDiv(blockZ - origin.getZ() + step, 2 * step);
        int grid = com.killer560.hub.livemap.DungeonLayout.GRID;
        if (gx < 0 || gz < 0 || gx >= grid || gz >= grid) return null;
        int id = decoded.cellRoom()[gz * grid + gx];
        if (id < 0 || id >= decoded.nameTable().length) return null;
        return decoded.nameTable()[id];
    }

    /** Whether this column lies in the one block between two tiles: a doorway, which {@link #roomNameAt} gives to one of the rooms. */
    static boolean betweenTiles(int blockX, int blockZ) {
        var first = com.killer560.hub.livemap.DungeonLayout.cellCenter(0);
        int tile = 2 * (com.killer560.hub.livemap.DungeonLayout.cellCenter(1).getX() - first.getX());
        return tile > 0 && (Math.floorMod(blockX - first.getX(), tile) == tile / 2
                || Math.floorMod(blockZ - first.getZ(), tile) == tile / 2);
    }

    public static String mapCode() { return mapCode; }

    /** One map code and what it decodes to (null for a code that does not decode). Immutable, swapped whole. */
    private record DecodedCode(String code, MapCode.Decoded decoded) {
    }

    private static volatile DecodedCode lastDecoded;

    /** {@link MapCode#decode} of this code, decoded once per distinct code: {@link #roomNameAt} runs every client tick and on the server for every ability packet. The arrays are never handed out; any thread (one immutable record in a volatile field). */
    private static MapCode.Decoded decodedMap(String code) {
        DecodedCode c = lastDecoded;
        if (c != null && (c.code() == code || c.code().equals(code))) return c.decoded();
        MapCode.Decoded d = MapCode.decode(code);
        lastDecoded = new DecodedCode(code, d);
        return d;
    }
}
