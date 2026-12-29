package com.killer560.hub.util;

import net.minecraft.util.Util;

import java.util.function.UnaryOperator;

/**
 * A file that a draw or a tick wants current (a picture the player can swap, a file another instance writes): {@link #get} answers
 * from memory, and at most every {@code everyMs} another thread looks at the file again. Used from one thread.
 */
public final class DiskPoll<T> {

    private final long everyMs;
    private final UnaryOperator<T> read;
    private long nextMs;
    private boolean fresh;
    private volatile T value;
    private volatile boolean reading;

    /** @param read gets the last answer (null the first time and after {@link #reset}); handing the same object back means unchanged */
    public DiskPoll(long everyMs, UnaryOperator<T> read) {
        this.everyMs = everyMs;
        this.read = read;
    }

    /** The last answer, null until the first read is in. */
    public T get() {
        T now = value;
        long ms = Util.getMillis();
        if (ms >= nextMs && !reading) {
            nextMs = ms + everyMs;
            reading = true;
            T last = fresh ? null : now;
            fresh = false;
            Util.nonCriticalIoPool().execute(() -> {
                try {
                    value = read.apply(last);
                } finally {
                    reading = false;
                }
            });
        }
        return now;
    }

    /** The next {@link #get} reads from scratch; the old answer stays until that is in. */
    public void reset() {
        nextMs = 0L;
        fresh = true;
    }
}
