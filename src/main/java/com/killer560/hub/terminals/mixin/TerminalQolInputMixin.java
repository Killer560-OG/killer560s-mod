package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalQolFeature;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Terminal QoL's two input hooks (see {@link TerminalQolFeature}):
 *  <ul>
 *  <li><b>Terminal Protection</b>: swallows the first click within the threshold of a terminal opening. Separate from
 *  {@link TerminalAutoClickInputBlockMixin} (different gates); two HEAD injects compose, either cancel keeps the click away.
 *  <li><b>Melody Keys</b>: 1-4 click Melody's row buttons. Canceling is mandatory: {@code AbstractContainerScreen.keyPressed}
 *  feeds 1-9 to {@code checkHotbarKeyPressed}, which would send a SWAP click.
 *  </ul> */
@Mixin(AbstractContainerScreen.class)
public abstract class TerminalQolInputMixin {

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void killer560smod$terminalProtection(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (TerminalQolFeature.shouldSwallowClick()) {
            cir.setReturnValue(true);
            return;
        }
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (TerminalQolFeature.handleMouseDrop(self, com.killer560.hub.compat.McInput.button(event), event.x(), event.y())) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void killer560smod$melodyKeys(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        // Escape is never intercepted: closing the menu is never trapped behind a feature.
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) return;
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (TerminalQolFeature.handleMelodyKey(self, com.killer560.hub.compat.McInput.key(event))) {
            cir.setReturnValue(true);
        }
    }
}
