package com.killer560.hub.storageoverlay.mixin;

import com.killer560.hub.storageoverlay.StorageOverlayConfig;
import com.killer560.hub.storageoverlay.StorageOverlayFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the vanilla item drawing for every slot (storage and the player's inventory) on a tracked Ender Chest/Backpack
 *  screen; the grid and {@link StorageOverlayFeature#renderInventoryPanel} draw their own. Only drawing is canceled: the
 *  real slots keep working invisibly and the relocated panel redirects clicks to them by index ({@code SlotClickInvoker}). */
@Mixin(AbstractContainerScreen.class)
public abstract class StorageOverlaySlotMixin {

    @Shadow
    protected Slot hoveredSlot;

    @Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideStorageSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!StorageOverlayConfig.getInstance().isEnabled()) return;
        if (com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(self.getTitle())) {
            ci.cancel();
        }
    }

    /** Suppresses the real tooltip of the invisible, still hover-active slot under the grid; the panels show their own. */
    @Inject(method = "extractTooltip", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideRelocatedTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!StorageOverlayConfig.getInstance().isEnabled() || hoveredSlot == null) return;
        if (com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(self.getTitle())) {
            ci.cancel();
        }
    }

    /** The vanilla title and "Inventory" labels are drawn by their own method, so they are canceled separately. */
    @Inject(method = "extractLabels", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideStorageLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!StorageOverlayConfig.getInstance().isEnabled()) return;
        if (com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(self.getTitle())) {
            ci.cancel();
        }
    }
}
