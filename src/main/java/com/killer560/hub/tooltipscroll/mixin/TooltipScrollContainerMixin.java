package com.killer560.hub.tooltipscroll.mixin;

import com.killer560.hub.tooltipscroll.TooltipScrollFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hover tracking plus the container-only nudge of a tooltip that fits; scrolling a tall tooltip is
 *  TooltipScrollMouseMixin. This late hook leaves the wheel to Storage Overlay and other mixins that act first.
 *  Injecting {@code extractTooltip} at HEAD still sees the "hovering nothing" case, which resets the scroll.
 *  {@code require = 0} so a signature change disables the feature instead of crashing; both bodies swallow throwables. */
@Mixin(AbstractContainerScreen.class)
public abstract class TooltipScrollContainerMixin {

    @Shadow
    protected Slot hoveredSlot;

    @Inject(method = "extractTooltip(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V", at = @At("HEAD"), require = 0)
    private void killer560smod$trackHoveredItem(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        try {
            TooltipScrollFeature.onScreen(this);
            Slot slot = this.hoveredSlot;
            TooltipScrollFeature.setHovered(slot, slot == null || !slot.hasItem() ? null : slot.getItem());
        } catch (Throwable ignored) {
            // Tracking only.
        }
    }

    @Inject(method = "mouseScrolled(DDDD)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$scrollTooltip(double mouseX, double mouseY, double scrollX, double scrollY,
                                             CallbackInfoReturnable<Boolean> cir) {
        try {
            if (TooltipScrollFeature.onMouseScrolled(scrollY)) {
                cir.setReturnValue(true);
            }
        } catch (Throwable ignored) {
            // Falls through to vanilla scroll handling.
        }
    }
}
