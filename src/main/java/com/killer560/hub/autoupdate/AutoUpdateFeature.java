package com.killer560.hub.autoupdate;

import com.google.gson.JsonObject;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.slf4j.Logger;

import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Auto Update: on launch, off the render thread, {@link AutoUpdater} asks GitHub for the channel's release and stages the jar for this Minecraft version and variant; when the game closes {@link SwapHelper} swaps it, and the next launch shows an "Updated to" popup.
 * Never runs in a {@code -PtestingBuild} jar, in a managed instance (marker file), with the switch off, without a build commit, or when the mod is not a jar directly in {@code mods/}.
 */
public final class AutoUpdateFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoupdate");
    public static final String MOD_ID = "killer560smod";

    private static final AtomicBoolean checking = new AtomicBoolean();
    private static volatile AutoUpdater.Outcome lastOutcome;
    private static volatile String pendingChat;
    private static volatile JsonObject pendingPopup;
    /** A picked jar has new features waiting for an answer (FeaturePicks.offered). */
    private static volatile boolean offerPending;
    private static boolean registered;

    private AutoUpdateFeature() {
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        if (BuildVariant.TESTING) {
            return;
        }
        readInstalledNote();
        if (FeaturePicks.active()) {
            FeaturePicks.settle();
            offerPending = !FeaturePicks.offered().isEmpty();
        }
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> flushChat());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> installOnExit());
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            JsonObject popup = pendingPopup;
            if (popup != null && screen instanceof TitleScreen) {
                pendingPopup = null;
                client.execute(() -> McCompat.setScreen(client, new UpdatedScreen(screen,
                        AutoUpdater.shortOf(AutoUpdater.str(popup, "commit")), AutoUpdater.str(popup, "tag"),
                        AutoUpdater.str(popup, "notes"))));
            } else if (offerPending && screen instanceof TitleScreen) {
                showOffer(client, screen);
            }
        });
        String gate = launchGate();
        if (gate != null) {
            LOGGER.info("[AutoUpdate] not checking: {}", gate);
            return;
        }
        checkAsync(null);
    }

    public static boolean isChecking() {
        return checking.get();
    }

    public static AutoUpdater.Outcome lastOutcome() {
        return lastOutcome;
    }

    static AutoUpdater.Request currentRequest() {
        return request(AutoUpdateConfig.getInstance().effectiveChannel());
    }

    /** A picked jar's request carries its picks, so an update is cut to them again and never becomes the full jar. */
    private static AutoUpdater.Request request(AutoUpdateConfig.Channel channel) {
        boolean picked = FeaturePicks.active();
        boolean changed = picked && FeaturePicks.changed();
        AutoUpdater.Picks picks = picked ? new AutoUpdater.Picks(FeaturePicks.wanted(), changed, FeaturePicks.skip(),
                changed || !AutoUpdateConfig.getInstance().isChannelChosen()) : null;
        return new AutoUpdater.Request(channel, BuildVariant.TESTING, FabricLoader.getInstance().getGameDir(),
                BuildInfo.minecraft(), picked ? FeaturePicks.variant() : BuildInfo.variant(), BuildInfo.commit(),
                AutoUpdateConfig.stagingDir(), picks);
    }

    /**
     * Change features: records {@code ids} as this picked jar's next pick and stages it, cut from this jar when it holds
     * them all (a removal, no download), else from the kept release jar, else from a download of the channel's release
     * (also with the Auto Update switch off: the player asked for it). {@code done} gets the outcome on the render thread;
     * false when a check is already running.
     */
    public static boolean applyPicks(List<String> ids, String variant, Consumer<AutoUpdater.Outcome> done) {
        if (!checking.compareAndSet(false, true)) {
            return false;
        }
        Thread t = new Thread(() -> {
            AutoUpdater.Outcome o;
            try {
                FeaturePicks.setPending(ids, variant);
                o = stageLocally(ids, variant);
                if (o == null) {
                    o = AutoUpdater.check(request(AutoUpdateConfig.getInstance().getChannel()));
                }
            } catch (Throwable e) {
                o = AutoUpdater.Outcome.of(AutoUpdater.Status.ERROR, e.toString());
            }
            if (o.status() == AutoUpdater.Status.STAGED || o.status() == AutoUpdater.Status.ALREADY_STAGED) {
                applied = new Applied(List.copyOf(ids), variant);
            }
            finish(o, done);
        }, "killer560smod-change-features");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** The pick whose jar is staged and waits for the restart, or null. */
    record Applied(List<String> ids, String variant) {
    }

    private static volatile Applied applied;

    static Applied applied() {
        return applied;
    }

    /** Why the staged jar will not install itself when the game closes, or null (also in a dev or test run). */
    static String installProblem() {
        return installedJar() == null ? null : gate(request(AutoUpdateConfig.getInstance().getChannel()));
    }

    private static AutoUpdater.Outcome stageLocally(List<String> ids, String variant) {
        Path staging = AutoUpdateConfig.stagingDir();
        List<Path> sources = new ArrayList<>(List.of(staging.resolve(AutoUpdater.SOURCE_FILE)));
        Path own = ownJar();
        if (own != null && variant.equals(BuildInfo.variant())) {
            sources.add(own);
        }
        for (Path src : sources) {
            AutoUpdater.Outcome o = AutoUpdater.stageLocalPick(src, BuildInfo.minecraft(), variant,
                    AutoUpdateConfig.getInstance().getChannel(), ids, staging);
            if (o != null) {
                return o;
            }
        }
        return null;
    }

    /** This mod's own jar file wherever it was loaded from (a test client loads it from outside mods/), or null. */
    static Path ownJar() {
        try {
            List<Path> paths = FabricLoader.getInstance().getModContainer(MOD_ID).orElseThrow().getOrigin().getPaths();
            return paths.size() == 1 && Files.isRegularFile(paths.get(0)) ? paths.get(0) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void showOffer(Minecraft client, net.minecraft.client.gui.screens.Screen parent) {
        offerPending = false;
        client.execute(() -> McCompat.setScreen(client, ChangeFeaturesScreen.offer(parent)));
    }

    /** Why this game must not auto-update, or {@code null} when it may. Touches no network. */
    public static String launchGate() {
        return gate(currentRequest());
    }

    private static String gate(AutoUpdater.Request request) {
        String reason = AutoUpdater.blockedReason(request);
        if (reason != null) {
            return reason;
        }
        Path jar = installedJar();
        if (jar == null) {
            return "the mod is not a jar in this game's mods folder (a dev or test run)";
        }
        int copies = modJarsIn(jar.getParent()).size();
        return copies != 1 ? copies + " killer560smod jars in mods/ - sort that out by hand" : null;
    }

    /** This mod's own jar, when it is a regular {@code .jar} directly inside {@code <game dir>/mods}; else null. */
    public static Path installedJar() {
        try {
            var container = FabricLoader.getInstance().getModContainer(MOD_ID).orElse(null);
            if (container == null) {
                return null;
            }
            List<Path> paths = container.getOrigin().getPaths();
            if (paths.size() != 1) {
                return null;
            }
            Path jar = paths.get(0).toAbsolutePath().normalize();
            Path mods = FabricLoader.getInstance().getGameDir().resolve("mods").toAbsolutePath().normalize();
            if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")
                    || !(mods.equals(jar.getParent()) || Files.isSameFile(mods, jar.getParent()))) {
                return null;
            }
            return jar;
        } catch (Throwable t) {
            // getOrigin() throws for a mod with no origin (a dev classpath).
            return null;
        }
    }

    static List<Path> modJarsIn(Path dir) {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "killer560smod*.jar")) {
            for (Path p : ds) {
                out.add(p);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /**
     * Runs a check on its own thread ("Check Now" and the launch check). {@code callback}, when given, runs on the
     * render thread with the outcome. Gated exactly like the launch check.
     */
    public static void checkAsync(Consumer<AutoUpdater.Outcome> callback) {
        if (!checking.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(() -> {
            AutoUpdater.Outcome o;
            try {
                String gate = launchGate();
                o = gate != null ? AutoUpdater.Outcome.of(AutoUpdater.Status.BLOCKED, gate)
                        : AutoUpdater.check(currentRequest());
            } catch (Throwable e) {
                o = AutoUpdater.Outcome.of(AutoUpdater.Status.ERROR, e.toString());
            }
            finish(o, callback);
        }, "killer560smod-auto-update");
        t.setDaemon(true);
        t.start();
    }

    private static void finish(AutoUpdater.Outcome o, Consumer<AutoUpdater.Outcome> callback) {
        lastOutcome = o;
        checking.set(false);
        LOGGER.info("[AutoUpdate] {}", o);
        if (o.status() == AutoUpdater.Status.STAGED || o.status() == AutoUpdater.Status.ALREADY_STAGED) {
            pendingChat = AutoUpdater.shortOf(o.remoteCommit()) + " ("
                    + AutoUpdateConfig.getInstance().getChannel().label + ")"
                    + (o.dropped().isEmpty() ? "" : "; no longer in the mod: " + String.join(", ", o.dropped()));
            Minecraft.getInstance().execute(AutoUpdateFeature::flushChat);
        }
        if (!o.newFeatures().isEmpty()) {
            FeaturePicks.offer(o.newFeatures());
            offerPending = true;
            Minecraft.getInstance().execute(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (offerPending && McCompat.screen(mc) instanceof TitleScreen title) {
                    showOffer(mc, title);
                }
            });
        }
        if (callback != null) {
            Minecraft.getInstance().execute(() -> callback.accept(o));
        }
    }

    private static void flushChat() {
        String what = pendingChat;
        Minecraft client = Minecraft.getInstance();
        if (what == null || client.player == null) {
            return;
        }
        pendingChat = null;
        ModChat.send("Auto Update", ModChat.text("Update "), ModChat.value(what),
                ModChat.text(" is ready. It installs when you close the game."));
    }

    /** CLIENT_STOPPING: hands the jar this session checked and staged to {@link SwapHelper}. Never throws. */
    static void installOnExit() {
        try {
            // a feature change the player applied installs with the Auto Update switch off too
            boolean change = FeaturePicks.active() && FeaturePicks.changed();
            if (gate(change ? request(AutoUpdateConfig.getInstance().getChannel()) : currentRequest()) != null) {
                return;
            }
            Path staging = AutoUpdateConfig.stagingDir();
            AutoUpdater.Staged staged = AutoUpdater.installable(staging);
            if (staged == null) {
                return;
            }
            String asset = staged.jar().getFileName().toString();
            String picks = staged.picks();
            if (picks != null) {
                // a picked jar installs only the pick it now wants: a change of features, or an update of the same pick
                if (!FeaturePicks.active() || !picks.equals(String.join(",", FeaturePicks.wanted()))
                        || AutoUpdater.sameCommit(staged.commit(), BuildInfo.commit()) && !FeaturePicks.changed()) {
                    return;
                }
            } else if (FeaturePicks.active() || AutoUpdater.sameCommit(staged.commit(), BuildInfo.commit())
                    // staged for a channel since switched away from
                    || AutoUpdateConfig.getInstance().effectiveChannel() != staged.channel()) {
                return;
            }
            String variant = picks != null ? FeaturePicks.variant() : BuildInfo.variant();
            if (!AutoUpdater.assetMatches(asset, BuildInfo.minecraft(), variant)) {
                LOGGER.warn("[AutoUpdate] staged {} is not for this game - not installing", asset);
                return;
            }
            long pid = spawnHelper(ProcessHandle.current().pid(), installedJar().toString(), staged.jar().toString(),
                    staging.toString(), staged.sha256());
            LOGGER.info("[AutoUpdate] installer started (pid {}) for {}", pid, asset);
        } catch (Throwable t) {
            LOGGER.error("[AutoUpdate] could not start the installer", t);
        }
    }

    /**
     * Starts {@link SwapHelper} for {@code parentPid} with this game's java binary, from a copy of its one class file
     * in {@code <staging>/helper} (never from the mod jar, which it is about to delete). It installs {@code newJar} only
     * if the bytes it reads have {@code sha256}. Returns the helper's PID.
     * Public for the testkit, which runs it against a dummy parent process.
     */
    public static long spawnHelper(long parentPid, String oldJar, String newJar, String stagingDir, String sha256)
            throws Exception {
        Path staging = Path.of(stagingDir);
        long pid = spawnStandalone(SwapHelper.class, staging.resolve("helper"), staging.resolve("swap-helper-out.log"),
                List.of(Long.toString(parentPid), oldJar, newJar, stagingDir, sha256));
        try {
            // /reboot's relauncher (reboot/RebootHelper) reads this to wait for the swap before starting the game.
            Files.writeString(staging.resolve(INSTALLER_PID_FILE), Long.toString(pid));
        } catch (Exception e) {
            LOGGER.warn("[AutoUpdate] could not write {}: {}", INSTALLER_PID_FILE, e.toString());
        }
        return pid;
    }

    /** The file {@link #spawnHelper} writes the installer's PID to, in the staging folder. */
    public static final String INSTALLER_PID_FILE = "installer.pid";

    /**
     * Runs a standalone one-class helper ({@link SwapHelper}, {@code reboot/RebootHelper}) as its own process with this
     * game's java binary, from a jar of that one class written to {@code classDir} (never from the mod jar, which Auto
     * Update may be about to delete). Its output goes to {@code outLog}. Returns the helper's PID.
     */
    public static long spawnStandalone(Class<?> helper, Path classDir, Path outLog, List<String> args) throws Exception {
        String rel = helper.getName().replace('.', '/') + ".class";
        // One jar, written anew each time, is the whole class path.
        Path jar = Files.createDirectories(classDir).resolve(helper.getSimpleName() + ".jar");
        ModPaths.deleteRecursive(jar);
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(jar))) {
            z.putNextEntry(new ZipEntry(rel));
            z.write(helperClassBytes(helper, rel));
        }
        List<String> cmd = new ArrayList<>(List.of(javaBinary(), "-cp", jar.toString(), helper.getName()));
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Files.createDirectories(outLog.toAbsolutePath().getParent());
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(outLog.toFile()));
        return pb.start().pid();
    }

    private static byte[] helperClassBytes(Class<?> helper, String rel) throws Exception {
        try (InputStream in = helper.getResourceAsStream("/" + rel)) {
            if (in != null) {
                return in.readAllBytes();
            }
        }
        // Fallback: read it out of the mod's own jar.
        var container = FabricLoader.getInstance().getModContainer(MOD_ID).orElseThrow();
        for (Path p : container.getOrigin().getPaths()) {
            if (Files.isRegularFile(p)) {
                try (ZipFile z = new ZipFile(p.toFile())) {
                    ZipEntry e = z.getEntry(rel);
                    if (e != null) {
                        try (InputStream in = z.getInputStream(e)) {
                            return in.readAllBytes();
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("cannot find " + rel);
    }

    /** This game's java, preferring javaw.exe on Windows so the helper opens no console window. */
    static String javaBinary() {
        String cmd = ProcessHandle.current().info().command().orElse(null);
        Path bin = cmd != null ? Path.of(cmd).getParent()
                : Path.of(System.getProperty("java.home"), "bin");
        for (String name : new String[]{"javaw.exe", "java.exe", "java"}) {
            Path p = bin.resolve(name);
            if (Files.isRegularFile(p)) {
                return p.toString();
            }
        }
        return cmd != null ? cmd : "java";
    }

    /** installed.json, written by SwapHelper: shown once as a popup when it names this jar's commit. */
    private static void readInstalledNote() {
        try {
            Path staging = AutoUpdateConfig.stagingDir();
            Path installed = staging.resolve(AutoUpdater.INSTALLED_FILE);
            JsonObject note = AutoUpdater.readJson(installed);
            if (note != null) {
                Files.deleteIfExists(installed);
                if (AutoUpdater.sameCommit(AutoUpdater.str(note, "commit"), BuildInfo.commit())) {
                    pendingPopup = note;
                    LOGGER.info("[AutoUpdate] now on {}", BuildInfo.shortCommit());
                } else {
                    LOGGER.warn("[AutoUpdate] installed.json names {} but this jar is {} - the install did not take",
                            AutoUpdater.str(note, "commit"), BuildInfo.commit());
                }
            }
            // A staged copy of the jar that is already running is not an update.
            JsonObject staged = AutoUpdater.readJson(staging.resolve(AutoUpdater.STAGED_FILE));
            if (staged != null && AutoUpdater.sameCommit(AutoUpdater.str(staged, "commit"), BuildInfo.commit())) {
                AutoUpdater.clearStaging(staging, false);
            }
        } catch (Exception e) {
            LOGGER.warn("[AutoUpdate] could not read the install note: {}", e.toString());
        }
    }
}
