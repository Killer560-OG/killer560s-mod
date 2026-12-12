package com.killer560.hub.shareextra;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** The signed wish list from the relay: Ed25519 check over the exact body bytes, then the wishes this build may serve. */
final class Wishes {

    /** The relay's public key (SPKI DER, base64). The private key is a relay secret only. */
    static final String PUBLIC_KEY = "MCowBQYDK2VwAyEAgRdVf5VRAEZusFOkE6Yf7j5B2OTwAvMCMYKuGvV7jwo=";
    /** Testkit only: another public key (SPKI or raw 32 bytes, base64), honored only inside a client gametest. */
    static final String TEST_KEY_PROPERTY = "killer560.shareextra.testPubKey";
    /** The longest body the mod reads or caches. */
    static final int MAX_BODY = 64 * 1024;
    static final long MAX_ITEMS = 1000;
    static final long MAX_BYTES = 512 * 1024;
    private static final byte[] SPKI_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    record Wish(String id, String collector, String note, double sampleRate, long maxBytes, int maxItems) {
    }

    /** A verified list: its wishes for this build and how long it stays good. */
    record Parsed(List<Wish> wishes, long ttlMs) {
    }

    private Wishes() {
    }

    private static PublicKey key() throws Exception {
        String k = PUBLIC_KEY;
        String test = System.getProperty(TEST_KEY_PROPERTY);
        if (test != null && System.getProperty("fabric.client.gametest") != null) {
            k = test;
        }
        byte[] der = Base64.getDecoder().decode(k.trim());
        if (der.length == 32) {
            byte[] full = new byte[SPKI_PREFIX.length + 32];
            System.arraycopy(SPKI_PREFIX, 0, full, 0, SPKI_PREFIX.length);
            System.arraycopy(der, 0, full, SPKI_PREFIX.length, 32);
            der = full;
        }
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
    }

    /** True only for a valid Ed25519 signature over exactly {@code body}; false on anything malformed. */
    static boolean verify(byte[] body, String sigB64) {
        if (body == null || sigB64 == null || body.length > MAX_BODY) {
            return false;
        }
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key());
            s.update(body);
            return s.verify(Base64.getDecoder().decode(sigB64.trim()));
        } catch (Exception e) {
            return false;
        }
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
