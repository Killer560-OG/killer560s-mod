package com.killer560.hub.relay;

import com.killer560.hub.util.ModNet;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * The relay's address (the one place it is defined) and its three URLs. A blank or placeholder address makes
 * {@link #isUsable} false, so the client never opens a socket.
 */
public final class RelayEndpoint {

    public static final String DEFAULT_BASE_URL = "https://killer560s-mod-relay.killer560smod.workers.dev";

    /** The pre-deploy address, rejected by {@link #isUsable}; its own constant so the real address is never rejected. */
    private static final String PLACEHOLDER_BASE_URL = "https://relay-url-not-set.invalid";

    private RelayEndpoint() {
    }

    /** Trailing slashes dropped so "https://x/" and "https://x" are one endpoint. */
    public static String normalise(String baseUrl) {
        if (baseUrl == null) return "";
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? trimmed : ModNet.url("relay", trimmed);
    }

    /** True only for a real http(s) URL that is not the placeholder. */
    public static boolean isUsable(String baseUrl) {
        String base = normalise(baseUrl);
        if (base.isEmpty() || base.equalsIgnoreCase(PLACEHOLDER_BASE_URL)) return false;
        String lower = base.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        try {
            return URI.create(base).getHost() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static URI challenge(String baseUrl, String uuid) {
        return URI.create(normalise(baseUrl) + "/challenge?uuid=" + enc(uuid));
    }

    public static URI auth(String baseUrl) { return URI.create(normalise(baseUrl) + "/auth"); }

    /** {@code https} becomes {@code wss}, {@code http} becomes {@code ws}. */
    public static URI websocket(String baseUrl, String room, String token) {
        String base = normalise(baseUrl);
        String ws = base.regionMatches(true, 0, "https://", 0, 8)
                ? "wss://" + base.substring(8)
                : "ws://" + base.substring(7);
        return URI.create(ws + "/ws?room=" + enc(room) + "&token=" + enc(token));
    }

    private static String enc(String value) { return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }
}
