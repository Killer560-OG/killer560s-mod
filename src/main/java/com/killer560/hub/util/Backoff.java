package com.killer560.hub.util;

/** How long a job that keeps failing waits before its next try: {@code first}, doubled by each further failure in a row. */
public final class Backoff {

    private Backoff() {
    }

    /** The wait after {@code failures} failed tries in a row (0 and 1 give {@code firstMs}), never over {@code maxMs}. */
    public static long ms(int failures, long firstMs, long maxMs) {
        return Math.min(maxMs, firstMs << Math.min(Math.max(failures - 1, 0), 20));
    }
}
