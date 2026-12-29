package com.killer560.hub.players;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Mod-wide UUID&lt;-&gt;name resolver: anything that remembers a player keys on the UUID and shows the current IGN.
 * Lookup order: the persisted {@link PlayerNameCache}, the current lobby's tab list, then Mojang's public profile endpoints
 * (no key) on {@link #EXECUTOR}, one daemon thread, throttled to {@link #MIN_REQUEST_GAP_MS}; a name refreshes at most
 * every {@link #REFRESH_MS}. {@link #uuidFor}/{@link #nameFor} return what is known at once; {@link #resolveAsync} also
 * refreshes and calls back later on the client thread. A failed lookup never calls back: treat no callback as "unknown".
 */
public final class PlayerNames {

    private static final Logger LOGGER = ModLog.get("killer560smod-players");
    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    /** A UUID's name is refreshed at most this often. */
    private static final long REFRESH_MS = 24L * 60 * 60 * 1000L;
    /** A failed name-&gt;UUID lookup (typo, never-existed account) isn't retried for this long. */
    private static final long NAME_FAILURE_RETRY_MS = 5 * 60 * 1000L;
    /** Minimum gap between outgoing Mojang requests, well under the session-server rate limit. */
    private static final long MIN_REQUEST_GAP_MS = 600L;
    /** The local tab list is cheap to scan but still not rescanned on every single call. */
    private static final long LOCAL_SCAN_GAP_MS = 500L;

    /** Mojang's limit on one batched name lookup. */
    private static final int BULK_NAMES = 10;
    private static final long SESSION_RETRY_MS = 5000L;

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final String LOOKUP_NAME_PRIMARY = ModNet.url("minecraftservices", "https://api.minecraftservices.com/minecraft/profile/lookup/name/");
    private static final String LOOKUP_NAME_LEGACY = ModNet.url("mojang", "https://api.mojang.com/users/profiles/minecraft/");

    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-players");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            // No .executor(EXECUTOR): lookups call send() on that thread, so sharing it made every lookup time out.
            .build();
    private static final AtomicLong LAST_REQUEST_AT = new AtomicLong();
    private static final AtomicBoolean SAVE_SCHEDULED = new AtomicBoolean(false);

    private static final Set<UUID> IN_FLIGHT_UUID = ConcurrentHashMap.newKeySet();
    private static final Set<String> IN_FLIGHT_NAME = ConcurrentHashMap.newKeySet();
    private static final java.util.Map<String, Long> NAME_FAILED_AT = new ConcurrentHashMap<>();

    private static final JsonObject NO_ACCOUNT = new JsonObject();

    private static volatile long lastLocalScanAt = 0L;

    private PlayerNames() {
    }


    /** Whether {@code text} could be a Minecraft account's name. */
    public static boolean isName(String text) {
        return text != null && VALID_NAME.matcher(text).matches();
    }

    /** The UUID for {@code name} from the lobby tab list or the cache; never touches the network. */
    public static UUID uuidFor(String name) {
        if (name == null || name.isBlank()) return null;
        scanLocalTabListIfDue();
        return PlayerNameCache.getInstance().uuidOf(name.trim());
    }

    /** The last-known name for {@code id}, possibly stale; null if never seen. Never blocks. */
    public static String nameFor(UUID id) {
        if (id == null) return null;
        scanLocalTabListIfDue();
        return PlayerNameCache.getInstance().nameOf(id);
    }

    /** Feeds a known UUID/name pair into the shared cache, no network call. Safe from any thread. */
    public static void noteKnown(UUID id, String name) {
        if (id == null || name == null || name.isBlank() || id.version() == 2) {
            // version 2 = Hypixel's fake tab-list/NPC entries: never worth caching.
            return;
        }
        PlayerNameCache cache = PlayerNameCache.getInstance();
        cache.put(id, name, System.currentTimeMillis());
        if (cache.isDirty()) {
            scheduleSave();
        }
    }

    private static void scanLocalTabListIfDue() {
        long now = System.currentTimeMillis();
        if (now - lastLocalScanAt < LOCAL_SCAN_GAP_MS) return;
        lastLocalScanAt = now;
        try {
            Minecraft client = Minecraft.getInstance();
            var connection = client == null ? null : client.getConnection();
            if (connection != null) {
                for (PlayerInfo info : connection.getListedOnlinePlayers()) {
                    GameProfile profile = info.getProfile();
                    if (profile != null) {
                        noteKnown(profile.id(), profile.name());
                    }
                }
            }
            if (client != null && client.player != null) {
                GameProfile self = client.player.getGameProfile();
                noteKnown(self.id(), self.name());
            }
        } catch (Exception ignored) {
            // no world / connection not ready yet
        }
    }

    private static void scheduleSave() {
        if (SAVE_SCHEDULED.compareAndSet(false, true)) {
            // Debounced: one disk write per scan, not one per player.
            EXECUTOR.schedule(() -> {
                SAVE_SCHEDULED.set(false);
                PlayerNameCache.getInstance().save();
            }, 2, TimeUnit.SECONDS);
        }
    }


    /** Resolves {@code name} to a UUID: calls back at once with what is known, then again from a background lookup if nothing was. */
    public static void resolveAsync(String name, Consumer<UUID> onResolved) {
        if (name == null || onResolved == null) return;
        String clean = name.trim();
        UUID known = uuidFor(clean);
        onResolved.accept(known);
        if (known != null || !isName(clean)) return;
        String key = clean.toLowerCase(Locale.ROOT);
        Long failedAt = NAME_FAILED_AT.get(key);
        if (failedAt != null && System.currentTimeMillis() - failedAt < NAME_FAILURE_RETRY_MS) return;
        if (!IN_FLIGHT_NAME.add(key)) return;
        EXECUTOR.execute(() -> {
            try {
                UUID resolved = fetchUuidForName(clean);
                if (resolved != null) {
                    noteKnown(resolved, clean);
                    runOnClientThread(() -> onResolved.accept(resolved));
                } else {
                    long failNow = System.currentTimeMillis();
                    if (NAME_FAILED_AT.size() > 512) {
                        NAME_FAILED_AT.values().removeIf(t -> failNow - t >= NAME_FAILURE_RETRY_MS);
                    }
                    NAME_FAILED_AT.put(key, failNow);
                }
            } finally {
                IN_FLIGHT_NAME.remove(key);
            }
        });
    }

    /** Resolves the current name for {@code id}: calls back at once with the last-known name, then again if a refresh (only when missing or over a day old) changed it. */
    public static void resolveAsync(UUID id, Consumer<String> onResolved) {
        if (id == null || onResolved == null) return;
        String known = nameFor(id);
        onResolved.accept(known);
        long updatedAt = PlayerNameCache.getInstance().updatedAtOf(id);
        if (System.currentTimeMillis() - updatedAt < REFRESH_MS) return;
        if (!IN_FLIGHT_UUID.add(id)) return;
        EXECUTOR.execute(() -> {
            try {
                String resolved = fetchNameForUuid(id);
                if (resolved != null) {
                    noteKnown(id, resolved);
                    if (!resolved.equals(known)) {
                        runOnClientThread(() -> onResolved.accept(resolved));
                    }
                }
                // A failed refresh leaves the timestamp unchanged, so the next call retries (already throttled above).
            } finally {
                IN_FLIGHT_UUID.remove(id);
            }
        });
    }

    private static void runOnClientThread(Runnable task) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.isSameThread()) {
            task.run();
        } else {
            client.execute(task);
        }
    }


    private static void throttle() {
        long wait;
        while ((wait = LAST_REQUEST_AT.get() + MIN_REQUEST_GAP_MS - System.currentTimeMillis()) > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        LAST_REQUEST_AT.set(System.currentTimeMillis());
    }

    private static UUID fetchUuidForName(String name) {
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8);
        UUID id = fetchUuidFrom(LOOKUP_NAME_PRIMARY + encoded);
        if (id == null) {
            id = fetchUuidFrom(LOOKUP_NAME_LEGACY + encoded);
        }
        return id;
    }

    private static UUID fetchUuidFrom(String url) {
        try {
            if (!com.killer560.hub.util.MojangBudget.mayCallSessionServer()) return null;
            throttle();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Killer560sMod-PlayerNames/1.0")
                    .GET().build();
            HttpResponse<String> resp = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 429) {
                com.killer560.hub.util.MojangBudget.note429(0);
                return null;
            }
            if (resp.statusCode() == 404) {
                return null; // no such account - not an error worth logging
            }
            if (resp.statusCode() / 100 != 2) {
                LOGGER.info("[PlayerNames] name lookup failed: HTTP {} ({})", resp.statusCode(), url);
                return null;
            }
            JsonObject body = JsonParser.parseString(resp.body()).getAsJsonObject();
            String rawId = ConfigJson.getString(body, "id", null);
            return rawId == null ? null : dashUuid(rawId);
        } catch (Exception e) {
            LOGGER.info("[PlayerNames] name lookup error: {}", e.toString());
            return null;
        }
    }

    private static String fetchNameForUuid(UUID id) {
        JsonObject profile = fetchProfile(id);
        String name = profile == null || profile == NO_ACCOUNT ? null : ConfigJson.getString(profile, "name", null);
        return name == null || name.isBlank() ? null : name;
    }

    /** Mojang's session profile for {@code id}: {@link #NO_ACCOUNT} when none exists, null when it gave no usable answer. */
    private static JsonObject fetchProfile(UUID id) {
        try {
            if (!com.killer560.hub.util.MojangBudget.mayCallSessionServer()) return null;
            throttle();
            String url = ModNet.url("mojang", "https://sessionserver.mojang.com/session/minecraft/profile/");
            HttpRequest req = HttpRequest.newBuilder(URI.create(url + id.toString().replace("-", "")))
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Killer560sMod-PlayerNames/1.0")
                    .GET().build();
            HttpResponse<String> resp = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.ofString());
            int code = resp.statusCode();
            if (code == 429) {
                note429(resp);
                return null;
            }
            if (code == 204 || code == 404) return NO_ACCOUNT;
            if (code / 100 != 2) {
                LOGGER.info("[PlayerNames] name refresh failed: HTTP {} ({})", code, id);
                return null;
            }
            return JsonParser.parseString(resp.body()).getAsJsonObject();
        } catch (Exception e) {
            LOGGER.info("[PlayerNames] name refresh error: {}", e.toString());
            return null;
        }
    }

    private record Ask(UUID id, String name, Consumer<Boolean> done) {
    }

    /** Waiting for the batched name lookup, and the misses waiting for the session server. Both guarded by UNCHECKED. */
    private static final ArrayDeque<Ask> UNCHECKED = new ArrayDeque<>();
    private static final ArrayDeque<Ask> UNCONFIRMED = new ArrayDeque<>();
    private static boolean draining;
    private static int lobby;
    private static long sessionRetryAt;

    /**
     * Whether {@code shown} is the name of the real Mojang account behind {@code id}: true when it is, false when no such
     * account exists or it has another name. Queued: names are confirmed ten to a request, and only one that does not
     * belong to {@code id} asks the session server about the UUID. A rate limit or a failure is retried, not dropped;
     * only {@link #cancelChecks} forgets a question. Calls back on the client thread.
     */
    public static void checkAccountAsync(UUID id, String shown, Consumer<Boolean> done) {
        synchronized (UNCHECKED) {
            UNCHECKED.add(new Ask(id, shown, done));
            if (draining) return;
            draining = true;
        }
        EXECUTOR.execute(PlayerNames::drainChecks);
    }

    /** Forgets every queued account check (a new lobby: the players asked about are gone). */
    public static void cancelChecks() {
        synchronized (UNCHECKED) {
            lobby++;
            UNCHECKED.clear();
            UNCONFIRMED.clear();
        }
    }

    private static void drainChecks() {
        List<Ask> batch = new ArrayList<>();
        Ask one = null;
        int asked;
        synchronized (UNCHECKED) {
            asked = lobby;
            if (com.killer560.hub.util.MojangBudget.backoffMs() == 0) {
                while (batch.size() < BULK_NAMES && !UNCHECKED.isEmpty()) batch.add(UNCHECKED.poll());
            }
            if (batch.isEmpty() && com.killer560.hub.util.MojangBudget.mayCallSessionServer()
                    && System.currentTimeMillis() >= sessionRetryAt) {
                one = UNCONFIRMED.poll();
            }
        }
        try {
            if (!batch.isEmpty()) {
                java.util.Map<String, UUID> ids = fetchUuidsForNames(batch);
                List<Ask> misses = new ArrayList<>();
                for (Ask a : batch) {
                    if (ids != null && a.id().equals(ids.get(a.name().toLowerCase(Locale.ROOT)))) deliver(a, true);
                    else misses.add(a);
                }
                synchronized (UNCHECKED) {
                    // Rate limited: ask again later. Any other failure: the session server can still answer each one.
                    if (asked == lobby) (com.killer560.hub.util.MojangBudget.backoffMs() > 0 ? UNCHECKED : UNCONFIRMED).addAll(misses);
                }
            } else if (one != null) {
                JsonObject profile = fetchProfile(one.id());
                if (profile != null) {
                    deliver(one, profile != NO_ACCOUNT && one.name().equalsIgnoreCase(ConfigJson.getString(profile, "name", "")));
                } else {
                    sessionRetryAt = System.currentTimeMillis() + SESSION_RETRY_MS;
                    synchronized (UNCHECKED) {
                        if (asked == lobby) UNCONFIRMED.add(one);
                    }
                }
            }
        } finally {
            synchronized (UNCHECKED) {
                draining = !UNCHECKED.isEmpty() || !UNCONFIRMED.isEmpty();
                // Idle poll while waiting on a rate limit; the throttle spaces the real requests.
                if (draining) EXECUTOR.schedule(PlayerNames::drainChecks, batch.isEmpty() && one == null ? 500 : 10, TimeUnit.MILLISECONDS);
            }
        }
    }

    private static void deliver(Ask a, boolean real) {
        runOnClientThread(() -> a.done().accept(real));
    }

    /** Lowercase name to UUID for those of the batch that are accounts, or null when Mojang gave no usable answer. */
    private static java.util.Map<String, UUID> fetchUuidsForNames(List<Ask> batch) {
        try {
            throttle();
            JsonArray names = new JsonArray();
            batch.forEach(a -> names.add(a.name()));
            String url = ModNet.url("minecraftservices", "https://api.minecraftservices.com/minecraft/profile/lookup/bulk/byname");
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Killer560sMod-PlayerNames/1.0")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(names.toString())).build();
            HttpResponse<String> resp = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 429) {
                note429(resp);
                return null;
            }
            if (resp.statusCode() / 100 != 2) {
                LOGGER.info("[PlayerNames] bulk name lookup failed: HTTP {}", resp.statusCode());
                return null;
            }
            java.util.Map<String, UUID> out = new java.util.HashMap<>();
            for (var e : JsonParser.parseString(resp.body()).getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                UUID id = dashUuid(ConfigJson.getString(o, "id", ""));
                if (id != null) out.put(ConfigJson.getString(o, "name", "").toLowerCase(Locale.ROOT), id);
            }
            return out;
        } catch (Exception e) {
            LOGGER.info("[PlayerNames] bulk name lookup error: {}", e.toString());
            return null;
        }
    }

    private static void note429(HttpResponse<?> resp) {
        long seconds = resp.headers().firstValue("Retry-After").map(v -> {
            try {
                return Long.parseLong(v.trim());
            } catch (NumberFormatException e) {
                return 0L;
            }
        }).orElse(0L);
        com.killer560.hub.util.MojangBudget.note429(seconds * 1000L);
    }

    /** Runs {@code task} on the lookup thread (file work of features that cache what they looked up). */
    public static void background(Runnable task) {
        EXECUTOR.execute(task);
    }

    /** The base64 "textures" property of {@code name}'s account (null when unknown), looked up through the UUID cache and Mojang. */
    public static void texturesAsync(String name, Consumer<String> done) {
        resolveAsync(name, id -> {
            if (id == null) return;
            EXECUTOR.execute(() -> {
                JsonObject profile = fetchProfile(id);
                JsonArray props = profile == null || profile == NO_ACCOUNT || !profile.has("properties") ? null : profile.getAsJsonArray("properties");
                if (props == null) return;
                for (var e : props) {
                    JsonObject prop = e.getAsJsonObject();
                    if ("textures".equals(ConfigJson.getString(prop, "name", ""))) {
                        String value = ConfigJson.getString(prop, "value", null);
                        if (value != null) runOnClientThread(() -> done.accept(value));
                        return;
                    }
                }
            });
        });
    }

    /** Mojang's lookup responses give the UUID with no dashes. */
    private static UUID dashUuid(String raw) {
        String clean = raw.replace("-", "");
        if (clean.length() != 32) return null;
        String dashed = clean.substring(0, 8) + "-" + clean.substring(8, 12) + "-" + clean.substring(12, 16) + "-"
                + clean.substring(16, 20) + "-" + clean.substring(20, 32);
        try {
            return UUID.fromString(dashed);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
