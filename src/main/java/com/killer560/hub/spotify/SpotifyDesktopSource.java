package com.killer560.hub.spotify;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Reads what is playing from the Spotify desktop app's window title ({@code Artist - Title} while playing, plain
 * {@code Spotify} / {@code Spotify Premium} when paused). The title has no clock and names only the first artist; the
 * position, length and cover come from {@link SpotifyMediaSession}. Desktop app on this PC only.
 *
 * <p>The JDK's {@link ProcessHandle} finds the {@code Spotify.exe} process ids and JNA reads top-level window titles by
 * process id (not window class, which every Electron app shares). Every JNA call sits behind {@link Win}, loaded only on
 * Windows on first use; any {@link Throwable} from loading it turns the source off.
 */
public final class SpotifyDesktopSource {

    /** Titles Spotify shows when nothing is playing. Lower-cased before comparison. */
    private static final Set<String> IDLE_TITLES = Set.of(
            "spotify", "spotify premium", "spotify free", "spotify - web player");

    /** Titles Spotify shows while an advert plays (not "nothing playing"). */
    private static final Set<String> AD_TITLES = Set.of("advertisement", "spotify advertisement");

    private volatile String reason = "";

    public String displayName() { return "Spotify App"; }

    public boolean available() {
        if (!Win.supported()) {
            reason = Win.why();
            return false;
        }
        if (Win.cachedWindowAlive()) {
            reason = "";
            return true;
        }
        if (spotifyPids().isEmpty()) {
            reason = "Spotify is not running on this PC";
            return false;
        }
        reason = "";
        return true;
    }

    public String unavailableReason() { return reason; }

    /**
     * What Spotify is doing; never null, never throws (a failure reads as paused). While the cached window handle is
     * alive it is trusted outright: reading it is far cheaper than walking the process table (57 ms).
     */
    public NowPlaying fetch() {
        try {
            String title = Win.cachedTitle();
            if (title == null) {
                Set<Long> pids = spotifyPids();
                if (pids.isEmpty()) {
                    reason = "Spotify is not running on this PC";
                    return NowPlaying.paused();
                }
                title = Win.titleOfProcess(pids);
            }
            if (title == null || title.isBlank()) {
                // Minimized to tray on some builds.
                return NowPlaying.paused();
            }
            String lower = title.toLowerCase(Locale.ROOT);
            if (AD_TITLES.contains(lower)) return NowPlaying.ad();
            if (IDLE_TITLES.contains(lower)) return NowPlaying.paused();
            // Split on the FIRST " - ": a title is likelier to contain one than an artist name.
            int dash = title.indexOf(" - ");
            if (dash <= 0 || dash + 3 >= title.length()) return NowPlaying.track("", title.trim());
            return NowPlaying.track(title.substring(0, dash).trim(), title.substring(dash + 3).trim());
        } catch (Throwable t) {
            // Throwable: a missing or mismatched JNA is a LinkageError.
            SpotifyLyricsFeature.LOGGER.warn("Could not read the Spotify window: {}", String.valueOf(t));
            reason = "could not read the Spotify window";
            return NowPlaying.paused();
        }
    }

    private static volatile Set<Long> cachedPids = Set.of();
    private static volatile long cachedPidsAtMs;

    private static final long PID_CACHE_MS = 15_000;

    /**
     * Process ids of every running {@code Spotify.exe}. {@link ProcessHandle#allProcesses()} takes ~57 ms, too much for a
     * 250 ms poll, so {@link #fetch()} avoids it with a live window and the result is cached for {@value #PID_CACHE_MS} ms.
     */
    private static Set<Long> spotifyPids() {
        long now = System.currentTimeMillis();
        Set<Long> cached = cachedPids;
        if (now - cachedPidsAtMs < PID_CACHE_MS) return cached;
        Set<Long> pids = new HashSet<>();
        try {
            ProcessHandle.allProcesses().forEach(ph -> {
                String command = ph.info().command().orElse("");
                String lower = command.toLowerCase(Locale.ROOT).replace('\\', '/');
                if (lower.endsWith("/spotify.exe") || lower.equals("spotify.exe")) {
                    pids.add(ph.pid());
                }
            });
        } catch (Throwable ignored) {
            // A process we cannot inspect is not Spotify's.
        }
        cachedPids = pids;
        cachedPidsAtMs = now;
        return pids;
    }

    /** The JNA half, in its own class so a client without JNA gets {@code supported() == false} instead of a NoClassDefFoundError. */
    private static final class Win {

        private static Boolean ok;
        private static String why = "";

        private Win() {
        }

        static synchronized boolean supported() {
            if (ok != null) return ok;
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (!os.contains("win")) {
                why = "reading the Spotify app only works on Windows";
                ok = false;
                return false;
            }
            try {
                Class.forName("com.sun.jna.platform.win32.User32");
                why = "";
                ok = true;
            } catch (Throwable t) {
                why = "this Minecraft build has no JNA, so the Spotify app cannot be read";
                ok = false;
            }
            return ok;
        }

        static String why() {
            supported();
            return why;
        }

        /** The window handle that answered last time, so the steady state is two syscalls rather than an enumeration. */
        private static com.sun.jna.platform.win32.WinDef.HWND cached;

        /**
         * The now-playing title among the process's visible top-level windows: an advert, else one with Spotify's
         * {@code " - "} separator, so a stray helper window cannot outvote the real one. A cached handle is trusted only
         * while its title is not idle (it may be a second window while the real one plays).
         */
        static String titleOfProcess(Set<Long> pids) {
            com.sun.jna.platform.win32.User32 user32 = com.sun.jna.platform.win32.User32.INSTANCE;
            com.sun.jna.platform.win32.WinDef.HWND hit = cached;
            if (hit != null) {
                String quick = titleOf(user32, hit, pids);
                if (quick != null && !IDLE_TITLES.contains(quick.toLowerCase(Locale.ROOT))) return quick;
            }
            java.util.List<String> titles = new java.util.ArrayList<>(2);
            java.util.List<com.sun.jna.platform.win32.WinDef.HWND> handles = new java.util.ArrayList<>(2);
            user32.EnumWindows((hwnd, data) -> {
                try {
                    if (!user32.IsWindowVisible(hwnd)) return true;
                    String title = titleOf(user32, hwnd, pids);
                    if (title != null) {
                        titles.add(title);
                        handles.add(hwnd);
                    }
                } catch (Throwable ignored) {
                }
                return true;
            }, null);
            String fallback = null;
            for (int i = 0; i < titles.size(); i++) {
                String title = titles.get(i);
                String lower = title.toLowerCase(Locale.ROOT);
                if (AD_TITLES.contains(lower)) {
                    cached = handles.get(i);
                    return title;
                }
                if (IDLE_TITLES.contains(lower)) {
                    if (fallback == null) {
                        fallback = title;
                        cached = handles.get(i);
                    }
                    continue;
                }
                if (title.contains(" - ")) {
                    cached = handles.get(i);
                    return title;
                }
                fallback = title;
                cached = handles.get(i);
            }
            return fallback;
        }

        /** Whether the handle we were reading is still a live window. */
        static boolean cachedWindowAlive() {
            try {
                com.sun.jna.platform.win32.WinDef.HWND hit = cached;
                return hit != null && com.sun.jna.platform.win32.User32.INSTANCE.IsWindow(hit);
            } catch (Throwable t) {
                return false;
            }
        }

        /** The cached window's title, or null (dead handle or idle title) to say "ask properly". */
        static String cachedTitle() {
            try {
                com.sun.jna.platform.win32.WinDef.HWND hit = cached;
                if (hit == null) return null;
                com.sun.jna.platform.win32.User32 user32 = com.sun.jna.platform.win32.User32.INSTANCE;
                if (!user32.IsWindow(hit)) {
                    cached = null;
                    return null;
                }
                char[] buffer = new char[512];
                int length = user32.GetWindowText(hit, buffer, buffer.length);
                if (length <= 0) return null;
                String title = new String(buffer, 0, length);
                return IDLE_TITLES.contains(title.toLowerCase(Locale.ROOT)) ? null : title;
            } catch (Throwable t) {
                return null;
            }
        }

        /** This window's title, or null when it is not Spotify's or has none. */
        private static String titleOf(com.sun.jna.platform.win32.User32 user32,
                                     com.sun.jna.platform.win32.WinDef.HWND hwnd, Set<Long> pids) {
            if (!user32.IsWindow(hwnd)) return null;
            com.sun.jna.ptr.IntByReference pid = new com.sun.jna.ptr.IntByReference();
            user32.GetWindowThreadProcessId(hwnd, pid);
            if (!pids.contains((long) (pid.getValue() & 0xFFFFFFFFL))) return null;
            // JNA's User32 already binds the wide variant behind GetWindowText.
            char[] buffer = new char[512];
            int length = user32.GetWindowText(hwnd, buffer, buffer.length);
            return length > 0 ? new String(buffer, 0, length) : null;
        }
    }
}
