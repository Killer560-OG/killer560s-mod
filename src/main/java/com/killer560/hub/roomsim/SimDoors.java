package com.killer560.hub.roomsim;

import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import com.killer560.hub.livemap.DungeonLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import com.killer560.hub.compat.McBlocks;

/**
 * Doors for the dungeon sim: the door registry, the key item and the open sequence (BARRIER, then removed). Mob
 * tracking (which mob drops the key) is not here. Gated on {@link SimState}; every world write happens on the
 * integrated server's thread against the server's own level and player (see {@link SimAbilities}).
 */
public final class SimDoors {

    /**
     * A door's footprint: 3 wide (X), 4 tall, 1 thick along Z, {@code centre} the bottom-middle block. A door thick along
     * X would be registered wrong; callers of {@link #addDoor} must pass a center consistent with this.
     */
    private static final int DOOR_WIDTH = 3;
    private static final net.minecraft.resources.Identifier DOOR_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "sim_doors");
    private static final int DOOR_HEIGHT = 4;

    /** The item id {@link SimItems} and everything else in this mod reads back via CUSTOM_DATA "id". */
    private static final String WITHER_KEY_ID = "WITHER_KEY";

    /** How long the door stays as BARRIER before the blocks are removed: 13-14 ticks on Hypixel for every door type. */
    private static final int OPEN_DELAY_TICKS = 14;

    /** Every door this sim session knows about. */
    /** Secret chests a doorway carve has removed. Reported by the sim's build so this cannot go unnoticed. */
    public static int CHESTS_CARVED_AWAY;

    /** How many blocks of floor the carve had to lay this build, because the doorway had none. */
    public static int FLOORED;

    /** Doorway trim blocks (a room's own top layer over its opening) the carve left standing this build. */
    public static int KEPT_TRIM;

    /**
     * Every position a doorway carve opened. The build carves before placing secrets, so a secret that lands in an
     * opening is skipped and reported (a missing chest beats a sealed door). Filled on the server thread by a build,
     * cleared on the render thread by SimWorld's per-map reset.
     */
    private static final java.util.Set<BlockPos> CARVED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Whether this position is inside an opening a doorway carve made. */
    public static boolean isCarvedDoorway(BlockPos at) { return CARVED.contains(at); }

    private static final List<Door> DOORS = new CopyOnWriteArrayList<>();

    /** Reverse lookup from any one of a door's blocks to the door. */
    private static final Map<BlockPos, Door> BLOCK_INDEX = new ConcurrentHashMap<>();

    /** A shut door's block: a click on it is the door's, never an ability's (SimAbilities skips it). */
    static boolean isDoorBlock(BlockPos pos) { return pos != null && BLOCK_INDEX.containsKey(pos); }

    /** A wither or blood door's block: no break path (Dungeonbreaker, Breaker Aura, Superboom) may take it, key or no key, as on Hypixel. */
    public static boolean isLockedDoorBlock(BlockPos pos) {
        Door d = pos == null ? null : BLOCK_INDEX.get(pos);
        return d != null && (d.type() == DungeonLayout.DOOR_WITHER || d.type() == DungeonLayout.DOOR_BLOOD);
    }

    /** Doors currently mid-open: door -> ticks remaining until the BARRIER blocks are removed. */
    private static final Map<Door, Integer> PENDING = new ConcurrentHashMap<>();

    private SimDoors() {
    }

    /** One door's block positions and kind (so {@link #openEntranceGate} can clear what this class wrote); a record, so it is a map key by equality. */
    private record Door(List<BlockPos> blocks, int type) {
    }

    /**
     * Cuts a doorway through both walls and the seam between two rooms (pasted rooms keep all four walls). A normal door
     * is left open; wither, blood and entrance doors are filled with their blocks and registered.
     *
     * @param alongX true when the two rooms are side by side on the X axis
     * @return the floor y the opening was carved from (its four blocks are floorY .. floorY + 3)
     */
    public static int carveDoorway(ServerLevel level, BlockPos centre, boolean alongX, int doorType) {
        int floorY = findFloor(level, centre);
        // Three wide and four high, deep enough to pass through both walls plus the seam.
        int halfWidth = 1;
        int depth = 3;
        // The blocks a shut door is made of on Hypixel (what DoorScanner and WitherDoorScanner recognize), not a barrier.
        net.minecraft.world.level.block.state.BlockState fill = switch (doorType) {
            case DungeonLayout.DOOR_ENTRANCE -> Blocks.INFESTED_CHISELED_STONE_BRICKS.defaultBlockState();
            case DungeonLayout.DOOR_WITHER -> Blocks.COAL_BLOCK.defaultBlockState();
            case DungeonLayout.DOOR_BLOOD -> McBlocks.RED_TERRACOTTA.defaultBlockState();
            default -> null;
        };
        // Keep a doorway's own top trim (stairs, bars, slabs): a block in the top layer that hangs over air, never in the
        // seam (d == 0). A wall the carve must cut through (solid below) is still cut; a door's fill is never kept.
        java.util.Set<BlockPos> keep = new java.util.HashSet<>();
        int top = floorY + DOOR_HEIGHT - 1;
        for (int d = -depth; d <= depth; d++) {
            if (d == 0) continue;
            for (int w = -halfWidth; w <= halfWidth; w++) {
                BlockPos trim = alongX
                        ? new BlockPos(centre.getX() + d, top, centre.getZ() + w)
                        : new BlockPos(centre.getX() + w, top, centre.getZ() + d);
                if (DeucesChestDoorway.covers(trim)) {
                    continue;   // Deuces' chest doorway is pasted as Hypixel builds it
                }
                if (!level.getBlockState(trim).isAir() && level.getBlockState(trim.below()).isAir()
                        && !level.getBlockState(trim).is(Blocks.CHEST)
                        && !level.getBlockState(trim).is(Blocks.TRAPPED_CHEST)) {
                    keep.add(trim);
                }
            }
        }
        java.util.List<BlockPos> filled = new java.util.ArrayList<>();
        for (int d = -depth; d <= depth; d++) {
            for (int w = -halfWidth; w <= halfWidth; w++) {
                for (int y = floorY; y < floorY + DOOR_HEIGHT; y++) {
                    BlockPos at = alongX
                            ? new BlockPos(centre.getX() + d, y, centre.getZ() + w)
                            : new BlockPos(centre.getX() + w, y, centre.getZ() + d);
                    if (keep.contains(at)) {
                        KEPT_TRIM++;
                        continue;
                    }
                    if (DeucesChestDoorway.covers(at)) {
                        // Deuces' chest doorway is three high under a slab lintel; a 4-high carve would cut it.
                        continue;
                    }
                    // Recorded so the next floor's clear reaches it (the paste's bounds do not cover a carve).
                    SimBuildQueue.touched(at.getX(), at.getZ());
                    if (level.getBlockState(at).is(Blocks.CHEST)) {
                        CHESTS_CARVED_AWAY++;
                    }
                    level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                    CARVED.add(at.immutable());
                    if (fill != null && d == 0) {
                        level.setBlockAndUpdate(at, fill);
                        filled.add(at.immutable());
                    }
                }
            }
        }
        // Lay a floor where the carve leaves none: two rooms can meet at different heights, and a connector is always
        // floored. Only the layer directly under the doorway, and only where it is not already solid.
        for (int d = -depth; d <= depth; d++) {
            for (int w = -halfWidth; w <= halfWidth; w++) {
                BlockPos under = alongX
                        ? new BlockPos(centre.getX() + d, floorY - 1, centre.getZ() + w)
                        : new BlockPos(centre.getX() + w, floorY - 1, centre.getZ() + d);
                if (!level.getBlockState(under).getCollisionShape(level, under).isEmpty()) continue;
                level.setBlockAndUpdate(under, Blocks.STONE_BRICKS.defaultBlockState());
                // recorded like the carve itself
                SimBuildQueue.touched(under.getX(), under.getZ());
                CARVED.add(under.immutable());
                FLOORED++;
            }
        }
        if (fill != null && !filled.isEmpty()) {
            Door door = new Door(java.util.List.copyOf(filled), doorType);
            DOORS.add(door);
            for (BlockPos p : door.blocks()) {
                BLOCK_INDEX.put(p, door);
            }
        }
        return floorY;
    }

    /** Bricks up a doorway that leads nowhere, in stone brick and only the wall plane (the seam may serve a doorway on the other side). */
    public static void sealDoorway(ServerLevel level, BlockPos centre, boolean alongX) {
        int floorY = findFloor(level, centre);
        for (int d = -1; d <= 1; d++) {
            for (int w = -1; w <= 1; w++) {
                for (int y = floorY - 1; y < floorY + DOOR_HEIGHT + 1; y++) {
                    BlockPos at = alongX
                            ? new BlockPos(centre.getX() + d, y, centre.getZ() + w)
                            : new BlockPos(centre.getX() + w, y, centre.getZ() + d);
                    if (!level.getBlockState(at).isAir()) {
                        continue;
                    }
                    SimBuildQueue.touched(at.getX(), at.getZ());
                    level.setBlockAndUpdate(at, Blocks.STONE_BRICKS.defaultBlockState());
                }
            }
        }
    }

    /** The floor of a doorway: {@link RoomDoors#DOOR_FLOOR_Y} on this floor's altitude, not searched (a wrong-height doorway is a mask fault in {@link RoomDoors}). */
    private static int findFloor(ServerLevel level, BlockPos near) { return SimAltitude.toWorld(RoomDoors.DOOR_FLOOR_Y); }

    /** Registers a wither door centered on {@code centre} (footprint: {@link #DOOR_WIDTH} x {@link #DOOR_HEIGHT}). */
    public static void addDoor(BlockPos centre) {
        if (centre == null) return;
        List<BlockPos> blocks = new ArrayList<>(DOOR_WIDTH * DOOR_HEIGHT);
        BlockPos min = centre.offset(-(DOOR_WIDTH / 2), 0, 0);
        BlockPos max = centre.offset(DOOR_WIDTH / 2, DOOR_HEIGHT - 1, 0);
        for (BlockPos p : BlockPos.betweenClosed(min, max)) {
            blocks.add(p.immutable());
        }
        Door door = new Door(List.copyOf(blocks), DungeonLayout.DOOR_WITHER);
        DOORS.add(door);
        for (BlockPos p : door.blocks()) {
            BLOCK_INDEX.put(p, door);
        }
    }

    /** Hooks a click on a registered door block, and the server-tick countdown that turns its BARRIER blocks to air after {@link #OPEN_DELAY_TICKS}. */
    public static void register() {
        SimKeys.register();
        // Before the default phase: otherwise a door click with an ability item in hand goes to SimAbilities first.
        UseBlockCallback.EVENT.addPhaseOrdering(DOOR_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        UseBlockCallback.EVENT.register(DOOR_PHASE, (player, level, hand, hitResult) -> {
            Minecraft client = Minecraft.getInstance();
            // this event also fires server-side: only the client side opens a door, or it opens twice per click
            boolean guest = SimCoop.isGuestUse(player, level);
            if (!guest && (!level.isClientSide() || !SimState.canAct(client) || player != client.player)) {
                return InteractionResult.PASS;
            }
            Door door = BLOCK_INDEX.get(hitResult.getBlockPos());
            if (door == null || PENDING.containsKey(door)) {
                // not a door block, or already mid-open (no second key)
                return InteractionResult.PASS;
            }
            if (guest) {
                // a co-op guest's click: the same rule, run on the host's client thread
                client.execute(() -> useDoor(client, player, hand, door));
                return InteractionResult.SUCCESS;
            }
            return useDoor(client, player, hand, door);
        });
        // A left click opens a door too, with any item held. Taken on the server, where every START arrives (Auto Clear's
        // is a raw packet), ahead of SimItems' left-click items.
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.addPhaseOrdering(DOOR_PHASE,
                net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register(DOOR_PHASE, (player, level, hand, pos, dir) -> {
            if (!(player instanceof net.minecraft.server.level.ServerPlayer sp) || !SimAbilities.simServer(sp)) {
                return InteractionResult.PASS;
            }
            Door door = BLOCK_INDEX.get(pos);
            if (door == null || PENDING.containsKey(door)) return InteractionResult.PASS;
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> useDoor(client, player, InteractionHand.MAIN_HAND, door));
            return InteractionResult.SUCCESS;
        });
        registerServerTick();
    }

    /** A left click (START_DESTROY_BLOCK) on a wither or blood door block, server thread: opens it like a right click. Returns true when the block is a locked door's (the click is consumed). */
    static boolean punch(net.minecraft.server.level.ServerPlayer sp, BlockPos pos) {
        Door door = isLockedDoorBlock(pos) ? BLOCK_INDEX.get(pos) : null;
        if (door == null) return false;
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> useDoor(client, sp, InteractionHand.MAIN_HAND, door));
        return true;
    }

    /** One click on a door by {@code player} (him, or a co-op guest's server player). Client thread. */
    private static InteractionResult useDoor(Minecraft client, net.minecraft.world.entity.player.Player player,
                                             InteractionHand hand, Door door) {
        {
            if (PENDING.containsKey(door) || !SimState.canAct(client)) return InteractionResult.PASS;
            // The blood door opens without a key (unless the floor has mobs) and consumes nothing; the off hand is ignored.
            if (door.type() == DungeonLayout.DOOR_BLOOD) {
                if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
                // A mob floor (SimMobFloor) wants the team's Blood Key.
                if (SimMobFloor.bloodDoorNeedsKey() && !SimKeys.hasBloodKey()) return InteractionResult.PASS;
                SimKeys.useBloodKey();
                openDoor(client, door, null, player.getUUID());
                SimMobFloor.onBloodDoorOpened(client);
                return InteractionResult.SUCCESS;
            }
            ItemStack held = player.getItemInHand(hand);
            if (!WITHER_KEY_ID.equals(ItemNbt.skyblockId(held))) {
                // keys are the team's, not items (SimKeys): any hand opens it
                if (hand != InteractionHand.MAIN_HAND || !SimKeys.useWitherKey()) return InteractionResult.PASS;
                openDoor(client, door, null, player.getUUID());
                announceWitherDoor(client, player.getGameProfile().name());
                return InteractionResult.SUCCESS;
            }
            openDoor(client, door, hand, player.getUUID());
            return InteractionResult.SUCCESS;
        }
    }

    private static void registerServerTick() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!SimState.isActive() || (PENDING.isEmpty() && !SimDoorFall.active())) return;
            try {
                SimDoorFall.tick();
                List<Door> ready = new ArrayList<>();
                for (Map.Entry<Door, Integer> entry : PENDING.entrySet()) {
                    int remaining = entry.getValue() - 1;
                    if (remaining <= 0) {
                        ready.add(entry.getKey());
                    } else {
                        entry.setValue(remaining);
                    }
                }
                if (ready.isEmpty()) return;
                ServerLevel level = server.overworld();
                for (Door door : ready) {
                    PENDING.remove(door);
                    for (BlockPos p : door.blocks()) {
                        level.removeBlock(p, false);
                    }
                }
            } catch (RuntimeException e) {
                // one broken door must not stall the tick or the other pending doors
            }
        });
    }

    /**
     * Turns a door's blocks to BARRIER immediately and schedules their removal. Consumes the key from the
     * SERVER's copy of the player's held item, not the client stack the callback handed us - the same
     * "server is authoritative" rule {@link SimAbilities#teleport} and {@link SimItems#giveOnServer} follow.
     */
    private static void openDoor(Minecraft client, Door door, InteractionHand hand) {
        openDoor(client, door, hand, client.player.getUUID());
    }

    /** As above, for the player whose click it was ({@code uuid}: whose held key is used). */
    private static void openDoor(Minecraft client, Door door, InteractionHand hand, UUID uuid) {
        var server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            // a null hand is a door that takes no key
            if (sp != null && hand != null) {
                sp.getItemInHand(hand).shrink(1);
            }
            ServerLevel level = server.overworld();
            SimDoorFall.drop(level, door.blocks());
            for (BlockPos p : door.blocks()) {
                level.setBlockAndUpdate(p, Blocks.BARRIER.defaultBlockState());
            }
            SimKeyRoom.doorClicked(server, door.blocks());
        });
        // counted down by the server tick listener in register()
        PENDING.put(door, OPEN_DELAY_TICKS);
        ModChat.send("Sim", ModChat.text(door.type() == DungeonLayout.DOOR_BLOOD
                ? "Blood door opening..." : "Wither door opening..."));
    }

    /** Opens the door containing {@code blockPos} with no key or click (also tests); returns whether a door was found. */
    public static boolean openForTest(Minecraft client, BlockPos blockPos) {
        Door door = BLOCK_INDEX.get(blockPos);
        if (door == null || PENDING.containsKey(door)) return false;
        var server = client.getSingleplayerServer();
        if (server == null) return false;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            SimDoorFall.drop(level, door.blocks());
            for (BlockPos p : door.blocks()) {
                level.setBlockAndUpdate(p, Blocks.BARRIER.defaultBlockState());
            }
            SimKeyRoom.doorClicked(server, door.blocks());
        });
        PENDING.put(door, OPEN_DELAY_TICKS);
        return true;
    }

    /** Takes the green room's gate down as a run starts: the registered entrance door opens, then every recorded entrance-door block goes. Returns how many blocks were removed. */
    public static int openEntranceGate(Minecraft client, BlockPos registered) {
        if (!SimState.canAct(client)) return 0;
        var server = client.getSingleplayerServer();
        if (server == null) return 0;
        if (registered != null) {
            openForTest(client, registered);
        }
        int[] removed = {0};
        server.execute(() -> {
            ServerLevel level = server.overworld();
            // Clear the blocks recorded at carve time (no grid scan; a room can have several gated doorways, and a scan could hit decorative infested brick).
            for (Door door : DOORS) {
                if (door.type() != DungeonLayout.DOOR_ENTRANCE) continue;
                SimDoorFall.drop(level, door.blocks());
                for (BlockPos at : door.blocks()) {
                    if (!level.getBlockState(at).isAir()) {
                        level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                        removed[0]++;
                    }
                    BLOCK_INDEX.remove(at);
                }
            }
            DOORS.removeIf(d -> d.type() == DungeonLayout.DOOR_ENTRANCE);
        });
        return removed[0];
    }

    /** Ticks the pending countdown holds (tests wait this long). */
    public static int openDelayTicks() { return OPEN_DELAY_TICKS; }

    /** A wither key stack, built like every {@link SimItems#build} item: a placeholder vanilla stack carrying the Skyblock id in CUSTOM_DATA. */
    public static ItemStack createWitherKey() {
        ItemStack stack = new ItemStack(Items.TRIPWIRE_HOOK, 1);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Wither Key"));
        CompoundTag tag = new CompoundTag();
        tag.putString("id", WITHER_KEY_ID);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        SimItems.applySkyblockTooltip(stack, WITHER_KEY_ID);
        return stack;
    }

    /** Drops a wither key item entity at {@code pos}, on the server (unused since the last-starred-death drop was removed, see docs/SIM.md). */
    public static void dropKeyAt(Minecraft client, Vec3 pos) {
        if (!SimState.canAct(client) || pos == null) return;
        var server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            ItemEntity entity = new ItemEntity(level, pos.x, pos.y, pos.z, createWitherKey());
            level.addFreshEntity(entity);
        });
    }

    /** Doors still registered and shut, for the sim's sidebar. */
    public static int doorsRemaining() { return DOORS.size(); }

    /** Test hook: one block of every shut door of {@code type} (a DungeonLayout DOOR_*), in build order. */
    public static List<BlockPos> doorBlocksForTest(int type) {
        List<BlockPos> out = new ArrayList<>();
        for (Door d : DOORS) {
            if (d.type() == type && !d.blocks().isEmpty() && !PENDING.containsKey(d)) out.add(d.blocks().get(0));
        }
        return out;
    }

    /** Wither keys in the player's inventory. */
    public static int keysHeld() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null) return 0;
        int n = 0;
        for (ItemStack stack : client.player.getInventory().getNonEquipmentItems()) {
            if (stack == null || stack.isEmpty()) continue;
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null && WITHER_KEY_ID.equals(data.copyTag().getStringOr("id", ""))) {
                n += stack.getCount();
            }
        }
        return n;
    }

    /**
     * Turns every plain door of the named room into a shut WITHER door (carved on the integrated server, registered, and
     * shown on the map). Client thread. Returns how many doors it turned, or -1 when the sim cannot act or the room is not on the map.
     */
    public static int witherDoorsAround(Minecraft client, String roomName) {
        var server = client.getSingleplayerServer();
        if (!SimState.canAct(client) || server == null) return -1;
        DungeonLayout layout = DungeonLayout.capture();
        int room = -1;
        for (int r = 0; r < layout.roomCount(); r++) {
            if (roomName != null && roomName.equalsIgnoreCase(layout.name(r))) {
                room = r;
            }
        }
        if (room < 0) return -1;
        List<Integer> doors = new ArrayList<>();
        int[][] dirs = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int tile : layout.tiles(room)) {
            int x = tile % DungeonLayout.GRID;
            int z = tile / DungeonLayout.GRID;
            for (int[] d : dirs) {
                int dx = x + d[0];
                int dz = z + d[1];
                int nx = x + d[0] * 2;
                int nz = z + d[1] * 2;
                if (nx < 0 || nx > 10 || nz < 0 || nz > 10) continue;
                int idx = dz * DungeonLayout.GRID + dx;
                int next = layout.roomOfCell(nz * DungeonLayout.GRID + nx);
                if (layout.doorType(idx) == DungeonLayout.DOOR_NORMAL && next >= 0 && next != room) {
                    doors.add(idx);
                }
            }
        }
        for (int idx : doors) {
            boolean alongX = (idx % DungeonLayout.GRID) % 2 != 0;
            BlockPos centre = DungeonLayout.cellCenter(idx);
            server.execute(() -> carveDoorway(server.overworld(), centre, alongX, DungeonLayout.DOOR_WITHER));
            com.killer560.hub.livemap.LiveMapFeature.setSimDoorWither(idx);
        }
        return doors.size();
    }

    /** Turns the plain door at 11x11 cell {@code idx} into a shut WITHER door (also used for {@link SimMobFloor}'s path doors). Client thread. */
    public static void makeWitherDoor(Minecraft client, int idx) {
        var server = client.getSingleplayerServer();
        if (!SimState.canAct(client) || server == null || idx < 0 || idx >= DungeonLayout.GRID * DungeonLayout.GRID) return;
        boolean alongX = (idx % DungeonLayout.GRID) % 2 != 0;
        BlockPos centre = DungeonLayout.cellCenter(idx);
        server.execute(() -> carveDoorway(server.overworld(), centre, alongX, DungeonLayout.DOOR_WITHER));
        com.killer560.hub.livemap.LiveMapFeature.setSimDoorWither(idx);
    }

    /** Opens the shut door at 11x11 cell {@code idx} with no key or click (the Fairy door at the run start); returns whether one was found. */
    public static boolean openDoorAtCell(Minecraft client, int idx) {
        BlockPos centre = DungeonLayout.cellCenter(idx);
        for (Door door : DOORS) {
            for (BlockPos p : door.blocks()) {
                if (p.getX() == centre.getX() && p.getZ() == centre.getZ()) return openForTest(client, p);
            }
        }
        return false;
    }

    /** Whether the door at 11x11 cell {@code idx} is open: none of its registered center-column blocks is solid. Server thread. */
    static boolean isOpenAtCell(ServerLevel level, int idx) {
        BlockPos centre = DungeonLayout.cellCenter(idx);
        for (Door door : DOORS) {
            for (BlockPos p : door.blocks()) {
                if (p.getX() == centre.getX() && p.getZ() == centre.getZ() && !level.getBlockState(p).isAir()) return false;
            }
        }
        return true;
    }

    /** Hypixel's "<name> opened a WITHER door!" line, from the server. */
    private static void announceWitherDoor(Minecraft client, String name) {
        var server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> SimCoop.broadcast(server, Component.literal(name + " opened a WITHER door!")));
    }

    public static void clear() {
        SimKeys.clear();
        DOORS.clear();
        BLOCK_INDEX.clear();
        CARVED.clear();
        PENDING.clear();
        SimDoorFall.clear();
    }
}
