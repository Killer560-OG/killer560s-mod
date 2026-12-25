package com.killer560.hub.configversion;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Records which version last wrote this install's settings and runs the one-off fixes between that version and this one, so a
 * setting that moved or changed its meaning says so once, keyed to the version that changed it. A fix must be safe on settings
 * that never needed it; a fresh install runs nothing and only records the current version.
 */
public final class ConfigMigrations {

    private static final Logger LOGGER = ModLog.get("killer560smod-config");
    private static final Path STAMP =
            ModPaths.config("killer560smod-configversion.json");
    /** Any version from before the stamp existed, release 1.1.0 included: older than every fix. */
    private static final String BEFORE_STAMP = "0";

    /** One fix: the version that made it necessary, why it exists, and what it does. Settings from that version or newer do not get it. */
    public record Migration(String version, String reason, Runnable apply) {
    }

    /** Release "26.1.2 (final)" came out later under 1.1.0's number, so {@link #isBetween} cannot tell: {@link #applyBetween} is told. */
    private static final Migration FINAL_2612 = new Migration("1.1.0", "what release 26.1.2 (final) had on by default", Release110::carryOver2612);

    private static final List<Migration> MIGRATIONS = new ArrayList<>(List.of(FINAL_2612));

    static {
        // The builds after release 1.1.0 kept its number but do write the stamp, so only the release itself is older than this.
        MIGRATIONS.add(new Migration("1.1.0", "settings release 1.1.0 kept elsewhere, or had on by default", Release110::carryOver));
    }

    private ConfigMigrations() {
    }

    /** Registers a fix to run when an install moves onto {@code version}. Call before {@link #run()}. */
    public static void add(Migration m) {
        MIGRATIONS.add(m);
    }

    /** Runs anything this install has not run yet, then records the current version. Never throws into startup: a broken fix must not stop the mod loading. */
    public static void run() {
        String current = currentVersion();
        JsonObject stamp = ConfigJson.read(STAMP);
        String previous = readStamp(stamp);
        if (previous == null) {
            LOGGER.info("First run on {} - no config migrations needed", current);
        } else {
            // Later builds of that number write their Minecraft version too, and those from before they did have shown the tour.
            applyBetween(previous, current, previous.equals(FINAL_2612.version()) && !stamp.has("minecraft")
                    && !Files.exists(ModPaths.config("killer560smod-intro.json")));
        }
        writeStamp(current);
    }

    /** A profile written by mod version {@code profileVersion} (null if it predates profile versions) for {@code minecraft} was just copied over the live files: runs every fix that version had not seen, like {@link #run()}, and says whether there was one. Never throws. */
    public static boolean runForProfile(String profileVersion, String minecraft) {
        return applyBetween(profileVersion == null ? BEFORE_STAMP : profileVersion, currentVersion(), "26.1.2".equals(minecraft));
    }

    private static boolean applyBetween(String from, String to, boolean final2612) {
        boolean any = false;
        for (Migration m : MIGRATIONS) {
            try {
                if (m == FINAL_2612 ? final2612 : isBetween(m.version(), from, to)) {
                    LOGGER.info("Settings from version {}, now on {}: applying the {} fix ({})", from, to, m.version(), m.reason());
                    any = true;
                    m.apply().run();
                }
            } catch (Throwable t) {
                LOGGER.error("Config migration for {} failed ({}) - continuing", m.version(), m.reason(), t);
            }
        }
        return any;
    }

    /** Whether {@code version} is newer than {@code from} and no newer than {@code to}. A version that is not a number throws. */
    private static boolean isBetween(String version, String from, String to) throws VersionParsingException {
        // Typed as Version, not SemanticVersion: that one's own compareTo is a deprecated overload.
        Version v = SemanticVersion.parse(version);
        return v.compareTo(SemanticVersion.parse(from)) > 0 && v.compareTo(SemanticVersion.parse(to)) <= 0;
    }

    /**
     * Called before {@link ModPaths#migrateAll()} empties the config root: release 1.1.0 wrote no stamp, so its install would pass for a
     * fresh one. It is known by the GIF folder it made there at every start, a place no later build uses.
     */
    public static void stampOldInstall(Path configDir) {
        if (readStamp(ConfigJson.read(STAMP)) == null && Files.isDirectory(configDir.resolve("killer560smod-gifs"))) {
            writeStamp(BEFORE_STAMP);
        }
    }

    /** The version the last run wrote, or null if this install has never recorded one. */
    private static String readStamp(JsonObject stamp) {
        String v = ConfigJson.getString(stamp, "lastVersion", "");
        return v.isBlank() ? null : v;
    }

    private static void writeStamp(String version) {
        JsonObject o = new JsonObject();
        o.addProperty("lastVersion", version);
        o.addProperty("minecraft", String.valueOf(com.killer560.hub.autoupdate.BuildInfo.minecraft()));
        o.addProperty("lastRunEpochMillis", System.currentTimeMillis());
        ConfigJson.write(STAMP, o);
    }

    /** Read from the loader rather than hardcoded, so it cannot drift from gradle.properties. */
    public static String currentVersion() {
        return FabricLoader.getInstance().getModContainer("killer560smod")
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }
}
