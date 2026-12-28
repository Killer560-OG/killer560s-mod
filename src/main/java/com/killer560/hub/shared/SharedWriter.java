package com.killer560.hub.shared;

import com.killer560.hub.util.ModLog;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * One background thread for shared-store saves from the client thread ({@link SharedRecords#save} can wait up to
 * 10 s on a file lock). Saves run in order, {@link #drain} (also at JVM exit) waits. The caller builds its snapshot and submits
 * only if it has read the file itself; when the read is queued here too, so is the snapshot ({@link SharedRecords#update}).
 */
public final class SharedWriter {

    private static final ScheduledExecutorService EXEC = thread("killer560smod-shared-writer");
    /** The settings files' own thread ({@link #writeSettings}): they never wait behind a shared-store save. */
    private static final ScheduledExecutorService SETTINGS = thread("killer560smod-settings-writer");
    /** How long the game's thread waits for its own settings file. A write takes 2 ms; past this the disk hangs. */
    private static final long SETTINGS_WAIT_MS = 50;
    /** A burst of saves goes by before its files are flushed, so no save waits behind a flush. */
    private static final long FLUSH_AFTER_MS = 250;
    /** Settings files not flushed to the disk itself yet ({@link SharedFile#replace}). Settings writer thread only. */
    private static final Set<Path> UNFLUSHED = new HashSet<>();
    /** The newest text of every settings file that is not on the disk yet. */
    private static final Map<Path, Settings> PENDING = new ConcurrentHashMap<>();
    /** Where this thread's files go instead of the disk while {@link #capture} runs, else null. */
    private static final ThreadLocal<Map<Path, String>> CAPTURED = new ThreadLocal<>();
    /** The write the game's thread waited for last. Until it is done there is no further wait, so a burst of saves costs one. */
    private static Future<?> awaited;

    private record Settings(String text, Runnable before) {
    }

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            await(SETTINGS.submit(SharedWriter::flushSettings), 20_000);
            await(EXEC.submit(() -> { }), 4000);
        }, "killer560smod-shared-writer-exit"));
    }

    private SharedWriter() {
    }

    private static ScheduledExecutorService thread(String name) {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    public static void submit(Runnable save) {
        try {
            EXEC.execute(save);
        } catch (RuntimeException e) {
            save.run();
        }
    }

    /** Writes a small text file off the calling thread, in submit order; the caller builds the string. */
    public static void writeFile(Path file, String text) {
        if (!captured(file, text)) submit(() -> write(file, text, true));
    }

    /** What the saves in {@code saves} would write, by file. None of it reaches the disk. */
    public static Map<Path, String> capture(Runnable saves) {
        Map<Path, String> files = new java.util.LinkedHashMap<>();
        CAPTURED.set(files);
        try {
            saves.run();
        } finally {
            CAPTURED.remove();
        }
        return files;
    }

    private static boolean captured(Path file, String text) {
        Map<Path, String> files = CAPTURED.get();
        if (files == null) return false;
        files.put(file, text);
        return true;
    }

    /**
     * Writes a settings file: it is on the disk when this returns, so a crash right after a click loses nothing. Only while the
     * disk hangs does the game's thread go on after {@link #SETTINGS_WAIT_MS} instead of freezing; the file then gets its newest
     * text once the disk answers, at the latest before the game exits. While the game starts every write is waited for: a config
     * may read next what a carry-over just wrote.
     *
     * @param before runs on the writer thread just before the file is replaced, for the newest text only; may be null
     */
    public static void writeSettings(Path file, String text, Runnable before) {
        if (captured(file, text)) return;
        PENDING.put(file, new Settings(text, before));
        Future<?> written = SETTINGS.submit(() -> {
            Settings newest = PENDING.get(file);
            if (newest == null) return; // the write before this one already had this text
            try {
                if (newest.before != null) newest.before.run();
            } finally {
                write(file, newest.text, false);
                PENDING.remove(file, newest);
                if (UNFLUSHED.isEmpty()) SETTINGS.schedule(SharedWriter::flushSettings, FLUSH_AFTER_MS, TimeUnit.MILLISECONDS);
                UNFLUSHED.add(file);
            }
        });
        Minecraft client = RenderSystem.isOnRenderThread() ? Minecraft.getInstance() : null;
        if (client == null || !client.isGameLoadFinished()) {
            await(written, Long.MAX_VALUE);
        } else if (awaited == null || awaited.isDone()) {
            awaited = written;
            await(written, Long.getLong("killer560.test.settingsWaitMs", SETTINGS_WAIT_MS));
        }
    }

    private static void flushSettings() {
        UNFLUSHED.forEach(SharedFile::flush);
        UNFLUSHED.clear();
    }

    /** The text of a settings file that is not on the disk yet, else null. */
    public static String unwritten(Path file) {
        Settings newest = PENDING.get(file);
        return newest == null ? null : newest.text;
    }

    /** A file that is open elsewhere (a scanner, a profile's copy of it) is tried again for a second: the text is nowhere else. */
    private static void write(Path file, String text, boolean flush) {
        for (int tries = 20; ; tries--) {
            try {
                SharedFile.replace(file, text.getBytes(StandardCharsets.UTF_8), flush);
                return;
            } catch (Exception e) {
                // "In use" is the plain type; its subclasses (no access, no such folder) do not get better by waiting.
                if (tries == 0 || e.getClass() != FileSystemException.class) {
                    ModLog.get("killer560smod-shared").warn("[SharedWriter] Couldn't write {}: {}", file.getFileName(), e.toString());
                    return;
                }
                LockSupport.parkNanos(50_000_000L);
            }
        }
    }

    /** Waits up to {@code ms} for every queued save, settings files first. */
    public static void drain(long ms) {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        drainSettings(ms);
        await(EXEC.submit(() -> { }), TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()));
    }

    /** The same for the settings files alone. */
    public static void drainSettings(long ms) {
        await(SETTINGS.submit(() -> { }), ms);
    }

    private static void await(Future<?> done, long ms) {
        try {
            done.get(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
    }
}
