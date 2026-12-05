package com.killer560.hub.gifplayer;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;

/**
 * The two small pieces of GIF-texture handling shared between {@link GifPlayerFeature} (one gif
 * pinned in a HUD corner) and {@code com.killer560.hub.dvd.DvdFeature} (a gif bouncing around the
 * screen) - split out so the hard-won v-flip fix below only has to exist once.
 */
public final class GifTextureUtil {

    /** Writes a decoded frame's pixels into {@code image}, already flipped for {@link #blit}. */
    public static void writeFrame(NativeImage image, int[] argb) {
        int w = image.getWidth();
        int h = image.getHeight();
        for (int y = 0; y < h; y++) {
            int row = y * w;
            // Written bottom-up (row h-1-y): v0=1,v1=0 in blit() below is REQUIRED on this engine (v0=0,v1=1 renders solid white), and that
            // mapping alone is upside down, so rows are pre-flipped here and the two cancel out.
            int dstY = h - 1 - y;
            for (int x = 0; x < w; x++) {
                int px = argb[row + x];
                // ARGB -> ABGR: keep alpha and green, swap red and blue.
                image.setPixelABGR(x, dstY, (px & 0xFF00FF00) | ((px & 0xFF) << 16) | ((px >>> 16) & 0xFF));
            }
        }
    }

    /** Draws {@code texture} (already frame-written via {@link #writeFrame}) at (x, y) sized
     *  width x height. */
    public static void blit(GuiGraphicsExtractor graphics, DynamicTexture texture, int x, int y, int width, int height) {
        // The 3rd/4th int params of this blit overload are the SECOND CORNER'S ABSOLUTE POSITION
        // The 3rd/4th int params of this blit overload are the SECOND CORNER'S ABSOLUTE position (x1, y1), not a width/height offset. Plain
        // width/height only works at a pose-translated origin (0,0), where the two are equal; at a moving screen position one corner stays
        // pinned and the box looks like it resizes in place.
        // v0=1, v1=0 (not the "obvious" 0,0,1,1) - see writeFrame().
        graphics.blit(texture.getTextureView(), texture.getSampler(), x, y, x + width, y + height, 0f, 1f, 1f, 0f);
    }

    /** {@link #blit} showing only part of the texture: {@code u0..u1} across, {@code top..bottom} down, each 0..1 of the
     *  picture as written by {@link #writeFrame} (a main menu background cropped to fill the screen). */
    public static void blit(GuiGraphicsExtractor graphics, DynamicTexture texture, int x, int y, int width, int height,
                            float u0, float u1, float top, float bottom) {
        // Rows are pre-flipped (see writeFrame), so the picture's top is v = 1 and its bottom v = 0.
        graphics.blit(texture.getTextureView(), texture.getSampler(), x, y, x + width, y + height, u0, u1, 1f - top,
                1f - bottom);
    }

    private GifTextureUtil() {
    }
}
