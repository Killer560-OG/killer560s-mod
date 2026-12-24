package com.killer560.hub.shorts;

import com.killer560.hub.util.HiddenProcess;
import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Finds Microsoft Edge (preferred) or Google Chrome, prepares the dedicated Shorts profile, and builds the
 * app-mode command line. Everything here blocks (file IO, reg.exe, process start) - background thread only.
 */
final class BrowserLauncher {

    static final String SHORTS_URL = "https://www.youtube.com/shorts";

    private BrowserLauncher() {
    }

    static Path profileDir() { return ModPaths.config("killer560smod-shorts-profile"); }

    /** @return absolute path to msedge.exe/chrome.exe, or null if neither is installed. */
    static Path findBrowser(Logger log) {
        String pf86 = envOr("ProgramFiles(x86)", "C:\\Program Files (x86)");
        String pf = envOr("ProgramFiles", "C:\\Program Files");
        String local = System.getenv("LOCALAPPDATA");

        List<Path> candidates = new ArrayList<>();
        candidates.add(Path.of(pf86, "Microsoft", "Edge", "Application", "msedge.exe"));
        candidates.add(Path.of(pf, "Microsoft", "Edge", "Application", "msedge.exe"));
        if (local != null) {
            candidates.add(Path.of(local, "Microsoft", "Edge", "Application", "msedge.exe"));
        }
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) return p;
        }
        Path reg = registryAppPath("msedge.exe", log);
        if (reg != null) return reg;

        candidates.clear();
        candidates.add(Path.of(pf, "Google", "Chrome", "Application", "chrome.exe"));
        candidates.add(Path.of(pf86, "Google", "Chrome", "Application", "chrome.exe"));
        if (local != null) {
            candidates.add(Path.of(local, "Google", "Chrome", "Application", "chrome.exe"));
        }
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) return p;
        }
        return registryAppPath("chrome.exe", log);
    }

    private static String envOr(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }

    /** Reads HKLM/HKCU "App Paths\<exe>" default value via reg.exe (no jna-platform Advapi32 available). */
    private static Path registryAppPath(String exe, Logger log) {
        for (String hive : new String[]{"HKLM", "HKCU"}) {
            String key = hive + "\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\" + exe;
            try {
                Path regLog = Files.createTempFile("killer560smod-reg-", ".log");
                String out;
                try {
                    if (HiddenProcess.run(List.of("reg.exe", "query", key, "/ve"), Map.of(), regLog, 3_000L) < 0) continue;
                    out = Files.readString(regLog, StandardCharsets.UTF_8);
                } finally {
                    Files.deleteIfExists(regLog);
                }
                for (String line : out.split("\n")) {
                    int idx = line.indexOf("REG_SZ");
                    if (idx >= 0) {
                        String value = line.substring(idx + "REG_SZ".length()).trim().replace("\"", "");
                        if (!value.isEmpty() && Files.isRegularFile(Path.of(value))) {
                            log.info("[Shorts] Found {} via registry {}.", exe, key);
                            return Path.of(value);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static final int MAX_URL_LENGTH = 2048;

    /**
     * The custom URL field as an address a browser command line can take: https when it names no scheme, else http or
     * https, with a host and no user part, in plain ASCII without quotes or spaces. Checked at every launch, since the
     * saved text can come from anywhere. Null when it is blank or anything else.
     */
    static String normalizeUrl(String raw) {
        if (raw == null) return null;
        String v = raw.strip();
        // half of a letter pair has no ASCII form: toASCIIString throws on it
        if (v.isEmpty() || v.length() > MAX_URL_LENGTH || !StandardCharsets.UTF_8.newEncoder().canEncode(v)) return null;
        try {
            URI u = new URI(v.matches("(?i)^[a-z][a-z0-9+.-]*://.*") ? v : "https://" + v);
            boolean web = "https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme());
            return web && u.getHost() != null && u.getRawUserInfo() == null ? u.toASCIIString() : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    static List<String> buildCommand(Path exe, Path profile, int x, int y, int w, int h, ShortsConfig.Theme theme,
                                      int zoomPercent, String url) {
        List<String> cmd = new ArrayList<>();
        cmd.add(exe.toString());
        cmd.add("--app=" + url);
        // Sets the native theme before first paint to avoid a flash; Chromium ignores switches it does not know.
        // The CDP prefers-color-scheme emulation ShortsFeature applies after connecting is what guarantees the
        // result. SYSTEM adds nothing. Amber is a dark page, so it takes the dark first paint.
        if (theme == ShortsConfig.Theme.DARK || theme == ShortsConfig.Theme.AMBER) {
            cmd.add("--force-dark-mode");
        } else if (theme == ShortsConfig.Theme.LIGHT) {
            cmd.add("--force-light-mode");
        }
        cmd.add("--user-data-dir=" + profile.toAbsolutePath());
        // 0 = let the browser pick a free port and write it to <profile>/DevToolsActivePort (no port race).
        cmd.add("--remote-debugging-port=0");
        cmd.add("--window-size=" + Math.max(200, w) + "," + Math.max(200, h));
        cmd.add("--window-position=" + x + "," + y);
        cmd.add("--no-first-run");
        cmd.add("--no-default-browser-check");
        cmd.add("--disable-session-crashed-bubble");
        cmd.add("--hide-crash-restore-bubble");
        cmd.add("--autoplay-policy=no-user-gesture-required");
        cmd.add("--disable-backgrounding-occluded-windows");
        // Edge-only (Chrome ignores unknown switches): don't relaunch through the compat layer, which would
        // change the browser process id out from under us.
        cmd.add("--edge-skip-compat-layer-relaunch");
        // No CDP command live-changes page zoom, so zoom is a device scale factor set at launch (not live).
        if (zoomPercent != 100) {
            double factor = Math.max(0.5, Math.min(2.0, zoomPercent / 100.0));
            cmd.add("--force-device-scale-factor=" + factor);
        }
        return cmd;
    }

    /** Plain, decorated (non {@code --app}) window on the Shorts profile, for signing in by hand, never driven over
     *  CDP. If the overlay is running on this profile, Chromium's single-instance handoff opens a new window in it. */
    static List<String> buildSignInCommand(Path exe, Path profile, String url) {
        List<String> cmd = new ArrayList<>();
        cmd.add(exe.toString());
        cmd.add("--user-data-dir=" + profile.toAbsolutePath());
        cmd.add("--no-first-run");
        cmd.add("--no-default-browser-check");
        cmd.add(url);
        return cmd;
    }

    /** Marks the profile as cleanly exited so no "Restore pages?" bubble appears after a forced kill. */
    static void markProfileExitedCleanly(Path profile, Logger log) {
        Path prefs = profile.resolve("Default").resolve("Preferences");
        if (!Files.isRegularFile(prefs)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(prefs, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject profileObj = root.has("profile") && root.get("profile").isJsonObject()
                    ? root.getAsJsonObject("profile") : new JsonObject();
            boolean changed = !profileObj.has("exit_type") || !"Normal".equals(profileObj.get("exit_type").getAsString())
                    || !profileObj.has("exited_cleanly") || !profileObj.get("exited_cleanly").getAsBoolean();
            if (!changed) return;
            profileObj.addProperty("exit_type", "Normal");
            profileObj.addProperty("exited_cleanly", true);
            root.add("profile", profileObj);
            Gson gson = new GsonBuilder().disableHtmlEscaping().create();
            Files.writeString(prefs, gson.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[Shorts] Couldn't patch profile Preferences ({}), continuing.", e.toString());
        }
    }

    /** @return the port from &lt;profile&gt;/DevToolsActivePort, or -1. */
    static int readDevToolsPort(Path profile) {
        Path f = profile.resolve("DevToolsActivePort");
        try {
            if (!Files.isRegularFile(f)) return -1;
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            if (lines.isEmpty()) return -1;
            int port = Integer.parseInt(lines.get(0).trim());
            return port > 0 && port < 65536 ? port : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** @return line 2 of &lt;profile&gt;/DevToolsActivePort ("/devtools/browser/&lt;id&gt;"), or null. */
    static String readDevToolsBrowserPath(Path profile) {
        try {
            List<String> lines = Files.readAllLines(profile.resolve("DevToolsActivePort"), StandardCharsets.UTF_8);
            return lines.size() >= 2 && !lines.get(1).isBlank() ? lines.get(1).trim() : null;
        } catch (Exception e) {
            return null;
        }
    }

    static void deleteDevToolsPortFile(Path profile) {
        try {
            Files.deleteIfExists(profile.resolve("DevToolsActivePort"));
        } catch (Exception ignored) {
        }
    }
}
