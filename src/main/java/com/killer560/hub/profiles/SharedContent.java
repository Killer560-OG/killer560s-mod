package com.killer560.hub.profiles;

import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One-time fold of every profile's saved copy of shared content (ProfileData.SHARED_NAMES) into the live files: a file missing
 * live is copied in; a live file always wins and nothing is written beside it. Nothing is deleted.
 */
public final class SharedContent {

    private static final Logger LOGGER = ModLog.get("killer560smod-profiles");

    /** Written once the fold ran, so it never runs twice. */
    public static final String MARKER = "shared-content-merged-v1.txt";

    /** Written once the second fold (Position Messages, Class Overrides, Cringe lines) ran. */
    public static final String MARKER2 = "shared-content-merged-v2.txt";

    /** AP3's default chains file inside its folder. */
    public static final String AP3_DEFAULT_FILE = "default.json";

    private SharedContent() {
    }

    /** Folds every profile under {@code profilesDir} in, once. Returns the number of files copied into the live tree. */
    public static int mergeOnce(Path profilesDir) {
        Path marker = profilesDir.resolve(MARKER);
        if (!Files.isDirectory(profilesDir) || Files.exists(marker)) return 0;
        int copied = 0;
        List<Path> profiles = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(profilesDir, Files::isDirectory)) {
            stream.forEach(profiles::add);
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not list profiles for the shared-content merge", e);
            return 0;
        }
        profiles.sort(null);
        for (Path profile : profiles) {
            String profileName = profile.getFileName().toString();
            for (String key : ProfileData.SHARED_NAMES) {
                String name = ModPaths.PREFIX + key;
                // AP3's pre-folder file goes where the store reads it, as its default chains file.
                Path live = key.equals("ap3.json")
                        ? ModPaths.config(ModPaths.PREFIX + "ap3").resolve(AP3_DEFAULT_FILE)
                        : ModPaths.config(name);
                // A folder sits in data/, a flat .json file at the profile's top level (a format-1 profile kept it there).
                for (Path saved : List.of(profile.resolve(ProfileData.DATA_DIR).resolve(name), profile.resolve(name))) {
                    copied += fold(saved, live, profileName);
                }
            }
        }
        try {
            Files.writeString(marker, "Shared content of every profile was folded into the live files; see the log.\n");
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not write {}", marker, e);
        }
        LOGGER.info("[Profiles] Shared content: folded {} file(s) from {} profile(s) into the live files", copied,
                profiles.size());
        return copied;
    }

    /**
     * Once per instance: Class Overrides picks and Cringe lines that only a profile's copy holds join the shared ones (what
     * is live wins, the copies stay in their folders). Position Messages fold their own list on first load
     * (PosmsgConfig). Returns what was added.
     */
    public static int mergeV2(Path profilesDir) {
        Path marker = profilesDir.resolve(MARKER2);
        if (!Files.isDirectory(profilesDir) || Files.exists(marker)) return 0;
        List<Path> picks = new ArrayList<>();
        List<Path> cringe = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(profilesDir, Files::isDirectory)) {
            for (Path p : stream) {
                Path pk = p.resolve(ModPaths.PREFIX + "classoverrides.json");
                if (Files.isRegularFile(pk)) picks.add(pk);
                Path cl = p.resolve(ProfileData.DATA_DIR).resolve(ModPaths.PREFIX + "cringe").resolve("cringe-lines.txt");
                if (Files.isRegularFile(cl)) cringe.add(cl);
            }
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not list profiles for the second shared-content merge", e);
            return 0;
        }
        picks.sort(null);
        cringe.sort(null);
        int addedPicks = 0;
        if (!picks.isEmpty() && com.killer560.hub.modules.Modules.installed("leapmenu")) {
            addedPicks = com.killer560.hub.leapmenu.LeapMenuConfig.foldLegacyPicks(picks);
        }
        int addedLines = 0;
        if (!cringe.isEmpty() && com.killer560.hub.modules.Modules.installed("cringe")) {
            addedLines = com.killer560.hub.cringe.CringeLines.foldIn(cringe);
        }
        try {
            Files.writeString(marker, "Class Overrides and Cringe lines of every profile were folded into the shared ones; see the log.\n");
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not write {}", marker, e);
        }
        LOGGER.info("[Profiles] Shared content: {} class pick(s) from {} profile copy(ies) and {} cringe line(s) from {} were added",
                addedPicks, picks.size(), addedLines, cringe.size());
        return addedPicks + addedLines;
    }

    private static int fold(Path saved, Path live, String profile) {
        if (Files.isRegularFile(saved)) {
            return copyKeeping(saved, live, profile);
        }
        if (!Files.isDirectory(saved)) return 0;
        int copied = 0;
        try (var walk = Files.walk(saved)) {
            for (Path f : walk.filter(Files::isRegularFile).toList()) {
                String rel = saved.relativize(f).toString();
                if (ProfileData.isExcludedFileName(f.getFileName().toString())) continue;
                copied += copyKeeping(f, live.resolve(rel), profile);
            }
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not read {}", saved, e);
        }
        return copied;
    }

    /** Copies {@code from} to {@code to} when nothing is there yet; a live file is never touched. Returns 1 when copied. */
    private static int copyKeeping(Path from, Path to, String profile) {
        try {
            if (Files.exists(to)) {
                if (!sameBytes(from, to)) {
                    LOGGER.info("[Profiles] Shared content: kept the live {}; profile \"{}\"'s different copy stays in its folder",
                            to.getFileName(), profile);
                }
                return 0;
            }
            Files.createDirectories(to.getParent());
            Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES);
            return 1;
        } catch (IOException e) {
            LOGGER.warn("[Profiles] could not fold {} into {}", from, to, e);
            return 0;
        }
    }

    private static boolean sameBytes(Path a, Path b) throws IOException {
        return Files.size(a) == Files.size(b) && Arrays.equals(Files.readAllBytes(a), Files.readAllBytes(b));
    }
}
