package com.killer560.hub.profiles;

import com.killer560.hub.util.ModPaths;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The profile system: a profile is a plain snapshot of every killer560smod-*.json setting file, copied into its own folder under
 * config/killer560/system/profiles/killer560smod-profiles/<name>/. Applying one overwrites the live files and re-runs every config's
 * static load() (see reloadAllConfigs), plus a data/ folder and a profile.json stamp (ProfileData). Credentials and caches are excluded.
 */
public final class ProfileManager {

    private static final Logger LOGGER = ModLog.get("killer560smod-profiles");
    private static final Path PROFILES_DIR = ModPaths.config("killer560smod-profiles");
    private static final Path ACTIVE_MARKER = ModPaths.config("killer560smod-active-profile.txt");
    /** Drop folder for received profiles: each .zip put here is imported as a new profile and moved into {@code imported/}. A sibling of {@link #PROFILES_DIR}, since every folder in there is a profile. */
    private static final Path IMPORT_DIR = ModPaths.config("killer560smod-profiles-import");
    /** Where Export puts a profile's zip, and the folder it then opens. A sibling of {@link #PROFILES_DIR}, so nothing in it is a profile. */
    private static final Path SHARE_DIR = ModPaths.config("killer560smod-profiles-share");

    private static final Set<String> EXCLUDED_FILES = Set.of(
            "killer560smod-session-login.json",
            // What a paired phone may do on this PC: a permission, never brought in by a profile.
            "killer560smod-phonelink.json",
            // Bazaar Flipper stock bought and not yet sold (data, sold by the next start).
            "killer560smod-bazaarflip-held.json",
            // Missed secrets Auto Routes has learned (a shared record, not a setting).
            "killer560smod-missed-secrets.json",
            // AH Flipper buys not yet relisted and what they cost (data, kept over a restart).
            "killer560smod-ahflip-relist-owed.json",
            // F7 Spots' old walk-to list, kept once when the built-in spot replaced it.
            "killer560smod-f7spots-walk-backup.json",
            // Profile Viewer forge reminders (records, not settings).
            "killer560smod-profileviewer-reminders.json",
            // Reminders' pending notes: the player's own data, not a setting.
            "killer560smod-qol-reminder-list.json",
            // Downloaded community route file (a cache, refreshed daily).
            "killer560smod-communityroutes.json",
            // His own /route waypoints: shared content, never a setting.
            "killer560smod-secretroutes-own.json",
            // Mining history (Lobby Tracker visits, Nucleus Run Profit, Profit Per Hour session): records, not settings.
            "killer560smod-mining-lobbies.json",
            "killer560smod-mining-fiestaflask.json",
            "killer560smod-nucleus-profit.json",
            "killer560smod-mining-profit.json",
            "killer560smod-account-proxies.json",
            "killer560smod-account-activity.json",
            "killer560smod-account-swapper-view.json",
            "killer560smod-rng-item-log.json",
            "killer560smod-storageoverlay-cache.json",
            // /loadouts page 1 as last seen, for the Inventory Sorter's loadout picker - a cache, not a setting.
            "killer560smod-loadout-cache.json",
            // UUID <-> name lookup cache shared by Class Overrides, Leap Order and the social features - not a setting.
            "killer560smod-playernames.json",
            // Supporter-names list fetched from the relay - a network cache, not a setting.
            "killer560smod-supporters-cache.json",
            // One-time "sharing defaults switched on" marker - not a setting.
            "killer560smod-sharing-defaults-v1.json",
            "killer560smod-sharing-defaults-v2.json",
            // Croesus Profit Logger's claim history + totals - real run data, not a setting.
            "killer560smod-croesus-log.json",
            // Chocolate Factory numbers read off the menu: a record.
            "killer560smod-chocolate-factory-data.json",
            // Croesus's per-run memory (chests seen, claims), kept with each run until it expires - run data too.
            "killer560smod-croesus-runs.json",
            // Experimentation Table profit tracker's session log + totals - also real run data.
            "killer560smod-experiments-profit.json",
            // The Bazaar Flipper's profit log and today's NPC-sale count: run data, not settings.
            "killer560smod-bazaarflip-profit.json",
            "killer560smod-bazaarflip-npcsold.json",
            // Shared-store records (RecordCatalog): sim mob looks, Carnival history - records, not settings.
            "killer560smod-sim-mob-looks.json",
            "killer560smod-carnival-history.json",
            "killer560smod-sim-device-practice.json",
            "killer560smod-sim-room-drills.json",
            "killer560smod-best-splits.json",
            "killer560smod-room-times.json",
            "killer560smod-room-costs.json",
            "killer560smod-autopilot-costs.json",
            "killer560smod-route-times.json",
            "killer560smod-route-runs.json",
            "killer560smod-clear-times.json",
            "killer560smod-covered-secrets.json",
            "killer560smod-dungeon-floors.json",
            "killer560smod-guild-list.json",
            "killer560smod-invisibug-spots.json",
            "killer560smod-trade-log.json",
            "killer560smod-flip-speed.json",
            "killer560smod-ahflip-unsold.json",
            // an old recording of Hypixel's Auction House menus - a log, not a setting.
            "killer560smod-ahflip-menudump.txt",
            // Item Browser's downloaded Hypixel item list - a network cache, not a setting.
            "killer560smod-itembrowser-items-cache.json",
            // Storage Search's per-page "last seen" times - tied to the storage-overlay cache above.
            "killer560smod-storagesearch-timestamps.json",
            // The Bazaar screen's recently opened products, per SkyBlock profile - his history, not a setting.
            "killer560smod-bazaar-recent.json",
            // Share To Website's personal bests for the website boards - a shared-store record, not a setting.
            "killer560smod-board-bests.json",
            // The Auction House's downloaded listings (~3 MB) and its price history: a re-downloadable cache.
            "killer560smod-auction-cache.json",
            "killer560smod-auction-history.json",
            // Which mod version last ran on this INSTALL (ConfigMigrations). A profile carries its own version in
            // profile.json instead; copying this one in made an older profile rewind the install's stamp.
            "killer560smod-configversion.json",
            // Custom names while shared by every profile, and the Per-Profile Names switch itself: the same in every profile by design.
            "killer560smod-namechanger-names.json",
            // The profit trackers' Show Profit and Profit Data settings: the same in every profile, so applying one never changes which profit is shown.
            "killer560smod-profit-trackers.json",
            // Data, not settings: his Bazaar orders as the menu last showed them, seen egg spots, the sim's recent rooms, Storage Search's opened chests and pages, and the Egg Tracker's and Luck's old record files.
            "killer560smod-bazaar-orders.json",
            "killer560smod-eggpositions.json",
            "killer560smod-sim-recent.json",
            "killer560smod-storagesearch-chests.json",
            "killer560smod-storagesearch-extras.json",
            "killer560smod-eggtracker.json",
            "killer560smod-luck-records.json",
            // The old Save button's designs, folded once into the Design a Map list (SimMapHistory), which is history.
            "killer560smod-simmaps.json"
    );

    /** Whether a file name is one of this mod's own setting files that profiles may copy; applied on save and on apply/import/export, so a zip cannot overwrite his login token or proxy assignments. */
    public static boolean isSettingFileName(String fileName) {
        return isProfileSettingFile(fileName);
    }

    /** The shape every setting file name of this mod has: plain lower-case ASCII. */
    private static final java.util.regex.Pattern SETTING_FILE =
            java.util.regex.Pattern.compile("killer560smod-[a-z0-9._-]+\\.json");

    private static boolean isProfileSettingFile(String fileName) {
        return fileName != null
                && SETTING_FILE.matcher(fileName).matches()
                && !fileName.contains("..")
                && !EXCLUDED_FILES.contains(fileName)
                // ProfileData's list names a few .json files too (intro, sim-map-history, partyfinder-stats-cache), but it only judges data entries, so they are excluded here.
                && !ProfileData.isExcludedKey(fileName.substring(ModPaths.PREFIX.length()))
                // Routes and waypoints every profile shares: never saved, replaced or reset by one.
                && !ProfileData.isShared(fileName)
                && !ModPaths.isRetired(fileName);
    }

    /** Setting files that carry one per-user secret field (the Profile Viewer's Hypixel API key): blanked when a profile is saved or exported, and the live value kept when one is applied. */
    private static final java.util.Map<String, Set<String>> SECRET_FIELDS = java.util.Map.of(
            "killer560smod-profileviewer.json", Set.of("apiKey"),
            // The old built-in Hypixel key of v1.0.0/v1.1.0 (RngMeterConfig scrubs it on load; this covers an unloaded file and older profiles).
            "killer560smod-rngmeter.json", Set.of("hypixelApiKey")
    );

    /** Copies {@code source} to {@code target} with its secret fields blanked. False (nothing written) when there are none or it cannot be parsed, so the caller plain-copies. */
    private static boolean copyWithSecretsStripped(Path source, Path target) {
        Set<String> secrets = SECRET_FIELDS.get(source.getFileName().toString());
        if (secrets == null) return false;
        try {
            com.google.gson.JsonObject obj = com.google.gson.JsonParser
                    .parseString(Files.readString(source, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String field : secrets) {
                if (obj.has(field)) {
                    obj.addProperty(field, "");
                }
            }
            Files.writeString(target, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(obj),
                    StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Copies profile file {@code source} over live file {@code live}, keeping the live secret fields when the profile's copy has them blank. False when there are no secret fields or the merge fails (plain copy then). */
    private static boolean copyPreservingSecrets(Path source, Path live) {
        Set<String> secrets = SECRET_FIELDS.get(source.getFileName().toString());
        if (secrets == null) return false;
        try {
            com.google.gson.JsonObject incoming = com.google.gson.JsonParser
                    .parseString(Files.readString(source, StandardCharsets.UTF_8)).getAsJsonObject();
            com.google.gson.JsonObject current = null;
            if (Files.isRegularFile(live)) {
                try {
                    current = com.google.gson.JsonParser
                            .parseString(Files.readString(live, StandardCharsets.UTF_8)).getAsJsonObject();
                } catch (Exception ignored) {
                    // Unreadable live file: nothing to preserve.
                }
            }
            for (String field : secrets) {
                boolean incomingBlank = !incoming.has(field) || incoming.get(field).isJsonNull()
                        || (incoming.get(field).isJsonPrimitive() && incoming.get(field).getAsString().isBlank());
                if (incomingBlank && current != null && current.has(field)) {
                    incoming.add(field, current.get(field));
                }
            }
            Files.writeString(ModPaths.forWrite(live),
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(incoming),
                    StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private ProfileManager() {
    }

    public record Result(boolean success, String message) {
    }

    /** Filesystem-safe folder name for a profile: anything outside letters, digits, space, underscore and hyphen becomes an underscore. */
    private static String sanitize(String name) { return name.trim().replaceAll("[^A-Za-z0-9 _-]", "_"); }

    public static List<String> listProfiles() {
        List<String> names = new ArrayList<>();
        if (!Files.isDirectory(PROFILES_DIR)) return names;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(PROFILES_DIR)) {
            for (Path entry : stream) {
                if (Files.isDirectory(entry)) {
                    names.add(entry.getFileName().toString());
                }
            }
        } catch (IOException ignored) {
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    public static String getActiveProfile() {
        try {
            if (Files.exists(ACTIVE_MARKER)) {
                String name = Files.readString(ACTIVE_MARKER, StandardCharsets.UTF_8).trim();
                if (!name.isEmpty()) return name;
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    /** Held by a card's Reset while it has setting files out of sight, and here for each look at the live files. The game's thread waits
     *  for it, so never for longer than one file: that is why it is not this class's own lock, which a page action holds for seconds. */
    public static final Object LIVE_FILES = new Object();

    private static List<Path> liveConfigFiles() {
        // Every killer560smod-*.json across the config/killer560 tree, at feature-folder depth only - so the copies
        // inside this class's own profiles folder are never read back as live settings.
        List<Path> files = new ArrayList<>();
        synchronized (LIVE_FILES) {
            for (Path entry : ModPaths.settingFiles()) {
                if (isProfileSettingFile(entry.getFileName().toString())) {
                    files.add(entry);
                }
            }
        }
        return files;
    }

    /** Snapshots every current setting file into a new (or overwritten) profile folder. */
    public static synchronized Result saveCurrentAsProfile(String rawName) {
        String name = sanitize(rawName);
        if (name.isEmpty()) return new Result(false, "§cProfile name can't be empty.");
        try {
            com.killer560.hub.shared.SharedWriter.drainSettings(5000);
            Path dir = PROFILES_DIR.resolve(name);
            Files.createDirectories(dir);
            int count = 0;
            // Saving over a profile: a setting that is at its default now has no live file, so the old copy goes.
            java.util.Set<String> stale = new java.util.HashSet<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
                for (Path old : stream) {
                    String fileName = old.getFileName().toString();
                    if (isProfileSettingFile(fileName) && !SECRET_FIELDS.containsKey(fileName)) stale.add(fileName);
                }
            }
            for (Path file : liveConfigFiles()) {
                Path target = dir.resolve(file.getFileName());
                try {
                    retry(() -> {
                        synchronized (LIVE_FILES) {
                            copyToProfile(file, target);
                        }
                    });
                } catch (NoSuchFileException e) {
                    continue; // back at its defaults since the list was made
                }
                stale.remove(file.getFileName().toString());
                count++;
            }
            for (String fileName : stale) {
                Files.deleteIfExists(dir.resolve(fileName));
            }
            int data = ProfileData.snapshot(dir);
            return new Result(true, "§a[Profiles] Saved " + count + " setting file(s)"
                    + (data == 0 ? "" : " and " + data + " other file(s)") + " as profile \"" + name + "\".");
        } catch (IOException e) {
            return new Result(false, "§cFailed to save profile: " + e.getMessage());
        }
    }

    /** Overwrites every live setting file with the profile's, marks it active and reloads every in-memory config from them. */
    public static synchronized Result applyProfile(String rawName) {
        String name = sanitize(rawName);
        if (name.isEmpty()) return new Result(false, "§cProfile name can't be empty.");
        Path dir = PROFILES_DIR.resolve(name);
        if (!Files.isDirectory(dir)) return new Result(false, "§cNo profile named \"" + name + "\".");
        // Anything changed since the last auto-save poll belongs to the profile being LEFT - write it there before
        // the live files are replaced, or switching away within two seconds of a change would lose it.
        syncActiveProfile();
        try {
            int count = 0;
            // Every file the profile has, and when its live copy was written (putBackLateSaves).
            java.util.Map<String, FileTime> inProfile = new java.util.HashMap<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : stream) {
                    if (!Files.isRegularFile(file) || !isProfileSettingFile(file.getFileName().toString())) continue;
                    // The name decides the folder, as for the feature that reads the file; it may not exist yet (made by a feature's first save).
                    Path live = ModPaths.forWrite(ModPaths.config(file.getFileName().toString()));
                    putLive(file, live);
                    ModPaths.retireOtherCopy(file.getFileName().toString());
                    inProfile.put(file.getFileName().toString(), Files.getLastModifiedTime(live));
                    count++;
                }
            }
            // A setting file the profile does NOT carry is RESET, not left alone: copying only the files the profile had meant a setting
            // turned off later (its file missing) was never turned off. Deleting the live file loads the defaults, as a fresh install does;
            // profileviewer is the exception, since it holds his API key (SECRET_FIELDS).
            int reset = 0;
            for (Path live : liveConfigFiles()) {
                String fileName = live.getFileName().toString();
                if (inProfile.containsKey(fileName) || SECRET_FIELDS.containsKey(fileName)) continue;
                if (Files.deleteIfExists(live)) {
                    reset++;
                }
                ModPaths.retireOtherCopy(fileName);
            }
            // A profile written by another mod version: run the config migrations the version change calls for on the
            // files just copied in, exactly as a startup on a new version does (format 1 has no version: run all).
            ProfileData.Meta meta = ProfileData.readMeta(dir);
            // What a migration wrote is the switch's own.
            if (com.killer560.hub.configversion.ConfigMigrations.runForProfile(meta.modVersion(), meta.minecraft())) inProfile.putAll(ModPaths.settingTimes());
            // Everything else it carries (GIFs, presets, routes...): replaced as a set. A profile from before the
            // data folder existed leaves the live data alone (null).
            int[] data = ProfileData.apply(dir);
            Files.writeString(ModPaths.forWrite(ACTIVE_MARKER), name, StandardCharsets.UTF_8);
            // The live files now ARE this profile; its auto-save starts from here.
            lastLiveNames = null;
            lastLiveData = null;
            lastSyncedProfile = name;
            // Here and not in the reload: the first open of each file just written is most of what a switch costs.
            com.killer560.hub.util.ConfigJson.backupUnreadableSettings();
            com.killer560.hub.shared.SharedWriter.drainSettings(60_000); // putBackLateSaves only sees what is on the disk
            runOnClientThread(() -> {
                putBackLateSaves(dir, inProfile);
                reloadConfigsAndFeatures();
            });
            StringBuilder msg = new StringBuilder("§a[Profiles] Applied " + count + " setting file(s)");
            if (data != null && data[0] > 0) {
                msg.append(" and ").append(data[0]).append(" other file(s)");
            }
            msg.append(" from \"").append(name).append("\"");
            msg.append(reset == 0 ? "." : ", and reset " + reset + " the profile didn't cover.");
            if (data != null && data[2] > 0) {
                msg.append(" §c").append(data[2]).append(" file(s) could not be copied (in use?) - see the log.");
            }
            if (meta.format() > ProfileData.FORMAT) {
                msg.append(" §eIt was made by a newer mod version (").append(meta.describe())
                        .append("); anything this version does not know was left out.");
            }
            // Shown nowhere on screen: the line is logged, and the Result still carries it (the tests).
            LOGGER.info("[Profiles] {}", msg.toString().replaceAll("§.", ""));
            return new Result(true, msg.toString());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[Profiles] could not apply \"{}\"", name, e);
            return new Result(false, "§cFailed to apply profile: " + e.getMessage());
        }
    }

    /** Page actions whose {@code done} has not run yet; the game's thread only. */
    private static int pageBusy;
    /** The file work of the page action that is running or ran last. */
    private static volatile CompletableFuture<Void> pageWork = CompletableFuture.completedFuture(null);

    /**
     * An action of the Profiles page: its file work (one to two seconds for 290 files on a scanned disk) runs on the auto-save thread,
     * then {@code done} on the game's. The thread waits for {@code done} and for what the work itself gave the game's thread, so neither
     * an auto-save poll nor the next action runs in between. Never call it holding this class's lock.
     */
    public static void inBackground(Supplier<Result> work, Consumer<Result> done) {
        pageBusy++;
        autoSaveExecutor.execute(() -> {
            CompletableFuture<Void> files = new CompletableFuture<>();
            pageWork = files;
            Result[] result = new Result[1];
            try {
                com.killer560.hub.shared.SharedWriter.drainSettings(60_000); // what the disk still owes belongs to the settings as they were clicked
                result[0] = work.get();
            } catch (Throwable t) {
                LOGGER.warn("[Profiles] a Profiles page action failed", t);
                result[0] = new Result(false, "§c[Profiles] That did not work: " + t);
            } finally {
                files.complete(null);
            }
            Minecraft.getInstance().submit(() -> {
                pageBusy--;
                done.accept(result[0]);
            }).join();
        });
    }

    /** Waits for the page's actions, running what they give the game's thread meanwhile; game's thread. */
    private static void finishPageWork(Minecraft client) {
        long end = System.nanoTime() + EXIT_WAIT_NS;
        client.managedBlock(() -> pageBusy == 0 || System.nanoTime() > end);
    }

    private interface FileStep {
        void run() throws IOException;
    }

    /** A file operation on a live setting file: the feature saving it right now holds it for a moment only. */
    private static void retry(FileStep step) throws IOException {
        for (int tries = 5; ; tries--) {
            try {
                step.run();
                return;
            } catch (IOException e) {
                if (tries == 0) throw e;
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
            }
        }
    }

    /** A live setting file into a profile. One that is not JSON (cut by a crash) is not copied: the profile keeps its good copy. */
    private static boolean copyToProfile(Path live, Path stored) throws IOException {
        if (!com.killer560.hub.util.ConfigJson.readable(live)) return false;
        if (!copyWithSecretsStripped(live, stored)) Files.copy(live, stored, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    /** The active profile's copy, at most seconds old, over a live setting file that is not JSON. */
    public static void putBackGoodCopy(Path live) throws IOException {
        String active = getActiveProfile();
        if (active == null || !isProfileSettingFile(live.getFileName().toString())) return;
        Path stored = PROFILES_DIR.resolve(sanitize(active)).resolve(live.getFileName());
        if (!Files.isRegularFile(stored) || !com.killer560.hub.util.ConfigJson.readable(stored)) return;
        putLive(stored, live);
        LOGGER.warn("[Profiles] {} could not be read; the copy in profile \"{}\" is back", live.getFileName(), active);
    }

    /** A profile's setting file over the live one. */
    private static void putLive(Path stored, Path live) throws IOException {
        retry(() -> {
            if (!copyPreservingSecrets(stored, live)) {
                Files.copy(stored, live, StandardCopyOption.REPLACE_EXISTING);
            }
        });
    }

    /** Client thread, just before the reload: a config that saved itself while the files were switched wrote the old profile's values
     *  over the new ones, so its file is put back. */
    private static void putBackLateSaves(Path dir, java.util.Map<String, FileTime> switched) {
        com.killer560.hub.shared.SharedWriter.drainSettings(250);
        java.util.Map<String, FileTime> now = ModPaths.settingTimes();
        Set<String> names = new java.util.HashSet<>(now.keySet());
        names.addAll(switched.keySet());
        for (String name : names) {
            if (java.util.Objects.equals(now.get(name), switched.get(name)) || !isProfileSettingFile(name)) continue;
            Path live = ModPaths.config(name);
            try {
                if (switched.containsKey(name)) {
                    putLive(dir.resolve(name), live);
                } else if (!SECRET_FIELDS.containsKey(name)) {
                    Files.deleteIfExists(live);
                }
                LOGGER.info("[Profiles] {} was saved during the switch; the profile's copy is back", name);
            } catch (IOException e) {
                LOGGER.warn("[Profiles] could not put {} back", live, e);
            }
        }
    }

    private static void runOnClientThread(Runnable task) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.isSameThread()) {
            task.run();
        } else {
            client.execute(task);
        }
    }

    /**
     * Re-reads every setting file a profile can contain into its in-memory config, then refreshes the features that hold state derived
     * from their config. Client thread. Each reload is isolated so one failure cannot leave stale values that the next save writes back.
     * Not reloaded: the files EXCLUDED_FILES keeps out of profiles and configs that do not use the killer560smod-*.json name. Adding a
     * new killer560smod-*.json config means adding its load() here.
     */
    static void reloadAllConfigs() {
        com.killer560.hub.util.ConfigJson.backupUnreadableSettings();
        reloadConfigsAndFeatures();
    }

    private static void reloadConfigsAndFeatures() {
        int failed = reloadConfigsOnly();
        failed += refreshDerivedState();
        LOGGER.info("[Profiles] Reloaded every config after applying a profile ({} failure(s))", failed);
    }

    /** Every config's {@code load()}, nothing else. Returns the failures. */
    private static int reloadConfigsOnly() {
        Runnable[] loaders = {
                com.killer560.hub.macrostop.MacroStopConfig::load,
                com.killer560.hub.bugreport.BugReportConfig::load,
                com.killer560.hub.banreport.BanReportConfig::load,
                com.killer560.hub.crashreport.CrashReportConfig::load,
                com.killer560.hub.shareextra.ShareExtraConfig::load,
                com.killer560.hub.gui.MenuConfig::load,
                com.killer560.hub.gui.ModuleKeybinds::load,
                com.killer560.hub.gui.DescriptionConfig::load,
                com.killer560.hub.gui.RecentColours::load,
                com.killer560.hub.gui.ScreenThemes::load,
                com.killer560.hub.hud.HudTextStyle::load,
                com.killer560.hub.util.SkyblockGate::reload,
                com.killer560.hub.hud.HudConfig::load,
        };
        int failed = run(loaders, "A config failed to reload after applying a profile");
        failed += run(featureLoaders(), "A config failed to reload after applying a profile");
        return failed + com.killer560.hub.modules.Modules.runConfigLoaders();
    }

    private static int run(Runnable[] steps, String warning) {
        int failed = 0;
        for (Runnable step : steps) {
            try {
                step.run();
            } catch (Throwable t) {
                failed++;
                LOGGER.warn("[Profiles] " + warning, t);
            }
        }
        return failed;
    }

    /** The loaders of features outside core; a module's own goes through {@link #on}, which skips it in a jar without
     *  that module (a method reference to a class the jar lacks would fail where the array is built). */
    private static Runnable[] featureLoaders() {
        return new Runnable[]{
                // Missing from this list: applying a profile wrote their file but left the old values in memory, and the next save put them back.
                on("lib-auto", () -> com.killer560.hub.autodebuff.AutoDebuffConfig.load()),
                on("lib-auto", () -> com.killer560.hub.autoclear.AutoClearConfig.load()),
                on("lib-auto", () -> com.killer560.hub.autosecret.AutoSecretConfig.load()),
                com.killer560.hub.sharesite.ShareToWebsiteConfig::load,
                com.killer560.hub.intro.IntroConfig::load,
                com.killer560.hub.islands.IslandConfig::loadAll,
                com.killer560.hub.updatecheck.UpdateCheckConfig::load,
                com.killer560.hub.autoupdate.AutoUpdateConfig::load,
                on("clicksound", () -> com.killer560.hub.clicksound.ClickSoundConfig.load()),
                on("clicksound", () -> com.killer560.hub.clicksound.SoundEffectConfig.load()),
                on("lib-social", () -> com.killer560.hub.social.FriendsListConfig.load()),
                on("lib-auto", () -> com.killer560.hub.autopuzzles.AutoPuzzlesConfig.load()),
                on("discordrpc", () -> com.killer560.hub.discordrpc.DiscordRpcConfig.load()),
                on("lib-social", () -> com.killer560.hub.profileviewer.ProfileViewerConfig.load()),
                on("lib-movement", () -> com.killer560.hub.cheatutils.CheatUtilsConfig.load()),
                on("lib-auto", () -> com.killer560.hub.dungeonbreaker.DungeonBreakerConfig.load()),
                on("lib-auto", () -> com.killer560.hub.dungeonextras.DungeonExtrasConfig.load()),
                on("dungeoninfo", () -> com.killer560.hub.dungeoninfo.DungeonInfoConfig.load()),
                on("etherwarp", () -> com.killer560.hub.etherwarp.EtherwarpWaypointsConfig.load()),
                // Not here on purpose: the stores of shared content (ProfileData.SHARED_NAMES) - Etherwarp
                // Waypoints, Waypoint Routes, Auto Routes, Inventory Sorter layouts. A profile never changes their files, and
                // re-reading them would only drop an unsaved edit, stop a running route or discard a recording.
                on("lib-movement", () -> com.killer560.hub.blink.BlinkConfig.load()),
                on("lib-movement", () -> com.killer560.hub.zpew.ZeroPingEtherwarpConfig.load()),
                on("lib-movement", () -> com.killer560.hub.leftclickew.LeftClickEtherwarpConfig.load()),
                on("lib-auto", () -> com.killer560.hub.fastleap.FastLeapConfig.load()),
                on("displayoptions", () -> com.killer560.hub.fullbright.FullbrightConfig.load()),
                on("lib-items", () -> com.killer560.hub.itembrowser.ItemBrowserConfig.load()),
                on("lib-items", () -> com.killer560.hub.itemprotect.ItemProtectConfig.load()),
                on("lib-items", () -> com.killer560.hub.itemrarity.ItemRarityConfig.load()),
                on("lib-social", () -> com.killer560.hub.accadvisor.AccessoryAdvisorConfig.load()),
                on("livemap", () -> com.killer560.hub.livemap.LiveMapConfig.load()),
                on("livemap", () -> com.killer560.hub.livemap.predict.PredictiveRoomsConfig.load()),
                on("livemap", () -> com.killer560.hub.mapping.MappingConfig.load()),
                on("lib-social", () -> com.killer560.hub.modchat.ModChatConfig.load()),
                on("lib-social", () -> com.killer560.hub.interop.InteropConfig.load()),
                on("displayoptions", () -> com.killer560.hub.nofire.NoFireConfig.load()),
                com.killer560.hub.objecthider.ObjectHiderConfig::load,
                on("lib-social", () -> com.killer560.hub.partydata.PartyDataConfig.load()),
                com.killer560.hub.bridge.BridgeConfig::load,
                com.killer560.hub.util.BoxStyles::load,
                com.killer560.hub.util.SlotStyles::load,
                on("lib-dungeon", () -> com.killer560.hub.puzzlesolvers.SolverEspConfig.load()),
                on("lib-items", () -> com.killer560.hub.rngmeter.RngMeterConfig.load()),
                on("secrets", () -> com.killer560.hub.secrets.SecretsConfig.load()),
                on("secretwaypoints", () -> com.killer560.hub.secretwaypoints.SecretWaypointsConfig.load()),
                on("lib-inventory", () -> com.killer560.hub.storageoverlay.StorageOverlayConfig.load()),
                on("lib-auto", () -> com.killer560.hub.leveraura.LeverAuraConfig.load()),
                // After LeverAuraConfig: an old In Boss file's Lights keys migrate into this one as that loads.
                on("itemhighlight", () -> com.killer560.hub.itemhighlight.DungeonItemHighlightConfig.load()),
                on("lib-items", () -> com.killer560.hub.pricetooltip.PriceTooltipConfig.load()),
                on("carrytracker", () -> com.killer560.hub.carrytracker.CarryTrackerConfig.load()),
                on("lib-dungeon", () -> com.killer560.hub.runsummary.RunSummaryConfig.load()),
                // Each wrote their files, and the next save put the old in-memory values back.
                // Each read its file once per session or was never listed, so a profile's value stayed until a restart and the next save wrote the old one back.
        };
    }

    /** {@code load} when module {@code id} is in the jar; a lambda, so the class is only touched then. */
    private static Runnable on(String id, Runnable load) {
        return () -> {
            if (com.killer560.hub.modules.Modules.installed(id)) {
                load.run();
            }
        };
    }

    /** Derived runtime state not re-read from config on its own. */
    private static int refreshDerivedState() {
        int failed = run(featureRefreshers(), "A feature failed to refresh after applying a profile");
        return failed + com.killer560.hub.modules.Modules.runDerived();
    }

    private static Runnable[] featureRefreshers() {
        return new Runnable[]{
                // Data a profile carries (ProfileData) that a feature holds in memory: re-read it from disk.
                // Shared content: re-read only when the profile selects another file.
                on("lib-auto", () -> com.killer560.hub.dungeonextras.BreakerAuraStore.reloadIfSwitched()),
                // The Dungeon Map's own checkmark sprites (killer560smod-livemap-checkmarks).
                on("livemap", () -> com.killer560.hub.livemap.MapMarks.reloadUserSprites()),
        };
    }


    /** Where his HUD elements sit and how big they are: a layout, not a switch, so a blank profile carries it over. */
    private static final String HUD_FILE = "killer560smod-hud.json";

    /** "New Blank Profile": makes, without switching to it, a profile in which every setting switch is OFF. No live setting changes. Never
     *  call it holding this class's lock: what goes into it is made on the game's thread, a piece per frame. */
    public static Result blankProfile(String rawName) {
        return writeBlankProfile(rawName, BlankProfile.build(piece -> Minecraft.getInstance().submit(piece).join()));
    }

    private static synchronized Result writeBlankProfile(String rawName, BlankProfile.Blank blank) {
        String base = rawName == null ? "" : sanitize(rawName);
        if (base.isEmpty()) {
            base = "Blank";
        }
        String name = base;
        for (int n = 2; Files.exists(PROFILES_DIR.resolve(name)); n++) {
            name = base + " " + n;
        }
        Path dir = PROFILES_DIR.resolve(name);
        int off = blank.off();
        try {
            Files.createDirectories(dir);
            for (java.util.Map.Entry<Path, String> e : blank.files().entrySet()) {
                String fileName = e.getKey().getFileName().toString();
                if (isProfileSettingFile(fileName)) {
                    Files.writeString(dir.resolve(fileName), e.getValue(), StandardCharsets.UTF_8);
                }
            }
            Path hud = ModPaths.config(HUD_FILE);
            if (Files.isRegularFile(hud)) {
                retry(() -> Files.copy(hud, dir.resolve(HUD_FILE), StandardCopyOption.REPLACE_EXISTING));
            }
            for (java.util.Map.Entry<String, String> e : BlankProfile.EXTRA_SWITCHES.entrySet()) {
                com.google.gson.JsonObject file = readJsonQuietly(ModPaths.config(e.getKey()));
                if (file == null) file = new com.google.gson.JsonObject();
                file.addProperty(e.getValue(), false);
                Files.writeString(dir.resolve(e.getKey()),
                        new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(file), StandardCharsets.UTF_8);
                off++;
            }
            // The stamp without a data folder: it carries no presets, cringe lines or other data.
            ProfileData.writeMeta(dir);
        } catch (IOException e) {
            LOGGER.warn("[Profiles] blank profile failed", e);
            deleteFolderQuietly(dir);
            return new Result(false, "§cFailed to make a blank profile: " + e.getMessage());
        }
        LOGGER.info("[Profiles] Blank profile \"{}\": {} switch(es) off", name, off);
        return new Result(true, "§a[Profiles] Created blank profile \"" + name
                + "\" (every setting off). Load it to use it.");
    }

    /** Renames a saved profile: the folder is moved, the active marker and the auto-save follow, and a name another profile has is refused (capitals-only changes are allowed). */
    public static synchronized Result renameProfile(String rawOld, String rawNew) {
        String oldName = sanitize(rawOld == null ? "" : rawOld);
        String newName = sanitize(rawNew == null ? "" : rawNew);
        if (newName.isEmpty()) return new Result(false, "§cType a name for the profile first.");
        Path from = PROFILES_DIR.resolve(oldName);
        if (oldName.isEmpty() || !Files.isDirectory(from)) return new Result(false, "§cNo profile named \"" + oldName + "\".");
        if (newName.equals(oldName)) return new Result(true, "§a[Profiles] \"" + oldName + "\" keeps its name.");
        Path to = PROFILES_DIR.resolve(newName);
        if (Files.exists(to) && !newName.equalsIgnoreCase(oldName)) {
            return new Result(false, "§cThere is already a profile named \"" + newName + "\".");
        }
        // A change made in the last two seconds still belongs to the folder about to move.
        syncActiveProfile();
        try {
            boolean wasActive = oldName.equals(getActiveProfile());
            if (newName.equalsIgnoreCase(oldName)) {
                // Windows treats both spellings as one folder and a direct move does nothing: go through another name.
                Path between = PROFILES_DIR.resolve(oldName + " renaming");
                Files.move(from, between);
                Files.move(between, to);
            } else {
                Files.move(from, to);
            }
            if (wasActive) {
                Files.writeString(ModPaths.forWrite(ACTIVE_MARKER), newName, StandardCharsets.UTF_8);
                lastSyncedProfile = newName;
            }
            LOGGER.info("[Profiles] Renamed \"{}\" to \"{}\"{}", oldName, newName, wasActive ? " (active)" : "");
            // Profit recorded under the old name is this profile's: the trackers follow the rename (Per Mod Profile).
            runOnClientThread(() -> com.killer560.hub.gui.profit.ProfitScope.renameModProfile(oldName, newName));
            return new Result(true, "§a[Profiles] Renamed \"" + oldName + "\" to \"" + newName + "\".");
        } catch (IOException e) {
            return new Result(false, "§cFailed to rename profile: " + e.getMessage());
        }
    }

    public static synchronized Result deleteProfile(String rawName) {
        String name = sanitize(rawName);
        if (name.isEmpty()) {
            // resolve("") is PROFILES_DIR itself - without this guard a blank name deleted every exported .zip.
            return new Result(false, "§cProfile name can't be empty.");
        }
        Path dir = PROFILES_DIR.resolve(name);
        if (!Files.isDirectory(dir)) return new Result(false, "§cNo profile named \"" + name + "\".");
        try {
            ProfileData.deleteRecursive(dir);
            if (name.equals(getActiveProfile())) {
                Files.deleteIfExists(ACTIVE_MARKER);
            }
            return new Result(true, "§a[Profiles] Deleted \"" + name + "\".");
        } catch (IOException e) {
            return new Result(false, "§cFailed to delete profile: " + e.getMessage());
        }
    }

    /** Zips a profile's folder into the share folder ({@code .../killer560smod-profiles-share/<name>.zip}). {@link #shareProfile} also opens that folder. */
    public static synchronized Result exportProfile(String rawName) {
        String name = sanitize(rawName);
        if (name.isEmpty()) return new Result(false, "§cProfile name can't be empty.");
        Path dir = PROFILES_DIR.resolve(name);
        if (!Files.isDirectory(dir)) return new Result(false, "§cNo profile named \"" + name + "\".");
        // The active profile gets the last two seconds of changes first, so the zip is what he sees now.
        if (name.equals(getActiveProfile())) {
            syncActiveProfile();
        }
        Path zipPath = shareFolder().resolve(name + ".zip");
        int settings = 0;
        int data = 0;
        try (OutputStream fos = Files.newOutputStream(zipPath);
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            // The format stamp first, so an importer (and a person opening the zip) sees what made it. Written now
            // for a profile from before the stamp too: its contents are what this build would save.
            if (!Files.isRegularFile(dir.resolve(ProfileData.META_FILE))) {
                ProfileData.writeMeta(dir);
            }
            zos.putNextEntry(new ZipEntry(ProfileData.META_FILE));
            Files.copy(dir.resolve(ProfileData.META_FILE), zos);
            zos.closeEntry();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : stream) {
                    String fileName = file.getFileName().toString();
                    if (!Files.isRegularFile(file) || !isProfileSettingFile(fileName)) continue;
                    zos.putNextEntry(new ZipEntry(fileName));
                    zos.write(exportBytes(file));
                    zos.closeEntry();
                    settings++;
                }
            }
            for (java.util.Map.Entry<String, Path> e : ProfileData.storedFiles(dir).entrySet()) {
                zos.putNextEntry(new ZipEntry(ProfileData.DATA_DIR + "/" + e.getKey()));
                Files.copy(e.getValue(), zos);
                zos.closeEntry();
                data++;
            }
            return new Result(true, "§a[Profiles] Exported " + settings + " setting file(s)"
                    + (data == 0 ? "" : " and " + data + " other file(s)") + " to " + zipPath
                    + " - send that file to share it.");
        } catch (IOException e) {
            return new Result(false, "§cFailed to export profile: " + e.getMessage());
        }
    }

    /** A setting file's bytes for a zip, with its secret fields blanked again (a profile saved by hand or by an old
     *  build might still hold one). */
    private static byte[] exportBytes(Path file) throws IOException {
        Set<String> secrets = SECRET_FIELDS.get(file.getFileName().toString());
        byte[] raw = Files.readAllBytes(file);
        if (secrets == null) return raw;
        try {
            com.google.gson.JsonObject obj = com.google.gson.JsonParser
                    .parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String field : secrets) {
                if (obj.has(field)) {
                    obj.addProperty(field, "");
                }
            }
            return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(obj)
                    .getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            // Unreadable: leave it out rather than risk shipping the secret.
            return "{}".getBytes(StandardCharsets.UTF_8);
        }
    }

    /** The share folder, created if missing. */
    public static Path shareFolder() {
        try {
            Files.createDirectories(SHARE_DIR);
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not create {}", SHARE_DIR, e);
        }
        return SHARE_DIR;
    }

    /** Export, then open the share folder holding the zip in the OS file browser (through {@code ExternalOpen}, so a
     *  test run with {@code killer560.test.noExternalOpen} logs the open instead of popping a window). */
    public static Result shareProfile(String rawName) {
        Result result = exportProfile(rawName);
        if (result.success()) {
            try {
                com.killer560.hub.util.ExternalOpen.path(shareFolder());
            } catch (RuntimeException e) {
                LOGGER.warn("[Profiles] could not open {}", SHARE_DIR, e);
            }
        }
        return result;
    }

    /** Imports a shared zip into a new profile. {@code source} is an absolute path, or a filename looked up in the profiles folder. */
    public static synchronized Result importProfile(String source, String rawNewName) {
        String name = sanitize(rawNewName);
        if (name.isEmpty()) return new Result(false, "§cProfile name can't be empty.");
        Path zipPath = null;
        try {
            zipPath = Path.of(source);
            if (!Files.isRegularFile(zipPath)) {
                zipPath = PROFILES_DIR.resolve(source);
            }
            if (!Files.isRegularFile(zipPath)) {
                // Where Export puts zips.
                zipPath = SHARE_DIR.resolve(source);
            }
        } catch (RuntimeException ignored) {
            // InvalidPathException for a malformed typed path - falls through to "couldn't find".
        }
        if (zipPath == null || !Files.isRegularFile(zipPath)) {
            return new Result(false, "§cCouldn't find a file at \"" + source
                    + "\" (checked that path directly, and inside the profiles and share folders).");
        }
        Path dir = PROFILES_DIR.resolve(name);
        boolean existed = Files.isDirectory(dir);
        int count = 0;
        int data = 0;
        int unreadable = 0;
        long total = 0L;
        ProfileData.Meta meta = new ProfileData.Meta(1, null, null, null, false);
        com.google.gson.JsonObject held = new com.google.gson.JsonObject();
        try {
            Files.createDirectories(dir);
            Files.deleteIfExists(dir.resolve(HELD_BINDS_FILE));
            try (InputStream fis = Files.newInputStream(zipPath); ZipInputStream zis = new ZipInputStream(fis)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String path = entry.getName().replace('\\', '/');
                    String[] parts = path.split("/");
                    String fileName = parts[parts.length - 1];
                    // data/<entry>/... - anywhere in the zip, so a zip someone re-packed inside a folder still works.
                    int dataAt = -1;
                    for (int i = 0; i < parts.length - 1; i++) {
                        if (parts[i].equals(ProfileData.DATA_DIR)) {
                            dataAt = i;
                            break;
                        }
                    }
                    if (dataAt >= 0) {
                        String rel = String.join("/", java.util.Arrays.copyOfRange(parts, dataAt + 1, parts.length));
                        String top = parts[dataAt + 1];
                        boolean topIsDir = parts.length - dataAt - 1 > 1;
                        if (!ProfileData.isDataName(top, topIsDir) || !ProfileData.isCarriedRelative(rel)) continue;
                        Path dataRoot = dir.resolve(ProfileData.DATA_DIR);
                        Path target = dataRoot.resolve(rel).normalize();
                        if (!target.startsWith(dataRoot)) continue;
                        Files.createDirectories(target.getParent());
                        // Streamed to the file, never held whole in memory.
                        long written = copyCapped(zis, target,
                                Math.min(ProfileData.MAX_TOTAL_BYTES - total, ProfileData.maxImportBytes(rel)));
                        if (written < 0 || data >= ProfileData.MAX_IMPORT_FILES) {
                            throw new IOException("a file in the zip is too large, or it holds too many files");
                        }
                        total += written;
                        data++;
                        continue;
                    }
                    if (!fileName.equals(ProfileData.META_FILE) && !isProfileSettingFile(fileName)) continue;
                    byte[] bytes = readCapped(zis, Math.min(ProfileData.MAX_TOTAL_BYTES - total, MAX_SETTING_BYTES));
                    if (bytes == null) {
                        throw new IOException("a setting file in the zip is larger than " + (MAX_SETTING_BYTES >> 20)
                                + " MB, or the profile is larger than " + (ProfileData.MAX_TOTAL_BYTES >> 20) + " MB");
                    }
                    total += bytes.length;
                    if (fileName.equals(ProfileData.META_FILE)) {
                        meta = ProfileData.parseMeta(new String(bytes, StandardCharsets.UTF_8));
                        Files.write(dir.resolve(ProfileData.META_FILE), bytes);
                    } else {
                        try {
                            com.google.gson.JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
                        } catch (RuntimeException bad) {
                            // A broken file would only be thrown away by its config on load; say so instead.
                            unreadable++;
                            continue;
                        }
                        Files.write(dir.resolve(fileName), holdNewCommandBinds(fileName,
                                keepLiveImportLocked(fileName, bytes), held));
                        count++;
                    }
                }
            }
            if (count == 0 && data == 0) {
                // Not a profile zip: leave no empty profile behind.
                if (!existed) {
                    deleteFolderQuietly(dir);
                }
                return new Result(false, "§c[Profiles] \"" + zipPath.getFileName() + "\" has no setting files in it.");
            }
            // A locked file the zip left out would be reset to its defaults when the profile is applied, which changes
            // the locked settings too; give the profile his live values for them instead.
            for (String lockedFile : IMPORT_LOCKED_FIELDS.keySet()) {
                Path inProfile = dir.resolve(lockedFile);
                if (!Files.isRegularFile(inProfile)) {
                    byte[] onlyLive = keepLiveImportLocked(lockedFile, "{}".getBytes(StandardCharsets.UTF_8));
                    if (Files.isRegularFile(ModPaths.config(lockedFile))) {
                        Files.write(inProfile, onlyLive);
                    }
                }
            }
            if (!held.isEmpty()) {
                Files.writeString(dir.resolve(HELD_BINDS_FILE), held.toString(), StandardCharsets.UTF_8);
            }
            StringBuilder msg = new StringBuilder("§a[Profiles] Imported " + count + " setting file(s)");
            if (data > 0) {
                msg.append(" and ").append(data).append(" other file(s)");
            }
            msg.append(" into new profile \"").append(name).append("\"");
            if (meta.format() > 1) {
                msg.append(" (made on ").append(meta.describe()).append(")");
            }
            msg.append(". Load it from the Profiles tab to switch to it.").append(heldNote(name));
            if (unreadable > 0) {
                msg.append(" §e").append(unreadable).append(" damaged setting file(s) were skipped; those settings")
                        .append(" will use their defaults.");
            }
            if (meta.format() > ProfileData.FORMAT) {
                msg.append(" §eIt was made by a newer mod version; anything this version does not know is left out.");
            }
            return new Result(true, msg.toString());
        } catch (IOException | RuntimeException e) {
            // Never a crash from someone else's zip: undo and say what went wrong.
            if (!existed) {
                deleteFolderQuietly(dir);
            }
            LOGGER.warn("[Profiles] import of {} failed", zipPath, e);
            return new Result(false, "§cFailed to import profile: " + e.getMessage());
        }
    }

    /**
     * Settings a profile someone else made may never change: the Auto Update release channel, the settings that share something
     * about him with other players or the relay, and the page the Video Browser opens with the key that opens it. On import each
     * such key in the zip is replaced by his live value (or dropped).
     */
    private static final java.util.Map<String, Set<String>> IMPORT_LOCKED_FIELDS = java.util.Map.of(
            "killer560smod-autoupdate.json", Set.of("channel", "channelChosen", "enabled"),
            "killer560smod-modusers.json", Set.of("share", "shareAs"),
            "killer560smod-partydata.json", Set.of("shareEnabled"),
            "killer560smod-teammelody.json", Set.of("shareProgress"),
            "killer560smod-supporters.json", Set.of("shareIfSupporter", "shareTrail"),
            // Auto Report Bans is the player's own consent to send data about him: never set by someone else's profile.
            "killer560smod-banreport.json", Set.of("enabled", "reported", "sentAt"),
            // Auto Crash Reports likewise: the switch, the name consent and the send history are his alone.
            "killer560smod-crashreport.json", Set.of("enabled", "shareName", "enabledAt", "reported", "sentAt"),
            // Share To Website: publishing his stats is his own choice too.
            "killer560smod-sharesite.json", Set.of("enabled", "pendingDelete", "deleteFor", "noticeShown"),
            "killer560smod-shorts.json", Set.of("site", "customUrl", "toggleKey"),
            // Share Extra Data: his consent and its upload state.
            "killer560smod-shareextra.json", Set.of("enabled", "shareIdent", "shareNames", "namesKnown", "skipNotice",
                    "lastFetchMs", "lastUploadMs", "lastUploadWish", "uploadDay")
    );

    /** {@code bytes} (an imported setting file) with its {@link #IMPORT_LOCKED_FIELDS} set to the live values, each in
     *  its own place; the bytes come back untouched when they already hold the live values. */
    private static byte[] keepLiveImportLocked(String fileName, byte[] bytes) {
        Set<String> locked = IMPORT_LOCKED_FIELDS.get(fileName);
        if (locked == null) return bytes;
        com.google.gson.JsonObject current = null;
        Path live = ModPaths.config(fileName);
        if (Files.isRegularFile(live)) {
            try {
                current = com.google.gson.JsonParser
                        .parseString(Files.readString(live, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception ignored) {
                // Unreadable live file: it loads as defaults, so the locked keys are dropped below.
            }
        }
        com.google.gson.JsonObject incoming;
        try {
            incoming = com.google.gson.JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException notAnObject) {
            incoming = null;
        }
        boolean changed = incoming == null;
        if (incoming == null) {
            incoming = new com.google.gson.JsonObject();
        }
        for (String field : locked) {
            com.google.gson.JsonElement liveValue = current != null ? current.get(field) : null;
            if (java.util.Objects.equals(incoming.get(field), liveValue)) continue;
            changed = true;
            if (liveValue != null) {
                // add() on a key already there keeps its place, so the file keeps its key order.
                incoming.add(field, liveValue);
            } else {
                incoming.remove(field);
            }
        }
        if (!changed) {
            // The zip already holds his values: keep its bytes, so an import of his own export is byte for byte.
            return bytes;
        }
        return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(incoming)
                .getBytes(StandardCharsets.UTF_8);
    }

    /** Chat Keybinds' file and its pre-merge Command Shortcuts file: rows that send chat or a command as him. */
    private static final String BINDS_FILE = "killer560smod-commandkeybinds.json";
    private static final String OLD_SHORTCUTS_FILE = "killer560smod-commandshortcuts.json";
    /** In an imported profile's folder: the zip's command binds held back until he takes them (not a setting file). */
    static final String HELD_BINDS_FILE = "held-command-binds.json";

    /**
     * An imported zip may not put text on his keys that sends chat or commands as him: when its binds or custom shortcuts
     * carry any line his live ones do not, the profile gets his live rows and the zip's new rows go to {@code held}
     * ("binds" / "custom") until he takes them from the Profiles tab. Bytes come back untouched otherwise.
     */
    private static byte[] holdNewCommandBinds(String fileName, byte[] bytes, com.google.gson.JsonObject held) {
        boolean merged = fileName.equals(BINDS_FILE);
        if (!merged && !fileName.equals(OLD_SHORTCUTS_FILE)) return bytes;
        com.google.gson.JsonObject incoming;
        try {
            incoming = com.google.gson.JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException notAnObject) {
            return bytes;
        }
        com.google.gson.JsonObject live = readJsonQuietly(ModPaths.config(BINDS_FILE));
        com.google.gson.JsonArray liveBinds = array(live, "binds");
        com.google.gson.JsonArray liveCustom = array(live == null ? null : objectOrNull(live, "shortcuts"), "custom");
        Set<String> known = new java.util.HashSet<>();
        lines(liveBinds, "text", known);
        lines(liveCustom, "command", known);
        com.google.gson.JsonObject shortcuts = merged ? objectOrNull(incoming, "shortcuts") : incoming;
        int before = count(held);
        holdNew(array(merged ? incoming : null, "binds"), "text", known, held, "binds");
        holdNew(array(shortcuts, "custom"), "command", known, held, "custom");
        if (count(held) == before) return bytes;
        if (merged) incoming.add("binds", liveBinds.deepCopy());
        if (shortcuts != null) shortcuts.add("custom", liveCustom.deepCopy());
        return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(incoming).getBytes(StandardCharsets.UTF_8);
    }

    private static void holdNew(com.google.gson.JsonArray rows, String field, Set<String> known,
                                com.google.gson.JsonObject held, String into) {
        for (com.google.gson.JsonElement el : rows) {
            String line = lineOf(el, field);
            if (line.isEmpty() || known.contains(line)) continue;
            if (!held.has(into)) held.add(into, new com.google.gson.JsonArray());
            held.getAsJsonArray(into).add(el.deepCopy());
            known.add(line);
        }
    }

    private static void lines(com.google.gson.JsonArray rows, String field, Set<String> into) {
        for (com.google.gson.JsonElement el : rows) {
            String line = lineOf(el, field);
            if (!line.isEmpty()) into.add(line);
        }
    }

    private static String lineOf(com.google.gson.JsonElement el, String field) {
        if (el == null || !el.isJsonObject()) return "";
        com.google.gson.JsonElement v = el.getAsJsonObject().get(field);
        return v != null && v.isJsonPrimitive() ? v.getAsString().trim() : "";
    }

    private static int count(com.google.gson.JsonObject held) {
        return array(held, "binds").size() + array(held, "custom").size();
    }

    private static com.google.gson.JsonArray array(com.google.gson.JsonObject o, String key) {
        com.google.gson.JsonElement v = o == null ? null : o.get(key);
        return v != null && v.isJsonArray() ? v.getAsJsonArray() : new com.google.gson.JsonArray();
    }

    private static com.google.gson.JsonObject objectOrNull(com.google.gson.JsonObject o, String key) {
        com.google.gson.JsonElement v = o.get(key);
        return v != null && v.isJsonObject() ? v.getAsJsonObject() : null;
    }

    private static com.google.gson.JsonObject readJsonQuietly(Path file) {
        try {
            if (!Files.isRegularFile(file)) return null;
            com.google.gson.JsonElement el = com.google.gson.JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** The lines an imported profile's held binds would send, binds first; empty when none are held. */
    public static List<String> heldBinds(String profile) {
        List<String> out = new ArrayList<>();
        com.google.gson.JsonObject held = readJsonQuietly(PROFILES_DIR.resolve(profile).resolve(HELD_BINDS_FILE));
        for (com.google.gson.JsonElement el : array(held, "binds")) out.add(lineOf(el, "text"));
        for (com.google.gson.JsonElement el : array(held, "custom")) out.add(lineOf(el, "command"));
        out.removeIf(String::isEmpty);
        return out;
    }

    private static String heldNote(String profile) {
        List<String> lines = heldBinds(profile);
        if (lines.isEmpty()) return "";
        String shown = String.join(", ", lines.subList(0, Math.min(3, lines.size()))) + (lines.size() > 3 ? ", ..." : "");
        return " §e" + lines.size() + " command bind(s) that would send chat or commands as you were NOT imported (" + shown
                + "); the profile's Review Binds button lists them and can take them.";
    }

    /** Adds an imported profile's held binds to its Chat Keybinds (the live ones too when it is active) and forgets them. */
    public static synchronized Result takeHeldBinds(String profile) {
        Path dir = PROFILES_DIR.resolve(profile);
        com.google.gson.JsonObject held = readJsonQuietly(dir.resolve(HELD_BINDS_FILE));
        if (held == null || count(held) == 0) return new Result(false, "§c[Profiles] \"" + profile + "\" holds no command binds.");
        boolean active = profile.equals(getActiveProfile());
        Path target = active ? ModPaths.config(BINDS_FILE) : dir.resolve(BINDS_FILE);
        com.google.gson.JsonObject file = readJsonQuietly(target);
        if (file == null) file = new com.google.gson.JsonObject();
        com.google.gson.JsonObject shortcuts = objectOrNull(file, "shortcuts");
        if (shortcuts == null) {
            shortcuts = new com.google.gson.JsonObject();
            file.add("shortcuts", shortcuts);
        }
        com.google.gson.JsonArray binds = array(file, "binds");
        com.google.gson.JsonArray custom = array(shortcuts, "custom");
        binds.addAll(array(held, "binds"));
        custom.addAll(array(held, "custom"));
        file.add("binds", binds);
        shortcuts.add("custom", custom);
        try {
            Files.writeString(ModPaths.forWrite(target),
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(file), StandardCharsets.UTF_8);
            Files.deleteIfExists(dir.resolve(HELD_BINDS_FILE));
        } catch (IOException e) {
            return new Result(false, "§cCould not take the binds: " + e.getMessage());
        }
        if (active && com.killer560.hub.modules.Modules.installed("chatkeybinds")) {
            runOnClientThread(() -> com.killer560.hub.commandkeybinds.CommandKeybindsConfig.load());
        }
        return new Result(true, "§a[Profiles] Took " + count(held) + " command bind(s) into \"" + profile + "\".");
    }

    /** The most a single setting file (or the stamp) in an imported zip may be: they are small JSON, held in memory. */
    private static final long MAX_SETTING_BYTES = 32L * 1024 * 1024;

    /** Streams the rest of a zip entry into {@code target}; returns the bytes written, or -1 (target deleted) once it
     *  passes {@code limit} bytes. */
    private static long copyCapped(InputStream in, Path target, long limit) throws IOException {
        long read = 0;
        try (OutputStream out = Files.newOutputStream(target)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                read += n;
                if (read > limit) {
                    out.close();
                    Files.deleteIfExists(target);
                    return -1;
                }
                out.write(buf, 0, n);
            }
        }
        return read;
    }

    /** Reads the rest of a zip entry, or null once it passes {@code limit} bytes. */
    private static byte[] readCapped(InputStream in, long limit) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long read = 0;
        while ((n = in.read(buf)) > 0) {
            read += n;
            if (read > limit) return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void deleteFolderQuietly(Path dir) {
        try {
            ProfileData.deleteRecursive(dir);
        } catch (IOException ignored) {
        }
    }


    /** The drop folder, created if missing - what the Profiles tab's Import button opens. */
    public static Path importFolder() {
        try {
            Files.createDirectories(IMPORT_DIR);
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not create {}", IMPORT_DIR, e);
        }
        return IMPORT_DIR;
    }

    /**
     * Imports every .zip in the drop folder as a new profile named after the file (" 2", " 3"... if taken), then moves each into imported/,
     * failed ones too, so a bad file is reported once. A zip that cannot be moved yet (still being written) is undone and retried next poll.
     */
    public static synchronized List<String> importDroppedFiles() {
        List<String> messages = new ArrayList<>();
        if (!Files.isDirectory(IMPORT_DIR)) return messages;
        List<Path> zips = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(IMPORT_DIR)) {
            for (Path p : stream) {
                if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                    zips.add(p);
                }
            }
        } catch (IOException e) {
            return messages;
        }
        for (Path zip : zips) {
            String file = zip.getFileName().toString();
            String base = sanitize(file.substring(0, file.length() - 4));
            if (base.isEmpty()) {
                base = "Imported";
            }
            String name = base;
            for (int n = 2; Files.exists(PROFILES_DIR.resolve(name)); n++) {
                name = base + " " + n;
            }
            Result result = importProfile(zip.toString(), name);
            try {
                Path done = IMPORT_DIR.resolve("imported");
                Files.createDirectories(done);
                Files.move(zip, done.resolve(file), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                if (result.success()) {
                    deleteFolderQuietly(PROFILES_DIR.resolve(name));
                }
                continue;
            }
            messages.add(result.success()
                    ? "§a[Profiles] Imported \"" + file + "\" as profile \"" + name + "\"." + heldNote(name)
                    : result.message());
        }
        return messages;
    }


    /**
     * Polls the live setting files every AUTO_SAVE_PERIOD_MS on a background thread and copies any newer than the active profile's
     * copy into it (the interval is the debounce); a file deleted since the previous poll is deleted from the profile too, never on a
     * first poll. Secret fields are stripped as Save does. Runs under the class lock, so it never interleaves with applyProfile.
     */
    private static final long AUTO_SAVE_PERIOD_MS = 2000L;
    /** How long closing the game waits for a Profiles page action that is still running. */
    private static final long EXIT_WAIT_NS = 20_000_000_000L;
    /** Live setting-file names seen by the previous poll for the active profile; null right after a switch. */
    private static Set<String> lastLiveNames;
    /** The same for the active profile's data files (ProfileData); null right after a switch. */
    private static Set<String> lastLiveData;
    private static String lastSyncedProfile;
    private static java.util.concurrent.ScheduledExecutorService autoSaveExecutor;

    /** Re-reads of a module's shared-content stores, run after the shared-content merge. */
    public static final List<Runnable> SHARED_STORES = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Starts the auto-save / import poll. Call once from client init. */
    public static synchronized void startBackgroundTasks() {
        if (autoSaveExecutor != null) return;
        // Once per instance (a marker file after): every profile's old copy of shared content joins the live files, and
        // the stores that may already hold the old live copy read again.
        SharedContent.mergeV2(PROFILES_DIR);
        if (SharedContent.mergeOnce(PROFILES_DIR) > 0) {
            runOnClientThread(() -> {
                List<Runnable> stores = new ArrayList<>(SHARED_STORES);
                stores.addAll(List.<Runnable>of(
                        on("lib-auto", () -> com.killer560.hub.dungeonextras.BreakerAuraStore.reload()),
                        () -> {
                            if (com.killer560.hub.modules.Modules.installed("autoroutes")) com.killer560.hub.autoroutes.RouteStore.reload();
                        },
                        () -> {
                            if (com.killer560.hub.modules.Modules.installed("routes")) {
                                com.killer560.hub.routes.RouteStore.load();
                            }
                        },
                        on("etherwarp", () -> com.killer560.hub.etherwarp.EtherwarpWaypointsStore.load()),
                        on("livemap", () -> com.killer560.hub.livemap.MapMarks.reloadUserSprites())));
                for (Runnable r : stores) {
                    try {
                        r.run();
                    } catch (Throwable t) {
                        LOGGER.warn("[Profiles] a store failed to re-read after the shared-content merge", t);
                    }
                }
            });
        }
        autoSaveExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "killer560smod-profiles-autosave");
            t.setDaemon(true);
            return t;
        });
        autoSaveExecutor.scheduleWithFixedDelay(ProfileManager::pollOnce,
                AUTO_SAVE_PERIOD_MS, AUTO_SAVE_PERIOD_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        // The Profiles page's last clicks finish, and a change made in the last two seconds before quitting must still land.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            finishPageWork(client);
            syncActiveProfile();
        });
        // A crash skips that; the file work already running still ends, so no profile is left half written.
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                pageWork.completeOnTimeout(null, EXIT_WAIT_NS, java.util.concurrent.TimeUnit.NANOSECONDS).join(), "killer560smod-profiles-exit"));
    }

    private static void pollOnce() {
        try {
            com.killer560.hub.shared.SharedWriter.drainSettings(60_000); // a copy made before the disk has a change keeps the old value
            syncActiveProfile();
            List<String> imported = importDroppedFiles();
            if (!imported.isEmpty()) {
                Minecraft client = Minecraft.getInstance();
                if (client != null) {
                    client.execute(() -> {
                        for (String message : imported) {
                            com.killer560.hub.notify.ModOverlayMessage.show(message, 5000);
                        }
                        // The overlay draws behind the settings menu, so refresh the list he is looking at.
                        if (com.killer560.hub.compat.McCompat.screen(client) instanceof com.killer560.hub.gui.ModScreen screen) {
                            screen.refresh();
                        }
                    });
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[Profiles] auto-save poll failed", t);
        }
    }

    /** Copies every live setting file newer than the active profile's copy into it. Safe to call from any thread. */
    public static synchronized void syncActiveProfile() {
        com.killer560.hub.shared.SharedWriter.drainSettings(5000);
        String active = getActiveProfile();
        Path dir = active == null ? null : PROFILES_DIR.resolve(sanitize(active));
        if (dir == null || !Files.isDirectory(dir)) {
            lastLiveNames = null;
            lastLiveData = null;
            lastSyncedProfile = null;
            return;
        }
        if (!active.equals(lastSyncedProfile)) {
            lastLiveNames = null;
            lastLiveData = null;
            lastSyncedProfile = active;
        }
        Set<String> liveNames = new java.util.HashSet<>();
        boolean firstLook = lastLiveNames == null;
        int copied = 0;
        for (Path live : liveConfigFiles()) {
            String fileName = live.getFileName().toString();
            liveNames.add(fileName);
            Path stored = dir.resolve(fileName);
            try {
                // Once a session also when the live file is no newer: a power loss can have left the profile's copy unreadable.
                if (Files.isRegularFile(stored)
                        && Files.getLastModifiedTime(live).compareTo(Files.getLastModifiedTime(stored)) <= 0
                        && (!firstLook || com.killer560.hub.util.ConfigJson.readable(stored))) {
                    continue;
                }
                if (copyToProfile(live, stored)) copied++;
            } catch (IOException e) {
                // Mid-write by its own config class; the next poll picks it up.
            }
        }
        int removed = 0;
        if (lastLiveNames != null) {
            for (String gone : lastLiveNames) {
                if (!liveNames.contains(gone) && !SECRET_FIELDS.containsKey(gone)) {
                    try {
                        if (Files.deleteIfExists(dir.resolve(gone))) {
                            removed++;
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        }
        lastLiveNames = liveNames;
        // GIFs, presets, routes and the rest (ProfileData), the same way.
        int[] dataCounts = new int[2];
        lastLiveData = ProfileData.sync(dir, lastLiveData, dataCounts);
        // Files this build just wrote are this build's: re-stamp, so a later load runs only the migrations they need.
        if ((copied > 0 || removed > 0) && dataCounts[0] == 0 && dataCounts[1] == 0) {
            try {
                ProfileData.writeMeta(dir);
            } catch (IOException ignored) {
            }
        }
        copied += dataCounts[0];
        removed += dataCounts[1];
        if (copied > 0 || removed > 0) {
            LOGGER.info("[Profiles] Auto-saved {} changed setting file(s) into \"{}\"{}", copied, active,
                    removed == 0 ? "" : " and removed " + removed + " reset one(s)");
        }
    }
}
