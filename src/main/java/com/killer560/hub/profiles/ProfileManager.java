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
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Real config-file profile system - killer560's "custom mod profiles... clicking between them will
 * change which settings" request. A profile is a real, plain snapshot of every one of this mod's own
 * `killer560smod-*.json` setting files, copied into its own folder under
 * {@code config/killer560/system/profiles/killer560smod-profiles/<name>/}. Applying a profile overwrites the live JSON files on disk
 * and then re-runs every config class's static {@code load()} on the client thread (see
 * {@link #reloadAllConfigs()}). Before 2026-09-15 it only wrote the files: every {@code XyzConfig} keeps its
 * settings in a static instance loaded once per session, so the next {@code save()} of ANY setting wrote
 * the old in-memory values straight back over the just-applied profile.
 * <p>
 * Since 2026-10-13 a profile also carries every other file the mod keeps per user (GIFs, presets, routes...) in a
 * {@code data/} folder, and a {@code profile.json} format stamp - see {@link ProfileData}.
 * <p>
 * Deliberately EXCLUDES real credentials/caches that should never be silently overwritten or shared:
 * the direct-session-login token, per-account proxy assignments (tied to this user's own saved
 * accounts/proxy service, meaningless on another PC), and the RNG-meter/storage-overlay caches (real
 * run data, not a "setting").
 */
public final class ProfileManager {

    private static final Logger LOGGER = ModLog.get("killer560smod-profiles");
    private static final Path PROFILES_DIR = ModPaths.config("killer560smod-profiles");
    private static final Path ACTIVE_MARKER = ModPaths.config("killer560smod-active-profile.txt");
    /** Drop folder for received profiles (killer560, 2026-10-04: "add a button to import a new file that opens the
     *  file location"). Every .zip put here is imported as a new profile named after the file and then moved into
     *  {@code imported/}, so it is never imported twice. A sibling of {@link #PROFILES_DIR}, not inside it, because
     *  every folder in there is listed as a profile. */
    private static final Path IMPORT_DIR = ModPaths.config("killer560smod-profiles-import");
    /** Where Export puts a profile's zip, and the folder it then opens (killer560, 2026-10-08: "When it zips a profile
     *  to share, have it open a share folder that has that zip in it"). A sibling of {@link #PROFILES_DIR} like the
     *  import folder, so nothing in it is ever listed as a profile. */
    private static final Path SHARE_DIR = ModPaths.config("killer560smod-profiles-share");

    private static final Set<String> EXCLUDED_FILES = Set.of(
            "killer560smod-session-login.json",
            // Profile Viewer forge reminders (records, not settings).
            "killer560smod-profileviewer-reminders.json",
            // Reminders' pending notes (qol-port-1126): the player's own data, not a setting.
            "killer560smod-qol-reminder-list.json",
            // Downloaded community route file (a cache, refreshed daily).
            "killer560smod-communityroutes.json",
            // Mining history (chport-1104): Lobby Tracker's lobby visits, Nucleus Run Profit's runs, Profit Per Hour's
            // session - records, not settings (their settings are the *-settings.json / config files).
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
            // Croesus's per-run memory (chests seen, claims), kept with each run until it expires - run data too.
            "killer560smod-croesus-runs.json",
            // Experimentation Table profit tracker's session log + totals - also real run data.
            "killer560smod-experiments-profit.json",
            // The Bazaar Flipper's profit log (cycles) and today's NPC-sale count for the daily NPC sell limit -
            // run data and a running counter, not settings (2026-10-16).
            "killer560smod-bazaarflip-profit.json",
            "killer560smod-bazaarflip-npcsold.json",
            // Shared-store records (RecordCatalog): sim mob looks, Carnival history - records, not settings.
            "killer560smod-sim-mob-looks.json",
            "killer560smod-carnival-history.json",
            // Death Patterns record (shared store) - history, not a setting.
            "killer560smod-death-patterns.json",
            "killer560smod-sim-device-practice.json",
            "killer560smod-sim-room-drills.json",
            "killer560smod-room-costs.json",
            "killer560smod-autopilot-costs.json",
            "killer560smod-route-times.json",
            "killer560smod-guild-list.json",
            "killer560smod-invisibug-spots.json",
            // an old recording of Hypixel's Auction House menus - a log, not a setting (2026-11-02).
            "killer560smod-ahflip-menudump.txt",
            // Item Browser's downloaded Hypixel item list - a network cache, not a setting (2026-09-15 audit).
            "killer560smod-itembrowser-items-cache.json",
            // Storage Search's per-page "last seen" times - tied to the storage-overlay cache above.
            "killer560smod-storagesearch-timestamps.json",
            // The Bazaar screen's recently opened products, per SkyBlock profile - his history, not a setting.
            "killer560smod-bazaar-recent.json",
            // Share To Website's personal bests for the website boards - a shared-store record, not a setting.
            "killer560smod-board-bests.json",
            // The Auction House's downloaded listings (~3 MB) and its price history built from those scans - a
            // re-downloadable price cache, not a setting (profiles-all, 2026-10-13).
            "killer560smod-auction-cache.json",
            "killer560smod-auction-history.json",
            // Which mod version last ran on this INSTALL (ConfigMigrations). A profile carries its own version in
            // profile.json instead; copying this one in made an older profile rewind the install's stamp.
            "killer560smod-configversion.json",
            // Custom names while they are shared by every profile, and the Per-Profile Names switch itself (Name Changer,
            // 2026-10-15): the same in every profile by design, so no profile carries or changes it.
            "killer560smod-namechanger-names.json",
            // The profit trackers' Show Profit (This Account / All Accounts) and Profit Data (Shared Across Profiles /
            // Per Mod Profile) settings (2026-10-15): the same in every profile, like the profit logs they choose from,
            // so applying a profile never changes which profit is shown.
            "killer560smod-profit-trackers.json",
            // Found by the profreload-1102 audit: data, not settings, so a profile must neither carry them nor delete
            // them on apply. His own Bazaar orders as Hypixel's menu last showed them (live server state); every egg
            // spot this client has seen (a cache); the sim's measured floor sizes (a log) and its recently used rooms
            // (history); Storage Search's opened island chests and wardrobe/pet pages (caches of what he owns); and
            // the Egg Tracker's and Luck's old per-instance record files, folded into the shared records store like
            // the Croesus log above.
            "killer560smod-bazaar-orders.json",
            "killer560smod-eggpositions.json",
            "killer560smod-floor-sizes.json",
            "killer560smod-sim-recent.json",
            "killer560smod-storagesearch-chests.json",
            "killer560smod-storagesearch-extras.json",
            "killer560smod-eggtracker.json",
            "killer560smod-luck-records.json",
            // The old Save button's designs, folded once into the Design a Map list (SimMapHistory), which is history.
            "killer560smod-simmaps.json"
    );

    /** Whether a file name is one of this mod's own setting files that profiles may copy. Applied on
     *  save AND on apply/import/export (2026-09-15 audit): previously apply/import copied EVERY {@code *.json}
     *  in the profile folder / zip straight into the config dir, so a shared zip that happened to contain
     *  {@code killer560smod-session-login.json} or {@code killer560smod-account-proxies.json} (or any other
     *  mod's config name) silently overwrote this user's own login token / proxy assignments. */
    private static boolean isProfileSettingFile(String fileName) {
        return fileName != null
                && fileName.startsWith("killer560smod-")
                && fileName.endsWith(".json")
                && !EXCLUDED_FILES.contains(fileName)
                // ProfileData's list names a few .json files too (intro.json, sim-map-history.json,
                // partyfinder-stats-cache.json), but ProfileData only judges data entries and a plain .json is a
                // setting file to it, so until 2026-11-02 those three still rode in profiles as settings.
                && !ProfileData.isExcludedKey(fileName.substring(ModPaths.PREFIX.length()))
                // Routes and waypoints every profile shares (profshare-1112): never saved, replaced or reset by one.
                && !ProfileData.isShared(fileName)
                && !ModPaths.isRetired(fileName);
    }

    /**
     * Setting files that are legitimately part of a profile but carry one per-user secret field alongside
     * the real settings (2026-09-16 audit): the Profile Viewer's own Hypixel API key lives in
     * {@code killer560smod-profileviewer.json} next to its source/keybind/page settings. Excluding the whole
     * file would drop those settings from profiles, so instead the secret fields are blanked when a profile
     * is saved (and therefore exported) and the user's live value is kept when a profile is applied.
     */
    private static final java.util.Map<String, Set<String>> SECRET_FIELDS = java.util.Map.of(
            "killer560smod-profileviewer.json", Set.of("apiKey"),
            // The old built-in Hypixel key that v1.0.0/v1.1.0 wrote here (RngMeterConfig now scrubs it on load; this
            // covers a file not yet loaded by a current build, and profiles saved before it).
            "killer560smod-rngmeter.json", Set.of("hypixelApiKey")
    );

    /** Copies {@code source} to {@code target} with that file's secret fields blanked. Returns false (and
     *  writes nothing) when the file has no secret fields or can't be parsed, so the caller falls back to a
     *  plain copy. */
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

    /** Copies profile file {@code source} over live file {@code live}, keeping the live file's secret fields
     *  when the profile's copy has them blank/missing (a shared profile never carries them). Returns false
     *  when the file has no secret fields or can't be merged, so the caller falls back to a plain copy. */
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

    /** Filesystem-safe folder name for a profile - anything outside letters/digits/space/underscore/
     *  hyphen becomes an underscore, matching the mod's other simple sanitizers (e.g. Posmsg names). */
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

    private static List<Path> liveConfigFiles() {
        // Every killer560smod-*.json across the config/killer560 tree, at feature-folder depth only - so the copies
        // inside this class's own profiles folder are never read back as live settings.
        List<Path> files = new ArrayList<>();
        for (Path entry : ModPaths.settingFiles()) {
            if (isProfileSettingFile(entry.getFileName().toString())) {
                files.add(entry);
            }
        }
        return files;
    }

    /** Snapshots every current setting file into a new (or overwritten) profile folder. */
    public static synchronized Result saveCurrentAsProfile(String rawName) {
        String name = sanitize(rawName);
        if (name.isEmpty()) return new Result(false, "§cProfile name can't be empty.");
        try {
            // A queued Waypoint Routes save must reach the disk first (its store's reload used to do this before it left the list).
            com.killer560.hub.routes.AsyncFileWriter.flush();
            com.killer560.hub.shared.SharedWriter.drain(2000);
            Path dir = PROFILES_DIR.resolve(name);
            Files.createDirectories(dir);
            int count = 0;
            for (Path file : liveConfigFiles()) {
                Path target = dir.resolve(file.getFileName());
                if (!copyWithSecretsStripped(file, target)) {
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                }
                count++;
            }
            int data = ProfileData.snapshot(dir);
            return new Result(true, "§a[Profiles] Saved " + count + " setting file(s)"
                    + (data == 0 ? "" : " and " + data + " other file(s)") + " as profile \"" + name + "\".");
        } catch (IOException e) {
            return new Result(false, "§cFailed to save profile: " + e.getMessage());
        }
    }

    /** Overwrites every live setting file with the ones stored in the given profile, marks it active, and
     *  reloads every in-memory config from the new files - see class doc. */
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
            java.util.Set<String> inProfile = new java.util.HashSet<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : stream) {
                    if (!Files.isRegularFile(file) || !isProfileSettingFile(file.getFileName().toString())) continue;
                    inProfile.add(file.getFileName().toString());
                    // The name decides the folder, exactly as it does for the feature that reads the file.
                    // Its folder may not exist yet: a feature's folder is made by its first save (2026-10-26).
                    Path live = ModPaths.forWrite(ModPaths.config(file.getFileName().toString()));
                    if (!copyPreservingSecrets(file, live)) {
                        Files.copy(file, live, StandardCopyOption.REPLACE_EXISTING);
                    }
                    count++;
                }
            }
            // A setting file the profile does NOT carry is RESET, not left alone.
            //
            // killer560 (2026-09-27): "I can type in the profiles tab but when I swap over between them it doesn't
            // actually adjust my settings. I tried turning leap counter on and saving that and it looks like it
            // will re-enable the setting but it wwont turn it off if I swap to a variant without leapcounter on."
            //
            // That is exactly this loop's absence. Applying a profile only ever copied the files the profile HAD,
            // so a feature whose config file did not exist when the profile was captured was simply skipped - and
            // whatever the live file said stayed. Turning something on is a file that exists and gets copied;
            // turning it off again is a file that is missing and got ignored. Hence "it re-enables but never
            // disables", and hence a profile that only ever accumulates settings.
            //
            // Deleting the live file is the reset: every config in here loads its own defaults when the file is
            // absent, which is the same path a fresh install takes. profileviewer is the one exception - it holds
            // his API key (SECRET_FIELDS), a shared profile never carries it, and losing it on every profile
            // switch would be its own bug.
            int reset = 0;
            for (Path live : liveConfigFiles()) {
                String fileName = live.getFileName().toString();
                if (inProfile.contains(fileName) || SECRET_FIELDS.containsKey(fileName)) continue;
                if (Files.deleteIfExists(live)) {
                    reset++;
                }
            }
            // A profile written by another mod version: run the config migrations the version change calls for on the
            // files just copied in, exactly as a startup on a new version does (format 1 has no version: run all).
            ProfileData.Meta meta = ProfileData.readMeta(dir);
            com.killer560.hub.configversion.ConfigMigrations.runForProfile(meta.modVersion());
            // Everything else it carries (GIFs, presets, routes...): replaced as a set. A profile from before the
            // data folder existed leaves the live data alone (null).
            int[] data = ProfileData.apply(dir);
            Files.writeString(ModPaths.forWrite(ACTIVE_MARKER), name, StandardCharsets.UTF_8);
            // The live files now ARE this profile; its auto-save starts from here.
            lastLiveNames = null;
            lastLiveData = null;
            lastSyncedProfile = name;
            runOnClientThread(ProfileManager::reloadAllConfigs);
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
            // Shown nowhere on screen (killer560, 2026-10-15: "Dont show this text on screen whenver I profile swap"): the
            // line is logged, and the Result still carries it for a caller that wants it (the tests).
            LOGGER.info("[Profiles] {}", msg.toString().replaceAll("§.", ""));
            return new Result(true, msg.toString());
        } catch (IOException e) {
            return new Result(false, "§cFailed to apply profile: " + e.getMessage());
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
     * Re-reads every setting file a profile can contain into its in-memory config, then refreshes the few
     * features that hold state derived from their config rather than reading it live. Must run on the client
     * thread (GIF/DVD textures, the GLFW window). Each reload is isolated so one failure can't leave later
     * configs holding stale values that their next save would write back over the profile.
     * <p>
     * Deliberately NOT reloaded - the files {@link #EXCLUDED_FILES} keeps out of profiles (session login,
     * account proxies, RNG item log, storage-overlay cache, Croesus/Experiments profit logs, item-browser
     * cache, storage-search timestamps) plus configs that don't use the {@code killer560smod-*.json} name
     * so are never in a profile ({@code proxyclient.json} / ProxyConfig, {@code spotify-lyrics-lastfm.json} /
     * SpotifyLyricsFeature, the Cringe lines .txt).
     * <p>
     * Checked for startup-derived state (2026-09-15): HudElementRegistry resolves positions/scales from
     * HudConfig on every call, the HUD-editor / command / ability / loadout keybinds poll their config each
     * tick, NameChangerFeature rebuilds when {@code NameChangerConfig.version()} changes (load() bumps it),
     * HeldItemConfig.load() refreshes its {@code active} mirror, and no class keeps a config instance in a
     * field - so only GIF Player, DVD and the borderless window need an explicit refresh below. When adding
     * a new {@code killer560smod-*.json} config, add its load() here.
     */
    static void reloadAllConfigs() {
        boolean borderlessBefore = com.killer560.hub.window.WindowModeConfig.getInstance().isBorderlessFullscreenEnabled();
        int failed = reloadConfigsOnly();
        failed += refreshDerivedState(borderlessBefore, true);
        LOGGER.info("[Profiles] Reloaded every config after applying a profile ({} failure(s))", failed);
    }

    /** Every config's {@code load()}, nothing else. Returns the failures. */
    private static int reloadConfigsOnly() {
        Runnable[] loaders = {
                com.killer560.hub.abilitykeybinds.AbilityKeybindsConfig::load,
                com.killer560.hub.autokick.AutoKickConfig::load,
                com.killer560.hub.autoclosechest.AutoCloseChestConfig::load,
                // Missing from this list until the testkit's profile round trip (2026-10-04) caught them: applying a
                // profile wrote their file but left the old values in memory, and the next save put those back.
                com.killer560.hub.autodebuff.AutoDebuffConfig::load,
                com.killer560.hub.autosell.AutoSellConfig::load,
                com.killer560.hub.autoanvil.AutoAnvilConfig::load,
                // Also missing until the testkit's 320-ui-profiles caught them on 2026-10-07.
                com.killer560.hub.autoclear.AutoClearConfig::load,
                com.killer560.hub.autosecret.AutoSecretConfig::load,
                com.killer560.hub.util.CorrectionAlarmConfig::load,
                com.killer560.hub.macrostop.MacroStopConfig::load,
                com.killer560.hub.bazaarflip.BazaarFlipConfig::load,
                com.killer560.hub.ahflip.AhFlipConfig::load,
                com.killer560.hub.bugreport.BugReportConfig::load,
                com.killer560.hub.banreport.BanReportConfig::load,
                com.killer560.hub.crashreport.CrashReportConfig::load,
                com.killer560.hub.sharesite.ShareToWebsiteConfig::load,
                com.killer560.hub.intro.IntroConfig::load,
                com.killer560.hub.sessionrecorder.SessionRecorderConfig::load,
                com.killer560.hub.invsort.InventorySorterConfig::load,
                // The Mining category's features from staging-mining-3 (2026-11-04).
                com.killer560.hub.mining.profit.MiningProfitConfig::load,
                com.killer560.hub.mining.nucleus.NucleusRunProfitConfig::load,
                com.killer560.hub.mining.chmap.CrystalHollowsMapConfig::load,
                com.killer560.hub.mining.metaldetector.MetalDetectorConfig::load,
                com.killer560.hub.mining.events.MiningEventsConfig::load,
                com.killer560.hub.mining.lobby.LobbyTrackerConfig::load,
                com.killer560.hub.mining.crystals.CrystalTrackerConfig::load,
                com.killer560.hub.mining.scanner.StructureScannerConfig::load,
                com.killer560.hub.mining.ghosts.GhostEspConfig::load,
                com.killer560.hub.islands.IslandConfig::loadAll,
                com.killer560.hub.updatecheck.UpdateCheckConfig::load,
                com.killer560.hub.autoupdate.AutoUpdateConfig::load,
                com.killer560.hub.cringe.CringeConfig::load,
                com.killer560.hub.gui.MenuConfig::load,
                com.killer560.hub.gui.ModuleKeybinds::load,
                com.killer560.hub.clicksound.ClickSoundConfig::load,
                com.killer560.hub.clicksound.SoundEffectConfig::load,
                com.killer560.hub.sounddisabler.SoundDisablerConfig::load,
                com.killer560.hub.collectiontracker.CollectionTrackerConfig::load,
                com.killer560.hub.gui.DescriptionConfig::load,
                com.killer560.hub.gui.RecentColours::load,
                com.killer560.hub.gui.ScreenThemes::load,
                // The Themes tab's Font setting (2026-10-15).
                com.killer560.hub.fonts.FontConfig::load,
                // Each menu theme's music, font and main menu background (2026-10-21).
                com.killer560.hub.menuthemes.ThemeExtrasConfig::load,
                com.killer560.hub.autocorrect.AutoCorrectConfig::load,
                com.killer560.hub.trail.TrailConfig::load,
                com.killer560.hub.trail.RibbonTrailConfig::load,
                com.killer560.hub.heldoutline.HeldOutlineConfig::load,
                com.killer560.hub.crosshair.CustomCrosshairConfig::load,
                com.killer560.hub.position.PositionConfig::load,
                com.killer560.hub.social.BestFriendsConfig::load,
                com.killer560.hub.social.FriendsListConfig::load,
                com.killer560.hub.petwheel.PetWheelConfig::load,
                com.killer560.hub.auction.AuctionConfig::load,
                com.killer560.hub.auction.AuctionHouseConfig::load,
                com.killer560.hub.bazaar.BazaarConfig::load,
                com.killer560.hub.supporters.SupportersConfig::load,
                com.killer560.hub.spotify.SongShareConfig::load,
                com.killer560.hub.commandshortcuts.CommandShortcutsConfig::load,
                com.killer560.hub.autojoinskyblock.AutoJoinSkyblockConfig::load,
                com.killer560.hub.automeow.AutoMeowConfig::load,
                com.killer560.hub.architect.ArchitectDraftConfig::load,
                com.killer560.hub.autopuzzles.AutoPuzzlesConfig::load,
                com.killer560.hub.motionblur.MotionBlurConfig::load,
                com.killer560.hub.darkmode.DarkModeConfig::load,
                com.killer560.hub.discordrpc.DiscordRpcConfig::load,
                com.killer560.hub.arrowalign.ArrowAlignConfig::load,
                com.killer560.hub.secrettrigger.SecretTriggerbotConfig::load,
                com.killer560.hub.doorhelpers.DoorHelpersConfig::load,
                com.killer560.hub.realtime.RealTimeConfig::load,
                com.killer560.hub.hud.HudTextStyle::load,
                com.killer560.hub.spotify.SpotifyHudConfig::load,
                com.killer560.hub.spotify.SpotifyControlsConfig::load,
                com.killer560.hub.scoreboard.CustomScoreboardConfig::load,
                com.killer560.hub.profileviewer.ProfileViewerConfig::load,
                com.killer560.hub.windowlayout.WindowLayoutConfig::load,
                com.killer560.hub.util.SkyblockGate::reload,
                com.killer560.hub.bloodcamp.BloodCampConfig::load,
                com.killer560.hub.boss.LividSolverConfig::load,
                com.killer560.hub.partycommands.PartyCommandsConfig::load,
                com.killer560.hub.cheatutils.CheatUtilsConfig::load,
                com.killer560.hub.chocolatefactory.ChocolateFactoryConfig::load,
                com.killer560.hub.clicktranslate.ClickTranslateConfig::load,
                com.killer560.hub.commandkeybinds.CommandKeybindsConfig::load,
                com.killer560.hub.commandprefix.CommandPrefixConfig::load,
                com.killer560.hub.copychat.CopyChatConfig::load,
                com.killer560.hub.peekchat.PeekChatConfig::load,
                com.killer560.hub.chattidy.ChatTidyConfig::load,
                com.killer560.hub.chathistory.ChatHistoryConfig::load,
                com.killer560.hub.chattabs.ChatTabsConfig::load,
                com.killer560.hub.chatchannel.ChatChannelConfig::load,
                com.killer560.hub.itemalerts.ItemAlertsConfig::load,
                com.killer560.hub.imagepreview.ImagePreviewConfig::load,
                com.killer560.hub.croesus.CroesusConfig::load,
                com.killer560.hub.diorite.DioriteGlassConfig::load,
                com.killer560.hub.miningqol.MiningQolConfig::load,
                com.killer560.hub.commissioncolors.CommissionColorsConfig::load,
                com.killer560.hub.powdermining.PowderMiningConfig::load,
                com.killer560.hub.doorkeys.DoorKeysConfig::load,
                com.killer560.hub.witherdoors.WitherDoorsConfig::load,
                com.killer560.hub.goldor.GoldorTriggerbotConfig::load,
                com.killer560.hub.dungeonalerts.DungeonAlertsConfig::load,
                com.killer560.hub.dungeonbreaker.DungeonBreakerConfig::load,
                com.killer560.hub.dungeonextras.DungeonExtrasConfig::load,
                com.killer560.hub.dungeoninfo.DungeonInfoConfig::load,
                com.killer560.hub.dungeonqueue.DungeonQueueConfig::load,
                com.killer560.hub.creationcooldown.CreationCooldownConfig::load,
                com.killer560.hub.kickrejoin.KickRejoinConfig::load,
                com.killer560.hub.qol.CalculatorConfig::load,
                com.killer560.hub.qol.WikiLookupConfig::load,
                com.killer560.hub.qol.MentionAlertConfig::load,
                com.killer560.hub.qol.RemindersConfig::load,
                com.killer560.hub.qol.PickupLogConfig::load,
                com.killer560.hub.instaclearwarning.InstaClearWarningConfig::load,
                com.killer560.hub.bloodrush.BloodRushConfig::load,
                com.killer560.hub.gyrooverlay.GyroOverlayConfig::load,
                com.killer560.hub.bazaar.BazaarOrderHelperConfig::load,
                com.killer560.hub.lfg.LfgConfig::load,
                com.killer560.hub.partyinvites.AutoAcceptInvitesConfig::load,
                com.killer560.hub.dvd.DvdConfig::load,
                com.killer560.hub.emotes.ChatEmoteConfig::load,
                com.killer560.hub.etherwarp.EtherwarpWaypointsConfig::load,
                // Not here on purpose (profshare-1112): the stores of shared content (ProfileData.SHARED_NAMES) - Etherwarp
                // Waypoints, Waypoint Routes, Auto Routes, Inventory Sorter layouts. A profile never changes their files, and
                // re-reading them would only drop an unsaved edit, stop a running route or discard a recording.
                com.killer560.hub.etherwarpoverlay.EtherwarpOverlayConfig::load,
                com.killer560.hub.autosuperboom.AutoSuperboomConfig::load,
                com.killer560.hub.smoothtp.SmoothTeleportConfig::load,
                com.killer560.hub.freelook.FreelookConfig::load,
                com.killer560.hub.terminatorclicker.TerminatorClickerConfig::load,
                com.killer560.hub.blink.BlinkConfig::load,
                com.killer560.hub.invwalk.InventoryWalkConfig::load,
                com.killer560.hub.zpew.ZeroPingEtherwarpConfig::load,
                com.killer560.hub.leftclickew.LeftClickEtherwarpConfig::load,
                com.killer560.hub.leftclicksecrets.LeftClickSecretsConfig::load,
                com.killer560.hub.experiments.ExperimentsConfig::load,
                com.killer560.hub.luck.LuckConfig::load,
                com.killer560.hub.fastleap.FastLeapConfig::load,
                com.killer560.hub.mapcycler.MapCyclerConfig::load,
                com.killer560.hub.fastleap.I4LeapConfig::load,
                com.killer560.hub.fullbright.FullbrightConfig::load,
                com.killer560.hub.packdisabler.PackDisablerConfig::load,
                com.killer560.hub.gifplayer.GifPlayerConfig::load,
                com.killer560.hub.helditem.HeldItemConfig::load,
                com.killer560.hub.hud.HudConfig::load,
                com.killer560.hub.i4sensors.I4SensorsConfig::load,
                com.killer560.hub.inventoryhud.InventoryHudConfig::load,
                com.killer560.hub.armorhud.ArmorHudConfig::load,
                com.killer560.hub.inventorysearch.InventorySearchConfig::load,
                com.killer560.hub.autoreclaim.AutoReclaimConfig::load,
                com.killer560.hub.inventorytheme.InventoryThemeConfig::load,
                com.killer560.hub.hideeffects.HideEffectsConfig::load,
                com.killer560.hub.modlist.ModListConfig::load,
                com.killer560.hub.itembrowser.ItemBrowserConfig::load,
                com.killer560.hub.itemprotect.ItemProtectConfig::load,
                com.killer560.hub.itemrarity.ItemRarityConfig::load,
                com.killer560.hub.slottext.SlotTextConfig::load,
                com.killer560.hub.compactorpreview.CompactorPreviewConfig::load,
                com.killer560.hub.accadvisor.AccessoryAdvisorConfig::load,
                com.killer560.hub.gardenplotmenu.GardenPlotMenuConfig::load,
                com.killer560.hub.chestvalue.ChestValueConfig::load,
                com.killer560.hub.craftcost.CraftCostConfig::load,
                com.killer560.hub.leapmenu.LeapMenuConfig::load,
                com.killer560.hub.leapmessage.LeapMessageConfig::load,
                com.killer560.hub.livemap.LiveMapConfig::load,
                com.killer560.hub.livemap.predict.PredictiveRoomsConfig::load,
                com.killer560.hub.loadoutkeybinds.LoadoutKeybindsConfig::load,
                com.killer560.hub.mainmenu.MainMenuThemeConfig::load,
                com.killer560.hub.mapping.MappingConfig::load,
                com.killer560.hub.maskinvincibility.MaskInvincibilityConfig::load,
                com.killer560.hub.mobesp.MobEspConfig::load,
                com.killer560.hub.modchat.ModChatConfig::load,
                com.killer560.hub.interop.InteropConfig::load,
                com.killer560.hub.namechanger.NameChangerConfig::load,
                com.killer560.hub.nofire.NoFireConfig::load,
                com.killer560.hub.autosprint.AutoSprintConfig::load,
                com.killer560.hub.objecthider.ObjectHiderConfig::load,
                com.killer560.hub.lagdisplay.LagDisplayConfig::load,
                com.killer560.hub.abilitycooldown.AbilityCooldownConfig::load,
                com.killer560.hub.terminals.TerminalQolConfig::load,
                com.killer560.hub.p4platform.P4PlatformHighlightConfig::load,
                com.killer560.hub.partydata.PartyDataConfig::load,
                com.killer560.hub.bridge.BridgeConfig::load,
                com.killer560.hub.melody.MelodyHudConfig::load,
                com.killer560.hub.partyfinder.PartyFinderOverlayConfig::load,
                com.killer560.hub.playerstats.PlayerStatsConfig::load,
                com.killer560.hub.posmsg.PosmsgConfig::load,
                com.killer560.hub.puzzlesolvers.BeamsSolverConfig::load,
                com.killer560.hub.puzzlesolvers.BlazeSolverConfig::load,
                com.killer560.hub.puzzlesolvers.BoulderSolverConfig::load,
                com.killer560.hub.puzzlesolvers.IceFillSolverConfig::load,
                com.killer560.hub.puzzlesolvers.IcePathSolverConfig::load,
                com.killer560.hub.puzzlesolvers.TeleportMazeSolverConfig::load,
                com.killer560.hub.puzzlesolvers.TicTacToeSolverConfig::load,
                com.killer560.hub.puzzlesolvers.QuizSolverConfig::load,
                com.killer560.hub.puzzlesolvers.SolverEspConfig::load,
                com.killer560.hub.puzzlesolvers.WaterSolverConfig::load,
                com.killer560.hub.puzzlesolvers.WeirdosSolverConfig::load,
                com.killer560.hub.quiver.QuiverDisplayConfig::load,
                com.killer560.hub.revertmasterstars.RevertMasterStarsConfig::load,
                com.killer560.hub.reforge.ReforgeHelperConfig::load,
                com.killer560.hub.rngmeter.RngMeterConfig::load,
                com.killer560.hub.routes.WaypointRoutesConfig::load,
                com.killer560.hub.screenshotcopy.ScreenshotCopyConfig::load,
                com.killer560.hub.secrets.SecretsConfig::load,
                com.killer560.hub.secretwaypoints.SecretWaypointsConfig::load,
                com.killer560.hub.shorts.ShortsConfig::load,
                com.killer560.hub.simonsays.SimonSaysConfig::load,
                com.killer560.hub.slotbinds.SlotBindsConfig::load,
                com.killer560.hub.spiritleap.SpiritLeapOverlayConfig::load,
                com.killer560.hub.splittimers.BloodRushSplitsConfig::load,
                com.killer560.hub.splittimers.SplitTimersConfig::load,
                com.killer560.hub.splittimers.TerminalTimersConfig::load,
                com.killer560.hub.storageoverlay.StorageOverlayConfig::load,
                com.killer560.hub.storagesearch.StorageSearchConfig::load,
                com.killer560.hub.terminals.TerminalSolverConfig::load,
                com.killer560.hub.ticktimers.TickTimersConfig::load,
                com.killer560.hub.trajectories.TrajectoriesConfig::load,
                com.killer560.hub.leveraura.LeverAuraConfig::load,
                // After LeverAuraConfig: an old In Boss file's Lights keys migrate into this one as that loads.
                com.killer560.hub.lightsdevice.LightsDeviceConfig::load,
                com.killer560.hub.terminalaura.TerminalAuraConfig::load,
                com.killer560.hub.terminaltrigger.TerminalTriggerbotConfig::load,
                com.killer560.hub.witherdragons.RelicHelpersConfig::load,
                com.killer560.hub.autoroutes.AutoRoutesConfig::load,
                com.killer560.hub.ap3.Ap3Config::load,
                com.killer560.hub.ap3.Ap3Store::reloadIfSwitched,
                com.killer560.hub.leapcounter.LeapCounterConfig::load,
                com.killer560.hub.kitcheck.KitCheckConfig::load,
                com.killer560.hub.milestone.MilestoneConfig::load,
                com.killer560.hub.itemhighlight.DungeonItemHighlightConfig::load,
                com.killer560.hub.armourdye.ArmourDyeConfig::load,
                com.killer560.hub.tooltipscroll.TooltipScrollConfig::load,
                com.killer560.hub.enchantcolors.EnchantColorsConfig::load,
                com.killer560.hub.missingenchants.MissingEnchantsConfig::load,
                com.killer560.hub.pricetooltip.PriceTooltipConfig::load,
                com.killer560.hub.chunkcache.ChunkCacheConfig::load,
                com.killer560.hub.pathfinding.PathfindingConfig::load,
                com.killer560.hub.f7spots.F7SpotsConfig::load,
                com.killer560.hub.p3nav.P3NavConfig::load,
                com.killer560.hub.p3status.P3StatusConfig::load,
                com.killer560.hub.maxor.MaxorConfig::load,
                com.killer560.hub.bosshealth.BossHealthConfig::load,
                com.killer560.hub.blessings.BlessingsConfig::load,
                com.killer560.hub.puzzlehud.PuzzleHudConfig::load,
                com.killer560.hub.reparty.RepartyConfig::load,
                com.killer560.hub.splittimers.WatcherHelperConfig::load,
                com.killer560.hub.dungeonqol.DungeonQolConfig::load,
                com.killer560.hub.carrytracker.CarryTrackerConfig::load,
                com.killer560.hub.runsummary.RunSummaryConfig::load,
                com.killer560.hub.runstats.RunStatsConfig::load,
                com.killer560.hub.teammates.TeammatesConfig::load,
                com.killer560.hub.ragaxe.RagAxeConfig::load,
                com.killer560.hub.thorn.ThornConfig::load,
                com.killer560.hub.witherdragons.WitherDragonsConfig::load,
                com.killer560.hub.scorecalc.ScoreCalculatorConfig::load,
                com.killer560.hub.translate.TranslateConfig::load,
                com.killer560.hub.voicetotext.VoiceToTextConfig::load,
                com.killer560.hub.window.WindowModeConfig::load,
                com.killer560.hub.window.ConfineMouseConfig::load,
                // Missing until the blank profile's all-configs walk (2026-10-08): its own file, its own enabled
                // switch, and no *Config class for anyone to notice.
                com.killer560.hub.autotrap.AutoTrap::load,
                // Missing until the 2026-10-21 sweep (320-ui-profiles failed on Bazaar Advisor): a profile wrote their
                // files and the next save put the old in-memory values back.
                com.killer560.hub.zoom.ZoomConfig::load,
                com.killer560.hub.modusers.ModUserConfig::load,
                com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig::load,
                // Missing until the profreload-1102 audit: each read its file once per session (Streamer Mode, Legit
                // GFS, the sim loadout) or was never in this list (Cape, the sim room filters), so a profile's value
                // stayed as it was until a restart and the next save wrote the old one back.
                com.killer560.hub.streamer.StreamerMode::reload,
                com.killer560.hub.gfs.LegitGfs::reload,
                com.killer560.hub.cape.CapeConfig::load,
                com.killer560.hub.roomsim.SimLoadout::reload,
                com.killer560.hub.roomsim.SimMenuPrefs::reload,
                com.killer560.hub.roomsim.SimCoopConfig::load,
                com.killer560.hub.roomsim.SimRoomFilters::reloadAll,
                com.killer560.hub.bosssim.BossStartScreen::reload,
        };
        int failed = 0;
        for (Runnable loader : loaders) {
            try {
                loader.run();
            } catch (Throwable t) {
                failed++;
                LOGGER.warn("[Profiles] A config failed to reload after applying a profile", t);
            }
        }
        return failed;
    }

    /** Derived runtime state that isn't re-read from config on its own. {@code window} false leaves the real window
     *  alone (the blank profile's temporary reloads, which end with the window's own setting back). */
    private static int refreshDerivedState(boolean borderlessBefore, boolean window) {
        int failed = 0;
        Runnable[] refreshers = {
                // Loaded GIF textures + their HUD elements are synced to GifPlayerConfig's enabled files.
                com.killer560.hub.gifplayer.GifPlayerFeature::reload,
                // A theme's imported main menu background (killer560smod-menu-themebackgrounds) is read again when next drawn.
                com.killer560.hub.menuthemes.ThemeBackgroundPlayer::release,
                // Data a profile carries (ProfileData) that a feature holds in memory: re-read it from disk.
                com.killer560.hub.cringe.CringeLines::load,
                // Shared content: re-read only when the profile selects another file (profshare-1112).
                com.killer560.hub.dungeonextras.BreakerAuraStore::reloadIfSwitched,
                com.killer560.hub.scoreboard.ScoreboardBackgroundImage::reload,
                // The Dungeon Map's own checkmark sprites (killer560smod-livemap-checkmarks).
                com.killer560.hub.livemap.MapMarks::reloadUserSprites,
                com.killer560.hub.roomsim.SimSpeed::forgetSaved,
                com.killer560.hub.roomsim.SimRoomCycle::forgetKeys,
                com.killer560.hub.roomsim.SimBreakerState::forgetSecretCharges,
                // DVD runtimes hold the OLD DvdEntry objects; rebuild them from the new ones.
                com.killer560.hub.dvd.DvdFeature::reloadFromConfig,
                // Imported fonts ride in profiles (killer560smod-fonts/): list them again and rebuild the chosen one.
                com.killer560.hub.fonts.FontChoices::rescan,
                com.killer560.hub.fonts.CustomFonts::markDirty,
                // Borderless is applied to the real window once; follow a changed setting.
                () -> {
                    if (window) {
                        com.killer560.hub.window.WindowModeFeature.applyConfigAfterReload(borderlessBefore);
                    }
                },
        };
        for (Runnable refresher : refreshers) {
            try {
                refresher.run();
            } catch (Throwable t) {
                failed++;
                LOGGER.warn("[Profiles] A feature failed to refresh after applying a profile", t);
            }
        }
        return failed;
    }

    // Blank profile

    /** Files a blank profile carries over from the live ones instead of resetting: class overrides and the leap menu are
     *  data, not settings, and a blank profile that wiped them on Load would cost real work (his routes and waypoints are
     *  shared content, {@link ProfileData#SHARED_NAMES}, which no profile touches). Auto Trap's file holds its captured
     *  routes beside its switch; the switch is turned off. */
    private static final Set<String> BLANK_KEEPS_LIVE = Set.of(
            "killer560smod-leapmenu.json",
            "killer560smod-classoverrides.json",
            "killer560smod-autotrap.json",
            // Where his HUD elements sit and how big they are: a layout, not a switch (HudConfig is left as it is).
            "killer560smod-hud.json");

    /**
     * "New Blank Profile": creates (but does not switch to) a profile in which every setting switch of every config is
     * OFF - see {@link BlankProfile}. Built on the live configs and then undone: the live setting files are backed up,
     * removed (so every config loads its defaults), every switch is turned off and saved, the result is snapshotted as
     * the new profile exactly as Save does, and the backed-up files are put back and reloaded. The real window is never
     * touched in between. Must run on the client thread (the menu button and the command do).
     */
    public static synchronized Result createBlankProfile(String rawName) {
        String base = rawName == null ? "" : sanitize(rawName);
        if (base.isEmpty()) {
            base = "Blank";
        }
        String name = base;
        for (int n = 2; Files.exists(PROFILES_DIR.resolve(name)); n++) {
            name = base + " " + n;
        }
        Minecraft client = Minecraft.getInstance();
        if (client != null && !client.isSameThread()) {
            return new Result(false, "§c[Profiles] A blank profile can only be made from the game thread.");
        }
        // Disk first catches up with memory, then changes since the last poll go to the active profile, before
        // anything here is touched.
        BlankProfile.saveEverything();
        syncActiveProfile();
        Path backup;
        java.util.Map<Path, Path> saved = new java.util.LinkedHashMap<>();
        try {
            backup = Files.createTempDirectory("killer560smod-blank-");
            for (Path live : liveConfigFiles()) {
                Path copy = backup.resolve(live.getFileName().toString());
                Files.copy(live, copy, StandardCopyOption.REPLACE_EXISTING);
                saved.put(live, copy);
            }
        } catch (IOException e) {
            return new Result(false, "§cFailed to make a blank profile: " + e.getMessage());
        }
        Result result;
        int off = 0;
        try {
            for (Path live : saved.keySet()) {
                String fileName = live.getFileName().toString();
                if (!SECRET_FIELDS.containsKey(fileName) && !BLANK_KEEPS_LIVE.contains(fileName)) {
                    Files.deleteIfExists(live);
                }
            }
            reloadConfigsOnly();
            off = BlankProfile.switchEverythingOff();
            result = saveCurrentAsProfile(name);
            if (result.success()) {
                // Starts empty for the data too (no presets, cringe lines...); shared routes and layouts are not in it.
                ProfileData.keepOnly(PROFILES_DIR.resolve(name), Set.of());
            }
        } catch (Throwable t) {
            LOGGER.warn("[Profiles] blank profile failed", t);
            result = new Result(false, "§cFailed to make a blank profile: " + t.getMessage());
        } finally {
            // Put his settings back exactly: every setting file now on disk goes, the backed-up ones return.
            try {
                for (Path live : liveConfigFiles()) {
                    if (!saved.containsKey(live)) {
                        Files.deleteIfExists(live);
                    }
                }
                for (java.util.Map.Entry<Path, Path> e : saved.entrySet()) {
                    Files.createDirectories(e.getKey().getParent());
                    Files.copy(e.getValue(), e.getKey(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                LOGGER.error("[Profiles] could not restore the live settings after a blank profile; the backup is in {}",
                        backup, e);
            }
            reloadConfigsOnly();
            refreshDerivedState(false, false);
            deleteFolderQuietly(backup);
        }
        if (!result.success()) return result;
        LOGGER.info("[Profiles] Blank profile \"{}\": {} switch(es) off", name, off);
        return new Result(true, "§a[Profiles] Created blank profile \"" + name
                + "\" (every setting off). Load it to use it.");
    }

    /** Renames a saved profile (killer560, 2026-10-15: "make a way to edit the name of them"). The folder is moved, so
     *  everything it holds comes along; if it is the active profile the marker follows, and the auto-save carries on into
     *  the renamed folder. A name another profile has is refused (a change of capitals only is allowed). */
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
            Files.move(from, to);
            if (wasActive) {
                Files.writeString(ModPaths.forWrite(ACTIVE_MARKER), newName, StandardCharsets.UTF_8);
                lastSyncedProfile = newName;
            }
            LOGGER.info("[Profiles] Renamed \"{}\" to \"{}\"{}", oldName, newName, wasActive ? " (active)" : "");
            // Profit recorded under the old name is this profile's: the trackers follow the rename (Per Mod Profile).
            com.killer560.hub.gui.profit.ProfitScope.renameModProfile(oldName, newName);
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

    /** Zips a profile's folder into the share folder ({@code config/killer560/system/profiles/killer560smod-profiles-share/
     *  <name>.zip}, since 2026-10-08) - a single real file the user can hand to a friend (Discord attachment, etc.).
     *  {@link #shareProfile} also opens that folder. */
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

    /** Imports a shared zip into a new profile. {@code source} may be an absolute path, or just a
     *  filename to look for directly inside {@code config/killer560/system/profiles/killer560smod-profiles/} (the simplest case -
     *  a friend drops the .zip they were sent into that folder and only types its name). */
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
                // Where Export has put zips since 2026-10-08.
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
        try {
            Files.createDirectories(dir);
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
                        // Streamed to the file: a big GIF is never held whole in memory (a heap error on a zip dropped in
                        // the import folder would be retried by every poll, for ever).
                        long written = copyCapped(zis, target, ProfileData.MAX_TOTAL_BYTES - total);
                        if (written < 0) {
                            throw new IOException("the profile is larger than " + (ProfileData.MAX_TOTAL_BYTES >> 20)
                                    + " MB");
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
                        Files.write(dir.resolve(fileName), keepLiveImportLocked(fileName, bytes));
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
            StringBuilder msg = new StringBuilder("§a[Profiles] Imported " + count + " setting file(s)");
            if (data > 0) {
                msg.append(" and ").append(data).append(" other file(s)");
            }
            msg.append(" into new profile \"").append(name).append("\"");
            if (meta.format() > 1) {
                msg.append(" (made on ").append(meta.describe()).append(")");
            }
            msg.append(". Load it from the Profiles tab to switch to it.");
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
     * Settings a profile someone else made may never change (security audit 2026-10-24): which release channel Auto
     * Update installs from, and the settings that share something about him with other players or the relay. On
     * import, each of these keys in the zip's copy is replaced by his live value (or dropped when he has none, so it
     * loads its default, as his own does); every other key in the file is kept. His own saved profiles are unaffected.
     */
    private static final java.util.Map<String, Set<String>> IMPORT_LOCKED_FIELDS = java.util.Map.of(
            "killer560smod-autoupdate.json", Set.of("channel", "enabled"),
            "killer560smod-modusers.json", Set.of("share", "shareAs"),
            "killer560smod-partydata.json", Set.of("shareEnabled"),
            "killer560smod-teammelody.json", Set.of("shareProgress"),
            "killer560smod-supporters.json", Set.of("shareIfSupporter", "shareTrail"),
            // Auto Report Bans is the player's own consent to send data about him: never set by someone else's profile.
            "killer560smod-banreport.json", Set.of("enabled", "reported", "sentAt"),
            // Auto Crash Reports likewise (2026-11-04): the switch, the name consent and the send history are his alone.
            "killer560smod-crashreport.json", Set.of("enabled", "shareName", "enabledAt", "reported", "sentAt"),
            // Share To Website (sharesite-1119): publishing his stats is his own choice too.
            "killer560smod-sharesite.json", Set.of("enabled", "pendingDelete", "noticeShown")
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

    // Import drop folder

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
     * Imports every .zip in the drop folder as a new profile named after the file ("Bob F7.zip" becomes "Bob F7", with
     * " 2", " 3"... added if that name is taken), then moves each zip into {@code imported/} - including one that
     * failed, so a bad file is reported once and not on every poll. A zip that cannot be moved yet (still being
     * written by a download or an Explorer copy) is undone and retried on the next poll. Returns one message per
     * file handled.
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
                    ? "§a[Profiles] Imported \"" + file + "\" as profile \"" + name + "\"."
                    : result.message());
        }
        return messages;
    }

    // Auto-save into the active profile

    /**
     * killer560 (2026-10-04): "if I currently have a profile loaded and change a setting then it is saved to that
     * current profile." Every config class writes its own file its own way (about 150 of them), so instead of hooking
     * each save this polls the live setting files every {@link #AUTO_SAVE_PERIOD_MS} on a background thread and
     * copies any that are newer than the active profile's copy into it - the poll interval is the debounce. A setting
     * file that existed on the previous poll and has since been deleted (a reset) is deleted from the profile too;
     * nothing is deleted on a first poll, when there is no previous state to compare with. Secret fields are stripped
     * exactly as Save does. Runs under this class's lock, so it can never interleave with {@link #applyProfile}
     * copying another profile over the live files.
     */
    private static final long AUTO_SAVE_PERIOD_MS = 2000L;
    /** Live setting-file names seen by the previous poll for the active profile; null right after a switch. */
    private static Set<String> lastLiveNames;
    /** The same for the active profile's data files (ProfileData); null right after a switch. */
    private static Set<String> lastLiveData;
    private static String lastSyncedProfile;
    private static java.util.concurrent.ScheduledExecutorService autoSaveExecutor;

    /** Starts the auto-save / import poll. Call once from client init. */
    public static synchronized void startBackgroundTasks() {
        if (autoSaveExecutor != null) return;
        // Once per instance (a marker file after): every profile's old copy of shared content joins the live files, and
        // the stores that may already hold the old live copy read again.
        if (SharedContent.mergeOnce(PROFILES_DIR) > 0) {
            runOnClientThread(() -> {
                for (Runnable r : new Runnable[]{com.killer560.hub.ap3.Ap3Store::reload,
                        com.killer560.hub.dungeonextras.BreakerAuraStore::reload,
                        com.killer560.hub.invsort.InventoryLayoutStore::reload,
                        com.killer560.hub.autoroutes.RouteStore::reload,
                        com.killer560.hub.routes.RouteStore::load,
                        com.killer560.hub.etherwarp.EtherwarpWaypointsStore::load,
                        com.killer560.hub.livemap.MapMarks::reloadUserSprites}) {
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
        // A change made in the last two seconds before quitting must still land.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING
                .register(client -> syncActiveProfile());
    }

    private static void pollOnce() {
        try {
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
        // Waypoint Routes writes its files off the render thread: let a queued save reach the disk before copying.
        com.killer560.hub.routes.AsyncFileWriter.flush();
        com.killer560.hub.shared.SharedWriter.drain(2000);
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
        int copied = 0;
        for (Path live : liveConfigFiles()) {
            String fileName = live.getFileName().toString();
            liveNames.add(fileName);
            Path stored = dir.resolve(fileName);
            try {
                if (Files.isRegularFile(stored)
                        && Files.getLastModifiedTime(live).compareTo(Files.getLastModifiedTime(stored)) <= 0) {
                    continue;
                }
                if (!copyWithSecretsStripped(live, stored)) {
                    Files.copy(live, stored, StandardCopyOption.REPLACE_EXISTING);
                }
                copied++;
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
