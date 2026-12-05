package com.killer560.hub.inventorytheme.mixin;

import com.killer560.hub.inventorytheme.InventoryThemeFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces vanilla's white hover-slot highlight with a themed one. Vanilla splits it into two private methods:
 *  {@code extractSlotHighlightBack(GuiGraphicsExtractor)} before the slot items draw and
 *  {@code extractSlotHighlightFront(GuiGraphicsExtractor)} after (the targets {@code SpiritLeapHideMixin} also cancels).
 *  {@code require = 0} on both. */
@Mixin(AbstractContainerScreen.class)
public abstract class InventoryThemeHighlightMixin {

    @Shadow
    protected Slot hoveredSlot;

    @Inject(method = "extractSlotHighlightBack", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themeHighlightBack(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!InventoryThemeFeature.shouldTheme(self) || InventoryThemeFeature.isOwnedByStorageOverlay(self.getTitle())) {
            return;
        }
        // Vanilla's back pass (under the item) is dropped; the themed wash goes over the item in the front pass, as
        // vanilla's own white one does - drawn here it would sit under the slot's square.
        ci.cancel();
    }

    @Inject(method = "extractSlotHighlightFront", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themeHighlightFront(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!InventoryThemeFeature.shouldTheme(self) || InventoryThemeFeature.isOwnedByStorageOverlay(self.getTitle())) {
            return;
        }
        InventoryThemeFeature.drawSlotHighlight(graphics, self, hoveredSlot);
        ci.cancel();
    }
}
