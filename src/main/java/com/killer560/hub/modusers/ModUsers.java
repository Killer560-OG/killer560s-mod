package com.killer560.hub.modusers;

import com.google.gson.JsonObject;
import com.killer560.hub.relay.RelayClient;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who shows themselves as a mod user, and as which variant: from the main relay room (party or lobby) and from the
 * lobby link ({@link com.killer560.hub.relay.RelayTap}), so a player is tagged whichever room both of you share. Filled
 * from each socket's welcome and presence events; the relay only lists players who chose to show.
 */
public final class ModUsers {

    /** Most names kept from one room; a hostile or broken relay cannot grow a map past this. */
    private static final int MAX_SHOWN = 1024;

    /** Replaced whole on a welcome, so the render thread never sees a half-filled list. */
    private static volatile Map<String, String> SHOWN = new ConcurrentHashMap<>();
    /** The same for the lobby link; emptied when it closes. */
    private static volatile Map<String, String> LOBBY = new ConcurrentHashMap<>();

    /** Bumped on every change to either map, so per-row caches (the tab list) know to look again. */
    private static volatile int version = 0;

    private ModUsers() {
    }

    public static int version() { return version; }

    /** Everyone currently shown as a mod user (a snapshot). */
    public static java.util.Set<String> names() {
        java.util.Set<String> all = new java.util.HashSet<>(SHOWN.keySet());
        all.addAll(LOBBY.keySet());
        return java.util.Set.copyOf(all);
    }

    /** The variant a player shows as ("legit" or "cheat"), or null when they show nothing. */
    public static String variantOf(String name) {
        if (name == null) return null;
        String v = SHOWN.get(name);
        return v != null ? v : LOBBY.get(name);
    }

    /** Called on the main relay welcome: the full list of who shows. */
    public static void onWelcome(JsonObject mods) {
        SHOWN = parse(mods);
        version++;
    }

    /** The lobby link's welcome (null: it closed). */
    public static void onLobbyWelcome(JsonObject mods) {
        if (mods == null && LOBBY.isEmpty()) return;
        LOBBY = parse(mods);
        version++;
    }

    /** A presence event: {@code shareAs} null means that player stopped showing (or left). */
    public static void onPresence(String name, String shareAs) { presence(SHOWN, name, shareAs); }

    public static void onLobbyPresence(String name, String shareAs) { presence(LOBBY, name, shareAs); }

    private static Map<String, String> parse(JsonObject mods) {
        Map<String, String> fresh = new ConcurrentHashMap<>();
        if (mods != null) {
            for (Map.Entry<String, com.google.gson.JsonElement> e : mods.entrySet()) {
                if (fresh.size() >= MAX_SHOWN) break;
                if (e.getValue().isJsonPrimitive() && validName(e.getKey()) && validVariant(e.getValue().getAsString())) {
                    fresh.put(e.getKey(), e.getValue().getAsString());
                }
            }
        }
        return fresh;
    }

    private static void presence(Map<String, String> shown, String name, String shareAs) {
        if (!validName(name)) return;
        if (shareAs == null) {
            if (shown.remove(name) == null) return;
        } else if (validVariant(shareAs) && (shown.size() < MAX_SHOWN || shown.containsKey(name))) {
            shown.put(name, shareAs);
        } else {
            return;
        }
        version++;
    }

    private static boolean validVariant(String v) { return "legit".equals(v) || "cheat".equals(v); }

    /** A Minecraft name: 1-16 of letters, digits, underscore. */
    private static boolean validName(String name) {
        if (name == null || name.isEmpty() || name.length() > 16) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_')) return false;
        }
        return true;
    }

    /** Tells the relay the player's sharing choice. Safe to call when not connected. */
    public static void announce() {
        ModUserConfig cfg = ModUserConfig.getInstance();
        RelayClient.sendHello(cfg.helloVariant(), cfg.isShare(), cfg.getShareAs());
        com.killer560.hub.relay.RelayTap.resendHello();
    }
}
