package com.killer560.hub.shareextra;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.Ed25519Check;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The signed wish list from the relay: Ed25519 check over the exact body bytes, then the wishes this build may serve. */
final class Wishes {

    /** The relay's public key (SPKI DER, base64). The private key stays on the owner's PC (relay scripts/sign-wishes.mjs). */
    static final String PUBLIC_KEY = "MCowBQYDK2VwAyEAgRdVf5VRAEZusFOkE6Yf7j5B2OTwAvMCMYKuGvV7jwo=";
    /** Testkit only: another public key (SPKI or raw 32 bytes, base64), honored only inside a client gametest. */
    static final String TEST_KEY_PROPERTY = "killer560.shareextra.testPubKey";
    /** The longest body the mod reads or caches. */
    static final int MAX_BODY = 64 * 1024;
    static final long MAX_ITEMS = 1000;
    static final long MAX_BYTES = 512 * 1024;

    record Wish(String id, String collector, String note, double sampleRate, long maxBytes, int maxItems) {
    }

    /** A verified list: its wishes for this build and how long it stays good. */
    record Parsed(List<Wish> wishes, long ttlMs) {
    }

    private Wishes() {
    }

    /** True only for a valid Ed25519 signature over exactly {@code body}; false on anything malformed. */
    static boolean verify(byte[] body, String sigB64) {
        return body != null && body.length <= MAX_BODY && Ed25519Check.verify(PUBLIC_KEY, TEST_KEY_PROPERTY, body, sigB64);
    }

    /** The wishes of a VERIFIED body that this mod version and variant serve and that have not expired; null when malformed. */
    static Parsed parse(byte[] body, String modVersion, String variant, Instant now) {
        try {
            JsonObject o = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            if (ConfigJson.getInt(o, "v", 0) != 1) {
                return null;
            }
            long ttl = Math.max(3_600L, Math.min(7 * 86_400L, ConfigJson.getLong(o, "ttl", 86_400L))) * 1000L;
            List<Wish> out = new ArrayList<>();
            JsonArray arr = ConfigJson.getArray(o, "wishes");
            for (JsonElement e : arr == null ? new JsonArray() : arr) {
                if (!e.isJsonObject() || out.size() >= 16) {
                    continue;
                }
                JsonObject w = e.getAsJsonObject();
                String id = ConfigJson.getString(w, "id", "");
                String collector = ConfigJson.getString(w, "collector", "");
                if (!id.matches("[A-Za-z0-9._-]{1,40}") || !collector.matches("[A-Za-z0-9.:_-]{1,60}")) {
                    continue;
                }
                if (!versionOk(modVersion, ConfigJson.getString(w, "minMod", null), ConfigJson.getString(w, "maxMod", null))) {
                    continue;
                }
                JsonArray variants = ConfigJson.getArray(w, "variants");
                if (variants != null && !variants.isEmpty() && !variants.toString().contains("\"" + variant + "\"")) {
                    continue;
                }
                String expires = ConfigJson.getString(w, "expires", null);
                if (expires != null && !now.isBefore(Instant.parse(expires))) {
                    continue;
                }
                double rate = Math.max(0, Math.min(1, ConfigJson.getDouble(w, "sampleRate", 1.0)));
                long bytes = Math.max(1, Math.min(MAX_BYTES, ConfigJson.getLong(w, "maxBytesPerDay", MAX_BYTES)));
                int items = (int) Math.max(1, Math.min(MAX_ITEMS, ConfigJson.getLong(w, "maxItemsPerDay", 100)));
                String note = ConfigJson.getString(w, "note", collector);
                out.add(new Wish(id, collector, note.length() > 120 ? note.substring(0, 120) : note, rate, bytes, items));
            }
            return new Parsed(List.copyOf(out), ttl);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** minMod <= version <= maxMod by dotted numbers; a missing bound is open. */
    static boolean versionOk(String version, String min, String max) {
        return (min == null || compare(version, min) >= 0) && (max == null || compare(version, max) <= 0);
    }

    static int compare(String a, String b) {
        String[] x = a.split("[.+-]");
        String[] y = b.split("[.+-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0;
            int q = i < y.length ? num(y[i]) : 0;
            if (p != q) {
                return Integer.compare(p, q);
            }
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
