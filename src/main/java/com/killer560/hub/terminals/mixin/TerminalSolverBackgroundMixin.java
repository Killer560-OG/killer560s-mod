package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalSolverFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cancels {@code ContainerScreen.extractBackground} (the chest texture and slot grid) while Custom GUI mode shows, so
 *  only the panel is visible. That draw is a separate method on the concrete chest screen, not the
 *  {@code AbstractContainerScreen} base {@link TerminalSolverSlotMixin} hooks. The screen's render calls it before
 *  {@code extractRenderState}, so state must already be fresh here ({@code TerminalSolverStateRefreshMixin} refreshes it). */
@Mixin(ContainerScreen.class)
public abstract class TerminalSolverBackgroundMixin {

    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        // State is already fresh: TerminalSolverStateRefreshMixin refreshes at the HEAD of the whole screen draw.
        if (TerminalSolverFeature.shouldHideBackgroundAndLabels()) {
            ci.cancel();
        }
    }
}
