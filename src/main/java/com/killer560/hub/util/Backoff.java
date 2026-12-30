package com.killer560.hub.util;

/** How long a job that keeps failing waits before its next try: {@code first}, doubled by each further failure in a row. */
public final class Backoff {

    private Backoff() {
    }

    /** The wait after {@code failures} failed tries in a row (0 and 1 give {@code firstMs}), never over {@code maxMs}. */
    public static long ms(int failures, long firstMs, long maxMs) {
        return Math.min(maxMs, firstMs << Math.min(Math.max(failures - 1, 0), 20));
    }

    /** The wait before a failed download something still draws is tried again: 30 s, 1 min, 2 min, then every 30 min. */
    public static long drawRetryMs(int failures) {
        return failures < 4 ? ms(failures, 30_000L, 120_000L) : 30 * 60_000L;
    }
}
