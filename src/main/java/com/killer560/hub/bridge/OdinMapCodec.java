package com.killer560.hub.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * Odin's map sync frame ({@code DungeonMap.SyncPayload}, odtheking/Odin): {@code {"playerName", "roomName", "tiles",
 * "foundSecrets"}}, one frame per room a player enters and per change of that room's found secrets. {@code tiles} is
 * Odin's {@code ArrayList<IVec2>}: Gson writes the Kotlin value class as an object holding its packed long,
 * {@code {"data": (z << 32) | (x & 0xFFFFFFFF)}}, with x and z the room's 0-5 grid tiles. A tile is held here as
 * {@code z * 6 + x}. Nothing in a frame is trusted: every field is range checked and the room must be one of ours.
 */
final class OdinMapCodec {

    static final int GRID = 6;
    static final int MAX_TILES = 4;
    private static final int MAX_FRAME_CHARS = 2_048;
    private static final Pattern IGN = Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    private OdinMapCodec() {
    }

    /** A validated frame: {@code tiles} sorted, unique, each {@code z * 6 + x}; {@code found} null when Odin sent none. */
    record Frame(String player, String room, int[] tiles, Integer found) {
    }

    /** @return the frame, or null for anything malformed, oversize, out of range or naming a room we do not know. */
    static Frame decode(String text) {
        if (text == null || text.length() > MAX_FRAME_CHARS) {
            return null;
        }
        try {
            JsonElement el = JsonParser.parseString(text);
            if (!el.isJsonObject()) {
                return null;
            }
            JsonObject o = el.getAsJsonObject();
            String player = BridgeFeature.str(o, "playerName");
            String room = BridgeFeature.str(o, "roomName");
            BridgeTables.Room known = BridgeTables.room(room);
            if (player == null || !IGN.matcher(player).matches() || known == null || !(o.get("tiles") instanceof JsonArray arr)
                    || arr.isEmpty() || arr.size() > MAX_TILES) {
                return null;
            }
            int[] tiles = new int[arr.size()];
            for (int i = 0; i < tiles.length; i++) {
                tiles[i] = tile(arr.get(i));
                if (tiles[i] < 0) {
                    return null;
                }
            }
            Arrays.sort(tiles);
            for (int i = 1; i < tiles.length; i++) {
                if (tiles[i] == tiles[i - 1]) {
                    return null;
                }
            }
            Integer found = null;
            JsonElement f = o.get("foundSecrets");
            if (f != null && !f.isJsonNull()) {
                long v = whole(f);
                if (v < 0 || v > known.secrets()) {
                    return null; // a count never goes above the room's own maximum
                }
                found = (int) v;
            }
            return new Frame(player, room, tiles, found);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** One tile as {@code z * 6 + x}, or -1: {@code {"data": n}} (Odin), {@code {"x", "z"}} or a bare packed number. */
    private static int tile(JsonElement el) {
        long x;
        long z;
        if (el.isJsonObject()) {
            JsonObject t = el.getAsJsonObject();
            if (t.has("data")) {
                long data = whole(t.get("data"));
                x = (int) data;
                z = data >> 32;
            } else {
                x = whole(t.get("x"));
                z = whole(t.get("z"));
            }
        } else {
            long data = whole(el);
            x = (int) data;
            z = data >> 32;
        }
        return x < 0 || x >= GRID || z < 0 || z >= GRID ? -1 : (int) (z * GRID + x);
    }

    /** A JSON number with no fraction as a long; anything else (text, null, 2.5, huge) is -1. */
    private static long whole(JsonElement el) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return -1;
        }
        try {
            return new BigDecimal(el.getAsString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return -1;
        }
    }

    /** Our own frame in Odin's exact shape. {@code found} null leaves the field out, as Gson does for Odin. */
    static String encode(String player, String room, int[] tiles, Integer found) {
        JsonObject o = new JsonObject();
        o.addProperty("playerName", player);
        o.addProperty("roomName", room);
        JsonArray arr = new JsonArray();
        for (int t : tiles) {
            JsonObject tile = new JsonObject();
            tile.addProperty("data", ((long) (t / GRID) << 32) | (t % GRID));
            arr.add(tile);
        }
        o.add("tiles", arr);
        if (found != null) {
            o.addProperty("foundSecrets", found);
        }
        return o.toString();
    }
}
