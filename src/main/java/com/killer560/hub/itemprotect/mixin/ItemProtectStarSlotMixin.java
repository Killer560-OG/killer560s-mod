package com.killer560.hub.itemprotect.mixin;

import com.killer560.hub.itemprotect.ItemProtectFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the protected-item star as part of the slot itself, at the TAIL of
 * {@code AbstractContainerScreen#extractSlot(GuiGraphicsExtractor, Slot, int, int)}, after the item and its count. Drawn
 * here it sits in the slots' own stratum: a hovered slot keeps its star and the tooltip still covers it. A slot another
 * mixin hides with a HEAD cancel never reaches the TAIL, so no star is left where no item draws. Coordinates are
 * slot-local ({@code extractContents} already translated by leftPos/topPos).
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ItemProtectStarSlotMixin {

    @Inject(method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At("TAIL"), require = 0)
    private void killer560smod$drawProtectStar(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY,
                                               CallbackInfo ci) {
        ItemProtectFeature.drawSlotStar(graphics, slot);
    }
}
