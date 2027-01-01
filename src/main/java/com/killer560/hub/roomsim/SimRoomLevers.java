package com.killer560.hub.roomsim;

import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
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

    /**
     * A secret chest behind a lever, in ROOM DATABASE coordinates: the chest, then each lever it needs. {@code proven}:
     * Hypixel was seen refusing it, so it stays shut here; otherwise it opens and the early open is only logged.
     */
    private record Lock(String room, boolean proven, int... at) {
    }

    private static final List<Lock> LOCKS = List.of(
            new Lock("Atlas", true, 11, 82, 31, 60, 90, 33),
            new Lock("Buttons", true, 31, 73, 13, 58, 70, 36),
            new Lock("Chambers", true, 7, 69, 40, 55, 71, 37),
            new Lock("Deathmite", true, 12, 69, 15, 53, 70, 15),
            new Lock("Double Diamond", true, 11, 82, 19, 24, 88, 26),
            new Lock("End", true, 15, 69, 6, 7, 84, 5),
            new Lock("Grass Ruin", true, 3, 55, 14, 31, 53, 24),
            new Lock("Gravel", true, 35, 69, 11, 63, 69, 26),
            new Lock("Knight", true, 24, 69, 29, 3, 70, 9),
            new Lock("Lava Ravine", true, 29, 88, 9, 8, 84, 42),
            new Lock("Layers", true, 5, 69, 2, 5, 76, 2),
            new Lock("Layers", true, 47, 69, 47, 8, 91, 32, 5, 76, 2),
            new Lock("Pressure Plates", true, 59, 94, 15, 21, 83, 15),
            new Lock("Redstone Warrior", true, 24, 58, 15, 4, 62, 15),
            new Lock("Supertall", true, 36, 142, 51, 50, 77, 46, 12, 131, 7),
            new Lock("Supertall", true, 31, 142, 56, 50, 77, 46, 12, 131, 7),
            new Lock("Supertall", true, 26, 142, 51, 50, 77, 46, 12, 131, 7),
            new Lock("Water", true, 2, 69, 5, 15, 70, 7),
            new Lock("Withermancer", true, 29, 111, 15, 24, 61, 3),
            new Lock("Arrow Trap", false, 14, 69, 4, 15, 70, 23),
            new Lock("Bridges", false, 41, 52, 21, 54, 59, 28),
            new Lock("Bridges", false, 3, 82, 15, 54, 59, 28),
            new Lock("Buttons", false, 53, 55, 31, 58, 70, 36),
            new Lock("Buttons", false, 56, 81, 2, 58, 70, 36, 42, 81, 57),
            new Lock("Cages", false, 7, 58, 11, 6, 85, 2),
            new Lock("Chambers", false, 15, 83, 2, 55, 71, 37),
            new Lock("Cobble Wall Pillar", false, 28, 60, 12, 20, 69, 23),
            new Lock("Cobble Wall Pillar", false, 12, 61, 17, 20, 69, 23),
            new Lock("Criss Cross", false, 15, 66, 6, 15, 75, 29),
            new Lock("Dip", false, 18, 78, 16, 19, 79, 26),
            new Lock("Dome", false, 26, 78, 27, 24, 75, 21),
            new Lock("Doors", false, 31, 51, 17, 45, 59, 15, 43, 59, 15),
            new Lock("Doors", false, 8, 58, 17, 45, 59, 15, 43, 59, 15),
            new Lock("Doors", false, 8, 58, 13, 45, 59, 15, 43, 59, 15),
            new Lock("Golden Oasis", false, 12, 63, 23, 29, 71, 25),
            new Lock("Golden Oasis", false, 13, 63, 25, 29, 71, 25),
            new Lock("Hallway", false, 54, 69, 5, 92, 76, 20),
            new Lock("Hallway", false, 85, 85, 6, 92, 76, 20),
            new Lock("Knight", false, 25, 69, 29, 3, 70, 9),
            new Lock("Lava Ravine", false, 29, 88, 7, 8, 84, 42),
            new Lock("Layers", false, 54, 78, 56, 5, 76, 2),
            new Lock("Logs", false, 1, 70, 23, 25, 84, 28),
            new Lock("Logs", false, 1, 70, 24, 25, 84, 28),
            new Lock("Logs", false, 9, 78, 23, 25, 84, 28),
            new Lock("Logs", false, 9, 78, 24, 25, 84, 28),
            new Lock("Long Hall", false, 18, 62, 23, 10, 70, 3),
            new Lock("Long Hall", false, 28, 82, 15, 10, 70, 3),
            new Lock("Long Hall", false, 28, 81, 25, 10, 70, 3),
            new Lock("Mines", false, 9, 82, 21, 52, 79, 9, 14, 80, 3),
            new Lock("Mines", false, 41, 80, 12, 52, 79, 9),
            new Lock("Mines", false, 9, 108, 17, 52, 79, 9),
            new Lock("Mines", false, 9, 109, 30, 52, 79, 9),
            new Lock("Mines", false, 31, 99, 58, 52, 79, 9, 14, 80, 3),
            new Lock("Mines", false, 56, 78, 58, 34, 79, 59, 52, 79, 9, 14, 80, 3),
            new Lock("Mines", false, 60, 43, 50, 34, 79, 59, 52, 79, 9, 14, 80, 3),
            new Lock("Mossy", false, 63, 95, 15, 63, 70, 29),
            new Lock("Mossy", false, 47, 89, 4, 63, 70, 29),
            new Lock("Museum", false, 34, 83, 11, 26, 84, 9),
            new Lock("Museum", false, 31, 70, 9, 26, 84, 9),
            new Lock("Museum", false, 48, 62, 6, 26, 84, 9),
            new Lock("Old Trap", false, 23, 90, 17, 28, 83, 3, 4, 90, 8),
            new Lock("Overgrown", false, 6, 79, 15, 27, 81, 15),
            new Lock("Pipes", false, 107, 45, 15, 52, 94, 15),
            new Lock("Pipes", false, 63, 55, 26, 52, 94, 15),
            new Lock("Pipes", false, 119, 54, 5, 52, 94, 15),
            new Lock("Pipes", false, 117, 62, 26, 52, 94, 15),
            new Lock("Pirate", false, 17, 83, 60, 15, 82, 19),
            new Lock("Pirate", false, 46, 84, 57, 15, 82, 19),
            new Lock("Pressure Plates", false, 60, 94, 7, 21, 83, 15),
            new Lock("Purple Flags", false, 59, 49, 24, 35, 55, 29),
            new Lock("Rails", false, 8, 49, 60, 39, 71, 45),
            new Lock("Rare Overgrown", false, 5, 69, 7, 15, 85, 2),
            new Lock("Rare Pillars", false, 24, 69, 19, 24, 88, 3),
            new Lock("Red Blue", false, 57, 70, 5, 54, 69, 5),
            new Lock("Redstone Crypt", false, 29, 70, 15, 15, 68, 15),
            new Lock("Redstone Key", false, 28, 62, 23, 5, 70, 27),
            new Lock("Spider", false, 28, 50, 4, 27, 93, 32),
            new Lock("Spider", false, 22, 28, 40, 27, 93, 32),
            new Lock("Spider", false, 27, 84, 32, 27, 93, 32),
            new Lock("Vinny 8 Ball", false, 26, 69, 17, 17, 80, 1),
            new Lock("Withermancer", false, 15, 104, 20, 24, 61, 3));

    /** A lock placed on the floor standing: the chest's room and its levers in the world. */
    private record Placed(Lock lock, List<BlockPos> levers) {
    }

    private static final Map<BlockPos, Placed> CHEST_LOCKS = new ConcurrentHashMap<>();
    /** Levers used on this floor. */
    private static final Set<BlockPos> PULLED = ConcurrentHashMap.newKeySet();
    /** The floor's room levers, which work once, and those already used. Puzzle and boss levers toggle and are not here. */
    private static final Set<BlockPos> ROOM_LEVERS = ConcurrentHashMap.newKeySet();
    private static final Set<BlockPos> SPENT = ConcurrentHashMap.newKeySet();
    private static final net.minecraft.resources.Identifier LOCK_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "sim_chest_lock");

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
        // Ahead of everything that answers or counts a chest click.
        UseBlockCallback.EVENT.addPhaseOrdering(SimAbilities.CLICK_RECORD_PHASE, LOCK_PHASE);
        UseBlockCallback.EVENT.addPhaseOrdering(LOCK_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        UseBlockCallback.EVENT.register(LOCK_PHASE, (player, level, hand, hit) -> {
            if (!(player instanceof ServerPlayer sp) || !SimAbilities.simServer(sp)) {
                return InteractionResult.PASS;
            }
            BlockPos at = hit.getBlockPos();
            if (ROOM_LEVERS.contains(at) && level.getBlockState(at).is(Blocks.LEVER)) {
                if (SPENT.add(at)) return InteractionResult.PASS;
                // No sound, and the lever stays as it is.
                sp.sendSystemMessage(Component.literal("This lever has already been used.").withStyle(ChatFormatting.RED));
                return InteractionResult.SUCCESS;
            }
            Placed p = CHEST_LOCKS.get(at);
            if (p == null || !(level.getBlockState(at).is(Blocks.CHEST) || level.getBlockState(at).is(Blocks.TRAPPED_CHEST))
                    || p.levers().stream().allMatch(l -> pulled(level, l))) {
                return InteractionResult.PASS;
            }
            if (!p.lock().proven()) {
                CHEST_LOCKS.remove(at);
                LOGGER.info("Sim chest lock: {}'s chest at {} opened before its lever - not proven on Hypixel, left open",
                        p.lock().room(), at.toShortString());
                return InteractionResult.PASS;
            }
            if (hand == InteractionHand.MAIN_HAND) {
                refuseChest(sp);
                LOGGER.info("Sim chest lock: {}'s chest at {} is locked", p.lock().room(), at.toShortString());
            }
            return InteractionResult.SUCCESS;
        });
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
            BlockPos at = hit.getBlockPos().immutable();
            List<BlockPos> blocks = ARMED.remove(at);
            boolean unlocks = level.getBlockState(at).is(Blocks.LEVER) && PULLED.add(at)
                    && CHEST_LOCKS.values().stream().anyMatch(p -> p.levers().stream()
                    .anyMatch(l -> l.equals(at) || l.equals(at.above()) || l.equals(at.below())));
            if (blocks == null && !unlocks) return InteractionResult.PASS;
            String room = ROOM_OF.remove(at);
            java.util.UUID who = player.getUUID();
            // A co-op guest's lever opens the same gate, on his client thread like his own.
            if (guest) client.execute(() -> open(client, blocks, room, who)); else open(client, blocks, room, who);
            // PASS so vanilla still flips the lever (click, sound, animation).
            return InteractionResult.PASS;
        });
    }

    /** Arms every rule whose room is on the just-built floor; server thread only. Returns how many levers were armed. */
    public static int armFloor(ServerLevel level) {
        ARMED.clear();
        DROPPING.clear();
        ROOM_OF.clear();
        PULLED.clear();
        ROOM_LEVERS.clear();
        SPENT.clear();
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
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            RoomLibrary.Room room = RoomLibrary.get(placed.name());
            if (room != null && SimRoomPuzzles.puzzleKey(placed.name()) == null) addLevers(room, placed);
        }
        // A lever a rule placed is in no capture.
        ROOM_LEVERS.addAll(ARMED.keySet());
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

    private static void addLevers(RoomLibrary.Room room, SimRoomIndex.Placed placed) {
        boolean[] lever = new boolean[room.palette.size()];
        for (int i = 0; i < lever.length; i++) lever[i] = room.palette.get(i).startsWith("minecraft:lever");
        SimRoomPuzzles.Placement p = new SimRoomPuzzles.Placement(room,
                placed.gridX(), placed.gridZ(), placed.pasteRotation(), placed.rotation());
        for (int y = room.minY; y <= room.maxY; y++) {
            for (int z = 0; z < room.sizeZ; z++) {
                for (int x = 0; x < room.sizeX; x++) {
                    short i = room.at(x, y, z);
                    if (i >= 0 && i < lever.length && lever[i]) ROOM_LEVERS.add(SimRoomPuzzles.capturedPos(p, x, y, z));
                }
            }
        }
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

    private static void open(Minecraft client, List<BlockPos> blocks, String room, java.util.UUID who) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(who);
            if (sp != null) {
                say(sp, com.killer560.hub.util.ChestWindows.OPENING_LINE, SoundEvents.ANVIL_BREAK,
                        SoundSource.BLOCKS, 1.0f, 1.698f);
            }
            if (blocks == null) return;
            ServerLevel level = server.overworld();
            for (BlockPos pos : blocks) {
                // setBlockAndUpdate so the neighbors (stairs, bars, torches) settle.
                level.setBlockAndUpdate(pos, Blocks.BARRIER.defaultBlockState());
            }
            DROPPING.add(new Object[]{blocks, GATE_BARRIER_TICKS});
        });
        if (blocks != null) {
            ModChat.log("Sim", ModChat.good(room == null ? "Opened" : room),
                    ModChat.text(" - the lever takes the way through down."));
        }
    }

    /** A red line of Hypixel's with the sound it plays at the player who caused it. */
    private static void say(ServerPlayer sp, String line, SoundEvent sound, SoundSource source, float volume, float pitch) {
        sp.sendSystemMessage(Component.literal(line).withStyle(ChatFormatting.RED));
        sp.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), source,
                sp.getX(), sp.getY(), sp.getZ(), volume, pitch, sp.getRandom().nextLong()));
    }

    /** Hypixel's whole answer to a click on a chest it keeps shut. */
    public static void refuseChest(ServerPlayer sp) {
        say(sp, com.killer560.hub.util.ChestWindows.LOCKED_LINE, SoundEvents.ENDERMAN_TELEPORT,
                SoundSource.HOSTILE, 8.0f, 0.0f);
    }

    /** Puts the locks of a room just given its secrets on their chests. */
    static void lockChests(String room, int clayX, int clayZ, int dbRotation) {
        for (Lock lock : LOCKS) {
            if (!lock.room().equalsIgnoreCase(room)) continue;
            List<BlockPos> at = new ArrayList<>();
            for (int i = 0; i < lock.at().length; i += 3) {
                at.add(SimSecrets.world(RoomDatabase.toRealCoord(
                        pos(lock.at(), i), clayX, clayZ, dbRotation)));
            }
            CHEST_LOCKS.put(at.get(0), new Placed(lock, at.subList(1, at.size())));
        }
    }

    private static RoomEntry.Pos pos(int[] at, int i) {
        RoomEntry.Pos p = new RoomEntry.Pos();
        p.x = at[i];
        p.y = at[i + 1];
        p.z = at[i + 2];
        return p;
    }

    /** A new floor's secrets are about to be placed. */
    static void forgetLocks() {
        CHEST_LOCKS.clear();
        PULLED.clear();
        ROOM_LEVERS.clear();
        SPENT.clear();
    }

    /**
     * Whether the lever a lock names was used: a lever may sit one block off the database's height. A row with no lever
     * standing there never holds its chest shut.
     */
    private static boolean pulled(net.minecraft.world.level.Level level, BlockPos l) {
        boolean standing = false;
        for (BlockPos at : new BlockPos[]{l, l.below(), l.above()}) {
            if (PULLED.contains(at)) return true;
            standing |= level.getBlockState(at).is(Blocks.LEVER);
        }
        return !standing;
    }

    /** Drops the floor's levers without touching the world, for leaving the sim. */
    public static void forget() {
        forgetLocks();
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
