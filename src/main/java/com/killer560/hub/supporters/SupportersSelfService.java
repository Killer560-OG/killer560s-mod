package com.killer560.hub.supporters;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.relay.RelayAuth;
import com.killer560.hub.relay.RelayEndpoint;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * {@code GET}/{@code POST}/{@code DELETE /supporters/me}, authenticated by {@link RelayAuth#authenticate} as Mod Chat is.
 * <p>
 * Own {@link HttpClient} and daemon pool, and only {@code sendAsync}: a blocking send on the client's own executor
 * thread deadlocks (it has hit this codebase twice).
 * <p>
 * Every method returns a future that never completes exceptionally; a failure is a result with {@code ok=false}
 * and a short reason. Nothing runs on the render thread.
 */
public final class SupportersSelfService {

    private static final Logger LOGGER = ModLog.get("killer560smod-supporters");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final long TOKEN_REUSE_MARGIN_MS = 5 * 60_000L;

    private static final ExecutorService IO = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "killer560smod-supporters-me");
        thread.setDaemon(true);
        return thread;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .executor(IO)
            .build();

    // Plain volatiles: a redundant re-auth in a race is harmless.
    private static volatile RelayAuth.Token cachedToken;
    private static volatile String cachedTokenBaseUrl = "";

    private SupportersSelfService() {
    }

    /** {@code name} is {@code null} when whitelisted with no custom name. */
    public record MeResult(boolean ok, boolean whitelisted, String name, double scale, String error) {
        static MeResult failure(String error) { return new MeResult(false, false, null, 1.0, error); }
    }

    /** {@code httpStatus} is {@code -1} when no HTTP response came (network/auth failure). */
    public record SaveResult(boolean ok, String name, double scale, String error, int httpStatus) {
        static SaveResult failure(String error, int httpStatus) { return new SaveResult(false, null, 1.0, error, httpStatus); }
    }

    public static CompletableFuture<MeResult> fetchMe() {
        String base = RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL);
        if (!RelayEndpoint.isUsable(base)) return CompletableFuture.completedFuture(MeResult.failure("relay unavailable"));
        return token(base)
                .thenCompose(t -> ModNet.sendAsync(HTTP,
                        HttpRequest.newBuilder(URI.create(base + "/supporters/me"))
                                .timeout(REQUEST_TIMEOUT)
                                .header("Authorization", "Bearer " + t.value())
                                .GET().build(),
                        HttpResponse.BodyHandlers.ofString()))
                .thenApply(SupportersSelfService::parseMe)
                .exceptionally(e -> MeResult.failure(reason(e)));
    }

    /** {@code colors}: one 0xRRGGBB per visible letter, or null. {@code animation}: only alongside {@code colors}. An empty
     *  {@code rawName} is accepted only beside a {@code trail} or {@code mob}. */
    public static CompletableFuture<SaveResult> save(String rawName, double scale, int[] colors,
                                                     com.killer560.hub.namechanger.NameAnimation.Spec animation,
                                                     com.killer560.hub.trail.TrailSpec trail, String mob) {
        String json = body(rawName, scale, colors, animation, trail, mob);
        lastAttempt = "POST " + json;
        attempts++;
        return request("POST", HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
    }

    static String body(String rawName, double scale, int[] colors,
                       com.killer560.hub.namechanger.NameAnimation.Spec animation,
                       com.killer560.hub.trail.TrailSpec trail, String mob) {
        JsonObject body = new JsonObject();
        body.addProperty("name", rawName == null ? "" : rawName);
        body.addProperty("scale", scale);
        if (colors != null) {
            body.add("colors", SupporterEntry.colorsJson(colors));
            if (animation != null) {
                body.add("animation", SupporterEntry.animationJson(animation));
            }
        }
        if (trail != null) {
            body.add("trail", trail.toJson());
        }
        if (mob != null) {
            body.addProperty("mob", mob);
        }
        return body.toString();
    }

    public static CompletableFuture<SaveResult> clear() {
        lastAttempt = "DELETE";
        attempts++;
        return request("DELETE", HttpRequest.BodyPublishers.noBody());
    }

    // Testkit hooks: the last push attempted and the attempt count.
    private static volatile String lastAttempt = null;
    private static volatile int attempts = 0;

    /** "POST {body}" or "DELETE" for the last attempt, or null. */
    public static String lastAttempt() { return lastAttempt; }

    public static int attempts() { return attempts; }

    private static CompletableFuture<SaveResult> request(String method, HttpRequest.BodyPublisher body) {
        String base = RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL);
        if (!RelayEndpoint.isUsable(base)) return CompletableFuture.completedFuture(SaveResult.failure("relay unavailable", -1));
        return token(base)
                .thenCompose(t -> ModNet.sendAsync(HTTP,
                        HttpRequest.newBuilder(URI.create(base + "/supporters/me"))
                                .timeout(REQUEST_TIMEOUT)
                                .header("Authorization", "Bearer " + t.value())
                                .header("Content-Type", "application/json")
                                .method(method, body)
                                .build(),
                        HttpResponse.BodyHandlers.ofString()))
                .thenApply(SupportersSelfService::parseSave)
                .exceptionally(e -> SaveResult.failure(reason(e), -1));
    }

    private static MeResult parseMe(HttpResponse<String> response) {
        if (response.statusCode() != 200) {
            return MeResult.failure(errorOr(response, "relay returned HTTP " + response.statusCode()));
        }
        try {
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            boolean whitelisted = obj.has("whitelisted") && !obj.get("whitelisted").isJsonNull()
                    && obj.get("whitelisted").getAsBoolean();
            String name = obj.has("name") && !obj.get("name").isJsonNull() ? obj.get("name").getAsString() : null;
            double scale = obj.has("scale") && !obj.get("scale").isJsonNull() ? obj.get("scale").getAsDouble() : 1.0;
            return new MeResult(true, whitelisted, name, scale, null);
        } catch (Exception e) {
            return MeResult.failure("relay sent a bad response");
        }
    }

    /** 429 and 403 get fixed wording instead of the relay's body. */
    private static SaveResult parseSave(HttpResponse<String> response) {
        int code = response.statusCode();
        if (code == 429) return SaveResult.failure("You changed this too recently - wait a few seconds and try again.", code);
        if (code == 403) return SaveResult.failure("not whitelisted", code);
        if (code != 200) return SaveResult.failure(errorOr(response, "relay returned HTTP " + code), code);
        try {
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            String name = obj.has("name") && !obj.get("name").isJsonNull() ? obj.get("name").getAsString() : "";
            double scale = obj.has("scale") && !obj.get("scale").isJsonNull() ? obj.get("scale").getAsDouble() : 1.0;
            return new SaveResult(true, name, scale, null, code);
        } catch (Exception e) {
            return SaveResult.failure("relay sent a bad response", code);
        }
    }

    private static String errorOr(HttpResponse<String> response, String fallback) {
        try {
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            if (obj.has("error") && obj.get("error").isJsonPrimitive()) return obj.get("error").getAsString();
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static CompletableFuture<RelayAuth.Token> token(String base) {
        // Keyed by account too: after an account swap the old token would push the new account's cosmetics as the old one.
        net.minecraft.client.User user = net.minecraft.client.Minecraft.getInstance().getUser();
        String key = base + "|" + (user == null ? "" : user.getProfileId());
        RelayAuth.Token cached = cachedToken;
        if (cached != null && key.equals(cachedTokenBaseUrl)
                && cached.expiresAtMs() - System.currentTimeMillis() > TOKEN_REUSE_MARGIN_MS) {
            return CompletableFuture.completedFuture(cached);
        }
        return RelayAuth.authenticate(HTTP, base).thenApply(issued -> {
            cachedToken = issued;
            cachedTokenBaseUrl = key;
            return issued;
        });
    }

    /** One short phrase a player can act on. */
    private static String reason(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof java.util.concurrent.ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof RelayAuth.RelayAuthException) return cause.getMessage();
        LOGGER.info("[Supporters] /supporters/me request failed: {}", cause == null ? error : cause.toString());
        String message = cause == null ? null : cause.getMessage();
        return message == null || message.isBlank() ? "couldn't reach the relay" : message;
    }
}
