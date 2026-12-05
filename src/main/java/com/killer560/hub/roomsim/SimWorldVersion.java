package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModPaths;

import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.killer560.hub.util.ModLog;

/**
 * Remembers which shape the sim world on disk was generated in, so the one-time deletion of an old superflat world
 * happens once, not on every open. A flag rather than reading the generator back (which means loading the level).
 * Deleting is safe since everything in the sim world is rebuilt from the room library.
 */
public final class SimWorldVersion {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    private static final Path FILE =
            ModPaths.config("killer560smod-sim-world.txt");

    /** Bumped when the world has to be regenerated for a reason a rebuild cannot fix. 1 = void world. */
    private static final int CURRENT = 1;

    private SimWorldVersion() {
    }

    public static boolean isVoidWorld() {
        try {
            if (!Files.exists(FILE)) return false;
            return Integer.parseInt(Files.readString(FILE, StandardCharsets.UTF_8).trim()) >= CURRENT;
        } catch (Exception e) {
            // Unreadable means unknown, and unknown means regenerate (a wasted rebuild costs seconds).
            return false;
        }
    }

    public static void markVoidWorld() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, String.valueOf(CURRENT), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("Could not record the sim world version - it may be regenerated again next time", e);
        }
    }
}
