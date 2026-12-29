package com.killer560.hub.util;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.compat.McWindow;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.slf4j.Logger;

import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.function.BooleanSupplier;
import java.util.concurrent.locks.LockSupport;

/**
 * Stream Safe world drawing (cheat build, Windows): boxes and lines a feature hands here are NOT drawn into the game's
 * frame. The render thread only projects their corners to screen pixels; a background thread rasterizes the 2D shapes into
 * a click-through layered window over the game that {@code WDA_EXCLUDEFROMCAPTURE} keeps out of screen capture (GDI,
 * Desktop Duplication, Windows.Graphics.Capture), and pushes only the changed rectangle. Without depth, a box on the
 * overlay is never cut by walls. If the window cannot be made nothing is drawn at all (never the game's own copy).
 *
 * <p>A feature that changes the world itself (blocks shown as glass) has nothing to move: it asks {@link Key#on()} and
 * shows the real blocks while that is true, to the player too.
 */
public final class StreamSafeOverlay {

    private static final Logger LOGGER = ModLog.get("killer560smod-streamsafe");
    public static final boolean SUPPORTED = BuildVariant.CHEAT_FEATURES_ENABLED && Platform.isWindows();
    /** What a feature draws, for the Stream Safe card's group switches. */
    public enum Category { HUD, BLOCKS, MOBS }

    /** The card's All Features and Only Certain Features switches; set by the streamer module. */
    public static volatile BooleanSupplier allSwitch = () -> false;
    public static volatile BooleanSupplier onlySwitch = () -> false;

    private static final int WDA_EXCLUDEFROMCAPTURE = 0x11;
    private static final int WS_POPUP = 0x80000000;
    private static final int EX_STYLE = (int) Win32.WS_EX_LAYERED | 0x20 /* TRANSPARENT */ | 0x08000000 /* NOACTIVATE */
            | (int) Win32.WS_EX_TOOLWINDOW;
    private static final float NEAR_W = 0.05f;
    private static final long IDLE_STOP_NS = 5_000_000_000L;
    private static final int LINE = 0;
    private static final int HULL = 1;
    private static final int TEXT = 2;

    private StreamSafeOverlay() {
    }

    /** One feature's row on the Stream Safe card: its own switch, kept in its own config. */
    public record Feature(String name, Category category, BooleanSupplier get,
                          java.util.function.Consumer<Boolean> setAndSave) {
    }

    private static final java.util.List<Feature> FEATURES = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Called once by a feature's module: its switch shows on the Stream Safe card (cheat build, Windows only). */
    public static void feature(String name, Category category, BooleanSupplier get,
                               java.util.function.Consumer<Boolean> setAndSave) {
        if (SUPPORTED) FEATURES.add(new Feature(name, category, get, setAndSave));
    }

    /** The Stream Safe card's per-feature rows, sorted by name. */
    public static java.util.List<Feature> features() {
        return FEATURES.stream().sorted(java.util.Comparator.comparing(f -> f.name().toLowerCase(java.util.Locale.ROOT)))
                .toList();
    }

    /** Whether a feature draws through here: All Features, or Only Certain Features with it {@code ticked}. */
    public static boolean on(boolean ticked) {
        return SUPPORTED && (allSwitch.getAsBoolean() || ticked && onlySwitch.getAsBoolean());
    }

    /** Per-feature switches of {@link #key}, kept by the streamer module. */
    public static volatile java.util.function.Predicate<String> nameSwitch = n -> false;
    public static volatile java.util.function.BiConsumer<String, Boolean> setNameSwitch = (n, v) -> { };

    /**
     * A feature whose drawing moves to the overlay as it is: world boxes, lines and labels drawn inside
     * {@link #draw} and HUD calls through {@link #text} / {@link #fill}. {@code cheat} at each site is whether what is
     * about to be drawn is the cheat part; a legit drawing is never moved.
     */
    public record Key(String name, Category category) {
        public boolean on() {
            return SUPPORTED && StreamSafeOverlay.on(nameSwitch.test(name));
        }

        public void draw(LevelRenderContext context, boolean cheat, java.util.function.Consumer<LevelRenderContext> body) {
            boolean safe = start(context, cheat);
            try {
                body.accept(context);
            } finally {
                stop(safe);
            }
        }

        /** {@link #draw} without a callback: {@code stop(start(..))} around the drawing. The drawing code still runs
         *  when the overlay failed; its shapes are then dropped, never drawn in the game. */
        /** {@code draw}, then, when that left the frame, what the legit build would draw, into the frame. */
        public void draw(LevelRenderContext context, boolean cheat, java.util.function.Consumer<LevelRenderContext> body,
                         java.util.function.Consumer<LevelRenderContext> legit) {
            boolean safe = start(context, cheat);
            try {
                body.accept(context);
            } finally {
                stop(safe);
            }
            if (safe) legit.accept(context);
        }

        public boolean start(LevelRenderContext context, boolean cheat) {
            if (!cheat || !on()) return false;
            begin(context);
            capturing = true;
            return true;
        }

        public void stop(boolean started) {
            if (started) capturing = false;
        }
    }

    public static Key key(String name, Category category) {
        Key k = new Key(name, category);
        feature(name, category, () -> nameSwitch.test(name), v -> setNameSwitch.accept(name, v));
        return k;
    }

    // ---- render thread ---------------------------------------------------------------------------------------------

    /** Set inside {@link Key#draw}: McRender hands its geometry and text here instead of to the game. */
    public static boolean capturing;

    private static final Capture CAPTURE = new Capture();

    /** Runs a world-space geometry callback into the overlay: pairs of vertices are lines, otherwise quads. */
    public static void capture(LevelRenderContext context, McRender.Geometry geometry) {
        com.mojang.blaze3d.vertex.PoseStack pose = context.poseStack();
        Vec3 cam = McRender.cameraPos(context);
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        CAPTURE.n = 0;
        CAPTURE.lines = false;
        geometry.draw(pose.last(), CAPTURE);
        pose.popPose();
        if (!began) return;
        long t0 = System.nanoTime();
        CAPTURE.emit();
        renderNs += System.nanoTime() - t0;
    }

    private static final StringBuilder RUN = new StringBuilder();

    /** A billboarded world label: {@code pose} already places text space, camera-relative. */
    public static void worldText(com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.gui.Font font,
                                 net.minecraft.util.FormattedCharSequence text, float x, float y, int argb) {
        if (!began) return;
        long t0 = System.nanoTime();
        Matrix4f m = pose.last().pose();
        StringBuilder plain = new StringBuilder();
        text.accept((index, style, cp) -> {
            plain.appendCodePoint(cp);
            return true;
        });
        float cx = x + McRender.textWidth(font, plain.toString()) / 2f;
        org.joml.Vector3f top = m.transformPosition(cx, y, 0f, new org.joml.Vector3f());
        org.joml.Vector3f bottom = m.transformPosition(cx, y + 9f, 0f, new org.joml.Vector3f());
        corner(0, camX + top.x, camY + top.y, camZ + top.z);
        corner(1, camX + bottom.x, camY + bottom.y, camZ + bottom.z);
        if (CW[0] >= NEAR_W && CW[1] >= NEAR_W) {
            float tx = sx(CX[0], CW[0]), ty = sy(CY[0], CW[0]);
            float h = (float) Math.hypot(sx(CX[1], CW[1]) - tx, sy(CY[1], CW[1]) - ty);
            putText(build, tx, ty, h, true, text, argb);
        }
        renderNs += System.nanoTime() - t0;
    }

    /** TEXT color x y height centered runs {color length chars...}; a run is one style color. */
    private static void putText(Shapes s, float x, float y, float h, boolean centered,
                                net.minecraft.util.FormattedCharSequence text, int argb) {
        int a = argb >>> 24 == 0 ? 0xFF000000 : argb & 0xFF000000;
        s.put(TEXT);
        s.put(Float.intBitsToFloat(a | argb & 0xFFFFFF));
        s.put(x);
        s.put(y);
        s.put(h);
        s.put(centered ? 1 : 0);
        int runsAt = s.n;
        s.put(0);
        RUN.setLength(0);
        int[] color = {argb & 0xFFFFFF};
        int[] runs = {0};
        text.accept((index, style, cp) -> {
            int c = style.getColor() == null ? argb & 0xFFFFFF : style.getColor().getValue();
            if (c != color[0] && !RUN.isEmpty()) {
                putRun(s, a | color[0]);
                runs[0]++;
            }
            color[0] = c;
            RUN.appendCodePoint(cp);
            return true;
        });
        if (!RUN.isEmpty()) {
            putRun(s, a | color[0]);
            runs[0]++;
        }
        s.d[runsAt] = runs[0];
        s.count++;
    }

    private static void putRun(Shapes s, int argb) {
        s.put(Float.intBitsToFloat(argb));
        s.put(RUN.length());
        for (int i = 0; i < RUN.length(); i++) s.put(RUN.charAt(i));
        RUN.setLength(0);
    }

    // ---- HUD ----------------------------------------------------------------------------------------------------------

    /** HUD shapes of this frame; they go out with the next world frame's. */
    private static final Shapes hud = new Shapes();
    private static final org.joml.Vector2f P0 = new org.joml.Vector2f(), P1 = new org.joml.Vector2f();

    /** {@code graphics.text}, or the same line on the overlay while {@code key} is Stream Safe. */
    public static void text(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Key key,
                            net.minecraft.client.gui.Font font, String text, int x, int y, int argb, boolean shadow) {
        text(graphics, key, font, com.killer560.hub.hud.HudTextCache.visualOrder(text), x, y, argb, shadow);
    }

    /** The HUD editor shows the HUD itself; any other time a Stream Safe HUD is only on the overlay. */
    private static boolean onScreen(Key key) {
        return !key.on() || McCompat.screen(Minecraft.getInstance()) instanceof com.killer560.hub.hud.HudEditorScreen;
    }

    public static void text(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Key key,
                            net.minecraft.client.gui.Font font, net.minecraft.util.FormattedCharSequence text, int x, int y,
                            int argb, boolean shadow) {
        if (onScreen(key)) {
            graphics.text(font, text, x, y, argb, shadow);
            return;
        }
        if (!listen()) return;
        int scale = Minecraft.getInstance().getWindow().getGuiScale();
        graphics.pose().transformPosition(x, y, P0);
        graphics.pose().transformPosition(x, y + 9, P1);
        putText(hud, P0.x * scale, P0.y * scale, P0.distance(P1) * scale, false, text, argb);
    }

    /** {@code graphics.outline}, or the same frame on the overlay while {@code key} is Stream Safe. */
    public static void outline(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Key key, int x, int y, int w, int h,
                               int argb) {
        if (onScreen(key)) {
            graphics.outline(x, y, w, h, argb);
            return;
        }
        fill(graphics, key, x, y, x + w, y + 1, argb);
        fill(graphics, key, x, y + h - 1, x + w, y + h, argb);
        fill(graphics, key, x, y + 1, x + 1, y + h - 1, argb);
        fill(graphics, key, x + w - 1, y + 1, x + w, y + h - 1, argb);
    }

    /** {@code graphics.fill}, or the same rectangle on the overlay while {@code key} is Stream Safe. */
    public static void fill(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Key key, int x0, int y0, int x1,
                            int y1, int argb) {
        if (onScreen(key)) {
            graphics.fill(x0, y0, x1, y1, argb);
            return;
        }
        if (!listen()) return;
        int scale = Minecraft.getInstance().getWindow().getGuiScale();
        graphics.pose().transformPosition(x0, y0, P0);
        graphics.pose().transformPosition(x1, y1, P1);
        hud.put(HULL);
        hud.put(Float.intBitsToFloat(argb));
        hud.put(4);
        hud.put(P0.x * scale); hud.put(P0.y * scale);
        hud.put(P1.x * scale); hud.put(P0.y * scale);
        hud.put(P1.x * scale); hud.put(P1.y * scale);
        hud.put(P0.x * scale); hud.put(P1.y * scale);
        hud.count++;
    }

    private static boolean listen() {
        if (!SUPPORTED || broken) {
            sayFailureOnce();
            return false;
        }
        if (!listening) {
            listening = true;
            LevelRenderEvents.END_MAIN.register(c -> publish());
        }
        return true;
    }

    /** This frame's projection with hurt tilt, view bob and nausea ({@code StreamSafeProjectionMixin}). */
    public static Matrix4f worldProjection;
    private static final Matrix4f CLIP = new Matrix4f();
    private static double camX, camY, camZ;
    private static float fbW, fbH;
    private static boolean began;
    private static boolean listening;
    private static boolean publishedShapes;
    private static boolean saidFailure;
    private static long beganNs;
    private static final float[] CX = new float[8], CY = new float[8], CW = new float[8];
    private static final float[] HX = new float[24], HY = new float[24];

    /** Shapes in framebuffer pixels: LINE argb width x1 y1 x2 y2 | HULL argb n x0 y0 ... */
    static final class Shapes {
        float[] d = new float[1024];
        int n;
        int count;
        int fbW, fbH;
        boolean visible;
        long publishedNs;

        void put(float v) {
            if (n == d.length) d = java.util.Arrays.copyOf(d, d.length * 2);
            d[n++] = v;
        }
    }

    private static final Object LOCK = new Object();
    private static Shapes build = new Shapes();
    private static Shapes pending = new Shapes();
    private static Shapes drawing = new Shapes();
    private static boolean pendingFresh;

    /**
     * Starts (once per frame) collecting shapes for the overlay. Returns false when nothing may be drawn this frame
     * (overlay failed, hidden); the caller then draws nothing, never the game's own copy.
     */
    public static boolean begin(LevelRenderContext context) {
        if (!listen()) return false;
        if (began) return true;
        long t0 = System.nanoTime();
        began = true;
        beganNs = t0;
        build.n = 0;
        build.count = 0;
        CameraRenderState cam = context.levelState().cameraRenderState;
        Vec3 p = cam.pos;
        camX = p.x;
        camY = p.y;
        camZ = p.z;
        CLIP.set(worldProjection != null ? worldProjection : cam.projectionMatrix).mul(cam.viewRotationMatrix);
        RenderTarget main = McRender.mainRenderTarget(Minecraft.getInstance());
        fbW = main.width;
        fbH = main.height;
        renderNs += System.nanoTime() - t0;
        return true;
    }

    /** An axis-aligned box: outline edges in {@code lineArgb} (alpha 0 = none), filled silhouette in {@code fillArgb}. */
    public static void box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                           int lineArgb, float width, int fillArgb) {
        if (!began) return;
        long t0 = System.nanoTime();
        for (int i = 0; i < 8; i++) {
            corner(i, (i & 1) == 0 ? minX : maxX, (i & 2) == 0 ? minY : maxY, (i & 4) == 0 ? minZ : maxZ);
        }
        int h = 0;
        for (int a = 0; a < 8; a++) {
            for (int bit = 1; bit < 8; bit <<= 1) {
                if ((a & bit) != 0) continue;
                int b = a | bit;
                float aw = CW[a], bw = CW[b];
                if (aw < NEAR_W && bw < NEAR_W) continue;
                float ax = CX[a], ay = CY[a], bx = CX[b], by = CY[b];
                if (aw < NEAR_W) {
                    float t = (NEAR_W - aw) / (bw - aw);
                    ax += (bx - ax) * t; ay += (by - ay) * t; aw = NEAR_W;
                } else if (bw < NEAR_W) {
                    float t = (NEAR_W - bw) / (aw - bw);
                    bx += (ax - bx) * t; by += (ay - by) * t; bw = NEAR_W;
                }
                float sx1 = sx(ax, aw), sy1 = sy(ay, aw), sx2 = sx(bx, bw), sy2 = sy(by, bw);
                if ((lineArgb >>> 24) != 0) line2d(lineArgb, width, sx1, sy1, sx2, sy2);
                HX[h] = sx1; HY[h++] = sy1;
                HX[h] = sx2; HY[h++] = sy2;
            }
        }
        if ((fillArgb >>> 24) != 0 && h >= 3) {
            Shapes s = build;
            s.put(HULL);
            s.put(Float.intBitsToFloat(fillArgb));
            s.put(h);
            for (int i = 0; i < h; i++) {
                s.put(HX[i]);
                s.put(HY[i]);
            }
            s.count++;
        }
        renderNs += System.nanoTime() - t0;
    }

    /** A world line, clipped at the near plane. */
    public static void line(double x1, double y1, double z1, double x2, double y2, double z2, int argb, float width) {
        if (!began) return;
        long t0 = System.nanoTime();
        corner(0, x1, y1, z1);
        corner(1, x2, y2, z2);
        float aw = CW[0], bw = CW[1];
        if (aw >= NEAR_W || bw >= NEAR_W) {
            float ax = CX[0], ay = CY[0], bx = CX[1], by = CY[1];
            if (aw < NEAR_W) {
                float t = (NEAR_W - aw) / (bw - aw);
                ax += (bx - ax) * t; ay += (by - ay) * t; aw = NEAR_W;
            } else if (bw < NEAR_W) {
                float t = (NEAR_W - bw) / (aw - bw);
                bx += (ax - bx) * t; by += (ay - by) * t; bw = NEAR_W;
            }
            line2d(argb, width, sx(ax, aw), sy(ay, aw), sx(bx, bw), sy(by, bw));
        }
        renderNs += System.nanoTime() - t0;
    }

    private static void corner(int i, double x, double y, double z) {
        float rx = (float) (x - camX), ry = (float) (y - camY), rz = (float) (z - camZ);
        Matrix4f m = CLIP;
        CX[i] = m.m00() * rx + m.m10() * ry + m.m20() * rz + m.m30();
        CY[i] = m.m01() * rx + m.m11() * ry + m.m21() * rz + m.m31();
        CW[i] = m.m03() * rx + m.m13() * ry + m.m23() * rz + m.m33();
    }

    private static float sx(float x, float w) { return (x / w * 0.5f + 0.5f) * fbW; }

    private static float sy(float y, float w) { return (0.5f - y / w * 0.5f) * fbH; }

    private static void line2d(int argb, float width, float x1, float y1, float x2, float y2) {
        Shapes s = build;
        s.put(LINE);
        s.put(Float.intBitsToFloat(argb));
        s.put(width);
        s.put(x1); s.put(y1); s.put(x2); s.put(y2);
        s.count++;
    }

    /** After the world's features drew: hands this frame's shapes to the overlay thread (an empty frame clears it). */
    private static void publish() {
        if (!began && !publishedShapes && hud.count == 0) return;
        long t0 = System.nanoTime();
        Minecraft mc = Minecraft.getInstance();
        var screen = McCompat.screen(mc);
        boolean visible = (screen == null || screen instanceof ChatScreen) && !HighlightSuppression.hides();
        Shapes s = build;
        if (!began) {
            s.n = 0;
            s.count = 0;
            RenderTarget main = McRender.mainRenderTarget(mc);
            fbW = main.width;
            fbH = main.height;
        }
        for (int i = 0; i < hud.n; i++) s.put(hud.d[i]);
        s.count += hud.count;
        hud.n = 0;
        hud.count = 0;
        s.fbW = (int) fbW;
        s.fbH = (int) fbH;
        s.visible = visible && s.count > 0;
        s.publishedNs = began ? beganNs : t0;
        publishedShapes = s.visible;
        began = false;
        if (s.visible && McWindow.isFullscreen(mc.getWindow()) && !saidFullscreen) {
            saidFullscreen = true;
            ModChat.send("Stream Safe", ModChat.bad("In exclusive fullscreen Windows may not show the Stream Safe boxes."
                    + " Use windowed or borderless."));
        }
        if (gameHwnd == 0L) {
            gameHwnd = McWindow.win32Handle(mc.getWindow());
        }
        synchronized (LOCK) {
            Shapes t = pending;
            pending = s;
            build = t;
            pendingFresh = true;
        }
        renderNs += System.nanoTime() - t0;
        renderFrames++;
        ensureThread();
        LockSupport.unpark(thread);
    }

    private static boolean saidFullscreen;

    private static void sayFailureOnce() {
        if (broken && !saidFailure) {
            saidFailure = true;
            ModChat.send("Stream Safe", ModChat.bad("Stream Safe could not open its window, so these highlights are not"
                    + " drawn at all (viewers see nothing either)."));
        }
    }

    /** Collects a geometry callback's camera-relative vertices. */
    private static final class Capture implements com.mojang.blaze3d.vertex.VertexConsumer {
        float[] v = new float[256 * 3];
        int[] color = new int[256];
        int n;
        boolean lines;
        float width = 1f;

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) {
            if (n == color.length) {
                v = java.util.Arrays.copyOf(v, v.length * 2);
                color = java.util.Arrays.copyOf(color, color.length * 2);
            }
            v[3 * n] = x;
            v[3 * n + 1] = y;
            v[3 * n + 2] = z;
            color[n++] = -1;
            return this;
        }

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) {
            if (n > 0) color[n - 1] = a << 24 | r << 16 | g << 8 | b;
            return this;
        }

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setColor(int argb) {
            if (n > 0) color[n - 1] = argb;
            return this;
        }

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float w) { return this; }

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int w) { return this; }

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int w) { return this; }

        public com.mojang.blaze3d.vertex.VertexConsumer setUv3(float u, float w) { return this; }   // 26.3 only

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }

        @Override
        public com.mojang.blaze3d.vertex.VertexConsumer setLineWidth(float w) {
            lines = true;
            width = w;
            return this;
        }

        void emit() {
            if (lines) {
                for (int i = 0; i + 1 < n; i += 2) {
                    line(camX + v[3 * i], camY + v[3 * i + 1], camZ + v[3 * i + 2], camX + v[3 * i + 3],
                            camY + v[3 * i + 4], camZ + v[3 * i + 5], color[i], width);
                }
                return;
            }
            for (int q = 0; q + 3 < n; q += 4) quad(q, color[q]);
        }

        private void quad(int q, int argb) {
            int out = 0;
            for (int k = 0; k < 4; k++) {
                int o = 3 * (q + k);
                corner(k, camX + v[o], camY + v[o + 1], camZ + v[o + 2]);
            }
            for (int k = 0; k < 4; k++) {   // clip the face at the near plane
                int j = (k + 1) & 3;
                boolean in = CW[k] >= NEAR_W, next = CW[j] >= NEAR_W;
                if (in) {
                    HX[out] = sx(CX[k], CW[k]);
                    HY[out++] = sy(CY[k], CW[k]);
                }
                if (in != next) {
                    float t = (NEAR_W - CW[k]) / (CW[j] - CW[k]);
                    HX[out] = sx(CX[k] + (CX[j] - CX[k]) * t, NEAR_W);
                    HY[out++] = sy(CY[k] + (CY[j] - CY[k]) * t, NEAR_W);
                }
            }
            if (out < 3) return;
            Shapes s = build;
            s.put(HULL);
            s.put(Float.intBitsToFloat(argb));
            s.put(out);
            for (int i = 0; i < out; i++) {
                s.put(HX[i]);
                s.put(HY[i]);
            }
            s.count++;
        }
    }

    // ---- overlay thread ---------------------------------------------------------------------------------------------

    private static volatile boolean broken;
    private static volatile long gameHwnd;
    private static Thread thread;
    private static long hwnd, memDc, dib;
    private static IntBuffer px;
    private static int winX, winY, winW, winH;
    private static boolean shown, fullPushNext;
    private static int dirtyX0, dirtyY0, dirtyX1, dirtyY1;   // what is drawn now, in client pixels
    private static Memory info;
    private static final float[] QX = new float[4], QY = new float[4];
    private static final float[] PX = new float[24], PY = new float[24];

    // test hooks / measurements
    private static volatile long renderNs, renderFrames, overlayNs, overlayMaxNs, overlayFrames, latencyNs, latencyMaxNs,
            pushes, lastShapeCount;
    private static volatile int affinity;

    private static synchronized void ensureThread() {
        if (thread != null && thread.isAlive()) return;
        thread = new Thread(StreamSafeOverlay::loop, "killer560smod-streamsafe");
        thread.setDaemon(true);
        thread.start();
    }

    private static void loop() {
        long idleSince = System.nanoTime();
        try {
            while (true) {
                Shapes s = null;
                synchronized (LOCK) {
                    if (pendingFresh) {
                        pendingFresh = false;
                        Shapes t = drawing;
                        drawing = pending;
                        pending = t;
                        s = drawing;
                    }
                }
                long now = System.nanoTime();
                if (s != null) {
                    draw(s);
                    long done = System.nanoTime();
                    long took = done - now;
                    overlayNs += took;
                    overlayMaxNs = Math.max(overlayMaxNs, took);
                    long lat = done - s.publishedNs;
                    latencyNs += lat;
                    latencyMaxNs = Math.max(latencyMaxNs, lat);
                    overlayFrames++;
                    if (s.visible) idleSince = done;
                } else if (now - idleSince > IDLE_STOP_NS) {
                    synchronized (StreamSafeOverlay.class) {
                        synchronized (LOCK) {
                            if (!pendingFresh) {
                                free();
                                thread = null;
                                return;
                            }
                        }
                    }
                }
                LockSupport.parkNanos(50_000_000L);
            }
        } catch (Throwable t) {
            broken = true;
            LOGGER.error("[StreamSafe] overlay failed; Stream Safe highlights are off for this session", t);
            try {
                free();
            } catch (Throwable ignored) {
                // never throw out of the failure path
            }
        }
    }

    private static void draw(Shapes s) {
        long game = gameHwnd;
        Throwable err = Win32.ensureLoaded();
        if (err != null || Win32.user32() == null || game == 0L) throw new IllegalStateException("Win32 unavailable", err);
        Win32.User32 u = Win32.user32();
        lastShapeCount = s.visible ? s.count : 0;
        int[] client = Win32.clientRectOnScreen(game);
        if (!s.visible || client == null || client[2] <= 0 || client[3] <= 0 || !u.IsWindowVisible(game) || u.IsIconic(game)) {
            hide();
            return;
        }
        ensureWindow(u, game, client);
        IntBuffer b = px;
        // Clear what the last frame drew, then draw this one; the pushed rectangle covers both.
        int ox0 = dirtyX0, oy0 = dirtyY0, ox1 = dirtyX1, oy1 = dirtyY1;
        for (int y = oy0; y < oy1; y++) {
            int row = y * winW;
            for (int x = ox0; x < ox1; x++) b.put(row + x, 0);
        }
        dirtyX0 = winW; dirtyY0 = winH; dirtyX1 = 0; dirtyY1 = 0;
        float scx = winW / (float) Math.max(1, s.fbW), scy = winH / (float) Math.max(1, s.fbH);
        float[] d = s.d;
        int i = 0;
        for (int k = 0; k < s.count; k++) {
            int kind = (int) d[i];
            int argb = Float.floatToRawIntBits(d[i + 1]);
            if (kind == LINE) {
                float w = Math.max(1f, d[i + 2] * scx) * 0.5f;
                float x1 = d[i + 3] * scx, y1 = d[i + 4] * scy, x2 = d[i + 5] * scx, y2 = d[i + 6] * scy;
                float dx = x2 - x1, dy = y2 - y1, len = (float) Math.sqrt(dx * dx + dy * dy);
                float nx = len < 1e-3f ? w : -dy / len * w, ny = len < 1e-3f ? 0f : dx / len * w;
                QX[0] = x1 + nx; QY[0] = y1 + ny;
                QX[1] = x2 + nx; QY[1] = y2 + ny;
                QX[2] = x2 - nx; QY[2] = y2 - ny;
                QX[3] = x1 - nx; QY[3] = y1 - ny;
                fillConvex(b, QX, QY, 4, argb);
                i += 7;
            } else if (kind == TEXT) {
                i = drawText(b, d, i, scx, scy);
            } else {
                int n = (int) d[i + 2];
                for (int j = 0; j < n; j++) {
                    PX[j] = d[i + 3 + 2 * j] * scx;
                    PY[j] = d[i + 4 + 2 * j] * scy;
                }
                fillConvex(b, PX, PY, hull(PX, PY, n), argb);
                i += 3 + 2 * n;
            }
        }
        int ux0 = Math.min(ox0, dirtyX0), uy0 = Math.min(oy0, dirtyY0);
        int ux1 = Math.max(ox1, dirtyX1), uy1 = Math.max(oy1, dirtyY1);
        if (ux1 <= ux0 || uy1 <= uy0) {
            if (!fullPushNext) return;
            ux0 = 0; uy0 = 0; ux1 = winW; uy1 = winH;
        }
        Memory m = info;
        m.setInt(112, ux0); m.setInt(116, uy0); m.setInt(120, ux1); m.setInt(124, uy1);
        m.setPointer(72, fullPushNext ? null : m.share(112));
        if (!u.UpdateLayeredWindowIndirect(hwnd, m)) throw new IllegalStateException("UpdateLayeredWindowIndirect failed");
        fullPushNext = false;
        pushes++;
        if (!shown) {
            u.ShowWindowAsync(hwnd, Win32.SW_SHOWNOACTIVATE);
            shown = true;
        }
    }

    /**
     * Render thread, once per game: the window must belong to the thread of the game's window. Windows sends an owned window
     * four messages whenever its owner is restacked (every click back into the game) and the owner's thread waits for each.
     */
    private static long createWindow(Win32.User32 u, long game, int[] client) {
        long w = u.CreateWindowExW(EX_STYLE, new com.sun.jna.WString("STATIC"), new com.sun.jna.WString(""), WS_POPUP,
                client[0], client[1], client[2], client[3], game, 0L, 0L, 0L);
        if (w == 0L) throw new IllegalStateException("CreateWindowExW returned 0");
        int[] aff = new int[1];
        if (!u.SetWindowDisplayAffinity(w, WDA_EXCLUDEFROMCAPTURE) || !u.GetWindowDisplayAffinity(w, aff)
                || aff[0] != WDA_EXCLUDEFROMCAPTURE) {
            u.DestroyWindow(w);
            // Before Windows 10 2004 this "behaves as WDA_MONITOR" (a black box in captures): refuse it.
            throw new IllegalStateException("WDA_EXCLUDEFROMCAPTURE not honored (needs Windows 10 2004 or newer)");
        }
        affinity = aff[0];
        LOGGER.info("[StreamSafe] overlay window created, excluded from capture");
        return w;
    }

    private static void ensureWindow(Win32.User32 u, long game, int[] client) {
        if (hwnd == 0L) hwnd = Minecraft.getInstance().submit(() -> createWindow(u, game, client)).join();
        if (dib == 0L || winW != client[2] || winH != client[3] || winX != client[0] || winY != client[1]) {
            Win32.Gdi32 gdi = Win32.gdi32();
            if (dib == 0L || winW != client[2] || winH != client[3]) {
                if (memDc == 0L) memDc = gdi.CreateCompatibleDC(0L);
                long[] bits = new long[1];
                int[] bmi = {40, client[2], -client[3], 1 | (32 << 16), 0, 0, 0, 0, 0, 0, 0};
                long next = gdi.CreateDIBSection(memDc, bmi, 0, bits, 0L, 0);
                if (next == 0L || bits[0] == 0L) throw new IllegalStateException("CreateDIBSection failed");
                gdi.SelectObject(memDc, next);   // select the new one first: a bitmap still selected cannot be deleted
                if (dib != 0L) gdi.DeleteObject(dib);
                dib = next;
                px = new Pointer(bits[0]).getByteBuffer(0L, (long) client[2] * client[3] * 4L)
                        .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();   // a new DIB section is zeroed
                dirtyX0 = client[2]; dirtyY0 = client[3]; dirtyX1 = 0; dirtyY1 = 0;
            }
            winX = client[0]; winY = client[1]; winW = client[2]; winH = client[3];
            if (info == null) info = new Memory(128);
            // UPDATELAYEREDWINDOWINFO (x64): cbSize@0 hdcDst@8 pptDst@16 psize@24 hdcSrc@32 pptSrc@40 crKey@48
            // pblend@56 dwFlags@64 prcDirty@72; then POINT dst@80, SIZE@88, POINT src@96, BLENDFUNCTION@104, RECT@112.
            Memory m = info;
            m.clear();
            m.setInt(0, 80);
            m.setPointer(16, m.share(80));
            m.setPointer(24, m.share(88));
            m.setLong(32, memDc);
            m.setPointer(40, m.share(96));
            m.setPointer(56, m.share(104));
            m.setInt(64, 2 /* ULW_ALPHA */);
            m.setInt(80, winX); m.setInt(84, winY);
            m.setInt(88, winW); m.setInt(92, winH);
            m.setInt(104, 0x01FF0000);   // AC_SRC_OVER, 255, AC_SRC_ALPHA: per-pixel premultiplied alpha
            fullPushNext = true;
        }
    }

    /** Premultiplied src-over fill of a convex polygon, clipped to the window; grows the drawn rectangle. */
    private static void fillConvex(IntBuffer b, float[] xs, float[] ys, int n, int argb) {
        if (n < 3) return;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int j = 0; j < n; j++) {
            minY = Math.min(minY, ys[j]);
            maxY = Math.max(maxY, ys[j]);
        }
        int y0 = Math.max(0, (int) Math.ceil(minY - 0.5f)), y1 = Math.min(winH, (int) Math.ceil(maxY - 0.5f));
        if (y1 <= y0) return;
        int a = argb >>> 24;
        int r = (argb >> 16 & 0xFF) * a / 255, g = (argb >> 8 & 0xFF) * a / 255, bl = (argb & 0xFF) * a / 255;
        int src = a << 24 | r << 16 | g << 8 | bl;
        int inv = 255 - a;
        int bx0 = winW, bx1 = 0;
        for (int y = y0; y < y1; y++) {
            float cy = y + 0.5f, lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (int j = 0, k = n - 1; j < n; k = j++) {
                float ya = ys[k], yb = ys[j];
                if ((ya <= cy && yb > cy) || (yb <= cy && ya > cy)) {
                    float x = xs[k] + (cy - ya) / (yb - ya) * (xs[j] - xs[k]);
                    lo = Math.min(lo, x);
                    hi = Math.max(hi, x);
                }
            }
            int x0 = Math.max(0, (int) Math.ceil(lo - 0.5f)), x1 = Math.min(winW, (int) Math.ceil(hi - 0.5f));
            if (x1 <= x0) continue;
            bx0 = Math.min(bx0, x0);
            bx1 = Math.max(bx1, x1);
            int row = y * winW;
            for (int x = x0; x < x1; x++) {
                int p = row + x;
                if (inv == 0) {
                    b.put(p, src);
                } else {
                    int dst = b.get(p);
                    b.put(p, dst == 0 ? src : src + blendScale(dst, inv));
                }
            }
        }
        if (bx1 > bx0) {
            dirtyX0 = Math.min(dirtyX0, bx0);
            dirtyX1 = Math.max(dirtyX1, bx1);
            dirtyY0 = Math.min(dirtyY0, y0);
            dirtyY1 = Math.max(dirtyY1, y1);
        }
    }

    private record Glyphs(int w, int h, byte[] cover) {
    }

    /** Overlay thread: rasterized runs, the least recently used dropped past 128. */
    private static final java.util.Map<String, Glyphs> GLYPHS = new java.util.LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Glyphs> eldest) {
            return size() > 128;
        }
    };

    private static Glyphs glyphs(String text, int px) {
        return GLYPHS.computeIfAbsent(px + ":" + text, k -> {
            java.awt.Font font = new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, px);
            var frc = new java.awt.font.FontRenderContext(null, true, false);
            int w = Math.max(1, (int) Math.ceil(font.getStringBounds(text, frc).getWidth()) + 1);
            int h = px + px / 3 + 1;
            var img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
            var g = img.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                    java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(font);
            g.setColor(java.awt.Color.WHITE);
            g.drawString(text, 0, px);
            g.dispose();
            return new Glyphs(w, h, ((java.awt.image.DataBufferByte) img.getRaster().getDataBuffer()).getData());
        });
    }

    private static final int MIN_TEXT_PX = 10, MAX_TEXT_PX = 64;

    private static int drawText(IntBuffer b, float[] d, int i, float scx, float scy) {
        float x = d[i + 2] * scx, y = d[i + 3] * scy;
        int size = Math.max(MIN_TEXT_PX, Math.min(MAX_TEXT_PX, Math.round(d[i + 4] * scy * 0.9f)));
        boolean centered = d[i + 5] != 0;
        int runs = (int) d[i + 6];
        Glyphs[] out = new Glyphs[runs];
        int[] colors = new int[runs];
        int at = i + 7, total = 0;
        for (int r = 0; r < runs; r++) {
            colors[r] = Float.floatToRawIntBits(d[at]);
            char[] c = new char[(int) d[at + 1]];
            for (int j = 0; j < c.length; j++) c[j] = (char) d[at + 2 + j];
            at += 2 + c.length;
            out[r] = glyphs(new String(c), size);
            total += out[r].w() - 1;
        }
        int px0 = Math.round(centered ? x - total / 2f : x), py = Math.round(y);
        for (int r = 0; r < runs; r++) {
            blit(b, out[r], px0 + 1, py + 1, 0xC0000000);   // drop shadow
            blit(b, out[r], px0, py, colors[r]);
            px0 += out[r].w() - 1;
        }
        return at;
    }

    private static void blit(IntBuffer b, Glyphs g, int left, int top, int argb) {
        int x0 = Math.max(0, left), x1 = Math.min(winW, left + g.w());
        int y0 = Math.max(0, top), y1 = Math.min(winH, top + g.h());
        if (x1 <= x0 || y1 <= y0) return;
        int alpha = argb >>> 24;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int a = (g.cover()[(y - top) * g.w() + x - left] & 0xFF) * alpha / 255;
                if (a == 0) continue;
                int src = a << 24 | (argb >> 16 & 0xFF) * a / 255 << 16 | (argb >> 8 & 0xFF) * a / 255 << 8
                        | (argb & 0xFF) * a / 255;
                int p = y * winW + x;
                b.put(p, src + blendScale(b.get(p), 255 - a));
            }
        }
        dirtyX0 = Math.min(dirtyX0, x0);
        dirtyX1 = Math.max(dirtyX1, x1);
        dirtyY0 = Math.min(dirtyY0, y0);
        dirtyY1 = Math.max(dirtyY1, y1);
    }

    private static int blendScale(int c, int f) {
        int rb = ((c & 0x00FF00FF) * f >>> 8) & 0x00FF00FF;
        int ag = ((c >>> 8 & 0x00FF00FF) * f) & 0xFF00FF00;
        return ag | rb;
    }

    /** Convex hull of the points (monotone chain) written back to the arrays' front; returns its size. */
    private static int hull(float[] xs, float[] ys, int n) {
        for (int i = 1; i < n; i++) {   // insertion sort by x, then y (n <= 24)
            float x = xs[i], y = ys[i];
            int j = i - 1;
            while (j >= 0 && (xs[j] > x || (xs[j] == x && ys[j] > y))) {
                xs[j + 1] = xs[j];
                ys[j + 1] = ys[j];
                j--;
            }
            xs[j + 1] = x;
            ys[j + 1] = y;
        }
        float[] hx = HULL_X, hy = HULL_Y;
        int k = 0;
        for (int i = 0; i < n; i++) {
            while (k >= 2 && cross(hx[k - 2], hy[k - 2], hx[k - 1], hy[k - 1], xs[i], ys[i]) <= 0) k--;
            hx[k] = xs[i]; hy[k++] = ys[i];
        }
        for (int i = n - 2, t = k + 1; i >= 0; i--) {
            while (k >= t && cross(hx[k - 2], hy[k - 2], hx[k - 1], hy[k - 1], xs[i], ys[i]) <= 0) k--;
            hx[k] = xs[i]; hy[k++] = ys[i];
        }
        k = Math.max(0, k - 1);
        System.arraycopy(hx, 0, xs, 0, k);
        System.arraycopy(hy, 0, ys, 0, k);
        return k;
    }

    private static final float[] HULL_X = new float[50], HULL_Y = new float[50];

    private static float cross(float ox, float oy, float ax, float ay, float bx, float by) {
        return (ax - ox) * (by - oy) - (ay - oy) * (bx - ox);
    }

    /** Async: the window is the render thread's, which may be waiting for a lock this thread holds. */
    private static void hide() {
        if (shown && hwnd != 0L) Win32.user32().ShowWindowAsync(hwnd, Win32.SW_HIDE);
        shown = false;
    }

    /** Drops the picture; the hidden window stays for the next time. */
    private static void free() {
        hide();
        Win32.Gdi32 gdi = Win32.gdi32();
        if (gdi != null) {
            if (dib != 0L) gdi.DeleteObject(dib);
            if (memDc != 0L) gdi.DeleteDC(memDc);
        }
        dib = 0L;
        memDc = 0L;
        px = null;
        winW = winH = 0;
    }

    // ---- test hooks -------------------------------------------------------------------------------------------------

    /** {renderFrames, renderNs, overlayFrames, overlayNs, overlayMaxNs, latencyNs, latencyMaxNs, pushes, hwnd, affinity,
     *  shown 0/1, lastShapeCount, window x, y, w, h, broken 0/1}. */
    public static long[] stats() {
        return new long[]{renderFrames, renderNs, overlayFrames, overlayNs, overlayMaxNs, latencyNs, latencyMaxNs, pushes,
                hwnd, affinity, shown ? 1 : 0, lastShapeCount, winX, winY, winW, winH, broken ? 1 : 0};
    }

    /** Testkit: drawn (non-transparent) pixels in the window's bitmap now; -1 while there is none. */
    public static long drawnPixels() {
        IntBuffer b = px;
        if (b == null) return -1L;
        long n = 0;
        for (int y = dirtyY0; y < dirtyY1; y++) {
            for (int x = dirtyX0, row = y * winW; x < dirtyX1; x++) {
                if (b.get(row + x) != 0) n++;
            }
        }
        return n;
    }

    /** Testkit: zeroes the timing sums. */
    public static void resetStats() {
        renderNs = renderFrames = overlayNs = overlayMaxNs = overlayFrames = latencyNs = latencyMaxNs = pushes = 0L;
    }
}
