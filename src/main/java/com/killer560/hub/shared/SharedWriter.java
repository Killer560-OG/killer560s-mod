package com.killer560.hub.shared;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * One background thread for shared-store saves from the client thread ({@link SharedRecords#save} can wait up to
 * 10 s on a file lock). Saves run in order, {@link #drain} (also at JVM exit) waits. The caller builds its snapshot and submits
 * only if it has read the file itself; when the read is queued here too, so is the snapshot ({@link SharedRecords#update}).
 */
public final class SharedWriter {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-shared-writer");
        t.setDaemon(true);
        return t;
    });

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> drain(4000), "killer560smod-shared-writer-exit"));
    }

    private SharedWriter() {
    }

    public static void submit(Runnable save) {
        try {
            EXEC.execute(save);
        } catch (RuntimeException e) {
            save.run();
        }
    }

    /** Writes a small text file off the calling thread, in submit order; the caller builds the string. */
    public static void writeFile(java.nio.file.Path file, String text) {
        submit(() -> {
            try {
                SharedFile.writeAtomically(file, text);
            } catch (Exception e) {
                com.killer560.hub.util.ModLog.get("killer560smod-shared").warn("[SharedWriter] Couldn't write {}: {}", file.getFileName(), e.toString());
            }
        });
    }

    /** Waits up to {@code ms} for every queued save. */
    public static void drain(long ms) {
        try {
            EXEC.submit(() -> { }).get(ms, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        }
    }
}
