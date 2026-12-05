package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalSolverFeature;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swallows the player's own mouse/keyboard input to a terminal screen while {@link TerminalSolverFeature#shouldBlockInput()}
 *  says so (a stray manual click mid-auto-click, such as a wrong-direction Rubix click, would undo its progress). Only real
 *  input events: Auto Terminals' synthetic clicks go through {@code SlotClickInvoker} and never pass through these methods. */
@Mixin(AbstractContainerScreen.class)
public abstract class TerminalAutoClickInputBlockMixin {

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseClicked(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (TerminalSolverFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseReleased(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (TerminalSolverFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseDragged(MouseButtonEvent event, double dragX, double dragY, CallbackInfoReturnable<Boolean> cir) {
        if (TerminalSolverFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY, CallbackInfoReturnable<Boolean> cir) {
        if (TerminalSolverFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        // Escape and the Inventory key stay free, so the menu is never trapped behind the input block.
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) return;
        if (TerminalSolverFeature.shouldBlockInput()) {
            cir.setReturnValue(true);
        }
    }
}
