package com.killer560.hub.denicker;

import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Who was already checked, kept across sessions so a player seen again costs no request. Disk work is on the lookup thread. */
final class DenickCache {

    private static final Logger LOGGER = ModLog.get("killer560smod-denicker");
    private static final long REAL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final long NICKED_MS = 24L * 60 * 60 * 1000;
    private static final int MAX = 5000;

    private record Verdict(String name, boolean nicked, long at) {
        boolean fresh(long now) {
            return now - at < (nicked ? NICKED_MS : REAL_MS);
        }
    }

    private static final Map<UUID, Verdict> VERDICTS = new ConcurrentHashMap<>();
    private static boolean loaded;
    private static volatile boolean dirty;

    private DenickCache() {
    }

    private static Path file() {
        return ModPaths.config("killer560smod-denicker-cache.tsv");
    }

    static void load() {
        if (loaded) return;
        loaded = true;
        PlayerNames.background(() -> {
            if (!Files.exists(file())) return;
            try {
                long now = System.currentTimeMillis();
                for (String line : Files.readAllLines(file(), StandardCharsets.UTF_8)) {
                    String[] f = line.split("\t");
                    if (f.length != 4) continue;
                    try {
                        Verdict v = new Verdict(f[1], "1".equals(f[2]), Long.parseLong(f[3]));
                        if (v.fresh(now)) VERDICTS.putIfAbsent(UUID.fromString(f[0]), v);
                    } catch (IllegalArgumentException ignored) {
                        // a damaged line only costs one new lookup
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("[Denicker] could not read the cache: {}", e.toString());
            }
        });
    }

    /** True nicked, false real, null not known (or too old, or seen under another name). */
    static Boolean nicked(UUID id, String name) {
        Verdict v = VERDICTS.get(id);
        return v != null && v.name().equalsIgnoreCase(name) && v.fresh(System.currentTimeMillis()) ? v.nicked() : null;
    }

    static void put(UUID id, String name, boolean nicked) {
        VERDICTS.put(id, new Verdict(name, nicked, System.currentTimeMillis()));
        dirty = true;
    }

    static void save() {
        if (!dirty) return;
        dirty = false;
        PlayerNames.background(() -> {
            List<Map.Entry<UUID, Verdict>> all = new ArrayList<>(VERDICTS.entrySet());
            all.sort((a, b) -> Long.compare(b.getValue().at(), a.getValue().at()));
            all.subList(Math.min(MAX, all.size()), all.size()).forEach(e -> VERDICTS.remove(e.getKey()));
            List<String> lines = new ArrayList<>();
            for (var e : all.subList(0, Math.min(MAX, all.size()))) {
                Verdict v = e.getValue();
                lines.add(e.getKey() + "\t" + v.name() + "\t" + (v.nicked() ? "1" : "0") + "\t" + v.at());
            }
            try {
                Files.createDirectories(file().getParent());
                Files.write(file(), lines, StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOGGER.warn("[Denicker] could not write the cache: {}", e.toString());
            }
        });
    }

    static void clearForTest() {
        VERDICTS.clear();
        dirty = false;
    }
}
