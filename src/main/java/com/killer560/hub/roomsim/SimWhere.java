package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /simwhere}: says which room a block is in and its coordinates in every system this codebase uses for one. Dev
 * tooling: it reads blocks, prints chat, writes nothing, and is gated on the sim.
 * <ul>
 *   <li><b>Capture-local</b>: a block's name inside {@code rooms/<Room>.json}; what {@code SimRoomPuzzles.capturedPos}
 *       and {@code capturedBlocks} take.</li>
 *   <li><b>Database-relative</b>: what the room database's secret coordinates are in and {@code SimRoomPuzzles.Anchor.world}
 *       takes; the system the real solvers are written in.</li>
 * </ul>
 * Both are printed because which one a job needs depends on whether it reads the capture or the database.
 */
public final class SimWhere {

    private SimWhere() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommands.literal("simwhere")
                        .requires(src -> SimState.canAct(Minecraft.getInstance()))
                        .executes(ctx -> {
                            report(Minecraft.getInstance());
                            return 1;
                        })));
    }

    private static void report(Minecraft client) {
        if (!SimState.canAct(client)) {
            ModChat.send("Sim", ModChat.text("/simwhere only works inside the sim."));
            return;
        }
        BlockPos pos = lookedAt(client);
        if (pos == null) {
            pos = client.player.blockPosition().below();
            ModChat.send("Sim", ModChat.dim("Not looking at a block - using the one under your feet."));
        }
        SimRoomIndex.Placed room = roomAt(pos);
        if (room == null) {
            ModChat.send("Sim", ModChat.text("World "), ModChat.value(str(pos)),
                    ModChat.dim(" - not inside any placed room."));
            return;
        }
        RoomLibrary.Room lib = RoomLibrary.get(room.name());
        int[] local = lib == null ? null : captureLocal(room, lib, pos);
        // toRelativeCoord passes y through, and the y here is a WORLD y (the floor's shifted one); undoing the shift is SimAltitude.toCaptured.
        RoomEntry.Pos rel = RoomDatabase.toRelativeCoord(pos, room.clayX(), room.clayZ(), room.rotation());
        rel.y = SimAltitude.toCaptured(pos.getY());

        ModChat.send("Sim", ModChat.value(room.name()),
                ModChat.dim(" (pasted " + room.pasteRotation() + ", database rotation " + room.rotation() + ")"));
        ModChat.send("Sim", ModChat.text("block "),
                ModChat.value(client.level.getBlockState(pos).getBlock().toString()));
        ModChat.send("Sim", ModChat.text("capture-local "),
                ModChat.value(local == null ? "?" : "(" + local[0] + ", " + local[1] + ", " + local[2] + ")"));
        ModChat.send("Sim", ModChat.text("db-relative   "),
                ModChat.value("(" + rel.x + ", " + rel.y + ", " + rel.z + ")"));
        // The room's own measured nudge, part of what a SOLVER's coordinate goes through (PuzzleCoords adds it on the floor shift).
        int nudge = SimRoomPuzzles.dyFor(room.name());
        if (nudge != 0) {
            ModChat.send("Sim", ModChat.text("room nudge    "),
                    ModChat.value(nudge > 0 ? "+" + nudge : String.valueOf(nudge)),
                    ModChat.dim(" - this capture is measured off the bundled data, and solvers carry it"));
        }
        ModChat.send("Sim", ModChat.dim("world " + str(pos)));
    }

    /** The block the crosshair is on, out to a normal interaction reach, or null. */
    private static BlockPos lookedAt(Minecraft client) {
        Vec3 eye = client.player.getEyePosition(1f);
        Vec3 end = eye.add(client.player.getViewVector(1f).scale(6.0));
        HitResult hit = client.level.clip(new ClipContext(eye, end,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, client.player));
        return hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                ? block.getBlockPos().immutable() : null;
    }

    /** The placed room whose pasted capture covers this column, or null: by the room's own footprint (as the paste and {@link #captureLocal} use), not nearest grid cell, since odd cells are connectors that belong to no 1x1 room. Where two margins overlap, the nearer footprint center wins. */
    public static SimRoomIndex.Placed roomAt(BlockPos pos) {
        SimRoomIndex.Placed best = null;
        long bestDist = Long.MAX_VALUE;
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            RoomLibrary.Room lib = RoomLibrary.get(placed.name());
            if (lib == null) continue;
            BlockPos origin = DungeonLayout.cellCenter(placed.gridZ() * DungeonLayout.GRID + placed.gridX());
            int x0 = origin.getX() - RoomLibrary.TILE / 2 - lib.margin;
            int z0 = origin.getZ() - RoomLibrary.TILE / 2 - lib.margin;
            boolean turned = placed.pasteRotation() == 90 || placed.pasteRotation() == 270;
            int ex = turned ? lib.sizeZ : lib.sizeX;
            int ez = turned ? lib.sizeX : lib.sizeZ;
            if (pos.getX() < x0 || pos.getX() >= x0 + ex || pos.getZ() < z0 || pos.getZ() >= z0 + ez) continue;
            long dx = 2L * (pos.getX() - x0) - (ex - 1);
            long dz = 2L * (pos.getZ() - z0) - (ez - 1);
            long dist = dx * dx + dz * dz;
            if (dist < bestDist) {
                bestDist = dist;
                best = placed;
            }
        }
        return best;
    }

    /** The capture-local coordinates /simwhere prints for this block, or null outside every room - for tests. */
    public static int[] captureLocalAt(BlockPos pos) {
        SimRoomIndex.Placed p = roomAt(pos);
        RoomLibrary.Room lib = p == null ? null : RoomLibrary.get(p.name());
        return lib == null ? null : captureLocal(p, lib, pos);
    }

    /** {@link #roomAt}'s room name, or null - for tests. */
    public static String roomNameAt(BlockPos pos) {
        SimRoomIndex.Placed p = roomAt(pos);
        return p == null ? null : p.name();
    }

    /** The inverse of the paste transform: a world position back to its capture-file coordinate ({@code SimRoomPuzzles.capturedPos} is the forward direction), by rotating by the complement. */
    private static int[] captureLocal(SimRoomIndex.Placed room, RoomLibrary.Room lib, BlockPos pos) {
        BlockPos origin = DungeonLayout.cellCenter(room.gridZ() * DungeonLayout.GRID + room.gridX());
        int worldX0 = origin.getX() - RoomLibrary.TILE / 2 - lib.margin;
        int worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - lib.margin;
        int lx = pos.getX() - worldX0;
        int lz = pos.getZ() - worldZ0;
        // Undo rotateLocal. Its 90 case maps (x,z) -> (sizeZ-1-z, x), so the inverse of 90 is 270 applied to
        // the ROTATED dimensions - hence the swapped sizes on the quarter turns.
        int[] back = switch (room.pasteRotation()) {
            case 0 -> new int[]{lx, lz};
            case 90 -> new int[]{lz, lib.sizeZ - 1 - lx};
            case 180 -> new int[]{lib.sizeX - 1 - lx, lib.sizeZ - 1 - lz};
            case 270 -> new int[]{lib.sizeX - 1 - lz, lx};
            default -> new int[]{lx, lz};
        };
        return new int[]{back[0], SimAltitude.toCaptured(pos.getY()), back[1]};
    }

    private static String str(BlockPos p) { return p.getX() + ", " + p.getY() + ", " + p.getZ(); }
}
