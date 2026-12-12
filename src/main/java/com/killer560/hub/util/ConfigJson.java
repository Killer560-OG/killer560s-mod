package com.killer560.hub.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;

/**
 * Per-key, never-throwing readers for the mod's {@code killer560smod-*.json} config files. One malformed value read
 * inside a shared try/catch would reset EVERY setting to its default and the next {@code save()} would write those
 * over the user's real settings; each getter here falls back to {@code def} for just the bad or missing key.
 */
public final class ConfigJson {

    private ConfigJson() {
    }

    private static JsonElement prim(JsonObject obj, String key) {
        if (obj == null || key == null || !obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el : null;
    }

    public static boolean getBool(JsonObject obj, String key, boolean def) {
        try {
            JsonElement el = prim(obj, key);
            return el == null ? def : el.getAsBoolean();
        } catch (Exception e) {
            return def;
        }
    }

    public static int getInt(JsonObject obj, String key, int def) {
        try {
            JsonElement el = prim(obj, key);
            return el == null ? def : el.getAsInt();
        } catch (Exception e) {
            return def;
        }
    }

    public static long getLong(JsonObject obj, String key, long def) {
        try {
            JsonElement el = prim(obj, key);
            return el == null ? def : el.getAsLong();
        } catch (Exception e) {
            return def;
        }
    }

    /** NaN/Infinity are treated as malformed and fall back to {@code def}. */
    public static float getFloat(JsonObject obj, String key, float def) {
        try {
            JsonElement el = prim(obj, key);
            if (el == null) return def;
            float v = el.getAsFloat();
            return Float.isFinite(v) ? v : def;
        } catch (Exception e) {
            return def;
        }
    }

    /** NaN/Infinity are treated as malformed and fall back to {@code def}. */
    public static double getDouble(JsonObject obj, String key, double def) {
        try {
            JsonElement el = prim(obj, key);
            if (el == null) return def;
            double v = el.getAsDouble();
            return Double.isFinite(v) ? v : def;
        } catch (Exception e) {
            return def;
        }
    }

    public static String getString(JsonObject obj, String key, String def) {
        try {
            JsonElement el = prim(obj, key);
            return el == null ? def : el.getAsString();
        } catch (Exception e) {
            return def;
        }
    }

    /** Enums are saved by {@link Enum#name()}; unknown/renamed constants fall back to {@code def}.
     *  Case-insensitive so a hand-edited lowercase value still loads. */
    public static <E extends Enum<E>> E getEnum(JsonObject obj, String key, Class<E> type, E def) {
        String s = getString(obj, key, null);
        if (s == null) return def;
        try {
            return Enum.valueOf(type, s.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            try {
                return Enum.valueOf(type, s.trim());
            } catch (Exception e2) {
                return def;
            }
        }
    }

    /** @return the nested object at {@code key}, or {@code null} if missing / not an object. */
    public static JsonObject getObject(JsonObject obj, String key) {
        if (obj == null || key == null || !obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    /**
     * Copies a config file that failed to parse aside, before anything saves over it: {@code killer560smod-x.json}
     * goes to {@code killer560smod-x.broken.json}, and when that backup already holds a DIFFERENT corruption, to
     * {@code killer560smod-x.broken-<millis>.json} beside it, so a second break never loses the first or itself.
     * The same broken file read again is not copied twice. Never throws.
     * Profiles and the share list leave {@code .broken} names out ({@code ProfileData}).
     *
     * @return the backup the file now has, or {@code null} when there was nothing to copy or the copy failed.
     */
    public static java.nio.file.Path backupBroken(java.nio.file.Path file) {
        try {
            if (file == null || !java.nio.file.Files.isRegularFile(file)) return null;
            String name = file.getFileName().toString();
            String stem = name.endsWith(".json") ? name.substring(0, name.length() - 5) : name;
            java.nio.file.Path backup = file.resolveSibling(stem + ".broken.json");
            if (!java.nio.file.Files.exists(backup)) {
                java.nio.file.Files.copy(file, backup);
                return backup;
            }
            if (java.nio.file.Files.mismatch(file, backup) == -1L) return backup;
            java.nio.file.Path second = file.resolveSibling(stem + ".broken-" + System.currentTimeMillis() + ".json");
            java.nio.file.Files.copy(file, second);
            pruneBroken(file, stem);
            return second;
        } catch (Exception e) {
            ModLog.get("killer560smod-config").warn("[Config] could not back up unreadable {}", file, e);
            return null;
        }
    }

    /** Keeps the newest 3 timestamped {@code <stem>.broken-<millis>.json} copies. */
    private static void pruneBroken(java.nio.file.Path file, String stem) throws java.io.IOException {
        try (var st = java.nio.file.Files.list(file.getParent())) {
            var old = st.filter(p -> p.getFileName().toString().startsWith(stem + ".broken-"))
                    .sorted(java.util.Comparator.comparingLong((java.nio.file.Path p) -> p.toFile().lastModified()).reversed())
                    .skip(3).toList();
            for (java.nio.file.Path p : old) java.nio.file.Files.deleteIfExists(p);
        }
    }

    /** @return the nested array at {@code key}, or {@code null} if missing / not an array. */
    public static JsonArray getArray(JsonObject obj, String key) {
        if (obj == null || key == null || !obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonArray() ? el.getAsJsonArray() : null;
    }

    private static final com.google.gson.Gson PRETTY = new com.google.gson.GsonBuilder().setPrettyPrinting().create();

    /** The file's JSON object, or null when it is missing or cannot be read (the caller then keeps its defaults). */
    public static JsonObject read(java.nio.file.Path file) {
        if (!java.nio.file.Files.exists(file)) return null;
        try {
            return com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            backupBroken(file);
            noticeBroken(file);
            return null;
        }
    }

    private static final java.util.List<String> BROKEN_NOTICES = new java.util.ArrayList<>();
    private static final java.util.Set<String> WARNED = new java.util.HashSet<>();

    /** One chat warning per unreadable file; held until the player joins a world (load runs before one exists). */
    private static void noticeBroken(java.nio.file.Path file) {
        synchronized (BROKEN_NOTICES) {
            String n = file.getFileName().toString();
            if (BROKEN_NOTICES.size() < 8 && WARNED.add(n)) BROKEN_NOTICES.add(n);
        }
    }

    /** Sends and clears the held warnings; called on world join. */
    public static void flushBrokenNotices() {
        String[] names;
        synchronized (BROKEN_NOTICES) {
            if (BROKEN_NOTICES.isEmpty()) return;
            names = BROKEN_NOTICES.toArray(new String[0]);
            BROKEN_NOTICES.clear();
        }
        for (String n : names) {
            ModChat.send("Config", ModChat.bad(n + " could not be read, so defaults were loaded. "),
                    ModChat.text("A copy was kept next to it as .broken."));
        }
    }

    /** The first of {@code key} then {@code legacy} names that holds a value in {@code obj}, else {@code key}: a renamed
     *  setting keeps its saved value, e.g. {@code getInt(o, firstKey(o, "new", "old"), def)}. */
    public static String firstKey(JsonObject obj, String key, String... legacy) {
        if (prim(obj, key) != null) return key;
        for (String k : legacy) {
            if (prim(obj, k) != null) return k;
        }
        return key;
    }

    /** Writes the object pretty-printed, creating the folder first; a failure is ignored. */
    public static void write(java.nio.file.Path file, JsonObject obj) {
        com.killer560.hub.bugreport.EventLog.configSaved(file, obj);
        try {
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.writeString(file, PRETTY.toJson(obj), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }
}
