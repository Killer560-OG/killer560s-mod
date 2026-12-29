package com.killer560.hub.phonelink;

import com.killer560.hub.compat.McRender;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SafePipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The game's picture for the phone that watches: the finished frame, GUI included, made smaller on the graphics card, read back without
 * waiting and handed to the encoder on a thread of its own. A frame nobody is ready for is left out; the game never waits for one.
 * With nobody watching the hook is one null check.
 */
public final class PhoneView {

    /** The box the picture fits in: 720p is H.264 level 3.1, which every iPhone decodes. */
    public static final int MAX_W = 1280, MAX_H = 720;
    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    private static final int SLOTS = 3;

    private enum Use { FREE, COPYING, READING, READ }

    private static final class Slot {
        private GpuBuffer buffer;
        private GpuBufferSlice.MappedView view;
        private volatile Use use = Use.FREE;
    }

    private static final Slot[] RING = {new Slot(), new Slot(), new Slot()};
    private static volatile PhoneRtc.Line line;
    private static volatile int width, height;
    private static volatile String trouble;
    private static volatile long every;
    private static volatile long least;
    private static long next;
    private static SafePipeline shader;
    private static TextureTarget small;
    private static ThreadPoolExecutor worker;
    private static volatile long sent, skipped, spent;

    private PhoneView() {
    }

    /** Render thread. The one before stops. */
    static void start(PhoneRtc.Line to, int fps) {
        stop();
        trouble = null;
        every = least = 1_000_000_000L / fps;
        next = 0;
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(SLOTS), r -> {
            Thread t = new Thread(r, "killer560smod-phoneview");
            t.setDaemon(true);
            return t;
        });
        line = to;
    }

    /** No more than this many pictures a second, nor than the phone asked for. Any thread. */
    static void pace(int fps) { every = Math.max(least, 1_000_000_000L / fps); }

    /** Render thread. */
    static void stop() {
        if (line == null && worker == null) return;
        line = null;
        worker.shutdown();
        worker = null;
        tidy();
    }

    public static boolean running() { return line != null; }

    /** The size of the picture as sent, for taps on it; 0 before the first. */
    static int width() { return width; }

    static int height() { return height; }

    /** Why there is no picture, or null. */
    static String trouble() { return trouble; }

    /** Pictures handed to the encoder and left out since the game started, and the render thread's nanoseconds for them, for the testkit. */
    public static long[] countsForTest() { return new long[]{sent, skipped, spent}; }

    /** After the GUI was drawn, every frame. */
    public static void afterGui() {
        if (line == null) {
            if (small != null) tidy();
            return;
        }
        long now = System.nanoTime();
        if (now < next) return;
        // Steady against the clock, but never a burst to catch up.
        next = now - next > every ? now + every : next + every;
        try {
            grab();
        } catch (RuntimeException | LinkageError e) {
            fail(e);
        }
        spent += System.nanoTime() - now;
    }

    private static void grab() {
        for (Slot s : RING) {
            if (s.use == Use.READ) release(s);
        }
        Slot slot = null;
        for (Slot s : RING) {
            if (s.use == Use.FREE) slot = s;
        }
        if (slot == null) {
            skipped++;
            return;
        }
        if (shader == null) shader = new SafePipeline("phone_view", "the phone gets no picture", McRender::screenPass);
        RenderPipeline pipeline = shader.get();
        if (pipeline == null) {
            fail(new IllegalStateException("the shader does not work on this PC"));
            return;
        }
        RenderTarget main = McRender.mainRenderTarget(Minecraft.getInstance());
        double k = Math.min(1, Math.min((double) MAX_W / main.width, (double) MAX_H / main.height));
        int w = Math.max(2, (int) (main.width * k) & ~1), h = Math.max(2, (int) (main.height * k) & ~1);
        if (small == null || small.width != w || small.height != h) {
            for (Slot s : RING) {
                if (s.use != Use.FREE) return; // the old size is still being read
            }
            tidy();
            small = McRender.newTextureTarget("killer560smod phone view", w, h, false);
        }
        long size = (long) w * h * 4;
        if (slot.buffer == null) {
            slot.buffer = RenderSystem.getDevice().createBuffer(() -> "killer560smod phone view", GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, size);
        }
        McRender.drawScreenPass("killer560smod phone view", pipeline, main, small);
        Slot s = slot;
        s.use = Use.COPYING;
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(small.getColorTexture(), s.buffer, 0L, () -> copied(s, w, h), 0, 0, 0, w, h);
    }

    /** Render thread, a frame or two later: the graphics card is done. */
    private static void copied(Slot s, int w, int h) {
        PhoneRtc.Line to = line;
        if (to == null) {
            s.use = Use.READ;
            return;
        }
        try {
            s.view = s.buffer.map(true, false);
            ByteBuffer data = s.view.data();
            s.use = Use.READING;
            worker.execute(() -> {
                try {
                    to.frame(data, w, h);
                    width = w;
                    height = h;
                    sent++;
                } catch (Exception | LinkageError e) {
                    Minecraft.getInstance().execute(() -> fail(e));
                } finally {
                    s.use = Use.READ;
                }
            });
        } catch (RuntimeException e) {
            s.use = Use.READ;
            fail(e);
        }
    }

    private static void release(Slot s) {
        if (s.view != null) s.view.close();
        s.view = null;
        s.use = Use.FREE;
    }

    /** Gives back what is not in use right now; the rest at the next call. */
    private static void tidy() {
        boolean all = true;
        for (Slot s : RING) {
            if (s.use == Use.READ) release(s);
            if (s.use != Use.FREE) {
                all = false;
                continue;
            }
            if (s.buffer != null) s.buffer.close();
            s.buffer = null;
        }
        if (all && small != null) {
            small.destroyBuffers();
            small = null;
            width = height = 0;
        }
    }

    private static void fail(Throwable e) {
        if (line == null) return;
        LOGGER.error("[PhoneApp] no picture for the phone", e);
        trouble = "The game could not make a picture on this PC.";
        stop();
    }
}
