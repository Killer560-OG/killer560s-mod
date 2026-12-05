package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ModChat;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Builds a map out of the captured rooms only (a room nobody captured would leave a hole); with too few rooms it says so
 * and generates what it can.
 */
public final class SimGenerator {

    private static final Random RNG = new Random();

    private SimGenerator() {
    }

    /** Lays out a corridor of rooms from the entrance to the blood door, with puzzles spaced along it. */
    public static void generate(Minecraft client, int puzzles, int roomsToBlood) {
        List<String> available = new ArrayList<>(RoomLibrary.names());
        available.removeIf(n -> {
            RoomLibrary.Room r = RoomLibrary.get(n);
            // usable(), not complete(): an old-footprint room would paste over its neighbor.
            return r == null || !r.usable();
        });
        if (available.isEmpty()) {
            ModChat.send("Sim", ModChat.text("No complete rooms in the room library - "),
                    ModChat.dim("the shipped rooms did not load (see the log)."));
            return;
        }
        List<String> puzzleRooms = new ArrayList<>(available);
        puzzleRooms.removeIf(n -> !n.toLowerCase(Locale.ROOT).contains("puzzle"));

        int cells = DungeonLayout.GRID * DungeonLayout.GRID;
        int[] cellRoom = new int[cells];
        int[] cellDoor = new int[cells];
        int[] cellRotation = new int[cells];
        java.util.Arrays.fill(cellRoom, MapCode.NO_ROOM);

        List<String> nameTable = new ArrayList<>();
        int placedPuzzles = 0;
        int row = DungeonLayout.GRID / 2;
        for (int step = 0; step < Math.min(roomsToBlood, DungeonLayout.GRID); step++) {
            boolean wantPuzzle = placedPuzzles < puzzles && !puzzleRooms.isEmpty()
                    && step > 0 && step % Math.max(1, roomsToBlood / Math.max(1, puzzles)) == 0;
            List<String> pool = wantPuzzle ? puzzleRooms : available;
            String pick = pool.get(RNG.nextInt(pool.size()));
            if (wantPuzzle) {
                placedPuzzles++;
            }
            int nameIdx = nameTable.indexOf(pick);
            if (nameIdx < 0) {
                nameTable.add(pick);
                nameIdx = nameTable.size() - 1;
            }
            int cell = row * DungeonLayout.GRID + step;
            cellRoom[cell] = nameIdx;
            cellRotation[cell] = RNG.nextInt(4) * 90;
            // The last room's door is the blood door; everything before it is a normal one.
            cellDoor[cell] = step == Math.min(roomsToBlood, DungeonLayout.GRID) - 1
                    ? DungeonLayout.DOOR_BLOOD : DungeonLayout.DOOR_NORMAL;
        }

        String code = MapCode.encodeDecoded(new MapCode.Decoded(
                nameTable.toArray(new String[0]), cellRoom, cellDoor, cellRotation));
        ModChat.send("Sim", ModChat.text("Generated a map with "),
                ModChat.value(String.valueOf(placedPuzzles)), ModChat.text(" puzzle(s), "),
                ModChat.value(String.valueOf(Math.min(roomsToBlood, DungeonLayout.GRID))),
                ModChat.text(" rooms to blood."));
        SimWorld.open(client, code, c -> SimBuilder.build(c, code), "Generating the map");
    }
}
