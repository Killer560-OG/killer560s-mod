package com.killer560.hub.bridge;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Odin's only socket message (Melody progress) plus the Hypixel server code scrape. Pure, no Minecraft classes. */
public final class OdinCodec {

    /** The full URL is this plus the lobby id, with no separator. */
    private static final String WS_BASE = "wss://ws.odtheking.com/";

    /** Odin connects on this line. */
    public static final Pattern P3_START = Pattern.compile("^\\[BOSS] Goldor: Who dares trespass into my domain\\?$");
    /** Odin disconnects on this line, and so do we. */
    public static final Pattern CORE_OPEN = Pattern.compile("^The Core entrance is opening!$");

    /** The group is the Hypixel server code on the sidebar date line (e.g. m104BN), as NoammAddons and Odin read it. */
    private static final Pattern SERVER_CODE = Pattern.compile("\\d\\d/\\d\\d/\\d\\d (\\w{0,6}) *");
    private static final Pattern IGN = Pattern.compile("^[A-Za-z0-9_]{1,16}$");
    private static final Pattern LOBBY = Pattern.compile("^\\w{1,6}$");

    private OdinCodec() {
    }

    /** The server code in this color-stripped sidebar text, or null. */
    public static String serverCode(String strippedTeamText) {
        if (strippedTeamText == null) {
            return null;
        }
        Matcher m = SERVER_CODE.matcher(strippedTeamText);
        if (!m.find()) {
            return null;
        }
        String code = m.group(1);
        return code == null || code.isEmpty() ? null : code;
    }

    /** Null for a lobby id that is not a plain server code (never put arbitrary text in a URL path). */
    public static URI socketUri(String lobbyId) {
        return lobbyId == null || !LOBBY.matcher(lobbyId).matches() ? null : URI.create(ModNet.url("odin-ws", WS_BASE) + lobbyId);
    }

    /** {@code {"user", "type", "slot"}} in that field order; null if invalid. */
    public static String update(String ign, int type, int slot) {
        if (ign == null || !IGN.matcher(ign).matches() || !validPayload(type, slot)) {
            return null;
        }
        JsonObject o = new JsonObject();
        o.addProperty("user", ign);
        o.addProperty("type", type);
        o.addProperty("slot", slot);
        return o.toString();
    }

    /** A validated melody update. For {@link BridgeTables#MELODY_TYPE_REMOVE} {@code slot} is meaningless. */
    public record Update(String ign, int type, int slot) {
    }

    /** Null for malformed JSON, a non-IGN user, types 3/4 (no-ops in Odin), unknown types or an out-of-range slot. */
    public static Update decode(String text) {
        if (text == null || text.length() > 512) {
            return null;
        }
        JsonObject o;
        try {
            JsonElement el = JsonParser.parseString(text);
            if (el == null || !el.isJsonObject()) {
                return null;
            }
            o = el.getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
        String user = str(o, "user");
        Integer type = integer(o, "type");
        Integer slot = integer(o, "slot");
        if (user == null || !IGN.matcher(user).matches() || type == null) {
            return null;
        }
        if (type == BridgeTables.MELODY_TYPE_REMOVE) {
            return new Update(user, type, 0);
        }
        return slot == null || !validPayload(type, slot) ? null : new Update(user, type, slot);
    }

    private static boolean validPayload(int type, int slot) {
        return switch (type) {
            case BridgeTables.MELODY_TYPE_REMOVE -> true;
            case BridgeTables.MELODY_TYPE_CLAY -> slot >= BridgeTables.MELODY_MIN_CLAY_ROW && slot <= BridgeTables.MELODY_MAX_CLAY_ROW;
            case BridgeTables.MELODY_TYPE_PURPLE, BridgeTables.MELODY_TYPE_PANE ->
                    slot >= BridgeTables.MELODY_MIN_COLUMN && slot <= BridgeTables.MELODY_MAX_COLUMN;
            default -> false;
        };
    }

    private static String str(JsonObject o, String field) {
        JsonElement el = o.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : null;
    }

    private static Integer integer(JsonObject o, String field) {
        JsonElement el = o.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            double d = el.getAsDouble();
            return d == Math.rint(d) && Math.abs(d) <= 1_000 ? (int) d : null;
        } catch (Exception e) {
            return null;
        }
    }
}
