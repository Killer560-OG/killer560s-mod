package com.killer560.hub.inventorytheme.mixin;

import com.killer560.hub.inventorytheme.InventoryThemeFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws a themed slot backdrop right before vanilla's item render in {@code AbstractContainerScreen#extractSlot}, at the
 *  {@code Slot.isFake} call, so another feature's HEAD cancel also skips it and no orphan square is left. {@code require = 0}. */
@Mixin(AbstractContainerScreen.class)
public abstract class InventoryThemeSlotMixin {

    @Inject(
            method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;isFake()Z"),
            require = 0
    )
    private void killer560smod$drawSlotBackdrop(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!InventoryThemeFeature.shouldTheme(self) || InventoryThemeFeature.isOwnedByStorageOverlay(self.getTitle())) {
            return;
        }
        InventoryThemeFeature.drawSlotBackdrop(graphics, self, slot);
    }

    /** An EMPTY slot with a placeholder icon (armor outlines, offhand shield) never reaches {@code isFake}, so the
     *  backdrop goes in right before {@code getNoItemIcon}, only when there is an icon. */
    @Inject(
            method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/inventory/Slot;getNoItemIcon()Lnet/minecraft/resources/Identifier;"),
            require = 0
    )
    private void killer560smod$drawIconSlotBackdrop(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY,
                                                     CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (slot.getNoItemIcon() == null || !InventoryThemeFeature.shouldTheme(self)
                || InventoryThemeFeature.isOwnedByStorageOverlay(self.getTitle())) {
            return;
        }
        InventoryThemeFeature.drawSlotBackdrop(graphics, self, slot);
    }

    /** Hides the offhand slot: HEAD-cancel of the whole method, which also skips the backdrop above. The slot stays
     *  functional, just not drawn. */
    @Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideOffhandSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        // The slot test goes first: it is a field compare, and all but one slot of ~90 fail it before the gate is asked.
        if (InventoryThemeFeature.isOffhandSlot(slot) && InventoryThemeFeature.shouldTheme(self)
                && !InventoryThemeFeature.isOwnedByStorageOverlay(self.getTitle())) {
            ci.cancel();
        }
    }
}
