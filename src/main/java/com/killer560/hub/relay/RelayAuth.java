package com.killer560.hub.relay;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.mixin.MinecraftProfileKeysAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.world.entity.player.ProfileKeyPair;
import net.minecraft.world.entity.player.ProfilePublicKey;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Proves account ownership to the relay with the chat key pair Minecraft issues: the relay checks Mojang's signature
 * on the public key and our signature over its random challenge. Only the UUID, IGN, public key with Mojang's signature
 * and expiry, and the challenge signature leave the client; never a token, session id or game data.
 */
public final class RelayAuth {

    /** A relay bearer token and its expiry (epoch ms). */
    public record Token(String value, long expiresAtMs) {
    }

    /** Every handshake failure, with a short reason to show. */
    public static final class RelayAuthException extends RuntimeException {
        public RelayAuthException(String message) { super(message); }
    }

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private RelayAuth() {
    }

    /** Runs the whole handshake asynchronously; never blocks. */
    public static CompletableFuture<Token> authenticate(HttpClient http, String baseUrl) {
        final Minecraft client = Minecraft.getInstance();
        final User user = client == null ? null : client.getUser();
        if (user == null) return CompletableFuture.failedFuture(new RelayAuthException("not signed in to Minecraft"));
        final UUID uuid = user.getProfileId();
        final String name = user.getName();
        if (uuid == null || name == null || name.isBlank()) {
            return CompletableFuture.failedFuture(new RelayAuthException("no Microsoft account profile loaded"));
        }

        final ProfileKeyPairManager keys = keyPairManager(client);
        if (keys == null) return CompletableFuture.failedFuture(new RelayAuthException("Minecraft has no profile key manager"));

        CompletableFuture<ProfileKeyPair> keyPair = keys.prepareKeyPair().thenApply(optional -> {
            ProfileKeyPair pair = optional.orElse(null);
            if (pair == null) {
                throw new RelayAuthException("Minecraft never issued this account a chat key");
            }
            if (pair.publicKey().data().hasExpired()) {
                throw new RelayAuthException("your Minecraft chat key expired - restart the game");
            }
            return pair;
        });

        CompletableFuture<String> challenge = ModNet.sendAsync(http,
                        HttpRequest.newBuilder(RelayEndpoint.challenge(baseUrl, uuid.toString()))
                                .timeout(REQUEST_TIMEOUT)
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() != 200) {
                        throw new RelayAuthException("relay refused the challenge request (HTTP " + response.statusCode() + ")");
                    }
                    String value = string(response.body(), "challenge");
                    if (value == null) throw new RelayAuthException("relay sent no challenge");
                    if (!CHALLENGE_SHAPE.matcher(value).matches()) throw new RelayAuthException("relay sent a malformed challenge");
                    return value;
                });

        return keyPair.thenCombine(challenge, (pair, issued) -> body(uuid, name, pair, issued))
                .thenCompose(body -> ModNet.sendAsync(http,
                        HttpRequest.newBuilder(RelayEndpoint.auth(baseUrl))
                                .timeout(REQUEST_TIMEOUT)
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                                .build(),
                        HttpResponse.BodyHandlers.ofString()))
                .thenApply(response -> {
                    if (response.statusCode() != 200) {
                        String why = string(response.body(), "error");
                        throw new RelayAuthException(why != null
                                ? "relay rejected the login: " + why
                                : "relay rejected the login (HTTP " + response.statusCode() + ")");
                    }
                    String token = string(response.body(), "token");
                    if (token == null) throw new RelayAuthException("relay sent no token");
                    JsonObject obj = object(response.body());
                    long exp = obj != null && obj.has("exp") && obj.get("exp").isJsonPrimitive()
                            ? obj.get("exp").getAsLong()
                            : System.currentTimeMillis() + Duration.ofHours(1).toMillis();
                    return new Token(token, exp);
                });
    }

    /** The field, not {@code getProfileKeyPairManager()}; see {@link MinecraftProfileKeysAccessor}. */
    private static ProfileKeyPairManager keyPairManager(Minecraft client) {
        try {
            return ((MinecraftProfileKeysAccessor) (Object) client).killer560smod$getProfileKeyPairManager();
        } catch (Throwable ignored) {
            // Mixin not applied or field renamed.
            return client.getProfileKeyPairManager();
        }
    }

    private static String body(UUID uuid, String name, ProfileKeyPair pair, String challenge) {
        ProfilePublicKey.Data data = pair.publicKey().data();
        JsonObject json = new JsonObject();
        json.addProperty("uuid", uuid.toString());
        json.addProperty("name", name);
        json.addProperty("publicKey", Base64.getEncoder().encodeToString(data.key().getEncoded()));
        json.addProperty("publicKeySignature", Base64.getEncoder().encodeToString(data.keySignature()));
        json.addProperty("expiresAt", data.expiresAt().toEpochMilli());
        json.addProperty("challenge", challenge);
        json.addProperty("challengeSignature", sign(pair.privateKey(), challenge));
        return json.toString();
    }

    /** The relay's challenge: base64url body, a dot, base64url HMAC. Anything else is never signed. */
    private static final java.util.regex.Pattern CHALLENGE_SHAPE =
            java.util.regex.Pattern.compile("[A-Za-z0-9_-]{16,512}\\.[A-Za-z0-9_-]{16,128}");
    /** Signed before the challenge so the chat-signing key never signs bytes the relay alone chose. */
    static final String AUTH_PREFIX = "killer560smod-relay-auth-v1\n";

    /** SHA256withRSA over the UTF-8 bytes of AUTH_PREFIX + challenge. */
    private static String sign(PrivateKey privateKey, String challenge) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update((AUTH_PREFIX + challenge).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception e) {
            throw new RelayAuthException("couldn't sign the relay challenge (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static JsonObject object(String body) {
        try {
            return JsonParser.parseString(body).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private static String string(String body, String key) {
        JsonObject obj = object(body);
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return null;
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return null;
        }
    }
}
