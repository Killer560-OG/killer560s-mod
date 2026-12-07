package com.killer560.hub.ap3;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ConfigJson;
import net.minecraft.core.Direction;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * All AP3 chains, in ONE shareable file - the same rule as Auto Routes (killer560: "I am fine with it being a json
 * file as long as it is easy to edit in notepad and share really easily. I should only have to share one file.").
 * Settings live in their own file ({@link Ap3Config}), so this one is nothing but chains.
 * <p>
 * <b>Which file</b> (killer560, 2026-09-21: "I should be able to click into it and select any of the ap3's in my
 * folder, and create new ones"): every chains file lives in {@code config/killer560/dungeons/ap3/killer560smod-ap3/} and exactly one of them
 * is in use at a time - {@link Ap3Config#getChainsFile()}, {@code default.json} until he picks another. The old
 * single file {@code config/killer560/dungeons/ap3/killer560smod-ap3.json} is copied into the folder as {@code default.json} the first time
 * the folder has no such file, and left where it was. {@link #listConfigNames()}, {@link #select} and
 * {@link #createConfig} are what the "Choose AP3 Config" screen drives.
 * <p>
 * Layout, chosen so a person can find a node, nudge it and {@code /ap3 reload}:
 * <pre>
 * { "version": 2,
 *   "chains": {
 *     "BOSS":      { "class": "",     "nodes": [ { "type": "ALIGN", "x": 100.5, "y": 110.0, "z": 60.5, "width": 3.0, "length": 3.0 }, ... ] },
 *     "BOSS:MAGE": { "class": "MAGE", "nodes": [ ... ] }
 *   } }
 * </pre>
 * There is one chain for the whole boss room (2026-09-23, {@link Ap3Area}). A file from before that has a chain per
 * area - {@code "S1"}, {@code "S3"}, {@code "P1"}, each with {@code "phase"}/{@code "section"} - and every one of
 * them loads: they all name this area, so their nodes are MERGED into the one chain and the file is rewritten in
 * the new form on the next save. Their {@code "phase"}/{@code "section"} properties are read past.
 * <p>
 * <b>Version 1 -> 2 (the 2026-09-20 node rework)</b>, applied on load so a chain he already recorded keeps working:
 * {@code LINE} loads as {@code ALIGN}, {@code AXIS_LINE} as {@code AXIS_ALIGN} (its FRONT/LEFT/RIGHT wall turned into
 * the world side nearest that direction), {@code LEAP_DETECTOR} as {@code LEAP_COUNTER}; a {@code WAIT} node becomes
 * the {@code wait:} modifier of the node before it (a leading WAIT becomes a STOP carrying the wait); a
 * {@code BREAKER} node is dropped (Breaker Aura does that job now). Every migration is logged and reported once in
 * chat ({@link #consumeMigrationNotes}), and the file is rewritten in the new form the next time anything saves.
 * <p>
 * Loading is defensive because this file is meant to be handed around: chain/node counts and string lengths are
 * capped, NaN/infinite/absurd coordinates are dropped, a malformed node is skipped (the rest of the chain loads),
 * and a file whose parse fails is copied aside as {@code <name>.broken.json} (a later, different corruption as
 * {@code <name>.<millis>.broken.json}) and never saved over - the same rule {@code autoroutes/RouteStore} follows
 * after its 2026-09-16 review.
 */
public final class Ap3Store {

    private static final Logger LOGGER = ModLog.get("killer560smod-ap3");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** The folder every chains file lives in, inside the config dir. */
    private static final String FOLDER_NAME = "killer560smod-ap3";
    /** Where the one file used to be (config dir root); migrated into the folder, never written again. */
    private static final String LEGACY_FILE_NAME = "killer560smod-ap3.json";
    /** The chains file in use until one is chosen. */
    public static final String DEFAULT_CONFIG_NAME = com.killer560.hub.profiles.SharedContent.AP3_DEFAULT_FILE;
    private static final String JSON = ".json";
    /** A file that failed to parse is copied aside as {@code <name>.broken.json}; those never show in the chooser. */
    private static final String BROKEN_SUFFIX = ".broken.json";
    /** Letters, digits, space, dash, underscore, dot - a name Windows, Discord and Notepad all agree on. */
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9 _\\-.]+");
    public static final int MAX_CONFIG_NAME = 40;
    private static final int FORMAT_VERSION = 2;

    // Proportionate caps for a friend's file, not a network input.
    /** 1 area x (1 class-less + 5 classes) = 6 real chains; the rest is headroom for hand edits and for the
     *  per-area keys an older file still uses before they are merged on load. */
    public static final int MAX_CHAINS = 64;
    public static final int MAX_IGN = 16;
    /** The boss arena is well inside +-300; anything past this is garbage. */
    public static final double MAX_ABS_COORD = 1024.0;

    private static Ap3Store instance;
    /** The file {@link #load} last read, so a profile apply re-reads only when the selected file changed. */
    private static Path loadedFile;

    private final Map<String, Ap3Chain> chains = new LinkedHashMap<>();
    /** Set when the last load could not parse the file: {@link #save()} refuses to overwrite it until a load succeeds
     *  or the user explicitly makes a change (which starts from the recovered/empty state they can see). */
    private boolean parseFailed;
    /** File hash and each chain's JSON as of the last load or save: a save merges onto a file changed outside the game
     *  (this game's changed chains win, a chain it deleted stays deleted, the rest take the disk's version). */
    private Integer diskHash;
    private final Map<String, String> baseline = new HashMap<>();
    /** One line per node the version-1 migration changed or dropped; shown once in chat, then cleared. */
    private final List<String> migrationNotes = new ArrayList<>();

    private Ap3Store() {
    }

    public static Ap3Store getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The folder every chains file lives in (the tab's "Open Folder" button); created if missing. */
    public static Path directory() {
        Path dir = ModPaths.config(FOLDER_NAME);
        try {
            Files.createDirectories(dir);
        } catch (Exception ignored) {
        }
        seedBuiltinRoutes();
        return dir;
    }

    /** The chains file in use: {@link Ap3Config#getChainsFile()} inside {@link #directory()}. */
    public static Path file() {
        return directory().resolve(Ap3Config.getInstance().getChainsFile());
    }

    /** Profile apply: the chains are shared by every profile (profshare-1112), so only a different selected file is
     *  re-read; the same one is left alone, and a running chain with it. */
    public static void reloadIfSwitched() {
        if (!file().equals(loadedFile)) {
            reload();
        }
    }

    /** {@code /ap3 reload}: re-read the file, replacing what is in memory. Stops a running chain first rather than
     *  swapping the node list out from under the executor. */
    public static void reload() {
        if (Ap3Executor.isRunning()) {
            Ap3Executor.stop("chains reloaded");
        }
        load();
        Ap3Feature.onChainsReloaded();
    }

    /** Every chains file in the folder by name ({@code *.json}, the broken backups left out), sorted, and always
     *  including the one in use even when it is not on disk yet (it is written on the first save). */
    public static List<String> listConfigNames() {
        List<String> out = new ArrayList<>();
        try (var stream = Files.list(directory())) {
            stream.forEach(p -> {
                String name = p.getFileName().toString();
                if (Files.isRegularFile(p) && name.toLowerCase(Locale.ROOT).endsWith(JSON)
                        && !name.toLowerCase(Locale.ROOT).endsWith(BROKEN_SUFFIX)
                        && validateConfigName(name) == null) {
                    out.add(name);
                }
            });
        } catch (Exception e) {
            LOGGER.warn("[AP3] Could not list {}", directory(), e);
        }
        String active = Ap3Config.getInstance().getChainsFile();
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
     * Why {@code name} (already {@link #normalizeConfigName normalized}) cannot be a chains file name, or null when
     * it can: a plain file name only - no separators, no "..", no leading dot, safe characters, a sane length. This
     * is the only rule between a typed name and a path under the config folder.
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
     * Creates an EMPTY chains file called {@code rawName} and switches to it. Refuses (with the reason) a bad name or
     * one that already exists - case-insensitively, since the folder is on a Windows disk. @return the error, or
     * null on success.
     */
    public static String createConfig(String rawName) {
        String name = normalizeConfigName(rawName);
        String error = validateConfigName(name);
        if (error != null) {
            return error;
        }
        for (String existing : listConfigNames()) {
            if (existing.equalsIgnoreCase(name)) {
                return "A config called " + existing + " already exists.";
            }
        }
        Path file = directory().resolve(name);
        if (Files.exists(file)) {
            return "A file called " + name + " already exists.";
        }
        try {
            Files.writeString(file, GSON.toJson(emptyRoot()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[AP3] Could not create {}", file, e);
            return "Could not write the file (see the log).";
        }
        LOGGER.info("[AP3] Created chains file {}", name);
        select(name);
        return null;
    }

    /** Switches to the chains file {@code name} (a name from {@link #listConfigNames()}): persisted, then loaded
     *  exactly as {@code /ap3 reload} would. A running chain is stopped first. */
    public static void select(String name) {
        String clean = normalizeConfigName(name);
        if (clean == null || validateConfigName(clean) != null) {
            return;
        }
        Ap3Config cfg = Ap3Config.getInstance();
        if (clean.equalsIgnoreCase(cfg.getChainsFile())) {
            return;
        }
        if (Ap3Executor.isRunning()) {
            Ap3Executor.stop("chains file changed");
        }
        cfg.setChainsFile(clean);
        cfg.save();
        LOGGER.info("[AP3] Chains file: {}", clean);
        load();
        Ap3Feature.onChainsReloaded();
    }

    /** The skeleton every chains file starts from - what a fresh install would write on its first save. */
    private static JsonObject emptyRoot() {
        JsonObject root = new JsonObject();
        root.addProperty("version", FORMAT_VERSION);
        root.addProperty("note", "AP3 - one chain for the whole boss room, optionally per class, absolute coordinates. "
                + "Node types: ALIGN, AXIS_ALIGN, WALK, RUN, LEAP, LEAP_COUNTER, TERMINAL, STOP, LOOK, BOOM, STOPWATCH, JUMP, EDGE, BLOCK. "
                + "Every node has a trigger box (width x length), and the modifiers waitAfterMs / jump / ss. Edit, then /ap3 reload.");
        root.add("chains", new JsonObject());
        return root;
    }

    private static boolean seeded;

    /** Built-in routes (resource {@code ap3-routes/index.txt}, one file name per line) are copied into the folder once
     *  each: never over a file of that name, and a deleted one stays deleted (names are remembered in seeded.txt). */
    private static void seedBuiltinRoutes() {
        if (seeded) {
            return;
        }
        seeded = true;
        try {
            Path dir = directory();
            Path memo = dir.resolve("seeded.txt");
            List<String> done = Files.isRegularFile(memo) ? new ArrayList<>(Files.readAllLines(memo, StandardCharsets.UTF_8)) : new ArrayList<>();
            String base = "/assets/killer560smod/ap3-routes/";
            byte[] idx;
            try (var in = Ap3Store.class.getResourceAsStream(base + "index.txt")) {
                if (in == null) {
                    return;
                }
                idx = in.readAllBytes();
            }
            boolean changed = false;
            for (String name : new String(idx, StandardCharsets.UTF_8).split("\\R")) {
                name = name.strip();
                if (name.isEmpty() || done.contains(name) || validateConfigName(name) != null) {
                    continue;
                }
                Path target = dir.resolve(name);
                if (!Files.exists(target)) {
                    try (var in = Ap3Store.class.getResourceAsStream(base + name)) {
                        if (in != null) {
                            Files.copy(in, target);
                        }
                    }
                }
                done.add(name);
                changed = true;
            }
            if (changed) {
                Files.write(memo, done, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            LOGGER.warn("[AP3] Could not add the built-in routes", e);
        }
    }

    /** The pre-folder file, copied in as {@code default.json} once so nothing he recorded is lost by the move. The
     *  original stays put (it is his to delete) and is never read again once the copy exists. */
    private static void migrateLegacyFile() {
        try {
            Path target = directory().resolve(DEFAULT_CONFIG_NAME);
            Path legacy = ModPaths.config(LEGACY_FILE_NAME);
            if (!Files.exists(target) && Files.isRegularFile(legacy)) {
                Files.copy(legacy, target);
                LOGGER.info("[AP3] Copied the old {} into {}/{}", LEGACY_FILE_NAME, FOLDER_NAME, DEFAULT_CONFIG_NAME);
            }
        } catch (Exception e) {
            LOGGER.warn("[AP3] Could not migrate the old chains file", e);
        }
    }

    public static void load() {
        SharedWriter.drain(3000); // a save queued just before (reload, profile apply) is on disk first
        migrateLegacyFile();
        Ap3Store store = new Ap3Store();
        Path file = file();
        loadedFile = file;
        String fileName = file.getFileName().toString();
        if (Files.exists(file)) {
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                store.diskHash = text.hashCode();
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                int version = ConfigJson.getInt(root, "version", 1);
                JsonObject chainsObj = ConfigJson.getObject(root, "chains");
                if (chainsObj != null) {
                    for (String key : chainsObj.keySet()) {
                        if (store.chains.size() >= MAX_CHAINS) {
                            LOGGER.warn("[AP3] More than {} chains in {} - the rest were ignored", MAX_CHAINS, fileName);
                            break;
                        }
                        JsonObject chainObj = ConfigJson.getObject(chainsObj, key);
                        if (chainObj == null) {
                            continue;
                        }
                        try {
                            Ap3Chain chain = store.readChain(key, chainObj, version);
                            if (chain != null && !chain.isEmpty()) {
                                // MERGED, not replaced. A file written before the boss room became one area has a
                                // chain per section ("S1", "S3", ...), and they all key to the same chain now, so
                                // putting them would keep only the last one read and silently lose his work.
                                Ap3Chain existing = store.chains.get(chain.key());
                                if (existing == null) {
                                    store.chains.put(chain.key(), chain);
                                } else {
                                    existing.nodes().addAll(chain.nodes());
                                    store.migrationNotes.add(
                                            "merged \"" + key + "\" into " + existing.key() + " (one chain for the whole boss room)");
                                }
                            }
                        } catch (Exception e) {
                            LOGGER.warn("[AP3] Skipping unreadable chain \"{}\": {}", key, e.toString());
                        }
                    }
                }
                LOGGER.info("[AP3] Loaded {} chain(s) from {} (file version {})", store.chains.size(), fileName, version);
                store.snapshot();
                for (String note : store.migrationNotes) {
                    LOGGER.warn("[AP3] Migration: {}", note);
                }
            } catch (Exception e) {
                store.parseFailed = true;
                store.chains.clear();
                LOGGER.warn("[AP3] Failed to parse {} - backing it up, nothing will be saved over it", fileName, e);
                try {
                    // One backup per broken file, not one per reload: /ap3 reload and every profile switch come
                    // back through here, and the original is already safe after the first copy.
                    Path backup = file.resolveSibling(brokenName(fileName));
                    if (!Files.exists(backup)) {
                        Files.copy(file, backup);
                    } else if (Files.mismatch(file, backup) != -1L) {
                        // A DIFFERENT corruption than the one already kept. Skipping it meant the next edit cleared
                        // parseFailed and saved straight over it, losing the file with no backup (RouteStore's
                        // 2026-09-16 fix). Still ends in .broken.json, so the chooser keeps hiding it.
                        String stem = brokenName(fileName);
                        stem = stem.substring(0, stem.length() - BROKEN_SUFFIX.length());
                        Files.copy(file, file.resolveSibling(stem + "." + System.currentTimeMillis() + BROKEN_SUFFIX));
                    }
                } catch (Exception backupError) {
                    LOGGER.warn("[AP3] Could not back up the unreadable chains file", backupError);
                }
            }
        }
        instance = store;
    }

    /** Writes every chain. Refuses while the file on disk failed to parse and nothing has been changed since, so a
     *  half-downloaded file from a friend can't be replaced by an empty one behind the user's back. */
    public void save() {
        Path file = file();
        String fileName = file.getFileName().toString();
        if (parseFailed) {
            LOGGER.warn("[AP3] Not saving {}: the file on disk could not be parsed (see {})", fileName, brokenName(fileName));
            return;
        }
        Map<String, String> snap = new LinkedHashMap<>();
        chains.forEach((k, c) -> snap.put(k, writeChain(c).toString()));
        SharedWriter.submit(() -> persist(file, snap));
    }

    private void snapshot() {
        baseline.clear();
        chains.forEach((k, c) -> baseline.put(k, writeChain(c).toString()));
    }

    /** Writer thread (the file read, merge and write never run on the client thread). When the file changed outside the
     *  game since this store last read or wrote it: chains this game changed win, one it deleted stays deleted, every
     *  other chain takes the disk's version (put into memory by {@link #adopt}; a running chain is not stopped). */
    private synchronized void persist(Path file, Map<String, String> snap) {
        try {
            Files.createDirectories(file.getParent());
            Map<String, String> merged = new LinkedHashMap<>(snap);
            Map<String, String> adopted = new LinkedHashMap<>();
            List<String> removed = new ArrayList<>();
            int version = 1;
            String text = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
            if (text != null && (diskHash == null || diskHash != text.hashCode())) {
                JsonObject diskRoot = JsonParser.parseString(text).getAsJsonObject();
                version = ConfigJson.getInt(diskRoot, "version", 1);
                JsonObject disk = ConfigJson.getObject(diskRoot, "chains");
                if (disk != null) {
                    for (String key : disk.keySet()) {
                        JsonObject obj = ConfigJson.getObject(disk, key);
                        boolean mine = snap.containsKey(key);
                        if (obj == null || (mine ? !snap.get(key).equals(baseline.get(key))
                                : baseline.containsKey(key) || merged.size() >= MAX_CHAINS)) {
                            continue; // changed here, or deleted here: this game's version stands
                        }
                        String json = obj.toString();
                        if (!json.equals(snap.get(key))) {
                            merged.put(key, json);
                            adopted.put(key, json);
                        }
                    }
                    for (Map.Entry<String, String> e : snap.entrySet()) {
                        if (!disk.has(e.getKey()) && e.getValue().equals(baseline.get(e.getKey()))) {
                            merged.remove(e.getKey()); // untouched here, deleted outside the game
                            removed.add(e.getKey());
                        }
                    }
                }
            }
            JsonObject root = emptyRoot();
            JsonObject chainsObj = new JsonObject();
            merged.forEach((k, v) -> chainsObj.add(k, JsonParser.parseString(v)));
            root.add("chains", chainsObj);
            String out = GSON.toJson(root);
            Files.writeString(file, out, StandardCharsets.UTF_8);
            diskHash = out.hashCode();
            baseline.clear();
            baseline.putAll(merged);
            if (!adopted.isEmpty() || !removed.isEmpty()) {
                LOGGER.info("[AP3] the file changed outside the game: merged {} chain(s) in, {} out", adopted.size(), removed.size());
                int v = version;
                net.minecraft.client.Minecraft.getInstance().execute(() -> adopt(snap, adopted, removed, v));
            }
        } catch (Exception e) {
            LOGGER.warn("[AP3] Failed to save {}", file.getFileName(), e);
        }
    }

    /** Client thread: puts the disk's chains into memory unless this game changed that chain since the snapshot. */
    private void adopt(Map<String, String> snap, Map<String, String> adopted, List<String> removed, int version) {
        adopted.forEach((k, json) -> {
            Ap3Chain cur = chains.get(k);
            if (cur == null ? !snap.containsKey(k) : writeChain(cur).toString().equals(snap.get(k))) {
                Ap3Chain c = readChain(k, JsonParser.parseString(json).getAsJsonObject(), version);
                if (c != null && !c.isEmpty()) {
                    chains.put(c.key(), c);
                }
            }
        });
        for (String k : removed) {
            Ap3Chain cur = chains.get(k);
            if (cur != null && writeChain(cur).toString().equals(snap.get(k))) {
                chains.remove(k);
            }
        }
    }

    /** {@code default.json} -> {@code default.broken.json}. */
    private static String brokenName(String fileName) {
        String stem = fileName.toLowerCase(Locale.ROOT).endsWith(JSON)
                ? fileName.substring(0, fileName.length() - JSON.length()) : fileName;
        return stem + BROKEN_SUFFIX;
    }

    /** Every chain, in file order (unmodifiable). Mutate through {@link #forAreaOrCreate}/{@link #remove}. */
    public List<Ap3Chain> chains() {
        return Collections.unmodifiableList(new ArrayList<>(chains.values()));
    }

    /** The class-less chain for an area (the one that runs for any class), or null when none is saved. Same
     *  shape as {@code RouteStore.forRoom}. */
    public Ap3Chain forArea(Ap3Area area) {
        return area == null ? null : chains.get(Ap3Chain.key(area, null));
    }

    /** The chain that should run in {@code area} when playing {@code playing}: the chain filtered to that class
     *  when one exists, else the class-less chain, else null. */
    public Ap3Chain forArea(Ap3Area area, DungeonClass playing) {
        if (area == null) {
            return null;
        }
        Ap3Chain specific = playing == null ? null : chains.get(Ap3Chain.key(area, playing));
        return specific != null ? specific : forArea(area);
    }

    /** Exactly the chain keyed (area, classFilter), or null. */
    public Ap3Chain exact(Ap3Area area, DungeonClass classFilter) {
        return area == null ? null : chains.get(Ap3Chain.key(area, classFilter));
    }

    /** The chain keyed (area, classFilter), created empty if missing (not saved until {@link #save()}). */
    public Ap3Chain forAreaOrCreate(Ap3Area area, DungeonClass classFilter) {
        String key = Ap3Chain.key(area, classFilter);
        Ap3Chain chain = chains.get(key);
        if (chain == null) {
            chain = new Ap3Chain(area, classFilter);
            chains.put(key, chain);
            parseFailed = false; // an explicit new chain is the user's own decision to start over
        }
        return chain;
    }

    /** Puts {@code chain} (the same object) back under its key - undo / redo of a clear, or of the delete that
     *  emptied it. Never replaces a different chain already under that key. @return true when it is in the store */
    public boolean restore(Ap3Chain chain) {
        if (chain == null) {
            return false;
        }
        Ap3Chain there = chains.get(chain.key());
        if (there != null) {
            return there == chain;
        }
        chains.put(chain.key(), chain);
        parseFailed = false;
        return true;
    }

    public boolean remove(Ap3Chain chain) {
        boolean removed = chain != null && chains.remove(chain.key()) != null;
        if (removed) {
            parseFailed = false;
        }
        return removed;
    }

    /** Called after an explicit user edit so a recovered/empty store may be saved again. */
    public void markEdited() {
        parseFailed = false;
    }

    public boolean lastLoadFailed() {
        return parseFailed;
    }

    /** The version-1 migration report, once: what was renamed, merged or dropped. Empty when nothing was. */
    public List<String> consumeMigrationNotes() {
        if (migrationNotes.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>(migrationNotes);
        migrationNotes.clear();
        return out;
    }

    private Ap3Chain readChain(String key, JsonObject obj, int version) {
        // The area is no longer a choice: there is one, the boss room. Any key a per-area file used ("S3",
        // "P1", "P4:TANK") names somewhere inside it, and the "phase"/"section" properties those files carried
        // describe where in the fight the nodes sit rather than which chain they belong to, so they are read
        // past rather than acted on. Chains that collide as a result are merged by the caller.
        Ap3Area area = Ap3Area.parseKey(key);
        if (area == null) {
            return null;
        }
        String cls = ConfigJson.getString(obj, "class", null);
        DungeonClass classFilter = cls == null ? Ap3Chain.parseClassFilter(key)
                : (cls.isBlank() ? null : DungeonClass.byName(cls));
        Ap3Chain chain = new Ap3Chain(area, classFilter);
        JsonArray nodes = ConfigJson.getArray(obj, "nodes");
        if (nodes != null) {
            int position = 0;
            for (JsonElement el : nodes) {
                if (el == null || !el.isJsonObject()) {
                    continue;
                }
                position++;
                try {
                    JsonObject o = el.getAsJsonObject();
                    String rawType = ConfigJson.getString(o, "type", "");
                    String typeKey = rawType.trim().toLowerCase(Locale.ROOT).replace('-', '_');
                    if (typeKey.equals("wait") || typeKey.equals("delay")) {
                        // Version 1 WAIT node -> the wait: modifier of the node before it (killer560: "modifiers,
                        // replacing the wait node"). Nothing to attach a leading wait to, so it becomes a STOP
                        // that carries it - the chain still pauses where it used to.
                        int ms = Math.max(0, ConfigJson.getInt(o, "waitMs", 1000));
                        List<Ap3Node> list = chain.nodes();
                        if (!list.isEmpty()) {
                            Ap3Node prev = list.get(list.size() - 1);
                            prev.setWaitAfterMs(prev.waitAfterMs + ms);
                            migrationNotes.add(chain.label() + ": Wait node #" + position + " (" + ms + " ms) is now wait:"
                                    + prev.waitAfterMs + " on " + prev.type.label() + " #" + list.size());
                        } else {
                            Ap3Node stop = readNode(o, version);
                            if (stop != null) {
                                stop.type = Ap3Node.Type.STOP;
                                stop.setWaitAfterMs(ms);
                                list.add(stop);
                                migrationNotes.add(chain.label() + ": leading Wait node #" + position + " is now a Stop with wait:" + ms);
                            }
                        }
                        continue;
                    }
                    if (typeKey.equals("breaker") || typeKey.equals("db") || typeKey.equals("dungeonbreaker") || typeKey.equals("dungeon_breaker")) {
                        migrationNotes.add(chain.label() + ": Breaker node #" + position + " dropped - Breaker Aura covers it now");
                        continue;
                    }
                    Ap3Node node = readNode(o, version);
                    if (node != null && node.type == Ap3Node.Type.LEAP_COUNTER) {
                        // The Leap Counter NODE became the leapcounter: suffix (2026-10-26): the same box now a Stop that
                        // waits for the same count - he stands still there, aligns still run, nothing else fires.
                        node.type = Ap3Node.Type.STOP;
                        node.setLeapCounter(node.leapCount);
                        node.clearUnusedFields();
                        migrationNotes.add(chain.label() + ": Leap Counter #" + position + " is now a Stop with leapcounter:"
                                + node.leapCounter);
                    }
                    if (node != null) {
                        if (version < 2 && !typeKey.equals(node.type.name().toLowerCase(Locale.ROOT))) {
                            migrationNotes.add(chain.label() + ": #" + position + " " + rawType + " loaded as " + node.type.label());
                        }
                        chain.nodes().add(node);
                    }
                } catch (Exception e) {
                    // skip just this node; the rest of the chain still loads
                }
            }
        }
        return chain;
    }

    private static Ap3Node readNode(JsonObject o, int version) {
        Ap3Node.Type type = Ap3Node.Type.parse(ConfigJson.getString(o, "type", null));
        if (type == null) {
            return null;
        }
        double x = ConfigJson.getDouble(o, "x", Double.NaN);
        double y = ConfigJson.getDouble(o, "y", Double.NaN);
        double z = ConfigJson.getDouble(o, "z", Double.NaN);
        if (!finiteCoord(x) || !finiteCoord(y) || !finiteCoord(z)) {
            return null;
        }
        // Coordinates are kept EXACTLY as written: a precise align's x.7 is the whole point of it, and a version-1
        // file's half-block positions were already snapped when they were placed.
        Ap3Node n = new Ap3Node(type, x, Ap3Node.snapY(y), z,
                ConfigJson.getFloat(o, "yaw", 0f),
                Math.max(-90f, Math.min(90f, ConfigJson.getFloat(o, "pitch", 0f))));
        n.setLength(ConfigJson.getDouble(o, "length", n.length));
        n.setWidth(ConfigJson.getDouble(o, "width", n.width));
        n.precise = ConfigJson.getBool(o, "precise", false);
        n.setWaitAfterMs(ConfigJson.getInt(o, "waitAfterMs", 0));
        // "close" (the close gate) is no longer read: the modifier was removed on 2026-10-06 and an old file's flag
        // is dropped here, so the node simply fires when it is walked into.
        n.jumpMod = ConfigJson.getEnum(o, "jump", Ap3Node.JumpMod.class, Ap3Node.JumpMod.NONE);
        n.ssGate = ConfigJson.getBool(o, "ss", false);
        // The `close` suffix (2026-10-27) is saved as "termClose". The old "close" key of the gate removed on 2026-10-06
        // stays unread, so a stale flag in an old file does not come back to life.
        n.closeGate = ConfigJson.getBool(o, "termClose", false);
        if (o.has("name") && o.get("name").isJsonPrimitive()) {
            String nm = o.get("name").getAsString().trim();
            n.name = nm.isEmpty() ? null : nm.substring(0, Math.min(16, nm.length()));
        }
        n.leapMode = ConfigJson.getEnum(o, "leapMode", Ap3Node.LeapMode.class, Ap3Node.LeapMode.DEFAULT);
        n.leapClass = DungeonClass.byName(ConfigJson.getString(o, "leapClass", null));
        n.leapIgn = cleanString(ConfigJson.getString(o, "leapIgn", null), MAX_IGN);
        // The USE node's item. Same cleaning as an IGN: a Skyblock id is a short word, and a chains file is
        // hand-editable, so an absurd value is trimmed rather than trusted.
        n.useItemId = cleanString(ConfigJson.getString(o, "useItemId", null), 64);
        n.setLeapCount(ConfigJson.getInt(o, "leapCount", 1));
        n.setLeapCounter(ConfigJson.getInt(o, "leapCounter", 0));
        n.sectionDone = Math.max(0, Math.min(4, ConfigJson.getInt(o, "sectionDone", 0)));
        n.crystalWait = Math.max(0, Math.min(2, ConfigJson.getInt(o, "crystalWait", 0)));
        n.phaseWait = ConfigJson.getBool(o, "phaseWait", false);
        n.crouchTicks = Math.max(0, Math.min(Ap3Node.MAX_CROUCH_TICKS, ConfigJson.getInt(o, "crouch", 0)));
        n.setBlinkTicks(ConfigJson.getInt(o, "blinkTicks", 0));
        if (type == Ap3Node.Type.CRYSTAL) {
            n.setCrystalHeight(ConfigJson.getDouble(o, "crystalHeight", 0));
        }
        n.blinkStop = type == Ap3Node.Type.BLINK_CHARGE && ConfigJson.getBool(o, "blinkStop", false);
        if (type == Ap3Node.Type.PATH) {
            n.pathIndex = Math.max(1, Math.min(999, ConfigJson.getInt(o, "pathIndex", 1)));
            n.pathStart = ConfigJson.getBool(o, "pathStart", false);
            n.pathEnd = ConfigJson.getBool(o, "pathEnd", false);
            n.minSpeed = ConfigJson.getDouble(o, "minSpeed", -1);
            n.maxSpeed = ConfigJson.getDouble(o, "maxSpeed", -1);
            n.hasDir = ConfigJson.getBool(o, "hasDir", false);
            n.dirDeg = ConfigJson.getDouble(o, "dirDeg", 0);
            n.dirTolDeg = ConfigJson.getDouble(o, "dirTolDeg", 15.0);
            n.termWait = ConfigJson.getBool(o, "termWait", false);
        }
        if (type == Ap3Node.Type.AXIS_ALIGN) {
            n.wallDir = parseWall(ConfigJson.getString(o, "wall", null));
            if (n.wallDir == null) {
                // Version 1 stored the wall relative to the node's yaw (FRONT / LEFT / RIGHT); the nearest world
                // side to that direction is what the new node needs.
                String axis = ConfigJson.getString(o, "wallAxis", "NONE").trim().toUpperCase(Locale.ROOT);
                Direction front = Ap3Node.nearestHorizontal(n.yaw);
                n.wallDir = switch (axis) {
                    case "FRONT" -> front;
                    case "BACK" -> front.getOpposite();
                    case "LEFT" -> front.getCounterClockWise();
                    case "RIGHT" -> front.getClockWise();
                    default -> null;
                };
            }
        }
        String colour = ConfigJson.getString(o, "colour", null);
        if (colour != null) {
            n.colour = parseColour(colour);
        }
        // Last, after the version-1 wall migration above has had the yaw it needs: an old file wrote yaw, pitch and
        // the rest for every type, and a type that never reads them now loads exactly as a fresh save of it would.
        n.clearUnusedFields();
        return n;
    }

    private static JsonObject writeChain(Ap3Chain chain) {
        JsonObject obj = new JsonObject();
        obj.addProperty("class", chain.classFilter() == null ? "" : chain.classFilter().name());
        JsonArray nodes = new JsonArray();
        for (Ap3Node n : chain.nodes()) {
            nodes.add(writeNode(n));
        }
        obj.add("nodes", nodes);
        return obj;
    }

    private static JsonObject writeNode(Ap3Node n) {
        JsonObject o = new JsonObject();
        o.addProperty("type", n.type.name());
        // Rounded to what a float actually carries, not to what reads nicely in the file.
        //
        // killer560 (2026-09-29): "my ap3 feels like the angles and stuff gets truncated whenever I close and
        // restart the game." It did. Yaw and pitch were written to ONE decimal place, so every save quantized
        // a node's recorded angle to the nearest tenth of a degree and the loss compounded across restarts -
        // and for a USE node, whose whole point is the angle he was looking at, that is the value itself being
        // damaged rather than a display detail. Width and length at two decimals had the same problem for
        // anyone who typed a finer box.
        // Six places for everything (killer560, 2026-10-05), and the same rounding Ap3Node.roundToSaved applies the
        // moment a node is placed or edited, so what is in memory is what this writes.
        o.addProperty("x", Ap3Node.roundSaved(n.x));
        o.addProperty("y", Ap3Node.roundSaved(n.y));
        o.addProperty("z", Ap3Node.roundSaved(n.z));
        // Only for a type that reads them (killer560, 2026-10-06: "For nodes like align i do not need yaw or pitch so
        // dont have it saved"); a missing yaw / pitch loads as 0, which is what Ap3Node.clearUnusedFields holds.
        if (n.type.usesYaw()) {
            o.addProperty("yaw", Ap3Node.savedAngle(n.yaw));
        }
        if (n.type.usesPitch()) {
            o.addProperty("pitch", Ap3Node.savedAngle(n.pitch));
        }
        o.addProperty("width", Ap3Node.roundSaved(n.width));
        o.addProperty("length", Ap3Node.roundSaved(n.length));
        if (n.precise) {
            o.addProperty("precise", true);
        }
        if (n.waitAfterMs > 0) {
            o.addProperty("waitAfterMs", n.waitAfterMs);
        }
        if (n.jumpMod != Ap3Node.JumpMod.NONE) {
            o.addProperty("jump", n.jumpMod.name());
        }
        if (n.ssGate) {
            o.addProperty("ss", true);
        }
        if (n.closeGate) {
            o.addProperty("termClose", true);
        }
        if (n.sectionDone > 0) {
            o.addProperty("sectionDone", n.sectionDone);
        }
        if (n.crystalWait > 0) {
            o.addProperty("crystalWait", n.crystalWait);
        }
        if (n.phaseWait) {
            o.addProperty("phaseWait", true);
        }
        if (n.crouchTicks > 0) {
            o.addProperty("crouch", n.crouchTicks);
        }
        if (n.leapCounter > 0) {
            o.addProperty("leapCounter", n.leapCounter);
        }
        if (n.type.usesBlinkTicks() && n.blinkTicks > 0) {
            o.addProperty("blinkTicks", n.blinkTicks);
        }
        if (n.type == Ap3Node.Type.CRYSTAL && n.crystalHeight > 0) {
            o.addProperty("crystalHeight", n.crystalHeight);
        }
        if (n.type == Ap3Node.Type.BLINK_CHARGE && n.blinkStop) {
            o.addProperty("blinkStop", true);
        }
        if (n.name != null && n.type.usesName()) {
            o.addProperty("name", n.name);
        }
        // Written outside the switch (only a USE has one since 2026-10-06, but the place stays).
        //
        // It used to be written only under `case LEAP`, so a USE node's item - the item he was holding when he
        // placed the node, which is the whole reason USE swaps at all - was never saved. It survived until the
        // game was closed and then silently became "use whatever is in my hand". The load path always read it
        // unconditionally, so only the write side was ever wrong.
        if (n.type.usesItem() && n.useItemId != null && !n.useItemId.isBlank()) {
            o.addProperty("useItemId", n.useItemId);
        }
        switch (n.type) {
            case AXIS_ALIGN -> o.addProperty("wall", n.wallDir == null ? "" : n.wallDir.getName());
            case LEAP -> {
                o.addProperty("leapMode", n.leapMode.name());
                o.addProperty("leapClass", n.leapClass == null ? "" : n.leapClass.name());
                o.addProperty("leapIgn", n.leapIgn == null ? "" : n.leapIgn);
            }
            case LEAP_COUNTER -> o.addProperty("leapCount", n.leapCount);
            case PATH -> {
                o.addProperty("pathIndex", n.pathIndex);
                o.addProperty("pathStart", n.pathStart);
                o.addProperty("pathEnd", n.pathEnd);
                o.addProperty("minSpeed", round(n.minSpeed, 4));
                o.addProperty("maxSpeed", round(n.maxSpeed, 4));
                o.addProperty("hasDir", n.hasDir);
                o.addProperty("dirDeg", round(n.dirDeg, 5));
                o.addProperty("dirTolDeg", round(n.dirTolDeg, 5));
                o.addProperty("termWait", n.termWait);
            }
            default -> {
            }
        }
        if (n.colour != null) {
            o.addProperty("colour", String.format(Locale.ROOT, "#%08X", n.colour));
        }
        return o;
    }

    private static boolean finiteCoord(double v) {
        return Double.isFinite(v) && Math.abs(v) <= MAX_ABS_COORD;
    }

    private static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }

    static String cleanString(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.strip().replaceAll("[\\p{Cntrl}]", "");
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** "north" / "EAST" / ... -> a horizontal direction, else null. */
    private static Direction parseWall(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        Direction d = Direction.byName(s.trim().toLowerCase(Locale.ROOT));
        return d != null && d.getAxis().isHorizontal() ? d : null;
    }

    private static Integer parseColour(String s) {
        try {
            String t = s.trim();
            if (t.startsWith("#")) {
                t = t.substring(1);
            }
            long v = Long.parseLong(t, 16);
            if (t.length() <= 6) {
                v |= 0xFF000000L;
            }
            return (int) v;
        } catch (Exception e) {
            return null;
        }
    }
}
