package com.killer560.hub.configversion;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Records which build last wrote this install's config and runs one-off fixes when that changes, so a setting whose
 * meaning changes can say so once, keyed to the version that changed it. A migration must be safe to run on a config
 * that has never seen it; a fresh install writes the current version and runs nothing.
 */
public final class ConfigMigrations {

    private static final Logger LOGGER = ModLog.get("killer560smod-config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path STAMP =
            ModPaths.config("killer560smod-configversion.json");

    /** One fix: the version it belongs to, why it exists, and what it does. */
    public record Migration(String version, String reason, Runnable apply) {
    }

    private static final List<Migration> MIGRATIONS = new ArrayList<>();

    static {
        // The align tolerance key rename (alignToleranceExact -> alignToleranceV3) predates this list; it is recorded
        // here as a do-nothing example of the shape of a migration.
        MIGRATIONS.add(new Migration("1.1.0",
                "align tolerance stored under a key whose reader ignored it; handled by renaming the key",
                () -> { }));
    }

    private ConfigMigrations() {
    }

    /** Registers a fix to run when an install moves onto {@code version}. Call before {@link #run()}. */
    public static void add(Migration m) {
        MIGRATIONS.add(m);
    }

    /** Runs anything this install has not run yet, then records the current version. Never throws into startup: a broken migration must not stop the mod loading. */
    public static void run() {
        String current = currentVersion();
        String previous = readStamp();
        try {
            if (previous == null) {
                // Fresh install: defaults are correct, so just stamp it, or every migration would run against a config that never had the problem.
                LOGGER.info("First run on {} - no config migrations needed", current);
            } else if (!previous.equals(current)) {
                LOGGER.info("Config was last written by {}, now on {} - checking migrations", previous, current);
                for (Migration m : MIGRATIONS) {
                    if (m.version().equals(previous)) {
                        continue; // already the version that wrote it
                    }
                    try {
                        m.apply().run();
                    } catch (Throwable t) {
                        LOGGER.error("Config migration for {} failed ({}) - continuing", m.version(), m.reason(), t);
                    }
                }
            }
            writeStamp(current);
        } catch (Throwable t) {
            LOGGER.error("Config version check failed - continuing without it", t);
        }
    }

    /** A profile written by mod version {@code profileVersion} (null if it predates profile versions) was just copied over the live files: runs every migration that version had not seen, like {@link #run()}. Never throws. */
    public static void runForProfile(String profileVersion) {
        String current = currentVersion();
        if (current.equals(profileVersion)) {
            return;
        }
        for (Migration m : MIGRATIONS) {
            if (m.version().equals(profileVersion)) {
                continue;
            }
            try {
                m.apply().run();
            } catch (Throwable t) {
                LOGGER.error("Config migration for {} failed on a loaded profile ({}) - continuing", m.version(),
                        m.reason(), t);
            }
        }
    }

    /** What the last run wrote, or null if this install has never recorded one. */
    public static String readStamp() {
        if (!Files.exists(STAMP)) {
            return null;
        }
        try {
            JsonObject o = JsonParser.parseString(Files.readString(STAMP, StandardCharsets.UTF_8)).getAsJsonObject();
            String v = ConfigJson.getString(o, "lastVersion", null);
            return v == null || v.isBlank() ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeStamp(String version) {
        try {
            Files.createDirectories(STAMP.getParent());
            JsonObject o = new JsonObject();
            o.addProperty("lastVersion", version);
            o.addProperty("lastRunEpochMillis", System.currentTimeMillis());
            Files.writeString(STAMP, GSON.toJson(o), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("Could not record the config version", e);
        }
    }

    /** Read from the loader rather than hardcoded, so it cannot drift from gradle.properties. */
    public static String currentVersion() {
        return FabricLoader.getInstance().getModContainer("killer560smod")
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }
}
