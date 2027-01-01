package com.killer560.hub.util;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where every file this mod keeps in the config folder lives. EVERY config path goes through here.
 *
 * <p>killer560 (2026-10-04): "Whenever I go into my folder for minecraft config, there are like 80 folders/files
 * for my mod. Make a folder called killer560 that all those live inside. It should have some folders inside of it
 * like dungeons and whatnot that further branch into things like ap3 or breakeraura." So instead of
 * {@code config/killer560smod-hud.json} the file is {@code config/killer560/interface/hud/killer560smod-hud.json}.
 *
 * <p>Only the LOCATION changed, never the name: a file keeps the exact name it always had, so profiles, bug reports
 * and every piece of name-based logic carry on as before, and an old file found in the config root can be moved
 * by its name alone. Which folder a name belongs in is decided by {@link #TABLE}, the one place that mapping lives.
 *
 * <p>Moving is lazy AND eager: {@link #migrateAll()} runs first thing in the client entrypoint and sweeps every old
 * file out of the config root, and {@link #config(String)} also moves its own file if it finds it still at the old
 * spot (a class initialized before the sweep, or a file the sweep could not move). A failed move never loses a
 * setting - {@link #config(String)} then hands back the OLD path, so the feature keeps reading what it always read.
 */
public final class ModPaths {

    /** The prefix every one of this mod's config names starts with. */
    public static final String PREFIX = "killer560smod-";

    /** The old {@code config/killer560smod/} folder AP3 wrote its route cache and dumps into. */
    private static final String LEGACY_AP3_DIR = "killer560smod";

    /** Names this mod owns in the config root that do NOT start with {@link #PREFIX}. Only these (and prefixed names)
     *  are ever moved - no other mod's file is touched. */
    private static final Set<String> SPECIAL_NAMES = Set.of(
            "bug-reports",
            "proxyclient.json",
            "spotify-lyrics-lastfm.json",
            // AP3's route cache, route dumps and recorded trajectories lived in config/killer560smod/; its CONTENTS
            // are moved into dungeons/ap3 one by one (see migrateAll), the folder itself is not kept.
            LEGACY_AP3_DIR
    );

    /**
     * Folders a file may have been put in by an older build, before its row moved. A file looked up through
     * {@link #config} that is missing from its folder but present in one of these is moved over, and
     * {@link #migrateAll} sweeps these folders of every file that now belongs elsewhere.
     */
    static final List<String> FORMER_FOLDERS = List.of("dungeons/autoroutes", "other");

    /** Where anything with no entry in the table goes. */
    static final String OTHER = "other";

    /** Where {@link #RETIRED_NAMES} are put: kept, never deleted, never read, never carried by a profile. */
    public static final String RETIRED = "retired";

    /**
     * Files and folders of features that were removed (2026-10-26 instance audit). {@link #migrateAll} moves any it
     * finds - in the config root, in {@code other/} or in a feature folder - into {@code config/killer560/retired/},
     * so an instance's tree holds only what a current feature uses while nothing he had is deleted.
     */
    public static final Set<String> RETIRED_NAMES = Set.of(
            "killer560smod-ambience", "killer560smod-ambience-cache",          // Ambience, removed 6a03925f
            "killer560smod-jumpscare", "killer560smod-jumpscare-cache",        // Ambience's older name
            "killer560smod-proximityvoice.json",                               // Proximity Voice, removed 495c33de
            "killer560smod-teleports.log", "killer560smod-teleportlog.json",   // Teleport Logger, removed 40911091
            "killer560smod-termlog.json", "killer560smod-termlog-attempts.jsonl", // Terminal Open Logger, removed 7a43a11d
            "killer560smod-termlog-attempts.1.jsonl",
            "killer560smod-chat-log.txt",                                      // no code in history writes it
            "killer560smod-itemcompare.json",                                  // Item Compare
            "killer560smod-imagepreview.json", "killer560smod-imagepreview-cache", // Image Preview, removed 2026-12-13
            "killer560smod-abilitytimers.json",                                // Ability Timers, removed 805ca633
            "killer560smod-autoleap.json",                                     // Auto Leap Out, replaced by Fast Leap
            "killer560smod-betterpartyfinder.json",                            // Better Party Finder
            "killer560smod-lavalab", "killer560smod-lavalab.json",             // AP3 lava lab, removed c81ff762
            "killer560smod-sim-roompicker.txt",                                // sim room picker, replaced by filters
            "killer560smod-sim-runs",                                          // sim runs, now the run history
            "killer560smod-spotify-setup-guide.txt",                           // generated guide, no longer written
            "killer560smod-dungeonwaypoints.json",                             // Dungeon Waypoints, removed 2026-11-09
            "killer560smod-ghostblock.json",                                  // Ghost Block, removed 2026-11-09
            "killer560smod-roompreview.json",                                  // Room Preview, removed (roompreviewdel-1109)
            "killer560smod-bloodrush-spots.json",                             // Blood Rush learned spots, removed (brboxes-only-1117)
            "killer560smod-deathpatterns-settings.json", "killer560smod-death-patterns.json", // Death Patterns, removed 12-09
            "killer560smod-floor-sizes.json",                                  // Floor Size chat line and samples, removed (floorsize-del-1209)
            "killer560smod-autotrap-routes.json"                               // Auto Trap captures, removed (trap-settings-1227)
    );

    /** Whether {@code name} is one of {@link #RETIRED_NAMES}. */
    public static boolean isRetired(String name) { return name != null && RETIRED_NAMES.contains(name); }

    /**
     * Name (with {@link #PREFIX} stripped) -> folder under {@link #root()}. Matched by PREFIX, longest key wins, so
     * {@code "run"} catches {@code runs}, {@code runstats} and {@code runsummary}, and a dynamic suffix such as
     * {@code autoroutes.broken-1696000000.json} or {@code bugreport-2026-10-04_12-00-00.zip} lands beside its file.
     * A name that matches nothing goes to {@code other/}.
     */
    static final Map<String, String> TABLE = buildTable();

    private static Map<String, String> buildTable() {
        Map<String, String> t = new LinkedHashMap<>();

        t.put("kitcheck", "dungeons/kitcheck");
        t.put("ap3", "dungeons/ap3");
        t.put(LEGACY_AP3_DIR, "dungeons/ap3");

        t.put("autoroutes", "dungeons/autoroutes");
        // Each its own folder since 2026-10-25 (killer560: the autoroutes folder "should only hold my autoroutes settings
        // and the auto routes"); files already in dungeons/autoroutes are moved by FORMER_FOLDERS.
        t.put("waypointroutes", "dungeons/waypointroutes");
        t.put("etherwarp", "dungeons/etherwarp");
        t.put("etherwarpoverlay", "dungeons/etherwarpoverlay");
        t.put("autosuperboom", "dungeons/autosuperboom");

        t.put("autoclear", "dungeons/autoclear");
        // Auto Secret, and its insta-clear evidence (killer560smod-autosecret/insta-clear.json).
        t.put("autosecret", "dungeons/autosecret");
        t.put("communityroutes", "dungeons/secrets");
        // Auto Trap's switches (killer560smod-autotrap.json).
        t.put("autotrap", "dungeons/autotrap");
        t.put("blink", "dungeons/blink");
        t.put("terminatorclicker", "dungeons/terminatorclicker");
        t.put("zpew", "dungeons/zpew");
        t.put("leftclickew", "dungeons/leftclickew");
        t.put("leftclicksecrets", "dungeons/leftclicksecrets");
        // The always-on map logger's skull log (killer560smod-maplog-<time>.log).
        t.put("maplog", "dungeons/maplog");

        t.put("breakeraura", "dungeons/breakeraura");
        t.put("dungeonbreaker", "dungeons/breakeraura");
        t.put("dungeonextras", "dungeons/breakeraura");

        for (String solver : new String[]{"beamssolver", "blazesolver", "bouldersolver", "icefillsolver",
                "icepathsolver", "quizsolver", "teleportmazesolver", "tictactoesolver", "watersolver",
                "weirdossolver", "autopuzzles", "solveresp"}) {
            t.put(solver, "dungeons/puzzles");
        }

        for (String terminal : new String[]{"terminal", "teammelody", "goldor", "i4", "p3nav", "p3status", "simonsays",
                "leveraura", "lightsdevice", "arrowalign", "termism"}) {
            t.put(terminal, "dungeons/terminals");
        }

        for (String boss : new String[]{"maxor", "witherdragons", "thorn", "f7spots", "p4platformhighlight",
                "lastbreathhelper", "witheraimspots", "standingspots",
                "lividsolver", "bloodcamp", "relichelpers", "bosshealth"}) {
            t.put(boss, "dungeons/bosses");
        }

        for (String map : new String[]{"livemap", "mapping", "missingrooms", "mapdumps"}) {
            t.put(map, "dungeons/map");
        }

        for (String secret : new String[]{"secret", "door", "witherdoors", "clearwitherdoors"}) {
            t.put(secret, "dungeons/secrets");
        }

        for (String sim : new String[]{"sim-", "simmaps", "room", "measurements", "architectdraft"}) {
            t.put(sim, "dungeons/sim");
        }

        for (String run : new String[]{"run", "clear-times", "splittimers", "scorecalc", "dungeoninfo", "dungeonalerts",
                "dungeonqueue", "dungeonqol", "creationcooldown", "mapcycler", "instaclearwarning", "bloodrush", "partyfinder", "leap", "fastleap", "spiritleapoverlay", "class", "teammates",
                "blessings", "puzzlehud", "reparty", "watcherhelper", "carrytracker", "milestone", "itemhighlight", "croesus", "rng", "revertmasterstars", "ticktimers", "mobesp", "roomtimes"}) {
            t.put(run, "dungeons/runs");
        }

        t.put("experiments", "skyblock/experiments");
        // How Lucky Are You's settings (killer560smod-luck.json); its records are in the shared store.
        t.put("luck", "skyblock/luck");
        // The profit trackers' shared Show Profit / Profit Data settings (killer560smod-profit-trackers.json, 2026-10-15).
        t.put("profit-trackers", "skyblock/profit");
        t.put("auction", "skyblock/auction");
        t.put("bazaar-orders", "skyblock/auction");
        // The Bazaar screen's settings and recent products (killer560smod-bazaar.json, -bazaar-recent.json).
        t.put("bazaar", "skyblock/auction");
        // Bazaar Order Helper (killer560smod-bazaarorderhelper.json), beside the other Bazaar settings.
        t.put("bazaarorderhelper", "skyblock/auction");
        t.put("bazaarflip", "skyblock/bazaarflip");
        t.put("fliphub", "skyblock/fliphub");
        // AH Flipper and AH Price Buttons (killer560smod-ahflip.json, 2026-11-01).
        t.put("ahflip", "skyblock/ahflip");
        // Reforge Helper (killer560smod-reforge-helper.json, 2026-11-04).
        t.put("reforge", "skyblock/reforge");
        // The Mining category's features from staging-mining-3 (2026-11-04).
        t.put("mining-profit", "skyblock/mining-profit");
        t.put("nucleus-profit", "skyblock/nucleus-profit");
        t.put("chmap", "skyblock/chmap");
        t.put("mining-metaldetector", "skyblock/mining-metaldetector");
        t.put("mining-events", "skyblock/mining-events");
        t.put("mining-lobby", "skyblock/mining-lobby");
        t.put("mining-lobbies", "skyblock/mining-lobby");
        t.put("mining-crystals", "skyblock/mining-crystals");
        t.put("mining-scanner", "skyblock/mining-scanner");
        t.put("mining-ghosts", "skyblock/mining-ghosts");
        // Every other Mining feature's settings (killer560smod-mining-<feature>.json, islands/IslandConfig.of("mining",
        // ...)) in one folder; the longer rows above still win for their own files.
        t.put("mining-", "skyblock/mining");
        t.put("foraging-", "skyblock/foraging");
        // The pre-2.0 mining features (miningqol/, 2026-11-01).
        t.put("miningqol", "skyblock/miningqol");
        t.put("carnival", "skyblock/carnival");
        // Crystal Hollows powder grinding (powdermining/, 2026-11-03), beside the other mining settings.
        t.put("powdermining", "skyblock/miningqol");
        t.put("pathfinding", "skyblock/pathfinding");
        // Auto Sprint (killer560smod-autosprint.json, 2026-11-01).
        t.put("autosprint", "skyblock/autosprint");
        t.put("itemprotect", "skyblock/itemprotect");
        t.put("itemalerts", "skyblock/itemalerts");
        t.put("petwheel", "skyblock/petwheel");
        t.put("storage", "skyblock/storage");
        t.put("invsort", "skyblock/invsort");
        t.put("inventory", "skyblock/inventory");
        t.put("autoreclaim", "skyblock/autoreclaim");
        // Armor HUD (killer560smod-armorhud.json) and its equipment cache (-armorhud-equipment.json), 2026-11-03.
        t.put("armorhud", "skyblock/armorhud");
        t.put("inventoryequipment", "skyblock/inventoryequipment");
        t.put("itembrowser", "skyblock/itembrowser");
        // Price Tooltip: its settings and its price cache folder (killer560smod-pricetooltip-cache/), 2026-10-15.
        t.put("pricetooltip", "skyblock/pricetooltip");
        // Collection Tracker (killer560smod-collectiontracker.json, colltrack-1104).
        t.put("collectiontracker", "skyblock/collectiontracker");
        t.put("quiverdisplay", "skyblock/quiverdisplay");
        t.put("ragaxe", "skyblock/ragaxe");
        t.put("gyrooverlay", "skyblock/gyrooverlay");
        t.put("autosell", "skyblock/autosell");
        t.put("autoanvil", "skyblock/autoanvil");
        t.put("island-autoharp", "skyblock/autoharp");
        t.put("island-harphelper", "skyblock/harphelper");
        t.put("ability", "skyblock/abilities");
        t.put("slotbinds", "skyblock/slotbinds");
        t.put("loadoutkeybinds", "skyblock/loadoutkeybinds");
        t.put("wardrobekeybinds", "skyblock/wardrobekeybinds");
        t.put("maskinvincibility", "skyblock/maskinvincibility");
        t.put("autodebuff", "skyblock/autodebuff");
        t.put("autoclosechest", "skyblock/autoclosechest");
        t.put("cheatutils", "skyblock/cheatutils");
        t.put("chocolatefactory", "skyblock/chocolatefactory");
        // Egg spots the Egglocator snaps to, per island (killer560smod-eggpositions.json), 2026-10-19.
        t.put("eggpositions", "skyblock/chocolatefactory");
        // Hoppity's egg tracker (killer560smod-eggtracker.json): in other/ until 2026-10-26.
        t.put("eggtracker", "skyblock/chocolatefactory");
        // Legit GFS, a Misc helper (killer560smod-legitgfs.json): in other/ until 2026-10-26.
        t.put("legitgfs", "skyblock/legitgfs");
        t.put("autokick", "skyblock/autokick");
        t.put("dungeon-teamledger", "skyblock/teamledger");
        t.put("dungeon-joinerstats", "skyblock/joinerstats");
        // Player Blacklist: its switches, and the list itself (blacklist-players.json).
        t.put("dungeon-blacklist", "skyblock/blacklist");
        t.put("blacklist", "skyblock/blacklist");
        t.put("autojoinskyblock", "skyblock/autojoinskyblock");
        // Kick Rejoin Timer (killer560smod-kickrejoin.json, 2026-11-03).
        t.put("kickrejoin", "skyblock/kickrejoin");
        t.put("antimacro", "skyblock/antimacro");
        // Calculator, Wiki Lookup, Chat Mention Alert, Reminders, Item Pickup Log (qol-port-1126).
        t.put("qol", "skyblock/qol");

        t.put("friendslist", "social/friends");
        t.put("bestfriends", "social/friends");
        t.put("social", "social/friends");
        t.put("partydata", "social/partycommands");
        t.put("partyinvites", "social/partyinvites");
        t.put("chatcommands", "social/chatcommands");
        t.put("modchat", "social/modchat");
        t.put("playernames", "social/playernames");
        t.put("playerstats", "social/playerstats");
        t.put("profileviewer", "social/profileviewer");
        t.put("endernodes", "skyblock/endernodes");
        t.put("privacy-fingerprint", "system/privacy");
        t.put("translate", "social/translate");
        t.put("posmsg", "social/posmsg");
        t.put("bridge", "social/bridge");

        t.put("hud", "interface/hud");
        t.put("boxstyles", "interface/boxstyles");
        t.put("slotstyles", "interface/slotstyles");
        t.put("customscoreboard", "interface/customscoreboard");
        t.put("mainmenu", "interface/mainmenu");
        // The Font setting (killer560smod-fonts.json) and its import folder (killer560smod-fonts/), 2026-10-15.
        t.put("fonts", "interface/fonts");
        // The mod menu's own settings: Favorites (killer560smod-menu.json, Option A menu 2026-10-12).
        t.put("menu", "interface/menu");
        // The Sound Effects tab's settings (killer560smod-sound-effects.json, 2026-10-18).
        t.put("sound-effects", "interface/menu");
        // The Sound Disabler tab's settings (killer560smod-sound-disabler.json, 2026-11-02).
        t.put("sound-disabler", "interface/sounddisabler");
        // Every color picker's Recent row (killer560smod-colours.json, 2026-10-13).
        t.put("colours", "interface/menu");
        t.put("window", "interface/window");
        t.put("inventorytheme", "interface/inventorytheme");
        t.put("hideeffects", "interface/hideeffects");
        // The Mods Screen's settings (killer560smod-modlist.json, 2026-11-04).
        t.put("modlist", "interface/modlist");
        t.put("enchantcolors", "interface/enchantcolors");
        t.put("missingenchants", "interface/enchantcolors");
        t.put("itemrarity", "interface/itemrarity");
        t.put("slottext", "interface/slottext");
        t.put("compactorpreview", "interface/compactorpreview");
        t.put("accadvisor", "skyblock/accadvisor");
        t.put("gardenplot", "skyblock/gardenplot");
        t.put("chestvalue", "skyblock/chestvalue");
        t.put("craftcost", "skyblock/craftcost");
        t.put("tooltipscroll", "interface/tooltipscroll");
        t.put("motionblur", "interface/motionblur");
        t.put("darkmode", "interface/darkmode");
        t.put("fullbright", "interface/fullbright");
        t.put("packdisabler", "interface/packdisabler");
        t.put("runedisabler", "interface/runedisabler");
        t.put("nofire", "interface/nofire");
        t.put("objecthider", "interface/objecthider");
        t.put("crosshair", "interface/crosshair");
        t.put("smoothteleport", "interface/smoothteleport");
        t.put("freelook", "interface/freelook");
        t.put("dvd", "interface/dvd");
        t.put("gif", "interface/gifplayer");
        t.put("realtime", "interface/realtime");
        t.put("lagdisplay", "interface/lagdisplay");
        t.put("trajectories", "interface/trajectories");
        t.put("position", "interface/position");
        t.put("diorite", "interface/dioriteglass");
        t.put("notify", "interface/notify");
        // Cosmetics: Cape and Mod Tag (killer560smod-cape.json, -modusers.json); Misc: Zoom (-zoom.json). Each was in
        // other/ until 2026-10-26.
        t.put("cape", "interface/cape");
        t.put("modusers", "interface/modusers");
        t.put("zoom", "interface/zoom");

        t.put("configversion", "system/configversion");
        t.put("sharing-defaults", "system/sharing-defaults");
        t.put("interop", "system/interop");
        t.put("updatecheck", "system/updatecheck");
        t.put("autoupdate", "system/autoupdate");
        t.put("blocklist", "system/blocklist");
        t.put("reboot", "system/reboot");
        t.put("correctionalarm", "system/correctionalarm");
        // The mod-wide Emergency Cancel Key for every macro (killer560smod-macrostop.json, 2026-11-01).
        t.put("macrostop", "system/macrostop");
        t.put("bugreport", "system/bugreport");
        // Auto Report Bans (2026-11-01): its switch and the hashed keys of bans already reported.
        t.put("banreport", "system/banreport");
        // Auto Crash Reports (2026-11-04): its switch, name consent and the hashed keys of crashes already sent.
        t.put("crashreport", "system/crashreport");
        // Share To Website (sharesite-1119): its switch and whether a delete still has to reach the relay.
        t.put("sharesite", "system/sharesite");
        t.put("shareextra", "system/shareextra");
        // The first-launch tour (2026-11-01): whether it has run.
        t.put("intro", "system/intro");
        t.put("bug-reports", "system/bugreport");
        // Session Recorder (2026-10-19): its switch, and its per-session files plus the "disabled here" marker, which
        // live in killer560/diagnostics/ (the marker is normally written straight into killer560/ by the deploy script).
        t.put("sessionrecorder", "system/sessionrecorder");
        t.put("sessionlog-", "diagnostics");
        t.put("session-recorder", "diagnostics");
        t.put("profiles", "system/profiles");
        t.put("active-profile", "system/profiles");
        t.put("session-login", "system/accounts");
        t.put("account-proxies", "system/accounts");
        t.put("account-swapper", "system/accounts");
        t.put("account-activity", "system/accounts");
        t.put("proxyclient", "system/proxy");
        t.put("discordrpc", "system/discordrpc");
        t.put("spotify", "system/spotify");
        t.put("shorts", "system/shorts");
        t.put("skyblockonly", "system/skyblockonly");
        t.put("chunkcache", "system/chunkcache");
        t.put("relay", "system/relay");
        t.put("commandkeybinds", "system/commands");
        t.put("commandshortcuts", "system/commands");
        t.put("commandprefix", "system/commands");
        // Streamer Mode, a Home tab (killer560smod-streamer.json), and the testing build's Mark-tested list
        // (killer560smod-tested-<variant>.json). Both were in other/ until 2026-10-26.
        t.put("streamer", "system/streamer");
        t.put("tested-", "system/testing");
        return t;
    }

    private static volatile Path root;
    private static volatile Path configDir;

    private ModPaths() {
    }

    /** Held apart so the mapping above can be exercised without a game or a logging backend. */
    private static final class Log {
        static final Logger LOGGER = ModLog.get("killer560smod-modpaths");
    }

    /** {@code config/} - Fabric's config folder. Only this class may use it for this mod's own files. */
    private static Path configDir() {
        Path dir = configDir;
        if (dir == null) {
            dir = FabricLoader.getInstance().getConfigDir();
            configDir = dir;
        }
        return dir;
    }

    /** {@code config/killer560/}. */
    public static Path root() {
        Path r = root;
        if (r == null) {
            r = configDir().resolve("killer560");
            root = r;
        }
        return r;
    }

    /**
     * {@code name} as a path directly inside {@code dir}, or null when it is no file name or would land anywhere else. For
     * names a shared profile can carry: {@code resolve} throws for a malformed one, and returns an absolute, {@code ..} or
     * UNC name as it is, so a crafted one could read outside the folder or make Windows sign in to a remote host.
     */
    public static Path inFolder(Path dir, String name) {
        try {
            Path folder = dir.toAbsolutePath().normalize();
            Path file = folder.resolve(name).normalize();
            return folder.equals(file.getParent()) ? file : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The folder (relative to {@link #root()}, forward slashes) that {@code legacyName} belongs in. A name may carry
     *  a leading folder ({@code "killer560smod/ap3-routes.json"}); the FIRST segment is what is looked up. */
    public static String folderFor(String legacyName) {
        String first = legacyName;
        int slash = first.indexOf('/');
        if (slash >= 0) {
            first = first.substring(0, slash);
        }
        String key = first.startsWith(PREFIX) ? first.substring(PREFIX.length()) : first;
        String best = null;
        int bestLength = -1;
        for (Map.Entry<String, String> e : TABLE.entrySet()) {
            String k = e.getKey();
            if (k.length() > bestLength && key.startsWith(k)) {
                best = e.getValue();
                bestLength = k.length();
            }
        }
        String module = com.killer560.hub.modules.Modules.folderFor(key, bestLength);
        return module != null ? module : best != null ? best : OTHER;
    }

    /** Where {@code legacyName} lives now, relative to {@link #root()}: its folder plus its own name. For a name with
     *  a leading folder ({@code "killer560smod/x.json"}) that old folder is dropped - only {@code x.json} is kept. */
    static String relativeFor(String legacyName) {
        String tail = legacyName;
        int slash = tail.indexOf('/');
        if (slash >= 0) {
            tail = tail.substring(slash + 1);
        }
        return folderFor(legacyName) + "/" + tail;
    }

    /**
     * The path of this mod's config file or folder {@code legacyName} - the name it has always had, e.g.
     * {@code "killer560smod-hud.json"} or {@code "killer560smod-ap3"}. Returns
     * {@code config/killer560/<category>/<feature>/<legacyName>}.
     *
     * <p>The parent folder is NOT created (since 2026-10-26): features look their path up from a static initializer
     * whether they ever save or not, and creating it here left one empty folder per loaded feature on every boot (85 in
     * one instance). Whoever writes creates the parent first - {@code Files.createDirectories(path.getParent())}, or
     * {@link #forWrite}.
     *
     * <p>If the old {@code config/<legacyName>} still exists and the new one does not, it is moved first. Never
     * throws; if the move fails it logs a WARN and returns the OLD path, so a setting is never lost to a failed move.
     */
    public static Path config(String legacyName) {
        Path target = root().resolve(relativeFor(legacyName));
        try {
            String tail = legacyName.substring(legacyName.indexOf('/') + 1);
            if (Files.exists(target)) {
                if (STALE_CHECKED.add(target.toString())) {
                    adoptNewerOther(tail, target);
                    retireStaleCopies(legacyName, tail, target);
                }
                return target;
            }
            for (String former : FORMER_FOLDERS) {
                Path old = root().resolve(former).resolve(tail);
                if (!old.equals(target) && Files.exists(old)) {
                    synchronized (ModPaths.class) {
                        if (!Files.exists(target) && Files.exists(old)) {
                            Path parent = target.getParent();
                            if (parent != null) {
                                Files.createDirectories(parent);
                            }
                            if (!move(old, target)) return old;
                        }
                    }
                    return target;
                }
            }
            Path legacy = configDir().resolve(legacyName);
            if (Files.exists(legacy)) {
                synchronized (ModPaths.class) {
                    if (!Files.exists(target) && Files.exists(legacy)) {
                        if (!move(legacy, target)) return legacy;
                    }
                }
            }
        } catch (Exception e) {
            Log.LOGGER.warn("[ModPaths] could not prepare {}", target, e);
        }
        return target;
    }

    /** Creates {@code path}'s parent folders and returns {@code path}, for a save about to write it. Never throws: a
     *  failure is logged and the write that follows reports its own error. */
    public static Path forWrite(Path path) {
        try {
            Path parent = path.getParent();
            if (parent != null && !Files.isDirectory(parent)) {
                Files.createDirectories(parent);
            }
        } catch (Exception e) {
            Log.LOGGER.warn("[ModPaths] could not create the folder for {}", path, e);
        }
        return path;
    }

    /** A file in {@code other/} newer than the feature folder's copy was the one in use (a module's config that loaded
     *  before its folder was known saved there): it replaces the older copy, so those settings are the ones read. */
    private static void adoptNewerOther(String tail, Path target) throws IOException {
        Path other = root().resolve(OTHER).resolve(tail);
        if (other.equals(target) || !Files.isRegularFile(other) || !Files.isRegularFile(target)
                || Files.getLastModifiedTime(other).compareTo(Files.getLastModifiedTime(target)) <= 0) {
            return;
        }
        Files.move(other, target, StandardCopyOption.REPLACE_EXISTING);
        Log.LOGGER.info("[ModPaths] {} took the newer copy that was in {}", target, OTHER);
    }

    /** A profile apply just wrote or reset {@code legacyName}: a leftover copy in other/ must not be adopted over it at the
     *  next start, so it moves to retired/. */
    public static void retireOtherCopy(String legacyName) {
        Path target = root().resolve(relativeFor(legacyName));
        Path other = root().resolve(OTHER).resolve(legacyName.substring(legacyName.indexOf('/') + 1));
        if (other.equals(target) || !Files.isRegularFile(other)) return;
        try {
            Path retired = root().resolve(RETIRED);
            Files.createDirectories(retired);
            Files.move(other, retired.resolve(other.getFileName() + ".other-" + System.currentTimeMillis()),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Log.LOGGER.warn("[ModPaths] could not retire the stale {}", other, e);
        }
    }

    /** Targets {@link #config} has already looked for leftovers of (once a session each: it is called per save). */
    private static final Set<String> STALE_CHECKED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Clears away a copy of {@code legacyName} still in the config root or a former folder while {@code target} is the
     *  one in use. */
    private static void retireStaleCopies(String legacyName, String tail, Path target) {
        for (String former : FORMER_FOLDERS) {
            Path old = root().resolve(former).resolve(tail);
            if (!old.equals(target) && Files.exists(old)) {
                retireStale(old, target);
            }
        }
        Path legacy = configDir().resolve(legacyName);
        if (!legacy.equals(target) && Files.exists(legacy)) {
            retireStale(legacy, target);
        }
    }

    /** Pairs {@link #retireStale} has already handled, so a leftover it leaves is said once a session. */
    private static final Set<String> SEEN_STALE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A copy left at an old spot because the new spot already holds the one in use: nothing reads it again, so it goes to
     *  {@code retired/}. One newer than the copy in use may hold changes, so it stays, with a warning every session. */
    private static void retireStale(Path stale, Path live) {
        if (!SEEN_STALE.add(stale + "|" + live)) return;
        Path kept = root().resolve(RETIRED).resolve(stale.getFileName().toString());
        try {
            if (!Files.exists(kept) && Files.getLastModifiedTime(stale).compareTo(Files.getLastModifiedTime(live)) <= 0
                    && move(stale, kept)) {
                Log.LOGGER.info("[ModPaths] {} is the copy in use; the old one at {} is now {}", live, stale, kept);
                return;
            }
        } catch (IOException e) {
            Log.LOGGER.debug("[ModPaths] no date for {}", stale, e);
        }
        Log.LOGGER.warn("[ModPaths] stale copy left at {} - {} already exists and is the one in use; neither was "
                + "changed", stale, live);
    }

    /** Moves {@code legacy} to {@code target}, falling back to copy-then-delete (e.g. across volumes). Never throws.
     *  @return whether {@code target} now holds the data */
    private static boolean move(Path legacy, Path target) {
        try {
            Files.createDirectories(target.getParent());
            Files.move(legacy, target);
            return true;
        } catch (Exception moveFailed) {
            try {
                copyRecursive(legacy, target);
            } catch (Exception copyFailed) {
                Log.LOGGER.warn("[ModPaths] could not move {} to {} - still using the old location", legacy, target,
                        copyFailed);
                return false;
            }
            try {
                deleteRecursive(legacy);
            } catch (Exception deleteFailed) {
                // The copy is complete and is what gets used from now on; the leftover is only clutter.
                Log.LOGGER.warn("[ModPaths] copied {} to {} but could not delete the old copy", legacy, target,
                        deleteFailed);
            }
            return true;
        }
    }

    private static void copyRecursive(Path source, Path target) throws IOException {
        if (!Files.isDirectory(source)) {
            Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
            return;
        }
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(target.resolve(source.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, target.resolve(source.relativize(file).toString()),
                        StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Deletes a file, or a folder with everything in it. */
    public static void deleteRecursive(Path path) throws IOException {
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

    /** Whether {@code name} in the config root is one of this mod's - the only entries {@link #migrateAll()} moves. */
    static boolean isOurs(String name) { return name.startsWith(PREFIX) || SPECIAL_NAMES.contains(name); }

    /**
     * Moves every one of this mod's files and folders out of the config root into the tree, so the root is clean
     * even for features never touched this session. Called first thing in the client entrypoint. Never throws.
     */
    public static void migrateAll() {
        com.killer560.hub.configversion.ConfigMigrations.stampOldInstall(configDir());
        int retired = retireRemovedFeatures();
        if (retired > 0) {
            Log.LOGGER.info("[ModPaths] moved {} removed feature file(s)/folder(s) into {}", retired,
                    root().resolve(RETIRED));
        }
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(configDir())) {
            for (Path entry : stream) {
                String name = entry.getFileName().toString();
                if (isOurs(name)) {
                    names.add(name);
                }
            }
        } catch (Exception e) {
            Log.LOGGER.warn("[ModPaths] could not list the config folder", e);
            return;
        }
        int moved = 0;
        for (String name : names) {
            try {
                if (name.equals(LEGACY_AP3_DIR)) {
                    moved += migrateLegacyAp3Dir();
                    continue;
                }
                Path legacy = configDir().resolve(name);
                Path now = config(name);
                if (!now.equals(legacy)) {
                    if (!Files.exists(legacy)) {
                        moved++;
                    } else {
                        retireStale(legacy, now);
                    }
                }
            } catch (Exception e) {
                Log.LOGGER.warn("[ModPaths] could not migrate {}", name, e);
            }
        }
        moved += foldScattered();
        moved += sweepFormerFolders();
        if (moved > 0) {
            Log.LOGGER.info("[ModPaths] moved {} config file(s)/folder(s) into {}", moved, root());
        }
        removeEmptyFolders();
    }

    /**
     * Moves every {@link #RETIRED_NAMES} entry found in the config root, directly in a top folder ({@code other/}) or
     * in a feature folder into {@code retired/}. A name already in {@code retired/} is left where it was and logged.
     * Never deletes, never throws.
     */
    static int retireRemovedFeatures() {
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(configDir())) {
            for (Path entry : stream) {
                if (isRetired(entry.getFileName().toString())) {
                    found.add(entry);
                }
            }
        } catch (Exception e) {
            Log.LOGGER.warn("[ModPaths] could not list the config folder for retired files", e);
        }
        Path r = root();
        if (Files.isDirectory(r)) {
            try (var walk = Files.walk(r, 3)) {
                walk.filter(p -> {
                    Path rel = r.relativize(p);
                    int n = rel.getNameCount();
                    return n >= 2 && n <= 3 && !rel.getName(0).toString().equals(RETIRED)
                            && isRetired(p.getFileName().toString());
                }).forEach(found::add);
            } catch (Exception e) {
                Log.LOGGER.warn("[ModPaths] could not list {} for retired files", r, e);
            }
        }
        int moved = 0;
        for (Path old : found) {
            if (!Files.exists(old)) {
                continue; // inside a retired folder moved a moment ago
            }
            Path target = r.resolve(RETIRED).resolve(old.getFileName().toString());
            if (Files.exists(target)) {
                retireStale(old, target);
                continue;
            }
            if (move(old, target)) {
                moved++;
                Log.LOGGER.info("[ModPaths] retired {} (a removed feature's file) to {}", old, target);
            }
        }
        return moved;
    }

    /**
     * Deletes every EMPTY folder directly under {@link #root()} or one level below it (a category or a feature
     * folder), which builds before 2026-10-26 created for every feature at boot whether it saved or not. A folder
     * with anything in it - a file, or a folder of its own - is never touched. Never throws.
     */
    static int removeEmptyFolders() {
        Path r = root();
        if (!Files.isDirectory(r)) return 0;
        List<Path> folders = new ArrayList<>();
        try (var walk = Files.walk(r, 2)) {
            walk.filter(p -> !p.equals(r) && Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .forEach(folders::add);
        } catch (Exception e) {
            Log.LOGGER.warn("[ModPaths] could not list {} for empty folders", r, e);
            return 0;
        }
        // Deepest first, so a category emptied by its feature folders going is removed too.
        folders.sort((a, b) -> Integer.compare(b.getNameCount(), a.getNameCount()));
        int removed = 0;
        for (Path dir : folders) {
            try {
                boolean empty;
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
                    empty = !stream.iterator().hasNext();
                }
                if (empty) {
                    Files.delete(dir); // refuses a folder that gained an entry since the look above
                    removed++;
                }
            } catch (Exception ignored) {
                // In use, or no longer empty: leave it.
            }
        }
        if (removed > 0) {
            Log.LOGGER.info("[ModPaths] removed {} empty folder(s) under {}", removed, r);
        }
        return removed;
    }

    /** Folders an older build put beside each feature's files; they live in one place ({@link #config}) now. */
    static final List<String> SCATTERED = List.of("killer560smod-card-reset-backup");

    /** Folds every {@link #SCATTERED} folder found in a feature folder into its one place (the newer copy of a file
     *  wins) and deletes the old folder. Never throws. */
    static int foldScattered() {
        Path r = root();
        if (!Files.isDirectory(r)) return 0;
        int folded = 0;
        for (String name : SCATTERED) {
            Path target = config(name);
            List<Path> found = new ArrayList<>();
            try (var walk = Files.walk(r, 3)) {
                walk.filter(p -> p.getFileName().toString().equals(name) && !p.equals(target) && Files.isDirectory(p))
                        .forEach(found::add);
            } catch (Exception e) {
                Log.LOGGER.warn("[ModPaths] could not list {} for {}", r, name, e);
            }
            for (Path old : found) {
                try (var walk = Files.walk(old)) {
                    for (Path f : walk.filter(Files::isRegularFile).toList()) {
                        Path to = target.resolve(f.getFileName().toString());
                        if (!Files.exists(to) || Files.getLastModifiedTime(f).compareTo(Files.getLastModifiedTime(to)) > 0) {
                            Files.createDirectories(target);
                            Files.move(f, to, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                } catch (Exception e) {
                    Log.LOGGER.warn("[ModPaths] could not fold {} into {}", old, target, e);
                    continue;
                }
                try {
                    deleteRecursive(old);
                    folded++;
                } catch (Exception e) {
                    Log.LOGGER.warn("[ModPaths] could not delete {}", old, e);
                }
            }
        }
        return folded;
    }

    /** Moves every file in a {@link #FORMER_FOLDERS} folder whose row now points elsewhere. Never throws. */
    private static int sweepFormerFolders() {
        int moved = 0;
        for (String former : FORMER_FOLDERS) {
            Path dir = root().resolve(former);
            if (!Files.isDirectory(dir)) continue;
            List<String> names = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
                for (Path entry : stream) {
                    names.add(entry.getFileName().toString());
                }
            } catch (Exception e) {
                Log.LOGGER.warn("[ModPaths] could not list {}", dir, e);
                continue;
            }
            for (String name : names) {
                try {
                    if (!name.startsWith(PREFIX) || folderFor(name).equals(former)) continue;
                    Path old = dir.resolve(name);
                    Path now = config(name);
                    if (!now.equals(old)) {
                        if (!Files.exists(old)) {
                            moved++;
                        } else {
                            retireStale(old, now);
                        }
                    }
                } catch (Exception e) {
                    Log.LOGGER.warn("[ModPaths] could not move {} out of {}", name, former, e);
                }
            }
        }
        return moved;
    }

    /** {@code config/killer560smod/<file>} -> {@code dungeons/ap3/<file>}, then the emptied folder is removed. */
    private static int migrateLegacyAp3Dir() throws IOException {
        Path dir = configDir().resolve(LEGACY_AP3_DIR);
        if (!Files.isDirectory(dir)) return 0;
        List<String> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                children.add(child.getFileName().toString());
            }
        }
        int moved = 0;
        for (String child : children) {
            Path legacy = dir.resolve(child);
            if (!config(LEGACY_AP3_DIR + "/" + child).equals(legacy) && !Files.exists(legacy)) {
                moved++;
            }
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            if (!stream.iterator().hasNext()) {
                Files.delete(dir);
            }
        }
        return moved;
    }

    /**
     * Every live {@code killer560smod-*.json} setting file - what used to be {@code newDirectoryStream(configDir,
     * "killer560smod-*.json")}. Only files sitting directly in a feature folder (or in {@code other/}) count (the same
     * depth the config root used to be), so a profile's own copies under {@code system/profiles/killer560smod-profiles/<name>/} and any
     * feature's sub-folder data are never mistaken for live settings. A file the migration could not move, still in
     * the config root, is included too unless the tree already has one of that name.
     */
    public static List<Path> settingFiles() {
        Map<String, Path> byName = new LinkedHashMap<>();
        Path r = root();
        if (Files.isDirectory(r)) {
            try (var walk = findSettings(r, null)) {
                walk.sorted().forEach(p -> byName.merge(p.getFileName().toString(), p, (first, twin) -> {
                    Path used = config(p.getFileName().toString()); // not an old copy left in another folder
                    return Files.isRegularFile(used) ? used : first;
                }));
            } catch (Exception e) {
                Log.LOGGER.warn("[ModPaths] could not list {}", r, e);
            }
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(configDir(), PREFIX + "*.json")) {
            for (Path entry : stream) {
                if (Files.isRegularFile(entry)) {
                    byName.putIfAbsent(entry.getFileName().toString(), entry);
                }
            }
        } catch (Exception ignored) {
            // No config folder yet - nothing left over to include.
        }
        return new ArrayList<>(byName.values());
    }

    /** When each setting file was last written, by name, from the folder listings alone (one call per folder, none per file). */
    public static Map<String, FileTime> settingTimes() {
        Map<String, FileTime> times = new HashMap<>();
        try (var walk = findSettings(root(), times)) {
            walk.forEach(p -> { });
        } catch (Exception e) {
            Log.LOGGER.warn("[ModPaths] could not list {}", root(), e);
        }
        return times;
    }

    private static java.util.stream.Stream<Path> findSettings(Path r, Map<String, FileTime> times) throws IOException {
        return Files.find(r, 3, (p, a) -> {
            String name = p.getFileName().toString();
            if (!isSettingName(name) || !isFeatureFolderDepth(r.relativize(p))
                    || !(a.isRegularFile() || a.isSymbolicLink() && Files.isRegularFile(p))) return false;
            if (times != null) times.merge(name, a.lastModifiedTime(), (first, twin) -> p.equals(config(name)) ? twin : first);
            return true;
        });
    }

    /** A file directly in a feature folder ({@code <category>/<feature>/file}), or directly in {@link #OTHER}, where a
     *  name with no table row is put ({@code other/file}). Missing the second case kept every setting in other/
     *  (Zoom, Cape, Legit GFS, Streamer, Mod Users) out of profiles. A folder in other/ is never a feature folder: it is
     *  data with no table row (a card Reset's backups), and its copies would be taken for the live settings. */
    private static boolean isFeatureFolderDepth(Path relative) {
        int n = relative.getNameCount();
        if (n >= 1 && relative.getName(0).toString().equals(RETIRED)) return false;
        return n == (n >= 1 && relative.getName(0).toString().equals(OTHER) ? 2 : 3);
    }

    private static boolean isSettingName(String name) {
        return name.startsWith(PREFIX) && name.endsWith(".json") && !isRetired(name);
    }
}
