package com.killer560.hub.storageoverlay.mixin;

import com.killer560.hub.storageoverlay.StorageOverlayFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Draws the Storage Overlay inside every container screen's render pass ({@code ScreenEvents.afterExtract} produced no
 *  output here) and intercepts its clicks, keys, scrolls and drags. */
@Mixin(AbstractContainerScreen.class)
public abstract class StorageOverlayContainerMixin extends Screen {

    protected StorageOverlayContainerMixin(Component title) { super(title); }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void killer560smod$renderStorageOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                                      float partialTick, CallbackInfo ci) {
        StorageOverlayFeature.onContainerScreenRender((AbstractContainerScreen<?>) (Object) this, graphics, mouseX, mouseY);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void killer560smod$clickStorageOverlay(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        // Gated on shouldHideVanilla, not activeKey: storageKeyForTitle("Storage") is null, and the overview is clickable.
        String title = this.getTitle().getString();
        if (!com.killer560.hub.storageoverlay.StorageOverlayConfig.getInstance().isEnabled() || !com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(title)) {
            return;
        }
        // A click inside the rename box is left to vanilla's EditBox; a click outside commits the rename and still acts.
        if (StorageOverlayFeature.isRenameClickInsideBox(event.x(), event.y())) return;
        StorageOverlayFeature.commitRename();
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (doubleClick && StorageOverlayFeature.handleDoubleClick(self, event.x(), event.y())) {
            cir.setReturnValue(true);
            return;
        }
        // A click on the relocated Inventory panel goes to the real slot by index.
        if (StorageOverlayFeature.handleInventoryClick(self, event.x(), event.y(), com.killer560.hub.compat.McInput.button(event), event.hasShiftDown())) {
            cir.setReturnValue(true);
            return;
        }
        String activeKey = com.killer560.hub.storageoverlay.StoragePages.storageKeyForTitle(title);
        if (StorageOverlayFeature.handleClick(self, event.x(), event.y(), activeKey, com.killer560.hub.compat.McInput.button(event), event.hasShiftDown())) {
            cir.setReturnValue(true);
            return;
        }
        // Safety net: an unclaimed click lands where vanilla finds no slot, which drops the carried item, so block it.
        if (StorageOverlayFeature.isHoldingCarriedItem(self)) {
            cir.setReturnValue(true);
        }
    }

    /** Enter commits a pending rename; every other key is forwarded to the box (see
     *  {@link StorageOverlayFeature#forwardKeyToRenameBox}) and consumed so a letter never reaches the keybinds. */
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void killer560smod$renameKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (!StorageOverlayFeature.isRenamePending()) return;
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER) {
            StorageOverlayFeature.commitRename();
        } else {
            StorageOverlayFeature.forwardKeyToRenameBox(event);
        }
        cir.setReturnValue(true);
    }

    /** The mouse wheel scrolls the grid while the cursor is over it. */
    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void killer560smod$scrollStorageOverlay(double mouseX, double mouseY, double scrollX, double scrollY,
                                                       CallbackInfoReturnable<Boolean> cir) {
        String title = this.getTitle().getString();
        if (!com.killer560.hub.storageoverlay.StorageOverlayConfig.getInstance().isEnabled() || !com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(title)) {
            return;
        }
        if (StorageOverlayFeature.handleScroll(mouseX, mouseY, scrollY)) {
            cir.setReturnValue(true);
        }
    }

    /** Drag and release are blocked: vanilla's handling looks for real slot positions that are hidden here and can end in
     *  a drop. Two separate clicks still move an item. Left alone while renaming (the EditBox needs both). */
    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockDragOnHiddenSlots(MouseButtonEvent event, double dragX, double dragY,
                                                        CallbackInfoReturnable<Boolean> cir) {
        if (StorageOverlayFeature.isRenamePending()) return;
        if (com.killer560.hub.storageoverlay.StorageOverlayConfig.getInstance().isEnabled() && com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(this.getTitle())) {
            cir.setReturnValue(true);
        }
    }

    /** See {@link #killer560smod$blockDragOnHiddenSlots}. */
    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockReleaseOnHiddenSlots(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (StorageOverlayFeature.isRenamePending()) return;
        if (com.killer560.hub.storageoverlay.StorageOverlayConfig.getInstance().isEnabled() && com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(this.getTitle())) {
            cir.setReturnValue(true);
        }
    }
}
