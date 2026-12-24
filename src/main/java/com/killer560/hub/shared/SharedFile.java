package com.killer560.hub.shared;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One record file in the shared store, read and written by every instance on the PC.
 *
 * <p>Every read and write holds an OS file lock on {@code <file>.lock} (plus a per-file JVM lock, the OS lock is per
 * process), and a save merges onto the disk with {@link JsonMerge}. The file is replaced through a temp file.
 *
 * <p>Gson and the JDK only, so the standalone test and combine tool run without Minecraft.
 */
public final class SharedFile {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Map<Path, ReentrantLock> JVM_LOCKS = new ConcurrentHashMap<>();
    /** How long a save waits for another instance's lock before writing anyway. */
    static long lockWaitMs = 10_000;

    private final Path file;
    private final JsonMerge.Policy policy;
    /** The JSON this instance last read or wrote. */
    private JsonObject base;

    public SharedFile(Path file, JsonMerge.Policy policy) {
        this.file = file.toAbsolutePath().normalize();
        this.policy = policy;
    }

    public Path path() { return file; }

    /** Reads the file (an empty object when there is none or it is unreadable) and makes it the merge base. */
    public JsonObject load() throws IOException {
        try (Locked ignored = lock()) {
            JsonObject disk = read();
            synchronized (this) {
                base = disk.deepCopy();
            }
            return disk;
        }
    }

    /** Merges {@code mine} (this instance's whole state) onto the file and writes it; returns the merged JSON. {@code mine} becomes the base. */
    public JsonObject save(JsonObject mine) throws IOException {
        try (Locked ignored = lock()) {
            JsonObject disk = read();
            JsonObject b;
            synchronized (this) {
                b = base;
            }
            JsonObject merged = JsonMerge.merge(disk, b, mine, policy);
            write(merged);
            synchronized (this) {
                base = mine.deepCopy();
            }
            return merged;
        }
    }

    /**
     * Folds an old record file into the shared one. A re-import of the same {@code sourceId} adds only what grew; a
     * file whose bytes were already imported adds nothing. Returns false when skipped as a copy.
     */
    public boolean importLegacy(byte[] legacyBytes, String sourceId) throws IOException {
        JsonObject legacy = JsonParser.parseString(new String(legacyBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        String hash = sha256(legacyBytes);
        try (Locked ignored = lock()) {
            Path ledgerFile = ledgerPath();
            JsonObject ledger = readJson(ledgerFile);
            JsonObject hashes = obj(ledger, "hashes");
            JsonObject sources = obj(ledger, "sources");
            if (hashes.has(hash)) return false;
            JsonObject prior = null;
            if (sources.has(sourceId)) {
                Path priorFile = ledgerDir().resolve(sources.get(sourceId).getAsString() + ".json");
                if (Files.exists(priorFile)) {
                    prior = readJson(priorFile);
                }
            }
            // First import: a union where the store's values win state conflicts. Re-import: applies what changed.
            JsonObject merged = prior == null ? JsonMerge.merge(legacy, null, read(), policy)
                    : JsonMerge.merge(read(), prior, legacy, policy);
            write(merged);
            Files.createDirectories(ledgerDir());
            writeAtomically(ledgerDir().resolve(hash + ".json"), GSON.toJson((JsonElement) legacy));
            hashes.addProperty(hash, sourceId);
            sources.addProperty(sourceId, hash);
            writeAtomically(ledgerFile, GSON.toJson((JsonElement) ledger));
            return true;
        }
    }

    private Path ledgerPath() { return file.resolveSibling(".imported-" + file.getFileName()); }

    private Path ledgerDir() { return file.resolveSibling(".imported"); }

    private JsonObject read() throws IOException { return readJson(file); }

    /** An IOException (a scanner or another game holding the file) is not corruption: it propagates and nothing is overwritten. */
    private static JsonObject readJson(Path p) throws IOException {
        if (!Files.exists(p)) return new JsonObject();
        String text;
        try {
            text = Files.readString(p, StandardCharsets.UTF_8);
        } catch (CharacterCodingException badBytes) {
            keepCorrupt(p);
            return new JsonObject();
        }
        try {
            JsonElement e = JsonParser.parseString(text);
            return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException unreadable) {
            keepCorrupt(p);
            return new JsonObject();
        }
    }

    /** Keeps the bytes before the next write replaces them; only the newest 3 copies stay. */
    private static void keepCorrupt(Path p) {
        String prefix = p.getFileName() + ".corrupt-";
        try {
            Files.copy(p, p.resolveSibling(prefix + System.currentTimeMillis()));
            try (var copies = Files.list(p.getParent())) {
                var old = copies.filter(c -> c.getFileName().toString().startsWith(prefix)).sorted().toList();
                for (int i = 0; i < old.size() - 3; i++) Files.deleteIfExists(old.get(i));
            }
        } catch (IOException ignored) {
        }
    }

    private void write(JsonObject merged) throws IOException {
        writeAtomically(file, GSON.toJson((JsonElement) merged));
    }

    /** Replaces {@code target} through a temp file, so a quit mid-write never truncates it. */
    public static void writeAtomically(Path target, String json) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + "." + ProcessHandle.current().pid() + "-" + Thread.currentThread().threadId() + ".tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        try {
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException refused) {
            // Windows refuses the replace while a scanner or editor has the file open; writing in place is not blocked.
            Files.writeString(target, json, StandardCharsets.UTF_8);
            Files.deleteIfExists(tmp);
        }
    }

    private static JsonObject obj(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonObject()) {
            o.add(k, new JsonObject());
        }
        return o.getAsJsonObject(k);
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }


    private Locked lock() throws IOException {
        ReentrantLock jvm = JVM_LOCKS.computeIfAbsent(file, k -> new ReentrantLock());
        long deadline = System.currentTimeMillis() + lockWaitMs;
        try {
            if (!jvm.tryLock(lockWaitMs, TimeUnit.MILLISECONDS)) return new Locked(null, null, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Locked(null, null, null);
        }
        Files.createDirectories(file.getParent());
        FileChannel ch = null;
        try {
            ch = FileChannel.open(file.resolveSibling(file.getFileName() + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            while (true) {
                FileLock fl;
                try {
                    fl = ch.tryLock();
                } catch (OverlappingFileLockException same) {
                    fl = null;
                }
                if (fl != null) return new Locked(jvm, ch, fl);
                if (System.currentTimeMillis() > deadline) {
                    // Held too long by another instance: carry on without it rather than lose this save.
                    return new Locked(jvm, ch, null);
                }
                try {
                    Thread.sleep(15);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new Locked(jvm, ch, null);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (ch != null) {
                ch.close();
            }
            jvm.unlock();
            throw e;
        }
    }

    private record Locked(ReentrantLock jvm, FileChannel ch, FileLock fl) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            try {
                if (fl != null) {
                    fl.release();
                }
                if (ch != null) {
                    ch.close();
                }
            } finally {
                if (jvm != null) {
                    jvm.unlock();
                }
            }
        }
    }
}
