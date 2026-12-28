package com.killer560.hub.modchat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.Locale;
import java.util.TreeMap;

/**
 * The players whose Mod Chat lines and private messages you do not see ({@code /kc ignore}). One list for every profile
 * (ProfileData.SHARED_NAMES), so a shared profile never carries it. Client thread only.
 */
final class ModChatIgnore {

    private static final int MAX = 500;
    /** Lower-case name to the name as typed; null until first asked for. */
    private static TreeMap<String, String> names;

    private ModChatIgnore() {
    }

    private static Path path() { return ModPaths.config("killer560smod-modchat-ignored.json"); }

    private static TreeMap<String, String> names() {
        if (names == null) {
            names = new TreeMap<>();
            JsonArray saved = ConfigJson.getArray(ConfigJson.read(path()), "names"); // null with no file yet
            for (JsonElement e : saved == null ? new JsonArray() : saved) {
                if (e.isJsonPrimitive()) names.put(key(e.getAsString()), e.getAsString());
            }
        }
        return names;
    }

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    static boolean has(String name) { return names().containsKey(key(name)); }

    static void list() {
        ModChat.send("ModChat", names().isEmpty() ? ModChat.dim("You ignore nobody. /kc ignore <name> hides a player's messages.")
                : ModChat.dim("You ignore: " + String.join(", ", names().values()) + ". /kc unignore <name> shows them again."));
    }

    static void set(String name, boolean ignore) {
        String problem = ignore && ModChatFeature.isSelf(name) ? "You cannot ignore yourself."
                : ignore && !has(name) && names().size() >= MAX ? "You ignore " + MAX + " players already - /kc unignore <name> makes room." : null;
        if (problem != null) {
            ModChat.send("ModChat", ModChat.bad(problem));
            return;
        }
        boolean changed = ignore ? names().put(key(name), name) == null : names().remove(key(name)) != null;
        if (changed) {
            JsonArray a = new JsonArray();
            names().values().forEach(a::add);
            JsonObject o = new JsonObject();
            o.add("names", a);
            ConfigJson.write(path(), o);
        }
        ModChat.send("ModChat", ModChat.value(name), ModChat.dim(ignore
                ? changed ? " is ignored in Mod Chat. /kc unignore " + name + " shows them again." : " is already ignored."
                : changed ? " is no longer ignored." : " was not ignored."));
    }
}
