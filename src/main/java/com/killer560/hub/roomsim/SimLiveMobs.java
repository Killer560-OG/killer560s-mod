package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Sim options for testing a whole floor's clear, both off unless asked for ({@code /simlive}, or the testkit): live
 * starred mobs in every NORMAL, RARE and CHAMPION room (seeded by map code and room name, clear-on-entry off while on),
 * and the trap room counted cleared with all its secrets.
 */
public final class SimLiveMobs {

    private static final Logger LOGGER = ModLog.get("killer560smod-sim");

    private static volatile int perTile = 0;
    private static volatile double health = 1.0;
    private static volatile boolean wander = false;
    private static volatile boolean minibosses = true;
    private static volatile boolean trapCleared = false;
    /** Fels beside the starred mobs (a floor with mobs, {@link SimMobFloor}). */
    private static volatile boolean fels = false;
    /** Starred mobs placed in each room at the last GO (fels included), by room name. */
    private static final Map<String, Integer> PLACED_IN = new java.util.concurrent.ConcurrentHashMap<>();
    /** Each room's first placed spot at the last GO, by room name (a key with no mob to kill drops here). */
    private static final Map<String, BlockPos> FIRST_SPOT = new java.util.concurrent.ConcurrentHashMap<>();
    /** Rooms whose mobs went on spawn-box spots at the last GO (Blood Rush Helper's boxes), and the blocks they stood on. */
    private static final Map<String, List<BlockPos>> BOX_SPOTS_IN = new java.util.concurrent.ConcurrentHashMap<>();
    /** Clear-on-entry as it was before live mobs switched it off, to put it back. */
    private static volatile Boolean entryBefore = null;

    private SimLiveMobs() {
    }

    /**
     * Live mobs from the next GO on: {@code perTile} a tile (0 = off), {@code health} each, {@code wander}, and a
     * miniboss in each miniboss room (CHAMPION, and the big ones Blood Rush's table names) when {@code bosses}.
     */
    public static void configure(int perTile, double health, boolean wander, boolean bosses) {
        SimLiveMobs.perTile = Math.max(0, Math.min(12, perTile));
        SimLiveMobs.health = Math.max(1.0, health);
        SimLiveMobs.wander = wander;
        SimLiveMobs.minibosses = bosses;
        if (SimLiveMobs.perTile > 0) {
            if (entryBefore == null) {
                entryBefore = SimMobs.isClearRoomsOnEntry();
            }
            SimMobs.setClearRoomsOnEntry(false);
        } else if (entryBefore != null) {
            SimMobs.setClearRoomsOnEntry(entryBefore);
            entryBefore = null;
        }
        LOGGER.info("[Sim] live mobs: {}", describe());
    }

    /** Fels from the next GO on: some mob rooms get a starred Fel beside a starred mob, some an unstarred one. */
    public static void setFels(boolean on) { fels = on; }

    public static boolean isOn() { return perTile > 0; }

    /** Starred mobs placed in {@code roomName} at the last GO (fels included), or -1 when the room got none placed. */
    public static int placedIn(String roomName) { return roomName == null ? -1 : PLACED_IN.getOrDefault(roomName, -1); }

    static BlockPos firstSpot(String roomName) { return roomName == null ? null : FIRST_SPOT.get(roomName); }

    public static void setTrapCleared(boolean on) {
        trapCleared = on;
        LOGGER.info("[Sim] trap room counted cleared with all its secrets: {}", on ? "on" : "off");
    }

    public static String describe() {
        return perTile <= 0 ? "off" : String.format(Locale.US, "%d a tile, %.0f HP, %s, minibosses %s, fels %s", perTile,
                health, wander ? "walking" : "standing", minibosses ? "on" : "off", fels ? "on" : "off");
    }

    /** Whether the trap room's secrets are left out of the build (SimSecrets.place asks). */
    static boolean skipSecrets(String roomName) { return trapCleared && "TRAP".equalsIgnoreCase(typeOf(roomName)); }

    private static String typeOf(String roomName) {
        RoomEntry e = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(roomName);
        return e == null || e.type == null ? "" : e.type;
    }

    /** SimRun, on GO (client thread): the trap room's credit, then the live mobs. */
    static void onRunStart(Minecraft client) {
        DungeonLayout layout = DungeonLayout.current();
        if (trapCleared) {
            creditTrap(layout);
        }
        if (perTile > 0) {
            placeMobs(client, layout);
        }
    }

    private static void creditTrap(DungeonLayout layout) {
        for (int i = 0; i < layout.roomCount(); i++) {
            RoomEntry e = layout.entry(i);
            String name = layout.name(i);
            if (e == null || name == null || !"TRAP".equalsIgnoreCase(e.type)) continue;
            int secrets = Math.max(0, e.secrets);
            // GO can come twice on one floor; credit only what is not yet found.
            SimScore.creditRoomSecrets(name, secrets - SimScore.foundInRoom(name));
            if (SimRoomState.markCleared(name)) {
                SimScore.roomCleared();
            }
            LOGGER.info("[Sim] trap room {} counted cleared with its {} secret(s) (Auto Trap is not hooked up yet)", name,
                    secrets);
        }
    }

    private static void placeMobs(Minecraft client, DungeonLayout layout) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null || !SimState.canAct(client)) return;
        String code = String.valueOf(SimState.mapCode());
        Map<String, List<BlockPos>> tiles = new TreeMap<>();
        Map<String, Boolean> champion = new TreeMap<>();
        Map<String, Integer> roomIndex = new TreeMap<>();
        Map<String, int[][]> spots = new TreeMap<>();
        Map<String, com.killer560.hub.autoroutes.RouteCoords.Frame> frames = new HashMap<>();
        boolean looks = SimMenuPrefs.cached().realMobs;
        BOX_SPOTS_IN.clear();
        for (int i = 0; i < layout.roomCount(); i++) {
            RoomEntry e = layout.entry(i);
            String name = layout.name(i);
            if (e == null || e.type == null || name == null || "Unknown".equals(name)) continue;
            String type = e.type.toUpperCase(Locale.ROOT);
            if (!type.equals("NORMAL") && !type.equals("RARE") && !type.equals("CHAMPION")) continue;
            List<BlockPos> cs = new ArrayList<>();
            for (int t : layout.tiles(i)) {
                cs.add(DungeonLayout.cellCenter(t));
            }
            tiles.put(name, cs);
            champion.put(name, type.equals("CHAMPION") || com.killer560.hub.bloodrush.BloodRushData.isMini(name));
            roomIndex.put(name, i);
            // Blood Rush Helper's spawn boxes, one spot per box, turned with the room; a room with none keeps seeded spots.
            int[] cr = layout.clayRotation(i);
            int[][] boxes = com.killer560.hub.bloodrush.BloodRushData.boxes(name);
            if (cr != null) {
                frames.put(name, new com.killer560.hub.autoroutes.RouteCoords.Frame(name, cr[0], cr[1], cr[2]));
                if (boxes != null) {
                    spots.put(name, boxes);
                }
            }
        }
        int each = perTile;
        double hp = health;
        boolean walk = wander;
        boolean bosses = minibosses;
        boolean withFels = fels;
        PLACED_IN.clear();
        FIRST_SPOT.clear();
        SimMobFloor.forceChunks(client, layout);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            int placed = 0;
            int starredFels = 0;
            int plainFels = 0;
            int looked = 0;
            List<String> per = new ArrayList<>();
            for (Map.Entry<String, List<BlockPos>> e : tiles.entrySet()) {
                java.util.Random rng = new java.util.Random((code + "|" + e.getKey()).hashCode());
                int room = roomIndex.get(e.getKey());
                List<BlockPos> got = new ArrayList<>();
                int[][] boxes = spots.get(e.getKey());
                Map<BlockPos, SimMobLooks.Look> lookAt = new HashMap<>();
                var frame = frames.get(e.getKey());
                // Keep only spots a mob can walk to; walled-in or sealed-off spots are ones Hypixel never spawns at.
                Set<Long> reach = walkable(level, layout, room, e.getValue());
                if (boxes != null) {
                    for (int[] bx : boxes) {
                        BlockPos feet = spotIn(level, frame, bx, reach);
                        if (feet != null && !got.contains(feet)) {
                            got.add(feet);
                            // What stood on this spot on Hypixel, if recorded.
                            SimMobLooks.Look look = looks ? SimMobLooks.lookIn(e.getKey(), bx) : null;
                            if (look != null) {
                                lookAt.put(feet, look);
                            }
                        }
                    }
                    if (!got.isEmpty()) {
                        BOX_SPOTS_IN.put(e.getKey(), List.copyOf(got));
                    }
                }
                for (BlockPos c : got.isEmpty() ? e.getValue() : List.<BlockPos>of()) {
                    int want = got.size() + each;
                    for (int tries = 0; tries < 400 && got.size() < want; tries++) {
                        int x = c.getX() + rng.nextInt(23) - 11;
                        int z = c.getZ() + rng.nextInt(23) - 11;
                        if (layout.roomAtWorld(x + 0.5, z + 0.5) != room) continue;
                        // c is at the doorways' feet level + 1; skip pits and high ledges Auto Clear cannot reach.
                        for (int y = c.getY() - 2; y <= c.getY() + 3; y++) {
                            BlockPos feet = new BlockPos(x, y, z);
                            if (solid(level, feet.below()) && !solid(level, feet) && !solid(level, feet.above())
                                    && level.getFluidState(feet).isEmpty()) {
                                if (reach != null && !reach.contains(feet.asLong())) break;
                                boolean far = true;
                                for (BlockPos o : got) {
                                    far &= o.distSqr(feet) >= 9;
                                }
                                if (far) {
                                    got.add(feet);
                                }
                                break;
                            }
                        }
                    }
                }
                boolean boss = bosses && champion.get(e.getKey()) && !got.isEmpty();
                // The miniboss stands where one was recorded on Hypixel in this room, when known.
                SimMobLooks.MinibossSpot real = boss && looks ? SimMobLooks.minibossIn(e.getKey()) : null;
                if (real != null) {
                    for (SimMiniboss.Name n : SimMiniboss.Name.values()) {
                        if (n.text().equals(real.name())) {
                            BlockPos feet = com.killer560.hub.autoroutes.RouteCoords.toRealBlock(frame, real.rel());
                            SimMobs.placeBoss(level, feet, n, hp * 3, com.killer560.hub.autoroutes.RouteCoords.toRealYaw(frame, real.yaw()));
                            placed++;
                            boss = false;
                            LOGGER.info("[Sim] miniboss {} placed on its recorded spot in {}", n.text(), e.getKey());
                            break;
                        }
                    }
                }
                int k = 0;
                for (BlockPos p : got) {
                    if (lookAt.containsKey(p)) {
                        SimMobLooks.Look look = lookAt.get(p);
                        SimMobs.spawnLook(level, p, look,
                                com.killer560.hub.autoroutes.RouteCoords.toRealYaw(frame, look.yaw()), hp);
                        looked++;
                    } else if (boss && k == 0) {
                        // The room's first spot is its miniboss's (three times the health, never walks).
                        SimMobs.spawnLive(level, p, SimMobs.Kind.MINIBOSS, hp * 3, false);
                    } else {
                        SimMobs.spawnLive(level, p, k % 3 == 2 ? SimMobs.Kind.SKELETON : SimMobs.Kind.ZOMBIE, hp, walk);
                    }
                    k++;
                    placed++;
                }
                String felNote = "";
                if (withFels && !got.isEmpty()) {
                    // A Fel lies a few blocks from a starred mob: starred in about 2 rooms of 5, unstarred in 1 of 3.
                    if (rng.nextInt(5) < 2) {
                        BlockPos f = besideSpot(level, layout, room, got.get(rng.nextInt(got.size())), got, rng, reach);
                        if (f != null) {
                            SimMobs.spawnFelLive(level, f, true);
                            got.add(f);
                            starredFels++;
                            placed++;
                            felNote += "+fel";
                        }
                    }
                    if (rng.nextInt(3) == 0) {
                        BlockPos f = besideSpot(level, layout, room, got.get(rng.nextInt(got.size())), got, rng, reach);
                        if (f != null) {
                            SimMobs.spawnFelLive(level, f, false);
                            plainFels++;
                            felNote += "+skull";
                        }
                    }
                }
                PLACED_IN.put(e.getKey(), got.size());
                if (!got.isEmpty()) {
                    FIRST_SPOT.put(e.getKey(), got.get(0));
                }
                per.add(e.getKey() + " " + got.size() + (lookAt.isEmpty() ? "" : " (" + lookAt.size() + " real)") + (bosses && champion.get(e.getKey()) ? "+boss" : "") + felNote);
            }
            LOGGER.info("[Sim] live mobs placed: {} starred mob(s) in {} mob room(s) ({}): {}", placed, tiles.size(),
                    describe(), String.join(", ", per));
            if (looks) {
                LOGGER.info("[Sim] real mob looks: {} of {} starred mob(s) as recorded on Hypixel", looked, placed);
            }
            if (withFels) {
                LOGGER.info("[Sim] fels placed: {} starred, {} not starred", starredFels, plainFels);
            }
            SimMobFloor.onMobsPlaced(client);
            int n = placed;
            client.execute(() -> ModChat.send("Sim", ModChat.text("Live mobs: "), ModChat.value(String.valueOf(n)),
                    ModChat.dim(" starred in " + tiles.size() + " room(s)")));
        });
    }

    /** A learned spawn block made standable: itself, or the first block 2 below to 2 above it with floor under and room for
     *  a mob; null when there is none (the sim's capture of the room differs there). */
    private static BlockPos standable(ServerLevel level, BlockPos s) {
        for (int dy : new int[]{0, 1, -1, 2, -2}) {
            BlockPos feet = s.offset(0, dy, 0);
            if (solid(level, feet.below()) && !solid(level, feet) && !solid(level, feet.above())
                    && level.getFluidState(feet).isEmpty()) {
                return feet;
            }
        }
        return null;
    }

    /** The floor cells of {@code room} one can walk to from its doorways; a room with no door is walked from its middle. */
    private static Set<Long> walkable(ServerLevel level, DungeonLayout layout, int room, List<BlockPos> centers) {
        List<BlockPos> starts = new ArrayList<>();
        int grid = DungeonLayout.GRID;
        for (int t : layout.tiles(room)) {
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = t % grid + d[0];
                int z = t / grid + d[1];
                if (x < 0 || z < 0 || x >= grid || z >= grid || !layout.isDoor(z * grid + x)) continue;
                BlockPos door = DungeonLayout.cellCenter(x, z);
                // Past the door's own blocks, shut at GO: the first floor of the room inside it.
                for (int in = 2; in <= 5; in++) {
                    BlockPos feet = standable(level, door.offset(-d[0] * in, -1, -d[1] * in));
                    if (feet != null) {
                        starts.add(feet);
                        break;
                    }
                }
            }
        }
        if (starts.isEmpty()) {
            BlockPos middle = walkStart(level, layout, room, centers);
            return middle == null ? null : reachable(level, layout, room, List.of(middle));
        }
        return reachable(level, layout, room, starts);
    }

    /** Where the walk check of a {@code room} with no door starts; with no start there is no check at all. */
    private static BlockPos walkStart(ServerLevel level, DungeonLayout layout, int room, List<BlockPos> centers) {
        for (BlockPos c : centers) {
            BlockPos feet = standable(level, c);
            if (feet != null) return feet;
        }
        // No tile center is standable: try standable cells around the centers (each island once) and start from the one
        // reaching the most floor, since the nearest can be a tiny ledge island.
        BlockPos best = null;
        int bestSize = 0;
        Set<Long> done = new HashSet<>();
        int floods = 0;
        for (BlockPos c : centers) {
            for (int r = 1; r <= 11 && floods < 16; r++) {
                for (int dx = -r; dx <= r && floods < 16; dx++) {
                    for (int dz = -r; dz <= r && floods < 16; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r
                                || layout.roomAtWorld(c.getX() + dx + 0.5, c.getZ() + dz + 0.5) != room) continue;
                        BlockPos feet = standable(level, c.offset(dx, 0, dz));
                        if (feet == null || done.contains(feet.asLong())) continue;
                        Set<Long> island = reachable(level, layout, room, List.of(feet));
                        done.addAll(island);
                        floods++;
                        if (island.size() > bestSize) {
                            bestSize = island.size();
                            best = feet;
                        }
                    }
                }
            }
        }
        if (best != null) {
            LOGGER.info("[Sim] live mobs: no tile center of {} can be stood on - its walk check starts at {} and reaches {} cell(s)",
                    layout.name(room), best.toShortString(), bestSize);
        }
        return best;
    }

    /** Where a mob stands in the room-relative spawn box {@code bx}: the standable cell nearest its middle (a box can be tall, over
     *  stairs), one a mob can walk to when {@code reach} is known, else null (Hypixel never spawns one in a walled-in box). */
    private static BlockPos spotIn(ServerLevel level, com.killer560.hub.autoroutes.RouteCoords.Frame frame, int[] bx, Set<Long> reach) {
        int x1 = Math.min(bx[0], bx[3]), x2 = Math.max(bx[0], bx[3]), z1 = Math.min(bx[2], bx[5]), z2 = Math.max(bx[2], bx[5]);
        int cx = (x1 + x2) / 2, cz = (z1 + z2) / 2;
        List<int[]> cols = new ArrayList<>();
        for (int x = x1; x <= x2; x++) {
            for (int z = z1; z <= z2; z++) {
                cols.add(new int[]{x, z});
            }
        }
        cols.sort(java.util.Comparator.comparingInt(c -> Math.abs(c[0] - cx) + Math.abs(c[1] - cz)));
        for (int[] c : cols) {
            for (int y = Math.min(bx[1], bx[4]); y <= Math.max(bx[1], bx[4]); y++) {
                BlockPos feet = standable(level, com.killer560.hub.autoroutes.RouteCoords.toRealBlock(frame, new BlockPos(c[0], y, c[1])));
                if (feet != null && (reach == null || reach.contains(feet.asLong()))) {
                    return feet;
                }
            }
        }
        return null;
    }

    /** Floor cells one can get to on foot inside {@code room} from {@code starts}: steps up 1, any drop, ladders and vines. */
    private static Set<Long> reachable(ServerLevel level, DungeonLayout layout, int room, List<BlockPos> starts) {
        Set<Long> seen = new HashSet<>();
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>(starts);
        starts.forEach(p -> seen.add(p.asLong()));
        while (!queue.isEmpty() && seen.size() < 60000) {
            BlockPos p = queue.poll();
            if (climbable(level, p) && open(level, p.above()) && seen.add(p.above().asLong())) {
                queue.add(p.above());
            }
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = p.getX() + d[0];
                int z = p.getZ() + d[1];
                if (layout.roomAtWorld(x + 0.5, z + 0.5) != room) continue;
                boolean headroom = open(level, p.above(2));
                boolean level0 = open(level, new BlockPos(x, p.getY(), z)) && open(level, new BlockPos(x, p.getY() + 1, z));
                for (int y = headroom ? p.getY() + 1 : p.getY(); y > level.getMinY(); y--) {
                    if (y < p.getY() && !level0) break;
                    BlockPos f = new BlockPos(x, y, z);
                    if (open(level, f) && open(level, f.above()) && (climbable(level, f) || !open(level, f.below()))) {
                        if (seen.add(f.asLong())) queue.add(f);
                        break;
                    }
                }
            }
        }
        return seen;
    }

    private static boolean open(ServerLevel level, BlockPos p) {
        return !solid(level, p) || climbable(level, p);
    }

    private static boolean climbable(ServerLevel level, BlockPos p) {
        return level.getBlockState(p).is(net.minecraft.tags.BlockTags.CLIMBABLE);
    }

    /** The rooms whose mobs stood on spawn-box spots at the last GO, and those spots, for tests. */
    public static Map<String, List<BlockPos>> boxSpotsPlaced() { return Map.copyOf(BOX_SPOTS_IN); }

    /** An open floor spot 2-4 blocks from {@code near}, in the same room and clear of {@code taken}, or null. */
    private static BlockPos besideSpot(ServerLevel level, DungeonLayout layout, int room, BlockPos near, List<BlockPos> taken,
                                       java.util.Random rng, Set<Long> reach) {
        // Never below the doorway floor less one: a key dropped in a pit cannot be reached.
        int floorMin = DungeonLayout.doorBlock(0).getY() - 1;
        for (int tries = 0; tries < 60; tries++) {
            int x = near.getX() + rng.nextInt(9) - 4;
            int z = near.getZ() + rng.nextInt(9) - 4;
            int dx = x - near.getX();
            int dz = z - near.getZ();
            if (dx * dx + dz * dz < 4 || layout.roomAtWorld(x + 0.5, z + 0.5) != room) continue;
            for (int y = Math.max(near.getY() - 2, floorMin); y <= Math.min(near.getY() + 2, floorMin + 5); y++) {
                BlockPos feet = new BlockPos(x, y, z);
                if (solid(level, feet.below()) && !solid(level, feet) && !solid(level, feet.above())
                        && !solid(level, feet.above(2)) && level.getFluidState(feet).isEmpty()
                        && (reach == null || reach.contains(feet.asLong()))) {
                    boolean far = true;
                    for (BlockPos o : taken) {
                        far &= o.distSqr(feet) >= 4;
                    }
                    if (far) return feet;
                    break;
                }
            }
        }
        return null;
    }

    private static boolean solid(ServerLevel level, BlockPos p) {
        return !level.getBlockState(p).getCollisionShape(level, p).isEmpty();
    }

    /** {@code /simlive off | <per tile> [health] [walk] | trap on|off} - the options above, for a sim floor. */
    public static void registerCommand(
            com.mojang.brigadier.CommandDispatcher<net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource> d) {
        d.register(ClientCommands.literal("simlive")
                .then(ClientCommands.literal("off").executes(ctx -> {
                    configure(0, 1, false, true);
                    ModChat.send("Sim", ModChat.text("Live mobs off (from the next GO)"));
                    return 1;
                }))
                .then(ClientCommands.literal("trap")
                        .then(ClientCommands.literal("on").executes(ctx -> {
                            setTrapCleared(true);
                            ModChat.send("Sim", ModChat.text("Trap room counted cleared (from the next floor)"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("off").executes(ctx -> {
                            setTrapCleared(false);
                            ModChat.send("Sim", ModChat.text("Trap room as it is"));
                            return 1;
                        })))
                .then(ClientCommands.argument("perTile", IntegerArgumentType.integer(0, 12))
                        .executes(ctx -> live(IntegerArgumentType.getInteger(ctx, "perTile"), 1, false))
                        .then(ClientCommands.argument("health", IntegerArgumentType.integer(1, 1_000_000))
                                .executes(ctx -> live(IntegerArgumentType.getInteger(ctx, "perTile"),
                                        IntegerArgumentType.getInteger(ctx, "health"), false))
                                .then(ClientCommands.literal("walk").executes(ctx -> live(
                                        IntegerArgumentType.getInteger(ctx, "perTile"),
                                        IntegerArgumentType.getInteger(ctx, "health"), true))))));
    }

    private static int live(int each, int hp, boolean walk) {
        configure(each, hp, walk, true);
        ModChat.send("Sim", ModChat.text("Live mobs from the next GO: "), ModChat.value(describe()));
        return 1;
    }
}
