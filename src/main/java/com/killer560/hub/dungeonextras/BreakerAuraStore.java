package com.killer560.hub.dungeonextras;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ConfigJson;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Swappable Breaker Aura configs, following {@code ap3/Ap3Store}: each is its own file in
 * {@code config/killer560/dungeons/breakeraura/killer560smod-breakeraura/}, selected by {@link DungeonExtrasConfig#getBreakerAuraConfigFile()}
 * and driven by {@link BreakerAuraConfigScreen}. A config holds only the PICKED BLOCKS; loading is defensive, and a file whose
 * parse fails is copied aside as {@code <name>.broken.json} and never saved over.
 */
public final class BreakerAuraStore {

    private static final Logger LOGGER = ModLog.get("killer560smod-breakeraura");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** The folder every config file lives in, inside the config dir. */
    private static final String FOLDER_NAME = "killer560smod-breakeraura";
    /** The config in use until one is chosen. */
    public static final String DEFAULT_CONFIG_NAME = "default.json";
    private static final String JSON = ".json";
    /** A file that failed to parse is copied aside as {@code <name>.broken.json}; those never show in the chooser. */
    private static final String BROKEN_SUFFIX = ".broken.json";
    /** Letters, digits, space, dash, underscore, dot - a name Windows, Discord and Notepad all agree on. */
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9 _\\-.]+");
    public static final int MAX_CONFIG_NAME = 40;
    private static final int FORMAT_VERSION = 1;

    // Proportionate caps for a friend's file, not a network input.
    /** A whole floor's worth of walls, picked block by block, with headroom to spare. */
    public static final int MAX_PICKED = 4000;
    /** Real dungeon instances sit well inside this; anything past it is garbage (or a hand-edit typo). */
    public static final long MAX_ABS_COORD = 30_000_000L;
    public static final long MIN_Y = -2048L;
    public static final long MAX_Y = 2048L;

    private static BreakerAuraStore instance;
    /** The file {@link #load} last read, so a profile apply re-reads only when the selected file changed. */
    private static Path loadedFile;

    private final LinkedHashSet<String> picked = new LinkedHashSet<>();
    /** Set when the last load could not parse the file: {@link #save()} refuses to overwrite it until a load succeeds or the
     *  user explicitly picks/unpicks a block. */
    private boolean parseFailed;
    /** File hash and the picks as of the last load or save: a save merges onto a file changed outside the game. */
    private Integer diskHash;
    private final java.util.Set<String> baseline = new java.util.HashSet<>();
    /** Bumped on every load, select and pick/unpick/clear: the renderer and the planner cache off this rather than the Set's
     *  identity, since a config switch reloads INTO the same Set. See {@code BreakerAuraFeature#selectedBlocks}. */
    private static int version;

    private BreakerAuraStore() {
    }

    public static BreakerAuraStore getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Bumped on every mutation of the active config (load, select, pick, unpick, clear). */
    public static int version() {
        return version;
    }

    /** The folder every config file lives in (the tab's "Open Folder" button). Not created here (that would make an empty
     *  folder at every boot); each write makes it. */
    public static Path directory() {
        return ModPaths.config(FOLDER_NAME);
    }

    /** The config file in use: {@link DungeonExtrasConfig#getBreakerAuraConfigFile()} inside {@link #directory()}. */
    public static Path file() {
        return directory().resolve(DungeonExtrasConfig.getInstance().getBreakerAuraConfigFile());
    }

    /** {@code /breakeraura reload}: re-read the file, replacing what is in memory. */
    public static void reload() {
        load();
    }

    /** Profile apply: the configs are shared by every profile, so only a different selected file is re-read. */
    public static void reloadIfSwitched() {
        if (!file().equals(loadedFile)) {
            load();
        }
    }

    /** Every config file in the folder by name ({@code *.json}, the broken backups left out), sorted, and always
     *  including the one in use even when it is not on disk yet (it is written on the first pick/save). */
    public static List<String> listConfigNames() {
        List<String> out = new ArrayList<>();
        try (var stream = Files.isDirectory(directory()) ? Files.list(directory()) : java.util.stream.Stream.<Path>empty()) {
            stream.forEach(p -> {
                String name = p.getFileName().toString();
                if (Files.isRegularFile(p) && name.toLowerCase(Locale.ROOT).endsWith(JSON)
                        && !name.toLowerCase(Locale.ROOT).endsWith(BROKEN_SUFFIX)
                        && validateConfigName(name) == null) {
                    out.add(name);
                }
            });
        } catch (Exception e) {
            LOGGER.warn("[BreakerAura] Could not list {}", directory(), e);
        }
        String active = DungeonExtrasConfig.getInstance().getBreakerAuraConfigFile();
        if (out.stream().noneMatch(n -> n.equalsIgnoreCase(active))) {
            out.add(active);
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** Trims, strips control characters and adds {@code .json} when it is missing; null for nothing at all. */
    public static String normalizeConfigName(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.strip().replaceAll("[\\p{Cntrl}]", "");
        if (t.isEmpty()) {
            return null;
        }
        if (!t.toLowerCase(Locale.ROOT).endsWith(JSON)) {
            t = t + JSON;
        }
        return t;
    }

    /**
     * Why {@code name} (already {@link #normalizeConfigName normalized}) cannot be a config file name, or null
     * when it can: a plain file name only - no separators, no "..", no leading dot, safe characters, a sane
     * length. This is the only rule between a typed name and a path under the config folder.
     */
    public static String validateConfigName(String name) {
        if (name == null || name.isBlank()) {
            return "Type a name first.";
        }
        String stem = name.substring(0, name.length() - JSON.length());
        if (stem.isBlank()) {
            return "Type a name first.";
        }
        if (stem.length() > MAX_CONFIG_NAME) {
            return "Keep it under " + MAX_CONFIG_NAME + " characters.";
        }
        if (name.contains("/") || name.contains("\\") || name.contains("..") || stem.startsWith(".")
                || !SAFE_NAME.matcher(name).matches()) {
            return "Letters, digits, spaces, - _ and . only.";
        }
        return name.toLowerCase(Locale.ROOT).endsWith(BROKEN_SUFFIX) ? "That name is reserved for backups." : null;
    }

    /**
     * Creates an EMPTY config called {@code rawName} and switches to it. Refuses (with the reason) a bad name or
     * one that already exists - case-insensitively, since the folder is on a Windows disk. @return the error, or
     * null on success.
     */
    public static String createConfig(String rawName) {
        String name = normalizeConfigName(rawName);
        String error = validateConfigName(name);
        if (error != null) {
            LOGGER.info("[BreakerStore] create refused: name={} reason={}", name, error);
            return error;
        }
        for (String existing : listConfigNames()) {
            if (existing.equalsIgnoreCase(name)) {
                LOGGER.info("[BreakerStore] create refused: name={} reason=a config called {} already exists", name, existing);
                return "A config called " + existing + " already exists.";
            }
        }
        Path file = directory().resolve(name);
        if (Files.exists(file)) {
            LOGGER.info("[BreakerStore] create refused: name={} reason=a file of that name already exists", name);
            return "A file called " + name + " already exists.";
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(emptyRoot()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[BreakerAura] Could not create {}", file, e);
            return "Could not write the file (see the log).";
        }
        LOGGER.info("[BreakerAura] Created config {}", name);
        select(name);
        return null;
    }

    /**
     * Deletes a config that is NOT the one in use. It refuses the two ways a delete would go wrong silently: the active config
     * (switch away first) and the last one left. @return the error, or null on success.
     */
    public static String delete(String rawName) {
        String name = normalizeConfigName(rawName);
        if (name == null) {
            return "Type a name first.";
        }
        List<String> names = listConfigNames();
        String match = names.stream().filter(n -> n.equalsIgnoreCase(name)).findFirst().orElse(null);
        if (match == null) {
            LOGGER.info("[BreakerStore] delete refused: name={} reason=no such config ({} known)", name, names.size());
            return "No config called " + name + ".";
        }
        String active = DungeonExtrasConfig.getInstance().getBreakerAuraConfigFile();
        if (match.equalsIgnoreCase(active)) {
            LOGGER.info("[BreakerStore] delete refused: name={} reason=it is the active config", match);
            return "Switch to a different config before deleting " + match + ".";
        }
        if (names.size() <= 1) {
            LOGGER.info("[BreakerStore] delete refused: name={} reason=it is the only config", match);
            return "That is the only config - nothing to delete.";
        }
        try {
            Files.deleteIfExists(directory().resolve(match));
        } catch (Exception e) {
            LOGGER.warn("[BreakerAura] Could not delete {}", match, e);
            return "Could not delete the file (see the log).";
        }
        LOGGER.info("[BreakerAura] Deleted config {}", match);
        return null;
    }

    /** Switches to the config {@code name} (a name from {@link #listConfigNames()}): persisted, then loaded. */
    public static void select(String name) {
        String clean = normalizeConfigName(name);
        if (clean == null || validateConfigName(clean) != null) {
            LOGGER.info("[BreakerStore] select ignored: name={} reason={}", clean,
                    clean == null ? "empty name" : validateConfigName(clean));
            return;
        }
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        if (clean.equalsIgnoreCase(cfg.getBreakerAuraConfigFile())) {
            LOGGER.info("[BreakerStore] select ignored: name={} reason=already the active config", clean);
            return;
        }
        cfg.setBreakerAuraConfigFile(clean);
        cfg.save();
        LOGGER.info("[BreakerAura] Config file: {}", clean);
        load();
    }

    /** The skeleton every config file starts from - what a fresh install would write on its first save. */
    private static JsonObject emptyRoot() {
        JsonObject root = new JsonObject();
        root.addProperty("version", FORMAT_VERSION);
        root.addProperty("note", "Breaker Aura - which blocks THIS config breaks, as \"x,y,z\" world positions. "
                + "Pick/unpick in-game with the Pick Block key, or hand-edit this list, then Reload.");
        root.add("picked", new JsonArray());
        return root;
    }

    /**
     * The picks already saved in {@link DungeonExtrasConfig#getBreakerAuraSelected()}, copied into {@code default.json} once.
     * The old field stays put and is never read again once the copy exists; nothing is written when there is nothing to preserve.
     */
    private static void migrateLegacyPicks() {
        try {
            Path target = directory().resolve(DEFAULT_CONFIG_NAME);
            if (Files.exists(target)) {
                return; // already migrated (or a real default.json) - the usual case, left silent
            }
            Set<String> legacy = DungeonExtrasConfig.getInstance().getBreakerAuraSelected();
            if (legacy.isEmpty()) {
                LOGGER.info("[BreakerStore] legacy migration skipped: no {} and no old picks to copy", DEFAULT_CONFIG_NAME);
                return;
            }
            JsonObject root = emptyRoot();
            JsonArray arr = new JsonArray();
            int n = 0;
            for (String k : legacy) {
                if (n >= MAX_PICKED) {
                    break;
                }
                String clean = validateKey(k);
                if (clean != null) {
                    arr.add(clean);
                    n++;
                }
            }
            root.add("picked", arr);
            Files.createDirectories(target.getParent());
            Files.writeString(target, GSON.toJson(root), StandardCharsets.UTF_8);
            LOGGER.info("[BreakerAura] Migrated {} pick(s) from the old settings file into {}/{}",
                    n, FOLDER_NAME, DEFAULT_CONFIG_NAME);
        } catch (Exception e) {
            LOGGER.warn("[BreakerAura] Could not migrate the old picked blocks", e);
        }
    }

    public static void load() {
        SharedWriter.drain(3000); // a save queued just before (reload, profile apply) is on disk first
        migrateLegacyPicks();
        BreakerAuraStore store = new BreakerAuraStore();
        Path file = file();
        loadedFile = file;
        String fileName = file.getFileName().toString();
        if (!Files.exists(file)) {
            LOGGER.info("[BreakerStore] load: file={} not on disk yet, starting with 0 picks (written on the first save)",
                    fileName);
        }
        if (Files.exists(file)) {
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                store.diskHash = text.hashCode();
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                JsonArray arr = ConfigJson.getArray(root, "picked");
                int skippedBad = 0;
                int entries = arr != null ? arr.size() : 0;
                if (arr == null) {
                    LOGGER.info("[BreakerStore] load: file={} has no \"picked\" array, 0 picks", fileName);
                }
                if (arr != null) {
                    for (JsonElement el : arr) {
                        if (store.picked.size() >= MAX_PICKED) {
                            LOGGER.warn("[BreakerAura] More than {} picks in {} - the rest were ignored", MAX_PICKED, fileName);
                            break;
                        }
                        if (el == null || !el.isJsonPrimitive()) {
                            skippedBad++;
                            continue;
                        }
                        String clean = validateKey(el.getAsString());
                        if (clean != null) {
                            store.picked.add(clean);
                        } else {
                            skippedBad++;
                        }
                    }
                }
                LOGGER.info("[BreakerAura] Loaded {} pick(s) from {}", store.picked.size(), fileName);
                store.baseline.addAll(store.picked);
                LOGGER.info("[BreakerStore] load: file={} entries={} loaded={} malformed/out-of-range skipped={}"
                        + " duplicates/over-cap={}", fileName, entries, store.picked.size(), skippedBad,
                        Math.max(0, entries - skippedBad - store.picked.size()));
            } catch (Exception e) {
                store.parseFailed = true;
                store.picked.clear();
                LOGGER.warn("[BreakerAura] Failed to parse {} - backing it up, nothing will be saved over it", fileName, e);
                try {
                    Path backup = file.resolveSibling(brokenName(fileName));
                    if (!Files.exists(backup)) {
                        // One backup per broken file, not one per reload - see Ap3Store.
                        Files.copy(file, backup);
                    } else if (Files.mismatch(file, backup) != -1L) {
                        // A DIFFERENT corruption than the one already kept: keep it too, so it is not silently lost
                        // the moment a pick clears parseFailed and saves over it.
                        Files.copy(file, file.resolveSibling(stem(fileName) + ".broken-" + System.currentTimeMillis() + ".json"));
                    }
                } catch (Exception backupError) {
                    LOGGER.warn("[BreakerAura] Could not back up the unreadable config file", backupError);
                }
            }
        }
        instance = store;
        version++;
        LOGGER.info("[BreakerStore] load done: file={} picks={} parseFailed={} version={}", fileName,
                store.picked.size(), store.parseFailed, version);
    }

    /** Writes every pick. Refuses while the file on disk failed to parse and nothing has changed since, so a
     *  half-downloaded file from a friend can't be replaced by an empty one behind the user's back. */
    public void save() {
        Path file = file();
        String fileName = file.getFileName().toString();
        if (parseFailed) {
            LOGGER.warn("[BreakerAura] Not saving {}: the file on disk could not be parsed (see {})", fileName, brokenName(fileName));
            return;
        }
        LinkedHashSet<String> snap = new LinkedHashSet<>(picked);
        SharedWriter.submit(() -> persist(file, snap));
    }

    /** Writer thread (the file read, merge and write never run on the client thread). When the file changed outside the
     *  game since this store last read or wrote it, the picks are the disk's, minus what this game removed, plus what it
     *  added; {@link #adopt} puts them into memory. */
    private synchronized void persist(Path file, LinkedHashSet<String> snap) {
        try {
            Files.createDirectories(file.getParent());
            LinkedHashSet<String> merged = snap;
            String text = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
            if (text != null && (diskHash == null || diskHash != text.hashCode())) {
                JsonArray arr = ConfigJson.getArray(JsonParser.parseString(text).getAsJsonObject(), "picked");
                if (arr != null) {
                    merged = new LinkedHashSet<>();
                    for (JsonElement el : arr) {
                        String k = el != null && el.isJsonPrimitive() ? validateKey(el.getAsString()) : null;
                        if (k != null && (snap.contains(k) || !baseline.contains(k)) && merged.size() < MAX_PICKED) {
                            merged.add(k);
                        }
                    }
                    for (String k : snap) {
                        if (!baseline.contains(k) && merged.size() < MAX_PICKED) {
                            merged.add(k);
                        }
                    }
                }
            }
            JsonObject root = emptyRoot();
            JsonArray out = new JsonArray();
            merged.forEach(out::add);
            root.add("picked", out);
            String text2 = GSON.toJson(root);
            Files.writeString(file, text2, StandardCharsets.UTF_8);
            diskHash = text2.hashCode();
            baseline.clear();
            baseline.addAll(merged);
            LOGGER.info("[BreakerStore] saved: file={} picks={}", file.getFileName(), merged.size());
            if (!merged.equals(snap)) {
                LOGGER.info("[BreakerStore] the file changed outside the game: merged");
                LinkedHashSet<String> m = merged;
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    if (picked.equals(snap)) {
                        picked.clear();
                        picked.addAll(m);
                    }
                });
            }
        } catch (Exception e) {
            LOGGER.warn("[BreakerAura] Failed to save {}", file.getFileName(), e);
        }
    }

    /** {@code default.json} -> {@code default.broken.json}. */
    private static String stem(String fileName) {
        return fileName.toLowerCase(Locale.ROOT).endsWith(JSON)
                ? fileName.substring(0, fileName.length() - JSON.length()) : fileName;
    }

    private static String brokenName(String fileName) {
        return stem(fileName) + BROKEN_SUFFIX;
    }

    /** Every pick in the active config, as {@code "x,y,z"} keys, as a snapshot copy so a caller iterating never sees a change.
     *  Mutate through {@link #addPick}/{@link #removePick}/{@link #clear}. */
    public Set<String> pickedKeys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(picked));
    }

    public boolean isPicked(String key) {
        return key != null && picked.contains(key);
    }

    /** @return true if it was added (false if it was already picked, malformed, or the cap is reached). */
    public boolean addPick(String key) {
        String clean = validateKey(key);
        if (clean == null || picked.contains(clean) || picked.size() >= MAX_PICKED) {
            LOGGER.info("[BreakerStore] pick refused: key={} reason={} picks={}", key,
                    clean == null ? "malformed or out of range" : picked.contains(clean) ? "already picked"
                            : "cap of " + MAX_PICKED + " reached", picked.size());
            return false;
        }
        picked.add(clean);
        parseFailed = false; // an explicit pick is the user's own decision to start over on a recovered store
        version++;
        LOGGER.info("[BreakerStore] picked: key={} picks={}", clean, picked.size());
        return true;
    }

    /** @return true if it was picked and is now removed. */
    public boolean removePick(String key) {
        boolean removed = key != null && picked.remove(key);
        if (removed) {
            parseFailed = false;
            version++;
            LOGGER.info("[BreakerStore] unpicked: key={} picks={}", key, picked.size());
        }
        return removed;
    }

    /** Forgets every pick in the active config - the tab's "Clear Picked" button and {@code /breakeraura clear}.
     *  @return how many were cleared. */
    public int clear() {
        int n = picked.size();
        picked.clear();
        parseFailed = false;
        version++;
        LOGGER.info("[BreakerStore] cleared: {} pick(s) removed", n);
        return n;
    }

    /** {@code "x,y,z"} -> the same string re-normalized (trimmed, no leading zeros/whitespace quirks), or null for
     *  anything that isn't three finite ints inside a sane world - garbage in a hand-edited or shared file must
     *  never explode the rest of the pick list. */
    static String validateKey(String raw) {
        if (raw == null) {
            return null;
        }
        String[] a = raw.trim().split(",");
        if (a.length != 3) {
            return null;
        }
        try {
            long x = Long.parseLong(a[0].trim());
            long y = Long.parseLong(a[1].trim());
            long z = Long.parseLong(a[2].trim());
            if (Math.abs(x) > MAX_ABS_COORD || y < MIN_Y || y > MAX_Y || Math.abs(z) > MAX_ABS_COORD) {
                return null;
            }
            return x + "," + y + "," + z;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
