package com.killer560.hub.loadoutkeybinds.mixin;

import com.killer560.hub.loadoutkeybinds.LoadoutHighlight;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Highlight Selected Loadout's slot, behind the item (the {@code Slot.isFake()} call in {@code extractSlot}). */
@Mixin(AbstractContainerScreen.class)
public abstract class LoadoutSlotMixin {

    @Inject(method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;isFake()Z"), require = 0)
    private void killer560smod$loadoutSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        LoadoutHighlight.drawSlot(graphics, (AbstractContainerScreen<?>) (Object) this, slot);
    }
}
