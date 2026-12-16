package com.killer560.hub.util.mixin;

import com.killer560.hub.util.SlotHighlights;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The same frame start for the recipe-book screens (player inventory, crafting table, furnaces), whose draw never calls the super one. */
@Mixin(AbstractRecipeBookScreen.class)
public abstract class SlotHighlightsRecipeBookFrameMixin {

    @Inject(method = "extractRenderState", at = @At("HEAD"), require = 0)
    private void killer560smod$beginSlotHighlightsRecipeBook(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                                             float partialTick, CallbackInfo ci) {
        SlotHighlights.beginFrame(this);
    }
}
