package com.killer560.hub.gui;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/**
 * Overlays on a container screen that must draw UNDER the item tooltip.
 * {@code ScreenEvents.afterExtract} is fired by Fabric's GameRenderer wrap AFTER
 * {@code Screen#extractRenderStateWithTooltipAndSubtitles} returns, i.e. after {@code extractDeferredElements} has moved to a
 * new stratum and run the deferred tooltip, so anything drawn there lands on top of the tooltip (javap 26.2 Screen,
 * GuiGraphicsExtractor, Fabric GameRendererMixin). This runs the callbacks from the TAIL of
 * {@code AbstractContainerScreen#extractRenderState} (and {@code AbstractRecipeBookScreen}'s, which never calls it), the same
 * point the Item Browser panel and Storage Overlay use, which is before the deferred tooltip pass.
 * <p>Register exactly as with {@code ScreenEvents.afterExtract(screen).register}; callbacks are dropped when the screen is
 * re-initialised (Fabric does the same to its own per-screen events), so register from {@code AFTER_INIT}.
 * <p>They live on the screen: each callback holds its screen, so a static map of them (weak keys too) keeps every closed
 * container with its items, player and world.
 */
public final class BelowTooltip {

    /** Every container screen ({@code BelowTooltipContainerMixin}). */
    public interface Holder {
        List<ScreenEvents.AfterExtract> killer560smod$belowTooltipCallbacks();
    }

    private static boolean hooked = false;

    private BelowTooltip() {
    }

    public static void register(Screen screen, ScreenEvents.AfterExtract callback) {
        if (!hooked) {
            hooked = true;
            ScreenEvents.BEFORE_INIT.register((client, s, w, h) -> {
                if (s instanceof Holder held) held.killer560smod$belowTooltipCallbacks().clear();
            });
        }
        if (screen instanceof Holder held) held.killer560smod$belowTooltipCallbacks().add(callback);
    }

    /** From the mixins: runs this screen's callbacks. */
    public static void fire(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        for (ScreenEvents.AfterExtract cb : ((Holder) screen).killer560smod$belowTooltipCallbacks()) {
            cb.afterExtract(screen, graphics, mouseX, mouseY, partialTick);
        }
    }
}
