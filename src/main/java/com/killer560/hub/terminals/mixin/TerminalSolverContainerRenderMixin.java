package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalSolverFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Draws the Terminal Solver's overlay ({@link TerminalSolverFeature#renderOverlay}) AFTER the container screen has rendered,
 *  or its darkened background would cover it. Also intercepts clicks/drags while Custom GUI mode shows, redirecting them to
 *  the hidden real slots by index like {@code StorageOverlayContainerMixin}. */
@Mixin(AbstractContainerScreen.class)
public abstract class TerminalSolverContainerRenderMixin extends Screen {

    protected TerminalSolverContainerRenderMixin(Component title) { super(title); }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void killer560smod$drawTerminalHighlights(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        // State is refreshed earlier (TerminalSolverStateRefreshMixin); this method is too late in the frame.
        TerminalSolverFeature.renderOverlay(graphics);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void killer560smod$clickTerminalCustomGui(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        com.killer560.hub.terminals.TerminalExtras.noteClick(self, event.x(), event.y());
        if (com.killer560.hub.terminals.QueueTermsFeature.intercept(self)) {
            cir.setReturnValue(true);
            return;
        }
        // A mouse-button drop key first (TerminalQolInputMixin asks the same), so a side button clicks Rubix as a left click.
        if (com.killer560.hub.terminals.TerminalQolFeature.handleMouseDrop(self, com.killer560.hub.compat.McInput.button(event), event.x(), event.y())) {
            cir.setReturnValue(true);
            return;
        }
        if (TerminalSolverFeature.handleCustomGuiClick(self, event.x(), event.y(), com.killer560.hub.compat.McInput.button(event))) {
            cir.setReturnValue(true);
        }
    }

    // The click's drag/release must be blocked too, or an item picked up via the redirect can be dropped by vanilla.
    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockTerminalCustomGuiDrag(MouseButtonEvent event, double dragX, double dragY, CallbackInfoReturnable<Boolean> cir) {
        if (TerminalSolverFeature.isCustomGuiActive()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockTerminalCustomGuiRelease(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (com.killer560.hub.terminals.QueueTermsFeature.consumeRelease() || TerminalSolverFeature.isCustomGuiActive()) {
            cir.setReturnValue(true);
        }
    }
}
