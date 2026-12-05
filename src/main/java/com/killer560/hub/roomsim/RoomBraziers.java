package com.killer560.hub.roomsim;

import java.util.Map;

/**
 * Relights the braziers a capture recorded unlit. A Catacombs brazier is a hopper with fire on it, but captures hold
 * air over many hoppers: a player puts fire out by hitting it (the room database leaves fire out of its core hash for
 * the same reason), so a capture taken partway through a run keeps whatever was not yet knocked out.
 *
 * <p>Every hopper with AIR directly above it gets the lit state back; an anvil, torch or second hopper on top is left
 * alone. Never in the perimeter wall plane or outside it, where {@link RoomDoors} measures doorways (fire there would
 * read as a blocked doorway).
 *
 * <p>Run once on the library at load ({@link RoomLibrary#load}), so every reader sees the same blocks.
 */
public final class RoomBraziers {

    /** The state lit braziers were captured in. */
    static final String FIRE = "minecraft:fire[age=0,east=false,north=false,south=false,up=false,west=false]";

    private static volatile int lastRooms;

    private RoomBraziers() {
    }

    /** Lights every brazier in the library; returns how many fires went in. */
    static int lightAll(Map<String, RoomLibrary.Room> rooms) {
        int lit = 0;
        int touched = 0;
        for (RoomLibrary.Room room : rooms.values()) {
            int n = light(room);
            if (n > 0) {
                lit += n;
                touched++;
            }
        }
        lastRooms = touched;
        return lit;
    }

    /** How many rooms the last library load lit braziers in. */
    public static int lastRooms() { return lastRooms; }

    /** Lights one room's unlit braziers in place; returns how many. */
    static int light(RoomLibrary.Room room) {
        if (room.blockCount() == 0 || room.palette.isEmpty()) return 0;
        boolean[] hopper = new boolean[room.palette.size()];
        boolean[] air = new boolean[room.palette.size()];
        boolean any = false;
        for (int i = 0; i < hopper.length; i++) {
            String state = room.palette.get(i);
            String id = state.indexOf('[') < 0 ? state : state.substring(0, state.indexOf('['));
            hopper[i] = id.equals("minecraft:hopper");
            air[i] = id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air");
            any |= hopper[i];
        }
        if (!any) return 0;
        int margin = room.margin;
        short fire = -1;
        int lit = 0;
        for (int y = room.minY; y < room.maxY; y++) {
            for (int z = margin + 1; z < room.sizeZ - 1 - margin; z++) {
                for (int x = margin + 1; x < room.sizeX - 1 - margin; x++) {
                    short here = room.blockAt(room.index(x, y, z));
                    if (here < 0 || here >= hopper.length || !hopper[here]) continue;
                    int above = room.index(x, y + 1, z);
                    short up = room.blockAt(above);
                    if (up < 0 || up >= air.length || !air[up]) continue;
                    if (fire < 0) {
                        fire = room.paletteFor(FIRE);
                    }
                    room.setBlockAt(above, fire);
                    lit++;
                }
            }
        }
        return lit;
    }
}
