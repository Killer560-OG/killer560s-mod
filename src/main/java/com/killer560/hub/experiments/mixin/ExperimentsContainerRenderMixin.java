package com.killer560.hub.experiments.mixin;

import com.killer560.hub.experiments.ExperimentsFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the "Start ETable" button after the container screen rendered itself; the earlier Gui-level pass is covered by the screen's dark background.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ExperimentsContainerRenderMixin {

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void killer560smod$drawStartButton(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        ExperimentsFeature.renderStartButtonOverContainer(graphics);
    }
}
