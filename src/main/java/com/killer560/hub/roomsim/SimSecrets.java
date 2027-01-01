package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModChat;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import org.slf4j.Logger;

import java.util.List;
import com.killer560.hub.util.ModLog;

/**
 * Puts a room's secrets in it from {@link RoomDatabase}'s secret positions (chests, bats, items, wither essence,
 * redstone keys), through the same transform Secret Waypoints uses so a waypoint cannot sit where the secret is not.
 * An item secret is a dropped item; a wither essence is Hypixel's essence skull ({@link #ESSENCE_PROFILE_ID}); a
 * redstone key is its key skull, placed by {@link SimRedstoneKey}.
 */
public final class SimSecrets {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /**
     * A wither essence: a pure black player head at the database position. Its profile ({@link #ESSENCE_PROFILE_ID}) is
     * what every client feature recognizes, as on Hypixel, and the skin patch points at a bundled all-black skin. A
     * captured head carries no profile, so heads at the database's own wither coordinates are rewritten (other heads are
     * decoration). Clickable, see {@link #register}.
     */
    private static final net.minecraft.world.level.block.state.BlockState WITHER_MARKER =
            Blocks.PLAYER_HEAD.defaultBlockState();
    /** A Redstone Key: a player head, dressed by {@link SimRedstoneKey#placeKey}. */
    private static final net.minecraft.world.level.block.state.BlockState KEY_MARKER =
            Blocks.PLAYER_HEAD.defaultBlockState();

    /** Hypixel's wither essence skull profile id - the first of the two {@code SecretsFeature} accepts. */
    private static final java.util.UUID ESSENCE_PROFILE_ID =
            java.util.UUID.fromString("2865274b-3097-394e-8149-ec629c72d850");

    /** The bundled black skin the essence head wears (a {@code ClientAsset} id: textures/entity/...png). */
    private static final String ESSENCE_TEXTURE = "killer560smod:entity/sim_wither_essence";

    private static net.minecraft.world.item.component.ResolvableProfile essenceProfile;

    /** Every wither essence skull this floor placed, so a click on one can be told from a click on scenery. */
    public static final java.util.Set<BlockPos> PLACED_WITHER =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Makes a wither essence collectable on the SERVER, as on Hypixel: a right click takes it and counts a secret. {@code SimAbilities.blockWins} lets an essence beat the held item, as a chest does. */
    public static void register() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || hit == null
                    || !(player instanceof net.minecraft.server.level.ServerPlayer sp) || !SimAbilities.simServer(sp)) {
                return net.minecraft.world.InteractionResult.PASS;
            }
            BlockPos at = hit.getBlockPos().immutable();
            if (TAKING.containsKey(at)) return net.minecraft.world.InteractionResult.SUCCESS;   // already on its way
            if (!com.killer560.hub.secrets.SecretSkulls.essenceTakesFrom(sp.position(), at) && PLACED_WITHER.contains(at)) {
                return net.minecraft.world.InteractionResult.SUCCESS;
            }
            if (!PLACED_WITHER.remove(at)) return net.minecraft.world.InteractionResult.PASS;
            TAKING.put(at, new Object[]{sp, level, ESSENCE_TAKE_TICKS});
            return net.minecraft.world.InteractionResult.SUCCESS;
        });
        // A take still counting holds the world it was clicked in: run by the next world's server, it froze that server for good.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> TAKING.clear());
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (TAKING.isEmpty()) return;
            var it = TAKING.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                Object[] t = e.getValue();
                int left = (Integer) t[2] - 1;
                t[2] = left;
                if (left <= 0) {
                    it.remove();
                    take((net.minecraft.server.level.ServerPlayer) t[0], (ServerLevel) t[1], e.getKey());
                }
            }
        });
    }

    /** Server ticks from an essence click to its pickup: Hypixel takes the skull about 1.1 s after the click, wherever the player is by then. */
    static final int ESSENCE_TAKE_TICKS = 22;
    /** Clicked essences not taken yet: position -> {player, level, ticks left}; emptied with the floor. */
    private static final java.util.Map<BlockPos, Object[]> TAKING = new java.util.concurrent.ConcurrentHashMap<>();

    private static void take(net.minecraft.server.level.ServerPlayer sp, ServerLevel level, BlockPos at) {
        level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        SimScore.secretFound(at);
        SimScore.creditSecret(sp.getUUID());
        if (!SimCoop.isHost(sp)) {
            // A co-op guest's own pickup line goes to him; the host's waypoint still marks it.
            sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("Wither essence collected")
                    .withStyle(net.minecraft.ChatFormatting.GREEN));
            net.minecraft.client.Minecraft.getInstance().execute(() ->
                    com.killer560.hub.dungeon.SimHost.essenceTaken.accept(at));
            return;
        }
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        client.execute(() -> {
            // Secret Waypoints marks a click on the waypoint's exact block itself; a buried essence is placed
            // up to two blocks above its database position, so the sim says where it really was.
            com.killer560.hub.dungeon.SimHost.essenceTaken.accept(at);
            ModChat.send("Sim", ModChat.good("Wither essence collected"));
        });
    }

    /** The essence's skull profile: Hypixel's id with the bundled black skin as its skin patch (the plain profile if the patch cannot be added). */
    static net.minecraft.world.item.component.ResolvableProfile essenceProfile() {
        if (essenceProfile != null) return essenceProfile;
        net.minecraft.world.item.component.ResolvableProfile result =
                com.killer560.hub.util.BundledSkins.profile(ESSENCE_PROFILE_ID, "WitherEssence", ESSENCE_TEXTURE);
        if (result == null) {
            LOGGER.warn("Sim essence: the essence head has no black skin patch - it will draw a default skin");
            result = net.minecraft.world.item.component.ResolvableProfile.createResolved(
                    new com.mojang.authlib.GameProfile(ESSENCE_PROFILE_ID, "WitherEssence"));
        }
        essenceProfile = result;
        return result;
    }

    /** Gives a freshly placed essence head Hypixel's essence profile, and makes sure the client is sent it. */
    private static void dressAsEssence(ServerLevel level, BlockPos at) {
        if (level.getBlockEntity(at) instanceof net.minecraft.world.level.block.entity.SkullBlockEntity skull) {
            net.minecraft.world.item.ItemStack carrier =
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.PLAYER_HEAD);
            carrier.set(net.minecraft.core.component.DataComponents.PROFILE, essenceProfile());
            skull.applyComponentsFromItemStack(carrier);
            skull.setChanged();
            net.minecraft.world.level.block.state.BlockState state = level.getBlockState(at);
            level.sendBlockUpdated(at, state, state, 3);
        } else {
            LOGGER.warn("Sim essence at {}: no skull block entity after placing the head", at.toShortString());
        }
    }

    private SimSecrets() {
    }

    /** Places every secret the database knows for this room; returns how many, or -1 when the room is not in the database. */
    public static int place(ServerLevel level, RoomLibrary.Room room, int gridX, int gridZ, int rotation) {
        RoomEntry entry = RoomDatabase.lookupByName(room.name);
        if (SimLiveMobs.skipSecrets(room.name)) {
            // Counted at GO instead, as if Auto Trap had taken them (SimLiveMobs, the trap-cleared option).
            LOGGER.info("Sim secrets for {}: 0 placed (the trap room is counted cleared with its secrets)", room.name);
            return 0;
        }
        if (entry == null || entry.secretCoords == null) {
            // A room with no database entry is not an error, but say so: a floor with no secrets looks broken.
            return -1;
        }

        // The database corner depends on the rotation and is the TILE area's, not the captured window's (no WALL_MARGIN).
        // Database rotation = paste rotation + the capture's own turn (RoomCaptureRotation); the paste rotation alone decides the footprint.
        int dbRotation = Math.floorMod(rotation + RoomCaptureRotation.of(room), 360);
        int[] clay = clayCorner(room, gridX, gridZ, rotation, dbRotation);
        int clayX = clay[0];
        int clayZ = clay[1];

        // The corner and rotation without the capture's own turn, kept so the audit can score both.
        int[] oldClay = clayCorner(room, gridX, gridZ, rotation, rotation);
        uncorrectedClayX = oldClay[0];
        uncorrectedClayZ = oldClay[1];
        uncorrectedRotation = rotation;

        int placed = 0;
        // The room's own tile box, so a secret outside it is reported rather than left in the void.
        int tilesX = (rotation == 90 || rotation == 270) ? tiles(room.sizeZ) : tiles(room.sizeX);
        int tilesZ = (rotation == 90 || rotation == 270) ? tiles(room.sizeX) : tiles(room.sizeZ);
        BlockPos boxCentre = DungeonLayout.cellCenter(gridZ * DungeonLayout.GRID + gridX);
        boxMinX = boxCentre.getX() - RoomLibrary.TILE / 2;
        boxMinZ = boxCentre.getZ() - RoomLibrary.TILE / 2;
        boxMaxX = boxMinX + tilesX * (RoomLibrary.TILE + 1) - 2;
        boxMaxZ = boxMinZ + tilesZ * (RoomLibrary.TILE + 1) - 2;
        outsideBox = 0;
        placed += chests(level, entry.secretCoords.chest, clayX, clayZ, dbRotation, SimMimic.roomEligible(entry.name),
                !"PUZZLE".equalsIgnoreCase(entry.type));
        SimRoomLevers.lockChests(entry.name, clayX, clayZ, dbRotation);
        placed += bats(level, entry.name, entry.secretCoords.bat, clayX, clayZ, dbRotation);
        placed += items(level, entry.secretCoords.item, clayX, clayZ, dbRotation);
        placed += markers(level, entry.secretCoords.wither, clayX, clayZ, dbRotation, WITHER_MARKER,
                PLACED_WITHER);
        // Hypixel's Redstone Key: a head wearing the key's profile, which SimRedstoneKey answers on the server.
        // ONE key even where the database lists several spots: Hypixel spawns it in one of them.
        java.util.List<BlockPos> keys = new java.util.ArrayList<>();
        placed += markers(level, entry.secretCoords.redstoneKey, clayX, clayZ, dbRotation, KEY_MARKER, keys);
        if (keys.size() > 1) {
            int keep = forcedKeySpot >= 0 && forcedKeySpot < keys.size() ? forcedKeySpot
                    : java.util.concurrent.ThreadLocalRandom.current().nextInt(keys.size());
            for (int i = 0; i < keys.size(); i++) {
                if (i != keep) {
                    level.setBlockAndUpdate(keys.get(i), Blocks.AIR.defaultBlockState());
                    LOGGER.info("Sim redstone key: {} has {} key spots - none at {}", room.name, keys.size(),
                            keys.get(i).toShortString());
                    placed--;
                }
            }
            keys = java.util.List.of(keys.get(keep));
        }
        for (BlockPos key : keys) {
            SimRedstoneKey.placeKey(level, key, room.name);
        }
        // Loud only when something is wrong: a couple outside the tile box is normal (secrets in a wall), a whole room's worth means the clay corner for that rotation is wrong.
        if (outsideBox > 0) {
            LOGGER.warn("Sim secrets for {} (pasted at {}, capture turn {}, database rotation {}): {} "
                    + "secret(s) skipped, outside the room's own box x[{}..{}] z[{}..{}]",
                    room.name, rotation, RoomCaptureRotation.of(room), dbRotation, outsideBox,
                    boxMinX, boxMaxX, boxMinZ, boxMaxZ);
        }
        LOGGER.info("Sim secrets for {}: {} placed", room.name, placed);
        return placed;
    }

    /** A database coordinate in the world the floor was built into - the floor's shift applies to y. */
    static BlockPos world(BlockPos at) { return new BlockPos(at.getX(), SimAltitude.toWorld(at.getY()), at.getZ()); }

    /** One line per secret placed, so a run's missed secrets can be named by position. */
    private static void logPlaced(String kind, BlockPos at) {
        LOGGER.info("Sim secret placed: {} at {}", kind, at.toShortString());
    }

    /**
     * The corner a room's database coordinates are measured from, for a room placed at this cell: the footprint follows
     * the paste rotation, the corner follows the database rotation. Public because {@link SimRoomIndex} hands the same
     * corner to Secret Waypoints.
     */
    public static int[] clayCorner(RoomLibrary.Room room, int gridX, int gridZ, int rotation, int dbRotation) {
        return RoomCaptureRotation.clayCorner(room, gridX, gridZ, rotation, dbRotation);
    }

    /** How many chest secrets landed on a chest the capture had already pasted, and how many were tried: the floor's check that database coordinates translate correctly. Reset by {@link #resetAudit()}; read by scenario 82. */
    private static int chestsOnCapturedChest;
    private static int chestsChecked;
    private static int chestsUncorrected;
    private static int chestsSkippedOutside;
    private static int uncorrectedClayX;
    private static int uncorrectedClayZ;
    private static int uncorrectedRotation;

    /** @return {@code {corrected, checked, uncorrected, skippedOutsideTheirRoom}} for the floor just built. */
    public static int[] chestAudit() {
        return new int[]{chestsOnCapturedChest, chestsChecked, chestsUncorrected, chestsSkippedOutside};
    }

    /** Which of a room's key spots gets the key (database order), or -1 for a random one. For the testkit. */
    private static volatile int forcedKeySpot = -1;

    /** For the testkit: put the key on spot {@code index} of a room with several (database order); -1 = random. */
    public static void setKeySpotForTest(int index) { forcedKeySpot = index; }

    /** Starts a new floor's audit. */
    public static void resetAudit() {
        chestsOnCapturedChest = 0;
        chestsChecked = 0;
        chestsUncorrected = 0;
        chestsSkippedOutside = 0;
        chestsInDoorways = 0;
        // The last floor's essences go with it, or a stale position would count a click on scenery.
        PLACED_WITHER.clear();
        TAKING.clear();
        SimRedstoneKey.clearKeys();
    }

    /** How many placed chests share a block with another (two rooms' secrets meeting in a shared wall): one secret he can never find. */
    public static int collidingChests() { return PLACED_CHESTS.size() - new java.util.HashSet<>(PLACED_CHESTS).size(); }

    /** Secret chests skipped because they landed in a carved doorway. Reported by the build. */
    public static int chestsInDoorways;

    /** Every chest this floor placed, so the build can check afterward that they are all still there. */
    public static final java.util.List<BlockPos> PLACED_CHESTS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** The room being placed right now, for the outside-the-box check. Single-threaded: place() is one call. */
    private static int boxMinX;
    private static int boxMinZ;
    private static int boxMaxX;
    private static int boxMaxZ;
    private static int outsideBox;

    /** How far outside its own room a secret may sit before it is dropped: two blocks covers secrets in a wall; beyond that the coordinate is wrong and a secret in the void is worse than a missing one. */
    private static final int OUTSIDE_TOLERANCE = 2;

    /** Whether a secret is close enough to its own room (x, z AND y within {@link RoomLibrary#MIN_Y}..{@link RoomLibrary#MAX_Y}) to be worth placing; counts the ones that are not. */
    private static boolean checkInside(BlockPos at) {
        boolean inside = at.getX() >= boxMinX - OUTSIDE_TOLERANCE && at.getX() <= boxMaxX + OUTSIDE_TOLERANCE
                && at.getZ() >= boxMinZ - OUTSIDE_TOLERANCE && at.getZ() <= boxMaxZ + OUTSIDE_TOLERANCE
                && at.getY() >= SimAltitude.minWorldY() && at.getY() <= SimAltitude.maxWorldY();
        if (!inside) {
            outsideBox++;
        }
        return inside;
    }

    /** Tiles across a captured dimension - {@code size = tiles * 32 + 1}, so this is its inverse. */
    private static int tiles(int size) { return Math.max(1, (size - 1) / (RoomLibrary.TILE + 1)); }

    /** @param defer the chest is not put in the world yet: it appears when he comes near, as a secret bat does ({@link SimSecretItems#registerChest}); false in puzzle rooms. */
    private static int chests(ServerLevel level, List<RoomEntry.Pos> list, int clayX, int clayZ, int rotation,
                              boolean mimicEligible, boolean defer) {
        if (list == null) return 0;
        int n = 0;
        for (RoomEntry.Pos p : list) {
            BlockPos at = world(RoomDatabase.toRealCoord(p, clayX, clayZ, rotation));
            // Recorded so the NEXT build's clear knows this block exists (an unrecorded one survived the wipe).
            if (!checkInside(at)) {
                // Counted by TYPE as well, to tell a translation fault from a room whose capture is the wrong size.
                chestsSkippedOutside++;
                continue;
            }
            // Does this secret land where the room's own capture already has a chest? The room is pasted before its
            // secrets, so landing on one means the translation agrees with the geometry: this decides if the database rotation is right.
            chestsChecked++;
            if (level.getBlockState(at).is(Blocks.CHEST)) {
                chestsOnCapturedChest++;
            }
            // The same question for the old, uncorrected translation, as the control.
            BlockPos before = world(RoomDatabase.toRealCoord(
                    p, uncorrectedClayX, uncorrectedClayZ, uncorrectedRotation));
            if (level.getBlockState(before).is(Blocks.CHEST)) {
                chestsUncorrected++;
            }
            // Never into a carved doorway: a chest there is a door nobody can walk through (see SimDoors.CARVED).
            if (SimDoors.isCarvedDoorway(at)) {
                chestsInDoorways++;
                continue;
            }
            SimBuildQueue.touched(at.getX(), at.getZ());
            if (defer && SimSecretItems.chestsAppearNear()) {
                // Not there until he comes near (SimSecretItems.tickPendingChests). A chest the capture already had on
                // this spot goes now and comes back then; anything else stays until the chest replaces it, as before.
                if (level.getBlockState(at).is(Blocks.CHEST)) {
                    level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                }
                SimSecretItems.registerChest(at, Blocks.CHEST.defaultBlockState());
            } else {
                level.setBlockAndUpdate(at, Blocks.CHEST.defaultBlockState());
            }
            PLACED_CHESTS.add(at);
            // Offered to the mimic picker the same way a pasted room's chests are, so a sim floor can have a
            // mimic in a secret chest exactly as a real one does.
            if (mimicEligible) {
                SimMimic.addCandidate(at);   // never in a puzzle, trap, fairy, entrance or blood room's chest
            }
            logPlaced("chest", at);
            n++;
        }
        return n;
    }

    /**
     * Where Hypixel spawns a secret bat when the room database's spot is not it (room coords, database spot to real
     * one, read off the bat spawns in real runs). From the database spot a route's Hyperion does not reach the bat.
     */
    private static final java.util.Map<String, int[]> BAT_SPOTS = batSpots(
            "Atlas 5,72,57 6,72,57", "Balcony 4,60,25 3,60,25", "Cathedral 37,74,15 42,78,13", "Cathedral 59,86,3 59,86,2",
            "Chambers 33,84,57 33,83,57", "Deathmite 83,98,26 84,96,25", "Dome 25,75,22 25,73,25", "Doors 46,65,15 48,64,16",
            "Flags 52,77,38 51,74,38", "Gravel 37,91,14 34,92,13", "Lava Ravine 12,64,33 13,64,35", "Mage 57,83,7 56,84,8",
            "Market 12,62,47 8,63,47", "Mossy 72,87,11 77,87,9", "Pipes 122,57,19 122,57,18", "Pirate 15,63,45 17,62,46",
            "Pit 9,78,27 8,78,28", "Quartz Knight 29,61,17 27,60,16", "Rails 56,51,11 55,53,11", "Ritual 15,86,25 18,88,26",
            "Sarcophagus 21,70,26 19,71,25", "Slime 14,52,14 15,52,14", "Spikes 2,54,7 2,55,6", "Steps 14,75,7 15,76,6",
            "Supertall 2,72,2 2,73,3", "Temple 2,65,25 3,63,25", "Water 17,67,4 12,67,5", "Wizard 25,53,12 22,54,8");

    private static java.util.Map<String, int[]> batSpots(String... lines) {
        java.util.Map<String, int[]> out = new java.util.HashMap<>();
        for (String line : lines) {
            int real = line.lastIndexOf(' ');
            out.put(line.substring(0, real), java.util.Arrays.stream(line.substring(real + 1).split(",")).mapToInt(Integer::parseInt).toArray());
        }
        return out;
    }

    private static RoomEntry.Pos batSpot(String room, RoomEntry.Pos p) {
        int[] real = BAT_SPOTS.get(room + " " + p.x + "," + p.y + "," + p.z);
        if (real == null) return p;
        RoomEntry.Pos out = new RoomEntry.Pos();
        out.x = real[0];
        out.y = real[1];
        out.z = real[2];
        return out;
    }

    private static int bats(ServerLevel level, String room, List<RoomEntry.Pos> list, int clayX, int clayZ, int rotation) {
        if (list == null) return 0;
        int n = 0;
        for (RoomEntry.Pos p : list) {
            BlockPos at = world(RoomDatabase.toRealCoord(batSpot(room, p), clayX, clayZ, rotation));
            if (!checkInside(at)) continue;
            // REGISTERED, not spawned: the bat appears when he comes near it, as Hypixel's does - see
            // SimSecretItems.registerBat and SimMobs.spawnSecretBat.
            SimSecretItems.registerBat(at);
            logPlaced("bat", at);
            n++;
        }
        return n;
    }

    /** Item secrets are REGISTERED here, not spawned: {@link SimSecretItems} spawns a real, collectable drop once he has been in range long enough. */
    private static int items(ServerLevel level, List<RoomEntry.Pos> list, int clayX, int clayZ, int rotation) {
        if (list == null) return 0;
        int n = 0;
        for (RoomEntry.Pos p : list) {
            BlockPos at = world(RoomDatabase.toRealCoord(p, clayX, clayZ, rotation));
            if (!checkInside(at)) continue;
            SimSecretItems.register(at);
            logPlaced("item", at);
            n++;
        }
        return n;
    }

    /** @param record positions are added here when non-null, so a click can be told from a click on scenery */
    private static int markers(ServerLevel level, List<RoomEntry.Pos> list, int clayX, int clayZ, int rotation,
                               net.minecraft.world.level.block.state.BlockState marker,
                               java.util.Collection<BlockPos> record) {
        if (list == null) return 0;
        int n = 0;
        int blocked = 0;
        for (RoomEntry.Pos p : list) {
            BlockPos at = world(RoomDatabase.toRealCoord(p, clayX, clayZ, rotation));
            if (!checkInside(at)) continue;
            // The database position first: a head or air there is the right spot (a head is replaced); the upward walk is only a fallback for a coordinate inside something solid.
            BlockPos spot = null;
            net.minecraft.world.level.block.state.BlockState there = level.getBlockState(at);
            if (there.isAir()
                    || there.getBlock() instanceof net.minecraft.world.level.block.AbstractSkullBlock) {
                spot = at;
            } else {
                for (int up = 1; up <= 2; up++) {
                    BlockPos candidate = at.above(up);
                    if (level.getBlockState(candidate).isAir()) {
                        spot = candidate;
                        break;
                    }
                }
            }
            if (spot == null) {
                blocked++;
                continue;
            }
            SimBuildQueue.touched(spot.getX(), spot.getZ());
            level.setBlockAndUpdate(spot, marker);
            // By the set, not the state: the essence and the key are both a plain player head.
            if (record == PLACED_WITHER) {
                dressAsEssence(level, spot);
            }
            if (record != null) {
                record.add(spot);
            }
            logPlaced(record == PLACED_WITHER ? "essence" : "key", spot);
            n++;
        }
        if (blocked > 0) {
            LOGGER.warn("Sim secrets: {} marker(s) had no air within two blocks of the database position and "
                    + "were skipped", blocked);
        }
        return n;
    }

    /** Logs what happened, including "that room is not in the database"; a solo room load says only its name. */
    public static void report(String roomName, int placed) {
        if (placed < 0) {
            ModChat.log("Sim", ModChat.dim(roomName + " is not in the room database, so it has no secrets - "
                    + "the geometry is still real."));
        } else if (placed > 0) {
            ModChat.log("Sim", ModChat.text("Placed "), ModChat.value(String.valueOf(placed)),
                    ModChat.text(" secret(s)"));
        }
    }
}
