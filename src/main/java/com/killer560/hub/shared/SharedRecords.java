package com.killer560.hub.shared;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.loader.api.FabricLoader;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The shared record store: records ({@link RecordCatalog}) live outside every instance (see {@link #defaultRoot}),
 * so every instance and Minecraft version on the PC adds to the same profit, run history and stats.
 *
 * <p>The first time an instance asks for a record, its old per-instance file is folded in
 * ({@link SharedFile#importLegacy}) and moved to {@code <game dir>/killer560smod-records-moved/}, out of the config
 * folder so profiles never carry it.
 *
 * <p>A testkit client keeps its store in its own game folder; {@code -Dkiller560smod.sharedDir=<dir>} names another.
 */
public final class SharedRecords {

    private static final Logger LOGGER = ModLog.get("killer560smod-sharedrecords");
    private static final Map<Path, SharedFile> FILES = new ConcurrentHashMap<>();
    private static final List<Runnable> ACCOUNT_LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile Path root;

    private SharedRecords() {
    }

    /** The store's folder. */
    public static synchronized Path root() {
        Path r = root;
        if (r == null) {
            r = resolveRoot();
            root = r;
            if (r.equals(defaultRoot())) {
                foldOldAppDataStore(r);
            }
        }
        return r;
    }

    private static Path resolveRoot() {
        String override = System.getProperty("killer560smod.sharedDir");
        if (override != null && !override.isBlank()) return Paths.get(override).toAbsolutePath().normalize();
        if (System.getProperty("testkit.scenario") != null || System.getProperty("testkit.quiet") != null
                || System.getProperty("testkit.suite") != null) {
            // A test client's sandbox, emptied at start.
            Path dir = FabricLoader.getInstance().getGameDir().resolve("killer560smod-shared").toAbsolutePath().normalize();
            deleteTree(dir);
            return dir;
        }
        return defaultRoot();
    }

    /** Where the store lives on this PC when nothing overrides it. */
    static Path defaultRoot() {
        // Not %APPDATA% on Windows: it redirects a packaged app's new folders there into its own LocalCache.
        if (com.killer560.hub.util.Platform.isWindows()) {
            return Paths.get(System.getProperty("user.home"), ".killer560smod", "shared");
        }
        return com.killer560.hub.util.Platform.dataHome().resolve("killer560smod").resolve("shared");
    }

    /** A folder of this PC user's own beside the store, for what no export of the records may carry. A test client has its own. */
    public static Path beside(String name) {
        Path r = root();
        return r.resolveSibling(r.equals(defaultRoot()) ? name : r.getFileName() + "-" + name);
    }

    /** Folds an old {@code %APPDATA%\killer560smod\shared} store into {@code root} (no double counting), then renames it. */
    private static void foldOldAppDataStore(Path root) {
        String appData = System.getenv("APPDATA");
        if (appData == null) return;
        Path old = Paths.get(appData, "killer560smod", "shared");
        if (!Files.isDirectory(old) || old.toAbsolutePath().normalize().equals(root.toAbsolutePath().normalize())) return;
        int folded = 0;
        try {
            List<Path[]> pairs = new java.util.ArrayList<>();
            for (RecordCatalog.Kind kind : RecordCatalog.ALL) {
                if (kind.scope() == RecordCatalog.Scope.GLOBAL) {
                    pairs.add(new Path[]{old.resolve(kind.sharedName()), root.resolve(kind.sharedName())});
                } else if (Files.isDirectory(old.resolve("accounts"))) {
                    try (java.util.stream.Stream<Path> accounts = Files.list(old.resolve("accounts"))) {
                        for (Path acc : accounts.filter(Files::isDirectory).toList()) {
                            pairs.add(new Path[]{acc.resolve(kind.sharedName()),
                                    root.resolve("accounts").resolve(acc.getFileName().toString()).resolve(kind.sharedName())});
                        }
                    }
                }
            }
            for (Path[] pair : pairs) {
                if (!Files.isRegularFile(pair[0])) continue;
                RecordCatalog.Kind kind = RecordCatalog.ALL.stream()
                        .filter(k -> k.sharedName().equals(pair[0].getFileName().toString())).findFirst().orElseThrow();
                if (new SharedFile(pair[1], kind.policy()).importLegacy(Files.readAllBytes(pair[0]),
                        pair[0].toAbsolutePath().normalize().toString())) {
                    folded++;
                }
            }
            Path moved = old.resolveSibling("shared-moved-" + System.currentTimeMillis());
            Files.move(old, moved);
            LOGGER.info("[SharedRecords] Folded {} file(s) of the old store {} into {} (old folder kept as {})",
                    folded, old, root, moved);
        } catch (Exception e) {
            LOGGER.warn("[SharedRecords] Could not fold the old store {} into {}", old, root, e);
        }
    }

    private static void deleteTree(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (java.util.stream.Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (Exception e) {
            LOGGER.warn("[SharedRecords] Could not empty the test store {}", dir, e);
        }
    }

    /** The signed-in account's UUID without dashes, or "unknown" before the client has one. */
    public static String accountId() {
        try {
            Minecraft mc = Minecraft.getInstance();
            UUID id = mc == null || mc.getUser() == null ? null : mc.getUser().getProfileId();
            if (id != null) {
                lastAccount = id.toString().replace("-", "").toLowerCase(Locale.ROOT);
                return lastAccount;
            }
        } catch (RuntimeException notHere) {
            // Off the client thread: answer with the account last read on it.
        }
        return lastAccount != null ? lastAccount : "unknown";
    }

    private static volatile String lastAccount;

    /** Where {@code kind} lives for the signed-in account. */
    public static Path pathOf(RecordCatalog.Kind kind) {
        Path dir = kind.scope() == RecordCatalog.Scope.GLOBAL ? root() : root().resolve("accounts").resolve(accountId());
        return dir.resolve(kind.sharedName());
    }

    /** The shared file for {@code kind} (the signed-in account's, for an ACCOUNT record), with this instance's old file
     *  folded in on first use. */
    public static SharedFile file(RecordCatalog.Kind kind) {
        Path p = pathOf(kind).toAbsolutePath().normalize();
        SharedFile f = FILES.computeIfAbsent(p, path -> new SharedFile(path, kind.policy()));
        // Every call, so an old file that turns up later is folded in too (one exists() check otherwise).
        migrateLegacy(kind, f);
        return f;
    }

    /** Reads on the client thread, where another instance's lock can stall a frame for seconds (testkit counts them). */
    private static volatile int clientThreadLoads;
    /** Which files those were (at most one entry per record kind). */
    private static final java.util.Set<String> CLIENT_THREAD_FILES = ConcurrentHashMap.newKeySet();

    public static int clientThreadLoads() { return clientThreadLoads; }

    public static java.util.Set<String> clientThreadFiles() { return java.util.Set.copyOf(CLIENT_THREAD_FILES); }

    /** Reads {@code kind} on {@link SharedWriter} and hands it to {@code apply} there, so a store's first read is no
     *  client-thread file read. {@code apply} takes the store's own lock and skips when the store loaded meanwhile. */
    public static void prefetch(RecordCatalog.Kind kind, java.util.function.Consumer<JsonObject> apply) {
        SharedWriter.submit(() -> apply.accept(load(file(kind))));
    }

    /** Reads {@code kind}, never throwing: an empty object when there is nothing, what was last read when it failed. */
    public static JsonObject load(SharedFile f) {
        // Not Minecraft.getInstance(): it throws on the client gametest's thread.
        if (RenderSystem.isOnRenderThread()) {
            clientThreadLoads++;
            CLIENT_THREAD_FILES.add(f.path().getFileName().toString());
        }
        try {
            return f.load();
        } catch (Exception e) {
            LOGGER.warn("[SharedRecords] Could not read {}", f.path(), e);
            return f.lastKnown();
        }
    }

    /** Merges and writes, never throwing. Returns the merged file, or {@code mine} if the write failed. */
    public static JsonObject save(SharedFile f, JsonObject mine) {
        try {
            return f.save(mine);
        } catch (Exception e) {
            LOGGER.warn("[SharedRecords] Could not write {}", f.path(), e);
            return mine;
        }
    }

    /** Saves, then reads back so the result is also the merge base: for a caller that adopts it (else counters double). */
    public static JsonObject saveAndReload(SharedFile f, JsonObject mine) {
        try {
            f.save(mine);
            return f.load();
        } catch (Exception e) {
            LOGGER.warn("[SharedRecords] Could not write {}", f.path(), e);
            return mine;
        }
    }

    /**
     * Applies {@code change} to {@code root}, a store's copy of the record (null: not read yet, so it is read first), saves it and
     * returns the store's new copy. For a store that reads its file on {@link SharedWriter}: change it there through this. A
     * snapshot taken before that read is in lacks what the file holds, and the merge takes all of it as removed here.
     */
    public static JsonObject update(SharedFile f, JsonObject root, Consumer<JsonObject> change) {
        JsonObject mine = root == null ? load(f) : root.deepCopy();
        change.accept(mine);
        return saveAndReload(f, mine);
    }

    private static synchronized void migrateLegacy(RecordCatalog.Kind kind, SharedFile f) {
        Path legacy;
        try {
            legacy = ModPaths.config(kind.legacyName());
            if (kind.legacyInner() != null) {
                legacy = legacy.resolve(kind.legacyInner());
            }
        } catch (RuntimeException e) {
            return;
        }
        if (!Files.isRegularFile(legacy)) return;
        try {
            byte[] bytes = Files.readAllBytes(legacy);
            boolean added = f.importLegacy(bytes, legacy.toAbsolutePath().normalize().toString());
            Path gameDir = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
            Path rel = gameDir.relativize(legacy.toAbsolutePath().normalize());
            Path moved = gameDir.resolve("killer560smod-records-moved").resolve(rel);
            Files.createDirectories(moved.getParent());
            if (Files.exists(moved)) {
                moved = moved.resolveSibling(moved.getFileName() + "." + System.currentTimeMillis());
            }
            Files.move(legacy, moved, StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("[SharedRecords] {} {} into {} (old file kept at {})",
                    added ? "Folded" : "Already had (a copy)", legacy.getFileName(), f.path(), moved);
        } catch (Exception e) {
            LOGGER.warn("[SharedRecords] Could not fold {} into {} - left it in place", legacy, f.path(), e);
        }
    }

    /**
     * Runs {@code reload} after the account changes (the in-game account switcher), so ACCOUNT records follow it. {@link #file}
     * is the new account's from then on: a store keeps the file its data was read from and saves to that one, and a change
     * queued on the writer names its file when it is made. It runs on the switching thread, so it never reads or waits there.
     */
    public static void onAccountChange(Runnable reload) { ACCOUNT_LISTENERS.add(reload); }

    /** Called by {@code AccountApplier} after it swapped the signed-in account; never blocks the caller (a reload can wait
     *  seconds on another instance's file lock). */
    public static void accountChanged() {
        for (Runnable r : ACCOUNT_LISTENERS) {
            try {
                r.run();
            } catch (RuntimeException e) {
                LOGGER.warn("[SharedRecords] A record store failed to follow the account switch", e);
            }
        }
    }
}
