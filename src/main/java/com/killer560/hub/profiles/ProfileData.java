package com.killer560.hub.profiles;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Everything a profile carries besides the flat killer560smod-*.json setting files: a small allowlist of data folders -
 * the crosshair presets and the custom scoreboard image - named in {@link #CARRIED_NAMES} and
 * {@link #CARRIED_FILE}. Stored under <profile>/data/<legacy name>/ and restored through ModPaths.config. profile.json
 * is the format stamp; a profile without one and without data/ is format 1, and loading it never touches live data.
 */
public final class ProfileData {

    private static final Logger LOGGER = ModLog.get("killer560smod-profiles");

    /** 1 = flat setting files only. 2 = settings + {@code data/} + {@code profile.json}. */
    public static final int FORMAT = 2;
    public static final String DATA_DIR = "data";
    public static final String META_FILE = "profile.json";

    /** Names (with PREFIX stripped) that never go in a profile. */
    static final Set<String> EXCLUDED_NAMES = Set.of(
            // The profile system itself.
            "profiles", "profiles-import", "profiles-share", "active-profile.txt",
            // The signed block list: the same for every profile.
            "blocklist.txt",
            // /reboot's work folder (holds a class file the game launches, and a pid file) and downloads: Auto Update jars, the speech model,
            // the room database and library, pathfinding island graphs with fairy-soul progress.
            "autoupdate-staging", "reboot", "voice-model", "roomdata", "rooms", "pathfinding", "communityroutes.json",
            // A Chromium profile (cookies, logins): huge and holds session data.
            "shorts-profile",
            // Caches and diagnostics: converted GIF audio, Pack Disabler's missing-models list, sim dumps and measurements, the sim version marker, the Spotify guide.
            "gifs", "menu-themebackgrounds", "gifs-cache", "packdisabler-missing.txt", "quizsolver-learned.txt", "quizsolver-remote.txt", "mapdumps", "measurements.txt", "sim-world.txt",
            // The sim's F7 boss room capture (dev capture): a few MB of Hypixel's blocks, re-captured in a boss.
            "sim-bossarena.bin", "sim-bossarena-p2.bin", "sim-bossarena-p3.bin", "sim-bossarena-p4.bin", "sim-bossarena-p5.bin",
            "spotify-setup-guide.txt", "profileviewer-token.txt",
            // The Party Finder's cache of other players' dungeon stats (re-fetched on view).
            "partyfinder-stats-cache.json",
            "loadout-cache.json",
            // The Denicker's record of which players are nicked: looked-up data, not setup.
            "denicker-cache.tsv",
            // Whether this install has seen the first-launch tour: about the install, not a setup to share.
            "intro.json",
            // Share Extra Data's install id (a secret), wish cache, sent-item hashes and waiting uploads.
            "shareextra-id.txt", "shareextra-wishes.cache", "shareextra-seen.txt", "shareextra-pending",
            // The Phone App's keys to the paired phones (a secret) and its history.
            "phonelink-keys.txt",
            // History, not setup: run history and the best-friends play records.
            "runs", "social",
            // The Map Designer's list of floors he played: history like the runs.
            "sim-map-history.json",
            // The Price Tooltip's downloaded prices and item facts (re-fetched every few minutes).
            "pricetooltip-cache",
            // The Session Recorder's "never record here" marker belongs to one instance.
            "session-recorder-disabled",
            // The Performance HUD's stutter log and its rolled copy: diagnostics of one PC.
            "lagdisplay-stutters.log", "lagdisplay-stutters.1.log",
            // An old recording of Hypixel's Auction House menus (command removed): a log.
            "ahflip-menudump.txt",
            // The Armor HUD's cache of the equipment it last saw: game state.
            "armorhud-equipment.json",
            // A card Reset's copy of the settings it replaced: a backup on this install, not a setup.
            "card-reset-backup"
    );

    /** Content the player BUILDS, kept as ONE copy shared by every profile: a profile never saves it and applying one never replaces it. Names are after PREFIX; SharedContent folds older profile copies in once. */
    static final Set<String> SHARED_NAMES = Set.of(
            // Recorded routes and picks: AP3 chains (and its pre-folder file), Auto Routes, Waypoint Routes, Etherwarp
            // Waypoints, Breaker Aura configs.
            "ap3", "ap3.json", "autoroutes.json", "waypointroutes-routes.json", "secretroutes-own.json", "etherwarp-waypoints.json", "breakeraura",
            // Inventory Sorter layouts (crosshair presets stay per profile).
            "invsort",
            // Files he imported: map check-mark sprites, fonts, menu click sounds, theme music.
            "livemap-checkmarks", "fonts", "menu-clicksounds", "menu-thememusic",
            // Leap Order picks, pins and run memory: data about teammates; an old copy applied mid-run read as a party change.
            "leapmenu.json",
            // Full Block's personal ignore list (/fullblock ignore): blocks he marked, not a setting.
            "secretsignore.json",
            // Player Blacklist's list: people he picked, whichever profile is on.
            "blacklist-players.json",
            // Mod Chat's ignored players: people, not a setting, and nothing to hand on with a shared profile.
            "modchat-ignored.json",
            // Position Messages' list (the switch stays per profile), Cringe lines, and the old Class Overrides file
            // (its picks live in leapmenu.json): content he made.
            "posmsg-entries.json", "cringe", "classoverrides.json");

    /** Whether a top-level entry is shared content (a {@link #SHARED_NAMES} entry). */
    static boolean isShared(String name) {
        return name != null && name.startsWith(ModPaths.PREFIX)
                && SHARED_NAMES.contains(name.substring(ModPaths.PREFIX.length()));
    }

    /** Name prefixes (after {@link ModPaths#PREFIX}) that never go in: bug report zips, route-file broken backups. */
    private static final String[] EXCLUDED_NAME_PREFIXES = {"bugreport-", "autoroutes.broken", "sessionlog-",
            // The testing build's Mark tested / Mark bugged lists: a record of his testing, not a setting.
            "tested-",
            // Every dungeon sim file (boss, loadout, menu, coop, filters, speed, keys...): his own sim setup, the same in every profile.
            "sim-"};

    /** The data folders a profile carries (after PREFIX, exact names; never one of {@link #SHARED_NAMES}). A new one needs a
     *  row here and its files in {@link #CARRIED_FILE}. */
    static final Set<String> CARRIED_NAMES = Set.of("crosshair-presets", "customscoreboard");

    /** The files carried from those folders: whole paths, forward slashes. Preset names are what
     *  {@code CustomCrosshairConfig.sanitizePresetName} gives; the scoreboard's data.json is a cache, left out. */
    private static final Pattern CARRIED_FILE = Pattern.compile("killer560smod-(?:customscoreboard/background\\.png"
            + "|crosshair-presets/[A-Za-z0-9 _-]{1,32}\\.json)");

    /** Per-profile cap on carried data, so an import cannot fill the disk. */
    static final long MAX_TOTAL_BYTES = 512L * 1024 * 1024;

    /** The most carried files an import may hold. */
    static final int MAX_IMPORT_FILES = 1000;

    /** The most one carried file of an import may be: the texts are read whole, the picture is decoded. */
    static long maxImportBytes(String rel) { return (rel.endsWith(".png") ? 32L : 1L) << 20; }

    private ProfileData() {
    }


    /** Logs, corrupt/broken backups and temp files are never carried, wherever they sit. */
    static boolean isExcludedFileName(String fileName) {
        String n = fileName.toLowerCase(Locale.ROOT);
        return n.endsWith(".log") || n.contains(".corrupt") || n.contains(".broken") || n.endsWith(".tmp")
                || n.endsWith(".bak") || n.endsWith(".part");
    }

    /** Whether a name (prefix stripped) is on the never-carried lists, by name or by prefix. */
    static boolean isExcludedKey(String key) {
        if (EXCLUDED_NAMES.contains(key)) return true;
        for (String prefix : EXCLUDED_NAME_PREFIXES) {
            if (key.startsWith(prefix)) return true;
        }
        return false;
    }

    /** Whether a top-level entry name (a file or folder directly in a feature folder) is profile data. Setting files
     *  ({@code killer560smod-*.json} plain files) are NOT data - {@link ProfileManager} handles them. */
    static boolean isDataName(String name, boolean isDirectory) {
        return isDirectory && name != null && name.startsWith(ModPaths.PREFIX)
                && CARRIED_NAMES.contains(name.substring(ModPaths.PREFIX.length())) && !isShared(name);
    }

    /** Whether {@code rel} ("entry/sub/file", forward slashes) is one of the exact files a profile carries. */
    static boolean isCarriedRelative(String rel) {
        return rel != null && CARRIED_FILE.matcher(rel).matches();
    }


    /** Every live data entry by name: {@code config/killer560/<category>/<feature>/<name>}. Where one name appears
     *  in two folders (a leftover from an older layout), the one {@link ModPaths#config} reads wins. */
    static Map<String, Path> liveEntries() {
        Map<String, Path> out = new TreeMap<>();
        Path root = ModPaths.root();
        if (!Files.isDirectory(root)) return out;
        try (var walk = Files.walk(root, 3)) {
            // Never retired/ (a removed feature's leftovers, ModPaths.RETIRED_NAMES): a profile must not carry it.
            walk.filter(p -> root.relativize(p).getNameCount() == 3
                    && !root.relativize(p).getName(0).toString().equals(ModPaths.RETIRED)).forEach(p -> {
                String name = p.getFileName().toString();
                if (!isDataName(name, Files.isDirectory(p))) return;
                Path existing = out.get(name);
                if (existing == null || p.equals(ModPaths.config(name))) {
                    out.put(name, p);
                }
            });
        } catch (Exception e) {
            LOGGER.warn("[Profiles] could not list data under {}", root, e);
        }
        return out;
    }

    /** Every live data FILE: relative path ("name" or "name/sub/file") -> path. */
    static Map<String, Path> liveFiles() {
        Map<String, Path> out = new TreeMap<>();
        for (Map.Entry<String, Path> e : liveEntries().entrySet()) {
            collectFiles(e.getKey(), e.getValue(), out);
        }
        return out;
    }

    /** Every file under a profile's {@code data/} folder, the same way. */
    static Map<String, Path> storedFiles(Path profileDir) {
        Map<String, Path> out = new TreeMap<>();
        Path data = profileDir.resolve(DATA_DIR);
        if (!Files.isDirectory(data)) return out;
        try (var stream = Files.list(data)) {
            stream.forEach(p -> {
                String name = p.getFileName().toString();
                if (isDataName(name, Files.isDirectory(p))) {
                    collectFiles(name, p, out);
                }
            });
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not list {}", data, e);
        }
        // Only files that really sit in this folder, not what a link in it points to.
        out.values().removeIf(p -> {
            try {
                return !p.toRealPath().startsWith(data.toRealPath());
            } catch (IOException e) {
                return true;
            }
        });
        return out;
    }

    private static void collectFiles(String name, Path entry, Map<String, Path> out) {
        if (!Files.isDirectory(entry)) return;
        try (var walk = Files.walk(entry)) {
            walk.filter(Files::isRegularFile).forEach(f -> {
                String rel = name + "/" + entry.relativize(f).toString().replace('\\', '/');
                if (isCarriedRelative(rel)) {
                    out.put(rel, f);
                }
            });
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not list {}", entry, e);
        }
    }

    private static boolean same(Path a, Path b) {
        try {
            return Files.isRegularFile(b) && Files.size(a) == Files.size(b)
                    && Files.getLastModifiedTime(a).equals(Files.getLastModifiedTime(b));
        } catch (IOException e) {
            return false;
        }
    }

    private static void copyFile(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
    }


    /** Makes {@code <profile>/data} an exact copy of the live data (Save). Returns the number of files carried. */
    static int snapshot(Path profileDir) throws IOException {
        Map<String, Path> live = liveFiles();
        Path data = profileDir.resolve(DATA_DIR);
        Map<String, Path> stored = storedFiles(profileDir);
        for (Map.Entry<String, Path> e : live.entrySet()) {
            Path target = data.resolve(e.getKey());
            if (!same(e.getValue(), target)) {
                copyFile(e.getValue(), target);
            }
        }
        for (String gone : stored.keySet()) {
            if (!live.containsKey(gone)) {
                Files.deleteIfExists(stored.get(gone));
            }
        }
        // Anything in data/ that is not carried (an excluded name from another build, emptied folders) goes too, but an
        // older save's copy of shared content stays: it is his only record of what that profile once held.
        if (Files.isDirectory(data)) {
            try (var stream = Files.list(data)) {
                for (Path p : stream.toList()) {
                    String name = p.getFileName().toString();
                    if (!isDataName(name, Files.isDirectory(p)) && !isShared(name)) {
                        deleteRecursive(p);
                    }
                }
            }
            pruneEmptyDirs(data);
            try (var s = Files.list(data)) {
                if (s.findAny().isEmpty()) {
                    Files.delete(data);
                }
            }
        }
        // The stamp alone marks a profile that carries data, so an empty data/ folder is never left behind.
        writeMeta(profileDir);
        return live.size();
    }

    /** The auto-save half: copies live data files that differ from the profile's copy and deletes the ones live on the previous poll and gone now; adds counts to counts[0] (copied) and counts[1] (removed). Returns this poll's live set, or {@code previous} if nothing could be listed. */
    static Set<String> sync(Path profileDir, Set<String> previous, int[] counts) {
        Map<String, Path> live = liveFiles();
        Path data = profileDir.resolve(DATA_DIR);
        boolean stamped = Files.isRegularFile(profileDir.resolve(META_FILE));
        for (Map.Entry<String, Path> e : live.entrySet()) {
            Path target = data.resolve(e.getKey());
            if (same(e.getValue(), target)) continue;
            try {
                copyFile(e.getValue(), target);
                // Same size and time as the live file from here on, so a copy a power loss left empty would never be made again.
                com.killer560.hub.shared.SharedFile.flush(target);
                counts[0]++;
            } catch (IOException ignored) {
                // Mid-write by its feature; the next poll picks it up.
            }
        }
        if (previous != null) {
            for (String gone : previous) {
                if (!live.containsKey(gone)) {
                    try {
                        if (Files.deleteIfExists(data.resolve(gone))) {
                            counts[1]++;
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
            if (counts[1] > 0) {
                pruneEmptyDirs(data);
            }
        }
        if (!stamped || counts[0] > 0 || counts[1] > 0) {
            try {
                writeMeta(profileDir);
            } catch (IOException ignored) {
            }
        }
        return new HashSet<>(live.keySet());
    }


    /** Whether this profile carries data (format 2 or later) - a format-1 profile leaves the live data alone. */
    static boolean carriesData(Path profileDir) {
        return Files.isDirectory(profileDir.resolve(DATA_DIR)) || Files.isRegularFile(profileDir.resolve(META_FILE));
    }

    /** Replaces the live data with the profile's (Load). Returns {copied files, removed entries, failures}, or null for a format-1 profile (nothing touched). */
    static int[] apply(Path profileDir) {
        if (!carriesData(profileDir)) return null;
        int[] result = new int[3];
        Map<String, Path> stored = storedFiles(profileDir);
        Set<String> storedEntries = new HashSet<>();
        for (String rel : stored.keySet()) {
            int slash = rel.indexOf('/');
            storedEntries.add(slash < 0 ? rel : rel.substring(0, slash));
        }
        // 1. Clear every live carried entry - also the ones the profile has, so a file removed from it goes too.
        for (Map.Entry<String, Path> e : liveEntries().entrySet()) {
            try {
                if (Files.isDirectory(e.getValue())) {
                    clearCarried(e.getKey(), e.getValue());
                } else if (isCarriedRelative(e.getKey())) {
                    Files.deleteIfExists(e.getValue());
                }
                if (!storedEntries.contains(e.getKey())) {
                    result[1]++;
                }
            } catch (IOException ex) {
                result[2]++;
                LOGGER.warn("[Profiles] could not clear {}", e.getValue(), ex);
            }
        }
        // 2. Copy the profile's files in, each entry where the running build reads it.
        Map<String, Path> targets = new LinkedHashMap<>();
        for (Map.Entry<String, Path> e : stored.entrySet()) {
            String rel = e.getKey();
            int slash = rel.indexOf('/');
            String name = slash < 0 ? rel : rel.substring(0, slash);
            Path base = targets.computeIfAbsent(name, ModPaths::config);
            Path target = slash < 0 ? base : base.resolve(rel.substring(slash + 1));
            try {
                copyFile(e.getValue(), target);
                result[0]++;
            } catch (IOException ex) {
                result[2]++;
                LOGGER.warn("[Profiles] could not restore {}", target, ex);
            }
        }
        return result;
    }

    /** Deletes the carried files inside a live folder, leaving the excluded ones (a cache file beside them). */
    private static void clearCarried(String name, Path dir) throws IOException {
        Map<String, Path> files = new TreeMap<>();
        collectFiles(name, dir, files);
        for (Path f : files.values()) {
            Files.deleteIfExists(f);
        }
        pruneEmptyDirs(dir);
    }

    /** The stamp: format, mod version, Minecraft version, variant, testing, commit, when. */
    static void writeMeta(Path profileDir) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("modVersion", com.killer560.hub.configversion.ConfigMigrations.currentVersion());
        String mc = com.killer560.hub.autoupdate.BuildInfo.minecraft();
        o.addProperty("minecraft", mc == null ? "unknown" : mc);
        o.addProperty("variant", com.killer560.hub.autoupdate.BuildInfo.variant());
        o.addProperty("testing", com.killer560.hub.BuildVariant.TESTING);
        o.addProperty("commit", com.killer560.hub.autoupdate.BuildInfo.shortCommit());
        o.addProperty("savedAt", System.currentTimeMillis());
        Files.createDirectories(profileDir);
        Files.writeString(profileDir.resolve(META_FILE), new GsonBuilder().setPrettyPrinting().create().toJson(o),
                StandardCharsets.UTF_8);
    }

    /** What a profile's stamp says. {@code format} 1 and nulls for a profile from before the stamp. */
    public record Meta(int format, String modVersion, String minecraft, String variant, boolean testing) {
        String describe() {
            if (format <= 1) return "an older mod build";
            return (modVersion == null ? "?" : modVersion) + " / " + (minecraft == null ? "?" : minecraft) + " "
                    + (variant == null ? "?" : variant) + (testing ? " testing" : "");
        }
    }

    public static Meta readMeta(Path profileDir) { return parseMeta(profileDir.resolve(META_FILE)); }

    static Meta parseMeta(Path file) {
        if (!Files.isRegularFile(file)) return new Meta(1, null, null, null, false);
        try {
            return parseMeta(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new Meta(FORMAT, null, null, null, false);
        }
    }

    static Meta parseMeta(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            int format = o.has("format") && o.get("format").isJsonPrimitive() ? o.get("format").getAsInt() : FORMAT;
            return new Meta(format, str(o, "modVersion"), str(o, "minecraft"), str(o, "variant"),
                    o.has("testing") && o.get("testing").isJsonPrimitive() && o.get("testing").getAsBoolean());
        } catch (RuntimeException e) {
            // A stamp nobody can read still means "this profile carries data".
            return new Meta(FORMAT, null, null, null, false);
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : null;
    }


    static void deleteRecursive(Path path) throws IOException {
        if (!Files.exists(path)) return;
        if (!Files.isDirectory(path)) {
            Files.deleteIfExists(path);
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Removes empty folders below {@code dir} (not {@code dir} itself). */
    private static void pruneEmptyDirs(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) {
                    if (!d.equals(dir)) {
                        try (var s = Files.list(d)) {
                            if (s.findAny().isEmpty()) {
                                Files.delete(d);
                            }
                        } catch (IOException ignored) {
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
        }
    }
}
