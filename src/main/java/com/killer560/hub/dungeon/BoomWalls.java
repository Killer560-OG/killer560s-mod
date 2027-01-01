package com.killer560.hub.dungeon;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which cracked stone bricks a Superboom opens. On Hypixel a wall is a fixed set of blocks that goes whole; every other cracked
 * brick is decoration and stays, even one that touches a wall. The walls his recorded booms opened are listed block for block in
 * {@code boomwalls.json}; one no log shows counts when it holds a full 2x2x2 of cracked brick, as 56 of the 60 recorded ones do.
 */
public final class BoomWalls {

    /** A room and where it lies: its database corner and rotation. */
    public record Frame(String room, int clayX, int clayZ, int rotation) {}

    /** More joined cracked bricks than any wall has. */
    private static final int MAX_BRICKS = 256;

    /** Room name to its recorded walls, each a list of boxes {@code x0,y0,z0,x1,y1,z1} in room-relative blocks. */
    private static final class Recorded {
        static final Map<String, int[][][]> WALLS = load();

        private static Map<String, int[][][]> load() {
            try (var in = new InputStreamReader(BoomWalls.class.getResourceAsStream("/assets/killer560smod/boomwalls.json"),
                    StandardCharsets.UTF_8)) {
                return new Gson().fromJson(in, new TypeToken<Map<String, int[][][]>>() {}.getType());
            } catch (Exception e) {
                ModLog.get("killer560smod-boomwalls").warn("The recorded Superboom walls did not load", e);
                return Map.of();
            }
        }
    }

    private static volatile List<Frame> rooms = List.of();

    private BoomWalls() {
    }

    /** The rooms the Dungeon Map knows. Read on the client thread; any other thread gets what that last read. */
    public static List<Frame> rooms() {
        if (Minecraft.getInstance().isSameThread()) {
            List<Frame> now = new ArrayList<>();
            for (int[] r : DungeonModel.identifiedRoomsWithRotation()) {
                RoomEntry room = DungeonModel.roomEntryAt(r[0]);
                if (room != null && room.name != null) {
                    now.add(new Frame(room.name, r[1], r[2], r[3]));
                }
            }
            rooms = now;
        }
        return rooms;
    }

    /** Whether a Superboom opens the cracked brick at {@code pos}. */
    public static boolean opens(BlockGetter level, BlockPos pos) {
        return isBrick(level, pos) && !wall(level, pos, rooms()).isEmpty();
    }

    /** Every block of the wall the cracked brick at {@code pos} is part of; empty when it is none or only decoration. */
    public static Set<BlockPos> wall(BlockGetter level, BlockPos pos, List<Frame> rooms) {
        if (!isBrick(level, pos)) {
            return Set.of();
        }
        Set<BlockPos> recorded = recorded(pos, rooms);
        if (!recorded.isEmpty()) {
            return recorded;
        }
        List<BlockPos> bricks = new ArrayList<>();
        Set<BlockPos> wall = new HashSet<>();
        bricks.add(pos.immutable());
        wall.add(bricks.get(0));
        for (int i = 0; i < bricks.size() && bricks.size() < MAX_BRICKS; i++) {
            for (Direction d : Direction.values()) {
                BlockPos n = bricks.get(i).relative(d);
                if (!wall.contains(n) && isBrick(level, n)) {
                    wall.add(n);
                    bricks.add(n);
                }
            }
        }
        Set<BlockPos> solid = new HashSet<>();
        for (BlockPos b : bricks) {
            List<BlockPos> cube = List.of(b, b.east(), b.south(), b.east().south(), b.above(), b.above().east(), b.above().south(),
                    b.above().east().south());
            if (wall.containsAll(cube)) {
                solid.addAll(cube);
            }
        }
        if (solid.isEmpty() || bricks.stream().anyMatch(b -> !recorded(b, rooms).isEmpty())) {
            return Set.of();
        }
        // Single bricks sticking out of the wall are decoration.
        while (wall.removeIf(b -> !solid.contains(b)
                && java.util.Arrays.stream(Direction.values()).filter(d -> wall.contains(b.relative(d))).count() <= 1)) {
        }
        return wall.contains(pos) ? wall : Set.of();
    }

    private static boolean isBrick(BlockGetter level, BlockPos pos) {
        return level.getBlockState(pos).is(Blocks.CRACKED_STONE_BRICKS);
    }

    private static Set<BlockPos> recorded(BlockPos pos, List<Frame> rooms) {
        int up = DungeonState.simActive() ? DungeonState.simYOffset() : 0;
        for (Frame f : rooms) {
            int[][][] walls = Recorded.WALLS.get(f.room());
            if (walls == null) {
                continue;
            }
            RoomEntry.Pos at = RoomDatabase.toRelativeCoord(pos, f.clayX(), f.clayZ(), f.rotation());
            for (int[][] boxes : walls) {
                for (int[] b : boxes) {
                    if (at.x >= b[0] && at.x <= b[3] && at.y - up >= b[1] && at.y - up <= b[4] && at.z >= b[2] && at.z <= b[5]) {
                        return inWorld(boxes, f, up);
                    }
                }
            }
        }
        return Set.of();
    }

    private static Set<BlockPos> inWorld(int[][] boxes, Frame f, int up) {
        Set<BlockPos> out = new HashSet<>();
        RoomEntry.Pos p = new RoomEntry.Pos();
        for (int[] b : boxes) {
            for (p.x = b[0]; p.x <= b[3]; p.x++) {
                for (p.z = b[2]; p.z <= b[5]; p.z++) {
                    for (p.y = b[1] + up; p.y <= b[4] + up; p.y++) {
                        out.add(RoomDatabase.toRealCoord(p, f.clayX(), f.clayZ(), f.rotation()));
                    }
                }
            }
        }
        return out;
    }
}
