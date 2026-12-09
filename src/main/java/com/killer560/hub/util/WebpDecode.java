package com.killer560.hub.util;

import com.mojang.blaze3d.platform.NativeImage;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** WebP pictures through the bundled TwelveMonkeys reader (the JDK has none). */
public final class WebpDecode {

    /** Decodes WebP bytes into a fresh RGBA NativeImage (caller owns it). */
    public static NativeImage decode(byte[] bytes) throws IOException {
        BufferedImage img;
        ImageReader reader = new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi().createReaderInstance(null);
        try (ImageInputStream in = new com.twelvemonkeys.imageio.stream.ByteArrayImageInputStream(bytes)) {
            reader.setInput(in);
            img = reader.read(0);
        } finally {
            reader.dispose();
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int[] argb;
        if (img.getType() == BufferedImage.TYPE_INT_ARGB
                && img.getRaster().getDataBuffer() instanceof DataBufferInt db && db.getNumBanks() == 1
                && db.getOffset() == 0 && db.getData().length == w * h) {
            argb = db.getData(); // the reader's own array: no per-pixel colour model calls
        } else {
            argb = img.getRGB(0, 0, w, h, null, 0, w);
        }
        NativeImage out = new NativeImage(w, h, false);
        try {
            int i = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++, i++) {
                    int px = argb[i];
                    // ARGB -> ABGR: keep alpha and green, swap red and blue.
                    out.setPixelABGR(x, y, (px & 0xFF00FF00) | ((px & 0xFF) << 16) | ((px >>> 16) & 0xFF));
                }
            }
        } catch (RuntimeException e) {
            out.close();
            throw e;
        }
        return out;
    }

    private WebpDecode() {
    }
}
