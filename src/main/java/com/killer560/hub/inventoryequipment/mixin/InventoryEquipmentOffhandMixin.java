package com.killer560.hub.inventoryequipment.mixin;

import com.killer560.hub.inventoryequipment.InventoryEquipmentFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The equipment column sits on the offhand slot's square: the offhand is neither drawn nor hovered there (no
 *  highlight, tooltip, click or number-key swap into it) while the column shows. */
@Mixin(AbstractContainerScreen.class)
public abstract class InventoryEquipmentOffhandMixin {

    @Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideOffhand(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (InventoryEquipmentFeature.hidesSlot((AbstractContainerScreen<?>) (Object) this, slot)) {
            ci.cancel();
        }
    }

    @ModifyReturnValue(method = "getHoveredSlot", at = @At("RETURN"), require = 0)
    private Slot killer560smod$noOffhandHover(Slot slot) {
        return InventoryEquipmentFeature.hidesSlot((AbstractContainerScreen<?>) (Object) this, slot) ? null : slot;
    }
}
