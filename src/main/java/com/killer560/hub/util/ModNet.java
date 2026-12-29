package com.killer560.hub.util;

import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLConnection;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;

/**
 * The one place every external service's address is resolved, so a test harness can point the mod at local
 * fakes or cut it off from the internet. With none of the properties below set, {@link #url} returns its
 * default argument unchanged and the send helpers cap how long an answer can be.
 *
 * <p>And the one place answers are packed: every request asks for gzip and the caller's body handler gets the unpacked
 * bytes. The answer's own headers ({@code Content-Length}) still describe what was sent. A caller that sets
 * {@code Accept-Encoding} itself gets the bytes as sent: a download of a file that is packed already sets {@code identity}.
 *
 * <h2>Properties</h2>
 * <ul>
 *   <li>{@code -Dkiller560.net.<service>=http://127.0.0.1:PORT} replaces the scheme and host (and port) of every
 *       URL that service uses, keeping the path and query. A path on the override is prepended, so
 *       {@code http://127.0.0.1:8080/hypixel} turns {@code https://api.hypixel.net/v2/skyblock/bazaar} into
 *       {@code http://127.0.0.1:8080/hypixel/v2/skyblock/bazaar}. A {@code ws://}/{@code wss://} default given an
 *       {@code http://} override (or the reverse) keeps its own socket-ness: {@code http} becomes {@code ws}.</li>
 *   <li>{@code -Dkiller560.net.offline=true} makes every call through {@link #send}, {@link #sendAsync},
 *       {@link #open} and {@link #webSocket} fail at once with a {@link ConnectException}, the same error a dead
 *       network gives, so each caller's existing failure path runs. A URL that was redirected by a service
 *       override is still allowed through, so a harness can run offline with only its own fakes reachable.</li>
 * </ul>
 *
 * <h2>Service keys</h2>
 * <ul>
 *   <li>{@code hypixel} - api.hypixel.net: auctions, bazaar, items, collections, skills, election, profiles,
 *       museum, garden, player</li>
 *   <li>{@code noamm} - api.noamm.org: the room database version/download (public data, no auth)</li>
 *   <li>{@code odin-ws} - ws.odtheking.com: the Odin bridge socket</li>
 *   <li>{@code devonian-ws} - wss.docilelm.top: the Devonian bridge socket</li>
 *   <li>{@code pv-backend} - skyblock-pv.thatgravyboat.tech: the Profile Viewer's keyless backend,
 *       also the Party Finder Overlay's member stats</li>
 *   <li>{@code mojang} - api.mojang.com and sessionserver.mojang.com: name and profile lookups</li>
 *   <li>{@code minecraftservices} - api.minecraftservices.com: name lookups, account login and profile</li>
 *   <li>{@code microsoft} - login.microsoftonline.com: the account switcher's token step</li>
 *   <li>{@code xboxlive} - user.auth.xboxlive.com and xsts.auth.xboxlive.com: the account switcher's Xbox steps</li>
 *   <li>{@code github-raw} - raw.githubusercontent.com: NEU/meowdding repo files, SkyHanni graph</li>
 *   <li>{@code community-routes} - raw.githubusercontent.com: the premade secret route file (Community Routes)</li>
 *   <li>{@code jsdelivr} - cdn.jsdelivr.net: SkyHanni graph fallback</li>
 *   <li>{@code coflnet} - sky.coflnet.com: lowest-BIN prices</li>
 *   <li>{@code hysky} - hysky.de: Skyblocker's public lowest-BIN and average-BIN lists (Price Tooltip; read on
 *       every fetch, so a harness may set it at run time)</li>
 *   <li>{@code github-api} - api.github.com: the update check and Auto Update's release lookup</li>
 *   <li>{@code github-download} - github.com: Auto Update's release downloads (also the only prefix it accepts)</li>
 *   <li>{@code theme-assets} - github.com: the main menu's theme pictures and music, release assets ({@code mainmenu/ThemeAssets})</li>
 *   <li>{@code relay} - the relay worker (and the Supporters endpoints on it); overrides the configured base</li>
 *   <li>{@code pf-relay} - the relay's {@code /pf/stats} only (Party Finder stats cache), applied on top of
 *       {@code relay}, so a harness can fake it without touching Mod Chat or Supporters</li>
 *   <li>{@code lfg-relay} - the relay's {@code /lfg/*} only (Custom Party Finder), applied on top of {@code relay} and
 *       read on every call</li>
 *   <li>{@code banreport-relay} - the relay's {@code /ban-report} only (Auto Report Bans), applied on top of {@code relay}
 *       and read on every call</li>
 *   <li>{@code crashreport-relay} - the relay's {@code /crash-report} only (Auto Crash Reports), applied on top of
 *       {@code relay} and read on every call</li>
 *   <li>{@code discordlink-relay} - the relay's {@code /discord-link/*} only (Discord Link), applied on top of
 *       {@code relay} and read on every call</li>
 *   <li>{@code shareextra-relay} - the relay's {@code /share/*} only (Share Extra Data), read on every call</li>
 *   <li>{@code sharesite-relay} - the relay's {@code /site/stats} only (Share To Website), applied on top of
 *       {@code relay} and read on every call</li>
 *   <li>{@code supporters-relay} - the relay's public {@code /supporters} list only, read on every call</li>
 *   <li>{@code presence-relay} - the relay's {@code /presence} only (Online Count), applied on top of
 *       {@code relay} and read on every call</li>
 *   <li>{@code lrclib} - lrclib.net: Spotify lyrics</li>
 *   <li>{@code kugou} - lyrics.kugou.com and mobiles.kugou.com: word-timed lyrics</li>
 *   <li>{@code youtube} - www.youtube.com: Video Captions' search, caption list and caption file (read on every
 *       lookup, so a harness may set it at run time)</li>
 *   <li>{@code google-translate} - translate.googleapis.com</li>
 *   <li>{@code mymemory} - api.mymemory.translated.net: the translate fallback</li>
 *   <li>{@code vosk} - alphacephei.com: the speech model download</li>
 *   <li>{@code maven-central} - repo1.maven.org: the Vosk speech engine jar, fetched on first use of Voice To Text, and the WebRTC library, fetched when a paired phone first connects to the Phone App</li>
 * </ul>
 *
 * <h2>Never contacted</h2>
 * NoammAddons' party socket ({@code ws.noamm.org}) and its sign-in endpoint ({@code api.noamm.org/hypixel/auth})
 * are never contacted: every helper here refuses them ({@link #forbidden}), offline or not.
 *
 * <h2>Test hook</h2>
 * {@link #attemptsForTest()} lists the last {@value #ATTEMPT_LOG} targets any helper was asked to reach (scheme, host
 * and path only, no query string), recorded before the network or any refusal. Memory only, never logged.
 *
 * <p>Not covered, deliberately: the Shorts player's DevTools client talks to 127.0.0.1 (a browser this mod
 * launched), Discord RPC is a local pipe, and the Proxy Client carries the game connection itself.
 */
public final class ModNet {

    private static final Logger LOGGER = ModLog.get("killer560smod-net");

    /** Prefix of every per-service override property. */
    public static final String PROPERTY_PREFIX = "killer560.net.";
    public static final String OFFLINE_PROPERTY = "killer560.net.offline";

    private ModNet() {
    }

    static final int ATTEMPT_LOG = 512;
    private static final java.util.ArrayDeque<String> ATTEMPTS = new java.util.ArrayDeque<>();
    private static final java.util.concurrent.atomic.AtomicInteger FORBIDDEN_REFUSALS =
            new java.util.concurrent.atomic.AtomicInteger();

    /** Test hook: the last {@value #ATTEMPT_LOG} targets asked for, oldest first ("wss://host/path"). */
    public static java.util.List<String> attemptsForTest() {
        synchronized (ATTEMPTS) {
            return java.util.List.copyOf(ATTEMPTS);
        }
    }

    /** Records a non-HTTP Mojang call (the session join) in the same log, e.g. "session-join://mojang". */
    public static void noteSessionJoin(String who) {
        synchronized (ATTEMPTS) {
            if (ATTEMPTS.size() >= ATTEMPT_LOG) ATTEMPTS.removeFirst();
            ATTEMPTS.addLast("session-join://" + who);
        }
    }

    public static void clearAttemptsForTest() {
        synchronized (ATTEMPTS) {
            ATTEMPTS.clear();
        }
    }

    /** Test hook: how many calls {@link #forbidden} has refused since start-up. */
    public static int forbiddenRefusalsForTest() { return FORBIDDEN_REFUSALS.get(); }

    private static void record(URI target) {
        String scheme = target.getScheme() == null ? "" : target.getScheme().toLowerCase(Locale.ROOT);
        String host = target.getHost() == null ? "" : target.getHost().toLowerCase(Locale.ROOT);
        String port = target.getPort() < 0 ? "" : ":" + target.getPort();
        String path = target.getRawPath() == null ? "" : target.getRawPath();
        synchronized (ATTEMPTS) {
            if (ATTEMPTS.size() >= ATTEMPT_LOG) ATTEMPTS.removeFirst();
            ATTEMPTS.addLast(scheme + "://" + host + port + path);
        }
    }

    /**
     * True for NoammAddons' party socket host and its sign-in endpoint, which this mod must never contact
     * (see the class javadoc). Matched on the real host, so it holds whatever code builds the URL.
     */
    public static boolean forbidden(URI target) {
        String host = target.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.equals("ws.noamm.org") || host.endsWith(".ws.noamm.org")) return true;
        if (host.equals("api.noamm.org")) {
            String path = target.getPath() == null ? "" : target.getPath().toLowerCase(Locale.ROOT);
            while (path.startsWith("//")) path = path.substring(1);
            return path.startsWith("/hypixel/");
        }
        return false;
    }

    private static ConnectException forbiddenError(URI target) {
        FORBIDDEN_REFUSALS.incrementAndGet();
        LOGGER.warn("[Net] refused {}://{}: NoammAddons' socket and sign-in are never contacted",
                target.getScheme(), target.getHost());
        return new ConnectException("refused: " + target.getHost() + " is never contacted by this mod");
    }

    /** True when {@code -Dkiller560.net.offline=true}. Read on every call, so a harness can flip it mid-run. */
    public static boolean offline() { return Boolean.getBoolean(OFFLINE_PROPERTY); }

    /** The override for {@code service}, without a trailing slash, or {@code null} when none is set. */
    public static String override(String service) {
        String v = System.getProperty(PROPERTY_PREFIX + service);
        if (v == null || v.isBlank()) return null;
        v = v.trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v;
    }

    /**
     * {@code defaultUrl} with its origin replaced by the {@code service} override, or {@code defaultUrl} itself
     * (the same string instance) when no override is set.
     */
    public static String url(String service, String defaultUrl) {
        String base = override(service);
        if (base == null) return defaultUrl;
        int schemeEnd = defaultUrl.indexOf("://");
        if (schemeEnd < 0) return defaultUrl;
        int pathStart = defaultUrl.indexOf('/', schemeEnd + 3);
        String rest = pathStart < 0 ? "" : defaultUrl.substring(pathStart);
        String defScheme = defaultUrl.substring(0, schemeEnd).toLowerCase(Locale.ROOT);
        boolean wantSocket = defScheme.startsWith("ws");
        String lower = base.toLowerCase(Locale.ROOT);
        if (wantSocket && lower.startsWith("http")) base = "ws" + base.substring(4);
        else if (!wantSocket && lower.startsWith("ws")) base = "http" + base.substring(2);
        return base + rest;
    }

    /** {@link #url} as a {@link URI}. */
    public static URI uri(String service, String defaultUrl) { return URI.create(url(service, defaultUrl)); }

    private static boolean blocked(URI target) {
        if (!offline()) return false;
        String s = target.toString().toLowerCase(Locale.ROOT);
        for (String key : System.getProperties().stringPropertyNames()) {
            if (!key.startsWith(PROPERTY_PREFIX) || key.equals(OFFLINE_PROPERTY)) continue;
            String base = override(key.substring(PROPERTY_PREFIX.length()));
            if (base == null) continue;
            String origin = origin(base);
            // Compare host and port only: url() may have swapped http for ws.
            String hostPart = origin.substring(origin.indexOf("://") + 3);
            String targetHost = origin(s);
            targetHost = targetHost.substring(targetHost.indexOf("://") + 3);
            if (hostPart.equals(targetHost)) return false;
        }
        return true;
    }

    private static String origin(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        int schemeEnd = lower.indexOf("://");
        if (schemeEnd < 0) return "://" + lower;
        int end = lower.length();
        for (int i = schemeEnd + 3; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '/' || c == '?' || c == '#') { end = i; break; }
        }
        return lower.substring(0, end);
    }

    private static ConnectException offlineError(URI target) {
        LOGGER.info("[TestHook] offline: refused {}", target);
        return new ConnectException("killer560.net.offline is set; refused " + target);
    }

    /** Far above any answer the mod asks for: a host that never ends its body fails here instead of filling the memory. */
    private static final long MAX_BODY_BYTES = 64L << 20;

    /** The caller chose the encoding itself, so it gets the bytes as they were sent. */
    private static boolean asSent(HttpRequest request) {
        return request.headers().firstValue("Accept-Encoding").isPresent();
    }

    private static HttpRequest askingGzip(HttpRequest request) {
        return asSent(request) ? request
                : HttpRequest.newBuilder(request, (name, value) -> true).header("Accept-Encoding", "gzip").build();
    }

    /** {@code handler} gets at most {@link #MAX_BODY_BYTES}, unpacked when the answer is packed. */
    private static <T> HttpResponse.BodyHandler<T> limited(HttpResponse.BodyHandler<T> handler, boolean asSent) {
        return info -> !asSent && "gzip".equalsIgnoreCase(info.headers().firstValue("Content-Encoding").orElse(""))
                ? new GunzipBody<>(handler.apply(info), MAX_BODY_BYTES)
                : HttpResponse.BodySubscribers.limiting(handler.apply(info), MAX_BODY_BYTES);
    }

    /** {@link HttpClient#send}, refused with a {@link ConnectException} when offline. */
    public static <T> HttpResponse<T> send(HttpClient client, HttpRequest request,
                                           HttpResponse.BodyHandler<T> handler) throws IOException, InterruptedException {
        record(request.uri());
        if (forbidden(request.uri())) throw forbiddenError(request.uri());
        if (blocked(request.uri())) throw offlineError(request.uri());
        return client.send(askingGzip(request), limited(handler, asSent(request)));
    }

    /** {@link HttpClient#sendAsync}, completed exceptionally with a {@link ConnectException} when offline. */
    public static <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpClient client, HttpRequest request,
                                                                   HttpResponse.BodyHandler<T> handler) {
        record(request.uri());
        if (forbidden(request.uri())) return CompletableFuture.failedFuture(forbiddenError(request.uri()));
        if (blocked(request.uri())) return CompletableFuture.failedFuture(offlineError(request.uri()));
        return client.sendAsync(askingGzip(request), limited(handler, asSent(request)));
    }

    /** {@code URI.create(url).toURL().openConnection()}, refused with a {@link ConnectException} when offline. */
    public static URLConnection open(String url) throws IOException {
        URI target = URI.create(url);
        record(target);
        if (forbidden(target)) throw forbiddenError(target);
        if (blocked(target)) throw offlineError(target);
        return target.toURL().openConnection();
    }

    /** The body of a text file read through {@link #open}, sent as gzip where the server can. Its timeouts must be set
     *  already, and the caller bounds what it reads. */
    public static InputStream text(URLConnection connection) throws IOException {
        connection.setRequestProperty("Accept-Encoding", "gzip");
        InputStream in = connection.getInputStream();
        if (!"gzip".equalsIgnoreCase(connection.getContentEncoding())) return in;
        try {
            return new GZIPInputStream(in, 1 << 14);
        } catch (IOException e) {
            in.close();
            throw e;
        }
    }

    /** {@link WebSocket.Builder#buildAsync}, completed exceptionally with a {@link ConnectException} when offline. */
    public static CompletableFuture<WebSocket> webSocket(WebSocket.Builder builder, URI target, WebSocket.Listener listener) {
        record(target);
        if (forbidden(target)) return CompletableFuture.failedFuture(forbiddenError(target));
        if (blocked(target)) return CompletableFuture.failedFuture(offlineError(target));
        return builder.buildAsync(target, listener);
    }
}
