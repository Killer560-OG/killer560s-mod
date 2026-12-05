package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hypixel's Redstone Key, played by the integrated server. The key is a {@code player_head} with a fixed profile id
 * ({@code SecretsFeature.isRedstoneKey}); clicking it turns it to AIR. It is placed by clicking the room's
 * {@code redstone_block} node, which becomes air, shows an invisible armor stand wearing the key head two below it, plays a
 * piston sound and takes away the room's batch of redstone blocks ({@link #batchOf}). Nodes (Redstone Crypt, Redstone Key,
 * Golden Oasis, whose capture holds air there so one is placed, only into air) are in {@link #NODES}.
 * Picking the key up is not a secret; placing it is, through {@link SimScore#secretFound(BlockPos)}.
 */
public final class SimRedstoneKey {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** Hypixel's Redstone Key skull profile id - {@code SecretsFeature.isRedstoneKey}'s. */
    public static final UUID KEY_PROFILE_ID = UUID.fromString("fed95410-aba1-39df-9b95-1d4f361eb66e");

    /** The key's skin (Hypixel's SECRET_DUNGEON_REDSTONE_KEY), re-encoded with only the skin URL as SimKeys does for door keys. */
    private static final String KEY_TEXTURE = java.util.Base64.getEncoder().encodeToString(
            ("{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/"
                    + "a223e36ac13f0f71abcfbf0c96fdc2010cc3e11ff2b0d8112d0e63f4b4aaa0de\"}}}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));

    /** One room's node in capture-local coordinates; {@code place} puts a redstone block there when the capture has air. */
    private record Node(String room, int[] node, boolean place) {
    }

    private static final List<Node> NODES = List.of(
            new Node("Golden Oasis", new int[]{11, 71, 4}, true),
            new Node("Redstone Crypt", new int[]{5, 72, 25}, false),
            new Node("Redstone Key", new int[]{28, 68, 8}, false));

    /**
     * The batch of redstone blocks placing the key takes away, in capture coordinates: every redstone block standing in a
     * group of two or more (touching, all 26 ways), other than the node's own group and the roof's markers (any group
     * reaching the highest layer holding redstone). Each key room holds exactly one such batch.
     */
    static List<int[]> batchOf(RoomLibrary.Room room, int[] node) {
        Set<Short> redstone = new java.util.HashSet<>();
        for (int i = 0; i < room.palette.size(); i++) {
            if (room.palette.get(i).startsWith("minecraft:redstone_block")) {
                redstone.add((short) i);
            }
        }
        List<int[]> out = new ArrayList<>();
        if (redstone.isEmpty()) return out;
        Set<BlockPos> all = new java.util.HashSet<>();
        int roof = Integer.MIN_VALUE;
        for (int y = room.minY; y <= room.maxY; y++) {
            for (int z = 0; z < room.sizeZ; z++) {
                for (int x = 0; x < room.sizeX; x++) {
                    if (redstone.contains(room.at(x, y, z))) {
                        all.add(new BlockPos(x, y, z));
                        roof = Math.max(roof, y);
                    }
                }
            }
        }
        BlockPos nodePos = new BlockPos(node[0], node[1], node[2]);
        while (!all.isEmpty()) {
            BlockPos seed = all.iterator().next();
            all.remove(seed);
            List<BlockPos> group = new ArrayList<>();
            java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
            queue.add(seed);
            while (!queue.isEmpty()) {
                BlockPos here = queue.poll();
                group.add(here);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            BlockPos n = here.offset(dx, dy, dz);
                            if (all.remove(n)) {
                                queue.add(n);
                            }
                        }
                    }
                }
            }
            boolean atRoof = false;
            for (BlockPos p : group) {
                atRoof |= p.getY() == roof;
            }
            if (group.size() < 2 || atRoof || group.contains(nodePos)) continue;
            for (BlockPos p : group) {
                out.add(new int[]{p.getX(), p.getY(), p.getZ()});
            }
        }
        return out;
    }

    /** Key heads still lying where they were placed: world position to room name. */
    private static final Map<BlockPos, String> KEYS = new ConcurrentHashMap<>();
    /** Armed nodes: world position to room name. */
    private static final Map<BlockPos, String> NODE_ROOM = new ConcurrentHashMap<>();
    /** What each armed node takes away. */
    private static final Map<BlockPos, List<BlockPos>> NODE_OPENS = new ConcurrentHashMap<>();
    /** Rooms whose key has been found and not yet placed. */
    private static final Set<String> FOUND = ConcurrentHashMap.newKeySet();
    /** Keys placed this floor, for tests. */
    private static volatile int placedCount;

    private static ResolvableProfile keyProfile;

    private SimRedstoneKey() {
    }

    /** The key's skull profile: Hypixel's id and Hypixel's skin. */
    static ResolvableProfile keyProfile() {
        if (keyProfile == null) {
            Multimap<String, Property> backing = LinkedHashMultimap.create();
            backing.put("textures", new Property("textures", KEY_TEXTURE));
            keyProfile = ResolvableProfile.createResolved(
                    new GameProfile(KEY_PROFILE_ID, "RedstoneKey", new PropertyMap(backing)));
        }
        return keyProfile;
    }

    /** The key as a head item, for the placed key's armor stand. */
    static ItemStack keyHead() {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, keyProfile());
        return head;
    }

    /** Puts a Redstone Key head at a database key position (server thread, from {@link SimSecrets}); a head already there keeps its rotation. */
    static void placeKey(ServerLevel level, BlockPos at, String room) {
        BlockState there = level.getBlockState(at);
        BlockState head = there.is(Blocks.PLAYER_HEAD) || there.is(Blocks.PLAYER_WALL_HEAD)
                ? there : Blocks.PLAYER_HEAD.defaultBlockState();
        level.setBlockAndUpdate(at, head);
        if (level.getBlockEntity(at) instanceof SkullBlockEntity skull) {
            ItemStack carrier = keyHead();
            skull.applyComponentsFromItemStack(carrier);
            skull.setChanged();
            BlockState state = level.getBlockState(at);
            level.sendBlockUpdated(at, state, state, 3);
            KEYS.put(at.immutable(), room);
        } else {
            LOGGER.warn("Sim redstone key at {}: no skull block entity after placing the head", at.toShortString());
        }
    }

    /** A new floor: the last one's keys are gone with it. Called from {@code SimSecrets.resetAudit}. */
    static void clearKeys() {
        KEYS.clear();
        FOUND.clear();
        placedCount = 0;
    }

    /** Drops everything, for leaving the sim. */
    public static void forget() {
        clearKeys();
        NODE_ROOM.clear();
        NODE_OPENS.clear();
    }

    /** Arms every node on the floor just built (server thread, beside {@link SimRoomLevers#armFloor}); returns how many. */
    public static int armFloor(ServerLevel level) {
        NODE_ROOM.clear();
        NODE_OPENS.clear();
        if (level == null) return 0;
        int armed = 0;
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            for (Node rule : NODES) {
                if (!rule.room().equalsIgnoreCase(placed.name())) continue;
                RoomLibrary.Room room = RoomLibrary.get(placed.name());
                if (room == null) continue;
                SimRoomPuzzles.Placement p = new SimRoomPuzzles.Placement(room,
                        placed.gridX(), placed.gridZ(), placed.pasteRotation(), placed.rotation());
                BlockPos node = SimRoomPuzzles.capturedPos(p, rule.node()[0], rule.node()[1], rule.node()[2]);
                if (rule.place() && level.getBlockState(node).isAir()) {
                    level.setBlockAndUpdate(node, Blocks.REDSTONE_BLOCK.defaultBlockState());
                    SimBuildQueue.touched(node.getX(), node.getZ());
                }
                if (!level.getBlockState(node).is(Blocks.REDSTONE_BLOCK)) {
                    LOGGER.warn("Sim redstone key: {} has no redstone block at capture {},{},{} (world {}) - it is {}."
                                    + " Not armed; the capture or the rule is wrong.", placed.name(), rule.node()[0],
                            rule.node()[1], rule.node()[2], node, level.getBlockState(node).getBlock());
                    continue;
                }
                List<BlockPos> opens = new ArrayList<>();
                for (int[] c : batchOf(room, rule.node())) {
                    opens.add(SimRoomPuzzles.capturedPos(p, c[0], c[1], c[2]));
                }
                NODE_ROOM.put(node, placed.name());
                NODE_OPENS.put(node, opens);
                armed++;
                LOGGER.info("Sim redstone key: {}'s node at {} armed, opens {} block(s)", placed.name(), node,
                        opens.size());
            }
        }
        return armed;
    }

    /** The key and the node answer the use-on-block packet on the server; {@code SimAbilities.blockWins} lets both beat a held ability item. */
    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || hit == null || !(player instanceof ServerPlayer sp)
                    || !SimAbilities.simServer(sp) || !(level instanceof ServerLevel server)) {
                return InteractionResult.PASS;
            }
            BlockPos at = hit.getBlockPos().immutable();
            String keyRoom = KEYS.remove(at);
            if (keyRoom != null) {
                server.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                FOUND.add(keyRoom);
                say("Redstone Key", " found - put it on the room's redstone block.");
                LOGGER.info("Sim redstone key: {}'s key picked up at {}", keyRoom, at.toShortString());
                return InteractionResult.SUCCESS;
            }
            String nodeRoom = NODE_ROOM.get(at);
            if (nodeRoom == null || !FOUND.contains(nodeRoom)) {
                return InteractionResult.PASS;
            }
            NODE_ROOM.remove(at);
            FOUND.remove(nodeRoom);
            List<BlockPos> opens = NODE_OPENS.remove(at);
            server.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            // The key shown where the node was: an invisible stand wearing it.
            ArmorStand stand = new ArmorStand(server, at.getX() + 0.5, at.getY() - 1.45, at.getZ() + 0.5);
            stand.setInvisible(true);
            stand.setNoGravity(true);
            stand.setNoBasePlate(true);
            com.killer560.hub.compat.McEntities.setInvulnerable(stand, true);
            stand.setItemSlot(EquipmentSlot.HEAD, keyHead());
            server.addFreshEntity(stand);
            if (opens != null) {
                for (BlockPos pos : opens) {
                    if (server.getBlockState(pos).is(Blocks.REDSTONE_BLOCK)) {
                        server.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                    }
                }
            }
            server.playSound(null, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5,
                    SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.5f, 0.6f);
            SimScore.secretFound(at);
            placedCount++;
            LOGGER.info("Sim redstone key: {}'s key placed on {}, {} block(s) opened", nodeRoom, at.toShortString(),
                    opens == null ? 0 : opens.size());
            say(nodeRoom, " - the Redstone Key is in. Secret found.");
            // SUCCESS: the held item's own use must not run on it.
            return InteractionResult.SUCCESS;
        });
    }

    private static void say(String good, String rest) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> ModChat.send("Sim", ModChat.good(good), ModChat.text(rest)));
    }

    /** An armed node whose room's key has been found - a click on it places the key. */
    public static boolean isReadyNode(BlockPos pos) {
        String room = NODE_ROOM.get(pos);
        return room != null && FOUND.contains(room);
    }

    /** For tests (server thread): a key at {@code key} and an armed node at {@code node} for {@code room}, anywhere; the node opens nothing. */
    public static void armForTest(ServerLevel level, BlockPos key, BlockPos node, String room) {
        level.setBlockAndUpdate(node, Blocks.REDSTONE_BLOCK.defaultBlockState());
        NODE_ROOM.put(node.immutable(), room);
        NODE_OPENS.put(node.immutable(), List.of());
        if (key != null) {
            FOUND.remove(room); // a fresh key: none found yet
            placeKey(level, key, room);
        }
    }

    /** For tests (server thread): {@code room}'s key found by somebody else - a teammate's pickup. */
    public static void foundForTest(String room) { FOUND.add(room); }

    /** For tests: armed nodes on this floor. */
    public static int armedCount() { return NODE_ROOM.size(); }

    /** For tests: key heads still lying in the world. */
    public static int keysLying() { return KEYS.size(); }

    /** For tests: keys placed on a node this floor. */
    public static int placedCount() { return placedCount; }

    /** For tests: whether a room's key has been found and not placed. */
    public static boolean keyFound(String room) { return room != null && FOUND.stream().anyMatch(room::equalsIgnoreCase); }
}
