package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalSolverFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the vanilla item/tooltip/label rendering for real slots while Custom GUI mode shows ({@link TerminalSolverFeature#renderOverlay}
 *  draws the replacement panel), the same three injection points as {@code StorageOverlaySlotMixin}. Every type, Melody included.
 *  <p>
 *  Hidden slots are not hoverable either: vanilla's private {@code getHoveredSlot(double, double)} is the one source of
 *  {@code hoveredSlot}, which the highlight, tooltip, hotbar/drop/pick-block keys and every other feature's hover read, so
 *  answering null there turns them all off at once. That null comes from the shared {@code containercover.ContainerCover}.
 *  The panel's own squares hit-test with {@code TerminalSolverFeature.customGuiSlotAt}. */
@Mixin(AbstractContainerScreen.class)
public abstract class TerminalSolverSlotMixin {

    @Shadow
    protected Slot hoveredSlot;

    @Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (TerminalSolverFeature.shouldHideSlot(slot.index)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractTooltip", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (hoveredSlot != null && TerminalSolverFeature.shouldHideSlot(hoveredSlot.index)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractLabels", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (TerminalSolverFeature.shouldHideBackgroundAndLabels()) {
            ci.cancel();
        }
    }
}
