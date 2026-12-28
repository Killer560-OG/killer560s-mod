package com.killer560.hub.storagesearch;

import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModLog;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** Writes this feature's cache files off the render thread (the chest cache is multi-megabyte). A caller hands over a
 *  supplier that builds the JSON from its snapshot; a newer write for the same file replaces a waiting one, and a
 *  shutdown hook writes what is left. */
final class StorageSearchDiskWriter {

    private static final Map<Path, Supplier<String>> PENDING = new ConcurrentHashMap<>();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-storagesearch-writer");
        t.setDaemon(true);
        return t;
    });

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(StorageSearchDiskWriter::flush, "killer560smod-storagesearch-flush"));
    }

    private StorageSearchDiskWriter() {
    }

    /** Queues {@code json} (called on the writer thread, so it may only read a snapshot) to be written to {@code path}. */
    static void write(Path path, Supplier<String> json) {
        PENDING.put(path, json);
        EXECUTOR.execute(StorageSearchDiskWriter::flush);
    }

    private static synchronized void flush() {
        for (Path path : PENDING.keySet()) {
            Supplier<String> json = PENDING.remove(path);
            if (json == null || !ConfigJson.writable(path)) continue;
            try {
                SharedFile.writeAtomically(path, json.get());
            } catch (Exception e) {
                ModLog.get("killer560smod-storagesearch").warn("[StorageSearch] {} could not be saved: {}", path.getFileName(), e.toString());
            }
        }
    }
}
