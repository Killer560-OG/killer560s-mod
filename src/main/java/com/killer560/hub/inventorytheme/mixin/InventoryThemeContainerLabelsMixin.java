package com.killer560.hub.inventorytheme.mixin;

import com.killer560.hub.inventorytheme.InventoryThemeFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Restyles the title/"Inventory" label text to the theme's accent. {@code AbstractContainerScreen} is the one place
 *  that declares the generic {@code extractLabels}, so this covers every chest-style menu; {@code InventoryScreen}
 *  has its own override, handled by {@code InventoryThemeInventoryLabelsMixin}. Cancel-and-redraw, as
 *  {@code StorageOverlaySlotMixin} does, is safer than a {@code @ModifyArg} into a two-call method where the
 *  wrong ordinal recolors the wrong line. */
@Mixin(AbstractContainerScreen.class)
public abstract class InventoryThemeContainerLabelsMixin {

    @Inject(method = "extractLabels", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$themeLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        if (!InventoryThemeFeature.shouldTheme(self) || InventoryThemeFeature.isOwnedByStorageOverlay(self.getTitle())) {
            return;
        }
        InventoryThemeFeature.drawLabels(graphics, self);
        ci.cancel();
    }
}
