package com.killer560.hub.itemrarity.mixin;

import com.killer560.hub.itemrarity.ItemRarityFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws the rarity background inside {@code AbstractContainerScreen#extractSlot}, just before the item, so the item
 *  renders on top and slots hidden by earlier HEAD cancels get no orphan square. {@code require = 0}: a mismatch after
 *  an MC update disables the feature instead of crashing. */
@Mixin(AbstractContainerScreen.class)
public abstract class ItemRaritySlotMixin {

    @Inject(
            method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;isFake()Z"),
            require = 0
    )
    private void killer560smod$drawRarityBackground(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        try {
            if (com.killer560.hub.util.SlotHighlights.claim(com.killer560.hub.util.SlotHighlights.Layer.RARITY, slot)
                    && !com.killer560.hub.itemhighlight.DungeonItemHighlighter.hidesBackground(
                    (net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) (Object) this, slot.getItem())) {
                ItemRarityFeature.drawBackground(graphics, slot.getItem(), slot.x, slot.y, false);
            }
        } catch (Throwable ignored) {
            // Visual-only; never let a parsing edge case break inventory rendering.
        }
    }
}
