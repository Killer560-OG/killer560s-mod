package com.killer560.hub.util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** The one place that reads the operating system; pure helpers take the name so a test can fake any OS. */
public final class Platform {
    private static final String OS = System.getProperty("os.name", "");

    private Platform() { }

    public static boolean windows(String osName) { return osName.toLowerCase(Locale.ROOT).startsWith("windows"); }

    public static boolean mac(String osName) { return osName.toLowerCase(Locale.ROOT).startsWith("mac"); }

    public static boolean isWindows() { return windows(OS); }

    public static boolean isMac() { return mac(OS); }

    /** A launcher's per-user data folder: %APPDATA%, ~/Library/Application Support or $XDG_DATA_HOME (~/.local/share). */
    public static Path dataHome(String osName, String home, String appData, String xdgDataHome) {
        if (windows(osName)) return Path.of(appData != null && !appData.isBlank() ? appData : home);
        if (mac(osName)) return Path.of(home, "Library", "Application Support");
        return xdgDataHome != null && !xdgDataHome.isBlank() ? Path.of(xdgDataHome) : Path.of(home, ".local", "share");
    }

    public static Path dataHome() {
        return dataHome(OS, System.getProperty("user.home"), System.getenv("APPDATA"), System.getenv("XDG_DATA_HOME"));
    }

    /**
     * A command-line tool by name. Windows and a PATH hit keep the bare name; on macOS and Linux a game started from a
     * launcher or the Dock has no Homebrew/Snap/Flatpak folders on its PATH, so those are searched too.
     */
    public static String tool(String name) {
        if (isWindows()) return name;
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(":")) {
                if (!dir.isBlank() && Files.isExecutable(Path.of(dir, name))) return name;
            }
        }
        for (String dir : new String[]{"/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/snap/bin",
                "/var/lib/flatpak/exports/bin", System.getProperty("user.home") + "/.nix-profile/bin"}) {
            Path p = Path.of(dir, name);
            if (Files.isExecutable(p)) return p.toString();
        }
        return name;
    }
}
