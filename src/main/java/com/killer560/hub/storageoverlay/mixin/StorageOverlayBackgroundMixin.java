package com.killer560.hub.storageoverlay.mixin;

import com.killer560.hub.storageoverlay.StorageOverlayConfig;
import com.killer560.hub.storageoverlay.StorageOverlayFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the vanilla chest texture behind a tracked Ender Chest/Backpack screen, since the grid shows the same contents.
 *  Only the container background is touched, not the player's inventory. */
@Mixin(ContainerScreen.class)
public abstract class StorageOverlayBackgroundMixin {

    @Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideStorageBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                                       float partialTick, CallbackInfo ci) {
        ContainerScreen self = (ContainerScreen) (Object) this;
        if (StorageOverlayConfig.getInstance().isEnabled()
                && com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla(self.getTitle())) {
            ci.cancel();
        }
    }
}
