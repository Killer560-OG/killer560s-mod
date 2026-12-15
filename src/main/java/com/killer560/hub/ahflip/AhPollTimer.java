package com.killer560.hub.ahflip;

/**
 * When to ask page 0 next. Hypixel rebuilds it every 60 s: ask about once a second from just before the next rebuild
 * until it changes, then stay quiet. Timed from when the change was seen, so the PC clock does not matter; a late
 * start widens the next lead and so corrects itself.
 */
final class AhPollTimer {
    static final long PERIOD_MS = 60_000L;
    static final long FAST_MS = 1_000L;
    /** Until the first change shows where in the minute rebuilds land. */
    static final long SEEK_MS = 2_000L;
    static final long SEEK_LIMIT_MS = 90_000L;
    /** The fallback once a rebuild is overdue or a request failed (rate limit included). */
    static final long SLOW_MS = 15_000L;
    private static final long LATE_MS = 20_000L;
    private static final long LEAD_MS = 3_000L;
    private static final long MAX_GAP_MS = 10_000L;

    enum Answer { CHANGED, SAME, FAILED }

    private long next;
    private long lastAnswer;
    private long quickUntil;
    private long interval;

    synchronized boolean due(long now) {
        return now >= next;
    }

    synchronized void answered(long now, Answer answer) {
        long gap = now - lastAnswer;
        boolean first = lastAnswer == 0;
        lastAnswer = now;
        if (answer == Answer.FAILED) {
            quickUntil = 0;
            next = now + SLOW_MS;
        } else if (first) {
            interval = SEEK_MS;
            quickUntil = now + SEEK_LIMIT_MS;
            next = now + interval;
        } else if (answer == Answer.CHANGED) {
            interval = FAST_MS;
            quickUntil = now + PERIOD_MS + LATE_MS;
            next = now + PERIOD_MS - LEAD_MS - Math.min(gap, MAX_GAP_MS);
        } else {
            next = now + (now < quickUntil ? interval : SLOW_MS);
        }
    }
}
