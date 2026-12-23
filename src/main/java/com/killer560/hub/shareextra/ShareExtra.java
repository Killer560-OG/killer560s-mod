package com.killer560.hub.shareextra;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.autoupdate.BuildInfo;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;

/**
 * Share Extra Data: sends anonymous game data the relay's signed wish list asks for (the dungeon maps players see, the
 * names in their lobbies), under a random per-install id.
 * The hot path is {@link #offer}: one volatile boolean while no wish is active. Everything
 * else (the wish fetch at most every 20 h, blocklist, dedupe, gzip, the one upload per wish per day) runs on one daemon
 * worker with a bounded queue; any error drops silently and nothing retries in a loop. Protocol:
 * killer560s-mod-logs/shareextra-spec-1211.md.
 */
public final class ShareExtra {

    public static final String FEATURE = "Share Extra Data";
    static final String SERVICE = "shareextra-relay";
    private static final Logger LOGGER = ModLog.get("killer560smod-shareextra");
    private static final long FETCH_EVERY_MS = TimeUnit.HOURS.toMillis(20);
    private static final long RETRY_MS = TimeUnit.HOURS.toMillis(1);
    private static final long MAX_UPLOAD = 512 * 1024;
    private static final int SEEN_KEEP = 4096;
    private static final Path ID_FILE = ModPaths.config("killer560smod-shareextra-id.txt");
    private static final Path SEEN_FILE = ModPaths.config("killer560smod-shareextra-seen.txt");
    private static final Path CACHE_FILE = ModPaths.config("killer560smod-shareextra-wishes.cache");
    private static final Path PENDING_DIR = ModPaths.config("killer560smod-shareextra-pending");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** The hot-path gate: true only while the switch is on and a verified wish names a registered collector. */
    private static volatile boolean anyActive;
    private static volatile Map<String, Wishes.Wish> active = Map.of();
    /** A verified wish asks for player names, whatever their own switch says. */
    private static volatile boolean namesAsked;
    private static final Map<String, ShareCollector> COLLECTORS = new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor EXEC = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), r -> {
                Thread t = new Thread(r, "killer560smod-shareextra");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            }, new ThreadPoolExecutor.DiscardPolicy());

    static {
        EXEC.allowCoreThreadTimeOut(true);
    }

    // Worker-thread state.
    private static Wishes.Parsed list;
    private static long listUntilMs;
    private static String installId;
    private static LinkedHashSet<String> seen;
    private static final Map<String, List<String>> PENDING = new HashMap<>();
    private static final Map<String, Long> RETRY_AT = new HashMap<>();
    private static volatile boolean started;
    private static volatile boolean fetchScheduled;
    private static volatile String lastResult = "";
    private static Long dayForTest;
    private static final int[] COUNTS = new int[6]; // collected, blocked, dupes, full, uploads, collects

    private ShareExtra() {
    }

    /** Boot: one join listener (the skip notice, the cached wishes, a fetch due). Nothing else runs until a join. */
    public static void register() {
        register(NameShareCollector.INSTANCE);
        ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> onJoin());
    }

    /** Adds a feature's collector (its module's register). A jar without that feature simply has none. */
    public static void register(ShareCollector c) {
        if (!ShareBlocklist.blockedCollector(c.id())) {
            COLLECTORS.put(c.id(), c);
        }
    }

    /** A "send my X data" collector for a diagnostic wish ("diagnostic:" + feature): copies what {@code copy} returns. */
    public static ShareCollector diagnostic(String feature, Supplier<JsonObject> copy) {
        ShareCollector c = new ShareCollector() {
            @Override
            public String id() {
                return "diagnostic:" + feature;
            }

            @Override
            public void collect(Sink sink) {
                JsonObject o = copy.get();
                if (o != null) {
                    sink.add(o);
                }
            }
        };
        register(c);
        return c;
    }

    /** The hot path, called by the feature at a moment it already runs: one boolean read while no wish is active. */
    public static void offer(ShareCollector c) {
        if (!anyActive) {
            return;
        }
        Wishes.Wish w = active.get(c.id());
        if (w == null) {
            return;
        }
        COUNTS[5]++;
        try {
            c.collect(item -> EXEC.execute(() -> accept(w, item)));
        } catch (RuntimeException e) {
            // a collector that throws sends nothing
        }
    }

    /** Whether a collector's wish is active now (for a feature that wants to skip even the copy). */
    public static boolean wants(String collectorId) {
        return anyActive && active.containsKey(collectorId);
    }

    // ---- state ----------------------------------------------------------------------------------------------------

    /** The switch or the config changed: recomputes the gate (cheap; no IO). */
    static void configChanged() {
        recompute();
    }

    private static synchronized void recompute() {
        Wishes.Parsed l = list;
        Map<String, Wishes.Wish> m = new HashMap<>();
        if (l != null && System.currentTimeMillis() < listUntilMs && installId != null) {
            for (Wishes.Wish w : l.wishes()) {
                if (COLLECTORS.containsKey(w.collector()) && !ShareBlocklist.blockedCollector(w.collector())
                        && sampled(w) && !m.containsKey(w.collector())) {
                    m.put(w.collector(), w);
                }
            }
        }
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        namesAsked = m.containsKey(NameShareCollector.ID);
        if (!cfg.isShareNames()) {
            m.remove(NameShareCollector.ID);
        }
        active = Map.copyOf(m);
        anyActive = cfg.isEnabled() && !m.isEmpty();
    }

    /** The same install always lands on the same side of a wish's sample rate. */
    private static boolean sampled(Wishes.Wish w) {
        if (w.sampleRate() >= 1) {
            return true;
        }
        byte[] h = sha256((installId + ":" + w.id()).getBytes(StandardCharsets.UTF_8));
        long v = ((h[0] & 0xFFL) << 24) | ((h[1] & 0xFFL) << 16) | ((h[2] & 0xFFL) << 8) | (h[3] & 0xFFL);
        return v < (long) (w.sampleRate() * 4294967296.0);
    }

    private static void onJoin() {
        if (ShareExtraConfig.getInstance().isEnabled()) {
            skipNotice();
            kick(true);
            NameShareCollector.joined();
        }
    }

    /** The one chat line after the skipped tour turned it on. */
    private static void skipNotice() {
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        if (cfg.isEnabled() && cfg.isSkipNotice()) {
            cfg.setSkipNotice(false);
            cfg.save();
            ModChat.send(FEATURE, ModChat.good("On, "), ModChat.text("because you skipped the tour: it sends anonymous game data "
                    + "we ask for, like the dungeon maps you see and the names of players in your lobbies, under a random id. "
                    + "Never your account, tokens or chat. Turn it off in Misc > Share Extra Data."));
        }
    }

    /**
     * Names joined the data after some players had turned it on under a text that ruled them out. The first time a wish asks
     * for them such a player gets one chat line instead, and names stay off until the player turns them on. True: told now.
     */
    static boolean namesNotice() {
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        if (!namesAsked || !cfg.isEnabled() || cfg.isNamesKnown()) {
            return false;
        }
        cfg.setShareNames(false);
        cfg.save();
        ModChat.send(FEATURE, ModChat.text("New: it can also send the names of players in your lobbies (names only), so name "
                + "suggestions know more players. This is off for you until you turn on Include Player Names From Lobbies in "
                + "Misc > Share Extra Data."));
        return true;
    }

    /** Loads the cache once, uploads what waits and schedules a due fetch (randomly 0-10 minutes later when {@code delay}). */
    static void kick(boolean delay) {
        if (!started) {
            started = true;
            EXEC.execute(() -> {
                loadCache();
                uploadWaiting();
            });
        }
        if (!fetchScheduled && System.currentTimeMillis() - ShareExtraConfig.getInstance().lastFetchMs() >= FETCH_EVERY_MS) {
            fetchScheduled = true;
            long wait = delay ? ThreadLocalRandom.current().nextLong(600_000) : 0;
            CompletableFuture.delayedExecutor(wait, TimeUnit.MILLISECONDS, EXEC).execute(() -> {
                fetchScheduled = false;
                fetch();
            });
        }
    }

    // ---- worker ---------------------------------------------------------------------------------------------------

    private static String base() {
        return RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL);
    }

    private static String id() {
        if (installId == null) {
            try {
                if (Files.exists(ID_FILE)) {
                    String s = Files.readString(ID_FILE, StandardCharsets.UTF_8).trim();
                    if (s.matches("[0-9a-f-]{36}")) {
                        installId = s;
                    }
                }
                if (installId == null) {
                    installId = java.util.UUID.randomUUID().toString();
                    Files.createDirectories(ID_FILE.getParent());
                    Files.writeString(ID_FILE, installId, StandardCharsets.UTF_8);
                }
            } catch (Exception e) {
                installId = java.util.UUID.randomUUID().toString();
            }
        }
        return installId;
    }

    private static void loadCache() {
        id();
        try {
            if (list == null && Files.exists(CACHE_FILE)) {
                byte[] all = Files.readAllBytes(CACHE_FILE);
                int nl = indexOf(all, (byte) '\n');
                if (nl > 0) {
                    String sig = new String(all, 0, nl, StandardCharsets.US_ASCII);
                    byte[] body = java.util.Arrays.copyOfRange(all, nl + 1, all.length);
                    use(body, sig, Files.getLastModifiedTime(CACHE_FILE).toMillis());
                }
            }
        } catch (Exception ignored) {
            // no cache: the next fetch brings one
        }
        recompute();
    }

    private static int indexOf(byte[] a, byte b) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] == b) {
                return i;
            }
        }
        return -1;
    }

    /** A verified body becomes the list; anything else leaves the old one. */
    private static boolean use(byte[] body, String sig, long fetchedAtMs) {
        if (!Wishes.verify(body, sig)) {
            lastResult = "wish list signature did not verify";
            return false;
        }
        Wishes.Parsed p = Wishes.parse(body, modVersion(), BuildInfo.variant(), Instant.now());
        if (p == null) {
            return false;
        }
        list = p;
        listUntilMs = fetchedAtMs + p.ttlMs();
        return true;
    }

    private static void fetch() {
        id();
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(ModNet.url(SERVICE, base() + "/share/wishes")))
                    .timeout(Duration.ofSeconds(15)).GET().build();
            HttpResponse<byte[]> res = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.ofByteArray());
            String sig = res.headers().firstValue("X-Share-Sig").orElse(null);
            if (res.statusCode() == 200 && res.body().length <= Wishes.MAX_BODY && use(res.body(), sig, now)) {
                Files.createDirectories(CACHE_FILE.getParent());
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                out.write(sig.trim().getBytes(StandardCharsets.US_ASCII));
                out.write('\n');
                out.write(res.body());
                Files.write(CACHE_FILE, out.toByteArray());
                cfg.setLastFetchMs(now);
                lastResult = "wish list " + list.wishes().size();
            } else {
                cfg.setLastFetchMs(now - FETCH_EVERY_MS + RETRY_MS);
                if (res.statusCode() != 200) {
                    lastResult = "wish list HTTP " + res.statusCode();
                }
            }
        } catch (Exception e) {
            cfg.setLastFetchMs(now - FETCH_EVERY_MS + RETRY_MS);
            lastResult = "relay unreachable";
        }
        cfg.save();
        recompute();
        uploadWaiting();
    }

    private static void accept(Wishes.Wish w, JsonObject item) {
        if (!ShareExtraConfig.getInstance().isEnabled()) {
            return;
        }
        String why = ShareBlocklist.why(item, liveToken());
        if (why != null) {
            COUNTS[1]++;
            LOGGER.warn("[ShareExtra] an item for {} was dropped: it held {}", w.id(), why);
            return;
        }
        // An item's dedupeKey (its content without times) decides "same item"; it is not sent.
        com.google.gson.JsonElement key = item.remove("dedupeKey");
        String h = HexFormat.of().formatHex(sha256((key != null ? key.toString() : item.toString()).getBytes(StandardCharsets.UTF_8)));
        if (!seen().add(h)) {
            COUNTS[2]++;
            return;
        }
        List<String> p = pending(w.id());
        item.addProperty("h", h);
        String line = item.toString();
        long bytes = 0;
        for (String s : p) {
            bytes += s.length() + 1;
        }
        if (p.size() >= w.maxItems() || bytes + line.length() + 1 > Math.min(w.maxBytes(), MAX_UPLOAD)) {
            seen().remove(h);
            COUNTS[3]++;
            return;
        }
        p.add(line);
        COUNTS[0]++;
        saveSeen(h);
        savePending(w.id(), p);
        upload(w);
    }

    private static void uploadWaiting() {
        Map<String, Wishes.Wish> a = active;
        for (Wishes.Wish w : a.values()) {
            upload(w);
        }
    }

    private static long today() {
        return dayForTest != null ? dayForTest : LocalDate.now(ZoneOffset.UTC).toEpochDay();
    }

    /** At most one upload per wish per day; a failure waits an hour and is tried at the next item or join, never in a loop. */
    private static void upload(Wishes.Wish w) {
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        List<String> p = pending(w.id());
        long day = today();
        long now = System.currentTimeMillis();
        if (!cfg.isEnabled() || p.isEmpty() || cfg.uploadDay(w.id()) == day || RETRY_AT.getOrDefault(w.id(), 0L) > now) {
            return;
        }
        try {
            byte[] body = gzip(String.join("\n", p).getBytes(StandardCharsets.UTF_8));
            if (body.length > MAX_UPLOAD) {
                p.clear();
                savePending(w.id(), p);
                return;
            }
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(ModNet.url(SERVICE, base() + "/share/upload")))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/gzip")
                    // "-Token" names: the relay host's request logs redact them, so the id never sits beside an address there
                    .header("X-Install-Token", id())
                    .header("X-Wish", w.id())
                    .header("X-Mod", modVersion())
                    .header("X-Variant", BuildInfo.variant())
                    .header("X-Hash", HexFormat.of().formatHex(sha256(body)))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body));
            String ident = w.collector().equals(NameShareCollector.ID) ? null : ident();   // no name beside who saw it
            if (ident != null) {
                b.header("X-Ident-Token", ident);
            }
            int status = ModNet.send(HTTP, b.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            lastResult = "upload HTTP " + status;
            if (status == 200 || status == 201) {
                COUNTS[4]++;
                p.clear();
                savePending(w.id(), p);
                cfg.noteUpload(w.id(), day, now, true);
            } else if (status == 204 || status == 429) {
                cfg.noteUpload(w.id(), day, now, false);
            } else if (status == 400 || status == 404 || status == 413) {
                p.clear();
                savePending(w.id(), p);
                cfg.noteUpload(w.id(), day, now, false);
            } else {
                RETRY_AT.put(w.id(), now + RETRY_MS);
            }
        } catch (Exception e) {
            lastResult = "relay unreachable";
            RETRY_AT.put(w.id(), now + RETRY_MS);
        }
        cfg.save();
    }

    /** The optional name + linked Discord block, never with Streamer Mode on. */
    private static String ident() {
        if (!ShareExtraConfig.getInstance().isShareIdent() || streamer()) {
            return null;
        }
        JsonObject o = new JsonObject();
        Minecraft mc = Minecraft.getInstance();
        o.addProperty("name", mc == null ? "" : mc.getUser().getName());
        o.addProperty("discord", com.killer560.hub.discordlink.DiscordLink.discordName());
        return Base64.getEncoder().encodeToString(o.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static boolean streamer() {
        // Streamer Mode on (its hook answers false in a jar without it)
        return com.killer560.hub.gui.UiHooks.hidesCheatUi.getAsBoolean();
    }

    private static String liveToken() {
        try {
            Minecraft mc = Minecraft.getInstance();
            return mc == null ? null : mc.getUser().getAccessToken();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "Delete My Uploaded Data": asks the relay to delete this install's uploads and forgets what waits here. */
    public static CompletableFuture<Integer> requestDelete() {
        CompletableFuture<Integer> f = new CompletableFuture<>();
        lastResult = "asking the relay to delete your data...";
        EXEC.execute(() -> {
            int status = -1;
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(ModNet.url(SERVICE, base() + "/share/delete")))
                        .timeout(Duration.ofSeconds(20)).header("X-Install-Token", id())
                        .POST(HttpRequest.BodyPublishers.noBody()).build();
                status = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.discarding()).statusCode();
            } catch (Exception ignored) {
                // status stays -1
            }
            boolean ok = status >= 200 && status < 300;
            lastResult = ok ? "your uploaded data was deleted" : "delete not sent (" + (status < 0 ? "relay unreachable" : "HTTP " + status) + ")";
            if (ok) {
                for (String wish : new ArrayList<>(PENDING.keySet())) {
                    savePending(wish, new ArrayList<>());
                }
                PENDING.clear();
                ShareExtraConfig cfg = ShareExtraConfig.getInstance();
                cfg.clearUploadState();
                cfg.save();
            }
            f.complete(status);
        });
        return f;
    }

    // ---- files ----------------------------------------------------------------------------------------------------

    private static LinkedHashSet<String> seen() {
        if (seen == null) {
            seen = new LinkedHashSet<>();
            try {
                if (Files.exists(SEEN_FILE)) {
                    List<String> lines = Files.readAllLines(SEEN_FILE, StandardCharsets.US_ASCII);
                    for (String s : lines.subList(Math.max(0, lines.size() - SEEN_KEEP), lines.size())) {
                        seen.add(s.trim());
                    }
                }
            } catch (Exception ignored) {
                // an unreadable list only costs a duplicate the relay drops
            }
        }
        return seen;
    }

    private static void saveSeen(String h) {
        try {
            while (seen.size() > SEEN_KEEP) {
                seen.remove(seen.iterator().next());
            }
            Files.createDirectories(SEEN_FILE.getParent());
            Files.write(SEEN_FILE, seen);
        } catch (Exception ignored) {
            // kept in memory
        }
    }

    private static List<String> pending(String wish) {
        return PENDING.computeIfAbsent(wish, k -> {
            List<String> l = new ArrayList<>();
            try {
                Path f = PENDING_DIR.resolve(k + ".ndjson");
                if (Files.exists(f) && Files.size(f) <= MAX_UPLOAD) {
                    for (String s : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                        if (!s.isBlank()) {
                            l.add(s);
                        }
                    }
                }
            } catch (Exception ignored) {
                // starts empty
            }
            return l;
        });
    }

    private static void savePending(String wish, List<String> p) {
        try {
            Path f = PENDING_DIR.resolve(wish + ".ndjson");
            if (p.isEmpty()) {
                Files.deleteIfExists(f);
            } else {
                Files.createDirectories(PENDING_DIR);
                Files.write(f, p, StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {
            // kept in memory
        }
    }

    private static byte[] gzip(byte[] in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length / 4 + 64);
        try (GZIPOutputStream g = new GZIPOutputStream(out)) {
            g.write(in);
        }
        return out.toByteArray();
    }

    static byte[] sha256(byte[] b) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String version;

    static String modVersion() {
        if (version == null) {
            version = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("killer560smod")
                    .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("0");
        }
        return version;
    }

    // ---- the card -------------------------------------------------------------------------------------------------

    /** The card's read-only status: what is collected now and the last upload. */
    public static List<String> statusLines() {
        List<String> out = new ArrayList<>();
        if (!ShareExtraConfig.getInstance().isEnabled()) {
            out.add("Off: nothing is collected or sent.");
            return out;
        }
        Map<String, Wishes.Wish> a = active;
        if (a.isEmpty()) {
            out.add("Nothing is being collected right now.");
        } else {
            StringBuilder sb = new StringBuilder("Collecting now: ");
            int i = 0;
            for (Wishes.Wish w : a.values()) {
                sb.append(i++ > 0 ? "; " : "").append(w.note());
            }
            out.add(sb.toString());
        }
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        out.add(cfg.lastUploadMs() == 0 ? "Nothing uploaded yet." : "Last upload: "
                + DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US).format(
                Instant.ofEpochMilli(cfg.lastUploadMs()).atZone(java.time.ZoneId.systemDefault())));
        if (!lastResult.isEmpty() && lastResult.contains("delete")) {
            out.add(Character.toUpperCase(lastResult.charAt(0)) + lastResult.substring(1) + ".");
        }
        return out;
    }

    /** The card's switch: turning it on checks for wishes soon (no wait), off stops collecting at once. */
    public static void setEnabled(boolean on) {
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        cfg.setEnabled(on);
        cfg.save();
        if (on && Minecraft.getInstance() != null && Minecraft.getInstance().level != null) {
            kick(true);
        }
    }

    // ---- test hooks (testkit only) --------------------------------------------------------------------------------

    private static volatile JsonObject testItem;
    private static final ShareCollector TEST = new ShareCollector() {
        @Override
        public String id() {
            return "diagnostic:testkit";
        }

        @Override
        public void collect(Sink sink) {
            JsonObject o = testItem;
            if (o != null) {
                sink.add(o.deepCopy());
            }
        }
    };

    /** Forgets every list, wait, count and file of this feature (the switch stays) and registers the test collector. */
    public static String resetForTest() {
        return onWorker(() -> {
            list = null;
            listUntilMs = 0;
            seen = null;
            PENDING.clear();
            RETRY_AT.clear();
            dayForTest = null;
            java.util.Arrays.fill(COUNTS, 0);
            lastResult = "";
            try {
                Files.deleteIfExists(SEEN_FILE);
                Files.deleteIfExists(CACHE_FILE);
                if (Files.isDirectory(PENDING_DIR)) {
                    try (var s = Files.list(PENDING_DIR)) {
                        for (Path f : s.toList()) {
                            Files.deleteIfExists(f);
                        }
                    }
                }
            } catch (Exception ignored) {
                // best effort
            }
            ShareExtraConfig cfg = ShareExtraConfig.getInstance();
            cfg.clearUploadState();
            cfg.setLastFetchMs(0);
            cfg.save();
            register(TEST);
            id();
            recompute();
            return "ok";
        });
    }

    /** Fetches the wish list now and waits for it. Returns the active collector ids. */
    public static String fetchNowForTest() {
        return onWorker(() -> {
            fetch();
            return String.join(",", new java.util.TreeSet<>(active.keySet()));
        });
    }

    /** Offers {@code json} through the test collector and waits until the worker handled it. */
    public static String offerForTest(String json) {
        testItem = JsonParser.parseString(json).getAsJsonObject();
        offer(TEST);
        return onWorker(() -> "ok");
    }

    public static String setDayForTest(int day) {
        return onWorker(() -> {
            dayForTest = (long) day;
            uploadWaiting();
            return "ok";
        });
    }

    /** "collected=.. blocked=.. dupes=.. full=.. uploads=.. collects=.. active=.. pending=.." */
    public static String countsForTest() {
        return onWorker(() -> "collected=" + COUNTS[0] + " blocked=" + COUNTS[1] + " dupes=" + COUNTS[2] + " full=" + COUNTS[3]
                + " uploads=" + COUNTS[4] + " collects=" + COUNTS[5] + " active=" + anyActive + " pending="
                + PENDING.values().stream().mapToInt(List::size).sum());
    }

    /** The lobby read a join schedules, now, on the client thread; the names already copied are forgotten when {@code fresh}. */
    public static void readNamesForTest(boolean fresh) {
        NameShareCollector.readForTest(fresh);
    }

    /** The world-join chat notice step alone (no fetch). */
    public static void noticeForTest() {
        skipNotice();
    }

    public static boolean gateForTest() {
        return anyActive;
    }

    public static String collectorsForTest() {
        return String.join(",", new java.util.TreeSet<>(COLLECTORS.keySet()));
    }

    public static String installIdForTest() {
        return onWorker(ShareExtra::id);
    }

    /** Nanoseconds for {@code n} offers of the test collector (the hot path as a feature calls it). */
    public static long timeOffersForTest(int n) {
        long t = System.nanoTime();
        for (int i = 0; i < n; i++) {
            offer(TEST);
        }
        return System.nanoTime() - t;
    }

    /** Waits for the client-side delete, up to 25 s; returns the relay's status (-1 none). */
    public static int deleteForTest() {
        try {
            return requestDelete().get(25, TimeUnit.SECONDS);
        } catch (Exception e) {
            return -2;
        }
    }

    public static String lastResultForTest() {
        return lastResult;
    }

    private static String onWorker(java.util.concurrent.Callable<String> c) {
        CompletableFuture<String> f = new CompletableFuture<>();
        EXEC.execute(() -> {
            try {
                f.complete(c.call());
            } catch (Throwable t) {
                f.complete("error " + t);
            }
        });
        try {
            return f.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            return "timeout";
        }
    }
}
