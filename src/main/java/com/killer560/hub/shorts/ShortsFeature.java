package com.killer560.hub.shorts;

import com.killer560.hub.util.ExternalOpen;
import com.killer560.hub.util.Win32;
import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import com.killer560.hub.compat.McCompat;

/**
 * "YT Shorts" - YouTube Shorts in a companion browser window glued over Minecraft (no embedded browser: MCEF
 * has no 26.1.2 port).
 * <p>
 * How it works:
 * <ol>
 *   <li>{@link #launch()} starts Edge (or Chrome) in app mode on youtube.com/shorts with a dedicated profile in
 *       the Fabric config dir (log into YouTube there once; it persists) and {@code --remote-debugging-port=0}.
 *       The browser writes its chosen DevTools port to {@code <profile>/DevToolsActivePort}.</li>
 *   <li>A background thread connects to the page over the Chrome DevTools Protocol and finds the browser's
 *       top-level {@code Chrome_WidgetWin_1} window (by process id, or by temporarily setting a unique
 *       {@code document.title} when that's ambiguous).</li>
 *   <li>On the client thread the window gets Minecraft as its OWNER (GWLP_HWNDPARENT: stays above Minecraft,
 *       minimizes with it, no taskbar button), its frame styles stripped, and every tick it's repositioned
 *       over Minecraft's client area with SWP_NOACTIVATE (never steals focus). App mode's own title bar is
 *       cropped away with a window region, using insets measured from the page's
 *       innerWidth/innerHeight/devicePixelRatio vs the real window rect.</li>
 *   <li>Keybinds send CDP {@code Input.dispatchKeyEvent}/{@code Runtime.evaluate} to the page - no focus
 *       change, so you keep playing.</li>
 * </ol>
 * Windows (64-bit) only; everything that can block runs on the single "killer560smod-shorts" thread.
 */
public final class ShortsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-shorts");
    private static final String CHAT = "Video Browser";

    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-shorts");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();

    private static final AtomicInteger generation = new AtomicInteger();
    private static final AtomicBoolean shutdownDone = new AtomicBoolean();
    private static final AtomicBoolean measureScheduled = new AtomicBoolean();
    private static volatile boolean launching;
    private static volatile ProcessHandle browserProcess;
    private static volatile int devToolsPort = -1;
    private static volatile CdpClient cdp;
    private static volatile long browserHwnd;
    private static volatile long mcHwnd;
    /** Window-rect pixels to crop off the browser window: left, top, right, bottom. */
    private static volatile int[] insets = {0, 0, 0, 0};

    private static long attachedHwnd;
    private static boolean shown;
    private static int[] lastWindowRect;
    private static int[] lastRegion;
    private static int appliedOpacity = -1;
    private static int ticks;
    private static boolean refocusMcOnAttach;
    private static boolean pausedByHide;
    private static final boolean[] keyWasDown = new boolean[5];

    // Edit Window + DVD placement (client thread only)
    private static boolean editMode;
    private static boolean dvdInitialized;
    private static float dvdX, dvdY, dvdVx, dvdVy;
    private static int dvdW, dvdH;
    private static long dvdLastUpdateMs;
    private static final float DVD_SPEED_PX_PER_SEC = 85f;

    private static Boolean supported;
    private static String unsupportedReason = "";

    private ShortsFeature() {
    }

    public static void register() {
        ShortsConfig.getInstance();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ShortsFeature.tick", ShortsFeature::tick));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdownNow("client stopping"));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> shutdownNow("JVM shutdown"), "killer560smod-shorts-exit"));
    }

    // Support / status

    /** Windows 64-bit with JNA's user32/gdi32 loadable. Cached after the first call. */
    public static synchronized boolean isSupported() {
        if (supported == null) {
            String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
            if (!com.killer560.hub.util.Platform.isWindows()) {
                supported = false;
                unsupportedReason = "Video Browser only works on Windows (it drives an Edge/Chrome window).";
            } else if (!arch.contains("64")) {
                supported = false;
                unsupportedReason = "Video Browser needs 64-bit Java.";
            } else {
                Throwable err = Win32.ensureLoaded();
                supported = err == null;
                if (err != null) {
                    unsupportedReason = "Video Browser couldn't load Windows APIs (" + err.getClass().getSimpleName() + ").";
                    LOGGER.error("[Shorts] Failed to load user32/gdi32 via JNA - feature disabled.", err);
                }
            }
            if (!supported) {
                LOGGER.info("[Shorts] Feature unavailable: {}", unsupportedReason);
            }
        }
        return supported;
    }

    public static String getUnsupportedReason() { return unsupportedReason; }

    public static boolean isRunning() {
        ProcessHandle ph = browserProcess;
        return browserHwnd != 0 || (ph != null && ph.isAlive());
    }

    /** One-line status for the settings tab. */
    public static String statusText() {
        if (launching) return "Launching...";
        if (browserHwnd != 0) {
            CdpClient c = cdp;
            return c != null && c.isOpen() ? "Running" : "Running (controls disconnected)";
        }
        return isRunning() ? "Running (window not attached - try Relaunch)" : "Not running";
    }

    // Launch / close

    /** Launches (or relaunches) the Shorts browser. Client thread. */
    public static void launch() {
        if (!isSupported()) {
            ModChat.send(CHAT, ModChat.bad(unsupportedReason));
            return;
        }
        if (launching) {
            ModChat.send(CHAT, ModChat.text("Already launching..."));
            return;
        }
        Minecraft client = Minecraft.getInstance();
        ShortsConfig cfg = ShortsConfig.getInstance();
        long mc = currentMcHwnd(client);
        int[] mcRect = mc != 0 ? Win32.clientRectOnScreen(mc) : null;
        int[] geom = mcRect != null && mcRect[2] > 0 && mcRect[3] > 0
                ? computeContentRect(cfg, mcRect) : new int[]{100, 100, 360, 640};

        boolean relaunch = isRunning();
        if (relaunch) {
            closeBrowser("relaunch", false);
        }
        refocusMcOnAttach = client.isWindowActive();
        insets = new int[]{0, 0, 0, 0};
        launching = true;
        int gen = generation.incrementAndGet();
        ModChat.send(CHAT, ModChat.text(relaunch ? "Relaunching browser..." : "Launching browser..."));
        EXEC.execute(() -> doLaunch(gen, geom));
    }

    /** Closes the browser if running. Any thread; the blocking part runs in the background. */
    public static void closeBrowser(String reason, boolean announce) {
        CdpClient c;
        ProcessHandle ph;
        int port;
        long h;
        synchronized (LOCK) {
            generation.incrementAndGet();
            launching = false;
            c = cdp;
            ph = browserProcess;
            port = devToolsPort;
            h = browserHwnd;
            cdp = null;
            browserProcess = null;
            devToolsPort = -1;
            browserHwnd = 0;
        }
        if (c == null && ph == null && h == 0) return;
        LOGGER.info("[Shorts] Closing browser ({}).", reason);
        if (announce) {
            ModChat.send(CHAT, ModChat.text("Browser closed."));
        }
        EXEC.execute(() -> shutdownBrowser(c, ph, port, 1500, 2500));
    }

    private static void shutdownNow(String reason) {
        if (!shutdownDone.compareAndSet(false, true)) return;
        CdpClient c;
        ProcessHandle ph;
        int port;
        synchronized (LOCK) {
            generation.incrementAndGet();
            launching = false;
            c = cdp;
            ph = browserProcess;
            port = devToolsPort;
            cdp = null;
            browserProcess = null;
            devToolsPort = -1;
            browserHwnd = 0;
        }
        if (c == null && ph == null) return;
        LOGGER.info("[Shorts] Closing browser on exit ({}).", reason);
        try {
            shutdownBrowser(c, ph, port, 800, 1200);
        } catch (Throwable t) {
            LOGGER.warn("[Shorts] Error closing browser on exit: {}", t.toString());
        }
    }

    /** Blocking: asks the browser to close via CDP Browser.close, then force-kills whatever is left. */
    private static void shutdownBrowser(CdpClient pageClient, ProcessHandle ph, int port, long closeWaitMs, long exitWaitMs) {
        boolean asked = false;
        // Only ask over CDP while the browser we launched is alive: if it died, that port could belong to something else.
        if (port > 0 && ph != null && ph.isAlive()) {
            asked = requestBrowserClose(port, null, closeWaitMs);
        }
        if (pageClient != null) {
            pageClient.close();
        }
        if (ph == null) return;
        if (asked) {
            try {
                ph.onExit().get(exitWaitMs, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
        }
        if (ph.isAlive()) {
            List<ProcessHandle> kids = ph.descendants().toList();
            ph.destroyForcibly();
            kids.forEach(ProcessHandle::destroyForcibly);
            LOGGER.info("[Shorts] Browser process {} force-killed ({} child processes).", ph.pid(), kids.size());
        } else {
            LOGGER.info("[Shorts] Browser process {} exited cleanly.", ph.pid());
        }
    }

    /** Connects to the browser-level DevTools endpoint and sends Browser.close. @return whether it was sent. */
    private static boolean requestBrowserClose(int port, String expectedBrowserPath, long waitMs) {
        try {
            String ws = CdpClient.findBrowserWebSocketUrl(port, 700);
            if (ws == null || (expectedBrowserPath != null && !ws.endsWith(expectedBrowserPath))) return false;
            CdpClient bc = CdpClient.connect(ws, () -> {
            });
            try {
                bc.send("Browser.close", null).get(waitMs, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
                // The browser usually drops the socket before replying - the command was still delivered.
            }
            bc.close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void doLaunch(int gen, int[] geom) {
        Process process = null;
        try {
            Path exe = BrowserLauncher.findBrowser(LOGGER);
            if (exe == null) {
                LOGGER.warn("[Shorts] Neither Microsoft Edge nor Google Chrome was found.");
                chatLater(ModChat.bad("Couldn't find Microsoft Edge or Google Chrome - install one and try again."));
                return;
            }
            Path profile = BrowserLauncher.profileDir();
            Files.createDirectories(profile);
            closeStaleInstance(profile);
            if (gen != generation.get()) return;
            BrowserLauncher.markProfileExitedCleanly(profile, LOGGER);
            BrowserLauncher.deleteDevToolsPortFile(profile);

            ShortsConfig launchCfg = ShortsConfig.getInstance();
            List<String> cmd = BrowserLauncher.buildCommand(exe, profile, geom[0], geom[1], geom[2], geom[3],
                    launchCfg.getTheme(), launchCfg.getZoomPercent(), resolveUrl(launchCfg));
            if (ExternalOpen.suppress(cmd)) return;
            LOGGER.info("[Shorts] Launching browser: {}", String.join(" ", cmd));
            process = new ProcessBuilder(cmd)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            long startedAt = System.currentTimeMillis();
            synchronized (LOCK) {
                if (gen != generation.get()) {
                    process.destroyForcibly();
                    return;
                }
                browserProcess = process.toHandle();
            }

            // 1) DevTools port (the browser writes it once its debugging server is up).
            int port = -1;
            while (System.currentTimeMillis() - startedAt < 20000 && gen == generation.get()) {
                port = BrowserLauncher.readDevToolsPort(profile);
                if (port > 0) break;
                if (!process.isAlive() && System.currentTimeMillis() - startedAt > 4000) break;
                Thread.sleep(100);
            }
            if (aborted(gen, process)) return;
            if (port > 0) {
                devToolsPort = port;
                connectCdp(gen, port, 10000);
            } else {
                LOGGER.warn("[Shorts] No DevTools port after launch (process alive: {}) - playback keybinds won't work.",
                        process.isAlive());
            }
            if (aborted(gen, process)) return;

            // 2) The browser's top-level window.
            long hwnd = findBrowserWindow(gen, process, 15000);
            if (aborted(gen, process)) return;
            if (hwnd == 0) {
                LOGGER.warn("[Shorts] Browser window not found within 15s (process alive: {}).", process.isAlive());
                chatLater(ModChat.bad("The browser started but its window wasn't found - try Relaunch. "
                        + "If a Shorts window is already open from before, close it first."));
                return;
            }
            int pid = Win32.processId(hwnd);
            synchronized (LOCK) {
                if (gen != generation.get()) return;
                if (pid != process.pid()) {
                    ProcessHandle.of(pid).ifPresent(h -> browserProcess = h);
                    LOGGER.info("[Shorts] Window belongs to pid {} (launched pid {}), tracking that process.", pid, process.pid());
                }
                browserHwnd = hwnd;
            }
            CdpClient c = cdp;
            chatLater(ModChat.good("Browser ready. "),
                    ModChat.dim(c != null && c.isOpen() ? "First time? Click the Shorts window and log into YouTube once."
                            : "Controls not connected - keybinds may not work."));
            scheduleInsetMeasure(800);
            // Volume is applied from connectCdp, not here. Wait 3 s: YouTube's app shell must exist before the
            // html[dark] nudge means anything (the media emulation was sent on connect).
            if (ShortsConfig.getInstance().getTheme() != ShortsConfig.Theme.SYSTEM) {
                EXEC.schedule(() -> runCommand("theme (launch)", cc -> applyThemeNow(cc, "launch")), 3, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOGGER.error("[Shorts] Launch failed.", e);
            chatLater(ModChat.bad("Launch failed: " + e.getMessage()));
        } finally {
            if (gen == generation.get()) {
                launching = false;
            }
        }
    }

    private static boolean aborted(int gen, Process process) {
        if (gen == generation.get()) return false;
        if (process != null && process.isAlive() && browserProcess == null) {
            process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        return true;
    }

    /** If a previous game session left the Shorts browser running (crash / taskkill), close it first -
     *  a second launch on the same profile would just hand off to it and exit. */
    private static void closeStaleInstance(Path profile) throws InterruptedException {
        int port = BrowserLauncher.readDevToolsPort(profile);
        String path = BrowserLauncher.readDevToolsBrowserPath(profile);
        if (port <= 0 || path == null) return;
        if (!requestBrowserClose(port, path, 1500)) return;
        LOGGER.info("[Shorts] Closed a leftover Shorts browser from a previous session (port {}).", port);
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            try {
                CdpClient.httpGet(port, "/json/version", 300);
            } catch (Exception gone) {
                break;
            }
            Thread.sleep(200);
        }
        Thread.sleep(500);
    }

    /** Blocking: connects the page-level CDP socket, retrying until timeout. */
    private static void connectCdp(int gen, int port, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String lastError = null;
        while (System.currentTimeMillis() < deadline && gen == generation.get()) {
            try {
                String ws = CdpClient.findPageWebSocketUrl(port);
                if (ws != null) {
                    AtomicReference<CdpClient> ref = new AtomicReference<>();
                    CdpClient client = CdpClient.connect(ws, () -> onCdpClosed(ref.get()));
                    ref.set(client);
                    synchronized (LOCK) {
                        if (gen != generation.get()) {
                            client.close();
                            return;
                        }
                        cdp = client;
                    }
                    // Emulation dies with the CDP session, so re-send the theme on every (re)connect. Own try/catch:
                    // a failure must not fall into the retry path and open a second client.
                    try {
                        applyThemeNow(client, "connect");
                    } catch (Exception e) {
                        LOGGER.warn("[Shorts] Theme apply on connect failed: {}", e.toString());
                    }
                    // Same reasoning: the page-side volume hook dies with the session, so reinstall it each connect.
                    try {
                        if (ShortsConfig.getInstance().getVolume() >= 0) installVolumeHookNow(client); // -1 = never touch: no in-page observer/poll
                    } catch (Exception e) {
                        LOGGER.warn("[Shorts] Volume hook install on connect failed: {}", e.toString());
                    }
                    // The Auto Scroll end watcher only counts; the client thread decides to act, so no reconnect is needed.
                    try {
                        persistScript(client, "ended", ENDED_HOOK_JS);
                        client.evaluate(ENDED_HOOK_JS);
                    } catch (Exception e) {
                        LOGGER.warn("[Shorts] End watcher install on connect failed: {}", e.toString());
                    }
                    return;
                }
                lastError = "no page target yet";
            } catch (Exception e) {
                lastError = e.toString();
            }
            Thread.sleep(250);
        }
        if (gen == generation.get()) {
            LOGGER.warn("[Shorts] CDP connection failed on port {}: {}", port, lastError);
        }
    }

    private static void onCdpClosed(CdpClient client) {
        synchronized (LOCK) {
            if (client == null || cdp != client) return;
            cdp = null;
        }
        LOGGER.info("[Shorts] CDP disconnected.");
        int gen = generation.get();
        int port = devToolsPort;
        if (port > 0) {
            EXEC.schedule(() -> {
                if (gen == generation.get() && cdp == null && browserHwnd != 0) {
                    try {
                        connectCdp(gen, port, 5000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }, 2, TimeUnit.SECONDS);
        }
    }

    /** Blocking: finds the launched browser's app window. Prefers a unique visible Chrome_WidgetWin_1 window
     *  owned by the launched process tree; otherwise tags the page title with a nonce over CDP and matches it. */
    private static long findBrowserWindow(int gen, Process process, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String nonce = "K560SHORTS-" + Long.toHexString(System.nanoTime());
        long lastNonceAt = 0;
        boolean nonceLogged = false;
        while (System.currentTimeMillis() < deadline && gen == generation.get()) {
            Set<Long> pids = new HashSet<>();
            if (process.isAlive()) {
                pids.add(process.pid());
                process.toHandle().descendants().forEach(p -> pids.add(p.pid()));
            }
            List<Long> windows = Win32.visibleChromeWindows();
            long unique = 0;
            int count = 0;
            for (long h : windows) {
                if (!pids.contains((long) Win32.processId(h)) || Win32.title(h).isEmpty()) continue;
                int[] r = Win32.windowRect(h);
                if (r == null || r[2] < 100 || r[3] < 100) continue;
                unique = h;
                count++;
            }
            if (count == 1) return unique;

            CdpClient c = cdp;
            if (c != null && c.isOpen()) {
                long now = System.currentTimeMillis();
                if (now - lastNonceAt > 1500) {
                    lastNonceAt = now;
                    if (!nonceLogged) {
                        LOGGER.info("[Shorts] {} candidate windows by pid - matching by page title instead.", count);
                        nonceLogged = true;
                    }
                    try {
                        c.evaluate("(()=>{const n='" + nonce + "';if(document.title!==n){window.__k560t=document.title;"
                                + "document.title=n;setTimeout(()=>{if(document.title===n)document.title=window.__k560t||'YouTube'},4000)}"
                                + "return true})()");
                    } catch (Exception ignored) {
                    }
                }
                for (long h : windows) {
                    if (Win32.title(h).contains(nonce)) return h;
                }
            }
            Thread.sleep(250);
        }
        return 0;
    }

    // Client tick: attach, place, show/hide, keybinds

    private static void tick(Minecraft client) {
        ShortsConfig cfg = ShortsConfig.getInstance();
        ticks++;
        if (cfg.isEnabled()) {
            pollKeys(client, cfg);
            if (cfg.isAutoScroll() && ticks % 10 == 0) {
                pollEnded();
            }
        }

        long h = browserHwnd;
        if (attachedHwnd != 0 && h != attachedHwnd) {
            detachLocal();
        }
        if (h == 0) {
            ProcessHandle ph = browserProcess;
            if (!launching && ph != null && ticks % 20 == 0 && !ph.isAlive()) {
                closeBrowser("process exited", false);
            }
            return;
        }
        if (!isSupported()) return;
        if (!cfg.isEnabled()) {
            closeBrowser("feature disabled", false);
            return;
        }
        Win32.User32 u = Win32.user32();
        try {
            if (!u.IsWindow(h)) {
                closeBrowser("window closed", true);
                return;
            }
            if (ticks % 10 == 0) {
                ProcessHandle ph = browserProcess;
                if (ph != null && !ph.isAlive()) {
                    closeBrowser("process exited", true);
                    return;
                }
            }
            if (attachedHwnd == 0 && !attach(client, h)) return;
            updatePlacement(client, cfg, u, h);
        } catch (Throwable t) {
            LOGGER.error("[Shorts] Window management failed - closing the browser.", t);
            closeBrowser("window management error", true);
        }
    }

    private static long currentMcHwnd(Minecraft client) {
        try {
            return client.getWindow() == null ? 0 : com.killer560.hub.compat.McWindow.win32Handle(client.getWindow());
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean attach(Minecraft client, long h) {
        long mc = currentMcHwnd(client);
        if (mc == 0) return false;
        mcHwnd = mc;
        Win32.User32 u = Win32.user32();
        u.ShowWindow(h, Win32.SW_HIDE);

        long style = u.GetWindowLongPtrW(h, Win32.GWL_STYLE);
        long newStyle = style & ~Win32.FRAME_STYLES;
        if (newStyle != style) {
            u.SetWindowLongPtrW(h, Win32.GWL_STYLE, newStyle);
        }
        long ex = u.GetWindowLongPtrW(h, Win32.GWL_EXSTYLE);
        long newEx = (ex & ~Win32.WS_EX_APPWINDOW) | Win32.WS_EX_TOOLWINDOW;
        if (newEx != ex) {
            u.SetWindowLongPtrW(h, Win32.GWL_EXSTYLE, newEx);
        }
        u.SetWindowLongPtrW(h, Win32.GWLP_HWNDPARENT, mc);
        u.SetWindowPos(h, 0, 0, 0, 0, 0, Win32.SWP_NOMOVE | Win32.SWP_NOSIZE | Win32.SWP_NOZORDER
                | Win32.SWP_NOACTIVATE | Win32.SWP_NOOWNERZORDER | Win32.SWP_FRAMECHANGED);
        boolean ownerOk = u.GetWindow(h, Win32.GW_OWNER) == mc;
        removeDwmBorder(h);

        attachedHwnd = h;
        shown = false;
        lastWindowRect = null;
        lastRegion = null;
        appliedOpacity = -1;
        pausedByHide = false;
        LOGGER.info("[Shorts] Attached window 0x{}: owner={} (Minecraft 0x{}), style 0x{} -> 0x{}, exstyle 0x{} -> 0x{}.",
                Long.toHexString(h), ownerOk ? "set" : "FAILED", Long.toHexString(mc),
                Long.toHexString(style), Long.toHexString(newStyle), Long.toHexString(ex), Long.toHexString(newEx));
        if (refocusMcOnAttach) {
            refocusMcOnAttach = false;
            com.killer560.hub.compat.McWindow.focus(client.getWindow());
        }
        return true;
    }

    /** Windows 11 draws a thin DWM accent border around every top-level window, independent of the stripped WS_*
     *  styles. Best-effort: does nothing on Windows 10 (no DWMWA_BORDER_COLOR) or if dwmapi failed to load. */
    private static void removeDwmBorder(long h) {
        Win32.Dwmapi dwm = Win32.dwmapi();
        if (dwm == null) return;
        try {
            dwm.DwmSetWindowAttribute(h, Win32.DWMWA_BORDER_COLOR, new int[]{Win32.DWMWA_COLOR_NONE}, 4);
        } catch (Throwable ignored) {
        }
    }

    private static void detachLocal() {
        attachedHwnd = 0;
        shown = false;
        lastWindowRect = null;
        lastRegion = null;
        appliedOpacity = -1;
        pausedByHide = false;
        editMode = false;
        dvdInitialized = false;
    }

    private static void updatePlacement(Minecraft client, ShortsConfig cfg, Win32.User32 u, long h) {
        if (editMode) {
            // Hands off while the player drags or resizes it: a SetWindowPos every tick would fight the OS chrome.
            return;
        }
        long mc = mcHwnd;
        int[] mcRect = null;
        if (u.IsWindow(mc) && !u.IsIconic(mc)) {
            mcRect = Win32.clientRectOnScreen(mc);
            if (mcRect != null && (mcRect[2] <= 0 || mcRect[3] <= 0)) {
                mcRect = null;
            }
        }

        String hideReason = null;
        if (cfg.isHidden()) {
            hideReason = "toggled off";
        } else if (mcRect == null) {
            hideReason = "Minecraft minimized";
        } else if (cfg.isHideWhenUnfocused() && !isMcOrBrowserForeground(u, mc, h)) {
            hideReason = "Minecraft unfocused";
        }
        boolean wantShown = hideReason == null;

        if (wantShown) {
            int[] content = cfg.getPlacementMode() == ShortsConfig.PlacementMode.DVD
                    ? advanceDvdRect(cfg, mcRect) : computeContentRect(cfg, mcRect);
            int[] in = insets;
            int[] win = {content[0] - in[0], content[1] - in[1], content[2] + in[0] + in[2], content[3] + in[1] + in[3]};
            if (!Arrays.equals(win, lastWindowRect)) {
                u.SetWindowPos(h, 0, win[0], win[1], win[2], win[3],
                        Win32.SWP_NOACTIVATE | Win32.SWP_NOZORDER | Win32.SWP_NOOWNERZORDER);
                boolean resized = lastWindowRect == null || lastWindowRect[2] != win[2] || lastWindowRect[3] != win[3];
                lastWindowRect = win;
                if (resized) {
                    scheduleInsetMeasure(700);
                }
            }
            int[] region = {in[0], in[1], in[0] + content[2], in[1] + content[3]};
            if (!Arrays.equals(region, lastRegion)) {
                boolean crop = (in[0] | in[1] | in[2] | in[3]) != 0;
                long rgn = crop ? Win32.gdi32().CreateRectRgn(region[0], region[1], region[2], region[3]) : 0L;
                if (u.SetWindowRgn(h, rgn, true) == 0 && rgn != 0) {
                    Win32.gdi32().DeleteObject(rgn);
                }
                lastRegion = region;
            }
            applyOpacity(cfg, u, h);
        }

        if (wantShown != shown) {
            u.ShowWindow(h, wantShown ? Win32.SW_SHOWNOACTIVATE : Win32.SW_HIDE);
            shown = wantShown;
            if (!wantShown && cfg.isPauseWhenHidden()) {
                runCommand("pause (hidden)", c -> {
                    boolean wasPlaying = "paused".equals(str(c.evaluate(pauseJs())));
                    client.execute(() -> pausedByHide = wasPlaying);
                    return wasPlaying ? "paused" : "was not playing";
                });
            } else if (wantShown && pausedByHide) {
                pausedByHide = false;
                runCommand("resume (shown)", c -> str(c.evaluate(playJs())));
            }
        }

        if (shown && ticks % 100 == 0) {
            scheduleInsetMeasure(0);
        }
        if (ticks % 40 == 0) {
            checkDrift(u, h, mc);
        }
    }

    private static boolean isMcOrBrowserForeground(Win32.User32 u, long mc, long h) {
        long fg = u.GetForegroundWindow();
        if (fg == 0) return false;
        if (fg == mc || fg == h) return true;
        ProcessHandle ph = browserProcess;
        return ph != null && Win32.processId(fg) == ph.pid();
    }

    private static void applyOpacity(ShortsConfig cfg, Win32.User32 u, long h) {
        int op = cfg.getOpacity();
        if (op == appliedOpacity) return;
        long ex = u.GetWindowLongPtrW(h, Win32.GWL_EXSTYLE);
        if (op >= 100) {
            if ((ex & Win32.WS_EX_LAYERED) != 0) {
                u.SetWindowLongPtrW(h, Win32.GWL_EXSTYLE, ex & ~Win32.WS_EX_LAYERED);
            }
        } else {
            if ((ex & Win32.WS_EX_LAYERED) == 0) {
                u.SetWindowLongPtrW(h, Win32.GWL_EXSTYLE, ex | Win32.WS_EX_LAYERED);
            }
            u.SetLayeredWindowAttributes(h, 0, (byte) Math.round(op * 255 / 100.0), Win32.LWA_ALPHA);
        }
        appliedOpacity = op;
    }

    /** The browser can re-apply its own frame styles/owner (e.g. after page fullscreen) - re-strip. */
    private static void checkDrift(Win32.User32 u, long h, long mc) {
        long style = u.GetWindowLongPtrW(h, Win32.GWL_STYLE);
        boolean styleDrift = (style & Win32.FRAME_STYLES) != 0;
        boolean ownerDrift = u.GetWindow(h, Win32.GW_OWNER) != mc;
        if (!styleDrift && !ownerDrift) return;
        if (styleDrift) {
            u.SetWindowLongPtrW(h, Win32.GWL_STYLE, style & ~Win32.FRAME_STYLES);
        }
        if (ownerDrift) {
            u.SetWindowLongPtrW(h, Win32.GWLP_HWNDPARENT, mc);
        }
        u.SetWindowPos(h, 0, 0, 0, 0, 0, Win32.SWP_NOMOVE | Win32.SWP_NOSIZE | Win32.SWP_NOZORDER
                | Win32.SWP_NOACTIVATE | Win32.SWP_NOOWNERZORDER | Win32.SWP_FRAMECHANGED);
        lastWindowRect = null;
        lastRegion = null;
        appliedOpacity = -1;
    }

    /** @return {x, y, w, h} of the video area in screen pixels for a Minecraft client rect {x, y, w, h}, per the configured placement mode. */
    static int[] computeContentRect(ShortsConfig cfg, int[] mcRect) {
        return cfg.getPlacementMode() == ShortsConfig.PlacementMode.CUSTOM
                ? customRect(cfg, mcRect) : anchoredRect(cfg, mcRect);
    }

    /** Width/height only (the 9:16 sizing math), shared by ANCHORED and DVD placement. */
    private static int[] sizeFor(ShortsConfig cfg, int[] mcRect) {
        int margin = cfg.getMargin();
        int availW = Math.max(9, mcRect[2] - 2 * margin);
        int availH = Math.max(16, mcRect[3] - 2 * margin);
        int height = Math.min(availH, (int) Math.round(mcRect[3] * cfg.getSizePercent() / 100.0));
        int width = (int) Math.round(height * 9 / 16.0);
        if (width > availW) {
            width = availW;
            height = (int) Math.round(width * 16 / 9.0);
        }
        return new int[]{width, height};
    }

    private static int[] anchoredRect(ShortsConfig cfg, int[] mcRect) {
        int[] wh = sizeFor(cfg, mcRect);
        int width = wh[0], height = wh[1];
        int margin = cfg.getMargin();
        ShortsConfig.Anchor a = cfg.getAnchor();
        boolean left = a == ShortsConfig.Anchor.LEFT_CENTER || a == ShortsConfig.Anchor.LEFT_TOP || a == ShortsConfig.Anchor.LEFT_BOTTOM;
        int x = left ? mcRect[0] + margin : mcRect[0] + mcRect[2] - margin - width;
        int y = switch (a) {
            case LEFT_TOP, RIGHT_TOP -> mcRect[1] + margin;
            case LEFT_BOTTOM, RIGHT_BOTTOM -> mcRect[1] + mcRect[3] - margin - height;
            default -> mcRect[1] + (mcRect[3] - height) / 2;
        };
        return new int[]{x, y, width, height};
    }

    /** PlacementMode.CUSTOM: the rect {@link #toggleEditMode} saved, relative to Minecraft's client-area top-left. */
    private static int[] customRect(ShortsConfig cfg, int[] mcRect) {
        return new int[]{mcRect[0] + cfg.getCustomX(), mcRect[1] + cfg.getCustomY(), cfg.getCustomW(), cfg.getCustomH()};
    }

    /**
     * PlacementMode.DVD: the window itself bounces, with the same edge-reflect physics as {@code DvdFeature}
     * (which only knows in-GUI elements, not an OS window), inside Minecraft's client area at the Size/Margin
     * size. Anchor is ignored.
     */
    private static int[] advanceDvdRect(ShortsConfig cfg, int[] mcRect) {
        int[] wh = sizeFor(cfg, mcRect);
        int w = wh[0], h = wh[1];
        long now = System.currentTimeMillis();
        if (!dvdInitialized || dvdW != w || dvdH != h) {
            // (Re)seed on first use and whenever the size changes, so a resized box cannot end up out of bounds.
            dvdW = w;
            dvdH = h;
            dvdX = Math.min(Math.max(0, dvdX), Math.max(0, mcRect[2] - w));
            dvdY = Math.min(Math.max(0, dvdY), Math.max(0, mcRect[3] - h));
            if (!dvdInitialized) {
                // Start where ANCHORED placement would put it, so switching to DVD Bounce does not teleport the window.
                int[] anchored = anchoredRect(cfg, mcRect);
                dvdX = Math.min(Math.max(0, anchored[0] - mcRect[0]), Math.max(0, mcRect[2] - w));
                dvdY = Math.min(Math.max(0, anchored[1] - mcRect[1]), Math.max(0, mcRect[3] - h));
                double angle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
                dvdVx = (float) Math.cos(angle);
                dvdVy = (float) Math.sin(angle);
            }
            dvdInitialized = true;
            dvdLastUpdateMs = now;
        }
        float dt = Math.min(0.25f, (now - dvdLastUpdateMs) / 1000f);
        dvdLastUpdateMs = now;
        float mag = (float) Math.sqrt(dvdVx * dvdVx + dvdVy * dvdVy);
        if (mag > 0.0001f) {
            dvdVx = dvdVx / mag * DVD_SPEED_PX_PER_SEC;
            dvdVy = dvdVy / mag * DVD_SPEED_PX_PER_SEC;
        }
        float maxX = Math.max(0, mcRect[2] - w);
        float maxY = Math.max(0, mcRect[3] - h);
        float newX = dvdX + dvdVx * dt;
        float newY = dvdY + dvdVy * dt;
        if (newX < 0) {
            newX = 0;
            dvdVx = -dvdVx;
        } else if (newX > maxX) {
            newX = maxX;
            dvdVx = -dvdVx;
        }
        if (newY < 0) {
            newY = 0;
            dvdVy = -dvdVy;
        } else if (newY > maxY) {
            newY = maxY;
            dvdVy = -dvdVy;
        }
        dvdX = newX;
        dvdY = newY;
        return new int[]{mcRect[0] + Math.round(dvdX), mcRect[1] + Math.round(dvdY), w, h};
    }

    // Edit Window

    /**
     * Gives the Chrome window back its title bar and resize border (the {@code WS_*} styles {@link #attach}
     * strips) so Windows handles the drag; no mod code moves it while editing. Turning it off reads the final rect
     * and saves it as {@link ShortsConfig.PlacementMode#CUSTOM}, then re-strips and re-crops the frame.
     * Scroll zoom is Chrome's own Ctrl+scroll; the Zoom slider is a launch-time device scale factor
     * ({@link BrowserLauncher#buildCommand}) and needs a relaunch.
     */
    public static void toggleEditMode() {
        if (!isSupported()) {
            ModChat.send(CHAT, ModChat.bad(unsupportedReason));
            return;
        }
        long h = attachedHwnd;
        if (h == 0) {
            ModChat.send(CHAT, ModChat.text("Launch the browser first."));
            return;
        }
        Win32.User32 u = Win32.user32();
        editMode = !editMode;
        if (editMode) {
            long style = u.GetWindowLongPtrW(h, Win32.GWL_STYLE);
            u.SetWindowLongPtrW(h, Win32.GWL_STYLE, style | Win32.EDIT_FRAME_STYLES);
            u.SetWindowRgn(h, 0, true); // drop the title-bar crop: a real caption shows now
            u.SetWindowPos(h, 0, 0, 0, 0, 0, Win32.SWP_NOMOVE | Win32.SWP_NOSIZE | Win32.SWP_NOZORDER
                    | Win32.SWP_NOACTIVATE | Win32.SWP_NOOWNERZORDER | Win32.SWP_FRAMECHANGED);
            ModChat.send(CHAT, ModChat.text("Edit Window: drag the title bar to move it, drag an edge/corner to "
                    + "resize it. Turn Edit Window off again to lock the new position/size in."));
        } else {
            int[] wr = Win32.windowRect(h);
            long mc = mcHwnd;
            int[] mcRect = mc != 0 && u.IsWindow(mc) ? Win32.clientRectOnScreen(mc) : null;
            if (wr != null && mcRect != null && mcRect[2] > 0 && mcRect[3] > 0) {
                ShortsConfig cfg = ShortsConfig.getInstance();
                cfg.setPlacementMode(ShortsConfig.PlacementMode.CUSTOM);
                cfg.setCustomX(wr[0] - mcRect[0]);
                cfg.setCustomY(wr[1] - mcRect[1]);
                cfg.setCustomW(wr[2]);
                cfg.setCustomH(wr[3]);
                cfg.save();
                ModChat.send(CHAT, ModChat.good("Position saved (Placement: Custom)."));
            } else {
                ModChat.send(CHAT, ModChat.bad("Couldn't read the window's new position - not saved."));
            }
            long style = u.GetWindowLongPtrW(h, Win32.GWL_STYLE);
            u.SetWindowLongPtrW(h, Win32.GWL_STYLE, style & ~Win32.FRAME_STYLES);
            u.SetWindowPos(h, 0, 0, 0, 0, 0, Win32.SWP_NOMOVE | Win32.SWP_NOSIZE | Win32.SWP_NOZORDER
                    | Win32.SWP_NOACTIVATE | Win32.SWP_NOOWNERZORDER | Win32.SWP_FRAMECHANGED);
            lastWindowRect = null;
            lastRegion = null;
            appliedOpacity = -1;
            scheduleInsetMeasure(300);
        }
    }

    public static boolean isEditMode() { return editMode; }

    // Title-bar crop measurement (background)

    private static void scheduleInsetMeasure(long delayMs) {
        if (measureScheduled.compareAndSet(false, true)) {
            EXEC.schedule(() -> {
                measureScheduled.set(false);
                measureInsets();
            }, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    private static void measureInsets() {
        try {
            int[] a = measureOnce();
            if (a == null) return;
            Thread.sleep(250);
            int[] b = measureOnce();
            if (b == null || !Arrays.equals(a, b)) {
                scheduleInsetMeasure(800); // mid-resize - try again once it settles
                return;
            }
            if (!Arrays.equals(b, insets)) {
                insets = b;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
    }

    private static int[] measureOnce() throws Exception {
        CdpClient c = cdp;
        long h = browserHwnd;
        if (c == null || !c.isOpen() || h == 0) return null;
        JsonElement v = c.evaluate("JSON.stringify([window.innerWidth,window.innerHeight,window.devicePixelRatio])");
        if (v == null || !v.isJsonPrimitive()) return null;
        JsonArray arr = JsonParser.parseString(v.getAsString()).getAsJsonArray();
        double dpr = arr.get(2).getAsDouble();
        int contentW = (int) Math.round(arr.get(0).getAsDouble() * dpr);
        int contentH = (int) Math.round(arr.get(1).getAsDouble() * dpr);
        int[] wr = Win32.windowRect(h);
        if (wr == null || contentW <= 0 || contentH <= 0) return null;
        int side = Math.max(0, (wr[2] - contentW) / 2);
        int right = Math.max(0, wr[2] - contentW - side);
        int bottom = Math.min(side, Math.max(0, wr[3] - contentH));
        int top = Math.max(0, wr[3] - contentH - bottom);
        if (top > wr[3] / 3 || side > wr[2] / 4) {
            return null; // implausible (page mid-layout) - ignore
        }
        return new int[]{side, top, right, bottom};
    }

    // Playback commands

    private interface CdpAction {
        String run(CdpClient client) throws Exception;
    }

    private static final String ACTIVE_VIDEO_JS =
            "(document.querySelector('ytd-reel-video-renderer[is-active] video')"
                    + "||document.querySelector('#shorts-player video')||document.querySelector('video'))";

    private static String pauseJs() {
        return "(()=>{const v=" + ACTIVE_VIDEO_JS + ";if(v&&!v.paused){v.pause();return 'paused'}return 'idle'})()";
    }

    private static String playJs() {
        return "(()=>{const v=" + ACTIVE_VIDEO_JS + ";if(v&&v.paused){v.play();return 'playing'}return 'idle'})()";
    }

    /**
     * Background thread. Installs a MutationObserver plus a cheap safety-poll in the page that applies the saved
     * volume once the active video exists and as the feed swaps in each new one. Shorts' {@code #shorts-player}
     * can reset its own volume after init, so the hook keeps re-asserting it for a short grace window after each
     * video element appears, then backs off so it does not fight a manual change. A CDP reconnect re-sends it;
     * every check reads the live {@code window.__k560Vol}.
     */
    private static String installVolumeHookNow(CdpClient c) throws Exception {
        int vol = ShortsConfig.getInstance().getVolume();
        // Also registered for every new document: a hook evaluated only into the connect-time page dies on navigation.
        persistScript(c, "volume", volumeHookJs(vol));
        return str(c.evaluate(volumeHookJs(vol)));
    }

    /** Page.addScriptToEvaluateOnNewDocument identifiers of the scripts registered on {@link #scriptClient}. */
    private static final java.util.Map<String, String> scriptIds = new java.util.concurrent.ConcurrentHashMap<>();
    private static CdpClient scriptClient;

    /**
     * (Re)registers {@code js} to run in every document this CDP session loads from now on, replacing the one
     * registered under {@code key} before. Registrations die with the session, so a new client starts clean.
     */
    private static synchronized void persistScript(CdpClient c, String key, String js) {
        try {
            if (scriptClient != c) {
                scriptClient = c;
                scriptIds.clear();
            }
            String old = scriptIds.remove(key);
            if (old != null) {
                JsonObject rm = new JsonObject();
                rm.addProperty("identifier", old);
                c.send("Page.removeScriptToEvaluateOnNewDocument", rm).get(5500, TimeUnit.MILLISECONDS);
            }
            JsonObject add = new JsonObject();
            add.addProperty("source", js);
            JsonObject r = c.send("Page.addScriptToEvaluateOnNewDocument", add).get(5500, TimeUnit.MILLISECONDS);
            if (r != null && r.has("identifier")) {
                scriptIds.put(key, r.get("identifier").getAsString());
            }
        } catch (Exception e) {
            LOGGER.warn("[Shorts] Couldn't register the {} script for new pages: {}", key, e.toString());
        }
    }

    private static String volumeHookJs(int volume) {
        return "(()=>{window.__k560Vol=" + volume + ";"
                + "const apply=()=>{const n=window.__k560Vol;if(n<0)return;"
                + "const v=" + ACTIVE_VIDEO_JS + ";if(!v)return;"
                // Grace window per video element: #shorts-player can reset its volume after init, so keep
                // re-asserting for 3s, then stop so a later manual change is not fought.
                + "if(v.__k560EnforceUntil===undefined)v.__k560EnforceUntil=Date.now()+3000;"
                + "const enforcing=Date.now()<v.__k560EnforceUntil;"
                + "if(!enforcing&&v.__k560AppliedVol===n)return;"
                + "const p=document.querySelector('#shorts-player');"
                + "if(p&&typeof p.setVolume==='function'){p.setVolume(n);if(n>0&&typeof p.isMuted==='function'&&p.isMuted())p.unMute();}"
                + "else{v.volume=n/100;if(n>0)v.muted=false;}"
                + "v.__k560AppliedVol=n;};"
                + "if(window.__k560VolHook){apply();return 'updated'}"
                + "window.__k560VolHook=new MutationObserver(apply);"
                // As a new-document script this runs before <html> exists: observe once it does.
                + "const obs=()=>window.__k560VolHook.observe(document.documentElement,{subtree:true,childList:true,attributes:true,attributeFilter:['is-active']});"
                + "if(document.documentElement)obs();else document.addEventListener('readystatechange',obs,{once:true});"
                // Fallback: the player can exist before its setVolume API is ready with no DOM mutation marking it;
                // also carries the grace-window re-asserts once the observer goes quiet.
                + "setInterval(apply,400);"
                + "apply();return 'installed'})()";
    }

    // Site selection

    /** @return the app-mode launch URL for the configured site, YouTube Shorts if CUSTOM has no usable URL. */
    private static String resolveUrl(ShortsConfig cfg) {
        if (cfg.getSite() != ShortsConfig.Site.CUSTOM) return cfg.getSite().defaultUrl;
        String u = BrowserLauncher.normalizeUrl(cfg.getCustomUrl());
        if (u != null) return u;
        LOGGER.warn("[Shorts] The custom URL is blank or not a web address - falling back to YouTube Shorts.");
        chatLater(ModChat.bad("The custom URL is blank or not a web address, so YouTube Shorts opens instead."));
        return ShortsConfig.Site.YOUTUBE_SHORTS.defaultUrl;
    }

    // Sign-in

    /**
     * Opens the selected site's sign-in page in an ordinary browser window on the Shorts profile. The mod never
     * sees or stores a password. See {@link BrowserLauncher#buildSignInCommand} for the overlay handoff.
     */
    public static void signInToCurrentSite() {
        ShortsConfig cfg = ShortsConfig.getInstance();
        ShortsConfig.Site site = cfg.getSite();
        // CUSTOM has no known login page, so open the site itself.
        String url = site == ShortsConfig.Site.CUSTOM ? resolveUrl(cfg) : site.signInUrl;
        openSignInWindow(url, site.label);
    }

    private static void openSignInWindow(String url, String platform) {
        if (!isSupported()) {
            ModChat.send(CHAT, ModChat.bad(unsupportedReason));
            return;
        }
        EXEC.execute(() -> {
            try {
                Path exe = BrowserLauncher.findBrowser(LOGGER);
                if (exe == null) {
                    chatLater(ModChat.bad("Couldn't find Microsoft Edge or Google Chrome - install one and try again."));
                    return;
                }
                Path profile = BrowserLauncher.profileDir();
                Files.createDirectories(profile);
                List<String> cmd = BrowserLauncher.buildSignInCommand(exe, profile, url);
                if (ExternalOpen.suppress(cmd)) return;
                new ProcessBuilder(cmd)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                chatLater(ModChat.text("Opened a "), ModChat.value(platform + " sign-in"),
                        ModChat.text(" window - log in there, then close it."));
            } catch (Exception e) {
                LOGGER.error("[Shorts] Sign-in launch failed.", e);
                chatLater(ModChat.bad("Couldn't open the sign-in window: " + e.getMessage()));
            }
        });
    }

    public static void toggleShown() {
        ShortsConfig cfg = ShortsConfig.getInstance();
        if (!isRunning() && !launching) {
            cfg.setHidden(false);
            cfg.save();
            launch();
            return;
        }
        cfg.setHidden(!cfg.isHidden());
        cfg.save();
    }

    /** Best-effort "is a Shorts comments panel open" check, YouTube-only. */
    private static final String COMMENTS_OPEN_JS =
            "(()=>{const p=document.querySelector("
                    + "'ytd-engagement-panel-section-list-renderer[visibility=\"ENGAGEMENT_PANEL_VISIBILITY_EXPANDED\"]');"
                    + "return !!(p&&p.offsetParent)})()";

    /**
     * Whether Next/Previous's key fallback should be skipped right now because a comments panel looks open.
     * Mouse scroll never reaches the browser while Minecraft holds the mouse, and Next/Previous send a single
     * ArrowDown/Up key, never a scroll, so the only thing to guard is a keybind press moving the feed while the
     * player reads comments. YouTube-Shorts-specific (the engagement-panel selector above); TikTok, Reels and
     * Twitch comment UIs are not handled.
     */
    private static boolean commentsOpenGuardBlocks(CdpClient c) {
        if (!ShortsConfig.getInstance().isCommentsScrollGuard()) return false;
        try {
            return "true".equals(str(c.evaluate(COMMENTS_OPEN_JS)));
        } catch (Exception e) {
            return false;
        }
    }

    // Auto Scroll

    /**
     * In the page: counts each end of the playing video in {@code window.__k560Ended}. A Short never fires {@code ended}
     * (YouTube loops it), so a loop counts too: a {@code timeupdate} that finds the video back under its first second
     * after the last one saw it in its final second. {@code timeupdate} does not bubble, so it is caught on the way down
     * (capture). Only the active video counts (a preloaded neighbor can play in the background on some sites).
     */
    static final String ENDED_HOOK_JS = "(()=>{if(window.__k560EndHook)return 'present';window.__k560EndHook=1;"
            + "window.__k560Ended=window.__k560Ended||0;"
            + "const active=()=>" + ACTIVE_VIDEO_JS + ";"
            + "const end=v=>{const now=Date.now();if(v.__k560EndAt&&now-v.__k560EndAt<1500)return;v.__k560EndAt=now;"
            + "window.__k560Ended++;};"
            + "document.addEventListener('ended',e=>{const v=e.target;if(v instanceof HTMLVideoElement&&v===active())end(v);},true);"
            + "document.addEventListener('timeupdate',e=>{const v=e.target;if(!(v instanceof HTMLVideoElement))return;"
            + "const t=v.currentTime,d=v.duration,p=v.__k560Prev;v.__k560Prev=t;"
            + "if(v!==active()||!isFinite(d)||d<2||p===undefined)return;"
            + "if(p>=d-1&&t<1&&!v.seeking)end(v);},true);"
            + "return 'installed'})()";

    /** The page's end count when last read, or -1 before the first read (the first read only takes the count). */
    private static volatile int endedSeen = -1;
    private static final AtomicBoolean endedPolling = new AtomicBoolean();
    /** Auto Scroll's Next presses, for the testkit. */
    private static final AtomicInteger autoScrolls = new AtomicInteger();

    public static int autoScrolls() { return autoScrolls.get(); }

    /** Client thread: asks the page (on the browser thread) whether its video ended since the last look. */
    private static void pollEnded() {
        CdpClient c = cdp;
        if (c == null || !c.isOpen() || launching || !endedPolling.compareAndSet(false, true)) return;
        EXEC.execute(() -> {
            try {
                String r = str(c.evaluate("String(window.__k560Ended===undefined?-1:window.__k560Ended)"));
                int n = r == null ? -1 : Integer.parseInt(r.trim());
                int seen = endedSeen;
                endedSeen = n;
                if (n >= 0 && seen >= 0 && n > seen && ShortsConfig.getInstance().isAutoScroll()) {
                    autoScrolls.incrementAndGet();
                    LOGGER.info("[Shorts] Auto Scroll: the video ended - next.");
                    runCommand("auto scroll", ShortsFeature::nextAction);
                }
            } catch (Exception e) {
                LOGGER.debug("[Shorts] Auto Scroll poll failed: {}", e.toString());
            } finally {
                endedPolling.set(false);
            }
        });
    }

    public static void next() { command("next", ShortsFeature::nextAction); }

    /** Next's own work on the browser thread: the feed's down button, else (comments closed) a real ArrowDown. */
    private static String nextAction(CdpClient c) throws Exception {
        String r = str(c.evaluate("(()=>{const b=document.querySelector('#navigation-button-down button');"
                + "if(b&&!b.disabled){b.click();return 'button'}return 'none'})()"));
        if ("button".equals(r)) return "clicked next button";
        if (commentsOpenGuardBlocks(c)) return "skipped (comments panel open)";
        c.pressKey("ArrowDown", "ArrowDown", 40, null);
        return "ArrowDown key";
    }

    public static void previous() {
        command("previous", c -> {
            String r = str(c.evaluate("(()=>{const b=document.querySelector('#navigation-button-up button');"
                    + "if(b&&!b.disabled){b.click();return 'button'}return 'none'})()"));
            if ("button".equals(r)) return "clicked previous button";
            if (commentsOpenGuardBlocks(c)) return "skipped (comments panel open)";
            c.pressKey("ArrowUp", "ArrowUp", 38, null);
            return "ArrowUp key";
        });
    }

    public static void togglePlayPause() {
        command("play/pause", c -> {
            String r = str(c.evaluate("(()=>{const v=" + ACTIVE_VIDEO_JS + ";if(!v)return 'none';"
                    + "if(v.paused){v.play();return 'playing'}v.pause();return 'paused'})()"));
            if ("none".equals(r) || r == null) {
                c.pressKey("k", "KeyK", 75, "k");
                return "k key (no video element found)";
            }
            return r;
        });
    }

    public static void toggleMute() {
        command("mute", c -> {
            String r = str(c.evaluate("(()=>{const p=document.querySelector('#shorts-player');"
                    + "if(p&&typeof p.isMuted==='function'){if(p.isMuted()){p.unMute();return 'unmuted'}p.mute();return 'muted'}"
                    + "const v=" + ACTIVE_VIDEO_JS + ";if(!v)return 'none';v.muted=!v.muted;return v.muted?'muted':'unmuted'})()"));
            if ("muted".equals(r) || "unmuted".equals(r)) {
                chatLater(ModChat.text("Shorts "), ModChat.value(r), ModChat.text("."));
            } else {
                c.pressKey("m", "KeyM", 77, "m");
                r = "m key (no player found)";
            }
            return r;
        });
    }

    /** Applies the saved volume (debounced - safe to call on every slider drag step). Client thread. */
    public static void applyVolume() {
        if (!isRunning() || cdp == null) return;
        if (volumePending.compareAndSet(false, true)) {
            EXEC.schedule(() -> {
                volumePending.set(false);
                int vol = ShortsConfig.getInstance().getVolume();
                if (vol >= 0) {
                    runCommand("volume " + vol, ShortsFeature::installVolumeHookNow);
                }
            }, 150, TimeUnit.MILLISECONDS);
        }
    }

    private static final AtomicBoolean volumePending = new AtomicBoolean();

    /** Applies the saved dark/light theme to the running browser (debounced like the volume). Client thread. */
    public static void applyTheme() {
        if (!isRunning() || cdp == null) return;
        if (themePending.compareAndSet(false, true)) {
            EXEC.schedule(() -> {
                themePending.set(false);
                runCommand("theme", c -> applyThemeNow(c, "settings"));
            }, 150, TimeUnit.MILLISECONDS);
        }
    }

    private static final AtomicBoolean themePending = new AtomicBoolean();

    /**
     * Background thread. Dark/light mode in two layers over the page-level CDP session:
     * <ol>
     *   <li>{@code Emulation.setEmulatedMedia} overrides {@code prefers-color-scheme}, which YouTube's "Device
     *       theme" follows live. It dies with the CDP session, so {@code connectCdp} re-sends it. SYSTEM sends an
     *       empty feature list, clearing the override.</li>
     *   <li>A JS nudge on YouTube's {@code html[dark]} attribute, for a profile with an explicit Dark/Light
     *       appearance, which ignores the media query.</li>
     * </ol>
     * Never throws past the caller - {@code runCommand} logs a failure and moves on.
     */
    private static String applyThemeNow(CdpClient c, String why) throws Exception {
        ShortsConfig.Theme theme = ShortsConfig.getInstance().getTheme();
        JsonObject params = new JsonObject();
        JsonArray features = new JsonArray();
        if (theme != ShortsConfig.Theme.SYSTEM) {
            JsonObject scheme = new JsonObject();
            scheme.addProperty("name", "prefers-color-scheme");
            // Amber is a dark theme with the mod's accent painted over it, so it emulates dark too.
            scheme.addProperty("value", theme == ShortsConfig.Theme.LIGHT ? "light" : "dark");
            features.add(scheme);
        }
        params.add("features", features);
        c.send("Emulation.setEmulatedMedia", params).get(5500, TimeUnit.MILLISECONDS);
        // The page-side half is registered for every new document AND run now, so it survives navigations and a
        // live change applies at once. SYSTEM sets html[dark] to what the OS prefers.
        String js = themeJs(theme);
        persistScript(c, "theme", js);
        String r;
        try {
            r = str(c.evaluate(js));
        } catch (Exception e) {
            r = "page not ready (" + e.getMessage() + ")";
        }
        return theme.label.toLowerCase(Locale.ROOT) + ": " + r + " (" + why + ")";
    }

    /**
     * The page-side theme: YouTube's {@code html[dark]} switch (for a profile set to an explicit Dark/Light
     * appearance, which ignores the emulated media query), and for Amber this mod's own stylesheet.
     * <p>
     * Amber styles the concrete layout elements directly: YouTube's {@code --yt-spec-*} tokens are gone and the
     * current token names do not repaint the page, so the token overrides are only a second layer. It claims only
     * stable container elements (warm backgrounds, amber text/links, orange buttons and the classic progress bar;
     * Shorts' scrubber has no stable class); anything unmatched stays dark. Waits for the document at document start.
     */
    private static String themeJs(ShortsConfig.Theme theme) {
        final String accent = "#cc6600";
        final String accentBright = "#ff8c1a";
        String dark = switch (theme) {
            case LIGHT -> "false";
            case SYSTEM -> "matchMedia('(prefers-color-scheme: dark)').matches";
            default -> "true";
        };
        String css = theme == ShortsConfig.Theme.AMBER
                ? "html,body,ytd-app,ytd-masthead,#masthead-container,tp-yt-app-drawer,#guide-content,"
                + "ytd-mini-guide-renderer,#content,#page-manager,ytd-watch-flexy,ytd-browse,ytd-shorts{"
                + "background-color:#140b04 !important;}"
                + "html{--yt-sys-color-baseline--base-background:#140b04 !important;"
                + "--yt-sys-color-baseline--raised-background:#1f1207 !important;"
                + "--yt-sys-color-baseline--menu-background:#1f1207 !important;"
                + "--yt-deprecated-general-background-a:#140b04 !important;"
                + "--yt-deprecated-general-background-b:#1a0e05 !important;"
                + "--yt-deprecated-general-background-c:#1f1207 !important;"
                + "--yt-sys-color-baseline--text-primary:#ffd9b0 !important;"
                + "--yt-sys-color-baseline--text-secondary:#d9a066 !important;"
                + "--yt-sys-color-baseline--static-brand-red:" + accent + " !important;"
                + "--yt-sys-color-baseline--call-to-action:" + accentBright + " !important;"
                + "--yt-sys-color-baseline--call-to-action-hover:" + accentBright + " !important;"
                + "--yt-sys-color-baseline--call-to-action-inverse:" + accent + " !important;}"
                + "a,ytd-channel-name a,yt-formatted-string a{color:" + accentBright + " !important;}"
                + ".ytSpecButtonShapeNextTonal{background-color:rgba(255,140,26,.18) !important;}"
                + ".ytp-play-progress,.ytp-swatch-background-color{background:" + accent + " !important;}"
                + ".ytp-scrubber-button{background:" + accentBright + " !important;}"
                : "";
        return "(()=>{const go=()=>{const h=document.documentElement;if(!h)return 'no document';"
                + "const want=" + dark + ";if(want)h.setAttribute('dark','');else h.removeAttribute('dark');"
                + "const id='k560-amber';let e=document.getElementById(id);const css=" + jsString(css) + ";"
                + "if(css){if(!e){e=document.createElement('style');e.id=id;}e.textContent=css;"
                + "(document.head||h).appendChild(e);}else if(e){e.remove();}return want?'dark':'light'};"
                // YouTube sets html[dark] itself while its app boots: apply again once it has loaded.
                + "if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',go,{once:true});"
                + "addEventListener('load',go,{once:true});return 'queued'}"
                + "return go()})()";
    }

    private static String jsString(String s) { return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"; }

    /** Client thread entry point for user-triggered commands. */
    private static void command(String name, CdpAction action) {
        if (!isSupported()) {
            ModChat.send(CHAT, ModChat.bad(unsupportedReason));
            return;
        }
        if (launching) {
            ModChat.send(CHAT, ModChat.text("Still launching..."));
            return;
        }
        if (!isRunning()) {
            ModChat.send(CHAT, ModChat.text("Browser isn't running - press your toggle key or use "),
                    ModChat.value("Launch Browser"), ModChat.text(" in the Video Browser tab."));
            return;
        }
        EXEC.execute(() -> runCommand(name, action));
    }

    /** Background thread: runs a CDP action, reconnecting first if the socket dropped. */
    private static void runCommand(String name, CdpAction action) {
        CdpClient c = cdp;
        if (c == null || !c.isOpen()) {
            int port = devToolsPort;
            if (port > 0 && browserHwnd != 0) {
                try {
                    connectCdp(generation.get(), port, 3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                c = cdp;
            }
        }
        if (c == null || !c.isOpen()) {
            LOGGER.warn("[Shorts] Command '{}' skipped - CDP not connected.", name);
            chatLater(ModChat.bad("Not connected to the browser's controls - try Relaunch Browser."));
            return;
        }
        try {
            action.run(c);
        } catch (Exception e) {
            LOGGER.warn("[Shorts] Command '{}' failed: {}", name, e.toString());
        }
    }

    private static String str(JsonElement e) { return e != null && e.isJsonPrimitive() ? e.getAsString() : null; }

    private static void chatLater(Component... parts) { Minecraft.getInstance().execute(() -> ModChat.send(CHAT, parts)); }

    // Keybinds

    private static void pollKeys(Minecraft client, ShortsConfig cfg) {
        int[] keys = {cfg.getToggleKey(), cfg.getNextKey(), cfg.getPreviousKey(), cfg.getPlayPauseKey(), cfg.getMuteKey()};
        for (int i = 0; i < keys.length; i++) {
            boolean down = keys[i] != com.killer560.hub.util.KeyUtil.NONE && client.getWindow() != null && com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), keys[i]);
            if (down && !keyWasDown[i] && McCompat.screen(client) == null) {
                switch (i) {
                    case 0 -> toggleShown();
                    case 1 -> next();
                    case 2 -> previous();
                    case 3 -> togglePlayPause();
                    default -> toggleMute();
                }
            }
            keyWasDown[i] = down;
        }
    }
}
