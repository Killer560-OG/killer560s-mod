package com.killer560.hub.inventoryequipment.mixin;

import com.killer560.hub.inventoryequipment.InventoryEquipmentFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws the equipment column at the end of the inventory's background, under the slots' items and the carried stack. */
@Mixin(InventoryScreen.class)
public abstract class InventoryEquipmentScreenMixin {

    @Inject(method = "extractBackground", at = @At("TAIL"), require = 0)
    private void killer560smod$equipmentColumn(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
                                                CallbackInfo ci) {
        InventoryEquipmentFeature.drawColumn((InventoryScreen) (Object) this, graphics, mouseX, mouseY);
    }
}
