package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ModChat;

import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.util.Locale;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McCompat;

/**
 * Turns a map code into rooms on the ground. {@link RoomPlacer} writes the blocks and {@link MapCode} decodes;
 * this decides what goes where and names every room it could not find (never skipped silently).
 */
public final class SimBuilder {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    private SimBuilder() {
    }

    /** Registers {@code /map}, {@code /simbuild flat} (needs no captured rooms) and {@code /simbuild code <code>}. */
    public static void register() {
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> {
                    // requires(), not a guard in the body: a client command claims its name globally, so an
                    // ungated /map would swallow the server's own /map on Hypixel.
                    dispatcher.register(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("map")
                            .requires(src -> SimState.canAct(Minecraft.getInstance()))
                            .executes(ctx -> {
                                Minecraft mc = Minecraft.getInstance();
                                mc.execute(() -> mc.setScreenAndShow(SimMenuScreen.open(McCompat.screen(mc))));
                                return 1;
                            }));
                    dispatcher.register(
                        net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("simbuild")
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                                        .literal("flat")
                                        .executes(ctx -> {
                                            buildFlatTest(Minecraft.getInstance());
                                            return 1;
                                        }))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                                        .literal("code")
                                        .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                                                .argument("code", com.mojang.brigadier.arguments.StringArgumentType
                                                        .greedyString())
                                                .executes(ctx -> {
                                                    build(Minecraft.getInstance(),
                                                            com.mojang.brigadier.arguments.StringArgumentType
                                                                    .getString(ctx, "code"));
                                                    return 1;
                                                })))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                                        .literal("run")
                                        .executes(ctx -> {
                                            SimRun.begin(Minecraft.getInstance(), null);
                                            return 1;
                                        }))
                                // Next All Rooms room with no routes; only in All Rooms, like /next.
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                                        .literal("noroutes")
                                        .executes(ctx -> {
                                            Minecraft mc = Minecraft.getInstance();
                                            mc.execute(() -> SimRoomCycle.nextWithoutRoutes(mc));
                                            return 1;
                                        }))
                                .executes(ctx -> {
                                    ModChat.send("Sim", ModChat.dim(
                                            "/simbuild flat  |  /simbuild code <code>  |  /simbuild run"
                                                    + "  |  /simbuild noroutes"));
                                    return 1;
                                }));
                });
    }

    /** Forgets the door /start opens, so a new map cannot inherit the last one's. */
    public static void clearEntranceDoor() { entranceDoorPos = null; }

    /** Builds the whole map from a code; the pasting runs on the server thread (tens of thousands of block writes). */
    public static void build(Minecraft client, String code) {
        // On a real server getSingleplayerServer() is null and reads as "no world yet": refuse before opening one.
        if (!SimState.canOpen(client)) {
            ModChat.send("Sim", ModChat.text("The dungeon sim only runs in its own world."));
            return;
        }
        MapCode.Decoded decoded = MapCode.decode(code);
        if (decoded == null) {
            ModChat.send("Sim", ModChat.text("That map code is not valid."));
            return;
        }
        // Kept for /goto, which needs the doorway that is the way IN (entranceSide).
        floorPlan = decoded;
        var server = client.getSingleplayerServer();
        if (server == null) {
            // From the main menu there is no world yet: open one, then build.
            SimWorld.open(client, code, c -> build(c, code), "Building the map");
            return;
        }
        SimWorld.buildProgress("Placing rooms");
        server.execute(() -> {
            ServerLevel level = server.overworld();
            int missing = 0;
            // Arrays so the lambdas can write them; roomsPlaced is the score's room denominator.
            final int[] roomsPlaced = {0};
            final int[] secretsPlaced = {0};
            // Spawn cell: the DOOR_ENTRANCE cell; the first-filled cell is only the fallback for maps without one.
            final int[] firstPlacedCell = {-1};
            final int[] entranceCell = {-1};
            final java.util.List<Runnable> afterBuild = new java.util.ArrayList<>();
            StringBuilder missingNames = new StringBuilder();
            // One paste per ROOM, not per cell: cells that share a room index AND touch are one placement (flood
            // fill); two separate copies of a room stay separate.
            // Per-map state SimWorld.open also drops. Cleared here, not in wipeWholeGrid (queued after this loop
            // has indexed the floor), because /simbuild and Change Room build into an existing world.
            SimMimic.reset();
            SimDoors.clear();
            SimBuilder.clearEntranceDoor();
            SimRoomPuzzles.forgetFloor(); // else a puzzle solved on the last floor acts on the one being built
            SimRoomIndex.clear();
            SimBuildAudit.clear();
            // Whole floor (not buildSingleRoom's room). Set here, where all floor-building paths meet, because
            // opening the sim world unloads the old one and SimState.leave() clears it.
            SimState.setGeneratedFloor(true);
            // /reset must not rebuild the last solo room over a floor.
            soloLoad = null;
            // Clay corner and rotation per name-table index, for the live map (SimRoomIndex is in flood-fill order).
            final int[][] clayByRoom = new int[decoded.nameTable().length][];
            // Floor height, decided once BEFORE any paste: every coordinate below derives from it.
            int shift = SimAltitude.plan(level, decoded.nameTable());
            LOGGER.info("Sim altitude: floor shifted {} block(s), occupying y {}..{}",
                    shift, SimAltitude.minWorldY(), SimAltitude.maxWorldY());
            RoomDoorPieces.takeSwapped();   // counted by the pastes below, reported with the doors
            DeucesChestDoorway.clearWorld();
            boolean[] handled = new boolean[decoded.cellRoom().length];
            // The cells the map is given: the paste keeps an L's whole 2x2 box, the room is three of its tiles.
            int[] mapCells = decoded.cellRoom().clone();
            for (int cell = 0; cell < decoded.cellRoom().length; cell++) {
                if (handled[cell]) continue;
                int nameIndex = decoded.cellRoom()[cell];
                if (nameIndex < 0) continue;
                String name = decoded.nameTable()[nameIndex];
                RoomLibrary.Room room = RoomLibrary.get(name);
                // usable(), not merely present: a room captured at an older footprint would run over its neighbor.
                if (room != null && !room.usable()) {
                    room = null;
                }
                if (room == null) {
                    handled[cell] = true;
                    missing++;
                    if (missingNames.indexOf(name) < 0) {
                        missingNames.append(missingNames.isEmpty() ? "" : ", ").append(name);
                    }
                    continue;
                }
                // The placement's footprint; its top-left cell is the anchor the capture measured from.
                java.util.List<Integer> footprint = floodFill(decoded.cellRoom(), handled, cell, nameIndex);
                int[] corner = cornerOf(footprint);
                int gx = corner[0];
                int gz = corner[1];
                // The reserved footprint and the paste must agree on which way is long (a 65x33 capture needs 2x1
                // cells at rotation 0/180, 1x2 at 90/270), else half the room lands outside its cells. They come
                // from different places (flood fill vs capture size), so check; warn rather than refuse the floor.
                int rotation0 = decoded.cellRotation()[cell];
                int tilesX = Math.max(1, (room.sizeX - 1) / (RoomLibrary.TILE + 1));
                int tilesZ = Math.max(1, (room.sizeZ - 1) / (RoomLibrary.TILE + 1));
                boolean quarter = rotation0 == 90 || rotation0 == 270;
                int wantX = quarter ? tilesZ : tilesX;
                int wantZ = quarter ? tilesX : tilesZ;
                int haveX = 1;
                int haveZ = 1;
                for (int fc : footprint) {
                    haveX = Math.max(haveX, (fc % DungeonLayout.GRID - gx) / 2 + 1);
                    haveZ = Math.max(haveZ, (fc / DungeonLayout.GRID - gz) / 2 + 1);
                }
                if (haveX != wantX || haveZ != wantZ) {
                    LOGGER.warn("Sim build: {} is a {}x{} capture pasted at rotation {}, which needs {}x{}"
                                    + " room cells, but the floor reserved {}x{} for it at grid ({},{}). Half"
                                    + " of it will land outside its own cells.",
                            name, tilesX, tilesZ, rotation0, wantX, wantZ, haveX, haveZ, gx, gz);
                }
                final int rot = decoded.cellRotation()[cell];
                final int fgx = gx;
                final int fgz = gz;
                final RoomLibrary.Room fr = room;
                int[] emptyTile = RoomLShape.missingTilePasted(room, rot);
                int notch = emptyTile == null ? -1 : (gz + emptyTile[1] * 2) * DungeonLayout.GRID + gx + emptyTile[0] * 2;
                // Another room stands in the L's empty quarter: what the capture holds there is not pasted over it.
                boolean taken = notch >= 0 && notch < decoded.cellRoom().length && decoded.cellRoom()[notch] >= 0
                        && decoded.cellRoom()[notch] != nameIndex;
                SimBuildQueue.submit(level, room, gx, gz, rot, taken ? notchBox(room, gx, gz, emptyTile) : null);
                // After the whole map is placed: a secret written before the paste reaches its cell is pasted over.
                afterBuild.add(() -> SimSecrets.place(level, fr, fgx, fgz, rot));
                cutNotch(mapCells, nameIndex, gx, gz, emptyTile);
                // For Secret Waypoints, on the cells the map gives the room.
                int[] footprintCells = footprint.stream().mapToInt(Integer::intValue)
                        .filter(c -> mapCells[c] == nameIndex).toArray();
                SimRoomIndex.add(room, gx, gz, rot, footprintCells);
                // So the build can read the blocks back and check them (SimBuildAudit).
                SimBuildAudit.record(room, gx, gz, rot);
                if (nameIndex >= 0 && nameIndex < clayByRoom.length) {
                    // The DATABASE rotation, not the paste rotation: the clay corner follows it, and the two differ
                    // by the capture's own turn (RoomCaptureRotation). Publishing the paste rotation spun every
                    // solver's relative coordinates about the corner. Same expression as SimRoomIndex.add.
                    int dbRotation = Math.floorMod(rot + RoomCaptureRotation.of(room), 360);
                    int[] clay = SimSecrets.clayCorner(room, gx, gz, rot, dbRotation);
                    clayByRoom[nameIndex] = new int[]{clay[0], clay[1], dbRotation};
                }
                if (firstPlacedCell[0] < 0) {
                    firstPlacedCell[0] = cell;
                }
                for (int fc : footprint) {
                    if ("Entrance".equalsIgnoreCase(name)) {
                        entranceCell[0] = cell;
                    }
                }
                roomsPlaced[0]++;
                // The floor's secret total from the room database (the number the map prints beside a room's name).
                com.killer560.hub.roomdatabase.RoomEntry secretEntry =
                        com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(name);
                if (secretEntry != null) {
                    secretsPlaced[0] += Math.max(0, secretEntry.secrets);
                }
                if (SimMimic.roomEligible(name)) {
                    collectChests(level, gx, gz, room, rot);
                }
            }
            // The mimic is chosen in the completion callback (chooseForMap), once the secret chests exist.
            // Score denominators come from the built map (explore divides by them). Secrets are the database's
            // count per placed room, not the mimic candidates (those omit bats, essences, items, levers); they
            // also feed the Dungeon Info HUD and Score Calculator.
            SimScore.reset(secretsPlaced[0], roomsPlaced[0]);
            final int m = missing;
            final String names = missingNames.toString();
            final int roomCount = roomsPlaced[0];
            // So a new map never shows the last one's rooms in its gaps.
            wipeWholeGrid(level);
            // The door out of the green room, for /start.
            entranceDoorPos = null;
            for (int cell = 0; cell < decoded.cellDoor().length; cell++) {
                if (decoded.cellDoor()[cell] == DungeonLayout.DOOR_ENTRANCE) {
                    // Shifted with the floor, or SimDoors' block index misses it.
                    entranceDoorPos = DungeonLayout.cellCenter(cell).above(SimAltitude.offset());
                    break;
                }
            }
            // Doorways are cut AFTER the rooms are pasted (cutting first is pasted over).
            final java.util.List<int[]> doorCells = new java.util.ArrayList<>();
            for (int cell = 0; cell < decoded.cellDoor().length; cell++) {
                if (decoded.cellDoor()[cell] == DungeonLayout.DOOR_NONE) continue;
                int gx = cell % DungeonLayout.GRID;
                int gz = cell / DungeonLayout.GRID;
                // A door cell is odd on exactly one axis; that axis is the one the rooms sit apart on.
                boolean alongX = (gx % 2) == 1;
                doorCells.add(new int[]{cell, alongX ? 1 : 0, decoded.cellDoor()[cell]});
            }
            // Unused doorways are bricked up: a captured doorway facing the map edge or a blank wall is a hole into
            // the void. Uses the same door masks as the layout, so they agree on where doorways are.
            final java.util.List<int[]> sealCells = new java.util.ArrayList<>();
            for (int cell = 0; cell < decoded.cellRoom().length; cell++) {
                int nameIndex = decoded.cellRoom()[cell];
                int gx = cell % DungeonLayout.GRID;
                int gz = cell / DungeonLayout.GRID;
                if (nameIndex < 0 || gx % 2 != 0 || gz % 2 != 0) continue;
                RoomDoors.Mask mask = RoomDoors.of(decoded.nameTable()[nameIndex]);
                if (mask == null) continue;
                mask = RoomDoors.rotate(mask, decoded.cellRotation()[cell]);
                for (int packed : mask.edges()) {
                    int side = RoomDoors.sideOf(packed);
                    // Only from the doorway's own cell, or a 2x2 would brick up its real doors.
                    int[] anchorCellXz = anchorOf(decoded.cellRoom(), cell, nameIndex);
                    int[] door = RoomDoors.doorCell(anchorCellXz[0], anchorCellXz[1],
                            mask.tilesX(), mask.tilesZ(), side, RoomDoors.indexOf(packed));
                    if (door[0] * 2 != gx || door[1] * 2 != gz) continue;
                    int cx = gx + RoomDoors.DX[side];
                    int cz = gz + RoomDoors.DZ[side];
                    boolean inGrid = cx >= 0 && cz >= 0 && cx < DungeonLayout.GRID && cz < DungeonLayout.GRID;
                    if (inGrid && decoded.cellDoor()[cz * DungeonLayout.GRID + cx] != DungeonLayout.DOOR_NONE) {
                        continue;   // a real door goes here
                    }
                    var at = DungeonLayout.cellCenter(cx, cz);
                    sealCells.add(new int[]{at.getX(), at.getZ(), RoomDoors.DX[side] != 0 ? 1 : 0});
                }
            }
            // Audit: is every carved door backed by a doorway in BOTH rooms? The carve only removes air above a
            // floor it finds and never lays one, so a carve where a room has no doorway punches through the wall
            // into whatever is behind (possibly a drop). Same rotated masks as the seal. Warns, never refuses.
            if (com.killer560.hub.BuildVariant.DEV_TOOLS) {
                java.util.Map<Long, java.util.List<String>> backing = new java.util.HashMap<>();
                for (int cell = 0; cell < decoded.cellRoom().length; cell++) {
                    int nameIndex = decoded.cellRoom()[cell];
                    int gx = cell % DungeonLayout.GRID;
                    int gz = cell / DungeonLayout.GRID;
                    if (nameIndex < 0 || gx % 2 != 0 || gz % 2 != 0) continue;
                    RoomDoors.Mask mask = RoomDoors.of(decoded.nameTable()[nameIndex]);
                    if (mask == null) continue;
                    mask = RoomDoors.rotate(mask, decoded.cellRotation()[cell]);
                    int[] anchorCellXz = anchorOf(decoded.cellRoom(), cell, nameIndex);
                    for (int packed : mask.edges()) {
                        int side = RoomDoors.sideOf(packed);
                        int[] door = RoomDoors.doorCell(anchorCellXz[0], anchorCellXz[1],
                                mask.tilesX(), mask.tilesZ(), side, RoomDoors.indexOf(packed));
                        if (door[0] * 2 != gx || door[1] * 2 != gz) continue;
                        int cx = gx + RoomDoors.DX[side];
                        int cz = gz + RoomDoors.DZ[side];
                        backing.computeIfAbsent((long) cz * DungeonLayout.GRID + cx,
                                k -> new java.util.ArrayList<>()).add(decoded.nameTable()[nameIndex]);
                    }
                }
                int unbacked = 0;
                for (int[] d : doorCells) {
                    int gx = d[0] % DungeonLayout.GRID;
                    int gz = d[0] / DungeonLayout.GRID;
                    java.util.List<String> from = backing.getOrDefault(
                            (long) gz * DungeonLayout.GRID + gx, java.util.List.of());
                    if (from.size() >= 2) continue;
                    unbacked++;
                    // Name both rooms: which one lacks the doorway cannot be told from the cell number.
                    int ax = (gx % 2 == 1) ? gx - 1 : gx;
                    int az = (gz % 2 == 1) ? gz - 1 : gz;
                    int bx = (gx % 2 == 1) ? gx + 1 : gx;
                    int bz = (gz % 2 == 1) ? gz + 1 : gz;
                    LOGGER.warn("Sim doors: the door at cell {} ({},{}) is backed by {} of its two rooms {} - "
                                    + "between \"{}\" and \"{}\". The carve will punch through the wall of "
                                    + "whichever has no doorway there, and whatever is behind it becomes the "
                                    + "floor - which is how a doorway ends up clear but unwalkable.",
                            d[0], gx, gz, from.size(), from,
                            roomNameAtCell(decoded, ax, az), roomNameAtCell(decoded, bx, bz));
                }
                if (unbacked == 0) {
                    LOGGER.info("Sim doors: all {} door(s) are backed by a measured doorway in both rooms",
                            doorCells.size());
                }
            }

            // Its own list, run before the secrets (see whenDone below).
            final java.util.List<Runnable> doorWork = new java.util.ArrayList<>();
            doorWork.add(() -> {
                SimDoors.CHESTS_CARVED_AWAY = 0;
                SimDoors.FLOORED = 0;
                SimDoors.KEPT_TRIM = 0;
                // Before the carves, so the carve reopens the one door the green room really has.
                closeGreenRoomShell(level);
                java.util.Map<Integer, Integer> doorFloors = new java.util.HashMap<>();
                for (int[] d : doorCells) {
                    doorFloors.put(d[0], SimDoors.carveDoorway(level, DungeonLayout.cellCenter(d[0]), d[1] == 1, d[2]));
                }
                for (int[] sc : sealCells) {
                    SimDoors.sealDoorway(level, new net.minecraft.core.BlockPos(sc[0], 70, sc[1]), sc[2] == 1);
                }
                int walled = sealOuterEdges(level, decoded, doorFloors);
                LOGGER.info("Sim doors: {} block(s) of wall laid in open seams (the floor's edge, empty cells, between rooms)", walled);
                LOGGER.info("Sim doors: {} carved, {} sealed, {} secret chest(s) removed by the carve, "
                                + "{} block(s) of floor laid where a doorway had none, {} block(s) of doorway trim kept",
                        doorCells.size(), sealCells.size(), SimDoors.CHESTS_CARVED_AWAY, SimDoors.FLOORED,
                        SimDoors.KEPT_TRIM);
                LOGGER.info("Sim doors: {} doorway(s) given the door piece for the side they face in the world "
                        + "(RoomDoorPieces)", RoomDoorPieces.takeSwapped());
            });
            final int firstCell = entranceCell[0] >= 0 ? entranceCell[0] : firstPlacedCell[0];
            SimBuildQueue.whenDone(() -> {
                // Doorways first, then the secrets: a carve is 3x4x7 of air and would delete a chest placed in it.
                for (Runnable r : doorWork) {
                    r.run();
                }
                for (Runnable r : afterBuild) {
                    r.run();
                }
                // Puzzles AFTER afterBuild: Boulder and Ice Fill read the pasted floor, and Three Weirdos must tell
                // captured chests from the secret ones just added.
                SimRoomPuzzles.armFloor(level);
                // Lever rooms (Mines' barred door, Pressure Plates' boarded wall): blocks must stand first.
                SimRoomLevers.armFloor(level);
                SimCrushers.armFloor(level);
                SimRedstoneKey.armFloor(level);
                int still = 0;
                StringBuilder gone = new StringBuilder();
                int waiting = 0;
                for (var cp : SimSecrets.PLACED_CHESTS) {
                    var st = level.getBlockState(cp);
                    if (st.is(net.minecraft.world.level.block.Blocks.CHEST)) {
                        still++;
                    } else if (SimSecretItems.isPendingChest(cp)) {
                        // Appears when he comes near (SimSecretItems.registerChest) - in place, just not yet shown.
                        still++;
                        waiting++;
                    } else if (gone.length() < 300) {
                        gone.append(cp.toShortString()).append('=')
                                .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                        .getKey(st.getBlock())).append(' ');
                    }
                }
                // A chest that does not survive is a secret that can never be found, so check (one read per chest).
                // Two secrets on one block pass a per-position check, hence the distinct count.
                java.util.Set<net.minecraft.core.BlockPos> distinct =
                        new java.util.HashSet<>(SimSecrets.PLACED_CHESTS);
                int collisions = SimSecrets.PLACED_CHESTS.size() - distinct.size();
                if (collisions > 0) {
                    LOGGER.warn("Sim build: {} secret chest(s) share a block with another secret - that many "
                            + "secrets are unreachable, because opening one chest can only count once",
                            collisions);
                }
                if (still < SimSecrets.PLACED_CHESTS.size()) {
                    LOGGER.warn("Sim build: only {} of {} secret chest(s) survived - the rest were replaced "
                            + "by {}", still, SimSecrets.PLACED_CHESTS.size(), gone);
                } else {
                    LOGGER.info("Sim build: all {} secret chest(s) are in place ({} distinct block(s), {} appear when"
                            + " he comes near)", still, distinct.size(), waiting);
                }
                // A secret skipped for sealing a doorway is a real chest missing from the floor: say so.
                if (SimSecrets.chestsInDoorways > 0) {
                    LOGGER.warn("Sim build: {} secret chest(s) skipped because they landed in a carved "
                            + "doorway - a chest there is a door nobody can walk through",
                            SimSecrets.chestsInDoorways);
                }
                // Golden crypts already in the rooms (only four rooms carry one).
                int princes = SimPrince.scan(level);
                LOGGER.info("Sim prince: {}", princes == 0
                        ? "none on this floor - only some rooms have one"
                        : princes + " found, " + SimPrince.size() + " block(s), first at "
                                + SimPrince.position());
                SimMimic.chooseForMap(level);
                SimBuildAudit.verify(level);
                refreshGridOnClients(client, level);
                if (firstCell >= 0) {
                    snapPlayerTo(client, level, firstCell % DungeonLayout.GRID,
                            firstCell / DungeonLayout.GRID);
                }
                // Re-read SimRoomIndex: armFloor may have corrected a room's turn (bestAnchor), and the map's solver
                // must measure from the corner the puzzle was bound at.
                for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
                    for (int i = 0; i < decoded.nameTable().length; i++) {
                        if (placed.name().equals(decoded.nameTable()[i])) {
                            clayByRoom[i] = new int[]{placed.clayX(), placed.clayZ(), placed.rotation()};
                            break;
                        }
                    }
                }
                // The etherwarp pathfinder's view of the new floor (LevelEtherGrid.mirror); last, so everything is in it.
                int[] mirrorBox = SimBuildQueue.touchedBounds();
                if (mirrorBox != null) {
                    int sections = com.killer560.hub.dungeon.SimHost.ether.mirrorFloor(level,
                            mirrorBox[0], mirrorBox[1], mirrorBox[2], mirrorBox[3]);
                    LOGGER.info("Sim build: {} section(s) mirrored for the etherwarp pathfinder", sections);
                }
                client.execute(() -> {
                // Client thread, where LiveMapFeature's arrays live; without it the live map and every layout
                // reader are blank in the sim (the world scan only fills from Hypixel's markers).
                com.killer560.hub.livemap.LiveMapFeature.publishSimFloor(
                        mapCells, decoded.cellDoor(), decoded.nameTable(), clayByRoom);
                SimWorld.buildFinished(client, null);
                ModChat.send("Sim", ModChat.text("Built "), ModChat.value(String.valueOf(roomCount)),
                        ModChat.text(" room(s)."));
                if (m > 0) {
                    ModChat.send("Sim", ModChat.dim(m + " cell(s) had no captured room: " + names));
                }
                // The run starts by itself: three seconds in the entrance with the gate shut, then GO.
                SimRun.autoStart(client);
                });
            });
            LOGGER.info("Sim build: {} room(s) queued, {} cells missing a room", roomCount, m);
        });
    }

    /**
     * Puts the player in the room that was just built (the grid is anchored at -185,-185, far from spawn).
     * The landing spot is found, not assumed: floor heights differ (captures span y 60 to 140), so it scans the
     * center column for the first solid block with two blocks of air above.
     *
     * <p>Writing the position directly is correct only here: the integrated server is ours and the package is
     * gated on {@link SimState#canAct}; the no-direct-movement rule is about Hypixel.
     */
    static void snapPlayerTo(Minecraft client, ServerLevel level, int gridX, int gridZ) {
        snapPlayerTo(client, level, gridX, gridZ, null);
    }

    /**
     * Where a room starts the player instead of its middle. {@code dx}/{@code dz} are blocks from the tile center.
     * {@code fromTop} flips the landing scan (normally up from the bottom, the lowest floor), for Higher Blaze,
     * which is entered near its ceiling.
     */
    private record Spawn(int dx, int dz, boolean fromTop, int doorDx, int doorDz, Float yaw) {
        Spawn(int dx, int dz, boolean fromTop) {
            this(dx, dz, fromTop, 0, 0, null);
        }

        Spawn(int dx, int dz, boolean fromTop, int doorDx, int doorDz) {
            this(dx, dz, fromTop, doorDx, doorDz, null);
        }

        /** Whether the landing height is the doorway's floor rather than a scan of this column. */
        boolean atDoorLevel() { return doorDx != 0 || doorDz != 0; }
    }

    /** The room's doorway mask turned to the rotation it was pasted at, or null. */
    private static RoomDoors.Mask doorsAsPasted(RoomLibrary.Room room, int gridX, int gridZ) {
        RoomDoors.Mask mask = RoomDoors.of(room.name);
        if (mask == null) return null;
        // Offsets use the capture's orientation; turn the doorway side with the paste or the spawn faces a wall.
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            if (placed.gridX() == gridX && placed.gridZ() == gridZ && room.name.equals(placed.name())) {
                return RoomDoors.rotate(mask, placed.pasteRotation());
            }
        }
        return mask;
    }

    /** The tile cells {@link SimRoomIndex} holds for this room placed at {@code (gridX, gridZ)}, or null. */
    private static int[] placedCells(RoomLibrary.Room room, int gridX, int gridZ) {
        if (room == null) return null;
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            if (placed.gridX() == gridX && placed.gridZ() == gridZ && room.name.equals(placed.name())) return placed.cells();
        }
        return null;
    }

    private static boolean contains(int[] cells, int cell) {
        for (int c : cells) {
            if (c == cell) return true;
        }
        return false;
    }

    private static Spawn spawnFor(RoomLibrary.Room room, int gridX, int gridZ) {
        if (room == null || room.name == null) return null;
        String name = room.name.toLowerCase(Locale.ROOT);
        com.killer560.hub.roomdatabase.RoomEntry dbEntry =
                com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(room.name);
        // Boulder: its tile center is a box cell and the upward scan landed him inside the box ring, walled in.
        // On Hypixel he enters through the doorway onto the barrier roof, which is where this puts him.
        if (name.equals("teleport maze") || name.equals("boulder")
                || SimFloorLayout.isTrap(room.name, dbEntry == null ? null : dbEntry.type)) {
            // One block in from the entrance doorway, at its floor, facing in. The entrance is the doorway toward the
            // green room (entranceSide), else the first measured doorway. 14 is the wall (15) stepped in one.
            int side = entranceSide(gridX, gridZ);
            if (side < 0) {
                RoomDoors.Mask mask = doorsAsPasted(room, gridX, gridZ);
                if (mask != null) {
                    for (int packed : mask.edges()) {
                        side = RoomDoors.sideOf(packed);
                        break;
                    }
                }
            }
            if (side >= 0) {
                // Facing from the doorway toward the middle: direction (-DX, -DZ); yaw = atan2(-fx, fz).
                float yaw = (float) Math.toDegrees(Math.atan2(RoomDoors.DX[side], -RoomDoors.DZ[side]));
                return new Spawn(RoomDoors.DX[side] * 14, RoomDoors.DZ[side] * 14, false,
                        RoomDoors.DX[side] * 15, RoomDoors.DZ[side] * 15, yaw);
            }
            return null;
        }
        if (name.equals("ice fill")) {
            // Two blocks in from the doorway, at its height (13 = wall 15 stepped back in two).
            RoomDoors.Mask mask = doorsAsPasted(room, gridX, gridZ);
            if (mask != null) {
                for (int packed : mask.edges()) {
                    int side = RoomDoors.sideOf(packed);
                    return new Spawn(RoomDoors.DX[side] * 13, RoomDoors.DZ[side] * 13, false,
                            RoomDoors.DX[side] * 15, RoomDoors.DZ[side] * 15);
                }
            }
            return null;
        }
        if (name.equals("higher blaze") || name.equals("lower blaze")) {
            // One block in from the doorway (a blaze room is a shaft; its middle is the chain), at the doorway's
            // floor: a column scan from the top stood him on a ledge 5 blocks above it in a turned Higher Blaze.
            RoomDoors.Mask mask = doorsAsPasted(room, gridX, gridZ);
            if (mask != null) {
                for (int packed : mask.edges()) {
                    int side = RoomDoors.sideOf(packed);
                    return new Spawn(RoomDoors.DX[side] * 14, RoomDoors.DZ[side] * 14, name.startsWith("higher"),
                            RoomDoors.DX[side] * 15, RoomDoors.DZ[side] * 15);
                }
            }
            return new Spawn(0, 0, name.startsWith("higher"));
        }
        return null;
    }

    /** The generated floor's map, for {@link #entranceSide}; null after a single-room load. */
    private static volatile MapCode.Decoded floorPlan;

    /**
     * Which side of the 1x1 room at {@code (gridX, gridZ)} its way IN is on ({@link RoomDoors#DX} index), or -1.
     * A breadth-first walk from the Entrance with this room's own cells left out (so the way out is not reached
     * through it); the doorway reached first is the way in, an unreachable one is used only as a last resort.
     */
    private static int entranceSide(int gridX, int gridZ) {
        MapCode.Decoded plan = floorPlan;
        int g = DungeonLayout.GRID;
        if (plan == null || gridX < 0 || gridZ < 0 || gridX >= g || gridZ >= g) return -1;
        int[] cellRoom = plan.cellRoom();
        int[] cellDoor = plan.cellDoor();
        int mine = cellRoom[gridZ * g + gridX];
        if (mine < 0) return -1;
        int[] dist = new int[g * g];
        java.util.Arrays.fill(dist, Integer.MAX_VALUE);
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        for (int c = 0; c < cellRoom.length; c++) {
            int r = cellRoom[c];
            if (r >= 0 && r != mine && "Entrance".equalsIgnoreCase(plan.nameTable()[r])) {
                dist[c] = 0;
                queue.add(c);
            }
        }
        while (!queue.isEmpty()) {
            int at = queue.poll();
            int ax = at % g;
            int az = at / g;
            for (int s = 0; s < 4; s++) {
                int nx = ax + RoomDoors.DX[s];
                int nz = az + RoomDoors.DZ[s];
                if (nx < 0 || nz < 0 || nx >= g || nz >= g) continue;
                int n = nz * g + nx;
                boolean passable = cellRoom[n] >= 0 || cellDoor[n] != DungeonLayout.DOOR_NONE;
                if (!passable || cellRoom[n] == mine || dist[n] != Integer.MAX_VALUE) continue;
                dist[n] = dist[at] + 1;
                queue.add(n);
            }
        }
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        int anyDoor = -1;
        for (int s = 0; s < 4; s++) {
            int dx = gridX + RoomDoors.DX[s];
            int dz = gridZ + RoomDoors.DZ[s];
            if (dx < 0 || dz < 0 || dx >= g || dz >= g) continue;
            int door = dz * g + dx;
            if (cellDoor[door] == DungeonLayout.DOOR_NONE || cellRoom[door] == mine) continue;
            if (anyDoor < 0) {
                anyDoor = s;
            }
            if (dist[door] < bestDist) {
                bestDist = dist[door];
                best = s;
            }
        }
        return best >= 0 ? best : anyDoor;
    }

    /**
     * The landing height in one column: the first block with two of air on it and something overhead, or
     * {@code Integer.MIN_VALUE}. Upward finds the floor, downward (Higher Blaze) the top level; the covered test
     * rejects a roof.
     */
    private static int coveredStandable(ServerLevel level, int x, int z, boolean fromTop, int bottom) {
        int first = fromTop ? SimAltitude.maxWorldY() - 3 : bottom;
        int last = fromTop ? SimAltitude.minWorldY() : SimAltitude.maxWorldY() - 3;
        int step = fromTop ? -1 : 1;
        for (int y = first; fromTop ? y >= last : y <= last; y += step) {
            if (!level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).isAir()
                    && level.getBlockState(new net.minecraft.core.BlockPos(x, y + 1, z)).isAir()
                    && level.getBlockState(new net.minecraft.core.BlockPos(x, y + 2, z)).isAir()
                    && !hazardNear(level, x, y + 1, z)
                    && coveredAbove(level, x, y + 3, z)) {
                return y + 1;
            }
        }
        return Integer.MIN_VALUE;
    }

    /**
     * The nearest column to {@code (x, z)} with a covered landing, ring by ring out to 15 blocks (the tile's own
     * wall). Writes {@code {x, z, y}} into {@code out}; false when the tile has nowhere covered to stand.
     */
    private static boolean nearestCovered(ServerLevel level, int x, int z, boolean fromTop, int[] out) {
        for (int r = 1; r <= 15; r++) {
            int bestY = Integer.MIN_VALUE;
            int bestX = 0;
            int bestZ = 0;
            int bestD = Integer.MAX_VALUE;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;   // the ring only; the inside was searched at a smaller r
                    }
                    int d = dx * dx + dz * dz;
                    if (d >= bestD) continue;
                    int y = coveredStandable(level, x + dx, z + dz, fromTop, SimAltitude.minWorldY());
                    if (y != Integer.MIN_VALUE) {
                        bestY = y;
                        bestX = x + dx;
                        bestZ = z + dz;
                        bestD = d;
                    }
                }
            }
            if (bestY != Integer.MIN_VALUE) {
                out[0] = bestX;
                out[1] = bestZ;
                out[2] = bestY;
                return true;
            }
        }
        return false;
    }

    /**
     * Where to stand for a room with no landing of its own: two blocks in from a doorway, at its floor, facing in.
     * SERVER THREAD (reads the ServerLevel).
     *
     * <p>Which doorway: the way in on a generated floor ({@link #entranceSide}, 1x1 rooms), else one on the room's
     * main floor (the height most doorways share, lowest on a tie). Each floor is measured in its own opening: the
     * lowest y with standing room in all three columns and three clear blocks above. The spot is two in, then one,
     * three, four, each also one to either side, with a solid block under it and no block or fluid at feet or head.
     *
     * @return {@code {x, y, z, yaw}} or null when no doorway gives a safe spot
     */
    private static int[] doorwaySpot(ServerLevel level, RoomLibrary.Room room, int gridX, int gridZ) {
        if (room == null) return null;
        RoomDoors.Mask mask = doorsAsPasted(room, gridX, gridZ);
        if (mask == null || mask.edges().isEmpty()) return null;
        java.util.List<int[]> doors = new java.util.ArrayList<>();   // {wallX, wallZ, side, floorY}
        int[] roomCells = placedCells(room, gridX, gridZ);
        for (int[] c : RoomDoors.doorCells(mask, 0, 0)) {
            int side = c[2];
            if (roomCells != null && !contains(roomCells, (gridZ + 2 * c[1]) * DungeonLayout.GRID + gridX + 2 * c[0])) {
                // An edge of an L's missing quarter: the mask reads the capture's box, so it has doorways the room does not.
                continue;
            }
            var centre = DungeonLayout.cellCenter((gridZ + 2 * c[1]) * DungeonLayout.GRID + gridX + 2 * c[0]);
            int wx = centre.getX() + RoomDoors.DX[side] * 15;
            int wz = centre.getZ() + RoomDoors.DZ[side] * 15;
            Integer floor = openingFloor(level, wx, wz, RoomDoors.DZ[side] != 0);
            if (floor != null) {
                doors.add(new int[]{wx, wz, side, floor});
            }
        }
        if (doors.isEmpty()) return null;
        // The main floor: the height most doorways share, lowest on a tie.
        java.util.Map<Integer, Integer> count = new java.util.TreeMap<>();
        for (int[] d : doors) {
            count.merge(d[3], 1, Integer::sum);
        }
        int mainY = doors.get(0)[3];
        int most = 0;
        for (var e : count.entrySet()) {
            if (e.getValue() > most) {
                most = e.getValue();
                mainY = e.getKey();
            }
        }
        java.util.List<int[]> order = new java.util.ArrayList<>();
        int way = mask.tilesX() == 1 && mask.tilesZ() == 1 ? entranceSide(gridX, gridZ) : -1;
        for (int[] d : doors) {
            if (d[2] == way) {
                order.add(d);
            }
        }
        for (int[] d : doors) {
            if (d[3] == mainY && !order.contains(d)) {
                order.add(d);
            }
        }
        for (int[] d : doors) {
            if (!order.contains(d)) {
                order.add(d);
            }
        }
        for (int[] d : order) {
            int side = d[2];
            int inX = -RoomDoors.DX[side];
            int inZ = -RoomDoors.DZ[side];
            for (int depth : new int[]{2, 1, 3, 4}) {
                for (int w : new int[]{0, -1, 1}) {
                    int x = d[0] + inX * depth + (inZ != 0 ? w : 0);
                    int z = d[1] + inZ * depth + (inX != 0 ? w : 0);
                    if (safeAt(level, x, d[3], z)) {
                        // Facing into the room, (inX, inZ): yaw = atan2(-fx, fz), as for the trap rooms.
                        int yaw = (int) Math.round(Math.toDegrees(Math.atan2(-inX, inZ)));
                        return new int[]{x, d[3], z, yaw};
                    }
                }
            }
        }
        return null;
    }

    /**
     * The floor of the doorway at {@code (wx, wz)} (see {@link #doorwaySpot}), or null. {@link RoomDoors}' rule read
     * in the world: the lowest base in the doorway band (y 64..82 shifted by {@link SimAltitude}) where at least 11
     * of the 3x4 window are doorway (nothing to collide with, or a shut door). A gap anywhere in the wall column
     * would let a roof window win.
     */
    private static Integer openingFloor(ServerLevel level, int wx, int wz, boolean wallAlongX) {
        int off = SimAltitude.offset();
        for (int base = 64 + off; base <= 82 + off; base++) {
            int hits = 0;
            for (int w = -1; w <= 1; w++) {
                for (int k = 0; k < 4; k++) {
                    int x = wallAlongX ? wx + w : wx;
                    int z = wallAlongX ? wz : wz + w;
                    if (doorwayBlock(level, x, base + k, z)) {
                        hits++;
                    }
                }
            }
            if (hits >= 11) return base;
        }
        return null;
    }

    private static boolean doorwayBlock(ServerLevel level, int x, int y, int z) {
        var p = new net.minecraft.core.BlockPos(x, y, z);
        var state = level.getBlockState(p);
        if (state.getCollisionShape(level, p).isEmpty()) return true;
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return id.equals("coal_block") || id.equals("red_terracotta") || id.equals("infested_chiseled_stone_bricks");
    }

    private static boolean solidAt(ServerLevel level, int x, int y, int z) {
        var p = new net.minecraft.core.BlockPos(x, y, z);
        return !level.getBlockState(p).getCollisionShape(level, p).isEmpty();
    }

    /** Solid under the feet, no block or fluid at feet or head, and no hazard near. */
    private static boolean safeAt(ServerLevel level, int x, int y, int z) {
        var feet = new net.minecraft.core.BlockPos(x, y, z);
        var head = feet.above();
        return solidAt(level, x, y - 1, z)
                && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                && level.getBlockState(feet).getFluidState().isEmpty()
                && level.getBlockState(head).getCollisionShape(level, head).isEmpty()
                && level.getBlockState(head).getFluidState().isEmpty()
                && !hazardNear(level, x, y, z);
    }

    /**
     * Whether standing with feet at {@code (x, y, z)} puts him in or on something that hurts: a fluid at head or
     * feet, or a hazard block at the head, feet, the block stood on or the two under that. (Lava is not air, so
     * the landing scan would otherwise treat a lava pool as a floor.)
     */
    private static boolean hazardNear(ServerLevel level, int x, int y, int z) {
        for (int dy = 1; dy >= -3; dy--) {
            var p = new net.minecraft.core.BlockPos(x, y + dy, z);
            var state = level.getBlockState(p);
            if (dy >= 0 && !state.getFluidState().isEmpty()) {
                return true;   // water under a floor is harmless
            }
            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            if (HAZARDS.contains(id)) return true;
        }
        return false;
    }

    /** Blocks nobody should be dropped in, on or just above, by id ({@code lava} is the lava block, still or flowing). */
    private static final java.util.Set<String> HAZARDS = java.util.Set.of(
            "lava", "fire", "soul_fire", "magma_block", "cactus", "powder_snow", "campfire", "soul_campfire",
            "sweet_berry_bush", "wither_rose", "pointed_dripstone");

    /** Whether anything solid stands anywhere above {@code fromY} in this column - a ceiling, not sky. */
    private static boolean coveredAbove(ServerLevel level, int x, int fromY, int z) {
        for (int y = fromY; y <= SimAltitude.maxWorldY(); y++) {
            if (!level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).isAir()) {
                return true;
            }
        }
        return false;
    }

    static void snapPlayerTo(Minecraft client, ServerLevel level, int gridX, int gridZ,
                             RoomLibrary.Room room) {
        // One read: the render thread nulls client.player when the world goes away.
        var player = client.player;
        snapPlayerTo(player == null ? null : player.getUUID(), level, gridX, gridZ, room, null, null, true);
    }

    /**
     * SERVER THREAD ONLY: the landing scan reads the ServerLevel and a read in an unloaded chunk loads it (from the
     * render thread it deadlocked the lockstep client, see {@link SimTeleportCommands}).
     */
    static void snapPlayerTo(java.util.UUID uuid, ServerLevel level, int gridX, int gridZ,
                             RoomLibrary.Room room) {
        snapPlayerTo(uuid, level, gridX, gridZ, room, null, null);
    }

    /**
     * As above, with a facing to stand him at ({@code face}: yaw, pitch; null for the room's own rule) and a callback
     * told the yaw and pitch the teleport actually used, on the server thread once it has run.
     */
    static void snapPlayerTo(java.util.UUID uuid, ServerLevel level, int gridX, int gridZ,
                             RoomLibrary.Room room, float[] face, java.util.function.Consumer<float[]> landed) {
        snapPlayerTo(uuid, level, gridX, gridZ, room, face, landed, false);
    }

    /**
     * As above; {@code party} true for a build's landing (floor, room, reset), which takes every other player on the
     * sim's server to the same spot. A personal teleport (/goto, a guest's request) passes false.
     */
    static void snapPlayerTo(java.util.UUID uuid, ServerLevel level, int gridX, int gridZ, RoomLibrary.Room room,
                             float[] face, java.util.function.Consumer<float[]> landed, boolean party) {
        var origin = DungeonLayout.cellCenter(gridZ * DungeonLayout.GRID + gridX);
        // An L whose missing quarter is its anchor tile (Lava Ravine): scan from a tile the room does have.
        int[] roomCells = placedCells(room, gridX, gridZ);
        int anchorCell = gridZ * DungeonLayout.GRID + gridX;
        if (roomCells != null && roomCells.length > 0 && !contains(roomCells, anchorCell)) {
            origin = DungeonLayout.cellCenter(roomCells[0]);
        }
        Spawn spawn = spawnFor(room, gridX, gridZ);
        int x = origin.getX() + (spawn == null ? 0 : spawn.dx());
        int z = origin.getZ() + (spawn == null ? 0 : spawn.dz());
        boolean fromTop = spawn != null && spawn.fromTop();
        Integer doorLevel = null;
        boolean doorFallback = false;
        if (spawn != null && spawn.atDoorLevel()) {
            int wx = origin.getX() + spawn.doorDx();
            int wz = origin.getZ() + spawn.doorDz();
            // The doorway band by openingFloor, not the first air gap up the wall column (that found a sealed
            // cavity 47 blocks under New Trap). If the side has none, or the spot is unsafe, doorwaySpot decides.
            doorLevel = openingFloor(level, wx, wz, spawn.doorDz() != 0);
            if (doorLevel == null || !safeAt(level, x, doorLevel, z)) {
                LOGGER.info("[SimPhase] {}: doorway at {},{} gives floor {}, spot {},{} not usable - trying its doorways",
                        room.name, wx, wz, doorLevel, x, z);
                doorLevel = null;
                doorFallback = true;
            }
        }
        // Scan upward from the bottom (from the top it finds the roof). "Not found" is the flag below, never a
        // negative y: a bottom-aligned floor occupies y -63..17, so every valid landing can be negative.
        int landing = 0;
        boolean found = false;
        if (doorLevel != null) {
            landing = doorLevel;
            found = true;
        } else {
            // Both scan directions need cover overhead (coming down finds the roof; Museum's tile centers are solid
            // pillars, so coming up found the roof too); a column with none gives way to the nearest covered one.
            // With no room given (a floor's start) the scan begins at the doorway band: an Entrance can have a
            // cavity under its floor.
            int y0 = room == null ? coveredStandable(level, x, z, false, SimAltitude.toWorld(63)) : Integer.MIN_VALUE;
            if (y0 == Integer.MIN_VALUE) {
                y0 = coveredStandable(level, x, z, fromTop, SimAltitude.minWorldY());
            }
            if (y0 != Integer.MIN_VALUE) {
                landing = y0;
                found = true;
            } else {
                int[] near = new int[3];
                if (nearestCovered(level, x, z, fromTop, near)) {
                    x = near[0];
                    z = near[1];
                    landing = near[2];
                    found = true;
                }
            }
        }
        if (!found && !fromTop) {
            // No covered spot in the tile (captured without its roof): the first standable block up the center column.
            for (int yy = SimAltitude.minWorldY(); yy <= SimAltitude.maxWorldY() - 3; yy++) {
                if (!level.getBlockState(new net.minecraft.core.BlockPos(x, yy, z)).isAir()
                        && level.getBlockState(new net.minecraft.core.BlockPos(x, yy + 1, z)).isAir()
                        && level.getBlockState(new net.minecraft.core.BlockPos(x, yy + 2, z)).isAir()
                        && !hazardNear(level, x, yy + 1, z)) {
                    landing = yy + 1;
                    found = true;
                    break;
                }
            }
        }
        if (!found) {
            // Nothing to stand on: above it rather than inside the floor.
            landing = SimAltitude.maxWorldY();
        }
        Float doorYaw = null;
        if (spawn == null || doorFallback) {
            // The room's main floor, by a doorway: the center-column scan can land in a pit or basement. Only for
            // rooms with no rule of their own (spawnFor handles the others).
            int[] door = doorwaySpot(level, room, gridX, gridZ);
            if (door != null) {
                x = door[0];
                landing = door[1];
                z = door[2];
                doorYaw = (float) door[3];
            } else if (doorFallback) {
                LOGGER.info("[SimPhase] {}: none of its doorways gives a spot - landing at {} {} {}", room.name, x, landing, z);
            }
        }
        // Never into a block: a landing that is not a clear standing spot gives way to the nearest one.
        double[] spot = SimArrival.clear(level, x + 0.5, landing, z + 0.5);
        final int y = (int) spot[1];
        final int fx = (int) Math.floor(spot[0]);
        final int fz = (int) Math.floor(spot[2]);
        // Held now: the loading screen can come down (client.execute) before the teleport task below runs.
        if (uuid != null) {
            SimArrival.expect(uuid, new double[]{fx + 0.5, y, fz + 0.5});
        }
        final Float faceYaw = face != null ? Float.valueOf(face[0])
                : doorYaw != null ? doorYaw : spawn == null ? null : spawn.yaw();
        final Float facePitch = face != null ? Float.valueOf(Math.max(-90f, Math.min(90f, face[1]))) : null;
        // Also where death sends him back, so start and return cannot drift apart.
        SimSurvival.setHome(new net.minecraft.core.BlockPos(fx, y, fz));
        if (uuid == null) return;
        level.getServer().execute(() -> {
            ServerPlayer sp = level.getServer().getPlayerList().getPlayer(uuid);
            if (sp != null) {
                // A room that names a facing is turned the shortest way (yaw stays a running value); others keep his yaw.
                float yaw = sp.getYRot();
                if (faceYaw != null) {
                    float delta = ((faceYaw - yaw) % 360f + 540f) % 360f - 180f;
                    yaw += delta;
                }
                float pitch = facePitch != null ? facePitch : sp.getXRot();
                SimArrival.teleport(sp, level, fx + 0.5, y, fz + 0.5, java.util.Set.of(), yaw, pitch);
                if (landed != null) {
                    landed.accept(new float[]{yaw, pitch});
                }
            }
            if (!party) return;
            SimTeammates.reset(); // re-placed round him where he lands
            // Every other player (co-op guests) lands on the same spot, facing as he does.
            for (ServerPlayer other : java.util.List.copyOf(level.getServer().getPlayerList().getPlayers())) {
                if (other.getUUID().equals(uuid)) continue;
                float oy = other.getYRot();
                if (faceYaw != null) oy += ((faceYaw - oy) % 360f + 540f) % 360f - 180f;
                SimArrival.teleport(other, level, fx + 0.5, y, fz + 0.5, java.util.Set.of(), oy,
                        facePitch != null ? facePitch : other.getXRot());
                partyLandings++;
            }
        });
    }

    /**
     * Puts a stone wall behind the green room's (the Entrance) open faces: its capture is complete, but what lies
     * behind the back wall and window bays on Hypixel is outside the 31x31 tile, so in the sim they open on the
     * void. Same rule as {@code SimBuildQueue.submitSeal} (stone instead of diamond, Entrance only): air in the
     * room's outermost layer is filled, the inside is left alone. Runs BEFORE the doorways are carved so the one
     * real door is reopened afterward.
     */
    private static void closeGreenRoomShell(ServerLevel level) {
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            if (!"Entrance".equalsIgnoreCase(placed.name())) continue;
            RoomLibrary.Room room = RoomLibrary.get(placed.name());
            if (room == null) continue;
            net.minecraft.core.BlockPos origin = DungeonLayout.cellCenter(
                    placed.gridZ() * DungeonLayout.GRID + placed.gridX());
            int worldX0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
            int worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
            // The room's own outermost layer, which is inside the capture's margin ring.
            int lo = room.margin;
            int hiX = room.sizeX - 1 - room.margin;
            int hiZ = room.sizeZ - 1 - room.margin;
            net.minecraft.world.level.block.state.BlockState stone =
                    net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
            // Same flags as RoomPlacer: clients see it, no neighbor-update cascade over thousands of blocks.
            int flags = net.minecraft.world.level.block.Block.UPDATE_CLIENTS
                    | net.minecraft.world.level.block.Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
            int filled = 0;
            for (int ly = room.minY; ly <= room.maxY; ly++) {
                int wy = SimAltitude.toWorld(ly);
                for (int lx = lo; lx <= hiX; lx++) {
                    for (int lz = lo; lz <= hiZ; lz++) {
                        if (lx != lo && lx != hiX && lz != lo && lz != hiZ) {
                            continue;   // interior - the room itself
                        }
                        net.minecraft.core.BlockPos pos =
                                new net.minecraft.core.BlockPos(worldX0 + lx, wy, worldZ0 + lz);
                        if (level.getBlockState(pos).isAir()) {
                            level.setBlock(pos, stone, flags);
                            filled++;
                        }
                    }
                }
            }
            LOGGER.info("Sim green room: {} block(s) of stone put behind the Entrance's open faces", filled);
        }
    }

    /** The room name at a grid cell, or "(none)", for a log line that has to name both sides of a door. */
    private static String roomNameAtCell(MapCode.Decoded decoded, int gx, int gz) {
        if (gx < 0 || gz < 0 || gx >= DungeonLayout.GRID || gz >= DungeonLayout.GRID) return "(off the grid)";
        int nameIndex = decoded.cellRoom()[gz * DungeonLayout.GRID + gx];
        return nameIndex < 0 ? "(none)" : decoded.nameTable()[nameIndex];
    }

    /**
     * Every cell reachable from {@code start} that carries the same room, marking them handled. Touching matters
     * (two copies of a room are two placements); orthogonal only.
     */
    private static java.util.List<Integer> floodFill(int[] cellRoom, boolean[] handled, int start, int nameIndex) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        java.util.Deque<Integer> queue = new java.util.ArrayDeque<>();
        queue.add(start);
        handled[start] = true;
        while (!queue.isEmpty()) {
            int at = queue.poll();
            out.add(at);
            int gx = at % DungeonLayout.GRID;
            int gz = at / DungeonLayout.GRID;
            for (int[] step : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = gx + step[0];
                int nz = gz + step[1];
                if (nx < 0 || nz < 0 || nx >= DungeonLayout.GRID || nz >= DungeonLayout.GRID) continue;
                int n = nz * DungeonLayout.GRID + nx;
                if (!handled[n] && cellRoom[n] == nameIndex) {
                    handled[n] = true;
                    queue.add(n);
                }
            }
        }
        return out;
    }

    /**
     * Removes dropped items and XP orbs from the sim world (clearing blocks leaves entities, and item secrets are
     * dropped items, so they would pile up). Only ever inside the sim.
     */
    private static void clearFloorDrops(ServerLevel level) {
        // A failure to tidy up must never stop the floor being built.
        try {
            int cleared = discardAll(level, entity -> entity instanceof net.minecraft.world.entity.item.ItemEntity
                    || entity instanceof net.minecraft.world.entity.ExperienceOrb);
            if (cleared > 0) {
                LOGGER.info("Cleared {} floor drop(s) before building", cleared);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Could not clear the sim's floor drops: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * Discards every entity {@code doomed} accepts; returns how many. Collect first, discard second: discard()
     * invalidates the level's fastutil iterator, which throws ArrayIndexOutOfBoundsException (not a CME) and
     * killed the build task.
     */
    private static int discardAll(ServerLevel level,
                                  java.util.function.Predicate<net.minecraft.world.entity.Entity> doomed) {
        java.util.List<net.minecraft.world.entity.Entity> found = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
            if (doomed.test(entity)) {
                found.add(entity);
            }
        }
        for (net.minecraft.world.entity.Entity entity : found) {
            entity.discard();
        }
        return found.size();
    }

    /** Other players a build's landing moved with him, for tests. */
    private static volatile int partyLandings;

    public static int partyLandingsForTest() { return partyLandings; }

    /** Where the player waits during a build: far enough that no build chunk is in render distance, so none is sent half-written. */
    private static final net.minecraft.core.BlockPos HOLDING_AREA =
            new net.minecraft.core.BlockPos(8000, 200, 8000);

    /**
     * Moves every player to the holding area for the duration of a build, on a barrier (the world is void and
     * he would fall back through the region being built).
     */
    public static void holdPlayer(Minecraft client, ServerLevel level) {
        // Every player, not only his: a co-op guest left in the rebuilt region would be inside the walls.
        level.getServer().execute(() -> {
            var players = java.util.List.copyOf(level.getServer().getPlayerList().getPlayers());
            if (players.isEmpty()) return;
            level.setBlockAndUpdate(HOLDING_AREA.below(),
                    net.minecraft.world.level.block.Blocks.BARRIER.defaultBlockState());
            for (ServerPlayer sp : players) {
                SimArrival.teleport(sp, level, HOLDING_AREA.getX() + 0.5, HOLDING_AREA.getY(), HOLDING_AREA.getZ() + 0.5,
                        java.util.Set.of(), sp.getYRot(), sp.getXRot());
            }
        });
    }

    /**
     * The door out of the green room on the map just built, in world coordinates, so {@code /start} knows which
     * door to drop.
     */
    private static net.minecraft.core.BlockPos entranceDoorPos;

    /** Where the run's first door is, or null when the map has none. */
    public static net.minecraft.core.BlockPos entranceDoor() { return entranceDoorPos; }

    /**
     * Removes every mob and armor stand left in the sim world (a single-room build never goes through
     * {@code SimWorld.resetPerMapState}, so they would accumulate). The player is not a {@code Mob}.
     */
    private static void clearFloorMobs(ServerLevel level) {
        try {
            discardAll(level, entity -> entity instanceof net.minecraft.world.entity.Mob
                    || entity instanceof net.minecraft.world.entity.decoration.ArmorStand);
            SimMobs.forget();
        } catch (RuntimeException e) {
            // A failure to tidy up must never stop the floor being built.
            LOGGER.warn("Could not clear the sim's mobs: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * Walls up every seam a player could leave the floor through: each tile edge that faces no room, and each edge
     * between two different rooms except the three columns of a real door.
     *
     * <p>A capture's outermost column is the seam it shares with the next cell and is AIR at walking height, so two
     * pasted rooms leave a one-wide open slot along their shared edge (and a carved door's floor lays ground across
     * it). The doorway seal only closes doorways the masks know; this closes the seam itself.
     *
     * <p>Filled only where the seam is open (no collision, no block entity), from the lowest to the highest block of
     * the column(s) just inside it (never a fin above a roof), with the inside block where it is a full block, else
     * stone bricks. Edges between two tiles of one room are left alone.
     *
     * @return how many blocks were placed
     */
    static int sealOuterEdges(ServerLevel level, MapCode.Decoded decoded, java.util.Map<Integer, Integer> doorFloors) {
        int grid = DungeonLayout.GRID;
        int half = 16;
        int minY = Math.max(level.getMinY(), SimAltitude.minWorldY());
        int maxY = Math.min(level.getMaxY(), SimAltitude.maxWorldY());
        int placed = 0;
        // Each tile edge once: +X and +Z from every tile, and -X / -Z only where the tile is on the low edge of the
        // grid or faces an empty cell (a neighbor room would own that edge as its own +X / +Z).
        int[][] sides = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        for (int gz = 0; gz < grid; gz += 2) {
            for (int gx = 0; gx < grid; gx += 2) {
                int here = decoded.cellRoom()[gz * grid + gx];
                for (int[] side : sides) {
                    int nx = gx + 2 * side[0];
                    int nz = gz + 2 * side[1];
                    boolean nIn = nx >= 0 && nz >= 0 && nx < grid && nz < grid;
                    int there = nIn ? decoded.cellRoom()[nz * grid + nx] : -1;
                    if (here < 0 && there < 0) {
                        continue;                       // nothing on either side
                    }
                    if (here < 0) {
                        continue;                       // the room side does it, facing this empty cell
                    }
                    if (there >= 0 && (side[0] < 0 || side[1] < 0)) {
                        continue;                       // between two rooms: done once, from the lower tile
                    }
                    if (there == here) {
                        continue;                       // inside one room
                    }
                    int connector = (gz + side[1]) * grid + (gx + side[0]);
                    boolean door = there >= 0 && decoded.cellDoor()[connector] != DungeonLayout.DOOR_NONE;
                    var centre = DungeonLayout.cellCenter(gx, gz);
                    Integer doorFloor = door ? doorFloors.get(connector) : null;
                    for (int t = -half; t <= half; t++) {
                        int sx = side[0] != 0 ? centre.getX() + side[0] * half : centre.getX() + t;
                        int sz = side[1] != 0 ? centre.getZ() + side[1] * half : centre.getZ() + t;
                        // A door's three columns are walled too, all but the opening the carve cut.
                        int skipFrom = Integer.MAX_VALUE;
                        int skipTo = Integer.MIN_VALUE;
                        int fillTop = Integer.MAX_VALUE;
                        if (door && Math.abs(t) <= 1) {
                            if (doorFloor == null) {
                                continue;               // no carve recorded: leave the door alone
                            }
                            skipFrom = doorFloor;
                            skipTo = doorFloor + 3;
                            if (t == 0) {
                                // The middle column keeps Hypixel's roof as its top block: door scanners (Wither Doors,
                                // Door Helpers, the map scan) find a door cell by that top block being y 73/74/81/82.
                                // A column with nothing over its opening gets the y 73 roof and stops there.
                                fillTop = Math.max(ownTopAbove(level, sx, sz, doorFloor + 4, maxY), doorFloor + 4);
                            }
                        }
                        placed += fillSeamColumn(level, sx, sz, side[0], side[1], there >= 0, minY, maxY,
                                skipFrom, skipTo, fillTop);
                    }
                }
            }
        }
        return placed;
    }

    /** The highest non-air block of column ({@code x}, {@code z}) from {@code from} up, or {@code from - 1} if none. */
    private static int ownTopAbove(ServerLevel level, int x, int z, int from, int maxY) {
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int y = maxY; y >= from; y--) {
            if (!level.getBlockState(p.set(x, y, z)).isAir()) return y;
        }
        return from - 1;
    }

    /** One seam column: open blocks filled between the lowest and highest block of the column(s) beside it, never
     *  above {@code fillTop}. */
    private static int fillSeamColumn(ServerLevel level, int sx, int sz, int dx, int dz, boolean bothSides,
                                      int minY, int maxY, int skipFrom, int skipTo, int fillTop) {
        int ix = sx - dx;
        int iz = sz - dz;
        int ox = sx + dx;
        int oz = sz + dz;
        net.minecraft.core.BlockPos.MutableBlockPos in = new net.minecraft.core.BlockPos.MutableBlockPos();
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        for (int y = minY; y <= maxY; y++) {
            if (!level.getBlockState(in.set(ix, y, iz)).isAir()
                    || (bothSides && !level.getBlockState(in.set(ox, y, oz)).isAir())) {
                lo = Math.min(lo, y);
                hi = y;
            }
        }
        if (lo > hi) return 0;
        int placed = 0;
        for (int y = lo; y <= Math.min(hi, fillTop); y++) {
            if (y >= skipFrom && y <= skipTo) {
                continue;                               // a real door's opening
            }
            net.minecraft.core.BlockPos seam = new net.minecraft.core.BlockPos(sx, y, sz);
            var state = level.getBlockState(seam);
            if (!state.getCollisionShape(level, seam).isEmpty() || state.hasBlockEntity()) continue;
            var inner = level.getBlockState(in.set(ix, y, iz));
            var wall = inner.isCollisionShapeFullBlock(level, in) && !inner.hasBlockEntity()
                    ? inner : net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState();
            level.setBlock(seam, wall, 2);
            placed++;
        }
        if (placed > 0) {
            SimBuildQueue.touched(sx, sz);
        }
        return placed;
    }

    /** The top-left room cell of the placement a cell belongs to (a doorway belongs to one cell of a 2x2). */
    private static int[] anchorOf(int[] cellRoom, int cell, int nameIndex) {
        int[] corner = cornerOf(floodFill(cellRoom, new boolean[cellRoom.length], cell, nameIndex));
        return new int[]{corner[0] / 2, corner[1] / 2};
    }

    /** The top-left cell {x, z} of the box round these cells: not one of them when an L's missing quarter is there. */
    private static int[] cornerOf(java.util.List<Integer> cells) {
        int x = DungeonLayout.GRID;
        int z = DungeonLayout.GRID;
        for (int c : cells) {
            x = Math.min(x, c % DungeonLayout.GRID);
            z = Math.min(z, c / DungeonLayout.GRID);
        }
        return new int[]{x, z};
    }

    /** World {minX, minZ, maxX, maxZ} of an L's missing quarter, outer edge to the seam: the seam row and column are the
     *  L's wall. */
    private static int[] notchBox(RoomLibrary.Room room, int gx, int gz, int[] missing) {
        var origin = DungeonLayout.cellCenter(gz * DungeonLayout.GRID + gx);
        int x0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
        int z0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
        int inner = room.margin + RoomLibrary.TILE + 1;
        return new int[]{missing[0] == 0 ? x0 : x0 + inner, missing[1] == 0 ? z0 : z0 + inner,
                missing[0] == 0 ? x0 + inner - 2 : x0 + room.sizeX - 1, missing[1] == 0 ? z0 + inner - 2 : z0 + room.sizeZ - 1};
    }

    private static void wipeWholeGrid(ServerLevel level) {
        clearFloorDrops(level);
        clearFloorMobs(level);
        // Before the clear, so a drop that vanishes with the old floor is not counted as picked up.
        SimSecretItems.reset();
        SimSecrets.PLACED_CHESTS.clear();
        SimSecrets.resetAudit();
        SimPrince.reset();
        // Cooldowns, pending class and item effects and the blood camp belong to the old floor, same code or not.
        SimMasks.reset();
        SimAbilities.reset();
        SimClassAbilities.reset();
        SimBloodCamp.reset(level);
        // Out of the way before any block is written.
        holdPlayer(Minecraft.getInstance(), level);
        // Clear only what the last build wrote (a whole-grid sweep is four million reads that load chunks); the
        // full sweep is the fallback for the first build after a restart.
        int[] known = SimBuildQueue.touchedBounds();
        SimBuildQueue.forgetTouched();
        if (known != null) {
            SimBuildQueue.submitClear(level, known[0], known[1], known[2], known[3]);
            return;
        }
        int[] grid = gridBox();
        SimBuildQueue.submitClear(level, grid[0], grid[1], grid[2], grid[3]);
    }

    /**
     * Server thread, a build just finished, before the landing. The queue wrote the sections directly, so no client
     * was told, and Keep Chunks Loaded cancelled the forgets of chunks untracked while he waited at the holding area,
     * leaving his client on the OLD floor. So his client is sent a forget for every grid chunk (let through by
     * {@code ChunkCacheManager.expectForgets}), and a chunk a player is still tracked for is queued again behind it.
     * All on the connection so it stays in order: a drop queued on the client thread raced the fresh sends.
     */
    private static void refreshGridOnClients(Minecraft client, ServerLevel level) {
        int[] g = gridBox();
        var map = level.getChunkSource().chunkMap;
        var self = client.player == null ? null : client.player.getUUID();
        it.unimi.dsi.fastutil.longs.LongArrayList grid = new it.unimi.dsi.fastutil.longs.LongArrayList();
        for (int cx = g[0] >> 4; cx <= g[2] >> 4; cx++) {
            for (int cz = g[1] >> 4; cz <= g[3] >> 4; cz++) {
                grid.add(net.minecraft.world.level.ChunkPos.pack(cx, cz));
            }
        }
        com.killer560.hub.chunkcache.ChunkCacheManager.expectForgets(grid.toLongArray());
        for (ServerPlayer sp : level.players()) {
            boolean host = sp.getUUID().equals(self);
            for (long p : grid) {
                var pos = net.minecraft.world.level.ChunkPos.unpack(p);
                if (host) {
                    sp.connection.send(new net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket(pos));
                }
                var chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
                if (chunk != null && map.isChunkTracked(sp, pos.x(), pos.z())) {
                    sp.connection.chunkSender.markChunkPendingToSend(chunk);
                }
            }
        }
    }

    /** The whole dungeon grid with a tile to spare, as {minX, minZ, maxX, maxZ} block coordinates. */
    private static int[] gridBox() {
        var gridMin = DungeonLayout.cellCenter(0);
        var gridMax = DungeonLayout.cellCenter(DungeonLayout.GRID * DungeonLayout.GRID - 1);
        return new int[]{Math.min(gridMin.getX(), gridMax.getX()) - RoomLibrary.TILE,
                Math.min(gridMin.getZ(), gridMax.getZ()) - RoomLibrary.TILE,
                Math.max(gridMin.getX(), gridMax.getX()) + RoomLibrary.TILE,
                Math.max(gridMin.getZ(), gridMax.getZ()) + RoomLibrary.TILE};
    }

    /**
     * Finds a room's chests for the mimic from the captured palette, not the world: this runs while the pastes are
     * only queued (the world holds nothing yet), and world reads would cost ~1.8 million block reads a floor.
     */
    private static void collectChests(ServerLevel level, int gridX, int gridZ, RoomLibrary.Room room,
                                      int rotation) {
        java.util.Set<Integer> chestIds = new java.util.HashSet<>();
        for (int i = 0; i < room.palette.size(); i++) {
            String entry = room.palette.get(i);
            if (entry != null && entry.startsWith("minecraft:chest")) {
                chestIds.add(i);
            }
        }
        if (chestIds.isEmpty()) return;
        // The paste's own transform (margin and rotation), shared with RoomPlacer via rotateLocal.
        var origin = DungeonLayout.cellCenter(gridZ * DungeonLayout.GRID + gridX);
        int x0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
        int z0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
        for (int x = 0; x < room.sizeX; x++) {
            for (int z = 0; z < room.sizeZ; z++) {
                int[] local = RoomPlacer.rotateLocal(x, z, room.sizeX, room.sizeZ, rotation);
                // The room's own band: the global constants index a trimmed capture out of bounds.
                for (int y = room.minY; y <= room.maxY; y++) {
                    if (chestIds.contains((int) room.at(x, y, z))) {
                        SimMimic.addCandidate(new net.minecraft.core.BlockPos(
                                x0 + local[0], SimAltitude.toWorld(y), z0 + local[1]));
                    }
                }
            }
        }
    }

    /** Builds one room in the middle of the grid, for drilling it. Captured starred mobs are deliberately not spawned (positions are unrotated armor-stand spots). */
    public static void buildSingleRoom(Minecraft client, String roomName) { buildSingleRoom(client, roomName, false); }

    /**
     * Test aid: the quarter turn a lone one-tile room is pasted at (0, 90, 180 or 270); the menu always uses 0.
     * Bigger rooms always paste at 0 (their cells and an L's missing quarter assume it).
     */
    private static volatile int singleRoomRotation = 0;

    public static void setSingleRoomRotationForTest(int rotation) { singleRoomRotation = Math.floorMod(rotation, 360) / 90 * 90; }

    /**
     * {@link #buildSingleRoom(Minecraft, String)}, saying whether All Rooms asked for it ({@code fromCycle}); any
     * other single-room load ends the cycle ({@link SimRoomCycle#isActive}).
     */
    static void buildSingleRoom(Minecraft client, String roomName, boolean fromCycle) {
        buildSingleRoom(client, roomName, fromCycle, null, null);
    }

    /**
     * The room standing on its own right now, as loaded: what {@code /reset} rebuilds. Null after a floor build or
     * the flat test room. {@link #soloFacing} is the yaw and pitch the load stood him at.
     */
    record SoloLoad(String name, int rotation, boolean fromCycle) {
    }

    private static volatile SoloLoad soloLoad;
    private static volatile float[] soloFacing;
    /** The load's mimic chest, so a reset does not roll a different one. */
    private static volatile net.minecraft.core.BlockPos soloMimic;

    /** The solo room {@code /reset} would rebuild, or null when what stands is not one. */
    static SoloLoad soloLoad() {
        SoloLoad solo = soloLoad;
        String standing = SimRoomRoutes.currentSoloRoom();
        return solo != null && solo.name().equals(standing) ? solo : null;
    }

    /**
     * {@code /reset}: reloads the solo room through {@link SimWorld#open}'s in-world shortcut (drops the per-map
     * state, then this class's own single-room build at the original rotation). The map publish bumps the live map's
     * reset generation, which every client feature's per-run memory keys on, as for a fresh load; only the facing
     * is new (the first load's yaw and pitch). Render thread.
     */
    static void resetSingleRoom(Minecraft client) {
        if (!SimState.canAct(client)) return;
        SoloLoad solo = soloLoad();
        if (SimState.isGeneratedFloor() || solo == null) {
            ModChat.send("Sim", ModChat.text("/reset is for solo rooms"),
                    ModChat.dim(" - load one with Load a Room. A whole floor is not reset."));
            return;
        }
        if (SimBuildQueue.isBusy() || SimWorld.isBuilding()) {
            ModChat.send("Sim", ModChat.text("Still building the room - try again in a moment."));
            return;
        }
        // All Rooms keeps going after a reset of one of its rooms; a room loaded by itself stays by itself.
        boolean fromCycle = solo.fromCycle() && SimRoomCycle.isActive();
        float[] face = soloFacing;
        int rotation = solo.rotation();
        LOGGER.info("[SimReset] resetting {} (rotation {}, facing {})", solo.name(), rotation,
                face == null ? "unrecorded" : face[0] + "/" + face[1]);
        SimWorld.open(client, "", c -> buildSingleRoom(c, solo.name(), fromCycle, rotation, face),
                "Resetting " + solo.name());
    }

    /**
     * @param resetRotation the rotation to paste at, for a reset; null for a load, which takes the test rotation
     * @param resetFace     yaw and pitch to stand him at, for a reset; null keeps the load's own facing rule
     */
    private static void buildSingleRoom(Minecraft client, String roomName, boolean fromCycle, Integer resetRotation,
                                        float[] resetFace) {
        boolean reset = resetRotation != null;
        SimState.setGeneratedFloor(false);
        floorPlan = null;   // no doors on the map; spawnFor falls back to its measured doorway
        RoomLibrary.Room room = RoomLibrary.get(roomName);
        if (room == null) {
            ModChat.send("Sim", ModChat.text("No captured room called " + roomName));
            return;
        }
        var server = client.getSingleplayerServer();
        if (server == null) {
            // Reached from the main menu: queue the build for when the world exists.
            SimWorld.open(client, "", c -> buildSingleRoom(c, roomName, fromCycle, resetRotation, resetFace),
                    "Loading " + roomName);
            return;
        }
        SimRoomCycle.noteSingleRoomLoad(fromCycle);
        // From inside the sim (room list, room cycle) nothing else puts the loading screen up.
        if (!SimWorld.isBuilding()) {
            SimWorld.showLoading(client, "Loading " + roomName);
        }
        SimRoomDrills.noteLoad(room.name);
        final int rotation = reset ? resetRotation
                : tilesOf(room.sizeX) == 1 && tilesOf(room.sizeZ) == 1 ? singleRoomRotation : 0;
        soloLoad = new SoloLoad(room.name, rotation, fromCycle);
        if (!reset) {
            soloFacing = null;   // recorded afresh by this load's spawn teleport
        }
        // An even cell: GRID/2 is odd and rooms live on even cells, so the grid-keyed features would be half a tile off.
        int centre = (DungeonLayout.GRID / 2) & ~1;
        // This room's own map code, or SimState.roomNameAt answers from the previous floor (or nothing).
        SimState.replaceMapCode(singleRoomCode(room, centre, rotation));
        SimWorld.buildProgress("Placing " + roomName);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            // Everything goes through the queue (a 700k-block loop here froze the game); its completion callback
            // takes the loading screen down.
            var origin = DungeonLayout.cellCenter(centre * DungeonLayout.GRID + centre);
            // The whole grid is wiped, not a margin round the room. Altitude plan() before anything is queued: the
            // paste reads the offset live.
            SimMimic.reset();
            SimDoors.clear();
            SimBuilder.clearEntranceDoor();
            SimRoomPuzzles.forgetFloor(); // else a puzzle solved on the last floor acts on the one being built
            // Breaker blocks waiting to regrow belong to the wiped room (as in SimWorld.resetPerMapState), or a restore
            // fires into the next build.
            SimBreakerState.reset();
            SimRoomIndex.clear();
            // The map's cells (publishSingleRoomMap), so an L's left-out quarter is outside the room for every lookup.
            SimRoomIndex.add(room, centre, centre, rotation, cellsOf(singleRoomCells(room, centre, rotation)));
            SimAltitude.plan(level, new String[]{room.name});
            wipeWholeGrid(level);
            SimBuildQueue.submit(level, room, centre, centre, rotation, null);
            // An L's fourth quarter is not the room: its capture holds whatever stood beside it (a piece of another
            // room). Cleared after the paste, outer edge to the seam; the seam row and column are the L's wall, kept.
            int[] missing = RoomLShape.missingTilePasted(room, rotation);
            int[] skip = null;
            if (missing != null) {
                skip = notchBox(room, centre, centre, missing);
                SimBuildQueue.submitClearAfter(level, skip[0], skip[1], skip[2], skip[3]);
            }
            // After the paste (the ring it inspects is the room's real wall). The room's real bounds, same corner as
            // the paste: not centered on the origin for anything bigger than one tile.
            int sealX0 = origin.getX() - RoomLibrary.TILE / 2 - RoomLibrary.WALL_MARGIN;
            int sealZ0 = origin.getZ() - RoomLibrary.TILE / 2 - RoomLibrary.WALL_MARGIN;
            // Not across an L's cleared quarter: a diamond wall there would stand in the void round nothing.
            SimBuildQueue.submitSeal(level, sealX0, sealZ0,
                    sealX0 + pastedSizeX(room, rotation) - 1, sealZ0 + pastedSizeZ(room, rotation) - 1, skip);
            SimBuildQueue.whenDone(() -> {
                // After the geometry, never before: a chest placed first would be overwritten by the paste.
                int secrets = SimSecrets.place(level, room, centre, centre, rotation);
                // Arm the puzzles as the floor path does: the solvers and autos read the puzzle's own state.
                SimRoomPuzzles.armFloor(level);
                SimRoomLevers.armFloor(level);
                SimCrushers.armFloor(level);
                SimRedstoneKey.armFloor(level);
                SimPrince.scan(level);
                // A reset keeps the load's mimic: the room comes back as it was loaded, not re-rolled.
                SimMimic.chooseForMap(level, reset ? soloMimic : null);
                soloMimic = SimMimic.chosen();
                SimScore.reset(Math.max(0, secrets), 1);
                var player = client.player;
                snapPlayerTo(player == null ? null : player.getUUID(), level, centre, centre, room, resetFace,
                        face -> soloFacing = face, true);
                if (!reset) {
                    client.execute(() -> SimSecrets.report(roomName, secrets));
                }
                client.execute(() -> {
                    publishSingleRoomMap(room, centre, rotation);
                    SimWorld.buildFinished(client, null);
                    if (reset) {
                        ModChat.send("Sim", ModChat.text("Room reset"));
                    } else if (SimRoomCycle.isActive()) {
                        // All Rooms already said "Room N/M: <name>" for this load.
                        ModChat.log("Sim", ModChat.text("Built "), ModChat.value(roomName));
                    } else {
                        ModChat.send("Sim", ModChat.text("Built "), ModChat.value(roomName));
                    }
                });
            });
        });
    }

    /**
     * Puts one room on the dungeon map and nothing else (the world was wiped, so the map must not keep the last
     * floor). The rotation published is the paste rotation plus the capture's own turn, not the paste rotation:
     * solvers translate database coordinates with it (see the {@code clayByRoom} note in {@link #build}).
     */
    private static void publishSingleRoomMap(RoomLibrary.Room room, int centre, int rotation) {
        int[] cellRoom = singleRoomCells(room, centre, rotation);
        int[] cellDoor = new int[cellRoom.length];   // DOOR_NONE everywhere
        // SimRoomIndex's values win (armFloor may have corrected them); computed here as the fallback.
        int dbRotation = Math.floorMod(rotation + RoomCaptureRotation.of(room), 360);
        int[] clay = SimSecrets.clayCorner(room, centre, centre, rotation, dbRotation);
        int clayX = clay[0];
        int clayZ = clay[1];
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            if (placed.name().equals(room.name)) {
                clayX = placed.clayX();
                clayZ = placed.clayZ();
                dbRotation = placed.rotation();
                break;
            }
        }
        // The last floor's mirror would be stale.
        com.killer560.hub.dungeon.SimHost.ether.dropMirror();
        // false: normal F7 (6x6) cell size, not blown up to fill the map.
        com.killer560.hub.livemap.LiveMapFeature.publishSimFloor(cellRoom, cellDoor,
                new String[]{room.name}, new int[][]{{clayX, clayZ, dbRotation}}, false);
    }

    /**
     * The map cells one room loaded on its own covers (index 0): tiles and the connectors between them.
     * An L is not its bounding box: the live map's union refuses a fourth tile for shape "L", so filling the box
     * split it into two labeled groups.
     */
    static int[] singleRoomCells(RoomLibrary.Room room, int centre, int rotation) {
        int g = DungeonLayout.GRID;
        int[] cellRoom = new int[g * g];
        java.util.Arrays.fill(cellRoom, MapCode.NO_ROOM);
        for (int gx = centre; gx <= centre + (tilesOf(pastedSizeX(room, rotation)) - 1) * 2; gx++) {
            for (int gz = centre; gz <= centre + (tilesOf(pastedSizeZ(room, rotation)) - 1) * 2; gz++) {
                put(cellRoom, gx, gz);
            }
        }
        cutNotch(cellRoom, 0, centre, centre, RoomLShape.missingTilePasted(room, rotation));
        return cellRoom;
    }

    /** A quarter turn swaps the pasted room's width and depth. */
    private static int pastedSizeX(RoomLibrary.Room room, int rotation) { return rotation % 180 == 0 ? room.sizeX : room.sizeZ; }

    private static int pastedSizeZ(RoomLibrary.Room room, int rotation) { return rotation % 180 == 0 ? room.sizeZ : room.sizeX; }

    /** Takes an L's missing quarter ({@link RoomLShape#missingTilePasted}, null for any other room) out of the room
     *  anchored at {@code gx, gz}: that tile, its two connectors and the box's middle cell. On a real floor another room
     *  can stand in that quarter: only {@code id}'s own cells go. */
    private static void cutNotch(int[] cellRoom, int id, int gx, int gz, int[] missing) {
        if (missing == null) return;
        for (int x = gx + missing[0] * 2 - 1; x <= gx + missing[0] * 2 + 1; x++) {
            for (int z = gz + missing[1] * 2 - 1; z <= gz + missing[1] * 2 + 1; z++) {
                if (x >= gx && x <= gx + 2 && z >= gz && z <= gz + 2 && cellRoom[z * DungeonLayout.GRID + x] == id) {
                    cellRoom[z * DungeonLayout.GRID + x] = MapCode.NO_ROOM;
                }
            }
        }
    }

    /** The grid cells a {@link #singleRoomCells} array gives the room. */
    private static int[] cellsOf(int[] cellRoom) {
        int n = 0;
        for (int c : cellRoom) {
            if (c == 0) {
                n++;
            }
        }
        int[] out = new int[n];
        n = 0;
        for (int i = 0; i < cellRoom.length; i++) {
            if (cellRoom[i] == 0) {
                out[n++] = i;
            }
        }
        return out;
    }

    private static void put(int[] cellRoom, int gx, int gz) {
        if (gx >= 0 && gz >= 0 && gx < DungeonLayout.GRID && gz < DungeonLayout.GRID) {
            cellRoom[gz * DungeonLayout.GRID + gx] = 0;
        }
    }

    /** The map code for a room loaded on its own, so the sidebar's "Room:" and every room lookup name it. */
    private static String singleRoomCode(RoomLibrary.Room room, int centre, int rotation) {
        int[] cellRoom = singleRoomCells(room, centre, rotation);
        return MapCode.encodeDecoded(new MapCode.Decoded(new String[]{room.name}, cellRoom,
                new int[cellRoom.length], new int[cellRoom.length]));
    }

    /** A captured size back to a tile count - {@code RoomLibrary.footprint}'s only inverse. */
    private static int tilesOf(int size) { return Math.max(1, (size - 1) / (RoomLibrary.TILE + 1)); }

    /**
     * Drops the synthetic test room into the middle of the grid (testable with nothing captured); its coordinates are reported.
     */
    public static void buildFlatTest(Minecraft client) {
        if (!SimState.canOpen(client)) {
            ModChat.send("Sim", ModChat.text("The dungeon sim only runs in its own world."));
            return;
        }
        // Synthetic, nothing to measure: no shift (else it lands where the last floor sat).
        SimAltitude.reset();
        var server = client.getSingleplayerServer();
        if (server == null && Minecraft.getInstance().level == null) {
            SimWorld.open(client, "", SimBuilder::buildFlatTest, "Loading the test room");
            return;
        }
        if (server == null) {
            ModChat.send("Sim", ModChat.text("Not in a local world."));
            return;
        }
        RoomLibrary.Room room = FlatTestRoom.ensure();
        soloLoad = null;   // the flat test room is not a room /reset can rebuild
        // An even cell, as in buildSingleRoom.
        int centre = (DungeonLayout.GRID / 2) & ~1;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            var origin = DungeonLayout.cellCenter(centre * DungeonLayout.GRID + centre);
            wipeWholeGrid(level);
            SimBuildQueue.submit(level, room, centre, centre, 0, null);
            SimBuildQueue.whenDone(() -> {
                snapPlayerTo(client, level, centre, centre);
                client.execute(() -> {
                SimWorld.buildFinished(client, null);
                ModChat.send("Sim",
                    ModChat.text("Flat test room built at "),
                    ModChat.value(String.format(Locale.US, "%d %d %d",
                            origin.getX(), origin.getY(), origin.getZ())));
                });
            });
        });
    }
}
