package com.killer560.hub.scoreboard;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import com.killer560.hub.util.DiskPoll;
import com.killer560.hub.util.ModLog;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** "Custom Background Image": a PNG ({@code background.png}) in the board's config folder, stretched over the board; looked at again every 2 s, off the render thread. */
public final class ScoreboardBackgroundImage {

    private static final Logger LOGGER = ModLog.get("killer560smod-customscoreboard");
    static final Path FILE = CustomScoreboardConfig.DATA_DIR.resolve("background.png");
    private static final Identifier TEXTURE_ID = Identifier.fromNamespaceAndPath("killer560smod", "customscoreboard/background");

    /** Decoded at 4 bytes a pixel: a picture larger than this (8K has 33 million) is not loaded. */
    private static final long MAX_PIXELS = 40_000_000L;

    /** The file as last read; {@code image} is null when it is no picture. */
    private record Picture(long modified, NativeImage image) {
    }

    private static final Picture NONE = new Picture(Long.MIN_VALUE, null);
    private static final DiskPoll<Picture> FILE_POLL = new DiskPoll<>(2000L, ScoreboardBackgroundImage::read);
    private static Picture shown = NONE;
    private static boolean registered;

    private ScoreboardBackgroundImage() {
    }

    /** @return the texture id if a usable image is loaded, else null. */
    static Identifier texture() {
        Picture now = FILE_POLL.get();
        if (now != null && now != shown) show(now);
        return registered ? TEXTURE_ID : null;
    }

    /** Forces a re-read on the next frame (the "Reload Image" button, and a profile load that swapped the image). */
    public static void reload() { FILE_POLL.reset(); }

    private static Picture read(Picture last) {
        long modified;
        try {
            if (!Files.isRegularFile(FILE)) return NONE;
            modified = Files.getLastModifiedTime(FILE).toMillis();
        } catch (Exception e) {
            return NONE;
        }
        if (last != null && last.modified() == modified) return last;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(FILE))) {
            in.mark(24);
            DataInputStream head = new DataInputStream(in);
            head.skipNBytes(16); // the PNG signature and the first chunk's length and name; width and height follow
            if ((long) head.readInt() * head.readInt() > MAX_PIXELS) throw new IOException("too many pixels");
            in.reset();
            return new Picture(modified, NativeImage.read(in));
        } catch (Exception e) {
            LOGGER.warn("[CustomScoreboard] Couldn't load {}: {}", FILE, e.toString());
            return new Picture(modified, null);
        }
    }

    private static void show(Picture picture) {
        shown = picture;
        if (registered) Minecraft.getInstance().getTextureManager().release(TEXTURE_ID);
        registered = false;
        if (picture.image() == null) return;
        try {
            DynamicTexture texture = new DynamicTexture(() -> "Custom Scoreboard Background", picture.image());
            texture.upload();
            Minecraft.getInstance().getTextureManager().register(TEXTURE_ID, texture);
            registered = true;
        } catch (Exception e) {
            LOGGER.warn("[CustomScoreboard] Couldn't show {}: {}", FILE, e.toString()); // e.g. larger than the graphics card takes
        }
    }

    static boolean fileExists() { return Files.isRegularFile(FILE); }
}
