package com.killer560.hub.gifplayer;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.system.MemoryUtil;

/**
 * The two small pieces of GIF-texture handling shared between {@link GifPlayerFeature} (one gif
 * pinned in a HUD corner) and {@code com.killer560.hub.dvd.DvdFeature} (a gif bouncing around the
 * screen) - split out so the hard-won v-flip fix below only has to exist once.
 */
public final class GifTextureUtil {

    /**
     * ARGB rows, top first, as a texture takes them: ABGR, bottom row first, already flipped for {@link #blit}. A pass over
     * every pixel, so it belongs on the thread that decoded the picture.
     */
    public static int[] toTexture(int[] argb, int w, int h) {
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            int src = y * w;
            // Written bottom-up (row h-1-y): v0=1,v1=0 in blit() below is REQUIRED on this engine (v0=0,v1=1 renders solid white), and that
            // mapping alone is upside down, so rows are pre-flipped here and the two cancel out.
            int dst = (h - 1 - y) * w;
            for (int x = 0; x < w; x++) {
                int px = argb[src + x];
                // ARGB -> ABGR: keep alpha and green, swap red and blue.
                out[dst + x] = (px & 0xFF00FF00) | ((px & 0xFF) << 16) | ((px >>> 16) & 0xFF);
            }
        }
        return out;
    }

    /** One bulk copy of a frame's {@link #toTexture} pixels into {@code image}, which must have the frame's size. */
    public static void writeFrame(NativeImage image, int[] pixels) {
        if (pixels.length != image.getWidth() * image.getHeight()) {
            throw new IllegalArgumentException(pixels.length + " pixels for " + image.getWidth() + "x" + image.getHeight());
        }
        MemoryUtil.memIntBuffer(image.getPointer(), pixels.length).put(pixels);
    }

    /** Draws {@code texture} (already frame-written via {@link #writeFrame}) at (x, y) sized
     *  width x height. */
    public static void blit(GuiGraphicsExtractor graphics, DynamicTexture texture, int x, int y, int width, int height) {
        // The 3rd/4th int params of this blit overload are the SECOND CORNER'S ABSOLUTE POSITION
        // The 3rd/4th int params of this blit overload are the SECOND CORNER'S ABSOLUTE position (x1, y1), not a width/height offset. Plain
        // width/height only works at a pose-translated origin (0,0), where the two are equal; at a moving screen position one corner stays
        // pinned and the box looks like it resizes in place.
        // v0=1, v1=0 (not the "obvious" 0,0,1,1) - see toTexture().
        graphics.blit(texture.getTextureView(), texture.getSampler(), x, y, x + width, y + height, 0f, 1f, 1f, 0f);
    }

    /** {@link #blit} showing only part of the texture: {@code u0..u1} across, {@code top..bottom} down, each 0..1 of the
     *  picture as written by {@link #writeFrame} (a main menu background cropped to fill the screen). */
    public static void blit(GuiGraphicsExtractor graphics, DynamicTexture texture, int x, int y, int width, int height,
                            float u0, float u1, float top, float bottom) {
        // Rows are pre-flipped (see toTexture), so the picture's top is v = 1 and its bottom v = 0.
        graphics.blit(texture.getTextureView(), texture.getSampler(), x, y, x + width, y + height, u0, u1, 1f - top,
                1f - bottom);
    }

    private GifTextureUtil() {
    }
}
