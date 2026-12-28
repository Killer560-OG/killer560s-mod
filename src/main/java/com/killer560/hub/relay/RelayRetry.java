package com.killer560.hub.relay;

import java.net.http.WebSocketHandshakeException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;

/** When a dropped relay socket tries again. A relay update drops every player's sockets at once, so the waits are random. */
public final class RelayRetry {

    private static final long FIRST_MS = 15_000L;

    private RelayRetry() {
    }

    /** 1 to 15 s after the first failure, then about 30 s, 60 s ... up to {@code capMs}, each 40% either way. */
    public static long delayMs(int failures, long capMs) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (failures <= 1) return random.nextLong(1_000L, FIRST_MS + 1);
        long base = Math.min(capMs, FIRST_MS << Math.min(failures - 1, 10));
        return random.nextLong(base * 3 / 5, base * 7 / 5 + 1);
    }

    /** Whether a failed socket was refused for its sign-in; only then is a new one needed. */
    public static boolean signInRefused(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause instanceof WebSocketHandshakeException e && e.getResponse() != null && e.getResponse().statusCode() == 401;
    }
}
