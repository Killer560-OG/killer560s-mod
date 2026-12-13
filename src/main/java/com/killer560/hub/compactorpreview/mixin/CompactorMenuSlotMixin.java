package com.killer560.hub.compactorpreview.mixin;

import com.killer560.hub.compactorpreview.CompactorMenuHighlight;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The compactor menu's green and red slots, behind the item (the {@code Slot.isFake()} call in {@code extractSlot}). */
@Mixin(AbstractContainerScreen.class)
public abstract class CompactorMenuSlotMixin {

    @Inject(method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;isFake()Z"), require = 0)
    private void killer560smod$compactorSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        CompactorMenuHighlight.drawSlot(graphics, (AbstractContainerScreen<?>) (Object) this, slot);
    }
}
