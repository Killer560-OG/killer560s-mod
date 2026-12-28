package com.killer560.hub.hud;

import com.killer560.hub.perfprobe.PerfProbe;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * The one wrapper around every HUD layer added through Fabric, put on as it is registered (util/mixin/HudLayersMixin).
 * It skips the layers, other mods' too, while {@link #hideWhile} says so. This mod's own draw their text through
 * {@link HudTextCache}, and a throw from one never reaches the game, see {@link DrawFailure}: a layer that fails is not
 * drawn, and Minecraft draws its own in place of a replacement that fails.
 */
public final class HudLayers {

    /** A layer that draws even while the others are hidden. */
    public interface Ungated extends HudElement {
    }

    private static final String KIND = "HUD layer";
    private static BooleanSupplier hidden = () -> false;
    private static int skipped;

    private HudLayers() {
    }

    /** Asked for every layer every frame. */
    public static void hideWhile(BooleanSupplier when) {
        hidden = when;
    }

    /** How many layer draws were skipped since launch. */
    public static int skipped() {
        return skipped;
    }

    private static boolean skips() {
        if (!hidden.getAsBoolean()) {
            return false;
        }
        skipped++;
        return true;
    }

    /** What to register for an added layer. */
    public static HudElement added(Identifier id, HudElement layer) {
        if (layer == null) {
            return null;
        }
        HudElement timed = PerfProbe.wrapListener(HudElement.class, layer); // debug only: the layer, not this wrapper
        if (ours(layer)) {
            return new Added(id.getPath(), timed, layer instanceof Ungated);
        }
        return (graphics, delta) -> {
            if (!skips()) {
                timed.extractRenderState(graphics, delta);
            }
        };
    }

    /** What to register for a replacement of one of Minecraft's layers. */
    public static Function<HudElement, HudElement> replacing(Identifier id, Function<HudElement, HudElement> with) {
        return with != null && ours(with) ? new Replacement(id.getPath(), with) : with;
    }

    private static boolean ours(Object layer) {
        return layer.getClass().getName().startsWith("com.killer560.");
    }

    private static final class Added implements HudElement {
        private final String id;
        private final HudElement layer;
        private final boolean ungated;
        private DrawFailure failing;

        Added(String id, HudElement layer, boolean ungated) {
            this.id = id;
            this.layer = layer;
            this.ungated = ungated;
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
            if (!ungated && skips() || failing != null && failing.resting()) {
                return;
            }
            graphics.pose().pushMatrix();
            HudTextCache.begin();
            try {
                layer.extractRenderState(graphics, delta);
                failing = null;
            } catch (Throwable t) {
                failing = DrawFailure.of(failing, KIND, id, t);
            } finally {
                HudTextCache.end();
                graphics.pose().popMatrix();
            }
        }
    }

    /** Fabric asks {@link #apply} for the element to draw every frame. */
    private static final class Replacement implements Function<HudElement, HudElement>, HudElement {
        private final String id;
        private final Function<HudElement, HudElement> with;
        private HudElement vanilla;
        private DrawFailure failing;

        Replacement(String id, Function<HudElement, HudElement> with) {
            this.id = id;
            this.with = with;
        }

        @Override
        public HudElement apply(HudElement vanilla) {
            this.vanilla = vanilla;
            return this;
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
            if (failing == null || !failing.resting()) {
                graphics.pose().pushMatrix();
                try {
                    with.apply(vanilla).extractRenderState(graphics, delta);
                    failing = null;
                    return;
                } catch (Throwable t) {
                    failing = DrawFailure.of(failing, KIND, id, t);
                } finally {
                    graphics.pose().popMatrix();
                }
            }
            vanilla.extractRenderState(graphics, delta); // outside the try: a throw of Minecraft's own is not ours to hide
        }
    }
}
