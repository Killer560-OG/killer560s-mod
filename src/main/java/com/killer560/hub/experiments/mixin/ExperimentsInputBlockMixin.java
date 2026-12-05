package com.killer560.hub.experiments.mixin;

import com.killer560.hub.experiments.ExperimentsFeature;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swallows the player's real input to container screens while {@link ExperimentsFeature#shouldBlockInput()} says so. Targets {@code AbstractContainerScreen} so the mod's own menus are never in scope; the solver's synthetic clicks bypass these methods.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ExperimentsInputBlockMixin {

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseClicked(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        // Checked first: the Start ETable button must stay clickable whatever Block Input says.
        if (ExperimentsFeature.tryClickStartButton(event.x(), event.y())) {
            cir.setReturnValue(true);
            return;
        }
        if (ExperimentsFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
            return;
        }
        if (ExperimentsFeature.shouldBlockManualMisclick(event)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseReleased(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        // Also gated on Solver Only's click protection (see ExperimentsFeature#shouldBlockManualDragOrRelease), not just the autonomous input-block toggle.
        if (ExperimentsFeature.shouldBlockInput() || ExperimentsFeature.shouldBlockManualDragOrRelease()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseDragged(MouseButtonEvent event, double dragX, double dragY, CallbackInfoReturnable<Boolean> cir) {
        if (ExperimentsFeature.shouldBlockInput() || ExperimentsFeature.shouldBlockManualDragOrRelease()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY, CallbackInfoReturnable<Boolean> cir) {
        if (ExperimentsFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (ExperimentsFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }
}
