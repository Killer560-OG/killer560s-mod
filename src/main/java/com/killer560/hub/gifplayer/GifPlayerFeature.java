package com.killer560.hub.gifplayer;

import com.killer560.hub.shared.SharedFolders;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Loops every enabled GIF of the shared GIF folder on screen at once, each as its own draggable/resizable HUD element (one element id per GIF). Each keeps one {@link DynamicTexture} for its whole animation: a frame advance overwrites its {@link NativeImage}'s pixels in place and re-uploads, instead of allocating a texture per frame.
 */
public final class GifPlayerFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-gifplayer");
    private static final int MAX_DISPLAY_SIZE = 256;

    /** Audio converted to WAV (mp3 files): per instance in the config folder, never in a profile. */
    public static final Path CACHE_FOLDER = ModPaths.config("killer560smod-gifs-cache");

    /**
     * The GIF every install ships with, read from the jar and never written to disk. Its key is the filename of the original copy, so a saved HUD position and scale apply to it, and a folder file of the same name replaces it instead of showing twice. It is toggled like any folder file (absent = on); its frames are downscaled to 256px / 128 colors to keep the jar small.
     */
    public static final String BUILTIN_NAME = "cute-anime-cat-girl-dancing-qb6oo9cgljjixtqf.gif";
    private static final String BUILTIN_RESOURCE = "/assets/killer560smod/gifs/dancing-catgirl.gif";
    /** Default HUD scale for it (0.4 of 256px, about 102 GUI px). */
    private static final float BUILTIN_DEFAULT_SCALE = 0.4f;
    /** Default position: 18px down, about 11px in from the right edge. */
    private static final int BUILTIN_DEFAULT_Y = 18;
    private static final int BUILTIN_RIGHT_MARGIN = 11;
    private static volatile GifDecoder.GifImage builtinDecoded;

    /** Filename -> its loaded/playing state. Only present here while enabled and successfully decoded. */
    private static final Map<String, LoadedGif> loaded = new LinkedHashMap<>();

    // register() runs before RenderSystem's GPU device exists ("Can't getDevice() before it was initialized"), so the first load waits for the first HUD render call.
    private static boolean audioInitDone = false;
    /** The GIFs are not decoded until the feature first draws (switch on, Skyblock gate open) or reload() is called. */
    private static boolean gifsRequested = false;
    /** Texture ids by a counter: a name hash could give two GIFs one id. Render thread only. */
    private static int textureSeq;

    /**
     * Decoding runs here, never on the render thread (a long GIF took a second or more per toggle click). The result
     * is a plain {@link GifDecoder.GifImage}; the texture and HUD element are made in {@link #drainReady} on the
     * render thread.
     */
    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-gif-decode");
        t.setDaemon(true);
        return t;
    });

    private record Decoded(String name, long stamp, GifDecoder.GifImage gif) {
    }

    private static final ConcurrentLinkedQueue<Decoded> ready = new ConcurrentLinkedQueue<>();
    /** Name -> stamp of the decode in flight (render thread only). A result that does not match is stale and dropped. */
    private static final Map<String, Long> pending = new HashMap<>();
    /** Name -> stamp of a file that failed to decode: not tried (or logged) again until the file changes (render thread only). */
    private static final Map<String, Long> failed = new HashMap<>();

    private static final class LoadedGif {
        final String elementId;
        final Identifier textureId;
        final long stamp;
        GifDecoder.GifImage gif;
        DynamicTexture texture;
        int frameIndex;
        long lastFrameChangeAtMs;
        int displayWidth = 128;
        int displayHeight = 128;

        LoadedGif(String elementId, Identifier textureId, long stamp) {
            this.elementId = elementId;
            this.textureId = textureId;
            this.stamp = stamp;
        }
    }

    public static void register() {
        // The folder is not made here (it would leave an empty folder for everyone who never adds a GIF); the
        // tab's Open Folder button makes it (ExternalOpen.path), and a missing folder lists as empty.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("GifPlayerFeature",
                client -> GifAudioFeature.tickSkyblockGate()));
    }

    private static String elementId(String filename) {
        return "gif_player_" + filename;
    }

    /** Size and modification time of a file, so an unchanged one is not decoded or converted again. */
    static long fileStamp(Path file) {
        try {
            return Files.size(file) * 31L + Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return -1L;
        }
    }

    /** Re-scans the folder for every .gif and syncs {@link #loaded} to match which ones are
     *  currently enabled, plus every companion audio file (see {@link GifAudioFeature}). A file that is already
     *  loaded and unchanged is left alone; the rest decode on a background thread and appear when done. */
    public static void reload() {
        GifAudioFeature.reload();
        gifsRequested = true;
        sync(scan());
    }

    /** The folder's GIFs with their stamps (disk work), or null when it cannot be listed. */
    private static Map<Path, Long> scan() {
        try {
            Map<Path, Long> out = new LinkedHashMap<>();
            for (Path file : gifFiles()) {
                out.put(file, fileStamp(file));
            }
            return out;
        } catch (IOException e) {
            LOGGER.error("Failed to list GIF folder", e);
            return null;
        }
    }

    private static void sync(Map<Path, Long> scanned) {
        if (scanned == null) {
            return;
        }
        Set<Path> found = scanned.keySet();
        Set<String> foundNames = found.stream().map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        failed.keySet().retainAll(foundNames);
        Set<String> known = new HashSet<>(loaded.keySet());
        known.addAll(pending.keySet());
        for (String knownName : known) {
            if (!foundNames.contains(knownName) && !BUILTIN_NAME.equals(knownName)) {
                unload(knownName);
            }
        }

        GifPlayerConfig cfg = GifPlayerConfig.getInstance();
        // The built-in only plays when no folder file of the same name exists - that one is loaded below instead.
        if (!foundNames.contains(BUILTIN_NAME)) {
            if (cfg.isGifFileEnabled(BUILTIN_NAME)) {
                request(BUILTIN_NAME, 0L, null);
            } else {
                unload(BUILTIN_NAME);
            }
        }
        for (Path file : found) {
            String name = file.getFileName().toString();
            if (!cfg.isGifFileEnabled(name)) {
                unload(name);
                continue;
            }
            request(name, scanned.get(file), file);
        }
    }

    /** Queues a decode unless {@code name} is already loaded (or being decoded) from the same file. {@code file} null = the built-in. */
    private static void request(String name, long stamp, Path file) {
        LoadedGif current = loaded.get(name);
        if (current != null && current.stamp == stamp) {
            pending.remove(name);
            return;
        }
        Long inFlight = pending.get(name);
        if (inFlight != null && inFlight == stamp || failed.containsKey(name) && failed.get(name) == stamp) {
            return;
        }
        failed.remove(name);
        pending.put(name, stamp);
        DECODER.execute(() -> {
            GifDecoder.GifImage image = null;
            try {
                image = file == null ? decodeBuiltin() : GifDecoder.decode(file);
            } catch (Exception | OutOfMemoryError e) {
                // A file the player dropped in that cannot be read is expected, not a mod error: one WARN line.
                LOGGER.warn("Skipped {} (unreadable or too large): {}", name, e.toString());
            }
            ready.add(new Decoded(name, stamp, image));
        });
    }

    /** Render thread: turns finished decodes into textures and HUD elements. */
    private static void drainReady() {
        Decoded d;
        while ((d = ready.poll()) != null) {
            Long inFlight = pending.get(d.name());
            if (inFlight == null || inFlight != d.stamp()) {
                continue;
            }
            pending.remove(d.name());
            if (d.gif() == null) {
                failed.put(d.name(), d.stamp());
                unload(d.name());
                continue;
            }
            try {
                applyGif(d.name(), d.gif(), d.stamp());
                LOGGER.info("Loaded GIF: {} ({} frames, {}x{})", d.name(), d.gif().frames().size(),
                        d.gif().width(), d.gif().height());
            } catch (Exception e) {
                LOGGER.error("Failed to load GIF: {}", d.name(), e);
                unload(d.name());
            }
        }
    }

    private static void unload(String name) {
        pending.remove(name);
        dropLoaded(name);
    }

    private static void dropLoaded(String name) {
        LoadedGif existing = loaded.remove(name);
        if (existing == null) {
            return;
        }
        if (existing.texture != null) {
            // release closes it and frees the id; closing it alone left a dead texture registered under the id.
            Minecraft.getInstance().getTextureManager().release(existing.textureId);
        }
        HudElementRegistry.unregister(existing.elementId);
    }

    private static void applyGif(String name, GifDecoder.GifImage decoded, long stamp) {
        dropLoaded(name);

        LoadedGif entry = new LoadedGif(elementId(name),
                Identifier.fromNamespaceAndPath("killer560smod", "gif_player_" + (++textureSeq)), stamp);
        entry.gif = decoded;
        entry.lastFrameChangeAtMs = System.currentTimeMillis();

        double scale = Math.min(1.0, MAX_DISPLAY_SIZE / (double) Math.max(decoded.width(), decoded.height()));
        entry.displayWidth = Math.max(1, (int) Math.round(decoded.width() * scale));
        entry.displayHeight = Math.max(1, (int) Math.round(decoded.height() * scale));

        NativeImage image = new NativeImage(decoded.width(), decoded.height(), false);
        GifTextureUtil.writeFrame(image, decoded.frames().get(0).pixels());
        // DynamicTexture's own (Supplier, NativeImage) constructor already creates the GPU texture
        // and calls upload() internally - no need to upload again here.
        entry.texture = new DynamicTexture(() -> "killer560smod gif player: " + name, image);
        Minecraft.getInstance().getTextureManager().register(entry.textureId, entry.texture);

        loaded.put(name, entry);
        registerHudElement(name, entry);
    }

    /** The built-in GIF from the jar, decoded once and kept (DVD shares it through {@link #decodeListed}). */
    private static synchronized GifDecoder.GifImage decodeBuiltin() throws IOException {
        if (builtinDecoded == null) {
            try (java.io.InputStream in = GifPlayerFeature.class.getResourceAsStream(BUILTIN_RESOURCE)) {
                if (in == null) {
                    throw new IOException("missing resource " + BUILTIN_RESOURCE);
                }
                builtinDecoded = GifDecoder.decode(in, BUILTIN_RESOURCE);
            }
        }
        return builtinDecoded;
    }

    private static void registerHudElement(String name, LoadedGif entry) {
        // Staggered default so multiple gifs don't all spawn stacked in the exact same corner.
        int index = loaded.size();
        boolean builtin = isBuiltinLoaded(name);
        HudElementRegistry.register(new HudElement() {
            @Override
            public String id() {
                return entry.elementId;
            }

            @Override
            public String displayName() {
                return "GIF: " + GifPlayerFeature.displayName(name);
            }

            @Override
            public int defaultX() {
                if (builtin) {
                    var window = Minecraft.getInstance().getWindow();
                    if (window != null) {
                        int scaledW = Math.round(width() * HudElementRegistry.resolveScale(this));
                        return window.getGuiScaledWidth() - scaledW - BUILTIN_RIGHT_MARGIN;
                    }
                }
                return 20 + (index * 20);
            }

            @Override
            public int defaultY() {
                return builtin ? BUILTIN_DEFAULT_Y : 20 + (index * 20);
            }

            @Override
            public float defaultScale() {
                return builtin ? BUILTIN_DEFAULT_SCALE : 1.0f;
            }

            @Override
            public int width() {
                return entry.displayWidth;
            }

            @Override
            public int height() {
                return entry.displayHeight;
            }

            @Override
            public boolean isEnabledInSettings() {
                return GifPlayerConfig.getInstance().isEnabled();
            }

            @Override
            public void render(GuiGraphicsExtractor graphics, int x, int y) {
                drawFrame(entry, graphics, x, y);
            }
        });
    }

    /** Called every frame from {@link com.killer560.hub.hud.GuiOverlays}. */
    public static void renderOverlay(GuiGraphicsExtractor graphics) {
        if (!audioInitDone) {
            audioInitDone = true;
            GifAudioFeature.reload();
        }
        if (!ready.isEmpty()) {
            drainReady();
        }
        // GIFs and DVDs are not drawn over a storage or inventory screen.
        // The switch first: it is off for nearly everyone, and the container test reads the screen.
        if (!GifPlayerConfig.getInstance().isEnabled() || com.killer560.hub.hud.GuiOverlays.containerOpen()) {
            return;
        }
        if (!gifsRequested) {
            gifsRequested = true;
            DECODER.execute(() -> {
                Map<Path, Long> scanned = scan();
                Minecraft.getInstance().execute(() -> sync(scanned));
            });
        }
        if (loaded.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        float speed = Math.max(0.1f, GifPlayerConfig.getInstance().getSpeedMultiplier());
        for (Map.Entry<String, LoadedGif> mapEntry : loaded.entrySet()) {
            LoadedGif entry = mapEntry.getValue();
            advanceFrame(entry, now, speed);
            // byId, not a Stream: this loop runs for every loaded GIF every frame.
            HudElement element = HudElementRegistry.byId(entry.elementId);
            if (element == null) {
                continue;
            }
            int[] pos = HudElementRegistry.resolvePosition(element);
            float scale = HudElementRegistry.resolveScale(element);
            // The element's render() just forward to drawFrame, so it is also the HUD editor's preview -
            // this in-game loop is the call that means the GIF was really on screen.
            HudSeen.markDrawn(entry.elementId);
            graphics.pose().pushMatrix();
            graphics.pose().translate(pos[0], pos[1]);
            graphics.pose().scale(scale, scale);
            drawFrame(entry, graphics, 0, 0);
            graphics.pose().popMatrix();
        }
    }

    /** Steps to the frame that is due now and uploads it once, however many frames were skipped. */
    private static void advanceFrame(LoadedGif entry, long now, float speed) {
        List<GifDecoder.Frame> frames = entry.gif.frames();
        int count = frames.size();
        if (count <= 1) {
            return;
        }
        int index = entry.frameIndex;
        int steps = 0;
        while (steps < count) {
            long effectiveDelay = Math.round(frames.get(index).delayMs() / speed);
            if (now - entry.lastFrameChangeAtMs < effectiveDelay) {
                break;
            }
            entry.lastFrameChangeAtMs += effectiveDelay;
            index = (index + 1) % count;
            steps++;
        }
        if (steps == 0) {
            return;
        }
        if (steps == count) {
            // A whole loop behind (the GIF was not drawn while a container was open): restart the clock instead of
            // racing through the next frames to catch up.
            entry.lastFrameChangeAtMs = now;
        }
        entry.frameIndex = index;
        // Writing and uploading every skipped frame in turn would cost up to a full loop's worth after closing a chest.
        GifTextureUtil.writeFrame(entry.texture.getPixels(), frames.get(index).pixels());
        entry.texture.upload();
    }

    private static void drawFrame(LoadedGif entry, GuiGraphicsExtractor graphics, int x, int y) {
        if (entry.texture == null) {
            return;
        }
        GifTextureUtil.blit(graphics, entry.texture, x, y, entry.displayWidth, entry.displayHeight);
    }

    /** The GIF / audio folder, shared by every instance on the PC (the old per-instance one is moved in on first use). */
    public static Path folder() {
        return SharedFolders.folder("gifs", ModPaths.config("killer560smod-gifs"));
    }

    /** {@code Files.list(dir)}, or nothing when the folder does not exist yet (it is made when he opens it). */
    static Stream<Path> list(Path dir) throws IOException {
        return Files.isDirectory(dir) ? Files.list(dir) : Stream.empty();
    }

    /** {@code name} (DVD's GIF and corner-hit sound can come from a shared profile) as a file in {@link #folder()}, or null. */
    public static Path fileInFolder(String name) {
        return ModPaths.inFolder(folder(), name);
    }

    private static List<Path> gifFiles() throws IOException {
        return folderFiles(GifDecoder::isGif);
    }

    /** Every file in the folder that {@code kind} accepts, by name ignoring case (the audio side lists with it too). */
    static List<Path> folderFiles(java.util.function.Predicate<Path> kind) throws IOException {
        try (Stream<Path> stream = list(folder())) {
            return stream.filter(Files::isRegularFile)
                    .filter(kind)
                    .sorted((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()))
                    .collect(Collectors.toList());
        }
    }

    /** Every .gif filename currently in the folder, regardless of its enabled state - for the tab's
     *  per-file toggle list. */
    public static List<String> discoverFileNames() {
        try {
            return gifFiles().stream().map(p -> p.getFileName().toString()).collect(Collectors.toList());
        } catch (IOException e) {
            return List.of();
        }
    }

    /** What the GIF tab lists: every folder file, plus the built-in when no folder file has its name. */
    public static List<String> listedFileNames() {
        List<String> names = new java.util.ArrayList<>(discoverFileNames());
        if (!names.contains(BUILTIN_NAME)) {
            names.add(0, BUILTIN_NAME);
        }
        return names;
    }

    /** True when {@code name} is (or would be) served from the jar rather than the folder. */
    public static boolean isBuiltinLoaded(String name) {
        return BUILTIN_NAME.equals(name) && !Files.isRegularFile(folder().resolve(name));
    }

    /** Label for a GIF in the tab and HUD editor. */
    public static String displayName(String name) {
        return isBuiltinLoaded(name) ? "Dancing Cat Girl" : name;
    }

    /**
     * Decodes a GIF by the name {@link #listedFileNames()} gives it: the built-in from the jar when no folder file has
     * its name, otherwise the folder file. DVD uses this so the built-in Dancing Cat Girl can bounce too.
     */
    public static GifDecoder.GifImage decodeListed(String name) throws IOException {
        if (isBuiltinLoaded(name)) {
            return decodeBuiltin();
        }
        Path file = fileInFolder(name);
        if (file == null) {
            throw new IOException("Not a file in the GIF folder: " + name);
        }
        return GifDecoder.decode(file);
    }

    public static List<String> playingFileNames() {
        return List.copyOf(loaded.keySet());
    }

    private GifPlayerFeature() {
    }
}
