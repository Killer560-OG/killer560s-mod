package com.killer560.hub.bazaar;

import com.killer560.hub.compat.McCompat;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Hide HUDs in Bazaar: every HUD layer added through Fabric's {@code HudElementRegistry} is wrapped at registration by {@code bazaar/mixin/HudLayerGateMixin}, and the wrapper skips the layer while {@link #hidesHud()}. Vanilla's own elements are left alone.
 * Also the frame log the testkit reads to prove a page switch never shows a frame of Hypixel's chest or an empty panel.
 */
public final class BazaarHud {

    /** A layer that the gate never wraps. */
    public interface Ungated extends HudElement {
    }

    private static final int FRAME_LOG = 400;
    private static final ArrayDeque<String> FRAMES = new ArrayDeque<>();
    private static volatile boolean recording;
    private static int skipped;

    private BazaarHud() {
    }

    static void register() {
        // FIRST: the first layers draw in Gui's own pass every frame, before any screen; the ones after SUBTITLES are
        // deferred into the open screen's background (docs/LESSONS-GUI.md).
        Ungated probe = (graphics, delta) -> probe();
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addFirst(
                Identifier.fromNamespaceAndPath("killer560smod", "bazaar_frame_probe"), probe);
    }

    /** True while HUD layers must not draw: the Bazaar is on screen and Hide HUDs in Bazaar is on. */
    public static boolean hidesHud() {
        // Asked by the gate around every HUD layer every frame: the screen check is two field reads while the config getter is synchronized, so the screen goes first.
        return bazaarOnScreen() && BazaarConfig.getInstance().isHideHuds();
    }

    /** The Bazaar screen, or a Bazaar menu drawn as it, is the open screen. */
    public static boolean bazaarOnScreen() {
        Screen s = McCompat.screen(Minecraft.getInstance());
        return s instanceof BazaarScreen || (s != null && BazaarReskin.isHiding(s));
    }

    /** The wrapper the mixin installs around each registered layer. */
    public static HudElement gate(HudElement layer) {
        if (layer == null || layer instanceof Ungated) {
            return layer;
        }
        // Debug-only (perfprobe/PerfProbe): time the layer itself, not this shared gate, which the probe also wraps.
        HudElement element = com.killer560.hub.perfprobe.PerfProbe.wrapListener(HudElement.class, layer);
        if (layer.getClass().getName().startsWith("com.killer560.")) {
            // This mod's own layers draw their String lines through HudTextCache; only HudInGameRenderer's layers opened its scope, so every other layer ran ICU Bidi over each line every frame. Other mods' layers are left alone.
            return (graphics, delta) -> {
                if (hidesHud()) {
                    skipped++;
                    return;
                }
                com.killer560.hub.hud.HudTextCache.begin();
                try {
                    element.extractRenderState(graphics, delta);
                } finally {
                    com.killer560.hub.hud.HudTextCache.end();
                }
            };
        }
        return (graphics, delta) -> {
            if (hidesHud()) {
                skipped++;
                return;
            }
            element.extractRenderState(graphics, delta);
        };
    }

    /** Gui's pass, every frame: records the frames no Bazaar or chest draw would (no screen, another screen). */
    private static void probe() {
        if (!recording) {
            return;
        }
        Screen s = McCompat.screen(Minecraft.getInstance());
        if (s == null) {
            recordFrame("none");
        } else if (!(s instanceof BazaarScreen) && !(s instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen)) {
            recordFrame("other " + s.getClass().getSimpleName());
        }
    }

    /** One drawn frame: the Bazaar view ("screen ..."/"reskin ...") or Hypixel's chest ("vanilla '<title>'"). */
    public static void recordFrame(String what) {
        if (!recording) {
            return;
        }
        synchronized (FRAMES) {
            FRAMES.addLast(System.currentTimeMillis() + " " + what);
            while (FRAMES.size() > FRAME_LOG) {
                FRAMES.removeFirst();
            }
        }
    }

    public static boolean recording() {
        return recording;
    }

    /** Starts (clearing the log) or stops (keeping it for {@link #framesForTest}) recording one line per frame. */
    public static void recordFramesForTest(boolean on) {
        if (on) {
            synchronized (FRAMES) {
                FRAMES.clear();
            }
        }
        recording = on;
    }

    /** The recorded frames: {@code <ms> none | vanilla <class> '<title>' | screen <view> | reskin <view>}. */
    public static List<String> framesForTest() {
        synchronized (FRAMES) {
            return new ArrayList<>(FRAMES);
        }
    }

    /** How many layer draws the gate has skipped since launch. */
    public static int skippedForTest() {
        return skipped;
    }
}
