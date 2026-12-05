package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * Encodes a captured {@link DungeonLayout} as a short, copy-pasteable string, and decodes it back: per one of the 121
 * grid cells, the room (by NAME, since room ids are only stable within one capture), its door type and rotation.
 * A pure java.* codec, runnable with plain {@code javac}.
 */
public final class MapCode {

    private MapCode() {
    }

    /** The format version: a new one changes this so an old parser refuses the code instead of misreading it. */
    private static final String PREFIX = "MC2:";

    /** The previous format (no rotation), recognized so a stale code can be refused as such. */
    private static final String PREFIX_V1 = "MC1:";

    /** A cell with no room (a bare connector or the border); stored as byte 0, a real index as (index + 1). */
    public static final int NO_ROOM = -1;

    /**
     * Plain data form of a map code: {@code nameTable[cellRoom[i]]} is the room name at cell {@code i} (or
     * {@link #NO_ROOM}), {@code cellDoor[i]} its {@code DungeonLayout.DOOR_*} value. Each cell array is GRID * GRID long.
     */
    public record Decoded(String[] nameTable, int[] cellRoom, int[] cellDoor, int[] cellRotation) {
    }

    /**
     * Encodes a Decoded. Wire form (big-endian): 1 byte grid size, 1 byte name count N, N names as a 1-byte UTF-8
     * length plus bytes, then per cell a door byte, a room-index-plus-one byte (0 = no room) and a quarter-turn byte.
     * URL-safe Base64 without padding, after {@link #PREFIX}.
     */
    public static String encodeDecoded(Decoded decoded) {
        int cells = DungeonLayout.GRID * DungeonLayout.GRID;
        if (decoded.cellRoom().length != cells || decoded.cellDoor().length != cells
                || decoded.cellRotation().length != cells) {
            throw new IllegalArgumentException("Decoded cell arrays must be GRID*GRID (" + cells + ") long");
        }
        if (decoded.nameTable().length > 255) {
            // A hard cap of the wire format: fail rather than truncate and corrupt every index.
            throw new IllegalArgumentException("Name table too large for a 1-byte index: " + decoded.nameTable().length);
        }
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buf);
            out.writeByte(DungeonLayout.GRID);
            out.writeByte(decoded.nameTable().length);
            for (String name : decoded.nameTable()) {
                byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
                if (bytes.length > 255) throw new IllegalArgumentException("Room name too long to encode: " + name);
                out.writeByte(bytes.length);
                out.write(bytes);
            }
            for (int idx = 0; idx < cells; idx++) {
                int room = decoded.cellRoom()[idx];
                if (room < NO_ROOM || room >= decoded.nameTable().length) {
                    throw new IllegalArgumentException("cellRoom[" + idx + "] = " + room + " is not a valid table index");
                }
                int door = decoded.cellDoor()[idx];
                if (door < DungeonLayout.DOOR_NONE || door > DungeonLayout.DOOR_ENTRANCE) {
                    throw new IllegalArgumentException("cellDoor[" + idx + "] = " + door + " is not a known door type");
                }
                int rot = decoded.cellRotation()[idx];
                if (rot != 0 && rot != 90 && rot != 180 && rot != 270) {
                    throw new IllegalArgumentException("cellRotation[" + idx + "] = " + rot
                            + " is not a quarter turn");
                }
                out.writeByte(door);
                out.writeByte(room + 1);
                // 0..3, so a corrupt value is out of range instead of merely odd.
                out.writeByte(rot / 90);
            }
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(buf.toByteArray());
        } catch (IOException e) {
            // ByteArrayOutputStream never throws; DataOutputStream's signature does.
            throw new UncheckedIOException(e);
        }
    }

    /** Parses a map code; null (never a partial {@link Decoded}) for anything {@link #encodeDecoded} could not have written. */
    public static Decoded decode(String code) {
        if (code == null || !code.startsWith(PREFIX)) return null;
        byte[] payload;
        try {
            payload = Base64.getUrlDecoder().decode(code.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            return null;
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
            int grid = in.readUnsignedByte();
            if (grid != DungeonLayout.GRID) return null;
            int nameCount = in.readUnsignedByte();
            String[] nameTable = new String[nameCount];
            for (int i = 0; i < nameCount; i++) {
                int len = in.readUnsignedByte();
                byte[] bytes = new byte[len];
                in.readFully(bytes);
                nameTable[i] = new String(bytes, StandardCharsets.UTF_8);
            }
            int cells = grid * grid;
            int[] cellRoom = new int[cells];
            int[] cellDoor = new int[cells];
            int[] cellRotation = new int[cells];
            for (int idx = 0; idx < cells; idx++) {
                int door = in.readUnsignedByte();
                int roomPlusOne = in.readUnsignedByte();
                int quarter = in.readUnsignedByte();
                if (door > DungeonLayout.DOOR_ENTRANCE || roomPlusOne > nameCount || quarter > 3) {
                    // roomPlusOne 0 is NO_ROOM; above nameCount points past the table.
                    return null;
                }
                cellDoor[idx] = door;
                cellRoom[idx] = roomPlusOne - 1;
                cellRotation[idx] = quarter * 90;
            }
            if (in.available() != 0) {
                // Trailing bytes: not one of ours.
                return null;
            }
            return new Decoded(nameTable, cellRoom, cellDoor, cellRotation);
        } catch (IOException e) {
            // Truncated payload.
            return null;
        }
    }

    /** Encodes a synthetic layout, decodes it and checks the round trip is exact, with no client needed. */
    public static boolean selfTest() {
        try {
            int cells = DungeonLayout.GRID * DungeonLayout.GRID;
            String[] nameTable = {"Blue Trap Room", "3-Sided Puzzle: Water Board", "Long Corridor", "Unknown"};
            int[] cellRoom = new int[cells];
            int[] cellDoor = new int[cells];
            int[] cellRotation = new int[cells];
            for (int idx = 0; idx < cells; idx++) {
                // Every door type, NO_ROOM and every quarter turn.
                cellRoom[idx] = idx % 5 == 0 ? NO_ROOM : idx % nameTable.length;
                cellDoor[idx] = idx % (DungeonLayout.DOOR_ENTRANCE + 1);
                cellRotation[idx] = (idx % 4) * 90;
            }
            Decoded original = new Decoded(nameTable, cellRoom, cellDoor, cellRotation);
            String code = encodeDecoded(original);
            Decoded roundTripped = decode(code);
            return roundTripped != null
                    && Arrays.equals(original.nameTable(), roundTripped.nameTable())
                    && Arrays.equals(original.cellRoom(), roundTripped.cellRoom())
                    && Arrays.equals(original.cellDoor(), roundTripped.cellDoor())
                    && Arrays.equals(original.cellRotation(), roundTripped.cellRotation())
                    // An old code is refused.
                    && decode(PREFIX_V1 + "AAAA") == null;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
