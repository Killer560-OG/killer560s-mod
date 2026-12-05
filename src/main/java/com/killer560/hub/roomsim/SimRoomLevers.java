package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Levers that open a way through, in rooms that are not puzzles. A capture holds the gate blocks and the lever but
 * nothing connects them (Hypixel moves the blocks by command), so {@link #RULES} writes the pairing once per room in
 * CAPTURE-LOCAL coordinates (what {@code /simwhere} prints and {@link SimRoomPuzzles#capturedPos} takes).
 *
 * <p>A rule may name the blocks it takes ({@link Rule#only}) when the gate shares its box with its frame. A gate opens
 * as on Hypixel: its blocks turn to BARRIER when the lever registers and to air {@link #GATE_BARRIER_TICKS} server
 * ticks later. Opening is one-way and once only; a fresh floor rearms everything.
 */
public final class SimRoomLevers {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /**
     * One room's lever and what it clears, all in capture-local coordinates.
     *
     * @param room  the room name, matched case-insensitively
     * @param lever the lever block
     * @param from  one corner of the box to clear, inclusive
     * @param to    the opposite corner, inclusive
     * @param place where a lever the capture lacks is put: {@code FLOOR} on the block under it, {@code CEILING}
     *              hanging from the block over it, or null when the capture has the lever
     * @param only  the block ids (path, e.g. {@code iron_bars}) the lever takes; empty takes everything in the box
     */
    private record Rule(String room, int[] lever, int[] from, int[] to, AttachFace place, Set<String> only) {
        Rule(String room, int[] lever, int[] from, int[] to) {
            this(room, lever, from, to, null, Set.of());
        }

        Rule(String room, int[] lever, int[] from, int[] to, boolean place) {
            this(room, lever, from, to, place ? AttachFace.FLOOR : null, Set.of());
        }

        /** The same rule taking only these blocks. */
        Rule only(String... ids) { return new Rule(room, lever, from, to, place, Set.of(ids)); }

        /** The same rule with its lever placed, hanging from the block over it. */
        Rule ceiling() { return new Rule(room, lever, from, to, AttachFace.CEILING, only); }
    }

    private static final List<Rule> RULES = List.of(
            new Rule("Mines",
                    new int[]{35, 79, 60}, new int[]{50, 78, 58}, new int[]{50, 84, 60}),
            new Rule("Pressure Plates",
                    new int[]{22, 83, 16}, new int[]{54, 93, 15}, new int[]{55, 97, 17}),
            new Rule("Bridges",
                    new int[]{55, 59, 29}, new int[]{10, 81, 15}, new int[]{10, 86, 17}),
            new Rule("Raccoon",
                    new int[]{25, 70, 29}, new int[]{24, 69, 19}, new int[]{26, 72, 19}),
            new Rule("Logs",
                    new int[]{29, 84, 6}, new int[]{20, 69, 23}, new int[]{21, 72, 26}, true),
            new Rule("Arrow Trap",
                    new int[]{16, 70, 24}, new int[]{14, 69, 8}, new int[]{18, 73, 8}, true),
            new Rule("Redstone Warrior",
                    new int[]{16, 62, 5}, new int[]{15, 58, 27}, new int[]{17, 62, 27}),
            new Rule("Hallway",
                    new int[]{11, 76, 93}, new int[]{28, 69, 73}, new int[]{29, 72, 74}),
            new Rule("Knight",
                    new int[]{4, 70, 10}, new int[]{24, 69, 21}, new int[]{27, 72, 22}),
            new Rule("Atlas",
                    new int[]{54, 67, 32}, new int[]{7, 80, 25}, new int[]{9, 83, 26}),
            new Rule("Long Hall",
                    new int[]{21, 70, 28}, new int[]{20, 84, 11}, new int[]{22, 88, 11}),
            new Rule("Deathmite",
                    new int[]{54, 70, 16}, new int[]{28, 65, 15}, new int[]{28, 70, 17}),
            new Rule("Doors",
                    new int[]{62, 59, 16}, new int[]{51, 58, 15}, new int[]{51, 63, 17}),
            new Rule("Doors",
                    new int[]{51, 59, 2}, new int[]{40, 58, 15}, new int[]{40, 64, 17}),
            new Rule("Doors",
                    new int[]{44, 59, 16}, new int[]{24, 58, 15}, new int[]{24, 64, 17}),
            new Rule("Doors",
                    new int[]{46, 59, 16}, new int[]{20, 58, 15}, new int[]{20, 64, 17}),
            new Rule("Buttons",
                    new int[]{43, 81, 58}, new int[]{56, 80, 16}, new int[]{58, 88, 16}),
            new Rule("Dome",
                    new int[]{22, 75, 7}, new int[]{21, 77, 4}, new int[]{22, 81, 6}),
            new Rule("Cobble Wall Pillar",
                    new int[]{8, 69, 21}, new int[]{18, 60, 27}, new int[]{20, 63, 28}, true),
            new Rule("Golden Oasis",
                    new int[]{30, 71, 26}, new int[]{5, 69, 11}, new int[]{8, 72, 12}, true),
            new Rule("Grass Ruin",
                    new int[]{32, 53, 7}, new int[]{37, 52, 8}, new int[]{37, 58, 12}).only("iron_bars"),
            // The wood door across the gallery holds the route's Entrance 1; it is not a bridge.
            new Rule("Grass Ruin",
                    new int[]{32, 82, 3}, new int[]{29, 63, 14}, new int[]{35, 71, 14})
                    .only("oak_wood", "spruce_stairs", "oak_log"),
            new Rule("Layers",
                    new int[]{6, 76, 3}, new int[]{5, 69, 10}, new int[]{7, 73, 10})
                    .only("oak_wood", "spruce_stairs", "iron_bars"),
            new Rule("Layers",
                    new int[]{9, 90, 33}, new int[]{46, 69, 47}, new int[]{46, 72, 49}, true),
            new Rule("Mines",
                    new int[]{53, 79, 10}, new int[]{47, 80, 11}, new int[]{47, 83, 15}),
            new Rule("Mines",
                    new int[]{15, 80, 4}, new int[]{4, 90, 19}, new int[]{8, 95, 19}),
            new Rule("Mossy",
                    new int[]{64, 70, 30}, new int[]{55, 89, 3}, new int[]{56, 95, 6}),
            new Rule("Overgrown",
                    new int[]{4, 81, 16}, new int[]{25, 79, 11}, new int[]{28, 82, 11}),
            new Rule("Pipes",
                    new int[]{53, 94, 16}, new int[]{62, 54, 24}, new int[]{66, 63, 24}),
            new Rule("Pirate",
                    new int[]{44, 82, 16}, new int[]{6, 82, 15}, new int[]{7, 89, 18}),
            new Rule("Pressure Plates",
                    new int[]{6, 71, 26}, new int[]{12, 70, 22}, new int[]{12, 75, 26}),
            new Rule("Purple Flags",
                    new int[]{30, 55, 28}, new int[]{25, 49, 13}, new int[]{27, 53, 13}, true).ceiling(),
            new Rule("Redstone Crypt",
                    new int[]{16, 68, 16}, new int[]{5, 69, 15}, new int[]{6, 74, 17}).only("oak_log"),
            new Rule("Redstone Key",
                    new int[]{6, 70, 28}, new int[]{25, 69, 11}, new int[]{27, 74, 11}).only("acacia_log"),
            new Rule("Supertall",
                    new int[]{51, 77, 47}, new int[]{43, 73, 30}, new int[]{44, 81, 34}),
            new Rule("Supertall",
                    new int[]{10, 98, 25}, new int[]{43, 95, 30}, new int[]{44, 103, 34}),
            new Rule("Supertall",
                    new int[]{13, 131, 8}, new int[]{30, 117, 20}, new int[]{34, 125, 21}),
            new Rule("Supertall",
                    new int[]{54, 142, 52}, new int[]{52, 139, 55}, new int[]{54, 139, 57}),
            new Rule("Water",
                    new int[]{16, 70, 8}, new int[]{7, 69, 5}, new int[]{8, 72, 6}),
            new Rule("Withermancer",
                    new int[]{25, 61, 4}, new int[]{27, 111, 15}, new int[]{27, 117, 17}).only("iron_bars"),
            new Rule("Rails",
                    new int[]{46, 71, 24}, new int[]{54, 49, 42}, new int[]{58, 54, 42}).only("cobblestone_wall"),
            new Rule("Spider",
                    new int[]{28, 93, 33}, new int[]{21, 83, 31}, new int[]{21, 87, 35}).only("cobblestone_wall"),
            new Rule("Buttons",
                    new int[]{59, 70, 37}, new int[]{30, 73, 18}, new int[]{30, 76, 20}),
            new Rule("End",
                    new int[]{8, 84, 6}, new int[]{14, 69, 11}, new int[]{18, 76, 11}),
            new Rule("Gravel",
                    new int[]{5, 69, 64}, new int[]{19, 69, 34}, new int[]{21, 73, 34}),
            new Rule("Dip",
                    new int[]{5, 79, 20}, new int[]{17, 78, 17}, new int[]{18, 82, 18}),
            new Rule("Criss Cross",
                    new int[]{16, 75, 2}, new int[]{15, 66, 14}, new int[]{17, 70, 14}).only("oak_log"),
            new Rule("Lava Ravine",
                    new int[]{43, 84, 55}, new int[]{7, 88, 38}, new int[]{11, 92, 38}),
            new Rule("Lots Of Floors",
                    new int[]{19, 62, 17}, new int[]{20, 76, 25}, new int[]{21, 81, 27}),
            new Rule("Museum",
                    new int[]{54, 84, 27}, new int[]{48, 69, 30}, new int[]{48, 77, 34}),
            new Rule("Rare Pillars",
                    new int[]{7, 88, 28}, new int[]{11, 69, 11}, new int[]{11, 75, 13}),
            new Rule("Red Green",
                    new int[]{2, 61, 16}, new int[]{8, 74, 15}, new int[]{8, 77, 17}, true),
            // Second lever for Atlas's door; the route pairs it with the bars at x=14, which stay.
            new Rule("Atlas",
                    new int[]{61, 90, 34}, new int[]{7, 80, 25}, new int[]{9, 83, 26}),
            new Rule("Red Blue",
                    new int[]{55, 69, 6}, new int[]{57, 69, 12}, new int[]{60, 74, 12}));

    /** Lever world position to the blocks it clears, for the floor currently standing. */
    private static final Map<BlockPos, List<BlockPos>> ARMED = new ConcurrentHashMap<>();
    /** Server ticks a gate stays BARRIER (25 on Hypixel). */
    static final int GATE_BARRIER_TICKS = 25;
    /** Gates in their barrier phase, server thread only: blocks and the ticks left. Emptied with the floor. */
    private static final List<Object[]> DROPPING = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Which room each armed lever belongs to, for the chat line. */
    private static final Map<BlockPos, String> ROOM_OF = new ConcurrentHashMap<>();

    private SimRoomLevers() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (DROPPING.isEmpty()) return;
            ServerLevel level = server.overworld();
            DROPPING.removeIf(g -> {
                int left = (Integer) g[1] - 1;
                g[1] = left;
                if (left > 0) return false;
                @SuppressWarnings("unchecked")
                List<BlockPos> blocks = (List<BlockPos>) g[0];
                for (BlockPos pos : blocks) {
                    if (level.getBlockState(pos).is(Blocks.BARRIER)) {
                        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                    }
                }
                return true;
            });
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            Minecraft client = Minecraft.getInstance();
            // Both sides fire in singleplayer: handle the click once, as SimDoors does.
            boolean guest = SimCoop.isGuestUse(player, level);
            if (!guest && (!level.isClientSide() || !SimState.canAct(client) || player != client.player)) {
                return InteractionResult.PASS;
            }
            List<BlockPos> blocks = ARMED.remove(hit.getBlockPos());
            if (blocks == null) return InteractionResult.PASS;
            String room = ROOM_OF.remove(hit.getBlockPos());
            // A co-op guest's lever opens the same gate, on his client thread like his own.
            if (guest) client.execute(() -> open(client, blocks, room)); else open(client, blocks, room);
            // PASS so vanilla still flips the lever (click, sound, animation).
            return InteractionResult.PASS;
        });
    }

    /** Arms every rule whose room is on the just-built floor; server thread only. Returns how many levers were armed. */
    public static int armFloor(ServerLevel level) {
        ARMED.clear();
        DROPPING.clear();
        ROOM_OF.clear();
        if (level == null) return 0;
        int armed = 0;
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            for (Rule written : RULES) {
                if (!written.room().equalsIgnoreCase(placed.name())) continue;
                RoomLibrary.Room room = RoomLibrary.get(placed.name());
                if (room == null) continue;
                Rule rule = fit(written, room);
                SimRoomPuzzles.Placement p = new SimRoomPuzzles.Placement(room,
                        placed.gridX(), placed.gridZ(), placed.pasteRotation(), placed.rotation());
                BlockPos lever = SimRoomPuzzles.capturedPos(p,
                        rule.lever()[0], rule.lever()[1], rule.lever()[2]);
                // A lever the capture lacks is put on (or under) its block, only into air.
                if (rule.place() != null && level.getBlockState(lever).isAir()) {
                    level.setBlockAndUpdate(lever, Blocks.LEVER.defaultBlockState()
                            .setValue(LeverBlock.FACE, rule.place()));
                    SimBuildQueue.touched(lever.getX(), lever.getZ());
                }
                // OFF to begin with as on Hypixel: a captured "on" lever would open the gate on the closing click.
                if (level.getBlockState(lever).is(Blocks.LEVER) && level.getBlockState(lever).getValue(LeverBlock.POWERED)) {
                    level.setBlock(lever, level.getBlockState(lever).setValue(LeverBlock.POWERED, false), 2);
                }
                // Said out loud when the lever is not where the capture says, so a rule armed on a stone block is not silent.
                if (!level.getBlockState(lever).is(Blocks.LEVER)) {
                    LOGGER.warn("Sim room levers: {} has no lever at capture {},{},{} (world {}) - it is {}."
                                    + " Not armed; the capture or the rule is wrong.",
                            placed.name(), rule.lever()[0], rule.lever()[1], rule.lever()[2], lever,
                            level.getBlockState(lever).getBlock());
                    continue;
                }
                List<BlockPos> blocks = box(p, rule, level);
                // Merged, not replaced: a lever may have more than one rule, and a second put() would quietly
                // drop the first one's gate.
                List<BlockPos> had = ARMED.get(lever);
                if (had == null) {
                    ARMED.put(lever, new ArrayList<>(blocks));
                    armed++;
                } else {
                    had.addAll(blocks);
                }
                ROOM_OF.put(lever, placed.name());
                LOGGER.info("Sim room levers: {}'s lever at {} will clear {} block(s)",
                        placed.name(), lever, blocks.size());
            }
        }
        return armed;
    }

    /**
     * The rule in THIS capture's frame: a local capture can be the bundled room turned a quarter or half turn. The turn
     * that lands the lever on a lever (air, for a placed one) and covers the most gate blocks wins; turn 0 on a tie.
     */
    static Rule fit(Rule rule, RoomLibrary.Room room) {
        Rule best = rule;
        int bestScore = Integer.MIN_VALUE;
        boolean square = room.sizeX == room.sizeZ;
        for (int k = 0; k < 4; k++) {
            if (!square && (k & 1) == 1) continue;
            Rule t = turned(rule, k, room.sizeX, room.sizeZ);
            String at = idAt(room, t.lever()[0], t.lever()[1], t.lever()[2]);
            boolean leverOk = t.place() != null ? at.equals("air") || at.equals("lever") : at.equals("lever");
            int score = (leverOk ? 100_000 : 0) + gateCount(room, t);
            if (score > bestScore) {
                bestScore = score;
                best = t;
            }
        }
        if (best != rule) {
            LOGGER.info("Sim room levers: {}'s capture is turned from the table's - its lever {} reads as {}",
                    room.name, key(rule.lever()), key(best.lever()));
        }
        return best;
    }

    /** A rule with its capture coordinates turned k quarter turns inside a sizeX by sizeZ capture. */
    private static Rule turned(Rule rule, int k, int sizeX, int sizeZ) {
        if (k == 0) return rule;
        return new Rule(rule.room(), turn(rule.lever(), k, sizeX, sizeZ), turn(rule.from(), k, sizeX, sizeZ),
                turn(rule.to(), k, sizeX, sizeZ), rule.place(), rule.only());
    }

    private static int[] turn(int[] p, int k, int sizeX, int sizeZ) {
        int x = p[0];
        int z = p[2];
        for (int i = 0; i < k; i++) {
            // (x, z) -> (sizeZ-1-z, x): a quarter turn of a square; two of them are the half turn of any rectangle.
            int nx = sizeZ - 1 - z;
            int nz = x;
            int w = sizeX;
            x = nx;
            z = nz;
            sizeX = sizeZ;
            sizeZ = w;
        }
        return new int[]{x, p[1], z};
    }

    /** How many of the rule's gate blocks this capture holds in the rule's box. */
    private static int gateCount(RoomLibrary.Room room, Rule rule) {
        int n = 0;
        for (int x = Math.min(rule.from()[0], rule.to()[0]); x <= Math.max(rule.from()[0], rule.to()[0]); x++) {
            for (int y = Math.min(rule.from()[1], rule.to()[1]); y <= Math.max(rule.from()[1], rule.to()[1]); y++) {
                for (int z = Math.min(rule.from()[2], rule.to()[2]); z <= Math.max(rule.from()[2], rule.to()[2]); z++) {
                    String id = idAt(room, x, y, z);
                    if (!id.equals("air") && (rule.only().isEmpty() || rule.only().contains(id))) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    /** Every world position inside a rule's capture-local box at this placement's rotation, or only the named blocks standing there. */
    private static List<BlockPos> box(SimRoomPuzzles.Placement p, Rule rule, ServerLevel level) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = Math.min(rule.from()[0], rule.to()[0]); x <= Math.max(rule.from()[0], rule.to()[0]); x++) {
            for (int y = Math.min(rule.from()[1], rule.to()[1]); y <= Math.max(rule.from()[1], rule.to()[1]); y++) {
                for (int z = Math.min(rule.from()[2], rule.to()[2]); z <= Math.max(rule.from()[2], rule.to()[2]); z++) {
                    BlockPos pos = SimRoomPuzzles.capturedPos(p, x, y, z);
                    if (rule.only().isEmpty() || rule.only().contains(
                            BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath())) {
                        out.add(pos);
                    }
                }
            }
        }
        return out;
    }

    /** Library-wide sweep from the captures alone: one line per rule and per captured lever no rule names. For tests. */
    public static List<String> sweep() {
        List<String> out = new ArrayList<>();
        java.util.Set<String> bound = new java.util.HashSet<>();
        for (Rule written : RULES) {
            RoomLibrary.Room room = RoomLibrary.get(written.room());
            if (room == null) {
                out.add("RULE " + written.room() + " lever " + key(written.lever()) + ": no capture");
                continue;
            }
            Rule rule = fit(written, room);
            bound.add(room.name.toLowerCase(java.util.Locale.ROOT) + "|" + key(rule.lever()));
            String lever = idAt(room, rule.lever()[0], rule.lever()[1], rule.lever()[2]);
            int takes = 0;
            int box = 0;
            for (int x = Math.min(rule.from()[0], rule.to()[0]); x <= Math.max(rule.from()[0], rule.to()[0]); x++) {
                for (int y = Math.min(rule.from()[1], rule.to()[1]); y <= Math.max(rule.from()[1], rule.to()[1]); y++) {
                    for (int z = Math.min(rule.from()[2], rule.to()[2]); z <= Math.max(rule.from()[2], rule.to()[2]); z++) {
                        box++;
                        String id = idAt(room, x, y, z);
                        if (!id.equals("air") && (rule.only().isEmpty() || rule.only().contains(id))) {
                            takes++;
                        }
                    }
                }
            }
            out.add("RULE " + room.name + " lever " + key(rule.lever())
                    + (rule != written ? " (table " + key(written.lever()) + ", capture turned)" : "") + " is " + lever
                    + (rule.place() != null ? " (placed " + rule.place().getSerializedName() + ")" : "")
                    + ", takes " + takes + " of " + box);
        }
        for (String name : RoomLibrary.names()) {
            RoomLibrary.Room room = RoomLibrary.get(name);
            if (room == null) continue;
            for (int y = room.minY; y <= room.maxY; y++) {
                for (int z = 0; z < room.sizeZ; z++) {
                    for (int x = 0; x < room.sizeX; x++) {
                        if (idAt(room, x, y, z).equals("lever")
                                && !bound.contains(room.name.toLowerCase(java.util.Locale.ROOT) + "|" + x + "," + y + "," + z)) {
                            out.add("UNBOUND " + room.name + " lever " + x + "," + y + "," + z);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static String key(int[] p) { return p[0] + "," + p[1] + "," + p[2]; }

    /** The block id (path only) a capture holds here; "air" outside it or for a column never read. */
    private static String idAt(RoomLibrary.Room room, int x, int y, int z) {
        short i = room.at(x, y, z);
        if (i < 0 || i >= room.palette.size()) return "air";
        String s = room.palette.get(i);
        int bracket = s.indexOf('[');
        if (bracket >= 0) {
            s = s.substring(0, bracket);
        }
        int colon = s.indexOf(':');
        return colon >= 0 ? s.substring(colon + 1) : s;
    }

    private static void open(Minecraft client, List<BlockPos> blocks, String room) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos pos : blocks) {
                // setBlockAndUpdate so the neighbors (stairs, bars, torches) settle.
                level.setBlockAndUpdate(pos, Blocks.BARRIER.defaultBlockState());
            }
            DROPPING.add(new Object[]{blocks, GATE_BARRIER_TICKS});
        });
        ModChat.log("Sim", ModChat.good(room == null ? "Opened" : room), // Hypixel says nothing here (2026-10-16)
                ModChat.text(" - the lever takes the way through down."));
    }

    /** Drops the floor's levers without touching the world, for leaving the sim. */
    public static void forget() {
        ARMED.clear();
        DROPPING.clear();
        ROOM_OF.clear();
    }

    /** The world position of a capture-local block of the first placed room of this name, or null. For tests. */
    public static BlockPos capturedWorld(String roomName, int cx, int cy, int cz) {
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            if (!placed.name().equalsIgnoreCase(roomName)) continue;
            RoomLibrary.Room room = RoomLibrary.get(placed.name());
            if (room == null) return null;
            return SimRoomPuzzles.capturedPos(new SimRoomPuzzles.Placement(room,
                    placed.gridX(), placed.gridZ(), placed.pasteRotation(), placed.rotation()), cx, cy, cz);
        }
        return null;
    }

    /** For tests and the build log. */
    public static int armedCount() { return ARMED.size(); }
}
