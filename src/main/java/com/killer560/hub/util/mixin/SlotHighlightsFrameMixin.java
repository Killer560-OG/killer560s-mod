package com.killer560.hub.util.mixin;

import com.killer560.hub.util.SlotHighlights;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Starts each container frame for {@link SlotHighlights}, before any slot or overlay draws. */
@Mixin(AbstractContainerScreen.class)
public abstract class SlotHighlightsFrameMixin {

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void killer560smod$beginSlotHighlights(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
                                                   CallbackInfo ci) {
        SlotHighlights.beginFrame(this);
    }
}
