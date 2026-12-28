package com.killer560.hub.supporters;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.relay.RelayRetry;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Fetches the public {@code GET /supporters} off the client thread: once at start, then every {@link #REFRESH_MS}, naming
 * the version it has, so an unchanged list is an empty answer.
 * A failed fetch is logged and the caller ({@link SupportersFeature}) keeps its last list.
 */
final class SupportersFetcher {

    private static final Logger LOGGER = ModLog.get("killer560smod-supporters");
    private static final long REFRESH_MS = 30 * 60_000L;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-supporters");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            // No .executor(EXECUTOR): fetchOnce blocks its only thread in send(), so the connect could never finish.
            .build();
    /** Bounds on what the relay may hand back: a real list is a few hundred short rows. */
    private static final int MAX_BODY_CHARS = 4_000_000;
    private static final int MAX_ENTRIES = 20_000;

    private SupportersFetcher() {
    }

    /** EXECUTOR only: the version held (-1 for none) and the fetches failed in a row. */
    private static int held = -1, failures;

    /**
     * {@code onFetched} runs on {@link #EXECUTOR} (never the client thread), only on a successful fetch, with a null list
     * when it is still the one held. {@code version} is the cached list's, -1 for none.
     */
    static void start(int version, BiConsumer<Integer, List<SupporterEntry>> onFetched) {
        held = version;
        EXECUTOR.execute(() -> runAndReschedule(onFetched));
    }

    /** One extra fetch outside the schedule ({@link SupportersFeature#refreshNow()}); the recurring one is untouched. */
    static void fetchNow(BiConsumer<Integer, List<SupporterEntry>> onFetched) { EXECUTOR.execute(() -> fetchOnce(onFetched, true)); }

    private static void runAndReschedule(BiConsumer<Integer, List<SupporterEntry>> onFetched) {
        failures = fetchOnce(onFetched, false) ? 0 : failures + 1;
        EXECUTOR.schedule(() -> runAndReschedule(onFetched), failures == 0 ? REFRESH_MS : RelayRetry.delayMs(failures + 1, REFRESH_MS), TimeUnit.MILLISECONDS);
    }

    /** {@code whole}: the list as it is this moment; otherwise the relay may answer with one a minute old, or "unchanged". */
    private static boolean fetchOnce(BiConsumer<Integer, List<SupporterEntry>> onFetched, boolean whole) {
        try {
            String base = RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL);
            HttpRequest req = HttpRequest.newBuilder(URI.create(ModNet.url("supporters-relay", base + "/supporters" + (whole ? "" : "?v=" + held))))
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Killer560sMod-Supporters/1.0")
                    .GET().build();
            HttpResponse<String> resp = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 304) {
                onFetched.accept(held, null);
                return true;
            }
            if (resp.statusCode() / 100 != 2) {
                LOGGER.info("[Supporters] Fetch failed: HTTP {}", resp.statusCode());
                return false;
            }
            if (resp.body().length() > MAX_BODY_CHARS) {
                LOGGER.info("[Supporters] Fetch ignored: response too large ({} chars)", resp.body().length());
                return false;
            }
            JsonObject body = JsonParser.parseString(resp.body()).getAsJsonObject();
            int version = body.has("version") ? body.get("version").getAsInt() : -1;
            List<SupporterEntry> entries = parseSupporters(body.get("supporters"));
            onFetched.accept(version, entries);
            held = version;
            return true;
        } catch (Exception e) {
            LOGGER.info("[Supporters] Fetch error: {}", e.toString());
            return false;
        }
    }

    private static List<SupporterEntry> parseSupporters(JsonElement el) {
        List<SupporterEntry> out = new ArrayList<>();
        if (el == null || !el.isJsonArray()) return out;
        for (JsonElement entryEl : el.getAsJsonArray()) {
            if (out.size() >= MAX_ENTRIES) break;
            try {
                if (entryEl == null || !entryEl.isJsonObject()) continue;
                JsonObject o = entryEl.getAsJsonObject();
                UUID uuid = UUID.fromString(o.get("uuid").getAsString());
                String name = o.has("name") && !o.get("name").isJsonNull() ? o.get("name").getAsString() : "";
                float scale = o.has("scale") && !o.get("scale").isJsonNull() ? o.get("scale").getAsFloat() : 1.0f;
                out.add(new SupporterEntry(uuid, name, scale, SupporterEntry.colorsFrom(o.get("colors")),
                        SupporterEntry.animationFrom(o.get("animation")),
                        com.killer560.hub.trail.TrailSpec.fromJson(o.get("trail")),
                        SupporterEntry.mobFrom(o.get("mob"))));
            } catch (Exception badEntry) {
                // one bad entry must not drop the rest
            }
        }
        return out;
    }
}
