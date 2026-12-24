package com.killer560.hub.shareextra;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What Share Extra Data never sends, whatever a wish asks: an item holding any of it is dropped whole. Account details
 * (tokens, sessions, passwords, keys, emails), the launcher's account files, the Proxy Client's config and anything from a
 * secrets folder. Chat has no collector, so no wish can ask for it.
 */
final class ShareBlocklist {

    private static final String[] KEY_WORDS = {"token", "password", "passwd", "secretkey", "clientsecret", "apikey", "session",
            "authorization", "cookie", "email", "credential", "proxy", "xuid"};
    private static final String[] VALUE_PARTS = {".claude", "launcher_accounts", "launcher_profiles", "accounts.json",
            "proxyclient", "bearer ", "killer560smod-proxy", "/secrets/", "\\secrets\\"};
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");
    private static final Pattern JWT = Pattern.compile("eyJ[\\w-]{8,}\\.[\\w-]{8,}");
    /** Hypixel API keys and session ids are UUIDs: none goes out. */
    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final int MAX_DEPTH = 12;

    private ShareBlocklist() {
    }

    /** A collector id no wish may turn on. */
    static boolean blockedCollector(String id) {
        String s = id.toLowerCase(Locale.ROOT);
        return s.startsWith("chat") || s.contains(":chat") || s.contains("proxy") || s.contains("account");
    }

    /** The reason {@code item} may not be sent, or null when it is clean. {@code liveSecret} is the session's own token. */
    static String why(JsonObject item, String liveSecret) {
        return walk(item, liveSecret, 0);
    }

    private static String walk(JsonElement e, String live, int depth) {
        if (depth > MAX_DEPTH) {
            return "nested too deep";
        }
        if (e.isJsonObject()) {
            for (Map.Entry<String, JsonElement> m : e.getAsJsonObject().entrySet()) {
                String k = m.getKey().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
                for (String w : KEY_WORDS) {
                    if (k.contains(w)) {
                        return "field " + m.getKey();
                    }
                }
                String r = walk(m.getValue(), live, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        } else if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) {
                String r = walk(x, live, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        } else if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            return value(e.getAsString(), live);
        }
        return null;
    }

    static String value(String v, String live) {
        if (live != null && live.length() >= 8 && v.contains(live)) {
            return "the session token";
        }
        String s = v.toLowerCase(Locale.ROOT);
        for (String p : VALUE_PARTS) {
            if (s.contains(p)) {
                return "a value naming " + p.trim();
            }
        }
        // Without an @ the search is quadratic: seconds of CPU on a dungeon map's 21,848 characters of pixels.
        if (v.indexOf('@') >= 0 && EMAIL.matcher(v).find()) {
            return "an email";
        }
        if (JWT.matcher(v).find()) {
            return "a token";
        }
        if (UUID.matcher(v).find()) {
            return "a key or id";
        }
        return null;
    }
}
