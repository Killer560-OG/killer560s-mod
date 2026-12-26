package com.killer560.hub.gifplayer;

import java.util.Iterator;
import java.awt.RenderingHints;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Manually composites GIF frames per the GIF89a disposal-method spec. {@link ImageIO}'s GIF reader
 * hands back each frame as its own (often partial, delta-only) sub-image at its own offset - it does
 * NOT composite them into full frames itself, so a naive {@code reader.read(i)} loop renders garbage
 * for any GIF that relies on incremental frames (i.e. most real-world GIFs).
 */
public final class GifDecoder {

    /** Upper bound on all decoded frames of one GIF together. */
    private static final long MAX_DECODED_BYTES = 768L * 1024 * 1024;

    /** {@code pixels}: {@link GifTextureUtil#toTexture}'s order, so showing a frame is one bulk copy. */
    public record Frame(int[] pixels, int delayMs) {
    }

    public record GifImage(int width, int height, List<Frame> frames) {
    }

    public static GifImage decode(Path file) throws IOException {
        if (!file.getFileName().toString().toLowerCase(Locale.US).endsWith(".gif")) {
            return still(file);
        }
        try (ImageInputStream stream = ImageIO.createImageInputStream(file.toFile())) {
            return decode(stream, String.valueOf(file));
        }
    }

    /** Refused above either, and a still picture is kept at no more than {@code STILL_SIDE} on its longest side. */
    private static final int MAX_SIDE = 8192;
    private static final long MAX_PIXELS = 40_000_000L;
    private static final int STILL_SIDE = 1024;

    private static GifImage still(Path file) throws IOException {
        if (Files.size(file) > 64L * 1024 * 1024) {
            throw new IOException("Picture file too large: " + file);
        }
        byte[] b = Files.readAllBytes(file);
        // ImageIO has no WebP reader of its own; the bundled one is made directly.
        boolean webp = b.length > 12 && new String(b, 8, 4, StandardCharsets.ISO_8859_1).equals("WEBP");
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(b))) {
            Iterator<ImageReader> readers = webp ? null : ImageIO.getImageReaders(in);
            if (!webp && !readers.hasNext()) {
                throw new IOException("Not a picture: " + file);
            }
            ImageReader reader = webp
                    ? new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi().createReaderInstance(null)
                    : readers.next();
            try {
                reader.setInput(in, false, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || w > MAX_SIDE || h > MAX_SIDE || (long) w * h > MAX_PIXELS) {
                    throw new IOException("Too many pixels (" + w + "x" + h + "): " + file);
                }
                BufferedImage img = reader.read(0);
                double s = Math.min(1.0, STILL_SIDE / (double) Math.max(w, h));
                int tw = Math.max(1, (int) Math.round(w * s));
                int th = Math.max(1, (int) Math.round(h * s));
                // Halved until close, then one last bilinear step; always into an ARGB image.
                int cw = w;
                int ch = h;
                while (cw / 2 >= tw && ch / 2 >= th) {
                    cw /= 2;
                    ch /= 2;
                    img = scaled(img, cw, ch);
                }
                img = scaled(img, tw, th);
                return new GifImage(tw, th, List.of(new Frame(
                        GifTextureUtil.toTexture(img.getRGB(0, 0, tw, th, null, 0, tw), tw, th), 1000)));
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage scaled(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    /** Decodes a GIF read from a stream - the built-in GIF bundled in the jar has no file on disk. */
    public static GifImage decode(java.io.InputStream in, String label) throws IOException {
        try (ImageInputStream stream = ImageIO.createImageInputStream(in)) {
            return decode(stream, label);
        }
    }

    private static GifImage decode(ImageInputStream stream, String file) throws IOException {
        if (stream == null) {
            throw new IOException("Couldn't open GIF: " + file);
        }
        ImageReader reader = ImageIO.getImageReadersBySuffix("gif").next();
        try {
            reader.setInput(stream, false);

            int screenWidth;
            int screenHeight;
            try {
                IIOMetadataNode screenDescriptor =
                        findNode((IIOMetadataNode) reader.getStreamMetadata().getAsTree("javax_imageio_gif_stream_1.0"),
                                "LogicalScreenDescriptor");
                screenWidth = Integer.parseInt(screenDescriptor.getAttribute("logicalScreenWidth"));
                screenHeight = Integer.parseInt(screenDescriptor.getAttribute("logicalScreenHeight"));
            } catch (Exception e) {
                screenWidth = reader.getWidth(0);
                screenHeight = reader.getHeight(0);
            }

            // Every frame is kept as a full int[] canvas.
            int frameCount = reader.getNumImages(true);
            if (frameCount <= 0) {
                throw new IOException("GIF has no frames: " + file);
            }
            checkFits(screenWidth, screenHeight, frameCount, file);
            BufferedImage canvas = new BufferedImage(screenWidth, screenHeight, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = canvas.createGraphics();

            List<Frame> frames = new ArrayList<>();
            String pendingDisposal = "none";
            Rectangle pendingRect = null;
            BufferedImage restoreSnapshot = null;

            for (int i = 0; i < frameCount; i++) {
                if (pendingRect != null) {
                    switch (pendingDisposal) {
                        case "restoreToBackgroundColor" -> {
                            g.setComposite(AlphaComposite.Clear);
                            g.fillRect(pendingRect.x, pendingRect.y, pendingRect.width, pendingRect.height);
                            g.setComposite(AlphaComposite.SrcOver);
                        }
                        case "restoreToPreviousState" -> {
                            if (restoreSnapshot != null) {
                                g.setComposite(AlphaComposite.Src);
                                g.drawImage(restoreSnapshot, 0, 0, null);
                                g.setComposite(AlphaComposite.SrcOver);
                            }
                        }
                        default -> {
                        }
                    }
                }

                checkFits(reader.getWidth(i), reader.getHeight(i), 1, file); // a frame names its own size
                BufferedImage frameImage = reader.read(i);
                IIOMetadataNode root = (IIOMetadataNode) reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
                IIOMetadataNode gce = findNode(root, "GraphicControlExtension");
                IIOMetadataNode imageDescriptor = findNode(root, "ImageDescriptor");

                String disposalMethod = gce != null ? gce.getAttribute("disposalMethod") : "none";
                int delayCenti = gce != null && !gce.getAttribute("delayTime").isEmpty()
                        ? Integer.parseInt(gce.getAttribute("delayTime")) : 10;
                int ix = imageDescriptor != null ? Integer.parseInt(imageDescriptor.getAttribute("imageLeftPosition")) : 0;
                int iy = imageDescriptor != null ? Integer.parseInt(imageDescriptor.getAttribute("imageTopPosition")) : 0;

                if ("restoreToPreviousState".equals(disposalMethod)) {
                    restoreSnapshot = deepCopy(canvas);
                }

                g.setComposite(AlphaComposite.SrcOver);
                g.drawImage(frameImage, ix, iy, null);

                int delayMs = delayCenti * 10;
                if (delayMs <= 10) {
                    delayMs = 100;
                }
                frames.add(new Frame(GifTextureUtil.toTexture(canvas.getRGB(0, 0, screenWidth, screenHeight, null, 0,
                        screenWidth), screenWidth, screenHeight), delayMs));

                pendingDisposal = disposalMethod;
                pendingRect = new Rectangle(ix, iy, frameImage.getWidth(), frameImage.getHeight());
            }

            g.dispose();
            return new GifImage(screenWidth, screenHeight, frames);
        } finally {
            reader.dispose();
        }
    }

    /** Refuses frames that would not fit in memory, before a picture of that size is made. */
    private static void checkFits(int w, int h, int frames, String file) throws IOException {
        if ((long) w * h * 4L * frames > MAX_DECODED_BYTES) {
            throw new IOException("GIF too large to hold in memory (" + w + "x" + h + ", " + frames + " frames): " + file);
        }
    }

    private static BufferedImage deepCopy(BufferedImage source) {
        BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(source, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static IIOMetadataNode findNode(IIOMetadataNode root, String name) {
        if (root == null) {
            return null;
        }
        for (int i = 0; i < root.getLength(); i++) {
            org.w3c.dom.Node child = root.item(i);
            if (child.getNodeName().equalsIgnoreCase(name)) {
                return (IIOMetadataNode) child;
            }
        }
        return null;
    }

    /** A file the GIF Player plays: a GIF, or a still picture (PNG, JPEG, WebP, BMP) shown as a one-frame GIF. */
    public static boolean isGif(Path file) {
        String n = file.getFileName().toString().toLowerCase(Locale.US);
        return n.endsWith(".gif") || n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg")
                || n.endsWith(".webp") || n.endsWith(".bmp");
    }

    private GifDecoder() {
    }
}
