package com.killer560.hub.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.shared.SharedWriter;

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
     * Copies a file that could not be read whole into {@code retired/<its folder>/} before anything saves over it, never
     * beside the player's files: {@code x.json} goes to {@code x.broken.json}, a later different one to
     * {@code x.broken-<millis>.json} (newest 3 kept). Bytes already kept are not copied again. Never throws.
     *
     * @return the copy, or {@code null} when there was nothing to copy or the copy failed.
     */
    public static java.nio.file.Path backupBroken(java.nio.file.Path file) {
        try {
            if (file == null || !java.nio.file.Files.isRegularFile(file)) return null;
            String name = file.getFileName().toString();
            String stem = name.endsWith(".json") ? name.substring(0, name.length() - 5) : name;
            java.nio.file.Path dir = ModPaths.root().resolve(ModPaths.RETIRED).resolve(file.toAbsolutePath().getParent().getFileName().toString());
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Path first = dir.resolve(stem + ".broken.json");
            java.util.List<java.nio.file.Path> later;
            try (var st = java.nio.file.Files.list(dir)) {
                later = new java.util.ArrayList<>(st.filter(p -> p.getFileName().toString().startsWith(stem + ".broken-")).toList());
            }
            if (!java.nio.file.Files.exists(first)) return java.nio.file.Files.copy(file, first);
            if (java.nio.file.Files.mismatch(file, first) == -1L) return first;
            for (java.nio.file.Path p : later) {
                if (java.nio.file.Files.mismatch(file, p) == -1L) return p;
            }
            java.nio.file.Path copy = java.nio.file.Files.copy(file, dir.resolve(stem + ".broken-" + System.currentTimeMillis() + ".json"));
            later.sort(java.util.Comparator.comparingLong((java.nio.file.Path p) -> p.toFile().lastModified()).reversed());
            for (java.nio.file.Path p : later.stream().skip(2).toList()) java.nio.file.Files.deleteIfExists(p);
            return copy;
        } catch (Exception e) {
            ModLog.get("killer560smod-config").warn("[Config] could not back up unreadable {}", file, e);
            return null;
        }
    }

    /** Before any config loads: every settings file that is not JSON, whatever loader reads it, is copied aside and gets the active
     *  profile's copy back. */
    public static void backupUnreadableSettings() {
        for (java.nio.file.Path f : ModPaths.settingFiles()) {
            try {
                if (java.nio.file.Files.size(f) > 512 * 1024 || readable(f)) continue;
                backupBroken(f);
                com.killer560.hub.profiles.ProfileManager.putBackGoodCopy(f);
            } catch (java.io.IOException held) {
                // open in another program, which does not make it broken
            }
        }
    }

    /** Whether the file holds JSON, or is packed (the auction history). An IOException (another program has it) says neither. */
    public static boolean readable(java.nio.file.Path file) throws java.io.IOException {
        byte[] b = java.nio.file.Files.readAllBytes(file);
        if (b.length > 2 && b[0] == 0x1f && b[1] == (byte) 0x8b) return true;
        try {
            JsonElement e = com.google.gson.JsonParser.parseString(
                    java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString());
            return e.isJsonObject() || e.isJsonArray();
        } catch (com.google.gson.JsonParseException | java.nio.charset.CharacterCodingException e) {
            return false;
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
        java.nio.file.Path key = file.toAbsolutePath().normalize();
        String text = SharedWriter.unwritten(file);
        if (text == null && !java.nio.file.Files.exists(file)) {
            UNREAD.remove(key);
            return null;
        }
        for (int attempt = 0; text == null; attempt++) {
            try {
                text = java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.nio.charset.CharacterCodingException badBytes) {
                break;
            } catch (java.io.IOException held) {
                // Held by another program (a scanner, an editor): not broken, and not to be saved over unread.
                UNREAD.add(key);
                if (attempt >= 2) {
                    ModLog.get("killer560smod-config").warn("[Config] {} could not be read ({}); defaults for now and it is "
                            + "not saved over this session", file.getFileName(), held.toString());
                    return null;
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        UNREAD.remove(key);
        try {
            return com.google.gson.JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            backupBroken(file);
            noticeBroken(file);
            return null;
        }
    }

    /** Files whose last read failed with an IOException: {@link #write} leaves them alone until a read succeeds. */
    private static final java.util.Set<java.nio.file.Path> UNREAD = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** False while the file's last read failed (held by another program): a save would replace settings never read. */
    public static boolean writable(java.nio.file.Path file) {
        return UNREAD.isEmpty() || !UNREAD.contains(file.toAbsolutePath().normalize());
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
                    ModChat.text("A copy was kept in config/killer560/retired."));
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

    /** Writes the object pretty-printed, creating the folder first; never waits for a disk that hangs ({@link SharedWriter#writeSettings}). */
    public static void write(java.nio.file.Path file, JsonObject obj) {
        if (!writable(file)) return;
        String text = PRETTY.toJson(obj);
        SharedWriter.writeSettings(file, text, () -> com.killer560.hub.bugreport.EventLog.configSaved(file, text));
    }

    /** The same for text the caller made. None of it goes into the bug report's event list: for passwords and other players' data. */
    public static void write(java.nio.file.Path file, String text) {
        if (writable(file)) SharedWriter.writeSettings(file, text, null);
    }
}
