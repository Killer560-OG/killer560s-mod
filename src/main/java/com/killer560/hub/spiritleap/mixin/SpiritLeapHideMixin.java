package com.killer560.hub.spiritleap.mixin;

import com.killer560.hub.spiritleap.SpiritLeapOverlayFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the real Spirit Leap chest's slots, hover highlight, tooltip and labels while the custom leap menu is drawn over it. */
@Mixin(AbstractContainerScreen.class)
public abstract class SpiritLeapHideMixin {

    @Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractSlotHighlightBack", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapHighlightBack(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractSlotHighlightFront", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapHighlightFront(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractTooltip", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }

    // A leap click is a real PICKUP, so until Hypixel answers the client draws the head on the cursor; hide it with the
    // rest of the real menu. extractFloatingItem is what the carried and snapback draws both go through.
    @Inject(method = "extractCarriedItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapCarried(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractFloatingItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapFloating(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y, String text,
                                               CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractLabels", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideLeapLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (SpiritLeapOverlayFeature.isHiding(this)) {
            ci.cancel();
        }
    }
}
