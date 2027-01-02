package com.killer560.hub.bugreport;

import com.killer560.hub.autoupdate.AutoUpdateConfig;
import com.killer560.hub.util.ExternalOpen;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.GsonBuilder;
import com.killer560.hub.util.ModChat;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * "/killer560 bugreport" bundles log, configs and environment into one zip. REDACTION IS THE POINT: logins, other
 * players and history are left out ({@link ReportPrivacy}), the rest is redacted by key and by credential shape.
 */
public final class BugReportFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-bugreport");
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    /** JSON-key substrings (case-insensitive) that mark a value as secret; "key" is handled separately. */
    private static final String[] SECRET_KEY_MARKERS = {
            "token", "secret", "password", "auth", "session", "cookie",
            "webhook"
    };

    /** A key name containing "key" is secret unless it also has one of these markers, so keybinds stay readable. */
    private static final String[] KEYBIND_ALLOWLIST_MARKERS = {
            "keycode", "keybind"
    };

    // Log lines: JWTs are redacted anywhere, "word: value" pairs by value, and a line with a bare keyword neither caught is dropped.
    /** The server a game log says it connects to (host, or host:port); a private server address is personal. */
    private static final Pattern CONNECT_HOST = Pattern.compile("(?i)(connecting to |server address |lost connection to )[^,\\s]+");
    private static final Pattern JWT_PATTERN =
            Pattern.compile("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}");
    private static final Pattern KEY_VALUE_PATTERN = Pattern.compile(
            "(?i)((?:access|refresh|session|api|bearer)?[_-]?"
                    + "(?:token|secret|password|passwd|api[_-]?key|cookie|session[_-]?id))"
                    + "(\"?\\s*[:=]\\s*\"?)([^\",\\s]+)");
    private static final Pattern BARE_KEYWORD_PATTERN =
            Pattern.compile("(?i)\\b(token|secret|password|passwd|cookie|session|auth)\\b");

    // Credential shapes, redacted wherever they appear whatever key or word sits next to them.
    private static final Pattern[] TOKEN_SHAPES = {
            // A query parameter that carries a credential: ?key=..., &client_id=..., &access_token=..., &sig=...
            Pattern.compile("(?i)([?&](?:key|api_?key|token|access_token|refresh_token|client_id|client_secret|sig|signature|auth)=)[^&\\s\"']+"),
            // A Hypixel-style key after an API-Key header or "key" word.
            Pattern.compile("(?i)((?:api[-_ ]?key|x-api-key)[\"']?\\s*[:=]\\s*[\"']?)[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}"),
            // Microsoft account refresh / access tokens.
            Pattern.compile("()\\bM\\.[CR][0-9]{1,3}_[A-Za-z0-9!*$_.-]{40,}"),
            Pattern.compile("()\\bEwA[A-Za-z0-9+/_=-]{200,}"),
            // Discord bot tokens.
            Pattern.compile("()\\b[MNO][A-Za-z0-9_-]{23,27}\\.[A-Za-z0-9_-]{6}\\.[A-Za-z0-9_-]{27,40}\\b"),
            // A Minecraft legacy session id.
            Pattern.compile("()token:[A-Za-z0-9._-]{30,}:[0-9a-f]{32}"),
            // The rest of tools/verify-artifact.py's shapes.
            Pattern.compile("()-----BEGIN [A-Z ]*PRIVATE KEY(?: BLOCK)?-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY(?: BLOCK)?-----|$)"),
            Pattern.compile("()https://(?:ptb\\.|canary\\.)?discord(?:app)?\\.com/api/webhooks/[0-9]{15,22}/[A-Za-z0-9_-]{20,}"),
            Pattern.compile("()\\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{60,}|sk-ant-[A-Za-z0-9_-]{20,}"
                    + "|sk-(?:proj-)?[A-Za-z0-9_-]{40,}|xox[abprs]-[A-Za-z0-9-]{10,}|(?:AKIA|ASIA)[A-Z0-9]{16}\\b|AIza[0-9A-Za-z_-]{35})"),
            Pattern.compile("(?i)()\\b(?:mongodb(?:\\+srv)?|postgres(?:ql)?|mysql|mariadb|rediss?|amqps?|mssql|sqlserver)://"
                    + "[^:/\\s'\"]+:[^@\\s'\"]{3,}@[^\\s'\"]+"),
            Pattern.compile("(?i)(client_?secret[\"':= ]{1,4})[0-9a-f]{32}\\b"),
            // Launcher arguments that are credentials: --accessToken <token>, --xuid, --clientId, --session.
            Pattern.compile("(?i)(--(?:accessToken|xuid|clientId|session)[ =])\\S+"),
    };

    /** The player's home folder, whose account name is personal; it becomes {@code <home>}. */
    private static final Pattern HOME_PATH = Pattern.compile(
            "(?i)(?:[A-Z]:[\\\\/]+Users[\\\\/]+|/home/|/Users/)[^\\\\/\\s\"':]{1,64}");

    /** Applies {@link #TOKEN_SHAPES} and {@link #HOME_PATH} to any text going into the zip. */
    public static String redactShapes(String text) {
        String out = JWT_PATTERN.matcher(text).replaceAll("[redacted]");
        for (Pattern p : TOKEN_SHAPES) {
            out = p.matcher(out).replaceAll("$1[redacted]");
        }
        return HOME_PATH.matcher(out).replaceAll("<home>");
    }

    private BugReportFeature() {
    }

    /** An extra entry for the testkit's large-report cases; null (never set) in play. */
    private static volatile String fillerForTest;

    public static void setFillerForTest(String text) {
        fillerForTest = text;
    }

    /** What a report holds, in the order the screen lists it (also written into the zip as contents.txt). */
    public static final List<String> CONTENTS = List.of(
            "note.txt - your title and description",
            "report.txt - mod, Minecraft, loader, Java and OS versions, memory, which jar, every loaded mod",
            "mod-log.txt - the mod's own recent log lines (kept in memory, never other players' chat)",
            "events.txt - the event log: positions, clicks sent, server corrections, block answers, containers, rooms, settings changed, party data traffic, lag (kept in memory)",
            "logs/latest.log - the game log",
            "updater/ - Auto Update's install logs and records, and the mod's files in the mods folder (names, sizes, dates)",
            "automation.txt - dungeon floor and phase, ping, server TPS, server corrections, sim and automation state",
            "features-on.txt - every feature you have switched on",
            "state.txt, sidebar.txt, readers.txt, hud.txt - what the mod sees right now",
            "configs/ - the mod's setting files, without secrets, player names or history; configs/content/ - your selected AP3 route, Breaker Aura, Auto Routes, Waypoint Routes and etherwarp waypoint files");

    /** What the screen shows while a report is saved or posted. Called on the client thread. */
    public interface Listener {
        void update(String status, boolean done, boolean ok);
    }

    /** /bugreport, /logreport and /killer560 bugreport: opens the bug report screen. Never throws. */
    public static int generate() {
        return generate("");
    }

    /** As {@link #generate()}, with {@code title} typed in the Title box already. */
    public static int generate(String title) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        // ChatScreen clears the screen right after a command returns, so the open is queued (docs/LESSONS-GUI.md).
        mc.execute(() -> mc.setScreenAndShow(new BugReportScreen(com.killer560.hub.compat.McCompat.screen(mc)).title(title)));
        return 1;
    }

    /**
     * Saves one report: the client state is read here (client thread), the zip is built and written on a worker thread,
     * and with {@code post} it is then sent to the relay, which posts it in the Discord's bug report forum. Every step is
     * told to {@code listener} and in chat. Never throws.
     */
    public static void save(String title, String description, boolean post, Listener screen) {
        if (running) {
            ModChat.send("Bug Report", ModChat.bad("A bug report is still sending; wait for it to finish."));
            return;
        }
        running = true;
        statusNow = "Saving...";
        // The job belongs to this class, not the screen: closing the screen, another screen or a world change never stops it.
        Listener listener = (text, done, ok) -> {
            statusNow = text;
            if (done) {
                running = false;
            }
            screen.update(text, done, ok);
        };
        java.util.Map<String, String> snapshot;
        String reportText;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        String self = mc.getUser() == null ? null : mc.getUser().getName();
        String selfUuid = mc.getUser() == null || mc.getUser().getProfileId() == null ? null : mc.getUser().getProfileId().toString();
        try {
            com.killer560.hub.banreport.BanReportFeature.noteVisiblePlayers(mc);
            snapshot = ReportSnapshot.take(title, description);
            reportText = buildReportText();
        } catch (RuntimeException e) {
            LOGGER.warn("Bug report snapshot failed", e);
            fail(listener, "Couldn't make a bug report: " + e.getMessage());
            return;
        }
        listener.update("Saving...", false, false);
        Thread t = new Thread(() -> {
            Path zipPath;
            java.util.Map<String, String> files;
            try {
                files = collect(snapshot, reportText, self, selfUuid);
                zipPath = writeZip(files);
            } catch (Exception e) {
                LOGGER.warn("Bug report generation failed", e);
                mc.execute(() -> fail(listener, "Couldn't save the bug report: " + e.getMessage()));
                return;
            }
            mc.execute(() -> {
                ModChat.send("Bug Report", ModChat.good("Saved: "), clickablePath(zipPath),
                        ModChat.text(post ? " - posting it to the Discord..." : " - drag that file into Discord, or use Save and Post."));
                listener.update(post ? "Saved. Posting to the Discord..." : "Saved: " + zipPath.getFileName(), !post, true);
                tryOpenContainingFolder(zipPath);
            });
            if (post) {
                BugReportPost.send(zipPath, new java.util.ArrayList<>(files.keySet()), title, description,
                        s -> mc.execute(() -> listener.update(s, false, false)), (ok, msg) -> mc.execute(() -> {
                    if (ok) {
                        ModChat.send("Bug Report", ModChat.good("Posted to the Discord. "), msg.startsWith("https://")
                                ? link(msg.split(" ", 2)[0]) : ModChat.text(""),
                                ModChat.text(msg.startsWith("https://") ? msg.substring(msg.split(" ", 2)[0].length()) : msg));
                    } else {
                        ModChat.send("Bug Report", ModChat.bad("Not posted: "), ModChat.text(msg + " The zip is saved."));
                    }
                    listener.update(ok ? "Posted: " + msg : "Saved, but not posted: " + msg, true, ok);
                }));
            }
        }, "killer560smod-bugreport");
        t.setDaemon(true);
        t.start();
    }

    private static volatile boolean running;
    private static volatile String statusNow = "";

    /** True while a report is being saved or posted (the screen shows this when reopened). */
    public static boolean running() {
        return running;
    }

    /** The latest progress line of the running or last report. */
    public static String statusNow() {
        return statusNow;
    }

    private static void fail(Listener listener, String message) {
        ModChat.send("Bug Report", ModChat.bad(message));
        listener.update(message, true, false);
    }

    /** The zip's path in chat; clicking it opens the folder. */
    private static net.minecraft.network.chat.MutableComponent clickablePath(Path zip) {
        return ModChat.value(zip.toString()).withStyle(s -> s.withUnderlined(true)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenFile(zip.getParent())));
    }

    private static net.minecraft.network.chat.MutableComponent link(String url) {
        return ModChat.value(url).withStyle(s -> s.withUnderlined(true)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create(url))));
    }

    /** Every file of the report, name -> text, not yet redacted ({@link #writeZip} redacts each one). Worker thread. */
    static java.util.Map<String, String> collect(java.util.Map<String, String> snapshot, String reportText, String self,
                                                 String selfUuid) {
        java.util.Map<String, String> files = new java.util.LinkedHashMap<>();
        files.put("report.txt", reportText);
        files.putAll(snapshot);
        files.put("features-on.txt", String.join("\n", com.killer560.hub.banreport.BanReportFeature.featuresOn()) + "\n");
        files.put("mod-log.txt", modLog(self, selfUuid));
        files.put("events.txt", eventLog(self, selfUuid));
        if (fillerForTest != null) {
            files.put("filler.txt", fillerForTest);
        }
        for (Path configFile : listConfigFiles()) {
            String redacted = redactConfigFile(configFile);
            if (redacted != null) {
                files.put("configs/" + configFile.getFileName(), redacted);
            }
        }
        addContent(files);
        addUpdater(files, FabricLoader.getInstance().getGameDir().resolve("mods"), AutoUpdateConfig.stagingDir());
        if (BugReportConfig.getInstance().isIncludeLog()) {
            String log = readRedactedLog(self, selfUuid);
            if (log != null) {
                files.put("logs/latest.log", log);
            }
        }
        ReportPrivacy.clean(files, snapshot.keySet(), self, selfUuid);
        files.replaceAll((name, text) -> noOwnUuid(text, selfUuid));
        StringBuilder index = new StringBuilder("What this bug report holds:\n");
        CONTENTS.forEach(c -> index.append("  ").append(c).append('\n'));
        index.append("\nFiles:\n");
        files.forEach((name, text) -> index.append("  ").append(name).append(" (").append(text.length()).append(" characters)\n"));
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        out.put("contents.txt", index.toString());
        out.putAll(files);
        return out;
    }

    /** Most characters of one updater file: the newest end of a log. */
    private static final int UPDATER_CHARS = 64_000;

    /** What a mod jar that went missing is traced from: the installer's logs and records, and what mods/ and the staging folder hold. */
    static void addUpdater(java.util.Map<String, String> files, Path mods, Path staging) {
        for (String name : new String[]{"swap.log", "swap-helper-out.log", "installed.json", "staged.json"}) {
            try {
                Path file = staging.resolve(name);
                if (Files.isRegularFile(file)) {
                    String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                    files.put("updater/" + name, text.substring(Math.max(0, text.length() - UPDATER_CHARS)));
                }
            } catch (Exception e) {
                files.put("updater/" + name, "unreadable: " + e);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Path dir : new Path[]{mods, staging}) {
            sb.append(dir == mods ? "mods/\n" : "Auto Update's staging folder\n");
            try (java.util.stream.Stream<Path> list = Files.list(dir)) {
                list.filter(p -> dir == staging || p.getFileName().toString().startsWith("killer560smod")).sorted().limit(50)
                        .forEach(p -> {
                            java.io.File f = p.toFile();
                            sb.append("  ").append(f.getName()).append("  ").append(f.length()).append(" bytes  ")
                                    .append(java.time.Instant.ofEpochMilli(f.lastModified())).append('\n');
                        });
            } catch (Exception e) {
                sb.append("  not listed: ").append(e.getClass().getSimpleName()).append('\n');
            }
        }
        files.put("updater/files.txt", sb.toString());
    }

    /** Selected player-built files a module adds to the report (AP3's route). */
    public static final List<java.util.function.Supplier<Path>> CONTENT = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** The selected player-built files (AP3 route, Breaker Aura config, Auto Routes, Waypoint Routes, etherwarp waypoints), redacted, under configs/content/; one over 2 MB is skipped with a note. */
    private static void addContent(java.util.Map<String, String> files) {
        List<Path> content = new ArrayList<>();
        try {
            for (java.util.function.Supplier<Path> s : CONTENT) {
                content.add(s.get());
            }
            if (com.killer560.hub.modules.Modules.installed("lib-auto")) {
                content.add(com.killer560.hub.dungeonextras.BreakerAuraStore.file());
            }
            if (com.killer560.hub.modules.Modules.installed("autoroutes")) {
                content.add(com.killer560.hub.autoroutes.RouteStore.routesFile());
            }
            content.add(ModPaths.config("killer560smod-waypointroutes-routes.json"));
            content.add(ModPaths.config("killer560smod-etherwarp-waypoints.json"));
        } catch (Exception e) {
            LOGGER.warn("Bug report: content file lookup failed", e);
        }
        StringBuilder notes = new StringBuilder();
        for (Path file : content) {
            try {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString();
                if (Files.size(file) > 2_000_000L) {
                    notes.append(name).append(": skipped, over 2 MB\n");
                    continue;
                }
                String redacted = redactConfigFile(file);
                if (redacted != null) {
                    // An AP3 route and a Breaker Aura config may share a file name: the later one keeps its folder's name.
                    String entry = "configs/content/" + name;
                    files.put(files.containsKey(entry) ? "configs/content/" + file.getParent().getFileName() + "-" + name : entry, redacted);
                }
            } catch (Exception ignored) {
                // Unreadable file: the report ships without it.
            }
        }
        if (notes.length() > 0) {
            files.put("configs/content/notes.txt", notes.toString());
        }
    }

    /** The in-memory mod log ({@link com.killer560.hub.util.SessionLogTap}), each line redacted, other players' names out. */
    private static String modLog(String self, String selfUuid) {
        List<String> lines = com.killer560.hub.util.SessionLogTap.snapshot();
        Set<String> names = com.killer560.hub.banreport.BanReportFeature.otherNames(self);
        StringBuilder sb = new StringBuilder("The mod's own log lines this session (newest ")
                .append(com.killer560.hub.util.SessionLogTap.MAX_LINES).append(" at most), ").append(lines.size()).append(" kept:\n");
        for (String line : lines) {
            sb.append(com.killer560.hub.banreport.BanReportFeature.scrub(redactLogLine(line), self, selfUuid, names)).append('\n');
        }
        return sb.toString();
    }

    /** The event recorder's history ({@link com.killer560.hub.util.EventRing}), free-text lines scrubbed like the mod log. */
    private static String eventLog(String self, String selfUuid) {
        Set<String> names = com.killer560.hub.banreport.BanReportFeature.otherNames(self);
        return com.killer560.hub.util.EventRing.render(EVENT_CHARS,
                line -> com.killer560.hub.banreport.BanReportFeature.scrub(redactLogLine(line), self, selfUuid, names));
    }

    /** Most characters of events.txt; the oldest events are left out first and the file says how many. */
    private static final int EVENT_CHARS = 12_000_000;

    private static Path writeZip(java.util.Map<String, String> files) throws Exception {
        Path bugReportsDir = ModPaths.config("bug-reports");
        Files.createDirectories(bugReportsDir);
        Path zipPath = bugReportsDir.resolve("killer560smod-bugreport-" + TIMESTAMP_FORMAT.format(LocalDateTime.now()) + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            for (java.util.Map.Entry<String, String> e : files.entrySet()) {
                writeEntry(zos, e.getKey(), e.getValue());
            }
        }
        return zipPath;
    }

    private static void writeEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(redactShapes(content).getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String buildReportText() {
        StringBuilder sb = new StringBuilder();
        sb.append("killer560's Mod - Bug Report\n");
        sb.append("Generated: ").append(LocalDateTime.now()).append('\n');
        sb.append('\n');
        sb.append("Mod version: ").append(modVersion()).append('\n');
        sb.append("Minecraft version: ").append(FabricLoader.getInstance().getRawGameVersion()).append('\n');
        sb.append("Fabric Loader version: ").append(loaderVersion()).append('\n');
        sb.append(com.killer560.hub.autoupdate.BuildInfo.reportLines());
        sb.append("OS: ").append(System.getProperty("os.name")).append(' ')
                .append(System.getProperty("os.version")).append('\n');
        sb.append("Java version: ").append(System.getProperty("java.version")).append('\n');
        Runtime rt = Runtime.getRuntime();
        sb.append(String.format(Locale.US, "Memory: %.1f MB free / %.1f MB total%n",
                rt.freeMemory() / 1024.0 / 1024.0, rt.totalMemory() / 1024.0 / 1024.0));
        sb.append('\n');
        sb.append("Loaded mods:\n");
        List<ModContainer> mods = new ArrayList<>(FabricLoader.getInstance().getAllMods());
        mods.sort(Comparator.comparing(m -> m.getMetadata().getId(), String.CASE_INSENSITIVE_ORDER));
        for (ModContainer mod : mods) {
            sb.append("  ").append(mod.getMetadata().getId()).append(' ')
                    .append(mod.getMetadata().getVersion().getFriendlyString()).append('\n');
        }
        return sb.toString();
    }

    private static String modVersion() {
        return FabricLoader.getInstance().getModContainer("killer560smod")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    private static String loaderVersion() {
        return FabricLoader.getInstance().getModContainer("fabricloader")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    /** Worker thread. */
    public static List<Path> listConfigFiles() {
        com.killer560.hub.shared.SharedWriter.drain(5000); // a setting changed while the disk hangs is in the report too
        List<Path> files = new ArrayList<>();
        try {
            for (Path entry : ModPaths.settingFiles()) {
                if (!ReportPrivacy.leftOut(entry.getFileName().toString())) {
                    files.add(entry);
                }
            }
        } catch (Exception ignored) {
            // No config dir yet or not listable: the report ships with fewer configs.
        }
        return files;
    }

    /** The pretty-printed redacted JSON, or null when it does not parse as an object (skipped, never shipped raw). */
    public static String redactConfigFile(Path file) {
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(text);
            if (root.isJsonObject()) {
                redactObject(root.getAsJsonObject());
            } else if (root.isJsonArray()) {
                redactArray(root.getAsJsonArray());
            } else {
                return null;
            }
            return new GsonBuilder().setPrettyPrinting().create().toJson(root);
        } catch (Exception e) {
            LOGGER.warn("Bug report: couldn't parse/redact {}, leaving it out", file.getFileName(), e);
            return null;
        }
    }

    private static void redactObject(JsonObject obj) {
        for (String key : new ArrayList<>(obj.keySet())) {
            if (isSecretKey(key) && !isPlainSetting(key, obj.get(key))) {
                obj.addProperty(key, "[redacted]");
                continue;
            }
            JsonElement value = obj.get(key);
            if (value.isJsonObject()) {
                redactObject(value.getAsJsonObject());
            } else if (value.isJsonArray()) {
                redactArray(value.getAsJsonArray());
            }
        }
    }

    private static void redactArray(JsonArray array) {
        for (JsonElement element : array) {
            if (element.isJsonObject()) {
                redactObject(element.getAsJsonObject());
            } else if (element.isJsonArray()) {
                redactArray(element.getAsJsonArray());
            }
        }
    }

    /** A switch, or a choice under a name that only holds "secret" or "key": nothing to hide. */
    private static boolean isPlainSetting(String key, JsonElement value) {
        if (!value.isJsonPrimitive()) {
            return false;
        }
        if (value.getAsJsonPrimitive().isBoolean()) {
            return true;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (String marker : SECRET_KEY_MARKERS) {
            if (!marker.equals("secret") && lower.contains(marker)) {
                return false;
            }
        }
        return value.getAsJsonPrimitive().isString() && value.getAsString().matches("[A-Z]{2,16}(_[A-Z]{1,16}){0,4}");
    }

    /** See {@link #KEYBIND_ALLOWLIST_MARKERS} for why "key" is special-cased. */
    private static boolean isSecretKey(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (String marker : SECRET_KEY_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        if (lower.contains("key")) {
            for (String safe : KEYBIND_ALLOWLIST_MARKERS) {
                if (lower.contains(safe)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /** The reporter's own UUID, dashed or not, is replaced everywhere in the report (their name stays). */
    static String noOwnUuid(String text, String uuid) {
        if (uuid == null || text == null) {
            return text;
        }
        if (!uuid.equals(ownUuid)) {
            ownUuid = uuid;
            ownUuidPattern = Pattern.compile("(?i)" + Pattern.quote(uuid) + "|" + Pattern.quote(uuid.replace("-", "")));
        }
        return ownUuidPattern.matcher(text).replaceAll("<uuid>");
    }

    private static String ownUuid;
    private static Pattern ownUuidPattern;

    /** The mod's own chat errors quote the line they failed on. */
    private static final Pattern QUOTED_CHAT = Pattern.compile("(\\[ChatObserver] \\S+ threw on \").*");

    private static final Pattern LOG_LINE_START = Pattern.compile("^\\[(?:\\d{2}\\w{3}\\d{4} )?\\d{2}:\\d{2}:\\d{2}");

    /** The redacted {@code logs/latest.log}, or null if missing or unreadable. Never throws. */
    static String readRedactedLog(String self, String selfUuid) {
        com.killer560.hub.util.LogQueue.drain();
        Path logPath = FabricLoader.getInstance().getGameDir().resolve("logs").resolve("latest.log");
        if (!Files.isRegularFile(logPath)) {
            return null;
        }
        try {
            String content = Files.readString(logPath, StandardCharsets.UTF_8);
            StringBuilder out = new StringBuilder(content.length());
            Set<String> names = com.killer560.hub.banreport.BanReportFeature.otherNames(self);
            boolean inChat = false;
            for (String line : content.split("\n", -1)) {
                // A multi-line chat message goes on without a timestamp: those lines are chat too.
                if (inChat && !LOG_LINE_START.matcher(line).find()) {
                    continue;
                }
                int chat = line.indexOf("[CHAT] ");
                inChat = chat >= 0;
                if (inChat) {
                    line = line.substring(0, chat + 7) + "<chat removed>";
                }
                line = QUOTED_CHAT.matcher(line).replaceFirst("$1<chat removed>\"");
                line = noOwnUuid(CONNECT_HOST.matcher(line).replaceAll("$1<server>"), selfUuid);
                out.append(com.killer560.hub.banreport.BanReportFeature.scrub(redactLogLine(line), self, selfUuid, names)).append('\n');
            }
            return out.toString();
        } catch (Exception e) {
            LOGGER.warn("Bug report: couldn't read latest.log", e);
            return null;
        }
    }

    public static String redactLogLine(String line) {
        String redacted = JWT_PATTERN.matcher(line).replaceAll("[redacted]");

        Matcher kv = KEY_VALUE_PATTERN.matcher(redacted);
        StringBuilder sb = new StringBuilder();
        while (kv.find()) {
            kv.appendReplacement(sb, Matcher.quoteReplacement(kv.group(1) + kv.group(2) + "[redacted]"));
        }
        kv.appendTail(sb);
        redacted = sb.toString();

        // Last resort: a bare keyword the patterns above missed drops the whole line.
        if (BARE_KEYWORD_PATTERN.matcher(redacted).find() && !redacted.contains("[redacted]")) {
            return "[redacted - line contained a sensitive keyword]";
        }
        return redacted;
    }

    private static void tryOpenContainingFolder(Path zipPath) {
        try {
            // java.awt.Desktop is headless under Minecraft, so go through ExternalOpen.
            ExternalOpen.path(zipPath.getParent());
        } catch (Exception e) {
            LOGGER.warn("Bug report: couldn't open the bug-reports folder", e);
        }
    }
}
